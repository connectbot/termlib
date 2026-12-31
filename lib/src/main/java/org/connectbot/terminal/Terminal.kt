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

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.icu.lang.UCharacter
import android.icu.lang.UProperty
import android.text.TextPaint
import android.view.KeyEvent
import androidx.annotation.VisibleForTesting
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.splineBasedDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.slf4j.LoggerFactory
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.ceil
import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent

private val logger = LoggerFactory.getLogger("org.connectbot.terminal.Terminal")

private val CURLY_UNDERLINE_PATH = ThreadLocal.withInitial { Path() }

/**
 * Gesture type for unified gesture handling state machine.
 */
private enum class GestureType {
    Undetermined,
    Scroll,
    Page,
    Selection,
    Zoom,
    HandleDrag,
}

/**
 * The rate at which the cursor blinks in milliseconds when enabled.
 */
private const val CURSOR_BLINK_RATE_MS = 500L

/**
 * Amount of time to wait for second touch to detect multitouch gesture in milliseconds.
 */
private const val WAIT_FOR_SECOND_TOUCH_MS = 40L

/**
 * Text selection magnifier loupe size in dp.
 */
private const val MAGNIFIER_SIZE_DP = 100

/**
 * How much to scale up the text in the magnifier loupe.
 */
private const val MAGNIFIER_SCALE = 2.5f

private val SELECTION_EDGE_INSET = 48.dp
private val SELECTION_EDGE_TRANSITION = 192.dp

/**
 * Delay in milliseconds to allow UI to settle before requesting focus.
 */
private const val UI_SETTLE_DELAY_MS = 100L

/** Wait for transient TUI cursor moves to return before invalidating IME suggestion context. */
private const val IME_CONTEXT_SETTLE_DELAY_MS = 300L

/**
 * Border width for the terminal display in dp.
 */
private val TERMINAL_BORDER_WIDTH = 2.dp

/**
 * Minimum zoom scale for pinch-to-zoom gesture.
 */
private const val MIN_ZOOM_SCALE = 0.5f

/**
 * Maximum zoom scale for pinch-to-zoom gesture.
 */
private const val MAX_ZOOM_SCALE = 3f

/**
 * Size of the copy button when selection is active in dp.
 */
private val COPY_BUTTON_SIZE = 48.dp

/**
 * Vertical offset for the copy button above the selection in dp.
 */
private val COPY_BUTTON_OFFSET = 48.dp

/**
 * Touch radius in dp for detecting selection handle touches.
 */
private val HANDLE_HIT_RADIUS = 40.dp

/**
 * Vertical offset in dp to position the magnifier above (or below) the finger.
 */
private val MAGNIFIER_VERTICAL_OFFSET = 40.dp

/**
 * Estimated finger contact height in dp, used to avoid positioning the magnifier under the finger.
 */
private val FINGER_HEIGHT_DP = 50.dp

/**
 * Border width for the magnifier loupe in dp.
 */
private val MAGNIFIER_BORDER_WIDTH = 2.dp

/**
 * Background alpha for the magnifier loupe (0.0 = transparent, 1.0 = opaque).
 */
private const val MAGNIFIER_BACKGROUND_ALPHA = 0.9f

/**
 * Number of rows to display on each side of the touch point in the magnifier.
 */
private const val MAGNIFIER_ROW_RANGE = 3

/**
 * Width of selection handles (teardrop shape) in dp.
 */
private val SELECTION_HANDLE_WIDTH = 24.dp

/**
 * When in line selection mode, we will draw a handle in the middle.
 */
private val LINE_HANDLE_WIDTH = 48.dp
private val LINE_HANDLE_HEIGHT = 18.dp
private val LINE_HANDLE_GAP = 8.dp
private val LINE_HANDLE_HIT_RADIUS = 24.dp

/**
 * In selection mode, how close to the edge of the screen we get before starting to scroll.
 */
private val SELECTION_AUTO_SCROLL_EDGE = 40.dp

/**
 * Alpha value for the compose-mode cursor.
 */
private const val CURSOR_LINE_ALPHA = 0.9f

/**
 * Convergence threshold for binary search when finding optimal font size.
 */
private const val FONT_SIZE_SEARCH_EPSILON = 0.1f

/**
 * Number of wavelengths per character width for the curly underline pattern.
 */
private const val CURLY_UNDERLINE_CYCLES_PER_CHAR = 2f

/**
 * Amplitude (height) of the curly underline pattern in pixels.
 */
private const val CURLY_UNDERLINE_AMPLITUDE = 1.5f

/**
 * Spacing between the two lines in a double underline in pixels.
 */
private const val DOUBLE_UNDERLINE_SPACING = 2f

/**
 * Terminal - A Jetpack Compose terminal screen component.
 *
 * This component:
 * - Renders terminal output using Canvas
 * - Handles terminal resize based on available space
 * - Displays cursor
 * - Supports colors, bold, italic, underline, etc.
 *
 * @param terminalEmulator The terminal emulator containing terminal state
 * @param modifier Modifier for the composable
 * @param typeface Typeface for terminal text (default: Typeface.MONOSPACE)
 * @param initialFontSize Initial font size for terminal text (can be changed with pinch-to-zoom)
 * @param minFontSize Minimum font size for pinch-to-zoom
 * @param maxFontSize Maximum font size for pinch-to-zoom
 * @param backgroundColor Default background color
 * @param foregroundColor Default foreground color
 * @param keyboardEnabled Enable keyboard input handling (default: false for display-only mode).
 *                        When false, no keyboard input (hardware or soft) is accepted.
 * @param showSoftKeyboard Whether to show the soft keyboard/IME (default: true when keyboardEnabled=true).
 * The explicit accessibility "Return to input" action can reopen it after dismissal.
 *                         Only applies when keyboardEnabled=true. Hardware keyboard always works when keyboardEnabled=true.
 *                         Allows explicit show requests; dismissing the IME leaves it hidden until another request.
 * @param resizeSuspended Retain terminal dimensions during temporary host layouts (for example a menu).
 *                        Release after the final layout is restored to apply only the latest dimensions.
 * @param focusRequester Focus requester for keyboard input (if enabled)
 * @param onTerminalTap Callback for a simple tap event on the terminal (when no selection is active)
 * @param onImeVisibilityChanged Callback invoked when IME visibility changes (true = shown, false = hidden)
 * @param forcedSize Force terminal to specific dimensions (rows, cols). When set, font size is calculated to fit.
 * @param onSelectionControllerAvailable Optional callback providing access to the SelectionController for controlling selection mode
 * @param onHyperlinkClick Callback when user taps on an OSC8 hyperlink. Receives the URL as parameter.
 * @param onComposeControllerAvailable Optional callback providing access to the ComposeController for handling IME compose state
 * @param onPasteRequest Optional callback for handling a request to paste content, normally triggered by a context menu action
 * @param rightAltMode How the right-alt key should behave (CharacterModifier vs Meta)
 * @param selectionBackgroundColor Optional fixed selection background. Both selection colors unspecified invert pixels;
 *                                 supplying either color uses fixed colors, with pale blue as the background fallback.
 * @param selectionForegroundColor Optional fixed selection foreground, with black as the fixed-color fallback.
 * @param delKeyMode How the backspace/delete keys should map to terminal characters
 * @param onPageGesture Optional callback receiving VTermKey.PAGEUP or VTermKey.PAGEDOWN for vertical
 *                      drags starting in the left third, once per five measured text rows. Null keeps
 *                      normal scrollback everywhere. Selection and pinch zoom take priority; paging
 *                      does not scroll local history or fling. Upward drags emit PAGEDOWN.
 * @param onInterceptKey Optional callback to intercept raw Compose KeyEvents before the terminal emulator handles them. Return true to consume the event.
 * @param accessibilityOptions Preferences for feedback, initial accessibility focus, and visible review controls.
 * @param onAccessibilityControllerAvailable Receives main-thread controls for frozen output review.
 * @param accessibilityState Optional session-owned review state retained across terminal views.
 * @param selectionMenuActions Optional custom actions displayed inside the floating text selection overflow menu.
 */
@Composable
fun Terminal(
    terminalEmulator: TerminalEmulator,
    modifier: Modifier = Modifier,
    typeface: Typeface = Typeface.MONOSPACE,
    initialFontSize: TextUnit = 11.sp,
    minFontSize: TextUnit = 6.sp,
    maxFontSize: TextUnit = 30.sp,
    backgroundColor: Color = Color.Black,
    foregroundColor: Color = Color.White,
    selectionBackgroundColor: Color = Color.Unspecified,
    selectionForegroundColor: Color = Color.Unspecified,
    keyboardEnabled: Boolean = false,
    showSoftKeyboard: Boolean = true,
    focusRequester: FocusRequester = remember { FocusRequester() },
    onTerminalTap: () -> Unit = {},
    onImeVisibilityChanged: (Boolean) -> Unit = {},
    forcedSize: Pair<Int, Int>? = null,
    modifierManager: ModifierManager? = null,
    onSelectionControllerAvailable: ((SelectionController) -> Unit)? = null,
    onHyperlinkClick: (String) -> Unit = {},
    onComposeControllerAvailable: ((ComposeController) -> Unit)? = null,
    onPasteRequest: (() -> Unit)? = null,
    rightAltMode: RightAltMode = RightAltMode.CharacterModifier,
    delKeyMode: DelKeyMode = DelKeyMode.Delete,
    onInterceptKey: ((ComposeKeyEvent) -> Boolean)? = null,
    resizeSuspended: Boolean = false,
    onPageGesture: ((Int) -> Unit)? = null,
    accessibilityOptions: TerminalAccessibilityOptions = TerminalAccessibilityOptions(),
    onAccessibilityControllerAvailable: ((TerminalAccessibilityController) -> Unit)? = null,
    accessibilityState: TerminalAccessibilityState? = null,
    selectionMenuActions: List<SelectionMenuAction> = emptyList(),
) {
    if (LocalInspectionMode.current) {
        TerminalPreview(modifier, backgroundColor, foregroundColor)
        return
    }

    TerminalWithAccessibility(
        terminalEmulator = terminalEmulator,
        modifier = modifier,
        typeface = typeface,
        initialFontSize = initialFontSize,
        minFontSize = minFontSize,
        maxFontSize = maxFontSize,
        backgroundColor = backgroundColor,
        foregroundColor = foregroundColor,
        keyboardEnabled = keyboardEnabled,
        showSoftKeyboard = showSoftKeyboard,
        focusRequester = focusRequester,
        onTerminalTap = onTerminalTap,
        onImeVisibilityChanged = onImeVisibilityChanged,
        forcedSize = forcedSize,
        modifierManager = modifierManager,
        onSelectionControllerAvailable = onSelectionControllerAvailable,
        onHyperlinkClick = onHyperlinkClick,
        onComposeControllerAvailable = onComposeControllerAvailable,
        onScrollControllerAvailable = null,
        onPasteRequest = onPasteRequest,
        onInterceptKey = onInterceptKey,
        rightAltMode = rightAltMode,
        selectionBackgroundColor = selectionBackgroundColor,
        selectionForegroundColor = selectionForegroundColor,
        delKeyMode = delKeyMode,
        resizeSuspended = resizeSuspended,
        onPageGesture = onPageGesture,
        accessibilityOptions = accessibilityOptions,
        onAccessibilityControllerAvailable = onAccessibilityControllerAvailable,
        accessibilityState = accessibilityState,
        selectionMenuActions = selectionMenuActions,
    )
}

@Deprecated("Kept for binary compatibility", level = DeprecationLevel.HIDDEN)
@Composable
fun Terminal(
    terminalEmulator: TerminalEmulator,
    modifier: Modifier = Modifier,
    typeface: Typeface = Typeface.MONOSPACE,
    initialFontSize: TextUnit = 11.sp,
    minFontSize: TextUnit = 6.sp,
    maxFontSize: TextUnit = 30.sp,
    backgroundColor: Color = Color.Black,
    foregroundColor: Color = Color.White,
    selectionBackgroundColor: Color = Color.Unspecified,
    selectionForegroundColor: Color = Color.Unspecified,
    keyboardEnabled: Boolean = false,
    showSoftKeyboard: Boolean = true,
    focusRequester: FocusRequester = remember { FocusRequester() },
    onTerminalTap: () -> Unit = {},
    onImeVisibilityChanged: (Boolean) -> Unit = {},
    forcedSize: Pair<Int, Int>? = null,
    modifierManager: ModifierManager? = null,
    onSelectionControllerAvailable: ((SelectionController) -> Unit)? = null,
    onHyperlinkClick: (String) -> Unit = {},
    onComposeControllerAvailable: ((ComposeController) -> Unit)? = null,
    onPasteRequest: (() -> Unit)? = null,
    rightAltMode: RightAltMode = RightAltMode.CharacterModifier,
    delKeyMode: DelKeyMode = DelKeyMode.Delete,
    onInterceptKey: ((ComposeKeyEvent) -> Boolean)? = null,
    resizeSuspended: Boolean = false,
    onPageGesture: ((Int) -> Unit)? = null,
    accessibilityOptions: TerminalAccessibilityOptions = TerminalAccessibilityOptions(),
    onAccessibilityControllerAvailable: ((TerminalAccessibilityController) -> Unit)? = null,
    accessibilityState: TerminalAccessibilityState? = null,
) {
    Terminal(
        terminalEmulator = terminalEmulator,
        modifier = modifier,
        typeface = typeface,
        initialFontSize = initialFontSize,
        minFontSize = minFontSize,
        maxFontSize = maxFontSize,
        backgroundColor = backgroundColor,
        foregroundColor = foregroundColor,
        selectionBackgroundColor = selectionBackgroundColor,
        selectionForegroundColor = selectionForegroundColor,
        keyboardEnabled = keyboardEnabled,
        showSoftKeyboard = showSoftKeyboard,
        focusRequester = focusRequester,
        onTerminalTap = onTerminalTap,
        onImeVisibilityChanged = onImeVisibilityChanged,
        forcedSize = forcedSize,
        modifierManager = modifierManager,
        onSelectionControllerAvailable = onSelectionControllerAvailable,
        onHyperlinkClick = onHyperlinkClick,
        onComposeControllerAvailable = onComposeControllerAvailable,
        onPasteRequest = onPasteRequest,
        rightAltMode = rightAltMode,
        delKeyMode = delKeyMode,
        onInterceptKey = onInterceptKey,
        resizeSuspended = resizeSuspended,
        onPageGesture = onPageGesture,
        accessibilityOptions = accessibilityOptions,
        onAccessibilityControllerAvailable = onAccessibilityControllerAvailable,
        accessibilityState = accessibilityState,
        selectionMenuActions = emptyList(),
    )
}

@Deprecated("Kept for binary compatibility", level = DeprecationLevel.HIDDEN)
@Composable
fun Terminal(
    terminalEmulator: TerminalEmulator,
    modifier: Modifier = Modifier,
    typeface: Typeface = Typeface.MONOSPACE,
    initialFontSize: TextUnit = 11.sp,
    minFontSize: TextUnit = 6.sp,
    maxFontSize: TextUnit = 30.sp,
    backgroundColor: Color = Color.Black,
    foregroundColor: Color = Color.White,
    selectionBackgroundColor: Color = Color.Unspecified,
    selectionForegroundColor: Color = Color.Unspecified,
    keyboardEnabled: Boolean = false,
    showSoftKeyboard: Boolean = true,
    focusRequester: FocusRequester = remember { FocusRequester() },
    onTerminalTap: () -> Unit = {},
    onImeVisibilityChanged: (Boolean) -> Unit = {},
    forcedSize: Pair<Int, Int>? = null,
    modifierManager: ModifierManager? = null,
    onSelectionControllerAvailable: ((SelectionController) -> Unit)? = null,
    onHyperlinkClick: (String) -> Unit = {},
    onComposeControllerAvailable: ((ComposeController) -> Unit)? = null,
    onPasteRequest: (() -> Unit)? = null,
    rightAltMode: RightAltMode = RightAltMode.CharacterModifier,
    delKeyMode: DelKeyMode = DelKeyMode.Delete,
    onInterceptKey: ((ComposeKeyEvent) -> Boolean)? = null,
    resizeSuspended: Boolean = false,
    onPageGesture: ((Int) -> Unit)? = null,
) {
    Terminal(
        terminalEmulator = terminalEmulator,
        modifier = modifier,
        typeface = typeface,
        initialFontSize = initialFontSize,
        minFontSize = minFontSize,
        maxFontSize = maxFontSize,
        backgroundColor = backgroundColor,
        foregroundColor = foregroundColor,
        selectionBackgroundColor = selectionBackgroundColor,
        selectionForegroundColor = selectionForegroundColor,
        keyboardEnabled = keyboardEnabled,
        showSoftKeyboard = showSoftKeyboard,
        focusRequester = focusRequester,
        onTerminalTap = onTerminalTap,
        onImeVisibilityChanged = onImeVisibilityChanged,
        forcedSize = forcedSize,
        modifierManager = modifierManager,
        onSelectionControllerAvailable = onSelectionControllerAvailable,
        onHyperlinkClick = onHyperlinkClick,
        onComposeControllerAvailable = onComposeControllerAvailable,
        onPasteRequest = onPasteRequest,
        rightAltMode = rightAltMode,
        delKeyMode = delKeyMode,
        onInterceptKey = onInterceptKey,
        resizeSuspended = resizeSuspended,
        onPageGesture = onPageGesture,
        accessibilityOptions = TerminalAccessibilityOptions(),
    )
}

/**
 * Used for testing accessibility.
 *
 * @see Terminal
 */
@VisibleForTesting
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TerminalWithAccessibility(
    terminalEmulator: TerminalEmulator,
    modifier: Modifier = Modifier,
    typeface: Typeface = Typeface.MONOSPACE,
    initialFontSize: TextUnit = 11.sp,
    minFontSize: TextUnit = 6.sp,
    maxFontSize: TextUnit = 30.sp,
    backgroundColor: Color = Color.Black,
    foregroundColor: Color = Color.White,
    keyboardEnabled: Boolean = false,
    showSoftKeyboard: Boolean = true,
    focusRequester: FocusRequester = remember { FocusRequester() },
    onTerminalTap: () -> Unit = {},
    onImeVisibilityChanged: (Boolean) -> Unit = {},
    forcedSize: Pair<Int, Int>? = null,
    modifierManager: ModifierManager? = null,
    forceAccessibilityEnabled: Boolean? = null,
    onSelectionControllerAvailable: ((SelectionController) -> Unit)? = null,
    onHyperlinkClick: (String) -> Unit = {},
    onComposeControllerAvailable: ((ComposeController) -> Unit)? = null,
    onScrollControllerAvailable: ((ScrollController) -> Unit)? = null,
    onPasteRequest: (() -> Unit)? = null,
    onInterceptKey: ((ComposeKeyEvent) -> Boolean)? = null,
    rightAltMode: RightAltMode = RightAltMode.CharacterModifier,
    selectionBackgroundColor: Color = Color.Unspecified,
    selectionForegroundColor: Color = Color.Unspecified,
    delKeyMode: DelKeyMode = DelKeyMode.Delete,
    resizeSuspended: Boolean = false,
    onPageGesture: ((Int) -> Unit)? = null,
    accessibilityOptions: TerminalAccessibilityOptions = TerminalAccessibilityOptions(),
    onAccessibilityControllerAvailable: ((TerminalAccessibilityController) -> Unit)? = null,
    accessibilityState: TerminalAccessibilityState? = null,
    selectionMenuActions: List<SelectionMenuAction> = emptyList(),
) {
    if (terminalEmulator !is TerminalEmulatorImpl) {
        Box(
            modifier = Modifier.fillMaxSize(),
        ) {
            Text("Unknown TerminalEmulator type")
        }
        return
    }

    val terminalEmulator: TerminalEmulatorImpl = terminalEmulator

    // Remember updated callbacks to avoid stale lambdas inside pointerInput
    val currentOnPageGesture by rememberUpdatedState(onPageGesture)
    val currentOnTerminalTap by rememberUpdatedState(onTerminalTap)
    val currentOnHyperlinkClick by rememberUpdatedState(onHyperlinkClick)
    val currentOnInterceptKey by rememberUpdatedState(onInterceptKey)
    val currentKeyboardEnabled by rememberUpdatedState(keyboardEnabled)

    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val clipboardManager = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    // Track accessibility state - only enable accessibility features when needed
    val systemAccessibilityEnabled by rememberAccessibilityState()
    val accessibilityEnabled = forceAccessibilityEnabled ?: systemAccessibilityEnabled

    val showControls = accessibilityOptions.showControls
    val reviewAvailable = accessibilityEnabled || showControls
    val commandEditor = remember(terminalEmulator) { ComposeMode() }

    // Observe terminal state via StateFlow
    val liveScreenState = rememberTerminalScreenState(terminalEmulator)
    val retainedAccessibilityState = accessibilityState ?: remember(terminalEmulator) { TerminalAccessibilityState() }
    val review = remember(terminalEmulator, retainedAccessibilityState) {
        retainedAccessibilityState.bindTo(terminalEmulator)
        TerminalReviewSession(retainedAccessibilityState) { liveScreenState.snapshot }
    }
    val isReviewMode = review.isReviewing
    val screenState = if (isReviewMode) review.screenState else liveScreenState
    var accessibilityView by remember(review) { mutableStateOf<TerminalAccessibilityView?>(null) }
    var accessibilityMessage by remember(terminalEmulator) { mutableStateOf<TerminalAccessibilityMessage?>(null) }
    var searchRequested by remember(terminalEmulator) { mutableStateOf(false) }
    var accessibilityControlsHeight by remember { mutableStateOf(0) }
    val touchExplorationEnabled = if (accessibilityEnabled) rememberTouchExplorationState().value else false
    LaunchedEffect(review, onAccessibilityControllerAvailable) { onAccessibilityControllerAvailable?.invoke(review) }
    LaunchedEffect(reviewAvailable) { if (!reviewAvailable) review.resumeLiveOutput() }
    if (accessibilityEnabled) {
        AccessibleOutputFeedback(terminalEmulator, !isReviewMode, accessibilityOptions) { accessibilityMessage = TerminalAccessibilityMessage(it) }
        LaunchedEffect(terminalEmulator, accessibilityOptions.announceOutput, accessibilityOptions.announceCursor) {
            // Feedback muted for a host popup must not be replayed when it closes.
            terminalEmulator.drainAccessibleOutput()
            accessibilityMessage = null
        }
    }

    // Keyboard handler (will be updated with selectionController after it's created)
    val keyboardHandler = remember(terminalEmulator) {
        KeyboardHandler(QueuedTerminal(terminalEmulator), modifierManager)
    }
    SideEffect {
        keyboardHandler.onInterceptKey = currentOnInterceptKey
        keyboardHandler.inputEnabled = !review.isReviewing && !commandEditor.isActive
    }

    // Font size and zoom state
    var zoomScale by remember(terminalEmulator) { mutableStateOf(1f) }
    var zoomOffset by remember(terminalEmulator) { mutableStateOf(Offset.Zero) }
    var zoomOrigin by remember(terminalEmulator) { mutableStateOf(TransformOrigin.Center) }
    var isZooming by remember(terminalEmulator) { mutableStateOf(false) }
    var isUserScrolling by remember(terminalEmulator) { mutableStateOf(false) }
    var isDraggingHandle by remember(terminalEmulator) { mutableStateOf(false) }
    var measuredWidth by remember { mutableStateOf(0) }
    var measuredHeight by remember { mutableStateOf(0) }
    var retainedWidth by remember { mutableStateOf(0) }
    var retainedHeight by remember { mutableStateOf(0) }
    val availableWidth = if (resizeSuspended) retainedWidth else measuredWidth
    val availableHeight = (
        (if (resizeSuspended) retainedHeight else measuredHeight) -
            if (showControls) accessibilityControlsHeight else 0
        ).coerceAtLeast(0)

    // Magnifying glass state
    var showMagnifier by remember(terminalEmulator) { mutableStateOf(false) }
    var magnifierFingerPosition by remember(terminalEmulator) { mutableStateOf(Offset.Zero) }
    var magnifierTargetPosition by remember(terminalEmulator) { mutableStateOf(Offset.Zero) }

    // Cursor blink state
    var cursorBlinkVisible by remember(terminalEmulator) { mutableStateOf(true) }

    // Manage focus and IME visibility
    // Determine if IME should be shown:
    // 1. keyboardEnabled is true (master switch)
    // 2. showSoftKeyboard is true (user wants IME visible)
    // Return to input is an explicit keyboard request, even after the host has
    // recorded the review-time hide as a dismissal. A new host preference or
    // entering review again ends this override; Back still dismisses normally.
    var inputImeRequested by remember(keyboardEnabled, showSoftKeyboard) { mutableStateOf(false) }
    var returnToInputRequested by remember { mutableStateOf(false) }
    val shouldShowIme = keyboardEnabled && (showSoftKeyboard || inputImeRequested)

    // Keep reference to ImeInputView for controlling IME
    var imeInputView by remember(keyboardHandler) { mutableStateOf<ImeInputView?>(null) }
    val currentInputView = imeInputView
    val imeVisible = WindowInsets.isImeVisible
    val currentVisibilityCallback by rememberUpdatedState(onImeVisibilityChanged)
    val currentShouldShowIme by rememberUpdatedState(shouldShowIme)
    var restoreAfterReview by remember { mutableStateOf(false) }
    SideEffect {
        review.onAccessibilityFocusRequested = { accessibilityView?.requestReadingFocus() }
        review.onReturnToInput = {
            liveScreenState.scrollToBottom()
            if (keyboardEnabled) {
                returnToInputRequested = true
            }
        }
        review.onDocumentChanged = {
            if (review.isReviewing) {
                inputImeRequested = false
                returnToInputRequested = false
            }
            keyboardHandler.inputEnabled = !review.isReviewing && !commandEditor.isActive
            if (accessibilityEnabled) terminalEmulator.drainAccessibleOutput()
            accessibilityMessage = null
        }
    }
    SideEffect {
        currentInputView?.imeAllowed = shouldShowIme && !isReviewMode && !commandEditor.isActive
        currentInputView?.observeImeVisibility(imeVisible)
    }
    LaunchedEffect(imeVisible) { currentVisibilityCallback(imeVisible) }

    // Cleanup IME when component is disposed
    DisposableEffect(currentInputView) {
        onDispose {
            logger.debug("Disposing Terminal - hiding IME")
            currentInputView?.hideIme()
        }
    }

    // React to IME state changes
    LaunchedEffect(shouldShowIme, currentInputView, returnToInputRequested) {
        logger.debug("IME state changed: shouldShowIme=$shouldShowIme (imeInputView=$imeInputView)")

        currentInputView?.let { view ->
            if (returnToInputRequested && keyboardEnabled && !isReviewMode) {
                // Wait for composition to leave review before enabling the editor:
                // otherwise the review SideEffect cancels its pending IME request.
                inputImeRequested = true
                returnToInputRequested = false
                view.imeAllowed = true
                view.showIme()
            } else if (shouldShowIme) {
                logger.debug("Requesting IME for terminal editor")
                if (!isReviewMode && !commandEditor.isActive) view.showIme()
            } else {
                logger.debug("Hiding IME via InputMethodManager")
                view.hideIme()
                logger.debug("IME hide completed")
            }
        }
    }

    // The IME may retain a recently committed word so suggestion taps can replace it. Once
    // terminal output settles, keep that context only when it still precedes the cursor.
    // This prevents a TUI redraw or cursor movement from editing text at the old location.
    LaunchedEffect(screenState, imeInputView) {
        snapshotFlow {
            val snapshot = screenState.snapshot
            Triple(snapshot.cursorRow, snapshot.cursorCol, snapshot.textBeforeCursor())
        }.collectLatest { (_, _, textBeforeCursor) ->
            delay(IME_CONTEXT_SETTLE_DELAY_MS)
            imeInputView?.validateTerminalCursorContext(textBeforeCursor)
        }
    }

    // Accessibility focus is managed by the native provider, independently of input focus.
    LaunchedEffect(isReviewMode) {
        if (isReviewMode) {
            restoreAfterReview = imeVisible
            imeInputView?.hideIme()
            accessibilityView?.requestFocus()
        } else if (keyboardEnabled && restoreAfterReview) {
            imeInputView?.requestFocus()
            if (shouldShowIme) imeInputView?.showIme()
            restoreAfterReview = false
        }
    }

    // Cursor blink animation
    LaunchedEffect(screenState) {
        snapshotFlow {
            val s = screenState.snapshot
            Triple(s.cursorVisible, s.cursorBlink, s.cursorRow to s.cursorCol)
        }.collectLatest { (visible, blink, _) ->
            if (visible) {
                cursorBlinkVisible = true
                if (blink) {
                    // Show cursor immediately when it moves or becomes visible
                    while (true) {
                        delay(CURSOR_BLINK_RATE_MS)
                        cursorBlinkVisible = !cursorBlinkVisible
                    }
                }
            } else {
                cursorBlinkVisible = false
            }
        }
    }

    // Create TextPaint for measuring and drawing (base size)
    val calculatedFontSize = remember(forcedSize, availableWidth, availableHeight, initialFontSize, minFontSize, maxFontSize, typeface, density) {
        if (forcedSize != null && availableWidth > 0 && availableHeight > 0) {
            findOptimalFontSize(
                targetRows = forcedSize.first,
                targetCols = forcedSize.second,
                availableWidth = availableWidth,
                availableHeight = availableHeight,
                minSize = minFontSize.value,
                maxSize = maxFontSize.value,
                typeface = typeface,
                density = density.density,
            ).sp
        } else {
            initialFontSize
        }
    }
    val requestedPaint = remember(typeface, calculatedFontSize, density) {
        TerminalTextPaint(typeface, with(density) { calculatedFontSize.toPx() })
    }
    var retainedPaint by remember(terminalEmulator) { mutableStateOf<TerminalTextPaint?>(null) }
    val terminalInversion = remember { TerminalInversion() }
    val textPaint = if (resizeSuspended) retainedPaint ?: requestedPaint else requestedPaint
    SideEffect { if (!resizeSuspended) retainedPaint = textPaint }

    textPaint.viewport(screenState)
    DisposableEffect(textPaint) {
        onDispose { textPaint.clearShaping() }
    }

    // Base character dimensions (unzoomed)
    val baseCharWidth = remember(textPaint) {
        textPaint.measureText("M")
    }
    liveScreenState.observeViewport(terminalEmulator, textPaint, baseCharWidth)

    // Snap to integer pixels so adjacent rows share a pixel boundary; otherwise
    // fractional row pitch leaves a gap between background rects (issue #2069).
    val baseCharHeight = remember(textPaint) {
        val metrics = textPaint.fontMetrics
        val height = ceil(metrics.descent - metrics.ascent)
        if (height <= 0f) 20f else height // Fallback for tests
    }

    val baseCharBaseline = remember(textPaint) {
        ceil(-textPaint.fontMetrics.ascent)
    }
    LaunchedEffect(terminalEmulator, baseCharWidth, baseCharHeight) {
        terminalEmulator.commands.execute {
            terminalEmulator.setCellPixelSize(ceil(baseCharWidth).toInt().coerceAtLeast(1), baseCharHeight.toInt().coerceAtLeast(1))
        }
    }
    LaunchedEffect(terminalEmulator, baseCharWidth, baseCharHeight) {
        val store = terminalEmulator.imageStore
        snapshotFlow {
            // Text-only frames share the empty viewport. Still publish scrolling
            // and the transition to empty so the store can retire visible assets.
            Triple(screenState.snapshot.takeIf { it.hasImageAssets }, screenState.scrollbackPosition, store.frameUpdatesNeeded)
        }.collectLatest { (snapshot, _, needsFrames) ->
            val slices = if (snapshot == null) emptyList() else (0 until snapshot.rows).flatMap { screenState.getVisibleLine(it).images }
            store.updateViewport(ImageViewport(-screenState.scrollbackPosition, slices, baseCharWidth, baseCharHeight, android.os.SystemClock.uptimeMillis()))
            if (slices.isEmpty() || !needsFrames) return@collectLatest
            while (true) {
                // Also yield with synthetic/immediate clocks; a static image goes idle
                // as soon as maintenance publishes that its decode has completed.
                delay(1)
                androidx.compose.runtime.withFrameNanos { frameTime ->
                    store.updateViewport(ImageViewport(-screenState.scrollbackPosition, slices, baseCharWidth, baseCharHeight, frameTime / 1_000_000L))
                }
            }
        }
    }
    DisposableEffect(terminalEmulator) {
        onDispose {
            val store = terminalEmulator.imageStore
            store.updateViewport(ImageViewport(0, emptyList(), 1f, 1f, 0, attached = false))
        }
    }
    val underlinePaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1f
        }
    }

    // Scroll animation state
    val scrollOffset = remember(terminalEmulator) { Animatable(0f) }
    val maxScroll by remember(terminalEmulator, screenState, baseCharHeight) {
        derivedStateOf { screenState.snapshot.scrollback.size * baseCharHeight }
    }
    LaunchedEffect(maxScroll) {
        scrollOffset.updateBounds(0f, maxScroll)
    }

    // Selection manager
    val selectionManager = remember(terminalEmulator) {
        SelectionManager()
    }
    SideEffect {
        screenState.onSnapshotChanged = selectionManager::onSnapshotChanged
        if (isReviewMode) liveScreenState.onSnapshotChanged = null
    }
    LaunchedEffect(isReviewMode) { selectionManager.clearSelection() }

    // Selection controller - expose API for external control
    val selectionController = remember(terminalEmulator, selectionManager, clipboardManager, screenState, textPaint, baseCharWidth) {
        object : SelectionController {
            override val isSelectionActive: Boolean
                get() = selectionManager.mode != SelectionMode.NONE

            override fun startSelection(mode: SelectionMode) {
                if (selectionManager.mode == SelectionMode.NONE) {
                    // Start at cursor position or center of screen
                    val row = screenState.snapshot.cursorRow.coerceIn(0, screenState.snapshot.rows - 1)
                    val col = screenState.snapshot.cursorCol.coerceIn(0, screenState.snapshot.cols - 1)
                    selectionManager.startSelection(row, col, screenState.snapshot.cols, mode, screenState.snapshot, screenState.scrollbackPosition)
                }
            }

            override fun toggleSelection() {
                if (selectionManager.mode == SelectionMode.NONE) {
                    startSelection()
                } else {
                    clearSelection()
                }
            }

            override fun moveSelectionUp() {
                selectionManager.moveVisually(0, -1, screenState, textPaint, baseCharWidth)
            }

            override fun moveSelectionDown() {
                selectionManager.moveVisually(0, 1, screenState, textPaint, baseCharWidth)
            }

            override fun moveSelectionLeft() {
                selectionManager.moveVisually(-1, 0, screenState, textPaint, baseCharWidth)
            }

            override fun moveSelectionRight() {
                selectionManager.moveVisually(1, 0, screenState, textPaint, baseCharWidth)
            }

            override fun toggleSelectionMode() {
                selectionManager.toggleMode(screenState.snapshot.cols, screenState.snapshot, screenState.scrollbackPosition)
            }

            override fun setSelectionMode(mode: SelectionMode) {
                selectionManager.setMode(mode, screenState.snapshot.cols, screenState.snapshot, screenState.scrollbackPosition)
            }

            override fun selectAll() {
                selectionManager.selectAll(
                    screenState.snapshot.rows,
                    screenState.snapshot.cols,
                    screenState.snapshot.scrollback.size,
                )
            }

            override fun selectAllVisible() {
                selectionManager.selectAllVisible(
                    screenState.snapshot.rows,
                    screenState.snapshot.cols,
                    screenState.visibleLineIndex(0),
                )
            }

            override fun finishSelection() {
                selectionManager.endSelection()
            }

            override fun copySelection(): String {
                val text = selectionManager.getSelectedText(screenState.snapshot, screenState.scrollbackPosition)
                if (text.isNotEmpty()) {
                    clipboardManager.setText(AnnotatedString(text))
                    selectionManager.clearSelection()
                }
                return text
            }

            override fun clearSelection() {
                selectionManager.clearSelection()
            }
        }
    }

    // Compose mode state
    val composeMode = remember(terminalEmulator) {
        ComposeMode()
    }
    val openCommandEditor = {
        review.resumeLiveOutput()
        imeInputView?.hideIme()
        selectionController.clearSelection()
        commandEditor.activate()
    }

    // Compose controller - expose API for external control
    val composeController = remember(terminalEmulator, composeMode, keyboardHandler, selectionController) {
        object : ComposeController {
            override val isComposeModeActive: Boolean
                get() = composeMode.isActive

            override fun startComposeMode() {
                selectionController.clearSelection()
                composeMode.activate()
            }

            override fun stopComposeMode() {
                // Flush any in-flight IME composition into the terminal before leaving
                // compose mode, so the user's typing isn't silently dropped on toggle off.
                composeMode.commit()?.let { text ->
                    terminalEmulator.commands.execute {
                        terminalEmulator.batchOutput {
                            text.codePoints().forEach { terminalEmulator.dispatchCharacter(0, it) }
                        }
                    }
                }
                composeMode.deactivate()
            }

            override fun toggleComposeMode() {
                if (composeMode.isActive) {
                    stopComposeMode()
                } else {
                    startComposeMode()
                }
            }

            override fun syncImeShortcutInputMode(mode: ImeShortcutInputMode) {
                imeInputView?.syncShortcutInputMode(mode)
            }

            override fun getComposedText(): String = composeMode.buffer

            override val pendingDeadChar: Int
                get() = keyboardHandler.pendingDeadChar
        }
    }

    // Wire compose mode into keyboard handler
    LaunchedEffect(composeMode) {
        keyboardHandler.composeMode = composeMode
    }

    // Provide selection controller to caller and keyboard handler
    LaunchedEffect(selectionController) {
        keyboardHandler.selectionController = selectionController
        onSelectionControllerAvailable?.invoke(selectionController)
    }

    // Update keyboard handler modes without triggering recomposition
    LaunchedEffect(keyboardHandler, rightAltMode, delKeyMode) {
        keyboardHandler.rightAltMode = rightAltMode
        keyboardHandler.delKeyMode = delKeyMode
    }

    // Provide compose controller to caller
    LaunchedEffect(composeController) {
        onComposeControllerAvailable?.invoke(composeController)
    }

    // Scroll controller implementation
    val scrollController = remember(screenState, scrollOffset, scope, maxScroll) {
        object : ScrollController {
            override val scrollbackPosition: Int
                get() = screenState.scrollbackPosition

            override val maxScrollback: Int
                get() = screenState.snapshot.scrollback.size

            override fun scrollToBottom() {
                screenState.scrollToBottom()
                scope.launch {
                    scrollOffset.snapTo(0f)
                }
            }

            override fun scrollToTop() {
                screenState.scrollToTop()
                scope.launch {
                    scrollOffset.snapTo(maxScroll)
                }
            }

            override fun scrollBy(lines: Int) {
                val newPosition = (screenState.scrollbackPosition + lines)
                    .coerceIn(0, maxScrollback)
                screenState.scrollBy(newPosition - screenState.scrollbackPosition)
                scope.launch {
                    scrollOffset.snapTo(newPosition * baseCharHeight)
                }
            }
        }
    }

    // Provide scroll controller to caller
    LaunchedEffect(scrollController) {
        onScrollControllerAvailable?.invoke(scrollController)
    }

    // Sync compose mode active state to ImeInputView so onCreateInputConnection returns the
    // correct outAttrs (and restartInput is called to apply the change).
    LaunchedEffect(composeMode.isActive, imeInputView) {
        imeInputView?.isComposeModeActive = composeMode.isActive
    }

    // Coroutine scope for animations
    val coroutineScope = rememberCoroutineScope()

    // Last tap tracking for double-tap detection.
    // Stored as plain vars in a remembered holder so writes don't trigger recomposition.
    val tapTracker = remember(terminalEmulator) {
        object {
            var lastTimestamp = 0L
            var lastPosition = Offset.Zero
        }
    }

    // Setup keyboard input callback to reset scroll position
    LaunchedEffect(screenState, scrollOffset) {
        keyboardHandler.onInputProcessed = {
            screenState.scrollToBottom()
            coroutineScope.launch {
                scrollOffset.snapTo(0f)
            }
        }
    }
    val viewConfiguration = LocalViewConfiguration.current

    val resizePaused = remember(terminalEmulator) { AtomicBoolean(resizeSuspended) }
    val resizeGeneration = remember(terminalEmulator) { AtomicLong() }
    SideEffect {
        if (resizePaused.getAndSet(resizeSuspended) != resizeSuspended) resizeGeneration.incrementAndGet()
        if (!resizeSuspended) {
            retainedWidth = measuredWidth
            retainedHeight = measuredHeight
        }
    }
    DisposableEffect(resizeGeneration) {
        onDispose { resizeGeneration.incrementAndGet() }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged {
                measuredWidth = it.width
                measuredHeight = it.height
            }
            .then(
                if (keyboardEnabled) {
                    Modifier
                        .focusable()
                        .onPreviewKeyEvent { event ->
                            if (isReviewMode) {
                                // Navigation belongs to review. Never forward an unhandled key to the shell.
                                if (accessibilityView?.hasFocus() == true && event.nativeKeyEvent.keyCode != KeyEvent.KEYCODE_TAB) {
                                    accessibilityView?.reviewKey(event.nativeKeyEvent)
                                    true
                                } else {
                                    false
                                }
                            } else if (commandEditor.isActive || searchRequested) {
                                false
                            } else if (showControls && currentInputView?.hasFocus() != true) {
                                false
                            } else {
                                keyboardHandler.onKeyEvent(event)
                            }
                        }
                } else {
                    Modifier
                },
            ),
    ) {
        // Resize terminal when dimensions change
        LaunchedEffect(
            terminalEmulator,
            availableWidth,
            availableHeight,
            forcedSize,
            baseCharWidth,
            baseCharHeight,
            resizeSuspended,
        ) {
            val generation = resizeGeneration.incrementAndGet()
            if (resizeSuspended) return@LaunchedEffect
            if (availableWidth == 0 || availableHeight == 0 || baseCharWidth <= 0f || baseCharHeight <= 0f) {
                return@LaunchedEffect
            }

            // Use base dimensions for terminal sizing (not zoomed dimensions)
            val newCols =
                forcedSize?.second ?: charsPerDimension(availableWidth, baseCharWidth)
            val newRows =
                forcedSize?.first ?: charsPerDimension(availableHeight, baseCharHeight)

            val widthPixels =
                if (forcedSize == null) availableWidth else ceil(newCols * baseCharWidth).toInt()
            val heightPixels =
                if (forcedSize == null) availableHeight else ceil(newRows * baseCharHeight).toInt()
            val dimensions = terminalEmulator.dimensions
            if (
                newRows != dimensions.rows ||
                newCols != dimensions.columns ||
                widthPixels != dimensions.widthPixels ||
                heightPixels != dimensions.heightPixels
            ) {
                terminalEmulator.commands.execute {
                    if (!resizePaused.get() && resizeGeneration.get() == generation) {
                        val current = terminalEmulator.dimensions
                        if (current.rows != newRows || current.columns != newCols ||
                            current.widthPixels != widthPixels || current.heightPixels != heightPixels
                        ) {
                            terminalEmulator.resize(newRows, newCols, widthPixels, heightPixels)
                        }
                    }
                }
            }
        }

        // Use base dimensions for terminal sizing (not zoomed dimensions)
        val newCols =
            if (resizeSuspended) screenState.snapshot.cols else forcedSize?.second ?: charsPerDimension(availableWidth, baseCharWidth)
        val newRows =
            if (resizeSuspended) screenState.snapshot.rows else forcedSize?.first ?: charsPerDimension(availableHeight, baseCharHeight)

        // Auto-scroll to bottom when new content arrives (if not manually scrolled)
        LaunchedEffect(screenState) {
            snapshotFlow { screenState.snapshot.lines.size to screenState.snapshot.scrollback.size }
                .collect {
                    // Only auto-scroll if user was already at bottom
                    if (screenState.scrollbackPosition == 0) {
                        screenState.scrollToBottom()
                        scrollOffset.snapTo(0f)
                    }
                }
        }

        // Sync scrollOffset when scrollbackPosition changes externally (but not during user scrolling)
        LaunchedEffect(screenState.scrollbackPosition) {
            val targetOffset = screenState.scrollbackPosition * baseCharHeight
            if (!isUserScrolling && !scrollOffset.isRunning && scrollOffset.value != targetOffset) {
                scrollOffset.snapTo(targetOffset)
            }
        }

        // Calculate actual terminal dimensions in pixels
        val terminalWidthPx = newCols * baseCharWidth
        val terminalHeightPx = newRows * baseCharHeight

        // Draw terminal content with context menu overlay
        Box(
            modifier = (
                if (forcedSize != null && !isZooming && zoomScale == 1f) {
                    // Add border outside the terminal content (only when not zooming)
                    Modifier
                        .size(
                            width = with(density) { terminalWidthPx.toDp() },
                            height = with(density) { terminalHeightPx.toDp() },
                        )
                        .border(
                            width = TERMINAL_BORDER_WIDTH,
                            color = Color(0xFF4CAF50).copy(alpha = 0.6f),
                        )
                } else {
                    if (showControls) Modifier.fillMaxWidth().height(with(density) { availableHeight.toDp() }) else Modifier.fillMaxSize()
                }
                ).then(if (showControls) Modifier.clipToBounds() else Modifier)
                .pointerInput(terminalEmulator, baseCharWidth, baseCharHeight, isReviewMode, touchExplorationEnabled) {
                    val touchSlopSquared =
                        viewConfiguration.touchSlop * viewConfiguration.touchSlop
                    var scrollJob: Job? = null
                    coroutineScope {
                        awaitEachGesture {
                            var gestureType: GestureType = GestureType.Undetermined
                            val down = awaitFirstDown(requireUnconsumed = true)
                            if (isReviewMode || touchExplorationEnabled) return@awaitEachGesture
                            val isFinger = down.type == PointerType.Touch
                            val releaseFilter = SelectionReleaseFilter<SelectionRange>()
                            val selectionEdgeReach = SelectionEdgeReach(
                                size.width.toFloat(),
                                size.height.toFloat(),
                                with(density) { SELECTION_EDGE_INSET.toPx() },
                                with(density) { SELECTION_EDGE_TRANSITION.toPx() },
                            )
                            fun selectionPoint(raw: Offset, edgeReach: Boolean = isFinger): Offset {
                                val point = if (edgeReach) {
                                    selectionEdgeReach.position(raw)
                                } else {
                                    raw
                                }
                                val snapshot = screenState.snapshot
                                val maxX = (snapshot.cols * baseCharWidth - minOf(0.5f, baseCharWidth / 2f)).coerceAtLeast(0f)
                                val maxY = (snapshot.rows * baseCharHeight - minOf(0.5f, baseCharHeight / 2f)).coerceAtLeast(0f)
                                return Offset(point.x.coerceIn(0f, maxX), point.y.coerceIn(0f, maxY))
                            }
                            var autoScrollPointer = down.position
                            var autoScrolled = false
                            var onAutoScroll: (() -> Unit)? = null
                            var autoScrollJob: Job? = null
                            fun startAutoScroll() {
                                if (autoScrollJob != null) return
                                autoScrollJob = launch {
                                    var fractionalRows = 0f
                                    while (true) {
                                        delay(16)
                                        val velocity = selectionAutoScrollVelocity(
                                            autoScrollPointer.y,
                                            size.height.toFloat(),
                                            with(density) { SELECTION_AUTO_SCROLL_EDGE.toPx() },
                                        )
                                        if (velocity == 0f) {
                                            fractionalRows = 0f
                                            continue
                                        }
                                        fractionalRows += abs(velocity) * 0.016f
                                        val rows = fractionalRows.toInt()
                                        if (rows == 0) continue
                                        fractionalRows -= rows
                                        val previous = screenState.scrollbackPosition
                                        screenState.scrollBy(if (velocity > 0f) rows else -rows)
                                        if (screenState.scrollbackPosition != previous) {
                                            autoScrolled = true
                                            onAutoScroll?.invoke()
                                        }
                                    }
                                }
                            }
                            fun selectAt(position: Offset, time: Long) {
                                val target = selectionPoint(position)
                                val col = (target.x / baseCharWidth).toInt().coerceIn(0, screenState.snapshot.cols - 1)
                                val row = (target.y / baseCharHeight).toInt().coerceIn(0, screenState.snapshot.rows - 1)
                                selectionManager.updateSelection(
                                    screenState.visibleLineIndex(row),
                                    textPaint.logicalColumn(screenState, row, col, baseCharWidth),
                                )
                                selectionManager.adjustSelectionForMode(
                                    screenState.snapshot.cols,
                                    screenState.snapshot,
                                    screenState.scrollbackPosition,
                                )
                                selectionManager.selectionRange?.let { releaseFilter.record(it, time) }
                                magnifierFingerPosition = position
                                magnifierTargetPosition = target
                            }
                            scrollJob?.cancel()

                            // 1a. Check for double-tap to start word selection
                            val isDoubleTap = (down.uptimeMillis - tapTracker.lastTimestamp) < viewConfiguration.doubleTapTimeoutMillis &&
                                (down.position - tapTracker.lastPosition).getDistanceSquared() < touchSlopSquared

                            if (isDoubleTap) {
                                gestureType = GestureType.Selection
                                val target = selectionPoint(down.position)
                                val tapCol = (target.x / baseCharWidth).toInt()
                                    .coerceIn(0, screenState.snapshot.cols - 1)
                                val tapRow = (target.y / baseCharHeight).toInt()
                                    .coerceIn(0, screenState.snapshot.rows - 1)
                                selectionManager.startSelection(tapRow, textPaint.logicalColumn(screenState, tapRow, tapCol, baseCharWidth), screenState.snapshot.cols, SelectionMode.WORD, screenState.snapshot, screenState.scrollbackPosition)
                                selectionManager.selectionRange?.let { releaseFilter.record(it, down.uptimeMillis) }
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                showMagnifier = true
                                magnifierFingerPosition = down.position
                                magnifierTargetPosition = target
                                onAutoScroll = { if (selectionManager.isSelecting) selectAt(autoScrollPointer, android.os.SystemClock.uptimeMillis()) }
                                startAutoScroll()
                                tapTracker.lastTimestamp = 0L // prevent triple-tap double triggers
                            }

                            // 1. Check if touching a selection handle first
                            if (gestureType == GestureType.Undetermined && selectionManager.mode != SelectionMode.NONE && !selectionManager.isSelecting) {
                                val range = selectionManager.selectionRange
                                if (range != null) {
                                    val start = range.getStartPosition()
                                    val end = range.getEndPosition()
                                    val firstVisible = screenState.visibleLineIndex(0)
                                    val startViewportRow = start.first - firstVisible
                                    val endViewportRow = end.first - firstVisible
                                    val visualRange = SelectionRange(
                                        if (startViewportRow in 0 until screenState.snapshot.rows) startViewportRow else -10000,
                                        if (startViewportRow in 0 until screenState.snapshot.rows) textPaint.visualColumn(screenState, startViewportRow, start.second, baseCharWidth) else 0,
                                        if (endViewportRow in 0 until screenState.snapshot.rows) endViewportRow else -10000,
                                        if (endViewportRow in 0 until screenState.snapshot.rows) textPaint.visualColumn(screenState, endViewportRow, end.second, baseCharWidth) else 0,
                                    )
                                    val (touchingStart, touchingEnd) = isTouchingHandle(
                                        down.position,
                                        visualRange,
                                        baseCharWidth,
                                        baseCharHeight,
                                        with(density) {
                                            if (selectionManager.mode == SelectionMode.LINE) {
                                                LINE_HANDLE_HIT_RADIUS.toPx()
                                            } else {
                                                HANDLE_HIT_RADIUS.toPx()
                                            }
                                        },
                                        selectionManager.mode,
                                        size.width.toFloat(),
                                        with(density) { LINE_HANDLE_WIDTH.toPx() },
                                        with(density) { LINE_HANDLE_GAP.toPx() },
                                    )
                                    if (touchingStart || touchingEnd) {
                                        gestureType = GestureType.HandleDrag
                                        isDraggingHandle = true
                                        selectionManager.restoreSelectionRange(SelectionRange(start.first, start.second, end.first, end.second))
                                        val anchor = if (touchingStart) start else end
                                        val anchorVisualCol = if (touchingStart) visualRange.startCol else visualRange.endCol
                                        val grabOffset = Offset(
                                            if (selectionManager.mode == SelectionMode.LINE) 0f else (anchorVisualCol + 0.5f) * baseCharWidth - down.position.x,
                                            ((if (touchingStart) visualRange.startRow else visualRange.endRow) + 0.5f) * baseCharHeight - down.position.y,
                                        )
                                        fun handlePoint(position: Offset): Offset {
                                            val target = if (isFinger) {
                                                selectionHandleDragPosition(
                                                    position,
                                                    down.position,
                                                    down.position + grabOffset,
                                                    size.width.toFloat(),
                                                    size.height.toFloat(),
                                                    with(density) { SELECTION_EDGE_INSET.toPx() },
                                                )
                                            } else {
                                                position + grabOffset
                                            }
                                            return selectionPoint(target, edgeReach = false)
                                        }
                                        val handleFilter = SelectionReleaseFilter<SelectionRange>()
                                        selectionManager.selectionRange?.let { handleFilter.record(it, down.uptimeMillis) }
                                        showMagnifier = true
                                        magnifierFingerPosition = down.position
                                        magnifierTargetPosition = handlePoint(down.position)

                                        // Local variable to keep track of which handle we are moving in case they cross
                                        var isMovingStart = touchingStart

                                        var releaseTime = down.uptimeMillis
                                        fun dragHandle(position: Offset, time: Long) {
                                            val target = handlePoint(position)
                                            val newCol = (target.x / baseCharWidth).toInt()
                                                .coerceIn(0, screenState.snapshot.cols - 1)
                                            val newRow = (target.y / baseCharHeight).toInt()
                                                .coerceIn(0, screenState.snapshot.rows - 1)
                                            val current = selectionManager.selectionRange
                                            if (current != null) {
                                                val result = applyHandleDrag(
                                                    startRow = current.startRow,
                                                    startCol = current.startCol,
                                                    endRow = current.endRow,
                                                    endCol = current.endCol,
                                                    isMovingStart = isMovingStart,
                                                    newRow = screenState.visibleLineIndex(newRow),
                                                    newCol = if (selectionManager.mode == SelectionMode.LINE) {
                                                        if (isMovingStart) 0 else screenState.snapshot.cols - 1
                                                    } else {
                                                        textPaint.logicalColumn(screenState, newRow, newCol, baseCharWidth)
                                                    },
                                                )
                                                isMovingStart = result.isMovingStart
                                                selectionManager.updateSelectionStart(result.startRow, result.startCol)
                                                selectionManager.updateSelectionEnd(result.endRow, result.endCol)
                                                selectionManager.adjustSelectionForMode(
                                                    screenState.snapshot.cols,
                                                    screenState.snapshot,
                                                    screenState.scrollbackPosition,
                                                )
                                                selectionManager.selectionRange?.let { handleFilter.record(it, time) }
                                            }
                                            magnifierFingerPosition = position
                                            magnifierTargetPosition = target
                                        }
                                        onAutoScroll = { dragHandle(autoScrollPointer, android.os.SystemClock.uptimeMillis()) }
                                        startAutoScroll()
                                        try {
                                            while (true) {
                                                val event = awaitPointerEvent(PointerEventPass.Main)
                                                val change = event.changes.find { it.id == down.id } ?: break
                                                releaseTime = change.uptimeMillis
                                                if (!change.pressed) break
                                                autoScrollPointer = change.position
                                                dragHandle(change.position, change.uptimeMillis)
                                                change.consume()
                                            }
                                        } finally {
                                            isDraggingHandle = false
                                            autoScrollJob?.cancel()
                                        }

                                        if (isFinger && !autoScrolled) {
                                            handleFilter.resultAtRelease(releaseTime)?.let(selectionManager::restoreSelectionRange)
                                        }
                                        selectionManager.adjustSelectionForMode(
                                            screenState.snapshot.cols,
                                            screenState.snapshot,
                                            screenState.scrollbackPosition,
                                        )

                                        showMagnifier = false
                                        // Don't auto-show menu again after dragging handle
                                        return@awaitEachGesture
                                    }
                                }
                            }

                            // 2. Start long press detection for selection
                            // Only start selection if no selection is already active
                            var longPressDetected = false
                            var gestureEnded = false
                            val longPressJob = if (gestureType == GestureType.Undetermined) {
                                launch {
                                    delay(viewConfiguration.longPressTimeoutMillis)
                                    // Only trigger long press if gesture is still undetermined AND still in progress
                                    if (gestureType == GestureType.Undetermined &&
                                        selectionManager.mode == SelectionMode.NONE &&
                                        !gestureEnded
                                    ) {
                                        longPressDetected = true
                                        gestureType = GestureType.Selection

                                        // Start selection
                                        val target = selectionPoint(down.position)
                                        val col = (target.x / baseCharWidth).toInt()
                                            .coerceIn(0, screenState.snapshot.cols - 1)
                                        val row = (target.y / baseCharHeight).toInt()
                                            .coerceIn(0, screenState.snapshot.rows - 1)
                                        selectionManager.startSelection(
                                            row,
                                            textPaint.logicalColumn(screenState, row, col, baseCharWidth),
                                            screenState.snapshot.cols,
                                            SelectionMode.CHARACTER,
                                            screenState.snapshot,
                                            screenState.scrollbackPosition,
                                        )
                                        selectionManager.selectionRange?.let {
                                            releaseFilter.record(it, down.uptimeMillis + viewConfiguration.longPressTimeoutMillis)
                                        }
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        showMagnifier = true
                                        magnifierFingerPosition = down.position
                                        magnifierTargetPosition = target
                                        onAutoScroll = { if (selectionManager.isSelecting) selectAt(autoScrollPointer, android.os.SystemClock.uptimeMillis()) }
                                        startAutoScroll()
                                    }
                                }
                            } else {
                                null
                            }

                            // 3. Setup tracking for velocity and multi-touch
                            val velocityTracker = VelocityTracker()
                            val primaryPointerId = down.id
                            var selectionReleaseTime = down.uptimeMillis
                            velocityTracker.addPosition(down.uptimeMillis, down.position)

                            var secondPointer: PointerInputChange? = null
                            val multiTouchTimeout = down.uptimeMillis + WAIT_FOR_SECOND_TOUCH_MS
                            var panAccumulator = Offset.Zero
                            var initialScrollOffset = 0f
                            var singleTouch = true
                            var pendingPageDrag = 0f
                            val pagingCandidate = currentOnPageGesture != null &&
                                down.position.x <= size.width / 3f &&
                                selectionManager.mode == SelectionMode.NONE

                            // 4. Main event loop
                            var gestureCancelled = false
                            try {
                                while (true) {
                                    val event: PointerEvent =
                                        awaitPointerEvent(PointerEventPass.Main)

                                    // Use the same pointer that started the gesture for consistency
                                    val primaryChange = event.changes.find { it.id == primaryPointerId }
                                    val change = primaryChange ?: event.changes.first()
                                    // An ancestor can claim a session swipe in Initial.
                                    // Consumed movement reads as zero, so continuing would
                                    // incorrectly classify that swipe as a terminal tap.
                                    if (event.changes.any { it.isConsumed }) {
                                        gestureCancelled = true
                                        break
                                    }
                                    selectionReleaseTime = change.uptimeMillis
                                    if (gestureType == GestureType.Selection && primaryChange?.pressed != true) break
                                    autoScrollPointer = change.position

                                    // Track velocity for all events, including the final UP event.
                                    // addPointerInputChange handles historical positions for better accuracy.
                                    velocityTracker.addPointerInputChange(change)

                                    val dragAmount = change.positionChange()
                                    panAccumulator += dragAmount
                                    if (event.changes.count { it.pressed } > 1) {
                                        singleTouch = false
                                    }

                                    // 4a. Check for multi-touch (zoom)
                                    // Only allow zoom if we are still undetermined and within the initial grace period.
                                    if (gestureType == GestureType.Undetermined && change.uptimeMillis <= multiTouchTimeout && event.changes.size > 1) {
                                        secondPointer =
                                            event.changes.firstOrNull { it.id != primaryPointerId && it.pressed }
                                        if (secondPointer != null) break
                                    }

                                    // 4b. Determine gesture if still undetermined
                                    if (gestureType == GestureType.Undetermined && !longPressDetected) {
                                        // Ignore touch slop if within multi-touch grace period
                                        val isGracePeriod = change.uptimeMillis <= multiTouchTimeout

                                        if (!isGracePeriod && panAccumulator.getDistanceSquared() > touchSlopSquared) {
                                            longPressJob?.cancel()
                                            gestureType = if (pagingCandidate && singleTouch &&
                                                currentOnPageGesture != null &&
                                                abs(panAccumulator.y) > abs(panAccumulator.x)
                                            ) {
                                                GestureType.Page
                                            } else {
                                                GestureType.Scroll
                                            }
                                            isUserScrolling = gestureType == GestureType.Scroll
                                            if (gestureType == GestureType.Page) {
                                                // Include movement accumulated during touch slop and the zoom grace period.
                                                pendingPageDrag = -panAccumulator.y + dragAmount.y
                                            }
                                            // Adjust initialScrollOffset so (initial + panAccumulator) matches current offset
                                            initialScrollOffset = scrollOffset.value - panAccumulator.y
                                        }
                                    }

                                    // 4c. Handle based on gesture type
                                    when (gestureType) {
                                        GestureType.Selection -> {
                                            if (selectionManager.isSelecting && change.pressed) {
                                                selectAt(change.position, change.uptimeMillis)
                                            }
                                        }

                                        GestureType.Page -> {
                                            // Stop paging for the rest of a gesture if another finger joins.
                                            if (singleTouch) {
                                                pendingPageDrag -= dragAmount.y
                                                val step = baseCharHeight * 5f
                                                val pages = (pendingPageDrag / step).toInt()
                                                repeat(abs(pages)) {
                                                    currentOnPageGesture?.invoke(
                                                        if (pages > 0) VTermKey.PAGEDOWN else VTermKey.PAGEUP,
                                                    )
                                                }
                                                pendingPageDrag -= pages * step
                                            }
                                        }

                                        GestureType.Scroll -> {
                                            // Update scroll offset using total pan from the start of the gesture
                                            // to avoid stuttering from stale scrollOffset.value.
                                            val currentMaxScroll =
                                                screenState.snapshot.scrollback.size * baseCharHeight
                                            val newOffset = (initialScrollOffset + panAccumulator.y)
                                                .coerceIn(0f, currentMaxScroll)

                                            // Cancel any ongoing scroll or fling and snap to the new position.
                                            // Using launch with cancel ensures the latest snap always wins.
                                            scrollJob?.cancel()
                                            scrollJob = launch {
                                                scrollOffset.snapTo(newOffset)
                                            }

                                            // Update terminal buffer scrollback position
                                            val scrolledLines =
                                                (newOffset / baseCharHeight).toInt()
                                            screenState.scrollBy(scrolledLines - screenState.scrollbackPosition)
                                        }

                                        else -> {}
                                    }

                                    if (event.changes.all { !it.pressed }) break
                                    change.consume()
                                }
                            } finally {
                                gestureEnded = true
                                longPressJob?.cancel()
                                isUserScrolling = false
                                autoScrollJob?.cancel()
                            }
                            if (gestureCancelled) {
                                showMagnifier = false
                                tapTracker.lastTimestamp = 0L
                                return@awaitEachGesture
                            }

                            // 5. Handle zoom if multi-touch was detected
                            if (secondPointer != null) {
                                longPressJob?.cancel()
                                gestureType = GestureType.Zoom

                                // Handle zoom using Compose's built-in gesture calculations
                                isZooming = true

                                val centerX = (down.position.x + secondPointer.position.x) / 2f
                                val centerY = (down.position.y + secondPointer.position.y) / 2f
                                zoomOrigin = TransformOrigin(
                                    pivotFractionX = centerX / size.width,
                                    pivotFractionY = centerY / size.height,
                                )

                                while (true) {
                                    val event = awaitPointerEvent()
                                    if (event.changes.all { !it.pressed }) break

                                    if (event.changes.size > 1) {
                                        val gestureZoom = event.calculateZoom()
                                        val gesturePan = event.calculatePan()

                                        val oldScale = zoomScale
                                        val newScale =
                                            (oldScale * gestureZoom).coerceIn(
                                                MIN_ZOOM_SCALE,
                                                MAX_ZOOM_SCALE,
                                            )

                                        zoomOffset += gesturePan
                                        zoomScale = newScale

                                        event.changes.forEach { it.consume() }
                                    }
                                }

                                // Gesture ended - reset
                                isZooming = false
                                zoomScale = 1f
                                zoomOffset = Offset.Zero

                                return@awaitEachGesture
                            }

                            // 6. Handle the completed gesture
                            when (gestureType) {
                                GestureType.Scroll -> {
                                    // Apply fling animation
                                    val velocity = velocityTracker.calculateVelocity()
                                    scrollJob?.cancel()
                                    scrollJob = launch {
                                        scrollOffset.animateDecay(
                                            initialVelocity = velocity.y,
                                            animationSpec = splineBasedDecay(density),
                                        ) {
                                            // Update terminal buffer during animation
                                            val scrolledLines =
                                                (value / baseCharHeight).toInt()
                                            screenState.scrollBy(scrolledLines - screenState.scrollbackPosition)
                                        }
                                    }
                                }

                                GestureType.Selection -> {
                                    showMagnifier = false
                                    if (selectionManager.isSelecting) {
                                        if (isFinger && !autoScrolled) {
                                            releaseFilter.resultAtRelease(selectionReleaseTime)
                                                ?.let(selectionManager::restoreSelectionRange)
                                        }
                                        selectionManager.endSelection()
                                    }
                                }

                                GestureType.Undetermined -> {
                                    // This is a tap. If a selection is active, clear it.
                                    // Otherwise, check for hyperlink or forward the tap.
                                    if (selectionManager.mode != SelectionMode.NONE) {
                                        selectionManager.clearSelection()
                                    } else {
                                        // Check if tap is on a hyperlink
                                        val tapCol = (down.position.x / baseCharWidth).toInt()
                                            .coerceIn(0, screenState.snapshot.cols - 1)
                                        val tapRow = (down.position.y / baseCharHeight).toInt()
                                            .coerceIn(0, screenState.snapshot.rows - 1)
                                        val hyperlinkUrl = screenState.getHyperlinkUrlAt(
                                            tapRow,
                                            textPaint.logicalColumn(screenState, tapRow, tapCol, baseCharWidth),
                                            terminalEmulator.autoDetectUrls,
                                        )

                                        if (hyperlinkUrl != null) {
                                            // User tapped on a hyperlink
                                            currentOnHyperlinkClick(hyperlinkUrl)
                                        } else {
                                            // Request focus when terminal is tapped to show keyboard
                                            if (currentKeyboardEnabled) {
                                                focusRequester.requestFocus()
                                                if (currentShouldShowIme) imeInputView?.showIme()
                                            }
                                            currentOnTerminalTap()
                                        }
                                    }
                                    // Record tap for double-tap detection
                                    tapTracker.lastTimestamp = down.uptimeMillis
                                    tapTracker.lastPosition = down.position
                                }

                                else -> {}
                            }
                        }
                    }
                },
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(backgroundColor)
                    .clearAndSetSemantics {
                        // The native accessibility surface exposes the rendered terminal text.
                    }
                    .clipToBounds()
                    .graphicsLayer {
                        translationX = zoomOffset.x * zoomScale
                        translationY = zoomOffset.y * zoomScale
                        scaleX = zoomScale
                        scaleY = zoomScale
                        transformOrigin = zoomOrigin
                    },
            ) {
                val reviewOffset = if (isReviewMode) {
                    Modifier.graphicsLayer { translationX = -review.firstColumn * baseCharWidth }
                } else {
                    Modifier
                }
                Box(
                    Modifier.fillMaxSize().then(reviewOffset).drawWithContent {
                        val snapshot = screenState.snapshot
                        terminalInversion.reset()
                        if (inverseSelection(selectionBackgroundColor, selectionForegroundColor) && selectionManager.selectionRange != null) {
                            for (row in 0 until snapshot.rows) {
                                terminalInversion.selectLine(
                                    screenState.getVisibleLine(row),
                                    row,
                                    screenState.visibleLineIndex(row),
                                    selectionManager,
                                    textPaint.layout(screenState, row, baseCharWidth),
                                    baseCharWidth,
                                    baseCharHeight,
                                )
                            }
                        }
                        val cursorVisible = snapshot.cursorVisible && screenState.scrollbackPosition == 0 && cursorBlinkVisible &&
                            snapshot.cursorRow in 0 until snapshot.rows && snapshot.cursorCol in 0 until snapshot.cols
                        val cursorLine = if (cursorVisible) screenState.getVisibleLine(snapshot.cursorRow) else null
                        val cursorCol = cursorLine?.let { cursorLeadColumn(it, snapshot.cursorCol) } ?: 0
                        val visualCol = if (cursorVisible) textPaint.visualColumn(screenState, snapshot.cursorRow, cursorCol, baseCharWidth) else 0
                        val cursorRect = if (cursorLine != null) {
                            cursorBounds(
                                snapshot.cursorRow,
                                visualCol,
                                cursorLine.cells.width(cursorCol).coerceAtLeast(1),
                                baseCharWidth,
                                baseCharHeight,
                                snapshot.cursorShape,
                                textPaint.resolvedRtl(screenState, snapshot.cursorRow, cursorCol, baseCharWidth),
                            )
                        } else {
                            null
                        }
                        if (cursorRect != null && snapshot.cursorColor == Color.Unspecified) terminalInversion.cursor(cursorRect)
                        terminalInversion.draw(drawContext.canvas.nativeCanvas) {
                            drawContent()
                            if (cursorLine != null && composeController.pendingDeadChar != 0) {
                                val cells = cursorLine.cells
                                val fixedSelection = !inverseSelection(selectionBackgroundColor, selectionForegroundColor) &&
                                    (
                                        selectionManager.isCellSelected(screenState.visibleLineIndex(snapshot.cursorRow), cursorCol, cursorLine) ||
                                            (cells.width(cursorCol) == 2 && selectionManager.isCellSelected(screenState.visibleLineIndex(snapshot.cursorRow), cursorCol + 1, cursorLine))
                                        )
                                val color = if (fixedSelection) {
                                    selectionForegroundColor.takeUnless { it == Color.Unspecified } ?: Color.Black
                                } else if (cells.flags(cursorCol) and 32 != 0) {
                                    cells.background(cursorCol)
                                } else {
                                    cells.foreground(cursorCol)
                                }
                                drawPendingDeadChar(
                                    snapshot.cursorRow,
                                    visualCol,
                                    baseCharWidth,
                                    baseCharHeight,
                                    color,
                                    composeController.pendingDeadChar,
                                    baseCharBaseline,
                                    textPaint,
                                )
                            }
                        }
                        if (cursorRect != null && snapshot.cursorColor != Color.Unspecified && snapshot.cursorShape != CursorShape.BLOCK) {
                            drawRect(snapshot.cursorColor, Offset(cursorRect.left, cursorRect.top), Size(cursorRect.width(), cursorRect.height()))
                        }
                    }.graphicsLayer { }, // Record the rows once for both cursor inversion passes.
                ) {
                    TerminalRows(
                        cursorPhaseVisible = { cursorBlinkVisible },
                        screenState = screenState,
                        charWidth = baseCharWidth,
                        charHeight = baseCharHeight,
                        charBaseline = baseCharBaseline,
                        textPaint = textPaint,
                        underlinePaint = underlinePaint,
                        defaultFg = foregroundColor,
                        defaultBg = backgroundColor,
                        autoDetectUrls = terminalEmulator.autoDetectUrls,
                        selectionManager = selectionManager,
                        selectionBackgroundColor = selectionBackgroundColor,
                        selectionForegroundColor = selectionForegroundColor,
                    )
                }

                Canvas(modifier = Modifier.fillMaxSize()) {
                    val snapshot = screenState.snapshot

                    // Draw compose mode overlay
                    if (composeMode.isActive && !commandEditor.isActive && screenState.scrollbackPosition == 0) {
                        drawComposeOverlay(
                            buffer = composeMode.buffer,
                            cursorRow = snapshot.cursorRow,
                            cursorCol = textPaint.visualColumn(screenState, snapshot.cursorRow, snapshot.cursorCol, baseCharWidth),
                            totalCols = snapshot.cols,
                            charWidth = baseCharWidth,
                            charHeight = baseCharHeight,
                            charBaseline = baseCharBaseline,
                            textPaint = textPaint,
                        )
                    }

                    // Draw selection handles
                    if (selectionManager.mode != SelectionMode.NONE && !selectionManager.isSelecting) {
                        val range = selectionManager.selectionRange
                        if (range != null) {
                            val firstVisible = screenState.visibleLineIndex(0)
                            val startPosition = range.getStartPosition()
                            val endPosition = range.getEndPosition()
                            val sameRow = startPosition.first == endPosition.first
                            val startRow = startPosition.first - firstVisible
                            if (startRow in 0 until snapshot.rows) {
                                drawSelectionHandle(
                                    row = startRow,
                                    col = textPaint.visualColumn(screenState, startRow, startPosition.second, baseCharWidth),
                                    charWidth = baseCharWidth,
                                    charHeight = baseCharHeight,
                                    pointingDown = false,
                                    lineMode = selectionManager.mode == SelectionMode.LINE,
                                    sameRow = sameRow,
                                )
                            }
                            val endRow = endPosition.first - firstVisible
                            if (endRow in 0 until snapshot.rows) {
                                drawSelectionHandle(
                                    row = endRow,
                                    col = textPaint.visualColumn(screenState, endRow, endPosition.second, baseCharWidth),
                                    charWidth = baseCharWidth,
                                    charHeight = baseCharHeight,
                                    pointingDown = true,
                                    lineMode = selectionManager.mode == SelectionMode.LINE,
                                    sameRow = sameRow,
                                )
                            }
                        }
                    }
                }
            }

            if (reviewAvailable) {
                key(review) {
                    AndroidView(
                        factory = { context -> TerminalAccessibilityView(context, review).also { accessibilityView = it } },
                        update = { view ->
                            view.requestInitialFocus = accessibilityOptions.requestInitialFocus
                            view.onMessage = { accessibilityMessage = TerminalAccessibilityMessage(it) }
                            view.onSearch = { searchRequested = true }
                            view.onCompose = if (keyboardEnabled) openCommandEditor else null
                            view.onLink = currentOnHyperlinkClick
                            view.visualColumn = { row, column -> textPaint.visualColumn(if (review.isReviewing) review.screenState else liveScreenState, row, column, baseCharWidth) }
                            view.logicalColumn = { row, column -> textPaint.logicalColumn(if (review.isReviewing) review.screenState else liveScreenState, row, column, baseCharWidth) }
                            view.autoDetectUrls = terminalEmulator.autoDetectUrls
                            view.update(liveScreenState.snapshot, liveScreenState.scrollbackPosition, baseCharWidth, baseCharHeight)
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }

        if (reviewAvailable || commandEditor.isActive || searchRequested) {
            TerminalAccessibilityControls(
                review = review,
                view = accessibilityView,
                showControls = showControls,
                feedbackEnabled = accessibilityEnabled && (accessibilityOptions.announceOutput || accessibilityOptions.announceCursor),
                composeMode = commandEditor,
                keyboardEnabled = keyboardEnabled,
                searchRequested = searchRequested,
                onSearchRequested = { searchRequested = it },
                onCompose = openCommandEditor,
                onSend = { enter ->
                    val text = commandEditor.commit().orEmpty()
                    commandEditor.deactivate()
                    terminalEmulator.commands.execute {
                        terminalEmulator.batchOutput {
                            dispatchText(terminalEmulator, 0, text, true)
                            if (enter) terminalEmulator.dispatchKey(0, VTermKey.ENTER)
                        }
                    }
                    review.returnToInput()
                },
                message = accessibilityMessage,
                onMessage = { accessibilityMessage = TerminalAccessibilityMessage(it) },
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().onSizeChanged { accessibilityControlsHeight = it.height },
            )
        }

        // Magnifying glass
        if (showMagnifier) {
            MagnifyingGlass(
                fingerPosition = magnifierFingerPosition,
                targetPosition = magnifierTargetPosition,
                screenState = screenState,
                baseCharWidth = baseCharWidth,
                baseCharHeight = baseCharHeight,
                baseCharBaseline = baseCharBaseline,
                textPaint = textPaint,
                backgroundColor = backgroundColor,
                foregroundColor = foregroundColor,
                selectionManager = selectionManager,
                autoDetectUrls = terminalEmulator.autoDetectUrls,
                componentWidth = availableWidth,
                componentHeight = availableHeight,
                selectionBackgroundColor = selectionBackgroundColor,
                selectionForegroundColor = selectionForegroundColor,
            )
        }

        // Copy button (+ overflow menu) when text is selected
        if (selectionManager.mode != SelectionMode.NONE && !selectionManager.isSelecting && !isDraggingHandle) {
            val range = selectionManager.selectionRange
            if (range != null) {
                val endPosition = range.getEndPosition()
                val buttonRowWidthPx = with(density) { (COPY_BUTTON_SIZE * 2 + 8.dp).toPx() }
                val buttonHeightPx = with(density) { COPY_BUTTON_SIZE.toPx() }

                val buttonX = (endPosition.second * baseCharWidth)
                    .coerceAtMost(availableWidth - buttonRowWidthPx)
                    .coerceAtLeast(0f)

                // Try placing below the selection first
                val handleHeightPx = with(density) { SELECTION_HANDLE_WIDTH.toPx() }
                val marginPx = with(density) { 8.dp.toPx() }
                val endViewportRow = (endPosition.first - screenState.visibleLineIndex(0))
                    .coerceIn(0, screenState.snapshot.rows - 1)
                var buttonY = (endViewportRow + 1) * baseCharHeight + handleHeightPx + marginPx

                if (buttonY + buttonHeightPx > availableHeight) {
                    // Doesn't fit below, place above the selection (clearing the handle if it's there)
                    // Note: endPosition might have a handle pointing down, but if the selection is
                    // short, we might be overlapping the start handle which points up.
                    buttonY = endViewportRow * baseCharHeight - handleHeightPx - buttonHeightPx - marginPx
                }

                val context = LocalContext.current
                var overflowMenuExpanded by remember { mutableStateOf(false) }

                Box(
                    modifier = Modifier
                        .offset(
                            x = with(density) { buttonX.toDp() },
                            y = with(density) { buttonY.coerceAtLeast(0f).toDp() },
                        ),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FloatingActionButton(
                            onClick = {
                                val selectedText =
                                    selectionManager.getSelectedText(screenState.snapshot, screenState.scrollbackPosition)
                                clipboardManager.setText(AnnotatedString(selectedText))
                                selectionManager.clearSelection()
                            },
                            modifier = Modifier.size(COPY_BUTTON_SIZE),
                            containerColor = Color.White,
                            contentColor = Color.Black,
                        ) {
                            Text(stringResource(R.string.terminal_selection_copy), style = MaterialTheme.typography.labelSmall)
                        }

                        Box {
                            val moreOptionsLabel = stringResource(R.string.terminal_selection_more_options_description)
                            FloatingActionButton(
                                onClick = {
                                    overflowMenuExpanded = true
                                },
                                modifier = Modifier
                                    .size(COPY_BUTTON_SIZE)
                                    .semantics {
                                        contentDescription = moreOptionsLabel
                                        role = Role.Button
                                    },
                                containerColor = Color.White,
                                contentColor = Color.Black,
                            ) {
                                Text(stringResource(R.string.terminal_selection_more_options), style = MaterialTheme.typography.labelSmall)
                            }

                            DropdownMenu(
                                expanded = overflowMenuExpanded,
                                onDismissRequest = {
                                    overflowMenuExpanded = false
                                },
                            ) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.terminal_selection_select_all)) },
                                    onClick = {
                                        selectionController.selectAll()
                                        overflowMenuExpanded = false
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.terminal_selection_select_all_visible)) },
                                    onClick = {
                                        selectionController.selectAllVisible()
                                        overflowMenuExpanded = false
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.terminal_selection_share)) },
                                    onClick = {
                                        val selectedText = selectionManager.getSelectedText(
                                            screenState.snapshot,
                                            screenState.scrollbackPosition,
                                        )
                                        val intent = Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(Intent.EXTRA_TEXT, selectedText)
                                            if (context !is Activity) {
                                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            }
                                        }
                                        try {
                                            context.startActivity(Intent.createChooser(intent, null))
                                        } catch (_: ActivityNotFoundException) {
                                            // No app available to handle the share intent; silently ignore
                                        }
                                        overflowMenuExpanded = false
                                    },
                                )
                                if (onPasteRequest != null) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.terminal_selection_paste)) },
                                        onClick = {
                                            selectionManager.clearSelection()
                                            onPasteRequest()
                                            overflowMenuExpanded = false
                                        },
                                    )
                                }
                                selectionMenuActions.forEach { action ->
                                    DropdownMenuItem(
                                        text = { Text(action.label) },
                                        onClick = {
                                            val selectedText = selectionManager.getSelectedText(
                                                screenState.snapshot,
                                                screenState.scrollbackPosition,
                                            )
                                            if (action.clearSelection) {
                                                selectionManager.clearSelection()
                                            }
                                            overflowMenuExpanded = false
                                            action.onClick(selectedText)
                                        },
                                    )
                                }
                                DropdownMenuItem(
                                    text = {
                                        val modeLabel = when (selectionManager.mode) {
                                            SelectionMode.CHARACTER -> stringResource(R.string.terminal_selection_mode_character)
                                            SelectionMode.WORD -> stringResource(R.string.terminal_selection_mode_word)
                                            else -> stringResource(R.string.terminal_selection_mode_line)
                                        }
                                        Text(modeLabel)
                                    },
                                    onClick = {
                                        selectionController.toggleSelectionMode()
                                        // Keep menu open for easy cycling
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }

        // Hidden AndroidView with custom InputConnection for IME (software keyboard) input
        // This provides proper backspace, enter key, and keyboard type handling
        // Must have non-zero size for Android to accept IME focus
        if (keyboardEnabled) {
            key(keyboardHandler, review) {
                AndroidView(
                    factory = { context ->
                        ImeInputView(context, keyboardHandler).apply {
                            importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
                            // Set up key event handling
                            setOnKeyListener { _, _, event ->
                                if (review.isReviewing) {
                                    accessibilityView?.reviewKey(event)
                                    true
                                } else {
                                    handleRawKeyEvent(event)
                                }
                            }
                            // Store reference for IME control
                            imeInputView = this
                        }
                    },
                    update = { view ->
                        view.onPasteRequest = onPasteRequest
                    },
                    modifier = Modifier
                        .size(1.dp)
                        .focusable()
                        .focusRequester(focusRequester),
                )
            }
        }
    }
}

/**
 * Draw a single terminal line.
 */
@Composable
private fun TerminalRows(
    cursorPhaseVisible: () -> Boolean,
    screenState: TerminalScreenState,
    charWidth: Float,
    charHeight: Float,
    charBaseline: Float,
    textPaint: TextPaint,
    underlinePaint: Paint,
    defaultFg: Color,
    defaultBg: Color,
    autoDetectUrls: Boolean,
    selectionManager: SelectionManager,
    selectionBackgroundColor: Color,
    selectionForegroundColor: Color,
) {
    val rowCount by remember(screenState) { derivedStateOf { screenState.snapshot.rows } }
    val blockCursor by remember(screenState, cursorPhaseVisible) {
        derivedStateOf {
            val s = screenState.snapshot
            if (s.cursorColor != Color.Unspecified && s.cursorShape == CursorShape.BLOCK && s.cursorVisible &&
                screenState.scrollbackPosition == 0 && s.cursorRow in s.lines.indices && s.cursorCol in 0 until s.cols && cursorPhaseVisible()
            ) {
                Triple(s.cursorRow, cursorLeadColumn(s.lines[s.cursorRow], s.cursorCol), s.cursorColor)
            } else {
                null
            }
        }
    }
    Canvas(Modifier.fillMaxSize()) { TerminalFrameTrace.draw(screenState.snapshot) }
    // Every display list covers the viewport, including ink outside its row.
    // Compose re-records changed rows; all backgrounds are below all glyphs.
    for (backgrounds in listOf(true, false)) {
        for (row in 0 until rowCount) {
            val line = remember(screenState, row) { derivedStateOf { screenState.getVisibleLine(row) } }
            val cursor by remember(screenState, row, cursorPhaseVisible) { derivedStateOf { blockCursor?.takeIf { it.first == row } } }
            key(backgrounds, row) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawLine(
                        line = line.value,
                        blockCursorCol = cursor?.second ?: -1,
                        blockCursorColor = cursor?.third ?: Color.Unspecified,
                        aboveLine = if (row > 0) screenState.getVisibleLine(row - 1) else null,
                        belowLine = if (row + 1 < rowCount) screenState.getVisibleLine(row + 1) else null,
                        row = row, charWidth = charWidth,
                        charHeight = charHeight, charBaseline = charBaseline,
                        textPaint = textPaint, underlinePaint = underlinePaint,
                        defaultFg = defaultFg, defaultBg = defaultBg,
                        selectionManager = selectionManager,
                        detectedUrls = if (autoDetectUrls && !backgrounds) screenState.detectedUrlsAt(row) else null,
                        selectionBackgroundColor = selectionBackgroundColor,
                        selectionForegroundColor = selectionForegroundColor,
                        backgroundsOnly = backgrounds,
                        shapedLine = (textPaint as? TerminalTextPaint)?.layout(screenState, row, charWidth, forDrawing = true),
                        selectionRow = screenState.visibleLineIndex(row),
                    )
                }
            }
        }
    }
}

internal fun DrawScope.drawLine(
    line: TerminalLine,
    row: Int,
    charWidth: Float,
    charHeight: Float,
    charBaseline: Float,
    textPaint: TextPaint,
    underlinePaint: Paint,
    defaultFg: Color,
    defaultBg: Color,
    selectionManager: SelectionManager?,
    autoDetectUrls: Boolean = false,
    detectedUrls: Array<String?>? = null,
    selectionBackgroundColor: Color = Color.Unspecified,
    selectionForegroundColor: Color = Color.Unspecified,
    backgroundsOnly: Boolean? = null,
    aboveLine: TerminalLine? = null,
    belowLine: TerminalLine? = null,
    shapedLine: ShapedLine? = null,
    selectionRow: Int = row,
    blockCursorCol: Int = -1,
    blockCursorColor: Color = Color.Unspecified,
) {
    // Standalone callers need the same final-pixel effect as a complete terminal.
    if (backgroundsOnly == null) {
        fun drawPasses() {
            for (backgrounds in listOf(true, false)) {
                drawLine(
                    line, row, charWidth, charHeight, charBaseline, textPaint, underlinePaint,
                    defaultFg, defaultBg, selectionManager, autoDetectUrls, detectedUrls,
                    selectionBackgroundColor, selectionForegroundColor, backgrounds, aboveLine, belowLine,
                    shapedLine, selectionRow, blockCursorCol, blockCursorColor,
                )
            }
        }
        if (selectionManager?.selectionRange != null && inverseSelection(selectionBackgroundColor, selectionForegroundColor)) {
            val inversion = TerminalInversion()
            inversion.selectLine(
                line,
                row,
                selectionRow,
                selectionManager,
                shapedLine ?: (textPaint as? TerminalTextPaint)?.layout(line.cells, charWidth),
                charWidth,
                charHeight,
            )
            inversion.draw(drawContext.canvas.nativeCanvas) { drawPasses() }
        } else {
            drawPasses()
        }
        return
    }
    val y = row * charHeight
    val cells = line.cells
    val shaped = shapedLine ?: (textPaint as? TerminalTextPaint)?.layout(cells, charWidth)
    // Observe selection once per row when inactive, not once per terminal cell.
    val activeSelection = selectionManager?.takeIf {
        it.selectionRange != null && !inverseSelection(selectionBackgroundColor, selectionForegroundColor)
    }
    if (backgroundsOnly) {
        val behindBackground = line.images.any { it.z < -1_073_741_824 }
        if (behindBackground) {
            drawRect(defaultBg, Offset(0f, y), Size(cells.size * charWidth, charHeight))
            line.images.forEach { if (it.z < -1_073_741_824) it.draw(drawContext.canvas.nativeCanvas, row, charWidth, charHeight) }
        }
        // Coalesce adjacent backgrounds so a plain row needs a single rectangle.
        var runColor = Color.Unspecified
        var runStart = 0f
        var runEnd = 0f
        var runVisible = true
        for (visualCol in 0 until cells.size) {
            val col = shaped?.logicalColumn(visualCol) ?: visualCol
            val width = cells.width(col)
            if (width == 0) continue
            val selected = activeSelection?.let {
                it.isCellSelected(selectionRow, col, line) || (width == 2 && it.isCellSelected(selectionRow, col + 1, line))
            } == true
            val color = if (col == blockCursorCol) {
                blockCursorColor
            } else if (selected) {
                selectionBackgroundColor.takeUnless { it == Color.Unspecified } ?: Color(0xFFB3D7FF)
            } else if (cells.flags(col) and 32 != 0) {
                cells.foreground(col)
            } else {
                cells.background(col)
            }
            val x = visualCol * charWidth
            val visible = !behindBackground || col == blockCursorCol || selected || cells.flags(col) and 32 != 0 || cells.flags(col) and CellData.DEFAULT_BACKGROUND == 0
            if (color != runColor || visible != runVisible) {
                if (runEnd > runStart && runVisible) drawRect(runColor, Offset(runStart, y), Size(runEnd - runStart, charHeight))
                runColor = color
                runStart = x
                runVisible = visible
            }
            runEnd = (visualCol + width) * charWidth
        }
        if (runEnd > runStart && runVisible) drawRect(runColor, Offset(runStart, y), Size(runEnd - runStart, charHeight))
        return
    }
    val canvas = drawContext.canvas.nativeCanvas
    shaped?.prepareDraw(canvas)
    line.images.forEach { if (it.z in -1_073_741_824 until 0) it.draw(canvas, row, charWidth, charHeight) }
    textPaint.isUnderlineText = false
    textPaint.isStrikeThruText = false
    var paintedColor = Color.Unspecified
    var paintedArgb = 0
    var paintedStyle = -1
    var boxRenderer: TerminalBoxDrawing? = null
    val plainForeground = blockCursorCol < 0 && activeSelection == null && detectedUrls == null && !autoDetectUrls && line.semanticSegments.isEmpty()
    var drawnUntil = 0
    for (col in 0 until cells.size) {
        if (col < drawnUntil) continue
        val width = cells.width(col)
        if (width == 0) continue
        val x = (shaped?.visualColumn(col) ?: col) * charWidth
        val flags = cells.flags(col)
        val underline = (flags ushr 1) and 3
        val cellWidth = charWidth * width
        val isSelected = activeSelection?.let {
            it.isCellSelected(selectionRow, col, line) || (width == 2 && it.isCellSelected(selectionRow, col + 1, line))
        } == true
        val reversed = flags and 32 != 0
        val fg = if (col == blockCursorCol) {
            if (blockCursorColor.luminance() > 0.179f) Color.Black else Color.White
        } else if (isSelected) {
            selectionForegroundColor.takeUnless { it == Color.Unspecified } ?: Color.Black
        } else if (reversed) {
            cells.background(col)
        } else {
            cells.foreground(col)
        }
        val hyperlink = detectedUrls?.getOrNull(col) != null ||
            ((autoDetectUrls || line.semanticSegments.isNotEmpty()) && line.getHyperlinkUrlAt(col, autoDetectUrls) != null)
        if (!cells.blank(col) && !cells.placeholder(col)) {
            if (fg != paintedColor) {
                paintedArgb = fg.toArgb()
                textPaint.color = paintedArgb
                paintedColor = fg
            }
            val style = flags and 9
            if (style != paintedStyle) {
                textPaint.isFakeBoldText = flags and 1 != 0
                textPaint.textSkewX = if (flags and 8 != 0) -0.25f else 0f
                paintedStyle = style
            }
            val box = cells.boxCodePoint(col)
            if (box != 0) {
                val renderer = boxRenderer ?: ((textPaint as? TerminalTextPaint)?.boxDrawing ?: TerminalBoxDrawing()).also {
                    it.beginRow(canvas)
                    boxRenderer = it
                }
                fun dashKind(codePoint: Int, horizontal: Boolean): Int = when (codePoint) {
                    in if (horizontal) 0x254C..0x254D else 0x254E..0x254F -> 1
                    in if (horizontal) 0x2504..0x2505 else 0x2506..0x2507 -> 2
                    in if (horizontal) 0x2508..0x2509 else 0x250A..0x250B -> 3
                    else -> 0
                }
                val neighboringDashes = if (box >= 0x2580) {
                    0
                } else {
                    dashKind(cells.boxCodePoint(col - 1), true) or
                        (dashKind(cells.boxCodePoint(col + 1), true) shl 2) or
                        (dashKind(aboveLine?.cells?.boxCodePoint(col) ?: 0, false) shl 4) or
                        (dashKind(belowLine?.cells?.boxCodePoint(col) ?: 0, false) shl 6)
                }
                renderer.draw(canvas, box.toChar(), x, y, cellWidth, charHeight, paintedArgb, textPaint.textSize, neighboringDashes)
            } else {
                boxRenderer?.flushRectangles()
                if (android.os.Build.VERSION.SDK_INT >= 31 && shaped == null && plainForeground && width == 1 &&
                    flags and (1 or 6 or 8 or 32 or 128) == 0 && textPaint is TerminalTextPaint && textPaint.usesSystemMonospace && cells.singleAscii(col) >= 0
                ) {
                    drawnUntil = textPaint.drawAscii(canvas, cells, col, charWidth, y + charBaseline)
                    if (col < drawnUntil) continue
                }
                val span = if (shaped != null && plainForeground) shaped.plainSpanWidth(cells, col) else width
                val lastCell = if (span > width) col + span - 1 else col
                if (shaped != null && android.os.Build.VERSION.SDK_INT >= 31 && shaped.drawCell(canvas, col, y + charBaseline, textPaint, charWidth, span, lastCell)) {
                    drawnUntil = col + span
                } else {
                    cells.draw(canvas, col, x, y + charBaseline, textPaint, cellWidth)
                }
            }
        }
        if (underline != 0 || hyperlink || flags and 128 != 0) {
            boxRenderer?.flushRectangles()
            underlinePaint.color = fg.toArgb()
        }
        if (underline == 1 || hyperlink) {
            canvas.drawLine(x, y + charBaseline + 2f, x + cellWidth, y + charBaseline + 2f, underlinePaint)
        }
        if (flags and 128 != 0) {
            val strikeY = y + charBaseline + textPaint.fontMetrics.ascent * 0.35f
            canvas.drawLine(x, strikeY, x + cellWidth, strikeY, underlinePaint)
        }
        if (underline == 2) {
            drawDoubleUnderline(x, y + charBaseline, cellWidth, fg, underlinePaint)
        }
        if (underline == 3) {
            drawCurlyUnderline(x, y + charBaseline, cellWidth, charWidth, fg, underlinePaint)
        }
    }
    boxRenderer?.endRow()
    line.images.forEach { if (it.z >= 0) it.draw(canvas, row, charWidth, charHeight) }
}

/**
 * Draw a double underline (two parallel lines).
 *
 * @param x Start x position
 * @param y Baseline y position
 * @param width Width to draw the underline
 * @param color Color of the underline
 */
private fun DrawScope.drawDoubleUnderline(
    x: Float,
    y: Float,
    width: Float,
    color: Color,
    paint: Paint,
) {
    paint.color = color.toArgb()

    val baseY = y + 2f
    val canvas = drawContext.canvas.nativeCanvas

    // Draw first line
    canvas.drawLine(x, baseY, x + width, baseY, paint)

    // Draw second line below the first
    canvas.drawLine(x, baseY + DOUBLE_UNDERLINE_SPACING, x + width, baseY + DOUBLE_UNDERLINE_SPACING, paint)
}

/**
 * Draw a curly/zigzag underline pattern (like spell-check underlines).
 * The pattern repeats seamlessly across characters by aligning with the character grid.
 * Each character starts at the same phase (top of wave) ensuring perfect continuity.
 *
 * @param x Start x position
 * @param y Baseline y position
 * @param width Width to draw the underline
 * @param charWidth Base character width (used to calculate wavelength)
 * @param color Color of the underline
 */
private fun DrawScope.drawCurlyUnderline(
    x: Float,
    y: Float,
    width: Float,
    charWidth: Float,
    color: Color,
    paint: Paint,
) {
    val path = CURLY_UNDERLINE_PATH.get()!!.apply { reset() }
    val wavelength = charWidth / CURLY_UNDERLINE_CYCLES_PER_CHAR
    val amplitude = CURLY_UNDERLINE_AMPLITUDE
    val halfWave = wavelength / 2

    val baseY = y + 3f

    // Start at the top of the wave (phase = 0)
    path.moveTo(x, baseY - amplitude)

    // Draw zigzag pattern across the width
    var currentX = x
    var goingDown = true // Start by going down from the top

    while (currentX < x + width) {
        currentX += halfWave
        if (currentX > x + width) {
            currentX = x + width
        }

        val nextY = if (goingDown) baseY + amplitude else baseY - amplitude
        path.lineTo(currentX, nextY)

        goingDown = !goingDown
    }

    // Draw the path
    paint.color = color.toArgb()
    drawContext.canvas.nativeCanvas.drawPath(
        path,
        paint,
    )
}

/**
 * Result of a single handle-drag update step.
 *
 * @param startRow Updated selection start row
 * @param startCol Updated selection start col
 * @param endRow Updated selection end row
 * @param endCol Updated selection end col
 * @param isMovingStart Which handle the finger is now dragging after this step
 */
internal data class HandleDragResult(
    val startRow: Int,
    val startCol: Int,
    val endRow: Int,
    val endCol: Int,
    val isMovingStart: Boolean,
)

/**
 * Computes the next selection range and active-handle flag for one drag event, handling
 * the case where the two handles cross each other.
 *
 * When the moving handle passes the anchor, ownership flips and the anchor is restored to
 * its pre-cross position so it doesn't jump to the dragged handle's column.
 *
 * @param startRow Current selection start row (before this event)
 * @param startCol Current selection start col (before this event)
 * @param endRow Current selection end row (before this event)
 * @param endCol Current selection end col (before this event)
 * @param isMovingStart True if the start handle is being dragged
 * @param newRow Row the finger moved to
 * @param newCol Col the finger moved to
 */
@VisibleForTesting
internal fun applyHandleDrag(
    startRow: Int,
    startCol: Int,
    endRow: Int,
    endCol: Int,
    isMovingStart: Boolean,
    newRow: Int,
    newCol: Int,
): HandleDragResult {
    val anchorRow = if (isMovingStart) endRow else startRow
    val anchorCol = if (isMovingStart) endCol else startCol

    val updatedStartRow = if (isMovingStart) newRow else startRow
    val updatedStartCol = if (isMovingStart) newCol else startCol
    val updatedEndRow = if (isMovingStart) endRow else newRow
    val updatedEndCol = if (isMovingStart) endCol else newCol

    val crossed = if (isMovingStart) {
        newRow > anchorRow || (newRow == anchorRow && newCol > anchorCol)
    } else {
        newRow < anchorRow || (newRow == anchorRow && newCol < anchorCol)
    }

    return if (!crossed) {
        HandleDragResult(updatedStartRow, updatedStartCol, updatedEndRow, updatedEndCol, isMovingStart)
    } else {
        // Flip ownership and restore the stationary handle to its pre-cross position.
        val newIsMovingStart = !isMovingStart
        if (newIsMovingStart) {
            // Was moving end, now moving start — end goes back to anchor
            HandleDragResult(newRow, newCol, anchorRow, anchorCol, newIsMovingStart)
        } else {
            // Was moving start, now moving end — start goes back to anchor
            HandleDragResult(anchorRow, anchorCol, newRow, newCol, newIsMovingStart)
        }
    }
}

/**
 * Check if a touch position is near a selection handle.
 * Returns (touchingStart, touchingEnd).
 */
@VisibleForTesting
internal fun isTouchingHandle(
    touchPos: Offset,
    range: SelectionRange,
    charWidth: Float,
    charHeight: Float,
    hitRadius: Float,
    mode: SelectionMode = SelectionMode.CHARACTER,
    viewportWidth: Float = 0f,
    lineHandleWidth: Float = 32f,
    lineHandleGap: Float = 8f,
): Pair<Boolean, Boolean> {
    // Handle circles are drawn offset from the character edge by their radius (~12dp).
    // Start handle points up (circle above the character top),
    // end handle points down (circle below the character bottom).
    // Use a generous hit radius centered on the circle's visual center.
    val handleRadius = charHeight * 0.4f // approximate circle radius
    val sameRow = range.startRow == range.endRow
    val offset = if (sameRow) (lineHandleWidth + lineHandleGap) / 2f else 0f
    val startPos = if (mode == SelectionMode.LINE) {
        Offset(
            viewportWidth / 2f - offset,
            (range.startRow + 0.5f) * charHeight,
        )
    } else {
        Offset(range.startCol * charWidth + charWidth / 2, range.startRow * charHeight - handleRadius)
    }
    val endPos = if (mode == SelectionMode.LINE) {
        Offset(
            viewportWidth / 2f + offset,
            (range.endRow + 0.5f) * charHeight,
        )
    } else {
        Offset(range.endCol * charWidth + charWidth / 2, range.endRow * charHeight + charHeight + handleRadius)
    }

    val distToStart = (touchPos - startPos).getDistance()
    val distToEnd = (touchPos - endPos).getDistance()

    return when {
        distToStart >= hitRadius && distToEnd >= hitRadius -> false to false
        distToStart <= distToEnd -> true to false
        else -> false to true
    }
}

/**
 * Lightweight placeholder shown when the Terminal composable is rendered
 * inside Android Studio's Compose Preview (LocalInspectionMode).
 */
@Composable
private fun TerminalPreview(
    modifier: Modifier = Modifier,
    backgroundColor: Color = Color.Black,
    foregroundColor: Color = Color.White,
) {
    val previewLines = listOf(
        "$ echo hello",
        "hello",
        "$ _",
    )

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .background(backgroundColor),
    ) {
        val textPaint = TextPaint().apply {
            color = foregroundColor.toArgb()
            typeface = Typeface.MONOSPACE
            textSize = 14f * density
        }
        val metrics = textPaint.fontMetrics
        val lineHeight = ceil(metrics.descent - metrics.ascent)
        val baseline = ceil(-metrics.ascent)

        previewLines.forEachIndexed { index, line ->
            drawContext.canvas.nativeCanvas.drawText(
                line,
                0f,
                baseline + index * lineHeight,
                textPaint,
            )
        }
    }
}

/**
 * Calculates the top-left offset for the magnifying glass box so it stays visible and
 * never obscured by the finger.
 *
 * Prefers positioning above the touch point (with [verticalOffsetPx] gap). Flips below
 * the finger (adding [fingerHeightPx] + [verticalOffsetPx]) when there is not enough
 * room above. The result is clamped to the component bounds on all sides.
 */
@VisibleForTesting
internal fun magnifierOffset(
    position: Offset,
    magnifierSizePx: Float,
    verticalOffsetPx: Float,
    fingerHeightPx: Float,
    componentWidth: Int,
    componentHeight: Int,
): Offset {
    val clampedX = (position.x - magnifierSizePx / 2)
        .coerceIn(0f, (componentWidth.toFloat() - magnifierSizePx).coerceAtLeast(0f))
    val spaceAbove = position.y - verticalOffsetPx - magnifierSizePx
    return if (spaceAbove >= 0f) {
        Offset(x = clampedX, y = spaceAbove)
    } else {
        val yBelow = position.y + fingerHeightPx + verticalOffsetPx
        Offset(x = clampedX, y = yBelow.coerceAtMost((componentHeight.toFloat() - magnifierSizePx).coerceAtLeast(0f)))
    }
}

/**
 * Magnifying glass for text selection.
 */
@Composable
private fun MagnifyingGlass(
    fingerPosition: Offset,
    targetPosition: Offset,
    screenState: TerminalScreenState,
    baseCharWidth: Float,
    baseCharHeight: Float,
    baseCharBaseline: Float,
    textPaint: TextPaint,
    backgroundColor: Color,
    foregroundColor: Color,
    selectionManager: SelectionManager,
    autoDetectUrls: Boolean = false,
    componentWidth: Int = 0,
    componentHeight: Int = 0,
    selectionBackgroundColor: Color = Color.Unspecified,
    selectionForegroundColor: Color = Color.Unspecified,
) {
    val inversion = remember { TerminalInversion() }
    val magnifierSize = MAGNIFIER_SIZE_DP.dp
    val magnifierScale = MAGNIFIER_SCALE
    val density = LocalDensity.current
    val magnifierSizePx = with(density) { magnifierSize.toPx() }

    val verticalOffset = with(density) { MAGNIFIER_VERTICAL_OFFSET.toPx() }
    val fingerHeightPx = with(density) { FINGER_HEIGHT_DP.toPx() }
    val underlinePaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1f
        }
    }

    val magnifierPos = magnifierOffset(
        position = fingerPosition,
        magnifierSizePx = magnifierSizePx,
        verticalOffsetPx = verticalOffset,
        fingerHeightPx = fingerHeightPx,
        componentWidth = componentWidth,
        componentHeight = componentHeight,
    )

    val sourceTopLeft = magnifierSourceTopLeft(targetPosition, magnifierSizePx, magnifierScale)

    Box(
        modifier = Modifier
            .offset(
                x = with(density) { magnifierPos.x.toDp() },
                y = with(density) { magnifierPos.y.toDp() },
            )
            .size(magnifierSize)
            .border(
                width = MAGNIFIER_BORDER_WIDTH,
                color = Color.Gray,
                shape = CircleShape,
            )
            .background(
                color = Color.White.copy(alpha = MAGNIFIER_BACKGROUND_ALPHA),
                shape = CircleShape,
            )
            .clip(CircleShape),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            // Fill background
            drawRect(
                color = backgroundColor,
                size = size,
            )

            // The selected touch point stays at the center even when the loupe moves at an edge.
            scale(magnifierScale, magnifierScale, pivot = Offset.Zero) {
                translate(-sourceTopLeft.x, -sourceTopLeft.y) {
                    // Calculate which rows to draw
                    val centerRow = (targetPosition.y / baseCharHeight).toInt().coerceIn(0, screenState.snapshot.rows - 1)

                    val visibleRows = maxOf(0, centerRow - MAGNIFIER_ROW_RANGE)..minOf(screenState.snapshot.rows - 1, centerRow + MAGNIFIER_ROW_RANGE)
                    inversion.reset()
                    if (inverseSelection(selectionBackgroundColor, selectionForegroundColor)) {
                        for (row in visibleRows) {
                            inversion.selectLine(
                                screenState.getVisibleLine(row),
                                row,
                                screenState.visibleLineIndex(row),
                                selectionManager,
                                (textPaint as? TerminalTextPaint)?.layout(screenState, row, baseCharWidth),
                                baseCharWidth,
                                baseCharHeight,
                            )
                        }
                    }
                    inversion.draw(drawContext.canvas.nativeCanvas) {
                        // Draw a few rows around the touch point
                        for (backgrounds in listOf(true, false)) {
                            for (row in visibleRows) {
                                val line = screenState.getVisibleLine(row)
                                drawLine(
                                    line = line,
                                    row = row,
                                    charWidth = baseCharWidth,
                                    charHeight = baseCharHeight,
                                    charBaseline = baseCharBaseline,
                                    textPaint = textPaint,
                                    underlinePaint = underlinePaint,
                                    defaultFg = foregroundColor,
                                    defaultBg = backgroundColor,
                                    selectionManager = selectionManager,
                                    autoDetectUrls = autoDetectUrls,
                                    selectionBackgroundColor = selectionBackgroundColor,
                                    selectionForegroundColor = selectionForegroundColor,
                                    backgroundsOnly = backgrounds,
                                    shapedLine = (textPaint as? TerminalTextPaint)?.layout(screenState, row, baseCharWidth),
                                    selectionRow = screenState.visibleLineIndex(row),
                                )
                            }
                        }
                    }
                }
            }

            val center = Offset(size.width / 2f, size.height / 2f)
            val cell = magnifiedCellBounds(targetPosition, baseCharWidth, baseCharHeight, sourceTopLeft, magnifierScale)
            val cellTopLeft = cell.topLeft
            val cellSize = cell.size
            val outerStroke = 2.dp.toPx()
            val innerStroke = 1.dp.toPx()
            drawRect(Color.Black.copy(alpha = 0.5f), cellTopLeft, cellSize, style = Stroke(outerStroke))
            drawRect(Color.White.copy(alpha = 0.8f), cellTopLeft, cellSize, style = Stroke(innerStroke))

            // Leave the center clear so the target remains visible without hiding its character.
            val gap = 3.dp.toPx()
            val reach = 9.dp.toPx()
            fun drawTarget(color: Color, stroke: Float) {
                drawLine(color, Offset(center.x - reach, center.y), Offset(center.x - gap, center.y), stroke)
                drawLine(color, Offset(center.x + gap, center.y), Offset(center.x + reach, center.y), stroke)
                drawLine(color, Offset(center.x, center.y - reach), Offset(center.x, center.y - gap), stroke)
                drawLine(color, Offset(center.x, center.y + gap), Offset(center.x, center.y + reach), stroke)
            }
            drawTarget(Color.Black.copy(alpha = 0.85f), 3.dp.toPx())
            drawTarget(Color.White, 1.dp.toPx())
        }
    }
}

/**
 * Draw a selection handle (teardrop shape).
 */
private fun DrawScope.drawSelectionHandle(
    row: Int,
    col: Int,
    charWidth: Float,
    charHeight: Float,
    pointingDown: Boolean,
    lineMode: Boolean = false,
    sameRow: Boolean = false,
    color: Color = Color.White,
) {
    if (lineMode) {
        val width = LINE_HANDLE_WIDTH.toPx()
        val height = LINE_HANDLE_HEIGHT.toPx()
        val gap = LINE_HANDLE_GAP.toPx()
        val centerX = size.width / 2f + if (sameRow) {
            if (pointingDown) (width + gap) / 2f else -(width + gap) / 2f
        } else {
            0f
        }
        drawRoundRect(
            color = color,
            topLeft = Offset(centerX - width / 2f, (row + 0.5f) * charHeight - height / 2f),
            size = Size(width, height),
            cornerRadius = CornerRadius(height / 2f),
        )
        return
    }
    val handleWidthPx = SELECTION_HANDLE_WIDTH.toPx()

    // Position handle at the character position
    val charX = col * charWidth
    val charY = row * charHeight

    // Center the handle horizontally on the character
    val handleX = charX + charWidth / 2

    // Position vertically based on direction
    val handleY = if (pointingDown) {
        charY + charHeight // Bottom of character
    } else {
        charY // Top of character
    }

    val circleRadius = handleWidthPx / 2
    val circleY = if (pointingDown) {
        handleY + circleRadius
    } else {
        handleY - circleRadius
    }

    drawCircle(
        color = color,
        radius = circleRadius,
        center = Offset(handleX, circleY),
    )
}

/** Pending accents participate in the same inversion as the underlying terminal. */
private fun DrawScope.drawPendingDeadChar(
    row: Int,
    col: Int,
    charWidth: Float,
    charHeight: Float,
    foregroundColor: Color,
    pendingDeadChar: Int,
    charBaseline: Float,
    textPaint: TextPaint,
) {
    val x = col * charWidth
    val y = row * charHeight

    // Draw pending dead character if present
    if (pendingDeadChar != 0) {
        val savedColor = textPaint.color
        val savedBold = textPaint.isFakeBoldText
        val savedSkew = textPaint.textSkewX
        val savedUnderline = textPaint.isUnderlineText
        val savedStrike = textPaint.isStrikeThruText

        textPaint.color = foregroundColor.toArgb()
        textPaint.isFakeBoldText = false
        textPaint.textSkewX = 0f
        textPaint.isUnderlineText = false
        textPaint.isStrikeThruText = false

        drawContext.canvas.nativeCanvas.drawText(
            String(Character.toChars(pendingDeadChar)),
            x,
            y + charBaseline,
            textPaint,
        )

        textPaint.color = savedColor
        textPaint.isFakeBoldText = savedBold
        textPaint.textSkewX = savedSkew
        textPaint.isUnderlineText = savedUnderline
        textPaint.isStrikeThruText = savedStrike
    }
}

/**
 * Background color for the compose mode overlay.
 */
private val COMPOSE_OVERLAY_BACKGROUND = Color(0xFF2E7D32).copy(alpha = 0.85f)

/**
 * Width of the compose mode cursor bar in pixels.
 */
private const val COMPOSE_CURSOR_BAR_WIDTH = 2f

/**
 * Draw the compose mode overlay at the cursor position.
 *
 * Displays the buffered text with a slide-left behavior when the buffer
 * exceeds available space. Shows an ellipsis at the left edge when text
 * is truncated.
 */
private fun DrawScope.drawComposeOverlay(
    buffer: String,
    cursorRow: Int,
    cursorCol: Int,
    totalCols: Int,
    charWidth: Float,
    charHeight: Float,
    charBaseline: Float,
    textPaint: TextPaint,
) {
    val x = cursorCol * charWidth
    val y = cursorRow * charHeight
    val availableCols = totalCols - cursorCol

    // No active composition — nothing to draw. Suppressing the empty-buffer block here
    // avoids a stray green square sitting next to (or briefly over) just-committed chars
    // after Enter while the terminal snapshot catches up with the cursor advance.
    if (buffer.isEmpty()) return

    // Truncation is column-based (CJK fullwidth/wide chars take 2 columns) so the buffer
    // is clipped to what fits between the cursor and the right edge of the row. The pixel
    // width, however, comes from the paint that actually draws the text — fonts don't
    // always render "あ" at exactly 2 × measureText("M"), and using column math for pixels
    // makes the trailing cursor drift further past the glyphs as the buffer grows.
    val displayText = truncateForOverlay(buffer, availableCols)
    if (displayText.isEmpty()) return
    val displayWidth = textPaint.measureText(displayText)

    // Draw background
    drawRect(
        color = COMPOSE_OVERLAY_BACKGROUND,
        topLeft = Offset(x, y),
        size = Size(displayWidth.coerceAtLeast(charWidth), charHeight),
    )

    // Draw text
    if (displayText.isNotEmpty()) {
        val savedColor = textPaint.color
        val savedBold = textPaint.isFakeBoldText
        val savedSkew = textPaint.textSkewX
        val savedUnderline = textPaint.isUnderlineText
        val savedStrike = textPaint.isStrikeThruText

        textPaint.color = Color.White.toArgb()
        textPaint.isFakeBoldText = false
        textPaint.textSkewX = 0f
        textPaint.isUnderlineText = false
        textPaint.isStrikeThruText = false

        drawContext.canvas.nativeCanvas.drawText(
            displayText,
            x,
            y + charBaseline,
            textPaint,
        )

        textPaint.color = savedColor
        textPaint.isFakeBoldText = savedBold
        textPaint.textSkewX = savedSkew
        textPaint.isUnderlineText = savedUnderline
        textPaint.isStrikeThruText = savedStrike
    }

    // Draw cursor bar at end of displayed text
    val cursorX = x + displayWidth
    drawRect(
        color = Color.White,
        topLeft = Offset(cursorX, y),
        size = Size(COMPOSE_CURSOR_BAR_WIDTH, charHeight),
        alpha = CURSOR_LINE_ALPHA,
    )
}

/**
 * Visual column width of a single codepoint. Fullwidth/wide East Asian characters
 * (kanji, kana, hangul, fullwidth ASCII, etc.) occupy two terminal columns; everything
 * else occupies one. Combining marks aren't special-cased here because the IME-composed
 * buffer rarely contains them on their own; if needed they can be treated as zero-width.
 */
private fun codepointColumns(codepoint: Int): Int {
    val eastAsianWidth = UCharacter.getIntPropertyValue(codepoint, UProperty.EAST_ASIAN_WIDTH)
    return if (eastAsianWidth == UCharacter.EastAsianWidth.FULLWIDTH ||
        eastAsianWidth == UCharacter.EastAsianWidth.WIDE
    ) {
        2
    } else {
        1
    }
}

private fun String.visualColumnWidth(): Int {
    var total = 0
    var i = 0
    while (i < length) {
        val cp = codePointAt(i)
        total += codepointColumns(cp)
        i += Character.charCount(cp)
    }
    return total
}

/**
 * Trim the buffer so its visual column width fits in [availableCols], keeping the right
 * end of the buffer (most recent characters) and prefixing an ellipsis when truncating.
 */
private fun truncateForOverlay(buffer: String, availableCols: Int): String {
    if (availableCols <= 0) return ""
    if (buffer.visualColumnWidth() <= availableCols) return buffer

    // Walk codepoints from the right, accumulating width up to availableCols - 1 (one
    // column reserved for the leading ellipsis).
    val budget = availableCols - 1
    val codepoints = mutableListOf<Int>()
    var taken = 0
    var i = buffer.length
    while (i > 0) {
        val cp = buffer.codePointBefore(i)
        val w = codepointColumns(cp)
        if (taken + w > budget) break
        codepoints.add(0, cp)
        taken += w
        i -= Character.charCount(cp)
    }
    val builder = StringBuilder("\u2026")
    codepoints.forEach { builder.appendCodePoint(it) }
    return builder.toString()
}

/** Text in the cursor's soft-wrapped logical line that precedes the cursor. */
internal fun TerminalSnapshot.textBeforeCursor(): String {
    val cursorLine = lines.getOrNull(cursorRow) ?: return ""
    var firstRow = cursorRow
    while (firstRow > 0 && lines[firstRow - 1].softWrapped) firstRow--
    return buildString {
        for (row in firstRow until cursorRow) append(lines[row].text)
        append(cursorLine.cells.text(0, cursorCol.coerceIn(0, cursorLine.cells.size)))
    }
}

/**
 * Calculate pixel dimensions for a specific row/column count at a given font size.
 *
 * @param rows Number of rows
 * @param cols Number of columns
 * @param fontSize Font size in sp
 * @param typeface The typeface to use for measurement
 * @param density Screen density for sp to px conversion
 * @return Pair of (width in pixels, height in pixels)
 */
private fun calculateDimensions(
    rows: Int,
    cols: Int,
    fontSize: Float,
    typeface: Typeface,
    density: Float,
): Pair<Float, Float> {
    val textPaint = TextPaint().apply {
        this.typeface = typeface
        textSize = fontSize * density
    }

    val charWidth = textPaint.measureText("M")
    val metrics = textPaint.fontMetrics
    val charHeight = ceil(metrics.descent - metrics.ascent)

    val width = cols * charWidth
    val height = rows * charHeight

    return Pair(width, height)
}

/**
 * Find the optimal font size that allows the terminal to fit within the available space
 * while maintaining the exact target rows and columns.
 *
 * Uses binary search to efficiently find the largest font size that fits.
 *
 * @param targetRows Target number of rows
 * @param targetCols Target number of columns
 * @param availableWidth Available width in pixels
 * @param availableHeight Available height in pixels
 * @param minSize Minimum font size in sp
 * @param maxSize Maximum font size in sp
 * @param typeface The typeface to use for measurement
 * @param density Screen density for sp to px conversion
 * @return Optimal font size in sp
 */
private fun findOptimalFontSize(
    targetRows: Int,
    targetCols: Int,
    availableWidth: Int,
    availableHeight: Int,
    minSize: Float,
    maxSize: Float,
    typeface: Typeface,
    density: Float,
): Float {
    var minSizeCurrent = minSize
    var maxSizeCurrent = maxSize

    // Binary search for optimal font size
    while (maxSizeCurrent - minSizeCurrent > FONT_SIZE_SEARCH_EPSILON) {
        val midSize = (minSizeCurrent + maxSizeCurrent) / 2f
        val (width, height) = calculateDimensions(
            rows = targetRows,
            cols = targetCols,
            fontSize = midSize,
            typeface = typeface,
            density = density,
        )

        if (width <= availableWidth && height <= availableHeight) {
            // This size fits, try larger
            minSizeCurrent = midSize
        } else {
            // This size doesn't fit, try smaller
            maxSizeCurrent = midSize
        }
    }

    // Return the largest size that fits
    return minSizeCurrent.coerceIn(minSize, maxSize)
}

private fun charsPerDimension(pixels: Int, charPixels: Float) = (pixels / charPixels).toInt().coerceAtLeast(1)
