package io.aoyuon.dsh.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.aoyuon.dsh.domain.SessionSummary

/** The one page of the M2 skeleton: it renders whatever :domain hands it and nothing else. */
@Composable
fun SessionScreen(sessions: List<SessionSummary>, status: String = "", modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize()) {
        if (status.isNotEmpty()) {
            Text(
                text = status,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
            )
            HorizontalDivider()
        }
        if (sessions.isEmpty()) {
            Text(
                text = "还没有会话",
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.fillMaxWidth().padding(24.dp),
            )
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                items(sessions, key = { it.id }) { session ->
                    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp)) {
                        Text(session.title, style = MaterialTheme.typography.titleMedium)
                        Text(session.detail, style = MaterialTheme.typography.bodySmall)
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}
