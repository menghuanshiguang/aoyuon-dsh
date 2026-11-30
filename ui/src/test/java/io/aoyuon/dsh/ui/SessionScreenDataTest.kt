package io.aoyuon.dsh.ui

import io.aoyuon.dsh.domain.SessionSummary
import org.junit.Assert.assertEquals
import org.junit.Test

/** Keeps the row shape the screen consumes honest without an emulator. */
class SessionScreenDataTest {
    @Test
    fun rowsCarryWhatTheScreenRenders() {
        val row = SessionSummary("s1", "title", "detail")
        assertEquals("s1", row.id)
        assertEquals("title", row.title)
        assertEquals("detail", row.detail)
    }
}
