package com.github.jayteealao.crumbs.designsystem.theme

import androidx.compose.ui.graphics.Color

// Brutalist palette — high-contrast, paper + ink + a single accent.
// Accent is intentionally narrow: it's punctuation, not decoration.
data class CrumbsColors(
    val background: Color,
    val surface: Color,
    // also serves the JS 'rule' role — light collapses 'rule / ink' into one swatch
    // (handoff-tokens.jsx:21); dark separates the swatches but both = #FFFFFF (lines 41, 43).
    val ink: Color,
    val onSurfaceVariant: Color,
    val accent: Color,
    // Accent-coloured TEXT on paper/surface. The raw accent is a fill colour: as
    // small text on the light paper it is about 3:1, under the 4.5:1 minimum.
    val accentText: Color,
    // Accent-coloured text on an ink ground. Ink is white in dark mode, where the
    // raw accent on it is about 3:1, so dark mode takes the deeper orange.
    val accentOnInk: Color,
    val onAccent: Color,
    val error: Color,
    val success: Color,
    val offsetShadow: Color,
    // Modal backdrop and its 45-degree hatch lines.
    val scrim: Color,
    val scrimHatch: Color,
)

val LightColors =
    CrumbsColors(
        background = Color(0xFFEFEEE9),
        surface = Color(0xFFFFFFFF),
        ink = Color(0xFF0A0A0A),
        onSurfaceVariant = Color(0xFF535353),
        accent = Color(0xFFFF5A1F),
        accentText = Color(0xFFB33A0C), // 5.9:1 on surface, 5.1:1 on background
        accentOnInk = Color(0xFFFF5A1F), // 6.4:1 on the near-black ink
        onAccent = Color(0xFF0A0A0A),
        error = Color(0xFFA40000),
        success = Color(0xFF206040),
        offsetShadow = Color(0xFF0A0A0A),
        scrim = Color.Black.copy(alpha = 0.32f),
        scrimHatch = Color.Black.copy(alpha = 0.08f),
    )

val DarkColors =
    LightColors.copy(
        background = Color(0xFF0B0B0B),
        surface = Color(0xFF161616),
        ink = Color(0xFFFFFFFF),
        onSurfaceVariant = Color(0xFF9A9A9A),
        accentText = Color(0xFFFF5A1F), // the accent itself passes on the dark grounds (5.8:1+)
        accentOnInk = Color(0xFFB33A0C), // 5.9:1 on the white ink
        error = Color(0xFFFF6B6B),
        offsetShadow = Color(0xFFFFFFFF),
        // A 32% black barely dims the near-black dark ground: darken harder and
        // draw the hatch in light ink so it stays visible.
        scrim = Color.Black.copy(alpha = 0.6f),
        scrimHatch = Color.White.copy(alpha = 0.08f),
    )
