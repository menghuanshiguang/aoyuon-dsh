package io.aoyuon.dsh.domain

import io.aoyuon.dsh.remote.RelayClient
import io.aoyuon.dsh.remote.RelayCodes
import io.aoyuon.dsh.remote.RelayResult
import io.aoyuon.dsh.remote.RelayTransport

/**
 * What one call to the PC produced, expressed without the wire types.
 *
 * The screen needs to tell three outcomes apart and this is the smallest shape that does it:
 * success, a refusal with a code (`UNAUTHORIZED` after a revoke, `PATH_OUTSIDE_WORKSPACE`, …), and an
 * absent PC. `docs/17 §四` R1-4 and R1-5 judge exactly the last two as different things.
 */
data class RemoteCall(
    val ok: Boolean,
    val code: String? = null,
    val message: String? = null,
    val fields: Map<String, String> = emptyMap(),
) {
    /** The PC answered, and said no. */
    val revoked: Boolean get() = code == RelayCodes.UNAUTHORIZED

    /** The PC did not answer at all. Never a refusal. */
    val offline: Boolean get() = code == RelayCodes.RELAY_OFFLINE

    companion object {
        fun of(result: RelayResult) = RemoteCall(
            ok = result.ok,
            code = result.errorCode,
            message = result.errorMessage,
            fields = result.fields(),
        )
    }
}

/**
 * The PC workspace, behind `:domain`.
 *
 * `ui` never sees `:engine-remote`: it asks this class for a file, a file back, or `git status`, and
 * gets a [RemoteCall]. That keeps the rule from the project brief — the UI layer talks to `:domain`
 * and to nothing below it — true for the remote half as well as it already is for the engine half.
 *
 * R1-5 lives in [available]: the group of tools is greyed while the PC is not answering, and the rest
 * of the app does not depend on that boolean for anything. It starts `false`, because "never reached"
 * and "reached and then gone" should look the same to a user: nothing on the screen may promise a PC
 * that has not answered yet.
 *
 * A dropped connection is closed and forgotten, so the next call dials again: a PC that comes back is
 * picked up without restarting the app.
 */
class RemoteWorkspace(
    private val token: String,
    private val openTransport: () -> RelayTransport,
) : AutoCloseable {

    private var client: RelayClient? = null

    /** The last outcome, for the screen to render. `null` until something has been tried. */
    var last: RemoteCall? = null
        private set

    /** R1-5: whether the PC tool group may be shown as usable. */
    val available: Boolean get() = last?.let { !it.offline } ?: false

    fun write(path: String, content: String): RemoteCall = call { it.write(path, content) }

    fun read(path: String): RemoteCall = call { it.read(path) }

    fun gitStatus(): RemoteCall = call { it.gitStatus() }

    /** R2: the PC's interpreter. */
    fun python(code: String): RemoteCall = call { it.python(code) }

    /** R3: the PC's card. */
    fun gpuInfo(): RemoteCall = call { it.gpuInfo() }

    /** R3: the PC draws, the phone keeps. */
    fun gpuImage(text: String = "Aoyuon"): RemoteCall = call { it.gpuImage(text) }

    private fun call(operation: (RelayClient) -> RelayResult): RemoteCall {
        val active = client ?: RelayClient(openTransport(), token).also { client = it }
        val outcome = RemoteCall.of(operation(active))
        last = outcome
        if (outcome.offline) {
            runCatching { active.close() }
            client = null
        }
        return outcome
    }

    override fun close() {
        runCatching { client?.close() }
        client = null
    }
}
