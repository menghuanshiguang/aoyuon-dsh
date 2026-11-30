package io.aoyuon.dsh.designsystem

import androidx.compose.runtime.compositionLocalOf

/**
 * How much glass this device (or this screen) is allowed to do.
 *
 * [Full] samples the backdrop: blur, refraction and the specular rim. [Degraded] drops the backdrop
 * work and paints the same pane as a translucent fill with a stroke and a shadow — the change is
 * visible but continuous, so a low-end device sees a plainer pane, never a missing one. The same
 * downgrade is taken automatically on API < 31, where a `RenderEffect` blur does not exist at all.
 *
 * A screen sets it for a subtree:
 * ```
 * CompositionLocalProvider(LocalGlassQuality provides GlassQuality.Degraded) { … }
 * ```
 */
enum class GlassQuality {
    Full,
    Degraded,
}

val LocalGlassQuality = compositionLocalOf { GlassQuality.Full }
