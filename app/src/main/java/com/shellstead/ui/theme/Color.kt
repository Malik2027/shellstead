package com.shellstead.ui.theme

import androidx.compose.ui.graphics.Color

// Terminal-inspired dark color scheme
val TerminalBlack = Color(0xFF1A1A2E)
val TerminalDarkBg = Color(0xFF0D1117)
val TerminalSurface = Color(0xFF161B22)
val TerminalSurfaceVariant = Color(0xFF21262D)

// Primary - cyber green
val PrimaryDark = Color(0xFF58A6FF)
val PrimaryLight = Color(0xFF1F6FEB)
val PrimaryContainerDark = Color(0xFF0D4194)
val PrimaryContainerLight = Color(0xFFD1E5FF)

// Secondary - terminal green
val SecondaryDark = Color(0xFF3FB950)
val SecondaryLight = Color(0xFF2EA043)

// Tertiary - amber
val TertiaryDark = Color(0xFFD29922)
val TertiaryLight = Color(0xFF9E6A03)

// Status colors
val ErrorRed = Color(0xFFF85149)
val ErrorContainer = Color(0xFF490202)
val WarningOrange = Color(0xFFF0883E)
val SuccessGreen = Color(0xFF3FB950)

// Terminal ANSI colors
val AnsiBlack = Color(0xFF000000)
val AnsiRed = Color(0xFFCD3131)
val AnsiGreen = Color(0xFF0DBC79)
val AnsiYellow = Color(0xFFE5E510)
val AnsiBlue = Color(0xFF2472C8)
val AnsiMagenta = Color(0xFFBC3FBC)
val AnsiCyan = Color(0xFF11A8CD)
val AnsiWhite = Color(0xFFE5E5E5)

val AnsiBrightBlack = Color(0xFF666666)
val AnsiBrightRed = Color(0xFFF14C4C)
val AnsiBrightGreen = Color(0xFF23D18B)
val AnsiBrightYellow = Color(0xFFF5F543)
val AnsiBrightBlue = Color(0xFF3B8EEA)
val AnsiBrightMagenta = Color(0xFFD670D6)
val AnsiBrightCyan = Color(0xFF29B8DB)
val AnsiBrightWhite = Color(0xFFFFFFFF)

// On colors
val OnDark = Color(0xFFE6EDF3)
val OnDarkMuted = Color(0xFF8B949E)
val OnDarkDisabled = Color(0xFF484F58)

// Material3 color scheme - Dark only (terminal app)
val DarkColorScheme = androidx.compose.material3.darkColorScheme(
    primary = PrimaryDark,
    onPrimary = Color.White,
    primaryContainer = PrimaryContainerDark,
    onPrimaryContainer = Color.White,
    secondary = SecondaryDark,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFF0B2E14),
    onSecondaryContainer = Color(0xFFA5F0B3),
    tertiary = TertiaryDark,
    onTertiary = Color.White,
    background = TerminalDarkBg,
    onBackground = OnDark,
    surface = TerminalSurface,
    onSurface = OnDark,
    surfaceVariant = TerminalSurfaceVariant,
    onSurfaceVariant = OnDarkMuted,
    error = ErrorRed,
    onError = Color.White,
    errorContainer = ErrorContainer,
    outline = Color(0xFF30363D),
    outlineVariant = Color(0xFF21262D),
    inverseSurface = Color(0xFFE6EDF3),
    inverseOnSurface = TerminalDarkBg,
    inversePrimary = PrimaryLight
)
