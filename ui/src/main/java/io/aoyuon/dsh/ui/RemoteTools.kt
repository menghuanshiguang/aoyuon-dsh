package io.aoyuon.dsh.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import io.aoyuon.dsh.designsystem.AoyuonDimens
import io.aoyuon.dsh.designsystem.AoyuonType
import io.aoyuon.dsh.designsystem.LocalAoyuonSemantic

/**
 * `M4-R1 R1-5`: the PC tool group, with one rule — while the PC does not answer, everything except
 * "探测" is greyed. The rest of the app does not read that flag: the session list stays usable when
 * the PC is asleep, and "探测" stays live so there is a way back once it wakes up.
 *
 * The buttons are plain pills rather than [io.aoyuon.dsh.designsystem.GlassButton]s because this
 * block is painted inside the recorded layer on the Bot page, and a glass node in there samples its
 * own display list. A pill on an opaque fill is also what `docs/05 §二` asks for: content on glass
 * measured 2.87:1 on the device.
 */
@Composable
internal fun RemoteToolsBlock(
    available: Boolean,
    status: String,
    onProbe: () -> Unit,
    onWrite: () -> Unit,
    onRead: () -> Unit,
    onGitStatus: () -> Unit,
    onPython: () -> Unit = {},
    onGpuInfo: () -> Unit = {},
    onGpuImage: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val scheme = LocalAoyuonSemantic.current
    Column(modifier.fillMaxWidth()) {
        Text(
            text = status.ifEmpty { "PC 工具：未配置" },
            style = TextStyle(fontSize = AoyuonType.caption),
            color = scheme.onSurfaceMuted,
        )
        Column(Modifier.padding(top = AoyuonDimens.Spacing.xs)) {
            Row(horizontalArrangement = Arrangement.spacedBy(AoyuonDimens.Spacing.xs)) {
                RemoteToolButton("探测 PC", enabled = true, onClick = onProbe)
                RemoteToolButton("写", available, onWrite)
                RemoteToolButton("读", available, onRead)
                RemoteToolButton("git status", available, onGitStatus)
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(AoyuonDimens.Spacing.xs),
                modifier = Modifier.padding(top = AoyuonDimens.Spacing.xs),
            ) {
                RemoteToolButton("Python", available, onPython)
                RemoteToolButton("显卡", available, onGpuInfo)
                RemoteToolButton("出图", available, onGpuImage)
            }
        }
    }
}

private const val REMOTE_DISABLED_ALPHA = 0.38f

/** One PC tool. Disabled is alpha plus a click that does nothing. */
@Composable
private fun RemoteToolButton(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = LocalAoyuonSemantic.current
    val pill = RoundedCornerShape(percent = 50)
    Row(
        modifier
            .alpha(if (enabled) 1f else REMOTE_DISABLED_ALPHA)
            .clip(pill)
            .background(scheme.surface)
            .border(AoyuonDimens.Spacing.xxs / 4, scheme.glassStroke, pill)
            .clickable(role = Role.Button) { if (enabled) onClick() }
            .height(AoyuonDimens.Size.button)
            .padding(horizontal = AoyuonDimens.Spacing.lg),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = TextStyle(fontSize = AoyuonType.label, fontWeight = FontWeight.Medium),
            color = scheme.onSurface,
        )
    }
}
