package com.tyranor.next.core.game.playtime

/** 一天（本地日历日）的游玩时长。 */
data class PlaytimeDay(val epochDay: Long, val millis: Long)

/** 一次游玩（同一会话的所有片段合在一起）：会话开始时间（墙钟毫秒）与时长。 */
data class PlaytimeSession(val sessionId: String, val startedAtMillis: Long, val millis: Long)

/** 一部游戏的游玩记录。days 按日期升序、只含有时长的天；sessions 按开始时间升序；没有记录时 first/last 为 0。 */
data class PlaytimeHistory(
    val totalMillis: Long = 0L,
    val days: List<PlaytimeDay> = emptyList(),
    val sessions: List<PlaytimeSession> = emptyList(),
    val firstPlayedAt: Long = 0L,
    val lastPlayedAt: Long = 0L,
)
