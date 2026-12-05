package com.shellstead.terminal

import kotlin.math.pow

/**
 * A terminal colour scheme. Colours are 0xAARRGGBB longs so this stays free of Android and Compose.
 * Index 7 of [ansi] doubles as the default text colour, because the buffer uses colour 7 for "no colour set".
 */
class TerminalTheme(
    val id: String,
    val name: String,
    val background: Long,
    val foreground: Long,
    val cursor: Long,
    /** The 16 ANSI colours: 0-7 normal, 8-15 bright. */
    val ansi: List<Long>
) {
    init {
        require(ansi.size == 16) { "a theme needs exactly 16 ANSI colours" }
    }
}

object TerminalThemes {

    private fun theme(id: String, name: String, bg: Long, fg: Long, cursor: Long, vararg ansi: Long): TerminalTheme {
        val colours = ansi.toMutableList()
        colours[7] = fg
        return TerminalTheme(id, name, bg, fg, cursor, colours)
    }

    val SHELLSTEAD = theme(
        "shellstead", "Shellstead Dark", 0xFF0D1117, 0xFFE6EDF3, 0xFF58A6FF,
        0xFF484F58, 0xFFFF7B72, 0xFF3FB950, 0xFFD29922, 0xFF58A6FF, 0xFFBC8CFF, 0xFF39C5CF, 0xFFE6EDF3,
        0xFF8B949E, 0xFFFFA198, 0xFF56D364, 0xFFE3B341, 0xFF79C0FF, 0xFFD2A8FF, 0xFF56D4DD, 0xFFFFFFFF
    )

    val SOLARIZED_DARK = theme(
        "solarized-dark", "Solarized Dark", 0xFF002B36, 0xFF93A1A1, 0xFF93A1A1,
        0xFF073642, 0xFFDC322F, 0xFF859900, 0xFFB58900, 0xFF268BD2, 0xFFD33682, 0xFF2AA198, 0xFF93A1A1,
        0xFF586E75, 0xFFEF5350, 0xFF9EB600, 0xFFD9A800, 0xFF4BA3E8, 0xFFE65C9A, 0xFF3CC4B9, 0xFFFDF6E3
    )

    val DRACULA = theme(
        "dracula", "Dracula", 0xFF282A36, 0xFFF8F8F2, 0xFFF8F8F2,
        0xFF44475A, 0xFFFF5555, 0xFF50FA7B, 0xFFF1FA8C, 0xFFBD93F9, 0xFFFF79C6, 0xFF8BE9FD, 0xFFF8F8F2,
        0xFF6272A4, 0xFFFF6E6E, 0xFF69FF94, 0xFFFFFFA5, 0xFFD6ACFF, 0xFFFF92DF, 0xFFA4FFFF, 0xFFFFFFFF
    )

    val NORD = theme(
        "nord", "Nord", 0xFF2E3440, 0xFFD8DEE9, 0xFFD8DEE9,
        0xFF4C566A, 0xFFBF616A, 0xFFA3BE8C, 0xFFEBCB8B, 0xFF81A1C1, 0xFFB48EAD, 0xFF88C0D0, 0xFFD8DEE9,
        0xFF7B88A1, 0xFFD6808A, 0xFFB5D0A0, 0xFFF0D399, 0xFF8FB1D6, 0xFFC4A0BD, 0xFF8FBCBB, 0xFFECEFF4
    )

    val HIGH_CONTRAST = theme(
        "high-contrast", "High Contrast", 0xFF000000, 0xFFFFFFFF, 0xFFFFFF00,
        0xFF555555, 0xFFFF5555, 0xFF55FF55, 0xFFFFFF55, 0xFF6C9EFF, 0xFFFF77FF, 0xFF55FFFF, 0xFFFFFFFF,
        0xFF9E9E9E, 0xFFFF8080, 0xFF80FF80, 0xFFFFFF80, 0xFF9DBBFF, 0xFFFF99FF, 0xFF80FFFF, 0xFFFFFFFF
    )

    val LIGHT = theme(
        "light", "Light", 0xFFFFFFFF, 0xFF1F2328, 0xFF0969DA,
        0xFF24292F, 0xFFA40E26, 0xFF116329, 0xFF7A4B00, 0xFF0550AE, 0xFF8250DF, 0xFF1B7C83, 0xFF1F2328,
        0xFF57606A, 0xFFB42318, 0xFF1A7F37, 0xFF8A5A00, 0xFF0969DA, 0xFF8250DF, 0xFF1B7C83, 0xFF000000
    )

    val all: List<TerminalTheme> = listOf(SHELLSTEAD, SOLARIZED_DARK, DRACULA, NORD, HIGH_CONTRAST, LIGHT)
    val DEFAULT = SHELLSTEAD

    /** Unknown or missing ids fall back to the default, so a removed theme never breaks the terminal. */
    fun byId(id: String?): TerminalTheme = all.firstOrNull { it.id == id } ?: DEFAULT

    /** WCAG 2.x contrast ratio between two 0xAARRGGBB colours, from 1.0 to 21.0. */
    fun contrast(a: Long, b: Long): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    private fun luminance(argb: Long): Double {
        fun channel(shift: Int): Double {
            val c = ((argb shr shift) and 0xFF) / 255.0
            return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
    }
}
