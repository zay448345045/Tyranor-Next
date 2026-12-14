package com.tyranor.next.ui.common.motion

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 揭开绘制归属（窗口 + 页面层）的匹配规则。
 *
 * 手动换肤必须画在**发起切换的那一层**里：同窗口二级页切完语言 / 深浅色 / 配色 / 背景后立刻返回时，
 * 旧画面、缩放与光环随离开的页面一起移动，基座只收回自己的景深。归属写错（例如只按 Activity 匹配）
 * 就会让根部的宿主把旧画面盖在整个栈上并整体缩放；这份断言守住「窗口层只管窗口、层与层互不匹配」。
 */
class ThemeRevealOwnerTest {
    @Test
    fun windowOwnerMatchesOnlyTheWindowLayer() {
        val activity = Any()
        val owner = ThemeRevealOwner(activity, layer = null)

        assertTrue(owner.matches(activity, layer = null))
        // 同窗口的基座 / 二级页有自己的归属，窗口层不能替它们绘制（否则会盖住整个栈）
        assertFalse(owner.matches(activity, layer = Any()))
        // 另一个窗口（独立 Activity）不共用揭开
        assertFalse(owner.matches(Any(), layer = null))
    }

    @Test
    fun layerOwnerMatchesOnlyItsOwnLayerInTheSameWindow() {
        val activity = Any()
        val page = Any()
        val owner = ThemeRevealOwner(activity, layer = page)

        assertTrue(owner.matches(activity, layer = page))
        // 同一窗口里的其它层（基座、其它二级页）不能画这一份旧画面
        assertFalse(owner.matches(activity, layer = Any()))
        // 有层的揭开不能被窗口层宿主接管
        assertFalse(owner.matches(activity, layer = null))
        // 层的身份只在创建它的窗口里有效
        assertFalse(owner.matches(Any(), layer = page))
    }

    @Test
    fun baseAndPageLayersNeverShareOwnership() {
        val activity = Any()
        val base = Any()
        val page = Any()

        assertFalse(ThemeRevealOwner(activity, base).matches(activity, page))
        assertFalse(ThemeRevealOwner(activity, page).matches(activity, base))
        // 两个各自稳定、互不相等的层对象之间也不会靠相等性串台
        assertFalse(ThemeRevealOwner(activity, Any()).matches(activity, Any()))
    }

    @Test
    fun layerOwnershipIsIdentityEvenWhenObjectsAreEqual() {
        val activity = Any()
        val token = EqualToken("app_settings")
        val equalButDifferent = EqualToken("app_settings")

        assertTrue(ThemeRevealOwner(activity, token).matches(activity, token))
        assertFalse(ThemeRevealOwner(activity, token).matches(activity, equalButDifferent))
    }

    /** 故意实现 equals 的层身份：匹配必须用对象身份（与 `Long` 装箱同理）。 */
    private class EqualToken(private val key: String) {
        override fun equals(other: Any?): Boolean = other is EqualToken && other.key == key
        override fun hashCode(): Int = key.hashCode()
    }
}
