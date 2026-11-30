package io.aoyuon.dsh.designsystem

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Semantic colours, defined as a light/dark pair. A screen never names a raw hex value: it asks the
 * scheme for `glassTint` or `onGlass`, and the scheme it is handed is the one for the mode it is in.
 *
 * These are intentionally not Material's roles. Glass needs two roles Material has no name for —
 * what a pane is tinted with, and what colour text is legible *on* that pane — and both flip in dark
 * mode for different reasons than `surface` does.
 */
@Immutable
data class AoyuonSemantic(
    val background: Color,
    val surface: Color,
    /** Painted inside the glass pane, over the sampled backdrop. */
    val glassTint: Color,
    /** The 1 dp rim; also the whole outline when the backdrop cannot be sampled. */
    val glassStroke: Color,
    /** Opaque stand-in for the pane when there is no backdrop to bend (API < 31, degraded quality). */
    val glassFallbackFill: Color,
    val onGlass: Color,
    val onGlassMuted: Color,
    /**
     * Text on an opaque [surface] plate. `docs/05 §二` puts glass on containers only, so content gets
     * a plate, and a plate needs its own pair: measured on the device, white on the sampled backdrop
     * came out at 2.87:1, which no tint can repair without turning the pane solid anyway.
     */
    val onSurface: Color,
    val onSurfaceMuted: Color,
    val accent: Color,
    val danger: Color,
    val shadow: Color,
)

val AoyuonLightSemantic = AoyuonSemantic(
    background = Color(0xFFF3F5F9),
    surface = Color(0xFFFFFFFF),
    glassTint = Color(0x29FFFFFF),
    glassStroke = Color(0x59FFFFFF),
    glassFallbackFill = Color(0xE6EEF1F7),
    onGlass = Color(0xFF10151F),
    onGlassMuted = Color(0x99101520),
    onSurface = Color(0xFF10151F),
    onSurfaceMuted = Color(0xFF5B6472),
    accent = Color(0xFF3B82F6),
    danger = Color(0xFFDC2626),
    shadow = Color(0x33000000),
)

val AoyuonDarkSemantic = AoyuonSemantic(
    background = Color(0xFF0B1220),
    surface = Color(0xFF141A26),
    glassTint = Color(0x1FFFFFFF),
    glassStroke = Color(0x40FFFFFF),
    glassFallbackFill = Color(0xE61B2030),
    onGlass = Color(0xFFF5F7FA),
    onGlassMuted = Color(0xB3FFFFFF),
    onSurface = Color(0xFFF5F7FA),
    onSurfaceMuted = Color(0xFFC3CAD6),
    accent = Color(0xFF60A5FA),
    danger = Color(0xFFF87171),
    shadow = Color(0x66000000),
)

/** The scheme in force. `AoyuonTheme` provides the light or the dark one; previews provide both. */
val LocalAoyuonSemantic = staticCompositionLocalOf { AoyuonLightSemantic }
