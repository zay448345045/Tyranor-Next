package com.tyranor.next.core.engine.graphics

import com.core.engine.LaunchContract
import com.core.gl.GraphicsFilterChain
import com.tyranor.next.core.engine.EngineType
import com.tyranor.next.core.settings.GraphicsCapabilities
import com.tyranor.next.core.settings.GraphicsFamily
import com.tyranor.next.core.settings.GraphicsRefreshInterval
import com.tyranor.next.core.settings.GraphicsSettings
import com.tyranor.next.core.settings.GraphicsSettingsCodec

/** Shared by every graphics-family launch branch; unsupported hosts receive an explicit disabled request. */
internal object GraphicsLaunchPolicy {
    /** Neutral expansion contract for hosts without a graphics settings family. */
    fun disabledExtras(): Map<String, Any> = extras(
        GraphicsSettings(enabled = false, chain = emptyList()),
        GraphicsCapabilities(false),
    )

    fun missingDisabledExtras(existingKeys: Set<String>): Map<String, Any> =
        disabledExtras().filterKeys { it !in existingKeys }

    fun artemisExtras(settings: GraphicsSettings, capability: GraphicsCapabilities): Map<String, Any> {
        val requested = extras(settings, GraphicsCapabilities(true))
        return extras(settings, capability) + mapOf(
            LaunchContract.ARTEMIS_GRAPHICS_REQUESTED_ENABLED to requested.getValue(LaunchContract.GRAPHICS_FILTER_ENABLED),
            LaunchContract.ARTEMIS_GRAPHICS_REQUESTED_ANALYZER to requested.getValue(LaunchContract.GRAPHICS_FILTER_ANALYZER),
        )
    }

    /**
     * 内置滤镜宿主所属的滤镜族：Siglus 本体与 RealLive / AVG32 / UK2 共用 `libsiglus.so`
     * （后者走 CPU 帧缓冲 ABI），因此同属 [GraphicsFamily.SIGLUS]；ONScripter 经 vendored
     * SDL2 胶水代理自成 [GraphicsFamily.ONS]。`null` 表示该引擎没有内置滤镜宿主。
     */
    fun launchedFamily(engine: EngineType): GraphicsFamily? = when (engine) {
        EngineType.SIGLUS, EngineType.REALLIVE, EngineType.AVG32, EngineType.UK2 ->
            GraphicsFamily.SIGLUS
        EngineType.ONS -> GraphicsFamily.ONS
        else -> null
    }

    /**
     * 内置宿主的启动滤镜请求：先按 [launchedFamily] 选中要消费的设置（决定读
     * `siglus_graphics_v1` 还是 `ons_graphics_v1`），再按该族的运行时能力编码 extras。
     *
     * <p>抽成纯函数是为了让接线（用错族的设置、漏调）能在 JVM 上断言，而不是只能靠真机观察
     * 滤镜有没有生效。不支持滤镜的引擎返回 `null`，由调用方决定下发什么。</p>
     */
    fun launchedExtras(
        engine: EngineType,
        siglus: GraphicsSettings,
        ons: GraphicsSettings,
    ): Map<String, Any>? = when (launchedFamily(engine)) {
        GraphicsFamily.SIGLUS ->
            extras(siglus, GraphicsCapabilities.forRuntime(GraphicsFamily.SIGLUS))
        GraphicsFamily.ONS ->
            extras(ons, GraphicsCapabilities.forRuntime(GraphicsFamily.ONS))
        else -> null
    }

    fun extras(settings: GraphicsSettings, capability: GraphicsCapabilities): Map<String, Any> {
        val encoded = if (GraphicsSettingsCodec.validChain(settings.chain)) GraphicsSettingsCodec.encodeChain(settings.chain) else "v1:"
        val parsed = GraphicsFilterChain.parse(encoded)
        val enabled = parsed != null && parsed.hasActive() && GraphicsSettingsCodec.effectiveEnabled(settings, capability)
        return mapOf(
            LaunchContract.GRAPHICS_FILTER_CHAIN to (parsed?.encode() ?: "v1:"),
            LaunchContract.GRAPHICS_FILTER_ENABLED to enabled,
            LaunchContract.GRAPHICS_FILTER_ANALYZER to (enabled && settings.analyzer),
            LaunchContract.GRAPHICS_FILTER_ANALYZER_POSITION to settings.analyzerPosition.wire,
            LaunchContract.GRAPHICS_FILTER_REFRESH_INTERVAL_MS to GraphicsRefreshInterval.normalize(settings.refreshIntervalMs),
        )
    }
}
