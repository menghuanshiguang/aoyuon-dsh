package io.aoyuon.dsh.designsystem

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Minimal tokens for the skeleton; the LiquidGlass look belongs to M3. */
object AoyuonColors {
    val ink = Color(0xFF0B1220)
    val surface = Color(0xFFF7F8FA)
    val accent = Color(0xFF3B82F6)
    val muted = Color(0xFF5B6472)
}

@Composable
fun AoyuonTheme(dark: Boolean = false, content: @Composable () -> Unit) {
    val scheme = if (dark) {
        darkColorScheme(primary = AoyuonColors.accent, surface = AoyuonColors.ink)
    } else {
        lightColorScheme(primary = AoyuonColors.accent, surface = AoyuonColors.surface)
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
