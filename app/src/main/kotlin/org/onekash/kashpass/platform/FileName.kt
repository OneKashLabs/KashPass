package org.onekash.kashpass.platform

/**
 * Returns a provider's file name [name] as KashPass shows it: without line breaks and control,
 * text-direction and invisible characters, which can make one vault's name pass for another's or
 * reorder the text around it, with one plain space for each run of spaces and none at either end,
 * and cut to 255 characters. FileNameTest pins it.
 */
internal fun shownName(name: String): String {
    val kept = StringBuilder()
    var space = false
    name.codePoints().forEach { c ->
        when {
            isHidden(c) -> Unit
            Character.isSpaceChar(c) || c == BRAILLE_BLANK -> space = true
            else -> {
                if (space && kept.isNotEmpty()) kept.append(' ')
                space = false
                kept.appendCodePoint(c)
            }
        }
    }
    if (kept.length <= MAX_NAME) return kept.toString()
    // A character of two UTF-16 units is dropped whole.
    return kept.substring(0, if (kept[MAX_NAME - 1].isHighSurrogate()) MAX_NAME - 1 else MAX_NAME).trimEnd()
}

private const val MAX_NAME = 255

// Drawn as an empty space, though Unicode calls it a symbol.
private const val BRAILLE_BLANK = 0x2800

private val HIDDEN = setOf(Character.CONTROL, Character.FORMAT, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR)

private fun isHidden(c: Int) = Character.getType(c).toByte() in HIDDEN || IGNORABLE.any { c in it }

// Unicode's Default_Ignorable_Code_Point (UAX #44): characters drawn as nothing. Those of a hidden
// category are left out here.
private val IGNORABLE = listOf(
    0x034F..0x034F, 0x115F..0x1160, 0x17B4..0x17B5, 0x180B..0x180F, 0x2065..0x2065, 0x3164..0x3164,
    0xFE00..0xFE0F, 0xFFA0..0xFFA0, 0xFFF0..0xFFF8, 0xE0000..0xE0FFF,
)
