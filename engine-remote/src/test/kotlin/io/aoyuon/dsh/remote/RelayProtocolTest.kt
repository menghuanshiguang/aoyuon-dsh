package io.aoyuon.dsh.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The frames are the whole contract with the PC, so they are pinned here rather than discovered by
 * running the app: `docs/17 §三` names the fields, and `docs/17 §四` R1-4 names the refusal.
 */
class RelayProtocolTest {

    private val token = "test-token-0123456789abcdef"

    @Test
    fun `a write call names fs write and carries the token in _meta`() {
        val frame = RelayProtocol.writeRequest(7, "notes/r1.txt", "hello\n", token)

        assertTrue(frame, frame.contains("\"jsonrpc\":\"2.0\""))
        assertTrue(frame, frame.contains("\"id\":7"))
        assertTrue(frame, frame.contains("\"method\":\"tools/call\""))
        assertTrue(frame, frame.contains("\"name\":\"fs.write\""))
        assertTrue(frame, frame.contains("\"path\":\"notes/r1.txt\""))
        assertTrue(frame, frame.contains("\"token\":\"$token\""))
        // docs/04 §六: never in the URL, never as a query parameter.
        assertFalse(frame, frame.contains("?token="))
    }

    @Test
    fun `a successful write answer yields the path and the byte count`() {
        val line =
            """{"jsonrpc":"2.0","id":7,"result":{"content":[{"type":"text","text":"{\"path\":\"/w/notes/r1.txt\",\"bytesWritten\":6,\"sha256\":\"abc\"}"}],"isError":false}}"""

        val result = RelayProtocol.parseResponse(line)

        assertTrue(result.ok)
        assertNull(result.errorCode)
        assertEquals("/w/notes/r1.txt", result.string("path"))
        assertEquals(6, result.int("bytesWritten"))
        assertEquals("abc", result.string("sha256"))
    }

    @Test
    fun `a revoked token is a tool refusal, not a transport failure`() {
        val line =
            """{"jsonrpc":"2.0","id":9,"result":{"content":[{"type":"text","text":"{\"code\":\"UNAUTHORIZED\",\"message\":\"token is not registered or has been revoked\"}"}],"isError":true}}"""

        val result = RelayProtocol.parseResponse(line)

        assertFalse(result.ok)
        assertEquals(RelayCodes.UNAUTHORIZED, result.errorCode)
        assertTrue("revoked must be branchable", result.revoked)
        assertEquals("token is not registered or has been revoked", result.errorMessage)
    }

    @Test
    fun `a missing file keeps its errno so the phone can tell it from a broken relay`() {
        val line =
            """{"jsonrpc":"2.0","id":10,"result":{"content":[{"type":"text","text":"{\"code\":\"ENOENT\",\"message\":\"no such file\"}"}],"isError":true}}"""

        val result = RelayProtocol.parseResponse(line)

        assertEquals(RelayCodes.NO_SUCH_FILE, result.errorCode)
        assertFalse(result.revoked)
    }

    @Test
    fun `a json-rpc error is reported as a transport failure`() {
        val line = """{"jsonrpc":"2.0","id":11,"error":{"code":-32601,"message":"unknown method: nope"}}"""

        val result = RelayProtocol.parseResponse(line)

        assertEquals(RelayCodes.JSON_RPC_ERROR, result.errorCode)
        assertEquals("unknown method: nope", result.errorMessage)
        assertNull(result.payload)
    }

    @Test
    fun `the relay tool list carries R1 plus the environment tools from docs 17 and 07`() {
        assertEquals(
            listOf("fs.write", "fs.read", "shell.exec", "python.exec", "gpu.info", "gpu.image"),
            RelayTools.all,
        )
    }
}
