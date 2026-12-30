package app.vpn8

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

data class OrRelay(
    val id: String, val label: String, val country: String,
    val countryCode: String, val city: String, val cls: String,
)

/** The exit the user picked. Both empty = automatic; relayId keeps its country for the fallback. */
data class OrChoice(val country: String = "", val relayId: String = "") {
    val auto get() = country.isEmpty() && relayId.isEmpty()
    val key get() = "$country|$relayId"

    fun args(): List<String> = when {
        relayId.isNotEmpty() -> listOf("-relay", relayId)
        country.length == 2 -> listOf("-country", country)
        else -> emptyList()
    }

    companion object {
        fun of(key: String) = OrChoice(key.substringBefore('|'), key.substringAfter('|', ""))
    }
}

/** Relay list (orcore "list", cached), the OpenRung settings and the saved exit choice. fetch/refresh block: call on IO. */
object OpenRungRelays {
    private const val HOUR_MS = 60L * 60 * 1000
    const val DEFAULT_REFRESH_HOURS = 24
    private const val MAX_RECENTS = 4

    /** Aether → OpenRung: the running Aether core. While it is alive, "list" goes through it too. */
    @Volatile var via: CoreHandle? = null

    private fun upstreamArgs(): List<String> =
        if (via?.alive == true) listOf("-upstream", "127.0.0.1:$AETHER_FX_PORT") else emptyList()

    /** While an OpenRung or Lantern connection is up, its local SOCKS port: the broker is reached through it. */
    private fun tunnelArgs(): List<String> {
        val s = SettingsStore.current
        if (Engine.status.value.phase != Phase.CONNECTED || !(s.route.usesOpenRung || s.route.usesLantern)) return emptyList()
        return listOf("-upstream", "127.0.0.1:${ArgBuilder.exitPort(s)}")
    }

    private fun dir(ctx: Context) = File(ctx.filesDir, "openrung").apply { mkdirs() }
    private fun cache(ctx: Context) = File(dir(ctx), "relays.json")
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("openrung", Context.MODE_PRIVATE)

    /** Custom broker URL, empty = the built-in ones. It is tried first, the built-in ones stay as fallback. */
    fun broker(ctx: Context) = prefs(ctx).getString("broker", "").orEmpty()

    /** Same rule as orcore: https only (plain http just for this phone). */
    fun validBroker(url: String): Boolean {
        val u = url.trim()
        if (u.isEmpty()) return true
        val p = runCatching { java.net.URI(u) }.getOrNull() ?: return false
        val host = p.host ?: return false
        if (p.userInfo != null) return false
        return p.scheme.equals("https", true) ||
            (p.scheme.equals("http", true) && (host == "localhost" || host == "127.0.0.1"))
    }

    fun setBroker(ctx: Context, url: String) {
        val u = url.trim()
        if (!validBroker(u) || u == broker(ctx)) return
        prefs(ctx).edit().putString("broker", u).apply()
        // The cached list came from the other broker: keep it as a fallback, but fetch again.
        cache(ctx).setLastModified(0)
    }

    fun preferIpv4(ctx: Context) = prefs(ctx).getBoolean("prefer_ipv4", false)

    fun setPreferIpv4(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean("prefer_ipv4", on).apply()
    }

    fun refreshHours(ctx: Context) = prefs(ctx).getInt("refresh_hours", DEFAULT_REFRESH_HOURS)

    fun setRefreshHours(ctx: Context, hours: Int) {
        prefs(ctx).edit().putInt("refresh_hours", hours).apply()
    }

    /** Back to the defaults. The chosen location and the recents stay. */
    fun resetSettings(ctx: Context) {
        setBroker(ctx, "")
        setPreferIpv4(ctx, false)
        setRefreshHours(ctx, DEFAULT_REFRESH_HOURS)
    }

    private fun brokerArgs(ctx: Context): List<String> =
        broker(ctx).let { if (it.isEmpty()) emptyList() else listOf("-broker", it) }

    /** Extra flags of orcore "connect" that come from the settings. */
    fun connectArgs(ctx: Context): List<String> =
        brokerArgs(ctx) + if (preferIpv4(ctx)) listOf("-prefer-ipv4") else emptyList()

    /** Time of the last successful refresh, 0 if never. */
    fun updatedAt(ctx: Context): Long = cache(ctx).lastModified()

    fun cached(ctx: Context): List<OrRelay> =
        runCatching { parse(cache(ctx).readText()) }.getOrDefault(emptyList())

    private fun parse(json: String): List<OrRelay> {
        val a = JSONObject(json).getJSONArray("relays")
        return List(a.length()) { i ->
            val r = a.getJSONObject(i)
            OrRelay(
                r.getString("id"), r.optString("label"), r.optString("country"),
                r.optString("country_code").uppercase(), r.optString("city"), r.optString("class"),
            )
        }
    }

    /** Fetches a new list. On failure the old cache stays and false is returned. */
    @Synchronized
    fun refresh(ctx: Context): Boolean {
        // Through the tunnel first, then the way used while disconnected.
        val tunnel = tunnelArgs()
        return (tunnel.isNotEmpty() && fetch(ctx, tunnel)) || fetch(ctx, upstreamArgs())
    }

    private fun fetch(ctx: Context, upstream: List<String>): Boolean {
        val lib = File(ctx.applicationInfo.nativeLibraryDir, "libopenrung.so")
        if (!lib.exists()) return false
        return try {
            val d = dir(ctx)
            val p = ProcessBuilder(listOf(lib.path, "list", "-data-dir", d.path) + brokerArgs(ctx) + upstream)
                .directory(d).redirectErrorStream(true).apply {
                    environment()["HOME"] = d.path
                    environment()["TMPDIR"] = ctx.cacheDir.path
                }.start()
            // orcore gives up after 45 s by itself; this only covers a hung process.
            val watchdog = thread(isDaemon = true) {
                try {
                    if (!p.waitFor(60, TimeUnit.SECONDS)) p.destroyForcibly()
                } catch (_: InterruptedException) { }
            }
            val lines = p.inputStream.bufferedReader().readLines()
            watchdog.join(1000)
            val json = lines.lastOrNull { it.startsWith("{") }
            if (json == null || parse(json).isEmpty()) {
                Engine.log("OpenRung: relay list failed ${lines.lastOrNull().orEmpty()}")
                false
            } else {
                val tmp = File(d, "relays.json.tmp")
                tmp.writeText(json)
                tmp.renameTo(cache(ctx))
            }
        } catch (e: Exception) {
            Engine.log("OpenRung: relay list failed ${e.message}")
            false
        }
    }

    fun refreshIfStale(ctx: Context): Boolean =
        if (System.currentTimeMillis() - updatedAt(ctx) < refreshHours(ctx) * HOUR_MS) false else refresh(ctx)

    fun choice(ctx: Context) = OrChoice.of(prefs(ctx).getString("choice", "|").orEmpty())

    fun setChoice(ctx: Context, c: OrChoice) {
        prefs(ctx).edit().putString("choice", c.key).apply()
    }

    /** The saved choice, narrowed to its country when the chosen relay has left the list. */
    fun resolve(ctx: Context): OrChoice {
        val c = choice(ctx)
        if (c.relayId.isEmpty()) return c
        val list = cached(ctx)
        return if (list.isEmpty() || list.any { it.id == c.relayId }) c else c.copy(relayId = "")
    }

    fun recents(ctx: Context): List<OrChoice> = runCatching {
        val a = JSONArray(prefs(ctx).getString("recents", "[]"))
        List(a.length()) { OrChoice.of(a.getString(it)) }
    }.getOrDefault(emptyList())

    fun addRecent(ctx: Context, c: OrChoice) {
        if (c.auto) return
        val keys = (listOf(c) + recents(ctx)).map { it.key }.distinct().take(MAX_RECENTS)
        prefs(ctx).edit().putString("recents", JSONArray(keys).toString()).apply()
    }
}
