/*
 * ConnectBot Terminal
 * Copyright 2026 Kenny Root
 * SPDX-License-Identifier: Apache-2.0
 */
package org.connectbot.terminal

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AlternateScrollModeTest {
    @Test fun modeAndResetTrackTerminalState() {
        val terminal = TerminalEmulatorFactory.create() as TerminalEmulatorImpl
        assertTrue(terminal.alternateScroll)
        terminal.writeInput("\u001b[?1007l\u001b[?1000h".toByteArray())
        assertFalse(terminal.alternateScroll)
        assertTrue(terminal.mouseReporting)
        terminal.writeInput("\u001bc".toByteArray())
        assertTrue(terminal.alternateScroll)
        assertFalse(terminal.mouseReporting)
        terminal.writeInput("\u001b[?1007l\u001b[?1007h".toByteArray())
        assertTrue(terminal.alternateScroll)
        terminal.close()
    }
}
