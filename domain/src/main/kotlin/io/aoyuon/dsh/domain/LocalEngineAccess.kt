package io.aoyuon.dsh.domain

/**
 * The one handoff from the local host to the UI layer.
 *
 * The engine serves a single mux socket and the composition root already opened it, so :ui borrows
 * that connection instead of dialing a second one. :ui only ever names this :domain type; the wire,
 * the cookie and the port never cross into the UI module.
 */
object LocalEngineAccess {
    @Volatile
    private var opened: LocalEngineConnection? = null

    /** @JvmStatic keeps the Java composition root on `LocalEngineAccess.publish(...)`, as M1 does. */
    @JvmStatic
    fun publish(connection: LocalEngineConnection) {
        opened = connection
    }

    @JvmStatic
    fun current(): LocalEngineConnection? = opened
}
