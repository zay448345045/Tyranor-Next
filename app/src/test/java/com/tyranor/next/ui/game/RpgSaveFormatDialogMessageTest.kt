package com.tyranor.next.ui.game

import com.tyranor.next.core.game.launch.EngineLauncher
import com.tyranor.next.core.game.save.RpgSaveFormat
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 转化结果文案分支：失败、部分失败、全部跳过（无需转化）、忙碌、整体异常必须区分，
 * 不能把「没有需要转化的东西」显示成失败。
 */
class RpgSaveFormatDialogMessageTest {

    private fun done(converted: Int, skipped: Int, failed: Int, duplicates: Int = 0) =
        EngineLauncher.RpgSaveOpResult.Done(
            RpgSaveFormat.ConvertResult(converted, skipped, failed, 0, duplicates),
        )

    private fun message(op: EngineLauncher.RpgSaveOpResult<RpgSaveFormat.ConvertResult>?): String =
        rpgConvertResultMessage(
            op,
            convertedFormat = "%d converted",
            withFailuresFormat = "%d converted / %d failed",
            failedMessage = "failed",
            busyMessage = "busy",
            skippedFormat = "%d skipped",
            nothingToConvertMessage = "nothing",
        )

    @Test
    fun reportsConvertedSlots() {
        assertEquals("2 converted", message(done(converted = 2, skipped = 0, failed = 0)))
    }

    @Test
    fun reportsFailuresAlongsideConverted() {
        assertEquals("2 converted / 1 failed", message(done(converted = 2, skipped = 0, failed = 1)))
    }

    @Test
    fun allSkippedIsReportedAsSkippedNotFailure() {
        // 目标已存在时源文件已移入 original/：必须说明跳过，而不是「没有需要转化的存档」
        assertEquals("3 skipped", message(done(converted = 0, skipped = 3, failed = 0, duplicates = 4)))
    }

    @Test
    fun emptyResultIsNotReportedAsFailure() {
        // 检测后源文件消失（TOCTOU）等空结果：同样不是转化失败
        assertEquals("nothing", message(done(converted = 0, skipped = 0, failed = 0)))
    }

    @Test
    fun failuresWithoutConvertedAreReportedAsFailure() {
        assertEquals("failed", message(done(converted = 0, skipped = 0, failed = 1)))
    }

    @Test
    fun unavailableDirectoryAndThrownErrorAreFailures() {
        assertEquals("failed", message(EngineLauncher.RpgSaveOpResult.SaveDirUnavailable))
        assertEquals("failed", message(null))
    }

    @Test
    fun busyIsReportedSeparately() {
        assertEquals("busy", message(EngineLauncher.RpgSaveOpResult.Busy))
    }
}
