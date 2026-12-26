//[ConnectBot Terminal](../../../index.md)/[org.connectbot.terminal](../index.md)/[CursorStyle](index.md)

# CursorStyle

[release]\
data class [CursorStyle](index.md)(val shape: [CursorShape](../-cursor-shape/index.md) = CursorShape.BLOCK, val color: [Color](https://developer.android.com/reference/kotlin/androidx/compose/ui/graphics/Color.html) = Color.Unspecified, val blink: [Boolean](https://kotlinlang.org/api/core/kotlin-stdlib/kotlin/-boolean/index.html) = true)

Host defaults. [Color.Unspecified](https://developer.android.com/reference/kotlin/androidx/compose/ui/graphics/Color.Companion.html#unspecified) uses the terminal's inverse-video cursor.

## Constructors

| | |
|---|---|
| [CursorStyle](-cursor-style.md) | [release]<br>constructor(shape: [CursorShape](../-cursor-shape/index.md) = CursorShape.BLOCK, color: [Color](https://developer.android.com/reference/kotlin/androidx/compose/ui/graphics/Color.html) = Color.Unspecified, blink: [Boolean](https://kotlinlang.org/api/core/kotlin-stdlib/kotlin/-boolean/index.html) = true) |

## Properties

| Name | Summary |
|---|---|
| [blink](blink.md) | [release]<br>val [blink](blink.md): [Boolean](https://kotlinlang.org/api/core/kotlin-stdlib/kotlin/-boolean/index.html) |
| [color](color.md) | [release]<br>val [color](color.md): [Color](https://developer.android.com/reference/kotlin/androidx/compose/ui/graphics/Color.html) |
| [shape](shape.md) | [release]<br>val [shape](shape.md): [CursorShape](../-cursor-shape/index.md) |