package io.aoyuon.dsh.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.aoyuon.dsh.designsystem.GlassBar
import io.aoyuon.dsh.designsystem.GlassSurface
import io.aoyuon.dsh.designsystem.glassBackdropSource
import io.aoyuon.dsh.designsystem.rememberGlassBackdrop
import io.aoyuon.dsh.domain.SessionSummary

/**
 * The one page of the skeleton: it renders whatever :domain hands it and nothing else.
 *
 * The layout is a glass experiment, so the structure matters: a background wash with fine structure
 * is painted into a backdrop layer, the rows scroll *under* the bar, and the bar is a real
 * [GlassBar] over that layer. A blur only reads as glass when there is something behind it to bend,
 * which is why the wash carries bands rather than a flat fill.
 *
 * It is a scrolling [Column] rather than a `LazyColumn` because the bar's thickness follows the
 * real scroll fraction, and a lazy list does not hand one out without an extra observer.
 */
@Composable
fun SessionScreen(sessions: List<SessionSummary>, status: String = "", modifier: Modifier = Modifier) {
    val backdrop = rememberGlassBackdrop()
    val scroll = rememberScrollState()
    val scrolledFraction by remember {
        derivedStateOf {
            // 0/0 before the first layout: that is "at the top", not a NaN blur radius.
            if (scroll.maxValue <= 0) 0f else scroll.value.toFloat() / scroll.maxValue
        }
    }

    Box(modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().glassBackdropSource(backdrop)) {
            GlassWash()
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(scroll)
                    .padding(start = 20.dp, end = 20.dp, top = 152.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (sessions.isEmpty()) {
                    GlassSurface(backdrop = backdrop, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "还没有会话",
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.padding(20.dp),
                        )
                    }
                } else {
                    sessions.forEach { session ->
                        GlassSurface(backdrop = backdrop, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(20.dp)) {
                                Text(session.title, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    text = session.detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
        GlassBar(
            backdrop = backdrop,
            title = "会话",
            subtitle = status,
            modifier = Modifier.align(Alignment.TopCenter),
            scrolledFraction = scrolledFraction,
        )
    }
}

/**
 * The thing the glass has something to do. A soft gradient alone would blur into itself and look
 * identical; the fine bands and the two glows are what make the bar's blur visible in a screenshot.
 */
@Composable
private fun GlassWash() {
    Box(
        Modifier
            .fillMaxSize()
            .drawBehind {
                drawRect(
                    Brush.linearGradient(
                        colors = listOf(Color(0xFF0B1220), Color(0xFF1D4ED8), Color(0xFF7C3AED)),
                        start = Offset.Zero,
                        end = Offset(size.width, size.height),
                    )
                )
                drawCircle(
                    color = Color(0x66F472B6),
                    radius = size.minDimension * 0.55f,
                    center = Offset(size.width * 0.85f, size.height * 0.14f),
                )
                drawCircle(
                    color = Color(0x5506B6D4),
                    radius = size.minDimension * 0.45f,
                    center = Offset(size.width * 0.10f, size.height * 0.62f),
                )
                val bandHeight = 2.dp.toPx()
                val step = 26.dp.toPx()
                var y = 0f
                while (y < size.height) {
                    drawRect(
                        color = Color(0x1FFFFFFF),
                        topLeft = Offset(0f, y),
                        size = Size(size.width, bandHeight),
                    )
                    y += step
                }
            }
    )
}
