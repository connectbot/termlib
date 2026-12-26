/*
 * ConnectBot Terminal
 * Copyright 2026 Kenny Root
 * SPDX-License-Identifier: Apache-2.0
 */
package org.connectbot.terminal

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

@RunWith(AndroidJUnit4::class)
class ReviewModeTest {
    @get:Rule val rule = createComposeRule()

    private fun bridge(view: View): TerminalAccessibilityView? {
        if (view is TerminalAccessibilityView) return view
        if (view is ViewGroup) for (index in 0 until view.childCount) bridge(view.getChildAt(index))?.let { return it }
        return null
    }

    @Test fun focusingRowAfterEmulatorSwitchReviewsOnlyTheDisplayedTerminal() {
        val current = mutableStateOf(TerminalEmulatorFactory.create())
        lateinit var root: View
        lateinit var controller: TerminalAccessibilityController
        rule.setContent {
            root = LocalView.current
            TerminalWithAccessibility(
                current.value,
                forceAccessibilityEnabled = true,
                onAccessibilityControllerAvailable = { controller = it },
            )
        }
        val first = rule.runOnIdle { controller }
        rule.runOnIdle { current.value = TerminalEmulatorFactory.create() }
        rule.runOnIdle {
            assertTrue(bridge(root)!!.focusRow(0))
            assertTrue(controller.isReviewing)
            assertFalse(first.isReviewing)
        }
    }

    @Test fun nativeProviderFreezesWhileLiveTerminalContinues() {
        val emulator = TerminalEmulatorFactory.create(initialRows = 10, initialCols = 40) as TerminalEmulatorImpl
        lateinit var root: View
        lateinit var controller: TerminalAccessibilityController
        rule.setContent {
            root = LocalView.current
            TerminalWithAccessibility(
                emulator,
                forceAccessibilityEnabled = true,
                onAccessibilityControllerAvailable = { controller = it },
            )
        }
        rule.runOnIdle {
            emulator.writeInput("before review\r\n".toByteArray())
            emulator.processPendingUpdates()
        }
        rule.waitForIdle()
        var frozen = ""
        rule.runOnIdle {
            val view = bridge(root)!!
            val node = view.provider.findAccessibilityNodeInfosByText("before review", -1)!!.first()
            assertEquals("before review", node.text.toString().trim())
            // Focus the corresponding virtual row through the actual provider.
            assertTrue(view.focusRow(0))
            frozen = view.provider.findFocus(AccessibilityNodeInfoCompat.FOCUS_ACCESSIBILITY)!!.text.toString()
            assertTrue(controller.isReviewing)
            emulator.writeInput("after review\r\n".toByteArray())
            emulator.processPendingUpdates()
        }
        rule.waitForIdle()
        rule.runOnIdle {
            val view = bridge(root)!!
            assertEquals(frozen, view.provider.findFocus(AccessibilityNodeInfoCompat.FOCUS_ACCESSIBILITY)!!.text.toString())
            assertTrue(emulator.snapshot.value.lines.any { "after review" in it.text })
            controller.resumeLiveOutput()
        }
        rule.waitForIdle()
        rule.runOnIdle { assertFalse(controller.isReviewing) }
    }

    @Test fun panelVisibilityIsIndependentOfEnabledServices() {
        val emulator = TerminalEmulatorFactory.create(initialRows = 10, initialCols = 40)
        val service = mutableStateOf(false)
        val panel = mutableStateOf(false)
        lateinit var root: View
        rule.setContent {
            root = LocalView.current
            TerminalWithAccessibility(
                emulator,
                forceAccessibilityEnabled = service.value,
                accessibilityOptions = TerminalAccessibilityOptions(showControls = panel.value),
            )
        }
        rule.onNodeWithText("Review output").assertDoesNotExist()
        rule.waitForTerminalIdle(emulator)
        val fullSize = emulator.dimensions
        assertTrue(fullSize.heightPixels > 0)
        rule.runOnIdle { service.value = true }
        rule.onNodeWithText("Review output").assertDoesNotExist()
        rule.waitForTerminalIdle(emulator)
        assertEquals(fullSize, emulator.dimensions)
        rule.runOnIdle {
            assertTrue(bridge(root) != null)
            service.value = false
            panel.value = true
        }
        rule.onNodeWithText("Review output").performClick()
        rule.onNodeWithText("Resume live output").performClick()
        rule.waitForTerminalIdle(emulator)
        assertTrue(emulator.dimensions.rows < fullSize.rows)
        rule.runOnIdle { panel.value = false }
        rule.onNodeWithText("Review output").assertDoesNotExist()
        rule.waitForTerminalIdle(emulator)
        assertEquals(fullSize, emulator.dimensions)
    }

    @Test fun ordinaryComposeStaysInlineWhenAServiceIsEnabled() {
        val emulator = TerminalEmulatorFactory.create(initialRows = 10, initialCols = 40)
        val service = mutableStateOf(false)
        lateinit var controller: ComposeController
        rule.setContent {
            TerminalWithAccessibility(
                emulator,
                keyboardEnabled = true,
                showSoftKeyboard = false,
                forceAccessibilityEnabled = service.value,
                onComposeControllerAvailable = { controller = it },
            )
        }
        rule.runOnIdle { controller.startComposeMode() }
        rule.runOnIdle { service.value = true }
        rule.onNodeWithText("Command").assertDoesNotExist()
        rule.runOnIdle {
            assertTrue(controller.isComposeModeActive)
            controller.stopComposeMode()
            controller.startComposeMode()
        }
        rule.onNodeWithText("Command").assertDoesNotExist()
        rule.runOnIdle { assertTrue(controller.isComposeModeActive) }
    }

    @Test fun cancellingStandardEditorDoesNotSendInput() {
        val output = mutableListOf<ByteArray>()
        val emulator = TerminalEmulatorFactory.create(initialRows = 10, initialCols = 40, onKeyboardInput = { output.add(it) })
        lateinit var root: View
        rule.setContent {
            root = LocalView.current
            TerminalWithAccessibility(emulator, keyboardEnabled = true, showSoftKeyboard = false, forceAccessibilityEnabled = true)
        }
        rule.onNodeWithText("Compose command").assertDoesNotExist()
        rule.runOnIdle { assertTrue(bridge(root)!!.reviewAction(R.id.terminal_a11y_compose)) }
        rule.onNodeWithText("Command").performTextInput("echo must-not-send")
        rule.onNodeWithText("Cancel").performClick()
        rule.runOnIdle { assertTrue(output.isEmpty()) }
    }

    @Test fun standardEditorSendsDraftExactlyOnceWithOptionalEnter() {
        val output = mutableListOf<ByteArray>()
        val emulator = TerminalEmulatorFactory.create(initialRows = 10, initialCols = 40, onKeyboardInput = { output.add(it) }) as TerminalEmulatorImpl
        rule.setContent {
            TerminalWithAccessibility(
                emulator,
                keyboardEnabled = true,
                showSoftKeyboard = false,
                forceAccessibilityEnabled = false,
                accessibilityOptions = TerminalAccessibilityOptions(showControls = true),
            )
        }
        rule.onNodeWithText("Compose command").performClick()
        rule.onNodeWithText("Command").performTextInput("echo hello")
        rule.runOnIdle { assertTrue(output.isEmpty()) }
        rule.onNodeWithText("Send and Enter").performClick()
        emulator.commands.call { }
        shadowOf(Looper.getMainLooper()).idle()
        rule.runOnIdle { assertEquals("echo hello\r", output.flatMap { it.toList() }.toByteArray().decodeToString()) }
    }
}
