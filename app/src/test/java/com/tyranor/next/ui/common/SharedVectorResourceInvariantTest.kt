package com.tyranor.next.ui.common

import java.io.File
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `sharedPainterResource` 的成立前提：资源矢量必须自包含、与主题无关。
 *
 * 共享光栅只按「资源 id + 显示密度 + 夜间模式位」认图，因此下面的属性一旦出现在矢量 XML 里，跨页面复用就会画错：
 * - `android:tint`：`VectorPainter` 会改用 Alpha8 遮罩 + tint 合成，跨位图接力多一次 8 bit 量化；
 * - `?attr/...` 一类的主题属性颜色：同一 resId 在不同主题下本该画出不同内容；
 * - `android:autoMirrored` 本身可用（RTL 下 `sharedPainterResource` 会退回直绘），故不在禁止之列。
 *
 * 仓库里目前有 19 个矢量 XML，全部是纯 `#AARRGGBB` 填充/描边；新增图标若违反这条约定，本用例会失败。
 */
class SharedVectorResourceInvariantTest {

    @Test
    fun vectorDrawablesCarryNoIntrinsicTintOrThemeColor() {
        val drawableDir = listOf(
            File("src/main/res/drawable"),
            File("app/src/main/res/drawable"),
        ).firstOrNull { it.isDirectory }
        assertNotNull("找不到 res/drawable：单元测试的工作目录应是 app 模块目录", drawableDir)
        drawableDir!!

        // 所有 drawable* 目录（含 drawable-nodpi 等）里的矢量都按同一约定检查：任何一个被 sharedPainterResource 引用都会进共享缓存。
        val vectors = drawableDir.parentFile.listFiles().orEmpty()
            .filter { it.isDirectory && (it.name == "drawable" || it.name.startsWith("drawable-")) }
            .flatMap { dir -> dir.listFiles().orEmpty().toList() }
            .filter { it.isFile && it.name.endsWith(".xml") }
            .filter { it.readText().contains("<vector") }
        assertTrue("res/drawable 下应至少存在一个矢量 XML", vectors.isNotEmpty())

        val offending = vectors.filter { file ->
            val text = file.readText()
            text.contains("android:tint") ||
                text.contains("android:tintMode") ||
                THEME_ATTRIBUTE.containsMatchIn(text)
        }.map { "${it.parentFile.name}/${it.name}" }

        assertTrue(
            "sharedPainterResource 只适用于自包含的静态矢量，以下文件带 intrinsic tint 或主题属性颜色，请改用 painterResource: $offending",
            offending.isEmpty(),
        )

        // 应用自己的颜色资源可能有 values-night / 其它配置变体，同一 resId 在不同配置下颜色不同；
        // 框架常量（@android:color/...）不随应用配置变化，允许。
        val appColorRefs = vectors.filter { APP_COLOR_REFERENCE.containsMatchIn(it.readText()) }.map { it.name }
        assertTrue(
            "共享光栅按资源 id 认图，矢量里不要引用应用自己的 @color 资源（改成字面量颜色或改用 painterResource）: $appColorRefs",
            appColorRefs.isEmpty(),
        )

        // 同名矢量出现在其它配置限定目录（如 drawable-night、drawable-ldrtl）时，同一 resId 会随配置换图。
        // 共享光栅的身份键虽然包含夜间位，但不区分方向、语言、尺寸等其它限定符，为简单起见除 nodpi 外一律不允许。
        val resDir = drawableDir.parentFile
        val vectorNames = vectors.filter { it.parentFile.name == "drawable" }.map { it.name }.toSet()
        val variants = resDir.listFiles().orEmpty()
            .filter { it.isDirectory && it.name.startsWith("drawable-") && it.name != "drawable-nodpi" }
            .flatMap { dir -> dir.listFiles().orEmpty().filter { it.name in vectorNames }.map { "${dir.name}/${it.name}" } }
        assertTrue(
            "以下共享矢量存在配置变体，共享光栅会跨配置串图，请改用 painterResource: $variants",
            variants.isEmpty(),
        )
    }

    private companion object {
        /** `fillColor` / `strokeColor` / `color` 取值为 `?attr/...` 一类主题属性。 */
        val THEME_ATTRIBUTE = Regex("(fillColor|strokeColor|color)=\"\\?")

        /** 应用自己的颜色资源引用（不含 `@android:color/...`）。 */
        val APP_COLOR_REFERENCE = Regex("=\"@color/")
    }
}
