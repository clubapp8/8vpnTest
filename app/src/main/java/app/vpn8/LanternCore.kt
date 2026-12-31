package app.vpn8

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.OffsetDateTime
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** One server from the "locations" event. [tag] is what -server and "select" take. */
data class LanternLocation(val tag: String, val protocol: String, val country: String, val countryCode: String, val city: String)

/** The server in use; [auto] = chosen by Lantern. */
data class LanternServer(val tag: String, val auto: Boolean, val countryCode: String, val city: String)

/** The data allowance. The byte counts and [resetAt] are null when Lantern sends none. */
data class LanternQuota(val enabled: Boolean, val exhausted: Boolean, val bytesLeft: Long?, val bytesAllotted: Long?, val resetAt: String?) {
    /** Nothing left in this period. */
    val usedUp get() = exhausted || (enabled && bytesLeft == 0L)
}

/**
 * Runs lancore (liblantern.so), which gives a SOCKS5/HTTP proxy on loopback. Its stdout is one JSON
 * event per line (see lancore/README.md). The app must be outside its own VPN, as for the other cores.
 */
class LanternCore(private val ctx: Context, val profile: LanternProfile = LanternProfile.MAIN) : CoreHandle {
    @Volatile private var proc: Process? = null

    /** Called (on the log thread) when this run reports that the data is used up; never for a saved value. */
    @Volatile var onUsedUp: (() -> Unit)? = null

    /** True while lancore reports "connected". */
    @Volatile var ready = false
        private set

    /** The error of a "failed" status, for example a saved server that no longer exists. */
    @Volatile var failure: String? = null
        private set

    @Volatile var locations: List<LanternLocation> = emptyList()
        private set
    @Volatile var server: LanternServer? = null
        private set
    @Volatile var quota: LanternQuota? = null
        private set

    companion object {
        /** The allowance of the Lantern route, for the notification and the widgets. */
        val allowance get() = LanternProfile.MAIN.allowance

        private fun prefs(ctx: Context, profile: LanternProfile) = ctx.getSharedPreferences(profile.store, Context.MODE_PRIVATE)

        /** The server the person chose; null = automatic. */
        fun savedServer(ctx: Context, profile: LanternProfile = LanternProfile.MAIN): String? = prefs(ctx, profile).getString("server", null)?.ifEmpty { null }

        /** Smart routing follows Lantern's rules; off = everything goes through Lantern. */
        fun smartRouting(ctx: Context, profile: LanternProfile = LanternProfile.MAIN): Boolean = prefs(ctx, profile).getBoolean("smart_routing", false)

        fun setSmartRouting(ctx: Context, smart: Boolean, profile: LanternProfile = LanternProfile.MAIN) {
            prefs(ctx, profile).edit().putBoolean("smart_routing", smart).apply()
        }

        fun adBlock(ctx: Context, profile: LanternProfile = LanternProfile.MAIN): Boolean = prefs(ctx, profile).getBoolean("ad_block", false)

        fun setAdBlock(ctx: Context, block: Boolean, profile: LanternProfile = LanternProfile.MAIN) {
            prefs(ctx, profile).edit().putBoolean("ad_block", block).apply()
        }

        /** With smart routing: sites that the rules would only connect directly go through Lantern too. */
        fun skipDirect(ctx: Context, profile: LanternProfile = LanternProfile.MAIN): Boolean = prefs(ctx, profile).getBoolean("skip_direct", false)

        fun setSkipDirect(ctx: Context, skip: Boolean, profile: LanternProfile = LanternProfile.MAIN) {
            prefs(ctx, profile).edit().putBoolean("skip_direct", skip).apply()
        }

        /** The defaults of the Settings section. The chosen server and the allowance are kept. */
        fun resetSettings(ctx: Context, profile: LanternProfile = LanternProfile.MAIN) {
            prefs(ctx, profile).edit().remove("smart_routing").remove("ad_block").remove("skip_direct").apply()
        }

        /** After a sign-in or sign-out: drops the saved allowance and server list. The chosen server stays. */
        fun forgetAccountData(ctx: Context, profile: LanternProfile = LanternProfile.MAIN) {
            prefs(ctx, profile).edit().remove("quota").remove("quota_at").remove("locations").apply()
            profile.allowance.value = null
            profile.known.value = null
            if (profile == LanternProfile.MAIN) LanternQuotaAlert.clear(ctx)
        }

        /** Country code and city of the chosen server, kept for when it has left the list. */
        fun savedPlace(ctx: Context, profile: LanternProfile = LanternProfile.MAIN): Pair<String, String> =
            prefs(ctx, profile).let { (it.getString("server_cc", "") ?: "") to (it.getString("server_city", "") ?: "") }

        /** [location] null = automatic. */
        fun choose(ctx: Context, location: LanternLocation?, profile: LanternProfile = LanternProfile.MAIN) {
            prefs(ctx, profile).edit().putString("server", location?.tag ?: "")
                .putString("server_cc", location?.countryCode ?: "").putString("server_city", location?.city ?: "").apply()
        }

        /**
         * Puts the saved allowance into [allowance]. A value from a period that has ended is dropped:
         * after its reset time, or a day after it was saved when Lantern sent no reset time.
         */
        fun loadQuota(ctx: Context, profile: LanternProfile = LanternProfile.MAIN) {
            profile.allowance.value = savedQuota(ctx, profile)
        }

        /** The saved allowance of the current period, or null. For the widgets; [allowance] is not changed. */
        fun savedQuota(ctx: Context, profile: LanternProfile = LanternProfile.MAIN): LanternQuota? {
            val p = prefs(ctx, profile)
            val saved = runCatching { JSONObject(p.getString("quota", "") ?: "") }.getOrNull() ?: return null
            val q = parseQuota(saved)
            val reset = q.resetAt?.let { runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() }
            // A reset time that had already passed when the value arrived says nothing about its age.
            val savedAt = p.getLong("quota_at", 0L)
            val end = reset?.takeIf { it > savedAt } ?: (savedAt + TimeUnit.DAYS.toMillis(1))
            return q.takeIf { System.currentTimeMillis() < end }
        }

        private fun parseQuota(e: JSONObject) = LanternQuota(
            e.optBoolean("enabled"), e.optBoolean("exhausted"),
            if (e.has("bytes_left")) e.optLong("bytes_left") else null,
            if (e.has("bytes_allotted")) e.optLong("bytes_allotted") else null,
            e.optString("reset_at").ifEmpty { null },
        )

        /** Keeps a "datacap" event. No cap (for example Pro) removes the saved value. */
        private fun storeQuota(ctx: Context, e: JSONObject, profile: LanternProfile): LanternQuota {
            var q = parseQuota(e)
            // "exhausted" may come without numbers: keep the ones of the same period.
            if (q.exhausted) {
                val old = savedQuota(ctx, profile)
                q = q.copy(bytesLeft = 0L, bytesAllotted = q.bytesAllotted ?: old?.bytesAllotted, resetAt = q.resetAt ?: old?.resetAt)
            }
            if (!q.enabled && !q.exhausted) {
                prefs(ctx, profile).edit().remove("quota").remove("quota_at").apply()
                profile.allowance.value = null
                return q
            }
            val json = JSONObject().put("enabled", q.enabled).put("exhausted", q.exhausted)
                .putOpt("bytes_left", q.bytesLeft).putOpt("bytes_allotted", q.bytesAllotted).putOpt("reset_at", q.resetAt)
            prefs(ctx, profile).edit().putString("quota", json.toString()).putLong("quota_at", System.currentTimeMillis()).apply()
            profile.allowance.value = q
            return q
        }

        fun cached(ctx: Context, profile: LanternProfile = LanternProfile.MAIN): List<LanternLocation> =
            runCatching { parse(JSONArray(prefs(ctx, profile).getString("locations", "[]"))) }.getOrDefault(emptyList())

        private fun parse(list: JSONArray): List<LanternLocation> =
            (0 until list.length()).mapNotNull { list.optJSONObject(it) }.map {
                LanternLocation(it.optString("tag"), it.optString("protocol"), it.optString("country"),
                    it.optString("country_code"), it.optString("city"))
            }

        /** Keeps a non-empty "locations" list; false when there was nothing to keep. */
        private fun store(ctx: Context, servers: JSONArray?, profile: LanternProfile): Boolean {
            val list = servers?.let { parse(it) }.orEmpty()
            if (list.isEmpty()) return false
            prefs(ctx, profile).edit().putString("locations", servers.toString()).apply()
            profile.known.value = list
            profile.listCount++
            return true
        }

        /**
         * Gets the list. Blocking. While connected the running core is asked. Otherwise "lancore locations"
         * is started; it uses the same data folder as "connect", so never both at once. A connect
         * started meanwhile kills it (Leftovers).
         */
        fun refresh(ctx: Context, profile: LanternProfile = LanternProfile.MAIN): Boolean {
            val live = profile.running
            return if (live != null && live.alive) live.ready && live.askLocations() else fetchLocations(ctx, profile)
        }

        private fun fetchLocations(ctx: Context, profile: LanternProfile): Boolean = runCatching {
            val dir = File(ctx.filesDir, profile.store).apply { mkdirs() }
            val lib = File(ctx.applicationInfo.nativeLibraryDir, "liblantern.so")
            val p = ProcessBuilder(lib.path, "locations", "-data-dir", dir.path).directory(dir).redirectErrorStream(true).apply {
                environment()["HOME"] = dir.path
                environment()["TMPDIR"] = ctx.cacheDir.path
            }.start()
            thread(isDaemon = true) {
                if (!p.waitFor(75, TimeUnit.SECONDS)) p.destroyForcibly()
            }
            var ok = false
            p.inputStream.bufferedReader().forEachLine { line ->
                val e = runCatching { JSONObject(line) }.getOrNull()
                if (e?.optString("event") == "locations" && store(ctx, e.optJSONArray("servers"), profile)) ok = true
            }
            ok
        }.getOrDefault(false)
    }

    private val lib = File(ctx.applicationInfo.nativeLibraryDir, "liblantern.so")

    /** False on x86_64 and in a build whose lancore job failed. */
    val available get() = lib.exists()
    override val alive: Boolean get() = proc?.isAlive == true

    /** [serverTag] null = automatic. Call once per instance. */
    fun start(port: Int, serverTag: String? = null) {
        val dir = File(ctx.filesDir, profile.store).apply { mkdirs() }
        val cmd = mutableListOf(lib.path, "connect", "-data-dir", dir.path, "-port", port.toString(), "-timezone", TimeZone.getDefault().id,
            "-routing", if (smartRouting(ctx, profile)) "smart" else "full")
        if (adBlock(ctx, profile)) cmd += "-ad-block"
        if (skipDirect(ctx, profile)) cmd += "-skip-direct"
        if (!serverTag.isNullOrEmpty()) cmd += listOf("-server", serverTag)
        val p = ProcessBuilder(cmd).directory(dir).redirectErrorStream(true).apply {
            environment()["HOME"] = dir.path
            environment()["TMPDIR"] = ctx.cacheDir.path
        }.start()
        proc = p
        profile.running = this
        profile.inUse.value = null
        thread(isDaemon = true, name = "lantern-log") {
            try {
                p.inputStream.bufferedReader().forEachLine { onLine(it) }
            } catch (_: Exception) { }
            ready = false
            if (proc === p) profile.inUse.value = null
            Engine.log("Lantern core exited")
        }
    }

    /** Changes the server while connected; null = automatic. False when the command could not be sent. */
    fun select(serverTag: String?): Boolean {
        return send(JSONObject().put("cmd", "select").put("tag", serverTag ?: "auto"))
    }

    /** Asks for the server list and waits up to 5 s for it. */
    private fun askLocations(): Boolean {
        val before = profile.listCount
        if (!send(JSONObject().put("cmd", "locations"))) return false
        repeat(50) {
            if (profile.listCount != before) return true
            Thread.sleep(100)
        }
        return false
    }

    @Synchronized
    private fun send(command: JSONObject): Boolean {
        val p = proc ?: return false
        return runCatching {
            p.outputStream.write("$command\n".toByteArray())
            p.outputStream.flush()
        }.isSuccess
    }

    private fun onLine(line: String) {
        val e = runCatching { JSONObject(line) }.getOrNull()
        when (e?.optString("event")) {
            "status" -> {
                val status = e.optString("status")
                ready = status == "connected"
                val error = e.optString("error")
                if (status == "failed") failure = error
                Engine.log("Lantern: $status $error".trim())
            }
            "proxy" -> Engine.log("Lantern: local proxy on port ${e.optInt("port")}")
            "locations" -> if (store(ctx, e.optJSONArray("servers"), profile)) locations = profile.known.value.orEmpty()
            "server" -> {
                val s = LanternServer(e.optString("tag"), e.optBoolean("auto"), e.optString("country_code"), e.optString("city"))
                server = s
                profile.inUse.value = s
                Engine.log("Lantern: server ${listOf(s.countryCode, s.city).filter { it.isNotEmpty() }.joinToString(" ")}".trim())
            }
            // Logged as received: without it, "no cap sent" cannot be told apart from a failed request.
            "datacap" -> storeQuota(ctx, e.also { Engine.log("Lantern: $line") }, profile).let {
                quota = it
                // The "used up" notification and its route buttons belong to the Lantern route only.
                if (profile == LanternProfile.MAIN) LanternQuotaAlert.update(ctx, it)
                if (it.usedUp) onUsedUp?.invoke()
            }
            "error" -> Engine.log("Lantern: ${e.optString("error")}")
            else -> Engine.log(line)
        }
    }

    /** SIGTERM, so that lancore can close its tunnel; killed when that takes too long. */
    override fun stop(graceMs: Long) {
        val p = proc ?: return
        proc = null
        ready = false
        profile.inUse.value = null
        p.destroy()
        try {
            if (!p.waitFor(maxOf(graceMs, 6000L), TimeUnit.MILLISECONDS)) p.destroyForcibly()
        } catch (_: InterruptedException) {
            p.destroyForcibly()
        }
    }
}
