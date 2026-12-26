/*
 * ConnectBot Terminal
 * Copyright 2026 Kenny Root
 * SPDX-License-Identifier: Apache-2.0
 */
package org.connectbot.terminal

import androidx.compose.ui.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TerminalDefaultsTest {
    private fun TerminalEmulatorImpl.send(input: String): TerminalSnapshot {
        writeInput(input.toByteArray())
        processPendingUpdates()
        return snapshot.value
    }

    @Test
    fun historyKeepsNewestRowsUpToConfiguredLimit() {
        for (limit in listOf(0, 2, 1002)) {
            TerminalEmulatorFactory.create(initialRows = 2, initialCols = 10, maxScrollbackLines = limit).use {
                val snapshot = (it as TerminalEmulatorImpl).send((0..1004).joinToString("\r\n"))
                assertEquals((1003 - limit until 1003).map(Int::toString), snapshot.scrollback.map { line -> line.text.trimEnd() })
            }
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNegativeHistoryLimit() {
        TerminalEmulatorFactory.create(maxScrollbackLines = -1).close()
    }

    @Test
    fun cursorDefaultsSurviveInitializationAndCanBeOverriddenAndRestored() {
        val style = CursorStyle(CursorShape.BAR_LEFT, Color.Cyan, blink = false)
        TerminalEmulatorFactory.create(cursorStyle = style).use {
            val terminal = it as TerminalEmulatorImpl
            fun checkCursor(snapshot: TerminalSnapshot, expected: CursorStyle) {
                assertEquals(expected, CursorStyle(snapshot.cursorShape, snapshot.cursorColor, snapshot.cursorBlink))
            }
            checkCursor(terminal.snapshot.value, style)
            checkCursor(terminal.send("text"), style)
            checkCursor(terminal.send("\u001b[3 q\u001b]12;#ff0000\u0007"), CursorStyle(CursorShape.UNDERLINE, Color.Red))
            checkCursor(terminal.send("\u001b]12;rgb:00/ff/00\u0007\u001b[0 q"), style.copy(color = Color.Green))
            checkCursor(terminal.send("\u001b]112\u0007"), style)
            checkCursor(terminal.send("\u001b[1 q\u001bc"), style)
        }
    }
}
