package com.shellstead.ui.terminal

import android.content.Context
import com.shellstead.terminal.TerminalTheme
import com.shellstead.terminal.TerminalThemes

/** Terminal appearance settings, stored next to the saved font size. */
object TerminalPrefs {
    private const val FILE = "terminal_prefs"
    private const val KEY_THEME = "theme_id"

    fun loadTheme(context: Context): TerminalTheme =
        TerminalThemes.byId(context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY_THEME, null))

    fun saveTheme(context: Context, theme: TerminalTheme) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY_THEME, theme.id).apply()
    }
}
