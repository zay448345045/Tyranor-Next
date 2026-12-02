package com.core.ethornell

import com.core.input.CanonicalKeys
import com.core.input.VirtualMouseSink

/**
 * Ethornell（BGI）宿主出口：把虚拟鼠标事件注入原生运行时。
 *
 * [EthornellInputSink] 本来就支持移动 / 左中右键 / 滚轮，这里主要做坐标与按键直通；
 * 滚轮把视图像素增量换算成约 40dp 一档的滚动量（具体手感待样本实测校准）。
 */
class EthornellVirtualMouseSink(
    private val input: () -> EthornellInputSink?,
    private val density: Float,
) : VirtualMouseSink {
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
        sink.wheel(delta / (WHEEL_NOTCH_DP * density))
    }

    override fun cancel() {
        input()?.releaseAll()
    }

    private companion object {
        const val WHEEL_NOTCH_DP = 40f
    }
}
