package com.tyranor.next.core.patch

import com.tyranor.next.core.patch.GamePatchResourceGuard.Entry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「别的库条目是否占用了同一批游戏资源」的纯判定。
 *
 * 回归重点是两条曾被真实踩到的可用性缺陷：安卓应用条目、以及拿不到路径的条目
 * （已拔出的 SD 卡、失效的 SAF 授权）都不该被当成「游戏正在运行」。
 */
class GamePatchResourceGuardTest {

    @Test
    fun anEntryWithoutADirectoryNeverCountsAsBusy() {
        // 这正是「库里只要有一款手动添加的安卓游戏，补丁页就永久禁用」的成因
        assertFalse(GamePatchResourceGuard.busy("/sdcard/G", listOf(Entry(null, running = true))))
        // 已拔出的 SD 卡 / 失效授权同理
        assertFalse(GamePatchResourceGuard.busy("/sdcard/G", listOf(Entry(null, running = false))))
    }

    @Test
    fun overlappingEntryOnlyCountsWhileItIsRunning() {
        val overlap = listOf(Entry("/sdcard/G/GAMEDATA", running = true))
        assertTrue(GamePatchResourceGuard.busy("/sdcard/G", overlap))
        assertFalse(GamePatchResourceGuard.busy("/sdcard/G", listOf(Entry("/sdcard/G/GAMEDATA", running = false))))
    }

    @Test
    fun disjointEntriesDoNotBlock() {
        assertFalse(GamePatchResourceGuard.busy("/sdcard/G", listOf(Entry("/sdcard/Other", running = true))))
        // 同前缀但不同目录
        assertFalse(GamePatchResourceGuard.busy("/sdcard/G", listOf(Entry("/sdcard/G2", running = true))))
    }

    @Test
    fun anUnresolvableOwnDirectoryDoesNotClaimTheGameIsRunning() {
        // 自己拿不到目录时应让调用方报 GAME_DIR_UNAVAILABLE，而不是误报 GAME_RUNNING
        assertFalse(GamePatchResourceGuard.busy(null, listOf(Entry("/sdcard/G", running = true))))
    }
}
