package com.tyranor.next.ui.game

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.text.StaticLayout
import com.tyranor.next.core.game.notes.NotesCardFrame
import com.tyranor.next.core.game.notes.NotesCardLayout
import com.tyranor.next.core.game.notes.NotesCardLines
import com.tyranor.next.core.game.notes.NotesCardOptions
import com.tyranor.next.core.game.notes.NotesCardPaper
import com.tyranor.next.core.game.notes.NotesCardStyle
import com.tyranor.next.theme.NotesCardInks
import com.tyranor.next.theme.NotesCardTone
import com.tyranor.next.theme.NotesCardTones
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 信笺部件搭出来的书笺图片（素笺 / 夜墨 / 稿纸 / 自定义）。一张笺由几样部件搭起来（[NotesCardStyle]）：
 * - 纸：象牙 / 雪白 / 樱粉（纸纹 + 暗角）、墨色（渐变，顶上一团封面晕光）、封面色（取封面主色的极淡一层）、
 *   封面铺底（模糊的封面铺满整张再压暗）；
 * - 书名栏：封面像照片斜贴在侧（白边、投影、和纸胶带）、封面居中描框、封面通栏（铺满上半张、渐渐融进纸色）、封面小图；
 * - 正文：素面、横线（每行落在淡线上、朱色页边线）、稿纸格（20×20，一格一字，半角两字一格，句读不落行首）；
 * - 边框：细线 / 描金双线 + 四角菱饰；
 * 点缀色与字号取自选项（每套模板通用）。
 */
internal class NotesCardRenderer(
    assets: NotesCardAssets,
    content: NotesCardContent,
    strings: NotesCardStrings,
    options: NotesCardOptions,
    locale: Locale,
) : NotesCard(assets, content, strings, options, locale) {
    private val style: NotesCardStyle = options.style ?: NotesCardStyle()
    private val grid: Boolean = style.lines == NotesCardLines.Grid
    private val tone: NotesCardTone = when (style.paper) {
        NotesCardPaper.Ivory -> NotesCardTones.Ivory
        NotesCardPaper.Snow -> NotesCardTones.Snow
        NotesCardPaper.Sakura -> NotesCardTones.Sakura
        NotesCardPaper.Ink -> NotesCardTones.Ink
        NotesCardPaper.CoverTint -> assets.average?.let(::coverTintTone) ?: NotesCardTones.Ivory
        NotesCardPaper.CoverBackdrop -> NotesCardTones.Backdrop
    }
    private val accent: Int = accentColor(tone.dark)
    private val sealColor = if (tone.dark) NotesCardInks.SealOnDark else NotesCardInks.Seal
    private val centered = style.layout == NotesCardLayout.Center && !grid

    private val margin: Float = when {
        grid -> if (style.frame == NotesCardFrame.None) 70f else 92f
        style.frame == NotesCardFrame.None -> 100f
        else -> 124f
    }
    private val bodySize = 38f * textScale
    private val lineStep = bodySize * LINE_EM
    private val footerHeight = if (centered || style.frame == NotesCardFrame.Gilt) 236f else 196f
    private val minHeight = when {
        style.layout == NotesCardLayout.Hero -> 1720f
        cover != null -> 1560f
        else -> 1380f
    }
    private val contentWidth = CARD_WIDTH - margin * 2f

    private val bodyPaint = textPaint(regular, bodySize, tone.ink).apply { letterSpacing = 0.02f }
    private val labelPaint = textPaint(regular, 25f, if (centered) accent else tone.inkSoft).apply {
        letterSpacing = if (centered) 0.42f else 0.28f
    }
    private val titlePaint = textPaint(bold, if (grid) 46f else 60f, tone.ink)
    private val originalPaint = textPaint(regular, 30f, tone.inkSoft)
    private val smallPaint = textPaint(regular, 24f, tone.inkSoft).apply { letterSpacing = 0.08f }
    private val signPaint = textPaint(bold, 34f, tone.ink).apply { letterSpacing = 0.06f }
    private val datePaint = textPaint(regular, 25f, tone.inkSoft).apply { letterSpacing = 0.12f }
    private val statValuePaint = textPaint(bold, 40f, if (style.layout == NotesCardLayout.Side && !tone.dark) tone.ink else accent)
    private val statLabelPaint = textPaint(regular, 21f, tone.inkSoft).apply { letterSpacing = 0.16f }

    private val layout: StaticLayout? = if (grid) null else bodyLayout(body, bodyPaint, contentWidth.roundToInt(), LINE_EM)
    private val manuscript: ManuscriptGrid? =
        if (grid) manuscriptGrid(body, MANUSCRIPT_COLUMNS, signature?.takeIf { options.signOff }) else null
    private val gridCell = (CARD_WIDTH - margin * 2f - GRID_FRAME_PAD * 2f) / MANUSCRIPT_COLUMNS
    private val gridGap = gridCell * 0.34f

    private class Page(val index: Int, val lines: IntRange, val top: Float, val height: Float, val last: Boolean)

    private val pages: List<Page>
    override val shownChars: Int?

    init {
        if (manuscript != null) {
            val firstTop = drawGridHeader(null, first = true)
            val contTop = drawGridHeader(null, first = false)
            val gridHeight = MANUSCRIPT_ROWS * gridCell + (MANUSCRIPT_ROWS - 1) * gridGap + GRID_FRAME_PAD * 2f
            val total = ceil(manuscript.rows / MANUSCRIPT_ROWS.toFloat()).toInt().coerceAtLeast(1)
            val count = total.coerceAtMost(MAX_PAGES)
            pages = (0 until count).map { i ->
                val top = if (i == 0) firstTop else contTop
                val note = if (i == count - 1 && total > count) TRUNCATION_NOTE_HEIGHT else 0f
                Page(i, i * MANUSCRIPT_ROWS until (i + 1) * MANUSCRIPT_ROWS, top, top + gridHeight + note + GRID_FOOTER, i == count - 1)
            }
            shownChars = if (total > count) {
                manuscript.cells.filter { it.row < count * MANUSCRIPT_ROWS && !it.signOff && !it.hanging }
                    .sumOf { it.text.codePointCount(0, it.text.length) }
            } else {
                null
            }
        } else {
            val l = layout!!
            val firstTop = drawHeader(null, first = true)
            val contTop = drawHeader(null, first = false)
            val closing = closingHeight()
            val (ranges, shown) = paginate(
                l,
                capacity = { i -> PAGE_MAX - (if (i == 0) firstTop else contTop) - footerHeight - BODY_BOTTOM_GAP },
                closing = closing,
                slack = PAGE_SLACK,
            )
            shownChars = shown
            pages = ranges.mapIndexed { i, r ->
                val last = i == ranges.lastIndex
                val top = if (i == 0) firstTop else contTop
                val bodyHeight = l.getLineBottom(r.last) - l.getLineTop(r.first).toFloat()
                val note = if (last && shown != null) TRUNCATION_NOTE_HEIGHT else 0f
                val natural = top + bodyHeight + BODY_BOTTOM_GAP + (if (last) closing + note else 0f) + footerHeight
                Page(i, r, top, max(natural, if (i == 0) minHeight else 0f), last)
            }
        }
    }

    override val pageCount: Int get() = pages.size
    override fun pageHeight(index: Int): Int = pages[index.coerceIn(0, pages.lastIndex)].height.roundToInt()

    override fun drawPage(canvas: Canvas, index: Int) {
        val page = pages[index]
        drawBackground(canvas, page.height, first = index == 0)
        if (grid) drawGridPage(canvas, page) else drawFlowPage(canvas, page)
    }

    // ============================================================================================
    // 背景
    // ============================================================================================

    private fun drawBackground(canvas: Canvas, h: Float, first: Boolean) {
        val w = CARD_WIDTH.toFloat()
        when (style.paper) {
            NotesCardPaper.Ink -> {
                canvas.drawRect(0f, 0f, w, h, Paint().apply {
                    shader = LinearGradient(0f, 0f, 0f, h, tone.paper, tone.paperShade, Shader.TileMode.CLAMP)
                })
                if (style.layout != NotesCardLayout.Hero) coverGlow(canvas, if (first) 1100f else 520f)
            }
            NotesCardPaper.CoverBackdrop -> {
                if (!drawSoft(canvas, RectF(0f, 0f, w, h), saturation = 1.2f, brightness = 1f)) canvas.drawColor(tone.paper)
                canvas.drawRect(0f, 0f, w, h, Paint().apply {
                    shader = LinearGradient(
                        0f, 0f, 0f, h,
                        intArrayOf(withAlpha(tone.paper, 0.42f), withAlpha(tone.paper, 0.72f), withAlpha(tone.paperShade, 0.86f)),
                        floatArrayOf(0f, 0.38f, 1f),
                        Shader.TileMode.CLAMP,
                    )
                })
            }
            else -> canvas.drawColor(tone.paper)
        }
        paperGrain(canvas, w, h, tone.fiber, tone.grain)
        if (!tone.dark) vignette(canvas, w, h, tone.paperShade)
        if (style.layout == NotesCardLayout.Hero && !grid) {
            if (first) hero(canvas, heroHeight()) else coverBand(canvas, 240f)
        }
        when (style.frame) {
            NotesCardFrame.None -> Unit
            NotesCardFrame.Hairline -> canvas.drawRect(40f, 40f, w - 40f, h - 40f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.style = Paint.Style.STROKE
                strokeWidth = 1.4f
                color = withAlpha(accent, 0.55f)
            })
            NotesCardFrame.Gilt -> giltFrame(canvas, w, h)
        }
    }

    private fun giltFrame(canvas: Canvas, w: Float, h: Float) {
        val outer = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.8f
            color = withAlpha(accent, 0.78f)
        }
        val inner = Paint(outer).apply {
            strokeWidth = 0.9f
            color = withAlpha(accent, 0.46f)
        }
        canvas.drawRect(44f, 44f, w - 44f, h - 44f, outer)
        canvas.drawRect(56f, 56f, w - 56f, h - 56f, inner)
        val diamond = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(accent, 0.88f) }
        diamondAt(canvas, 50f, 50f, 7f, diamond)
        diamondAt(canvas, w - 50f, 50f, 7f, diamond)
        diamondAt(canvas, 50f, h - 50f, 7f, diamond)
        diamondAt(canvas, w - 50f, h - 50f, 7f, diamond)
    }

    /** 墨色纸：封面化成一团晕光铺在顶上，往下融进墨色。 */
    private fun coverGlow(canvas: Canvas, height: Float) {
        if (assets.soft == null) return
        val w = CARD_WIDTH.toFloat()
        val layer = canvas.saveLayer(0f, 0f, w, height, null)
        drawSoft(canvas, RectF(0f, 0f, w, height), saturation = 1.15f, brightness = 1f, alpha = 150)
        canvas.drawRect(0f, 0f, w, height, Paint().apply {
            shader = LinearGradient(0f, 0f, 0f, height, Color.BLACK, Color.TRANSPARENT, Shader.TileMode.CLAMP)
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        })
        canvas.restoreToCount(layer)
        canvas.drawRect(0f, 0f, w, height, Paint().apply {
            shader = LinearGradient(0f, 0f, 0f, height, withAlpha(tone.paper, 0.35f), withAlpha(tone.paper, 0f), Shader.TileMode.CLAMP)
        })
        noise(canvas, 0f, 0f, w, height, 0.035f)
    }

    /** 封面通栏：大图铺满上半张，下沿融进纸色；顶上压一层淡影托住标签。 */
    private fun hero(canvas: Canvas, height: Float) {
        val w = CARD_WIDTH.toFloat()
        val bitmap = cover
        if (bitmap != null) {
            drawCropped(canvas, bitmap, RectF(0f, 0f, w, height))
        } else {
            canvas.drawRect(0f, 0f, w, height, Paint().apply {
                shader = LinearGradient(0f, 0f, w, height, withAlpha(accent, 0.85f), tone.paperShade, Shader.TileMode.CLAMP)
            })
        }
        canvas.drawRect(0f, height * 0.36f - 1f, w, height + 1f, Paint().apply {
            shader = LinearGradient(
                0f, height * 0.36f, 0f, height,
                intArrayOf(withAlpha(tone.paper, 0f), withAlpha(tone.paper, 0.72f), tone.paper),
                floatArrayOf(0f, 0.62f, 1f),
                Shader.TileMode.CLAMP,
            )
        })
        canvas.drawRect(0f, 0f, w, 220f, Paint().apply {
            shader = LinearGradient(0f, 0f, 0f, 220f, 0x55000000, 0x00000000, Shader.TileMode.CLAMP)
        })
    }

    /** 封面通栏的续页：顶上一条模糊的封面色带。 */
    private fun coverBand(canvas: Canvas, height: Float) {
        val w = CARD_WIDTH.toFloat()
        if (cover == null || !drawSoft(canvas, RectF(0f, 0f, w, height), saturation = 1.1f, brightness = 1f, alpha = 130)) {
            canvas.drawRect(0f, 0f, w, height, Paint().apply { color = withAlpha(accent, 0.2f) })
        }
        canvas.drawRect(0f, 0f, w, height + 1f, Paint().apply {
            shader = LinearGradient(0f, 0f, 0f, height, withAlpha(tone.paper, 0.2f), tone.paper, Shader.TileMode.CLAMP)
        })
    }

    private fun heroHeight(): Float = if (cover != null) 820f else 560f

    // ============================================================================================
    // 书名栏
    // ============================================================================================

    /** 书名栏；[canvas] 为 null 时只量高度。返回正文起点。 */
    private fun drawHeader(canvas: Canvas?, first: Boolean): Float = when {
        !first -> continuationHeader(canvas)
        style.layout == NotesCardLayout.Center -> centerHeader(canvas)
        style.layout == NotesCardLayout.Hero -> heroHeader(canvas)
        style.layout == NotesCardLayout.Plain -> compactHeader(canvas)
        else -> sideHeader(canvas)
    }

    private fun titleLayout(width: Float = contentWidth, center: Boolean = false): StaticLayout =
        staticLayout(content.title, titlePaint, width.roundToInt(), maxLines = 3, center = center)

    private fun smallTitle(center: Boolean, width: Float = contentWidth, lines: Int = 1): StaticLayout =
        staticLayout(content.title, textPaint(bold, 34f, tone.ink), width.roundToInt(), maxLines = lines, center = center)

    private fun originalLayout(width: Float, center: Boolean = false): StaticLayout? =
        originalText()?.let { staticLayout(it, originalPaint, width.roundToInt(), maxLines = 2, center = center) }

    /** 续页：一张小封面 + 「书笺 · 续」+ 书名（单独转发其中一张，也看得出是哪部游戏）。 */
    private fun continuationHeader(canvas: Canvas?): Float {
        val cx = CARD_WIDTH / 2f
        var y = if (style.layout == NotesCardLayout.Hero) 72f else 100f
        val thumb = cover
        if (centered) {
            if (thumb != null) {
                val rect = RectF(cx - THUMB_SMALL_W / 2f, y, cx + THUMB_SMALL_W / 2f, y + THUMB_SMALL_W / COVER_ASPECT)
                canvas?.let { thumbnail(it, thumb, rect) }
                y = rect.bottom + 34f
            }
            canvas?.let { drawCentered(it, "—  ${labelText(false)}  —", cx, y + 25f, labelPaint) }
            y += 25f + 34f
            val title = smallTitle(center = true)
            canvas?.let { drawLayout(it, title, margin, y) }
            y += title.height + 30f
            canvas?.let { ornament(it, cx, y, 170f, withAlpha(accent, 0.8f)) }
            return y + 58f
        }
        val textLeft = margin + if (thumb != null) THUMB_SMALL_W + 28f else 0f
        val title = smallTitle(center = false, width = CARD_WIDTH - margin - textLeft, lines = 2)
        val textHeight = 25f + 18f + title.height
        val blockHeight = max(textHeight, if (thumb != null) THUMB_SMALL_W / COVER_ASPECT else 0f)
        val textTop = y + (blockHeight - textHeight) / 2f
        if (canvas != null) {
            if (thumb != null) thumbnail(canvas, thumb, RectF(margin, y, margin + THUMB_SMALL_W, y + THUMB_SMALL_W / COVER_ASPECT))
            canvas.drawText(labelText(false), textLeft, textTop + 25f, labelPaint)
            drawLayout(canvas, title, textLeft, textTop + 25f + 18f)
        }
        y += blockHeight + 30f
        canvas?.let { accentBar(it, margin, y) }
        return y + 58f
    }

    /** 封面在侧：左边标签、书名、原名，右边斜贴一张封面；下面数据栏。 */
    private fun sideHeader(canvas: Canvas?): Float {
        var y = 124f
        canvas?.drawText(labelText(true), margin, y + 25f, labelPaint)
        y += 25f + 36f
        val photo = cover
        val coverRect = photo?.let {
            val w = 212f
            RectF(CARD_WIDTH - margin - w, 104f, CARD_WIDTH - margin, 104f + w / COVER_ASPECT)
        }
        val textWidth = contentWidth - (coverRect?.let { it.width() + 52f } ?: 0f)
        val title = titleLayout(width = textWidth)
        canvas?.let { drawLayout(it, title, margin, y) }
        y += title.height
        originalLayout(textWidth)?.let { l ->
            y += 12f
            canvas?.let { drawLayout(it, l, margin, y) }
            y += l.height
        }
        if (photo != null && coverRect != null) {
            canvas?.let { pinnedCover(it, photo, coverRect) }
            y = max(y, coverRect.bottom + 8f)
        }
        y += 46f
        if (stats.isNotEmpty()) {
            canvas?.let { statsStrip(it, y) }
            y += STATS_HEIGHT + 44f
        } else {
            canvas?.let { ornament(it, CARD_WIDTH / 2f, y, contentWidth / 2f, withAlpha(tone.inkSoft, 0.5f)) }
            y += 48f
        }
        return y + 16f
    }

    /** 封面小图：书名左边一张不斜的小封面，右边标签、书名、原名，竖向居中；下面数据栏。 */
    private fun compactHeader(canvas: Canvas?): Float {
        var y = 120f
        val thumb = cover
        val thumbHeight = THUMB_W / COVER_ASPECT
        val textLeft = margin + if (thumb != null) THUMB_W + 40f else 0f
        val textWidth = CARD_WIDTH - margin - textLeft
        val title = titleLayout(width = textWidth)
        val original = originalLayout(textWidth)
        val textHeight = 25f + 30f + title.height + (original?.let { it.height + 12f } ?: 0f)
        val blockHeight = max(textHeight, if (thumb != null) thumbHeight else 0f)
        val textTop = y + (blockHeight - textHeight) / 2f
        if (canvas != null) {
            if (thumb != null) thumbnail(canvas, thumb, RectF(margin, y, margin + THUMB_W, y + thumbHeight))
            canvas.drawText(labelText(true), textLeft, textTop + 25f, labelPaint)
            val ty = textTop + 25f + 30f
            drawLayout(canvas, title, textLeft, ty)
            original?.let { drawLayout(canvas, it, textLeft, ty + title.height + 12f) }
        }
        y += blockHeight + 48f
        if (stats.isNotEmpty()) {
            canvas?.let { statsStrip(it, y) }
            y += STATS_HEIGHT + 44f
        } else {
            canvas?.let { accentBar(it, margin, y) }
            y += 48f
        }
        return y + 16f
    }

    /** 封面居中：标签、描框的封面、书名、原名都居中；下面数据栏与一道菱饰。 */
    private fun centerHeader(canvas: Canvas?): Float {
        val cx = CARD_WIDTH / 2f
        var y = 156f
        canvas?.let { drawCentered(it, "—  ${labelText(true)}  —", cx, y + 25f, labelPaint) }
        y += 25f + 44f
        cover?.let { bitmap ->
            val w = if (style.paper == NotesCardPaper.CoverBackdrop) 330f else 236f
            val rect = RectF(cx - w / 2f, y, cx + w / 2f, y + w / COVER_ASPECT)
            canvas?.let { framedCover(it, bitmap, rect) }
            y = rect.bottom + 50f
        }
        val title = titleLayout(center = true)
        canvas?.let { drawLayout(it, title, margin, y) }
        y += title.height
        originalLayout(contentWidth, center = true)?.let { l ->
            y += 12f
            canvas?.let { drawLayout(it, l, margin, y) }
            y += l.height
        }
        y += 44f
        if (stats.isNotEmpty()) {
            canvas?.let { statsStrip(it, y) }
            y += STATS_HEIGHT + 40f
        }
        canvas?.let { ornament(it, cx, y, 170f, withAlpha(accent, 0.8f)) }
        return y + 66f
    }

    /** 封面通栏：书名压在封面淡出的那一段上，白字标签在封面顶上。 */
    private fun heroHeader(canvas: Canvas?): Float {
        val hero = heroHeight()
        val title = titleLayout()
        val original = originalLayout(contentWidth)
        val block = title.height + (original?.let { it.height + 12f } ?: 0f)
        var y = max(hero + 40f - block, hero * 0.5f)
        if (canvas != null) {
            val label = textPaint(regular, 25f, Color.WHITE).apply {
                letterSpacing = 0.28f
                setShadowLayer(8f, 0f, 2f, 0x66000000)
            }
            canvas.drawText(labelText(true), margin, 96f, label)
            drawLayout(canvas, title, margin, y)
        }
        y += title.height
        original?.let { l ->
            y += 12f
            canvas?.let { drawLayout(it, l, margin, y) }
            y += l.height
        }
        y += 44f
        if (stats.isNotEmpty()) {
            canvas?.let { statsStrip(it, y) }
            y += STATS_HEIGHT + 40f
        } else {
            canvas?.let { accentBar(it, margin, y) }
            y += 40f
        }
        return y + 20f
    }

    // ============================================================================================
    // 正文、落款与页脚
    // ============================================================================================

    private fun drawFlowPage(canvas: Canvas, page: Page) {
        val h = page.height
        drawHeader(canvas, first = page.index == 0)
        val l = layout ?: return
        val bodyBottom = l.getLineBottom(page.lines.last).toFloat() - l.getLineTop(page.lines.first) + page.top
        val footerTop = h - footerHeight
        if (style.lines == NotesCardLines.Ruled) drawRules(canvas, l, page, footerTop)
        if (style.layout == NotesCardLayout.Hero && page.index == 0) {
            canvas.drawText("“", margin - 40f, page.top + 64f, textPaint(bold, 190f, withAlpha(accent, 0.12f)))
        }
        drawLines(canvas, l, page.lines.first, page.lines.last, margin, page.top)
        var y = bodyBottom + BODY_BOTTOM_GAP
        if (page.last) {
            shownChars?.let {
                drawCentered(canvas, truncationNote(it), CARD_WIDTH / 2f, y + 38f, smallPaint)
                y += TRUNCATION_NOTE_HEIGHT
            }
            drawClosing(canvas, y)
        }
        drawFooter(canvas, page.index, h)
    }

    /** 横线：每一行落在一道淡线上，写完后横线一直延到落款前；左侧一道朱色页边线。 */
    private fun drawRules(canvas: Canvas, l: StaticLayout, page: Page, footerTop: Float) {
        val rule = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tone.rule
            strokeWidth = 1.6f
        }
        val lineTop = l.getLineTop(page.lines.first)
        val under = bodyPaint.descent() + 7f
        var lastY = page.top
        for (line in page.lines) {
            val y = page.top + l.getLineBaseline(line) - lineTop + under
            canvas.drawLine(margin, y, CARD_WIDTH - margin, y, rule)
            lastY = y
        }
        val stop = if (page.last) footerTop - closingHeight() - 10f else footerTop - 20f
        var y = lastY + lineStep
        while (y < stop) {
            canvas.drawLine(margin, y, CARD_WIDTH - margin, y, rule)
            lastY = y
            y += lineStep
        }
        canvas.drawLine(margin - 34f, page.top - 28f, margin - 34f, lastY + 12f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(accent, 0.38f)
            strokeWidth = 2f
        })
    }

    private fun closingHeight(): Float {
        var text = 0f
        if (options.signOff && signature != null) text += 52f
        if (options.written) text += 40f
        val seal = if (options.seal) SEAL_SIZE + 10f else 0f
        val h = max(text, seal)
        return if (h <= 0f) 0f else CLOSING_TOP_GAP + h
    }

    /** 落款：右下角「—— 署名」与写作日期，右边盖一枚印。 */
    private fun drawClosing(canvas: Canvas, top: Float) {
        if (closingHeight() <= 0f) return
        val right = CARD_WIDTH - margin
        val textRight = right - if (options.seal) SEAL_SIZE + 30f else 0f
        var y = top + CLOSING_TOP_GAP
        val signed = options.signOff && signature != null
        if (signed) {
            drawRight(canvas, "——  $signature", textRight, y + 36f, signPaint)
            y += 52f
        }
        if (options.written) {
            drawRight(canvas, writtenText(), textRight, y + 30f, datePaint)
            y += 40f
        }
        if (options.seal) {
            val cy = if (signed || options.written) (top + CLOSING_TOP_GAP + y) / 2f else top + CLOSING_TOP_GAP + SEAL_SIZE / 2f
            seal(canvas, right - SEAL_SIZE / 2f, cy, SEAL_SIZE, -7f, sealColor, if (tone.dark) tone.paperShade else tone.paper)
        }
    }

    private fun drawFooter(canvas: Canvas, index: Int, h: Float) {
        val credits = credits()
        val pageText = if (pages.size > 1) "${index + 1} / ${pages.size}" else null
        if (centered || style.frame == NotesCardFrame.Gilt) {
            val base = h - 106f
            diamondAt(canvas, CARD_WIDTH / 2f, base - 52f, 6f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(accent, 0.8f) })
            if (credits.isNotEmpty()) drawCentered(canvas, ellipsize(credits, smallPaint, contentWidth), CARD_WIDTH / 2f, base, smallPaint)
            pageText?.let { drawCentered(canvas, it, CARD_WIDTH / 2f, base + 36f, smallPaint) }
            return
        }
        val base = h - 84f
        canvas.drawLine(margin, base - 42f, CARD_WIDTH - margin, base - 42f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(tone.inkSoft, 0.3f)
            strokeWidth = 1.2f
        })
        var x = margin
        if (style.layout == NotesCardLayout.Hero || style.layout == NotesCardLayout.Plain) {
            canvas.drawRect(x, base - 10f, x + 28f, base - 6f, Paint().apply { color = accent })
            x += 42f
        }
        if (credits.isNotEmpty()) canvas.drawText(ellipsize(credits, smallPaint, CARD_WIDTH - margin - x - 120f), x, base, smallPaint)
        pageText?.let { drawRight(canvas, it, CARD_WIDTH - margin, base, smallPaint) }
    }

    // ============================================================================================
    // 稿纸
    // ============================================================================================

    /** 稿纸的书名栏：左边一张小封面（续页更小），右边标签、书名与一行资料，首页右上角盖印。 */
    private fun drawGridHeader(canvas: Canvas?, first: Boolean): Float {
        val top = if (first) 104f else 92f
        val thumb = cover
        val thumbW = if (first) THUMB_GRID_W else THUMB_SMALL_W
        val thumbH = thumbW / COVER_ASPECT
        val textLeft = margin + if (thumb != null) thumbW + 32f else 0f
        val withSeal = first && options.seal
        val sealRoom = if (withSeal) SEAL_SIZE + 24f else 0f
        val textWidth = CARD_WIDTH - margin - textLeft - sealRoom
        val label = if (first) "${labelText(true)}  ·  ${strings.gridSpec}" else labelText(false)
        val title = if (first) {
            staticLayout(content.title, titlePaint, textWidth.roundToInt(), maxLines = 2)
        } else {
            staticLayout(content.title, textPaint(bold, 34f, tone.ink), textWidth.roundToInt(), maxLines = 1)
        }
        val meta = if (first) {
            buildList {
                originalText()?.let { add(it) }
                stats.forEach { (name, value) -> add("$name $value") }
            }.joinToString("  ·  ").takeIf { it.isNotEmpty() }?.let { staticLayout(it, smallPaint, textWidth.roundToInt(), maxLines = 2) }
        } else {
            null
        }
        val textHeight = 25f + 30f + title.height + (meta?.let { it.height + 14f } ?: 0f)
        val blockHeight = maxOf(textHeight, if (thumb != null) thumbH else 0f, if (withSeal) SEAL_SIZE else 0f)
        val textTop = top + (blockHeight - textHeight) / 2f
        if (canvas != null) {
            if (thumb != null) thumbnail(canvas, thumb, RectF(margin, top, margin + thumbW, top + thumbH))
            canvas.drawText(ellipsize(label, labelPaint, textWidth), textLeft, textTop + 25f, labelPaint)
            drawLayout(canvas, title, textLeft, textTop + 25f + 30f)
            meta?.let { drawLayout(canvas, it, textLeft, textTop + 25f + 30f + title.height + 14f) }
            if (withSeal) seal(canvas, CARD_WIDTH - margin - SEAL_SIZE / 2f, top + SEAL_SIZE / 2f, SEAL_SIZE, -6f, sealColor, tone.paper)
        }
        return top + blockHeight + 34f
    }

    private fun drawGridPage(canvas: Canvas, page: Page) {
        val h = page.height
        drawGridHeader(canvas, first = page.index == 0)
        val grid = manuscript ?: return
        val left = margin + GRID_FRAME_PAD
        val top = page.top + GRID_FRAME_PAD
        val right = left + gridCell * MANUSCRIPT_COLUMNS
        val bottom = top + MANUSCRIPT_ROWS * gridCell + (MANUSCRIPT_ROWS - 1) * gridGap
        canvas.drawRect(left - GRID_FRAME_PAD, top - GRID_FRAME_PAD, right + GRID_FRAME_PAD, bottom + GRID_FRAME_PAD, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = withAlpha(accent, 0.85f)
            strokeWidth = 2.4f
        })
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = withAlpha(accent, 0.55f)
            strokeWidth = 1.3f
        }
        for (r in 0 until MANUSCRIPT_ROWS) {
            val rowTop = top + r * (gridCell + gridGap)
            canvas.drawRect(left, rowTop, right, rowTop + gridCell, line)
            for (c in 1 until MANUSCRIPT_COLUMNS) {
                val x = left + c * gridCell
                canvas.drawLine(x, rowTop, x, rowTop + gridCell, line)
            }
        }
        val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(accent, 0.8f) }
        diamondAt(canvas, (left + right) / 2f, top - GRID_FRAME_PAD / 2f - 1f, 4f, mark)
        diamondAt(canvas, (left + right) / 2f, bottom + GRID_FRAME_PAD / 2f + 1f, 4f, mark)
        val scale = 0.64f * textScale
        val full = textPaint(regular, gridCell * scale, tone.ink)
        val half = textPaint(regular, gridCell * scale * 0.82f, tone.ink)
        val sign = textPaint(bold, gridCell * scale, tone.ink)
        val firstRow = page.lines.first
        for (cell in grid.cells) {
            val r = cell.row - firstRow
            if (r < 0 || r >= MANUSCRIPT_ROWS) continue
            val rowTop = top + r * (gridCell + gridGap)
            val cellLeft = left + cell.col * gridCell
            if (cell.half) {
                val baseline = rowTop + gridCell / 2f - (half.ascent() + half.descent()) / 2f
                cell.text.forEachIndexed { i, ch ->
                    if (ch == ' ') return@forEachIndexed
                    val s = ch.toString()
                    canvas.drawText(s, cellLeft + gridCell * (0.25f + 0.5f * i) - half.measureText(s) / 2f, baseline, half)
                }
            } else {
                val paint = if (cell.signOff) sign else full
                val baseline = rowTop + gridCell / 2f - (paint.ascent() + paint.descent()) / 2f
                val x = if (cell.hanging) right + 2f else cellLeft + (gridCell - paint.measureText(cell.text)) / 2f
                canvas.drawText(cell.text, x, baseline, paint)
            }
        }
        if (page.last) shownChars?.let { drawCentered(canvas, truncationNote(it), CARD_WIDTH / 2f, bottom + GRID_FRAME_PAD + 48f, smallPaint) }
        val base = h - 62f
        val spec = buildList {
            add("(${strings.gridSpec})")
            if (options.written) add(writtenText())
        }.joinToString("  ")
        canvas.drawText(spec, margin, base, smallPaint)
        val credits = credits()
        if (credits.isNotEmpty()) {
            drawRight(canvas, ellipsize(credits, smallPaint, contentWidth - smallPaint.measureText(spec) - 40f), CARD_WIDTH - margin, base, smallPaint)
        }
        if (pages.size > 1) drawCentered(canvas, "${page.index + 1} / ${pages.size}", CARD_WIDTH / 2f, base - 40f, smallPaint)
    }

    // ============================================================================================
    // 小件
    // ============================================================================================

    /** 数据栏：上下两道发丝线，中间几格「数值 / 标签」，格与格之间一道竖线。 */
    private fun statsStrip(canvas: Canvas, top: Float) {
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (tone.dark || centered) withAlpha(accent, 0.45f) else withAlpha(tone.inkSoft, 0.32f)
            strokeWidth = 1.2f
        }
        val left = margin
        val right = CARD_WIDTH - margin
        canvas.drawLine(left, top, right, top, line)
        canvas.drawLine(left, top + STATS_HEIGHT, right, top + STATS_HEIGHT, line)
        val cell = (right - left) / stats.size
        stats.forEachIndexed { i, (label, value) ->
            val cx = left + cell * (i + 0.5f)
            drawCentered(canvas, ellipsize(value, statValuePaint, cell - 16f), cx, top + 64f, statValuePaint)
            drawCentered(canvas, ellipsize(label, statLabelPaint, cell - 16f), cx, top + 104f, statLabelPaint)
            if (i > 0) canvas.drawLine(left + cell * i, top + 26f, left + cell * i, top + STATS_HEIGHT - 26f, line)
        }
    }

    private fun ornament(canvas: Canvas, cx: Float, y: Float, half: Float, color: Int) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            strokeWidth = 1.3f
        }
        canvas.drawLine(cx - half, y, cx - 18f, y, paint)
        canvas.drawLine(cx + 18f, y, cx + half, y, paint)
        diamondAt(canvas, cx, y, 6.5f, paint)
        canvas.drawCircle(cx - half, y, 2.4f, paint)
        canvas.drawCircle(cx + half, y, 2.4f, paint)
    }

    private fun accentBar(canvas: Canvas, x: Float, y: Float) {
        canvas.drawRect(x, y, x + 56f, y + 5f, Paint().apply { color = accent })
    }

    /** 一张不斜的小封面：细边、淡投影。 */
    private fun thumbnail(canvas: Canvas, bitmap: Bitmap, rect: RectF) {
        canvas.drawRect(rect, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tone.paperShade
            setShadowLayer(16f, 0f, 6f, if (tone.dark) 0x90000000.toInt() else 0x30000000)
        })
        drawCropped(canvas, bitmap, rect)
        canvas.drawRect(rect, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.5f
            color = withAlpha(if (tone.dark) accent else tone.inkSoft, 0.5f)
        })
    }

    /** 封面在侧：像照片一样斜贴着，白边、柔和投影，上沿压一条和纸胶带。 */
    private fun pinnedCover(canvas: Canvas, bitmap: Bitmap, rect: RectF) {
        canvas.save()
        val rotation = 2.6f
        canvas.rotate(rotation, rect.centerX(), rect.centerY())
        canvas.drawRect(rect, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = NotesCardInks.PhotoFrame
            setShadowLayer(22f, 0f, 10f, if (tone.dark) 0x80000000.toInt() else 0x40000000)
        })
        val photo = RectF(rect.left + 9f, rect.top + 9f, rect.right - 9f, rect.bottom - 9f)
        drawCropped(canvas, bitmap, photo)
        canvas.restore()
        canvas.save()
        canvas.rotate(-3.5f, rect.centerX(), rect.top)
        val tapeW = rect.width() * 0.5f
        val tape = RectF(rect.centerX() - tapeW / 2f, rect.top - 18f, rect.centerX() + tapeW / 2f, rect.top + 16f)
        canvas.drawRect(tape, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = NotesCardInks.Tape })
        val stripe = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x26FFFFFF
            strokeWidth = 3f
        }
        var x = tape.left + 6f
        while (x < tape.right) {
            canvas.drawLine(x, tape.top, x + 10f, tape.bottom, stripe)
            x += 14f
        }
        canvas.restore()
    }

    /** 封面居中：嵌在点缀色细框里，外面一圈同色的晕（封面铺底时投影更重）。 */
    private fun framedCover(canvas: Canvas, bitmap: Bitmap, rect: RectF) {
        val poster = style.paper == NotesCardPaper.CoverBackdrop
        canvas.drawRect(rect, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tone.paperShade
            if (poster) {
                setShadowLayer(48f, 0f, 22f, 0xB0000000.toInt())
            } else {
                setShadowLayer(38f, 0f, 0f, withAlpha(accent, if (tone.dark) 0.38f else 0.28f))
            }
        })
        drawCropped(canvas, bitmap, rect)
        canvas.drawRect(rect.left - 7f, rect.top - 7f, rect.right + 7f, rect.bottom + 7f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = withAlpha(accent, 0.9f)
        })
    }

    private companion object {
        const val LINE_EM = 1.9f
        const val BODY_BOTTOM_GAP = 36f
        const val CLOSING_TOP_GAP = 40f
        const val TRUNCATION_NOTE_HEIGHT = 64f
        const val STATS_HEIGHT = 132f
        const val SEAL_SIZE = 116f
        const val THUMB_W = 168f
        const val THUMB_GRID_W = 132f
        const val THUMB_SMALL_W = 72f
        const val GRID_FRAME_PAD = 12f
        const val GRID_FOOTER = 150f
        const val MANUSCRIPT_COLUMNS = 20
        const val MANUSCRIPT_ROWS = 20
    }
}

// ================================================================================================
// 稿纸排字与封面色纸
// ================================================================================================

/** 稿纸上的一格：第几行第几列，格里的字（半角两字一格），[hanging] = 挂在行尾格外的句读，[signOff] = 落款。 */
internal data class ManuscriptCell(
    val row: Int,
    val col: Int,
    val text: String,
    val half: Boolean = false,
    val hanging: Boolean = false,
    val signOff: Boolean = false,
)

internal class ManuscriptGrid(val cells: List<ManuscriptCell>, val rows: Int)

/** 不能出现在行首 / 列首的句读：换行后第一格是它们时，挂到上一行行尾的格外（原稿用纸的「ぶら下げ」）。 */
internal const val HANGING_PUNCTUATION = "，。、．！？」』）】〕》〉…‥\u30FB：；!?,.)]"

/**
 * 稿纸排字：每段另起一行、段首空一格（段落本来就以空白开头的不再空）；全角字一格一字，半角字母数字两字一格；
 * 全角空格空一格；换行后落在行首的句读挂到上一行行尾。[signOff] 不为空时空一行，在最后一行靠右落款（右边留一格）。
 */
internal fun manuscriptGrid(text: String, columns: Int, signOff: String?): ManuscriptGrid {
    val cells = ArrayList<ManuscriptCell>()
    var row = 0
    text.split('\n').forEachIndexed { index, paragraph ->
        if (index > 0) row++
        val units = graphemes(paragraph.trimEnd())
        if (units.isEmpty()) return@forEachIndexed
        var col = if (paragraph.first().isWhitespace()) 0 else 1
        var wrapped = false
        var i = 0
        while (i < units.size) {
            if (col >= columns) {
                row++
                col = 0
                wrapped = true
            }
            val unit = units[i]
            if (col == 0 && wrapped && unit in HANGING_PUNCTUATION && cells.lastOrNull()?.row == row - 1) {
                cells += ManuscriptCell(row - 1, columns, unit, hanging = true)
                i++
                if (i == units.size) row--
                wrapped = false
                continue
            }
            wrapped = false
            when {
                unit == "　" -> col++
                isHalfWidth(unit) -> {
                    val next = units.getOrNull(i + 1)
                    val pair = if (next != null && isHalfWidth(next)) unit + next else unit
                    if (pair.isNotBlank()) cells += ManuscriptCell(row, col, pair, half = true)
                    col++
                    i += pair.length - 1
                }
                else -> {
                    cells += ManuscriptCell(row, col, unit)
                    col++
                }
            }
            i++
        }
    }
    var rows = row + 1
    if (!signOff.isNullOrBlank()) {
        val name = graphemes("——" + signOff.trim())
        var signRow = rows + 1
        var col = (columns - 1 - name.size).coerceAtLeast(0)
        for (unit in name) {
            if (col >= columns) {
                signRow++
                col = 0
            }
            cells += ManuscriptCell(signRow, col, unit, signOff = true)
            col++
        }
        rows = signRow + 1
    }
    return ManuscriptGrid(cells, rows)
}

internal fun isHalfWidth(unit: String): Boolean = unit.length == 1 && unit[0].code in 0x20..0x7E

/** 「封面色」纸：取封面主色的极淡一层（灰调封面回落象牙宣纸）。 */
private fun coverTintTone(color: Int): NotesCardTone? {
    val hsv = FloatArray(3)
    Color.colorToHSV(color, hsv)
    if (hsv[1] < 0.08f) return null
    val hue = hsv[0]
    val sat = hsv[1]
    val base = NotesCardTones.Ivory
    return NotesCardTone(
        paper = Color.HSVToColor(floatArrayOf(hue, (sat * 0.14f).coerceAtMost(0.07f), 0.975f)),
        paperShade = Color.HSVToColor(floatArrayOf(hue, (sat * 0.25f).coerceAtMost(0.14f), 0.9f)),
        ink = base.ink,
        inkSoft = base.inkSoft,
        rule = Color.HSVToColor(floatArrayOf(hue, (sat * 0.2f).coerceAtMost(0.1f), 0.88f)),
        fiber = base.fiber,
        grain = 0.6f,
        dark = false,
    )
}
