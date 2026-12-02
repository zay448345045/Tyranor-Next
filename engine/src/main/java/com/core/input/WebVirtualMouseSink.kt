package com.core.input

import java.util.Locale

/**
 * WebView 宿主出口：把虚拟鼠标事件转成 `window.__tnMouse.<op>(...)` 调用（坐标为 CSS 像素）。
 *
 * 与旧版 rpgmaker/tyrano 内联派发的字符串格式逐字一致（`%.1f`、NaN/Inf 防御为 0），
 * 保证 Web 系引擎行为不变。
 */
class WebVirtualMouseSink(
    private val density: Float,
    private val dispatch: (String) -> Unit,
) : VirtualMouseSink {
    override fun move(x: Float, y: Float) = send("move", x / density, y / density)

    override fun click(x: Float, y: Float) = send("click", x / density, y / density)

    override fun rightClick(x: Float, y: Float) = send("rclick", x / density, y / density)

    override fun wheel(delta: Float, x: Float, y: Float) =
        send("wheel", delta / density, x / density, y / density)

    override fun cancel() = send("cancel")

    private fun send(op: String, vararg args: Float) {
        val sb = StringBuilder("window.__tnMouse&&window.__tnMouse.").append(op).append('(')
        args.forEachIndexed { i, v ->
            if (i > 0) sb.append(',')
            val f = if (v.isNaN() || v.isInfinite()) 0f else v
            sb.append(String.format(Locale.US, "%.1f", f))
        }
        sb.append(')')
        // 与旧版一致：非 move 操作保留调试日志，便于排查 Web 系点击/滚轮。
        if (op != "move") {
            android.util.Log.d("TyranoMouse", "dispatch ${sb.substring(sb.indexOf('.') + 1)}")
        }
        dispatch(sb.toString())
    }
}
