/*
 * ConnectBot Terminal
 * Copyright 2026 Kenny Root
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 */
package org.connectbot.terminal

private val TRAILING_DETECTED_URL_PUNCTUATION = setOf('.', ',', ';', ':', '!')

/** True if the character commonly appears in URLs. */
internal fun Char.isUrlSafe(): Boolean = isLetterOrDigit() || this in "/:@!$&'()*+,;=-._~%?#[]"

internal fun Char.isUrlPrefixDecoration(): Boolean = this in "|│├└┌┬┼`>•●⎿\""

/**
 * Regexes intentionally match URL-ish spans broadly; trim punctuation that is
 * usually prose around a URL rather than part of it.
 */
internal fun String.trimDetectedUrl(): String = substring(0, detectedUrlEnd())

private fun CharSequence.detectedUrlEnd(): Int {
    var end = length
    while (end > 0) {
        val ch = this[end - 1]
        val shouldTrim = ch in TRAILING_DETECTED_URL_PUNCTUATION ||
            (ch == ')' && countOpenLessThanClose(this, end, '(', ')')) ||
            (ch == ']' && countOpenLessThanClose(this, end, '[', ']'))
        if (!shouldTrim) break
        end--
    }
    return end
}

private fun countOpenLessThanClose(s: CharSequence, end: Int, openChar: Char, closeChar: Char): Boolean {
    var openCount = 0
    var closeCount = 0
    for (i in 0 until end) {
        if (s[i] == openChar) {
            openCount++
        } else if (s[i] == closeChar) {
            closeCount++
        }
    }
    return openCount < closeCount
}

internal fun detectUrlsInRow(text: String, offset: Int = 0): List<Triple<Int, Int, String>> = TerminalLine.URL_REGEX.findAll(text).mapNotNull { match ->
    val trimmed = match.value.trimDetectedUrl()
    val start = offset + match.range.first
    if (trimmed.isEmpty()) null else Triple(start, start + trimmed.length, trimmed)
}.toList()

/** One occurrence, with half-open cell ranges on each participating grid row. */
internal data class TerminalLinkRange(val row: Int, val start: Int, val end: Int)

internal data class TerminalLinkOccurrence(
    val url: String,
    val source: TerminalUrlSource,
    val ranges: List<TerminalLinkRange>,
)

/** Hit testing and accessibility resolve one target per cell. A URL scan also lists plausible alternatives. */
internal fun resolveTerminalLinks(
    lines: List<TerminalLine>,
    autoDetect: Boolean,
    includeOsc8: Boolean = true,
    includeAlternatives: Boolean = false,
): List<TerminalLinkOccurrence> {
    val links = mutableListOf<TerminalLinkOccurrence>()
    val oscRanges = mutableMapOf<Long, MutableList<TerminalLinkRange>>()
    val occupied = mutableMapOf<Int, MutableList<IntRange>>()
    val screen = if (autoDetect) UrlRows(lines) else null
    lines.forEachIndexed { row, line ->
        if (includeOsc8) {
            for (segment in line.semanticSegments) {
                if (segment.semanticType != SemanticType.HYPERLINK) continue
                val start = segment.startCol.coerceAtLeast(0)
                val end = segment.endCol.coerceAtMost(line.cells.size)
                val url = segment.metadata
                if (!url.isNullOrEmpty() && start < end) {
                    val range = TerminalLinkRange(row, start, end)
                    val occurrence = segment.hyperlinkOccurrence
                    if (occurrence == null) {
                        links.add(TerminalLinkOccurrence(url, TerminalUrlSource.Osc8, listOf(range)))
                    } else {
                        val ranges = oscRanges.getOrPut(occurrence) {
                            mutableListOf<TerminalLinkRange>().also { links.add(TerminalLinkOccurrence(url, TerminalUrlSource.Osc8, it)) }
                        }
                        ranges.add(range)
                    }
                }
            }
        }
        screen?.appendLinks(row, includeAlternatives, occupied, links)
    }
    return links.sortedWith(compareBy({ it.ranges.first().row }, { it.ranges.first().start }, { it.source != TerminalUrlSource.Osc8 }))
}

private const val VERTICAL_BORDER = "│┃║"
private const val HORIZONTAL_BORDER = "-=─━═"
private val QUERY_VALUE_START = Regex("""[?&][^?&#=]+=$""")
private val SCHEMES = listOf("http://", "https://", "ftp://")

private fun CharSequence.hasScheme(): Boolean = SCHEMES.any { startsWith(it) }

private class UrlRows(private val lines: List<TerminalLine>) {
    private val borders = arrayOfNulls<List<Int>>(lines.size)
    private val paneUrls = arrayOfNulls<List<Triple<Int, Int, String>>>(lines.size)

    fun appendLinks(
        row: Int,
        includeAlternatives: Boolean,
        occupied: MutableMap<Int, MutableList<IntRange>>,
        links: MutableList<TerminalLinkOccurrence>,
    ) {
        for (start in anchors(row)) {
            if (occupied[row]?.any { start in it } == true &&
                (!includeAlternatives || matches(row).none { it.first == start && it.third.hasScheme() })
            ) {
                continue
            }

            val candidates = candidates(row, start)
            if (includeAlternatives) {
                links.addAll(candidates.map { it.link })
                // Only confirmed wraps can consume a fragment from the URL list.
                candidates.lastOrNull()?.confirmedRanges?.drop(1)?.let { markOccupied(it, occupied) }
            } else {
                val winner = candidates.lastOrNull { !competesWithStandaloneUrl(it) }?.link ?: continue
                links.add(winner)
                markOccupied(winner.ranges, occupied)
            }
        }
    }

    private fun anchors(row: Int): List<Int> {
        val line = lines[row]
        val starts = matches(row).map { it.first }.toMutableSet()
        if (row + 1 == lines.size) return starts.toList()

        // Look for a scheme or hostname split before the row-local regex could match it.
        val next = lines[row + 1]
        for (right in dividers(row) + line.cells.size) {
            val paneEdge = right < line.cells.size || dividers(row).isNotEmpty()
            if (!paneEdge && !line.softWrapped) continue
            if (right == 0 || right > next.cells.size) continue
            val left = bounds(row, right - 1).first
            var start = right
            while (start > left && line.columnText[start - 1].isUrlSafe()) start--
            if (start < right && starts.none { it in start until right }) starts.add(start)
        }
        return starts.sorted()
    }

    private data class Candidate(
        val link: TerminalLinkOccurrence,
        val confirmedRanges: List<TerminalLinkRange>,
        val continuesOnSoftWrap: Boolean,
    )

    private fun candidates(anchorRow: Int, anchorCol: Int): List<Candidate> {
        val candidates = mutableListOf<Candidate>()
        val spans = mutableListOf<TerminalLinkRange>()
        val joined = StringBuilder()
        var start = anchorCol
        var confirmedRows = 1
        var confirmed = true
        var crossesOsc8 = false
        for (row in anchorRow until lines.size) {
            val text = lines[row].columnText
            val bounds = bounds(row, start)
            val end = urlRunEnd(text, start, bounds.last + 1)
            if (start == end) break

            joined.append(text, start, end)
            val span = TerminalLinkRange(row, start, end)
            spans.add(span)
            crossesOsc8 = crossesOsc8 || overlapsOsc8(span)
            val next = continuation(row, bounds, end, joined)
            val nextStartsWithScheme = next != null && independentUrlAt(row + 1, next.start)?.hasScheme() == true
            // A confirmed soft wrap of a scheme URL needs no intermediate candidate.
            // Check before an OSC 8 row so a prefix outside its cells can still survive.
            if (confirmed && next?.confirmed == true && joined.hasScheme() && !nextStartsWithScheme &&
                !crossesOsc8 && !overlapsOsc8(TerminalLinkRange(row + 1, next.start, lines[row + 1].cells.size))
            ) {
                confirmedRows++
                start = next.start
                continue
            }
            val match = TerminalLine.URL_REGEX.matchAt(joined, 0)
            val url = match?.value?.trimDetectedUrl()
            if (!url.isNullOrEmpty()) {
                var remaining = url.length
                val ranges = spans.mapNotNull { span ->
                    val length = minOf(remaining, span.end - span.start)
                    remaining -= length
                    span.copy(end = span.start + length).takeIf { length > 0 }
                }
                val previous = candidates.lastOrNull()
                if ((!crossesOsc8 || ranges.none(::overlapsOsc8)) && previous?.link?.url != url) {
                    if (previous != null && previous.continuesOnSoftWrap && ranges.size > previous.link.ranges.size) {
                        candidates.removeAt(candidates.lastIndex)
                    }
                    val continuesOnSoftWrap = next?.confirmed == true && match.value.length == joined.length && !nextStartsWithScheme
                    val link = TerminalLinkOccurrence(url, TerminalUrlSource.AutoDetected, ranges)
                    candidates.add(Candidate(link, ranges.take(confirmedRows), continuesOnSoftWrap))
                }
            }
            if (next == null) break
            confirmed = confirmed && next.confirmed
            if (confirmed) confirmedRows++
            start = next.start
        }
        return candidates
    }

    private data class Continuation(val start: Int, val confirmed: Boolean)

    private fun overlapsOsc8(span: TerminalLinkRange): Boolean = lines[span.row].semanticSegments.any {
        it.semanticType == SemanticType.HYPERLINK && it.startCol < span.end && span.start < it.endCol
    }

    private fun continuation(row: Int, pane: IntRange, end: Int, joined: CharSequence): Continuation? {
        val next = lines.getOrNull(row + 1) ?: return null
        val line = lines[row]
        val hasPane = pane.first > 0 || pane.last < line.cells.size - 1
        val nextBounds = bounds(row + 1, pane.first)
        if (pane != nextBounds && (hasPane || nextBounds.first > 0 || nextBounds.last < next.cells.size - 1)) return null

        val text = line.columnText
        val nextText = next.columnText
        val start = if (hasPane) {
            if (end != pane.last + 1 || !nextText[pane.first].isUrlSafe()) return null
            pane.first
        } else {
            if ((end until text.length).any { text[it] != '\u0000' && !text[it].isWhitespace() }) return null
            firstUrlSafeAfterPrefix(nextText) ?: return null
        }
        val nextEnd = urlRunEnd(nextText, start, nextBounds.last + 1)
        val run = nextText.substring(start, nextEnd)
        if (run.trimDetectedUrl().isEmpty()) return null
        if (hasPane && run.length >= 2 && run.all { it in HORIZONTAL_BORDER }) return null

        val softWrap = !hasPane && line.softWrapped && start == 0
        val independent = independentUrlAt(row + 1, start)
        if (independent != null && !softWrap && !hasPane && !QUERY_VALUE_START.containsMatchIn(joined)) return null
        val continues = hasPane || joined.last() in "/?&=#" || run[0] in "?&#" ||
            ((line.softWrapped || end == text.length) && joined.detectedUrlEnd() == joined.length)
        return if (continues) Continuation(start, softWrap) else null
    }

    private fun competesWithStandaloneUrl(candidate: Candidate): Boolean = candidate.link.ranges.drop(1).any { span ->
        matches(span.row).any { (start, _, url) ->
            start in span.start until span.end && (span !in candidate.confirmedRanges || url.hasScheme())
        }
    }

    private fun independentUrlAt(row: Int, start: Int): String? = matches(row).firstOrNull { it.first == start }?.third

    private fun matches(row: Int): List<Triple<Int, Int, String>> {
        val line = lines[row]
        val dividers = dividers(row)
        if (dividers.isEmpty()) return line.autoDetectedUrls
        return paneUrls[row] ?: buildList {
            var left = 0
            for (right in dividers + line.cells.size) {
                addAll(detectUrlsInRow(line.columnText.substring(left, right), offset = left))
                left = right + 1
            }
        }.also { paneUrls[row] = it }
    }

    private fun bounds(row: Int, col: Int): IntRange {
        val dividers = dividers(row)
        val left = dividers.lastOrNull { it < col } ?: -1
        val right = dividers.firstOrNull { it >= col } ?: lines[row].cells.size
        return left + 1 until right
    }

    private fun dividers(row: Int): List<Int> = borders[row] ?: lines[row].columnText.indices.filter { col ->
        val char = lines[row].columnText[col]
        when {
            char in VERTICAL_BORDER -> borderAt(row - 1, col, VERTICAL_BORDER) || borderAt(row + 1, col, VERTICAL_BORDER)
            char == '|' -> (-2..0).any { offset -> (0..2).all { borderAt(row + offset + it, col, "|") } }
            else -> false
        }
    }.also { borders[row] = it }

    private fun borderAt(row: Int, col: Int, chars: String): Boolean = lines.getOrNull(row)?.columnText?.getOrNull(col)?.let { it in chars } == true
}

private fun markOccupied(ranges: List<TerminalLinkRange>, occupied: MutableMap<Int, MutableList<IntRange>>) {
    for ((row, start, end) in ranges) occupied.getOrPut(row) { mutableListOf() }.add(start until end)
}

private fun urlRunEnd(text: String, start: Int, limit: Int): Int {
    var end = start
    while (end < limit && text[end].isUrlSafe()) end++
    return end
}

private fun firstUrlSafeAfterPrefix(text: String): Int? {
    for (index in text.indices) {
        val ch = text[index]
        if (ch == '\u0000' || ch.isWhitespace() || ch.isUrlPrefixDecoration()) continue
        return if (ch.isUrlSafe()) index else null
    }
    return null
}
