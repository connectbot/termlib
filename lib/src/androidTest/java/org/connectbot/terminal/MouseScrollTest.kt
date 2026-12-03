/*
 * ConnectBot Terminal
 * Copyright 2026 Kenny Root
 * SPDX-License-Identifier: Apache-2.0
 */
package org.connectbot.terminal

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class MouseScrollTest {
    @Test
    fun wheelReportsFollowRequestedProtocolAndMode() {
        val output = LinkedBlockingQueue<String>()
        val terminal = TerminalEmulatorFactory.create(onKeyboardInput = { output.add(String(it)) }) as TerminalEmulatorImpl
        assertFalse(terminal.mouseReporting)
        terminal.writeInput("\u001b[?1000h\u001b[?1006h".toByteArray())
        assertTrue(terminal.mouseReporting)
        terminal.dispatchScroll(4, 9, 1)
        assertEquals("\u001b[<64;10;5M", output.poll(2, TimeUnit.SECONDS))
        terminal.dispatchScroll(4, 9, -1)
        assertEquals("\u001b[<65;10;5M", output.poll(2, TimeUnit.SECONDS))
        terminal.writeInput("\u001b[?1000l".toByteArray())
        assertFalse(terminal.mouseReporting)
        terminal.dispatchScroll(4, 9, 1)
        assertEquals(null, output.poll(100, TimeUnit.MILLISECONDS))
    }

    @Test
    fun alternateScrollTracksExplicitModeAndQuery() {
        val output = LinkedBlockingQueue<String>()
        val terminal = TerminalEmulatorFactory.create(onKeyboardInput = { output.add(String(it)) }) as TerminalEmulatorImpl
        assertTrue(terminal.alternateScroll)
        terminal.writeInput("\u001b[?1007l\u001b[?1007${'$'}p".toByteArray())
        assertFalse(terminal.alternateScroll)
        assertEquals("\u001b[?1007;2${'$'}y", output.poll(2, TimeUnit.SECONDS))
        terminal.writeInput("\u001b[?1007h\u001b[?1007${'$'}p".toByteArray())
        assertTrue(terminal.alternateScroll)
        assertEquals("\u001b[?1007;1${'$'}y", output.poll(2, TimeUnit.SECONDS))
        terminal.writeInput("\u001b[?1000h\u001b[?1007l\u001bc".toByteArray())
        assertFalse(terminal.mouseReporting)
        assertTrue(terminal.alternateScroll)
    }
}
