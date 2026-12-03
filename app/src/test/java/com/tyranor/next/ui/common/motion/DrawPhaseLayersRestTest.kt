package com.tyranor.next.ui.common.motion

import androidx.compose.ui.graphics.layer.DefaultCameraDistance
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 静止直通的判定条件：`DrawPhaseNode` 只在所有层的参数都是恒等态时才跳过图层、直接绘制内容。
 * 任何一项变换残留（旋转 / 位移 / 缩放 / 透视 / 枢轴 / 渲染效果）都必须让页面重新走图层，
 * 漏掉一项就会出现「该翻折的页面不翻折」或「褪色层被绕过」。这里逐项守住这个不变式。
 */
class DrawPhaseLayersRestTest {
    @Test
    fun freshParamsAreAtRest() {
        assertTrue(LayerParams().isDefault)
    }

    @Test
    fun inputSizeIsNotAnEffect() {
        // width / height 是输入（图层尺寸），不是效果；只有它们变化时仍应直通。
        val p = LayerParams()
        p.width = 1080f
        p.height = 2400f
        assertTrue(p.isDefault)
    }

    @Test
    fun everyOutputLeavingTheIdentityDisablesTheBypass() {
        val rotation = LayerParams().apply { rotationY = 0.5f }
        assertFalse(rotation.isDefault)

        val translationX = LayerParams().apply { translationX = 1f }
        assertFalse(translationX.isDefault)

        val translationY = LayerParams().apply { translationY = -1f }
        assertFalse(translationY.isDefault)

        val scaleX = LayerParams().apply { scaleX = 0.99f }
        assertFalse(scaleX.isDefault)

        val scaleY = LayerParams().apply { scaleY = 1.01f }
        assertFalse(scaleY.isDefault)

        val camera = LayerParams().apply { cameraDistance = DefaultCameraDistance * 2f }
        assertFalse(camera.isDefault)

        // 枢轴单独变化（旋转为 0）时外观不变，但仍需走图层：图层里的子层已经按这个枢轴录制。
        val pivot = LayerParams().apply { pivotFracX = 0f }
        assertFalse(pivot.isDefault)
        val pivotY = LayerParams().apply { pivotFracY = 1f }
        assertFalse(pivotY.isDefault)
    }

    @Test
    fun resetReturnsToRest() {
        val p = LayerParams().apply {
            rotationY = 8f
            translationX = 32f
            translationY = -12f
            scaleX = 0.94f
            scaleY = 0.94f
            cameraDistance = DefaultCameraDistance * 14f
            pivotFracX = 0f
            pivotFracY = 0.47f
        }
        assertFalse(p.isDefault)
        p.reset()
        assertTrue(p.isDefault)
    }

    @Test
    fun sourceThatWritesNothingStaysAtRest() {
        // 没有浮层 / 转场时的来源（如 depthFoldStack 的 sink / depth）什么都不写，页面必须保持直通。
        val source = LayerSource { _, _ -> }
        val p = LayerParams()
        p.width = 1080f
        p.height = 2400f
        source.compute(p, density = 2.75f)
        assertTrue(p.isDefault)
    }

    @Test
    fun sourceThatWritesATransformLeavesRest() {
        val source = LayerSource { p, density ->
            p.cameraDistance = 14f * density
            p.rotationY = -12f
        }
        val p = LayerParams()
        p.width = 1080f
        p.height = 2400f
        source.compute(p, density = 2.75f)
        assertFalse(p.isDefault)
    }

    @Test
    fun switchingBetweenDirectAndLayerDrawingRequestsARecordingInBothDirections() {
        val recording = DrawPhaseRecording()
        recording.didDraw(useLayer = false)
        assertTrue(recording.requestIfPathChanged(useLayer = true))
        assertFalse(recording.usesLayer)
        recording.didDraw(useLayer = true)
        assertTrue(recording.requestIfPathChanged(useLayer = false))
        assertTrue(recording.usesLayer)
        recording.didDraw(useLayer = false)
        assertTrue(recording.requestIfPathChanged(useLayer = true))
    }

    @Test
    fun updatesOnTheSameDrawingPathDoNotRequestAnotherRecording() {
        val recording = DrawPhaseRecording()
        recording.didDraw(useLayer = false)
        assertFalse(recording.requestIfPathChanged(useLayer = false))
        assertTrue(recording.requestIfPathChanged(useLayer = true))
        assertFalse(recording.requestIfPathChanged(useLayer = true))
        recording.didDraw(useLayer = true)
        repeat(3) { assertFalse(recording.requestIfPathChanged(useLayer = true)) }
        assertTrue(recording.requestIfPathChanged(useLayer = false))
        assertFalse(recording.requestIfPathChanged(useLayer = false))
        recording.didDraw(useLayer = false)
        assertFalse(recording.requestIfPathChanged(useLayer = false))
    }
}
