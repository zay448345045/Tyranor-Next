package com.tyranor.next.ui.common

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageBitmapConfig
import androidx.compose.ui.graphics.colorspace.ColorSpace
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 共享矢量光栅的纯逻辑回归：缓存键、LRU 双上限淘汰、共享判定。
 * 光栅本身（烘焙位图与 `VectorPainter` 逐像素一致）只能在设备上用截图比对，不在 JVM 覆盖范围。
 */
class SharedVectorRasterCacheTest {

    private val identity = Any()

    private fun key(
        identity: Any = this.identity,
        size: Size = Size(63f, 63f),
        layoutDirection: LayoutDirection = LayoutDirection.Ltr,
        density: Float = 2.625f,
        fontScale: Float = 1f,
    ) = SharedVectorRasterKey(identity, size, layoutDirection, density, fontScale)

    private fun image(width: Int = 63, height: Int = 63): ImageBitmap = FakeImageBitmap(width, height)

    @Test
    fun keyEqualityCoversEveryRasterInput() {
        assertEquals(key(), key())
        assertEquals(key().hashCode(), key().hashCode())
        assertFalse(key() == key(size = Size(63f, 64f)))
        assertFalse(key() == key(size = Size(64f, 63f)))
        assertFalse(key(size = Size(63.1f, 63f)) == key(size = Size(63.9f, 63f)))
        assertFalse(key() == key(layoutDirection = LayoutDirection.Rtl))
        assertFalse(key() == key(density = 3f))
        assertFalse(key() == key(fontScale = 1.15f))
        assertFalse(key() == key(identity = Any()))
    }

    @Test
    fun cacheHitsAndReusesTheSameBitmapInstance() {
        val cache = SharedVectorRasterCache(maxEntries = 4, maxBytes = 1 shl 20)
        val bitmap = image()
        cache[key()] = bitmap

        assertSame(bitmap, cache[key()])
        assertEquals(1, cache.entryCount)
        assertEquals(63 * 63 * 4, cache.byteCount)
    }

    @Test
    fun entryCapEvictsLeastRecentlyUsed() {
        val cache = SharedVectorRasterCache(maxEntries = 2, maxBytes = 1 shl 20)
        val first = image()
        val second = image()
        cache[key(identity = "first")] = first
        cache[key(identity = "second")] = second
        // 读一次 first，让 second 变成最久未使用
        assertSame(first, cache[key(identity = "first")])

        cache[key(identity = "third")] = image()

        assertEquals(2, cache.entryCount)
        assertNotNull(cache[key(identity = "first")])
        assertNotNull(cache[key(identity = "third")])
        assertNull(cache[key(identity = "second")])
    }

    @Test
    fun byteCapEvictsOldestUntilItFits() {
        // 单条 63x63x4 = 15876 字节；上限只够两条
        val cache = SharedVectorRasterCache(maxEntries = 8, maxBytes = 15876 * 2)
        cache[key(identity = "a")] = image()
        cache[key(identity = "b")] = image()
        assertEquals(15876 * 2, cache.byteCount)

        cache[key(identity = "c")] = image()

        assertEquals(2, cache.entryCount)
        assertEquals(15876 * 2, cache.byteCount)
        assertNull(cache[key(identity = "a")])
        assertNotNull(cache[key(identity = "b")])
        assertNotNull(cache[key(identity = "c")])
    }

    @Test
    fun bitmapLargerThanTheWholeCapIsNotCached() {
        val cache = SharedVectorRasterCache(maxEntries = 4, maxBytes = 1024)
        cache[key()] = image(width = 63, height = 63)

        assertEquals(0, cache.entryCount)
        assertEquals(0, cache.byteCount)
        assertNull(cache[key()])
    }

    @Test
    fun clearDropsEverything() {
        val cache = SharedVectorRasterCache(maxEntries = 4, maxBytes = 1 shl 20)
        cache[key()] = image()
        cache.clear()

        assertEquals(0, cache.entryCount)
        assertEquals(0, cache.byteCount)
        assertNull(cache[key()])
    }

    @Test
    fun gateSharesOnlyVectorsWithoutIntrinsicTint() {
        assertTrue(SharedVectorRasterGate.of(vector()).shareable)
        // 自带 intrinsic tint 的矢量走 Alpha8 遮罩合成，跨位图接力会多一次量化，不能共享
        assertFalse(SharedVectorRasterGate.of(vector(tintColor = Color.Red)).shareable)
    }

    @Test
    fun gateFallsBackInRtlOnlyWhenTheVectorMirrors() {
        val plain = SharedVectorRasterGate.of(vector())
        assertTrue(plain.usesSharedRaster(LayoutDirection.Ltr))
        assertTrue(plain.usesSharedRaster(LayoutDirection.Rtl))

        val mirrored = SharedVectorRasterGate.of(vector(autoMirror = true))
        assertTrue(mirrored.usesSharedRaster(LayoutDirection.Ltr))
        assertFalse(mirrored.usesSharedRaster(LayoutDirection.Rtl))

        // 资源矢量取不到 autoMirror，一律按可能镜像处理
        val resource = SharedVectorRasterGate.forResourceVector()
        assertTrue(resource.usesSharedRaster(LayoutDirection.Ltr))
        assertFalse(resource.usesSharedRaster(LayoutDirection.Rtl))

        val tinted = SharedVectorRasterGate.of(vector(tintColor = Color.Red, autoMirror = true))
        assertFalse(tinted.usesSharedRaster(LayoutDirection.Ltr))
    }

    @Test
    fun painterDelegatesIntrinsicSize() {
        val delegate = FakePainter(Size(63f, 63f))
        val painter = SharedVectorPainter(delegate, identity, SharedVectorRasterGate.of(vector()))

        assertEquals(Size(63f, 63f), painter.intrinsicSize)
    }

    private fun vector(tintColor: Color = Color.Unspecified, autoMirror: Boolean = false): ImageVector =
        ImageVector.Builder(
            name = "test",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
            tintColor = tintColor,
            tintBlendMode = BlendMode.SrcIn,
            autoMirror = autoMirror,
        ).build()

    private class FakePainter(override val intrinsicSize: Size) : Painter() {
        override fun DrawScope.onDraw() = Unit
    }

    private class FakeImageBitmap(
        override val width: Int,
        override val height: Int,
    ) : ImageBitmap {
        override val config: ImageBitmapConfig get() = ImageBitmapConfig.Argb8888
        override val colorSpace: ColorSpace get() = ColorSpaces.Srgb
        override val hasAlpha: Boolean get() = true

        override fun readPixels(
            buffer: IntArray,
            startX: Int,
            startY: Int,
            width: Int,
            height: Int,
            bufferOffset: Int,
            stride: Int,
        ) = Unit

        override fun prepareToDraw() = Unit
    }
}
