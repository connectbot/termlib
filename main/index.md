//[ConnectBot Terminal](index.md)

# ConnectBot Terminal

[release]\
ConnectBot Terminal is a high-performance Jetpack Compose terminal emulator component for Android, providing accurate VT100/ANSI terminal emulation via libvterm.

## Key Features

- 
   **Pure display component**: Handles terminal emulation and rendering only; caller manages PTY, SSH/Telnet connections, I/O, etc.
- 
   **Jetpack Compose UI**: Modern declarative UI with Canvas-based rendering
- 
   **Touch interactions**: Pinch-to-zoom, scrollback, text selection with magnifying glass
- 
   **Thread-safe**: Mutex-protected libvterm integration with safe callback handling
- 
   **Efficient rendering**: Batched cell retrieval with format-aware run-length optimization

## Core Components

- 
   **Terminal**: JNI wrapper around libvterm providing input processing and keyboard event generation
- 
   **TerminalBuffer**: Compose state management for terminal content and scrollback
- 
   **TermScreen**: Main composable providing rendering and touch interaction
- 
   **SelectionManager**: Text selection with character/word/line/block modes
- 
   **KeyboardHandler**: Android KeyEvent to VTerm key mapping

## Usage

In your Compose UI:

```kotlin
val emulator = TerminalEmulatorFactory.create(
    onKeyboardInput = {
        // … send data to PTY/SSH/etc
    }
)

// Feed data from PTY/SSH
emulator.writeInput(data, offset, length)

// Render
Terminal(
    terminalEmulator = emulator
)
```

## Session lifetime

The session owner must call `emulator.close()` when permanently disposing the session, after stopping its input producers and detaching the terminal UI. `close()` releases native state, screen/history, and inline images. It is safe to call repeatedly and does not initialize an unused native terminal. Further mutations and content queries throw `IllegalStateException`; scalar metadata remains readable. Previously retained snapshots own their own resources.

The `Terminal` composable borrows its emulator and does not close it on view removal. Keep sessions open across tab switches and temporary UI detachment. For a screen that owns its sessions, use `DisposableEffect(sessions)` to close those sessions when that owner leaves composition. Non-UI owners can use Kotlin `use` or Java try-with-resources. GC cleanup is only a best-effort fallback.

## Keyboard visibility and temporary layouts

Set `keyboardEnabled = true` to accept input. With `showSoftKeyboard = true` (the default), entering the terminal and tapping its text area explicitly request the software keyboard, including when the editor already has focus. Android and the selected IME retain control over hardware-keyboard policy. Back dismissal is respected until the next explicit request; output and hardware keypresses do not reopen the keyboard. Setting `showSoftKeyboard = false` also disables tap-to-show. `onImeVisibilityChanged` reports observed window IME visibility, not request success.

Hosts such as ConnectBot's ConsoleScreen can pass `resizeSuspended = true` before opening a menu or temporarily moving interaction elsewhere. The terminal keeps its existing grid and pixel dimensions while still processing output. Intermediate container sizes are discarded. After suspension ends, only the latest size is applied, and an unchanged final size sends no resize callback.

Keep suspension active through popup dismissal and any keyboard restoration and layout animation, not just while the menu's `expanded` flag is true. The demo's settings menu illustrates retaining the pause until window focus returns and IME insets settle. Suspension does not hide the keyboard or change input eligibility.  The option defaults to false, so existing hosts retain automatic resizing.

## Architecture

```kotlin
PTY/SSH → TerminalEmulator.writeInput() → libvterm → Callbacks → TerminalEmulator → Terminal
Keyboard → TerminalEmulator.dispatchKey() → libvterm → onKeyboardInput() → PTY/SSH
```

**Important**: Callbacks must not call back into Terminal methods (causes deadlock). Defer work to avoid reentrancy.

## Packages

| Name |
|---|
| [org.connectbot.terminal](-connect-bot -terminal/org.connectbot.terminal/index.md) |

<!-- BEGIN DOCS API CHANGES -->
## New and changed APIs

Changes since 0.3.15.

[Compare source versions](https://github.com/connectbot/termlib/compare/0.3.15...80bcfb5ba41737ea86bb7ca2ec37e3a069ba9d97)

### Terminal

#### org.connectbot.terminal.TerminalAccessibilityController

- Added: [abstract fun refreshReview()](-connect-bot%20-terminal/org.connectbot.terminal/-terminal-accessibility-controller/refresh-review.html)

- Added: [open fun requestAccessibilityFocus()](-connect-bot%20-terminal/org.connectbot.terminal/-terminal-accessibility-controller/request-accessibility-focus.html)

- Added: [abstract fun resumeLiveOutput()](-connect-bot%20-terminal/org.connectbot.terminal/-terminal-accessibility-controller/resume-live-output.html)

- Added: [abstract fun returnToInput()](-connect-bot%20-terminal/org.connectbot.terminal/-terminal-accessibility-controller/return-to-input.html)

- Added: [abstract fun startReview()](-connect-bot%20-terminal/org.connectbot.terminal/-terminal-accessibility-controller/start-review.html)

- Added: [abstract val isReviewing: Boolean](-connect-bot%20-terminal/org.connectbot.terminal/-terminal-accessibility-controller/is-reviewing.html)

- Added: [interface TerminalAccessibilityController](-connect-bot%20-terminal/org.connectbot.terminal/-terminal-accessibility-controller/index.html)

#### org.connectbot.terminal.TerminalAccessibilityOptions

- Added: [constructor(announceOutput: Boolean = true, announceCursor: Boolean = true)](-connect-bot%20-terminal/org.connectbot.terminal/-terminal-accessibility-options/-terminal-accessibility-options.html)

- Added: [constructor(announceOutput: Boolean = true, announceCursor: Boolean = true, requestInitialFocus: Boolean = false)](-connect-bot%20-terminal/org.connectbot.terminal/-terminal-accessibility-options/-terminal-accessibility-options.html)

- Added: [constructor(announceOutput: Boolean = true, announceCursor: Boolean = true, requestInitialFocus: Boolean = false, showControls: Boolean = false)](-connect-bot%20-terminal/org.connectbot.terminal/-terminal-accessibility-options/-terminal-accessibility-options.html)

- Added: [fun copy(announceOutput: Boolean = this.announceOutput, announceCursor: Boolean = this.announceCursor): TerminalAccessibilityOptions](-connect-bot%20-terminal/org.connectbot.terminal/-terminal-accessibility-options/copy.html)

- Added: [fun copy(announceOutput: Boolean = this.announceOutput, announceCursor: Boolean = this.announceCursor, requestInitialFocus: Boolean = this.requestInitialFocus): TerminalAccessibilityOptions](-connect-bot%20-terminal/org.connectbot.terminal/-terminal-accessibility-options/copy.html)

- Added: [val announceCursor: Boolean](-connect-bot%20-terminal/org.connectbot.terminal/-terminal-accessibility-options/announce-cursor.html)

- Added: [val announceOutput: Boolean](-connect-bot%20-terminal/org.connectbot.terminal/-terminal-accessibility-options/announce-output.html)

- Added: [val requestInitialFocus: Boolean](-connect-bot%20-terminal/org.connectbot.terminal/-terminal-accessibility-options/request-initial-focus.html)

- Added: [val showControls: Boolean](-connect-bot%20-terminal/org.connectbot.terminal/-terminal-accessibility-options/show-controls.html)

- Added: [data class TerminalAccessibilityOptions(val announceOutput: Boolean = true, val announceCursor: Boolean = true, val requestInitialFocus: Boolean = false, val showControls: Boolean = false)](-connect-bot%20-terminal/org.connectbot.terminal/-terminal-accessibility-options/index.html)

#### org.connectbot.terminal.TerminalAccessibilityState

- Added: [constructor()](-connect-bot%20-terminal/org.connectbot.terminal/-terminal-accessibility-state/-terminal-accessibility-state.html)

- Added: [class TerminalAccessibilityState](-connect-bot%20-terminal/org.connectbot.terminal/-terminal-accessibility-state/index.html)

#### org.connectbot.terminal.TerminalKt

- Changed: [fun Terminal(terminalEmulator: TerminalEmulator, modifier: Modifier = Modifier, typeface: Typeface = Typeface.MONOSPACE, initialFontSize: TextUnit = 11.sp, minFontSize: TextUnit = 6.sp, maxFontSize: TextUnit = 30.sp, backgroundColor: Color = Color.Black, foregroundColor: Color = Color.White, selectionBackgroundColor: Color = Color.Unspecified, selectionForegroundColor: Color = Color.Unspecified, keyboardEnabled: Boolean = false, showSoftKeyboard: Boolean = true, focusRequester: FocusRequester = remember { FocusRequester() }, onTerminalTap: () -> Unit = {}, onImeVisibilityChanged: (Boolean) -> Unit = {}, forcedSize: Pair<Int, Int>? = null, modifierManager: ModifierManager? = null, onSelectionControllerAvailable: (SelectionController) -> Unit? = null, onHyperlinkClick: (String) -> Unit = {}, onComposeControllerAvailable: (ComposeController) -> Unit? = null, onPasteRequest: () -> Unit? = null, rightAltMode: RightAltMode = RightAltMode.CharacterModifier, delKeyMode: DelKeyMode = DelKeyMode.Delete, onInterceptKey: (KeyEvent) -> Boolean? = null, resizeSuspended: Boolean = false, onPageGesture: (Int) -> Unit? = null, accessibilityOptions: TerminalAccessibilityOptions = TerminalAccessibilityOptions(), onAccessibilityControllerAvailable: (TerminalAccessibilityController) -> Unit? = null, accessibilityState: TerminalAccessibilityState? = null)](-connect-bot%20-terminal/org.connectbot.terminal/-terminal.html)
<!-- END DOCS API CHANGES -->
