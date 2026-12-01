package io.aoyuon.dsh.domain

import io.aoyuon.dsh.remote.RelayOffline
import io.aoyuon.dsh.remote.RelayTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The `:domain` side of R1: what the screen is handed, and the one boolean R1-5 greys tools with.
 *
 * These run without a socket, but they are not about the wire — they are about the three outcomes
 * staying three outcomes after the mapping, because that mapping is the last chance to keep "refused"
 * and "unreachable" from collapsing into one grey label.
 */
class RemoteWorkspaceTest {

    private class Scripted(private val replies: MutableList<String>) : RelayTransport {
        val sent = mutableListOf<String>()
        override fun exchange(frame: String): String {
            sent += frame
            return replies.removeAt(0)
        }
        override fun close() = Unit
    }

    private class Down : RelayTransport {
        override fun exchange(frame: String): String = throw RelayOffline("the PC is not answering")
        override fun close() = Unit
    }

    @Test
    fun aGoodCallReachesTheScreenAsData() {
        val transport = Scripted(
            mutableListOf(
                """{"jsonrpc":"2.0","id":1,"result":{"content":[{"type":"text","text":"{\"stdout\":\"On branch main\",\"code\":0}"}],"isError":false}}""",
            ),
        )
        val workspace = RemoteWorkspace("token-0123456789") { transport }

        val answer = workspace.gitStatus()

        assertTrue(answer.ok)
        assertEquals("On branch main", answer.fields["stdout"])
        assertTrue(workspace.available)
        assertFalse(answer.offline)
    }

    @Test
    fun aRefusalIsNotAnOutage() {
        val transport = Scripted(
            mutableListOf(
                """{"jsonrpc":"2.0","id":1,"result":{"content":[{"type":"text","text":"{\"code\":\"UNAUTHORIZED\",\"message\":\"unknown token\"}"}],"isError":true}}""",
            ),
        )
        val workspace = RemoteWorkspace("revoked-0123456789") { transport }

        val answer = workspace.read("notes.txt")

        assertTrue(answer.revoked)
        assertFalse(answer.offline)
        // The PC answered, so the tool group is not greyed: the call was refused, not lost.
        assertTrue(workspace.available)
    }

    @Test
    fun anAbsentPcGreysTheToolsAndTheNextCallDialsAgain() {
        var dials = 0
        val workspace = RemoteWorkspace("token-0123456789") {
            dials += 1
            Down()
        }

        val first = workspace.read("notes.txt")
        assertTrue(first.offline)
        assertFalse("nothing may look usable before the PC has answered", workspace.available)
        assertEquals(1, dials)

        val second = workspace.read("notes.txt")
        assertTrue(second.offline)
        // The dead connection was dropped rather than reused, so a PC that comes back is noticed
        // without restarting the app.
        assertEquals(2, dials)
    }

    @Test
    fun nothingIsUsableBeforeTheFirstCall() {
        val workspace = RemoteWorkspace("token-0123456789") { Scripted(mutableListOf()) }
        assertFalse(workspace.available)
        assertEquals(null, workspace.last)
    }
}
