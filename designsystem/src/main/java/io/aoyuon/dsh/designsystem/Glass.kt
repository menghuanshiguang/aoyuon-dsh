package io.aoyuon.dsh.designsystem

import android.os.Build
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

/**
 * The Aoyuon glass layer, on top of the vendored `com.kyant.backdrop` (see
 * designsystem/third-party/android-liquid-glass/VENDOR.md).
 *
 * The vendored library ships effects, not components — its own README says so — so the two
 * primitives the product uses live here: [GlassSurface] and [GlassBar].
 *
 * Degradation is a hard requirement, not a nicety: a real backdrop blur is a `RenderEffect` (API 31)
 * and the refraction shader is a `RuntimeShader` (API 33). Below 31 both are unavailable, so the
 * surface falls back to a semi-transparent fill plus a 1 dp stroke instead of trying anyway and
 * throwing NoSuchMethodError on the owner's phone.
 */
object AoyuonGlass {

    /** Light glass: a white film, the way the reference look behaves over a bright background. */
    val lightTint: Color = Color(0x29FFFFFF)

    /** The opaque fill used below API 31, where there is no backdrop to sample. */
    val fallbackFill: Color = Color(0xE6EEF1F7)
    val fallbackStroke: Color = Color(0xFFD6DAE2)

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
 * The layer everything behind the glass is painted into. Apply it to the content with
 * [glassBackdropSource], then hand it to [GlassSurface] / [GlassBar].
 */
@Composable
fun rememberGlassBackdrop(): LayerBackdrop = rememberLayerBackdrop()

/** Marks the subtree the glass samples. Put it on the background/content, never on the glass. */
fun Modifier.glassBackdropSource(backdrop: LayerBackdrop): Modifier = this.layerBackdrop(backdrop)

/**
 * A rounded pane of liquid glass: blurred and slightly refracted backdrop, a specular rim, a soft
 * shadow, and the caller's content on top.
 *
 * On API < 31 this is a translucent fill with a stroke; it never claims to blur what it cannot.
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
    val surface = if (AoyuonGlass.supportsBackdropBlur) {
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
 * it. The bar reads at full bleed to the top edge and pads its own text out of the status bar.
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
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (subtitle != null && subtitle.isNotEmpty()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = AoyuonColors.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
