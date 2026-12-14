package com.tyranor.next.ui.settings

import androidx.annotation.StringRes
import com.tyranor.next.R
import com.tyranor.next.core.engine.EngineType
import com.tyranor.next.core.settings.GraphicsFamily

/** 引擎细分设置类型：与引擎设置 Activity 共用，标识各引擎配置页。 */
enum class EngineSettingsKind(@param:StringRes val titleRes: Int) {
    KRKR(R.string.engine_settings_krkr_title),
    ONS(R.string.engine_settings_ons_title),
    ARTEMIS(R.string.engine_settings_artemis_title),
    RPG_MAKER(R.string.engine_settings_rpg_maker_title),
    TYRANO(R.string.engine_settings_tyrano_title),
    RENPY(R.string.engine_settings_renpy_title),
    RUFFLE(R.string.engine_settings_ruffle_title),
    IMPACTO(R.string.engine_settings_impacto_title),
    EASYRPG(R.string.engine_settings_easyrpg_title),
    SHIINARIO(R.string.engine_settings_shiinario_title),
    AGE(R.string.engine_settings_age_title),
    MINORI(R.string.engine_settings_minori_title),
    YURIS(R.string.engine_settings_yuris_title),
    SIGLUS(R.string.engine_settings_siglus_title),
    FRAMEBUFFER(R.string.engine_settings_framebuffer_title),
    FVP(R.string.engine_settings_fvp_title),
    ETHORNELL(R.string.ethornell_settings_title),
    CMVS(R.string.engine_settings_cmvs_title),
    SOFTPAL(R.string.engine_settings_softpal_title),
    SYSTEMNNN(R.string.engine_settings_systemnnn_title),
    XSYS35(R.string.engine_settings_xsys35_title),
    XSYS4(R.string.engine_settings_xsys4_title),
    PPSSPP(R.string.engine_settings_ppsspp_title),
    WINLATOR(R.string.engine_settings_winlator_title),
    GODOT3(R.string.engine_settings_godot3_title),
    GODOT4(R.string.engine_settings_godot4_title),
}

/**
 * 引擎页条目对应的全局引擎设置页；返回 null 表示该引擎没有全局设置入口
 * （Switch / 第三方运行时模块 / 安卓游戏 / 未知引擎）。
 */
internal fun engineSettingsKindOf(engine: EngineType): EngineSettingsKind? = when (engine) {
    EngineType.KIRIKIRI -> EngineSettingsKind.KRKR
    EngineType.ONS -> EngineSettingsKind.ONS
    EngineType.ARTEMIS -> EngineSettingsKind.ARTEMIS
    EngineType.RPGMAKER, EngineType.RPG_MV, EngineType.RPG_MZ -> EngineSettingsKind.RPG_MAKER
    EngineType.TYRANO, EngineType.VN, EngineType.WEB_OTHER -> EngineSettingsKind.TYRANO
    EngineType.RENPY -> EngineSettingsKind.RENPY
    EngineType.RUFFLE -> EngineSettingsKind.RUFFLE
    EngineType.GODOT3 -> EngineSettingsKind.GODOT3
    EngineType.GODOT4 -> EngineSettingsKind.GODOT4
    EngineType.IMPACTO -> EngineSettingsKind.IMPACTO
    EngineType.EASYRPG -> EngineSettingsKind.EASYRPG
    EngineType.SHIINARIO -> EngineSettingsKind.SHIINARIO
    EngineType.AGE -> EngineSettingsKind.AGE
    EngineType.MINORI -> EngineSettingsKind.MINORI
    EngineType.SIGLUS -> EngineSettingsKind.SIGLUS
    EngineType.REALLIVE, EngineType.AVG32, EngineType.UK2 -> EngineSettingsKind.FRAMEBUFFER
    EngineType.FVP -> EngineSettingsKind.FVP
    EngineType.ETHORNELL -> EngineSettingsKind.ETHORNELL
    EngineType.CMVS -> EngineSettingsKind.CMVS
    EngineType.SOFTPAL -> EngineSettingsKind.SOFTPAL
    EngineType.SYSTEMNNN -> EngineSettingsKind.SYSTEMNNN
    EngineType.XSYS35 -> EngineSettingsKind.XSYS35
    EngineType.XSYS4 -> EngineSettingsKind.XSYS4
    EngineType.PSP -> EngineSettingsKind.PPSSPP
    EngineType.YURIS -> EngineSettingsKind.YURIS
    EngineType.CATSYSTEM2, EngineType.PC -> EngineSettingsKind.WINLATOR
    EngineType.NINTENDO_SWITCH,
    EngineType.RUNTIME_MODULE,
    EngineType.ANDROID_APP,
    EngineType.UNKNOWN,
    -> null
}

/**
 * 设置页（全局 / 单游戏）使用的滤镜族投影。
 *
 * <p>与 `EngineType.graphicsFamily()`（core/settings，供单游戏设置页投影）
 * 并列存在的原因只是分层方向：core 不得反向依赖 ui。两者必须一致，
 * `EngineSettingsKindGraphicsTest` 对每个 `EngineType` 交叉校验（有族引擎两侧取值相同、
 * 无族引擎两侧皆为 null 且在两份显式白名单内），避免「全局页有卡片、
 * 单游戏页没卡片」的静默分歧。</p>
 *
 * <p>注意：启动编排（`EngineLauncher`）与覆盖解析（`EngineSettingsResolver`）不经这两个
 * 投影取族，而是直接写 `GraphicsFamily.*` 常量；本函数只服务设置页。</p>
 */
internal fun EngineSettingsKind.graphicsFamily(): GraphicsFamily? = when (this) {
    EngineSettingsKind.KRKR -> GraphicsFamily.KR
    EngineSettingsKind.ARTEMIS -> GraphicsFamily.ARTEMIS
    // RealLive / AVG32 / UK2 与 Siglus 共用 libsiglus.so 运行库，滤镜设置共用。
    EngineSettingsKind.SIGLUS, EngineSettingsKind.FRAMEBUFFER -> GraphicsFamily.SIGLUS
    EngineSettingsKind.ONS -> GraphicsFamily.ONS
    // 不写 `else -> null`：新增枚举值必须在此显式表态，否则编译失败（R18-3）。
    EngineSettingsKind.RPG_MAKER,
    EngineSettingsKind.TYRANO,
    EngineSettingsKind.RENPY,
    EngineSettingsKind.RUFFLE,
    EngineSettingsKind.GODOT3,
    EngineSettingsKind.GODOT4,
    EngineSettingsKind.IMPACTO,
    EngineSettingsKind.EASYRPG,
    EngineSettingsKind.SHIINARIO,
    EngineSettingsKind.AGE,
    EngineSettingsKind.MINORI,
    EngineSettingsKind.FVP,
    EngineSettingsKind.ETHORNELL,
    EngineSettingsKind.CMVS,
    EngineSettingsKind.SOFTPAL,
    EngineSettingsKind.SYSTEMNNN,
    EngineSettingsKind.XSYS35,
    EngineSettingsKind.XSYS4,
    EngineSettingsKind.PPSSPP,
    EngineSettingsKind.YURIS,
    EngineSettingsKind.WINLATOR,
    -> null
}
