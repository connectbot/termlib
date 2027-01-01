/*
 * ConnectBot Terminal
 * Copyright 2027 Kenny Root
 * SPDX-License-Identifier: Apache-2.0
 */
package org.connectbot.terminal

private const val VERTICAL_BORDER = "│┃║"

internal class TerminalPanes(private val lines: List<TerminalLine>) {
    private val borders = arrayOfNulls<List<Int>>(lines.size)

    fun bounds(row: Int, col: Int): IntRange {
        val dividers = dividers(row)
        val left = dividers.lastOrNull { it < col } ?: -1
        val right = dividers.firstOrNull { it >= col } ?: lines[row].cells.size
        return left + 1 until right
    }

    fun dividers(row: Int): List<Int> = borders[row] ?: lines[row].columnText.indices.filter { col ->
        val char = lines[row].columnText[col]
        when {
            char in VERTICAL_BORDER -> borderAt(row - 1, col, VERTICAL_BORDER) || borderAt(row + 1, col, VERTICAL_BORDER)
            char == '|' -> (-2..0).any { offset -> (0..2).all { borderAt(row + offset + it, col, "|") } }
            else -> false
        }
    }.also { borders[row] = it }

    private fun borderAt(row: Int, col: Int, chars: String): Boolean = lines.getOrNull(row)?.columnText?.getOrNull(col)?.let { it in chars } == true
}
