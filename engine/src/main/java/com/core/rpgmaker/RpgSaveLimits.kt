package com.core.rpgmaker

/**
 * RPG Maker MV/MZ 存档读写的跨模块共享上限。
 *
 * 引擎侧 [RpgMakerStorage] 与应用侧格式转化/互通必须使用同一数值：引擎读取超过
 * [MAX_SAVE_BYTES] 的存档会直接返回空串，应用侧若把它当作「可读」继续跳过，就会出现
 * 「转化成功但引擎读不到」的静默失败。
 */
object RpgSaveLimits {
    /** 单存档读取上限：8 MiB（MV/MZ 共用）。 */
    const val MAX_SAVE_BYTES = 8L * 1024L * 1024L
}
