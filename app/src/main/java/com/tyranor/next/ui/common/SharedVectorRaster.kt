package com.tyranor.next.ui.common

import android.content.ComponentCallbacks2
import android.content.res.Configuration
import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageBitmapConfig
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorPainter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.ceil

/**
 * 矢量图标的跨页面共享光栅缓存（性能，零视觉变化）。
 *
 * `VectorPainter` 每个实例自带一份光栅缓存：首次绘制时在主线程把矢量软件光栅化成位图，再由 HWUI 上传纹理。
 * 二级页每次进入都是新 Activity、新组合、新 `VectorPainter`，于是同一批图标（顶栏返回、下拉箭头、滤镜链按钮…）
 * 每进一次页面就重新光栅化 + 重新上传一次。把「图标身份 + 绘制尺寸 + 布局方向 + 密度」相同的位图放进进程级有界
 * LRU 后，同一图标在整个进程内只光栅化、只上传一次。
 *
 * **为什么与原路径逐像素一致**（只换「谁持有位图」，不换绘制指令）：
 * 1. 烘焙用 [CanvasDrawScope] 在**原始浮点尺寸**下调用 delegate 自己（`draw(size, alpha = 1f, colorFilter = null)`），
 *    delegate 内部照旧按 `ceil(size)` 建位图、按 `size` 排版，因此烘焙结果就是它在目标画布上会合成的那张位图本身；
 *    位图尺寸与 delegate 内部缓存完全相同（`ceil` 后整数），没有额外缩放或重采样。
 * 2. 最终绘制是一次 1:1 的 `drawImage`（`srcSize == dstSize == ceil(size)`，`dstOffset == Zero`，
 *    `filterQuality`/`blendMode` 取与 `VectorPainter` 内部 `drawInto` 相同的默认值），alpha 与 `colorFilter`
 *    在**这一笔**施加，与 delegate 自己把内部缓存位图画出来时施加的完全是同一组参数。
 * 3. 烘焙时**不传** colorFilter：delegate 因此按它自己的 intrinsic tint 规则决策（含专供着色的 Alpha8 缓存），
 *    与当前直绘路径逐位一致；调用方的滤镜留到最终那一笔。若反过来在烘焙时塞一个中性 tint，
 *    带 intrinsic tint 的矢量会多一次 8 bit 量化，那就不再是逐像素一致——所以这类矢量直接不共享（见 [SharedVectorRasterGate]）。
 * 4. 位图不可变、不 `recycle()`：被淘汰的实例交给 GC，避免绘制途中读到已回收的位图。
 * 5. alpha < 1 与「调用方给任意滤镜」都不影响结论：位图内容与滤镜无关，两者都在最终那一笔施加。
 *
 * 线程假设：只在主线程的绘制阶段访问（`onDraw`），因此不额外加锁。
 */

/** 单条缓存上限与总字节上限的双重约束；4 字节/像素（Argb8888）。 */
private const val SHARED_VECTOR_RASTER_MAX_ENTRIES = 96
private const val SHARED_VECTOR_RASTER_MAX_BYTES = 4 * 1024 * 1024

/**
 * 缓存键：[identity] 是图标身份（`ImageVector` 实例或 [SharedVectorResourceIdentity]），
 * 其余是会影响光栅结果的绘制条件（尺寸、布局方向、密度）。
 */
internal data class SharedVectorRasterKey(
    val identity: Any,
    val size: Size,
    val layoutDirection: LayoutDirection,
    val density: Float,
    val fontScale: Float,
)

/**
 * XML 矢量资源的身份：`painterResource` 每次组合给出新实例，只能按资源与资源配置认同一张图。
 * [uiModeNight] 是 `Configuration.uiMode` 的夜间位：即使以后为某个图标加了 `-night` 变体或引用了随夜间模式变化的颜色，
 * 深浅两套资源也不会共用同一张光栅。
 */
internal data class SharedVectorResourceIdentity(
    @DrawableRes val resId: Int,
    val densityDpi: Int,
    val uiModeNight: Int,
)

/**
 * 有界 LRU：按条目数与总字节双上限淘汰最久未使用项。主线程访问即可，不加锁；
 * 超过单条字节上限的位图不缓存（画完即丢，不挤掉既有条目）。
 */
internal class SharedVectorRasterCache(
    private val maxEntries: Int = SHARED_VECTOR_RASTER_MAX_ENTRIES,
    private val maxBytes: Int = SHARED_VECTOR_RASTER_MAX_BYTES,
) {
    // accessOrder = true：读取即刷新「最近使用」，迭代顺序是最久未使用在前。
    private val entries = LinkedHashMap<SharedVectorRasterKey, ImageBitmap>(16, 0.75f, true)
    private var bytes = 0

    /** 仅供回归断言。 */
    val entryCount: Int get() = entries.size

    /** 仅供回归断言。 */
    val byteCount: Int get() = bytes

    operator fun get(key: SharedVectorRasterKey): ImageBitmap? = entries[key]

    operator fun set(key: SharedVectorRasterKey, image: ImageBitmap) {
        val size = imageBytes(image)
        if (size > maxBytes) return
        entries.put(key, image)?.let { bytes -= imageBytes(it) }
        bytes += size
        val iterator = entries.entries.iterator()
        // 淘汰只在「超出上限」时发生；刚写入的条目在迭代末尾，因此不会被自己挤掉。
        while ((entries.size > maxEntries || bytes > maxBytes) && iterator.hasNext()) {
            bytes -= imageBytes(iterator.next().value)
            iterator.remove()
        }
        if (bytes < 0) bytes = 0
    }

    fun clear() {
        entries.clear()
        bytes = 0
    }

    private fun imageBytes(image: ImageBitmap): Int =
        image.width * image.height * 4
}

/** 进程级共享缓存本体。 */
internal val sharedVectorRasterCache = SharedVectorRasterCache()

/**
 * 系统内存紧张时清空共享光栅（主线程回调，与绘制同线程）：只丢引用、不 `recycle()`，
 * 仍被显示列表引用的位图交给 GC；之后用到的图标按原路径重新烘焙一次，画面不变。
 * 进入后台列表（≥ [ComponentCallbacks2.TRIM_MEMORY_BACKGROUND]）或前台内存告急（RUNNING_CRITICAL）时释放。
 */
fun trimSharedVectorRasterCache(level: Int) {
    if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND || level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) {
        sharedVectorRasterCache.clear()
    }
}

/**
 * 共享光栅的取用判定。
 *
 * [shareable] 为 false 时（矢量自带 intrinsic tint）一律直绘：那条路径在 `VectorPainter` 内部走 Alpha8 遮罩 +
 * tint 合成，跨位图接力会引入一次 8 bit 量化，无法论证逐像素一致。
 *
 * [mirrorsInRtl] 为 true（`autoMirror` 矢量，或资源矢量——`painterResource` 不暴露 `ImageVector` 取不到该标志）
 * 时，RTL 下退回直绘：`VectorPainter` 的镜像围绕**本次 DrawScope 的中心**做变换，位图只有被 `ceil` 后的
 * 整数范围，RTL 镜像会产生亚像素溢出，那部分是否可见取决于祖先是否裁剪，无法论证逐像素一致。
 */
internal class SharedVectorRasterGate(
    val shareable: Boolean,
    private val mirrorsInRtl: Boolean,
) {
    fun usesSharedRaster(layoutDirection: LayoutDirection): Boolean =
        shareable && !(mirrorsInRtl && layoutDirection == LayoutDirection.Rtl)

    companion object {
        fun of(image: ImageVector): SharedVectorRasterGate = SharedVectorRasterGate(
            shareable = image.tintColor == Color.Unspecified,
            mirrorsInRtl = image.autoMirror,
        )

        fun forResourceVector(): SharedVectorRasterGate =
            SharedVectorRasterGate(shareable = true, mirrorsInRtl = true)
    }
}

/**
 * 用共享光栅位图绘制 delegate 的 Painter。
 *
 * `applyAlpha` / `applyColorFilter` 返回 true（与 `VectorPainter` 一致）：让 `Painter` 基类不要为 alpha / 滤镜
 * 另开 `saveLayer`，两者都由最后一笔 `drawImage` 施加。
 */
internal class SharedVectorPainter(
    private val delegate: Painter,
    private val identity: Any,
    private val gate: SharedVectorRasterGate,
) : Painter() {
    private var drawAlpha = 1f
    private var drawColorFilter: ColorFilter? = null

    override val intrinsicSize: Size get() = delegate.intrinsicSize

    override fun applyAlpha(alpha: Float): Boolean {
        drawAlpha = alpha
        return true
    }

    override fun applyColorFilter(colorFilter: ColorFilter?): Boolean {
        drawColorFilter = colorFilter
        return true
    }

    override fun DrawScope.onDraw() {
        val width = ceil(size.width).toInt()
        val height = ceil(size.height).toInt()
        if (!gate.usesSharedRaster(layoutDirection) || width <= 0 || height <= 0) {
            drawDelegate()
            return
        }
        val key = SharedVectorRasterKey(
            identity = identity,
            size = size,
            layoutDirection = layoutDirection,
            density = density,
            fontScale = fontScale,
        )
        val image = sharedVectorRasterCache[key] ?: bake(size, width, height).also {
            sharedVectorRasterCache[key] = it
        }
        drawImage(
            image = image,
            srcSize = IntSize(width, height),
            alpha = drawAlpha,
            colorFilter = drawColorFilter,
        )
    }

    /** 未命中时按 delegate 自己的尺寸语义烘焙一张新位图（新建位图已是全透明，无需清屏）。 */
    private fun DrawScope.bake(drawSize: Size, width: Int, height: Int): ImageBitmap {
        val image = ImageBitmap(width, height, ImageBitmapConfig.Argb8888)
        CanvasDrawScope().draw(this, layoutDirection, Canvas(image), drawSize) {
            with(delegate) { draw(size = drawSize, alpha = 1f, colorFilter = null) }
        }
        image.prepareToDraw()
        return image
    }

    /** 退回原路径：delegate 直接在目标画布上画，参数与共享路径完全一致。 */
    private fun DrawScope.drawDelegate() {
        with(delegate) { draw(size = size, alpha = drawAlpha, colorFilter = drawColorFilter) }
    }
}

/**
 * 语义与 `rememberVectorPainter(image)` 相同，但同一 [image] 在整个进程内只光栅化一次。
 * 只用于「纯填充色、不含 intrinsic tint」的矢量；带 `android:tint` 的矢量按原样直绘（见 [SharedVectorRasterGate]）。
 */
@Composable
fun rememberSharedVectorPainter(image: ImageVector): Painter {
    val delegate = rememberVectorPainter(image)
    val gate = remember(image) { SharedVectorRasterGate.of(image) }
    return remember(delegate, image, gate) {
        if (gate.shareable) SharedVectorPainter(delegate, identity = image, gate = gate) else delegate
    }
}

/**
 * 语义与 `painterResource(id)` 相同（非矢量资源原样返回），矢量资源在进程内只光栅化一次，
 * 身份按「资源 id + 显示密度 + 夜间模式位」认定。
 *
 * 前提：资源必须是自包含的静态矢量——不含 `android:tint`、不含主题属性颜色、不依赖其它配置差异。
 * 仓库内的矢量 XML 由 `SharedVectorResourceInvariantTest` 守住这条约定。
 */
@Composable
fun sharedPainterResource(@DrawableRes id: Int): Painter {
    val painter = painterResource(id)
    val configuration = LocalConfiguration.current
    val densityDpi = configuration.densityDpi
    val uiModeNight = configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
    return remember(painter, id, densityDpi, uiModeNight) {
        if (painter is VectorPainter) {
            SharedVectorPainter(
                delegate = painter,
                identity = SharedVectorResourceIdentity(id, densityDpi, uiModeNight),
                gate = SharedVectorRasterGate.forResourceVector(),
            )
        } else {
            painter
        }
    }
}
