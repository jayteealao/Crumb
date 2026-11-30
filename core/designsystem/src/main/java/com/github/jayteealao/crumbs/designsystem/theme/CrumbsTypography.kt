package com.github.jayteealao.crumbs.designsystem.theme

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.github.jayteealao.crumbs.designsystem.R

// Brutalist type pairing: Funnel Display for headlines, IBM Plex Mono for
// everything index/meta/body. Bundled in res/font/ so default Blocking
// loading matches the offline-rendering NFR.
private val FunnelDisplay =
    FontFamily(
        Font(resId = R.font.funnel_display_regular, weight = FontWeight.Normal),
        Font(resId = R.font.funnel_display_medium, weight = FontWeight.Medium),
        Font(resId = R.font.funnel_display_bold, weight = FontWeight.Bold),
    )

private val IBMPlexMono =
    FontFamily(
        Font(resId = R.font.ibm_plex_mono_regular, weight = FontWeight.Normal),
        Font(resId = R.font.ibm_plex_mono_medium, weight = FontWeight.Medium),
        Font(resId = R.font.ibm_plex_mono_bold, weight = FontWeight.Bold),
    )

// Every role that carries readable text is at least 12sp: the mono labels
// (nav tabs, counts, banner and snackbar actions, tags, card meta) were 10sp.
object CrumbsTypography {
    val displayHeadline =
        TextStyle(
            fontFamily = FunnelDisplay,
            fontSize = 32.sp,
            lineHeight = 36.sp, // 1.1+: wrapped headlines must not touch descenders
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.6).sp,
        )

    val displaySmall =
        TextStyle(
            fontFamily = FunnelDisplay,
            fontSize = 22.sp,
            lineHeight = 25.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.4).sp,
        )

    val titleSection =
        TextStyle(
            fontFamily = IBMPlexMono,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.5.sp,
        )

    val bodyMono =
        TextStyle(
            fontFamily = IBMPlexMono,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.Normal,
        )

    val metaMono =
        TextStyle(
            fontFamily = IBMPlexMono,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = 0.6.sp,
        )

    val captionMono =
        TextStyle(
            fontFamily = IBMPlexMono,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.4.sp,
        )

    val tagMono =
        TextStyle(
            fontFamily = IBMPlexMono,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.Medium,
        )

    // Interpretive scale (not defined in handoff-tokens.jsx token table — only
    // referenced by name in handoff-components.jsx CrumbsButton spec for the
    // Small/inline variant). Derived by proportional scale from captionMono:
    // letterSpacing 1.4 × (12/10) ≈ 1.7. Pending maintainer adjudication via
    // the handoff-fidelity audit (AC-K4 extension).
    val labelLarge =
        TextStyle(
            fontFamily = IBMPlexMono,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.7.sp,
        )
}
