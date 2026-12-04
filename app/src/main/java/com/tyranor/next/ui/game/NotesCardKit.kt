package com.tyranor.next.ui.game

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.text.LineBreaker
import android.net.Uri
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import com.tyranor.next.core.game.notes.CoverFrame
import com.tyranor.next.core.game.notes.NotesCardAccent
import com.tyranor.next.core.game.notes.NotesCardOptions
import com.tyranor.next.core.game.notes.NotesCardTemplate
import com.tyranor.next.core.game.notes.NotesCardTextSize
import com.tyranor.next.theme.NotesCardInks
import com.tyranor.next.theme.bookSerifPlatformTypeface
import com.tyranor.next.ui.common.formatCompactPlaytime
import java.text.BreakIterator
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/** 书笺图片上要印的这本书与书笺正文。[writtenAt] 为书笺最后编辑时间（0 = 用导出时刻）。 */
internal data class NotesCardContent(
    val title: String,
    val original: String?,
    val engine: String,
    val text: String,
    val writtenAt: Long,
    val reached: Int,
    val playtimeMillis: Long,
    val lastOpenedAt: Long,
    val coverUri: String?,
    /** 玩家在分享页确认的封面取景（null = 默认）。 */
    val coverFrame: CoverFrame? = null,
)

/** 书笺图片上的固定字样（按界面语言取好再交进来，排版在后台线程里做）。 */
internal class NotesCardStrings(
    val brand: String,
    val continued: String,
    val written: String,
    val statPlaytime: String,
    val playtimeMinutes: String,
    val statLastOpened: String,
    val statReached: String,
    val statCount: String,
    val creator: String,
    val sharedFrom: String,
    val appName: String,
    val truncated: String,
    val defaultSeal: String,
    val gridSpec: String,
    val menu: List<String>,
    val admit: String,
    val memo: String,
    val byline: String,
)

/**
 * 一本书的封面素材：解码一次，所有模板（预览、缩略图、导出）共用，只读不回收。
 * [soft] 是缩小再做几遍盒式模糊的柔焦图（放大后是一片平滑的色雾，铺底用）；[colors] 是从封面不同区域取的几种主色。
 */
internal class NotesCardAssets private constructor(val cover: Bitmap?) {
    val soft: Bitmap? = cover?.let(::softBlur)
    private val sample: IntArray? = cover?.let { sampleGrid(it) }

    /** 封面整体的平均色。 */
    val average: Int? = sample?.let(::averageOf)

    /** 封面里最鲜明的一种颜色（饱和度高、不太暗也不太亮）。 */
    val vibrant: Int? = sample?.let(::vibrantOf)

    /** 封面左上、右上、下半三块的主色（提了饱和度），给琉璃的柔光团用。 */
    val colors: List<Int> = sample?.let(::regionColors).orEmpty()

    companion object {
        val Empty = NotesCardAssets(null)

        /** 在后台线程调用。 */
        fun load(context: Context, coverUri: String?): NotesCardAssets =
            NotesCardAssets(decodeCardCover(context, coverUri))
    }
}

internal sealed interface CardCoverShape {
    data object Rectangle : CardCoverShape
    data class Rounded(val topRadius: Float, val bottomRadius: Float = topRadius) : CardCoverShape
    data object Circle : CardCoverShape
}

internal class CardCoverRegion(
    val width: Float,
    val height: Float,
    val shape: CardCoverShape,
    private val left: Float,
    private val top: Float,
    private val bitmapToCover: Matrix,
) {
    fun containsBitmapPoint(x: Float, y: Float): Boolean {
        val point = floatArrayOf(x, y)
        bitmapToCover.mapPoints(point)
        return containsCoverPoint(point[0] - left, point[1] - top, width, height, shape)
    }
}

/** 封面区域的局部坐标命中，圆形与圆角的透明部分不算封面。 */
internal fun containsCoverPoint(x: Float, y: Float, width: Float, height: Float, shape: CardCoverShape): Boolean {
    if (x !in 0f..width || y !in 0f..height) return false
    return when (shape) {
        CardCoverShape.Rectangle -> true
        CardCoverShape.Circle -> {
            val dx = x * 2f / width - 1f
            val dy = y * 2f / height - 1f
            dx * dx + dy * dy <= 1f
        }
        is CardCoverShape.Rounded -> {
            val edgeY = minOf(y, height - y)
            val edgeX = minOf(x, width - x)
            val corner = if (y < height / 2f) shape.topRadius else shape.bottomRadius
            val radius = minOf(corner, width / 2f, height / 2f)
            val dx = (radius - edgeX).coerceAtLeast(0f)
            val dy = (radius - edgeY).coerceAtLeast(0f)
            dx * dx + dy * dy <= radius * radius
        }
    }
}

/** 一张（或几张）排好的书笺图片：构造时排版、量好每一张的高度，再按需画出某一张。 */
internal abstract class NotesCard(
    protected val assets: NotesCardAssets,
    protected val content: NotesCardContent,
    protected val strings: NotesCardStrings,
    val options: NotesCardOptions,
    locale: Locale,
) {
    protected val regular: Typeface = bookSerifPlatformTypeface(locale, bold = false)
    protected val bold: Typeface = bookSerifPlatformTypeface(locale, bold = true)
    protected val numbers: NumberFormat = NumberFormat.getIntegerInstance(locale)
    protected val body: String = content.text.trimEnd()
    val totalCharCount: Int = body.codePointCount(0, body.length)
    protected val signature: String? = options.signatureText.takeIf { it.isNotEmpty() }
    protected open val sealText: String = options.sealCharacters.ifEmpty { strings.defaultSeal }
    protected val written: Long = content.writtenAt.takeIf { it > 0L } ?: System.currentTimeMillis()
    protected val seed: Int = content.title.hashCode() * 31 + content.text.length

    /** 书名栏里印不印封面图（取色、铺底不受这一项影响）。 */
    protected val cover: Bitmap? = assets.cover?.takeIf { options.cover }

    /** 字号倍率。 */
    protected val textScale: Float = when (options.textSize) {
        NotesCardTextSize.Small -> 0.9f
        NotesCardTextSize.Medium -> 1f
        NotesCardTextSize.Large -> 1.14f
    }

    /** 数据：只收有值、玩家勾选了的几项（标签 → 数值）。 */
    protected val stats: List<Pair<String, String>> = buildList {
        if (options.playtime && content.playtimeMillis > 0L) {
            val duration = formatCompactPlaytime(content.playtimeMillis) { minutes ->
                String.format(locale, strings.playtimeMinutes, minutes)
            }
            add(strings.statPlaytime to duration)
        }
        if (options.lastOpened && content.lastOpenedAt > 0L) add(strings.statLastOpened to shortDate(content.lastOpenedAt))
        if (options.reached && content.reached > 0) add(strings.statReached to numbers.format(content.reached))
        if (options.count) add(strings.statCount to numbers.format(totalCharCount))
    }

    abstract val pageCount: Int
    abstract fun pageHeight(index: Int): Int

    /** 这张图用的是哪一套模板（预览里按它判断「换了一张」还是「同一张改了选项」）。 */
    open val templateKey: Enum<*> get() = options.template

    /** 图片里只收到第几个字（null = 全文都收进去了）。 */
    abstract val shownChars: Int?

    protected abstract fun drawPage(canvas: Canvas, index: Int)

    /** 每张图的最大封面区域，供取景编辑器使用。 */
    private val coverRegions = java.util.concurrent.ConcurrentHashMap<Int, CardCoverRegion>()

    private var drawingPage = 0

    /** 第 [index] 张上封面的取景尺寸和形状；这一张还没画过或没有封面时为 null。 */
    fun coverRegion(index: Int): CardCoverRegion? = coverRegions[index]

    /** 画出第 [index] 张（[scale] < 1 给预览用）。 */
    fun render(index: Int, scale: Float = 1f): Bitmap = renderPage(index, scale, null)

    /** 以相同的缩放和排版绘制首页顶部，沿用完整页面的坐标。 */
    fun renderThumbnail(scale: Float, aspect: Float): Bitmap = renderPage(0, scale, aspect)

    @Synchronized
    private fun renderPage(index: Int, scale: Float, thumbnailAspect: Float?): Bitmap {
        val i = index.coerceIn(0, pageCount - 1)
        drawingPage = i
        val width = (CARD_WIDTH * scale).roundToInt().coerceAtLeast(1)
        val fullHeight = (pageHeight(i) * scale).roundToInt().coerceAtLeast(1)
        val height = thumbnailAspect?.let { (width / it).toInt().coerceIn(1, fullHeight) } ?: fullHeight
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.scale(scale, scale)
        drawPage(canvas, i)
        return bitmap
    }

    // ---- 颜色 ----

    /** 这一次的点缀色：浅色纸上深一档、深色纸上亮一档；「取自封面」没有封面（或灰调封面）时回落朱砂 / 泥金。 */
    protected fun accentColor(dark: Boolean): Int = when (options.resolvedAccent) {
        NotesCardAccent.Vermilion -> if (dark) NotesCardInks.VermilionDark else NotesCardInks.VermilionLight
        NotesCardAccent.Gold -> if (dark) NotesCardInks.GoldDark else NotesCardInks.GoldLight
        NotesCardAccent.Indigo -> if (dark) NotesCardInks.IndigoDark else NotesCardInks.IndigoLight
        NotesCardAccent.Rose -> if (dark) NotesCardInks.RoseDark else NotesCardInks.RoseLight
        NotesCardAccent.Cover -> (assets.vibrant ?: assets.average)?.let { coverAccent(it, dark) }
            ?: if (dark) NotesCardInks.GoldDark else NotesCardInks.VermilionLight
    }

    // ---- 文字 ----

    protected fun textPaint(typeface: Typeface, size: Float, color: Int) = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        this.typeface = typeface
        textSize = size
        this.color = color
    }

    /** 正文排版：两端对齐，行高 [lineEm] 倍字号。 */
    protected fun bodyLayout(text: CharSequence, paint: TextPaint, width: Int, lineEm: Float): StaticLayout {
        val natural = paint.fontMetrics.let { it.descent - it.ascent }
        val extra = (paint.textSize * lineEm - natural).coerceAtLeast(0f)
        return staticLayout(text.ifEmpty { " " }, paint, width, extra = extra, justify = true)
    }

    protected fun drawLayout(canvas: Canvas, layout: StaticLayout, x: Float, y: Float) {
        canvas.save()
        canvas.translate(x, y)
        layout.draw(canvas)
        canvas.restore()
    }

    /** 画出排好的正文里第 [first]–[last] 行，第 [first] 行的顶落在 [top]。 */
    protected fun drawLines(canvas: Canvas, layout: StaticLayout, first: Int, last: Int, x: Float, top: Float) {
        val lineTop = layout.getLineTop(first).toFloat()
        canvas.save()
        canvas.translate(x, top - lineTop)
        canvas.clipRect(-40f, lineTop - 4f, layout.width + 40f, layout.getLineBottom(last).toFloat() + 4f)
        layout.draw(canvas)
        canvas.restore()
    }

    protected fun drawCentered(canvas: Canvas, text: String, cx: Float, baseline: Float, paint: Paint) {
        canvas.drawText(text, cx - paint.measureText(text) / 2f, baseline, paint)
    }

    protected fun drawRight(canvas: Canvas, text: String, right: Float, baseline: Float, paint: Paint) {
        canvas.drawText(text, right - paint.measureText(text), baseline, paint)
    }

    protected fun ellipsize(text: String, paint: TextPaint, width: Float): String =
        TextUtils.ellipsize(text, paint, width.coerceAtLeast(1f), TextUtils.TruncateAt.END).toString()

    protected fun labelText(first: Boolean): String {
        val head = if (first) strings.brand else "${strings.brand}  ·  ${strings.continued}"
        return if (first && options.engine) "$head  ·  ${content.engine}" else head
    }

    protected fun originalText(): String? = content.original?.takeIf { options.original && it.isNotBlank() }

    protected fun credits(): String = buildList {
        if (options.creator && signature != null) add(String.format(Locale.ROOT, strings.creator, signature))
        if (options.app) add(String.format(Locale.ROOT, strings.sharedFrom, strings.appName))
    }.joinToString("  ·  ")

    protected fun truncationNote(shown: Int): String =
        String.format(Locale.ROOT, strings.truncated, numbers.format(shown), numbers.format(totalCharCount))

    protected fun writtenText(): String = String.format(Locale.ROOT, strings.written, fullDate(written))

    protected fun shortDate(at: Long): String {
        val now = Calendar.getInstance()
        val then = Calendar.getInstance().apply { timeInMillis = at }
        val pattern = if (now.get(Calendar.YEAR) == then.get(Calendar.YEAR)) "MM.dd" else "yyyy.MM.dd"
        return SimpleDateFormat(pattern, Locale.ROOT).format(Date(at))
    }

    protected fun fullDate(at: Long): String = SimpleDateFormat("yyyy.MM.dd", Locale.ROOT).format(Date(at))

    /**
     * 按行把排好的正文装进一张张图：第 i 张最多装 [capacity] (i) 高；剩下的字放宽 [slack] 就能连同 [closing] 装进当前这张时不另起一张。
     * 最多 [MAX_PAGES] 张。返回每张的行区间与（装不下时）收进去的字数。
     */
    protected fun paginate(layout: StaticLayout, capacity: (Int) -> Float, closing: Float, slack: Float): Pair<List<IntRange>, Int?> {
        val ranges = ArrayList<IntRange>()
        var line = 0
        while (line < layout.lineCount && ranges.size < MAX_PAGES) {
            val cap = capacity(ranges.size)
            var end = line
            while (end < layout.lineCount && layout.getLineBottom(end) - layout.getLineTop(line) <= cap) end++
            if (end == line) end = line + 1
            if (end < layout.lineCount) {
                val rest = layout.getLineBottom(layout.lineCount - 1) - layout.getLineTop(line).toFloat()
                if (rest + closing <= cap + slack) end = layout.lineCount
            }
            ranges += line until end
            line = end
        }
        val shown = if (line < layout.lineCount) {
            val end = layout.getLineEnd(ranges.last().last).coerceAtMost(layout.text.length)
            layout.text.subSequence(0, end).toString().let { it.codePointCount(0, it.length) }
        } else {
            null
        }
        return ranges to shown
    }

    // ---- 小件 ----

    /** 纸纹：短纤维与细小的斑点（按书名定种子，同一本书每次导出一样）。 */
    protected fun paperGrain(canvas: Canvas, w: Float, h: Float, color: Int, strength: Float) {
        if (strength <= 0f) return
        val random = Random(seed)
        val fiber = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        repeat((w * h / 7000f * strength).toInt()) {
            val x = random.nextFloat() * w
            val y = random.nextFloat() * h
            val len = 8f + random.nextFloat() * 34f
            val angle = (random.nextFloat() - 0.5f) * 0.9f
            fiber.strokeWidth = 0.7f + random.nextFloat()
            fiber.color = withAlpha(color, 0.025f + random.nextFloat() * 0.05f)
            canvas.drawLine(x, y, x + len * cos(angle), y + len * sin(angle), fiber)
        }
        val speck = Paint(Paint.ANTI_ALIAS_FLAG)
        repeat((w * h / 2600f * strength).toInt()) {
            speck.color = withAlpha(color, 0.03f + random.nextFloat() * 0.06f)
            canvas.drawCircle(random.nextFloat() * w, random.nextFloat() * h, 0.5f + random.nextFloat() * 1.3f, speck)
        }
    }

    /** 细噪点：大片平滑的渐变 / 柔光上撒一层黑白小点，免得色带。 */
    protected fun noise(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float, alpha: Float) {
        val random = Random(seed xor 0x5f3759df)
        val dot = Paint()
        val count = ((right - left) * (bottom - top) / 520f).toInt()
        repeat(count) {
            val white = random.nextBoolean()
            dot.color = withAlpha(if (white) Color.WHITE else Color.BLACK, alpha * (0.4f + random.nextFloat() * 0.6f))
            val x = left + random.nextFloat() * (right - left)
            val y = top + random.nextFloat() * (bottom - top)
            canvas.drawRect(x, y, x + 1.6f, y + 1.6f, dot)
        }
    }

    /** 暗角：四周压一圈 [shade]。 */
    protected fun vignette(canvas: Canvas, w: Float, h: Float, shade: Int, strength: Float = 0.75f) {
        canvas.drawRect(0f, 0f, w, h, Paint().apply {
            this.shader = RadialGradient(
                w / 2f, h * 0.42f, max(w, h) * 0.78f,
                intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, withAlpha(shade, strength)),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
        })
    }

    // render 串行持有同一个卡片实例；临时绘图对象只在 render 内使用。
    private val diamondPath by lazy(LazyThreadSafetyMode.NONE) { Path() }
    private val diamondPaint by lazy(LazyThreadSafetyMode.NONE) { Paint() }

    protected fun diamondAt(canvas: Canvas, cx: Float, cy: Float, r: Float, paint: Paint) {
        diamondPath.rewind()
        diamondPath.moveTo(cx, cy - r)
        diamondPath.lineTo(cx + r, cy)
        diamondPath.lineTo(cx, cy + r)
        diamondPath.lineTo(cx - r, cy)
        diamondPath.close()
        diamondPaint.set(paint)
        diamondPaint.style = Paint.Style.FILL
        canvas.drawPath(diamondPath, diamondPaint)
    }

    /**
     * 按区域铺一张图：封面按玩家的取景裁（没调过就居中、竖图偏上取），其余居中。
     * [record] 时记下这一张上最大的那块封面（水印之类的装饰传 false）。
     */
    protected fun drawCropped(
        canvas: Canvas,
        bitmap: Bitmap,
        dst: RectF,
        paint: Paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG),
        record: Boolean = true,
        shape: CardCoverShape = CardCoverShape.Rectangle,
    ) {
        val isCover = bitmap === assets.cover
        canvas.drawBitmap(bitmap, cropRect(bitmap, dst.width() / dst.height(), if (isCover) content.coverFrame else null), dst, paint)
        if (isCover && record) {
            val previous = coverRegions[drawingPage]
            if (previous == null || previous.width * previous.height <= dst.width() * dst.height()) {
                // 始终在 renderPage 创建的软件 Canvas 上绘制；矩阵包含渲染缩放和模板内的旋转。
                @Suppress("DEPRECATION")
                val transform = canvas.matrix
                val inverse = Matrix()
                if (transform.invert(inverse)) {
                    coverRegions[drawingPage] = CardCoverRegion(dst.width(), dst.height(), shape, dst.left, dst.top, inverse)
                }
            }
        }
    }

    /** 柔焦图铺满一块区域，饱和度乘 [saturation]（> 1 更鲜）、亮度乘 [brightness]。 */
    protected fun drawSoft(canvas: Canvas, dst: RectF, saturation: Float, brightness: Float, alpha: Int = 255): Boolean {
        val soft = assets.soft ?: return false
        val matrix = ColorMatrix().apply {
            setSaturation(saturation)
            postConcat(ColorMatrix().apply { setScale(brightness, brightness, brightness, 1f) })
        }
        val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(matrix)
            this.alpha = alpha
        }
        canvas.drawBitmap(soft, cropRect(soft, dst.width() / dst.height()), dst, paint)
        return true
    }

    /**
     * 一枚白文印：印面 [color]、留白的字（一字居中，两三字竖排，四字右起两列），细边框，再撒几处没沾上印泥的斑驳（[wear]）。
     * 印文全是半角字母时横排。
     */
    protected fun seal(canvas: Canvas, cx: Float, cy: Float, size: Float, rotation: Float, color: Int, wear: Int) {
        canvas.save()
        canvas.rotate(rotation, cx, cy)
        val rect = RectF(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f)
        canvas.drawRoundRect(rect, size * 0.1f, size * 0.1f, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
        val inset = size * 0.075f
        canvas.drawRoundRect(
            RectF(rect.left + inset, rect.top + inset, rect.right - inset, rect.bottom - inset),
            size * 0.06f, size * 0.06f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = size * 0.028f
                this.color = withAlpha(NotesCardInks.SealInk, 0.9f)
            },
        )
        val chars = graphemes(sealText)
        val ink = textPaint(bold, size * 0.36f, NotesCardInks.SealInk)
        fun put(text: String, x: Float, y: Float) = drawCentered(canvas, text, x, y - (ink.ascent() + ink.descent()) / 2f, ink)
        when {
            chars.all { it.length == 1 && it[0].code < 0x80 } -> {
                ink.textSize = size * 0.42f
                val width = ink.measureText(sealText).coerceAtLeast(1f)
                ink.textSize = min(size * 0.42f, size * 0.42f * (size * 0.7f) / width)
                put(sealText, cx, cy)
            }
            chars.size == 1 -> {
                ink.textSize = size * 0.56f
                put(chars[0], cx, cy)
            }
            chars.size == 4 -> {
                ink.textSize = size * 0.33f
                val d = size * 0.19f
                listOf(cx + d to cy - d, cx + d to cy + d, cx - d to cy - d, cx - d to cy + d)
                    .forEachIndexed { i, (x, y) -> put(chars[i], x, y) }
            }
            else -> {
                ink.textSize = if (chars.size == 2) size * 0.36f else size * 0.25f
                val step = if (chars.size == 2) size * 0.37f else size * 0.26f
                val startY = cy - step * (chars.size - 1) / 2f
                chars.forEachIndexed { i, s -> put(s, cx, startY + step * i) }
            }
        }
        val random = Random(seed * 31 + 7)
        val spot = Paint(Paint.ANTI_ALIAS_FLAG)
        repeat(30) {
            spot.color = withAlpha(wear, 0.18f + random.nextFloat() * 0.35f)
            canvas.drawCircle(rect.left + random.nextFloat() * rect.width(), rect.top + random.nextFloat() * rect.height(), 0.8f + random.nextFloat() * 2.6f, spot)
        }
        canvas.restore()
    }

    companion object {
        const val CARD_WIDTH = 1080
        const val PAGE_MAX = 3200f
        const val PAGE_SLACK = 800f
        const val MAX_PAGES = 24
        const val COVER_ASPECT = 0.75f
    }
}

/** 按模板排出书笺图片（在后台线程调用）。 */
internal fun createNotesCard(
    assets: NotesCardAssets,
    content: NotesCardContent,
    strings: NotesCardStrings,
    options: NotesCardOptions,
    locale: Locale,
): NotesCard = when (options.template) {
    NotesCardTemplate.Dialogue -> DialogueNotesCard(assets, content, strings, options, locale)
    NotesCardTemplate.Frost -> FrostNotesCard(assets, content, strings, options, locale)
    NotesCardTemplate.Ticket -> TicketNotesCard(assets, content, strings, options, locale)
    NotesCardTemplate.Column -> ColumnNotesCard(assets, content, strings, options, locale)
    NotesCardTemplate.Vertical -> VerticalNotesCard(assets, content, strings, options, locale)
    else -> NotesCardRenderer(assets, content, strings, options, locale)
}

// ================================================================================================
// 纯函数
// ================================================================================================

/** 按字形簇切开（emoji、组合字符算一个）。 */
internal fun graphemes(text: String): List<String> {
    if (text.isEmpty()) return emptyList()
    val iterator = BreakIterator.getCharacterInstance(Locale.ROOT)
    iterator.setText(text)
    val out = ArrayList<String>()
    var start = iterator.first()
    var end = iterator.next()
    while (end != BreakIterator.DONE) {
        out += text.substring(start, end)
        start = end
        end = iterator.next()
    }
    return out
}

/** ARGB 颜色换透明度（[alpha] 0–1，乘在原有透明度上）。 */
internal fun withAlpha(color: Int, alpha: Float): Int {
    val a = ((color ushr 24) * alpha.coerceIn(0f, 1f)).roundToInt()
    return (a shl 24) or (color and 0x00FFFFFF)
}

/** 按 HSV 调一种颜色：饱和度夹在 [satMin]–[satMax]，明度定为 [value]。 */
internal fun toneOf(color: Int, satMin: Float, satMax: Float, value: Float): Int {
    val hsv = FloatArray(3)
    Color.colorToHSV(color, hsv)
    hsv[1] = hsv[1].coerceIn(satMin, satMax)
    hsv[2] = value
    return Color.HSVToColor(hsv)
}

/** 取自封面的点缀色：浅色纸上压暗、深色纸上提亮，饱和度收在中段；灰调封面给 null。 */
internal fun coverAccent(color: Int, dark: Boolean): Int? {
    val hsv = FloatArray(3)
    Color.colorToHSV(color, hsv)
    if (hsv[1] < 0.08f) return null
    return if (dark) {
        Color.HSVToColor(floatArrayOf(hsv[0], hsv[1].coerceIn(0.32f, 0.58f), 0.92f))
    } else {
        Color.HSVToColor(floatArrayOf(hsv[0], hsv[1].coerceIn(0.36f, 0.7f), 0.5f))
    }
}

/** 封面缩到 24×32 的取样（ARGB）。 */
private fun sampleGrid(bitmap: Bitmap): IntArray {
    val small = Bitmap.createScaledBitmap(bitmap, SAMPLE_W, SAMPLE_H, true)
    val pixels = IntArray(SAMPLE_W * SAMPLE_H)
    small.getPixels(pixels, 0, SAMPLE_W, 0, 0, SAMPLE_W, SAMPLE_H)
    if (small !== bitmap) small.recycle()
    return pixels
}

private const val SAMPLE_W = 24
private const val SAMPLE_H = 32

private fun averageOf(pixels: IntArray, from: Int = 0, to: Int = pixels.size): Int {
    var r = 0L
    var g = 0L
    var b = 0L
    for (i in from until to) {
        r += Color.red(pixels[i])
        g += Color.green(pixels[i])
        b += Color.blue(pixels[i])
    }
    val n = (to - from).coerceAtLeast(1)
    return Color.rgb((r / n).toInt(), (g / n).toInt(), (b / n).toInt())
}

/** 最鲜明的颜色：按「饱和度 × 不偏暗也不偏亮」打分，取前几名的平均（避开孤立的一个点）。 */
private fun vibrantOf(pixels: IntArray): Int? {
    val hsv = FloatArray(3)
    val scored = pixels.map { p ->
        Color.colorToHSV(p, hsv)
        val score = hsv[1] * (1f - abs(hsv[2] - 0.68f) * 1.4f).coerceAtLeast(0f)
        score to p
    }.sortedByDescending { it.first }
    val top = scored.take(24)
    if (top.isEmpty() || top.first().first < 0.18f) return null
    return averageOf(top.map { it.second }.toIntArray())
}

/** 左上、右上、下半三块的主色，提一点饱和度。 */
private fun regionColors(pixels: IntArray): List<Int> {
    fun region(x0: Int, x1: Int, y0: Int, y1: Int): Int {
        val list = ArrayList<Int>()
        for (y in y0 until y1) for (x in x0 until x1) list += pixels[y * SAMPLE_W + x]
        val avg = averageOf(list.toIntArray())
        val hsv = FloatArray(3)
        Color.colorToHSV(avg, hsv)
        hsv[1] = (hsv[1] * 1.45f).coerceIn(0f, 0.85f)
        hsv[2] = hsv[2].coerceIn(0.35f, 0.92f)
        return Color.HSVToColor(hsv)
    }
    return listOf(
        region(0, SAMPLE_W / 2, 0, SAMPLE_H / 2),
        region(SAMPLE_W / 2, SAMPLE_W, 0, SAMPLE_H / 2),
        region(0, SAMPLE_W, SAMPLE_H / 2, SAMPLE_H),
    )
}

/** 柔焦：缩到约 40 像素宽，做三遍盒式模糊（近似高斯），放大时双线性插值就是一片平滑的色雾。 */
private fun softBlur(bitmap: Bitmap): Bitmap? = runCatching {
    val w = SOFT_W
    val h = max(1, (SOFT_W * bitmap.height / bitmap.width.toFloat()).roundToInt())
    val small = Bitmap.createScaledBitmap(bitmap, w, h, true)
    val pixels = IntArray(w * h)
    small.getPixels(pixels, 0, w, 0, 0, w, h)
    if (small !== bitmap) small.recycle()
    repeat(3) { boxBlur(pixels, w, h, 2) }
    Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
}.getOrNull()

private const val SOFT_W = 40

private fun boxBlur(pixels: IntArray, w: Int, h: Int, r: Int) {
    val tmp = IntArray(pixels.size)
    fun pass(src: IntArray, dst: IntArray, horizontal: Boolean) {
        val outer = if (horizontal) h else w
        val inner = if (horizontal) w else h
        for (o in 0 until outer) {
            for (i in 0 until inner) {
                var a = 0
                var rr = 0
                var g = 0
                var b = 0
                var n = 0
                for (k in -r..r) {
                    val j = (i + k).coerceIn(0, inner - 1)
                    val p = if (horizontal) src[o * w + j] else src[j * w + o]
                    a += p ushr 24
                    rr += (p shr 16) and 0xFF
                    g += (p shr 8) and 0xFF
                    b += p and 0xFF
                    n++
                }
                val idx = if (horizontal) o * w + i else i * w + o
                dst[idx] = ((a / n) shl 24) or ((rr / n) shl 16) or ((g / n) shl 8) or (b / n)
            }
        }
    }
    pass(pixels, tmp, horizontal = true)
    pass(tmp, pixels, horizontal = false)
}

/** 按目标宽高比裁出的源区域：有取景按取景，没有就居中（竖图偏上取：人物的脸多在上半）。 */
internal fun cropRect(bitmap: Bitmap, aspect: Float, frame: CoverFrame? = null): Rect {
    val r = cropBox(bitmap.width, bitmap.height, aspect, frame)
    val left = r[0].roundToInt().coerceAtMost(bitmap.width - 1)
    val top = r[1].roundToInt().coerceAtMost(bitmap.height - 1)
    return Rect(left, top, r[2].roundToInt().coerceAtLeast(left + 1), r[3].roundToInt().coerceAtLeast(top + 1))
}

/** 宽高比 [aspect] 的框在 [w]×[h] 的图上放到最大时的宽高。 */
internal fun baseCrop(w: Int, h: Int, aspect: Float): Pair<Float, Float> =
    if (w / h.toFloat() > aspect) (h * aspect).coerceIn(1f, w.toFloat()) to h.toFloat() else w.toFloat() to (w / aspect).coerceIn(1f, h.toFloat())

/** 裁切框 [left, top, right, bottom]（源图像素，纯函数）。 */
internal fun cropBox(w: Int, h: Int, aspect: Float, frame: CoverFrame?): FloatArray {
    val (bw, bh) = baseCrop(w, h, aspect)
    val f = frame ?: defaultCoverFrame(w, h, aspect)
    return withCropBounds(w, h, bw, bh, f) { left, top, right, bottom ->
        floatArrayOf(left, top, right, bottom)
    }
}

/** 供取景预览直接消费坐标，避免绘制阶段分配数组或重复计算基础裁切尺寸。 */
internal inline fun <T> withCropBounds(
    w: Int,
    h: Int,
    baseWidth: Float,
    baseHeight: Float,
    frame: CoverFrame,
    block: (Float, Float, Float, Float) -> T,
): T {
    val z = frame.zoom.coerceIn(1f, CoverFrame.MAX_ZOOM)
    val cw = baseWidth / z
    val ch = baseHeight / z
    val cx = (frame.cx * w).coerceIn(cw / 2f, w - cw / 2f)
    val cy = (frame.cy * h).coerceIn(ch / 2f, h - ch / 2f)
    return block(cx - cw / 2f, cy - ch / 2f, cx + cw / 2f, cy + ch / 2f)
}

/** 没调过取景时的样子：横向居中；竖图的框偏上（上边留出的空间是下边的 3/7）。 */
internal fun defaultCoverFrame(w: Int, h: Int, aspect: Float): CoverFrame {
    val (bw, bh) = baseCrop(w, h, aspect)
    val top = (h - bh) * 0.3f
    return CoverFrame(1f, 0.5f, (top + bh / 2f) / h.coerceAtLeast(1))
}

/**
 * 在预览里拖动 / 双指缩放封面：手指在卡片坐标里挪了 ([dx], [dy])、两指距离变了 [zoomBy] 倍，封面画在 [dst]（卡片坐标）。
 * 画面跟着手指走（取景框往反方向挪），放大时露出的范围变小；中心夹在不让框出图的范围里。
 */
internal fun panCoverFrame(
    frame: CoverFrame?,
    w: Int,
    h: Int,
    dstWidth: Float,
    dstHeight: Float,
    dx: Float,
    dy: Float,
    zoomBy: Float,
): CoverFrame {
    val aspect = dstWidth / dstHeight.coerceAtLeast(1f)
    val current = frame ?: defaultCoverFrame(w, h, aspect)
    val (bw, bh) = baseCrop(w, h, aspect)
    val z = (current.zoom * zoomBy).coerceIn(1f, CoverFrame.MAX_ZOOM)
    val cw = bw / z
    val ch = bh / z
    val cx = current.cx * w - dx * (cw / dstWidth.coerceAtLeast(1f))
    val cy = current.cy * h - dy * (ch / dstHeight.coerceAtLeast(1f))
    return CoverFrame(
        zoom = z,
        cx = (cx.coerceIn(cw / 2f, w - cw / 2f) / w).coerceIn(0f, 1f),
        cy = (cy.coerceIn(ch / 2f, h - ch / 2f) / h).coerceIn(0f, 1f),
    )
}

/** 解码封面（长边不超过约 1200 像素）；读不到时为 null。 */
private fun decodeCardCover(context: Context, uriText: String?): Bitmap? {
    val text = uriText?.takeIf { it.isNotBlank() } ?: return null
    return runCatching {
        val uri = if (text.startsWith('/')) Uri.fromFile(java.io.File(text)) else Uri.parse(text)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 1200) sample *= 2
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
    }.getOrNull()
}

/** 排一段字：[justify] 时 API 26+ 两端对齐；[maxLines] 超出时省略号收尾。 */
internal fun staticLayout(
    text: CharSequence,
    paint: TextPaint,
    width: Int,
    maxLines: Int = Int.MAX_VALUE,
    extra: Float = 0f,
    center: Boolean = false,
    justify: Boolean = false,
): StaticLayout {
    val builder = StaticLayout.Builder.obtain(text, 0, text.length, paint, width.coerceAtLeast(1))
        .setAlignment(if (center) Layout.Alignment.ALIGN_CENTER else Layout.Alignment.ALIGN_NORMAL)
        .setLineSpacing(extra, 1f)
        .setIncludePad(false)
        .setBreakStrategy(LineBreaker.BREAK_STRATEGY_HIGH_QUALITY)
    if (maxLines != Int.MAX_VALUE) builder.setMaxLines(maxLines).setEllipsize(TextUtils.TruncateAt.END)
    if (justify && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) builder.setJustificationMode(LineBreaker.JUSTIFICATION_MODE_INTER_WORD)
    return builder.build()
}
