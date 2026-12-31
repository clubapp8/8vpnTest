package app.vpn8

import kotlinx.coroutines.flow.MutableStateFlow

/**
 * The two separate Lantern set-ups: the Lantern route and the handshake helper of Aether 2. Each one has
 * its own account, device ID, server, settings and data allowance. [store] is the name of both the
 * preferences file and the data folder of lancore.
 */
enum class LanternProfile(val store: String) {
    MAIN("lantern"),
    HANDSHAKE("lantern_hs");

    /** The newest server list and the server in use, for the location screen. */
    val known = MutableStateFlow<List<LanternLocation>?>(null)
    val inUse = MutableStateFlow<LanternServer?>(null)
    /** The last allowance Lantern reported, also kept while disconnected; see [LanternCore.loadQuota]. */
    val allowance = MutableStateFlow<LanternQuota?>(null)
    /** What the last or the running account command says. */
    val account = MutableStateFlow(LanternAccountState())

    /** The "connect" run that is alive now, if any. */
    @Volatile var running: LanternCore? = null
    /** Counts the lists received, so that a refresh can tell when an answer has arrived. */
    @Volatile var listCount = 0
}
