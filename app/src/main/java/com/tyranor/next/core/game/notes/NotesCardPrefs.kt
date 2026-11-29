package com.tyranor.next.core.game.notes

import android.content.Context
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/** 纸：象牙宣纸、雪白、樱粉、墨色、封面色（取封面主色的极淡一层）、封面铺底（模糊的封面铺满整张、压暗）。 */
enum class NotesCardPaper { Ivory, Snow, Sakura, Ink, CoverTint, CoverBackdrop }

/** 书名栏：封面斜贴在侧、封面居中描框、封面通栏（铺满上半张）、封面小图（书名左边一张不斜的小封面）。 */
enum class NotesCardLayout { Side, Center, Hero, Plain }

/** 正文：素面、横线（带朱色页边线）、稿纸格（20×20 原稿用纸，一格一字）。 */
enum class NotesCardLines { Plain, Ruled, Grid }

/** 点缀色：朱砂、泥金、黛青、樱红、取自封面。 */
enum class NotesCardAccent { Vermilion, Gold, Indigo, Rose, Cover }

/** 边框：无、细线、描金双线（四角菱饰）。 */
enum class NotesCardFrame { None, Hairline, Gilt }

enum class NotesCardTextSize { Small, Medium, Large }

/** 一套「信笺」的部件搭配（素笺 / 夜墨 / 稿纸与自定义由它搭出来）。 */
data class NotesCardStyle(
    val paper: NotesCardPaper = NotesCardPaper.Ivory,
    val layout: NotesCardLayout = NotesCardLayout.Side,
    val lines: NotesCardLines = NotesCardLines.Ruled,
    val frame: NotesCardFrame = NotesCardFrame.None,
)

/**
 * 书笺图片的模板。前五套是各自画出来的成品版式，后三套与「自定义」是信笺部件（[NotesCardStyle]）搭出来的：
 *
 * - 对白：封面当作游戏画面铺满上半张，下面一个 ADV 对话框装正文，名牌写署名，右上角一排快捷菜单；
 * - 琉璃：模糊的封面与几团取自封面的柔光铺底，正中一张毛玻璃卡片；
 * - 票根：一张入场券——封面印在券面上，资料是一格格的券面信息，撕线下面是存根（编号、条码、印章）；
 * - 专栏：杂志的一页——报头、通栏大图、大标题、首字下沉的正文与「文 / 署名」；
 * - 八行笺：竖排、右起，朱丝栏的八行信笺，封面淡淡地印在角上；
 * - 夜墨 / 素笺 / 稿纸：墨色描金、象牙横线、20×20 原稿用纸三种信笺；
 * - 自定义：玩家自己搭的信笺。
 *
 * [defaultAccent] 是这套模板自己的点缀色（玩家没有另选时用它）。
 */
enum class NotesCardTemplate(val defaultAccent: NotesCardAccent) {
    Dialogue(NotesCardAccent.Cover),
    Frost(NotesCardAccent.Cover),
    Ticket(NotesCardAccent.Vermilion),
    Column(NotesCardAccent.Vermilion),
    Vertical(NotesCardAccent.Vermilion),
    Night(NotesCardAccent.Gold),
    Ivory(NotesCardAccent.Vermilion),
    Manuscript(NotesCardAccent.Vermilion),
    Custom(NotesCardAccent.Vermilion);

    /** 用信笺部件搭的模板（可以在它的基础上改部件，改了就成了「自定义」）。 */
    val composable: Boolean get() = composedStyle(NotesCardStyle()) != null

    /** 信笺部件的搭配；成品版式返回 null。 */
    fun composedStyle(custom: NotesCardStyle): NotesCardStyle? = when (this) {
        Night -> NotesCardStyle(NotesCardPaper.Ink, NotesCardLayout.Center, NotesCardLines.Plain, NotesCardFrame.Gilt)
        Ivory -> NotesCardStyle(NotesCardPaper.Ivory, NotesCardLayout.Side, NotesCardLines.Ruled, NotesCardFrame.None)
        Manuscript -> NotesCardStyle(NotesCardPaper.Ivory, NotesCardLayout.Plain, NotesCardLines.Grid, NotesCardFrame.None)
        Custom -> custom
        else -> null
    }
}

/**
 * 书笺图片印哪些东西、用哪套模板（玩家在书笺图片页里选，全局记住，下次沿用）。
 *
 * - [accent] 点缀色（null = 模板自己的）、[textSize] 字号，对每套模板都有效；
 * - 书名栏：[cover] 封面、[original] 原名、[engine] 引擎；
 * - 数据：[playtime] 游玩时长、[lastOpened] 上次打开、[reached] 已达成结局、[count] 字数；
 * - 落款：[signOff] 落款「—— [signature]」，[written] 写作日期，[seal] 盖一枚印（[sealText]，留空用默认）；
 * - 页脚：[creator] 「由 [signature] 创建」，[app] 「分享自 应用名」。
 */
data class NotesCardOptions(
    val template: NotesCardTemplate = NotesCardTemplate.Dialogue,
    val custom: NotesCardStyle = NotesCardStyle(),
    val accent: NotesCardAccent? = null,
    val textSize: NotesCardTextSize = NotesCardTextSize.Medium,
    val cover: Boolean = true,
    val original: Boolean = true,
    val engine: Boolean = true,
    val playtime: Boolean = true,
    val lastOpened: Boolean = false,
    val reached: Boolean = true,
    val count: Boolean = false,
    val signOff: Boolean = true,
    val written: Boolean = true,
    val seal: Boolean = true,
    val creator: Boolean = false,
    val app: Boolean = true,
    val signature: String = "",
    val sealText: String = "",
) {
    /** 这一次用的信笺部件（成品版式为 null）。 */
    val style: NotesCardStyle? get() = template.composedStyle(custom)

    /** 这一次的点缀色。 */
    val resolvedAccent: NotesCardAccent get() = accent ?: template.defaultAccent

    /** 署名去掉首尾空白、限长。 */
    val signatureText: String get() = signature.trim().takeCodePoints(MAX_SIGNATURE)

    /** 印文：去掉空白后最多四个字。 */
    val sealCharacters: String get() = sealText.filterNot(Char::isWhitespace).takeCodePoints(MAX_SEAL)

    /** 在信笺模板上改一个部件：从当前这套出发，变成玩家自己的「自定义」。成品版式上调用不改动。 */
    fun customize(change: (NotesCardStyle) -> NotesCardStyle): NotesCardOptions {
        val base = style ?: return this
        return copy(
            template = NotesCardTemplate.Custom,
            custom = change(base),
            accent = accent ?: resolvedAccent.takeIf { it != NotesCardTemplate.Custom.defaultAccent },
        )
    }

    companion object {
        const val MAX_SIGNATURE = 24
        const val MAX_SEAL = 4
    }
}

internal fun String.takeCodePoints(limit: Int): String =
    substring(0, offsetByCodePoints(0, minOf(limit, codePointCount(0, length))))

/** 书笺图片的选项只存一份（不分游戏）：`shared_prefs/notes_card.xml` 里一段 JSON。 */
object NotesCardPrefs {
    private const val FILE = "notes_card"
    private const val KEY = "options"

    fun load(context: Context): NotesCardOptions =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, null)
            ?.let { runCatching { NotesCardOptionsCodec.decode(JSONObject(it)) }.getOrNull() }
            ?: NotesCardOptions()

    fun save(context: Context, options: NotesCardOptions) {
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putString(KEY, NotesCardOptionsCodec.encode(options).toString())
            .apply()
    }

    /** 这本书的封面取景（没调过为 null）。每本书一份，跟模板无关。 */
    fun loadFrame(context: Context, gameUri: String): CoverFrame? =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(frameKey(gameUri), null)
            ?.let { runCatching { CoverFrame.decode(JSONObject(it)) }.getOrNull() }

    /** 存这本书的封面取景；null = 恢复默认。 */
    fun saveFrame(context: Context, gameUri: String, frame: CoverFrame?) {
        val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
        if (frame == null) prefs.remove(frameKey(gameUri)) else prefs.putString(frameKey(gameUri), frame.encode().toString())
        prefs.apply()
    }

    private fun frameKey(gameUri: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(gameUri.toByteArray(StandardCharsets.UTF_8))
        return "frame_" + bytes.take(12).joinToString("") { "%02x".format(it) }
    }
}

/**
 * 书笺图片里封面的取景：放大 [zoom] 倍（1 = 在这个位置能放下的最大范围），取景框中心落在封面的 ([cx], [cy])（0–1，
 * 相对整张封面）。各模板放封面的框宽高比不同，取景按「中心 + 放大倍数」记，换模板时露出的仍是同一块。
 */
data class CoverFrame(val zoom: Float, val cx: Float, val cy: Float) {
    fun encode(): JSONObject = JSONObject().put("zoom", zoom.toDouble()).put("cx", cx.toDouble()).put("cy", cy.toDouble())

    companion object {
        const val MAX_ZOOM = 4f

        fun decode(o: JSONObject): CoverFrame? {
            val zoom = o.optDouble("zoom", Double.NaN).toFloat()
            val cx = o.optDouble("cx", Double.NaN).toFloat()
            val cy = o.optDouble("cy", Double.NaN).toFloat()
            if (!zoom.isFinite() || !cx.isFinite() || !cy.isFinite()) return null
            return CoverFrame(zoom.coerceIn(1f, MAX_ZOOM), cx.coerceIn(0f, 1f), cy.coerceIn(0f, 1f))
        }
    }
}

/** 选项的编解码（纯函数，JVM 可测）：缺的键用默认值，认不出的枚举回落默认。 */
internal object NotesCardOptionsCodec {
    private const val VERSION = 2

    fun encode(o: NotesCardOptions): JSONObject = JSONObject()
        .put("version", VERSION)
        .put("template", o.template.name)
        .put(
            "custom",
            JSONObject()
                .put("paper", o.custom.paper.name)
                .put("layout", o.custom.layout.name)
                .put("lines", o.custom.lines.name)
                .put("frame", o.custom.frame.name),
        )
        .put("accent", o.accent?.name ?: "")
        .put("text_size", o.textSize.name)
        .put("cover", o.cover)
        .put("original", o.original)
        .put("engine", o.engine)
        .put("playtime", o.playtime)
        .put("last_opened", o.lastOpened)
        .put("reached", o.reached)
        .put("count", o.count)
        .put("sign_off", o.signOff)
        .put("written", o.written)
        .put("seal", o.seal)
        .put("creator", o.creator)
        .put("app", o.app)
        .put("signature", o.signatureText)
        .put("seal_text", o.sealCharacters)

    fun decode(j: JSONObject): NotesCardOptions {
        val d = NotesCardOptions()
        val c = j.optJSONObject("custom")
        val ds = d.custom
        return NotesCardOptions(
            template = enumOf(j.optString("template"), d.template),
            custom = NotesCardStyle(
                paper = enumOf(c?.optString("paper"), ds.paper),
                layout = enumOf(c?.optString("layout"), ds.layout),
                lines = enumOf(c?.optString("lines"), ds.lines),
                frame = enumOf(c?.optString("frame"), ds.frame),
            ),
            accent = enumValues<NotesCardAccent>().firstOrNull { it.name == j.optString("accent") },
            textSize = enumOf(j.optString("text_size"), d.textSize),
            cover = j.optBoolean("cover", d.cover),
            original = j.optBoolean("original", d.original),
            engine = j.optBoolean("engine", d.engine),
            playtime = j.optBoolean("playtime", d.playtime),
            lastOpened = j.optBoolean("last_opened", d.lastOpened),
            reached = j.optBoolean("reached", d.reached),
            count = j.optBoolean("count", d.count),
            signOff = j.optBoolean("sign_off", d.signOff),
            written = j.optBoolean("written", d.written),
            seal = j.optBoolean("seal", d.seal),
            creator = j.optBoolean("creator", d.creator),
            app = j.optBoolean("app", d.app),
            signature = j.optString("signature", "").trim().takeCodePoints(NotesCardOptions.MAX_SIGNATURE),
            sealText = j.optString("seal_text", "").filterNot(Char::isWhitespace).takeCodePoints(NotesCardOptions.MAX_SEAL),
        )
    }

    private inline fun <reified E : Enum<E>> enumOf(name: String?, fallback: E): E =
        enumValues<E>().firstOrNull { it.name == name } ?: fallback
}
