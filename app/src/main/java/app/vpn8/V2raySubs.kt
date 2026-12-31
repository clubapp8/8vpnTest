package app.vpn8

import android.content.Context
import java.net.InetSocketAddress

/** Subscription updates: through the tunnel while connected, and by themselves once a day. */
object V2Subs {
    private const val MAX_AGE_MS = 24 * 60 * 60 * 1000L

    /** The running connection's local SOCKS5 port, or null when not connected. */
    private fun tunnel(): InetSocketAddress? =
        if (Engine.status.value.phase != Phase.CONNECTED) null
        else InetSocketAddress(LocalHost.host, ArgBuilder.exitPort(SettingsStore.current))

    /** Blocking; call off the main thread. */
    fun fetch(url: String): List<String> = V2Store.fetch(url, tunnel())

    /**
     * Called after a connection came up: updates what is older than a day. A failed one keeps its
     * old proxies and is tried again after the next connection. Blocking.
     */
    fun refreshStale(ctx: Context) {
        val now = System.currentTimeMillis()
        // A time in the future means the phone's clock was changed: that one is stale too.
        for (sub in V2Store.load(ctx).subs.filter { now - it.updated !in 0 until MAX_AGE_MS }) {
            val links = runCatching { fetch(sub.url) }.getOrNull()
            if (links == null) {
                Engine.log("V2Ray: a subscription could not be updated")
                continue
            }
            V2Store.update(ctx) { s -> s.copy(subs = s.subs.map { if (it.url == sub.url) it.copy(links = links, updated = System.currentTimeMillis()) else it }) }
            Engine.log("V2Ray: subscription updated (${links.size} proxies)")
        }
    }
}
