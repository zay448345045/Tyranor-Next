package com.tyranor.next.ui.game

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.text.Layout
import android.text.SpannableString
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.LeadingMarginSpan
import com.tyranor.next.core.game.notes.NotesCardOptions
import com.tyranor.next.theme.NotesCardInks
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.random.Random

private const val W = NotesCard.CARD_WIDTH.toFloat()

/** 按行分页的成品版式共用的一页：装第几行到第几行、正文从多高开始、这一张多高。 */
private class FlowPage(val index: Int, val lines: IntRange, val top: Float, val height: Float, val last: Boolean)

// ================================================================================================
// 对白：封面是游戏画面，正文装在 ADV 对话框里
// ================================================================================================

/**
 * 对白：封面当作游戏画面铺满上半张（没印封面时是封面的柔焦色雾），右上角一排游戏里的快捷菜单，左上角「书笺 · 引擎」；
 * 书名压在画面下沿，上面几枚数据胶囊；下面一个半透明的 ADV 对话框装正文，左上角伸出名牌（署名，没填就是「书笺」），
 * 正文最后一行末尾一个点缀色的 ▼（像在等你点下一句）；框里右下角写作日期与印章，框外是页脚。
 */
internal class DialogueNotesCard(
    assets: NotesCardAssets,
    content: NotesCardContent,
    strings: NotesCardStrings,
    options: NotesCardOptions,
    locale: Locale,
) : NotesCard(assets, content, strings, options, locale) {
    private val accent = accentColor(dark = true)
    private val night = 0xFF0A0A11.toInt()
    private val boxLeft = 44f
    private val boxRight = W - 44f
    private val padX = 62f
    private val bodyPaint = textPaint(regular, 37f * textScale, withAlpha(Color.WHITE, 0.94f)).apply {
        letterSpacing = 0.03f
        setShadowLayer(4f, 0f, 1.5f, 0x80000000.toInt())
    }
    private val layout = bodyLayout(body, bodyPaint, (boxRight - boxLeft - padX * 2).roundToInt(), 1.86f)
    private val sceneFirst = if (assets.cover != null) 1200f else 860f
    private val sceneCont = 400f
    private val titlePaint = textPaint(bold, 66f, Color.WHITE).apply { setShadowLayer(20f, 0f, 4f, 0xB0000000.toInt()) }
    private val originalPaint = textPaint(regular, 30f, withAlpha(Color.WHITE, 0.82f)).apply { setShadowLayer(10f, 0f, 2f, 0x99000000.toInt()) }
    private val smallPaint = textPaint(regular, 23f, withAlpha(Color.WHITE, 0.56f)).apply { letterSpacing = 0.1f }
    private val datePaint = textPaint(regular, 25f, withAlpha(Color.WHITE, 0.62f)).apply { letterSpacing = 0.12f }
    private val closing = if (options.seal || options.written) 132f else 0f

    private fun boxTop(first: Boolean) = (if (first) sceneFirst else sceneCont) - BOX_OVERLAP

    private val pages: List<FlowPage>
    override val shownChars: Int?

    init {
        val (ranges, shown) = paginate(
            layout,
            capacity = { i -> PAGE_MAX - (boxTop(i == 0) + TEXT_TOP) - BOX_BOTTOM - FOOTER },
            closing = closing,
            slack = PAGE_SLACK,
        )
        shownChars = shown
        pages = ranges.mapIndexed { i, r ->
            val top = boxTop(i == 0) + TEXT_TOP
            val last = i == ranges.lastIndex
            val bodyHeight = layout.getLineBottom(r.last) - layout.getLineTop(r.first).toFloat()
            val note = if (last && shown != null) 60f else 0f
            FlowPage(i, r, top, top + bodyHeight + (if (last) closing + note else 0f) + BOX_BOTTOM + FOOTER, last)
        }
    }

    override val pageCount: Int get() = pages.size
    override fun pageHeight(index: Int): Int = pages[index].height.roundToInt()

    override fun drawPage(canvas: Canvas, index: Int) {
        val page = pages[index]
        val h = page.height
        val first = index == 0
        val scene = if (first) sceneFirst else sceneCont
        // 底：柔焦的封面压暗，往下越来越深
        canvas.drawColor(night)
        drawSoft(canvas, RectF(0f, 0f, W, h), saturation = 1.25f, brightness = 0.55f)
        canvas.drawRect(0f, 0f, W, h, Paint().apply {
            shader = LinearGradient(0f, 0f, 0f, h, withAlpha(night, 0.15f), withAlpha(night, 0.78f), Shader.TileMode.CLAMP)
        })
        // 画面
        val picture = cover
        if (picture != null || assets.soft == null) {
            val layer = canvas.saveLayer(0f, 0f, W, scene, null)
            if (picture != null) {
                drawCropped(canvas, picture, RectF(0f, 0f, W, scene))
            } else {
                canvas.drawRect(0f, 0f, W, scene, Paint().apply {
                    shader = LinearGradient(0f, 0f, W, scene, toneOf(accent, 0.4f, 0.7f, 0.5f), night, Shader.TileMode.CLAMP)
                })
            }
            canvas.drawRect(0f, 0f, W, scene, Paint().apply {
                shader = LinearGradient(
                    0f, 0f, 0f, scene,
                    intArrayOf(Color.BLACK, Color.BLACK, Color.TRANSPARENT),
                    floatArrayOf(0f, 0.45f, 1f),
                    Shader.TileMode.CLAMP,
                )
                xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            })
            canvas.restoreToCount(layer)
        }
        val fadeTop = scene * 0.45f
        canvas.drawRect(0f, fadeTop, W, h, Paint().apply {
            shader = LinearGradient(
                0f, fadeTop, 0f, h,
                intArrayOf(withAlpha(night, 0f), withAlpha(night, 0.5f), withAlpha(night, 0.5f)),
                floatArrayOf(0f, ((scene - fadeTop) / (h - fadeTop)).coerceIn(0.01f, 0.99f), 1f),
                Shader.TileMode.CLAMP,
            )
        })
        canvas.drawRect(0f, 0f, W, 260f, Paint().apply {
            shader = LinearGradient(0f, 0f, 0f, 260f, 0x8C000000.toInt(), 0x00000000, Shader.TileMode.CLAMP)
        })
        noise(canvas, 0f, 0f, W, h, 0.03f)
        drawTopBar(canvas, first)
        if (first) drawTitleBlock(canvas, boxTop(true)) else drawContinuedTitle(canvas, boxTop(false))
        val boxBottom = h - FOOTER
        drawBox(canvas, RectF(boxLeft, boxTop(first), boxRight, boxBottom))
        drawNameplate(canvas, boxTop(first))
        drawLines(canvas, layout, page.lines.first, page.lines.last, boxLeft + padX, page.top)
        val lineTop = layout.getLineTop(page.lines.first).toFloat()
        if (page.last) {
            // ▼：等你点下一句
            val baseline = page.top + layout.getLineBaseline(page.lines.last) - lineTop
            val lineRight = boxLeft + padX + layout.getLineRight(page.lines.last)
            val x = min(lineRight + 26f, boxRight - padX + 4f)
            val tri = Path().apply {
                moveTo(x - 12f, baseline - 22f)
                lineTo(x + 12f, baseline - 22f)
                lineTo(x, baseline - 4f)
                close()
            }
            canvas.drawPath(tri, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = accent
                setShadowLayer(10f, 0f, 0f, withAlpha(accent, 0.8f))
            })
            var y = page.top + layout.getLineBottom(page.lines.last) - lineTop
            shownChars?.let {
                drawCentered(canvas, truncationNote(it), W / 2f, y + 44f, smallPaint)
                y += 60f
            }
            if (closing > 0f) {
                val rowMid = y + closing / 2f + 8f
                canvas.drawLine(boxLeft + padX, y + 18f, boxRight - padX, y + 18f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = withAlpha(Color.WHITE, 0.1f)
                    strokeWidth = 1.2f
                })
                if (options.written) canvas.drawText(writtenText(), boxLeft + padX, rowMid + 9f, datePaint)
                if (options.seal) seal(canvas, boxRight - padX - SEAL / 2f, rowMid, SEAL, -6f, NotesCardInks.SealOnDark, night)
            }
        }
        // 页脚
        val credits = credits()
        if (credits.isNotEmpty()) drawCentered(canvas, ellipsize(credits, smallPaint, W - 160f), W / 2f, boxBottom + 76f, smallPaint)
        if (pages.size > 1) drawCentered(canvas, "${index + 1} / ${pages.size}", W / 2f, boxBottom + 116f, smallPaint)
    }

    /** 左上「书笺 · 引擎」，右上一排游戏里的快捷菜单。 */
    private fun drawTopBar(canvas: Canvas, first: Boolean) {
        val label = textPaint(regular, 24f, withAlpha(Color.WHITE, 0.88f)).apply {
            letterSpacing = 0.3f
            setShadowLayer(8f, 0f, 2f, 0x99000000.toInt())
        }
        canvas.drawCircle(66f, 88f, 6f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent })
        canvas.drawText(labelText(first), 86f, 97f, label)
        val items = strings.menu
        if (items.isEmpty()) return
        val menu = textPaint(bold, 21f, withAlpha(Color.WHITE, 0.78f)).apply { letterSpacing = 0.18f }
        val gap = 30f
        val widths = items.map { menu.measureText(it) }
        val pillW = widths.sum() + gap * (items.size - 1) + 56f
        val right = W - 44f
        val pill = RectF(right - pillW, 54f, right, 110f)
        canvas.drawRoundRect(pill, 28f, 28f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x52000000 })
        canvas.drawRoundRect(pill, 28f, 28f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.2f
            color = withAlpha(Color.WHITE, 0.2f)
        })
        var x = pill.left + 28f
        items.forEachIndexed { i, item ->
            canvas.drawText(item, x, pill.centerY() + 8f, menu)
            x += widths[i] + gap
            if (i < items.lastIndex) {
                canvas.drawCircle(x - gap / 2f, pill.centerY(), 2.2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(Color.WHITE, 0.4f) })
            }
        }
    }

    /** 首页：书名（压在画面下沿）、原名与几枚数据胶囊，底边落在对话框上方。 */
    private fun drawTitleBlock(canvas: Canvas, boxTop: Float) {
        val width = (W - 144f).roundToInt()
        val title = staticLayout(content.title, titlePaint, width, maxLines = 2)
        val original = originalText()?.let { staticLayout(it, originalPaint, width, maxLines = 1) }
        val pillsH = if (stats.isEmpty()) 0f else 58f + 22f
        val blockH = title.height + (original?.let { it.height + 10f } ?: 0f) + pillsH
        var y = boxTop - 70f - blockH
        drawLayout(canvas, title, 72f, y)
        y += title.height
        original?.let {
            y += 10f
            drawLayout(canvas, it, 72f, y)
            y += it.height
        }
        if (stats.isEmpty()) return
        y += 22f
        var x = 72f
        val value = textPaint(bold, 26f, Color.WHITE)
        val name = textPaint(regular, 22f, withAlpha(Color.WHITE, 0.72f))
        for ((label, v) in stats) {
            val w = name.measureText(label) + 12f + value.measureText(v) + 52f
            if (x + w > W - 60f) break
            val pill = RectF(x, y, x + w, y + 58f)
            canvas.drawRoundRect(pill, 29f, 29f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x66000000 })
            canvas.drawRoundRect(pill, 29f, 29f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.2f
                color = withAlpha(Color.WHITE, 0.2f)
            })
            canvas.drawText(label, x + 26f, pill.centerY() + 8f, name)
            canvas.drawText(v, x + 26f + name.measureText(label) + 12f, pill.centerY() + 9f, value)
            x += w + 14f
        }
    }

    private fun drawContinuedTitle(canvas: Canvas, boxTop: Float) {
        val title = staticLayout(content.title, textPaint(bold, 40f, Color.WHITE).apply { setShadowLayer(14f, 0f, 3f, 0xA0000000.toInt()) }, (W - 144f).roundToInt(), maxLines = 1)
        drawLayout(canvas, title, 72f, boxTop - 74f - title.height)
    }

    /** 对话框：深色半透明、细描边、内一圈更淡的线，上沿一道点缀色的光。 */
    private fun drawBox(canvas: Canvas, box: RectF) {
        canvas.drawRoundRect(box, RADIUS, RADIUS, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(night, 0.8f)
            setShadowLayer(46f, 0f, 18f, 0xA0000000.toInt())
        })
        canvas.drawRoundRect(box, RADIUS, RADIUS, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, box.top, 0f, box.bottom, withAlpha(accent, 0.14f), withAlpha(accent, 0f), Shader.TileMode.CLAMP)
        })
        canvas.drawRoundRect(box, RADIUS, RADIUS, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = withAlpha(Color.WHITE, 0.22f)
        })
        val inner = RectF(box.left + 11f, box.top + 11f, box.right - 11f, box.bottom - 11f)
        canvas.drawRoundRect(inner, RADIUS - 10f, RADIUS - 10f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.1f
            color = withAlpha(Color.WHITE, 0.08f)
        })
        canvas.drawLine(box.left + 260f, box.top + 1.5f, box.right - 60f, box.top + 1.5f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeWidth = 2.2f
            shader = LinearGradient(box.left + 260f, 0f, box.right - 60f, 0f, withAlpha(accent, 0.9f), withAlpha(accent, 0f), Shader.TileMode.CLAMP)
        })
        val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(accent, 0.7f) }
        diamondAt(canvas, box.right - 34f, box.bottom - 34f, 5f, dot)
    }

    /** 名牌：伸出对话框上沿，点缀色渐变底、白字（署名，没填就是「书笺」）。 */
    private fun drawNameplate(canvas: Canvas, boxTop: Float) {
        val name = signature?.takeIf { options.signOff } ?: strings.brand
        val paint = textPaint(bold, 33f, Color.WHITE).apply { letterSpacing = 0.12f }
        val w = paint.measureText(name) + 76f
        val plate = RectF(boxLeft + 40f, boxTop - 34f, boxLeft + 40f + w, boxTop + 34f)
        canvas.drawRoundRect(plate, 18f, 18f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(plate.left, 0f, plate.right, 0f, toneOf(accent, 0.45f, 0.8f, 0.86f), toneOf(accent, 0.5f, 0.85f, 0.5f), Shader.TileMode.CLAMP)
            setShadowLayer(18f, 0f, 6f, 0x80000000.toInt())
        })
        canvas.drawRoundRect(plate, 18f, 18f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.5f
            color = withAlpha(Color.WHITE, 0.4f)
        })
        drawCentered(canvas, name, plate.centerX(), plate.centerY() + 12f, paint)
    }

    private companion object {
        const val BOX_OVERLAP = 150f
        const val TEXT_TOP = 92f
        const val BOX_BOTTOM = 64f
        const val FOOTER = 160f
        const val RADIUS = 30f
        const val SEAL = 100f
    }
}

// ================================================================================================
// 琉璃：封面的色雾上一张毛玻璃卡片
// ================================================================================================

/**
 * 琉璃：模糊的封面提饱和铺底，再撒几团取自封面三个区域主色的柔光（没有封面时按点缀色转几个色相），
 * 正中一张大圆角的毛玻璃卡片（半透明白、左上高光、渐变描边、柔和投影）；卡片里圆角封面、书名、数据胶囊、正文与落款。
 */
internal class FrostNotesCard(
    assets: NotesCardAssets,
    content: NotesCardContent,
    strings: NotesCardStrings,
    options: NotesCardOptions,
    locale: Locale,
) : NotesCard(assets, content, strings, options, locale) {
    private val accent = accentColor(dark = false)
    private val ink = 0xFF1F1B24.toInt()
    private val inkSoft = 0xFF6F6876.toInt()
    private val cardLeft = 60f
    private val cardRight = W - 60f
    private val pad = 62f
    private val textLeft = cardLeft + pad
    private val textWidth = cardRight - cardLeft - pad * 2
    private val bodyPaint = textPaint(regular, 37f * textScale, 0xFF2B2730.toInt()).apply { letterSpacing = 0.02f }
    private val layout = bodyLayout(body, bodyPaint, textWidth.roundToInt(), 1.86f)
    private val titlePaint = textPaint(bold, 52f, ink)
    private val labelPaint = textPaint(bold, 23f, accent).apply { letterSpacing = 0.3f }
    private val smallPaint = textPaint(regular, 22f, inkSoft).apply { letterSpacing = 0.06f }
    private val closingH = closingHeight()

    private val pages: List<FlowPage>
    override val shownChars: Int?

    init {
        val firstTop = header(null, first = true)
        val contTop = header(null, first = false)
        val (ranges, shown) = paginate(
            layout,
            capacity = { i -> PAGE_MAX - (if (i == 0) firstTop else contTop) - CARD_FOOTER - OUTER_BOTTOM },
            closing = closingH,
            slack = PAGE_SLACK,
        )
        shownChars = shown
        pages = ranges.mapIndexed { i, r ->
            val top = if (i == 0) firstTop else contTop
            val last = i == ranges.lastIndex
            val bodyHeight = layout.getLineBottom(r.last) - layout.getLineTop(r.first).toFloat()
            val note = if (last && shown != null) 60f else 0f
            FlowPage(i, r, top, top + bodyHeight + (if (last) closingH + note else 0f) + CARD_FOOTER + OUTER_BOTTOM, last)
        }
    }

    override val pageCount: Int get() = pages.size
    override fun pageHeight(index: Int): Int = pages[index].height.roundToInt()

    private fun closingHeight(): Float {
        var t = 0f
        if (options.signOff && signature != null) t += 50f
        if (options.written) t += 38f
        val h = max(t, if (options.seal) 112f else 0f)
        return if (h > 0f) h + 44f else 0f
    }

    override fun drawPage(canvas: Canvas, index: Int) {
        val page = pages[index]
        val h = page.height
        drawBackdrop(canvas, h)
        val card = RectF(cardLeft, if (index == 0) CARD_TOP else CARD_TOP_CONT, cardRight, h - OUTER_BOTTOM)
        drawGlass(canvas, card)
        header(canvas, first = index == 0)
        drawLines(canvas, layout, page.lines.first, page.lines.last, textLeft, page.top)
        var y = page.top + layout.getLineBottom(page.lines.last) - layout.getLineTop(page.lines.first)
        if (page.last) {
            shownChars?.let {
                drawCentered(canvas, truncationNote(it), W / 2f, y + 44f, smallPaint)
                y += 60f
            }
            drawClosing(canvas, y)
        }
        val footTop = card.bottom - CARD_FOOTER + 30f
        canvas.drawLine(textLeft, footTop, cardRight - pad, footTop, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(ink, 0.08f)
            strokeWidth = 1.5f
        })
        val credits = credits()
        if (credits.isNotEmpty()) canvas.drawText(ellipsize(credits, smallPaint, textWidth - 120f), textLeft, footTop + 54f, smallPaint)
        if (pages.size > 1) drawRight(canvas, "${index + 1} / ${pages.size}", cardRight - pad, footTop + 54f, smallPaint)
    }

    private fun drawBackdrop(canvas: Canvas, h: Float) {
        val blobs = assets.colors.ifEmpty {
            val hsv = FloatArray(3)
            Color.colorToHSV(accent, hsv)
            listOf(-38f, 24f, 70f).map { d -> Color.HSVToColor(floatArrayOf((hsv[0] + d + 360f) % 360f, 0.45f, 0.9f)) }
        }
        if (!drawSoft(canvas, RectF(0f, 0f, W, h), saturation = 1.6f, brightness = 1.05f)) {
            canvas.drawRect(0f, 0f, W, h, Paint().apply {
                shader = LinearGradient(0f, 0f, W, h, blobs[0], blobs.getOrElse(1) { blobs[0] }, Shader.TileMode.CLAMP)
            })
        }
        val spots = listOf(0.12f to 0.08f, 0.92f to 0.32f, 0.28f to 0.86f)
        val spotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        spots.forEachIndexed { i, (fx, fy) ->
            val color = blobs[i % blobs.size]
            val x = W * fx
            val y = h * fy
            val r = W * 0.78f
            spotPaint.shader = RadialGradient(x, y, r, withAlpha(color, 0.62f), withAlpha(color, 0f), Shader.TileMode.CLAMP)
            canvas.drawCircle(x, y, r, spotPaint)
        }
        canvas.drawRect(0f, 0f, W, h, Paint().apply { color = 0x14FFFFFF })
        noise(canvas, 0f, 0f, W, h, 0.045f)
    }

    /** 毛玻璃：投影 → 半透明白（上亮下略暗）→ 左上高光 → 渐变描边。 */
    private fun drawGlass(canvas: Canvas, card: RectF) {
        canvas.drawRoundRect(card, RADIUS, RADIUS, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x55FFFFFF
            setShadowLayer(80f, 0f, 34f, 0x38000000)
        })
        canvas.drawRoundRect(card, RADIUS, RADIUS, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, card.top, 0f, card.bottom, 0xC2FFFFFF.toInt(), 0xA8FFFFFF.toInt(), Shader.TileMode.CLAMP)
        })
        canvas.save()
        canvas.clipPath(Path().apply { addRoundRect(card, RADIUS, RADIUS, Path.Direction.CW) })
        canvas.drawCircle(card.left + 80f, card.top + 40f, 620f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(card.left + 80f, card.top + 40f, 620f, 0x66FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP)
        })
        canvas.restore()
        canvas.drawRoundRect(card, RADIUS, RADIUS, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.6f
            shader = LinearGradient(card.left, card.top, card.right, card.bottom, 0xF2FFFFFF.toInt(), 0x40FFFFFF, Shader.TileMode.CLAMP)
        })
    }

    /** 卡片里的书名栏；[canvas] 为 null 时只量高度。返回正文起点。 */
    private fun header(canvas: Canvas?, first: Boolean): Float {
        val top = (if (first) CARD_TOP else CARD_TOP_CONT) + pad
        val thumb = cover
        if (!first) {
            val tw = 66f
            val th = tw / COVER_ASPECT
            val left = textLeft + if (thumb != null) tw + 26f else 0f
            val title = staticLayout(content.title, textPaint(bold, 32f, ink), (cardRight - pad - left).roundToInt(), maxLines = 2)
            val blockH = max(th.takeIf { thumb != null } ?: 0f, 23f + 16f + title.height)
            if (canvas != null) {
                thumb?.let { roundedCover(canvas, it, RectF(textLeft, top, textLeft + tw, top + th), 14f) }
                val ty = top + (blockH - (23f + 16f + title.height)) / 2f
                canvas.drawText(labelText(false), left, ty + 23f, labelPaint)
                drawLayout(canvas, title, left, ty + 23f + 16f)
            }
            return top + blockH + 46f
        }
        val tw = 220f
        val th = tw / COVER_ASPECT
        val left = textLeft + if (thumb != null) tw + 40f else 0f
        val width = (cardRight - pad - left).roundToInt()
        val title = staticLayout(content.title, titlePaint, width, maxLines = 3)
        val original = originalText()?.let { staticLayout(it, textPaint(regular, 28f, inkSoft), width, maxLines = 2) }
        val textH = 23f + 26f + title.height + (original?.let { it.height + 12f } ?: 0f)
        val blockH = max(textH, if (thumb != null) th else 0f)
        if (canvas != null) {
            thumb?.let { roundedCover(canvas, it, RectF(textLeft, top, textLeft + tw, top + th), 28f) }
            val ty = top + (blockH - textH) / 2f
            canvas.drawText(labelText(true), left, ty + 23f, labelPaint)
            drawLayout(canvas, title, left, ty + 23f + 26f)
            original?.let { drawLayout(canvas, it, left, ty + 23f + 26f + title.height + 12f) }
        }
        var y = top + blockH + 40f
        if (stats.isNotEmpty()) y = chips(canvas, y) + 34f
        canvas?.let {
            val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = withAlpha(ink, 0.1f)
                strokeWidth = 1.5f
            }
            it.drawLine(textLeft, y, W / 2f - 18f, y, line)
            it.drawLine(W / 2f + 18f, y, cardRight - pad, y, line)
            it.drawCircle(W / 2f, y, 5f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(accent, 0.7f) })
        }
        return y + 52f
    }

    /** 数据胶囊：点缀色淡底，数值加粗、标签次要色；放不下就换一行。返回下沿。 */
    private fun chips(canvas: Canvas?, top: Float): Float {
        val value = textPaint(bold, 30f, accent)
        val name = textPaint(regular, 23f, inkSoft)
        var x = textLeft
        var y = top
        for ((label, v) in stats) {
            val w = value.measureText(v) + 12f + name.measureText(label) + 52f
            if (x + w > cardRight - pad && x > textLeft) {
                x = textLeft
                y += 64f + 14f
            }
            if (canvas != null) {
                val pill = RectF(x, y, x + w, y + 64f)
                canvas.drawRoundRect(pill, 32f, 32f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(accent, 0.12f) })
                canvas.drawText(v, x + 26f, pill.centerY() + 11f, value)
                canvas.drawText(label, x + 26f + value.measureText(v) + 12f, pill.centerY() + 8f, name)
            }
            x += w + 14f
        }
        return y + 64f
    }

    private fun drawClosing(canvas: Canvas, top: Float) {
        if (closingH <= 0f) return
        val right = cardRight - pad
        val textRight = right - if (options.seal) 132f else 0f
        var y = top + 44f
        if (options.signOff && signature != null) {
            drawRight(canvas, "——  $signature", textRight, y + 34f, textPaint(bold, 32f, ink).apply { letterSpacing = 0.06f })
            y += 50f
        }
        if (options.written) {
            drawRight(canvas, writtenText(), textRight, y + 28f, smallPaint)
            y += 38f
        }
        if (options.seal) seal(canvas, right - 52f, top + 44f + (closingH - 44f) / 2f, 104f, -6f, NotesCardInks.Seal, 0xFFFFFFFF.toInt())
    }

    private fun roundedCover(canvas: Canvas, bitmap: Bitmap, rect: RectF, radius: Float) {
        canvas.drawRoundRect(rect, radius, radius, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            setShadowLayer(30f, 0f, 14f, 0x40000000)
        })
        canvas.save()
        canvas.clipPath(Path().apply { addRoundRect(rect, radius, radius, Path.Direction.CW) })
        drawCropped(canvas, bitmap, rect, shape = CardCoverShape.Rounded(radius))
        canvas.restore()
        canvas.drawRoundRect(rect, radius, radius, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = 0x66FFFFFF
        })
    }

    private companion object {
        const val CARD_TOP = 140f
        const val CARD_TOP_CONT = 110f
        const val CARD_FOOTER = 118f
        const val OUTER_BOTTOM = 120f
        const val RADIUS = 56f
    }
}

// ================================================================================================
// 票根：一张入场券
// ================================================================================================

/**
 * 票根：深色的底上一张米色的入场券——券面印着封面（下沿压一行「凭券入场」），书名、一格格虚线隔开的券面信息、
 * 附言（正文）与署名；两侧各咬一个半圆的缺口，一道撕线隔开下面的存根：编号、写作日期、按书名生成的条码与印章。
 */
internal class TicketNotesCard(
    assets: NotesCardAssets,
    content: NotesCardContent,
    strings: NotesCardStrings,
    options: NotesCardOptions,
    locale: Locale,
) : NotesCard(assets, content, strings, options, locale) {
    private val accent = accentColor(dark = false)
    private val paper = 0xFFF6EFE2.toInt()
    private val ink = 0xFF231F1C.toInt()
    private val inkSoft = 0xFF8B8072.toInt()
    private val ground = assets.average?.let { toneOf(it, 0.18f, 0.5f, 0.17f) } ?: 0xFF1B1920.toInt()
    private val left = 76f
    private val right = W - 76f
    private val pad = 50f
    private val textLeft = left + pad
    private val textWidth = right - left - pad * 2
    private val bodyPaint = textPaint(regular, 36f * textScale, ink).apply { letterSpacing = 0.02f }
    private val layout = bodyLayout(body, bodyPaint, textWidth.roundToInt(), 1.82f)
    private val smallPaint = textPaint(regular, 22f, inkSoft).apply { letterSpacing = 0.08f }
    private val tinyCaps = textPaint(regular, 21f, inkSoft).apply { letterSpacing = 0.26f }
    private val signH = if (options.signOff && signature != null) 70f else 0f
    private val serial = "%06d".format(Locale.ROOT, abs(seed.toLong() * 7919L) % 1_000_000L)

    private val pages: List<FlowPage>
    override val shownChars: Int?

    init {
        val firstTop = header(null, first = true)
        val contTop = header(null, first = false)
        val (ranges, shown) = paginate(
            layout,
            capacity = { i -> PAGE_MAX - (if (i == 0) firstTop else contTop) - STUB - OUTER_BOTTOM },
            closing = signH,
            slack = PAGE_SLACK,
        )
        shownChars = shown
        pages = ranges.mapIndexed { i, r ->
            val top = if (i == 0) firstTop else contTop
            val last = i == ranges.lastIndex
            val bodyHeight = layout.getLineBottom(r.last) - layout.getLineTop(r.first).toFloat()
            val note = if (last && shown != null) 60f else 0f
            val tail = if (last) signH + note + STUB else CONT_TAIL
            FlowPage(i, r, top, top + bodyHeight + tail + OUTER_BOTTOM, last)
        }
    }

    override val pageCount: Int get() = pages.size
    override fun pageHeight(index: Int): Int = pages[index].height.roundToInt()

    override fun drawPage(canvas: Canvas, index: Int) {
        val page = pages[index]
        val h = page.height
        // 底：深色、封面柔焦压得很暗、细斜纹
        canvas.drawColor(ground)
        drawSoft(canvas, RectF(0f, 0f, W, h), saturation = 1.1f, brightness = 0.42f, alpha = 220)
        val stripe = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x0BFFFFFF
            strokeWidth = 2f
        }
        var x = -h
        while (x < W) {
            canvas.drawLine(x, h, x + h, 0f, stripe)
            x += 22f
        }
        noise(canvas, 0f, 0f, W, h, 0.03f)
        val top = if (index == 0) TOP else TOP_CONT
        val bottom = h - OUTER_BOTTOM
        val bodyBottom = page.top + layout.getLineBottom(page.lines.last) - layout.getLineTop(page.lines.first)
        val tear = if (page.last) bottom - STUB + 20f else null
        val shape = ticketPath(RectF(left, top, right, bottom), tear)
        canvas.drawPath(shape, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = paper
            setShadowLayer(50f, 0f, 22f, 0x99000000.toInt())
        })
        canvas.save()
        canvas.clipPath(shape)
        paperGrain(canvas, W, h, 0xFF7A6A55.toInt(), 0.8f)
        canvas.restore()
        header(canvas, first = index == 0)
        drawLines(canvas, layout, page.lines.first, page.lines.last, textLeft, page.top)
        var y = bodyBottom
        if (page.last) {
            shownChars?.let {
                drawCentered(canvas, truncationNote(it), W / 2f, y + 44f, smallPaint)
                y += 60f
            }
            if (signH > 0f) drawRight(canvas, "——  $signature", right - pad, y + 50f, textPaint(bold, 32f, ink).apply { letterSpacing = 0.06f })
            tear?.let { drawStub(canvas, it, bottom) }
        } else {
            drawCentered(canvas, "${index + 1} / ${pages.size}", W / 2f, bottom - 40f, smallPaint)
        }
        if (page.last) {
            val credits = credits()
            if (credits.isNotEmpty()) drawCentered(canvas, ellipsize(credits, textPaint(regular, 22f, withAlpha(Color.WHITE, 0.55f)), W - 160f), W / 2f, h - 50f, textPaint(regular, 22f, withAlpha(Color.WHITE, 0.55f)).apply { letterSpacing = 0.08f })
        }
    }

    /** 券的轮廓：圆角矩形，撕线处两侧各挖一个半圆缺口。 */
    private fun ticketPath(rect: RectF, tear: Float?): Path {
        val path = Path().apply { addRoundRect(rect, 34f, 34f, Path.Direction.CW) }
        if (tear != null) {
            val notches = Path().apply {
                addCircle(rect.left, tear, NOTCH, Path.Direction.CW)
                addCircle(rect.right, tear, NOTCH, Path.Direction.CW)
            }
            path.op(notches, Path.Op.DIFFERENCE)
        }
        return path
    }

    /** 券面的上半：封面（首页）、书名、券面信息与「附言」；返回正文起点。 */
    private fun header(canvas: Canvas?, first: Boolean): Float {
        val top = if (first) TOP else TOP_CONT
        if (!first) {
            val label = textPaint(bold, 23f, accent).apply { letterSpacing = 0.36f }
            canvas?.drawText("${strings.admit}  ·  ${strings.continued}", textLeft, top + 70f, label)
            val title = staticLayout(content.title, textPaint(bold, 34f, ink), textWidth.roundToInt(), maxLines = 1)
            canvas?.let { drawLayout(it, title, textLeft, top + 92f) }
            val y = top + 92f + title.height + 30f
            canvas?.let { dashed(it, textLeft, y, right - pad) }
            return y + 46f
        }
        val image = RectF(left + 24f, top + 24f, right - 24f, top + 24f + IMAGE)
        if (canvas != null) {
            canvas.save()
            val corners = CardCoverShape.Rounded(topRadius = 24f, bottomRadius = 8f)
            canvas.clipPath(Path().apply {
                val (top, bottom) = corners
                addRoundRect(image, floatArrayOf(top, top, top, top, bottom, bottom, bottom, bottom), Path.Direction.CW)
            })
            val picture = cover
            if (picture != null) {
                drawCropped(canvas, picture, image, shape = corners)
            } else if (!drawSoft(canvas, image, saturation = 1.3f, brightness = 0.95f)) {
                canvas.drawRect(image, Paint().apply {
                    shader = LinearGradient(image.left, image.top, image.right, image.bottom, toneOf(accent, 0.4f, 0.7f, 0.7f), toneOf(accent, 0.4f, 0.7f, 0.3f), Shader.TileMode.CLAMP)
                })
            }
            canvas.drawRect(image.left, image.bottom - 200f, image.right, image.bottom, Paint().apply {
                shader = LinearGradient(0f, image.bottom - 200f, 0f, image.bottom, 0x00000000, 0x99000000.toInt(), Shader.TileMode.CLAMP)
            })
            canvas.restore()
            val admit = textPaint(bold, 30f, Color.WHITE).apply { letterSpacing = 0.42f }
            canvas.drawText(strings.admit, image.left + 30f, image.bottom - 30f, admit)
            if (options.engine) {
                drawRight(canvas, content.engine, image.right - 30f, image.bottom - 32f, textPaint(regular, 23f, withAlpha(Color.WHITE, 0.82f)).apply { letterSpacing = 0.18f })
            }
        }
        var y = image.bottom + 54f
        canvas?.drawText(strings.brand, textLeft, y + 22f, textPaint(bold, 22f, accent).apply { letterSpacing = 0.4f })
        y += 22f + 20f
        val title = staticLayout(content.title, textPaint(bold, 56f, ink), textWidth.roundToInt(), maxLines = 3)
        canvas?.let { drawLayout(it, title, textLeft, y) }
        y += title.height
        originalText()?.let { o ->
            val l = staticLayout(o, textPaint(regular, 28f, inkSoft), textWidth.roundToInt(), maxLines = 2)
            y += 10f
            canvas?.let { drawLayout(it, l, textLeft, y) }
            y += l.height
        }
        y += 36f
        if (stats.isNotEmpty()) {
            canvas?.let { dashed(it, textLeft, y, right - pad) }
            val columns = if (stats.size == 1) 1 else 2
            val rows = ceil(stats.size / columns.toFloat()).toInt()
            val cellW = textWidth / columns
            val value = textPaint(bold, 40f, ink)
            stats.forEachIndexed { i, (label, v) ->
                val cx = textLeft + (i % columns) * cellW
                val cy = y + (i / columns) * CELL
                canvas?.drawText(label, cx, cy + 46f, tinyCaps)
                canvas?.drawText(v, cx, cy + 96f, value)
            }
            if (columns == 2) canvas?.let { dashedV(it, textLeft + cellW - 24f, y + 16f, y + rows * CELL - 16f) }
            y += rows * CELL
            canvas?.let { dashed(it, textLeft, y, right - pad) }
            y += 40f
        }
        val memo = textPaint(bold, 22f, accent).apply { letterSpacing = 0.36f }
        canvas?.let {
            it.drawText(strings.memo, textLeft, y + 22f, memo)
            val mw = memo.measureText(strings.memo)
            it.drawLine(textLeft + mw + 18f, y + 14f, right - pad, y + 14f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = withAlpha(accent, 0.35f)
                strokeWidth = 1.4f
            })
        }
        return y + 22f + 30f
    }

    /** 撕线与存根：编号、日期，按书名生成的条码，印章。 */
    private fun drawStub(canvas: Canvas, tear: Float, bottom: Float) {
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(ink, 0.35f)
            strokeWidth = 2.4f
            pathEffect = DashPathEffect(floatArrayOf(4f, 12f), 0f)
            strokeCap = Paint.Cap.ROUND
        }
        canvas.drawLine(left + NOTCH + 14f, tear, right - NOTCH - 14f, tear, line)
        val midY = (tear + bottom) / 2f
        canvas.drawText("No.", textLeft, midY - 24f, tinyCaps)
        canvas.drawText(serial, textLeft, midY + 30f, textPaint(bold, 50f, ink).apply { letterSpacing = 0.08f })
        if (options.written) canvas.drawText(fullDate(written), textLeft, midY + 70f, smallPaint)
        // 条码：按书名与字数生成，粗细不一
        val random = Random(seed)
        val barLeft = W / 2f - 120f
        val barRight = W / 2f + 150f
        var bx = barLeft
        val bar = Paint().apply { color = ink }
        while (bx < barRight) {
            val bw = 2f + random.nextInt(4) * 2f
            canvas.drawRect(bx, midY - 52f, bx + bw, midY + 40f, bar)
            bx += bw + 3f + random.nextInt(3) * 2f
        }
        drawCentered(canvas, serial.chunked(3).joinToString(" "), (barLeft + barRight) / 2f, midY + 72f, smallPaint)
        if (options.seal) seal(canvas, right - pad - 58f, midY, 112f, -8f, NotesCardInks.Seal, paper)
    }

    private fun dashed(canvas: Canvas, x0: Float, y: Float, x1: Float) {
        canvas.drawLine(x0, y, x1, y, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(ink, 0.25f)
            strokeWidth = 1.6f
            pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f)
        })
    }

    private fun dashedV(canvas: Canvas, x: Float, y0: Float, y1: Float) {
        canvas.drawLine(x, y0, x, y1, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(ink, 0.25f)
            strokeWidth = 1.6f
            pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f)
        })
    }

    private companion object {
        const val TOP = 110f
        const val TOP_CONT = 100f
        const val IMAGE = 600f
        const val CELL = 124f
        const val STUB = 250f
        const val CONT_TAIL = 110f
        const val OUTER_BOTTOM = 130f
        const val NOTCH = 30f
    }
}

// ================================================================================================
// 专栏：杂志的一页
// ================================================================================================

/**
 * 专栏：报头（「书笺」大字、期号与引擎、粗细双线）→ 点缀色的栏目名 → 大标题与副题 → 通栏大图（细框）与一行图注（数据）→
 * 首字下沉三行的正文（两端对齐）→ 「文 / 署名」与日期、印章 → 页脚细线、署名与页码。
 */
internal class ColumnNotesCard(
    assets: NotesCardAssets,
    content: NotesCardContent,
    strings: NotesCardStrings,
    options: NotesCardOptions,
    locale: Locale,
) : NotesCard(assets, content, strings, options, locale) {
    private val accent = accentColor(dark = false)
    private val paper = 0xFFF6F2EA.toInt()
    private val ink = 0xFF1E1B18.toInt()
    private val inkSoft = 0xFF7D756B.toInt()
    private val margin = 84f
    private val width = W - margin * 2
    private val bodyPaint = textPaint(regular, 37f * textScale, ink).apply { letterSpacing = 0.02f }
    private val lineStep = bodyPaint.textSize * LINE_EM
    private val smallPaint = textPaint(regular, 23f, inkSoft).apply { letterSpacing = 0.08f }
    private val issue = SimpleDateFormat("yyyy.MM", Locale.ROOT).format(Date(written))

    /** 首字：正文第一个字若是字（不是标点、空白），就把它提出来下沉三行。 */
    private val dropCap: String? = graphemes(body).firstOrNull()?.takeIf { g -> g.codePointAt(0).let { Character.isLetterOrDigit(it) } }
    private val dropPaint = textPaint(bold, lineStep * 2.55f, accent)
    private val dropWidth = dropCap?.let { dropPaint.measureText(it) + 22f } ?: 0f
    private val layout: StaticLayout = run {
        val text = if (dropCap != null) body.substring(dropCap.length) else body
        val spannable = SpannableString(text.ifEmpty { " " })
        if (dropCap != null) {
            val end = text.indexOf('\n').let { if (it < 0) text.length else it }.coerceAtLeast(1).coerceAtMost(spannable.length)
            spannable.setSpan(DropCapMargin(dropWidth.roundToInt(), DROP_LINES), 0, end, Spanned.SPAN_INCLUSIVE_EXCLUSIVE)
        }
        bodyLayout(spannable, bodyPaint, width.roundToInt(), LINE_EM)
    }
    private val closingH = 96f

    private val pages: List<FlowPage>
    override val shownChars: Int?

    init {
        val firstTop = header(null, first = true)
        val contTop = header(null, first = false)
        val (ranges, shown) = paginate(
            layout,
            capacity = { i -> PAGE_MAX - (if (i == 0) firstTop else contTop) - FOOTER },
            closing = closingH,
            slack = PAGE_SLACK,
        )
        shownChars = shown?.let { it + if (dropCap != null) 1 else 0 }
        pages = ranges.mapIndexed { i, r ->
            val top = if (i == 0) firstTop else contTop
            val last = i == ranges.lastIndex
            val bodyHeight = layout.getLineBottom(r.last) - layout.getLineTop(r.first).toFloat()
            val note = if (last && shown != null) 60f else 0f
            FlowPage(i, r, top, max(top + bodyHeight + (if (last) closingH + note else 0f) + FOOTER, if (i == 0) 1700f else 0f), last)
        }
    }

    override val pageCount: Int get() = pages.size
    override fun pageHeight(index: Int): Int = pages[index].height.roundToInt()

    override fun drawPage(canvas: Canvas, index: Int) {
        val page = pages[index]
        val h = page.height
        canvas.drawColor(paper)
        paperGrain(canvas, W, h, 0xFF6E6252.toInt(), 0.55f)
        vignette(canvas, W, h, 0xFFE2D9C8.toInt(), 0.6f)
        header(canvas, first = index == 0)
        drawLines(canvas, layout, page.lines.first, page.lines.last, margin, page.top)
        if (index == 0 && dropCap != null) {
            val line = min(DROP_LINES - 1, layout.lineCount - 1)
            val baseline = page.top + layout.getLineBaseline(line) - layout.getLineTop(0)
            canvas.drawText(dropCap, margin - 4f, baseline, dropPaint)
        }
        var y = page.top + layout.getLineBottom(page.lines.last) - layout.getLineTop(page.lines.first)
        if (page.last) {
            shownChars?.let {
                drawCentered(canvas, truncationNote(it), W / 2f, y + 44f, smallPaint)
                y += 60f
            }
            val by = y + 62f
            val textRight = W - margin - if (options.seal) 110f else 0f
            val byline = signature?.takeIf { options.signOff }?.let { String.format(Locale.ROOT, strings.byline, it) }
            if (byline != null) drawRight(canvas, byline, textRight, by, textPaint(bold, 30f, ink).apply { letterSpacing = 0.06f })
            if (options.written) drawRight(canvas, writtenText(), textRight, by + (if (byline != null) 36f else 0f), smallPaint)
            if (options.seal) seal(canvas, W - margin - 44f, by - 6f, 88f, -6f, NotesCardInks.Seal, paper)
        }
        val fy = h - 96f
        canvas.drawLine(margin, fy - 40f, W - margin, fy - 40f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(ink, 0.3f)
            strokeWidth = 1.4f
        })
        val credits = credits()
        if (credits.isNotEmpty()) canvas.drawText(ellipsize(credits, smallPaint, width - 160f), margin, fy, smallPaint)
        drawRight(canvas, "— ${index + 1} —", W - margin, fy, smallPaint)
    }

    /** 报头、栏目名、标题、副题、大图与图注；返回正文起点。 */
    private fun header(canvas: Canvas?, first: Boolean): Float {
        val rule = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink }
        if (!first) {
            val y = 92f
            val brand = textPaint(bold, 34f, ink).apply { letterSpacing = 0.12f }
            canvas?.drawText(strings.brand, margin, y + 34f, brand)
            val titleX = margin + brand.measureText(strings.brand) + 28f
            canvas?.drawText(ellipsize(content.title, smallPaint, W - margin - titleX - 160f), titleX, y + 32f, smallPaint)
            if (options.written) canvas?.let { drawRight(it, "VOL. $issue", W - margin, y + 32f, smallPaint) }
            canvas?.drawRect(margin, y + 56f, W - margin, y + 60f, rule)
            canvas?.drawRect(margin, y + 67f, W - margin, y + 68.5f, rule)
            return y + 68f + 60f
        }
        var y = 92f
        val mast = textPaint(bold, 96f, ink).apply { letterSpacing = 0.14f }
        canvas?.drawText(strings.brand, margin - 4f, y + 88f, mast)
        val meta = textPaint(bold, 23f, ink).apply { letterSpacing = 0.22f }
        canvas?.let {
            if (options.written) drawRight(it, "VOL. $issue", W - margin, y + 46f, meta)
            if (options.engine) drawRight(it, content.engine, W - margin, y + 82f, smallPaint)
        }
        y += 112f
        canvas?.drawRect(margin, y, W - margin, y + 5f, rule)
        canvas?.drawRect(margin, y + 12f, W - margin, y + 13.5f, rule)
        y += 13.5f + 50f
        if (options.engine) {
            canvas?.drawRect(margin, y - 15f, margin + 36f, y - 9f, Paint().apply { color = accent })
            canvas?.drawText(content.engine, margin + 50f, y, textPaint(bold, 24f, accent).apply { letterSpacing = 0.32f })
            y += 30f
        }
        val title = staticLayout(content.title, textPaint(bold, 74f, ink).apply { letterSpacing = -0.01f }, width.roundToInt(), maxLines = 3)
        canvas?.let { drawLayout(it, title, margin, y) }
        y += title.height
        originalText()?.let { o ->
            val l = staticLayout(o, textPaint(regular, 32f, inkSoft), width.roundToInt(), maxLines = 2)
            y += 14f
            canvas?.let { drawLayout(it, l, margin, y) }
            y += l.height
        }
        y += 40f
        cover?.let { picture ->
            val rect = RectF(margin, y, W - margin, y + width * 0.64f)
            canvas?.let {
                drawCropped(it, picture, rect)
                it.drawRect(rect, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 1.5f
                    color = withAlpha(ink, 0.5f)
                })
            }
            y = rect.bottom + 22f
        }
        val caption = stats.joinToString("   |   ") { (label, value) -> "$label $value" }
        if (caption.isNotEmpty()) {
            canvas?.let {
                it.drawRect(margin, y + 6f, margin + 14f, y + 20f, Paint().apply { color = accent })
                it.drawText(ellipsize(caption, smallPaint, width - 30f), margin + 28f, y + 22f, smallPaint)
            }
            y += 22f + 20f
        }
        canvas?.drawRect(margin, y + 10f, margin + 90f, y + 12f, Paint().apply { color = withAlpha(ink, 0.6f) })
        return y + 60f
    }

    /** 首字下沉：段落开头几行让出左边的位置。 */
    private class DropCapMargin(private val margin: Int, private val lines: Int) : LeadingMarginSpan.LeadingMarginSpan2 {
        override fun getLeadingMargin(first: Boolean): Int = if (first) margin else 0
        override fun getLeadingMarginLineCount(): Int = lines
        override fun drawLeadingMargin(
            c: Canvas, p: Paint, x: Int, dir: Int, top: Int, baseline: Int, bottom: Int,
            text: CharSequence, start: Int, end: Int, first: Boolean, layout: Layout,
        ) = Unit
    }

    private companion object {
        const val LINE_EM = 1.8f
        const val DROP_LINES = 3
        const val FOOTER = 170f
    }
}

// ================================================================================================
// 八行笺：竖排、右起的朱丝栏信笺
// ================================================================================================

/** 竖排的一格：第几列（全局，从右往左数）第几行；[mode] 决定怎么画。 */
internal data class VerticalCell(val column: Int, val row: Int, val text: String, val mode: VerticalMode)

internal enum class VerticalMode {
    /** 一字一格、直立。 */
    Upright,

    /** 两个半角字横着挤进一格（縦中横）。 */
    Paired,

    /** 半角字母侧过来（顺时针转 90°）。 */
    Sideways,

    /** 挂在列尾格外的句读。 */
    Hanging,

    /** 落款（署名、日期）。 */
    Signature,
}

/** 横排标点换成竖排的写法（Unicode 竖排标点）。 */
internal fun verticalForm(unit: String): String = VERTICAL_FORMS[unit] ?: unit

private val VERTICAL_FORMS: Map<String, String> = mapOf(
    "，" to "︐", "、" to "︑", "。" to "︒", "：" to "︓", "；" to "︔", "！" to "︕", "？" to "︖",
    "「" to "﹁", "」" to "﹂", "『" to "﹃", "』" to "﹄", "（" to "︵", "）" to "︶",
    "【" to "︻", "】" to "︼", "《" to "︽", "》" to "︾", "〈" to "︿", "〉" to "﹀",
    "〔" to "︹", "〕" to "︺", "…" to "︙", "‥" to "︰", "—" to "︱", "―" to "︱",
    "." to "\u30FB", "," to "︐", "!" to "︕", "?" to "︖", "(" to "︵", ")" to "︶", ":" to "︓", ";" to "︔",
)

/**
 * 竖排排字：每段另起一列、段首空一格（本来就以空白开头的不再空）；全角字一格一字；
 * 半角字母数字按词切开，不超过两个的并成一格横排（縦中横），更长的每个字侧过来占一格；
 * 换列后落在列首的句读挂到上一列列尾格外。落款另起：空一列，署名在一列里靠下，日期在下一列靠下。
 */
internal fun verticalCells(text: String, rows: Int, signOff: String?, date: String?): Pair<List<VerticalCell>, Int> {
    val cells = ArrayList<VerticalCell>()
    var column = 0
    text.split('\n').filter { it.isNotBlank() }.forEachIndexed { index, paragraph ->
        if (index > 0) column++
        val units = graphemes(paragraph.trimEnd())
        var row = if (paragraph.first().isWhitespace()) 0 else 1
        var wrapped = false
        var i = 0
        while (i < units.size) {
            if (row >= rows) {
                column++
                row = 0
                wrapped = true
            }
            val unit = units[i]
            if (row == 0 && wrapped && unit in HANGING_PUNCTUATION && cells.lastOrNull()?.column == column - 1) {
                cells += VerticalCell(column - 1, rows, verticalForm(unit), VerticalMode.Hanging)
                i++
                if (i == units.size) column--
                wrapped = false
                continue
            }
            wrapped = false
            if (unit == "　" || unit == " ") {
                row++
                i++
                continue
            }
            if (isHalfWidth(unit) && unit[0].isLetterOrDigit()) {
                var j = i
                while (j < units.size && isHalfWidth(units[j]) && units[j][0].isLetterOrDigit()) j++
                val word = units.subList(i, j).joinToString("")
                if (word.length <= 2) {
                    cells += VerticalCell(column, row, word, VerticalMode.Paired)
                    row++
                } else if (word.all { it.isDigit() }) {
                    word.chunked(2).forEach { chunk ->
                        if (row >= rows) {
                            column++
                            row = 0
                        }
                        cells += VerticalCell(column, row, chunk, VerticalMode.Paired)
                        row++
                    }
                } else {
                    word.forEach { ch ->
                        if (row >= rows) {
                            column++
                            row = 0
                        }
                        cells += VerticalCell(column, row, ch.toString(), VerticalMode.Sideways)
                        row++
                    }
                }
                i = j
                continue
            }
            cells += VerticalCell(column, row, verticalForm(unit), VerticalMode.Upright)
            row++
            i++
        }
    }
    var columns = column + 1
    val closing = listOfNotNull(signOff?.takeIf { it.isNotBlank() }?.let { "——" + it.trim() }, date?.takeIf { it.isNotBlank() })
    if (closing.isNotEmpty()) {
        var col = columns + 1
        for (line in closing) {
            val units = ArrayList<Pair<String, VerticalMode>>()
            var k = 0
            val g = graphemes(line)
            while (k < g.size) {
                if (isHalfWidth(g[k]) && g[k][0].isDigit()) {
                    var j = k
                    while (j < g.size && isHalfWidth(g[j]) && g[j][0].isDigit()) j++
                    g.subList(k, j).joinToString("").chunked(2).forEach { units += it to VerticalMode.Paired }
                    k = j
                } else {
                    units += verticalForm(g[k]) to VerticalMode.Signature
                    k++
                }
            }
            units.chunked(rows).forEach { chunk ->
                val start = rows - chunk.size
                chunk.forEachIndexed { n, (unit, mode) ->
                    cells += VerticalCell(col, start + n, unit, mode)
                }
                col++
            }
        }
        columns = col
    }
    return cells to columns
}

/**
 * 八行笺：米黄宣纸、朱丝栏（上下双线、列间细线），竖排右起。首页最右一栏是书名栏（小封面描朱框、书名竖排加粗），
 * 封面另以极淡的褪色水印印在左下角；正文一列列往左写，末尾空一列落款、印章盖在署名下方。列满一页就换下一张。
 */
internal class VerticalNotesCard(
    assets: NotesCardAssets,
    content: NotesCardContent,
    strings: NotesCardStrings,
    options: NotesCardOptions,
    locale: Locale,
) : NotesCard(assets, content, strings, options, locale) {
    private val accent = accentColor(dark = false)
    private val paper = 0xFFF5EDDD.toInt()
    private val ink = 0xFF2A2420.toInt()
    private val inkSoft = 0xFF8A7D6C.toInt()
    private val charSize = 44f * textScale
    private val pitch = charSize * 1.24f
    private val rows = ((PAGE_BODY / pitch).toInt()).coerceAtLeast(12)
    private val bodyHeight = rows * pitch
    private val frameLeft = 76f
    private val frameRight = W - 76f
    private val frameTop = 112f
    private val frameBottom = frameTop + FRAME_PAD * 2 + bodyHeight
    private val pageHeight = frameBottom + 170f
    private val usable = frameRight - frameLeft - FRAME_PAD * 2
    private val firstColumns = ((usable - TITLE_COLUMN) / COLUMN).toInt().coerceAtLeast(1)
    private val contColumns = (usable / COLUMN).toInt().coerceAtLeast(1)
    private val firstWidth = (usable - TITLE_COLUMN) / firstColumns
    private val contWidth = usable / contColumns
    private val dateText = if (options.written) fullDate(written) else null
    private val layoutResult = verticalCells(body, rows, signature?.takeIf { options.signOff }, dateText)
    private val cells = layoutResult.first
    private val totalColumns = layoutResult.second
    private val totalPages = if (totalColumns <= firstColumns) 1 else 1 + ceil((totalColumns - firstColumns) / contColumns.toFloat()).toInt()
    override val pageCount: Int = totalPages.coerceAtMost(MAX_PAGES)
    override val shownChars: Int? = if (totalPages > MAX_PAGES) {
        val limit = firstColumns + (MAX_PAGES - 1) * contColumns
        cells.filter { it.column < limit && it.mode != VerticalMode.Signature && it.mode != VerticalMode.Hanging }.sumOf { it.text.length }
    } else {
        null
    }

    override fun pageHeight(index: Int): Int = pageHeight.roundToInt()

    private fun pageOf(column: Int): Int = if (column < firstColumns) 0 else 1 + (column - firstColumns) / contColumns

    /** 第 [column] 列在它那一页上的中心横坐标（从右往左排）。 */
    private fun columnCenter(column: Int): Float {
        val page = pageOf(column)
        val local = if (page == 0) column else (column - firstColumns) % contColumns
        val right = frameRight - FRAME_PAD - if (page == 0) TITLE_COLUMN else 0f
        return right - (if (page == 0) firstWidth else contWidth) * (local + 0.5f)
    }

    override fun drawPage(canvas: Canvas, index: Int) {
        val h = pageHeight
        canvas.drawColor(paper)
        paperGrain(canvas, W, h, 0xFF7A6A55.toInt(), 1f)
        vignette(canvas, W, h, 0xFFE0D0B4.toInt(), 0.7f)
        watermark(canvas)
        drawFrame(canvas, index)
        if (index == 0) titleColumn(canvas)
        val upright = textPaint(regular, charSize, ink)
        val paired = textPaint(regular, charSize * 0.6f, ink)
        val sign = textPaint(bold, charSize * 0.92f, ink)
        val top = frameTop + FRAME_PAD
        for (cell in cells) {
            if (pageOf(cell.column) != index) continue
            val cx = columnCenter(cell.column)
            val cy = top + pitch * (cell.row + 0.5f)
            when (cell.mode) {
                VerticalMode.Upright, VerticalMode.Hanging -> centered(canvas, cell.text, cx, cy, upright)
                VerticalMode.Signature -> centered(canvas, cell.text, cx, cy, sign)
                VerticalMode.Paired -> centered(canvas, cell.text, cx, cy, paired)
                VerticalMode.Sideways -> {
                    canvas.save()
                    canvas.rotate(90f, cx, cy)
                    centered(canvas, cell.text, cx, cy, upright)
                    canvas.restore()
                }
            }
        }
        if (index == pageCount - 1) {
            if (options.seal) {
                // 印章盖在落款那一列的上方；没有落款时盖在正文后面一列的下部
                val closingColumn = cells.filter { it.mode == VerticalMode.Signature }.minOfOrNull { it.column }
                val (sx, sy) = if (closingColumn != null && pageOf(closingColumn) == index) {
                    val topRow = cells.filter { it.column == closingColumn }.minOf { it.row }
                    columnCenter(closingColumn) to (top + pitch * topRow - 70f).coerceAtLeast(top + 60f)
                } else {
                    columnCenter(totalColumns.coerceAtMost(firstColumns + (pageCount - 1) * contColumns - 1)) to frameBottom - FRAME_PAD - 80f
                }
                seal(canvas, sx.coerceAtLeast(frameLeft + 70f), sy, 100f, -5f, NotesCardInks.Seal, paper)
            }
            shownChars?.let { drawCentered(canvas, truncationNote(it), W / 2f, frameBottom + 52f, textPaint(regular, 22f, inkSoft)) }
        }
        val small = textPaint(regular, 23f, inkSoft).apply { letterSpacing = 0.1f }
        val credits = credits()
        if (credits.isNotEmpty()) drawCentered(canvas, ellipsize(credits, small, W - 200f), W / 2f, h - 64f, small)
        if (pageCount > 1) drawCentered(canvas, "${index + 1} / $pageCount", W / 2f, h - 104f, small)
    }

    private fun centered(canvas: Canvas, text: String, cx: Float, cy: Float, paint: TextPaint) {
        canvas.drawText(text, cx - paint.measureText(text) / 2f, cy - (paint.ascent() + paint.descent()) / 2f, paint)
    }

    /** 朱丝栏：上下双线、左右边线、列间细线；首页书名栏与正文之间也是双线。 */
    private fun drawFrame(canvas: Canvas, index: Int) {
        val thick = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(accent, 0.85f)
            strokeWidth = 3f
        }
        val thin = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(accent, 0.6f)
            strokeWidth = 1.3f
        }
        canvas.drawLine(frameLeft, frameTop, frameRight, frameTop, thick)
        canvas.drawLine(frameLeft, frameTop + 8f, frameRight, frameTop + 8f, thin)
        canvas.drawLine(frameLeft, frameBottom, frameRight, frameBottom, thick)
        canvas.drawLine(frameLeft, frameBottom - 8f, frameRight, frameBottom - 8f, thin)
        canvas.drawLine(frameLeft, frameTop, frameLeft, frameBottom, thick)
        canvas.drawLine(frameRight, frameTop, frameRight, frameBottom, thick)
        val right = frameRight - FRAME_PAD - if (index == 0) TITLE_COLUMN else 0f
        val count = if (index == 0) firstColumns else contColumns
        val width = if (index == 0) firstWidth else contWidth
        if (index == 0) {
            canvas.drawLine(right + 4f, frameTop + 8f, right + 4f, frameBottom - 8f, thin)
            canvas.drawLine(right - 3f, frameTop + 8f, right - 3f, frameBottom - 8f, thin)
        }
        for (c in 1 until count) {
            val x = right - width * c
            canvas.drawLine(x, frameTop + 8f, x, frameBottom - 8f, thin)
        }
    }

    /** 首页最右一栏：小封面（朱色细框）、书名竖排加粗，下面一行引擎小字。 */
    private fun titleColumn(canvas: Canvas) {
        val cx = frameRight - FRAME_PAD - TITLE_COLUMN / 2f + 4f
        var y = frameTop + FRAME_PAD + 10f
        cover?.let { picture ->
            val w = TITLE_COLUMN - 34f
            val rect = RectF(cx - w / 2f, y, cx + w / 2f, y + w / COVER_ASPECT)
            drawCropped(canvas, picture, rect)
            canvas.drawRect(rect.left - 5f, rect.top - 5f, rect.right + 5f, rect.bottom + 5f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.6f
                color = withAlpha(accent, 0.85f)
            })
            y = rect.bottom + 36f
        }
        val titlePaint = textPaint(bold, 50f, ink)
        val step = 50f * 1.16f
        val room = ((frameBottom - FRAME_PAD - 110f - y) / step).toInt().coerceAtLeast(1)
        val units = graphemes(content.title).map { verticalForm(it) }
        val shown = if (units.size > room) units.take(room - 1) + "︙" else units
        shown.forEach { u ->
            if (u.length == 1 && u[0].code < 0x80 && u[0].isLetter()) {
                canvas.save()
                canvas.rotate(90f, cx, y + step / 2f)
                centered(canvas, u, cx, y + step / 2f, titlePaint)
                canvas.restore()
            } else {
                centered(canvas, u, cx, y + step / 2f, titlePaint)
            }
            y += step
        }
        if (options.engine) {
            val engine = textPaint(regular, 22f, inkSoft).apply { letterSpacing = 0.1f }
            drawCentered(canvas, ellipsize(content.engine, engine, TITLE_COLUMN - 16f), cx, frameBottom - FRAME_PAD - 30f, engine)
        }
    }

    /** 封面的褪色水印：左下角极淡的一块，四周柔边。 */
    private fun watermark(canvas: Canvas) {
        val picture = assets.cover ?: return
        val w = 420f
        val rect = RectF(frameLeft + 30f, frameBottom - 30f - w / COVER_ASPECT, frameLeft + 30f + w, frameBottom - 30f)
        val layer = canvas.saveLayer(rect, null)
        drawCropped(canvas, picture, rect, Paint(Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0.15f) })
            alpha = 34
        }, record = false)
        canvas.drawRect(rect, Paint().apply {
            shader = RadialGradient(rect.centerX(), rect.centerY(), rect.width() * 0.72f, Color.BLACK, Color.TRANSPARENT, Shader.TileMode.CLAMP)
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        })
        canvas.restoreToCount(layer)
    }

    private companion object {
        const val COLUMN = 84f
        const val TITLE_COLUMN = 132f
        const val FRAME_PAD = 26f
        const val PAGE_BODY = 1380f
    }
}
