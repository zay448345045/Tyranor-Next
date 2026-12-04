package com.core.input

/**
 * 虚拟鼠标层的事件出口。
 *
 * 坐标为**视图像素**（与宿主的触摸坐标系一致）；[wheel] 的 delta 也是视图像素单位，
 * 由具体出口换算成目标运行时的滚动量。WebView 宿主用 [WebVirtualMouseSink] 转成
 * `window.__tnMouse.*` 调用；原生宿主直接注入鼠标事件。
 */
interface VirtualMouseSink {
    fun move(x: Float, y: Float)
    fun click(x: Float, y: Float)
    fun rightClick(x: Float, y: Float)
    fun wheel(delta: Float, x: Float, y: Float)
    fun cancel()
}
