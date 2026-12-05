package com.shellstead.snippets

import com.shellstead.terminal.TerminalInput

/**
 * Saved commands with `{{name}}` placeholders. Pure logic: the screens only collect values and send bytes.
 *
 * Placeholder values are typed by the user at send time and are inserted into a shell command, so they
 * are stripped of control characters (a newline in a value would otherwise run an extra command).
 */
object SnippetTemplate {
    const val MAX_NAME = 60
    const val MAX_COMMAND = 4000
    const val MAX_VALUE = 500

    private val PLACEHOLDER = Regex("""\{\{\s*([A-Za-z_][A-Za-z0-9_]{0,31})\s*}}""")

    /** Distinct placeholder names, in the order they first appear. */
    fun variables(command: String): List<String> =
        PLACEHOLDER.findAll(command).map { it.groupValues[1] }.distinct().toList()

    fun cleanValue(value: String): String = value.filter { it.code >= 32 && it.code != 127 }.take(MAX_VALUE)

    /** Replaces every placeholder in one pass, so a value that itself contains `{{x}}` is never expanded again. */
    fun fill(command: String, values: Map<String, String>): String =
        PLACEHOLDER.replace(command) { cleanValue(values[it.groupValues[1]].orEmpty()) }

    /** A user-facing problem with a snippet, or null when it can be saved. */
    fun problem(name: String, command: String): String? = when {
        name.isBlank() -> "Give the snippet a name."
        name.length > MAX_NAME -> "The name is too long (max $MAX_NAME characters)."
        command.isBlank() -> "Enter the command to send."
        command.length > MAX_COMMAND -> "The command is too long (max $MAX_COMMAND characters)."
        command.any { it.code < 32 && it != '\n' && it != '\t' && it != '\r' || it.code == 127 } ->
            "The command contains control characters, which are not allowed."
        else -> null
    }

    /** Bytes to send to the terminal: sanitised like a paste, plus Enter when [run] is set. */
    fun payload(command: String, values: Map<String, String>, run: Boolean): ByteArray {
        val body = TerminalInput.pasteBytes(fill(command, values))
        return if (run) body + byteArrayOf('\r'.code.toByte()) else body
    }
}
