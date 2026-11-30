package io.aoyuon.dsh.designsystem

import android.os.Build
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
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

/**
 * The Aoyuon glass layer, on top of the vendored `com.kyant.backdrop` (see
 * designsystem/third-party/android-liquid-glass/VENDOR.md).
 *
 * The vendored library ships effects, not components — its own README says so — so the two
 * primitives the product uses live here: [GlassSurface] and [GlassBar].
 *
 * **The one rule that keeps the process alive:** a sampled layer must never contain a glass node
 * that samples it. A backdrop is recorded into a `GraphicsLayer`, and if the glass sits inside its
 * own recorded layer, hwui builds a `RenderNode` that references itself; `prepareTreeImpl` and
 * `prepareListAndChildren` then recurse until the stack is gone. Measured on the OnePlus: 512
 * frames, then `SIGSEGV` in `RenderThread`. So the layer is created by [GlassBackdropLayer] alone,
 * glass nodes are its *siblings*, and [glassMaySample] plus the composition local below refuse the
 * layout that caused it instead of trusting the caller to get it right.
 *
 * Degradation is a hard requirement too: a real backdrop blur is a `RenderEffect` (API 31) and the
 * refraction shader is a `RuntimeShader` (API 33). Below 31 both are unavailable, so the surface
 * falls back to a translucent fill plus a 1 dp stroke instead of trying anyway and throwing
 * NoSuchMethodError on the owner's phone.
 */
object AoyuonGlass {

    /** Light glass: a white film, the way the reference look behaves over a bright background. */
    val lightTint: Color = Color(0x29FFFFFF)

    /**
     * The fill used when there is nothing to sample (API < 31, or a refused self-reference). Dark,
     * because the glass page paints a dark wash; a light fill would leave white text unreadable.
     */
    val fallbackFill: Color = Color(0xE61B2030)
    val fallbackStroke: Color = Color(0x66FFFFFF)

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
 * Nothing inside [content] may be a [GlassSurface] or [GlassBar] that samples this same backdrop —
 * that is the render-tree cycle. Put the glass nodes as siblings of this call, on top of it.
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
 * If this node turns out to be composed inside the very layer it was handed, it refuses to sample
 * and draws [AoyuonGlass.fallbackFill] with a stroke instead. It never claims to blur what it
 * cannot, and it never builds the cycle that kills the process.
 */
@Composable
fun GlassSurface(
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(28.dp),
    blurRadius: Dp = 16.dp,
    refractionHeight: Dp = 10.dp,
    refractionAmount: Dp = 20.dp,
    tint: Color = AoyuonGlass.lightTint,
    elevation: Dp = 18.dp,
    content: @Composable BoxScope.() -> Unit = {},
) {
    val enclosing = LocalGlassLayer.current
    val samples = glassMaySample(enclosing, backdrop)
    val blurred = samples && AoyuonGlass.supportsBackdropBlur
    val reason = when {
        !samples -> "self_reference"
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
            shadow = { Shadow(radius = elevation, color = Color.Black.copy(alpha = 0.22f)) },
            onDrawSurface = { drawRect(tint) },
        )
    } else {
        Modifier
            .shadow(elevation / 2, shape)
            .clip(shape)
            .background(AoyuonGlass.fallbackFill)
            .background(tint, shape)
            .border(1.dp, AoyuonGlass.fallbackStroke, shape)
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
) {
    GlassSurface(
        backdrop = backdrop,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp),
        blurRadius = glassRamp(10f, 24f, scrolledFraction).dp,
        refractionHeight = 8.dp,
        refractionAmount = glassRamp(10f, 22f, scrolledFraction).dp,
        tint = Color.White.copy(alpha = glassRamp(0.12f, 0.30f, scrolledFraction)),
        elevation = glassRamp(8f, 22f, scrolledFraction).dp,
    ) {
        Column(
            Modifier
                .statusBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = Color.White)
            if (subtitle != null && subtitle.isNotEmpty()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.72f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
