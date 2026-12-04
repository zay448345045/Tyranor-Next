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

    /** 在同一主线程任务内派发多个事件：压缩真实时间间隔，避免墙钟阈值造成 flaky。 */
    private fun dispatchTogether(layer: VirtualMouseLayer, vararg events: MotionEvent) {
        instrumentation.runOnMainSync { events.forEach { layer.dispatchTouchEvent(it) } }
        events.forEach { it.recycle() }
    }

    /** 等待图层完成布局并让窗口尺寸/insets 稳定，避免 onSizeChanged 在拖动中清理待刷新任务。 */
    private fun awaitLayout(layer: VirtualMouseLayer) {
        val deadline = System.currentTimeMillis() + 2000
        while (layer.width <= 0 && System.currentTimeMillis() < deadline) {
            instrumentation.waitForIdleSync()
            Thread.sleep(10)
        }
        assertTrue("图层未在限期内完成布局", layer.width > 0)
        repeat(2) {
            instrumentation.waitForIdleSync()
            Thread.sleep(100)
        }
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
        // 同一任务内按下并抬起：真实间隔接近 0，避免慢速 CI 越过 350ms 阈值。
        dispatchTogether(
            layer,
            event(down, down, MotionEvent.ACTION_DOWN, pointer(0, 900f, 1200f)),
            event(down, down + 40, MotionEvent.ACTION_UP, pointer(0, 900f, 1200f)),
        )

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
        // 第二段 MOVE 的手指位移为 100px，光标按 CURSOR_SENS=1.5 相对移动 ≈150px。
        assertEquals("光标增量应为手指位移的 1.5 倍", 150f, sink.moves.last()[0] - initialCursorX, 20f)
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
        // 同一任务内完成双指点按：真实间隔接近 0，避免慢速 CI 越过 300ms 阈值。
        dispatchTogether(
            layer,
            event(down, down, MotionEvent.ACTION_DOWN, pointer(0, 900f, 1200f)),
            event(down, down + 16, MotionEvent.ACTION_POINTER_DOWN, pointer(0, 900f, 1200f), pointer(1, 800f, 1200f), actionIndex = 1),
            event(down, down + 48, MotionEvent.ACTION_POINTER_UP, pointer(0, 900f, 1200f), pointer(1, 800f, 1200f), actionIndex = 1),
            event(down, down + 64, MotionEvent.ACTION_UP, pointer(0, 900f, 1200f)),
        )

        assertTrue("双指快速点按应派发右键", sink.rightClicks.size == 1)
        assertTrue("双指点按不应误派发左键", sink.clicks.isEmpty())
        assertTrue("双指点按不应误派发滚轮", sink.wheels.isEmpty())
    }

    @Test
    fun disablingMidGestureCancelsPendingPressAndSuppressesClick() {
        attachedLayer { layer, sink ->
            awaitLayout(layer)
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
            awaitLayout(layer)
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

    @Test
    fun threeFingerGestureReleasesPointerStateForNextTouch() {
        val sink = RecordingSink()
        val layer = newLayer(sink)
        val down = SystemClock.uptimeMillis()
        // 整段三指序列放进同一主线程任务：右键判定依赖 300ms 墙钟，压缩真实间隔避免 flaky。
        dispatchTogether(
            layer,
            event(down, down, MotionEvent.ACTION_DOWN, pointer(0, 900f, 1200f)),
            event(down, down + 16, MotionEvent.ACTION_POINTER_DOWN, pointer(0, 900f, 1200f), pointer(1, 800f, 1200f), actionIndex = 1),
            event(
                down, down + 32, MotionEvent.ACTION_POINTER_DOWN,
                pointer(0, 900f, 1200f), pointer(1, 800f, 1200f), pointer(2, 700f, 1200f),
                actionIndex = 2,
            ),
            // 依次抬起 A、B，最后抬起未跟踪的 C：状态必须复位，否则 pid1 永久残留。
            event(
                down, down + 48, MotionEvent.ACTION_POINTER_UP,
                pointer(0, 900f, 1200f), pointer(1, 800f, 1200f), pointer(2, 700f, 1200f),
                actionIndex = 0,
            ),
            event(
                down, down + 64, MotionEvent.ACTION_POINTER_UP,
                pointer(1, 800f, 1200f), pointer(2, 700f, 1200f),
                actionIndex = 0,
            ),
            event(down, down + 80, MotionEvent.ACTION_UP, pointer(2, 700f, 1200f)),
        )

        // 旧手势（双指快速抬起）应产生一次右键，且不误发左键。
        assertEquals("旧手势应产生一次右键", 1, sink.rightClicks.size)
        assertTrue("旧手势不应误发左键", sink.clicks.isEmpty())

        // 新触摸应恢复正常：能再次产生左键，而不是被残留 pid1 整体放行。
        val t = SystemClock.uptimeMillis()
        dispatchTogether(
            layer,
            event(t, t, MotionEvent.ACTION_DOWN, pointer(0, 900f, 1200f)),
            event(t, t + 40, MotionEvent.ACTION_UP, pointer(0, 900f, 1200f)),
        )
        assertEquals("三指结束后新触摸应恢复左键", 1, sink.clicks.size)
    }

    @Test
    fun twoFingerSubSlopJitterEmitsRightClickWithoutWheel() {
        val sink = RecordingSink()
        val layer = newLayer(sink)
        val down = SystemClock.uptimeMillis()
        // 整段同任务：右键判定依赖 300ms 墙钟，压缩真实间隔避免 flaky。
        dispatchTogether(
            layer,
            event(down, down, MotionEvent.ACTION_DOWN, pointer(0, 900f, 1200f)),
            event(down, down + 16, MotionEvent.ACTION_POINTER_DOWN, pointer(0, 900f, 1200f), pointer(1, 800f, 1200f), actionIndex = 1),
            // 质心只抖动 1px：不应被当成滚轮，抬起时按双指快速点按处理。
            event(down, down + 32, MotionEvent.ACTION_MOVE, pointer(0, 900f, 1201f), pointer(1, 800f, 1201f)),
            event(down, down + 64, MotionEvent.ACTION_POINTER_UP, pointer(0, 900f, 1201f), pointer(1, 800f, 1201f), actionIndex = 1),
            event(down, down + 80, MotionEvent.ACTION_UP, pointer(0, 900f, 1201f)),
        )

        assertTrue("子 slop 抖动不应产生滚轮", sink.wheels.isEmpty())
        assertEquals("双指快速点按应发右键", 1, sink.rightClicks.size)
    }

    @Test
    fun cancelClearsPendingMove() {
        attachedLayer { layer, sink ->
            awaitLayout(layer)
            val down = SystemClock.uptimeMillis()
            // DOWN → 第一次 MOVE 跨 slop 转 DRAG → 第二次 MOVE 写入 pendingX 并排 16ms 刷新。
            // 事件与 CANCEL 在同一主线程任务内，确保取消时确有 pending move。
            val downEv = event(down, down, MotionEvent.ACTION_DOWN, pointer(0, 900f, 1200f))
            val move1 = event(down, down + 8, MotionEvent.ACTION_MOVE, pointer(0, 1000f, 1200f))
            val move2 = event(down, down + 16, MotionEvent.ACTION_MOVE, pointer(0, 1100f, 1200f))
            val cancelEv = event(down, down + 24, MotionEvent.ACTION_CANCEL, pointer(0, 1100f, 1200f))
            instrumentation.runOnMainSync {
                layer.dispatchTouchEvent(downEv)
                layer.dispatchTouchEvent(move1)
                layer.dispatchTouchEvent(move2)
                layer.dispatchTouchEvent(cancelEv)
            }
            downEv.recycle(); move1.recycle(); move2.recycle(); cancelEv.recycle()
            val movesAfterCancel = sink.moves.size
            Thread.sleep(50)
            instrumentation.waitForIdleSync()
            assertEquals("CANCEL 后不应补发 move", movesAfterCancel, sink.moves.size)

            // CANCEL 后新点按的 UP 会走 flushNow：若 pendingX 未清，会带出陈旧 move。
            val t = SystemClock.uptimeMillis()
            dispatchTogether(
                layer,
                event(t, t, MotionEvent.ACTION_DOWN, pointer(0, 900f, 1200f)),
                event(t, t + 40, MotionEvent.ACTION_UP, pointer(0, 900f, 1200f)),
            )
            assertEquals("CANCEL 后新点按不应带出陈旧 move", movesAfterCancel, sink.moves.size)
        }
    }

    @Test
    fun cancelClearsPendingWheel() {
        attachedLayer { layer, sink ->
            awaitLayout(layer)
            val down = SystemClock.uptimeMillis()
            val downEv = event(down, down, MotionEvent.ACTION_DOWN, pointer(0, 900f, 1200f))
            val pointerDownEv = event(
                down, down + 8, MotionEvent.ACTION_POINTER_DOWN,
                pointer(0, 900f, 1200f), pointer(1, 800f, 1200f), actionIndex = 1,
            )
            // 双指上移 100px（超过 slop）产生待提交滚轮。
            val moveEv = event(
                down, down + 16, MotionEvent.ACTION_MOVE,
                pointer(0, 900f, 1100f), pointer(1, 800f, 1100f),
            )
            val cancelEv = event(
                down, down + 24, MotionEvent.ACTION_CANCEL,
                pointer(0, 900f, 1100f), pointer(1, 800f, 1100f),
            )
            instrumentation.runOnMainSync {
                layer.dispatchTouchEvent(downEv)
                layer.dispatchTouchEvent(pointerDownEv)
                layer.dispatchTouchEvent(moveEv)
                layer.dispatchTouchEvent(cancelEv)
            }
            downEv.recycle(); pointerDownEv.recycle(); moveEv.recycle(); cancelEv.recycle()
            val wheelsAfterCancel = sink.wheels.size
            Thread.sleep(50)
            instrumentation.waitForIdleSync()
            assertEquals("CANCEL 后不应补发 wheel", wheelsAfterCancel, sink.wheels.size)

            // 新点按 UP 的 flushNow 不应带出陈旧滚轮。
            val t = SystemClock.uptimeMillis()
            dispatchTogether(
                layer,
                event(t, t, MotionEvent.ACTION_DOWN, pointer(0, 900f, 1200f)),
                event(t, t + 40, MotionEvent.ACTION_UP, pointer(0, 900f, 1200f)),
            )
            assertEquals("CANCEL 后新点按不应带出陈旧 wheel", wheelsAfterCancel, sink.wheels.size)
        }
    }

    @Test
    fun pendingMoveFlushesWithoutUp() {
        attachedLayer { layer, sink ->
            awaitLayout(layer)
            val baseline = sink.moves.size
            val down = SystemClock.uptimeMillis()
            val downEv = event(down, down, MotionEvent.ACTION_DOWN, pointer(0, 900f, 1200f))
            val move1 = event(down, down + 8, MotionEvent.ACTION_MOVE, pointer(0, 1000f, 1200f))
            val move2 = event(down, down + 16, MotionEvent.ACTION_MOVE, pointer(0, 1050f, 1200f))
            instrumentation.runOnMainSync {
                layer.dispatchTouchEvent(downEv)
                layer.dispatchTouchEvent(move1)
                layer.dispatchTouchEvent(move2)
            }
            downEv.recycle(); move1.recycle(); move2.recycle()
            assertEquals("同一任务内不应同步派发 move", baseline, sink.moves.size)
            Thread.sleep(50)
            instrumentation.waitForIdleSync()
            assertEquals("16ms 刷新应在没有 UP 时合并派发一次 move", baseline + 1, sink.moves.size)
        }
    }

    @Test
    fun firstLayoutAfterActivateSyncsCursorToCenter() {
        attachedLayer { layer, sink ->
            awaitLayout(layer)
            assertTrue("首次布局后应同步光标位置", sink.moves.isNotEmpty())
            assertTrue("不应出现 (0,0) 的瞬时位置", sink.moves.none { it[0] == 0f && it[1] == 0f })
            val last = sink.moves.last()
            assertTrue("应同步到光标位置", last[0] > 0f && last[1] > 0f)
        }
    }

    @Test
    fun tappingHandleTogglesCursorMode() {
        val sink = RecordingSink()
        val layer = newLayer(sink)
        // 默认手柄位置 0.055w / 0.48h（1080x2400 布局下约 59,1152）。
        val down = SystemClock.uptimeMillis()
        dispatch(layer, event(down, down, MotionEvent.ACTION_DOWN, pointer(0, 59f, 1152f)))
        dispatch(layer, event(down, down + 40, MotionEvent.ACTION_UP, pointer(0, 59f, 1152f)))
        assertFalse("单击手柄应关闭光标模式", layer.isActive)
    }

    @Test
    fun customDefaultHandlePositionIsUsed() {
        val sink = RecordingSink()
        val context = instrumentation.targetContext
        val holder = arrayOfNulls<VirtualMouseLayer>(1)
        instrumentation.runOnMainSync {
            val layer = VirtualMouseLayer(context, sink, "vm-layer-test-${System.nanoTime()}", 0.5f, 0.48f)
            layer.layout(0, 0, width, height)
            layer.setActive(true)
            holder[0] = layer
        }
        val layer = holder[0]!!
        val down = SystemClock.uptimeMillis()
        dispatchTogether(
            layer,
            event(down, down, MotionEvent.ACTION_DOWN, pointer(0, 540f, 1152f)),
            event(down, down + 40, MotionEvent.ACTION_UP, pointer(0, 540f, 1152f)),
        )
        assertFalse("自定义默认位置的手柄应可单击切换", layer.isActive)
    }

    @Test
    fun syncCursorIsNoOpWhenInactive() {
        attachedLayer { layer, sink ->
            awaitLayout(layer)
            instrumentation.runOnMainSync { layer.setActive(false) }
            val before = sink.moves.size
            instrumentation.runOnMainSync { layer.syncCursor() }
            assertEquals("关闭时光标同步应为 no-op", before, sink.moves.size)
        }
    }

    @Test
    fun sizeChangeResetsGestureAndAllowsNextTouch() {
        val sink = RecordingSink()
        val layer = newLayer(sink)
        val down = SystemClock.uptimeMillis()
        val downEv = event(down, down, MotionEvent.ACTION_DOWN, pointer(0, 900f, 1200f))
        val upEv = event(down, down + 40, MotionEvent.ACTION_UP, pointer(0, 900f, 1200f))
        instrumentation.runOnMainSync {
            layer.dispatchTouchEvent(downEv)
            // 模拟旋转：尺寸变化触发 onSizeChanged，应清理进行中的手势。
            layer.layout(0, 0, 720, 1600)
            layer.dispatchTouchEvent(upEv)
        }
        downEv.recycle(); upEv.recycle()
        assertTrue("旋转后旧手势不应补发左键", sink.clicks.isEmpty())

        val t = SystemClock.uptimeMillis()
        dispatchTogether(
            layer,
            event(t, t, MotionEvent.ACTION_DOWN, pointer(0, 300f, 800f)),
            event(t, t + 40, MotionEvent.ACTION_UP, pointer(0, 300f, 800f)),
        )
        assertEquals("旋转后新触摸应恢复正常", 1, sink.clicks.size)
    }

    @Test
    fun slowTwoFingerDragAccumulatesWheelWithoutRightClick() {
        val sink = RecordingSink()
        val layer = newLayer(sink)
        val down = SystemClock.uptimeMillis()
        dispatch(layer, event(down, down, MotionEvent.ACTION_DOWN, pointer(0, 900f, 1400f)))
        dispatch(
            layer,
            event(down, down + 8, MotionEvent.ACTION_POINTER_DOWN, pointer(0, 900f, 1400f), pointer(1, 800f, 1400f), actionIndex = 1),
        )
        // 每帧质心仅上移 8px（低于 slop），10 帧累计 80px（超过 slop）：应判定为滚动而非点按。
        for (i in 1..10) {
            val y = 1400f - i * 8f
            dispatch(
                layer,
                event(down, down + 16 + i * 4L, MotionEvent.ACTION_MOVE, pointer(0, 900f, y), pointer(1, 800f, y)),
            )
        }
        dispatch(
            layer,
            event(down, down + 80, MotionEvent.ACTION_POINTER_UP, pointer(0, 900f, 1320f), pointer(1, 800f, 1320f), actionIndex = 1),
        )
        dispatch(layer, event(down, down + 96, MotionEvent.ACTION_UP, pointer(0, 900f, 1320f)))

        assertTrue("慢速双指拖动应产生滚轮", sink.wheels.isNotEmpty())
        assertTrue("慢速拖动不应误判为右键", sink.rightClicks.isEmpty())
    }

    @Test
    fun syncCursorEmitsCurrentPosition() {
        attachedLayer { layer, sink ->
            awaitLayout(layer)
            val before = sink.moves.size
            instrumentation.runOnMainSync { layer.syncCursor() }
            assertEquals("syncCursor 应补发一次位置", before + 1, sink.moves.size)
        }
    }

    @Test
    fun resetClearsPendingAndCancels() {
        attachedLayer { layer, sink ->
            awaitLayout(layer)
            val before = sink.moves.size
            val down = SystemClock.uptimeMillis()
            val downEv = event(down, down, MotionEvent.ACTION_DOWN, pointer(0, 900f, 1200f))
            val move1 = event(down, down + 8, MotionEvent.ACTION_MOVE, pointer(0, 1000f, 1200f))
            val move2 = event(down, down + 16, MotionEvent.ACTION_MOVE, pointer(0, 1100f, 1200f))
            instrumentation.runOnMainSync {
                layer.dispatchTouchEvent(downEv)
                layer.dispatchTouchEvent(move1)
                layer.dispatchTouchEvent(move2)
                layer.reset()
            }
            downEv.recycle(); move1.recycle(); move2.recycle()
            assertTrue("reset 应通知出口取消", sink.cancels >= 1)
            Thread.sleep(50)
            instrumentation.waitForIdleSync()
            assertEquals("reset 后不应补发 move", before, sink.moves.size)
        }
    }

    @Test
    fun dragMovesAreCoalescedByFlushThrottle() {
        attachedLayer { layer, sink ->
            awaitLayout(layer)
            val baseline = sink.moves.size
            val down = SystemClock.uptimeMillis()
            val events = mutableListOf<MotionEvent>()
            events += event(down, down, MotionEvent.ACTION_DOWN, pointer(0, 900f, 1200f))
            for (i in 1..10) {
                events += event(down, down + i * 2L, MotionEvent.ACTION_MOVE, pointer(0, 900f + i * 10f, 1200f))
            }
            instrumentation.runOnMainSync { events.forEach { layer.dispatchTouchEvent(it) } }
            events.forEach { it.recycle() }
            assertEquals("同一任务内不应同步派发 move", baseline, sink.moves.size)
            Thread.sleep(50)
            instrumentation.waitForIdleSync()
            assertEquals("10 次 MOVE 应合并为一次刷新", baseline + 1, sink.moves.size)
            // 最终坐标应反映最后一次 MOVE（向右累计），可识别移动丢失。
            assertTrue("刷新后的坐标应反映最后一次移动", sink.moves.last()[0] > layer.width * 0.5f)
            assertTrue("坐标不应超出累计位移范围", sink.moves.last()[0] < layer.width * 0.5f + 200f)
        }
    }
}
