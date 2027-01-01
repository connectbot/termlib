/*
 * ConnectBot Terminal
 * Copyright 2026 Kenny Root
 * SPDX-License-Identifier: Apache-2.0
 */
package org.connectbot.terminal

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalCursorContextTest {
    @Test
    fun wideHangulUsesOneCharacterPerGlyphBeforeCursor() {
        val snapshot = snapshot(
            cells = listOf(cell('밭', width = 2), cell('ㅁ', width = 2), cell(' ')),
            cursorCol = 4,
        )

        assertEquals("밭ㅁ", snapshot.textBeforeCursor())
    }

    @Test
    fun cursorInsideLineOnlyIncludesPrecedingCells() {
        val snapshot = snapshot(
            cells = listOf(cell('a'), cell('밭', width = 2), cell('b')),
            cursorCol = 3,
        )

        assertEquals("a밭", snapshot.textBeforeCursor())
    }

    @Test
    fun continuesOnlyAtMatchingWrapEdges() {
        assertTrue(wrapped("abcaaaaa", "        ", 0))
        assertTrue(wrapped("abcaaaaa", "ccc     ", 3, "aaaaaccc"))
        assertFalse(wrapped("aaaaa   ", "        ", 0))
        assertFalse(wrapped("abcaaaaa", "        ", 5))
        assertFalse(wrapped("abcother", "        ", 0))
    }

    @Test
    fun limitsContinuationToTheSamePane() {
        assertTrue(wrapped("one│aaaaa│two", "abc│     │xyz", 4))
        assertTrue(wrapped("one│aaaaa│two", "abc│bbbb │xyz", 8, "aaaaa bbbb"))
        assertFalse(wrapped("one│aaaaa│two", "abc│     │xyz", 10))
        assertFalse(wrapped("one│aaaaa│two", "ab│      │xyz", 4))
        assertFalse(wrapped("one│aaaaa│two", "abc│     │xyz", 4, "one│aaaaa"))
    }

    private fun wrapped(previous: String, current: String, col: Int, context: String = "aaaaa"): Boolean {
        val lines = listOf(previous, current).mapIndexed { row, text -> TerminalLine(row, text.map { cell(it) }) }
        val snapshot = snapshot(current.map { cell(it) }, col).copy(lines = lines, rows = 2, cursorRow = 1)
        return snapshot.matchesReflowedInput(context)
    }

    private fun snapshot(cells: List<TerminalLine.Cell>, cursorCol: Int): TerminalSnapshot = TerminalSnapshot(
        lines = listOf(TerminalLine(row = 0, cells = cells)),
        scrollback = emptyList(),
        cursorRow = 0,
        cursorCol = cursorCol,
        cursorVisible = true,
        cursorBlink = true,
        cursorShape = CursorShape.BLOCK,
        terminalTitle = "",
        rows = 1,
        cols = cells.sumOf { it.width },
        timestamp = 0,
        sequenceNumber = 0,
    )

    private fun cell(char: Char, width: Int = 1) = TerminalLine.Cell(
        char = char,
        fgColor = Color.White,
        bgColor = Color.Black,
        width = width,
    )
}
