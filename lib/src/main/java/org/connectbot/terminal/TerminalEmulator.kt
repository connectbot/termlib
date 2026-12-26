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

import android.icu.lang.UCharacter
import android.icu.lang.UProperty
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.VisibleForTesting
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.slf4j.LoggerFactory
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine

private val logger = LoggerFactory.getLogger("org.connectbot.terminal.TerminalEmulator")

/**
 * URL discovered in terminal output.
 *
 * @property url The target URL.
 * @property source How the URL was discovered.
 */
data class TerminalUrl(
    val url: String,
    val source: TerminalUrlSource,
)

sealed class TerminalUrlSource {
    data object Osc8 : TerminalUrlSource()

    data object AutoDetected : TerminalUrlSource()
}

/**
 * Line range to scan for URLs.
 *
 * With the current terminal state model, both scopes scan primary scrollback
 * plus the visible primary screen while the primary screen is active. While the
 * alternate screen is active, both scopes scan only the alternate screen because
 * the alternate screen does not have scrollback.
 */
sealed class UrlScanScope {
    /**
     * Scan what users currently see as terminal output: primary scrollback plus
     * visible primary screen, or only the active alternate screen.
     */
    data object CurrentView : UrlScanScope()

    /**
     * Scan the currently active screen plus its scrollback, when that screen
     * has scrollback.
     */
    data object ScreenAndScrollback : UrlScanScope()
}

/**
 * Terminal emulator interface. This has no dependency on any UI framework
 * so it may be run in a Service on Android. It handles the management of
 * the terminal emulation state.
 */
sealed interface TerminalEmulator : AutoCloseable {
    /**
     * Permanently dispose this session and release its native, screen, and image state.
     * Closing is synchronous and idempotent, and does not initialize an unused terminal.
     * Stop session I/O and detach its UI before closing. A temporary UI detachment does
     * not end a session. Mutations and content queries throw [IllegalStateException]
     * after close; scalar configuration and dimensions remain readable.
     */
    override fun close()

    /** Queue pasted text in the same FIFO as keyboard/IME input, honoring bracketed paste. */
    fun pasteText(text: String)

    /** Policy controlling whether incoming inline image commands are accepted. */
    val inlineImages: InlineImages

    /** Changing policy cancels in-progress and pending image uploads. */
    fun setInlineImages(inlineImages: InlineImages)

    /** Physical cell dimensions used by image placement; defaults to 8 by 16 pixels. */
    fun setCellPixelSize(width: Int, height: Int)

    /**
     * Write data to the terminal (from PTY/transport).
     */
    fun writeInput(data: ByteArray, offset: Int = 0, length: Int = data.size - offset)

    /**
     * Write data to the terminal using ByteBuffer (more efficient for large data).
     */
    fun writeInput(buffer: ByteBuffer, length: Int)

    /**
     * Resize the terminal.
     */
    fun resize(newRows: Int, newCols: Int)

    /**
     * Dispatch a key event to the terminal.
     */
    fun dispatchKey(modifiers: Int, key: Int)

    /**
     * Dispatch a character to the terminal.
     */
    @Deprecated(
        message = "Use dispatchCharacter(modifiers, codepoint) for full Unicode code point support",
        replaceWith = ReplaceWith("dispatchCharacter(modifiers, ch.code)"),
    )
    fun dispatchCharacter(modifiers: Int, ch: Char) = dispatchCharacter(modifiers, ch.code)

    /**
     * Dispatch a character to the terminal.
     */
    fun dispatchCharacter(modifiers: Int, codepoint: Int)

    /**
     * Clears the terminal emulator screen.
     */
    fun clearScreen()

    /**
     * Set ANSI palette colors (indices 0-15).
     *
     * This configures the 16 ANSI colors used by terminal escape sequences.
     * Changing the palette triggers a full redraw with new colors.
     *
     * @param ansiColors IntArray of ARGB colors (size 16 for all ANSI colors)
     * @return Number of colors set, or -1 on error
     */
    fun setAnsiPalette(ansiColors: IntArray): Int

    /**
     * Set default terminal colors.
     *
     * These colors are used when terminal content explicitly requests
     * "default" foreground or background (different from ANSI color 7/0).
     * Changing default colors triggers a full redraw.
     *
     * @param foreground ARGB foreground color
     * @param background ARGB background color
     * @return 0 on success, -1 on error
     */
    fun setDefaultColors(foreground: Int, background: Int): Int

    /**
     * Apply a complete color scheme to the terminal.
     *
     * Convenience method that sets both ANSI palette and default colors
     * from a color scheme. This is the recommended way to apply themes.
     *
     * @param ansiColors IntArray of 16 ARGB colors for ANSI palette
     * @param defaultForeground ARGB color for default foreground
     * @param defaultBackground ARGB color for default background
     */
    fun applyColorScheme(
        ansiColors: IntArray,
        defaultForeground: Int,
        defaultBackground: Int,
    )

    val dimensions: TerminalDimensions

    /**
     * Whether plain-text URL auto-detection is enabled.
     *
     * When true, hyperlink hit-testing continuously scans visible line text for URLs
     * in addition to OSC 8 hyperlink segments. When false, hit-testing only uses OSC 8
     * segments. This does not affect [getUrls], which always performs an explicit
     * one-shot scan when called.
     */
    val autoDetectUrls: Boolean

    /**
     * Whether bold text using low-intensity ANSI colors (0–7) promotes to the
     * corresponding bright palette color (8–15), matching xterm's boldColors behavior.
     */
    val boldAsBright: Boolean

    /**
     * Get the text output of the last completed command.
     *
     * Uses OSC 133 semantic segments to find the boundaries of the most recent
     * completed command output. Requires shell integration (OSC 133) to be
     * enabled in the user's shell.
     *
     * @return The command output text, or null if no completed command is found
     */
    fun getLastCommandOutput(): String?

    /**
     * Extract URLs from terminal output.
     *
     * This always performs explicit OSC 8 and plain-text regex URL extraction,
     * independent of [autoDetectUrls]. Plain-text extraction can return
     * overlapping destinations when adjacent rows could contain standalone
     * URLs or a single continued URL.
     *
     * Primary-screen scans include scrollback before visible screen lines.
     * While the alternate screen is active, primary scrollback is not scanned.
     */
    fun getUrls(scope: UrlScanScope = UrlScanScope.CurrentView): List<TerminalUrl>
}

internal const val DEFAULT_SCROLLBACK_LINES = 1000

class TerminalEmulatorFactory {
    companion object {
        /**
         * Creates the default implementation of TerminalEmulator.
         *
         * @param looper The Looper to use for callback handling (typically main looper)
         * @param initialRows Initial number of rows
         * @param initialCols Initial number of columns
         * @param defaultForeground Default foreground color
         * @param defaultBackground Default background color
         * @param onKeyboardInput Callback for keyboard output (to write to PTY)
         * @param onBell Optional callback for terminal bell
         * @param onResize Optional callback for terminal resize
         * @param onClipboardCopy Optional callback for OSC 52 clipboard copy operations.
         *                        The callback receives the decoded text to copy.
         * @param onProgressChange Optional callback for OSC 9;4 progress reporting.
         *                         The callback receives the progress state and percentage (0-100).
         * @param autoDetectUrls Whether to continuously scan visible terminal line text for
         *                       plain-text URLs and expose them via hit-testing as a fallback
         *                       when no OSC 8 hyperlink covers the column. Defaults to false.
         *                       [TerminalEmulator.getUrls] always performs its own one-shot
         *                       regex URL scan regardless of this setting.
         * @param boldAsBright Whether bold text using low-intensity ANSI colors (0–7) promotes to
         *                     the corresponding bright palette color (8–15), matching xterm's
         *                     default boldColors behavior. Defaults to true.
         * @param inlineImages Policy for accepting iTerm2 and Kitty inline images. Defaults to off.
         * @param maxScrollbackLines Maximum retained history rows. Zero disables scrollback.
         * @param cursorStyle Default cursor appearance. Applications can override it with escape sequences.
         */
        @OptIn(ExperimentalVersionOverloading::class)
        fun create(
            looper: Looper = Looper.getMainLooper(),
            initialRows: Int = 24,
            initialCols: Int = 80,
            defaultForeground: Color = Color.White,
            defaultBackground: Color = Color.Black,
            onKeyboardInput: (ByteArray) -> Unit = {},
            onBell: (() -> Unit)? = null,
            onResize: ((TerminalDimensions) -> Unit)? = null,
            onClipboardCopy: ((String) -> Unit)? = null,
            onProgressChange: ((ProgressState, Int) -> Unit)? = null,
            autoDetectUrls: Boolean = false,
            boldAsBright: Boolean = true,
            inlineImages: InlineImages = InlineImages.Off,
            @IntroducedAt("0.4.1") maxScrollbackLines: Int = DEFAULT_SCROLLBACK_LINES,
            @IntroducedAt("0.4.1") cursorStyle: CursorStyle = CursorStyle(),
        ): TerminalEmulator = TerminalEmulatorImpl(
            looper = looper,
            initialRows = initialRows,
            initialCols = initialCols,
            defaultForeground = defaultForeground,
            defaultBackground = defaultBackground,
            onKeyboardInput = onKeyboardInput,
            onBell = onBell,
            onResize = onResize,
            onClipboardCopy = onClipboardCopy,
            onProgressChange = onProgressChange,
            autoDetectUrls = autoDetectUrls,
            boldAsBright = boldAsBright,
            inlineImages = inlineImages,
            maxScrollbackLines = maxScrollbackLines,
            cursorStyle = cursorStyle,
        )
    }
}

/**
 * Service-compatible terminal state manager.
 *
 * This class manages terminal state independently of the UI layer, making it
 * suitable for running in a background Android Service. It wraps the native
 * Terminal implementation and exposes state changes via StateFlow.
 *
 * Key features:
 * - No Compose dependencies (can run in background Service)
 * - Thread-safe callback handling with proper synchronization
 * - Snapshot-based state emission via StateFlow
 * - Accumulates damage and escapes native mutex before processing
 *
 * Threading model:
 * - JNI callbacks run on native thread and accumulate damage
 * - Handler posts to specified Looper to escape native mutex
 * - Snapshot building runs on a background dispatcher, coalescing pending damage
 * - Compose applies the latest snapshot on its frame clock and never takes backend locks
 * - Compose keyboard/IME and pasteText share a per-terminal FIFO; callbacks use the Handler
 * - StateFlow emission is thread-safe
 *
 * @param looper The Looper to use for callback handling (typically main looper)
 * @param initialRows Initial number of rows
 * @param initialCols Initial number of columns
 * @param defaultForeground Default foreground color
 * @param defaultBackground Default background color
 * @param onKeyboardInput Callback for keyboard output (to write to PTY)
 * @param onBell Optional callback for terminal bell
 * @param onResize Optional callback for terminal resize
 * @param onClipboardCopy Optional callback for OSC 52 clipboard copy operations
 * @param onProgressChange Optional callback for OSC 9;4 progress reporting
 */
internal class TerminalEmulatorImpl(
    private val looper: Looper = Looper.getMainLooper(),
    initialRows: Int = 24,
    initialCols: Int = 80,
    defaultForeground: Color = Color.White,
    defaultBackground: Color = Color.Black,
    private var onKeyboardInput: (ByteArray) -> Unit = {},
    private var onBell: (() -> Unit)? = null,
    private var onResize: ((TerminalDimensions) -> Unit)? = null,
    private var onClipboardCopy: ((String) -> Unit)? = null,
    private var onProgressChange: ((ProgressState, Int) -> Unit)? = null,
    override val autoDetectUrls: Boolean = false,
    override val boldAsBright: Boolean = true,
    inlineImages: InlineImages = InlineImages.Off,
    maxScrollbackLines: Int = DEFAULT_SCROLLBACK_LINES,
    private val cursorStyle: CursorStyle = CursorStyle(),
) : TerminalEmulator,
    TerminalCallbacks {

    init {
        require(maxScrollbackLines >= 0) { "maxScrollbackLines must be non-negative" }
    }

    // Handler for escaping native mutex
    private val handler = Handler(looper)
    private val callbackToken = Any()

    @Volatile private var closed = false

    private fun checkNotClosed() = check(!closed) { "Terminal has been closed" }

    // Token cancellation excludes image drawable teardown on the same Handler.
    private inline fun postCallback(crossinline action: () -> Unit) {
        synchronized(damageLock) {
            if (closed) return
            handler.postAtTime({ if (!closed) action() }, callbackToken, SystemClock.uptimeMillis())
        }
    }

    internal fun enqueueCommand(action: () -> Unit) {
        checkNotClosed()
        commands.execute {
            synchronized(damageLock) {
                if (!closed) action()
            }
        }
    }
    internal val commands = TerminalDispatcher()
    private var outputBatch: ByteArrayOutputStream? = null

    internal fun batchOutput(action: () -> Unit) = synchronized(damageLock) {
        checkNotClosed()
        check(outputBatch == null)
        val batch = ByteArrayOutputStream(4096)
        outputBatch = batch
        try {
            action()
        } finally {
            outputBatch = null
            if (batch.size() > 0) {
                val data = batch.toByteArray()
                postCallback { onKeyboardInput.invoke(data) }
            }
        }
    }

    private fun limits(policy: InlineImages): InlineImageLimits = when (policy) {
        InlineImages.Off -> InlineImageLimits()
        is InlineImages.On -> policy.limits
        is InlineImages.Ask -> policy.limits
    }

    internal val imageStore = InlineImageStore(limits(inlineImages), handler, maxScrollbackLines).apply {
        rows = initialRows
        cols = initialCols
    }
    private val imageProtocol = InlineImageProtocol(imageStore, { onKeyboardInput(it) }, { payload, row, col -> onOscSequence(1337, payload, row, col) }).apply {
        enabled = inlineImages !is InlineImages.Off
        consentGate = createConsentGate(inlineImages)
    }

    @Volatile private var imagePolicy: InlineImages = inlineImages

    override val inlineImages: InlineImages get() = imagePolicy

    override fun setInlineImages(inlineImages: InlineImages): Unit = synchronized(damageLock) {
        checkNotClosed()
        val oldLimits = imageStore.limits
        imageProtocol.consentGate?.reset()
        imageProtocol.reset()
        imagePolicy = inlineImages
        imageProtocol.enabled = inlineImages !is InlineImages.Off
        imageStore.limits = limits(inlineImages)
        imageProtocol.consentGate = createConsentGate(inlineImages)
        if (inlineImages is InlineImages.Off || oldLimits != imageStore.limits) imageStore.clear()
        propertyChanged = true
        requestProcessPendingUpdatesLocked()
    }

    private fun createConsentGate(policy: InlineImages): InlineImageConsentGate? {
        if (policy !is InlineImages.Ask) return null
        return InlineImageConsentGate(policy.limits.maxImages) { request, completion ->
            postCallback {
                policy.confirm.startCoroutine(
                    request,
                    object : Continuation<Boolean> {
                        override val context = EmptyCoroutineContext
                        override fun resumeWith(result: Result<Boolean>) {
                            commands.execute {
                                synchronized(damageLock) {
                                    if (closed) return@synchronized
                                    synchronized(imageStore) { completion(result.getOrDefault(false)) }
                                    propertyChanged = true
                                    requestProcessPendingUpdatesLocked()
                                }
                            }
                        }
                    },
                )
            }
        }
    }

    override fun setCellPixelSize(width: Int, height: Int): Unit = synchronized(damageLock) {
        checkNotClosed()
        require(width > 0 && height > 0)
        imageStore.updateCellSize(width, height)
        propertyChanged = true
        requestProcessPendingUpdatesLocked()
    }

    override fun onImageFragment(kitty: Boolean, data: ByteArray, initial: Boolean, final: Boolean, row: Int, col: Int): Long = synchronized(damageLock) {
        val result = synchronized(imageStore) {
            imageProtocol.accept(kitty, data, initial, final, row, col)
        }
        propertyChanged = true
        requestProcessPendingUpdatesLocked()
        result
    }

    override fun onImageEdit(kind: Int, top: Int, bottom: Int, left: Int, right: Int, downward: Int, rightward: Int) {
        synchronized(damageLock) {
            when (kind) {
                0 -> imageStore.edit(TermRect(top, bottom, left, right))
                1 -> imageStore.scroll(TermRect(top, bottom, left, right), downward, rightward)
                2 -> imageStore.clearScreen()
                3 -> imageStore.resizeImages(top != 0, downward, bottom, left)
                4 -> imageProtocol.reset()
            }
        }
    }

    override fun onImageQuery(query: Int) {
        val response = when (query) {
            14 -> "\u001b[4;${imageStore.rows.toLong() * imageStore.cellHeight};${imageStore.cols.toLong() * imageStore.cellWidth}t"
            16 -> "\u001b[6;${imageStore.cellHeight};${imageStore.cellWidth}t"
            18 -> "\u001b[8;${imageStore.rows};${imageStore.cols}t"
            else -> return
        }
        onKeyboardInput(response.toByteArray(Charsets.US_ASCII))
    }

    // Default colors (can be updated via setDefaultColors)
    private var currentDefaultForeground: Color = defaultForeground
    private var currentDefaultBackground: Color = defaultBackground

    // Session lock: emulator operations -> native lifetime lock -> native mutex.
    // Synchronous JNI callbacks may reenter this monitor, never native methods.
    // MUST be initialized before terminalNative.
    private val damageLock = Any()
    private val pendingDamageRegions = mutableListOf<DamageRegion>()
    private val snapshotTask = Runnable { processScheduledUpdates() }
    private var damagePosted = false
    private var nextSnapshotNanos = System.nanoTime()
    private var cursorMoved = false
    private var propertyChanged = false

    // Pending semantic segments to apply during processPendingUpdates
    private val pendingSemanticSegments = mutableListOf<PendingSemanticSegment>()
    private val movedSegmentRows = mutableSetOf<Int>()
    private val semanticSegmentTexts = mutableMapOf<SemanticSegmentKey, String>()

    // StateFlow for reactive state propagation
    private val _snapshot = MutableStateFlow(
        TerminalSnapshot.empty(initialRows, initialCols, currentDefaultForeground, currentDefaultBackground).copy(
            cursorBlink = cursorStyle.blink,
            cursorShape = cursorStyle.shape,
            cursorColor = cursorStyle.color,
        ),
    )
    internal val snapshot: StateFlow<TerminalSnapshot> = _snapshot.asStateFlow()

    // Sequence number for ordering snapshots
    private var sequenceNumber = 0L

    private var accessibilityReaders = 0
    private var outputJournal: TerminalOutputJournal? = null

    internal fun observeAccessibleOutput(): Unit = synchronized(damageLock) {
        if (accessibilityReaders++ == 0) outputJournal = TerminalOutputJournal(_snapshot.value)
    }

    internal fun stopObservingAccessibleOutput(): Unit = synchronized(damageLock) {
        if (accessibilityReaders > 0 && --accessibilityReaders == 0) outputJournal = null
    }

    internal fun drainAccessibleOutput(): TerminalOutputBatch? = synchronized(damageLock) { outputJournal?.drain() }

    // Terminal dimensions
    override val dimensions: TerminalDimensions
        get() = publishedDimensions

    @Volatile private var rows = initialRows

    @Volatile private var cols = initialCols

    @Volatile private var publishedDimensions = TerminalDimensions(initialRows, initialCols)

    // Cursor state
    private var cursorRow = 0
    private var cursorCol = 0
    private var cursorVisible = true
    private var cursorShape = cursorStyle.shape
    private var cursorBlink = cursorStyle.blink
    private var cursorColor = cursorStyle.color

    // Terminal properties
    private var terminalTitle = ""

    @Volatile private var isAltScreenActive = false

    private val scrollback = ScrollbackHistory(limit = maxScrollbackLines)

    // Fixed-capacity direct scratch, independent of screen dimensions.
    private val screenTransfer = ScreenTransfer()
    private var transferRanges = IntArray(initialRows * 2)
    internal val transferCalls: Long get() = screenTransfer.calls
    internal val transferBytes: Long get() = screenTransfer.bytes

    // Current screen lines cache
    private var currentLines = MutableList(initialRows) { row ->
        TerminalLine.empty(row, initialCols, currentDefaultForeground, currentDefaultBackground)
    }

    // Native terminal instance - MUST be initialized AFTER damageLock and other state
    private val terminalNativeDelegate = lazy {
        checkNotClosed()
        val native = TerminalNative(this, cursorStyle)
        try {
            native.apply {
                resize(initialRows, initialCols)
                if (setBoldHighbright(boldAsBright) != 0) {
                    logger.error("Failed to set boldAsBright=$boldAsBright")
                }
            }
        } catch (failure: Throwable) {
            native.close()
            throw failure
        }
    }
    private val terminalNative by terminalNativeDelegate

    override fun close(): Unit = synchronized(damageLock) {
        if (closed) return@synchronized
        // TerminalNative rejects synchronous close from a JNI callback before
        // we mark the emulator closed or discard any of its state.
        if (terminalNativeDelegate.isInitialized()) terminalNative.close()
        closed = true
        handler.removeCallbacksAndMessages(callbackToken)
        imageProtocol.enabled = false
        imageProtocol.consentGate?.reset()
        imageProtocol.consentGate = null
        imageProtocol.reset()
        imagePolicy = InlineImages.Off
        imageStore.close()
        scrollback.clear()
        currentLines.clear()
        pendingScrollback = null
        scrollbackCellBuffer = null
        scrollbackWords = null
        scrollbackRecords = null
        screenTransfer.close()
        pendingDamageRegions.clear()
        pendingSemanticSegments.clear()
        movedSegmentRows.clear()
        semanticSegmentTexts.clear()
        transferRanges = IntArray(0)
        textDecoder.reset()
        oscParser.reset()
        terminalTitle = ""
        outputBatch = null
        onKeyboardInput = {}
        onBell = null
        onResize = null
        onClipboardCopy = null
        onProgressChange = null
        _snapshot.value = TerminalSnapshot.empty(0, 0).copy(cursorVisible = false, cursorBlink = false, sequenceNumber = ++sequenceNumber)
    }

    // Parser for OSC sequences
    private val oscParser = OscParser()

    // ================================================================================
    // Public API
    // ================================================================================

    /**
     * Write data to the terminal (from PTY/transport).
     */
    override fun writeInput(data: ByteArray, offset: Int, length: Int): Unit = synchronized(damageLock) {
        checkNotClosed()
        terminalNative.writeInput(data, offset, length)
    }

    /**
     * Write data to the terminal using ByteBuffer (more efficient for large data).
     */
    override fun writeInput(buffer: ByteBuffer, length: Int): Unit = synchronized(damageLock) {
        checkNotClosed()
        terminalNative.writeInput(buffer, length)
    }

    /**
     * Resize the terminal.
     */
    override fun resize(newRows: Int, newCols: Int) {
        resize(
            newRows = newRows,
            newCols = newCols,
            widthPixels = newCols * imageStore.cellWidth,
            heightPixels = newRows * imageStore.cellHeight,
        )
    }

    /** Resize using the physical viewport measured by the Compose terminal. */
    internal fun resize(newRows: Int, newCols: Int, widthPixels: Int, heightPixels: Int): Unit = synchronized(damageLock) {
        checkNotClosed()
        require(newRows > 0 && newCols > 0) { "Terminal dimensions must be positive" }
        require(widthPixels > 0 && heightPixels > 0) { "Terminal pixel dimensions must be positive" }
        imageStore.rows = newRows
        imageStore.cols = newCols
        val resized = TerminalDimensions(newRows, newCols, widthPixels, heightPixels)
        val charactersChanged = newRows != rows || newCols != cols
        if (!charactersChanged && resized == publishedDimensions) return@synchronized

        if (charactersChanged) {
            terminalNative.resize(newRows, newCols)
            rows = newRows
            cols = newCols

            // Retain existing immutable rows until the first complete resized snapshot.
            // New rows have no content yet; retrieval fills them without an empty screen.
            currentLines = MutableList(newRows) { row ->
                currentLines.getOrNull(row) ?: TerminalLine.empty(row, 0)
            }
            transferRanges = IntArray(newRows * 2)
            semanticSegmentTexts.keys.removeAll { it.row >= newRows }

            // Rebuild all lines after resize
            invalidateDisplay()
        }
        publishedDimensions = resized

        // Resize callback - post to handler to avoid blocking native thread
        postCallback { onResize?.invoke(resized) }
    }

    /**
     * Dispatch a key event to the terminal.
     */
    override fun dispatchKey(modifiers: Int, key: Int) {
        checkNotClosed()
        commands.call {
            synchronized(damageLock) {
                checkNotClosed()
                terminalNative.dispatchKey(modifiers, key)
            }
        }
    }

    /**
     * Dispatch a character to the terminal.
     */
    override fun dispatchCharacter(modifiers: Int, codepoint: Int) {
        checkNotClosed()
        commands.call {
            synchronized(damageLock) {
                checkNotClosed()
                terminalNative.dispatchCharacter(modifiers, codepoint)
            }
        }
    }

    override fun pasteText(text: String) {
        enqueueCommand {
            batchOutput {
                terminalNative.pasteText(text.toByteArray(Charsets.UTF_8))
            }
        }
    }

    /**
     * Clears the terminal emulator screen.
     */
    override fun clearScreen() = writeInput("\u001B[2J\u001B[H".toByteArray())

    /**
     * Get the text output of the last completed command.
     */
    override fun getLastCommandOutput(): String? {
        checkNotClosed()
        val currentSnapshot = _snapshot.value
        val allLines = currentSnapshot.scrollback + currentSnapshot.lines
        return getLastCommandOutput(allLines)
    }

    override fun getUrls(scope: UrlScanScope): List<TerminalUrl> {
        checkNotClosed()
        val currentSnapshot = _snapshot.value
        val altScreenActive = currentSnapshot.alternateScreen
        return extractUrls(currentSnapshot.linesForUrlScan(scope, altScreenActive))
    }

    /**
     * Set ANSI palette colors (indices 0-15).
     *
     * This configures the 16 ANSI colors used by terminal escape sequences.
     * Changing the palette triggers a full redraw with new colors.
     *
     * @param ansiColors IntArray of ARGB colors (size 16 for all ANSI colors)
     * @return Number of colors set, or -1 on error
     */
    override fun setAnsiPalette(ansiColors: IntArray): Int = synchronized(damageLock) {
        checkNotClosed()
        require(ansiColors.size >= 16) {
            "ANSI palette must contain 16 colors"
        }
        val result = terminalNative.setPaletteColors(ansiColors, 16)
        invalidateDisplay()
        result
    }

    /**
     * Set default terminal colors.
     *
     * These colors are used when terminal content explicitly requests
     * "default" foreground or background (different from ANSI color 7/0).
     * Changing default colors triggers a full redraw.
     *
     * @param foreground ARGB foreground color
     * @param background ARGB background color
     * @return 0 on success, -1 on error
     */
    override fun setDefaultColors(foreground: Int, background: Int): Int = synchronized(damageLock) {
        checkNotClosed()
        synchronized(damageLock) {
            currentDefaultForeground = Color(foreground)
            currentDefaultBackground = Color(background)
        }
        val result = terminalNative.setDefaultColors(foreground, background)
        invalidateDisplay()
        result
    }

    /**
     * Apply a complete color scheme to the terminal.
     *
     * Convenience method that sets both ANSI palette and default colors
     * from a color scheme. This is the recommended way to apply themes.
     *
     * @param ansiColors IntArray of 16 ARGB colors for ANSI palette
     * @param defaultForeground ARGB color for default foreground
     * @param defaultBackground ARGB color for default background
     */
    override fun applyColorScheme(
        ansiColors: IntArray,
        defaultForeground: Int,
        defaultBackground: Int,
    ) {
        require(ansiColors.size >= 16) {
            "Color scheme must provide 16 ANSI colors"
        }

        setAnsiPalette(ansiColors)
        setDefaultColors(defaultForeground, defaultBackground)
    }

    // ================================================================================
    // TerminalCallbacks implementation
    // ================================================================================

    override fun damage(startRow: Int, endRow: Int, startCol: Int, endCol: Int): Int {
        synchronized(damageLock) {
            addDamageRegion(startRow, endRow, startCol, endCol)
            requestProcessPendingUpdatesLocked()
        }
        return 0
    }

    override fun moverect(dest: TermRect, src: TermRect): Int {
        // Treat moverect as display damage on the destination. Semantic segments
        // and the cached cells move with the native screen. libvterm invokes
        // sb_pushline before moverect, so the scrollback callback cannot infer
        // this region without using stale information from the previous scroll.
        synchronized(damageLock) {
            outputJournal?.move(dest, src, cols)
            if (
                dest.startCol == 0 && src.startCol == 0 &&
                dest.endCol == cols && src.endCol == cols &&
                dest.endRow - dest.startRow == src.endRow - src.startRow
            ) {
                val count = dest.endRow - dest.startRow
                val offsets = if (dest.startRow > src.startRow) count - 1 downTo 0 else 0 until count
                for (offset in offsets) {
                    val destRow = dest.startRow + offset
                    val srcRow = src.startRow + offset
                    if (destRow in currentLines.indices && srcRow in currentLines.indices) {
                        // Publish the new row number when its cells are reconciled.
                        currentLines[destRow] = currentLines[srcRow]
                        // Another run may be printed on the vacated row before
                        // the snapshot worker sees the accompanying erase.
                        if (srcRow !in dest.startRow until dest.endRow && currentLines[srcRow].semanticSegments.isNotEmpty()) {
                            currentLines[srcRow] = currentLines[srcRow].copy(semanticSegments = emptyList())
                        }
                    }
                }

                // Pending ranges use the same coordinates as currentLines.
                // Move them too, or a later write can inherit a stale target.
                for (index in pendingSemanticSegments.indices.reversed()) {
                    val segment = pendingSemanticSegments[index]
                    if (segment.row in src.startRow until src.endRow) {
                        pendingSemanticSegments[index] = segment.copy(row = segment.row + dest.startRow - src.startRow)
                    } else if (segment.row in dest.startRow until dest.endRow) {
                        pendingSemanticSegments.removeAt(index)
                    }
                }

                if (semanticSegmentTexts.isNotEmpty()) {
                    val movedTexts = semanticSegmentTexts.entries.mapNotNull { (key, value) ->
                        if (key.row !in src.startRow until src.endRow) return@mapNotNull null
                        val destRow = dest.startRow + key.row - src.startRow
                        if (destRow !in dest.startRow until dest.endRow) null else key.copy(row = destRow) to value
                    }
                    semanticSegmentTexts.keys.removeAll { it.row in dest.startRow until dest.endRow || it.row in src.startRow until src.endRow }
                    semanticSegmentTexts.putAll(movedTexts)
                }
            }
            for (row in dest.startRow until dest.endRow) {
                movedSegmentRows.add(row)
            }
            addDamageRegion(dest.startRow, dest.endRow, dest.startCol, dest.endCol, preserveSegments = true)
            requestProcessPendingUpdatesLocked()
        }
        return 0
    }

    override fun moveCursor(pos: CursorPosition, oldPos: CursorPosition, visible: Boolean): Int = moveCursor(pos.row, pos.col, oldPos.row, oldPos.col, visible)

    override fun moveCursor(row: Int, col: Int, oldRow: Int, oldCol: Int, visible: Boolean): Int {
        synchronized(damageLock) {
            cursorRow = row
            cursorCol = col
            cursorVisible = visible
            cursorMoved = true
            requestProcessPendingUpdatesLocked()
        }
        return 0
    }

    override fun setTermProp(prop: Int, value: TerminalProperty): Int {
        synchronized(damageLock) {
            when (value) {
                is TerminalProperty.StringValue -> {
                    // Property 4 is VTERM_PROP_TITLE.
                    if (prop == 4) {
                        terminalTitle = value.value
                        propertyChanged = true
                    }
                }

                is TerminalProperty.BoolValue -> {
                    when (prop) {
                        // Property 1 is VTERM_PROP_CURSORVISIBLE (from vterm.h line 254)
                        1 -> {
                            cursorVisible = value.value
                            propertyChanged = true
                        }

                        // Property 2 is VTERM_PROP_CURSORBLINK (from vterm.h line 255)
                        2 -> {
                            cursorBlink = value.value
                            propertyChanged = true
                        }

                        // Property 3 is VTERM_PROP_ALTSCREEN (from vterm.h line 256)
                        3 -> {
                            imageStore.switchScreen(value.value)
                            isAltScreenActive = value.value
                            propertyChanged = true
                        }
                    }
                }

                is TerminalProperty.IntValue -> {
                    // Property 7 is VTERM_PROP_CURSORSHAPE.
                    if (prop == 7) {
                        cursorShape = CursorShape.entries.firstOrNull { it.nativeValue == value.value } ?: cursorStyle.shape
                        propertyChanged = true
                    }
                }

                else -> {
                    // Other properties not handled
                }
            }
            if (propertyChanged) {
                requestProcessPendingUpdatesLocked()
            }
        }
        return 0
    }

    override fun bell(): Int {
        // Bell callback - post to handler to avoid blocking native thread
        postCallback {
            onBell?.invoke()
        }
        return 0
    }

    private var scrollbackCellBuffer: ByteBuffer? = CellData.buffer()
    private var scrollbackWords = scrollbackCellBuffer?.asIntBuffer()
    private var scrollbackRecords: IntArray? = null
    private var pendingScrollback: PackedCells.Builder? = null

    override fun cellBuffer(): ByteBuffer = checkNotNull(scrollbackCellBuffer)

    override fun pushScrollbackLine(cols: Int, start: Int, count: Int, wordCount: Int, cells: ByteBuffer, softWrapped: Boolean): Int {
        if (start == 0) pendingScrollback = PackedCells.Builder(cols)
        val builder = checkNotNull(pendingScrollback)
        val words = checkNotNull(scrollbackWords)
        check(wordCount in 1..words.capacity())
        val records = scrollbackRecords?.takeIf { it.size >= wordCount }
            ?: IntArray(wordCount).also { scrollbackRecords = it }
        words.position(0)
        words.get(records, 0, wordCount)
        builder.read(records, 0, count)
        if (start + count < cols) return 0
        val cellList = builder.build()
        pendingScrollback = null

        synchronized(damageLock) {
            // FIRST: Preserve semantic segments from line 0 (the line being scrolled out)
            // This must happen BEFORE we shift segments, since moverect was already called
            val line0Segments = if (currentLines.isNotEmpty()) {
                currentLines[0].semanticSegments
            } else {
                emptyList()
            }

            val line = TerminalLine(row = -1, cells = cellList, softWrapped = softWrapped, semanticSegments = line0Segments)

            outputJournal?.push(line)
            scrollback.append(line)

            propertyChanged = true
            requestProcessPendingUpdatesLocked()
        }
        return 0
    }

    override fun clearScrollback(): Int {
        synchronized(damageLock) {
            imageStore.trimHistory(0)
            scrollback.clear()
            propertyChanged = true
            requestProcessPendingUpdatesLocked()
        }
        return 0
    }

    override fun popScrollbackLine(cols: Int, start: Int, count: Int, cells: ByteBuffer): Int {
        synchronized(damageLock) {
            val line = scrollback.lastOrNull() ?: return 0
            CellData.writeRange(cells, start, count, line.cells, currentDefaultForeground, currentDefaultBackground)
            // A narrower restore must not leave a dangling wide cell at the edge.
            if (start + count == cols && cols <= line.cells.size && cols > 0 && line.cells.width(cols - 1) == 2) {
                for (slot in 0 until CellData.CODE_POINTS) cells.putInt((count - 1) * CellData.BYTES + slot * 4, 0)
                cells.putInt((count - 1) * CellData.BYTES, 32)
                cells.putInt((count - 1) * CellData.BYTES + 24, 1)
            }
            if (start + count < cols) return 1
            scrollback.removeLast()

            propertyChanged = true
            requestProcessPendingUpdatesLocked()
        }
        return 1
    }

    override fun onKeyboardInput(data: ByteArray): Int {
        outputBatch?.let { batch ->
            batch.write(data)
            if (batch.size() >= 16 * 1024) {
                val chunk = batch.toByteArray()
                batch.reset()
                postCallback { onKeyboardInput.invoke(chunk) }
            }
            return 0
        }
        // Keyboard output callback - post to handler
        postCallback {
            onKeyboardInput.invoke(data)
        }
        return 0
    }

    private val textDecoder = TerminalTextDecoder()

    override fun onTextFragment(
        kind: Int,
        command: Int,
        data: ByteArray,
        initial: Boolean,
        final: Boolean,
        cursorRow: Int,
        cursorCol: Int,
    ): Int {
        val payload = textDecoder.accept(kind, command, data, initial, final) ?: return 1
        return when (kind) {
            TerminalTextDecoder.PROPERTY -> setTermProp(command, TerminalProperty.StringValue(payload))
            TerminalTextDecoder.CLIPBOARD -> if (payload.isEmpty()) 1 else onOscSequence(52, "c;$payload", 0, 0)
            else -> onOscSequence(command, payload, cursorRow, cursorCol)
        }
    }

    override fun onHyperlinkCells(row: Int, start: Int, end: Int) {
        val segment = oscParser.hyperlinkCells(row, start, end) ?: return
        addSemanticSegment(segment)
    }

    private fun onOscSequence(command: Int, payload: String, cursorRow: Int, cursorCol: Int): Int {
        // Use the native cursor position from libvterm for OSC sequence processing
        val actions = synchronized(damageLock) {
            oscParser.parse(command, payload, cursorRow, cursorCol, cols)
        }

        synchronized(damageLock) {
            for (action in actions) {
                when (action) {
                    is OscParser.Action.AddSegment -> addSemanticSegment(action)

                    is OscParser.Action.SetCursorShape -> {
                        cursorShape = action.shape
                        propertyChanged = true
                        requestProcessPendingUpdatesLocked()
                    }

                    is OscParser.Action.SetCursorColor -> {
                        cursorColor = action.color ?: cursorStyle.color
                        propertyChanged = true
                        requestProcessPendingUpdatesLocked()
                    }

                    is OscParser.Action.ClipboardCopy -> {
                        // Post clipboard copy to handler thread to avoid blocking native callback
                        postCallback {
                            onClipboardCopy?.invoke(action.data)
                        }
                    }

                    is OscParser.Action.SetProgress -> {
                        // Post progress change to handler thread to avoid blocking native callback
                        postCallback {
                            onProgressChange?.invoke(action.state, action.progress)
                        }
                    }
                }
            }
        }
        return if (command == 8 && oscParser.activeHyperlinkUrl != null) 2 else 1
    }

    /**
     * Apply a semantic segment immediately to the current line.
     * Segments are applied immediately so they can be properly shifted during scroll.
     */
    private fun addSemanticSegment(action: OscParser.Action.AddSegment) {
        val (row, startCol, endCol, semanticType, metadata, promptId) = action
        synchronized(damageLock) {
            if (semanticType == SemanticType.COMMAND_FINISHED) outputJournal?.complete(promptId, metadata)
            // Apply immediately to currentLines so segments are shifted correctly during scroll
            if (row < 0 || row >= currentLines.size) {
                return
            }

            val line = currentLines[row]
            val newSegment = SemanticSegment(
                startCol = startCol,
                endCol = endCol,
                semanticType = semanticType,
                metadata = metadata,
                promptId = promptId,
                hyperlinkOccurrence = action.hyperlinkOccurrence,
            )

            val updatedSegments = (line.semanticSegments + newSegment).sortedBy { it.startCol }
            currentLines[row] = line.copy(semanticSegments = updatedSegments)
            pendingSemanticSegments.add(PendingSemanticSegment(row, newSegment))

            // Mark for update so processPendingUpdates runs
            propertyChanged = true
            requestProcessPendingUpdatesLocked()
        }
    }

    // ================================================================================
    // Internal snapshot building
    // ================================================================================

    /**
     * Process pending updates and emit new snapshot.
     * This runs on the snapshot dispatcher, NOT in the JNI callback or on the UI thread.
     */
    @VisibleForTesting
    fun processPendingUpdates(): Unit = synchronized(damageLock) {
        processPendingUpdatesLocked()
    }

    private fun processPendingUpdatesLocked() {
        if (closed) return
        val damageRegions = pendingDamageRegions.toList()
        pendingDamageRegions.clear()
        val movedRows = movedSegmentRows.toSet()
        movedSegmentRows.clear()
        val needsUpdate = damageRegions.isNotEmpty() || cursorMoved || propertyChanged
        cursorMoved = false
        propertyChanged = false
        if (!needsUpdate) return

        // One range per row and one immutable replacement per changed row.
        for (row in 0 until rows) {
            transferRanges[row * 2] = cols
            transferRanges[row * 2 + 1] = 0
        }
        for (region in damageRegions) {
            for (row in region.startRow.coerceIn(0, rows) until region.endRow.coerceIn(0, rows)) {
                val previous = currentLines[row].cells
                var start = (region.startCol - 1).coerceIn(0, cols)
                var end = (region.endCol + 1).coerceIn(start, cols)
                if (previous.size != cols) {
                    start = 0
                    end = cols
                } else {
                    if (start > 0 && start < cols && previous.width(start) == 0) start--
                    if (end < cols && previous.width(end) == 0) end++
                }
                transferRanges[row * 2] = minOf(transferRanges[row * 2], start)
                transferRanges[row * 2 + 1] = maxOf(transferRanges[row * 2 + 1], end)
            }
        }
        var builder: PackedCells.Builder? = null
        val tracing = android.os.Build.VERSION.SDK_INT >= 29 && android.os.Trace.isEnabled()
        if (tracing) android.os.Trace.beginSection("terminal.snapshot.rows")
        try {
            screenTransfer.fetch(terminalNative, transferRanges) { row, start, count, buffer, offset, softWrapped ->
                val previous = currentLines[row].cells
                if (builder == null && (previous.size != cols || !previous.matches(buffer, offset, start, count))) {
                    builder = PackedCells.Builder(cols, previous).apply { copy(previous, 0, start) }
                }
                builder?.read(buffer, offset, count)
                if (start + count == transferRanges[row * 2 + 1]) {
                    val cells = builder?.let {
                        if (start + count < cols) it.copy(previous, start + count, cols)
                        it.build()
                    } ?: previous
                    updateLine(row, cells, softWrapped, damageRegions, row in movedRows)
                    builder = null
                }
            }
        } finally {
            if (tracing) android.os.Trace.endSection()
        }

        // Apply pending semantic segments now that text content is available
        val segmentsToApply = pendingSemanticSegments.toList()
        pendingSemanticSegments.clear()

        for (segment in segmentsToApply) {
            applySemanticSegment(segment)
        }

        // Build and emit new snapshot
        val newSnapshot = buildSnapshot()
        outputJournal?.update(newSnapshot)
        TerminalFrameTrace.published(newSnapshot)
        _snapshot.value = newSnapshot
    }

    /**
     * Apply a semantic segment to a line.
     * The snapshot worker holds damageLock and has already fetched the line's text.
     */
    private fun applySemanticSegment(pending: PendingSemanticSegment) {
        val (row, newSegment) = pending
        val line = currentLines.getOrNull(row) ?: return
        if (newSegment.semanticType == SemanticType.HYPERLINK) {
            if (!isValidCellRange(newSegment.startCol, newSegment.endCol, line.cells.size)) return
            val linkedText = cellText(line.cells, newSegment.startCol, newSegment.endCol)
            if (linkedText.all { it == '\u0000' }) return
        }

        if (newSegment in line.semanticSegments) {
            storeSegmentTextLocked(row, newSegment, line)
            return
        }

        // Add to existing segments (sorted by startCol)
        val updatedSegments = (line.semanticSegments + newSegment)
            .sortedBy { it.startCol }

        // Update the line with new segments
        currentLines[row] = line.copy(semanticSegments = updatedSegments)
        storeSegmentTextLocked(row, newSegment, line)
    }

    /**
     * Update a cached line with its fetched cells while holding damageLock.
     */
    private fun updateLine(row: Int, cells: PackedCells, softWrapped: Boolean, damageRegions: List<DamageRegion>, preserveMovedSegments: Boolean) {
        // Preserve links through display-only damage, such as palette changes.
        val previousLine = currentLines[row]
        val existingSegments = previousLine.semanticSegments
        val preservedSegments = if (existingSegments.isEmpty()) {
            existingSegments
        } else if (preserveMovedSegments) {
            existingSegments.filter { segment ->
                segment.endCol <= cells.size &&
                    segmentTextStillMatchesLocked(row, segment, cells)
            }
        } else {
            existingSegments.filter { segment ->
                segment.endCol <= cells.size &&
                    damageRegions.none { region ->
                        !region.preserveSegments && row >= region.startRow && row < region.endRow &&
                            segment.overlaps(region.startCol, region.endCol)
                    }
            }
        }
        replaceStoredSegmentTextsLocked(row, preservedSegments)
        if (cells !== previousLine.cells || softWrapped != previousLine.softWrapped || preservedSegments != existingSegments) {
            currentLines[row] = TerminalLine(row, cells, softWrapped = softWrapped, semanticSegments = preservedSegments)
        } else if (previousLine.row != row) {
            currentLines[row] = previousLine.copy(row = row)
        }
    }

    /** Build a snapshot while holding damageLock. */
    private fun buildSnapshot(): TerminalSnapshot {
        val previous = _snapshot.value.lines
        val lines = if (previous.size == currentLines.size && currentLines.indices.all { currentLines[it] === previous[it] }) {
            previous
        } else {
            currentLines.toList()
        }
        val scrollbackCopy = scrollback.snapshot()

        val hasImages = imageStore.assets.isNotEmpty()
        if (hasImages) imageStore.preparePlaceholders(lines, scrollbackCopy)
        return TerminalSnapshot(
            lines = if (!hasImages) {
                lines
            } else {
                lines.mapIndexed { row, line ->
                    val images = (imageStore.slices(row) + imageStore.placeholders(line.cells)).sortedWith(compareBy<ImageSlice> { it.z }.thenBy { it.asset.id })
                    if (images.isEmpty()) line else line.copy(images = images)
                }
            },
            scrollback = if (!hasImages) {
                scrollbackCopy
            } else {
                scrollbackCopy.mapIndexed { row, line ->
                    val images = imageStore.slices(row - scrollbackCopy.size, false) + imageStore.placeholders(line.cells)
                    if (images.isEmpty()) line else line.copy(images = images)
                }
            },
            cursorRow = cursorRow,
            cursorCol = cursorCol,
            cursorVisible = cursorVisible,
            cursorShape = cursorShape,
            cursorColor = cursorColor,
            cursorBlink = cursorBlink,
            terminalTitle = terminalTitle,
            rows = rows,
            cols = cols,
            timestamp = System.currentTimeMillis(),
            sequenceNumber = sequenceNumber++,
            alternateScreen = isAltScreenActive,
            hasImageAssets = hasImages,
        )
    }

    private fun TerminalSnapshot.linesForUrlScan(
        scope: UrlScanScope,
        altScreenActive: Boolean,
    ): List<TerminalLine> {
        if (altScreenActive) return lines
        return when (scope) {
            UrlScanScope.CurrentView -> scrollback + lines
            UrlScanScope.ScreenAndScrollback -> scrollback + lines
        }
    }

    private fun extractUrls(lines: List<TerminalLine>): List<TerminalUrl> = resolveTerminalLinks(lines, autoDetect = true, includeAlternatives = true)
        .distinctBy { it.url }
        .map { TerminalUrl(it.url, it.source) }

    // ================================================================================
    // Helper methods
    // ================================================================================

    /**
     * Trigger a full display redraw.
     * Used when global display properties change (colors, etc.).
     */
    private fun invalidateDisplay() {
        synchronized(damageLock) {
            pendingDamageRegions.clear()
            pendingDamageRegions.add(DamageRegion(0, rows, 0, cols, preserveSegments = true))
            requestProcessPendingUpdatesLocked()
        }
    }

    /**
     * Rate-limit snapshot work while leaving time for input and drawing.
     *
     * libvterm can report many small damage/cursor callbacks while a single PTY read is
     * processed. Running updateLine/buildSnapshot for every callback burst can outpace
     * vsync and make Compose redraw the terminal multiple times for one displayed frame.
     *
     * MUST be called with damageLock held.
     */
    private fun requestProcessPendingUpdatesLocked() {
        if (closed || damagePosted) return
        damagePosted = true
        val waitNanos = nextSnapshotNanos - System.nanoTime()
        TerminalDispatcher.scheduleSnapshot(snapshotTask, waitNanos)
    }

    private fun processScheduledUpdates(): Unit = synchronized(damageLock) {
        damagePosted = false
        // Leave slack below a 60 Hz refresh interval so parsing and dispatcher
        // jitter do not make a regular 60 Hz input stream wait for the limiter.
        nextSnapshotNanos = System.nanoTime() + 12_000_000L
        val tracing = android.os.Build.VERSION.SDK_INT >= 29 && android.os.Trace.isEnabled()
        if (tracing) android.os.Trace.beginSection("terminal.snapshot.build")
        try {
            processPendingUpdatesLocked()
        } finally {
            if (tracing) android.os.Trace.endSection()
        }
    }

    /**
     * Add a damage region, coalescing with existing regions where possible.
     *
     * This prevents unbounded growth of damage regions during rapid updates
     * (like cacafire). Regions are coalesced if they overlap or touch on row boundaries.
     *
     * MUST be called with damageLock held.
     */
    private fun addDamageRegion(
        startRow: Int,
        endRow: Int,
        startCol: Int,
        endCol: Int,
        preserveSegments: Boolean = false,
    ) {
        // If list is getting large, coalesce more aggressively
        if (pendingDamageRegions.size > 100) {
            // Just mark entire screen as damaged to avoid O(n²) coalescing
            pendingDamageRegions.clear()
            pendingDamageRegions.add(DamageRegion(0, rows, 0, cols, preserveSegments = preserveSegments))
            return
        }

        // Try to merge with existing regions
        var merged = false
        for (i in pendingDamageRegions.indices) {
            val existing = pendingDamageRegions[i]

            // Check if regions overlap or touch on row boundaries
            val rowsOverlap = !(endRow < existing.startRow || startRow > existing.endRow)

            if (rowsOverlap && existing.preserveSegments == preserveSegments) {
                // Merge the regions
                val newStartRow = minOf(startRow, existing.startRow)
                val newEndRow = maxOf(endRow, existing.endRow)
                val newStartCol = minOf(startCol, existing.startCol)
                val newEndCol = maxOf(endCol, existing.endCol)

                pendingDamageRegions[i] = DamageRegion(
                    newStartRow,
                    newEndRow,
                    newStartCol,
                    newEndCol,
                    preserveSegments = preserveSegments,
                )
                merged = true
                break
            }
        }

        if (!merged) {
            pendingDamageRegions.add(DamageRegion(startRow, endRow, startCol, endCol, preserveSegments = preserveSegments))
        }
    }

    private fun isCombiningCharacter(char: Char): Boolean = UCharacter.hasBinaryProperty(char.code, UProperty.GRAPHEME_EXTEND)

    private fun isFullwidthCharacter(char: Char): Boolean {
        val eastAsianWidth = UCharacter.getIntPropertyValue(char.code, UProperty.EAST_ASIAN_WIDTH)
        return eastAsianWidth == UCharacter.EastAsianWidth.FULLWIDTH ||
            eastAsianWidth == UCharacter.EastAsianWidth.WIDE
    }

    private fun isFullwidthCodepoint(codepoint: Int): Boolean {
        val eastAsianWidth = UCharacter.getIntPropertyValue(codepoint, UProperty.EAST_ASIAN_WIDTH)
        return eastAsianWidth == UCharacter.EastAsianWidth.FULLWIDTH ||
            eastAsianWidth == UCharacter.EastAsianWidth.WIDE
    }

    private fun storeSegmentTextLocked(row: Int, segment: SemanticSegment, line: TerminalLine) {
        if (!isValidCellRange(segment.startCol, segment.endCol, line.cells.size)) return
        semanticSegmentTexts[SemanticSegmentKey(row, segment)] = cellText(line.cells, segment.startCol, segment.endCol)
    }

    private fun segmentTextStillMatchesLocked(row: Int, segment: SemanticSegment, cells: PackedCells): Boolean {
        val expected = semanticSegmentTexts[SemanticSegmentKey(row, segment)] ?: return true
        if (!isValidCellRange(segment.startCol, segment.endCol, cells.size)) return false
        return cellText(cells, segment.startCol, segment.endCol) == expected
    }

    private fun isValidCellRange(startCol: Int, endCol: Int, cellCount: Int): Boolean = startCol >= 0 && endCol >= startCol && endCol <= cellCount

    private fun cellText(cells: PackedCells, startCol: Int, endCol: Int): String = cells.text(startCol, endCol)

    private fun replaceStoredSegmentTextsLocked(row: Int, segments: List<SemanticSegment>) {
        if (semanticSegmentTexts.isEmpty()) return
        val keep = segments.mapTo(mutableSetOf()) { SemanticSegmentKey(row, it) }
        semanticSegmentTexts.keys.removeAll { it.row == row && it !in keep }
    }

    private fun removeStoredSegmentTexts(row: Int) {
        synchronized(damageLock) {
            semanticSegmentTexts.keys.removeAll { it.row == row }
        }
    }
}

/**
 * Represents a damaged region that needs updating.
 */
private data class DamageRegion(
    val startRow: Int,
    val endRow: Int,
    val startCol: Int,
    val endCol: Int,
    val preserveSegments: Boolean = false,
)

/**
 * Represents a semantic segment waiting to be applied to a line.
 * Segments are queued during OSC processing and applied during processPendingUpdates
 * when the actual text content is available.
 */
private data class PendingSemanticSegment(val row: Int, val segment: SemanticSegment)

private data class SemanticSegmentKey(
    val row: Int,
    val startCol: Int,
    val endCol: Int,
    val semanticType: SemanticType,
    val metadata: String?,
    val promptId: Int,
) {
    constructor(row: Int, segment: SemanticSegment) : this(
        row = row,
        startCol = segment.startCol,
        endCol = segment.endCol,
        semanticType = segment.semanticType,
        metadata = segment.metadata,
        promptId = segment.promptId,
    )
}

/**
 * Represents the terminal's character grid and physical viewport.
 *
 * Pixel dimensions are populated by the Compose [Terminal]. Headless users get dimensions based
 * on the cell size supplied to [TerminalEmulator.setCellPixelSize].
 */
data class TerminalDimensions(
    val rows: Int,
    val columns: Int,
    val widthPixels: Int,
    val heightPixels: Int,
) {
    /** Retained for source and binary compatibility with character-only callers. */
    constructor(rows: Int, columns: Int) : this(rows, columns, 0, 0)

    /** Retained for binary compatibility with the original two-field data class. */
    fun copy(rows: Int, columns: Int): TerminalDimensions = TerminalDimensions(rows, columns, widthPixels, heightPixels)
}
