package io.aoyuon.dsh.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.kyant.backdrop.Backdrop

/**
 * The four remaining P0 primitives, all of them [GlassSurface] underneath.
 *
 * They take a `Backdrop` for the same reason [GlassBar] does: the pane has to sample the layer
 * behind it, so the caller — which owns the [GlassBackdropLayer] — passes it down. None of them
 * creates a layer of its own, which is what keeps the render tree acyclic.
 */

/** A bottom sheet: square bottom corners, a drag handle, and its content in a padded column. */
@Composable
fun GlassSheet(
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
    showHandle: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scheme = LocalAoyuonSemantic.current
    GlassSurface(
        backdrop = backdrop,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(
            topStart = AoyuonDimens.Radius.xl,
            topEnd = AoyuonDimens.Radius.xl,
        ),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(AoyuonDimens.Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(AoyuonDimens.Spacing.sm),
        ) {
            if (showHandle) {
                Box(
                    Modifier
                        .align(Alignment.CenterHorizontally)
                        .size(
                            width = AoyuonDimens.Spacing.xl,
                            height = AoyuonDimens.Spacing.xxs,
                        )
                        .background(scheme.glassStroke, RoundedCornerShape(AoyuonDimens.Radius.sm))
                )
            }
            content()
        }
    }
}

/** One row inside a glass pane: leading slot, title, optional supporting line, trailing slot. */
@Composable
fun GlassListItem(
    backdrop: Backdrop,
    title: String,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val scheme = LocalAoyuonSemantic.current
    GlassSurface(
        backdrop = backdrop,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(AoyuonDimens.Radius.lg),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = AoyuonDimens.Spacing.lg,
                    vertical = AoyuonDimens.Spacing.md,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AoyuonDimens.Spacing.md),
        ) {
            if (leading != null) leading()
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = TextStyle(fontSize = AoyuonType.body),
                    color = scheme.onGlass,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (supporting != null && supporting.isNotEmpty()) {
                    Text(
                        text = supporting,
                        style = TextStyle(fontSize = AoyuonType.caption),
                        color = scheme.onGlassMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = AoyuonDimens.Spacing.xxs),
                    )
                }
            }
            if (trailing != null) trailing()
        }
    }
}

/** A pill button on glass. [emphasized] paints the accent so a primary action reads as primary. */
@Composable
fun GlassButton(
    backdrop: Backdrop,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    emphasized: Boolean = false,
    leading: (@Composable RowScope.() -> Unit)? = null,
) {
    val scheme = LocalAoyuonSemantic.current
    GlassSurface(
        backdrop = backdrop,
        modifier = modifier,
        shape = RoundedCornerShape(AoyuonDimens.Spacing.xxl / 2),
        tint = if (emphasized) scheme.accent.copy(alpha = 0.55f) else scheme.glassTint,
    ) {
        Row(
            Modifier
                .clickable(role = Role.Button, onClick = onClick)
                .height(AoyuonDimens.Spacing.xxl)
                .padding(horizontal = AoyuonDimens.Spacing.lg),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AoyuonDimens.Spacing.xs),
        ) {
            if (leading != null) leading()
            Text(
                text = label,
                style = TextStyle(fontSize = AoyuonType.label, fontWeight = FontWeight.Medium),
                color = scheme.onGlass,
            )
        }
    }
}

/**
 * A square 48 dp icon button — the minimum touch target, taken from the token scale rather than
 * written as a number. `icon` is a slot so this module needs no icon dependency.
 */
@Composable
fun GlassIconButton(
    backdrop: Backdrop,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: @Composable () -> Unit,
) {
    GlassSurface(
        backdrop = backdrop,
        modifier = modifier.size(AoyuonDimens.Spacing.xxl),
        shape = RoundedCornerShape(AoyuonDimens.Spacing.xxl / 2),
    ) {
        Box(
            Modifier
                .size(AoyuonDimens.Spacing.xxl)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { this.contentDescription = contentDescription },
            contentAlignment = Alignment.Center,
        ) { icon() }
    }
}
