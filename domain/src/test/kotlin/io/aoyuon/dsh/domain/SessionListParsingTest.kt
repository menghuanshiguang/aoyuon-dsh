package io.aoyuon.dsh.domain

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

/** `session/list` has no published result schema, so the reader has to survive any shape. */
class SessionListParsingTest {

    private fun ids(payload: String) = EngineSessionCatalog.sessionIdsIn(Json.parseToJsonElement(payload))

    @Test
    fun readsIdsFromAWrapperAndFromLongerKeys() {
        val payload = """
            {"sessions":[{"sessionId":"8f2a-b1c2","title":"one"},{"id":"c3d4-e5f6","title":"two"}]}
        """.trimIndent()
        assertEquals(listOf("8f2a-b1c2", "c3d4-e5f6"), ids(payload))
    }

    @Test
    fun readsIdsFromANestedList() {
        val payload = """{"page":{"items":[{"session_id":"aoyuon-m1-session"}]},"cursor":null}"""
        assertEquals(listOf("aoyuon-m1-session"), ids(payload))
    }

    @Test
    fun ignoresValuesThatAreNotIds() {
        val payload = """{"id":"x","sessions":[{"sessionId":""},{"sessionId":"has space"}],"total":3}"""
        assertEquals(emptyList<String>(), ids(payload))
    }

    @Test
    fun countsOneIdOnceWhenTheEngineRepeatsIt() {
        val payload = """[{"id":"dup-12345"},{"id":"dup-12345"}]"""
        assertEquals(listOf("dup-12345"), ids(payload))
    }
}
