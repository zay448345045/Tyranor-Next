package com.tyranor.next.core.game.notes

import android.content.Context
import org.json.JSONObject

/**
 * 游玩数据分享图的模板（以游玩数据为主体，不印书笺正文）：
 *
 * - 档案：一份游玩档案——封面照片、累计时长的大数字、六格数据、近二十周的每日热力格与近十二个月的柱子；
 * - 月历：一页台历——封面横幅上压着月份，下面一个月的日历，每天按玩了多久晕开一团墨色、写上时长；
 * - 存档：游戏里的「存档 / 读档」画面——几个存档位记着初次游玩、最长的一次、玩得最久的一天与最近一次，
 *   下面一个 ADV 对话框念出累计时长；
 * - 星轨：夜空里一圈二十四小时的星盘——每个钟点玩了多久就亮多长一段，正中是累计时长，下面是一周七天的分布。
 *
 * [defaultAccent] 是这套模板自己的点缀色（玩家没有另选时用它）。
 */
enum class PlayCardTemplate(val defaultAccent: NotesCardAccent) {
    Dossier(NotesCardAccent.Vermilion),
    Calendar(NotesCardAccent.Vermilion),
    SaveSlot(NotesCardAccent.Cover),
    Orbit(NotesCardAccent.Gold),
}

/**
 * 游玩数据分享图印哪些东西（全局记住）。落款、署名、印章、「由…创建 / 分享自」与书笺图片共用
 * [NotesCardOptions] 里的那几项，这里只放游玩数据自己的：
 *
 * - [accent] 点缀色（null = 模板自己的）；书名栏 [cover] / [original] / [engine]；
 * - [heatmap] 每日热力格、[months] 每月时长、[hours] 一天里的时段、[details] 详细数据（次数、最长一次、平均、连续天数……）。
 */
data class PlayCardOptions(
    val template: PlayCardTemplate = PlayCardTemplate.Dossier,
    val accent: NotesCardAccent? = null,
    val cover: Boolean = true,
    val original: Boolean = true,
    val engine: Boolean = true,
    val heatmap: Boolean = true,
    val months: Boolean = true,
    val hours: Boolean = true,
    val details: Boolean = true,
) {
    val resolvedAccent: NotesCardAccent get() = accent ?: template.defaultAccent
}

/** 与书笺图片的选项存在同一个文件里（`shared_prefs/notes_card.xml` 的另一个键）。 */
object PlayCardPrefs {
    private const val FILE = "notes_card"
    private const val KEY = "play_options"

    fun load(context: Context): PlayCardOptions =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, null)
            ?.let { runCatching { PlayCardOptionsCodec.decode(JSONObject(it)) }.getOrNull() }
            ?: PlayCardOptions()

    fun save(context: Context, options: PlayCardOptions) {
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putString(KEY, PlayCardOptionsCodec.encode(options).toString())
            .apply()
    }
}

/** 编解码（纯函数，JVM 可测）：缺的键用默认值，认不出的枚举回落默认。 */
internal object PlayCardOptionsCodec {
    private const val VERSION = 1

    fun encode(o: PlayCardOptions): JSONObject = JSONObject()
        .put("version", VERSION)
        .put("template", o.template.name)
        .put("accent", o.accent?.name ?: "")
        .put("cover", o.cover)
        .put("original", o.original)
        .put("engine", o.engine)
        .put("heatmap", o.heatmap)
        .put("months", o.months)
        .put("hours", o.hours)
        .put("details", o.details)

    fun decode(j: JSONObject): PlayCardOptions {
        val d = PlayCardOptions()
        return PlayCardOptions(
            template = PlayCardTemplate.entries.firstOrNull { it.name == j.optString("template") } ?: d.template,
            accent = NotesCardAccent.entries.firstOrNull { it.name == j.optString("accent") },
            cover = j.optBoolean("cover", d.cover),
            original = j.optBoolean("original", d.original),
            engine = j.optBoolean("engine", d.engine),
            heatmap = j.optBoolean("heatmap", d.heatmap),
            months = j.optBoolean("months", d.months),
            hours = j.optBoolean("hours", d.hours),
            details = j.optBoolean("details", d.details),
        )
    }
}
