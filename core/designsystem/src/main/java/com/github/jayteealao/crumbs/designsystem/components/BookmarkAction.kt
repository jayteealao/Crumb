package com.github.jayteealao.crumbs.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.LocalOffer
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.github.jayteealao.crumbs.designsystem.theme.LocalCrumbsColors
import com.github.jayteealao.crumbs.designsystem.theme.LocalCrumbsShapes
import com.github.jayteealao.crumbs.designsystem.theme.LocalCrumbsSpacing
import com.github.jayteealao.crumbs.designsystem.theme.LocalCrumbsStroke
import com.github.jayteealao.crumbs.designsystem.theme.LocalCrumbsTypography
import com.github.jayteealao.crumbs.models.Bookmark

/**
 * The bookmark long-press actions, as ONE closed type. Every dispatcher (`when`) over
 * it is exhaustive, so adding an action fails to compile at each site that has not
 * decided what to do with it — the string-id `when` this replaces silently fell
 * through on a typo or a new id. [id] is the stable `popup-action-<id>` testTag suffix
 * the UI flows key on; [label]/[hint] are the cell copy; [primary]/[danger] pick the
 * cell fill and border.
 */
enum class BookmarkAction(
    val id: String,
    val label: String,
    val hint: String,
    val primary: Boolean = false,
    val danger: Boolean = false,
) {
    Tag("tag", "Tag", "Add", primary = true),
    Open("open", "Open", "Url"),
    Share("share", "Share", "Link"),
    Delete("delete", "Delete", "Remove", danger = true),
    ;

    /** Per-action glyph (a Compose-only enhancement over the JS spec, which carries none). */
    val icon: ImageVector
        get() =
            when (this) {
                Tag -> Icons.Default.LocalOffer
                Open -> Icons.Default.Language
                Share -> Icons.Default.Share
                Delete -> Icons.Default.Delete
            }
}

/**
 * One action cell of the brutalist action grid: accent fill on the primary action,
 * surface fill otherwise, ink border (error-red on the destructive action), glyph +
 * upper-cased label + hint stacked and centred.
 */
@Composable
internal fun PopupActionCell(
    action: BookmarkAction,
    modifier: Modifier = Modifier,
) {
    val colors = LocalCrumbsColors.current
    val stroke = LocalCrumbsStroke.current
    val typography = LocalCrumbsTypography.current
    val spacing = LocalCrumbsSpacing.current
    val shapes = LocalCrumbsShapes.current

    val bg = if (action.primary) colors.accent else colors.surface
    val borderColor = if (action.danger) colors.error else colors.ink
    val labelColor =
        when {
            action.danger -> colors.error
            action.primary -> colors.onAccent
            else -> colors.ink
        }
    val hintColor = if (action.primary) colors.onAccent.copy(alpha = 0.65f) else colors.ink.copy(alpha = 0.65f)

    Column(
        modifier =
            modifier
                .background(bg)
                .border(stroke.regular, borderColor, shapes.dialog)
                .padding(horizontal = spacing.md, vertical = spacing.sm),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = action.icon,
            contentDescription = null,
            tint = labelColor,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = action.label.uppercase(),
            style = typography.captionMono,
            color = labelColor,
        )
        if (action.hint.isNotBlank()) {
            Text(
                text = action.hint.uppercase(),
                style = typography.metaMono,
                color = hintColor,
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Long-press state holder — shared across all bookmark route composables.
// ---------------------------------------------------------------------------

@Stable
class LongPressState {
    var bookmark by mutableStateOf<Bookmark?>(null)
    var anchor by mutableStateOf(Offset.Zero)
    var showTagEditor by mutableStateOf(false)

    fun dismiss() {
        showTagEditor = false
        bookmark = null
    }
}

@Composable
fun rememberLongPressState(): LongPressState = remember { LongPressState() }
