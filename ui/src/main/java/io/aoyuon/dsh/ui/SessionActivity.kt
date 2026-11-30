package io.aoyuon.dsh.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import io.aoyuon.dsh.designsystem.AoyuonTheme
import io.aoyuon.dsh.domain.SessionCatalog
import io.aoyuon.dsh.domain.SessionSummary

/** Rows are demo data until the engine-backed catalog lands; the dependency direction is final. */
private object DemoCatalog : SessionCatalog {
    override fun recent() = listOf(
        SessionSummary("demo-1", "M1 真实对话", "session/create → prompt → follow"),
        SessionSummary("demo-2", "M2 骨架", "本页只经 :domain 取数"),
    )
}

class SessionActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val catalog: SessionCatalog = DemoCatalog
        setContent {
            AoyuonTheme {
                SessionScreen(catalog.recent())
            }
        }
    }
}
