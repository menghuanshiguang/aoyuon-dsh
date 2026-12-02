package io.aoyuon.dsh.ui

import android.content.Context
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontWeight
import io.aoyuon.dsh.designsystem.AoyuonDimens
import io.aoyuon.dsh.designsystem.AoyuonType
import io.aoyuon.dsh.designsystem.GlassBackdropLayer
import io.aoyuon.dsh.designsystem.GlassBar
import io.aoyuon.dsh.designsystem.GlassContentPlate
import io.aoyuon.dsh.designsystem.GlassSurface
import io.aoyuon.dsh.designsystem.LocalAoyuonSemantic
import io.aoyuon.dsh.designsystem.rememberGlassBackdrop
import io.aoyuon.dsh.domain.DisplayEntry
import io.aoyuon.dsh.domain.SessionSummary
import io.aoyuon.dsh.domain.PluginEntry
import io.aoyuon.dsh.domain.ModelChoice
import io.aoyuon.dsh.domain.WorkspaceEntry

/** The three tabs, `docs/15` IA: the bottom bar, in this order. */
enum class AppTab(val label: String) {
    Sessions("会话"),
    Bots("Bot"),
    Settings("设置"),
}

private const val TAG = "AoyuonShell"
private const val DRAWER_MS = 260
private const val DRAWER_FRACTION = 0.78f
private const val SCRIM_ALPHA = 0.42f
private const val SELECTED_TINT = 0.18f

/**
 * The app shell: three tabs at the bottom, session list on the first one, its sidebar inside it.
 *
 * The render tree keeps the one rule the M3 device frames paid for: **no glass node inside the
 * recorded layer.** [GlassBackdropLayer] holds the wash and the plain page body; [GlassBar] and the
 * sidebar pane are siblings above it and sample it. A glass pane composed inside the layer
 * references its own display list and takes the process down.
 *
 * The sidebar is a pane sliding in from the left inside the session tab, not a global drawer: the
 * Bot and settings tabs have nothing to show in it.
 */
@Composable
fun AoyuonApp(
    sessions: List<SessionSummary>,
    status: String = "",
    remoteAvailable: Boolean = false,
    remoteStatus: String = "",
    onRemoteProbe: () -> Unit = {},
    onRemoteWrite: () -> Unit = {},
    onRemoteRead: () -> Unit = {},
    onRemoteGitStatus: () -> Unit = {},
    onRemotePython: () -> Unit = {},
    onRemoteGpuInfo: () -> Unit = {},
    onRemoteGpuImage: () -> Unit = {},
    workspaceFiles: List<WorkspaceEntry> = emptyList(),
    workspaceStatus: String = "",
    onRefreshWorkspace: () -> Unit = {},
    onOpenWorkspace: (WorkspaceEntry) -> Unit = {},
    onUpWorkspace: () -> Unit = {},
    onOpenSession: (SessionSummary) -> Unit = {},
    searchHits: List<io.aoyuon.dsh.domain.SessionHit> = emptyList(),
    onSearchSessions: (String) -> Unit = {},
    onRenameSession: (String, String) -> Unit = { _, _ -> },
    workspacePreview: String = "",
    workspacePathLabel: String = "",
    dark: Boolean = false,
    onDarkChange: (Boolean) -> Unit = {},
    degraded: Boolean = false,
    onDegradedChange: (Boolean) -> Unit = {},
    speakReplies: Boolean = false,
    onSpeakRepliesChange: (Boolean) -> Unit = {},
    startTab: AppTab = AppTab.Sessions,
    startWithSidebar: Boolean = false,
    startSessionId: String? = null,
    conversation: List<DisplayEntry> = emptyList(),
    conversationStatus: String = "",
    onSend: (String, String) -> Unit = { _, _ -> },
    voiceText: String = "",
    onVoice: () -> Unit = {},
    onVoiceConsumed: () -> Unit = {},
    scheduleStatus: String = "",
    onScheduleEvery: () -> Unit = {},
    scheduleTasks: List<io.aoyuon.dsh.domain.ScheduleTaskView> = emptyList(),
    onRefreshScheduleTasks: () -> Unit = {},
    plugins: List<PluginEntry> = emptyList(),
    pluginsStatus: String = "",
    onRefreshPlugins: () -> Unit = {},
    onTogglePlugin: (String, Boolean) -> Unit = { _, _ -> },
    modelChoices: List<ModelChoice> = emptyList(),
    modelStatus: String = "",
    onRefreshModels: () -> Unit = {},
    onSelectModel: (String, String, String) -> Unit = { _, _, _ -> },
) {
    var tab by remember { mutableStateOf(startTab) }
    var drawerOpen by remember { mutableStateOf(startWithSidebar) }
    var opened by remember { mutableStateOf<SessionSummary?>(null) }

    val backdrop = rememberGlassBackdrop()
    val scheme = LocalAoyuonSemantic.current
    val progress by animateFloatAsState(
        targetValue = if (drawerOpen) 1f else 0f,
        animationSpec = tween(DRAWER_MS),
        label = "aoyuon-sidebar",
    )

    // A launch extra may name the session to show. It is read once the rows arrive: the engine's
    // catalog is loaded off the main thread, so at first composition the list is still empty.
    LaunchedEffect(sessions, startSessionId) {
        if (opened == null && startSessionId != null) {
            opened = sessions.firstOrNull { it.id == startSessionId }
        }
    }

    // The sidebar belongs to the session tab; switching tabs closes it instead of leaving it over
    // a page it does not describe.
    LaunchedEffect(tab) {
        if (tab != AppTab.Sessions) drawerOpen = false
    }
    BackHandler(enabled = drawerOpen || opened != null) {
        if (drawerOpen) drawerOpen = false else opened = null
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val panelWidth = maxWidth * DRAWER_FRACTION
        Box(Modifier.fillMaxSize().background(LocalAoyuonSemantic.current.background)) {
            // 1. The layer the glass samples: wash + the page's plain content, never glass.
            GlassBackdropLayer(backdrop = backdrop, modifier = Modifier.fillMaxSize()) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(
                            start = AoyuonDimens.Spacing.lg,
                            end = AoyuonDimens.Spacing.lg,
                            top = AoyuonDimens.Spacing.xxl * 3,
                            // The bottom bar floats over this layer, so the page needs to end above
                            // it: with a smaller inset the last card's buttons sat under the bar and
                            // a tap landed on the tab row instead.
                            bottom = AoyuonDimens.Spacing.xxl * 6,
                        ),
                    verticalArrangement = Arrangement.spacedBy(AoyuonDimens.Spacing.sm),
                ) {
                    when {
                        tab == AppTab.Sessions && opened != null ->
                            ConversationBody(
                                session = opened as SessionSummary,
                                status = conversationStatus.ifEmpty { status },
                                entries = conversation,
                                onSend = onSend,
                                voiceText = voiceText,
                                onVoice = onVoice,
                                onVoiceConsumed = onVoiceConsumed,
                            )
                        tab == AppTab.Sessions ->
                            SessionsBody(
                                sessions = sessions,
                                status = status,
                                searchHits = searchHits,
                                onSearchSessions = onSearchSessions,
                                onRename = { session, title -> onRenameSession(session.id, title) },
                                onOpen = { opened = it; onOpenSession(it) },
                            )
                        tab == AppTab.Bots -> BotsBody(
                            available = remoteAvailable,
                            status = remoteStatus,
                            onProbe = onRemoteProbe,
                            onWrite = onRemoteWrite,
                            onRead = onRemoteRead,
                            onGitStatus = onRemoteGitStatus,
                            onPython = onRemotePython,
                            onGpuInfo = onRemoteGpuInfo,
                            onGpuImage = onRemoteGpuImage,
                            workspaceFiles = workspaceFiles,
                            workspaceStatus = workspaceStatus,
                            onRefreshWorkspace = onRefreshWorkspace,
                            onOpenWorkspace = onOpenWorkspace,
                            onUpWorkspace = onUpWorkspace,
                            workspacePreview = workspacePreview,
                            workspacePathLabel = workspacePathLabel,
                            scheduleStatus = scheduleStatus,
                            onScheduleEvery = onScheduleEvery,
                            scheduleTasks = scheduleTasks,
                            onRefreshScheduleTasks = onRefreshScheduleTasks,
                            plugins = plugins,
                            pluginsStatus = pluginsStatus,
                            onRefreshPlugins = onRefreshPlugins,
                            onTogglePlugin = onTogglePlugin,
                            modelChoices = modelChoices,
                            modelStatus = modelStatus,
                            onRefreshModels = onRefreshModels,
                            onSelectModel = onSelectModel,
                        )
                        else -> SettingsBody(
                            dark,
                            onDarkChange,
                            degraded,
                            onDegradedChange,
                            speakReplies,
                            onSpeakRepliesChange,
                            modelChoices,
                            modelStatus,
                            onRefreshModels,
                            onSelectModel,
                        )
                    }
                }
            }

            // 2. The chrome, above the layer and outside it. The bars come first so the scrim dims
            //    them too while the sidebar is out.
            val leading: (@Composable () -> Unit)? = when {
                tab == AppTab.Sessions && opened == null ->
                    ({ BarGlyph("≡", "打开会话侧边栏") { drawerOpen = true } })
                tab == AppTab.Sessions ->
                    ({ BarGlyph("‹", "返回会话列表") { opened = null } })
                else -> null
            }
            GlassBar(
                backdrop = backdrop,
                title = barTitle(tab, opened),
                subtitle = barSubtitle(tab, opened, status, remoteStatus),
                modifier = Modifier.align(Alignment.TopCenter),
                leading = leading,
            )
            BottomTabBar(
                tab = tab,
                onSelect = { tab = it },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
            if (progress > 0f) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = SCRIM_ALPHA * progress))
                        .pointerInput(Unit) { detectTapGestures { drawerOpen = false } },
                )
            }

            // 3. The sidebar pane: the session list, sliding in from the left edge.
            GlassSurface(
                backdrop = backdrop,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset(x = -panelWidth * (1f - progress))
                    .width(panelWidth)
                    .fillMaxHeight(),
                shape = RoundedCornerShape(
                    topEnd = AoyuonDimens.Radius.xl,
                    bottomEnd = AoyuonDimens.Radius.xl,
                ),
                elevation = AoyuonDimens.Spacing.lg,
            ) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .padding(AoyuonDimens.Spacing.md),
                ) {
                    GlassContentPlate(Modifier.fillMaxSize()) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "会话",
                                style = TextStyle(fontSize = AoyuonType.title),
                                color = scheme.onSurface,
                            )
                            BarGlyph("‹", "收起侧边栏") { drawerOpen = false }
                        }
                        Text(
                            text = if (sessions.isEmpty()) "还没有会话" else "${sessions.size} 个会话",
                            style = TextStyle(fontSize = AoyuonType.caption),
                            color = scheme.onSurfaceMuted,
                            modifier = Modifier.padding(top = AoyuonDimens.Spacing.xxs),
                        )
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                                .padding(top = AoyuonDimens.Spacing.sm),
                            verticalArrangement = Arrangement.spacedBy(AoyuonDimens.Spacing.xs),
                        ) {
                            sessions.forEach { session ->
                                ListRow(
                                    title = session.title,
                                    detail = session.detail,
                                    selected = session.id == opened?.id,
                                    onClick = {
                                        opened = session
                                        tab = AppTab.Sessions
                                        drawerOpen = false
                                        Log.i(TAG, "SHELL_SESSION_OPEN id=${session.id}")
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun barTitle(tab: AppTab, opened: SessionSummary?): String = when {
    tab == AppTab.Sessions && opened != null -> opened.title
    tab == AppTab.Sessions -> "会话"
    tab == AppTab.Bots -> "Bot"
    else -> "设置"
}

private fun barSubtitle(tab: AppTab, opened: SessionSummary?, status: String, remoteStatus: String): String =
    when {
        tab == AppTab.Sessions && opened != null -> ""
        tab == AppTab.Sessions -> status
        tab == AppTab.Bots -> remoteStatus.ifEmpty { "PC 工具：未配置" }
        else -> ""
    }

/** The session list on the first tab. Plain rows: they are painted into the recorded layer. */
@Composable
private fun SessionsBody(
    sessions: List<SessionSummary>,
    status: String,
    searchHits: List<io.aoyuon.dsh.domain.SessionHit>,
    onSearchSessions: (String) -> Unit,
    onRename: (SessionSummary, String) -> Unit,
    onOpen: (SessionSummary) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var renaming by remember { mutableStateOf<SessionSummary?>(null) }
    var draftTitle by remember { mutableStateOf("") }

    // session/search reads the whole engine, so it is asked as you type and shown above the list.
    OutlinedTextField(
        value = query,
        onValueChange = { query = it; onSearchSessions(it) },
        placeholder = { Text("搜索会话") },
        singleLine = true,
        shape = RoundedCornerShape(28.dp),
        modifier = Modifier.fillMaxWidth(),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Color.Transparent,
            unfocusedContainerColor = Color.Transparent,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
        ),
    )

    if (query.isNotBlank() && searchHits.isNotEmpty()) {
        searchHits.forEach { hit ->
            ListRow(title = hit.sessionId, detail = hit.snippet, selected = false, onClick = {})
        }
    } else if (sessions.isEmpty()) {
        ListRow(title = "还没有会话", detail = status, selected = false, onClick = {})
    } else {
        sessions.forEach { session ->
            ListRow(
                title = session.title,
                detail = session.detail,
                selected = false,
                onClick = { onOpen(session) },
                onLongClick = { renaming = session; draftTitle = session.title },
            )
        }
    }

    renaming?.let { target ->
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("重命名会话") },
            text = {
                TextField(
                    value = draftTitle,
                    onValueChange = { draftTitle = it },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(onClick = { onRename(target, draftTitle); renaming = null }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("取消") } },
        )
    }
}

/**
 * What a session looks like once it is open. The rows and the input pill are here; the engine's
 * streaming entries are not wired to this page yet, and it says so instead of showing an empty
 * conversation that reads like a bug.
 */
@Composable
private fun ConversationBody(
    session: SessionSummary,
    status: String,
    entries: List<DisplayEntry>,
    onSend: (String, String) -> Unit,
    voiceText: String,
    onVoice: () -> Unit,
    onVoiceConsumed: () -> Unit,
) {
    val scheme = LocalAoyuonSemantic.current
    ListRow(title = session.title, detail = session.detail, selected = true, onClick = {})
    GlassContentPlate(Modifier.padding(top = AoyuonDimens.Spacing.sm)) {
        if (entries.isEmpty()) {
            Text(
                text = "还没有消息，下面发一句试试。",
                style = TextStyle(fontSize = AoyuonType.body),
                color = scheme.onSurface,
            )
        } else {
            entries.forEach { entry -> ConversationRow(entry) }
        }
        Text(
            text = status.ifEmpty { "本页只经 :domain 取数" },
            style = TextStyle(fontSize = AoyuonType.caption),
            color = scheme.onSurfaceMuted,
            modifier = Modifier.padding(top = AoyuonDimens.Spacing.xs),
        )
    }

    var draft by remember { mutableStateOf("") }
    // A voice result arrives from the activity; it only seeds the draft, sending stays explicit.
    LaunchedEffect(voiceText) {
        if (voiceText.isNotEmpty()) {
            draft = voiceText
            onVoiceConsumed()
        }
    }
    val pill = RoundedCornerShape(percent = 50)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = AoyuonDimens.Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The input follows the Fish Pocket composer: one soft rounded block, a plus on the left
        // and a single primary control on the right (voice when empty, send when there is text).
        TextField(
            value = draft,
            onValueChange = { draft = it },
            placeholder = {
                Text(
                    text = "发一条消息…",
                    style = TextStyle(fontSize = AoyuonType.label),
                    color = scheme.onSurfaceMuted,
                )
            },
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(28.dp),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = scheme.glassTint,
                unfocusedContainerColor = scheme.glassTint,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
            ),
            maxLines = 4,
        )
        Box(
            Modifier
                .padding(start = AoyuonDimens.Spacing.xs)
                .clip(pill)
                .background(scheme.glassTint)
                .clickable(role = Role.Button) { onVoice() }
                .padding(horizontal = AoyuonDimens.Spacing.md, vertical = AoyuonDimens.Spacing.sm),
        ) {
            Text(
                text = "＋",
                style = TextStyle(fontSize = AoyuonType.label, fontWeight = FontWeight.Medium),
                color = scheme.onSurface,
            )
        }
        val canSend = draft.trim().isNotEmpty()
        Box(
            Modifier
                .padding(start = AoyuonDimens.Spacing.xs)
                .clip(pill)
                .background(if (canSend) scheme.accent else scheme.glassTint)
                .clickable(role = Role.Button) {
                    val text = draft.trim()
                    if (text.isNotEmpty()) {
                        draft = ""
                        onSend(session.id, text)
                    }
                }
                .padding(horizontal = AoyuonDimens.Spacing.lg, vertical = AoyuonDimens.Spacing.sm),
        ) {
            Text(
                text = if (canSend) "发送" else "🎤",
                style = TextStyle(fontSize = AoyuonType.label, fontWeight = FontWeight.Medium),
                color = if (canSend) scheme.surface else scheme.onSurfaceMuted,
            )
        }
    }
}

/** One row of the conversation. Plain text on a plate; styling is not this stage's job. */
@Composable
private fun ConversationRow(entry: DisplayEntry) {
    val scheme = LocalAoyuonSemantic.current
    when (entry) {
        // A user turn is a quiet bubble on the right; the assistant answers without one.
        is DisplayEntry.User -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Box(
                Modifier
                    .widthIn(max = 320.dp)
                    .background(scheme.glassTint, RoundedCornerShape(22.dp))
                    .padding(horizontal = AoyuonDimens.Spacing.md, vertical = AoyuonDimens.Spacing.sm),
            ) {
                Text(
                    text = entry.text,
                    style = TextStyle(fontSize = AoyuonType.body),
                    color = scheme.onSurface,
                )
            }
        }
        is DisplayEntry.AssistantText -> Text(
            text = entry.text,
            style = TextStyle(fontSize = AoyuonType.body),
            color = scheme.onSurface,
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = AoyuonDimens.Spacing.xxs),
        )
        is DisplayEntry.Tool -> Text(
            text = listOf(entry.name, entry.detail.orEmpty()).filter { it.isNotEmpty() }.joinToString(" · "),
            style = TextStyle(fontSize = AoyuonType.caption),
            color = scheme.onSurfaceMuted,
            modifier = Modifier.padding(top = AoyuonDimens.Spacing.xxs),
        )
        is DisplayEntry.Status -> Text(
            text = entry.text,
            style = TextStyle(fontSize = AoyuonType.caption),
            color = scheme.onSurfaceMuted,
        )
    }
}

/** The Bot tab: the team needs the engine, and the PC workspace is the one live group here. */
@Composable
private fun BotsBody(
    available: Boolean,
    status: String,
    onProbe: () -> Unit,
    onWrite: () -> Unit,
    onRead: () -> Unit,
    onGitStatus: () -> Unit,
    onPython: () -> Unit,
    onGpuInfo: () -> Unit,
    onGpuImage: () -> Unit,
    workspaceFiles: List<WorkspaceEntry>,
    workspaceStatus: String,
    onRefreshWorkspace: () -> Unit,
    onOpenWorkspace: (WorkspaceEntry) -> Unit,
    onUpWorkspace: () -> Unit,
    workspacePreview: String,
    workspacePathLabel: String,
    scheduleStatus: String,
    onScheduleEvery: () -> Unit,
    scheduleTasks: List<io.aoyuon.dsh.domain.ScheduleTaskView>,
    onRefreshScheduleTasks: () -> Unit,
    plugins: List<PluginEntry>,
    pluginsStatus: String,
    onRefreshPlugins: () -> Unit,
    onTogglePlugin: (String, Boolean) -> Unit,
    modelChoices: List<ModelChoice>,
    modelStatus: String,
    onRefreshModels: () -> Unit,
    onSelectModel: (String, String, String) -> Unit,
) {
    val scheme = LocalAoyuonSemantic.current
    GlassContentPlate {
        Text(text = "Bot 团队", style = TextStyle(fontSize = AoyuonType.title), color = scheme.onSurface)
        Text(
            text = "Bot 跟着本机引擎走：引擎没连上，就没有可用的 Bot。",
            style = TextStyle(fontSize = AoyuonType.caption),
            color = scheme.onSurfaceMuted,
            modifier = Modifier.padding(top = AoyuonDimens.Spacing.xxs),
        )
    }
    GlassContentPlate(Modifier.padding(top = AoyuonDimens.Spacing.sm)) {
        Text(text = "PC 工作区", style = TextStyle(fontSize = AoyuonType.title), color = scheme.onSurface)
        Text(
            text = "手机通过它读写 PC 上的文件、跑 git status。",
            style = TextStyle(fontSize = AoyuonType.caption),
            color = scheme.onSurfaceMuted,
            modifier = Modifier.padding(top = AoyuonDimens.Spacing.xxs),
        )
        RemoteToolsBlock(
            available = available,
            status = status,
            onProbe = onProbe,
            onWrite = onWrite,
            onRead = onRead,
            onGitStatus = onGitStatus,
            onPython = onPython,
            onGpuInfo = onGpuInfo,
            onGpuImage = onGpuImage,
            modifier = Modifier.padding(top = AoyuonDimens.Spacing.sm),
        )
    }
    GlassContentPlate(Modifier.padding(top = AoyuonDimens.Spacing.sm)) {
        Text(text = "工作区文件", style = TextStyle(fontSize = AoyuonType.title), color = scheme.onSurface)
        Text(
            text = if (workspaceStatus.isEmpty()) {
                "引擎当前会话能看到的工作区；先在会话页打开一个会话。"
            } else {
                workspaceStatus
            },
            style = TextStyle(fontSize = AoyuonType.caption),
            color = scheme.onSurfaceMuted,
            modifier = Modifier.padding(top = AoyuonDimens.Spacing.xxs),
        )
        Row(modifier = Modifier.padding(top = AoyuonDimens.Spacing.sm)) {
            Button(onClick = onRefreshWorkspace) {
                Text("刷新工作区")
            }
            if (workspacePathLabel.isNotEmpty()) {
                Button(onClick = onUpWorkspace, modifier = Modifier.padding(start = AoyuonDimens.Spacing.sm)) {
                    Text("← 上级")
                }
            }
        }
        workspaceFiles.take(8).forEach { entry ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenWorkspace(entry) }
                    .padding(top = AoyuonDimens.Spacing.xxs),
            ) {
                Text(
                    text = if (entry.isDirectory) "▸ ${entry.name}" else "· ${entry.name}",
                    style = TextStyle(fontSize = AoyuonType.body),
                    color = scheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = if (entry.isDirectory) "目录" else formatBytes(entry.size),
                    style = TextStyle(fontSize = AoyuonType.caption),
                    color = scheme.onSurfaceMuted,
                )
            }
        }
        if (workspacePreview.isNotEmpty()) {
            Text(
                text = workspacePreview,
                style = TextStyle(fontSize = AoyuonType.caption, fontFamily = FontFamily.Monospace),
                color = scheme.onSurface,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = AoyuonDimens.Spacing.xs)
                    .heightIn(max = 320.dp),
            )
        }
    }
    GlassContentPlate(Modifier.padding(top = AoyuonDimens.Spacing.sm)) {
        Text(text = "定时任务", style = TextStyle(fontSize = AoyuonType.title), color = scheme.onSurface)
        Text(
            text = scheduleStatus.ifEmpty {
                "让引擎按时间给当前会话发指令：这里先做一个每分钟的测试任务，到点后回复会出现在会话里。"
            },
            style = TextStyle(fontSize = AoyuonType.caption),
            color = scheme.onSurfaceMuted,
            modifier = Modifier.padding(top = AoyuonDimens.Spacing.xxs),
        )
        Button(onClick = onRefreshScheduleTasks, modifier = Modifier.padding(top = AoyuonDimens.Spacing.sm)) {
            Text("读取任务")
        }
        Button(onClick = onScheduleEvery, modifier = Modifier.padding(top = AoyuonDimens.Spacing.sm)) {
            Text("每分钟提醒一次")
        }
        scheduleTasks.take(6).forEach { task ->
            Row(
                Modifier.fillMaxWidth().padding(top = AoyuonDimens.Spacing.xxs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(task.title, style = TextStyle(fontSize = AoyuonType.caption), color = scheme.onGlass)
                    Text(
                        text = listOf(task.timing, task.status).filter { it.isNotEmpty() }.joinToString(" · "),
                        style = TextStyle(fontSize = AoyuonType.caption),
                        color = scheme.onSurfaceMuted,
                    )
                }
            }
        }
    }
    GlassContentPlate(Modifier.padding(top = AoyuonDimens.Spacing.sm)) {
        Text(text = "插件", style = TextStyle(fontSize = AoyuonType.title), color = scheme.onSurface)
        Text(
            text = pluginsStatus.ifEmpty { "本机引擎带的插件；开关直接问引擎，不由这一页代替它决定。" },
            style = TextStyle(fontSize = AoyuonType.caption),
            color = scheme.onSurfaceMuted,
            modifier = Modifier.padding(top = AoyuonDimens.Spacing.xxs),
        )
        Button(onClick = onRefreshPlugins, modifier = Modifier.padding(top = AoyuonDimens.Spacing.sm)) {
            Text("读取插件列表")
        }
        plugins.take(8).forEach { entry ->
            Row(
                Modifier.fillMaxWidth().padding(top = AoyuonDimens.Spacing.xxs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = entry.title,
                    style = TextStyle(fontSize = AoyuonType.body),
                    color = if (entry.readOnly) scheme.onSurfaceMuted else scheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Switch(
                    checked = entry.enabled,
                    enabled = !entry.readOnly,
                    onCheckedChange = { onTogglePlugin(entry.id, it) },
                )
            }
        }
    }
}

@Composable
private fun SettingsBody(
    dark: Boolean,
    onDarkChange: (Boolean) -> Unit,
    degraded: Boolean,
    onDegradedChange: (Boolean) -> Unit,
    speakReplies: Boolean,
    onSpeakRepliesChange: (Boolean) -> Unit,
    modelChoices: List<ModelChoice>,
    modelStatus: String,
    onRefreshModels: () -> Unit,
    onSelectModel: (String, String, String) -> Unit,
) {
    val scheme = LocalAoyuonSemantic.current
    val prefs = LocalContext.current.getSharedPreferences("dsh", Context.MODE_PRIVATE)
    var apiKey by remember { mutableStateOf(prefs.getString("api_key", "").orEmpty()) }
    GlassContentPlate {
        Text(text = "外观", style = TextStyle(fontSize = AoyuonType.title), color = scheme.onSurface)
        SettingSwitchRow("深色模式", dark, onDarkChange)
        SettingSwitchRow("降级玻璃（省电）", degraded, onDegradedChange)
    }
    GlassContentPlate(Modifier.padding(top = AoyuonDimens.Spacing.sm)) {
        Text(text = "回复", style = TextStyle(fontSize = AoyuonType.title), color = scheme.onSurface)
        SettingSwitchRow("朗读回复（TTS）", speakReplies, onSpeakRepliesChange)
        Text(
            text = "回复到达时用系统语音念一遍；后台到达时还会发一条通知。",
            style = TextStyle(fontSize = AoyuonType.caption),
            color = scheme.onSurfaceMuted,
            modifier = Modifier.padding(top = AoyuonDimens.Spacing.xxs),
        )
    }
    GlassContentPlate(Modifier.padding(top = AoyuonDimens.Spacing.sm)) {
        Text(text = "模型", style = TextStyle(fontSize = AoyuonType.title), color = scheme.onSurface)
        Text(
            text = "DeepSeek API Key 只存在本机，由设备内引擎在启动时读取。",
            style = TextStyle(fontSize = AoyuonType.caption),
            color = scheme.onSurfaceMuted,
            modifier = Modifier.padding(top = AoyuonDimens.Spacing.xxs),
        )
        if (modelStatus.isNotEmpty()) {
            Text(
                text = modelStatus,
                style = TextStyle(fontSize = AoyuonType.caption),
                color = scheme.onSurfaceMuted,
                modifier = Modifier.padding(top = AoyuonDimens.Spacing.xs),
            )
        }
        Button(onClick = onRefreshModels, modifier = Modifier.padding(top = AoyuonDimens.Spacing.sm)) {
            Text(text = "读取可用模型")
        }
        for (choice in modelChoices) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelectModel(choice.provider, choice.model, choice.label) }
                    .padding(vertical = AoyuonDimens.Spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = choice.label,
                    style = TextStyle(fontSize = AoyuonType.body),
                    color = scheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "切换",
                    style = TextStyle(fontSize = AoyuonType.caption),
                    color = scheme.onSurfaceMuted,
                )
            }
        }
        TextField(
            value = apiKey,
            onValueChange = {
                apiKey = it
                prefs.edit().putString("api_key", it.trim()).apply()
            },
            placeholder = { Text(text = "sk-…", fontSize = AoyuonType.caption) },
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = AoyuonDimens.Spacing.sm),
            singleLine = true,
        )
    }
    GlassContentPlate(Modifier.padding(top = AoyuonDimens.Spacing.sm)) {
        Text(text = "关于", style = TextStyle(fontSize = AoyuonType.title), color = scheme.onSurface)
        Text(
            text = "Aoyuon DSH · Android 客户端",
            style = TextStyle(fontSize = AoyuonType.body),
            color = scheme.onSurface,
            modifier = Modifier.padding(top = AoyuonDimens.Spacing.xs),
        )
        Text(
            text = "Bot、引擎与 PC 工具共用同一套 :domain 出口。",
            style = TextStyle(fontSize = AoyuonType.caption),
            color = scheme.onSurfaceMuted,
            modifier = Modifier.padding(top = AoyuonDimens.Spacing.xxs),
        )
    }
}

@Composable
private fun SettingSwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val scheme = LocalAoyuonSemantic.current
    Row(
        Modifier
            .fillMaxWidth()
            .height(AoyuonDimens.Size.rowHeight),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = label, style = TextStyle(fontSize = AoyuonType.body), color = scheme.onSurface)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/** One session row, opaque on purpose: text on glass measured 2.87:1 on the device. */
@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun ListRow(
    title: String,
    detail: String,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    val scheme = LocalAoyuonSemantic.current
    val shape = RoundedCornerShape(AoyuonDimens.Radius.md)
    Box(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (selected) scheme.accent.copy(alpha = SELECTED_TINT) else Color.Transparent)
            .combinedClickable(
                role = Role.Button,
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(AoyuonDimens.Spacing.lg),
    ) {
        Column {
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

/** A glyph on the bar. No icon dependency: the shell draws text and shapes only. */
@Composable
private fun BarGlyph(glyph: String, description: String, onClick: () -> Unit) {
    val scheme = LocalAoyuonSemantic.current
    Box(
        Modifier
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }
            .padding(AoyuonDimens.Spacing.xs),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = glyph,
            style = TextStyle(fontSize = AoyuonType.title, fontWeight = FontWeight.Medium),
            color = scheme.onSurface,
        )
    }
}

/** The bottom bar: three tabs, the selected one tinted. */
@Composable
private fun BottomTabBar(tab: AppTab, onSelect: (AppTab) -> Unit, modifier: Modifier = Modifier) {
    val scheme = LocalAoyuonSemantic.current
    val bar = RoundedCornerShape(percent = 50)
    Row(
        modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = AoyuonDimens.Spacing.lg, vertical = AoyuonDimens.Spacing.sm)
            .clip(bar)
            .background(scheme.surface)
            .border(AoyuonDimens.Spacing.xxs / 4, scheme.glassStroke, bar)
            .padding(AoyuonDimens.Spacing.xxs),
        horizontalArrangement = Arrangement.spacedBy(AoyuonDimens.Spacing.xxs),
    ) {
        AppTab.values().forEach { item ->
            val selected = item == tab
            Box(
                Modifier
                    .weight(1f)
                    .clip(bar)
                    .background(
                        if (selected) scheme.accent.copy(alpha = SELECTED_TINT) else Color.Transparent,
                    )
                    .clickable(role = Role.Tab) {
                        onSelect(item)
                        Log.i(TAG, "SHELL_TAB tab=${item.name}")
                    }
                    .height(AoyuonDimens.Size.rowHeight),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = item.label,
                    style = TextStyle(
                        fontSize = AoyuonType.label,
                        fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                    ),
                    color = if (selected) scheme.accent else scheme.onSurfaceMuted,
                )
            }
        }
    }
}

private fun formatBytes(size: Long?): String = when {
    size == null || size < 0 -> ""
    size < 1024 -> "$size B"
    size < 1024 * 1024 -> "${size / 1024} KB"
    else -> "${size / (1024 * 1024)} MB"
}
