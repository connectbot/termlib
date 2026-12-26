/*
 * ConnectBot Terminal
 * Copyright 2026 Kenny Root
 * SPDX-License-Identifier: Apache-2.0
 */
package org.connectbot.terminal

import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

@RunWith(AndroidJUnit4::class)
class TerminalEmulatorSwitchTest {
    @get:Rule val rule = createComposeRule()

    @Test fun focusedEditorRoutesTextAndKeysToTheDisplayedEmulator() {
        val firstOutput = ByteArrayOutputStream()
        val secondOutput = ByteArrayOutputStream()
        val first = TerminalEmulatorFactory.create(onKeyboardInput = firstOutput::write)
        val second = TerminalEmulatorFactory.create(onKeyboardInput = secondOutput::write)
        val current = mutableStateOf(first)
        lateinit var root: View
        rule.setContent {
            root = LocalView.current
            Terminal(terminalEmulator = current.value, keyboardEnabled = true)
        }
        rule.runOnIdle {
            val connection = root.findFocus()!!.onCreateInputConnection(EditorInfo())!!
            connection.commitText("first", 1)
        }
        rule.waitForTerminalIdle(first)
        assertEquals("first", firstOutput.toString())
        rule.runOnIdle { current.value = second }
        rule.runOnIdle {
            val editor = root.findFocus()!!
            val connection = editor.onCreateInputConnection(EditorInfo())!!
            connection.commitText("another", 1)
            editor.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
        }
        rule.waitForTerminalIdle(first)
        rule.waitForTerminalIdle(second)
        assertEquals("first", firstOutput.toString())
        assertEquals("another\r", secondOutput.toString())
    }

    @Test fun unfinishedCompositionStaysWithItsOriginalEmulator() {
        val current = mutableStateOf(TerminalEmulatorFactory.create())
        lateinit var root: View
        lateinit var controller: ComposeController
        rule.setContent {
            root = LocalView.current
            Terminal(
                terminalEmulator = current.value,
                keyboardEnabled = true,
                onComposeControllerAvailable = { controller = it },
            )
        }
        rule.runOnIdle { controller.startComposeMode() }
        val first = rule.runOnIdle {
            root.findFocus()!!.onCreateInputConnection(EditorInfo())!!.setComposingText("draft", 1)
            assertEquals("draft", controller.getComposedText())
            controller
        }
        rule.runOnIdle { current.value = TerminalEmulatorFactory.create() }
        rule.runOnIdle { controller.startComposeMode() }
        rule.runOnIdle {
            root.findFocus()!!.onCreateInputConnection(EditorInfo())!!.setComposingText("new", 1)
            assertEquals("new", controller.getComposedText())
            assertEquals("draft", first.getComposedText())
        }
    }
}
