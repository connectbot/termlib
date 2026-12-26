/*
 * ConnectBot Terminal
 * Copyright 2026 Kenny Root
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.connectbot.terminal

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end JNI regression tests for libvterm memory-safety bounds fixes:
 * wide-glyph REP at the right margin, UTF-8 decode at the tmpbuffer boundary,
 * DECRC clamping after resize, and double-width lines on a 1-column screen.
 */
@RunWith(AndroidJUnit4::class)
class LibvtermBoundsTest {

    private fun getSnapshot(impl: TerminalEmulatorImpl): TerminalSnapshot {
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        impl.processPendingUpdates()
        return impl.snapshot.value
    }

    @Test
    fun testRepDoubleWidthGlyphAtRightEdgeDoesNotOverflow() = runBlocking {
        val emulator = TerminalEmulatorFactory.create(initialRows = 24, initialCols = 80)
        val impl = emulator as TerminalEmulatorImpl

        // Print U+4E00 (width 2) at row 24, col 78 (0-based 23, 77), then REP once.
        val payload = "\u001B[24;78H\u4E00\u001B[b".toByteArray(Charsets.UTF_8)
        emulator.writeInput(payload)

        val snapshot = getSnapshot(impl)
        assertEquals(23, snapshot.cursorRow)
        assertEquals(79, snapshot.cursorCol)
        assertEquals('\u4E00', snapshot.lines[23].text[77])
    }

    @Test
    fun testDecodeUtf8InvalidLeadAtBufferBoundaryPreservesFollowingAscii() = runBlocking {
        val emulator = TerminalEmulatorFactory.create(initialRows = 24, initialCols = 80)
        val impl = emulator as TerminalEmulatorImpl

        val buf = ByteArray(4097) { 'a'.code.toByte() }
        buf[4095] = 0xC3.toByte()
        buf[4096] = 'Z'.code.toByte()
        emulator.writeInput(buf)

        val snapshot = getSnapshot(impl)
        val visibleText = snapshot.lines.joinToString("") { it.text.trimEnd() }
        assertTrue(
            "expected replacement char followed by trailing ASCII 'Z'",
            visibleText.endsWith("\uFFFDZ"),
        )
    }

    @Test
    fun testDecrcClampsCursorAfterShrink() = runBlocking {
        val emulator = TerminalEmulatorFactory.create(initialRows = 24, initialCols = 80)
        val impl = emulator as TerminalEmulatorImpl

        emulator.writeInput("\u001B[24;80H\u001B7".toByteArray())
        emulator.resize(newRows = 3, newCols = 10)
        emulator.writeInput("\u001B8x".toByteArray())

        val snapshot = getSnapshot(impl)
        assertEquals(2, snapshot.cursorRow)
        assertEquals(9, snapshot.cursorCol)
        assertEquals('x', snapshot.lines[2].text[9])
    }

    @Test
    fun testDoubleWidthLineOnOneColumnScreenWithInsertMode() = runBlocking {
        val emulator = TerminalEmulatorFactory.create(initialRows = 9, initialCols = 16)
        val impl = emulator as TerminalEmulatorImpl

        emulator.writeInput("\u001B[4h".toByteArray())
        emulator.resize(newRows = 3, newCols = 1)
        emulator.writeInput(
            "\u001B[3;0s\uFE0F\u001B[?69l\u001B[2;9999;2h\u001B#6\u001B[;ra"
                .toByteArray(Charsets.UTF_8),
        )

        val snapshot = getSnapshot(impl)
        assertEquals(1, snapshot.cursorRow)
        assertEquals(0, snapshot.cursorCol)
        assertEquals("a", snapshot.lines[1].text.trimEnd())
    }

    @Test
    fun testOscEndingWithEscAndNulOrLfDoesNotOverflow() = runBlocking {
        val emulator = TerminalEmulatorFactory.create(initialRows = 24, initialCols = 80)
        val impl = emulator as TerminalEmulatorImpl

        emulator.writeInput("\u001B]99;abc\u001B\u0000".toByteArray())
        emulator.writeInput("\\".toByteArray())
        emulator.writeInput("\u001B]52;c;AA\u001B\u0000".toByteArray())
        emulator.writeInput("\\".toByteArray())
        emulator.writeInput("\u001B]2;title\u001B\n".toByteArray())
        emulator.writeInput("\\ok".toByteArray())

        val snapshot = getSnapshot(impl)
        assertEquals("ok", snapshot.lines[1].text.trimEnd())
    }

    @Test
    fun testSgr38And48AtEndOfMaxCsiArgsDoNotReadOutOfBounds() = runBlocking {
        val emulator = TerminalEmulatorFactory.create(initialRows = 24, initialCols = 80)
        val impl = emulator as TerminalEmulatorImpl

        emulator.writeInput("\u001B[0:0:0:0:0:0:0:0:0:0:0:0:0:0:0:0m".toByteArray())
        emulator.writeInput("\u001B[38m\u001B[48m".toByteArray())
        emulator.writeInput("\u001B[0;0;0;0;0;0;0;0;0;0;0;0;0;0;0;38m".toByteArray())
        emulator.writeInput("\u001B[0;0;0;0;0;0;0;0;0;0;0;0;0;0;0;48m".toByteArray())
        emulator.writeInput("ok".toByteArray())

        val snapshot = getSnapshot(impl)
        assertEquals("ok", snapshot.lines[0].text.trimEnd())
    }

    @Test
    fun testDecslrmLeftPastRightEdgeWithOriginModeStaysInBounds() = runBlocking {
        val emulator = TerminalEmulatorFactory.create(initialRows = 24, initialCols = 80)
        val impl = emulator as TerminalEmulatorImpl

        emulator.writeInput("\u001B[?69h\u001B[81s\u001B[?6hx".toByteArray())

        val snapshot = getSnapshot(impl)
        assertEquals(0, snapshot.cursorRow)
        assertEquals(1, snapshot.cursorCol)
        assertEquals("x", snapshot.lines[0].text.trimEnd())
    }

    @Test
    fun testLargeCsiCursorAndEraseArgumentsDoNotOverflow() = runBlocking {
        val emulator = TerminalEmulatorFactory.create(initialRows = 24, initialCols = 80)
        val impl = emulator as TerminalEmulatorImpl

        emulator.writeInput("ABCDEFGH\u001B[1;5H\u001B[2147483646X".toByteArray())
        emulator.writeInput("\u001B[5;5H\u001B[2147483646B\u001B[2147483646C".toByteArray())

        val snapshot = getSnapshot(impl)
        assertEquals("ABCD", snapshot.lines[0].text.trimEnd())
        assertEquals(23, snapshot.cursorRow)
        assertEquals(79, snapshot.cursorCol)
    }
}
