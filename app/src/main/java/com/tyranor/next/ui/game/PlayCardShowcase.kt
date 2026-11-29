package com.tyranor.next.ui.game

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import com.tyranor.next.R
import com.tyranor.next.core.game.notes.NotesCardOptions
import com.tyranor.next.core.game.notes.NotesCardTextSize
import com.tyranor.next.core.game.notes.PlayCardOptions
import com.tyranor.next.core.game.notes.PlayCardTemplate
import com.tyranor.next.core.game.playtime.PlaytimeSummary
import com.tyranor.next.core.game.playtime.playtimeHoursMinutes
import com.tyranor.next.theme.NotesCardInks
import com.tyranor.next.theme.NotesCardTones
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

private const val W = NotesCard.CARD_WIDTH.toFloat()

/** 游玩数据分享图上的固定字样（按界面语言取好再交进来）。带 `%s` 的按位置填数。 */
internal class PlayCardStrings(
    val brand: String,
    val asOf: String,
    val total: String,
    val days: String,
    val sessions: String,
    val longest: String,
    val average: String,
    val bestDay: String,
    val streak: String,
    val first: String,
    val last: String,
    val recent30: String,
    val unitHour: String,
    val unitMinute: String,
    val durationHm: String,
    val durationH: String,
    val durationM: String,
    val dayCount: String,
    val timesCount: String,
    val heatmapTitle: String,
    val monthsTitle: String,
    val hoursTitle: String,
    val weekTitle: String,
    val less: String,
    val more: String,
    val weekdays: List<String>,
    val monthTotal: String,
    val monthDays: String,
    val lateNight: String,
    val peakHour: String,
    val saveBanner: String,
    val saveNew: String,
    val slotLast: String,
    val slotLongest: String,
    val slotBest: String,
    val slotFirst: String,
    val sinceUnit: String,
    val advLine: String,
    val defaultSeal: String,
    val sinceToday: String,
    val slotOnlySession: String,
    val slotOnlyDay: String,
)

/**
 * 一张游玩数据分享图（只有一张）：以游玩数据为主体，书名栏、封面取景、点缀色、落款 / 印章 / 页脚沿用书笺图片的底座。
 * 落款与署名几项取自书笺图片的选项 [shared]，封面 / 原名 / 引擎 / 点缀色取自 [play]。
 */
internal abstract class PlayCard(
    assets: NotesCardAssets,
    content: NotesCardContent,
    strings: NotesCardStrings,
    protected val ps: PlayCardStrings,
    val play: PlayCardOptions,
    protected val summary: PlaytimeSummary,
    shared: NotesCardOptions,
    protected val locale: Locale,
) : NotesCard(
    assets,
    content,
    strings,
    shared.copy(accent = play.resolvedAccent, cover = play.cover, original = play.original, engine = play.engine, textSize = NotesCardTextSize.Medium),
    locale,
) {
    override val templateKey: Enum<*> get() = play.template
    override val sealText: String get() = options.sealCharacters.ifEmpty { ps.defaultSeal }
    override val pageCount: Int get() = 1
    override val shownChars: Int? get() = null

    /** 这一张的高度（构造时按勾选的几块量好）。 */
    protected abstract val height: Float
    override fun pageHeight(index: Int): Int = height.roundToInt()

    protected val zone: ZoneId = ZoneId.systemDefault()
    protected val sans: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    protected val sansLight: Typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
    protected val sansBold: Typeface = Typeface.create("sans-serif", Typeface.BOLD)
    protected val signOffName: String? = signature?.takeIf { options.signOff }
    protected val signOffText: String? = signOffName?.let { "—— $it" }

    // ---- 数据的写法 ----

    /** 「12 小时 34 分」（不满一小时「34 分钟」，整点「12 小时」）。 */
    protected fun duration(millis: Long): String {
        val (h, m) = playtimeHoursMinutes(millis)
        return when {
            h == 0L -> String.format(Locale.ROOT, ps.durationM, numbers.format(m))
            m == 0 -> String.format(Locale.ROOT, ps.durationH, numbers.format(h))
            else -> String.format(Locale.ROOT, ps.durationHm, numbers.format(h), numbers.format(m))
        }
    }

    /** 图表上的小字：「3:20」。 */
    protected fun clock(millis: Long): String {
        val (h, m) = playtimeHoursMinutes(millis)
        return String.format(Locale.ROOT, "%d:%02d", h, m)
    }

    protected fun days(n: Int): String = String.format(Locale.ROOT, ps.dayCount, numbers.format(n))
    protected fun times(n: Int): String = String.format(Locale.ROOT, ps.timesCount, numbers.format(n))

    protected fun dayText(epochDay: Long): String = LocalDate.ofEpochDay(epochDay).format(DAY)
    protected fun dayOf(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
    protected fun dateText(millis: Long): String = dayOf(millis).format(DAY)
    protected fun dateTime(millis: Long): String = Instant.ofEpochMilli(millis).atZone(zone).format(DATE_TIME)
    protected fun shortDay(epochDay: Long): String {
        val d = LocalDate.ofEpochDay(epochDay)
        return d.format(if (d.year == summary.today.year) SHORT_DAY else DAY)
    }

    protected fun monthShort(month: YearMonth): String = month.month.getDisplayName(TextStyle.SHORT_STANDALONE, locale)
    protected fun asOfText(): String = String.format(Locale.ROOT, ps.asOf, summary.today.format(DAY))
    protected fun playLabel(): String = if (options.engine) "${ps.brand}  ·  ${content.engine}" else ps.brand

    /** 深夜档（22 点到次日 4 点）占全部时长的百分比与最常玩的钟点；没有数据时为 null。 */
    protected fun nightAndPeak(): Pair<Int, Int>? {
        val total = summary.hours.sum()
        if (total <= 0L) return null
        val night = listOf(22, 23, 0, 1, 2, 3).sumOf { summary.hours[it] }
        val peak = summary.hours.indices.maxByOrNull { summary.hours[it] } ?: 0
        return (night * 100.0 / total).roundToInt() to peak
    }

    protected fun nightText(percent: Int): String = String.format(Locale.ROOT, ps.lateNight, numbers.format(percent))
    protected fun peakText(hour: Int): String = String.format(Locale.ROOT, ps.peakHour, numbers.format(hour))

    /** 热力格的深浅：0 = 没玩，1–4 按占最多那天的平方根分四档（玩得少的日子也看得见）。 */
    protected fun heatLevel(millis: Long, max: Long): Int =
        if (millis <= 0L || max <= 0L) 0 else (1 + (sqrt(millis.toDouble() / max) * 3.999).toInt()).coerceIn(1, 4)

    // ---- 画法 ----

    /** 字太长时按比例缩小到放得下（不低于原来的 [floor]）。 */
    protected fun fit(paint: TextPaint, text: String, width: Float, floor: Float = 0.6f): TextPaint {
        val w = paint.measureText(text)
        if (w <= width || w <= 0f) return paint
        return TextPaint(paint).apply { textSize = paint.textSize * max(floor, width / w) }
    }

    /**
     * 「128 小时 34 分」：数字用 [number]、单位用 [unit]，基线对齐；[draw] = false 时只量宽度。返回宽度。
     * 不满一小时只写分钟，整点不写「0 分」。
     */
    protected fun bigDuration(canvas: Canvas?, millis: Long, x: Float, baseline: Float, number: Paint, unit: Paint, minute: Paint = number): Float {
        val (h, m) = playtimeHoursMinutes(millis)
        var cx = x
        val gap = unit.textSize * 0.28f
        fun part(value: String, paint: Paint, label: String) {
            canvas?.drawText(value, cx, baseline, paint)
            cx += paint.measureText(value) + gap
            canvas?.drawText(label, cx, baseline, unit)
            cx += unit.measureText(label) + gap * 2.2f
        }
        if (h > 0L) part(numbers.format(h), number, ps.unitHour)
        if (m > 0 || h == 0L) part(numbers.format(m), if (h > 0L) minute else number, ps.unitMinute)
        return cx - x - gap * 2.2f
    }

    /** 区块标题：一枚菱形、标题、往右拉到底的细线，右端可以带一句注（图例、统计口径）。 */
    protected fun sectionTitle(canvas: Canvas, title: String, left: Float, right: Float, baseline: Float, ink: Int, soft: Int, rule: Int, accent: Int, note: String? = null) {
        val head = textPaint(bold, 30f, ink).apply { letterSpacing = 0.08f }
        diamondAt(canvas, left + 8f, baseline - 10f, 8f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent })
        canvas.drawText(title, left + 28f, baseline, head)
        var lineEnd = right
        if (note != null) {
            val notePaint = textPaint(regular, 22f, soft).apply { letterSpacing = 0.04f }
            drawRight(canvas, note, right, baseline - 2f, notePaint)
            lineEnd = right - notePaint.measureText(note) - 22f
        }
        val lineStart = left + 28f + head.measureText(title) + 22f
        if (lineEnd > lineStart) {
            canvas.drawLine(lineStart, baseline - 10f, lineEnd, baseline - 10f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = rule
                strokeWidth = 1.4f
            })
        }
    }

    /** 每日热力格：近 [weeks] 周一周一列（周一在上），上面标月份，左边标一三五日；今天描一圈。返回高度。 */
    protected fun heatmap(canvas: Canvas?, left: Float, top: Float, width: Float, weeks: Int, ink: Int, soft: Int, empty: Int, accent: Int): Float {
        val labelW = 54f
        val pitch = (width - labelW) / weeks
        val cell = pitch * 0.82f
        val monthsH = 38f
        val gridTop = top + monthsH
        val heightOut = monthsH + pitch * 7f
        if (canvas == null) return heightOut
        val grid = summary.heatmapWeeks(weeks)
        val max = summary.daily.values.maxOrNull() ?: 0L
        val small = textPaint(regular, 21f, soft)
        listOf(0, 2, 4, 6).forEach { row ->
            val label = ps.weekdays.getOrNull(row) ?: return@forEach
            canvas.drawText(label, left, gridTop + pitch * row + cell * 0.78f, small)
        }
        var lastLabelX = -999f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val todayDay = summary.today.toEpochDay()
        grid.forEachIndexed { w, column ->
            val x = left + labelW + pitch * w
            val firstOfMonth = column.firstOrNull { it != null && LocalDate.ofEpochDay(it).dayOfMonth == 1 }
                ?: column.firstOrNull()?.takeIf { w == 0 }
            if (firstOfMonth != null && x - lastLabelX > 72f) {
                canvas.drawText(monthShort(YearMonth.from(LocalDate.ofEpochDay(firstOfMonth))), x, top + 24f, small)
                lastLabelX = x
            }
            column.forEachIndexed { d, day ->
                if (day == null) return@forEachIndexed
                val y = gridTop + pitch * d
                val millis = summary.daily[day] ?: 0L
                paint.color = when (heatLevel(millis, max)) {
                    0 -> empty
                    1 -> withAlpha(accent, 0.3f)
                    2 -> withAlpha(accent, 0.52f)
                    3 -> withAlpha(accent, 0.76f)
                    else -> accent
                }
                val right = x + cell
                val bottom = y + cell
                canvas.drawRoundRect(x, y, right, bottom, cell * 0.22f, cell * 0.22f, paint)
                if (day == todayDay) {
                    canvas.drawRoundRect(x - 3f, y - 3f, right + 3f, bottom + 3f, cell * 0.3f, cell * 0.3f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        style = Paint.Style.STROKE
                        strokeWidth = 2.2f
                        color = ink
                    })
                }
            }
        }
        return heightOut
    }

    /** 热力格的图例「少 ▢▢▢▢▢ 多」，右对齐在 [right]。 */
    protected fun heatLegend(canvas: Canvas, right: Float, baseline: Float, soft: Int, empty: Int, accent: Int) {
        val small = textPaint(regular, 21f, soft)
        val cell = 20f
        val gap = 5f
        var x = right - small.measureText(ps.more)
        canvas.drawText(ps.more, x, baseline, small)
        x -= 10f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        listOf(accent, withAlpha(accent, 0.76f), withAlpha(accent, 0.52f), withAlpha(accent, 0.3f), empty).forEach { color ->
            x -= cell
            paint.color = color
            canvas.drawRoundRect(x, baseline - cell + 2f, x + cell, baseline + 2f, 4.5f, 4.5f, paint)
            x -= gap
        }
        drawRight(canvas, ps.less, x - 5f, baseline, small)
    }

    /** 近十二个月的柱子：本月最实，最高的那一根和本月顶上写时长。返回高度。 */
    protected fun monthBars(canvas: Canvas?, left: Float, top: Float, width: Float, barMax: Float, ink: Int, soft: Int, empty: Int, accent: Int): Float {
        val labelH = 44f
        val valueH = 40f
        val out = valueH + barMax + labelH
        if (canvas == null) return out
        val months = summary.months
        val pitch = width / months.size
        val barW = min(46f, pitch * 0.56f)
        val max = months.maxOf { it.second }.coerceAtLeast(1L)
        val bottom = top + valueH + barMax
        val small = textPaint(regular, 21f, soft)
        val value = textPaint(bold, 22f, ink)
        val maxIndex = months.indices.maxByOrNull { months[it].second } ?: -1
        canvas.drawLine(left, bottom + 1f, left + width, bottom + 1f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = empty
            strokeWidth = 2f
        })
        months.forEachIndexed { i, (month, millis) ->
            val cx = left + pitch * (i + 0.5f)
            val current = i == months.lastIndex
            if (millis > 0L) {
                val h = max(barW * 0.5f, barMax * (millis.toFloat() / max))
                val rect = RectF(cx - barW / 2f, bottom - h, cx + barW / 2f, bottom)
                canvas.drawRoundRect(rect, barW * 0.3f, barW * 0.3f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = LinearGradient(0f, rect.top, 0f, rect.bottom, withAlpha(accent, if (current) 1f else 0.72f), withAlpha(accent, if (current) 0.82f else 0.4f), Shader.TileMode.CLAMP)
                })
                if (i == maxIndex || current) drawCentered(canvas, clock(millis), cx, rect.top - 12f, value)
            } else {
                canvas.drawCircle(cx, bottom - 8f, 3.5f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = empty })
            }
            val label = monthShort(month)
            val labelPaint = if (current) textPaint(bold, 21f, ink) else small
            drawCentered(canvas, label, cx, bottom + 34f, fit(labelPaint, label, pitch - 4f))
        }
        return out
    }

    /** 一天二十四个钟点的细柱：深夜档（22–4 点）用点缀色，其余淡墨；下面标 0 / 6 / 12 / 18 / 24。返回高度。 */
    protected fun hourStrip(canvas: Canvas?, left: Float, top: Float, width: Float, barMax: Float, ink: Int, soft: Int, empty: Int, accent: Int): Float {
        val out = barMax + 44f
        if (canvas == null) return out
        val pitch = width / 24f
        val barW = pitch * 0.58f
        val max = summary.hours.maxOrNull()?.coerceAtLeast(1L) ?: 1L
        val bottom = top + barMax
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        for (h in 0 until 24) {
            val x = left + pitch * h + (pitch - barW) / 2f
            val millis = summary.hours[h]
            val night = h >= 22 || h < 4
            val bar = if (millis > 0L) max(barW * 0.6f, barMax * millis / max.toFloat()) else 4f
            paint.color = when {
                millis <= 0L -> empty
                night -> accent
                else -> withAlpha(ink, 0.32f)
            }
            canvas.drawRoundRect(x, bottom - bar, x + barW, bottom, barW / 2f, barW / 2f, paint)
        }
        val small = textPaint(regular, 21f, soft)
        listOf(0, 6, 12, 18, 24).forEach { h ->
            drawCentered(canvas, h.toString(), left + pitch * h, bottom + 34f, small)
        }
        return out
    }

    /** 落款一行：右边一枚印、印左边「—— 署名」；返回高度（都没有时为 0）。 */
    protected fun closingRow(canvas: Canvas?, top: Float, right: Float, ink: Int, sealColor: Int, wear: Int, sealSize: Float = 112f): Float {
        val hasSeal = options.seal
        val sign = signOffText
        if (!hasSeal && sign == null) return 0f
        val h = sealSize + 30f
        if (canvas == null) return h
        val mid = top + h / 2f
        var x = right
        if (hasSeal) {
            seal(canvas, right - sealSize / 2f, mid, sealSize, -5f, sealColor, wear)
            x = right - sealSize - 30f
        }
        if (sign != null) {
            val p = textPaint(regular, 34f, ink).apply { letterSpacing = 0.06f }
            drawRight(canvas, ellipsize(sign, p, x - 120f), x, mid + 12f, p)
        }
        return h
    }

    companion object {
        private val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy.MM.dd", Locale.ROOT)
        private val SHORT_DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("MM.dd", Locale.ROOT)
        private val DATE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy/MM/dd  HH:mm", Locale.ROOT)
    }
}

/** 按模板排出游玩数据分享图（后台线程调用）。[month] 只有「月历」用。 */
internal fun createPlayCard(
    assets: NotesCardAssets,
    content: NotesCardContent,
    strings: NotesCardStrings,
    playStrings: PlayCardStrings,
    play: PlayCardOptions,
    summary: PlaytimeSummary,
    shared: NotesCardOptions,
    month: YearMonth,
    locale: Locale,
): PlayCard = when (play.template) {
    PlayCardTemplate.Dossier -> DossierPlayCard(assets, content, strings, playStrings, play, summary, shared, locale)
    PlayCardTemplate.Calendar -> CalendarPlayCard(assets, content, strings, playStrings, play, summary, shared, month, locale)
    PlayCardTemplate.SaveSlot -> SaveSlotPlayCard(assets, content, strings, playStrings, play, summary, shared, locale)
    PlayCardTemplate.Orbit -> OrbitPlayCard(assets, content, strings, playStrings, play, summary, shared, locale)
}

// ================================================================================================
// 档案：一份游玩档案
// ================================================================================================

/**
 * 档案：象牙纸上一份游玩档案。顶上「游玩记录 · 引擎」与统计日期，一张带投影的封面照片，书名与原名，双线下面是累计时长的大数字
 * （右边是近 30 天与最近一次），六格数据，近二十周的每日热力格，近十二个月的柱子，一天里的时段；页脚是初次 / 最近游玩的日期、落款与印。
 */
internal class DossierPlayCard(
    assets: NotesCardAssets,
    content: NotesCardContent,
    strings: NotesCardStrings,
    ps: PlayCardStrings,
    play: PlayCardOptions,
    summary: PlaytimeSummary,
    shared: NotesCardOptions,
    locale: Locale,
) : PlayCard(assets, content, strings, ps, play, summary, shared, locale) {
    private val tone = NotesCardTones.Ivory
    private val accent = accentColor(dark = false)
    private val m = 72f
    private val inner = W - m * 2f
    private val empty = withAlpha(tone.ink, 0.07f)
    private val titlePaint = textPaint(bold, 62f, tone.ink).apply { letterSpacing = 0.02f }
    private val originalPaint = textPaint(regular, 30f, tone.inkSoft)
    private val title = staticLayout(content.title, titlePaint, inner.roundToInt(), maxLines = 2)
    private val original = originalText()?.let { staticLayout(it, originalPaint, inner.roundToInt(), maxLines = 1) }
    private val photoTop = 140f
    private val photoH = if (cover != null) 540f else 0f
    private val titleTop = photoTop + photoH + if (cover != null) 60f else 0f
    private val ruleY = titleTop + title.height + (original?.let { it.height + 12f } ?: 0f) + 44f
    private val bigTop = ruleY + 46f
    private val detailsTop = bigTop + 236f
    private val detailsH = if (play.details) DETAIL_ROW * 2f + 20f else 0f
    private val heatTop = detailsTop + detailsH + if (play.details) 40f else 0f
    private val heatH = if (play.heatmap) SECTION_HEAD + heatmap(null, m, 0f, inner, WEEKS, 0, 0, 0, 0) else 0f
    private val monthsTop = heatTop + heatH + if (play.heatmap) 52f else 0f
    private val monthsH = if (play.months) SECTION_HEAD + monthBars(null, m, 0f, inner, 200f, 0, 0, 0, 0) else 0f
    private val hoursTop = monthsTop + monthsH + if (play.months) 52f else 0f
    private val hoursH = if (play.hours) SECTION_HEAD + hourStrip(null, m, 0f, inner, 110f, 0, 0, 0, 0) else 0f
    private val footTop = hoursTop + hoursH + 40f
    private val closingH = closingRow(null, 0f, 0f, 0, 0, 0)
    private val credits = credits()
    override val height: Float = footTop + 90f + closingH + (if (credits.isNotEmpty()) 70f else 0f) + 60f

    override fun drawPage(canvas: Canvas, index: Int) {
        val h = height
        canvas.drawColor(tone.paper)
        paperGrain(canvas, W, h, tone.fiber, tone.grain)
        vignette(canvas, W, h, tone.paperShade, 0.5f)
        // 顶栏
        val label = textPaint(regular, 24f, tone.inkSoft).apply { letterSpacing = 0.3f }
        canvas.drawCircle(m + 6f, 88f, 6f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent })
        canvas.drawText(playLabel(), m + 26f, 97f, label)
        drawRight(canvas, asOfText(), W - m, 97f, textPaint(regular, 22f, tone.inkSoft).apply { letterSpacing = 0.08f })
        // 封面照片
        val picture = cover
        if (picture != null) {
            val photo = RectF(m, photoTop, W - m, photoTop + photoH)
            val radius = 8f
            canvas.drawRoundRect(photo, radius, radius, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = tone.paper
                setShadowLayer(34f, 0f, 14f, 0x40000000)
            })
            canvas.save()
            canvas.clipPath(Path().apply { addRoundRect(photo, radius, radius, Path.Direction.CW) })
            drawCropped(canvas, picture, photo, shape = CardCoverShape.Rounded(radius))
            canvas.drawRect(photo, Paint().apply {
                shader = LinearGradient(0f, photo.bottom - 160f, 0f, photo.bottom, 0x00000000, 0x33000000, Shader.TileMode.CLAMP)
            })
            canvas.restore()
            canvas.drawRoundRect(photo, radius, radius, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.5f
                color = withAlpha(Color.WHITE, 0.4f)
            })
        }
        // 书名
        drawLayout(canvas, title, m, titleTop)
        original?.let { drawLayout(canvas, it, m, titleTop + title.height + 12f) }
        val rule = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tone.ink
            strokeWidth = 2.4f
        }
        canvas.drawLine(m, ruleY, W - m, ruleY, rule)
        canvas.drawLine(m, ruleY + 8f, W - m, ruleY + 8f, Paint(rule).apply { strokeWidth = 1f })
        // 累计时长
        val cap = textPaint(regular, 24f, tone.inkSoft).apply { letterSpacing = 0.24f }
        canvas.drawText(ps.total, m, bigTop + 28f, cap)
        val number = textPaint(bold, 150f, accent).apply { letterSpacing = -0.02f }
        val minute = textPaint(bold, 96f, tone.ink)
        val unit = textPaint(regular, 38f, tone.ink)
        val bigBase = bigTop + 186f
        val bigW = bigDuration(null, summary.totalMillis, m, bigBase, number, unit, minute)
        val sideW = 300f
        if (bigW > inner - sideW) {
            val s = (inner - sideW) / bigW
            listOf(number, minute, unit).forEach { it.textSize *= s }
        }
        bigDuration(canvas, summary.totalMillis, m, bigBase, number, unit, minute)
        val sideLabel = textPaint(regular, 22f, tone.inkSoft).apply { letterSpacing = 0.1f }
        val sideValue = textPaint(bold, 32f, tone.ink)
        drawRight(canvas, ps.recent30, W - m, bigTop + 84f, sideLabel)
        drawRight(canvas, duration(summary.recent30Millis), W - m, bigTop + 126f, fit(sideValue, duration(summary.recent30Millis), sideW))
        if (summary.lastPlayedAt > 0L) {
            drawRight(canvas, ps.last, W - m, bigTop + 170f, sideLabel)
            drawRight(canvas, dateText(summary.lastPlayedAt), W - m, bigTop + 210f, sideValue)
        }
        // 六格数据
        if (play.details) {
            val cells = listOf(
                ps.days to days(summary.daysPlayed),
                ps.sessions to times(summary.sessionCount),
                ps.streak to days(summary.longestStreak),
                ps.longest to (summary.longestSession?.let { duration(it.millis) } ?: "—"),
                ps.average to (if (summary.sessionCount > 0) duration(summary.averageSessionMillis) else "—"),
                ps.bestDay to (summary.bestDay?.let { duration(it.millis) } ?: "—"),
            )
            val colW = inner / 3f
            val cellLabel = textPaint(regular, 23f, tone.inkSoft).apply { letterSpacing = 0.12f }
            val cellValue = textPaint(bold, 40f, tone.ink)
            val box = RectF(m, detailsTop, W - m, detailsTop + DETAIL_ROW * 2f + 20f)
            canvas.drawRoundRect(box, 14f, 14f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(tone.paperShade, 0.42f) })
            val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = tone.rule
                strokeWidth = 1.3f
            }
            canvas.drawLine(box.left + 28f, box.centerY(), box.right - 28f, box.centerY(), line)
            for (c in 1..2) canvas.drawLine(m + colW * c, box.top + 26f, m + colW * c, box.bottom - 26f, line)
            cells.forEachIndexed { i, (name, value) ->
                val col = i % 3
                val row = i / 3
                val x = m + colW * col + 32f
                val top = detailsTop + 10f + DETAIL_ROW * row
                canvas.drawText(name, x, top + 44f, cellLabel)
                canvas.drawText(value, x, top + 98f, fit(cellValue, value, colW - 52f))
            }
        }
        // 热力格
        if (play.heatmap) {
            sectionTitle(canvas, String.format(Locale.ROOT, ps.heatmapTitle, numbers.format(WEEKS)), m, W - m, heatTop + 32f, tone.ink, tone.inkSoft, tone.rule, accent)
            heatmap(canvas, m, heatTop + SECTION_HEAD, inner, WEEKS, tone.ink, tone.inkSoft, empty, accent)
            heatLegend(canvas, W - m, heatTop + heatH + 26f, tone.inkSoft, empty, accent)
        }
        // 每月
        if (play.months) {
            sectionTitle(canvas, ps.monthsTitle, m, W - m, monthsTop + 32f, tone.ink, tone.inkSoft, tone.rule, accent)
            monthBars(canvas, m, monthsTop + SECTION_HEAD, inner, 200f, tone.ink, tone.inkSoft, empty, accent)
        }
        // 时段
        if (play.hours) {
            val note = nightAndPeak()?.let { (night, peak) -> "${nightText(night)}  ·  ${peakText(peak)}" }
            sectionTitle(canvas, ps.hoursTitle, m, W - m, hoursTop + 32f, tone.ink, tone.inkSoft, tone.rule, accent, note)
            hourStrip(canvas, m, hoursTop + SECTION_HEAD, inner, 110f, tone.ink, tone.inkSoft, empty, accent)
        }
        // 页脚
        val foot = textPaint(regular, 24f, tone.inkSoft).apply { letterSpacing = 0.06f }
        canvas.drawLine(m, footTop, W - m, footTop, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tone.rule
            strokeWidth = 1.3f
        })
        if (summary.firstPlayedAt > 0L) canvas.drawText("${ps.first}  ${dateText(summary.firstPlayedAt)}", m, footTop + 56f, foot)
        if (summary.lastPlayedAt > 0L) drawRight(canvas, "${ps.last}  ${dateText(summary.lastPlayedAt)}", W - m, footTop + 56f, foot)
        closingRow(canvas, footTop + 90f, W - m, tone.ink, NotesCardInks.Seal, tone.paper)
        if (credits.isNotEmpty()) {
            val small = textPaint(regular, 22f, withAlpha(tone.inkSoft, 0.9f)).apply { letterSpacing = 0.1f }
            drawCentered(canvas, ellipsize(credits, small, W - 160f), W / 2f, h - 62f, small)
        }
    }

    private companion object {
        const val WEEKS = 20
        const val DETAIL_ROW = 120f
        const val SECTION_HEAD = 62f
    }
}

// ================================================================================================
// 月历：一页台历
// ================================================================================================

/**
 * 月历：一页台历。顶上一排双线圈装订，封面横幅上压着大大的月份数字与月名；下面是这个月的日历（周一起），
 * 玩过的日子按时长晕开一团点缀色的水墨、写上「1:20」，玩得最久的那天用笔圈出来，今天在日期下面画一道；
 * 最后是本月合计、玩了几天、最长的一天。
 */
internal class CalendarPlayCard(
    assets: NotesCardAssets,
    content: NotesCardContent,
    strings: NotesCardStrings,
    ps: PlayCardStrings,
    play: PlayCardOptions,
    summary: PlaytimeSummary,
    shared: NotesCardOptions,
    private val month: YearMonth,
    locale: Locale,
) : PlayCard(assets, content, strings, ps, play, summary, shared, locale) {
    private val tone = NotesCardTones.Snow
    private val accent = accentColor(dark = false)
    private val m = 64f
    private val inner = W - m * 2f
    private val bandTop = 112f
    private val bandH = 500f
    private val titleBase = bandTop + bandH + 82f
    private val original = originalText()
    private val weekTop = titleBase + (if (original != null) 64f else 24f) + 40f
    private val offset = month.atDay(1).dayOfWeek.value - DayOfWeek.MONDAY.value
    private val rows = ceil((offset + month.lengthOfMonth()) / 7f).toInt()
    private val cellH = 134f
    private val gridTop = weekTop + 56f
    private val gridBottom = gridTop + cellH * rows
    private val summaryTop = gridBottom + 40f
    private val summaryH = if (play.details) 170f else 84f
    private val closingTop = summaryTop + summaryH + 34f
    private val closingH = closingRow(null, 0f, 0f, 0, 0, 0)
    private val credits = credits()
    override val height: Float = closingTop + closingH + (if (credits.isNotEmpty()) 80f else 20f) + 40f

    private val dayMillis = summary.monthDays(month)
    private val monthTotal = dayMillis.sum()
    private val playedDays = dayMillis.count { it > 0L }
    private val best = dayMillis.indices.filter { dayMillis[it] > 0L }.maxByOrNull { dayMillis[it] }

    override fun drawPage(canvas: Canvas, index: Int) {
        val h = height
        canvas.drawColor(tone.paper)
        paperGrain(canvas, W, h, tone.fiber, tone.grain)
        // 装订：上沿一条压暗的边、一排双线圈
        canvas.drawRect(0f, 0f, W, 46f, Paint().apply {
            shader = LinearGradient(0f, 0f, 0f, 46f, withAlpha(tone.paperShade, 0.9f), withAlpha(tone.paperShade, 0.2f), Shader.TileMode.CLAMP)
        })
        val holes = 14
        val hole = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x66000000 }
        val wire = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 5f
            strokeCap = Paint.Cap.ROUND
            shader = LinearGradient(0f, 4f, 0f, 74f, intArrayOf(0xFF9DA2AA.toInt(), 0xFFF2F4F6.toInt(), 0xFF6E737B.toInt()), null, Shader.TileMode.CLAMP)
        }
        for (i in 0 until holes) {
            val x = m + 40f + (inner - 80f) * i / (holes - 1)
            canvas.drawOval(RectF(x - 11f, 60f, x + 11f, 74f), hole)
            for (dx in listOf(-5f, 5f)) {
                canvas.drawLine(x + dx, 8f, x + dx, 68f, wire)
            }
        }
        // 封面横幅 + 月份
        val band = RectF(m, bandTop, W - m, bandTop + bandH)
        val bandRadius = 10f
        canvas.save()
        canvas.clipPath(Path().apply { addRoundRect(band, bandRadius, bandRadius, Path.Direction.CW) })
        val picture = cover
        when {
            picture != null -> drawCropped(canvas, picture, band, shape = CardCoverShape.Rounded(bandRadius))
            !drawSoft(canvas, band, saturation = 1.3f, brightness = 0.8f) -> canvas.drawRect(band, Paint().apply {
                shader = LinearGradient(band.left, band.top, band.right, band.bottom, toneOf(accent, 0.35f, 0.6f, 0.62f), toneOf(accent, 0.5f, 0.8f, 0.28f), Shader.TileMode.CLAMP)
            })
        }
        canvas.drawRect(band, Paint().apply {
            shader = LinearGradient(0f, band.top + bandH * 0.35f, 0f, band.bottom, 0x00000000, 0xB0000000.toInt(), Shader.TileMode.CLAMP)
        })
        canvas.restore()
        val big = textPaint(bold, 230f, Color.WHITE).apply {
            letterSpacing = -0.03f
            setShadowLayer(24f, 0f, 6f, 0x80000000.toInt())
        }
        val monthNumber = numbers.format(month.monthValue)
        val numberBase = band.bottom - 44f
        canvas.drawText(monthNumber, band.left + 40f, numberBase, big)
        val nameX = band.left + 40f + big.measureText(monthNumber) + 30f
        val name = textPaint(bold, 44f, Color.WHITE).apply {
            letterSpacing = 0.12f
            setShadowLayer(12f, 0f, 3f, 0x99000000.toInt())
        }
        canvas.drawText(month.month.getDisplayName(TextStyle.FULL_STANDALONE, locale), nameX, numberBase - 62f, name)
        canvas.drawText(month.year.toString(), nameX, numberBase - 8f, textPaint(regular, 32f, withAlpha(Color.WHITE, 0.8f)).apply {
            letterSpacing = 0.3f
            setShadowLayer(10f, 0f, 2f, 0x99000000.toInt())
        })
        val tag = textPaint(regular, 22f, withAlpha(Color.WHITE, 0.86f)).apply {
            letterSpacing = 0.3f
            setShadowLayer(8f, 0f, 2f, 0x99000000.toInt())
        }
        val tagText = playLabel()
        val tagW = tag.measureText(tagText) + 40f
        val pill = RectF(band.right - 28f - tagW, band.top + 26f, band.right - 28f, band.top + 72f)
        canvas.drawRoundRect(pill, 23f, 23f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x73000000 })
        drawCentered(canvas, tagText, pill.centerX(), pill.centerY() + 8f, tag)
        // 书名
        val titlePaint = textPaint(bold, 48f, tone.ink).apply { letterSpacing = 0.02f }
        canvas.drawText(ellipsize(content.title, titlePaint, inner), m, titleBase, titlePaint)
        original?.let {
            val p = textPaint(regular, 27f, tone.inkSoft)
            canvas.drawText(ellipsize(it, p, inner), m, titleBase + 48f, p)
        }
        // 星期
        val pitch = inner / 7f
        val week = textPaint(bold, 25f, tone.inkSoft).apply { letterSpacing = 0.1f }
        for (d in 0 until 7) {
            val label = ps.weekdays.getOrNull(d) ?: continue
            week.color = if (d >= 5) accent else tone.inkSoft
            drawCentered(canvas, label, m + pitch * (d + 0.5f), weekTop + 30f, week)
        }
        canvas.drawLine(m, weekTop + 50f, W - m, weekTop + 50f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tone.ink
            strokeWidth = 2f
        })
        // 日历
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tone.rule
            strokeWidth = 1.2f
        }
        for (r in 1 until rows) canvas.drawLine(m, gridTop + cellH * r, W - m, gridTop + cellH * r, line)
        val max = dayMillis.maxOrNull()?.coerceAtLeast(1L) ?: 1L
        val dayPaint = textPaint(regular, 30f, tone.ink)
        val dayBold = textPaint(bold, 30f, tone.ink)
        val minutes = textPaint(bold, 24f, toneOf(accent, 0.5f, 0.9f, 0.42f))
        val today = summary.today
        for (i in 0 until month.lengthOfMonth()) {
            val slot = offset + i
            val col = slot % 7
            val row = slot / 7
            val left = m + pitch * col
            val top = gridTop + cellH * row
            val cx = left + pitch / 2f
            val millis = dayMillis[i]
            if (millis > 0L) {
                val ratio = sqrt(millis.toFloat() / max)
                val r = 26f + 34f * ratio
                val cy = top + cellH * 0.56f
                canvas.drawCircle(cx, cy, r, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = RadialGradient(
                        cx - r * 0.2f, cy - r * 0.2f, r * 1.1f,
                        intArrayOf(withAlpha(accent, 0.22f + 0.36f * ratio), withAlpha(accent, 0.12f + 0.2f * ratio), withAlpha(accent, 0f)),
                        floatArrayOf(0f, 0.65f, 1f),
                        Shader.TileMode.CLAMP,
                    )
                })
                drawCentered(canvas, clock(millis), cx, top + cellH - 20f, minutes)
            }
            val weekend = col >= 5
            val paint = if (millis > 0L) dayBold else dayPaint
            paint.color = if (weekend) withAlpha(accent, if (millis > 0L) 1f else 0.75f) else tone.ink
            val number = (i + 1).toString()
            val nx = cx
            val ny = top + 50f
            drawCentered(canvas, number, nx, ny, paint)
            if (i == best) {
                // 笔圈：略微倾斜、不闭合的一圈
                val ring = RectF(nx - 34f, ny - 40f, nx + 34f, ny + 14f)
                canvas.save()
                canvas.rotate(-8f, ring.centerX(), ring.centerY())
                canvas.drawArc(ring, 200f, 330f, false, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 3.2f
                    strokeCap = Paint.Cap.ROUND
                    color = accent
                })
                canvas.restore()
            }
            if (month.atDay(i + 1) == today) {
                canvas.drawLine(nx - 16f, ny + 12f, nx + 16f, ny + 12f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    strokeWidth = 3.5f
                    strokeCap = Paint.Cap.ROUND
                    color = tone.ink
                })
            }
        }
        canvas.drawLine(m, gridBottom, W - m, gridBottom, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tone.ink
            strokeWidth = 2f
        })
        // 本月合计
        val capPaint = textPaint(regular, 23f, tone.inkSoft).apply { letterSpacing = 0.14f }
        val valuePaint = textPaint(bold, 42f, tone.ink)
        if (play.details) {
            val colW = inner / 3f
            val items = listOf(
                ps.monthTotal to duration(monthTotal),
                ps.monthDays to days(playedDays),
                ps.bestDay to (best?.let { "${month.atDay(it + 1).format(DateTimeFormatter.ofPattern("MM.dd", Locale.ROOT))}  ${clock(dayMillis[it])}" } ?: "—"),
            )
            items.forEachIndexed { i, (name, value) ->
                val x = m + colW * i
                if (i > 0) canvas.drawLine(x, summaryTop + 20f, x, summaryTop + 120f, line)
                canvas.drawText(name, x + (if (i > 0) 28f else 0f), summaryTop + 48f, capPaint)
                canvas.drawText(value, x + (if (i > 0) 28f else 0f), summaryTop + 104f, fit(valuePaint, value, colW - 40f))
            }
            val totalLine = "${ps.total}  ${duration(summary.totalMillis)}"
            canvas.drawText(totalLine, m, summaryTop + 158f, textPaint(regular, 24f, tone.inkSoft).apply { letterSpacing = 0.06f })
        } else {
            canvas.drawText("${ps.monthTotal}  ${duration(monthTotal)}", m, summaryTop + 56f, textPaint(bold, 34f, tone.ink))
        }
        closingRow(canvas, closingTop, W - m, tone.ink, NotesCardInks.Seal, tone.paper)
        if (credits.isNotEmpty()) {
            val small = textPaint(regular, 22f, tone.inkSoft).apply { letterSpacing = 0.1f }
            drawCentered(canvas, ellipsize(credits, small, W - 160f), W / 2f, h - 56f, small)
        }
    }
}

// ================================================================================================
// 存档：游戏里的「存档 / 读档」画面
// ================================================================================================

/** 存档位文字行右侧的数值形态：时长（小时+分）、距今天数、或就是今天。 */
internal sealed interface SaveSlotValue {
    data class Duration(val hours: Long, val minutes: Int) : SaveSlotValue
    data class DaysAgo(val days: Long) : SaveSlotValue
    data object Today : SaveSlotValue
}

/** 存档位纯文字行（No.02 起）：编号、标题、副标题（日期与单次注记）、右侧数值。 */
internal data class SaveSlotRow(
    val number: String,
    val label: String,
    val subtitle: String,
    val value: SaveSlotValue,
)

/** 生成「存档」模板主预览下方的纯文字存档位（最长的一次 / 玩得最久的一天 / 初次游玩）。 */
internal fun buildSaveSlotRows(
    summary: PlaytimeSummary,
    includeDetails: Boolean,
    slotLongest: String,
    slotBest: String,
    slotFirst: String,
    onlySessionNote: String,
    onlyDayNote: String,
    zone: ZoneId,
    formatDateTime: (Long) -> String,
    formatDay: (Long) -> String,
): List<SaveSlotRow> {
    if (!includeDetails) return emptyList()
    val singleSession = summary.sessionCount == 1
    val singleDay = summary.daysPlayed == 1
    fun withNote(base: String, note: String): String =
        if (note.isNotEmpty()) "$base  ·  $note" else base
    val entries = buildList {
        summary.longestSession?.let { session ->
            val (h, m) = playtimeHoursMinutes(session.millis)
            val sub = if (singleSession) withNote(formatDateTime(session.startedAtMillis), onlySessionNote) else formatDateTime(session.startedAtMillis)
            add(Triple(slotLongest, sub, SaveSlotValue.Duration(h, m)))
        }
        summary.bestDay?.let { best ->
            val (h, m) = playtimeHoursMinutes(best.millis)
            val sub = if (singleDay) withNote(formatDay(best.epochDay), onlyDayNote) else formatDay(best.epochDay)
            add(Triple(slotBest, sub, SaveSlotValue.Duration(h, m)))
        }
        if (summary.firstPlayedAt > 0L) {
            val firstDay = Instant.ofEpochMilli(summary.firstPlayedAt).atZone(zone).toLocalDate()
            val since = ChronoUnit.DAYS.between(firstDay, summary.today).coerceAtLeast(0L)
            val sub = if (singleSession) withNote(formatDateTime(summary.firstPlayedAt), onlySessionNote) else formatDateTime(summary.firstPlayedAt)
            val value = if (since == 0L) SaveSlotValue.Today else SaveSlotValue.DaysAgo(since)
            add(Triple(slotFirst, sub, value))
        }
    }
    return entries.mapIndexed { i, (label, subtitle, value) ->
        SaveSlotRow(
            number = String.format(Locale.ROOT, "No.%02d", i + 2),
            label = label,
            subtitle = subtitle,
            value = value,
        )
    }
}

/**
 * 存档：一张游戏里的「读档 / 存档」画面。顶上「SAVE DATA」与页签 1–5、书名；
 * 上半块是读档界面的 16:9 宽幅封面大预览（No.01 最近一次，下沿压半透明信息条与累计时长，右上 NEW 标签），整张图只画一次封面；
 * 下面其余存档位（最长的一次 / 玩得最久的一天 / 初次游玩）排成紧凑的纯文字存档行；
 * 底部是 ADV 对话框（含印章）与一排快捷菜单。
 */
internal class SaveSlotPlayCard(
    assets: NotesCardAssets,
    content: NotesCardContent,
    strings: NotesCardStrings,
    ps: PlayCardStrings,
    play: PlayCardOptions,
    summary: PlaytimeSummary,
    shared: NotesCardOptions,
    locale: Locale,
) : PlayCard(assets, content, strings, ps, play, summary, shared, locale) {
    private val night = 0xFF0B0E18.toInt()
    private val accent = accentColor(dark = true)
    private val m = MARGIN
    private val inner = W - m * 2f

    private val sinceTodayText: String = ps.sinceToday
    private val onlySessionText: String = ps.slotOnlySession
    private val onlyDayText: String = ps.slotOnlyDay

    private val rows: List<SaveSlotRow> = buildSaveSlotRows(
        summary = summary,
        includeDetails = play.details,
        slotLongest = ps.slotLongest,
        slotBest = ps.slotBest,
        slotFirst = ps.slotFirst,
        onlySessionNote = onlySessionText,
        onlyDayNote = onlyDayText,
        zone = zone,
        formatDateTime = ::dateTime,
        formatDay = ::dayText,
    )
    private val original = originalText()
    private val titleBase = 296f
    private val heroTop = titleBase + (if (original != null) 72f else 32f)
    private val heroH = if (cover != null) HERO_H else HERO_NO_COVER_H
    private val heroBottom = heroTop + heroH
    private val listTop = heroBottom + if (rows.isNotEmpty()) LIST_GAP else 0f
    private val listBottom = listTop + rows.size * ROW_H
    private val advText = String.format(Locale.ROOT, ps.advLine, duration(summary.totalMillis), numbers.format(summary.daysPlayed), numbers.format(summary.sessionCount))
    private val advPaint = textPaint(regular, 36f, withAlpha(Color.WHITE, 0.94f)).apply {
        letterSpacing = 0.03f
        setShadowLayer(4f, 0f, 1.5f, 0x80000000.toInt())
    }
    private val advLayout = bodyLayout(advText, advPaint, (inner - 120f).roundToInt(), 1.75f)
    private val boxTop = listBottom + 70f
    private val boxBottom = boxTop + 92f + advLayout.height + 56f
    private val menuTop = boxBottom + 34f
    private val credits = credits()
    override val height: Float = menuTop + 70f + (if (credits.isNotEmpty()) 70f else 10f) + 36f

    override fun drawPage(canvas: Canvas, index: Int) {
        val h = height
        canvas.drawColor(night)
        drawSoft(canvas, RectF(0f, 0f, W, h), saturation = 1.2f, brightness = 0.42f)
        canvas.drawRect(0f, 0f, W, h, Paint().apply {
            shader = LinearGradient(0f, 0f, 0f, h, withAlpha(night, 0.35f), withAlpha(night, 0.88f), Shader.TileMode.CLAMP)
        })
        // 扫描线 + 柔光 + 噪点
        val scan = Paint().apply { color = withAlpha(Color.WHITE, 0.018f) }
        var y = 0f
        while (y < h) {
            canvas.drawRect(0f, y, W, y + 2f, scan)
            y += 6f
        }
        canvas.drawRect(0f, 0f, W, h, Paint().apply {
            shader = LinearGradient(0f, 0f, W, h * 0.4f, withAlpha(accent, 0.16f), withAlpha(accent, 0f), Shader.TileMode.CLAMP)
        })
        noise(canvas, 0f, 0f, W, h, 0.025f)
        // 顶栏
        val banner = textPaint(sansLight, 64f, Color.WHITE).apply { letterSpacing = 0.22f }
        canvas.drawText(ps.saveBanner, m, 144f, banner)
        canvas.drawRect(m, 166f, m + 128f, 171f, Paint().apply { color = accent })
        canvas.drawText(playLabel(), m, 214f, textPaint(sans, 23f, withAlpha(Color.WHITE, 0.62f)).apply { letterSpacing = 0.22f })
        // 页签 1–5
        val pageW = 50f
        val pageText = textPaint(sansBold, 24f, Color.WHITE)
        for (i in 0 until 5) {
            val right = W - m - (4 - i) * (pageW + 10f)
            val rect = RectF(right - pageW, 100f, right, 150f)
            val selected = i == 0
            canvas.drawRoundRect(rect, 10f, 10f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (selected) accent else withAlpha(Color.WHITE, 0.08f)
                if (selected) setShadowLayer(14f, 0f, 0f, withAlpha(accent, 0.5f))
            })
            if (!selected) canvas.drawRoundRect(rect, 10f, 10f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.2f
                color = withAlpha(Color.WHITE, 0.2f)
            })
            pageText.color = if (selected) Color.WHITE else withAlpha(Color.WHITE, 0.6f)
            drawCentered(canvas, (i + 1).toString(), rect.centerX(), rect.centerY() + 9f, pageText)
        }
        // 书名
        val titlePaint = textPaint(bold, 48f, Color.WHITE).apply { setShadowLayer(14f, 0f, 3f, 0xA0000000.toInt()) }
        canvas.drawText(ellipsize(content.title, titlePaint, inner), m, titleBase, titlePaint)
        original?.let {
            val p = textPaint(regular, 26f, withAlpha(Color.WHITE, 0.62f))
            canvas.drawText(ellipsize(it, p, inner), m, titleBase + 44f, p)
        }
        // 主预览（No.01 最近一次）：整张图唯一一次封面绘制并登记取景框
        drawHeroPreview(canvas)
        // 其余存档位：纯文字行列表
        if (rows.isNotEmpty()) drawTextRows(canvas)
        // ADV 对话框
        val box = RectF(m, boxTop, W - m, boxBottom)
        canvas.drawRoundRect(box, 26f, 26f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, box.top, 0f, box.bottom, withAlpha(night, 0.72f), withAlpha(night, 0.9f), Shader.TileMode.CLAMP)
        })
        canvas.drawRoundRect(box, 26f, 26f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.6f
            color = withAlpha(Color.WHITE, 0.22f)
        })
        val name = signOffName ?: ps.brand
        val namePaint = textPaint(bold, 30f, Color.WHITE).apply { letterSpacing = 0.1f }
        val nameW = namePaint.measureText(name) + 64f
        val plate = RectF(box.left + 40f, box.top - 30f, box.left + 40f + nameW, box.top + 30f)
        canvas.drawRoundRect(plate, 30f, 30f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(plate.left, 0f, plate.right, 0f, accent, toneOf(accent, 0.5f, 0.8f, 0.42f), Shader.TileMode.CLAMP)
        })
        drawCentered(canvas, name, plate.centerX(), plate.centerY() + 11f, namePaint)
        drawLayout(canvas, advLayout, box.left + 60f, box.top + 66f)
        val last = advLayout.lineCount - 1
        val baseline = box.top + 66f + advLayout.getLineBaseline(last)
        val tx = min(box.left + 60f + advLayout.getLineRight(last) + 26f, box.right - 50f)
        canvas.drawPath(Path().apply {
            moveTo(tx - 12f, baseline - 22f)
            lineTo(tx + 12f, baseline - 22f)
            lineTo(tx, baseline - 4f)
            close()
        }, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent
            setShadowLayer(10f, 0f, 0f, withAlpha(accent, 0.8f))
        })
        if (options.seal) seal(canvas, box.right - 76f, box.bottom - 16f, 92f, -8f, NotesCardInks.SealOnDark, night)
        // 快捷菜单
        val items = strings.menu
        if (items.isNotEmpty()) {
            val menu = textPaint(sansBold, 25f, withAlpha(Color.WHITE, 0.7f)).apply { letterSpacing = 0.2f }
            val gap = 60f
            val widths = items.map { menu.measureText(it) }
            var x = W / 2f - (widths.sum() + gap * (items.size - 1)) / 2f
            items.forEachIndexed { i, item ->
                val selected = i == items.lastIndex
                menu.color = if (selected) accent else withAlpha(Color.WHITE, 0.7f)
                canvas.drawText(item, x, menuTop + 30f, menu)
                if (selected) canvas.drawRect(x, menuTop + 44f, x + widths[i], menuTop + 47f, Paint().apply { color = accent })
                x += widths[i] + gap
            }
        }
        if (credits.isNotEmpty()) {
            val small = textPaint(regular, 22f, withAlpha(Color.WHITE, 0.5f)).apply { letterSpacing = 0.1f }
            drawCentered(canvas, ellipsize(credits, small, W - 160f), W / 2f, h - 52f, small)
        }
        vignette(canvas, W, h, Color.BLACK, 0.45f)
    }

    /** 读档界面大预览：宽幅（约 16:9）封面大图 + 选中光晕描边 + 下沿半透明信息条 + 右上 NEW 标签。 */
    private fun drawHeroPreview(canvas: Canvas) {
        val hero = RectF(m, heroTop, W - m, heroBottom)
        // 选中态外光晕
        canvas.drawRoundRect(hero, HERO_RADIUS, HERO_RADIUS, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = night
            setShadowLayer(32f, 0f, 0f, withAlpha(accent, 0.52f))
        })
        canvas.save()
        canvas.clipPath(Path().apply { addRoundRect(hero, HERO_RADIUS, HERO_RADIUS, Path.Direction.CW) })
        val picture = cover
        when {
            picture != null -> drawCropped(canvas, picture, hero, shape = CardCoverShape.Rounded(HERO_RADIUS))
            !drawSoft(canvas, hero, saturation = 1.3f, brightness = 0.62f) -> canvas.drawRect(hero, Paint().apply {
                shader = LinearGradient(hero.left, hero.top, hero.right, hero.bottom, toneOf(accent, 0.35f, 0.65f, 0.36f), night, Shader.TileMode.CLAMP)
            })
        }
        // 下沿平滑渐暗护底 + 半透明信息条
        val barTop = hero.bottom - HERO_BAR_H
        val fadeTop = if (picture != null) barTop - 96f else hero.top
        canvas.drawRect(hero.left, fadeTop, hero.right, hero.bottom, Paint().apply {
            shader = LinearGradient(0f, fadeTop, 0f, hero.bottom, 0x00000000, withAlpha(night, 0.88f), Shader.TileMode.CLAMP)
        })
        canvas.drawRect(hero.left, barTop, hero.right, hero.bottom, Paint().apply {
            color = withAlpha(night, 0.72f)
        })
        // 信息条上沿细线与强调色起笔段
        canvas.drawLine(hero.left, barTop, hero.right, barTop, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(Color.WHITE, 0.16f)
            strokeWidth = 1.2f
        })
        canvas.drawLine(hero.left, barTop, hero.left + 148f, barTop, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(accent, 0.9f)
            strokeWidth = 2.4f
        })
        // 信息条右侧：累计游玩 + h:mm
        val barRight = hero.right - 28f
        val totalCapPaint = textPaint(regular, 21f, withAlpha(Color.WHITE, 0.64f)).apply { letterSpacing = 0.14f }
        val totalValText = clock(summary.totalMillis)
        val totalValPaint = textPaint(sansBold, 44f, Color.WHITE).apply { letterSpacing = 0.03f }
        val rightBlockW = max(totalCapPaint.measureText(ps.total), totalValPaint.measureText(totalValText))
        drawRight(canvas, ps.total, barRight, barTop + 42f, totalCapPaint)
        drawRight(canvas, totalValText, barRight, barTop + 92f, totalValPaint)
        // 信息条左侧：No.01 最近一次 + 日期时间
        val barLeft = hero.left + 28f
        val leftMaxW = (barRight - rightBlockW - 32f - barLeft).coerceAtLeast(120f)
        val no01Paint = textPaint(sansBold, 27f, accent).apply { letterSpacing = 0.1f }
        val no01Text = "No.01"
        val no01W = no01Paint.measureText(no01Text)
        canvas.drawText(no01Text, barLeft, barTop + 48f, no01Paint)
        val heroLabelPaint = textPaint(bold, 32f, Color.WHITE)
        canvas.drawText(
            ellipsize(ps.slotLast, heroLabelPaint, leftMaxW - no01W - 18f),
            barLeft + no01W + 18f,
            barTop + 48f,
            heroLabelPaint,
        )
        val heroTimeText = if (summary.lastPlayedAt > 0L) dateTime(summary.lastPlayedAt) else asOfText()
        val heroTimePaint = textPaint(sans, 24f, withAlpha(Color.WHITE, 0.74f)).apply { letterSpacing = 0.05f }
        canvas.drawText(ellipsize(heroTimeText, heroTimePaint, leftMaxW), barLeft, barTop + 90f, heroTimePaint)
        // 右上 NEW 标签
        val newPaint = textPaint(sansBold, 21f, Color.WHITE).apply { letterSpacing = 0.14f }
        val newW = newPaint.measureText(ps.saveNew) + 34f
        val pill = RectF(hero.right - 22f - newW, hero.top + 22f, hero.right - 22f, hero.top + 62f)
        canvas.drawRoundRect(pill, 20f, 20f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent
            setShadowLayer(14f, 0f, 3f, 0x70000000)
        })
        canvas.drawRoundRect(pill, 20f, 20f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1f
            color = withAlpha(Color.WHITE, 0.35f)
        })
        drawCentered(canvas, ps.saveNew, pill.centerX(), pill.centerY() + 7.5f, newPaint)
        canvas.restore()
        // 外圈细描边 + 内高光
        canvas.drawRoundRect(hero, HERO_RADIUS, HERO_RADIUS, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.4f
            color = withAlpha(accent, 0.92f)
        })
        canvas.drawRoundRect(
            RectF(hero.left + 1.5f, hero.top + 1.5f, hero.right - 1.5f, hero.bottom - 1.5f),
            HERO_RADIUS - 1.5f,
            HERO_RADIUS - 1.5f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1f
                color = withAlpha(Color.WHITE, 0.24f)
            },
        )
    }

    /** 其余存档位：纯文字行面板（无封面缩略图）。 */
    private fun drawTextRows(canvas: Canvas) {
        val panel = RectF(m, listTop, W - m, listBottom)
        val radius = 18f
        canvas.save()
        canvas.clipPath(Path().apply { addRoundRect(panel, radius, radius, Path.Direction.CW) })
        canvas.drawRect(panel, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(Color.WHITE, 0.055f) })
        val altBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(Color.WHITE, 0.028f) }
        val hRule = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(Color.WHITE, 0.11f)
            strokeWidth = 1.2f
        }
        val vRule = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(Color.WHITE, 0.14f)
            strokeWidth = 1.2f
        }
        val diamond = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
        val noFill = textPaint(sansBold, 38f, withAlpha(Color.WHITE, 0.08f)).apply { letterSpacing = 0.04f }
        val noStroke = textPaint(sansBold, 38f, withAlpha(accent, 0.78f)).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            strokeJoin = Paint.Join.ROUND
            letterSpacing = 0.04f
        }
        val labelPaint = textPaint(bold, 30f, Color.WHITE)
        val subPaint = textPaint(sans, 23f, withAlpha(Color.WHITE, 0.58f)).apply { letterSpacing = 0.04f }

        rows.forEachIndexed { i, row ->
            val top = listTop + i * ROW_H
            val midY = top + ROW_H / 2f
            if (i % 2 == 1) canvas.drawRect(panel.left, top, panel.right, top + ROW_H, altBg)
            if (i > 0) canvas.drawLine(panel.left + 28f, top, panel.right - 28f, top, hRule)
            // 左侧：强调色小菱形 + 大号描边编号
            diamondAt(canvas, panel.left + 30f, midY, 5.5f, diamond)
            val noBase = midY - (noStroke.ascent() + noStroke.descent()) / 2f
            canvas.drawText(row.number, panel.left + 52f, noBase, noFill)
            canvas.drawText(row.number, panel.left + 52f, noBase, noStroke)
            val divX = panel.left + 196f
            canvas.drawLine(divX, midY - 22f, divX, midY + 22f, vRule)
            // 右侧：大号数值与单位
            val rightEdge = panel.right - 28f
            val valueW = drawRowValue(canvas, row.value, rightEdge, midY)
            // 中间：标题 + 日期与副标题注记
            val midX = divX + 24f
            val midMaxW = (rightEdge - valueW - 28f - midX).coerceAtLeast(120f)
            canvas.drawText(ellipsize(row.label, labelPaint, midMaxW), midX, top + 48f, labelPaint)
            canvas.drawText(ellipsize(row.subtitle, subPaint, midMaxW), midX, top + 86f, subPaint)
        }
        canvas.restore()
        canvas.drawRoundRect(panel, radius, radius, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.2f
            color = withAlpha(Color.WHITE, 0.14f)
        })
    }

    /** 右对齐画出存档行的大号数值与单位，返回占用的总宽度。 */
    private fun drawRowValue(canvas: Canvas, value: SaveSlotValue, rightEdge: Float, midY: Float): Float {
        if (value is SaveSlotValue.Today && sinceTodayText.isNotEmpty()) {
            val todayPaint = fit(textPaint(bold, 36f, Color.WHITE).apply { letterSpacing = 0.06f }, sinceTodayText, VALUE_MAX_W)
            val base = midY - (todayPaint.ascent() + todayPaint.descent()) / 2f
            drawRight(canvas, sinceTodayText, rightEdge, base, todayPaint)
            return todayPaint.measureText(sinceTodayText)
        }
        val parts: List<Pair<String, String>> = when (value) {
            is SaveSlotValue.Duration -> buildList {
                if (value.hours > 0L) add(numbers.format(value.hours) to ps.unitHour)
                if (value.minutes > 0 || value.hours == 0L) add(numbers.format(value.minutes) to ps.unitMinute)
            }
            is SaveSlotValue.DaysAgo -> listOf(numbers.format(value.days) to ps.sinceUnit)
            SaveSlotValue.Today -> listOf(numbers.format(0) to ps.sinceUnit)
        }
        val numPaint = textPaint(sansBold, 42f, Color.WHITE).apply { letterSpacing = 0.01f }
        val unitPaint = textPaint(regular, 22f, withAlpha(Color.WHITE, 0.62f)).apply { letterSpacing = 0.04f }
        fun measure(): Float {
            val unitGap = unitPaint.textSize * 0.22f
            val partGap = unitPaint.textSize * 0.55f
            var total = 0f
            parts.forEachIndexed { idx, (num, unit) ->
                if (idx > 0) total += partGap
                total += numPaint.measureText(num) + unitGap + unitPaint.measureText(unit)
            }
            return total
        }
        var totalW = measure()
        if (totalW > VALUE_MAX_W && totalW > 0f) {
            val s = max(0.65f, VALUE_MAX_W / totalW)
            numPaint.textSize *= s
            unitPaint.textSize *= s
            totalW = measure()
        }
        val unitGap = unitPaint.textSize * 0.22f
        val partGap = unitPaint.textSize * 0.55f
        val base = midY - (numPaint.ascent() + numPaint.descent()) / 2f
        var cx = rightEdge - totalW
        parts.forEachIndexed { idx, (num, unit) ->
            if (idx > 0) cx += partGap
            canvas.drawText(num, cx, base, numPaint)
            cx += numPaint.measureText(num) + unitGap
            canvas.drawText(unit, cx, base, unitPaint)
            cx += unitPaint.measureText(unit)
        }
        return totalW
    }

    internal companion object {
        const val MARGIN = 56f
        const val HERO_W = NotesCard.CARD_WIDTH - MARGIN * 2f
        const val HERO_H = 544f
        const val HERO_NO_COVER_H = 212f
        const val HERO_RADIUS = 18f
        const val HERO_BAR_H = 114f
        const val LIST_GAP = 24f
        const val ROW_H = 114f
        const val VALUE_MAX_W = 320f
    }
}

// ================================================================================================
// 星轨：夜空里的二十四小时星盘
// ================================================================================================

/**
 * 星轨：一片夜空。左上一枚圆形的封面「月亮」与书名；正中是一圈二十四小时的星盘（零点在正上方，顺时针），
 * 每个钟点玩了多久就亮多长一段，深夜档那一段天区略亮；盘心写累计时长，下面是深夜档占比与最常玩的钟点、
 * 一周七天的分布、几项数据，页脚是落款与印。
 */
internal class OrbitPlayCard(
    assets: NotesCardAssets,
    content: NotesCardContent,
    strings: NotesCardStrings,
    ps: PlayCardStrings,
    play: PlayCardOptions,
    summary: PlaytimeSummary,
    shared: NotesCardOptions,
    locale: Locale,
) : PlayCard(assets, content, strings, ps, play, summary, shared, locale) {
    private val sky = 0xFF0A0F24.toInt()
    private val dusk = 0xFF1C1538.toInt()
    private val accent = accentColor(dark = true)
    private val m = 72f
    private val inner = W - m * 2f
    private val moon = if (cover != null) 190f else 0f
    private val titleLeft = if (cover != null) m + moon + 40f else m
    private val titlePaint = textPaint(bold, 54f, Color.WHITE).apply { setShadowLayer(16f, 0f, 3f, 0xA0000000.toInt()) }
    private val title = staticLayout(content.title, titlePaint, (W - m - titleLeft).roundToInt(), maxLines = 2)
    private val original = originalText()
    private val headTop = 150f
    private val headBottom = headTop + max(moon, title.height + (if (original != null) 50f else 0f))
    private val ringIn = 150f
    private val ringSpan = 175f
    private val dialR = ringIn + ringSpan + 54f
    private val cy = headBottom + 70f + dialR
    private val captionTop = cy + dialR + 30f
    private val weekTop = captionTop + 100f
    private val weekH = 200f
    private val detailsTop = weekTop + weekH + 30f
    private val detailsH = if (play.details) 140f else 0f
    private val closingTop = detailsTop + detailsH + 20f
    private val closingH = closingRow(null, 0f, 0f, 0, 0, 0)
    private val credits = credits()
    override val height: Float = closingTop + closingH + (if (credits.isNotEmpty()) 80f else 20f) + 40f

    override fun drawPage(canvas: Canvas, index: Int) {
        val h = height
        canvas.drawRect(0f, 0f, W, h, Paint().apply {
            shader = LinearGradient(0f, 0f, 0f, h, sky, dusk, Shader.TileMode.CLAMP)
        })
        // 星云：封面的柔焦图，只留盘心周围一团
        if (assets.soft != null) {
            val layer = canvas.saveLayer(0f, 0f, W, h, null)
            drawSoft(canvas, RectF(0f, cy - dialR * 1.5f, W, cy + dialR * 1.5f), saturation = 1.5f, brightness = 0.8f, alpha = 120)
            canvas.drawRect(0f, 0f, W, h, Paint().apply {
                shader = RadialGradient(W / 2f, cy, dialR * 1.5f, intArrayOf(Color.BLACK, 0x66000000, Color.TRANSPARENT), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
                xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            })
            canvas.restoreToCount(layer)
        }
        // 星星
        val random = Random(seed)
        val star = Paint(Paint.ANTI_ALIAS_FLAG)
        repeat(220) {
            val x = random.nextFloat() * W
            val y = random.nextFloat() * h
            val r = 0.6f + random.nextFloat() * random.nextFloat() * 2.6f
            star.color = withAlpha(Color.WHITE, 0.2f + random.nextFloat() * 0.6f)
            if (r > 2.2f) star.setShadowLayer(6f, 0f, 0f, withAlpha(Color.WHITE, 0.7f)) else star.clearShadowLayer()
            canvas.drawCircle(x, y, r, star)
        }
        // 顶栏
        val label = textPaint(regular, 24f, withAlpha(Color.WHITE, 0.66f)).apply { letterSpacing = 0.3f }
        canvas.drawCircle(m + 6f, 88f, 6f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent })
        canvas.drawText(playLabel(), m + 26f, 97f, label)
        drawRight(canvas, asOfText(), W - m, 97f, textPaint(regular, 22f, withAlpha(Color.WHITE, 0.55f)).apply { letterSpacing = 0.08f })
        // 月亮 + 书名
        val picture = cover
        if (picture != null) {
            val cx = m + moon / 2f
            val mcy = headTop + moon / 2f
            canvas.drawCircle(cx, mcy, moon / 2f + 10f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = withAlpha(accent, 0.18f)
                setShadowLayer(40f, 0f, 0f, withAlpha(accent, 0.55f))
            })
            canvas.save()
            canvas.clipPath(Path().apply { addCircle(cx, mcy, moon / 2f, Path.Direction.CW) })
            drawCropped(
                canvas, picture,
                RectF(cx - moon / 2f, mcy - moon / 2f, cx + moon / 2f, mcy + moon / 2f),
                shape = CardCoverShape.Circle,
            )
            canvas.restore()
            canvas.drawCircle(cx, mcy, moon / 2f + 4f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2.2f
                color = accent
            })
        }
        val textBlockH = title.height + (if (original != null) 50f else 0f)
        val titleTop = headTop + max(0f, (moon - textBlockH) / 2f)
        drawLayout(canvas, title, titleLeft, titleTop)
        original?.let {
            val p = textPaint(regular, 27f, withAlpha(Color.WHITE, 0.66f))
            canvas.drawText(ellipsize(it, p, W - m - titleLeft), titleLeft, titleTop + title.height + 38f, p)
        }
        drawDial(canvas)
        // 深夜档与最常玩的钟点
        nightAndPeak()?.let { (night, peak) ->
            val pills = listOf(nightText(night), peakText(peak))
            val pillPaint = textPaint(regular, 26f, Color.WHITE).apply { letterSpacing = 0.06f }
            val widths = pills.map { pillPaint.measureText(it) + 56f }
            var x = W / 2f - (widths.sum() + 20f) / 2f
            pills.forEachIndexed { i, text ->
                val rect = RectF(x, captionTop, x + widths[i], captionTop + 58f)
                canvas.drawRoundRect(rect, 29f, 29f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(Color.WHITE, 0.08f) })
                canvas.drawRoundRect(rect, 29f, 29f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 1.2f
                    color = if (i == 0) withAlpha(accent, 0.7f) else withAlpha(Color.WHITE, 0.22f)
                })
                drawCentered(canvas, text, rect.centerX(), rect.centerY() + 9f, pillPaint)
                x += widths[i] + 20f
            }
        }
        // 一周七天
        sectionTitle(canvas, ps.weekTitle, m, W - m, weekTop + 30f, Color.WHITE, withAlpha(Color.WHITE, 0.55f), withAlpha(Color.WHITE, 0.14f), accent)
        val pitch = inner / 7f
        val barMax = 100f
        val bottom = weekTop + weekH - 44f
        val maxDay = summary.weekdays.maxOrNull()?.coerceAtLeast(1L) ?: 1L
        val peakDay = summary.weekdays.indices.maxByOrNull { summary.weekdays[it] } ?: -1
        val barW = 40f
        val small = textPaint(regular, 23f, withAlpha(Color.WHITE, 0.6f))
        for (d in 0 until 7) {
            val cx = m + pitch * (d + 0.5f)
            val millis = summary.weekdays[d]
            val bar = if (millis > 0L) max(barW * 0.6f, barMax * millis / maxDay.toFloat()) else 5f
            val rect = RectF(cx - barW / 2f, bottom - bar, cx + barW / 2f, bottom)
            canvas.drawRoundRect(rect, barW / 2f, barW / 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (d == peakDay && millis > 0L) accent else withAlpha(Color.WHITE, if (millis > 0L) 0.32f else 0.1f)
                if (d == peakDay && millis > 0L) setShadowLayer(18f, 0f, 0f, withAlpha(accent, 0.6f))
            })
            ps.weekdays.getOrNull(d)?.let { drawCentered(canvas, it, cx, bottom + 36f, small) }
        }
        // 几项数据
        if (play.details) {
            val items = listOf(ps.days to days(summary.daysPlayed), ps.sessions to times(summary.sessionCount), ps.longest to (summary.longestSession?.let { duration(it.millis) } ?: "—"))
            val colW = inner / 3f
            val cap = textPaint(regular, 22f, withAlpha(Color.WHITE, 0.55f)).apply { letterSpacing = 0.14f }
            val value = textPaint(bold, 38f, Color.WHITE)
            items.forEachIndexed { i, (name, v) ->
                val cx = m + colW * (i + 0.5f)
                drawCentered(canvas, name, cx, detailsTop + 44f, cap)
                drawCentered(canvas, v, cx, detailsTop + 100f, fit(value, v, colW - 30f))
            }
        }
        closingRow(canvas, closingTop, W - m, withAlpha(Color.WHITE, 0.9f), NotesCardInks.SealOnDark, sky)
        if (credits.isNotEmpty()) {
            val tiny = textPaint(regular, 22f, withAlpha(Color.WHITE, 0.5f)).apply { letterSpacing = 0.1f }
            drawCentered(canvas, ellipsize(credits, tiny, W - 160f), W / 2f, h - 56f, tiny)
        }
        noise(canvas, 0f, 0f, W, h, 0.02f)
    }

    /** 星盘：外圈刻度与钟点、深夜档天区、二十四道亮弧、盘心累计时长。 */
    private fun drawDial(canvas: Canvas) {
        val cx = W / 2f
        val outer = ringIn + ringSpan
        // 深夜档天区（22 点到 4 点）
        val band = Path().apply {
            val oval = RectF(cx - outer, cy - outer, cx + outer, cy + outer)
            val innerOval = RectF(cx - ringIn, cy - ringIn, cx + ringIn, cy + ringIn)
            arcTo(oval, -90f + 22 * 15f, 6 * 15f)
            arcTo(innerOval, -90f + 4 * 15f, -6 * 15f)
            close()
        }
        canvas.drawPath(band, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(accent, 0.08f) })
        val guide = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.4f
            color = withAlpha(Color.WHITE, 0.16f)
        }
        canvas.drawCircle(cx, cy, ringIn, guide)
        canvas.drawCircle(cx, cy, outer, Paint(guide).apply {
            color = withAlpha(Color.WHITE, 0.1f)
            pathEffect = DashPathEffect(floatArrayOf(4f, 10f), 0f)
        })
        canvas.drawCircle(cx, cy, outer + 28f, Paint(guide).apply { color = withAlpha(Color.WHITE, 0.08f) })
        // 刻度与钟点
        val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeWidth = 2f
            strokeCap = Paint.Cap.ROUND
            color = withAlpha(Color.WHITE, 0.35f)
        }
        val hourLabel = textPaint(sans, 24f, withAlpha(Color.WHITE, 0.62f))
        for (hour in 0 until 24) {
            val a = Math.toRadians(-90.0 + hour * 15.0)
            val c = cos(a).toFloat()
            val s = sin(a).toFloat()
            val long = hour % 3 == 0
            val r0 = outer + 28f - if (long) 12f else 6f
            canvas.drawLine(cx + c * r0, cy + s * r0, cx + c * (outer + 28f), cy + s * (outer + 28f), tick)
            if (long) {
                val lr = outer + 56f
                drawCentered(canvas, hour.toString(), cx + c * lr, cy + s * lr + 9f, hourLabel)
            }
        }
        // 亮弧
        val max = summary.hours.maxOrNull()?.coerceAtLeast(1L) ?: 1L
        val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = (2f * PI.toFloat() * (ringIn + 10f) / 24f) * 0.52f
        }
        for (hour in 0 until 24) {
            val millis = summary.hours[hour]
            val a = Math.toRadians(-90.0 + hour * 15.0 + 7.5)
            val c = cos(a).toFloat()
            val s = sin(a).toFloat()
            val start = ringIn + 22f
            if (millis <= 0L) {
                canvas.drawCircle(cx + c * start, cy + s * start, 3f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(Color.WHITE, 0.22f) })
                continue
            }
            val ratio = millis / max.toFloat()
            val end = start + (ringSpan - 44f) * ratio
            arc.color = withAlpha(accent, 0.45f + 0.55f * ratio)
            arc.setShadowLayer(14f + 10f * ratio, 0f, 0f, withAlpha(accent, 0.5f + 0.4f * ratio))
            canvas.drawLine(cx + c * start, cy + s * start, cx + c * end, cy + s * end, arc)
            canvas.drawCircle(cx + c * end, cy + s * end, 4f + 3f * ratio, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                setShadowLayer(10f, 0f, 0f, withAlpha(Color.WHITE, 0.9f))
            })
        }
        // 盘心
        canvas.drawCircle(cx, cy, ringIn - 14f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(cx, cy, ringIn, withAlpha(accent, 0.16f), withAlpha(sky, 0f), Shader.TileMode.CLAMP)
        })
        val (hours, minutes) = playtimeHoursMinutes(summary.totalMillis)
        val cap = textPaint(regular, 24f, withAlpha(Color.WHITE, 0.62f)).apply { letterSpacing = 0.24f }
        drawCentered(canvas, ps.total, cx, cy - 72f, cap)
        val bigText = numbers.format(if (hours > 0L) hours else minutes.toLong())
        val big = fit(textPaint(bold, 118f, Color.WHITE).apply { setShadowLayer(22f, 0f, 0f, withAlpha(accent, 0.6f)) }, bigText, ringIn * 1.7f)
        drawCentered(canvas, bigText, cx, cy + 40f, big)
        val sub = if (hours > 0L) {
            if (minutes > 0) "${ps.unitHour} ${numbers.format(minutes)} ${ps.unitMinute}" else ps.unitHour
        } else {
            ps.unitMinute
        }
        drawCentered(canvas, sub, cx, cy + 88f, textPaint(regular, 28f, withAlpha(Color.WHITE, 0.78f)).apply { letterSpacing = 0.1f })
    }
}
