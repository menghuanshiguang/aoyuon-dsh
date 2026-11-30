package io.aoyuon.dsh.domain

/**
 * One row the session page renders. :ui depends on this shape and on nothing below it, so the
 * wire layer stays behind :domain.
 */
data class SessionSummary(val id: String, val title: String, val detail: String)

/** Where the session page gets its rows; the engine-backed implementation lands in stage 2. */
interface SessionCatalog {
    fun recent(): List<SessionSummary>
}
