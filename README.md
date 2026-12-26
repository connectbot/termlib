# ConnectBot Terminal

This is the ConnectBot Terminal, a Jetpack Compose component that displays a
terminal emulator. It uses libvterm via JNI to provide accurate terminal
emulation.

## Features

### Current 
* Written in Kotlin and C++
* 256-color and true color support
* East Asian (double width) characters support
* Combining character support
* Text selection
  * Uses "magnifying glass" effect when using touch for more accurate selection
  * Highlights text for selection
* Scrolling
* Zoomable
* Dynamically resizable
* Multiple font support
* Inline images using iTerm2 `imgcat` and Kitty's graphics protocol
* Shaping of complex scripts (e.g., Arabic, Bengali, Thai, etc)

### Planned

* Support for [iTerm2 escape codes](https://iterm2.com/documentation-escape-codes.html)
* Forced size terminal available (size in pixels returned via callback)
* Pasting support
* Shell prompt integration
* Scan for various text automatically, e.g.:
  * URLs
  * Compilation errors

## Scrollback and cursor defaults

```kotlin
val emulator = TerminalEmulatorFactory.create(
    maxScrollbackLines = 10_000,
    cursorStyle = CursorStyle(
        shape = CursorShape.BAR_LEFT,
        color = Color.Cyan,
        blink = false,
    ),
)
```

The default history holds 1,000 rows. Set the limit to zero to disable
scrollback. Larger limits can use more memory.

The default cursor is a blinking block that inverts the underlying pixels.
Choose `BLOCK`, `UNDERLINE`, or `BAR_LEFT` and use `Color.Unspecified` for
inverse video. Remote applications can change the shape and blink with
DECSCUSR and the color with OSC 12 (`#rrggbb` or `rgb:rr/gg/bb`).
DECSCUSR 0 restores the host shape and blink. OSC 112 restores the host color.

## Used libraries

* libvterm by Paul Evans <leonerd@leonerd.org.uk>; MIT licensed

## Sponsors

<a href="https://blacksmith.sh/"><img src=".github/blacksmith-powered-wob.png" alt="CI powered by Blacksmith" width="400"></a>
