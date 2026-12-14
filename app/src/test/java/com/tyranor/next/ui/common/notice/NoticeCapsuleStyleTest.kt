package com.tyranor.next.ui.common.notice

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.tyranor.next.core.settings.AppearanceStyle
import com.tyranor.next.theme.DangerFill
import com.tyranor.next.theme.GlassBorder
import com.tyranor.next.theme.GlassEdgeStrokeAlpha
import com.tyranor.next.theme.GlassOpticalBlack
import com.tyranor.next.theme.GlassOpticalWhite
import com.tyranor.next.theme.GlassSurface
import com.tyranor.next.theme.GlassText
import com.tyranor.next.theme.MilkSurface
import com.tyranor.next.theme.MilkText
import com.tyranor.next.theme.NoticeDarkCapsuleFailure
import com.tyranor.next.theme.NoticeDarkCapsuleGlow
import com.tyranor.next.theme.NoticeGlassCapsuleGlow
import com.tyranor.next.theme.NoticeLightCapsuleFailure
import com.tyranor.next.theme.NoticeLightCapsuleGlow
import com.tyranor.next.theme.NoticeMilkCapsuleGlow
import com.tyranor.next.theme.noticeCapsuleStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticeCapsuleStyleTest {
    @Test
    fun defaultLightAndDarkFollowCardMaterialAndHandleShadowFallback() {
        val lightWithShadow = noticeCapsuleStyle(AppearanceStyle.DEFAULT, isDark = false, supportsBlurShadow = true)
        assertEquals(Color(0xFFFFFFFF), lightWithShadow.container)
        assertEquals(Color(0xFF1F2329), lightWithShadow.content)
        assertEquals(NoticeLightCapsuleFailure, lightWithShadow.failure)
        assertEquals(NoticeLightCapsuleGlow, lightWithShadow.glow)
        assertEquals(GlassOpticalBlack, lightWithShadow.shadow)
        assertNull(lightWithShadow.border)

        val lightWithoutShadow = noticeCapsuleStyle(AppearanceStyle.DEFAULT, isDark = false, supportsBlurShadow = false)
        assertEquals(lightWithShadow.container, lightWithoutShadow.container)
        assertEquals(lightWithShadow.content, lightWithoutShadow.content)
        assertEquals(lightWithShadow.failure, lightWithoutShadow.failure)
        assertEquals(lightWithShadow.glow, lightWithoutShadow.glow)
        assertNull(lightWithoutShadow.shadow)
        assertEquals(GlassOpticalBlack.copy(alpha = GlassEdgeStrokeAlpha), lightWithoutShadow.border)

        val darkWithShadow = noticeCapsuleStyle(AppearanceStyle.DEFAULT, isDark = true, supportsBlurShadow = true)
        assertEquals(Color(0xFF222529), darkWithShadow.container)
        assertEquals(Color(0xFFE3E4E6), darkWithShadow.content)
        assertEquals(NoticeDarkCapsuleFailure, darkWithShadow.failure)
        assertEquals(NoticeDarkCapsuleGlow, darkWithShadow.glow)
        assertEquals(GlassOpticalBlack, darkWithShadow.shadow)
        assertNull(darkWithShadow.border)

        val darkWithoutShadow = noticeCapsuleStyle(AppearanceStyle.DEFAULT, isDark = true, supportsBlurShadow = false)
        assertEquals(darkWithShadow.container, darkWithoutShadow.container)
        assertEquals(darkWithShadow.content, darkWithoutShadow.content)
        assertEquals(darkWithShadow.failure, darkWithoutShadow.failure)
        assertEquals(darkWithShadow.glow, darkWithoutShadow.glow)
        assertNull(darkWithoutShadow.shadow)
        assertEquals(GlassOpticalWhite.copy(alpha = GlassEdgeStrokeAlpha), darkWithoutShadow.border)
    }

    @Test
    fun retroGlassUsesGlassSurfaceWithHairlineBorderRegardlessOfIsDark() {
        for (isDark in listOf(false, true)) {
            val withShadow = noticeCapsuleStyle(AppearanceStyle.RETRO_GLASS, isDark = isDark, supportsBlurShadow = true)
            assertEquals(GlassSurface, withShadow.container)
            assertEquals(GlassText, withShadow.content)
            assertEquals(NoticeDarkCapsuleFailure, withShadow.failure)
            assertEquals(NoticeGlassCapsuleGlow, withShadow.glow)
            assertEquals(GlassOpticalBlack, withShadow.shadow)
            assertEquals(GlassBorder, withShadow.border)

            val withoutShadow = noticeCapsuleStyle(AppearanceStyle.RETRO_GLASS, isDark = isDark, supportsBlurShadow = false)
            assertEquals(GlassSurface, withoutShadow.container)
            assertEquals(GlassText, withoutShadow.content)
            assertEquals(NoticeDarkCapsuleFailure, withoutShadow.failure)
            assertEquals(NoticeGlassCapsuleGlow, withoutShadow.glow)
            assertNull(withoutShadow.shadow)
            assertEquals(GlassBorder, withoutShadow.border)
        }
    }

    @Test
    fun milkGlassUsesWhiteVeilWithoutShadowOrBorderRegardlessOfIsDark() {
        for (isDark in listOf(false, true)) {
            for (supportsBlurShadow in listOf(false, true)) {
                val style = noticeCapsuleStyle(
                    style = AppearanceStyle.MILK_GLASS,
                    isDark = isDark,
                    supportsBlurShadow = supportsBlurShadow,
                )
                assertEquals(MilkSurface, style.container)
                assertEquals(MilkText, style.content)
                assertEquals(DangerFill, style.failure)
                assertEquals(NoticeMilkCapsuleGlow, style.glow)
                assertNull(style.shadow)
                assertNull(style.border)
            }
        }
    }

    @Test
    fun allThemeCapsuleStylesMaintainReadableContrastRestingAndPressedOnExtremeBackdrops() {
        val cases = AppearanceStyle.entries.flatMap { appearance ->
            if (appearance.hasFixedContentPalette) {
                listOf("${appearance.name}" to noticeCapsuleStyle(appearance, isDark = appearance.isGlass))
            } else {
                listOf(
                    "${appearance.name}_LIGHT" to noticeCapsuleStyle(appearance, isDark = false),
                    "${appearance.name}_DARK" to noticeCapsuleStyle(appearance, isDark = true),
                )
            }
        }
        val backdrops = listOf("BLACK" to Color.Black, "WHITE" to Color.White)

        cases.forEach { (name, style) ->
            backdrops.forEach { (backdropName, backdrop) ->
                val restingBg = style.container.compositeOver(backdrop)
                val pressedBg = style.glow.compositeOver(restingBg)
                listOf("RESTING" to restingBg, "PRESSED" to pressedBg).forEach { (stateName, effectiveBg) ->
                    val textContrast = wcagContrast(style.content, effectiveBg)
                    assertTrue(
                        "$name ($stateName) on $backdropName text contrast too low: $textContrast",
                        textContrast >= 4.5f,
                    )
                    val limitContrast = wcagContrast(style.content.copy(alpha = NOTICE_LIMIT_ICON_ALPHA), effectiveBg)
                    assertTrue(
                        "$name ($stateName) on $backdropName limit icon contrast too low: $limitContrast",
                        limitContrast >= 3.0f,
                    )
                    val failureContrast = wcagContrast(style.failure, effectiveBg)
                    assertTrue(
                        "$name ($stateName) on $backdropName failure icon contrast too low: $failureContrast",
                        failureContrast >= 3.0f,
                    )
                }
            }
        }
    }

    @Test
    fun allStylesProvideSeparationOrShadowFallbackWhenBlurShadowDisabled() {
        AppearanceStyle.entries.forEach { appearance ->
            for (isDark in listOf(false, true)) {
                val style = noticeCapsuleStyle(appearance, isDark = isDark, supportsBlurShadow = false)
                assertNull(style.shadow)
                if (!appearance.isMilkGlass) {
                    assertNotNull("Non-milk style $appearance (isDark=$isDark) needs border when shadow disabled", style.border)
                }
            }
        }
    }

    private fun wcagContrast(fg: Color, bg: Color): Float {
        val l1 = fg.compositeOver(bg).luminance()
        val l2 = bg.luminance()
        return (maxOf(l1, l2) + 0.05f) / (minOf(l1, l2) + 0.05f)
    }
}
