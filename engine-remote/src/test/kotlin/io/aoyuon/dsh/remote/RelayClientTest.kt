package io.aoyuon.dsh.remote

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The client against a fake transport.
 *
 * What these lock down is not the socket — that needs the real phone and the real PC — but the two
 * distinctions the screen has to be able to draw: a refusal (`isError` with a code) is a *result*, and
 * an unreachable PC is not. Collapsing them would make "your token was revoked" look identical to
 * "the PC is asleep", and `docs/17 §四` R1-4/R1-5 judge exactly those as different outcomes.
 */
class RelayClientTest {

    private class FakeTransport(private val replies: ArrayDeque<String>) : RelayTransport {
        val sent = mutableListOf<String>()
        override fun exchange(frame: String): String {
            sent += frame
            return replies.removeFirst()
        }
        override fun close() = Unit
    }

    private class OfflineTransport : RelayTransport {
        var calls = 0
        override fun exchange(frame: String): String {
            calls += 1
            throw RelayOffline("cannot reach the relay")
        }
        override fun close() = Unit
    }

    /** An MCP result frame: the tool payload lives as a JSON string inside `content[0].text`. */
    private fun resultFrame(id: Long, body: String, isError: Boolean = false): String = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        putJsonObject("result") {
            put("isError", isError)
            putJsonArray("content") {
                addJsonObject {
                    put("type", "text")
                    put("text", body)
                }
            }
        }
    }.toString()

    private fun requestOf(frame: String) = Json.parseToJsonElement(frame).jsonObject

    @Test
    fun writeCarriesTheTokenAndParsesTheReceipt() {
        val fake = FakeTransport(
            ArrayDeque(listOf(resultFrame(1, """{"path":"a.txt","bytesWritten":3,"sha256":"abc123"}"""))),
        )
        val client = RelayClient(fake, "token-0123456789")

        val answer = client.write("a.txt", "hi\n")

        assertTrue(answer.ok)
        assertEquals(3, answer.int("bytesWritten"))
        assertEquals("abc123", answer.string("sha256"))

        val request = requestOf(fake.sent.single())
        assertEquals("tools/call", request["method"]?.jsonPrimitive?.content)
        val params = request["params"]!!.jsonObject
        assertEquals(RelayTools.FS_WRITE, params["name"]?.jsonPrimitive?.content)
        assertEquals("a.txt", params["arguments"]!!.jsonObject["path"]?.jsonPrimitive?.content)
        // docs/04 §六: the token travels in _meta, not in a URL and not in an argument.
        assertEquals("token-0123456789", params["_meta"]!!.jsonObject["token"]?.jsonPrimitive?.content)
    }

    @Test
    fun readReturnsTheFileBody() {
        val fake = FakeTransport(
            ArrayDeque(listOf(resultFrame(1, """{"path":"a.txt","content":"hi\n","bytes":3}"""))),
        )
        val answer = RelayClient(fake, "tok-000000000000").read("a.txt")

        assertTrue(answer.ok)
        assertEquals("hi\n", answer.string("content"))
        assertEquals(RelayTools.FS_READ, requestOf(fake.sent.single())["params"]!!.jsonObject["name"]?.jsonPrimitive?.content)
    }

    @Test
    fun gitStatusIsJustShellExec() {
        val fake = FakeTransport(
            ArrayDeque(listOf(resultFrame(1, """{"stdout":"On branch main\nnothing to commit","code":0}"""))),
        )
        val answer = RelayClient(fake, "tok-000000000000").gitStatus()

        assertTrue(answer.ok)
        assertNotNull(answer.string("stdout"))
        val params = requestOf(fake.sent.single())["params"]!!.jsonObject
        assertEquals(RelayTools.SHELL_EXEC, params["name"]?.jsonPrimitive?.content)
        assertEquals("git status", params["arguments"]!!.jsonObject["cmd"]?.jsonPrimitive?.content)
    }

    @Test
    fun aRefusedCallIsAResultWithACodeNotAnException() {
        val fake = FakeTransport(
            ArrayDeque(listOf(resultFrame(1, """{"code":"UNAUTHORIZED","message":"unknown token"}""", isError = true))),
        )
        val answer = RelayClient(fake, "revoked-token-000").read("a.txt")

        assertFalse(answer.ok)
        assertTrue(answer.revoked)
        assertEquals(RelayCodes.UNAUTHORIZED, answer.errorCode)
        assertEquals("unknown token", answer.errorMessage)
    }

    @Test
    fun anUnreachablePcIsNotARefusal() {
        val offline = OfflineTransport()
        val answer = RelayClient(offline, "tok-000000000000").read("a.txt")

        assertFalse(answer.ok)
        assertFalse("offline must not read as revoked", answer.revoked)
        assertEquals(RelayCodes.RELAY_OFFLINE, answer.errorCode)
    }

    @Test
    fun theRevokeFrameUsesTheOperatorMethodAndParsesItsPlainResult() {
        // The server answers this method with plain fields, not a tool envelope - the parser falls back
        // to the result object, which is why one parser serves both shapes.
        val fake = FakeTransport(
            ArrayDeque(listOf("""{"jsonrpc":"2.0","id":1,"result":{"revoked":true,"remaining":1}}""")),
        )
        val answer = RelayClient(fake, "operator-token-0000").revokeToken("device-token-0000", "operator-token-0000")

        assertTrue(answer.ok)
        assertEquals("true", answer.string("revoked"))
        assertEquals("1", answer.string("remaining"))

        val request = requestOf(fake.sent.single())
        assertEquals(REVOKE_METHOD, request["method"]?.jsonPrimitive?.content)
        val params = request["params"]!!.jsonObject
        assertEquals("device-token-0000", params["token"]?.jsonPrimitive?.content)
        assertEquals("operator-token-0000", params["_meta"]!!.jsonObject["token"]?.jsonPrimitive?.content)
        // It must never be reachable as a tool: not in tools/call, not in the tool list.
        assertFalse(RelayTools.all.contains(REVOKE_METHOD))
    }

    @Test
    fun gpuImageSendsNumbersAsNumbers() {
        // ComfyUI validates the graph against the node input types: "512" where it wants 512 is a
        // rejected graph, not a lenient coercion.
        val fake = FakeTransport(
            ArrayDeque(listOf(resultFrame(1, """{"bytes":4,"sha256":"ab12","base64":"AAAA"}"""))),
        )
        val answer = RelayClient(fake, "tok-000000000000")
            .gpuImage("a glass pane", width = 512, height = 640, steps = 8, seed = 7)

        assertTrue(answer.ok)
        assertEquals("AAAA", answer.string("base64"))

        val params = requestOf(fake.sent.single())["params"]!!.jsonObject
        assertEquals(RelayTools.GPU_IMAGE, params["name"]?.jsonPrimitive?.content)
        val arguments = params["arguments"]!!.jsonObject
        val width = arguments["width"]!!.jsonPrimitive
        assertFalse("width must be a JSON number, not a string", width.isString)
        assertEquals("512", width.content)
        assertEquals("640", arguments["height"]?.jsonPrimitive?.content)
        assertEquals("a glass pane", arguments["prompt"]?.jsonPrimitive?.content)
    }

    @Test
    fun gpuInfoSendsAnEmptyArgumentObject() {
        val fake = FakeTransport(
            ArrayDeque(listOf(resultFrame(1, """{"endpoint":"http://127.0.0.1:8188","devices":[]}"""))),
        )
        val answer = RelayClient(fake, "tok-000000000000").gpuInfo()

        assertTrue(answer.ok)
        val params = requestOf(fake.sent.single())["params"]!!.jsonObject
        assertEquals(RelayTools.GPU_INFO, params["name"]?.jsonPrimitive?.content)
        assertTrue(params["arguments"]!!.jsonObject.isEmpty())
    }

    @Test
    fun aRefusalDoesNotStopTheNextCallFromBeingAttempted() {
        // R1-4/R1-5: the client keeps no "already authenticated" state, so after a refusal the next
        // call still goes out with its token and gets its own answer instead of a cached one.
        val fake = FakeTransport(
            ArrayDeque(
                listOf(
                    resultFrame(1, """{"code":"UNAUTHORIZED","message":"unknown token"}""", isError = true),
                    resultFrame(2, """{"path":"a.txt","content":"hi\n"}"""),
                ),
            ),
        )
        val client = RelayClient(fake, "tok-000000000000")

        assertTrue(client.read("a.txt").revoked)
        assertTrue(client.read("a.txt").ok)

        assertEquals(2, fake.sent.size)
        val second = requestOf(fake.sent[1])["params"]!!.jsonObject
        assertEquals("tok-000000000000", second["_meta"]!!.jsonObject["token"]?.jsonPrimitive?.content)
    }
}
