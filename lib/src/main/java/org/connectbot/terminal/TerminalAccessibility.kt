/*
 * ConnectBot Terminal
 * Copyright 2026 Kenny Root
 * SPDX-License-Identifier: Apache-2.0
 */
package org.connectbot.terminal

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.TreeMap

/** Preferences for terminal accessibility feedback, focus, and visible controls. */
data class TerminalAccessibilityOptions(
    val announceOutput: Boolean = true,
    val announceCursor: Boolean = true,
    /** One initial focus request per view, when the hosting screen is ready. */
    val requestInitialFocus: Boolean = false,
    /** Display the optional terminal review and input controls. */
    val showControls: Boolean = false,
) {
    // Retain the original JVM signatures, including Kotlin default-argument
    // bridges, for clients compiled against earlier versions of these options.
    constructor(announceOutput: Boolean = true, announceCursor: Boolean = true) : this(announceOutput, announceCursor, false)

    constructor(announceOutput: Boolean = true, announceCursor: Boolean = true, requestInitialFocus: Boolean = false) :
        this(announceOutput, announceCursor, requestInitialFocus, false)

    fun copy(
        announceOutput: Boolean = this.announceOutput,
        announceCursor: Boolean = this.announceCursor,
        requestInitialFocus: Boolean = this.requestInitialFocus,
    ): TerminalAccessibilityOptions = TerminalAccessibilityOptions(announceOutput, announceCursor, requestInitialFocus, showControls)

    fun copy(
        announceOutput: Boolean = this.announceOutput,
        announceCursor: Boolean = this.announceCursor,
    ): TerminalAccessibilityOptions = TerminalAccessibilityOptions(announceOutput, announceCursor, requestInitialFocus, showControls)
}

/** Main-thread controls for inspecting a frozen copy of terminal output. */
interface TerminalAccessibilityController {
    val isReviewing: Boolean
    fun startReview()
    fun refreshReview()
    fun resumeLiveOutput()
    fun returnToInput()

    /** Focus the current reading position without changing review or selection. */
    fun requestAccessibilityFocus() {}
}

/**
 * Main-thread, in-memory review state for one terminal session. Hoist this alongside
 * the emulator to retain frozen text, selection and reading position across views.
 * Contains no views, callbacks or accessibility node IDs. Do not share between terminals.
 */
class TerminalAccessibilityState {
    internal var document by mutableStateOf<TerminalReviewDocument?>(null)
    internal var firstRow by mutableStateOf(0)
    internal var firstColumn by mutableStateOf(0)
    internal var focusedRow by mutableStateOf<Int?>(null)
    private var owner: TerminalEmulator? = null

    internal fun bindTo(emulator: TerminalEmulator) {
        if (owner != null && owner !== emulator) {
            document = null
            firstRow = 0
            firstColumn = 0
            focusedRow = null
        }
        owner = emulator
    }
}

/** A bounded, immutable document. Indices are stable for its entire review lifetime. */
internal class TerminalReviewDocument(val snapshot: TerminalSnapshot) {
    val lines: List<TerminalLine> = if (snapshot.alternateScreen || snapshot.scrollback.isEmpty()) {
        snapshot.lines
    } else {
        object : AbstractList<TerminalLine>() {
            private val historySize = snapshot.scrollback.size
            override val size: Int get() = historySize + snapshot.lines.size
            override fun get(index: Int): TerminalLine = if (index < historySize) snapshot.scrollback[index] else snapshot.lines[index - historySize]
        }
    }
    val cursorIndex = (if (snapshot.alternateScreen) 0 else snapshot.scrollback.size) + snapshot.cursorRow

    // One virtual item per blank run, including runs crossing viewport boundaries.
    // The physical lines remain intact for rendering, selection, and copying.
    private val blankRuns = TreeMap<Int, IntRange>()

    fun accessibleRows(row: Int): IntRange {
        blankRuns.floorEntry(row)?.value?.let { if (row in it) return it }
        if (!lines[row].text.isBlank()) return row..row
        var first = row
        var last = row
        while (first > 0 && lines[first - 1].text.isBlank()) first--
        while (last < lines.lastIndex && lines[last + 1].text.isBlank()) last++
        return (first..last).also { blankRuns[first] = it }
    }

    private val groupedText = mutableMapOf<Int, String>()
    fun accessibleText(row: Int): String {
        val range = accessibleRows(row)
        if (range.first == range.last) return lines[row].text
        return groupedText.getOrPut(range.first) { range.joinToString("\n") { lines[it].text } }
    }

    fun accessibleOffset(position: ReviewPosition): Int = (accessibleRows(position.row).first until position.row).sumOf { lines[it].text.length + 1 } + position.offset

    fun accessiblePosition(row: Int, offset: Int): ReviewPosition? {
        if (offset < 0) return null
        var remaining = offset
        for (index in accessibleRows(row)) {
            val length = lines[index].text.length
            if (remaining <= length) return ReviewPosition(index, remaining)
            remaining -= length + 1
        }
        return null
    }

    fun accessibleSelection(row: Int): Pair<Int, Int>? {
        val range = accessibleRows(row)
        if (selection.end.row < range.first || selection.start.row > range.last) return null
        val first = maxOf(selection.start, ReviewPosition(range.first, 0))
        val last = minOf(selection.end, ReviewPosition(range.last, lines[range.last].text.length))
        return accessibleOffset(first) to accessibleOffset(last)
    }

    private val textRows = mutableMapOf<Int, TerminalAccessibleText>()
    fun text(row: Int): TerminalAccessibleText = textRows.getOrPut(row) { TerminalAccessibleText(lines[row]) }
    val selection by lazy { TerminalReviewSelection(this) }
    private val explicitLinks by lazy { resolveLinks(false) }
    private val detectedLinks by lazy { resolveLinks(true) }
    fun links(autoDetect: Boolean): List<TerminalReviewLink> = if (autoDetect) detectedLinks else explicitLinks

    fun prompt(from: Int, forward: Boolean): Int? {
        val currentId = lines.getOrNull(from)?.semanticSegments?.firstOrNull { it.semanticType == SemanticType.PROMPT }?.promptId
        val range = if (forward) from + 1 until lines.size else from - 1 downTo 0
        val target = range.firstOrNull { row ->
            lines[row].semanticSegments.any {
                it.semanticType == SemanticType.PROMPT && (currentId == null || currentId < 0 || it.promptId != currentId)
            }
        } ?: return null
        val targetId = lines[target].semanticSegments.first { it.semanticType == SemanticType.PROMPT }.promptId
        if (targetId < 0) return target
        var start = target
        while (start > 0 && lines[start - 1].semanticSegments.any { it.semanticType == SemanticType.PROMPT && it.promptId == targetId }) start--
        return start
    }

    private val commandOutput by lazy { getLastCommandOutput(lines) }
    fun lastOutput(): String? = commandOutput

    /** Search logical text, joining soft wraps without inventing line breaks. */
    fun search(query: String): List<Pair<Int, Int>> {
        if (query.isEmpty()) return emptyList()
        val text = StringBuilder()
        val starts = IntArray(lines.size)
        for ((index, line) in lines.withIndex()) {
            starts[index] = text.length
            text.append(if (line.softWrapped) line.text else line.text.trimEnd())
            if (!line.softWrapped) text.append('\n')
        }
        val result = mutableListOf<Pair<Int, Int>>()
        var offset = text.indexOf(query, ignoreCase = true)
        while (offset >= 0) {
            val row = starts.binarySearch(offset).let { if (it >= 0) it else (-it - 2).coerceAtLeast(0) }
            result.add(row to offset - starts[row])
            offset = text.indexOf(query, offset + query.length, ignoreCase = true)
        }
        return result
    }
}

internal class TerminalReviewSession(
    private val state: TerminalAccessibilityState = TerminalAccessibilityState(),
    private val latest: () -> TerminalSnapshot,
) : TerminalAccessibilityController {
    var document: TerminalReviewDocument?
        get() = state.document
        private set(value) {
            state.document = value
        }
    override val isReviewing: Boolean get() = document != null
    var firstRow: Int
        get() = state.firstRow
        private set(value) {
            state.firstRow = value
        }
    var firstColumn: Int
        get() = state.firstColumn
        private set(value) {
            state.firstColumn = value
        }
    var focusedRow: Int?
        get() = state.focusedRow
        private set(value) {
            state.focusedRow = value
        }
    var viewportRows = 1
        private set
    var viewportColumns = 1
        private set
    val screenState = TerminalScreenState(document?.snapshot ?: latest())
    var onAccessibilityFocusRequested: () -> Unit = {}
    override fun requestAccessibilityFocus() = onAccessibilityFocusRequested()
    var onReturnToInput: () -> Unit = {}
    var onDocumentChanged: () -> Unit = {}

    override fun startReview() {
        if (!isReviewing) begin(latest())
    }

    fun begin(snapshot: TerminalSnapshot, row: Int? = null, top: Int? = null) {
        if (isReviewing) return
        document = TerminalReviewDocument(snapshot)
        focusedRow = row ?: document!!.cursorIndex.coerceIn(document!!.lines.indices)
        document!!.selection.move(ReviewPosition(focusedRow!!, document!!.text(focusedRow!!).offset(if (row == null) snapshot.cursorCol else 0)))
        firstRow = top ?: (focusedRow!! - viewportRows + 1).coerceAtLeast(0)
        firstColumn = 0
        syncViewport()
        onDocumentChanged()
    }

    override fun refreshReview() {
        document = null
        begin(latest())
    }

    override fun resumeLiveOutput() {
        document = null
        focusedRow = null
        firstColumn = 0
        onDocumentChanged()
    }

    override fun returnToInput() {
        resumeLiveOutput()
        onReturnToInput()
    }

    fun resize(rows: Int, columns: Int) {
        if (viewportRows == rows && viewportColumns == columns) return
        viewportRows = rows.coerceAtLeast(1)
        viewportColumns = columns.coerceAtLeast(1)
        syncViewport()
    }

    fun focus(row: Int): Boolean {
        val doc = document ?: return false
        if (row !in doc.lines.indices) return false
        focusedRow = row
        if (row < firstRow) firstRow = row
        if (row >= firstRow + viewportRows) firstRow = row - viewportRows + 1
        syncViewport()
        return true
    }

    fun scroll(rows: Int = 0, columns: Int = 0): Boolean {
        if (!isReviewing) startReview()
        val old = firstRow to firstColumn
        firstRow += rows
        firstColumn += columns
        syncViewport()
        return old != (firstRow to firstColumn)
    }

    private fun syncViewport() {
        val doc = document ?: return
        firstRow = firstRow.coerceIn(0, (doc.lines.size - viewportRows).coerceAtLeast(0))
        firstColumn = firstColumn.coerceIn(0, (doc.snapshot.cols - viewportColumns).coerceAtLeast(0))
        val rows = doc.lines.subList(firstRow, (firstRow + viewportRows).coerceAtMost(doc.lines.size))
        screenState.updateSnapshot(
            doc.snapshot.copy(
                lines = rows,
                scrollback = emptyList(),
                rows = rows.size,
                cursorVisible = false,
                sequenceNumber = screenState.snapshot.sequenceNumber + 1,
            ),
        )
    }
}
