package io.aoyuon.dsh.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SessionActionsTest {

    @Test
    fun `titles are trimmed before they reach the engine`() {
        assertEquals("周末计划", cleanTitle("  周末计划  "))
        assertEquals("", cleanTitle("   "))
    }

    @Test
    fun `queries are trimmed`() {
        assertEquals("relay", cleanQuery(" relay "))
        assertEquals("", cleanQuery("\t\n"))
    }

    @Test
    fun `a blank title is refused before the request is built`() {
        assertThrows(IllegalArgumentException::class.java) { requireTitle("   ") }
        assertEquals("released", requireTitle(" released "))
    }

    @Test
    fun `a blank query asks the engine nothing`() {
        var asked = 0
        val hits = searchHitsFor("   ") { asked++; emptyList() }
        assertEquals(emptyList<SessionHit>(), hits)
        assertEquals(0, asked)
    }

    @Test
    fun `a real query is passed through once`() {
        val hits = searchHitsFor("relay") { q -> listOf(SessionHit("session-1", "…$q…")) }
        assertEquals(listOf(SessionHit("session-1", "…relay…")), hits)
    }
}
