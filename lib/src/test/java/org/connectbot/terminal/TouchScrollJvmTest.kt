/*
 * ConnectBot Terminal
 * Copyright 2026 Kenny Root
 * SPDX-License-Identifier: Apache-2.0
 */
package org.connectbot.terminal

import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1000dp-h1200dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TouchScrollJvmTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun normalHistoryScrollsLocallyInBothDirections() {
        val terminal = TerminalEmulatorFactory.create() as TerminalEmulatorImpl
        lateinit var scroll: ScrollController
        compose.setContent { TerminalWithAccessibility(terminal, keyboardEnabled = false, onScrollControllerAvailable = { scroll = it }) }
        compose.waitForTerminalIdle(terminal)
        terminal.writeInput((1..200).joinToString("\r\n") { "Line $it" }.toByteArray())
        compose.waitForTerminalIdle(terminal)
        compose.waitUntil(10_000) { scroll.maxScrollback > 0 }
        compose.onRoot().performTouchInput { swipe(Offset(width * .5f, height * .2f), Offset(width * .5f, height * .8f), 1000) }
        compose.waitForIdle()
        val position = scroll.scrollbackPosition
        assertTrue("Dragging down should reveal local history", position > 0)
        compose.onRoot().performTouchInput { swipe(Offset(width * .5f, height * .8f), Offset(width * .5f, height * .2f), 1000) }
        compose.waitForIdle()
        assertTrue("Dragging up should return toward the live screen", scroll.scrollbackPosition < position)
    }

    @Test fun mouseModeDragSendsWheelWithoutScrollingLocalHistory() {
        val output = CopyOnWriteArrayList<String>()
        val terminal = TerminalEmulatorFactory.create(onKeyboardInput = { output.add(String(it)) }) as TerminalEmulatorImpl
        lateinit var scroll: ScrollController
        compose.setContent { TerminalWithAccessibility(terminal, keyboardEnabled = false, onScrollControllerAvailable = { scroll = it }) }
        compose.waitForTerminalIdle(terminal)
        terminal.writeInput("\u001b[?1000h\u001b[?1006h".toByteArray())
        compose.onRoot().performTouchInput { swipe(Offset(width * .5f, height * .2f), Offset(width * .5f, height * .8f), 1000) }
        compose.waitForTerminalIdle(terminal)
        compose.waitUntil(10_000) { output.any { it.contains("\u001b[<64;") } }
        assertEquals(0, scroll.scrollbackPosition)
    }

    @Test fun alternateScreenRespectsDisabledAlternateScroll() {
        val output = CopyOnWriteArrayList<String>()
        val terminal = TerminalEmulatorFactory.create(onKeyboardInput = { output.add(String(it)) }) as TerminalEmulatorImpl
        compose.setContent { TerminalWithAccessibility(terminal, keyboardEnabled = false) }
        compose.waitForTerminalIdle(terminal)
        terminal.writeInput("\u001b[?1049h\u001b[?1007l".toByteArray())
        compose.waitForTerminalIdle(terminal)
        compose.onRoot().performTouchInput { swipe(Offset(width * .5f, height * .2f), Offset(width * .5f, height * .8f), 1000) }
        compose.waitForTerminalIdle(terminal)
        assertTrue("Disabled alternate scroll must not send arrow keys", output.isEmpty())
        terminal.writeInput("\u001b[?1007h".toByteArray())
        compose.onRoot().performTouchInput { swipe(Offset(width * .5f, height * .2f), Offset(width * .5f, height * .8f), 1000) }
        compose.waitForTerminalIdle(terminal)
        compose.waitUntil(10_000) { output.any { it == "\u001b[A" || it == "\u001bOA" } }
    }

    @Test fun existingLocalHistoryRemainsNavigableWhenMouseReportingStarts() {
        val output = CopyOnWriteArrayList<String>()
        val terminal = TerminalEmulatorFactory.create(onKeyboardInput = { output.add(String(it)) }) as TerminalEmulatorImpl
        lateinit var scroll: ScrollController
        compose.setContent { TerminalWithAccessibility(terminal, keyboardEnabled = false, onScrollControllerAvailable = { scroll = it }) }
        compose.waitForTerminalIdle(terminal)
        terminal.writeInput((1..200).joinToString("\r\n") { "Line $it" }.toByteArray())
        compose.waitForTerminalIdle(terminal)
        compose.waitUntil(10_000) { scroll.maxScrollback > 0 }
        compose.runOnIdle { scroll.scrollToTop() }
        compose.waitForIdle()
        val original = scroll.scrollbackPosition
        terminal.writeInput("\u001b[?1000h\u001b[?1006h".toByteArray())
        compose.onRoot().performTouchInput { swipe(Offset(width * .5f, height * .8f), Offset(width * .5f, height * .2f), 1000) }
        compose.waitForTerminalIdle(terminal)
        assertTrue("The existing local viewport must move toward the bottom", scroll.scrollbackPosition < original)
        assertTrue("Local history gestures must not reach the remote application", output.isEmpty())
        compose.runOnIdle { scroll.scrollToBottom() }
        compose.waitForIdle()
        compose.onRoot().performTouchInput { swipe(Offset(width * .5f, height * .2f), Offset(width * .5f, height * .8f), 1000) }
        compose.waitForTerminalIdle(terminal)
        compose.waitUntil(10_000) { output.any { it.contains("\u001b[<64;") } }
    }
}
