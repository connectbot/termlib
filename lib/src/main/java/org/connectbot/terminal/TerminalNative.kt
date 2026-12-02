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

import java.io.File
import java.nio.ByteBuffer

/**
 * Terminal emulator using libvterm via JNI.
 *
 * This class provides terminal emulation without PTY management.
 * The caller is responsible for:
 * - Creating and managing the PTY
 * - Reading data from PTY and feeding to writeInput()
 * - Handling onKeyboardInput() callback and writing to PTY
 *
 * Thread Safety:
 * - All native calls are protected by a non-reentrant mutex
 * - Callbacks MUST NOT call back into Terminal methods (will deadlock)
 * - Safe to call from multiple threads (serialized by native mutex)
 */
internal class TerminalNative(callbacks: TerminalCallbacks) : AutoCloseable {
    private var nativePtr: Long = 0
    private var callbacks: TerminalCallbacks? = callbacks
    private val lifetimeLock = Any()
    private var inNativeCall = false

    private inline fun <T> withNative(block: () -> T): T = synchronized(lifetimeLock) {
        checkNotClosed()
        check(!inNativeCall) { "Synchronous native reentry from a terminal callback is prohibited" }
        inNativeCall = true
        try {
            block()
        } finally {
            inNativeCall = false
        }
    }

    init {
        nativePtr = nativeInit(callbacks)
        if (nativePtr == 0L) {
            throw RuntimeException("Failed to initialize native terminal")
        }
    }

    /**
     * Feed input data from PTY to the terminal emulator.
     * This processes the byte stream and updates the terminal state.
     *
     * @param buffer Direct ByteBuffer containing data
     * @param length Number of bytes to read
     * @return Number of bytes consumed
     */
    fun writeInput(buffer: ByteBuffer, length: Int): Int {
        require(buffer.isDirect && length >= 0 && length <= buffer.capacity()) { "Invalid direct buffer range" }
        return withNative { nativeWriteInputBuffer(nativePtr, checkNotNull(callbacks), buffer, length) }
    }

    /**
     * Feed input data from PTY to the terminal emulator.
     * This processes the byte stream and updates the terminal state.
     *
     * @param data Byte array containing data
     * @param offset Starting offset in array
     * @param length Number of bytes to read
     * @return Number of bytes consumed
     */
    fun writeInput(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): Int {
        require(offset >= 0 && offset <= data.size && length >= 0 && length <= data.size - offset) { "Invalid input slice" }
        return withNative { nativeWriteInputArray(nativePtr, checkNotNull(callbacks), data, offset, length) }
    }

    /**
     * Resize the terminal.
     *
     * @param rows Number of rows
     * @param cols Number of columns
     * @return 0 on success
     */
    fun resize(rows: Int, cols: Int): Int {
        require(rows > 0 && cols > 0 && cols <= Int.MAX_VALUE / CellData.STRIDE && rows <= Int.MAX_VALUE / cols) {
            "Invalid terminal dimensions"
        }
        return withNative { nativeResize(nativePtr, checkNotNull(callbacks), rows, cols) }
    }

    fun dispatchScroll(row: Int, col: Int, steps: Int): Boolean = withNative { nativeDispatchScroll(nativePtr, checkNotNull(callbacks), row, col, steps) }

    /**
     * Dispatch a keyboard key event to the terminal.
     * This generates appropriate escape sequences via onKeyboardInput() callback.
     *
     * @param modifiers Bitmask: 1=Shift, 2=Alt, 4=Ctrl
     * @param key VTermKey value
     * @return true if handled
     */
    fun dispatchKey(modifiers: Int, key: Int): Boolean = withNative { nativeDispatchKey(nativePtr, checkNotNull(callbacks), modifiers, key) }

    /**
     * Dispatch a character input to the terminal.
     * This generates appropriate escape sequences via onKeyboardInput() callback.
     *
     * @param modifiers Bitmask: 1=Shift, 2=Alt, 4=Ctrl
     * @param character Unicode codepoint
     * @return true if handled
     */
    fun dispatchCharacter(modifiers: Int, character: Int): Boolean {
        require(CellData.isScalar(character)) { "Invalid Unicode code point" }
        return withNative { nativeDispatchCharacter(nativePtr, checkNotNull(callbacks), modifiers, character) }
    }

    /**
     * Fill bounded row/column requests in Kotlin-owned direct scratch.
     *
     * Fixed records return a cell count. Compact records return a payload
     * length in words and update each request with the number of cells written
     * and its payload length. The caller can resume any partially filled row.
     */
    fun getCells(buffer: ByteBuffer, requests: Int, compact: Boolean = false): Int {
        require(buffer.isDirect && !buffer.isReadOnly && buffer.capacity() >= CellData.BUFFER_BYTES)
        require(buffer.order() == java.nio.ByteOrder.nativeOrder() && requests in 0..CellData.MAX_REQUESTS)
        return withNative { nativeGetCells(nativePtr, checkNotNull(callbacks), buffer, requests, compact) }
    }

    /**
     * Set ANSI palette colors (indices 0-15).
     *
     * This configures the 16 ANSI colors used by terminal escape sequences.
     * Changing the palette triggers a full redraw with the new colors.
     *
     * @param colors IntArray of ARGB colors (must have at least 'count' elements)
     * @param count Number of colors to set (max 16, default: min(colors.size, 16))
     * @return Number of colors set, or -1 on error
     */
    fun setPaletteColors(colors: IntArray, count: Int = colors.size.coerceAtMost(16)): Int {
        require(count in 0..16) { "Can only set up to 16 ANSI palette colors" }
        require(colors.size >= count) { "Color array too small for requested count" }
        return withNative { nativeSetPaletteColors(nativePtr, checkNotNull(callbacks), colors, count) }
    }

    /**
     * Set default foreground and background colors.
     *
     * These colors are used when terminal content explicitly requests "default" color
     * (different from ANSI color 7/0). Changing default colors triggers a full redraw.
     *
     * @param foreground ARGB foreground color
     * @param background ARGB background color
     * @return 0 on success, -1 on error
     */
    fun setDefaultColors(foreground: Int, background: Int): Int = withNative { nativeSetDefaultColors(nativePtr, checkNotNull(callbacks), foreground, background) }

    /**
     * Enable or disable bold-as-bright color promotion.
     *
     * When enabled, bold text using low-intensity ANSI colors (0–7) promotes
     * to the corresponding bright palette color (8–15), matching xterm behavior.
     *
     * @param enabled true to enable bold-as-bright, false to disable
     * @return 0 on success, -1 on error
     */
    fun setBoldHighbright(enabled: Boolean): Int = withNative { nativeSetBoldHighbright(nativePtr, checkNotNull(callbacks), enabled) }

    /**
     * Close the terminal and release native resources.
     * After calling this, the Terminal instance cannot be used.
     */
    override fun close() {
        synchronized(lifetimeLock) {
            check(!inNativeCall) { "Cannot close a terminal from its native callback" }
            if (nativePtr != 0L) {
                nativeDestroy(nativePtr)
                nativePtr = 0
            }
            callbacks = null
        }
    }

    private fun checkNotClosed() {
        if (nativePtr == 0L) {
            throw IllegalStateException("Terminal has been closed")
        }
    }

    @Suppress("unused")
    protected fun finalize() {
        // Failsafe cleanup
        close()
    }

    // Native method declarations
    private external fun nativeInit(callbacks: TerminalCallbacks): Long
    private external fun nativeDestroy(ptr: Long): Int
    private external fun nativeWriteInputBuffer(ptr: Long, callbacks: TerminalCallbacks, buffer: ByteBuffer, length: Int): Int
    private external fun nativeWriteInputArray(ptr: Long, callbacks: TerminalCallbacks, data: ByteArray, offset: Int, length: Int): Int
    private external fun nativeResize(ptr: Long, callbacks: TerminalCallbacks, rows: Int, cols: Int): Int
    private external fun nativeDispatchScroll(ptr: Long, callbacks: TerminalCallbacks, row: Int, col: Int, steps: Int): Boolean
    private external fun nativeDispatchKey(ptr: Long, callbacks: TerminalCallbacks, modifiers: Int, key: Int): Boolean
    private external fun nativeDispatchCharacter(ptr: Long, callbacks: TerminalCallbacks, modifiers: Int, character: Int): Boolean
    private external fun nativePaste(ptr: Long, callbacks: TerminalCallbacks, data: ByteArray)

    fun pasteText(data: ByteArray) = withNative { nativePaste(nativePtr, checkNotNull(callbacks), data) }
    private external fun nativeGetCells(ptr: Long, callbacks: TerminalCallbacks, buffer: ByteBuffer, requests: Int, compact: Boolean): Int
    private external fun nativeSetPaletteColors(ptr: Long, callbacks: TerminalCallbacks, colors: IntArray, count: Int): Int
    private external fun nativeSetDefaultColors(ptr: Long, callbacks: TerminalCallbacks, fgColor: Int, bgColor: Int): Int
    private external fun nativeSetBoldHighbright(ptr: Long, callbacks: TerminalCallbacks, enabled: Boolean): Int

    companion object {
        private const val LIBRARY_NAME = "jni_cb_term"

        init {
            loadNativeLibrary()
        }

        private fun loadNativeLibrary() {
            try {
                System.loadLibrary(LIBRARY_NAME)
            } catch (e: UnsatisfiedLinkError) {
                if (!e.message.orEmpty().contains("already loaded in another classloader")) {
                    throw e
                }

                loadCopiedNativeLibrary(e)
            }
        }

        private fun loadCopiedNativeLibrary(cause: UnsatisfiedLinkError) {
            val mappedName = System.mapLibraryName(LIBRARY_NAME)
            val source = System.getProperty("java.library.path")
                .orEmpty()
                .split(File.pathSeparator)
                .asSequence()
                .filter { it.isNotBlank() }
                .map { File(it, mappedName) }
                .firstOrNull { it.isFile }
                ?: throw cause

            val target = File.createTempFile("${LIBRARY_NAME}-", "-$mappedName")
            target.deleteOnExit()
            source.copyTo(target, overwrite = true)
            System.load(target.absolutePath)
        }
    }
}
