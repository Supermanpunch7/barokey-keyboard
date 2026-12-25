package com.barokey.keyboard.ime

enum class KeyboardMode {
    KOREAN,
    ENGLISH,
    SYMBOLS_1,
    SYMBOLS_2
}

enum class KeyAction {
    CHAR,
    SHIFT,
    BACKSPACE,
    MODE_SYMBOLS,
    MODE_SYMBOLS_PAGE,
    MODE_LANG,
    SPACE,
    ENTER
}

data class KeySpec(
    val label: String,
    val output: String = label,
    val shiftLabel: String = label,
    val shiftOutput: String = output,
    val longPressOutput: String? = null,
    val hint: String? = null,
    val weight: Float = 1f,
    val action: KeyAction = KeyAction.CHAR
)

object KeyboardLayouts {

    val koreanRows: List<List<KeySpec>> = listOf(
        listOf(
            KeySpec("ㅂ", "ㅂ", "ㅃ", "ㅃ", "1", "1"),
            KeySpec("ㅈ", "ㅈ", "ㅉ", "ㅉ", "2", "2"),
            KeySpec("ㄷ", "ㄷ", "ㄸ", "ㄸ", "3", "3"),
            KeySpec("ㄱ", "ㄱ", "ㄲ", "ㄲ", "4", "4"),
            KeySpec("ㅅ", "ㅅ", "ㅆ", "ㅆ", "5", "5"),
            KeySpec("ㅛ", "ㅛ", "ㅛ", "ㅛ", "6", "6"),
            KeySpec("ㅕ", "ㅕ", "ㅕ", "ㅕ", "7", "7"),
            KeySpec("ㅑ", "ㅑ", "ㅑ", "ㅑ", "8", "8"),
            KeySpec("ㅐ", "ㅐ", "ㅒ", "ㅒ", "9", "9"),
            KeySpec("ㅔ", "ㅔ", "ㅖ", "ㅖ", "0", "0")
        ),
        listOf(
            KeySpec("ㅁ", "ㅁ", longPressOutput = "@"),
            KeySpec("ㄴ", "ㄴ", longPressOutput = "#"),
            KeySpec("ㅇ", "ㅇ", longPressOutput = "$"),
            KeySpec("ㄹ", "ㄹ", longPressOutput = "%"),
            KeySpec("ㅎ", "ㅎ", longPressOutput = "&"),
            KeySpec("ㅗ", "ㅗ", longPressOutput = "-"),
            KeySpec("ㅓ", "ㅓ", longPressOutput = "+"),
            KeySpec("ㅏ", "ㅏ", longPressOutput = "("),
            KeySpec("ㅣ", "ㅣ", longPressOutput = ")")
        ),
        listOf(
            KeySpec("⇧", weight = 1.45f, action = KeyAction.SHIFT),
            KeySpec("ㅋ", "ㅋ", longPressOutput = "*"),
            KeySpec("ㅌ", "ㅌ", longPressOutput = "\""),
            KeySpec("ㅊ", "ㅊ", longPressOutput = "'"),
            KeySpec("ㅍ", "ㅍ", longPressOutput = ":"),
            KeySpec("ㅠ", "ㅠ", longPressOutput = ";"),
            KeySpec("ㅜ", "ㅜ", longPressOutput = "!"),
            KeySpec("ㅡ", "ㅡ", longPressOutput = "?"),
            KeySpec("⌫", weight = 1.45f, action = KeyAction.BACKSPACE)
        ),
        listOf(
            KeySpec("!#1", weight = 1.4f, action = KeyAction.MODE_SYMBOLS),
            KeySpec("한/영", weight = 1.3f, action = KeyAction.MODE_LANG),
            KeySpec(",", ",", longPressOutput = "?", hint = "?", weight = 0.85f),
            KeySpec("한국어", " ", weight = 3.7f, action = KeyAction.SPACE),
            KeySpec(".", ".", longPressOutput = "!", hint = "!", weight = 0.85f),
            KeySpec("↵", weight = 1.6f, action = KeyAction.ENTER)
        )
    )

    val englishRows: List<List<KeySpec>> = listOf(
        listOf(
            KeySpec("q", "q", "Q", "Q", "1", "1"),
            KeySpec("w", "w", "W", "W", "2", "2"),
            KeySpec("e", "e", "E", "E", "3", "3"),
            KeySpec("r", "r", "R", "R", "4", "4"),
            KeySpec("t", "t", "T", "T", "5", "5"),
            KeySpec("y", "y", "Y", "Y", "6", "6"),
            KeySpec("u", "u", "U", "U", "7", "7"),
            KeySpec("i", "i", "I", "I", "8", "8"),
            KeySpec("o", "o", "O", "O", "9", "9"),
            KeySpec("p", "p", "P", "P", "0", "0")
        ),
        listOf(
            KeySpec("a", "a", "A", "A", "@"),
            KeySpec("s", "s", "S", "S", "#"),
            KeySpec("d", "d", "D", "D", "$"),
            KeySpec("f", "f", "F", "F", "%"),
            KeySpec("g", "g", "G", "G", "&"),
            KeySpec("h", "h", "H", "H", "-"),
            KeySpec("j", "j", "J", "J", "+"),
            KeySpec("k", "k", "K", "K", "("),
            KeySpec("l", "l", "L", "L", ")")
        ),
        listOf(
            KeySpec("⇧", weight = 1.45f, action = KeyAction.SHIFT),
            KeySpec("z", "z", "Z", "Z", "*"),
            KeySpec("x", "x", "X", "X", "\""),
            KeySpec("c", "c", "C", "C", "'"),
            KeySpec("v", "v", "V", "V", ":"),
            KeySpec("b", "b", "B", "B", ";"),
            KeySpec("n", "n", "N", "N", "!"),
            KeySpec("m", "m", "M", "M", "?"),
            KeySpec("⌫", weight = 1.45f, action = KeyAction.BACKSPACE)
        ),
        listOf(
            KeySpec("!#1", weight = 1.4f, action = KeyAction.MODE_SYMBOLS),
            KeySpec("한/영", weight = 1.3f, action = KeyAction.MODE_LANG),
            KeySpec(",", ",", longPressOutput = "?", hint = "?", weight = 0.85f),
            KeySpec("English", " ", weight = 3.7f, action = KeyAction.SPACE),
            KeySpec(".", ".", longPressOutput = "!", hint = "!", weight = 0.85f),
            KeySpec("↵", weight = 1.6f, action = KeyAction.ENTER)
        )
    )

    val symbols1Rows: List<List<KeySpec>> = listOf(
        listOf(
            KeySpec("1"), KeySpec("2"), KeySpec("3"), KeySpec("4"), KeySpec("5"),
            KeySpec("6"), KeySpec("7"), KeySpec("8"), KeySpec("9"), KeySpec("0")
        ),
        listOf(
            KeySpec("+"), KeySpec("×"), KeySpec("÷"), KeySpec("="), KeySpec("/"),
            KeySpec("_"), KeySpec("<"), KeySpec(">"), KeySpec("["), KeySpec("]")
        ),
        listOf(
            KeySpec("1/2", weight = 1.45f, action = KeyAction.MODE_SYMBOLS_PAGE),
            KeySpec("!"), KeySpec("@"), KeySpec("#"), KeySpec("~"),
            KeySpec("%"), KeySpec("^"), KeySpec("&"), KeySpec("?"),
            KeySpec("⌫", weight = 1.45f, action = KeyAction.BACKSPACE)
        ),
        listOf(
            KeySpec("가/A", weight = 1.4f, action = KeyAction.MODE_SYMBOLS),
            KeySpec("("), KeySpec(")"),
            KeySpec("Space", " ", weight = 3.5f, action = KeyAction.SPACE),
            KeySpec("*"), KeySpec("."),
            KeySpec("↵", weight = 1.6f, action = KeyAction.ENTER)
        )
    )

    val symbols2Rows: List<List<KeySpec>> = listOf(
        listOf(
            KeySpec("`"), KeySpec("~"), KeySpec("\\"), KeySpec("|"), KeySpec("{"),
            KeySpec("}"), KeySpec("€"), KeySpec("£"), KeySpec("¥"), KeySpec("₩")
        ),
        listOf(
            KeySpec("-"), KeySpec("'"), KeySpec("\""), KeySpec(":"), KeySpec(";"),
            KeySpec("$"), KeySpec("°"), KeySpec("•"), KeySpec("○"), KeySpec("●")
        ),
        listOf(
            KeySpec("2/2", weight = 1.45f, action = KeyAction.MODE_SYMBOLS_PAGE),
            KeySpec("ㅋ"), KeySpec("ㅎ"), KeySpec("ㅠ"), KeySpec("ㅜ"),
            KeySpec("♡"), KeySpec("★"), KeySpec("※"), KeySpec("…"),
            KeySpec("⌫", weight = 1.45f, action = KeyAction.BACKSPACE)
        ),
        listOf(
            KeySpec("가/A", weight = 1.4f, action = KeyAction.MODE_SYMBOLS),
            KeySpec("["), KeySpec("]"),
            KeySpec("Space", " ", weight = 3.5f, action = KeyAction.SPACE),
            KeySpec(","), KeySpec("!"),
            KeySpec("↵", weight = 1.6f, action = KeyAction.ENTER)
        )
    )

    fun rowsFor(mode: KeyboardMode): List<List<KeySpec>> = when (mode) {
        KeyboardMode.KOREAN -> koreanRows
        KeyboardMode.ENGLISH -> englishRows
        KeyboardMode.SYMBOLS_1 -> symbols1Rows
        KeyboardMode.SYMBOLS_2 -> symbols2Rows
    }
}
