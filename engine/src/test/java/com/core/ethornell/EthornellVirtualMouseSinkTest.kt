package com.core.ethornell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** 虚拟鼠标到 Ethornell native 输入的翻译层：坐标直通、点击顺序、滚轮量化与 cancel 语义。 */
class EthornellVirtualMouseSinkTest {

    private fun runWithSink(
        density: Float = 2f,
        send: (EthornellVirtualMouseSink) -> Unit,
    ): List<EthornellSession.Input> {
        val inputs = Collections.synchronizedList(mutableListOf<EthornellSession.Input>())
        val drained = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val session = EthornellSession(1, object : EthornellSession.Backend {
            override fun create(): Long = 1
            override fun attach(h: Long, s: Any?, w: Int, height: Int, g: Long) {}
            override fun detach(h: Long, g: Long) {}
            override fun pause(h: Long, r: Int) {}
            override fun input(h: Long, input: EthornellSession.Input) {
                inputs.add(input)
            }
            override fun step(h: Long, now: Long) {}
            override fun poll(h: Long): EthornellSession.Event? = null
            override fun requestPayload(h: Long, id: Long): String? = null
            override fun respond(h: Long, id: Long, answer: Int, text: String?) {}
            override fun requestClose(h: Long) {
                drained.countDown()
            }
            override fun destroy(h: Long) {
                closed.countDown()
            }
        }, object : EthornellSession.Listener {
            override fun event(token: Long, event: EthornellSession.Event) {}
            override fun failed(token: Long) = fail("session failed")
            override fun closed(token: Long) {}
        }, Runnable { fail("fatal") })
        session.attach(Any(), 800, 600, 1)
        session.pause(1, false)
        session.pause(2, false)
        session.pause(4, false)
        try {
            val sink = EthornellVirtualMouseSink({ EthornellInputSink(session) }, density)
            send(sink)
            session.requestClose()
            assertTrue("session 未在限期内排空", drained.await(3, TimeUnit.SECONDS))
        } finally {
            session.close()
            assertTrue("session 未在限期内关闭", closed.await(3, TimeUnit.SECONDS))
        }
        return inputs.toList()
    }

    @Test
    fun moveSendsAbsolutePosition() {
        val inputs = runWithSink { it.move(100f, 200f) }
        val moves = inputs.filter { it.kind == EthornellSession.Input.MOVE }
        assertEquals(1, moves.size)
        assertEquals(100f, moves[0].x, 0.01f)
        assertEquals(200f, moves[0].y, 0.01f)
    }

    @Test
    fun clickSendsPositionThenLeftDownAndUp() {
        val inputs = runWithSink { it.click(10f, 20f) }
        val sequence = inputs.filter {
            it.kind == EthornellSession.Input.MOVE ||
                it.kind == EthornellSession.Input.DOWN ||
                it.kind == EthornellSession.Input.UP
        }
        assertEquals(3, sequence.size)
        assertEquals(EthornellSession.Input.MOVE, sequence[0].kind)
        assertEquals(EthornellSession.Input.DOWN, sequence[1].kind)
        assertEquals(1, sequence[1].code)
        assertEquals(EthornellSession.Input.UP, sequence[2].kind)
        assertEquals(1, sequence[2].code)
    }

    @Test
    fun rightClickSendsRightButton() {
        val inputs = runWithSink { it.rightClick(10f, 20f) }
        val buttons = inputs.filter {
            it.kind == EthornellSession.Input.DOWN || it.kind == EthornellSession.Input.UP
        }
        assertEquals(2, buttons.size)
        assertEquals(2, buttons[0].code)
        assertEquals(2, buttons[1].code)
    }

    @Test
    fun wheelQuantizesAtFortyDpPerNotchAndKeepsRemainder() {
        val inputs = runWithSink(density = 2f) { sink ->
            sink.wheel(79f, 0f, 0f)   // 不满 80px：不产生档位
            sink.wheel(1f, 0f, 0f)    // 凑满一档
            sink.wheel(-160f, 0f, 0f) // 向下两档
        }
        val wheels = inputs.filter { it.kind == EthornellSession.Input.WHEEL }
        assertEquals("1 档 + 2 档应逐档发送", 3, wheels.size)
        assertEquals(1f, wheels[0].value, 0.01f)
        assertEquals(-1f, wheels[1].value, 0.01f)
        assertEquals(-1f, wheels[2].value, 0.01f)
    }

    @Test
    fun cancelResetsWheelRemainder() {
        val inputs = runWithSink(density = 2f) { sink ->
            sink.wheel(79f, 0f, 0f) // 不足一档
            sink.cancel()
            sink.wheel(1f, 0f, 0f) // cancel 后不应与旧余数凑成整档
        }
        assertTrue(
            "cancel 应清空滚轮余数，避免跨手势补档",
            inputs.none { it.kind == EthornellSession.Input.WHEEL },
        )
    }

    @Test
    fun cancelSendsNoInput() {
        val inputs = runWithSink { it.cancel() }
        assertTrue(
            "cancel 不应发送全局 releaseAll（会误释放键盘/手柄按键）",
            inputs.none { it.kind == EthornellSession.Input.CANCEL },
        )
    }
}
