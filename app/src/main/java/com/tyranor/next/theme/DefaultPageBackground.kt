package com.tyranor.next.theme

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.tyranor.next.core.settings.AppSettingsStore
import com.tyranor.next.core.settings.DefaultThemeParticleStyle
import com.tyranor.next.ui.common.collectSettingAsState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.sin
import kotlin.random.Random

/** 粒子数量：小尺寸 + 较高密度，保持轻盈但可见；全屏背景逐帧绘制仍然很轻。 */
private const val ParticleCount = 42

/** 固定随机种子：进程内位置/速度稳定，重组或切换主题色时不会跳动。 */
private const val ParticleSeed = 20261103

/** 气泡缓慢漂浮，维持约 30fps。按键瀑布使用每一帧的时间。 */
private const val BubbleFrameIntervalNanos = 33_000_000L

/** 按键符号离屏精灵的超采样倍数：按 2× 渲染，绘制时缩放回原尺寸，保留圆头描边与抗锯齿。 */
private const val ButtonSymbolSupersample = 2f

/** 精灵四周留白（未超采样像素）：容纳超出的线宽、圆头端帽与多边形尖角。 */
private const val ButtonSymbolPaddingPx = 1.5f

/** 样式与像素密度稳定后再离屏构建，快速切换时避免反复建图。 */
private const val ButtonSymbolBuildDelayMillis = 96L

/** 精灵缓存条数：一类符号约 42 个别名（按半径 / 线宽区分），留一代余量。 */
private const val ButtonSymbolCacheEntries = 64

private const val TAG = "DefaultPageBackground"

/** 单个粒子的静态参数（位置/速度归一化到屏幕比例）。 */
private data class FloatingParticle(
    val startX: Float,
    val startY: Float,
    val radiusDp: Float,
    /** 每秒移动的屏幕高度比例，正值向下。 */
    val verticalSpeed: Float,
    /** 水平摆动的屏幕宽度比例。 */
    val swayAmplitude: Float,
    /** 摆动角速度（弧度/秒）。 */
    val swaySpeed: Float,
    val phase: Float,
    /** `9f * sin(phase)`：瀑布倾斜中不随时间变化的部分，避免逐帧重复求值。 */
    val tiltPhase: Float,
    val color: Color,
    val alpha: Float,
)

/**
 * 绘制期常量：只随粒子集合与屏幕密度变化，由 `drawWithCache` 缓存，避免在逐帧循环里
 * 重复做 dp→px 换算与 [Stroke] 构造。
 */
private class ParticleDrawData(
    /** 每颗粒子的屏幕半径（像素），顺序与粒子列表一致。 */
    val radiusPx: FloatArray,
    /** 按键图形的描边样式，顺序与粒子列表一致；气泡上升不使用。 */
    val strokes: Array<Stroke>,
    /** 按键瀑布的白色精灵色调（每颗粒子自己的颜色，逐帧复用，不再每次新建 ColorFilter）。 */
    val tints: Array<ColorFilter>,
)

/**
 * 默认外观风格的页面背景：纯色底（`PageGrey`）加随主题色变化的背景粒子。
 *
 * - 仅**默认外观风格**生效；复古玻璃与白雾玻璃有独立的页面背景实现（[GlassBackground]），本组件为 no-op。
 * - 粒子在绘制阶段读取动画时间，只失效绘制、不触发重组。
 * - 系统关闭动画（开发者选项/无障碍）时停止动画，保留静态粒子。
 * - 应用设置关闭「默认主题粒子」时只绘制纯色底。
 * - 背景层必须是**独立空层**（不含页面内容），由页面根作为第一个子节点挂载。
 */
@Composable
fun DefaultPageBackgroundLayer(modifier: Modifier = Modifier) {
    if (AppThemeColors.isGlass || AppThemeColors.isMilkGlass) return
    val background = modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
    val particlesEnabled by AppSettingsStore.defaultThemeParticlesEnabled.collectSettingAsState()
    if (!particlesEnabled) {
        // 关闭粒子时仍要保留自定义背景图（图片在纯色底之上、页面内容之下）
        Box(background) { CustomBackgroundImageLayer() }
        return
    }
    val style by AppSettingsStore.defaultThemeParticleStyle.collectSettingAsState()
    val primary = AppThemeColors.primary
    val buttonWaterfall = style == DefaultThemeParticleStyle.BUTTON_WATERFALL
    val particles = remember(primary, buttonWaterfall) { buildFloatingParticles(primary, buttonWaterfall) }
    var elapsedSeconds by remember(style) { mutableFloatStateOf(0f) }
    // 按键瀑布的符号精灵与主题色无关（白色底图 + 逐帧 tint），只随样式 / 屏幕密度重建；
    // 构建在后台线程完成，就绪前继续走原来的矢量描边，首帧不会被建图阻塞。
    val localDensity = LocalDensity.current
    val spriteDensity = localDensity.density
    val buttonSymbols = if (buttonWaterfall) {
        remember(style, spriteDensity) { mutableStateOf<Array<ButtonSymbolSprite?>?>(null) }
    } else {
        null
    }
    if (buttonSymbols != null) {
        LaunchedEffect(buttonSymbols) {
            delay(ButtonSymbolBuildDelayMillis)
            val drawData = localDensity.buildParticleDrawData(particles, buttonWaterfall = true)
            val sprites = try {
                withContext(Dispatchers.Default) {
                    buildButtonSymbolSprites(drawData)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                // 建图失败时继续使用矢量描边。
                Log.w(TAG, "Falling back to vector particles: sprite build failed", failure)
                null
            }
            buttonSymbols.value = sprites
        }
    }

    LaunchedEffect(style) {
        if (!ValueAnimator.areAnimatorsEnabled()) return@LaunchedEffect
        val frameInterval = if (buttonWaterfall) 0L else BubbleFrameIntervalNanos
        var startNanos = 0L
        var lastUpdateNanos = 0L
        while (true) {
            withFrameNanos { now ->
                if (startNanos == 0L) startNanos = now
                if (lastUpdateNanos == 0L || now - lastUpdateNanos >= frameInterval) {
                    lastUpdateNanos = now
                    elapsedSeconds = (now - startNanos) / 1_000_000_000f
                }
            }
        }
    }

    // 两种样式都只更新自己的空图层（默认 alpha = 1、不裁剪，绘制指令与顺序不变），纯色底、自定义背景图
    // 与页面内容因此可以复用已录制的绘制指令：气泡上升约 30fps、瀑布随显示帧更新，都不再触发整窗重录。
    // 自定义背景图必须单独放在粒子层下方；不能用带纯色背景的 background 修饰符画粒子层，
    // 否则会在图片之上再铺一层不透明色。
    Box(background) {
        CustomBackgroundImageLayer()
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer()
                // 密度换算与描边对象只在粒子集合、尺寸或密度变化时重建，逐帧循环只读取绘制参数。
                .drawWithCache {
                    val drawData = buildParticleDrawData(particles, buttonWaterfall)
                    onDrawBehind {
                        drawFloatingParticles(
                            particles = particles,
                            drawData = drawData,
                            timeSeconds = elapsedSeconds,
                            buttonWaterfall = buttonWaterfall,
                            buttonSymbols = if (density == spriteDensity) buttonSymbols?.value else null,
                        )
                    }
                },
        )
    }
}

/** 以主题色为基准生成同色系粒子（色相偏移 +36° / -36°），保证随「色调轮盘」整体换色。 */
private fun buildFloatingParticles(primary: Color, buttonWaterfall: Boolean): List<FloatingParticle> {
    val random = Random(ParticleSeed)
    val palette = listOf(
        primary,
        shiftHue(primary, 36f),
        shiftHue(primary, -36f),
    )
    val radiusScale = if (buttonWaterfall) 1.65f else 1f
    val verticalSpeedScale = if (buttonWaterfall) 2.8f else -1f
    val swayAmplitudeScale = if (buttonWaterfall) 1.65f else 1f
    val swaySpeedScale = if (buttonWaterfall) 1.8f else 1f
    return List(ParticleCount) {
        // 随机数的取值顺序与旧实现逐项一致，保证同一主题下粒子位置、速度与颜色不跳变。
        val startX = random.nextFloat()
        val startY = random.nextFloat()
        val radiusDp = (2.5f + random.nextFloat() * 5.5f) * radiusScale
        val verticalSpeed = (0.012f + random.nextFloat() * 0.024f) * verticalSpeedScale
        val swayAmplitude = (0.02f + random.nextFloat() * 0.05f) * swayAmplitudeScale
        val swaySpeed = (0.20f + random.nextFloat() * 0.40f) * swaySpeedScale
        val phase = random.nextFloat() * (2f * PI.toFloat())
        FloatingParticle(
            startX = startX,
            startY = startY,
            radiusDp = radiusDp,
            verticalSpeed = verticalSpeed,
            swayAmplitude = swayAmplitude,
            swaySpeed = swaySpeed,
            phase = phase,
            tiltPhase = if (buttonWaterfall) 9f * sin(phase) else 0f,
            color = palette[random.nextInt(palette.size)],
            alpha = 0.12f + random.nextFloat() * 0.12f,
        )
    }
}

/**
 * 把密度换算与描边对象移到缓存里：每颗粒子的半径与描边宽度只依赖自身 dp 半径和当前屏幕密度，
 * 逐帧循环直接取像素值，不再重复 `dp.toPx()` 或构造 [Stroke]。
 */
private fun Density.buildParticleDrawData(
    particles: List<FloatingParticle>,
    buttonWaterfall: Boolean,
): ParticleDrawData {
    val radiusPx = FloatArray(particles.size) { particles[it].radiusDp.dp.toPx() }
    // 描边与色调只有按键瀑布使用；气泡上升返回空数组，绘制分支不会索引它。
    val strokes: Array<Stroke>
    val tints: Array<ColorFilter>
    if (buttonWaterfall) {
        val minimumStrokeWidth = 1.dp.toPx()
        strokes = Array(particles.size) { Stroke(maxOf(minimumStrokeWidth, radiusPx[it] * 0.17f)) }
        tints = Array(particles.size) { ColorFilter.tint(particles[it].color) }
    } else {
        strokes = emptyArray()
        tints = emptyArray()
    }
    return ParticleDrawData(radiusPx, strokes, tints)
}

private fun DrawScope.drawFloatingParticles(
    particles: List<FloatingParticle>,
    drawData: ParticleDrawData,
    timeSeconds: Float,
    buttonWaterfall: Boolean,
    buttonSymbols: Array<ButtonSymbolSprite?>?,
) {
    val width = size.width
    val height = size.height
    for (index in particles.indices) {
        val particle = particles[index]
        val swayAngle = timeSeconds * particle.swaySpeed + particle.phase
        // 微调下落速度与侧向轨迹，各粒子仍连续向下移动。摆动角的正弦复用到倾斜，不再重复求值。
        val swaySine = if (buttonWaterfall) sin(swayAngle + 1f) else 0f
        val verticalDrift = if (buttonWaterfall) 0.018f * swaySine else 0f
        val horizontalDrift = if (buttonWaterfall) 0.025f * sin(swayAngle * 1.6f + particle.phase) else 0f
        var normalizedY = (particle.startY + timeSeconds * particle.verticalSpeed + verticalDrift) % 1f
        if (normalizedY < 0f) normalizedY += 1f
        val normalizedX = particle.startX + sin(swayAngle) * particle.swayAmplitude + horizontalDrift
        // 上下边缘淡入淡出，让粒子越过边界后自然出现
        val fade = when {
            normalizedY < 0.12f -> normalizedY / 0.12f
            normalizedY > 0.88f -> (1f - normalizedY) / 0.12f
            else -> 1f
        }.coerceIn(0f, 1f)
        val alpha = particle.alpha * fade
        if (alpha <= 0.002f) continue

        val center = Offset(normalizedX * width, normalizedY * height)
        val radius = drawData.radiusPx[index]
        if (buttonWaterfall) {
            // 与旧公式同序：18f * sin(swayAngle + 1f) + 9f * sin(phase)，后一项已预计算。
            val tilt = 18f * swaySine + particle.tiltPhase
            val sprite = buttonSymbols?.get(index)
            if (sprite != null) {
                // 圆与方的精灵就绪后各用一次位图绘制；三角与叉号始终逐笔描边。
                drawButtonSymbolSprite(
                    sprite = sprite,
                    tint = drawData.tints[index],
                    center = center,
                    alpha = alpha,
                    tilt = tilt,
                    rotated = (index % 4) != 1,
                )
            } else {
                drawButtonSymbol(
                    index = index,
                    color = particle.color,
                    center = center,
                    radius = radius,
                    alpha = alpha,
                    tilt = tilt,
                    stroke = drawData.strokes[index],
                )
            }
        } else {
            // 三层同心圆模拟柔和光斑，避免逐帧创建径向渐变 Brush
            drawCircle(particle.color, radius * 1.7f, center, alpha = alpha * 0.25f)
            drawCircle(particle.color, radius * 1.25f, center, alpha = alpha * 0.45f)
            drawCircle(particle.color, radius, center, alpha = alpha)
        }
    }
}

private fun DrawScope.drawButtonSymbol(
    index: Int,
    color: Color,
    center: Offset,
    radius: Float,
    alpha: Float,
    tilt: Float,
    stroke: Stroke,
) {
    val strokeWidth = stroke.width
    val opacity = alpha * 1.25f
    val symbol = buttonSymbolIndex(index)
    if (symbol == 1) {
        drawCircle(color, radius, center, alpha = opacity, style = stroke)
        return
    }
    rotate(tilt, pivot = center) {
        val topLeft = center - Offset(radius, radius)
        val bottomRight = center + Offset(radius, radius)
        when (symbol) {
            0 -> {
                val top = Offset(center.x, topLeft.y)
                val left = Offset(topLeft.x, bottomRight.y)
                drawLine(color, top, left, strokeWidth, StrokeCap.Round, alpha = opacity)
                drawLine(color, left, bottomRight, strokeWidth, StrokeCap.Round, alpha = opacity)
                drawLine(color, bottomRight, top, strokeWidth, StrokeCap.Round, alpha = opacity)
            }
            2 -> drawRect(color, topLeft, Size(radius * 2f, radius * 2f), alpha = opacity, style = stroke)
            3 -> {
                drawLine(color, topLeft, bottomRight, strokeWidth, StrokeCap.Round, alpha = opacity)
                drawLine(
                    color,
                    Offset(bottomRight.x, topLeft.y),
                    Offset(topLeft.x, bottomRight.y),
                    strokeWidth,
                    StrokeCap.Round,
                    alpha = opacity,
                )
            }
        }
    }
}

/**
 * 按键符号精灵：离屏渲染好的白色位图，逐帧按粒子颜色 tint、按倾斜角旋转绘制。
 * 位图是超采样尺寸，绘制时缩回原尺寸；内容四周带留白，旋转后尖角与圆头端帽不会被裁掉。
 */
private class ButtonSymbolSprite(
    val image: ImageBitmap,
    /** 位图边长（超采样后的像素）。 */
    val sizePx: Int,
)

/** 精灵缓存键：只由符号形状、半径与线宽决定（颜色在绘制时 tint），主题换色无需重建。 */
internal data class ButtonSymbolSpriteKey(
    val symbol: Int,
    val radiusPx: Float,
    val strokePx: Float,
)

internal fun buttonSymbolSpriteKey(index: Int, radiusPx: Float, strokePx: Float): ButtonSymbolSpriteKey? {
    val symbol = buttonSymbolIndex(index)
    // 三角接点与叉号交叉处的半透明描边逐笔叠加，合成一张不透明精灵会丢掉这层叠加。
    return if (symbol == 1 || symbol == 2) ButtonSymbolSpriteKey(symbol, radiusPx, strokePx) else null
}

/** 与旧绘制一致：每颗粒子按顺序循环使用三角 / 圆 / 方 / 叉四种符号。 */
internal fun buttonSymbolIndex(index: Int): Int = ((index % 4) + 4) % 4

/**
 * 精灵半边长（未超采样像素）：按符号真实外接范围留白。
 * 方框描边默认 miter 转角，尖角沿 45° 方向伸出 (r + 线宽/2) × √2。
 */
internal fun buttonSymbolSpriteHalfSizePx(radiusPx: Float, strokePx: Float, symbol: Int): Float {
    val halfStroke = strokePx / 2f
    val extent = if (symbol == 2) (radiusPx + halfStroke) * 1.41421356f else radiusPx + halfStroke
    return extent + ButtonSymbolPaddingPx
}

/** 位图边长：超采样后取偶数，绘制缩放回 0.5 时精灵中心正好落在粒子中心（无半像素偏移）。 */
internal fun buttonSymbolSpriteSizePx(radiusPx: Float, strokePx: Float, symbol: Int): Int {
    val raw = ceil(buttonSymbolSpriteHalfSizePx(radiusPx, strokePx, symbol) * 2f * ButtonSymbolSupersample).toInt()
    val even = raw + (raw and 1)
    return even.coerceAtLeast(2)
}

/**
 * 有界精灵缓存（按最近使用淘汰）。淘汰只丢引用、不 `recycle()`：构建在后台线程，上一帧的绘制
 * 可能仍持有被淘汰的位图，交给 GC 回收才不会在绘制中读到已回收位图。
 */
private object ButtonSymbolSpriteCache {
    private val entries = object : LinkedHashMap<ButtonSymbolSpriteKey, ButtonSymbolSprite>(
        ButtonSymbolCacheEntries,
        0.75f,
        true,
    ) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<ButtonSymbolSpriteKey, ButtonSymbolSprite>,
        ): Boolean = size > ButtonSymbolCacheEntries
    }

    @Synchronized
    fun get(key: ButtonSymbolSpriteKey): ButtonSymbolSprite? = entries[key]

    @Synchronized
    fun put(key: ButtonSymbolSpriteKey, sprite: ButtonSymbolSprite) {
        entries[key] = sprite
    }
}

/** 逐粒子取缓存或渲染精灵；只依赖半径 / 线宽，颜色在绘制时 tint。在后台线程执行，可被协程取消打断。 */
private fun CoroutineScope.buildButtonSymbolSprites(
    drawData: ParticleDrawData,
): Array<ButtonSymbolSprite?> = Array(drawData.radiusPx.size) { index ->
    ensureActive()
    val key = buttonSymbolSpriteKey(index, drawData.radiusPx[index], drawData.strokes[index].width)
        ?: return@Array null
    ButtonSymbolSpriteCache.get(key) ?: renderButtonSymbolSprite(key).also {
        ButtonSymbolSpriteCache.put(key, it)
    }
}

/** 按 [key] 在 2× 像素空间里渲染白色圆或方框，保持矢量描边的几何。 */
private fun renderButtonSymbolSprite(key: ButtonSymbolSpriteKey): ButtonSymbolSprite {
    val size = buttonSymbolSpriteSizePx(key.radiusPx, key.strokePx, key.symbol)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = Paint().apply {
        isAntiAlias = true
        style = Paint.Style.STROKE
        strokeWidth = key.strokePx * ButtonSymbolSupersample
        strokeCap = Paint.Cap.ROUND
        color = android.graphics.Color.WHITE
    }
    val center = size / 2f
    val radius = key.radiusPx * ButtonSymbolSupersample
    if (key.symbol == 1) {
        canvas.drawCircle(center, center, radius, paint)
    } else {
        canvas.drawRect(center - radius, center - radius, center + radius, center + radius, paint)
    }
    return ButtonSymbolSprite(bitmap.asImageBitmap(), size)
}

/** 每颗粒子一次位图绘制：平移到粒子中心、按原倾斜角旋转、缩回原尺寸；颜色用白色精灵 + tint。 */
private fun DrawScope.drawButtonSymbolSprite(
    sprite: ButtonSymbolSprite,
    tint: ColorFilter,
    center: Offset,
    alpha: Float,
    tilt: Float,
    rotated: Boolean,
) {
    val canvas = drawContext.canvas
    val half = sprite.sizePx / 2
    canvas.save()
    canvas.translate(center.x, center.y)
    if (rotated) canvas.rotate(tilt)
    canvas.scale(1f / ButtonSymbolSupersample, 1f / ButtonSymbolSupersample)
    drawImage(
        image = sprite.image,
        srcOffset = IntOffset.Zero,
        srcSize = IntSize(sprite.sizePx, sprite.sizePx),
        dstOffset = IntOffset(-half, -half),
        dstSize = IntSize(sprite.sizePx, sprite.sizePx),
        alpha = alpha * 1.25f,
        colorFilter = tint,
    )
    canvas.restore()
}

/** 色相偏移（略降饱和），用于生成同色系粒子。 */
private fun shiftHue(color: Color, degrees: Float): Color {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(color.toArgb(), hsv)
    hsv[0] = (hsv[0] + degrees + 360f) % 360f
    hsv[1] = (hsv[1] * 0.9f).coerceIn(0f, 1f)
    return Color(android.graphics.Color.HSVToColor(hsv))
}
