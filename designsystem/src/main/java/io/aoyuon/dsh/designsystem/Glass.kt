package io.aoyuon.dsh.designsystem

import android.os.Build
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow

private const val GLASS_TAG = "AoyuonGlass"

/** A hairline: one of the seven steps divided down, so it still comes from a token. */
private val Hairline: Dp = AoyuonDimens.Spacing.xxs / 4

/**
 * The Aoyuon glass layer, on top of the vendored `com.kyant.backdrop` (see
 * designsystem/third-party/android-liquid-glass/VENDOR.md).
 *
 * The vendored library ships effects, not components — its own README says so — so the six P0
 * components the product uses live in this module: [GlassSurface], [GlassBar], [GlassSheet],
 * [GlassListItem], [GlassButton] and [GlassIconButton].
 *
 * **The one rule that keeps the process alive:** a sampled layer must never contain a glass node
 * that samples it. A backdrop is recorded into a `GraphicsLayer`, and if the glass sits inside its
 * own recorded layer, hwui builds a `RenderNode` that references itself; `prepareTreeImpl` and
 * `prepareListAndChildren` then recurse until the stack is gone. Measured on the OnePlus: 512
 * frames, then `SIGSEGV` in `RenderThread`. So the layer is created by [GlassBackdropLayer] alone,
 * glass nodes are its *siblings*, and [glassMaySample] plus the composition local below refuse the
 * layout that caused it instead of trusting the caller to get it right.
 *
 * Degradation has three causes and one look: no `RenderEffect` (API < 31), a `GlassQuality.Degraded`
 * subtree, or a refused self-reference. All three paint the same translucent pane with a stroke and
 * a shadow instead of trying anyway.
 */
object AoyuonGlass {

    /** `RenderEffect.createBlurEffect` and the highlight shader both need Android 12. */
    val supportsBackdropBlur: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    /** The refraction lens is a `RuntimeShader`: Android 13. */
    val supportsRefraction: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
}

/**
 * Interpolates one dimension of the glass along a scroll fraction.
 *
 * Pure on purpose, and outside [AoyuonGlass] so a JVM test never touches an Android class: the
 * scroll hook is the part with arithmetic in it, so it is the part a test can hold still. The
 * fraction is clamped, so a caller that overshoots cannot ask for a negative blur radius or a tint
 * past opaque.
 */
fun glassRamp(from: Float, to: Float, fraction: Float): Float {
    val clamped = if (fraction.isNaN()) 0f else fraction.coerceIn(0f, 1f)
    return from + (to - from) * clamped
}

/** The same ramp over tokens, so a thickening bar still only ever uses values from [AoyuonDimens]. */
fun glassRampDp(from: Dp, to: Dp, fraction: Float): Dp = from + (to - from) * glassRamp(0f, 1f, fraction)

/**
 * Whether a glass node may sample [sampledLayer], given the layer it is composed inside.
 *
 * This is the self-reference guard, and it is a real predicate: it answers `false` for the layout
 * that overflowed the stack, and `false` when there is no layer at all, so it cannot quietly be
 * always true. A JVM test pins all four cases.
 */
fun glassMaySample(enclosingLayer: Any?, sampledLayer: Any?): Boolean {
    if (sampledLayer == null) return false
    return enclosingLayer == null || enclosingLayer !== sampledLayer
}

/** The layer the current subtree is being recorded into; null outside every backdrop layer. */
private val LocalGlassLayer = staticCompositionLocalOf<LayerBackdrop?> { null }

/**
 * Records everything behind the glass into [backdrop].
 *
 * Nothing inside [content] may be a [GlassSurface], [GlassBar], [GlassSheet], [GlassListItem],
 * [GlassButton] or [GlassIconButton] that samples this same backdrop — that is the render-tree
 * cycle. Put the glass nodes as siblings of this call, on top of it.
 */
@Composable
fun GlassBackdropLayer(
    backdrop: LayerBackdrop,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    CompositionLocalProvider(LocalGlassLayer provides backdrop) {
        Box(modifier.layerBackdrop(backdrop), content = content)
    }
}

/** A backdrop to record a background layer into, and to hand to the glass on top of it. */
@Composable
fun rememberGlassBackdrop(): LayerBackdrop = rememberLayerBackdrop()

/**
 * A rounded pane of liquid glass: blurred and slightly refracted backdrop, a specular rim, a soft
 * shadow, and the caller's content on top.
 *
 * Every primitive in this module is this composable underneath, so the degradation rules are
 * written once: the pane samples the backdrop only when it is outside its own layer, the platform
 * can blur, and [LocalGlassQuality] is [GlassQuality.Full].
 */
@Composable
fun GlassSurface(
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(AoyuonDimens.Radius.xl),
    blurRadius: Dp = AoyuonDimens.Spacing.md,
    refractionHeight: Dp = AoyuonDimens.Spacing.xs,
    refractionAmount: Dp = AoyuonDimens.Spacing.md,
    tint: Color = Color.Unspecified,
    elevation: Dp = AoyuonDimens.Spacing.md,
    content: @Composable BoxScope.() -> Unit = {},
) {
    val scheme = LocalAoyuonSemantic.current
    val quality = LocalGlassQuality.current
    val enclosing = LocalGlassLayer.current
    val samples = glassMaySample(enclosing, backdrop)
    val blurred = samples && AoyuonGlass.supportsBackdropBlur && quality == GlassQuality.Full
    val reason = when {
        !samples -> "self_reference"
        quality == GlassQuality.Degraded -> "quality_degraded"
        !AoyuonGlass.supportsBackdropBlur -> "api<31"
        else -> "ok"
    }
    LaunchedEffect(blurred, reason) {
        // Evidence for docs/14: which path this pane actually took on this device.
        Log.i(
            GLASS_TAG,
            "GLASS path=${if (blurred) "backdrop" else "fallback"} api=${Build.VERSION.SDK_INT}" +
                " blur=${if (blurred) "on" else "off"}" +
                " refract=${if (blurred && AoyuonGlass.supportsRefraction) "on" else "off"}" +
                " reason=$reason",
        )
    }
    val surfaceTint = if (tint == Color.Unspecified) scheme.glassTint else tint

    val surface = if (blurred) {
        Modifier.drawBackdrop(
            backdrop = backdrop,
            shape = { shape },
            effects = {
                vibrancy()
                blur(blurRadius.toPx())
                // The shader path is API 33; below that `lens` returns without doing anything, so
                // the same call is safe on 31 and 32 and simply leaves the blur alone.
                lens(refractionHeight.toPx(), refractionAmount.toPx())
            },
            highlight = { Highlight.Default },
            shadow = { Shadow(radius = elevation, color = scheme.shadow) },
            onDrawSurface = { drawRect(surfaceTint) },
        )
    } else {
        Modifier
            .shadow(elevation / 2, shape)
            .clip(shape)
            .background(scheme.glassFallbackFill)
            .background(surfaceTint, shape)
            .border(Hairline, scheme.glassStroke, shape)
    }
    Box(modifier.then(surface), content = content)
}

/**
 * The top bar. It is a [GlassSurface] whose thickness follows [scrolledFraction] — 0 at the top of
 * the page, 1 once the list has moved a screen away — so the bar thickens as content slides under
 * it. It samples the layer behind it, never its own; composed inside that layer it degrades like
 * any other [GlassSurface]. The bar reads at full bleed to the top edge and pads its own text out
 * of the status bar.
 */
@Composable
fun GlassBar(
    backdrop: Backdrop,
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    scrolledFraction: Float = 0f,
    leading: (@Composable () -> Unit)? = null,
) {
    val scheme = LocalAoyuonSemantic.current
    GlassSurface(
        backdrop = backdrop,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(
            bottomStart = AoyuonDimens.Radius.xl,
            bottomEnd = AoyuonDimens.Radius.xl,
        ),
        blurRadius = glassRampDp(AoyuonDimens.Spacing.sm, AoyuonDimens.Spacing.lg, scrolledFraction),
        refractionHeight = AoyuonDimens.Spacing.xs,
        refractionAmount = glassRampDp(AoyuonDimens.Spacing.xs, AoyuonDimens.Spacing.lg, scrolledFraction),
        tint = scheme.glassTint.copy(alpha = glassRamp(0.12f, 0.30f, scrolledFraction)),
        elevation = glassRampDp(AoyuonDimens.Spacing.xs, AoyuonDimens.Spacing.lg, scrolledFraction),
    ) {
        // `docs/05 §二` and R-red-7: the words sit on `surface`, not on the pane. Measured on the
        // device, this bar's title over the sampled wash was 3.91:1 and the muted subtitle 3.59:1.
        // A stronger text colour does not repair that — the thing underneath is a bright gradient,
        // so white and near-black both land around 3.6–3.9. The bar keeps its rim, its blur and its
        // specular highlight; the plate is inside it.
        Row(
            Modifier
                .statusBarsPadding()
                .padding(horizontal = AoyuonDimens.Spacing.lg, vertical = AoyuonDimens.Spacing.xs)
                .clip(RoundedCornerShape(AoyuonDimens.Radius.md))
                .background(scheme.surface)
                .padding(horizontal = AoyuonDimens.Spacing.md, vertical = AoyuonDimens.Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AoyuonDimens.Spacing.md),
        ) {
            if (leading != null) leading()
            Column(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(AoyuonDimens.Spacing.xxs),
            ) {
                Text(title, style = TextStyle(fontSize = AoyuonType.title), color = scheme.onSurface)
                if (subtitle != null && subtitle.isNotEmpty()) {
                    Text(
                        text = subtitle,
                        style = TextStyle(fontSize = AoyuonType.caption),
                        color = scheme.onSurfaceMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
