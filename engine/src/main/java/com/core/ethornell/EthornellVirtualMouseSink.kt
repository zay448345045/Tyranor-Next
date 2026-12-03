package com.core.ethornell

import com.core.input.CanonicalKeys
import com.core.input.VirtualMouseSink

/**
 * Ethornell（BGI）宿主出口：把虚拟鼠标事件注入原生运行时。
 *
 * [EthornellInputSink] 本来就支持移动 / 左中右键 / 滚轮，这里主要做坐标与按键直通。
 * 滚轮按 40dp 一档量化并保留余数：native 只按 delta 的符号选择 MOUSE_WHEEL_UP/DOWN，
 * 不量化会把双指抖动放大成连续整档滚动。
 */
class EthornellVirtualMouseSink(
    private val input: () -> EthornellInputSink?,
    private val density: Float,
) : VirtualMouseSink {
    /** 尚未满一档的滚轮余数（视图像素）。 */
    private var wheelRemainder = 0f

    override fun move(x: Float, y: Float) {
        input()?.position(x, y)
    }

    override fun click(x: Float, y: Float) {
        val sink = input() ?: return
        sink.position(x, y)
        sink.send(CanonicalKeys.MOUSE_LEFT, true)
        sink.send(CanonicalKeys.MOUSE_LEFT, false)
    }

    override fun rightClick(x: Float, y: Float) {
        val sink = input() ?: return
        sink.position(x, y)
        sink.send(CanonicalKeys.MOUSE_RIGHT, true)
        sink.send(CanonicalKeys.MOUSE_RIGHT, false)
    }

    override fun wheel(delta: Float, x: Float, y: Float) {
        val sink = input() ?: return
        sink.position(x, y)
        val notch = WHEEL_NOTCH_DP * density
        wheelRemainder += delta
        var steps = 0
        while (wheelRemainder >= notch) {
            wheelRemainder -= notch
            steps++
        }
        while (wheelRemainder <= -notch) {
            wheelRemainder += notch
            steps--
        }
        if (steps != 0) {
            // native 普通滚轮路径只按 delta 的符号选择上/下；逐档发送才能让幅度生效。
            val sign = if (steps > 0) 1f else -1f
            val count = if (steps > 0) steps else -steps
            repeat(count) { sink.wheel(sign) }
        }
    }

    /**
     * 只清理自身累计状态；虚拟鼠标的 click/rightClick 都是原子 down+up，不会留下按住状态，
     * 因此不调用 [EthornellInputSink.releaseAll]，避免误释放键盘/手柄仍按住的键。
     */
    override fun cancel() {
        wheelRemainder = 0f
    }

    private companion object {
        const val WHEEL_NOTCH_DP = 40f
    }
}
