/*
 * ConnectBot Terminal
 * Copyright 2025 Kenny Root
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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OscParserTest {
    @Test
    fun testOsc133PromptFlow() {
        val parser = OscParser()
        val row = 5
        val cols = 80

        // 1. Prompt start (A)
        var actions = parser.parse(133, "A", row, 0, cols)
        assertTrue(actions.isEmpty()) // No action yet, just state update

        // 2. Prompt end / Input start (B) at col 10
        // "user@host$" is 10 chars
        // B creates both PROMPT and COMMAND_INPUT segments
        actions = parser.parse(133, "B", row, 10, cols)
        assertEquals(2, actions.size)
        val promptAction = actions[0] as OscParser.Action.AddSegment
        assertEquals(SemanticType.PROMPT, promptAction.type)
        assertEquals(0, promptAction.startCol)
        assertEquals(10, promptAction.endCol)
        assertTrue(promptAction.promptId > 0)
        val inputAction = actions[1] as OscParser.Action.AddSegment
        assertEquals(SemanticType.COMMAND_INPUT, inputAction.type)
        assertEquals(10, inputAction.startCol)
        assertEquals(promptAction.promptId, inputAction.promptId)

        // 3. Input end / Output start (C) - no new segments needed
        actions = parser.parse(133, "C", row, 15, cols)
        assertTrue(actions.isEmpty())

        // 4. Command finished (D)
        actions = parser.parse(133, "D;0", row, 0, cols)
        assertEquals(1, actions.size)
        val finishedAction = actions[0] as OscParser.Action.AddSegment
        assertEquals(SemanticType.COMMAND_FINISHED, finishedAction.type)
        assertEquals("0", finishedAction.metadata)
        assertEquals(promptAction.promptId, finishedAction.promptId)
    }

    @Test
    fun testOsc133PromptFlowCrossRow() {
        // Realistic bash shell integration: after Enter, scroll keeps cursor
        // at the same screen-relative row. COMMAND_INPUT must be created at B
        // time so it gets shifted by pushScrollbackLine along with the text.
        val parser = OscParser()
        val cols = 80
        val bottomRow = 35

        // 1. Prompt start (A) at bottom row
        var actions = parser.parse(133, "A", bottomRow, 0, cols)
        assertTrue(actions.isEmpty())

        // 2. B at (35, 2) after "$ " - creates PROMPT and COMMAND_INPUT
        actions = parser.parse(133, "B", bottomRow, 2, cols)
        assertEquals(2, actions.size)
        val promptAction = actions[0] as OscParser.Action.AddSegment
        assertEquals(SemanticType.PROMPT, promptAction.type)
        assertEquals(bottomRow, promptAction.row)
        val inputAction = actions[1] as OscParser.Action.AddSegment
        assertEquals(SemanticType.COMMAND_INPUT, inputAction.type)
        assertEquals(bottomRow, inputAction.row)
        assertEquals(2, inputAction.startCol)

        // 3. User types "echo hello\n" → scroll happens → C at (35, 0)
        //    No new segments - COMMAND_INPUT was already created at B time
        actions = parser.parse(133, "C", bottomRow, 0, cols)
        assertTrue(actions.isEmpty())

        // 4. Output prints, scrolls, then D at (35, 0)
        actions = parser.parse(133, "D;0", bottomRow, 0, cols)
        assertEquals(1, actions.size)
        val finishedAction = actions[0] as OscParser.Action.AddSegment
        assertEquals(SemanticType.COMMAND_FINISHED, finishedAction.type)
        assertEquals(promptAction.promptId, finishedAction.promptId)
    }

    @Test
    fun testOsc1337Annotation() {
        val parser = OscParser()
        val row = 10
        val cols = 80

        val actions = parser.parse(1337, "AddAnnotation=Hello World", row, 0, cols)
        assertEquals(1, actions.size)
        val action = actions[0] as OscParser.Action.AddSegment
        assertEquals(SemanticType.ANNOTATION, action.type)
        assertEquals(0, action.startCol)
        assertEquals(cols, action.endCol)
        assertEquals("Hello World", action.metadata)
    }

    @Test
    fun testOsc1337CursorShape() {
        val parser = OscParser()
        val row = 0
        val cols = 80

        // Block
        var actions = parser.parse(1337, "SetCursorShape=0", row, 0, cols)
        assertEquals(OscParser.Action.SetCursorShape(CursorShape.BLOCK), actions[0])

        // Bar
        actions = parser.parse(1337, "SetCursorShape=1", row, 0, cols)
        assertEquals(OscParser.Action.SetCursorShape(CursorShape.BAR_LEFT), actions[0])

        // Underline
        actions = parser.parse(1337, "SetCursorShape=2", row, 0, cols)
        assertEquals(OscParser.Action.SetCursorShape(CursorShape.UNDERLINE), actions[0])
    }

    @Test
    fun testOsc52ClipboardCopy() {
        val parser = OscParser()
        val row = 0
        val cols = 80

        // "Hello World" in base64 is "SGVsbG8gV29ybGQ="
        val actions = parser.parse(52, "c;SGVsbG8gV29ybGQ=", row, 0, cols)
        assertEquals(1, actions.size)
        val action = actions[0] as OscParser.Action.ClipboardCopy
        assertEquals("c", action.selection)
        assertEquals("Hello World", action.data)
    }

    @Test
    fun testOsc52ClipboardCopyWithPrimarySelection() {
        val parser = OscParser()
        val row = 0
        val cols = 80

        // Test with 'p' (primary) selection
        // "Test" in base64 is "VGVzdA=="
        val actions = parser.parse(52, "p;VGVzdA==", row, 0, cols)
        assertEquals(1, actions.size)
        val action = actions[0] as OscParser.Action.ClipboardCopy
        assertEquals("p", action.selection)
        assertEquals("Test", action.data)
    }

    @Test
    fun testOsc52ClipboardCopyEmptySelection() {
        val parser = OscParser()
        val row = 0
        val cols = 80

        // Empty selection (just ';') is valid - means "c" (clipboard)
        // "data" in base64 is "ZGF0YQ=="
        val actions = parser.parse(52, ";ZGF0YQ==", row, 0, cols)
        assertEquals(1, actions.size)
        val action = actions[0] as OscParser.Action.ClipboardCopy
        assertEquals("", action.selection)
        assertEquals("data", action.data)
    }

    @Test
    fun testOsc52ClipboardReadRequestIgnored() {
        val parser = OscParser()
        val row = 0
        val cols = 80

        // Read request (? as data) should be ignored for security
        val actions = parser.parse(52, "c;?", row, 0, cols)
        assertTrue(actions.isEmpty())
    }

    @Test
    fun testOsc52InvalidBase64TreatedAsRawData() {
        val parser = OscParser()
        val row = 0
        val cols = 80

        // Invalid base64 data is treated as raw/pre-decoded data
        // (libvterm's selection callback provides pre-decoded data)
        val actions = parser.parse(52, "c;!!invalid!!", row, 0, cols)
        assertEquals(1, actions.size)
        val action = actions[0] as OscParser.Action.ClipboardCopy
        assertEquals("c", action.selection)
        assertEquals("!!invalid!!", action.data)
    }

    @Test
    fun testOsc52MissingSeparator() {
        val parser = OscParser()
        val row = 0
        val cols = 80

        // Missing semicolon separator
        val actions = parser.parse(52, "cSGVsbG8=", row, 0, cols)
        assertTrue(actions.isEmpty())
    }

    @Test
    fun testOsc52UnicodeContent() {
        val parser = OscParser()
        val row = 0
        val cols = 80

        // Unicode text "日本語" in base64 is "5pel5pys6Kqe"
        val actions = parser.parse(52, "c;5pel5pys6Kqe", row, 0, cols)
        assertEquals(1, actions.size)
        val action = actions[0] as OscParser.Action.ClipboardCopy
        assertEquals("c", action.selection)
        assertEquals("日本語", action.data)
    }

    @Test
    fun testOsc52EmptyData() {
        val parser = OscParser()
        val row = 0
        val cols = 80

        // Empty base64 data decodes to empty string
        val actions = parser.parse(52, "c;", row, 0, cols)
        assertEquals(1, actions.size)
        val action = actions[0] as OscParser.Action.ClipboardCopy
        assertEquals("c", action.selection)
        assertEquals("", action.data)
    }

    @Test
    fun testOsc8TracksPrintedCellsUntilClosed() {
        val parser = OscParser()
        for (params in listOf("", "id=link1", "id=link1:foo=bar")) {
            val url = "https://example.com/path?query=value&foo=bar#section"
            assertTrue(parser.parse(8, "$params;$url", 5, 0, 80).isEmpty())
            val action = checkNotNull(parser.hyperlinkCells(5, 0, 12))
            assertEquals(SemanticType.HYPERLINK, action.type)
            assertEquals(0, action.startCol)
            assertEquals(12, action.endCol)
            assertEquals(url, action.metadata)
            assertEquals(url, parser.hyperlinkCells(6, 4, 8)?.metadata)
            assertTrue(parser.parse(8, ";", 7, 0, 80).isEmpty())
            assertEquals(null, parser.hyperlinkCells(7, 0, 4))
        }
    }

    @Test
    fun testOsc8ReplacementAndEmptyLinks() {
        val parser = OscParser()
        assertTrue(parser.parse(8, "missing separator", 5, 0, 80).isEmpty())
        assertEquals(null, parser.hyperlinkCells(5, 0, 10))
        parser.parse(8, ";https://first.com", 5, 0, 80)
        assertEquals("https://first.com", parser.hyperlinkCells(5, 0, 10)?.metadata)
        parser.parse(8, ";file:///home/user/document.txt", 5, 10, 80)
        assertEquals("file:///home/user/document.txt", parser.hyperlinkCells(5, 10, 20)?.metadata)
        assertTrue(parser.parse(8, ";https://empty.com", 6, 5, 80).isEmpty())
        assertTrue(parser.parse(8, ";", 6, 5, 80).isEmpty())
        assertEquals(null, parser.hyperlinkCells(6, 5, 6))
    }

    @Test
    fun testOsc9ProgressDefault() {
        val parser = OscParser()
        val row = 0
        val cols = 80

        // Default progress state with 50%
        val actions = parser.parse(9, "4;1;50", row, 0, cols)
        assertEquals(1, actions.size)
        val action = actions[0] as OscParser.Action.SetProgress
        assertEquals(ProgressState.DEFAULT, action.state)
        assertEquals(50, action.progress)
    }

    @Test
    fun testOsc9ProgressHidden() {
        val parser = OscParser()
        val row = 0
        val cols = 80

        // Hidden state (clears progress)
        val actions = parser.parse(9, "4;0;0", row, 0, cols)
        assertEquals(1, actions.size)
        val action = actions[0] as OscParser.Action.SetProgress
        assertEquals(ProgressState.HIDDEN, action.state)
        assertEquals(0, action.progress)
    }

    @Test
    fun testOsc9ProgressError() {
        val parser = OscParser()
        val row = 0
        val cols = 80

        // Error state with 75%
        val actions = parser.parse(9, "4;2;75", row, 0, cols)
        assertEquals(1, actions.size)
        val action = actions[0] as OscParser.Action.SetProgress
        assertEquals(ProgressState.ERROR, action.state)
        assertEquals(75, action.progress)
    }

    @Test
    fun testOsc9ProgressIndeterminate() {
        val parser = OscParser()
        val row = 0
        val cols = 80

        // Indeterminate state (progress ignored)
        val actions = parser.parse(9, "4;3;0", row, 0, cols)
        assertEquals(1, actions.size)
        val action = actions[0] as OscParser.Action.SetProgress
        assertEquals(ProgressState.INDETERMINATE, action.state)
        assertEquals(0, action.progress)
    }

    @Test
    fun testOsc9ProgressWarning() {
        val parser = OscParser()
        val row = 0
        val cols = 80

        // Warning state with 90%
        val actions = parser.parse(9, "4;4;90", row, 0, cols)
        assertEquals(1, actions.size)
        val action = actions[0] as OscParser.Action.SetProgress
        assertEquals(ProgressState.WARNING, action.state)
        assertEquals(90, action.progress)
    }

    @Test
    fun testOsc9ProgressInvalidState() {
        val parser = OscParser()
        val row = 0
        val cols = 80

        // Invalid state value (5 is not valid)
        val actions = parser.parse(9, "4;5;50", row, 0, cols)
        assertTrue(actions.isEmpty())
    }

    @Test
    fun testOsc9ProgressBoundaryValues() {
        val parser = OscParser()
        val row = 0
        val cols = 80

        // Progress value 0 (minimum)
        var actions = parser.parse(9, "4;1;0", row, 0, cols)
        assertEquals(1, actions.size)
        var action = actions[0] as OscParser.Action.SetProgress
        assertEquals(0, action.progress)

        // Progress value 100 (maximum)
        actions = parser.parse(9, "4;1;100", row, 0, cols)
        assertEquals(1, actions.size)
        action = actions[0] as OscParser.Action.SetProgress
        assertEquals(100, action.progress)
    }

    @Test
    fun testOsc9ProgressClampedValues() {
        val parser = OscParser()
        val row = 0
        val cols = 80

        // Progress value above 100 should be clamped
        var actions = parser.parse(9, "4;1;150", row, 0, cols)
        assertEquals(1, actions.size)
        var action = actions[0] as OscParser.Action.SetProgress
        assertEquals(100, action.progress)

        // Progress value below 0 should be clamped
        actions = parser.parse(9, "4;1;-10", row, 0, cols)
        assertEquals(1, actions.size)
        action = actions[0] as OscParser.Action.SetProgress
        assertEquals(0, action.progress)
    }

    @Test
    fun testOsc9ProgressMissingProgress() {
        val parser = OscParser()
        val row = 0
        val cols = 80

        // Missing progress value defaults to 0
        val actions = parser.parse(9, "4;1", row, 0, cols)
        assertEquals(1, actions.size)
        val action = actions[0] as OscParser.Action.SetProgress
        assertEquals(ProgressState.DEFAULT, action.state)
        assertEquals(0, action.progress)
    }

    @Test
    fun testOsc9ProgressInvalidPayload() {
        val parser = OscParser()
        val row = 0
        val cols = 80

        // Payload doesn't start with "4;"
        var actions = parser.parse(9, "5;1;50", row, 0, cols)
        assertTrue(actions.isEmpty())

        // Empty payload
        actions = parser.parse(9, "", row, 0, cols)
        assertTrue(actions.isEmpty())

        // Only "4;" without state
        actions = parser.parse(9, "4;", row, 0, cols)
        assertTrue(actions.isEmpty())

        // Non-numeric state
        actions = parser.parse(9, "4;abc;50", row, 0, cols)
        assertTrue(actions.isEmpty())
    }

    @Test
    fun testOsc9ProgressInvalidProgressValue() {
        val parser = OscParser()
        val row = 0
        val cols = 80

        // Non-numeric progress value defaults to 0
        val actions = parser.parse(9, "4;1;abc", row, 0, cols)
        assertEquals(1, actions.size)
        val action = actions[0] as OscParser.Action.SetProgress
        assertEquals(ProgressState.DEFAULT, action.state)
        assertEquals(0, action.progress)
    }
}
