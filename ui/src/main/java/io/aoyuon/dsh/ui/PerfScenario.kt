package io.aoyuon.dsh.ui

import android.util.Log
import io.aoyuon.dsh.domain.SessionSummary

/**
 * The `perf-scroll-v1` fixture, `docs/14 §2.1`.
 *
 * The device has no `input` method — external injection is neither controllable nor repeatable — so
 * the performance scenario has to be driven from inside the app, from a debug build, by an extra:
 *
 * ```
 * am start … --es aoyuon.scenario perf-scroll-v1
 * ```
 *
 * The numbers below are the contract, not a preference: changing any of them makes this a new
 * scenario with a new name. The markers are what the device-side collector waits on, so they are
 * emitted verbatim:
 *
 * ```
 * PERF_SCENARIO start name=perf-scroll-v1
 * PERF_SCENARIO warmup
 * PERF_SCENARIO end frames=<n>
 * ```
 *
 * `frames` is **the app's own count** of frames it drove — one `withFrameNanos` per iteration, so
 * one per rendered frame for as long as the scenario runs. It is deliberately not `gfxinfo`'s
 * number: the OS measures the frame timeline, this measures how much work the scenario asked for,
 * and the two are compared against each other rather than one standing in for the other.
 */
object PerfScenario {

    /** Intent extra that selects a scenario. Absent means "no scenario, just show the page". */
    const val EXTRA = "aoyuon.scenario"

    const val V1 = "perf-scroll-v1"

    /** 60 fixed fixture messages: long Chinese prose mixed with code blocks, so heights vary. */
    const val MESSAGES = 60

    /** 24 flings, one every 400 ms: 9.6 s of continuous scrolling. */
    const val FLINGS = 24

    const val FLING_INTERVAL_MS = 400L

    /** The first three flings are discarded; the marker draws the line, they are not composited. */
    const val WARMUP_FLINGS = 3

    /** Two seconds of stillness at the end, so the ring buffer stops mid-motion rather than mid-step. */
    const val SETTLE_MS = 2_000L

    private const val TAG = "AoyuonUi"

    /**
     * The fixture. Deterministic on purpose: a run has to be comparable with the run before it, so
     * the text is generated from the index and never from the clock or a random source.
     */
    fun rows(): List<SessionSummary> = (1..MESSAGES).map { index -> row(index) }

    private fun row(index: Int): SessionSummary {
        val title = "会话 $index · ${TOPICS[index % TOPICS.size]}"
        val detail = when (index % 4) {
            0 -> CODE_BLOCKS[index % CODE_BLOCKS.size]
            1 -> PROSE[index % PROSE.size]
            2 -> PROSE[(index + 1) % PROSE.size] + PROSE[(index + 2) % PROSE.size]
            else -> SHORT[index % SHORT.size]
        }
        return SessionSummary(id = "perf-$index", title = title, detail = detail)
    }

    fun start() = Log.i(TAG, "PERF_SCENARIO start name=$V1")

    fun warmup() = Log.i(TAG, "PERF_SCENARIO warmup")

    fun end(frames: Int) = Log.i(TAG, "PERF_SCENARIO end frames=$frames")

    private val TOPICS = listOf(
        "玻璃层与采样层",
        "会话行与时间锚点",
        "抽屉手势",
        "令牌与间距",
        "降级路径",
    )

    private val SHORT = listOf(
        "已读。这一条短，用来在列表里制造一个明显更低的行。",
        "好，继续。",
        "同上一条，但更短。",
    )

    private val PROSE = listOf(
        "把会话页的玻璃层与采样层做成兄弟节点，是这次崩溃之后唯一还站得住的写法：采样层只记录背景与普通行，" +
            "玻璃节点永远在它外面，两者互不为祖先，也就不会出现 RenderNode 引用自身 SkiaDisplayList 的那种 512 层递归。",
        "行高与内边距不是一回事，塞进同一个桶就等于把七档间距悄悄放成了八档，所以尺寸单独成桶，" +
            "并且只允许出现在 size、width、height 这类调用点上；用错调用点照样判红。",
        "深色模式下正文不能低于十六比一的观感对比度，这是可读性的底线，不靠感觉判，靠截图像素算 WCAG 比值。",
        "一个组件在每个变体下都要有预览：浅色与深色各一对，正常与降级再各一对，四个组合缺一不可，" +
            "否则降级路径只在下雨天被人发现。",
        "分发走公开仓库的 release 资产：手机 curl 拉取、本地算 sha256、核对通过才安装，" +
            "不拿控制通道搬大文件，那条通道二十兆就断。",
    )

    private val CODE_BLOCKS = listOf(
        "fun glassMaySample(enclosing: String?, sampled: String?): Boolean =\n" +
            "    enclosing != null && enclosing != sampled\n\n" +
            "// 同一性判断，不是「恒真」的保护",
        "val shape = RoundedCornerShape(AoyuonDimens.Radius.md)\n" +
            "Modifier\n" +
            "    .clip(shape)\n" +
            "    .background(Color(0x2EFFFFFF))",
        "when (quality) {\n" +
            "    GlassQuality.Full -> renderWithBackdrop()\n" +
            "    GlassQuality.Degraded -> renderTranslucentFill()\n" +
            "}",
        "Log.i(TAG, \"PERF_SCENARIO end frames=\$frames\")\n" +
            "// 采集器等的就是这一行",
    )
}
