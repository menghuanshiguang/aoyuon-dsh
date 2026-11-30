package io.aoyuon.dsh.domain

import io.aoyuon.dsh.protocol.RemoteMethods
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class LocalEngineClientTest {
    @Test
    fun matchingContractUpgradesTheSocket() = server { host, endpoint ->
        host.enqueue(health(RemoteMethods.DESCRIPTOR_HASH))
        host.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, null)
            }
        }))
        LocalEngineClient().connect(endpoint).use { session ->
            assertEquals(200, session.health.status)
            assertEquals(RemoteMethods.DESCRIPTOR_HASH, session.health.engineHash)
            assertEquals(101, session.webSocketStatus)
            assertEquals("/aoyuon/health", host.takeRequest(1, TimeUnit.SECONDS)?.path)
            val upgrade = host.takeRequest(1, TimeUnit.SECONDS)
            assertEquals("/api/remote.mux", upgrade?.path)
            assertEquals("local_test=fixture", upgrade?.getHeader("Cookie"))
        }
    }

    @Test
    fun mismatchedContractSendsNoUpgrade() = server { host, endpoint ->
        val wrongHash = "0".repeat(64)
        host.enqueue(health(wrongHash))
        val error = assertThrows(LocalContractMismatch::class.java) { LocalEngineClient().connect(endpoint) }
        assertEquals(RemoteMethods.DESCRIPTOR_HASH, error.health.clientHash)
        assertEquals(wrongHash, error.health.engineHash)
        assertEquals("/aoyuon/health", host.takeRequest(1, TimeUnit.SECONDS)?.path)
        assertNull(host.takeRequest(200, TimeUnit.MILLISECONDS))
        assertEquals(1, host.requestCount)
    }

    private fun server(test: (MockWebServer, LocalEngineEndpoint) -> Unit) {
        MockWebServer().use { host ->
            host.start(InetAddress.getByName("127.0.0.1"), 0)
            test(host, LocalEngineEndpoint.fromHost(host.port, "local_test=fixture"))
        }
    }

    private fun health(hash: String) = MockResponse()
        .setHeader("Content-Type", "application/json")
        .setBody("""{"descriptorHash":"$hash"}""")
}
