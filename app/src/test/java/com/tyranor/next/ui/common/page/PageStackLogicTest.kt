package com.tyranor.next.ui.common.page

import androidx.lifecycle.Lifecycle
import com.tyranor.next.ui.common.motion.PageSlideKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 同窗口二级页栈的状态机：断言每一层在「推入 / 推入结束 / 返回开始 / 返回结束 / 连点 / 恢复」时得到的
 * 生命周期目标与绘制判定。宿主把这些状态一对一地推进到各自的 `LifecycleRegistry`，所以这份断言就是
 * 「下层被盖住时等价于 Activity onPause→onStop、返回时等价于 onStart→onResume」的回归基线。
 */
class PageStackLogicTest {
    @Test
    fun pushPausesTheUnderLayerThenStopsItAfterTheSlide() {
        val stack = PageStackLogic()
        val entry = stack.push(AppPage.About)
        assertTrue(entry != null)
        // 推入：新层 RESUMED 且绘制；下层（基座不在 entries 里）由 currentSlide 表示正在让位
        assertEquals(listOf(PageLayerState.RESUMED), stack.snapshot().map { it.state })
        assertEquals(listOf(true), stack.snapshot().map { it.drawing })
        assertEquals(PageSlideKind.Push, stack.currentSlide()?.kind)
        assertNull(stack.currentSlide()?.underId)
        assertEquals(entry?.id, stack.currentSlide()?.movingId)

        // 侧推结束：新层停稳（基座此时降为 CREATED、停止绘制）
        stack.pushSettled()
        assertNull(stack.currentSlide())
        assertEquals(listOf(PageLayerState.RESUMED), stack.snapshot().map { it.state })
        assertEquals(listOf(true), stack.snapshot().map { it.drawing })
    }

    @Test
    fun nestedPushKeepsOnlyTheTwoLayersOfTheCurrentSlideDrawing() {
        val stack = PageStackLogic()
        val first = stack.push(AppPage.About)!!
        stack.pushSettled()
        val second = stack.push(AppPage.About)!!
        // 推入第二层时：第一层降到 STARTED（等价 onPause），两层都还参与绘制（侧推中）
        assertEquals(listOf(PageLayerState.STARTED, PageLayerState.RESUMED), stack.snapshot().map { it.state })
        assertEquals(listOf(true, true), stack.snapshot().map { it.drawing })
        assertEquals(first.id, stack.currentSlide()?.underId)
        assertEquals(second.id, stack.currentSlide()?.movingId)

        // 侧推结束：第一层降为 CREATED 并停止绘制
        stack.pushSettled()
        assertEquals(listOf(PageLayerState.CREATED, PageLayerState.RESUMED), stack.snapshot().map { it.state })
        assertEquals(listOf(false, true), stack.snapshot().map { it.drawing })
    }

    @Test
    fun popRestoresTheUnderLayerBeforeRemovingTheTopLayer() {
        val stack = PageStackLogic()
        val first = stack.push(AppPage.About)!!
        stack.pushSettled()
        val second = stack.push(AppPage.About)!!
        stack.pushSettled()

        val slide = stack.beginPop()!!
        assertEquals(PageSlideKind.Pop, slide.kind)
        assertEquals(second.id, slide.movingId)
        assertEquals(first.id, slide.underId)
        // 返回一开始：本层降到 STARTED（其 onPause），下层恢复 RESUMED（其 onResume），两层继续绘制
        assertEquals(listOf(PageLayerState.RESUMED, PageLayerState.STARTED), stack.snapshot().map { it.state })
        assertEquals(listOf(true, true), stack.snapshot().map { it.drawing })

        // 返回结束：只移除退出的那一层，下层就是新的栈顶
        assertEquals(second.id, stack.popSettled())
        assertNull(stack.currentSlide())
        assertEquals(listOf(first.id), stack.snapshot().map { it.id })
        assertEquals(listOf(PageLayerState.RESUMED), stack.snapshot().map { it.state })
        assertEquals(listOf(true), stack.snapshot().map { it.drawing })

        // 第二层的返回（基座恢复）——退出基座时 underId 为 null
        val lastSlide = stack.beginPop()!!
        assertEquals(first.id, lastSlide.movingId)
        assertNull(lastSlide.underId)
        assertEquals(first.id, stack.popSettled())
        assertTrue(stack.isEmpty())
        assertEquals(null, stack.topId())
    }

    @Test
    fun repeatedPushDuringTheSlideStartsOnlyOnePage() {
        val stack = PageStackLogic()
        val first = stack.push(AppPage.About)!!
        // 连点：侧推结束前再推入不新增层（与 Activity 路径「只开一个」一致）
        assertNull(stack.push(AppPage.About))
        assertEquals(1, stack.snapshot().size)
        assertEquals(first.id, stack.topId())

        // 侧推结束后可以正常推入下一层
        stack.pushSettled()
        val second = stack.push(AppPage.About)
        assertTrue(second != null)
        assertEquals(2, stack.snapshot().size)
    }

    @Test
    fun backDuringTheSlideIsIgnoredUntilItSettles() {
        val stack = PageStackLogic()
        stack.push(AppPage.About)!!
        // 侧推中直接发起返回会拿到 null（宿主先 settlePushNow 再 beginPop）
        assertNull(stack.beginPop())
        stack.settlePushNow()
        assertNull(stack.currentSlide())
        assertTrue(stack.beginPop() != null)
    }

    @Test
    fun settlingAnIdleStackIsHarmless() {
        val stack = PageStackLogic()
        stack.pushSettled()
        assertNull(stack.popSettled())
        stack.settlePushNow()
        assertTrue(stack.isEmpty())
    }

    @Test
    fun restoreBringsTheStackBackWithoutAnimation() {
        val stack = PageStackLogic()
        stack.restore(listOf(1L to AppPage.About, 7L to AppPage.About))
        // 恢复：栈顶 RESUMED 且绘制，其余 CREATED 且不绘制（与「系统重建下层 Activity」一致），没有侧推
        assertNull(stack.currentSlide())
        assertEquals(listOf(1L, 7L), stack.snapshot().map { it.id })
        assertEquals(listOf(PageLayerState.CREATED, PageLayerState.RESUMED), stack.snapshot().map { it.state })
        assertEquals(listOf(false, true), stack.snapshot().map { it.drawing })
        // 恢复之后的新层 id 必须大于已有 id，避免与保存状态撞车
        assertEquals(8L, stack.push(AppPage.About)?.id)
    }

    @Test
    fun restoreSkipsDuplicateAndInvalidLayerIds() {
        val stack = PageStackLogic()
        stack.restore(listOf(4L, 4L, 0L, -1L, Long.MAX_VALUE).map { it to AppPage.About })

        assertEquals(listOf(4L), stack.snapshot().map { it.id })
        assertEquals(5L, stack.push(AppPage.About)?.id)
    }

    @Test
    fun restoreDoesNotClobberALiveStack() {
        val stack = PageStackLogic()
        stack.push(AppPage.About)!!
        stack.restore(listOf(9L to AppPage.About))
        assertEquals(1, stack.snapshot().size)
        assertFalse(stack.snapshot().first().id == 9L)
    }

    @Test
    fun savedStackDropsTheLayerWhosePopAlreadyStarted() {
        val stack = PageStackLogic()
        val first = stack.push(AppPage.About)!!
        stack.pushSettled()
        val second = stack.push(AppPage.About)!!
        stack.pushSettled()
        assertEquals(listOf(first.id, second.id), stack.savedStack().map { it.id })
        stack.beginPop()
        // 返回一开始这一层就视为出栈：此刻进程被回收不应再恢复它（否则「关于」会自己冒出来）
        assertEquals(listOf(first.id), stack.savedStack().map { it.id })
        stack.popSettled()
        assertEquals(listOf(first.id), stack.savedStack().map { it.id })
        // 推入途中仍然可保存（返回尚未开始）
        stack.push(AppPage.About)!!
        assertEquals(2, stack.savedStack().size)
    }

    @Test
    fun layerLifecycleNeverExceedsTheParentActivityState() {
        // 父 Activity 退到后台：栈里 RESUMED 的页也只能到 STARTED / CREATED（与另一个窗口盖住时一致）
        assertEquals(Lifecycle.State.STARTED, minLifecycleState(Lifecycle.State.STARTED, Lifecycle.State.RESUMED))
        assertEquals(Lifecycle.State.CREATED, minLifecycleState(Lifecycle.State.CREATED, Lifecycle.State.STARTED))
        // 父 Activity 在前台：栈自己的目标生效
        assertEquals(Lifecycle.State.RESUMED, minLifecycleState(Lifecycle.State.RESUMED, Lifecycle.State.RESUMED))
        assertEquals(Lifecycle.State.STARTED, minLifecycleState(Lifecycle.State.RESUMED, Lifecycle.State.STARTED))
        assertEquals(Lifecycle.State.CREATED, minLifecycleState(Lifecycle.State.RESUMED, Lifecycle.State.CREATED))
        // INITIALIZED 不能作为 LifecycleRegistry 的目标
        assertEquals(Lifecycle.State.CREATED, minLifecycleState(Lifecycle.State.INITIALIZED, Lifecycle.State.RESUMED))
    }

    @Test
    fun restoredLayersStartInPlaceAndNewPushesStartFromTheFold() {
        assertEquals(1f, pageEnterInitial(restored = true, transitionScale = 1f), 0f)
        assertEquals(1f, pageEnterInitial(restored = false, transitionScale = 0f), 0f)
        assertEquals(0f, pageEnterInitial(restored = false, transitionScale = 1f), 0f)
    }

    @Test
    fun savedStackRoundTripsThroughOneString() {
        val saved = SavedPageStack(listOf(3L, 11L), listOf("about", "about"))
        assertEquals(saved, SavedPageStack.decode(saved.encode()))
        // 空栈 / 非法内容不应让恢复崩掉（旧版本写过、手改过、空字符串）
        assertEquals(SavedPageStack.Empty, SavedPageStack.decode(null))
        assertEquals(SavedPageStack.Empty, SavedPageStack.decode(""))
        assertEquals(SavedPageStack.Empty, SavedPageStack.decode("x:about|5"))
        assertEquals(SavedPageStack(listOf(5L), listOf("about")), SavedPageStack.decode("x:about|5:about"))
    }

    @Test
    fun appSettingsPageSurvivesSaveAndRestoreUnderItsStableKey() {
        // 白名单决定「应用设置」走同窗口还是独立窗口；稳定键反向映射决定进程重建后这一层是否还在。
        // 两者都是静默失败（回退成 Activity 路径 / 恢复时跳过这一层），必须由 JVM 回归守住。
        assertTrue(AppPage.AppSettings in SameWindowPages)
        for (page in SameWindowPages) {
            assertEquals(page, appPageFromKey(page.stableKey()))
        }

        val stack = PageStackLogic()
        val entry = stack.push(AppPage.AppSettings)!!
        stack.pushSettled()
        val saved = stack.savedStack().single()
        assertEquals(entry.id, saved.id)
        assertEquals("app_settings", saved.page.stableKey())

        val encoded = SavedPageStack(listOf(saved.id), listOf(saved.page.stableKey())).encode()
        val decoded = SavedPageStack.decode(encoded)
        val restored = PageStackLogic()
        restored.restore(decoded.ids.zip(decoded.keys).map { (id, key) -> id to requireNotNull(appPageFromKey(key)) })
        assertEquals(listOf(entry.id), restored.snapshot().map { it.id })
        assertEquals(listOf(AppPage.AppSettings), restored.snapshot().map { it.page })
        assertEquals(listOf(PageLayerState.RESUMED), restored.snapshot().map { it.state })
    }
}
