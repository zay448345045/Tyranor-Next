package com.tyranor.next.ui.game

import com.tyranor.next.core.game.notes.CoverFrame
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 书笺图片里封面的取景：默认与原先的居中偏上一致，拖动跟手、缩放夹在范围里，换模板（宽高比）露出的仍是同一块。 */
class NotesCoverFrameTest {

    @Test
    fun defaultFrameMatchesTheOldTopBiasedCrop() {
        // 1000×1400 的竖图裁成正方形：框高 1000，上边留 400×0.3 = 120
        val box = cropBox(1000, 1400, 1f, null)
        assertEquals(0f, box[0], 0.5f)
        assertEquals(120f, box[1], 0.5f)
        assertEquals(1000f, box[2], 0.5f)
        assertEquals(1120f, box[3], 0.5f)
        // 横图裁成竖框：横向居中
        val wide = cropBox(1600, 900, 0.75f, null)
        assertEquals(800f, (wide[0] + wide[2]) / 2f, 0.5f)
    }

    @Test
    fun draggingMovesThePictureWithTheFinger() {
        // 往下拖：画面跟着往下走，看到的是更上面的部分（框中心往上挪）
        val start = defaultCoverFrame(1000, 1400, 1f)
        val moved = panCoverFrame(null, 1000, 1400, 500f, 500f, dx = 0f, dy = 50f, zoomBy = 1f)
        assertTrue(moved.cy < start.cy)
        // 框高 1000 源像素画在 500 卡片像素里：手指挪 50 → 框挪 100 源像素（上方只剩 120，不会撞边）
        assertEquals(start.cy * 1400 - 100f, moved.cy * 1400, 0.5f)
    }

    @Test
    fun zoomShrinksTheVisibleAreaAndIsClamped() {
        val zoomed = panCoverFrame(null, 1000, 1400, 500f, 500f, 0f, 0f, zoomBy = 2f)
        assertEquals(2f, zoomed.zoom, 0.001f)
        val box = cropBox(1000, 1400, 1f, zoomed)
        assertEquals(500f, box[2] - box[0], 0.5f)
        assertEquals(CoverFrame.MAX_ZOOM, panCoverFrame(zoomed, 1000, 1400, 500f, 500f, 0f, 0f, 10f).zoom, 0.001f)
        assertEquals(1f, panCoverFrame(zoomed, 1000, 1400, 500f, 500f, 0f, 0f, 0.1f).zoom, 0.001f)
    }

    @Test
    fun theFrameNeverLeavesThePicture() {
        val far = panCoverFrame(null, 1000, 1400, 500f, 500f, dx = -99999f, dy = 99999f, zoomBy = 1f)
        val box = cropBox(1000, 1400, 1f, far)
        assertTrue(box[0] >= -0.5f && box[2] <= 1000.5f)
        assertTrue(box[1] >= -0.5f && box[3] <= 1400.5f)
        assertEquals(0f, box[1], 0.5f)
    }

    @Test
    fun frameRoundTripsAndRejectsGarbage() {
        val frame = CoverFrame(2.5f, 0.3f, 0.7f)
        assertEquals(frame, CoverFrame.decode(JSONObject(frame.encode().toString())))
        assertNull(CoverFrame.decode(JSONObject("""{"zoom":"x"}""")))
        assertEquals(CoverFrame(CoverFrame.MAX_ZOOM, 1f, 0f), CoverFrame.decode(JSONObject("""{"zoom":9,"cx":3,"cy":-1}""")))
    }
}
