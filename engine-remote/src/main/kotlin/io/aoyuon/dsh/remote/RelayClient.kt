package io.aoyuon.dsh.remote

import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

/**
 * The three R1 tools, as calls the phone can make.
 *
 * This class holds no policy of its own: the token is passed in, the allow-list lives on the PC, and
 * a refusal comes back as a [RelayResult] with a code rather than an exception. That split is what
 * lets the screen show "this PC refused the tool" and "this PC is not answering" as two different
 * things — `docs/17 §三` refuses inside `result.isError`, so collapsing them into one exception would
 * make a revoked token look like a dead PC.
 *
 * Callers run this off the main thread; the transport blocks.
 */
class RelayClient(
    private val transport: RelayTransport,
    private val token: String,
    private val ids: AtomicLong = AtomicLong(1),
) {

    /** R1-1: create or overwrite a file inside the PC workspace. */
    fun write(path: String, content: String): RelayResult = exchange { id ->
        RelayProtocol.writeRequest(id, path, content, token)
    }

    /** R1-2: read the file back. The PC returns the bytes it has, not a re-encoding of them. */
    fun read(path: String): RelayResult = exchange { id ->
        RelayProtocol.readRequest(id, path, token)
    }

    /** R1-3: run a command in the workspace. The R1 evidence is `git status`. */
    fun shell(command: String): RelayResult = exchange { id ->
        RelayProtocol.shellRequest(id, command, token)
    }

    fun gitStatus(): RelayResult = shell("git status")

    /** M4-R3: what the PC's GPU is, from the renderer's own report. */
    fun gpuInfo(): RelayResult = exchange { id -> RelayProtocol.gpuInfoRequest(id, token) }

    /**
     * M4-R3: render one image on the PC and bring the bytes back as base64 with their sha256.
     *
     * The PC is the one that waits (submit → poll → fetch); this call blocks for as long as that
     * takes, so a caller runs it off the main thread like every other call here.
     */
    fun gpuImage(
        prompt: String,
        width: Int = 512,
        height: Int = 512,
        steps: Int = 20,
        seed: Long = 0,
    ): RelayResult = exchange { id ->
        RelayProtocol.gpuImageRequest(id, prompt, width, height, steps, seed, token)
    }

    /**
     * The operator action, not a tool: `aoyuon.revokeToken { token }` with the operator's token.
     *
     * It is here because the wire shape has to live in one place, not because a phone should offer it.
     * A device token calling this is refused with `TOOL_NOT_ALLOWED` by the PC, and `tools/list` never
     * mentions it — the trust boundary is on the PC, per `docs/04 §六`.
     */
    fun revokeToken(revokeThis: String, operatorToken: String): RelayResult = exchange { id ->
        RelayProtocol.revokeRequest(id, revokeThis, operatorToken)
    }

    fun close() {
        runCatching { transport.close() }
    }

    private fun exchange(frame: (Long) -> String): RelayResult {
        val line = frame(ids.getAndIncrement())
        return try {
            RelayProtocol.parseResponse(transport.exchange(line))
        } catch (offline: RelayOffline) {
            RelayResult(errorCode = RelayCodes.RELAY_OFFLINE, errorMessage = offline.message)
        } catch (io: IOException) {
            // The transport is supposed to wrap this already; catching it here too means a new
            // transport cannot accidentally surface a broken socket as a crash.
            RelayResult(errorCode = RelayCodes.RELAY_OFFLINE, errorMessage = io.message)
        }
    }
}
