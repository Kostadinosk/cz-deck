package dev.czcompanion.core

/** Linux evdev key codes, US layout. */
object Keys {
    const val ESC = 1
    const val BACKSPACE = 14
    const val TAB = 15
    const val ENTER = 28
    const val CTRL = 29
    const val SHIFT = 42
    const val ALT = 56
    const val SPACE = 57
    const val UP = 103
    const val LEFT = 105
    const val RIGHT = 106
    const val DOWN = 108

    private val plain: Map<Char, Int> = buildMap {
        "1234567890-=".forEachIndexed { i, c -> put(c, 2 + i) }
        "qwertyuiop[]".forEachIndexed { i, c -> put(c, 16 + i) }
        "asdfghjkl;'`".forEachIndexed { i, c -> put(c, 30 + i) }
        "\\zxcvbnm,./".forEachIndexed { i, c -> put(c, 43 + i) }
        put(' ', SPACE)
        put('\n', ENTER)
        put('\t', TAB)
    }
    private val shifted: Map<Char, Char> = "!@#$%^&*()_+{}:\"~|<>?".zip("1234567890-=[];'`\\,./").toMap()

    private fun press(code: Int) = listOf("K $code 1", "K $code 0")

    fun down(code: Int): String = "K $code 1\n"

    fun up(code: Int): String = "K $code 0\n"

    fun tap(code: Int): String = press(code).joinToString("") { "$it\n" }

    /** Command lines for assets/screen.py. Throws before sending anything if a character can't be typed. */
    fun type(text: String): String {
        val bad = text.filter { it != '\r' && it !in plain && it !in shifted && it !in 'A'..'Z' }
        require(bad.isEmpty()) { "Can't type these characters: ${bad.toList().distinct().joinToString(" ")}" }
        return buildString {
            for (c in text) {
                if (c == '\r') continue
                val base = if (c in 'A'..'Z') c.lowercaseChar() else shifted[c]
                if (base == null) press(plain.getValue(c)).forEach { appendLine(it) }
                else (listOf("K $SHIFT 1") + press(plain.getValue(base)) + "K $SHIFT 0").forEach { appendLine(it) }
            }
        }
    }
}
