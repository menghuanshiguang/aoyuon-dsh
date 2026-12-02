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
    background = Color(0xFFFFFFFF),
    surface = Color(0xFFF5F5F6),
    glassTint = Color(0xFFF3F3F4),
    glassStroke = Color(0xFFE3E3E6),
    glassFallbackFill = Color(0xFFF5F5F6),
    onGlass = Color(0xFF0C0C0D),
    onGlassMuted = Color(0xFF6B6B72),
    onSurface = Color(0xFF0C0C0D),
    onSurfaceMuted = Color(0xFF6B6B72),
    accent = Color(0xFF0C0C0D),
    danger = Color(0xFF9A2A1A),
    shadow = Color(0x1A000000),
)

val AoyuonDarkSemantic = AoyuonSemantic(
    background = Color(0xFF0C0C0D),
    surface = Color(0xFF141416),
    glassTint = Color(0xFF1A1A1C),
    glassStroke = Color(0xFF2E2E32),
    glassFallbackFill = Color(0xFF141416),
    onGlass = Color(0xFFF2F2F3),
    onGlassMuted = Color(0xFF9A9AA0),
    onSurface = Color(0xFFF2F2F3),
    onSurfaceMuted = Color(0xFF9A9AA0),
    accent = Color(0xFFF2F2F3),
    danger = Color(0xFFFFB4A8),
    shadow = Color(0x55000000),
)

/** The scheme in force. `AoyuonTheme` provides the light or the dark one; previews provide both. */
val LocalAoyuonSemantic = staticCompositionLocalOf { AoyuonLightSemantic }
