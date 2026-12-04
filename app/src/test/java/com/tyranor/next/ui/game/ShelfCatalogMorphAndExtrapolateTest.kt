package com.tyranor.next.ui.game

import androidx.compose.ui.geometry.Rect
import com.tyranor.next.core.engine.EngineType
import com.tyranor.next.core.game.model.ScanGame
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Wave 2-F 的两处「只改成本、不改结果」的优化：
 *
 * 1. `extrapolateRect` 不再每本重算整层的缝宽 / 宽度（一次切换会外推上百次），改成按行缓存 + 索引式分配器。
 *    这里把**优化前**的算法逐行抄一份当参照，逐位比对：数值必须完全等价（浮点加法顺序也一致）。
 * 2. 变形卡的起点面自然尺寸永远是 `fromRect`，终点落定只让终点面出现——不会带着整张卡重组、竖排字重排。
 *    同时校验离屏缓存只在动画窗口期打开（静置时必须是 `CompositingStrategy.Auto`）。
 */
class ShelfCatalogMorphAndExtrapolateTest {

    // ---------------------------------------------------------------------------------------------
    // 任务 4-2：extrapolateRect / 行分配器数值等价
    // ---------------------------------------------------------------------------------------------

    /** 优化前的按层分配：列表版、每次重新拼 `map { it.uri }`。逐行照抄自改动前的实现。 */
    private fun referenceGaps(uris: List<String>, density: Float): List<Int> {
        if (uris.size <= 1 || density <= 0f) return emptyList()
        return List(uris.size - 1) { i ->
            (shelfCatalogSpineGapDp(uris[i], uris[i + 1]) * density).roundToInt().coerceAtLeast(1)
        }
    }

    /** 优化前的按层宽度分配（逐行照抄自改动前的实现）。 */
    private fun referenceWidths(
        uris: List<String>,
        maxColumns: Int,
        baseCellWidthPx: Float,
        innerWidthPx: Int,
        gapsSumPx: Int,
        trailingLeanReservePx: Float,
    ): List<Int> {
        val n = uris.size
        if (n == 0) return emptyList()
        if (maxColumns <= 0 || innerWidthPx <= 0 || baseCellWidthPx <= 0f) {
            return List(n) { 0 }
        }
        val rawWidths = FloatArray(n) { baseCellWidthPx * shelfCatalogSpineThicknessFactor(uris[it]) }
        val reserve = if (n in 2 until maxColumns) trailingLeanReservePx.coerceAtLeast(0f).roundToInt() else 0
        val budgetPx = (innerWidthPx - gapsSumPx - reserve).coerceAtLeast(n)
        val naturalRounded = IntArray(n) { rawWidths[it].roundToInt().coerceAtLeast(1) }
        if (naturalRounded.sum() <= budgetPx) {
            return naturalRounded.toList()
        }
        val rawSum = rawWidths.sum()
        val scale = if (rawSum > 0f) budgetPx.toFloat() / rawSum else 1f
        val scaled = FloatArray(n) { rawWidths[it] * scale }
        val minPerItem = if (budgetPx >= n) 1 else 0
        val out = IntArray(n)
        var cumFloat = 0f
        var cumInt = 0
        for (i in 0 until n) {
            cumFloat += scaled[i]
            val desiredCum = if (i == n - 1) {
                budgetPx
            } else {
                cumFloat.roundToInt().coerceAtMost(budgetPx - minPerItem * (n - 1 - i))
            }
            val w = (desiredCum - cumInt).coerceAtLeast(minPerItem)
            out[i] = w
            cumInt += w
        }
        return out.toList()
    }

    @Test
    fun spineGapAllocatorMatchesTheListImplementationExactly() {
        for (seed in 0 until 40) {
            val random = java.util.Random(seed.toLong() * 31 + 7)
            val count = 1 + random.nextInt(9)
            val uris = (0 until count).map { "content://games/$seed/$it" }
            for (density in listOf(1f, 2.75f, 3f, 3.5f)) {
                assertEquals(
                    referenceGaps(uris, density),
                    allocateShelfCatalogSpineGapsPx(uris, density),
                )
                val array = allocateShelfCatalogSpineGapsPx(count, { uris[it] }, density)
                assertEquals(referenceGaps(uris, density), array.toList())
            }
        }
    }

    @Test
    fun spineWidthAllocatorMatchesTheListImplementationExactly() {
        for (seed in 0 until 40) {
            val random = java.util.Random(seed.toLong() * 17 + 3)
            val count = 1 + random.nextInt(9)
            val uris = (0 until count).map { "content://games/$seed/$it" }
            val maxColumns = 1 + random.nextInt(8)
            val base = 20f + random.nextFloat() * 40f
            // 一半的样本走「自然宽度放得下」，另一半走「按比例微收」
            val inner = (base * count * (0.6f + random.nextFloat() * 0.9f)).roundToInt()
            val gapsSum = random.nextInt(20)
            val reserve = random.nextFloat() * 12f
            val expected = referenceWidths(uris, maxColumns, base, inner, gapsSum, reserve)
            assertEquals(
                expected,
                allocateShelfCatalogSpineWidths(uris, maxColumns, base, inner, gapsSum, reserve),
            )
            assertEquals(
                expected,
                allocateShelfCatalogSpineWidths(count, { uris[it] }, maxColumns, base, inner, gapsSum, reserve).toList(),
            )
        }
    }

    @Test
    fun cachedRowGeometryUsesTheSameWidthsAndTheSameAccumulationOrder() {
        val uris = (0 until 7).map { "content://games/row/$it" }
        val grid = ShelfCatalogGridMetrics(
            columns = 7,
            pitchX = 44f,
            pitchY = 210f,
            grouped = false,
            density = 2.75f,
            baseCellWidthPx = 46f,
            innerWidthPx = 240,
            maxBookHeightPx = 380f,
            focusLiftPx = -8f,
            trailingLeanReservePx = 9f,
        )
        val geometry = shelfCatalogSpineRowGeometry(uris.size, { uris[it] }, grid)
        val gaps = referenceGaps(uris, grid.density)
        val widths = referenceWidths(
            uris = uris,
            maxColumns = grid.columns,
            baseCellWidthPx = grid.baseCellWidthPx,
            innerWidthPx = grid.innerWidthPx,
            gapsSumPx = gaps.sum(),
            trailingLeanReservePx = grid.trailingLeanReservePx,
        )
        // 偏移按「先宽、后缝」的同一个顺序累加，与逐层排布逐位一致
        var expectedOffset = 0f
        for (i in uris.indices) {
            assertEquals(widths[i], geometry.widthPx(i))
            assertEquals(expectedOffset, geometry.offsetPx(i), 0f)
            expectedOffset += if (i < gaps.size) widths[i] + gaps[i] else widths[i]
        }
    }

    @Test
    fun extrapolatedRectMatchesTheUncachedReferenceForEveryGame() = runTest {
        val games = (0 until 41).map { game(it) }
        val focus = games[5].uri
        val motion = ShelfCatalogMotion(
            scope = this,
            enhanced = true,
            stage = ShelfCatalogStage(),
            initialAnchorUri = focus,
            initialLayoutMode = ShelfCatalogLayoutMode.SPINES,
        )
        motion.syncCatalogGames(games, games)
        val grid = ShelfCatalogGridMetrics(
            columns = 6,
            pitchX = 44f,
            pitchY = 210f,
            grouped = false,
            density = 2.75f,
            baseCellWidthPx = 46f,
            innerWidthPx = 640,
            maxBookHeightPx = 380f,
            focusLiftPx = -8f,
            trailingLeanReservePx = 9f,
        )
        motion.reportGrid(ShelfCatalogLayoutMode.SPINES, grid)
        val indexMap = games.withIndex().associate { (i, g) -> g.uri to i }
        val measured = measureSlots(games, listOf(0, 1, 6, 7, 18))
        for (index in games.indices) {
            val expected = referenceExtrapolateRect(
                measured = measured,
                mode = ShelfCatalogLayoutMode.SPINES,
                index = index,
                indexMap = indexMap,
                games = games,
                grid = grid,
                focusUri = focus,
            )
            val actual = motion.extrapolateRect(measured, ShelfCatalogLayoutMode.SPINES, index, indexMap, games)
            assertEquals("第 $index 本外推位置必须与优化前逐位一致", expected, actual)
        }
        // 再算一遍：走按行缓存的路，结果必须仍然一样（缓存不能带进上一轮的状态）
        for (index in games.indices) {
            assertEquals(
                referenceExtrapolateRect(measured, ShelfCatalogLayoutMode.SPINES, index, indexMap, games, grid, focus),
                motion.extrapolateRect(measured, ShelfCatalogLayoutMode.SPINES, index, indexMap, games),
            )
        }
    }

    @Test
    fun extrapolatedCoverRectMatchesTheUncachedReference() = runTest {
        val games = (0 until 25).map { game(it) }
        val focus = games[11].uri
        val motion = ShelfCatalogMotion(
            scope = this,
            enhanced = true,
            stage = ShelfCatalogStage(),
            initialAnchorUri = focus,
            initialLayoutMode = ShelfCatalogLayoutMode.COVERS,
        )
        motion.syncCatalogGames(games, games)
        val grid = ShelfCatalogGridMetrics(
            columns = 4,
            pitchX = 120f,
            pitchY = 260f,
            grouped = false,
            density = 3f,
            baseCellWidthPx = 110f,
            innerWidthPx = 900,
            maxBookHeightPx = 300f,
            focusLiftPx = -12f,
        )
        motion.reportGrid(ShelfCatalogLayoutMode.COVERS, grid)
        val indexMap = games.withIndex().associate { (i, g) -> g.uri to i }
        val measured = measureSlots(games, listOf(0, 4, 9, 15), columns = 4)
        for (index in games.indices) {
            assertEquals(
                referenceExtrapolateRect(measured, ShelfCatalogLayoutMode.COVERS, index, indexMap, games, grid, focus),
                motion.extrapolateRect(measured, ShelfCatalogLayoutMode.COVERS, index, indexMap, games),
            )
        }
    }

    // ---------------------------------------------------------------------------------------------
    // 任务 3：离屏缓存只在动画窗口期
    // ---------------------------------------------------------------------------------------------

    @Test
    fun faceCacheIsOnOnlyWhileTheCatalogIsActuallyAnimating() {
        // 入场编队与整壁缩放
        assertTrue(shelfCatalogFacesCached(entered = false, morphing = false, closing = false, troupe = false))
        // 书脊 ↔ 封面切换
        assertTrue(shelfCatalogFacesCached(entered = true, morphing = true, closing = false, troupe = false))
        // 关阁 / 点选退场
        assertTrue(shelfCatalogFacesCached(entered = true, morphing = false, closing = true, troupe = false))
        // 飞行编队的书
        assertTrue(shelfCatalogFacesCached(entered = true, morphing = false, closing = false, troupe = true))
        // 静置的藏书阁：立刻切回原生绘制，静置像素与没有缓存时逐位一致
        assertFalse(shelfCatalogFacesCached(entered = true, morphing = false, closing = false, troupe = false))
    }

    // ---------------------------------------------------------------------------------------------
    // 任务 4-1：终点落定不改起点面尺寸
    // ---------------------------------------------------------------------------------------------

    @Test
    fun landingTheTargetRectNeverResizesTheOutgoingFace() = runTest {
        val flight = ShelfCatalogMorphFlight(
            generation = 0,
            game = game(1),
            spineIndex = 1,
            fromRect = Rect(0f, 0f, 40f, 300f),
            fromMode = ShelfCatalogLayoutMode.SPINES,
            toMode = ShelfCatalogLayoutMode.COVERS,
            isCurrent = false,
            delay = 0f,
            fromLean = 0f,
        )
        // 终点还没量出来：只有起点面，尺寸是 fromRect
        assertEquals(40f, shelfCatalogMorphFaceSize(flight, incoming = false)!!.width, 0f)
        assertEquals(300f, shelfCatalogMorphFaceSize(flight, incoming = false)!!.height, 0f)
        assertNull("终点没摆好时不出终点面", shelfCatalogMorphFaceSize(flight, incoming = true))

        // 终点异步落定：只有终点面出现，起点面的自然尺寸一个像素都不变（不会带着竖排字一起重排）
        flight.toRect = Rect(120f, 10f, 260f, 310f)
        assertEquals(40f, shelfCatalogMorphFaceSize(flight, incoming = false)!!.width, 0f)
        assertEquals(300f, shelfCatalogMorphFaceSize(flight, incoming = false)!!.height, 0f)
        assertEquals(140f, shelfCatalogMorphFaceSize(flight, incoming = true)!!.width, 0f)
        assertEquals(300f, shelfCatalogMorphFaceSize(flight, incoming = true)!!.height, 0f)

        // 落位时缩放正好是 1：终点面按落定的精确尺寸排版，封面与文字不被拉伸
        val motion = ShelfCatalogMotion(this, true, ShelfCatalogStage(), flight.game.uri)
        motion.morphProgress.snapTo(1f)
        val pose = motion.morphPoseOf(flight)
        val landing = shelfCatalogMorphFaceSize(flight, incoming = true)!!
        assertEquals(1f, pose.width / landing.width, 1e-6f)
        assertEquals(1f, pose.height / landing.height, 1e-6f)
    }

    // ---------------------------------------------------------------------------------------------
    // 参照实现：优化前的 extrapolateRect（逐行照抄，只把 currentFocusUri 换成参数）
    // ---------------------------------------------------------------------------------------------

    private fun referenceExtrapolateRect(
        measured: Map<String, CatalogSlotSnapshot>,
        mode: ShelfCatalogLayoutMode,
        index: Int,
        indexMap: Map<String, Int>,
        games: List<ScanGame>,
        grid: ShelfCatalogGridMetrics,
        focusUri: String?,
    ): Rect? {
        if (grid.grouped || grid.columns <= 0 || index < 0) return null
        val row = index / grid.columns
        val col = index % grid.columns
        var ref: CatalogSlotSnapshot? = null
        var refUri = ""
        var refIndex = 0
        var best = Int.MAX_VALUE
        for ((uri, slot) in measured) {
            val i = indexMap[uri] ?: continue
            val distance = abs(i / grid.columns - row)
            if (distance < best) {
                best = distance
                ref = slot
                refUri = uri
                refIndex = i
            }
        }
        val anchor = ref ?: return null
        if (grid.maxBookHeightPx <= 0f || index >= games.size || refIndex >= games.size || games[refIndex].uri != refUri) {
            return anchor.rect.translate(
                (col - refIndex % grid.columns) * grid.pitchX,
                (row - refIndex / grid.columns) * grid.pitchY,
            )
        }
        val refRow = refIndex / grid.columns
        val refCol = refIndex % grid.columns
        fun verticalOffsetPx(uri: String): Float = when {
            uri == focusUri -> grid.focusLiftPx
            mode == ShelfCatalogLayoutMode.SPINES ->
                (-shelfCatalogSpineRecess(uri).liftDp * grid.density).roundToInt().toFloat()
            else -> 0f
        }
        val refBottomFloor = anchor.rect.bottom - verticalOffsetPx(refUri)
        val targetUri = games[index].uri
        val targetBottom = refBottomFloor + (row - refRow) * grid.pitchY + verticalOffsetPx(targetUri)
        if (mode == ShelfCatalogLayoutMode.COVERS) {
            val targetH = (grid.maxBookHeightPx * shelfCatalogCoverHeightFactor(targetUri)).coerceAtLeast(1f)
            val left = anchor.rect.left + (col - refCol) * grid.pitchX
            return Rect(left, targetBottom - targetH, left + anchor.rect.width, targetBottom)
        }
        if (grid.innerWidthPx <= 0 || grid.baseCellWidthPx <= 0f) {
            return anchor.rect.translate(
                (col - refCol) * grid.pitchX,
                (row - refRow) * grid.pitchY,
            )
        }
        val refStart = refRow * grid.columns
        val refEnd = (refStart + grid.columns).coerceAtMost(games.size)
        val refUris = games.subList(refStart, refEnd).map { it.uri }
        val refGaps = referenceGaps(refUris, grid.density)
        val refWidths = referenceWidths(
            uris = refUris,
            maxColumns = grid.columns,
            baseCellWidthPx = grid.baseCellWidthPx,
            innerWidthPx = grid.innerWidthPx,
            gapsSumPx = refGaps.sum(),
            trailingLeanReservePx = grid.trailingLeanReservePx,
        )
        var refOffsetX = 0f
        for (c in 0 until refCol) {
            refOffsetX += refWidths[c] + refGaps[c]
        }
        val refLeanShift = shelfCatalogEndBookLeanShiftPx(
            leanDegrees = anchor.leanDegrees,
            bookHeightPx = anchor.rect.height,
            bookWidthPx = anchor.rect.width,
        )
        val booksStartX = anchor.rect.left - refLeanShift - refOffsetX

        val targetStart = row * grid.columns
        val targetEnd = (targetStart + grid.columns).coerceAtMost(games.size)
        val targetUris = games.subList(targetStart, targetEnd).map { it.uri }
        val targetGaps = referenceGaps(targetUris, grid.density)
        val targetWidths = referenceWidths(
            uris = targetUris,
            maxColumns = grid.columns,
            baseCellWidthPx = grid.baseCellWidthPx,
            innerWidthPx = grid.innerWidthPx,
            gapsSumPx = targetGaps.sum(),
            trailingLeanReservePx = grid.trailingLeanReservePx,
        )
        var targetOffsetX = 0f
        for (c in 0 until col) {
            targetOffsetX += targetWidths[c] + targetGaps[c]
        }
        val targetW = targetWidths[col].toFloat().coerceAtLeast(1f)
        val targetH = (grid.maxBookHeightPx * shelfCatalogSpineHeightFactor(targetUri)).coerceAtLeast(1f)
        val targetLean = shelfCatalogEndBookLeanDegrees(
            colIndex = col,
            tierCount = targetUris.size,
            maxColumns = grid.columns,
            isCurrent = targetUri == focusUri,
        )
        val targetLeanShift = shelfCatalogEndBookLeanShiftPx(targetLean, targetH, targetW)
        val targetLeft = booksStartX + targetOffsetX + targetLeanShift
        return Rect(targetLeft, targetBottom - targetH, targetLeft + targetW, targetBottom)
    }

    private fun measureSlots(
        games: List<ScanGame>,
        indices: List<Int>,
        columns: Int = 6,
    ): Map<String, CatalogSlotSnapshot> = indices.associate { i ->
        val row = i / columns
        val col = i % columns
        games[i].uri to CatalogSlotSnapshot(
            rect = Rect(
                col * 44f,
                row * 210f,
                col * 44f + 46f,
                row * 210f + 380f,
            ),
            layoutMode = ShelfCatalogLayoutMode.SPINES,
            rowGridIndex = row,
            colIndex = col,
            leanDegrees = 0f,
        )
    }

    private fun game(i: Int) = ScanGame(
        title = "Game $i",
        uri = "content://games/$i",
        engine = EngineType.KIRIKIRI,
        launchTarget = "data.xp3",
    )
}
