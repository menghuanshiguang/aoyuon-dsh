package io.aoyuon.dsh.domain

/**
 * One row the session page renders. :ui depends on this shape and on nothing below it, so the
 * wire layer stays behind :domain.
 */
data class SessionSummary(val id: String, val title: String, val detail: String)

/** Where the session page gets its rows: the local engine today, another deployment later. */
interface SessionCatalog {
    /** Load the rows plus the values the page reports about where they came from. */
    fun load(): SessionCatalogReport

    fun recent(): List<SessionSummary> = load().rows
}
