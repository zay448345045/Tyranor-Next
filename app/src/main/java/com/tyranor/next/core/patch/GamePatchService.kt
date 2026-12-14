package com.tyranor.next.core.patch

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.tyranor.next.core.engine.EngineType
import com.tyranor.next.core.engine.runtime.RuntimeModuleBindings
import com.tyranor.next.core.game.manual.AndroidAppGames
import com.tyranor.next.core.game.model.GamePathUtils
import com.tyranor.next.core.game.model.ScanGame
import com.tyranor.next.core.game.save.sync.SaveSyncRuntime
import com.tyranor.next.core.patch.GamePatchErrorCode.GAME_DIR_UNAVAILABLE
import com.tyranor.next.core.patch.GamePatchErrorCode.GAME_RUNNING
import com.tyranor.next.core.patch.GamePatchErrorCode.IO
import com.tyranor.next.core.patch.GamePatchErrorCode.NOT_ENOUGH_SPACE
import com.tyranor.next.core.patch.GamePatchErrorCode.OPERATION_BUSY
import com.tyranor.next.core.patch.GamePatchErrorCode.PATCH_IS_GAME_DIR
import com.tyranor.next.core.patch.GamePatchErrorCode.PATCH_NAME_ILLEGAL
import com.tyranor.next.core.patch.GamePatchErrorCode.UNSUPPORTED_ENGINE
import com.tyranor.next.core.patch.GamePatchErrorCode.UNSAFE_PATH
import com.tyranor.next.core.unpack.ArchiveCancelledException
import com.tyranor.next.core.unpack.ArchiveIllegalNameException
import com.tyranor.next.core.game.save.sync.SaveSyncLocks
import com.tyranor.next.core.unpack.ArchiveOpGate
import com.tyranor.next.core.unpack.ArchiveStaging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 游戏目录补丁的宿主侧编排：解析游戏目录、判定游戏是否在运行、暂存用户选中的补丁包，
 * 再交给 [GamePatchOverlay] 做文件操作。安装与卸载在进程内串行（分屏会出现两个页面实例，
 * 页面自己的忙碌标记管不住对方）。
 */
internal object GamePatchService {
    private const val WORK_DIR = "game_patch"
    /** 目录源隔离复制的块大小与空间水位：整树可能数 GB，不能一次性 copyTo。 */
    private const val ISOLATE_BUFFER_BYTES = 256 * 1024
    private const val ISOLATE_SPACE_HEADROOM = 64L * 1024 * 1024
    private val mutex = Mutex()
    // 页面销毁后的清理不能挂在页面 scope 上：页面一销毁协程就被取消，目录永远删不掉
    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun supports(engine: EngineType): Boolean = GamePatchProfiles.forEngine(engine) != null

    /** 进入管理页时的状态。[error] 非空（目录不可用、记录损坏、上次的中断操作收不了尾）时不能安装或卸载。 */
    class Snapshot(
        val record: GamePatchRecord?,
        val gameRunning: Boolean,
        /** 这次进入收尾了上次中断的安装或卸载。 */
        val recovered: Boolean,
        val error: GamePatchException?,
    )

    /** 已读完并预演过的补丁包，等用户确认后 [install]；不安装时必须 [close] 释放。 */
    class Prepared internal constructor(
        internal val plan: GamePatchOverlay.Plan,
        private val source: GamePatchSource,
        private val workDir: File,
    ) : Closeable {
        private val inputReleased = AtomicBoolean(false)
        private val released = AtomicBoolean(false)

        /**
         * 释放输入并删掉这一份暂存。页面在确认前被销毁、或安装因游戏运行被拒时调用：
         * 每次 prepare 的目录名都带随机 token，不存在「下一次 prepare 顺手清掉」的机会，
         * 不在这里删就只有在系统清缓存时才回收。
         */
        fun releaseInput() {
            if (inputReleased.compareAndSet(false, true)) source.close()
            if (released.compareAndSet(false, true)) scheduleWorkDirDeletion()
        }

        /** 释放输入并删除暂存；安装完成或用户放弃确认后调用（IO 线程）。 */
        override fun close() {
            if (!released.compareAndSet(false, true)) return
            if (inputReleased.compareAndSet(false, true)) source.close()
            deleteWorkDir()
        }

        /**
         * 页面销毁时走这条：`DisposableEffect.onDispose` 在主线程，而暂存目录可能有数万文件，
         * 同步递归删除会卡帧甚至 ANR。进程级 IO scope 不随页面取消，删完自然回收。
         */
        private fun scheduleWorkDirDeletion() {
            cleanupScope.launch { deleteWorkDir() }
        }

        private fun deleteWorkDir() {
            // 只删自己这一份：别的页面可能正拿着另一份待确认的包
            workDir.deleteRecursively()
            workDir.parentFile?.takeIf { it.list()?.isEmpty() == true }?.delete()
        }
    }

    suspend fun load(context: Context, game: ScanGame): Snapshot = withContext(Dispatchers.IO) {
        val open: suspend (Boolean, Boolean) -> Snapshot = { gameRunning, recover ->
            mutex.withLock {
                try {
                    // 游戏在运行时只读记录、不做收尾：收尾要改游戏目录，而游戏正在读写这些文件。
                    // 未完成的安装 / 卸载原样留着，页面提示「退出后自动收尾」
                    val overview = overlayOf(context, game).open(recover = recover)
                    Snapshot(overview.record, gameRunning, overview.recovered, overview.recoveryError)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: GamePatchException) {
                    Snapshot(null, gameRunning, recovered = false, error = failure)
                } catch (failure: Exception) {
                    // 目录解析可能抛 SecurityException 之类的非受检异常，不能让它把 IO 协程带崩
                    Snapshot(null, gameRunning, recovered = false, error = GamePatchException(IO, cause = failure))
                }
            }
        }
        // open(recover=true) 会回滚/续做并修改游戏文件，必须与 EngineLauncher 共用 active/mutation 锁；
        // 游戏正在运行时 recover=false，只读账本，不拿写准入锁。
        if (isGameRunning(context, game)) return@withContext open(true, false)
        try {
            withDirectoryAdmission(context, game) { open(false, true) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (busy: GamePatchException) {
            // 等锁期间游戏被启动：准入里的复核会抛 GAME_RUNNING。这里退回只读快照，
            // 否则异常会绕过页面，用户看到空白而不是「游戏运行中」。
            if (busy.code != GAME_RUNNING) throw busy
            // 回退分支已不持有目录准入。无论游戏此刻是否退出，都只能只读；恢复留给下一次
            // 正常取得目录准入的 refresh，避免启动并行于无锁 rollback/removeFiles。
            open(isGameRunning(context, game), false)
        }
    }


    suspend fun prepare(context: Context, game: ScanGame, uri: Uri, directory: Boolean): Prepared {
        var created: Prepared? = null
        try {
            val result = withContext(Dispatchers.IO) {
                mutex.withLock {
                    // 走同一条构造路径：资格判定与档案绑定都在 overlayOf 里，不在这里重复
                    val overlay = overlayOf(context, game)
                    val gameRoot = overlay.root
                    val profile = overlay.profile
                    requireIdle(context, game)
                    // 选中的文件夹就是游戏目录（或它的上级）时，整份游戏会被当成补丁重新写一遍、磁盘翻倍
                    if (directory) {
                        val picked = GamePathUtils.safUriToPath(uri.toString())?.let(::File)
                        if (picked != null && containsGameDir(picked, gameRoot)) throw GamePatchException(PATCH_IS_GAME_DIR)
                    }
                    // 目录名带上游戏与这次操作的 token：分屏里两个页面各管一份，不能互相把对方正在读的包删掉
                    val workDir = File(File(context.cacheDir, WORK_DIR), workDirName(game))
                    if (workDir.exists() && !workDir.deleteRecursively()) throw GamePatchException(OPERATION_BUSY)
                    var handedOver = false
                    try {
                        // 暂存区是解包 / 封包共用的进程级资源：别人在用（含清理暂存区）时不进来拷贝。
                        // 迁移也必须在这把闸里做完——闸一放开，另一个窗口首次进解包页就会整体清空
                        // archive_staging，把还没来得及迁走的树删掉。
                        val coroutine = currentCoroutineContext()
                        val staged = ArchiveOpGate.runIfIdle {
                            val raw = try {
                                if (directory) {
                                    ArchiveStaging.stageInputDir(context, uri) { !coroutine.isActive }
                                } else {
                                    ArchiveStaging.stageInputFile(context, uri, isCancelled = { !coroutine.isActive })
                                }
                            } catch (_: ArchiveCancelledException) {
                                throw CancellationException("Game patch staging cancelled")
                            }
                            if (ArchiveStaging.isStagingFile(context, raw)) moveIntoWorkspace(raw, workDir) else raw
                        } ?: throw GamePatchException(OPERATION_BUSY)
                        // 暂存把目录映射成真实路径时同样要拦
                        if (directory && containsGameDir(staged, gameRoot)) throw GamePatchException(PATCH_IS_GAME_DIR)
                        // 目录源落在游戏目录内部时（例如用户选了 `G/patch`），安装会一边读这份树、
                        // 一边把同名落点写掉，可能把源文件本身改掉。先复制到本次工作目录，安装只读副本。
                        val input = if (directory && isInsideGameDir(staged, gameRoot)) {
                            isolateDirectorySource(staged, workDir) { !coroutine.isActive }
                        } else {
                            staged
                        }
                        var opened: GamePatchSource? = null
                        try {
                            val source = GamePatchSourceReader.read(
                                input,
                                profile,
                                // 暂存目录统一叫 input_dir，补丁名要从用户选的那棵树里取
                                displayName = if (directory) pickedName(uri) else null,
                            )
                            opened = source
                            val plan = overlay.plan(source)
                            // 暂存与预演期间游戏可能被拉起来：确认弹窗之后还要写盘，这里必须再确认一次，
                            // 否则「预演时没运行」会一直沿用到一个已经跑起来的游戏上
                            requireIdle(context, game)
                            Prepared(plan, source, workDir).also {
                                opened = null
                                handedOver = true
                                created = it
                            }
                        } finally {
                            // plan 失败、或二次 requireIdle 抛 GAME_RUNNING 时都要关掉压缩包句柄：
                            // 只删暂存目录不会释放已打开的 ZipFile（POSIX 上它仍占着 inode 与磁盘块）
                            runCatching { opened?.close() }
                        }
                    } finally {
                        if (!handedOver) {
                            workDir.deleteRecursively()
                            workDir.parentFile?.takeIf { it.list()?.isEmpty() == true }?.delete()
                        }
                    }
                }
            }
            created = null
            return result
        } catch (failure: Throwable) {
            // core → ui 的错误协议要求异常携带错误码（AGENTS.md「错误处理协议」）：
            // 暂存层抛的是普通 IOException，直接穿过 prepare() 会让 UI 只能兜底成通用 IO。
            throw stagingFailure(failure)
        } finally {
            // 结果交付失败（外层协程被取消）时没有人拿得到 Prepared：在不可取消的上下文里自己关掉，
            // 否则 ZipFile 句柄与数百 MB 暂存会一起泄漏
            created?.let { leaked ->
                withContext(NonCancellable + Dispatchers.IO) { runCatching { leaked.close() } }
            }
        }
    }
    /** 安装已确认的补丁包；协程被取消时同样先把已写的文件回滚完再返回。 */
    suspend fun install(
        context: Context,
        game: ScanGame,
        prepared: Prepared,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): GamePatchRecord {
        try {
            return withContext(Dispatchers.IO) {
                withDirectoryAdmission(context, game) {
                    mutex.withLock {
                        requireIdle(context, game)
                        val coroutine = currentCoroutineContext()
                        overlayOf(context, game)
                            .install(prepared.plan, isCancelled = { !coroutine.isActive }, onProgress = onProgress)
                    }
                }
            }
        } finally {
            // withContext 在真正进入 IO block 前若被取消，block 内的 finally 根本不会执行；
            // 外层 NonCancellable finally 保证 Prepared 的句柄与数百 MB 暂存一定被释放。
            withContext(NonCancellable + Dispatchers.IO) { runCatching { prepared.close() } }
        }
    }

    suspend fun uninstall(
        context: Context,
        game: ScanGame,
        expect: GamePatchRecord,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): GamePatchRecord = withContext(Dispatchers.IO) {
        withDirectoryAdmission(context, game) {
            mutex.withLock {
                requireIdle(context, game)
                overlayOf(context, game).uninstall(expect = expect, onProgress = onProgress)
            }
        }
    }

    /** 原文件的备份已丢失时放弃还原，只移除安装记录。 */
    suspend fun forget(context: Context, game: ScanGame, expect: GamePatchRecord? = null, expectCorrupt: Boolean = false) =
        withContext(Dispatchers.IO) {
            withDirectoryAdmission(context, game) {
                mutex.withLock { overlayOf(context, game).forget(expect = expect, expectCorrupt = expectCorrupt) }
            }
        }

    /**
     * 用户放弃确认时释放暂存。
     *
     * 交给进程级 IO scope 而不是调用方的页面 scope：`discardPending()` 清空 `pending` 之后
     * 页面随时可能被销毁，挂在页面 scope 上的协程会在进入 IO 块之前就被取消，
     * 那份 ZIP 句柄与暂存目录就再也没有人持有、也没有人释放。
     */
    fun discard(prepared: Prepared) {
        cleanupScope.launch { runCatching { prepared.close() } }
    }

    /**
     * 让补丁写盘与游戏启动共享同一目录准入。
     *
     * 必须在持有共享 active/mutation 许可期间采样运行态，不能在等待许可之前检查；否则等待期间
     * 游戏可能从桌面快捷方式启动，那时 adisk.ald 正被改名/复制，宿主会因找不到场景档直接结束。
     * 启动侧走 withSaveSyncLaunchAdmission + SaveSyncLocks，因此这里必须复用同一个 activeKey
     * 才能被它挡住。
     */
    private suspend fun <T> withDirectoryAdmission(context: Context, game: ScanGame, block: suspend () -> T): T {
        // 补丁写盘改的是游戏资源本身，不是某个存档目录：准入不能挂在「存档目录身份」上。
        // 那个 key 会因用户在别的设置页切换「隔离存档目录」而变化，切换后新旧 key 互不排斥，
        // 启动可以正好落在「原文件已移走、补丁文件还没提交」的窗口里。
        // 这里统一用全局独占许可：它与任何启动（含解析不出目录的启动）互斥，并在许可内复核运行态。
        return SaveSyncLocks.mutation {
            requireIdle(context, game)
            block()
        }
    }

    /**
     * 把暂存层的失败归一成 core 的类型化异常（AGENTS.md「错误处理协议」）。
     *
     * 取消原样传播；已是补丁异常的原样保留；来源文件名含控制字符映射成
     * [PATCH_NAME_ILLEGAL]（用户能自己改名解决，不该只看到一句「读写失败」）；其余归 [IO]。
     */
    internal fun stagingFailure(failure: Throwable): Throwable = when (failure) {
        is CancellationException, is GamePatchException -> failure
        is ArchiveIllegalNameException -> GamePatchException(PATCH_NAME_ILLEGAL, failure.name, cause = failure)
        else -> GamePatchException(IO, cause = failure)
    }

    private fun rootOf(context: Context, game: ScanGame): File {
        // 只解析路径：引擎是否有补丁资格由 [overlayOf] 统一判定，避免同一条规则散落在多处。
        // 与启动一致：System35 / 4 的游戏目录必须是真实目录
        val path = GamePathUtils.resolveLocalDirectory(context, game.uri, allowSafOnly = false)
            ?: throw GamePatchException(GAME_DIR_UNAVAILABLE)
        return File(path)
    }

    /**
     * 按游戏构造覆盖层，并把该引擎的补丁档案一并带上。
     *
     * 档案不只是「能不能装」的资格判断：它还是「哪些路径受保护」的规则来源——预演要按它复查
     * 磁盘解析后的真实落点，卸载要按它拒绝账本里被标成「新增」的存档。所以它必须跟着实例走，
     * 不能只在入口查一次。
     */
    private fun overlayOf(context: Context, game: ScanGame): GamePatchOverlay {
        val profile = GamePatchProfiles.forEngine(game.engine)
            ?: throw GamePatchException(UNSUPPORTED_ENGINE)
        return GamePatchOverlay(rootOf(context, game), profile)
    }

    /**
     * 每次 [prepare](一次待确认操作)一份暂存目录名：同一个游戏开两个入口（抽屉与游戏盒书页）时，
     * 两个页面各自持有自己的暂存包，不会互删。名字取游戏 URI 的 SHA-256 前缀 + 随机 token，
     * 不用 `hashCode()`（32 位、可碰撞）。
     */
    private fun workDirName(game: ScanGame): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(game.uri.toByteArray(Charsets.UTF_8))
        val scope = digest.take(6).joinToString("") { byte -> "%02x".format(byte.toInt() and 0xFF) }
        val token = UUID.randomUUID().toString().take(8)
        return "$scope-$token"
    }

    private fun requireIdle(context: Context, game: ScanGame) {
        if (isGameRunning(context, game)) throw GamePatchException(GAME_RUNNING)
    }

    private fun isGameRunning(context: Context, game: ScanGame): Boolean = try {
        // 存档目录关联不够：`G` 与 `G/GAMEDATA` 可以各自是库里的 System35 条目（从 `G` 启动时宿主
        // 实际读 `G/GAMEDATA`），而开启隔离存档后它们的存档目录不同，探测会误判为「无关、可以写」。
        // 补丁改的是游戏资源本身，所以这里额外按资源目录是否重叠再判一次。
        SaveSyncRuntime.isGameRunning(context, game) || resourcesBusy(context, game)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // 判定不了就按「在运行」处理：宁可暂时不能装，也不能在游戏读写文件时动游戏目录
        true
    }

    /**
     * 是否有别的条目正在使用与 [game] 相同（或互为祖先/后代）的游戏资源目录。
     *
     * `G` 与 `G/GAMEDATA` 可以各自是库里的 System35 条目：从 `G` 启动时宿主实际读写的是
     * `G/GAMEDATA`，两者存档目录却不同，只按存档关联探测会漏掉「同一个资源目录正在被读」。
     *
     * 这里只负责把事实收集出来（目录路径、是否确证在运行），判定交给
     * [GamePatchResourceGuard]：拿不到路径的条目不参与重叠判定，否则库里一条坏条目
     * （安卓应用、已拔出的 SD 卡、失效的 SAF 授权）就会永久禁用补丁页。
     */
    private fun resourcesBusy(context: Context, game: ScanGame): Boolean {
        if (!hasDirectoryBackedResources(game)) return false
        val mine = runCatching { resourceRootOf(context, game) }
            .onFailure { if (it is CancellationException) throw it }
            .getOrNull()?.path
        val others = RuntimeModuleBindings.loadLibraryWithBuiltInSystemNnn(context)
            .filter { it.uri != game.uri && hasDirectoryBackedResources(it) }
            .map { other ->
                val path = runCatching { resourceRootOf(context, other) }
                    .onFailure { if (it is CancellationException) throw it }
                    .getOrNull()?.path
                // 先按资源目录重叠规则筛选，只对确实重叠的条目探测运行态：
                // 不重叠的条目无论是否在运行都不会与本次写盘冲突，没必要付出探测代价。
                val overlaps = mine != null && path != null && GamePathUtils.pathsOverlap(mine, path)
                GamePatchResourceGuard.Entry(
                    path = path,
                    running = overlaps && runCatching { SaveSyncRuntime.isGameRunning(context, other) }
                        .onFailure { if (it is CancellationException) throw it }
                        .getOrDefault(true),
                )
            }
        return GamePatchResourceGuard.busy(mine, others)
    }

    /**
     * 这条目是否使用目录型游戏资源（会被补丁改写的那种）。
     *
     * 安卓应用条目（`androidapp://`）没有目录；它们既不参与资源重叠判定，
     * 也不应该让「路径解析失败」被解释成「正在运行」。
     */
    private fun hasDirectoryBackedResources(game: ScanGame): Boolean =
        !AndroidAppGames.isAndroidApp(game)

    /**
     * 一条游戏条目实际会被补丁改写的资源目录（真实路径）；取不到返回 null。
     *
     * 这里刻意不走 [rootOf]：那个函数先做「引擎是否有补丁资格」检查，对 KIRIKIRI 之类
     * 不支持补丁的条目会抛 `UNSUPPORTED_ENGINE`，被上层当成「正在运行」，结果是库里只要有一个
     * 闲置的 KIRIKIRI，补丁管理页就永久禁用安装/卸载。资源目录只按路径解析，资格检查留在真正
     * 需要它的地方。
     */
    private fun resourceRootOf(context: Context, game: ScanGame): File? {
        val path = GamePathUtils.resolveLocalDirectory(context, game.uri, allowSafOnly = false) ?: return null
        return File(path).canonicalFile
    }

    /** 用户选中的目录树的显示名（树 ID 里的最后一段）；取不到就退回暂存目录名。 */
    private fun pickedName(uri: Uri): String? = try {
        DocumentsContract.getTreeDocumentId(uri)
            ?.substringAfter(':', "")
            ?.substringAfterLast('/')
            ?.takeIf { it.isNotBlank() }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    /** [input] 就是游戏目录本身、或它的上级目录（游戏目录在它里面）。 */
    private fun containsGameDir(input: File, gameRoot: File): Boolean {
        val inputPath = try {
            input.canonicalPath
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            return false
        }
        val rootPath = try {
            gameRoot.canonicalPath
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            return false
        }
        return rootPath == inputPath || rootPath.startsWith(inputPath + File.separator)
    }

    /** [input] 是否落在 [gameRoot] 之内（含相等）。取不到真实路径时按「不在」处理，交给后续校验。 */
    private fun isInsideGameDir(input: File, gameRoot: File): Boolean {
        val inputPath = try {
            input.canonicalPath
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            // 判不了就按「在游戏目录内」处理：多复制一次没有危害，漏复制会让安装改写源文件。
            return true
        }
        val rootPath = try {
            gameRoot.canonicalPath
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            return false
        }
        return inputPath == rootPath || inputPath.startsWith(rootPath + File.separator)
    }

    /**
     * 把落在游戏目录里的目录源复制到本次工作目录，安装只读副本。
     *
     * 不复制的话，安装期间「读源」与「写落点」会指向同一批文件：补丁包里的 `Z/A.afa` 被写进
     * `G/Z/A.afa` 之后，同一轮里还没读的 `patch/Z/A.afa` 已经变成补丁内容，最终写进游戏的是
     * 补丁自己的字节而不是原件。符号链接一律拒绝，避免通过它读到游戏目录之外。
     */
    private fun isolateDirectorySource(staged: File, workDir: File, isCancelled: () -> Boolean): File {
        val copyRoot = File(workDir, "input_dir")
        if (copyRoot.exists() && !copyRoot.deleteRecursively()) throw GamePatchException(OPERATION_BUSY)
        if (!copyRoot.mkdirs()) throw GamePatchException(IO)
        val pending = ArrayDeque<Pair<File, File>>()
        pending.add(staged to copyRoot)
        while (pending.isNotEmpty()) {
            if (isCancelled()) throw CancellationException("Game patch staging cancelled")
            val (source, destination) = pending.removeLast()
            val children = source.listFiles() ?: throw GamePatchException(IO)
            for (child in children) {
                if (isCancelled()) throw CancellationException("Game patch staging cancelled")
                if (Files.isSymbolicLink(child.toPath())) throw GamePatchException(UNSAFE_PATH, child.name)
                val target = File(destination, child.name)
                when {
                    child.isDirectory -> {
                        if (!target.mkdirs()) throw GamePatchException(OPERATION_BUSY)
                        pending.add(child to target)
                    }
                    child.isFile -> copyWithSpaceCheck(child, target, isCancelled)
                    // 既不是目录也不是普通文件（FIFO、设备节点等）不复制，也不静默当空目录
                    else -> throw GamePatchException(UNSAFE_PATH, child.name)
                }
            }
        }
        return copyRoot
    }

    /**
     * 分块复制并在块间检查取消：整树可能是数 GB，一次性 `copyTo` 既无法取消，
     * 也可能先把应用内部存储写满（ENOSPC 会影响整个 App，而不只是补丁功能）。
     */
    private fun copyWithSpaceCheck(source: File, target: File, isCancelled: () -> Boolean) {
        val length = source.length()
        val usable = target.parentFile?.usableSpace ?: 0L
        if (usable in 1 until length + ISOLATE_SPACE_HEADROOM) {
            throw GamePatchException(NOT_ENOUGH_SPACE, (length + ISOLATE_SPACE_HEADROOM - usable).toString())
        }
        try {
            source.inputStream().use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(ISOLATE_BUFFER_BYTES)
                    while (true) {
                        if (isCancelled()) throw CancellationException("Game patch staging cancelled")
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                    }
                }
            }
        } catch (failure: IOException) {
            throw GamePatchException(IO, cause = failure)
        }
    }

    /** 把暂存区里的输入挪进本功能的工作目录：解包页清理暂存区时不会删掉待确认的补丁包。 */
    private fun moveIntoWorkspace(staged: File, workDir: File): File {
        workDir.mkdirs()
        val target = File(workDir, staged.name)
        try {
            Files.move(staged.toPath(), target.toPath())
        } catch (_: IOException) {
            staged.copyRecursively(target, overwrite = true)
            staged.deleteRecursively()
        }
        return target
    }
}
