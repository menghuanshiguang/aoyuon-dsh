package io.aoyuon.dsh.ui

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import io.aoyuon.dsh.designsystem.AoyuonTheme
import io.aoyuon.dsh.domain.EngineSessionCatalog
import io.aoyuon.dsh.domain.LocalEngineAccess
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
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        load()
        setContent { AoyuonTheme { SessionScreen(sessions = rows.value, status = status.value) } }
    }

    private fun load() {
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
