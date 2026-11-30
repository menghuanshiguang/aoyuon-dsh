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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Shape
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

/**
 * A bottom sheet: square bottom corners and its content in a padded column.
 *
 * No drag handle on purpose — `docs/05 §八` lists the reference's"把手 + 回弹曲线" under 不抄, because
 * it is iOS sheet semantics Android users do not expect.
 */
@Composable
fun GlassSheet(
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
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
        // A pill: percent, not a radius token (docs/14 v1.3) — half of a token height goes
        // wrong the moment the height changes.
        shape = RoundedCornerShape(percent = 50),
        tint = if (emphasized) scheme.accent.copy(alpha = 0.55f) else scheme.glassTint,
    ) {
        Row(
            Modifier
                .clickable(role = Role.Button, onClick = onClick)
                .height(AoyuonDimens.Size.button)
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
        modifier = modifier.size(AoyuonDimens.Size.iconButton),
        shape = CircleShape,
    ) {
        Box(
            Modifier
                .size(AoyuonDimens.Size.iconButton)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { this.contentDescription = contentDescription },
            contentAlignment = Alignment.Center,
        ) { icon() }
    }
}

/**
 * Content on an opaque plate, inside a glass pane.
 *
 * `docs/05 §二` puts glass on containers and controls, never on content. That is not a style
 * preference: measured on the device from the same screenshot, white text over the sampled backdrop
 * came out at **2.87:1**, and a muted line at 2.91:1 — against a 4.5:1 floor. No tint adjustment
 * repairs that without making the pane solid anyway, so the pane keeps its rim, its blur and its
 * refraction, and the words move onto [AoyuonSemantic.surface].
 *
 * Measured pairs for what this produces: dark 16.23:1 (muted 10.57:1), light 18.28:1 (muted 5.98:1).
 */
@Composable
fun GlassContentPlate(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(AoyuonDimens.Radius.md),
    content: @Composable ColumnScope.() -> Unit,
) {
    val scheme = LocalAoyuonSemantic.current
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(scheme.surface)
            .padding(AoyuonDimens.Spacing.md),
        content = content,
    )
}
