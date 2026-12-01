package io.aoyuon.dsh.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import io.aoyuon.dsh.designsystem.GlassBackdropLayer
import io.aoyuon.dsh.designsystem.AoyuonDimens
import io.aoyuon.dsh.designsystem.AoyuonType
import io.aoyuon.dsh.designsystem.GlassBar
import io.aoyuon.dsh.designsystem.GlassButton
import io.aoyuon.dsh.designsystem.GlassContentPlate
import io.aoyuon.dsh.designsystem.GlassSurface
import io.aoyuon.dsh.designsystem.LocalAoyuonSemantic
import com.kyant.backdrop.Backdrop
import io.aoyuon.dsh.designsystem.rememberGlassBackdrop
import io.aoyuon.dsh.domain.SessionSummary
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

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
fun SessionScreen(
    sessions: List<SessionSummary>,
    status: String = "",
    scenario: String = "",
    remoteAvailable: Boolean = false,
    remoteStatus: String = "",
    onRemoteProbe: () -> Unit = {},
    onRemoteWrite: () -> Unit = {},
    onRemoteRead: () -> Unit = {},
    onRemoteGitStatus: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val backdrop = rememberGlassBackdrop()
    val scheme = LocalAoyuonSemantic.current
    val scroll = rememberScrollState()

    // `docs/14 §2.1`: the scroll has to be driven from inside the app, because the device executor
    // has no `input` method by design. The extra name is part of the contract.
    LaunchedEffect(scenario) {
        if (scenario == PerfScenario.V1) runPerfScroll(scroll)
    }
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
                    .padding(
                        start = AoyuonDimens.Spacing.lg,
                        end = AoyuonDimens.Spacing.lg,
                        top = AoyuonDimens.Spacing.xxl * 3,
                        bottom = AoyuonDimens.Spacing.xxl * 3,
                    ),
                verticalArrangement = Arrangement.spacedBy(AoyuonDimens.Spacing.sm),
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
                .padding(AoyuonDimens.Spacing.lg),
        ) {
            GlassContentPlate {
                Text(
                    text = "LiquidGlass 已接入",
                    style = TextStyle(fontSize = AoyuonType.label),
                    color = scheme.onSurface,
                )
                Text(
                    text = status.ifEmpty { "本页只经 :domain 取数" },
                    style = TextStyle(fontSize = AoyuonType.caption),
                    color = scheme.onSurfaceMuted,
                    modifier = Modifier.padding(top = AoyuonDimens.Spacing.xxs),
                )
                // A real P0 component on the page, not only in preview: it samples the same layer.
                GlassButton(
                    backdrop = backdrop,
                    label = "刷新",
                    onClick = {},
                    modifier = Modifier.padding(top = AoyuonDimens.Spacing.sm),
                )

                // M4-R1, R1-5: the PC group is greyed while the PC does not answer, and the rest of
                // the page does not read this boolean — the engine rows above stay usable either way.
                Text(
                    text = remoteStatus.ifEmpty { "PC 工具：未配置" },
                    style = TextStyle(fontSize = AoyuonType.caption),
                    color = scheme.onSurfaceMuted,
                    modifier = Modifier.padding(top = AoyuonDimens.Spacing.sm),
                )
                RemoteToolButton(
                    backdrop = backdrop,
                    label = "探测 PC",
                    enabled = true,
                    onClick = onRemoteProbe,
                    modifier = Modifier.padding(top = AoyuonDimens.Spacing.xs),
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(AoyuonDimens.Spacing.xs),
                    modifier = Modifier.padding(top = AoyuonDimens.Spacing.xs),
                ) {
                    RemoteToolButton(backdrop, "写", remoteAvailable, onRemoteWrite)
                    RemoteToolButton(backdrop, "读", remoteAvailable, onRemoteRead)
                    RemoteToolButton(backdrop, "git status", remoteAvailable, onRemoteGitStatus)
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
 * One row. Plain on purpose: it is painted *into* the sampled layer, and a glass row there would
 * be the self-reference that kills the process. Rows get their glass for free — the bar blurs them.
 */
@Composable
private fun SessionRow(title: String, detail: String) {
    val scheme = LocalAoyuonSemantic.current
    // docs/14 §3.2 v1.5 puts the selected row at Radius.md (18); the wider Radius.lg belongs to
    // cards. This row is not selection-gated yet — every row is drawn tinted — which is session-page
    // work, not a token question.
    val shape = RoundedCornerShape(AoyuonDimens.Radius.md)
    Box(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            // Opaque on purpose: `docs/05 §二` keeps content off the glass, and this text measured
            // 2.87:1 against the sampled backdrop when the plate was 0x2EFFFFFF.
            .background(scheme.surface)
            .border(AoyuonDimens.Spacing.xxs / 4, scheme.glassStroke, shape)
    ) {
        Column(Modifier.padding(AoyuonDimens.Spacing.lg)) {
            Text(
                text = title,
                style = TextStyle(fontSize = AoyuonType.body),
                color = scheme.onSurface,
            )
            if (detail.isNotEmpty()) {
                Text(
                    text = detail,
                    style = TextStyle(fontSize = AoyuonType.caption),
                    color = scheme.onSurfaceMuted,
                    modifier = Modifier.padding(top = AoyuonDimens.Spacing.xxs),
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
                val bandHeight = (AoyuonDimens.Spacing.xxs / 2).toPx()
                val step = AoyuonDimens.Spacing.lg.toPx()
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

/**
 * `perf-scroll-v1`: drive a real scroll for 24 × 400 ms, stand still for 2 s, then say `end`.
 *
 * A frame is consumed with [withFrameNanos] and the list is moved on that same frame, so one
 * iteration is one rendered frame the OS can account for. Setting the scroll value from a coroutine
 * that does not wait for the frame — the obvious way — coalesces several steps into one draw and
 * makes the frame count meaningless.
 *
 * It ping-pongs at the ends rather than jumping back to the top: a jump is one enormous frame, and a
 * scenario whose last third is a single 100 ms frame would flatter its own numbers.
 *
 * With nothing to scroll it ends at once with `frames=0` instead of waiting: the device-side
 * collector blocks on the `end` marker, so a hang there would read as a broken device rather than an
 * empty list.
 */
private suspend fun runPerfScroll(scroll: ScrollState) {
    PerfScenario.start()

    var waited = 0L
    while (scroll.maxValue <= 0 && waited < FIRST_LAYOUT_TIMEOUT_MS) {
        withFrameNanos { }
        waited += FRAME_BUDGET_MS
    }
    val span = scroll.maxValue
    if (span <= 0) {
        PerfScenario.end(0)
        return
    }

    val totalMs = PerfScenario.FLINGS * PerfScenario.FLING_INTERVAL_MS
    val perMs = span.toDouble() / PerfScenario.FLINGS / PerfScenario.FLING_INTERVAL_MS

    var frames = 0
    var warmupDrawn = false
    val begin = withFrameNanos { it }
    while (true) {
        val now = withFrameNanos { it }
        frames += 1
        val elapsed = (now - begin) / 1_000_000L
        if (elapsed >= totalMs) break

        val travelled = elapsed * perMs
        val leg = (travelled / span).toInt()
        val position = if (leg % 2 == 0) travelled - leg * span else (leg + 1) * span - travelled
        scroll.scrollTo(position.roundToInt().coerceIn(0, span))

        if (!warmupDrawn && elapsed >= PerfScenario.WARMUP_FLINGS * PerfScenario.FLING_INTERVAL_MS) {
            PerfScenario.warmup()
            warmupDrawn = true
        }
    }

    delay(PerfScenario.SETTLE_MS)
    PerfScenario.end(frames)
}

private const val FIRST_LAYOUT_TIMEOUT_MS = 5_000L
private const val FRAME_BUDGET_MS = 16L

private const val REMOTE_DISABLED_ALPHA = 0.38f

/**
 * One PC tool. [GlassButton] has no `enabled`, so the disabled look is alpha plus a click that does
 * nothing — the same treatment a Material button gets, without changing a P0 component's API for a
 * state that only this screen needs. "探测" stays enabled by design: with every control greyed there
 * would be no way back once the PC came up again.
 */
@Composable
private fun RemoteToolButton(
    backdrop: Backdrop,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    GlassButton(
        backdrop = backdrop,
        label = label,
        onClick = { if (enabled) onClick() },
        modifier = modifier.alpha(if (enabled) 1f else REMOTE_DISABLED_ALPHA),
    )
}
