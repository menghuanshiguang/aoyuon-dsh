package io.aoyuon.dsh.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import com.kyant.backdrop.Backdrop

/**
 * The four combinations every P0 component is previewed in — light/dark × full/degraded — so six
 * components produce 24 previews, which is what `docs/14 §2` asks for.
 *
 * `LocalGlassQuality` is what the degraded pair actually switches; the platform gate (API < 31)
 * cannot be previewed on a build machine, and saying so here is the honest version: the preview
 * shows the *quality* downgrade, and the device shows the *platform* one.
 */
data class GlassPreviewVariant(
    val dark: Boolean,
    val quality: GlassQuality,
) {
    val label: String
        get() = "${if (dark) "dark" else "light"}/${if (quality == GlassQuality.Full) "full" else "degraded"}"
}

class GlassPreviewVariants : PreviewParameterProvider<GlassPreviewVariant> {
    override val values: Sequence<GlassPreviewVariant> = sequenceOf(
        GlassPreviewVariant(dark = false, quality = GlassQuality.Full),
        GlassPreviewVariant(dark = false, quality = GlassQuality.Degraded),
        GlassPreviewVariant(dark = true, quality = GlassQuality.Full),
        GlassPreviewVariant(dark = true, quality = GlassQuality.Degraded),
    )
}

/**
 * A miniature of the real page: a recorded backdrop layer with a vivid wash, then whatever the
 * preview puts on top of it. The wash is what gives the blur something to bend — a flat colour
 * would look identical in both qualities and prove nothing.
 */
@Composable
private fun GlassScene(
    variant: GlassPreviewVariant,
    content: @Composable BoxScope.(Backdrop) -> Unit,
) {
    val scheme = if (variant.dark) AoyuonDarkSemantic else AoyuonLightSemantic
    CompositionLocalProvider(
        LocalAoyuonSemantic provides scheme,
        LocalGlassQuality provides variant.quality,
    ) {
        val backdrop = rememberGlassBackdrop()
        Box(Modifier.size(AoyuonDimens.Size.rowHeight * 6).background(scheme.background)) {
            GlassBackdropLayer(backdrop = backdrop, modifier = Modifier.matchParentSize()) {
                Box(
                    Modifier
                        .matchParentSize()
                        .background(
                            Brush.linearGradient(
                                listOf(Color(0xFF0B1220), Color(0xFF1D4ED8), Color(0xFF7C3AED)),
                            )
                        )
                )
            }
            content(backdrop)
        }
    }
}

// ---------------------------------------------------------------- 1 of 6: GlassSurface

@Preview(name = "GlassSurface", showBackground = true, widthDp = 360, heightDp = 240)
@Composable
private fun GlassSurfacePreview(
    @PreviewParameter(GlassPreviewVariants::class) variant: GlassPreviewVariant,
) {
    GlassScene(variant) { backdrop ->
        GlassSurface(
            backdrop = backdrop,
            modifier = Modifier.align(Alignment.Center).padding(AoyuonDimens.Spacing.lg),
        ) {
            Column(Modifier.padding(AoyuonDimens.Spacing.lg)) {
                Text("GlassSurface", style = TextStyle(fontSize = AoyuonType.body))
                Text(
                    variant.label,
                    style = TextStyle(fontSize = AoyuonType.caption),
                    modifier = Modifier.padding(top = AoyuonDimens.Spacing.xxs),
                )
            }
        }
    }
}

// ---------------------------------------------------------------- 2 of 6: GlassBar

@Preview(name = "GlassBar", showBackground = true, widthDp = 360, heightDp = 240)
@Composable
private fun GlassBarPreview(
    @PreviewParameter(GlassPreviewVariants::class) variant: GlassPreviewVariant,
) {
    GlassScene(variant) { backdrop ->
        GlassBar(
            backdrop = backdrop,
            title = "会话",
            subtitle = "来自本机引擎 · 1 个会话",
            modifier = Modifier.align(Alignment.TopCenter),
            scrolledFraction = 0.75f,
        )
    }
}

// ---------------------------------------------------------------- 3 of 6: GlassSheet

@Preview(name = "GlassSheet", showBackground = true, widthDp = 360, heightDp = 240)
@Composable
private fun GlassSheetPreview(
    @PreviewParameter(GlassPreviewVariants::class) variant: GlassPreviewVariant,
) {
    GlassScene(variant) { backdrop ->
        GlassSheet(
            backdrop = backdrop,
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Text("GlassSheet", style = TextStyle(fontSize = AoyuonType.title))
            Text("底部面板，顶部圆角 28dp", style = TextStyle(fontSize = AoyuonType.caption))
        }
    }
}

// ---------------------------------------------------------------- 4 of 6: GlassListItem

@Preview(name = "GlassListItem", showBackground = true, widthDp = 360, heightDp = 240)
@Composable
private fun GlassListItemPreview(
    @PreviewParameter(GlassPreviewVariants::class) variant: GlassPreviewVariant,
) {
    GlassScene(variant) { backdrop ->
        Column(
            Modifier
                .align(Alignment.Center)
                .padding(horizontal = AoyuonDimens.Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(AoyuonDimens.Spacing.sm),
        ) {
            GlassListItem(
                backdrop = backdrop,
                title = "本机引擎会话",
                supporting = "session-150952dc-e269-4e0a-8259-502eeb7a9dd4",
            )
            GlassListItem(
                backdrop = backdrop,
                title = "第二条",
                supporting = variant.label,
            )
        }
    }
}

// ---------------------------------------------------------------- 5 of 6: GlassButton

@Preview(name = "GlassButton", showBackground = true, widthDp = 360, heightDp = 240)
@Composable
private fun GlassButtonPreview(
    @PreviewParameter(GlassPreviewVariants::class) variant: GlassPreviewVariant,
) {
    GlassScene(variant) { backdrop ->
        Column(
            Modifier.align(Alignment.Center),
            verticalArrangement = Arrangement.spacedBy(AoyuonDimens.Spacing.sm),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            GlassButton(backdrop = backdrop, label = "启动 DSH", onClick = {}, emphasized = true)
            GlassButton(backdrop = backdrop, label = variant.label, onClick = {})
        }
    }
}

// ---------------------------------------------------------------- 6 of 6: GlassIconButton

@Preview(name = "GlassIconButton", showBackground = true, widthDp = 360, heightDp = 240)
@Composable
private fun GlassIconButtonPreview(
    @PreviewParameter(GlassPreviewVariants::class) variant: GlassPreviewVariant,
) {
    GlassScene(variant) { backdrop ->
        GlassIconButton(
            backdrop = backdrop,
            contentDescription = "设置",
            onClick = {},
            modifier = Modifier.align(Alignment.Center),
        ) {
            Text("＋", style = TextStyle(fontSize = AoyuonType.title))
        }
    }
}
