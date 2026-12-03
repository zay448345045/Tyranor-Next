package com.core.input

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration

/**
 * 通用虚拟鼠标层（触摸驱动的浮动光标 + 手势，原 RPG Maker/Tyrano 实现在 issue #25 引入）。
 *
 * 手势语义：
 *  - 手柄：可拖动悬浮圆钮，单击切换光标模式，位置持久化。
 *  - 光标模式：
 *      单指拖动        → 相对移动光标（Wine 式，hover 跟随）
 *      单指快速点按    → 左键点击
 *      双指上下滑动    → 滚轮
 *      单指长按 350ms  → 右键点击
 *      双指快速点按    → 右键点击
 *  - 光标关闭时除手柄区域一律放行（触屏零干扰）。
 *
 * 事件经 [VirtualMouseSink] 出口派发（视图像素；move/wheel 按 ~16ms 批量刷新）。
 * 真实鼠标（[InputDevice.SOURCE_MOUSE]）一律放行给宿主，不与虚拟光标争抢。
 */
class VirtualMouseLayer @JvmOverloads constructor(
    context: Context,
    private val sink: VirtualMouseSink,
    prefsName: String = PREFS_NAME,
    private val defaultHandleNx: Float = 0.055f,
    private val defaultHandleNy: Float = 0.48f,
) : View(context) {

    private companion object {
        const val LONG_PRESS_MS = 350L
        const val TWO_FINGER_TAP_MS = 300L
        const val WHEEL_SENS = 4.0f
        const val CURSOR_SENS = 1.5f
        const val FLUSH_INTERVAL_MS = 16L
        const val HANDLE_RADIUS_DP = 23f
        const val CURSOR_SCALE_DP = 1.2f
        const val PREFS_NAME = "tyrano_virtual_mouse"
        const val KEY_HANDLE_X = "handle_nx"
        const val KEY_HANDLE_Y = "handle_ny"
        const val TAG = "VirtualMouse"

        // 手势状态机
        const val STATE_IDLE = 0      // 无手势
        const val STATE_HANDLE = 1    // 操作手柄
        const val STATE_PENDING = 2   // 单指按下未超 slop（等长按/点按判定）
        const val STATE_DRAG = 3      // 单指拖动光标
        const val STATE_WHEEL = 4     // 双指滚动
        const val STATE_COOLDOWN = 5  // 多指手势结束后的收尾（忽略剩余手指直至全部抬起）
        const val STATE_CONSUMED = 6  // 已触发右键，忽略本手势剩余部分
    }

    private val density = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    /** 手柄圆钮半径（px） */
    private val handleR = HANDLE_RADIUS_DP * density

    // ---- 手柄 / 光标位置（px；光标存归一化值防旋转丢位） ----
    private var hx = -1f
    private var hy = -1f
    private var active = false
    private var cnx = 0.5f
    private var cny = 0.4f

    // ---- 手势状态 ----
    private var state = STATE_IDLE
    private var pid1 = -1            // 主指（单指手势 / 双指中的第一指）
    private var pid2 = -1            // 第二指（双指滚动）
    private var p1x = 0f; private var p1y = 0f
    private var p2x = 0f; private var p2y = 0f
    private var lastCx = 0f; private var lastCy = 0f // 双指质心
    private var wheelStartX = 0f; private var wheelStartY = 0f // 双指滚轮起始质心（判定 moved）
    private var sx = 0f; private var sy = 0f
    private var moved = false
    private var handleDrag = false
    private var hox = 0f; private var hoy = 0f
    private var downAt = 0L
    private var twoFingerAt = 0L

    // ---- 合成事件批量刷新（视图像素） ----
    private var pendingX = Float.NaN
    private var pendingY = 0f
    private var pendingWheelDelta = 0f
    private var flushPosted = false

    // ---- 画笔 ----
    private val handleFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val handleStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density
        color = 0x73FFFFFF
    }
    private val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.8f * density
        color = Color.WHITE
        strokeCap = Paint.Cap.ROUND
    }
    private val cursorShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val cursorFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val cursorStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density * 0.9f
        color = 0xE6141414.toInt()
        strokeJoin = Paint.Join.ROUND
    }
    private val cursorPath = Path()
    private val glyphRect = RectF()

    private val longPressRunnable = Runnable {
        // 单指长按 = 右键（一次性消费，忽略本手势剩余部分）
        if (state == STATE_PENDING && !moved) {
            state = STATE_CONSUMED
            invalidate()
            sink.rightClick(cursorX(), cursorY())
        }
    }
    private val flushRunnable = Runnable {
        flushPosted = false
        flushNow()
    }

    /** 光标模式是否开启（手柄的开启/关闭状态）。 */
    val isActive: Boolean get() = active

    /** 切换光标模式；宿主菜单可调用。 */
    fun setActive(on: Boolean) {
        if (active == on) return
        active = on
        android.util.Log.i(TAG, "virtual mouse " + if (on) "ON" else "OFF")
        if (on) {
            // 未布局（width/height 为 0）时不要发送 (0,0)：等 onSizeChanged 补发居中位置。
            if (width > 0 && height > 0) {
                pendingX = cursorX()
                pendingY = cursorY()
                flushNow()
            }
        } else {
            // 关闭时先取消进行中的手势与长按任务，再按出口契约释放按压：
            // 否则按下后 350ms 内关闭，长按回调不检查 active，仍会补发一次右键。
            cancelGesture()
            sink.cancel()
        }
        invalidate()
    }

    fun toggleActive() = setActive(!active)

    private fun cursorX(): Float = cnx * width

    private fun cursorY(): Float = cny * height

    /** 清除手势状态与延迟任务；不调用 sink，需要释放按压的调用方自行补 sink.cancel()。 */
    private fun cancelGesture() {
        removeCallbacks(longPressRunnable)
        removeCallbacks(flushRunnable)
        flushPosted = false
        state = STATE_IDLE
        pid1 = -1
        pid2 = -1
        pendingX = Float.NaN
        pendingWheelDelta = 0f
    }

    /** 页面重载 / 退后台时复位手势，但保留光标开关与位置。 */
    fun reset() {
        cancelGesture()
        sink.cancel()
        invalidate()
    }

    /** 重新向出口同步一次当前光标位置（surface 重建 / 后台恢复后使用）。 */
    fun syncCursor() {
        if (!active || width <= 0 || height <= 0) return
        pendingX = cursorX()
        pendingY = cursorY()
        flushNow()
    }

    // ============================================================ 绘制

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        if (w <= 0 || h <= 0) return
        if (hx < 0f) {
            hx = prefs.getFloat(KEY_HANDLE_X, defaultHandleNx) * w
            // 默认位置由宿主指定：Web 宿主沿用 0.055/0.48；Ethornell 避开虚拟按键 FAB。
            hy = prefs.getFloat(KEY_HANDLE_Y, defaultHandleNy) * h
        }
        // 极窄布局（宽/高小于手柄直径）时保证 coerceIn 的区间有效。
        val maxX = (w - handleR).coerceAtLeast(handleR)
        val maxY = (h - handleR).coerceAtLeast(handleR)
        if (ow > 0 && oh > 0 && (w != ow || h != oh)) {
            // 屏幕旋转后尺寸变化：先按旧尺寸归一化，再按新尺寸夹取，保持相对位置。
            hx = (hx / ow * w).coerceIn(handleR, maxX)
            hy = (hy / oh * h).coerceIn(handleR, maxY)
            cancelGesture()
            cnx = 0.5f
            cny = 0.5f
            if (active) {
                pendingX = cursorX()
                pendingY = cursorY()
                flushNow()
            }
        } else {
            hx = hx.coerceIn(handleR, maxX)
            hy = hy.coerceIn(handleR, maxY)
            // 首次布局（ow/oh 为 0）：setActive(true) 可能发生在 width=0 时被跳过，
            // 这里补发一次光标位置，避免 native 侧停留在 (0,0)。
            if (active && pendingX.isNaN()) {
                pendingX = cursorX()
                pendingY = cursorY()
                flushNow()
            }
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        drawHandle(canvas)
        if (active) drawCursor(canvas)
    }

    private fun drawHandle(canvas: Canvas) {
        handleFill.color = if (active) 0x73469AFF.toInt() else 0x29FFFFFF
        canvas.drawCircle(hx, hy, handleR, handleFill)
        canvas.drawCircle(hx, hy, handleR, handleStroke)
        // 简笔鼠标轮廓：圆角矩形机身 + 中线 + 左键分界
        val bw = handleR * 0.78f
        val bh = handleR * 1.18f
        glyphRect.set(hx - bw / 2f, hy - bh / 2f, hx + bw / 2f, hy + bh / 2f)
        canvas.drawRoundRect(glyphRect, bw / 2.6f, bw / 2.6f, glyphPaint)
        canvas.drawLine(hx, hy - bh / 2f + glyphPaint.strokeWidth, hx, hy - bh * 0.08f, glyphPaint)
        canvas.drawLine(glyphRect.left, hy - bh * 0.08f, glyphRect.right, hy - bh * 0.08f, glyphPaint)
    }

    /** 标准指针箭头：竖直左缘 + 内凹缺口 + 甩尾，滚轮态填充黄色。 */
    private fun drawCursor(canvas: Canvas) {
        val x = cnx * width
        val y = cny * height
        val s = CURSOR_SCALE_DP * density
        cursorPath.rewind()
        cursorPath.moveTo(x, y)                 // 尖端
        cursorPath.lineTo(x, y + 13.6f * s)     // 左缘（竖直）
        cursorPath.lineTo(x + 3.3f * s, y + 10.6f * s)   // 内凹
        cursorPath.lineTo(x + 5.6f * s, y + 15.8f * s)   // 尾部外缘
        cursorPath.lineTo(x + 7.7f * s, y + 14.8f * s)   // 尾部内缘
        cursorPath.lineTo(x + 5.6f * s, y + 9.9f * s)    // 尾根
        cursorPath.lineTo(x + 10.3f * s, y + 9.6f * s)   // 右侧倒钩
        cursorPath.close()
        canvas.save()
        canvas.translate(0.9f * density, 1.5f * density)
        cursorShadow.color = 0x59000000
        canvas.drawPath(cursorPath, cursorShadow)
        canvas.restore()
        cursorFill.color = if (state == STATE_WHEEL) 0xFFFFD34D.toInt() else Color.WHITE
        canvas.drawPath(cursorPath, cursorFill)
        canvas.drawPath(cursorPath, cursorStroke)
    }

    // ============================================================ 触控

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        // 真实鼠标交给宿主自己的鼠标通道，虚拟光标不参与。
        if (event.isFromSource(InputDevice.SOURCE_MOUSE)) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (pid1 != -1) return false
                pid1 = event.getPointerId(0)
                p1x = event.x; sx = event.x
                p1y = event.y; sy = event.y
                lastCx = p1x; lastCy = p1y
                moved = false
                handleDrag = false
                downAt = System.currentTimeMillis()
                if (inHandle(event.x, event.y)) {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    state = STATE_HANDLE
                    hox = event.x - hx
                    hoy = event.y - hy
                    return true
                }
                if (!active) {
                    pid1 = -1
                    return false // 放行给宿主：触屏模式零干扰
                }
                parent?.requestDisallowInterceptTouchEvent(true)
                state = STATE_PENDING
                postDelayed(longPressRunnable, LONG_PRESS_MS)
                return true
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                if (state == STATE_PENDING || state == STATE_DRAG) {
                    // 第二指落下 → 进入双指滚轮态（取消长按/点按判定）
                    if (pid2 == -1 && event.pointerCount >= 2) {
                        removeCallbacks(longPressRunnable)
                        pid2 = event.getPointerId(event.actionIndex)
                        updatePointer(event, pid1)
                        updatePointer(event, pid2)
                        lastCx = (p1x + p2x) / 2f
                        lastCy = (p1y + p2y) / 2f
                        wheelStartX = lastCx
                        wheelStartY = lastCy
                        twoFingerAt = System.currentTimeMillis()
                        state = STATE_WHEEL
                        invalidate()
                        return true
                    }
                }
                return true // 其余情况：多出的手指一律吞掉
            }

            MotionEvent.ACTION_MOVE -> {
                updatePointer(event, pid1)
                updatePointer(event, pid2)
                when (state) {
                    STATE_HANDLE -> {
                        if (Math.hypot((p1x - sx).toDouble(), (p1y - sy).toDouble()) > touchSlop) handleDrag = true
                        if (handleDrag) {
                            hx = (p1x - hox).coerceIn(handleR, width - handleR)
                            hy = (p1y - hoy).coerceIn(handleR, height - handleR)
                            invalidate()
                        }
                    }
                    STATE_PENDING -> {
                        if (!moved && Math.hypot((p1x - sx).toDouble(), (p1y - sy).toDouble()) > touchSlop) {
                            moved = true
                            removeCallbacks(longPressRunnable)
                            state = STATE_DRAG
                            invalidate()
                        }
                    }
                    STATE_DRAG -> {
                        cnx = (cnx + (p1x - lastCx) * CURSOR_SENS / width).coerceIn(0f, 1f)
                        cny = (cny + (p1y - lastCy) * CURSOR_SENS / height).coerceIn(0f, 1f)
                        pendingX = cursorX()
                        pendingY = cursorY()
                        scheduleFlush()
                        invalidate()
                    }
                    STATE_WHEEL -> {
                        val cxNow = (p1x + p2x) / 2f
                        val cyNow = (p1y + p2y) / 2f
                        val dy = cyNow - lastCy
                        // 用相对起始质心的累计位移判定拖动，避免慢速/高刷下逐帧位移小于 slop
                        // 被误判为双指点按。
                        if (!moved && Math.hypot((cxNow - wheelStartX).toDouble(), (cyNow - wheelStartY).toDouble()) > touchSlop) {
                            moved = true
                        }
                        // 未越过 slop 前不累加滚轮，避免双指抖动被当成滚轮档位。
                        if (moved) pendingWheelDelta += -dy * WHEEL_SENS
                        scheduleFlush()
                    }
                }
                lastCx = p1x; lastCy = p1y
                if (pid2 != -1) { lastCx = (p1x + p2x) / 2f; lastCy = (p1y + p2y) / 2f }
                return true
            }

            MotionEvent.ACTION_POINTER_UP -> {
                val upId = event.getPointerId(event.actionIndex)
                when {
                    state == STATE_WHEEL && (upId == pid1 || upId == pid2) -> {
                        flushNow()
                        // 双指快速点按（几乎未移动）= 右键
                        if (!moved && System.currentTimeMillis() - twoFingerAt < TWO_FINGER_TAP_MS) {
                            sink.rightClick(cursorX(), cursorY())
                        }
                        state = STATE_COOLDOWN
                        if (upId == pid2) pid2 = -1 else pid1 = pid2.also { pid2 = -1 }
                    }
                    state == STATE_COOLDOWN && (upId == pid1 || upId == pid2) -> {
                        // 收尾阶段：逐指清除，最后的 ACTION_UP 统一复位。
                        if (upId == pid1) pid1 = -1 else pid2 = -1
                    }
                    upId == pid1 -> finishSinglePointerGesture()
                    upId == pid2 -> pid2 = -1
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val upId = event.getPointerId(event.actionIndex)
                val tracked = upId == pid1 || upId == pid2
                removeCallbacks(longPressRunnable)
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    val quick = tracked && !moved && state == STATE_PENDING &&
                        System.currentTimeMillis() - downAt < LONG_PRESS_MS
                    if (tracked && state == STATE_HANDLE && !handleDrag) {
                        setActive(!active)
                    } else if (quick && active) {
                        flushNow()
                        sink.click(cursorX(), cursorY())
                    } else if (tracked && active) {
                        flushNow() // 拖动/滚轮收尾：立即派发剩余增量，不等 16ms 队列
                    }
                    if (tracked && state == STATE_HANDLE && handleDrag) {
                        prefs.edit()
                            .putFloat(KEY_HANDLE_X, hx / width)
                            .putFloat(KEY_HANDLE_Y, hy / height)
                            .apply()
                    }
                }
                // ACTION_UP 必然是最后一个指针抬起，ACTION_CANCEL 表示系统取消：
                // 两种情况都无条件复位，避免未跟踪指针（第三指等）导致 pid1 永久残留、
                // 后续触摸被整体放行；CANCEL 同时清掉待刷新 move/wheel。
                cancelGesture()
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun updatePointer(event: MotionEvent, id: Int) {
        val idx = event.findPointerIndex(id)
        if (idx < 0) return
        if (id == pid1) { p1x = event.getX(idx); p1y = event.getY(idx) }
        else if (id == pid2) { p2x = event.getX(idx); p2y = event.getY(idx) }
    }

    /** 单指/手柄手势中途抬起主指：收尾位移、保存手柄位置并复位状态。 */
    private fun finishSinglePointerGesture() {
        removeCallbacks(longPressRunnable)
        if (state == STATE_DRAG) flushNow()
        if (state == STATE_HANDLE && handleDrag) {
            prefs.edit()
                .putFloat(KEY_HANDLE_X, hx / width)
                .putFloat(KEY_HANDLE_Y, hy / height)
                .apply()
        }
        cancelGesture()
        invalidate()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(longPressRunnable)
        removeCallbacks(flushRunnable)
        super.onDetachedFromWindow()
    }

    // ============================================================ 事件派发

    private fun scheduleFlush() {
        if (flushPosted) return
        flushPosted = true
        postDelayed(flushRunnable, FLUSH_INTERVAL_MS)
    }

    private fun flushNow() {
        if (!java.lang.Float.isNaN(pendingX)) {
            sink.move(pendingX, pendingY)
            pendingX = Float.NaN
        }
        if (pendingWheelDelta != 0f) {
            sink.wheel(pendingWheelDelta, cursorX(), cursorY())
            pendingWheelDelta = 0f
        }
    }

    private fun inHandle(x: Float, y: Float): Boolean =
        Math.hypot((x - hx).toDouble(), (y - hy).toDouble()) <= handleR + 6f * density
}
