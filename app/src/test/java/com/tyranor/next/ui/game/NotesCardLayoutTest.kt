package com.tyranor.next.ui.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 稿纸排字与几个纯函数小件。 */
class NotesCardLayoutTest {

    @Test
    fun paragraphsStartOnANewRowWithOneBlankCell() {
        val grid = manuscriptGrid("春天\n夏天", columns = 20, signOff = null)
        assertEquals(listOf(0 to 1, 0 to 2, 1 to 1, 1 to 2), grid.cells.map { it.row to it.col })
        assertEquals(2, grid.rows)
        // 段落本来就以全角空格开头的不再多空一格（空格本身占一格，字落在第 2 格）
        assertEquals(1, manuscriptGrid("　春", 20, null).cells.single().col)
    }

    @Test
    fun halfWidthCharactersShareACell() {
        val grid = manuscriptGrid("ABC", columns = 20, signOff = null)
        assertEquals(listOf("AB", "C"), grid.cells.map { it.text })
        assertTrue(grid.cells.all { it.half })
    }

    @Test
    fun punctuationNeverStartsARow() {
        // 段首空一格后正好写满 4 格，接着的句号不另起一行，挂在第一行行尾
        val grid = manuscriptGrid("一二三四。五", columns = 5, signOff = null)
        val stop = grid.cells.first { it.text == "。" }
        assertEquals(0, stop.row)
        assertEquals(5, stop.col)
        assertTrue(stop.hanging)
        assertEquals(1 to 0, grid.cells.last().let { it.row to it.col })
    }

    @Test
    fun blankLinesKeepAnEmptyRow() {
        val grid = manuscriptGrid("一\n\n二", columns = 20, signOff = null)
        assertEquals(listOf(0, 2), grid.cells.map { it.row })
        assertEquals(3, grid.rows)
    }

    @Test
    fun signOffSitsRightAlignedAfterABlankRow() {
        val grid = manuscriptGrid("一", columns = 10, signOff = "阿七")
        val sign = grid.cells.filter { it.signOff }
        assertEquals(listOf("—", "—", "阿", "七"), sign.map { it.text })
        assertTrue(sign.all { it.row == 2 })
        assertEquals(8, sign.last().col)
        assertEquals(3, grid.rows)
    }

    @Test
    fun graphemesKeepSurrogatePairsTogether() {
        assertEquals(listOf("a", "😀", "字"), graphemes("a😀字"))
    }

    @Test
    fun withAlphaScalesTheExistingAlpha() {
        assertEquals(0x80FF0000.toInt(), withAlpha(0xFFFF0000.toInt(), 128f / 255f))
        assertEquals(0x00123456, withAlpha(0xFF123456.toInt(), 0f))
    }

    @Test
    fun verticalTextFillsColumnsTopToBottomWithAnIndent() {
        val (cells, columns) = verticalCells("春夏秋冬", rows = 3, signOff = null, date = null)
        assertEquals(listOf(0 to 1, 0 to 2, 1 to 0, 1 to 1), cells.map { it.column to it.row })
        assertEquals(2, columns)
    }

    @Test
    fun verticalPunctuationUsesVerticalForms() {
        assertEquals("︒", verticalForm("。"))
        assertEquals("﹁", verticalForm("「"))
        assertEquals("字", verticalForm("字"))
    }

    @Test
    fun shortLatinRunsSitSideBySideAndLongOnesTurnSideways() {
        val (cells, _) = verticalCells("第15话GAME", rows = 20, signOff = null, date = null)
        val paired = cells.filter { it.mode == VerticalMode.Paired }.map { it.text }
        assertEquals(listOf("15"), paired)
        assertEquals("GAME".map { it.toString() }, cells.filter { it.mode == VerticalMode.Sideways }.map { it.text })
    }

    @Test
    fun punctuationNeverStartsAColumn() {
        val (cells, _) = verticalCells("一二。三", rows = 3, signOff = null, date = null)
        val stop = cells.first { it.text == "︒" }
        assertEquals(VerticalMode.Hanging, stop.mode)
        assertEquals(0, stop.column)
        assertEquals(3, stop.row)
    }

    @Test
    fun hangingPunctuationDoesNotReserveAnEmptyContinuationPage() {
        val grid = manuscriptGrid("一".repeat(399) + "。", columns = 20, signOff = null)
        assertEquals(20, grid.rows)
        assertTrue(grid.cells.last().hanging)

        val (cells, columns) = verticalCells("一".repeat(199) + "。", rows = 25, signOff = null, date = null)
        assertEquals(8, columns)
        assertEquals(VerticalMode.Hanging, cells.last().mode)
    }

    @Test
    fun longVerticalSignatureContinuesIntoTheNextColumn() {
        val signature = "甲".repeat(20) + "乙丙丁𠮷"
        val (cells, columns) = verticalCells("一", rows = 22, signOff = signature, date = "2026.11.28")
        val sign = cells.filter { it.column in 2..3 }
        assertEquals("︱︱" + signature, sign.joinToString("") { it.text })
        assertEquals(3 to 21, sign.last().let { it.column to it.row })
        assertEquals(5, columns)
    }

    @Test
    fun signOffAndDateSitAtTheBottomOfTheirOwnColumns() {
        // 末尾的空行不占列
        val (cells, columns) = verticalCells("一\n\n", rows = 10, signOff = "阿七", date = "2026.11.28")
        val sign = cells.filter { it.column == 2 }
        assertEquals(listOf("︱", "︱", "阿", "七"), sign.map { it.text })
        assertEquals(9, sign.last().row)
        val date = cells.filter { it.column == 3 }
        assertEquals(listOf("20", "26"), date.filter { it.mode == VerticalMode.Paired }.take(2).map { it.text })
        assertEquals(9, date.last().row)
        assertEquals(4, columns)
    }
}
