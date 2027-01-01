/*
 * ConnectBot Terminal
 * Copyright 2027 Kenny Root
 * SPDX-License-Identifier: Apache-2.0
 */
package org.connectbot.terminal

import android.os.Looper
import android.view.inputmethod.EditorInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import java.io.ByteArrayOutputStream

/** Synthetic TUI redraws. Row and column expectations use zero-based terminal cells. */
@RunWith(AndroidJUnit4::class)
class ImeWrappingScenarioTest {
    @Test
    fun codexSpanishSpaceAfterIndentedBoundary() = replay(
        13,
        Step("niño", "› juego niño\u001b[2;3H", 1, 2),
        Step(" ", " ", 1, 3),
        Step("feliz", "feliz", 1, 8),
    )

    @Test
    fun nanoFrenchWordMovesAsAUnit() = replay(
        12,
        Step("cœur", "mon cœur", 0, 8),
        Step(" léger", "\u001b[2;1Hléger", 1, 5),
        Step("!", "!", 1, 6),
    )

    @Test
    fun vimJapaneseSoftWrapWithoutSpaces() = replay(
        10,
        Step("春の", "    春の", 0, 8),
        Step("雨音", "雨音", 1, 2),
        Step("。", "。", 1, 4),
    )

    @Test
    fun tmuxKoreanKeepsSpacesAcrossWordWrapInMiddlePane() = replay(
        16,
        Step("오늘", "L│오늘        │R\u001b[2;1HX│            │Y\u001b[1;7H", 0, 6),
        Step(" 날씨가", " 날씨가", 0, 13),
        Step(" 좋아요", "\u001b[2;3H좋아요", 1, 8),
    )

    @Test
    fun weechatRussianMessageSpansThreeRows() = replay(
        10,
        Step("скоро", "> скоро", 0, 7),
        Step(" будет", "\u001b[2;3Hбудет", 1, 7),
        Step(" весна", "\u001b[3;3Hвесна", 2, 7),
    )

    private data class Step(val commit: String, val redraw: String, val row: Int, val col: Int)

    private fun replay(columns: Int, vararg steps: Step) {
        val output = ByteArrayOutputStream()
        val terminal = TerminalEmulatorFactory.create(initialRows = 5, initialCols = columns, onKeyboardInput = { output.write(it) }) as TerminalEmulatorImpl
        terminal.use {
            val handler = KeyboardHandler(QueuedTerminal(terminal)).apply { composeMode = ComposeMode().also { it.activate() } }
            var restarts = 0
            val view = ImeInputView(InstrumentationRegistry.getInstrumentation().targetContext, handler, onRestartInput = { restarts++ })
            view.isComposeModeActive = true
            val connection = view.onCreateInputConnection(EditorInfo())
            var expected = ""
            for (step in steps) {
                assertTrue(connection.commitText(step.commit, 1))
                expected += step.commit
                terminal.writeInput(step.redraw.toByteArray())
                terminal.processPendingUpdates()
                val snapshot = terminal.snapshot.value
                assertEquals(expected, step.row, snapshot.cursorRow)
                assertEquals(expected, step.col, snapshot.cursorCol)
                view.validateTerminalCursorContext(snapshot.textBeforeCursor(), snapshot = snapshot)
                assertEquals(expected, 0, restarts)
                assertEquals(expected, connection.getTextBeforeCursor(600, 0).toString())
                terminal.commands.call { Unit }
                shadowOf(Looper.getMainLooper()).idle()
                assertEquals(expected, output.toByteArray().decodeToString())
            }
        }
    }
}
