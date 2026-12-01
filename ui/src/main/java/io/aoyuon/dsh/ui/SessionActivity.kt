package io.aoyuon.dsh.ui

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import io.aoyuon.dsh.designsystem.AoyuonTheme
import io.aoyuon.dsh.designsystem.GlassQuality
import io.aoyuon.dsh.designsystem.LocalGlassQuality
import io.aoyuon.dsh.domain.EngineSessionCatalog
import io.aoyuon.dsh.domain.LocalEngineAccess
import io.aoyuon.dsh.domain.RemoteCall
import io.aoyuon.dsh.domain.RemoteWorkspace
import io.aoyuon.dsh.domain.RemoteWorkspaces
import io.aoyuon.dsh.domain.SessionCatalog
import io.aoyuon.dsh.domain.SessionCatalogReport
import io.aoyuon.dsh.domain.SessionSummary

/**
 * The page reads `:domain` and nothing below it. Two paths, both labelled on screen:
 * with a local engine in this process the rows are the engine's own answer; without one the page
 * says it is showing demo rows instead of passing them off as real.
 */
class SessionActivity : ComponentActivity() {
    private val rows = mutableStateOf<List<SessionSummary>>(emptyList())
    private val status = mutableStateOf("正在读取本机引擎")
    private val scenario = mutableStateOf("")
    private val degraded = mutableStateOf(false)
    private val darkMode = mutableStateOf(false)
    private val remoteAvailable = mutableStateOf(false)
    private val remoteStatus = mutableStateOf("PC 工具：未配置")
    private var workspace: RemoteWorkspace? = null
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent?.getStringExtra(PerfScenario.EXTRA)?.let { scenario.value = it }
        degraded.value =
            intent?.getBooleanExtra(EXTRA_GLASS_DEGRADED, false) == true ||
                intent?.getStringExtra(EXTRA_GLASS) == GLASS_DEGRADED
        // The quality tier has to be readable off the device afterwards: two screenshots that differ
        // only by this flag are the whole point of the before/after pair, and a log line is what
        // says which one is which once the files are copied around.
        Log.i(TAG, "GLASS mode=${if (degraded.value) GLASS_DEGRADED else "full"}")
        prepareRelay()
        load()
        // Which screen to show first, so a screenshot can be taken of a page the device executor
        // cannot tap its way to: it has no `input` method by design.
        val shellTab = when (intent?.getStringExtra(EXTRA_SHELL_TAB)) {
            "bots" -> AppTab.Bots
            "settings" -> AppTab.Settings
            else -> AppTab.Sessions
        }
        val shellSidebar = intent?.getBooleanExtra(EXTRA_SHELL_SIDEBAR, false) == true
        val shellSession = intent?.getStringExtra(EXTRA_SHELL_SESSION)?.takeIf { it.isNotEmpty() }
        Log.i(
            TAG,
            "SHELL_START tab=${shellTab.name} sidebar=$shellSidebar session=${if (shellSession == null) "none" else "set"}",
        )
        setContent {
            AoyuonTheme(dark = darkMode.value) {
                CompositionLocalProvider(
                    LocalGlassQuality provides
                        if (degraded.value) GlassQuality.Degraded else GlassQuality.Full,
                ) {
                    if (scenario.value == PerfScenario.V1) {
                        // `docs/14 §2.1`: the perf scenario drives the old single page, unchanged, so
                        // the frame numbers stay comparable with the ones already taken.
                        SessionScreen(
                            sessions = rows.value,
                            status = status.value,
                            scenario = scenario.value,
                            remoteAvailable = remoteAvailable.value,
                            remoteStatus = remoteStatus.value,
                            onRemoteProbe = ::probeRelay,
                            onRemoteWrite = ::writeThroughRelay,
                            onRemoteRead = ::readThroughRelay,
                            onRemoteGitStatus = ::gitStatusThroughRelay,
                        )
                    } else {
                        AoyuonApp(
                            sessions = rows.value,
                            status = status.value,
                            remoteAvailable = remoteAvailable.value,
                            remoteStatus = remoteStatus.value,
                            onRemoteProbe = ::probeRelay,
                            onRemoteWrite = ::writeThroughRelay,
                            onRemoteRead = ::readThroughRelay,
                            onRemoteGitStatus = ::gitStatusThroughRelay,
                            dark = darkMode.value,
                            onDarkChange = { enabled ->
                                darkMode.value = enabled
                                Log.i(TAG, "SETTINGS dark=$enabled")
                            },
                            degraded = degraded.value,
                            onDegradedChange = { enabled ->
                                degraded.value = enabled
                                Log.i(TAG, "SETTINGS degraded=$enabled")
                            },
                            startTab = shellTab,
                            startWithSidebar = shellSidebar,
                            startSessionId = shellSession,
                        )
                    }
                }
            }
        }
    }

    /**
     * The PC half of M4-R1 is configured by the operator, never defaulted: an address this app made
     * up would be a URL that cannot work, and a token with a built-in value would be a token.
     *
     * The token is read from an extra and never printed; the log line says whether it was present.
     */
    private fun prepareRelay() {
        val host = intent?.getStringExtra(EXTRA_RELAY_HOST).orEmpty()
        val port = intent?.getIntExtra(EXTRA_RELAY_PORT, 0) ?: 0
        val token = intent?.getStringExtra(EXTRA_RELAY_TOKEN).orEmpty()
        if (host.isEmpty() || port <= 0 || token.isEmpty()) {
            remoteStatus.value = "PC 工具：未配置（缺 $EXTRA_RELAY_HOST / $EXTRA_RELAY_PORT / $EXTRA_RELAY_TOKEN）"
            Log.i(TAG, "RELAY_CONFIG host=${if (host.isEmpty()) "missing" else "set"} port=$port token=${if (token.isEmpty()) "missing" else "set"}")
            return
        }
        workspace = RemoteWorkspaces.socket(host, port, token)
        remoteStatus.value = "PC 工具：已配置，未连接"
        Log.i(TAG, "RELAY_CONFIG host=set port=$port token=set")
    }

    private fun probeRelay() = relayCall("探测") { it.gitStatus() }

    private fun writeThroughRelay() = relayCall("写") {
        it.write(RELAY_FILE, "written by the phone at ${System.currentTimeMillis()}\n")
    }

    private fun readThroughRelay() = relayCall("读") { it.read(RELAY_FILE) }

    private fun gitStatusThroughRelay() = relayCall("git status") { it.gitStatus() }

    /**
     * Every PC call goes off the main thread: the transport blocks, and a screen that waits on a
     * machine that may be asleep is a frozen screen. The result comes back on the main thread and the
     * group of tools follows `available`, which is false the moment the PC stops answering.
     */
    private fun relayCall(label: String, operation: (RemoteWorkspace) -> RemoteCall) {
        val active = workspace
        if (active == null) {
            remoteStatus.value = "PC 工具：未配置"
            return
        }
        remoteStatus.value = "$label 进行中…"
        Thread({
            val outcome = runCatching { operation(active) }.getOrElse {
                RemoteCall(ok = false, code = "UI_ERROR", message = it.javaClass.simpleName)
            }
            main.post {
                remoteAvailable.value = active.available
                remoteStatus.value = describe(label, outcome)
                Log.i(
                    TAG,
                    "RELAY_CALL label=$label ok=${outcome.ok} code=${outcome.code ?: "-"} available=${active.available}",
                )
            }
        }, "aoyuon-relay").start()
    }

    private fun describe(label: String, outcome: RemoteCall): String = when {
        outcome.ok -> "$label 成功" + outcome.fields["stdout"]?.let { "：" + it.lineSequence().first() }.orEmpty()
        outcome.offline -> "PC 不在线，工具置灰（$label）"
        outcome.revoked -> "$label 被拒：token 已撤销"
        else -> "$label 被拒：${outcome.code ?: "未知"}"
    }

    private fun load() {
        if (scenario.value == PerfScenario.V1) {
            // The fixture is not the engine's answer, and the page says so: 60 rows of generated
            // text exist to give the scroller something to scroll and gfxinfo something to measure.
            rows.value = PerfScenario.rows()
            status.value = "perf-scroll-v1 场景 · ${rows.value.size} 条 fixture"
            Log.i(TAG, "PERF_FIXTURE rows=${rows.value.size}")
            return
        }
        val connection = LocalEngineAccess.current()
        if (connection == null) {
            rows.value = DemoCatalog.recent()
            status.value = "demo 数据（本进程没有本地引擎）"
            Log.i(TAG, "UI_DOMAIN_DEMO rows=${rows.value.size}")
            return
        }
        // COUNTER-PROOF ANCHOR: CI swaps the next line for a fixture catalog that never calls :domain.
        val catalog: SessionCatalog = EngineSessionCatalog(connection, ::trace)
        Thread({
            val outcome = runCatching { catalog.load() }
            main.post { outcome.fold(::show, ::showFailure) }
        }, "aoyuon-ui-catalog").start()
    }

    private fun show(report: SessionCatalogReport) {
        rows.value = report.rows
        status.value = "来自本机引擎 · ${report.rows.size} 个会话"
        Log.i(
            TAG,
            "UI_DOMAIN source=${report.source} rows=${report.rows.size} listed=${report.listedSessions}" +
                " created=${report.createdSessionId} contract=${report.contractHash}",
        )
    }

    private fun showFailure(error: Throwable) {
        status.value = "读取失败：${error.javaClass.simpleName}"
        // Bounded, credential-free detail: the transport reports a sanitized method code.
        val detail = error.message?.takeIf { it.matches(SAFE_DETAIL) } ?: error.javaClass.simpleName
        Log.e(TAG, "UI_DOMAIN_FAILED $detail")
    }

    /** Emitted from inside :domain, so the value in the line is the one that module returned. */
    private fun trace(line: String) {
        Log.i(TRACE_TAG, "DOMAIN $line")
    }

    private companion object {
        const val TAG = "AoyuonUi"
        const val TRACE_TAG = "AoyuonUiDomain"

        /**
         * The degradation switch, taken from the intent rather than a build variant: the before and
         * after pair has to come from one installed APK, otherwise the two numbers are not the same
         * build and the comparison means nothing.
         *
         * ```
         * adb shell am start -n … --ez aoyuon.glass.degraded true
         * adb shell am start -n … --es aoyuon.glass degraded
         * ```
         */
        const val EXTRA_GLASS = "aoyuon.glass"
        const val EXTRA_GLASS_DEGRADED = "aoyuon.glass.degraded"
        const val GLASS_DEGRADED = "degraded"

        // Launch extras for the shell, used to photograph a screen without tapping it.
        const val EXTRA_SHELL_TAB = "aoyuon.shell.tab"
        const val EXTRA_SHELL_SIDEBAR = "aoyuon.shell.sidebar"
        const val EXTRA_SHELL_SESSION = "aoyuon.shell.session"

        // M4-R1: the operator hands these in; there is no default address and no default token.
        const val EXTRA_RELAY_HOST = "aoyuon.relay.host"
        const val EXTRA_RELAY_PORT = "aoyuon.relay.port"
        const val EXTRA_RELAY_TOKEN = "aoyuon.relay.token"

        /** Relative on purpose: the PC confines writes to its own workspace root. */
        const val RELAY_FILE = "aoyuon-r1.txt"

        val SAFE_DETAIL = Regex("[A-Za-z0-9 _/-]{1,120}")
    }
}

/** Demo rows, only reachable when no engine runs in this process. The page says so on screen. */
private object DemoCatalog : SessionCatalog {
    override fun load() = SessionCatalogReport(
        source = "io.aoyuon.dsh.ui.DemoCatalog",
        createdSessionId = "demo",
        listedSessions = 0,
        listedContainsCreated = false,
        contractHash = "",
        rows = listOf(
            SessionSummary("demo-1", "M1 真实对话", "session/create → selectModel → prompt → follow"),
            SessionSummary("demo-2", "M2 骨架", "本页只经 :domain 取数"),
        ),
    )
}
