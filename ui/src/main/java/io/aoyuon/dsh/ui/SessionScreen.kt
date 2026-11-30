package io.aoyuon.dsh.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.aoyuon.dsh.designsystem.GlassBackdropLayer
import io.aoyuon.dsh.designsystem.GlassBar
import io.aoyuon.dsh.designsystem.GlassSurface
import io.aoyuon.dsh.designsystem.rememberGlassBackdrop
import io.aoyuon.dsh.domain.SessionSummary

/**
 * The one page of the skeleton: it renders whatever :domain hands it and nothing else.
 *
 * The composition is deliberately three siblings, and the order is not cosmetic — it is what keeps
 * the render tree acyclic:
 *
 *   1. [GlassBackdropLayer] records the wash **and the plain rows** into one `GraphicsLayer`. No
 *      glass node is composed inside it. Putting one there is what overflowed the stack on the
 *      device (`RenderNode` referencing its own `SkiaDisplayList`, 512 frames deep).
 *   2. [GlassSurface] and [GlassBar] are siblings of that layer, drawn on top, sampling it.
 *
 * Because the rows live inside the recorded layer, they slide under the bar and get blurred by it —
 * that is the effect worth photographing, and it does not require the glass to be in the layer.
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
        // 1. The layer the glass samples. Background only: wash + rows, never glass.
        GlassBackdropLayer(backdrop = backdrop, modifier = Modifier.fillMaxSize()) {
            GlassWash()
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(scroll)
                    .padding(start = 20.dp, end = 20.dp, top = 156.dp, bottom = 140.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (sessions.isEmpty()) {
                    SessionRow(title = "还没有会话", detail = "")
                } else {
                    sessions.forEach { session ->
                        SessionRow(title = session.title, detail = session.detail)
                    }
                }
            }
        }

        // 2. The glass, above the layer and outside it.
        GlassSurface(
            backdrop = backdrop,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(20.dp),
        ) {
            Column(Modifier.padding(18.dp)) {
                Text(
                    text = "LiquidGlass 已接入",
                    style = MaterialTheme.typography.titleSmall,
                    color = Color.White,
                )
                Text(
                    text = status.ifEmpty { "本页只经 :domain 取数" },
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.72f),
                    modifier = Modifier.padding(top = 4.dp),
                )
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
 * One row. Plain on purpose: it is painted *into* the sampled layer, and a glass row there would
 * be the self-reference that kills the process. Rows get their glass for free — the bar blurs them.
 */
@Composable
private fun SessionRow(title: String, detail: String) {
    val shape = RoundedCornerShape(20.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Color(0x2EFFFFFF))
            .border(1.dp, Color(0x3DFFFFFF), shape)
    ) {
        Column(Modifier.padding(20.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = Color.White)
            if (detail.isNotEmpty()) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.70f),
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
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
