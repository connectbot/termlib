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

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1000dp-h1200dp-xhdpi")
class SelectionMenuActionsTest {
    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun customSelectionActionInvokesCallbackWithSelectedTextAndClearsSelection() {
        val emulator = TerminalEmulatorFactory.create() as TerminalEmulatorImpl
        var controller: SelectionController? = null
        var receivedText: String? = null

        composeTestRule.setContent {
            Terminal(
                terminalEmulator = emulator,
                modifier = Modifier.size(400.dp, 240.dp),
                onSelectionControllerAvailable = { controller = it },
                selectionMenuActions = listOf(
                    SelectionMenuAction(
                        label = "Add snippet",
                        clearSelection = true,
                        onClick = { receivedText = it },
                    ),
                ),
            )
        }

        emulator.writeInput("echo hello-world".toByteArray())
        composeTestRule.waitForTerminalIdle(emulator)

        composeTestRule.runOnIdle {
            val selection = requireNotNull(controller)
            selection.selectAllVisible()
            selection.finishSelection()
            assertTrue(selection.isSelectionActive)
        }

        val moreOptionsDescription = composeTestRule.activity.getString(R.string.terminal_selection_more_options_description)
        composeTestRule.onNodeWithContentDescription(moreOptionsDescription).performClick()
        composeTestRule.onNodeWithText("Add snippet").assertIsDisplayed().performClick()

        composeTestRule.runOnIdle {
            assertEquals("echo hello-world", receivedText?.trim())
            assertFalse(requireNotNull(controller).isSelectionActive)
        }
    }

    @Test
    fun customSelectionActionCanPreserveSelectionWhenClearSelectionIsFalse() {
        val emulator = TerminalEmulatorFactory.create() as TerminalEmulatorImpl
        var controller: SelectionController? = null
        var receivedText: String? = null

        composeTestRule.setContent {
            Terminal(
                terminalEmulator = emulator,
                modifier = Modifier.size(400.dp, 240.dp),
                onSelectionControllerAvailable = { controller = it },
                selectionMenuActions = listOf(
                    SelectionMenuAction(
                        label = "Inspect selection",
                        clearSelection = false,
                        onClick = { receivedText = it },
                    ),
                ),
            )
        }

        emulator.writeInput("uptime".toByteArray())
        composeTestRule.waitForTerminalIdle(emulator)

        composeTestRule.runOnIdle {
            val selection = requireNotNull(controller)
            selection.selectAllVisible()
            selection.finishSelection()
        }

        val moreOptionsDescription = composeTestRule.activity.getString(R.string.terminal_selection_more_options_description)
        composeTestRule.onNodeWithContentDescription(moreOptionsDescription).performClick()
        composeTestRule.onNodeWithText("Inspect selection").assertIsDisplayed().performClick()

        composeTestRule.runOnIdle {
            assertEquals("uptime", receivedText?.trim())
            assertTrue(requireNotNull(controller).isSelectionActive)
        }
    }
}
