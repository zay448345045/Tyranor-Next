package com.core.input

import org.junit.Assert.assertEquals
import org.junit.Test

/** WebView 出口的字符串协议：与旧版内联派发逐字一致（CSS 像素、`%.1f`、NaN/Inf 归零）。 */
class WebVirtualMouseSinkTest {
    private val sent = mutableListOf<String>()
    private val sink = WebVirtualMouseSink(2.0f) { sent += it }

    @Test
    fun moveConvertsViewPixelsToCssPixels() {
        sink.move(100f, 200f)
        assertEquals("window.__tnMouse&&window.__tnMouse.move(50.0,100.0)", sent.single())
    }

    @Test
    fun clickAndRightClickCarryCursorPosition() {
        sink.click(20f, 40f)
        sink.rightClick(60f, 80f)
        assertEquals("window.__tnMouse&&window.__tnMouse.click(10.0,20.0)", sent[0])
        assertEquals("window.__tnMouse&&window.__tnMouse.rclick(30.0,40.0)", sent[1])
    }

    @Test
    fun wheelScalesDeltaAndPosition() {
        sink.wheel(80f, 20f, 40f)
        assertEquals("window.__tnMouse&&window.__tnMouse.wheel(40.0,10.0,20.0)", sent.single())
    }

    @Test
    fun cancelHasNoArguments() {
        sink.cancel()
        assertEquals("window.__tnMouse&&window.__tnMouse.cancel()", sent.single())
    }

    @Test
    fun nonFiniteValuesFallBackToZero() {
        sink.move(Float.NaN, Float.POSITIVE_INFINITY)
        assertEquals("window.__tnMouse&&window.__tnMouse.move(0.0,0.0)", sent.single())
    }
}
