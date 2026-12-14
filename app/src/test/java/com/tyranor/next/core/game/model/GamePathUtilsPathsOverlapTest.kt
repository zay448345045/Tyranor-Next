package com.tyranor.next.core.game.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 游戏资源目录重叠判定：`G` 与 `G/GAMEDATA` 会各自成为 System35 条目，但宿主从 `G` 启动时
 * 实际读写的是 `G/GAMEDATA`，两者必须算重叠，否则补丁会在游戏读同一批资源时改写它。
 */
class GamePathUtilsPathsOverlapTest {

    @Test
    fun treatsAncestorsAndCaseVariantsAsTheSameResource() {
        assertTrue(GamePathUtils.pathsOverlap("/sdcard/G", "/sdcard/G/GAMEDATA"))
        assertTrue(GamePathUtils.pathsOverlap("/sdcard/G/GAMEDATA", "/sdcard/G"))
        assertTrue(GamePathUtils.pathsOverlap("/sdcard/G", "/sdcard/G/"))
        // 共享存储大小写不敏感，补丁落点也按同一口径折叠
        assertTrue(GamePathUtils.pathsOverlap("/sdcard/G", "/sdcard/g"))
        // 同前缀但不同目录不算重叠
        assertFalse(GamePathUtils.pathsOverlap("/sdcard/G", "/sdcard/G2"))
        assertFalse(GamePathUtils.pathsOverlap("/sdcard/A", "/sdcard/B"))
    }

    @Test
    fun foldsDotAndDotDotSegmentsLexically() {
        // 不做词法归一就会给出 fail-open 的 false：同一处目录被判成不重叠，补丁会在运行中改写资源
        assertTrue(GamePathUtils.pathsOverlap("/sdcard/G/../G", "/sdcard/G"))
        assertTrue(GamePathUtils.pathsOverlap("/sdcard/G/./sub", "/sdcard/G/sub"))
        assertTrue(GamePathUtils.pathsOverlap("/sdcard/G/../G2", "/sdcard/G2"))
        assertFalse(GamePathUtils.pathsOverlap("/sdcard/G/../G2", "/sdcard/G"))
        // 两种分隔符等价（记录里的路径可能带 `\`）
        assertTrue(GamePathUtils.pathsOverlap("D:\\Games\\A", "D:/Games/A/sub"))
    }

    @Test
    fun aFilesystemRootIsAnAncestorOfEverything() {
        // 根归一后为空串：必须仍按「根是任何路径的祖先」处理，否则挂在根上的资源会被漏拦
        assertTrue(GamePathUtils.pathsOverlap("/", "/sdcard/G"))
        assertTrue(GamePathUtils.pathsOverlap("/sdcard/G", "/"))
    }
}
