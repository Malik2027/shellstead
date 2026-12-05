package com.shellstead.ui.terminal

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.shellstead.ui.common.WindowLayout
import androidx.compose.ui.unit.sp
import com.shellstead.terminal.TerminalInput

/** Keys a phone keyboard lacks: Esc, Tab, sticky Ctrl, arrows, common symbols and Paste. */
@Composable
fun ExtraKeysRow(
    ctrlActive: Boolean,
    onToggleCtrl: () -> Unit,
    onKey: (ByteArray) -> Unit,
    onPaste: () -> Unit,
    modifier: Modifier = Modifier
) {
    val config = androidx.compose.ui.platform.LocalConfiguration.current
    val rowPadding = WindowLayout.keyRowPaddingDp(config.screenWidthDp, config.screenHeightDp).dp
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp
    ) {
        Row(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp, vertical = rowPadding),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            KeyButton("Esc", "Escape") { onKey(TerminalInput.ESC) }
            KeyButton("Tab", "Tab") { onKey(TerminalInput.TAB) }
            KeyButton("Ctrl", "Control modifier, sticky", active = ctrlActive, onClick = onToggleCtrl)
            KeyButton("↑", "Arrow up") { onKey(TerminalInput.UP) }
            KeyButton("↓", "Arrow down") { onKey(TerminalInput.DOWN) }
            KeyButton("←", "Arrow left") { onKey(TerminalInput.LEFT) }
            KeyButton("→", "Arrow right") { onKey(TerminalInput.RIGHT) }
            for (symbol in listOf("|", "~", "-", "/", "\\", "$", "*", "_")) {
                KeyButton(symbol, "Symbol $symbol") { onKey(symbol.toByteArray()) }
            }
            KeyButton("Paste", "Paste from clipboard", onClick = onPaste)
        }
    }
}

@Composable
private fun KeyButton(
    label: String,
    description: String,
    active: Boolean = false,
    onClick: () -> Unit
) {
    val haptics = LocalHapticFeedback.current
    Surface(
        onClick = {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        },
        shape = RoundedCornerShape(8.dp),
        color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
        contentColor = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier
            .defaultMinSize(minWidth = 44.dp, minHeight = androidx.compose.ui.platform.LocalConfiguration.current.let { WindowLayout.keyHeightDp(it.screenWidthDp, it.screenHeightDp) }.dp)
            .semantics { contentDescription = description }
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 12.dp)) {
            Text(label, fontFamily = FontFamily.Monospace, fontSize = 14.sp)
        }
    }
}
