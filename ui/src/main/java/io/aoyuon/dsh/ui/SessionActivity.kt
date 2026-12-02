package io.aoyuon.dsh.ui

import android.Manifest
import android.graphics.drawable.ColorDrawable
import android.app.Activity
import android.widget.Toast
import android.speech.RecognizerIntent
import androidx.activity.result.contract.ActivityResultContracts
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import io.aoyuon.dsh.designsystem.AoyuonTheme
import io.aoyuon.dsh.designsystem.GlassQuality
import io.aoyuon.dsh.designsystem.LocalGlassQuality
import io.aoyuon.dsh.domain.DisplayEntry
import io.aoyuon.dsh.domain.DisplayReplay
import io.aoyuon.dsh.domain.EngineSessionCatalog
import io.aoyuon.dsh.domain.LiveConversationObserver
import io.aoyuon.dsh.domain.LiveTextDelta
import io.aoyuon.dsh.domain.LocalEngineAccess
import io.aoyuon.dsh.domain.RemoteCall
import io.aoyuon.dsh.domain.RemoteWorkspace
import io.aoyuon.dsh.domain.ScheduleTaskView
import io.aoyuon.dsh.domain.ScheduleTasks
import io.aoyuon.dsh.domain.PluginCatalog
import io.aoyuon.dsh.domain.ModelBridge
import io.aoyuon.dsh.domain.ModelChoice
import io.aoyuon.dsh.domain.PluginEntry
import io.aoyuon.dsh.domain.SpeechBridge
import io.aoyuon.dsh.domain.RemoteWorkspaces
import io.aoyuon.dsh.domain.SessionCatalog
import io.aoyuon.dsh.domain.SessionCatalogReport
import io.aoyuon.dsh.domain.SessionSummary
import io.aoyuon.dsh.domain.WorkspaceEntry
import io.aoyuon.dsh.domain.WorkspaceFiles
import java.io.File
import java.util.Locale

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
    private val conversation = mutableStateOf<List<DisplayEntry>>(emptyList())
    private val conversationStatus = mutableStateOf("")
    private val selectedSessionId = mutableStateOf<String?>(null)
    private val workspaceFiles = mutableStateOf<List<WorkspaceEntry>>(emptyList())
    private val workspacePath = mutableStateOf("")
    private val workspacePreview = mutableStateOf("")
    private val workspaceFilesStatus = mutableStateOf("")
    private val scheduleStatus = mutableStateOf("")
    private val scheduleTasks = mutableStateOf<List<ScheduleTaskView>>(emptyList())
    private val sessionHits = mutableStateOf<List<io.aoyuon.dsh.domain.SessionHit>>(emptyList())
    private val plugins = mutableStateOf<List<PluginEntry>>(emptyList())
    private val modelChoices = mutableStateOf<List<ModelChoice>>(emptyList())
    private val modelStatus = mutableStateOf("")
    private val pluginsStatus = mutableStateOf("")
    private var pendingPrompt: String? = null
    private var promptSent = false
    private var workspace: RemoteWorkspace? = null
    private val main = Handler(Looper.getMainLooper())
    private val voiceText = mutableStateOf("")
    private val speechLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                val spoken = result.data
                    ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                    ?.firstOrNull()
                    ?.trim()
                if (!spoken.isNullOrEmpty()) voiceText.value = spoken
            }
        }
    private var foreground = false
    private var speakReplies = false
    private var ttsReady = false
    private var tts: TextToSpeech? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        speakReplies = getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_SPEAK, false)
        askForNotificationPermission()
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
        // System share (docs/06 三档「系统分享接收」): whatever the owner sends from another app
        // becomes this conversation's next turn — the same path a launch prompt takes, so a share
        // needs no input the device executor does not have.
        val sharedText =
            intent?.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        val shellPrompt =
            intent?.getStringExtra(EXTRA_SHELL_PROMPT)?.takeIf { it.isNotEmpty() } ?: sharedText
        if (sharedText != null) evidence("SHELL_SHARE chars=${sharedText.length}")
        evidence(
            "SHELL_START tab=${shellTab.name} sidebar=$shellSidebar session=${if (shellSession == null) "none" else "set"}" +
                " prompt=${if (shellPrompt == null) "none" else shellPrompt.length}",
        )
        // A prompt handed in at launch goes out without a tap: the device executor has no input
        // method, so this is how one conversation turn gets proven on the real phone. Without a
        // session id it waits for the catalog and goes to the session that catalog just created —
        // which is the only session a freshly installed build has anyway.
        selectedSessionId.value = shellSession
        pendingPrompt = shellPrompt
        if (shellPrompt != null && shellSession != null) {
            promptSent = true
            sendPrompt(shellSession.removePrefix(ENGINE_ID_PREFIX), shellPrompt)
        }
        // The Bot page's buttons do not receive taps on this phone build, so the scheduled job is
        // reachable from the launch extras as well: the same call the button makes, driven by adb.
        if (intent?.getBooleanExtra(EXTRA_SELECT_MODEL_TEST, false) == true) {
            Log.i(TAG, "MODEL_HOOK armed")
            main.postDelayed({ selectModelFor("session-c61fa7eb-bb2f-4033-ba7d-7009a67ba177", "deepseek-official", "deepseek-v4-pro", "DeepSeek · DeepSeek-V4-Pro") }, 6_000)
        }
        if (intent?.getBooleanExtra(EXTRA_MODEL_TEST, false) == true) {
            val active = LocalEngineAccess.current()
            if (active == null) {
                Log.w(TAG, "MODEL_FAIL no engine connection")
            } else {
                Thread({
                    runCatching { ModelBridge(active).catalogRaw() }
                        .onSuccess { raw -> main.post { Log.i(TAG, "MODEL_CATALOG ${raw.take(2000)}") } }
                        .onFailure { error -> main.post { Log.w(TAG, "MODEL_FAIL ${error.message}") } }
                }, "aoyuon-model").start()
            }
        }
        if (intent?.getBooleanExtra(EXTRA_SPEECH_TEST, false) == true) {
            val active = LocalEngineAccess.current()
            if (active == null) {
                Log.w(TAG, "SPEECH_FAIL no engine connection")
            } else {
                Thread({
                    runCatching { SpeechBridge(active).catalogRaw() }
                        .onSuccess { raw -> main.post { Log.i(TAG, "SPEECH_CATALOG ${raw.take(1200)}") } }
                        .onFailure { error -> main.post { Log.w(TAG, "SPEECH_FAIL ${error.message}") } }
                }, "aoyuon-speech").start()
            }
        }
        if (intent?.getBooleanExtra(EXTRA_PLUGIN_TEST, false) == true) {
            main.postDelayed({ refreshPlugins() }, 5_000)
        }
        if (intent?.getBooleanExtra(EXTRA_WORKSPACE_REFRESH, false) == true) {
            main.postDelayed({
                if (selectedSessionId.value == null) {
                    selectedSessionId.value = "$ENGINE_ID_PREFIX" + "session-c61fa7eb-bb2f-4033-ba7d-7009a67ba177"
                }
                Log.i(TAG, "WORKSPACE_REFRESH scope=${selectedSessionId.value}")
                refreshWorkspace()
            }, 15_000)
        }
        if (intent?.getBooleanExtra(EXTRA_WORKSPACE_PROBE, false) == true) {
            main.postDelayed({
                val active = LocalEngineAccess.current()
                val scope = selectedSessionId.value?.removePrefix(ENGINE_ID_PREFIX)
                    ?: "session-c61fa7eb-bb2f-4033-ba7d-7009a67ba177"
                if (active != null) {
                    for (candidate in listOf("", ".", "/", "~", "/workspace", "dsh", "tmp")) {
                        Thread({
                            runCatching { WorkspaceFiles(active).list(scope, candidate) }
                                .onSuccess { entries -> main.post { Log.i(TAG, "WORKSPACE_PROBE path=[$candidate] rows=${entries.size}") } }
                                .onFailure { error -> main.post { Log.w(TAG, "WORKSPACE_PROBE path=[$candidate] ${error.message}") } }
                        }, "aoyuon-probe").start()
                    }
                }
            }, 10_000)
        }
        if (intent?.getBooleanExtra(EXTRA_SCHEDULE_TEST, false) == true) {
            main.postDelayed({ scheduleEveryMinute() }, 6_000)
        }
        // The window itself has to be opaque: Android 16 hands the app an edge-to-edge surface and
        // the system theme leaves it transparent, so the launcher wallpaper shows through.
        window.setBackgroundDrawable(
            ColorDrawable(if (darkMode.value) 0xFF0C0C0D.toInt() else 0xFFFFFFFF.toInt()),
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
                            onRemotePython = ::pythonThroughRelay,
                            onRemoteGpuInfo = ::gpuInfoThroughRelay,
                            onRemoteGpuImage = ::gpuImageThroughRelay,
                voiceText = voiceText.value,
                onVoice = ::startVoiceInput,
                onVoiceConsumed = { voiceText.value = "" },
                scheduleStatus = scheduleStatus.value,
                onScheduleEvery = ::scheduleEveryMinute,
                scheduleTasks = scheduleTasks.value,
                onRefreshScheduleTasks = ::refreshScheduleTasks,
                plugins = plugins.value,
                pluginsStatus = pluginsStatus.value,
                onRefreshPlugins = ::refreshPlugins,
                onTogglePlugin = ::togglePlugin,
                searchHits = sessionHits.value,
                onSearchSessions = ::searchSessions,
                onRenameSession = ::renameSession,
            modelChoices = modelChoices.value,
            modelStatus = modelStatus.value,
            onRefreshModels = ::refreshModels,
            onSelectModel = ::selectModel,
                            workspaceFiles = workspaceFiles.value,
                            workspaceStatus = workspaceFilesStatus.value,
                            onRefreshWorkspace = ::refreshWorkspace,
                            onOpenWorkspace = ::openWorkspace,
                            onUpWorkspace = ::upWorkspace,
                            onOpenSession = { summary -> selectedSessionId.value = summary.id },
                            workspacePreview = workspacePreview.value,
                            workspacePathLabel = workspacePath.value,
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
                            speakReplies = speakReplies,
                            onSpeakRepliesChange = { enabled ->
                                speakReplies = enabled
                                getSharedPreferences(PREFS, MODE_PRIVATE)
                                    .edit().putBoolean(KEY_SPEAK, enabled).apply()
                                Log.i(TAG, "SETTINGS speak=$enabled")
                            },
                            startTab = shellTab,
                            startWithSidebar = shellSidebar,
                            startSessionId = selectedSessionId.value,
                            conversation = conversation.value,
                            conversationStatus = conversationStatus.value,
                            onSend = { sessionId, text ->
                                sendPrompt(sessionId.removePrefix(ENGINE_ID_PREFIX), text)
                            },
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

    /** R2: the PC's interpreter, and the version it reports. */
    private fun pythonThroughRelay() = relayCall("Python") {
        it.python("import sys; print(sys.version.split()[0])")
    }

    /** R3: the card's name, over the relay. */
    private fun gpuInfoThroughRelay() = relayCall("显卡") { it.gpuInfo() }

    /** R3: the PC draws, the phone keeps. */
    private fun gpuImageThroughRelay() {
        val active = workspace
        if (active == null) {
            remoteStatus.value = "PC 工具：未配置"
            return
        }
        remoteStatus.value = "出图 进行中…"
        Thread({
            val outcome = runCatching { active.gpuImage() }.getOrElse {
                RemoteCall(ok = false, code = "UI_ERROR", message = it.javaClass.simpleName)
            }
            main.post {
                remoteAvailable.value = active.available
                val saved = if (outcome.ok) saveGpuImage(outcome) else null
                remoteStatus.value = if (saved != null) "出图成功：$saved" else describe("出图", outcome)
                Log.i(
                    TAG,
                    "RELAY_CALL label=出图 ok=${outcome.ok} code=${outcome.code ?: "-"} available=${active.available}",
                )
            }
        }, "aoyuon-relay").start()
    }

    /** R3: the bytes the PC drew, kept in the app's own external files directory. */
    private fun saveGpuImage(outcome: RemoteCall): String? = runCatching {
        val base64 = outcome.fields["base64"] ?: return@runCatching null
        val bytes = android.util.Base64.decode(base64, android.util.Base64.DEFAULT)
        val dir = getExternalFilesDir(null) ?: return@runCatching null
        val file = File(dir, "gpu-image.png")
        file.writeBytes(bytes)
        "gpu-image.png ${bytes.size} B"
    }.getOrNull()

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

    /**
     * One line of evidence per step, in the scratch directory the device executor is allowed to
     * read. Logcat is not usable for this on the phone in hand: a tag filter returns nothing and the
     * unfiltered tail is thousands of vendor lines a minute. The file is what survives that.
     */
    private fun evidence(line: String) {
        Log.i(TAG, line)
        // Two places, because the first one usually cannot work: SELinux refuses an untrusted app
        // write to /data/local/tmp no matter what the mode bits say, so the app's own external files
        // directory is the one that answers on a stock device. `pull` accepts exactly these two.
        runCatching {
            val shared = File(DEVICE_DIR)
            if (shared.isDirectory || shared.mkdirs()) {
                File(shared, EVIDENCE_FILE).appendText(line + "\n")
            }
        }
        runCatching {
            val own = getExternalFilesDir(null) ?: return@runCatching
            if (!own.isDirectory && !own.mkdirs()) return@runCatching
            File(own, EVIDENCE_FILE).appendText(line + "\n")
        }
    }

    /**
     * The conversation page's rows come from :domain's own observer interface, so :ui never reads a
     * Session event itself. Rows replace by id, which is what makes a streamed assistant row grow in
     * place instead of stacking one row per chunk.
     */
    private val liveObserver = object : LiveConversationObserver {
        override fun onStage(sessionId: String, operation: String) {
            Log.i(TAG, "CONVERSATION_STAGE session=$sessionId op=$operation")
        }

        override fun onFrame(sessionId: String, receivedNanos: Long, wire: String) {
            // The frames are the transport's business; the rows below are what the page draws.
        }

        override fun onReplay(replay: DisplayReplay) {
            main.post { conversation.value = replay.entries }
        }

        override fun onEntry(entry: DisplayEntry) {
            main.post {
                val next = conversation.value.toMutableList()
                val at = next.indexOfFirst { it.id == entry.id }
                if (at >= 0) next[at] = entry else next.add(entry)
                conversation.value = next
            }
        }

        override fun onText(delta: LiveTextDelta) {
            // onEntry already carries the accumulated text for this attempt.
        }
    }

    /**
     * One turn, off the main thread. Both paths are labelled: no engine connection at all is a
     * different failure from a turn the engine refused, and the log line says which one happened.
     */
    override fun onStart() {
        super.onStart()
        foreground = true
    }

    override fun onStop() {
        super.onStop()
        // The reply that lands while the owner is away is the case the notification exists for;
        // one that lands while the page is up would only be a second copy of the same text.
        foreground = false
    }

    override fun onDestroy() {
        tts?.shutdown()
        tts = null
        ttsReady = false
        super.onDestroy()
    }

    /** Lists what the engine's plugin manager holds; the page never invents an inventory. */
    private fun refreshModels() {
        val connection = LocalEngineAccess.current()
        if (connection == null) {
            modelStatus.value = "引擎未连接"
            return
        }
        modelStatus.value = "读取中…"
        Thread({
            runCatching { ModelBridge(connection).catalogRaw() }
                .onSuccess { raw ->
                    main.post {
                        modelChoices.value = ModelBridge(connection).parseCatalog(raw)
                        modelStatus.value = if (modelChoices.value.isEmpty()) "没有可选模型" else "可用模型 ${modelChoices.value.size} 个"
                        Log.i(TAG, "MODEL_LIST rows=${modelChoices.value.size}")
                    }
                }
                .onFailure { error ->
                    main.post {
                        modelStatus.value = "读取失败：${error.message}"
                        Log.w(TAG, "MODEL_FAIL ${error.message}")
                    }
                }
        }, "aoyuon-model").start()
    }

    private fun selectModel(provider: String, model: String, label: String) {
        val scope = selectedSessionId.value?.removePrefix(ENGINE_ID_PREFIX)
        if (scope.isNullOrEmpty()) {
            modelStatus.value = "先在会话页打开一个会话"
            return
        }
        selectModelFor(scope, provider, model, label)
    }

    private fun selectModelFor(scope: String, provider: String, model: String, label: String) {
        val connection = LocalEngineAccess.current()
        if (connection == null) {
            modelStatus.value = "引擎未连接"
            return
        }
        modelStatus.value = "切换中…"
        Thread({
            runCatching { ModelBridge(connection).selectRaw(scope, provider, model, null) }
                .onSuccess { raw ->
                    main.post {
                        modelStatus.value = "已切换：$label"
                        Log.i(TAG, "MODEL_SELECT session=$scope provider=$provider model=$model selected=${raw.take(160)}")
                    }
                }
                .onFailure { error ->
                    main.post {
                        modelStatus.value = "切换失败：${error.message}"
                        Log.w(TAG, "MODEL_FAIL ${error.message}")
                    }
                }
        }, "aoyuon-model").start()
    }

    private fun refreshPlugins() {
        val connection = LocalEngineAccess.current()
        if (connection == null) {
            pluginsStatus.value = "引擎未连接"
            return
        }
        pluginsStatus.value = "读取中…"
        Thread({
            runCatching { PluginCatalog(connection).list() }
                .onSuccess { list ->
                    main.post {
                        plugins.value = list
                        pluginsStatus.value = "共 ${list.size} 个，已启用 ${list.count { it.enabled }} 个"
                        Log.i(TAG, "PLUGINS_LIST rows=${list.size} enabled=${list.count { it.enabled }}")
                    }
                }
                .onFailure { error ->
                    main.post {
                        pluginsStatus.value = "读取失败：${error.message}"
                        Log.w(TAG, "PLUGINS_FAIL ${error.message}")
                    }
                }
        }, "aoyuon-plugins").start()
    }

    /** Flips one plugin; the list is re-read afterwards because the engine may refuse or reorder. */
    private fun togglePlugin(id: String, enabled: Boolean) {
        val connection = LocalEngineAccess.current()
        if (connection == null) {
            pluginsStatus.value = "引擎未连接"
            return
        }
        pluginsStatus.value = "正在${if (enabled) "启用" else "停用"}…"
        Thread({
            runCatching { PluginCatalog(connection).setEnabled(id, enabled) }
                .onSuccess {
                    Log.i(TAG, "PLUGINS_TOGGLE id=$id enabled=$enabled")
                    main.post { refreshPlugins() }
                }
                .onFailure { error ->
                    main.post {
                        pluginsStatus.value = "切换失败：${error.message}"
                        Log.w(TAG, "PLUGINS_TOGGLE_FAIL id=$id ${error.message}")
                    }
                }
        }, "aoyuon-plugins").start()
    }

    /** Creates a one-minute repeating schedule for the open session; the reply lands in the chat. */
    private fun refreshScheduleTasks() {
        val connection = LocalEngineAccess.current()
        if (connection == null) {
            scheduleStatus.value = "引擎未连接"
            return
        }
        scheduleStatus.value = "读取中…"
        Thread({
            try {
                val tasks = ScheduleTasks(connection).list()
                main.post {
                    scheduleTasks.value = tasks
                    scheduleStatus.value = "定时任务 ${tasks.size} 项"
                }
                Log.i(TAG, "SCHEDULE_LIST rows=${tasks.size}")
            } catch (error: Exception) {
                main.post { scheduleStatus.value = "读取失败：${error.message}" }
                Log.i(TAG, "SCHEDULE_LIST_FAIL ${error.message}")
            }
        }, "aoyuon-schedule-list").start()
    }

    private fun scheduleEveryMinute() {
        val connection = LocalEngineAccess.current()
        if (connection == null) {
            scheduleStatus.value = "先在会话页打开一个会话"
            return
        }
        scheduleStatus.value = "创建中…"
        Thread(
            {
                runCatching { ScheduleTasks(connection).createEvery("提醒：看一眼当前进度。", 60) }
                    .onSuccess {
                        main.post {
                            scheduleStatus.value = "已创建：每分钟给这个会话发一次"
                            Log.i(TAG, "SCHEDULE_OK every=60s")
                        }
                    }
                    .onFailure { error ->
                        main.post {
                            scheduleStatus.value = "创建失败：${error.message}"
                            Log.w(TAG, "SCHEDULE_FAIL ${error.message}")
                        }
                    }
            },
            "aoyuon-schedule",
        ).start()
    }

    /** Opens the system recognizer through RecognizerIntent; the result is seeded into the draft. */
    private fun startVoiceInput() {
        val probe = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        if (probe.resolveActivity(packageManager) == null) {
            Toast.makeText(this, "本机没有语音识别服务", Toast.LENGTH_SHORT).show()
            Log.i(TAG, "VOICE_UNAVAILABLE")
            return
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PROMPT, "说点什么")
        runCatching { speechLauncher.launch(intent) }
            .onFailure { Log.w(TAG, "VOICE_FAIL ${it.message}") }
    }

    private fun askForNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
        }
    }

    /** TTS is opted into on the settings page; an empty answer or an off switch says nothing. */
    private fun speakIfAsked(text: String) {
        if (!speakReplies || text.isEmpty()) return
        val engine = tts ?: TextToSpeech(this) { state ->
            ttsReady = state == TextToSpeech.SUCCESS
            if (ttsReady) tts?.language = Locale.getDefault()
        }.also { tts = it }
        if (!ttsReady) return
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "aoyuon-reply")
    }

    /** Only while the page is not in front: the owner asked to be told when the answer arrives. */
    private fun notifyReply(text: String) {
        if (foreground || text.isEmpty()) return
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val builder =
            if (Build.VERSION.SDK_INT >= 26) {
                manager.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "会话回复", NotificationManager.IMPORTANCE_DEFAULT),
                )
                Notification.Builder(this, CHANNEL_ID)
            } else {
                Notification.Builder(this)
            }
        val body = text.lineSequence().joinToString(" ").take(NOTIFICATION_MAX)
        val notification =
            builder
                .setSmallIcon(android.R.drawable.stat_notify_chat)
                .setContentTitle("回复已收到")
                .setContentText(body)
                .setAutoCancel(true)
                .build()
        manager.notify(NOTIFICATION_ID, notification)
        Log.i(TAG, "NOTIFY_REPLY chars=${text.length}")
    }

    private fun sendPrompt(rawSessionId: String, text: String) {
        val connection = LocalEngineAccess.current()
        if (connection == null) {
            conversationStatus.value = "没有本地引擎连接，这页发不出去"
            evidence("CONVERSATION_NO_ENGINE")
            return
        }
        conversationStatus.value = "已发送，等回复…"
        evidence("CONVERSATION_SEND session=$rawSessionId chars=${text.length}")
        Thread({
            val outcome = runCatching { connection.sendPrompt(rawSessionId, text, liveObserver) }
            main.post {
                outcome.fold(
                    { reply ->
                        conversationStatus.value = "回复已收到 · 增量 ${reply.deltas} · ${reply.text.length} 字"
                        evidence(
                            "CONVERSATION_REPLY session=${reply.sessionId} turn=${reply.turn}" +
                                " deltas=${reply.deltas} chars=${reply.text.length}",
                        )
                        speakIfAsked(reply.text)
                        notifyReply(reply.text)
                    },
                    { error ->
                        conversationStatus.value = "发送失败：${error.javaClass.simpleName}"
                        evidence(
                            "CONVERSATION_FAILED ${error.javaClass.simpleName} " +
                                (error.message?.take(SAFE_DETAIL_MAX) ?: "no message"),
                        )
                    },
                )
            }
        }, "aoyuon-turn").start()
    }

    /**
     * The engine's own workspace listing for the open session. Scope is the session the engine
     * minted, not a path: the engine decides what this session may see.
     */
    private fun upWorkspace() {
        val path = workspacePath.value
        if (path.isEmpty()) return
        workspacePath.value = path.substringBeforeLast('/', "")
        workspacePreview.value = ""
        refreshWorkspace()
    }

    private fun openWorkspace(entry: WorkspaceEntry) {
        if (entry.isDirectory) {
            workspacePath.value = entry.path
            workspacePreview.value = ""
            refreshWorkspace()
            return
        }
        val connection = LocalEngineAccess.current()
        val scope = selectedSessionId.value?.removePrefix(ENGINE_ID_PREFIX)
        if (connection == null || scope.isNullOrBlank()) return
        Thread({
            runCatching { WorkspaceFiles(connection).read(scope, entry.path) }
                .onSuccess { text ->
                    main.post {
                        workspacePreview.value = "${entry.name}\n\n" + text.take(4000)
                        Log.i(TAG, "WORKSPACE_READ name=${entry.name} chars=${text.length}")
                    }
                }
                .onFailure { error ->
                    main.post {
                        workspacePreview.value = "读取失败：${error.message}"
                        Log.w(TAG, "WORKSPACE_READ_FAIL ${error.message}")
                    }
                }
        }, "aoyuon-workspace").start()
    }

    private fun refreshWorkspace() {
        val connection = LocalEngineAccess.current()
        val scope = selectedSessionId.value?.removePrefix(ENGINE_ID_PREFIX)
        if (connection == null || scope.isNullOrBlank()) {
            workspaceFilesStatus.value = "先在会话页打开一个会话"
            return
        }
        workspaceFilesStatus.value = "读取中…"
        Thread(
            {
                runCatching { WorkspaceFiles(connection).list(scope, workspacePath.value.ifBlank { "." }) }
                    .onSuccess { entries ->
                        main.post {
                            workspaceFiles.value = entries
                            workspaceFilesStatus.value = "工作区 ${entries.size} 项"
                            Log.i(TAG, "WORKSPACE_LIST rows=${entries.size}")
                        }
                    }
                    .onFailure { error ->
                        Log.i(TAG, "WORKSPACE_FAIL ${error.message}")
                        Thread {
                            runCatching { WorkspaceFiles(connection).list(scope, workspacePath.value.ifBlank { "." }) }
                                .onSuccess { entries ->
                                    main.post {
                                        workspaceFiles.value = entries
                                        workspaceFilesStatus.value = "工作区 ${entries.size} 项"
                                        Log.i(TAG, "WORKSPACE_LIST rows=${entries.size} retry=true")
                                    }
                                }
                                .onFailure { retryError ->
                                    main.post {
                                        workspaceFilesStatus.value = "读取失败：${retryError.message}"
                                        Log.i(TAG, "WORKSPACE_FAIL retry ${retryError.message}")
                                    }
                                }
                        }.start()
                    }
            },
            "aoyuon-workspace",
        ).start()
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
        evidence(
            "UI_DOMAIN rows=${report.rows.size} listed=${report.listedSessions}" +
                " created=${report.createdSessionId}",
        )
        val queued = pendingPrompt
        if (queued != null && !promptSent) {
            promptSent = true
            selectedSessionId.value = "$ENGINE_ID_PREFIX${report.createdSessionId}"
            sendPrompt(report.createdSessionId, queued)
        }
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

    /** session/search as you type: a query change asks the engine and paints the hits above the list. */
    private fun searchSessions(query: String) {
        val connection = LocalEngineAccess.current()
        if (connection == null) {
            sessionHits.value = emptyList()
            return
        }
        Thread({
            try {
                val hits = io.aoyuon.dsh.domain.SessionActions(connection).search(query)
                main.post { sessionHits.value = hits }
                Log.i(TAG, "SESSION_SEARCH q=${query.take(24)} hits=${hits.size}")
            } catch (error: Exception) {
                main.post { sessionHits.value = emptyList() }
                Log.i(TAG, "SESSION_SEARCH_FAIL ${error.message}")
            }
        }, "aoyuon-session-search").start()
    }

    /** session/rename from the long-press dialog; the list reloads so the new title shows. */
    private fun renameSession(sessionId: String, title: String) {
        val connection = LocalEngineAccess.current()
        if (connection == null) return
        Thread({
            try {
                io.aoyuon.dsh.domain.SessionActions(connection).rename(sessionId, title)
                Log.i(TAG, "SESSION_RENAME id=$sessionId")
                main.post { load() }
            } catch (error: Exception) {
                Log.i(TAG, "SESSION_RENAME_FAIL ${error.message}")
            }
        }, "aoyuon-session-rename").start()
    }

    private companion object {
        const val EXTRA_SCHEDULE_TEST = "aoyuon.schedule.test"
        const val EXTRA_SCHEDULE_LIST_TEST = "aoyuon.schedule.list.test"
        const val EXTRA_WORKSPACE_PROBE = "aoyuon.workspace.probe"
        const val EXTRA_WORKSPACE_REFRESH = "aoyuon.workspace.refresh"
        const val EXTRA_PLUGIN_TEST = "aoyuon.plugin.test"
        const val EXTRA_SPEECH_TEST = "aoyuon.speech.test"
        const val EXTRA_MODEL_TEST = "aoyuon.model.test"
        const val EXTRA_SELECT_MODEL_TEST = "aoyuon.select.model.test"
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
        const val EXTRA_SHELL_PROMPT = "aoyuon.shell.prompt"

        // The reply conveniences from docs/06 三档: speak it, or tell the owner it landed.
        const val PREFS = "dsh"
        const val KEY_SPEAK = "speak_replies"
        const val CHANNEL_ID = "aoyuon-replies"
        const val NOTIFICATION_ID = 7
        const val NOTIFICATION_MAX = 120
        const val REQUEST_NOTIFICATIONS = 41

        /** The catalog prefixes its rows so a row is never mistaken for a raw engine id. */
        const val ENGINE_ID_PREFIX = "engine:"

        const val SAFE_DETAIL_MAX = 120

        /** The one directory the device executor may read; install makes it writable for us. */
        const val DEVICE_DIR = "/data/local/tmp/aoyuon"
        const val EVIDENCE_FILE = "conversation.log"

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
