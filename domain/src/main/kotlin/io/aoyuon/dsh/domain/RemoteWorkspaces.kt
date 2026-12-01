package io.aoyuon.dsh.domain

import io.aoyuon.dsh.remote.SocketRelayTransport

/**
 * How the app builds a [RemoteWorkspace].
 *
 * It exists so `:ui` never names a transport. The route to the PC is a `:domain` decision — today a
 * socket to the relay's listen port, tomorrow something else — and the screen's job is only to show
 * whether that route currently answers.
 */
object RemoteWorkspaces {

    fun socket(host: String, port: Int, token: String): RemoteWorkspace =
        RemoteWorkspace(token) { SocketRelayTransport.connect(host, port) }
}
