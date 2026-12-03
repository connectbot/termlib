//[ConnectBot Terminal](../../../index.md)/[org.connectbot.terminal](../index.md)/[TerminalAccessibilityOptions](index.md)

# TerminalAccessibilityOptions

[release]\
data class [TerminalAccessibilityOptions](index.md)(val announceOutput: [Boolean](https://kotlinlang.org/api/core/kotlin-stdlib/kotlin/-boolean/index.html) = true, val announceCursor: [Boolean](https://kotlinlang.org/api/core/kotlin-stdlib/kotlin/-boolean/index.html) = true, val requestInitialFocus: [Boolean](https://kotlinlang.org/api/core/kotlin-stdlib/kotlin/-boolean/index.html) = false, val showControls: [Boolean](https://kotlinlang.org/api/core/kotlin-stdlib/kotlin/-boolean/index.html) = false)

Preferences for terminal accessibility feedback, focus, and visible controls.

## Constructors

| | |
|---|---|
| [TerminalAccessibilityOptions](-terminal-accessibility-options.md) | [release]<br>constructor(announceOutput: [Boolean](https://kotlinlang.org/api/core/kotlin-stdlib/kotlin/-boolean/index.html) = true, announceCursor: [Boolean](https://kotlinlang.org/api/core/kotlin-stdlib/kotlin/-boolean/index.html) = true, requestInitialFocus: [Boolean](https://kotlinlang.org/api/core/kotlin-stdlib/kotlin/-boolean/index.html) = false, showControls: [Boolean](https://kotlinlang.org/api/core/kotlin-stdlib/kotlin/-boolean/index.html) = false)constructor(announceOutput: [Boolean](https://kotlinlang.org/api/core/kotlin-stdlib/kotlin/-boolean/index.html) = true, announceCursor: [Boolean](https://kotlinlang.org/api/core/kotlin-stdlib/kotlin/-boolean/index.html) = true)constructor(announceOutput: [Boolean](https://kotlinlang.org/api/core/kotlin-stdlib/kotlin/-boolean/index.html) = true, announceCursor: [Boolean](https://kotlinlang.org/api/core/kotlin-stdlib/kotlin/-boolean/index.html) = true, requestInitialFocus: [Boolean](https://kotlinlang.org/api/core/kotlin-stdlib/kotlin/-boolean/index.html) = false) |

## Properties

| Name | Summary |
|---|---|
| [announceCursor](announce-cursor.md) | [release]<br>val [announceCursor](announce-cursor.md): [Boolean](https://kotlinlang.org/api/core/kotlin-stdlib/kotlin/-boolean/index.html) |
| [announceOutput](announce-output.md) | [release]<br>val [announceOutput](announce-output.md): [Boolean](https://kotlinlang.org/api/core/kotlin-stdlib/kotlin/-boolean/index.html) |
| [requestInitialFocus](request-initial-focus.md) | [release]<br>val [requestInitialFocus](request-initial-focus.md): [Boolean](https://kotlinlang.org/api/core/kotlin-stdlib/kotlin/-boolean/index.html)<br>One initial focus request per view, when the hosting screen is ready. |
| [showControls](show-controls.md) | [release]<br>val [showControls](show-controls.md): [Boolean](https://kotlinlang.org/api/core/kotlin-stdlib/kotlin/-boolean/index.html)<br>Display the optional terminal review and input controls. |

## Functions

| Name | Summary |
|---|---|
| [copy](copy.md) | [release]<br>fun [copy](copy.md)(announceOutput: [Boolean](https://kotlinlang.org/api/core/kotlin-stdlib/kotlin/-boolean/index.html) = this.announceOutput, announceCursor: [Boolean](https://kotlinlang.org/api/core/kotlin-stdlib/kotlin/-boolean/index.html) = this.announceCursor): [TerminalAccessibilityOptions](index.md)<br>fun [copy](copy.md)(announceOutput: [Boolean](https://kotlinlang.org/api/core/kotlin-stdlib/kotlin/-boolean/index.html) = this.announceOutput, announceCursor: [Boolean](https://kotlinlang.org/api/core/kotlin-stdlib/kotlin/-boolean/index.html) = this.announceCursor, requestInitialFocus: [Boolean](https://kotlinlang.org/api/core/kotlin-stdlib/kotlin/-boolean/index.html) = this.requestInitialFocus): [TerminalAccessibilityOptions](index.md) |