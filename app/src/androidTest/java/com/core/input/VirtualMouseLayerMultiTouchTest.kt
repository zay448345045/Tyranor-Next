package com.core.input

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Collections

/**
 * 用合成 [MotionEvent] 覆盖虚拟鼠标层（issue #147）的多指手势与点击派发，不依赖触摸硬件。
 *
 * 覆盖范围：单指快速点按 → 左键、单指拖动 → 光标移动、双指上下滑动 → 滚轮、
 * 双指快速点按 → 右键、真实鼠标事件放行。长按右键依赖 View 的延迟任务，需要真实窗口
 * （[View.postDelayed] 在未 attach 的 View 上只进队列不调度），相关用例通过
 * [ActivityScenario] 启动 [ComponentActivity] 宿主后挂载图层。
 */
@RunWith(AndroidJUnit4::class)
class VirtualMouseLayerMultiTouchTest {

    private class RecordingSink : VirtualMouseSink {
        val moves = Collections.synchronizedList(mutableListOf<FloatArray>())
        val clicks = Collections.synchronizedList(mutableListOf<FloatArray>())
        val rightClicks = Collections.synchronizedList(mutableListOf<FloatArray>())
        val wheels = Collections.synchronizedList(mutableListOf<FloatArray>())
        var cancels = 0

        override fun move(x: Float, y: Float) {
            moves += floatArrayOf(x, y)
        }

        override fun click(x: Float, y: Float) {
            clicks += floatArrayOf(x, y)
        }

        override fun rightClick(x: Float, y: Float) {
            rightClicks += floatArrayOf(x, y)
        }

        override fun wheel(delta: Float, x: Float, y: Float) {
            wheels += floatArrayOf(delta, x, y)
        }

        override fun cancel() {
            cancels++
        }
    }

    private val width = 1080
    private val height = 2400
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private companion object {
        /** 长按阈值 350ms，留出主线程调度余量。 */
        const val LONG_PRESS_WAIT_MS = 500L
    }

    private fun newLayer(sink: RecordingSink): VirtualMouseLayer {
        val context = instrumentation.targetContext
        val holder = arrayOfNulls<VirtualMouseLayer>(1)
        instrumentation.runOnMainSync {
            val layer = VirtualMouseLayer(context, sink, "vm-layer-test-${System.nanoTime()}")
            // 布局触发 onSizeChanged（手柄默认位置），随后开启光标模式。
            layer.layout(0, 0, width, height)
            layer.setActive(true)
            holder[0] = layer
        }
        return holder[0]!!
    }

    /**
     * 在真实窗口里挂载图层：未 attach 的 View 调用 [View.postDelayed] 只入队不调度，
     * 长按/节流等延迟任务不会执行。这里用 [ComponentActivity] 提供窗口。
     */
    private fun attachedLayer(block: (VirtualMouseLayer, RecordingSink) -> Unit) {
        val scenario = ActivityScenario.launch(ComponentActivity::class.java)
        try {
            lateinit var sink: RecordingSink
            lateinit var layer: VirtualMouseLayer
            scenario.onActivity { activity ->
                sink = RecordingSink()
                layer = VirtualMouseLayer(activity, sink, "vm-layer-test-${System.nanoTime()}")
                activity.addContentView(
                    layer,
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    ),
                )
                layer.setActive(true)
            }
            block(layer, sink)
        } finally {
            scenario.close()
        }
    }

    private fun dispatch(layer: VirtualMouseLayer, event: MotionEvent) {
        instrumentation.runOnMainSync { layer.dispatchTouchEvent(event) }
        event.recycle()
    }

    private fun pointer(id: Int, x: Float, y: Float): Pair<MotionEvent.PointerProperties, MotionEvent.PointerCoords> =
        MotionEvent.PointerProperties().apply {
            this.id = id
            toolType = MotionEvent.TOOL_TYPE_FINGER
        } to MotionEvent.PointerCoords().apply {
            this.x = x
            this.y = y
            pressure = 1f
            size = 1f
        }

    private fun event(
        downTime: Long,
        eventTime: Long,
        action: Int,
        vararg points: Pair<MotionEvent.PointerProperties, MotionEvent.PointerCoords>,
        actionIndex: Int = 0,
        source: Int = InputDevice.SOURCE_TOUCHSCREEN,
    ): MotionEvent {
        val indexed = if (action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_POINTER_UP) {
            action or (actionIndex shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        } else {
            action
        }
        return MotionEvent.obtain(
            downTime,
            eventTime,
            indexed,
            points.size,
            points.map { it.first }.toTypedArray(),
            points.map { it.second }.toTypedArray(),
            0,
            0,
            1f,
            1f,
            0,
            0,
            source,
            0,
        )
    }

    @Test
    fun singleFingerQuickTapEmitsLeftClickAtCursor() {
        val sink = RecordingSink()
        val layer = newLayer(sink)
        val down = SystemClock.uptimeMillis()
        dispatch(layer, event(down, down, MotionEvent.ACTION_DOWN, pointer(0, 900f, 1200f)))
        dispatch(layer, event(down, down + 40, MotionEvent.ACTION_UP, pointer(0, 900f, 1200f)))

        assertTrue("快速点按应派发一次左键", sink.clicks.size == 1)
        // 点击落点是光标位置（初始 0.5w/0.4h），不是手指位置。
        assertTrue(sink.clicks.single()[0] in width * 0.45f..width * 0.55f)
        assertTrue(sink.clicks.single()[1] in height * 0.35f..height * 0.45f)
    }

    @Test
    fun singleFingerDragMovesCursorRelativeToFinger() {
        val sink = RecordingSink()
        val layer = newLayer(sink)
        val initialCursorX = width * 0.5f
        val down = SystemClock.uptimeMillis()
        dispatch(layer, event(down, down, MotionEvent.ACTION_DOWN, pointer(0, 900f, 1200f)))
        // 第一段位移只用于跨过 touchSlop 切换为拖动态，之后才累积光标移动。
        dispatch(layer, event(down, down + 16, MotionEvent.ACTION_MOVE, pointer(0, 1000f, 1200f)))
        dispatch(layer, event(down, down + 32, MotionEvent.ACTION_MOVE, pointer(0, 1100f, 1200f)))
        dispatch(layer, event(down, down + 48, MotionEvent.ACTION_UP, pointer(0, 1100f, 1200f)))

        assertTrue("拖动应刷新光标位置", sink.moves.isNotEmpty())
        assertTrue("光标应向右移动", sink.moves.last()[0] > initialCursorX)
    }

    @Test
    fun twoFingerVerticalDragEmitsWheel() {
        val sink = RecordingSink()
        val layer = newLayer(sink)
        val down = SystemClock.uptimeMillis()
        dispatch(layer, event(down, down, MotionEvent.ACTION_DOWN, pointer(0, 900f, 1400f)))
        dispatch(
            layer,
            event(down, down + 16, MotionEvent.ACTION_POINTER_DOWN, pointer(0, 900f, 1400f), pointer(1, 800f, 1400f), actionIndex = 1),
        )
        // 双指整体上移 200px：中心 y 由 1400 → 1200（dy=-200，滚轮增量为正）。
        dispatch(
            layer,
            event(down, down + 32, MotionEvent.ACTION_MOVE, pointer(0, 900f, 1300f), pointer(1, 800f, 1300f)),
        )
        dispatch(
            layer,
            event(down, down + 48, MotionEvent.ACTION_MOVE, pointer(0, 900f, 1200f), pointer(1, 800f, 1200f)),
        )
        dispatch(
            layer,
            event(down, down + 64, MotionEvent.ACTION_POINTER_UP, pointer(0, 900f, 1200f), pointer(1, 800f, 1200f), actionIndex = 1),
        )
        dispatch(layer, event(down, down + 80, MotionEvent.ACTION_UP, pointer(0, 900f, 1200f)))

        assertTrue("双指上滑应派发非空滚轮增量", sink.wheels.isNotEmpty())
        assertTrue("向上滚动增量应为正", sink.wheels.sumOf { it[0].toDouble() } > 0.0)
    }

    @Test
    fun twoFingerQuickTapEmitsRightClick() {
        val sink = RecordingSink()
        val layer = newLayer(sink)
        val down = SystemClock.uptimeMillis()
        dispatch(layer, event(down, down, MotionEvent.ACTION_DOWN, pointer(0, 900f, 1200f)))
        dispatch(
            layer,
            event(down, down + 16, MotionEvent.ACTION_POINTER_DOWN, pointer(0, 900f, 1200f), pointer(1, 800f, 1200f), actionIndex = 1),
        )
        dispatch(
            layer,
            event(down, down + 48, MotionEvent.ACTION_POINTER_UP, pointer(0, 900f, 1200f), pointer(1, 800f, 1200f), actionIndex = 1),
        )
        dispatch(layer, event(down, down + 64, MotionEvent.ACTION_UP, pointer(0, 900f, 1200f)))

        assertTrue("双指快速点按应派发右键", sink.rightClicks.size == 1)
        assertTrue("双指点按不应误派发左键", sink.clicks.isEmpty())
    }

    @Test
    fun disablingMidGestureCancelsPendingPressAndSuppressesClick() {
        attachedLayer { layer, sink ->
            val down = SystemClock.uptimeMillis()
            val downEvent = event(down, down, MotionEvent.ACTION_DOWN, pointer(0, 900f, 1200f))

            // DOWN 与关闭放进同一批主线程任务：避免两次 runOnMainSync 之间被长按调度插队，
            // 在慢速 CI 上产生假失败。
            instrumentation.runOnMainSync {
                layer.dispatchTouchEvent(downEvent)
                layer.setActive(false)
            }
            downEvent.recycle()
            assertTrue("关闭光标应通知出口释放按压", sink.cancels >= 1)

            // 保持按下超过 350ms 长按阈值，给已排队的延迟任务执行机会：
            // 若 setActive(false) 未清理长按任务，这里会补发一次右键。
            Thread.sleep(LONG_PRESS_WAIT_MS)
            instrumentation.waitForIdleSync()
            assertTrue("关闭后不应补发右键", sink.rightClicks.isEmpty())

            dispatch(layer, event(down, down + 600, MotionEvent.ACTION_UP, pointer(0, 900f, 1200f)))
            assertTrue("关闭后不应再派发左键", sink.clicks.isEmpty())
        }
    }

    @Test
    fun longPressWhileActiveEmitsRightClickAfterThreshold() {
        attachedLayer { layer, sink ->
            val down = SystemClock.uptimeMillis()
            dispatch(layer, event(down, down, MotionEvent.ACTION_DOWN, pointer(0, 900f, 1200f)))

            // 对照：开启状态下保持按下超过 350ms，延迟任务应补发一次右键。
            Thread.sleep(LONG_PRESS_WAIT_MS)
            instrumentation.waitForIdleSync()
            assertEquals("长按应补发一次右键", 1, sink.rightClicks.size)

            dispatch(layer, event(down, down + 600, MotionEvent.ACTION_UP, pointer(0, 900f, 1200f)))
            assertTrue("长按右键后抬起不应再派发左键", sink.clicks.isEmpty())
        }
    }

    @Test
    fun realMouseEventsArePassedThroughToTheHost() {
        val sink = RecordingSink()
        val layer = newLayer(sink)
        val down = SystemClock.uptimeMillis()
        val mouse = event(down, down, MotionEvent.ACTION_DOWN, pointer(0, 900f, 1200f), source = InputDevice.SOURCE_MOUSE)
        var handled = true
        instrumentation.runOnMainSync { handled = layer.dispatchTouchEvent(mouse) }
        mouse.recycle()

        assertFalse("真实鼠标事件必须放行给宿主", handled)
        assertTrue("放行的鼠标事件不应产生虚拟光标动作", sink.clicks.isEmpty() && sink.wheels.isEmpty())
    }
}
