package app.vpn8

import android.content.Context
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** A core process the tunnel service keeps running and can stop. */
interface CoreHandle {
    val alive: Boolean
    fun stop(graceMs: Long = 1200)
}

/** Two cores run as one (Aether feeding the Firefox core): alive while both are, stopped together. */
class ChainCore(private val first: CoreHandle, val last: CoreHandle) : CoreHandle {
    override val alive: Boolean get() = first.alive && last.alive
    override fun stop(graceMs: Long) {
        last.stop(graceMs)
        first.stop(graceMs)
    }
}

data class FxLocation(val code: String, val name: String, val city: String, val recommended: Boolean, val pingMs: Long = 0, val pingError: String = "")

data class FxAccountInfo(
    val id: String,
    val email: String,
    val status: String,
    val reason: String,
    val usedPercent: Double,
    val active: Boolean,
    val unlimited: Boolean = false,
    val limitBytes: Long = 0,
    val remainingBytes: Long = 0,
    val resetDate: String = "",
    /** In rotation: a disabled account is kept but never used. */
    val enabled: Boolean = true,
    /** The core keeps this account's password (encrypted), so "sign in again" needs only a code. */
    val hasPassword: Boolean = false,
) {
    /** "12.3 GB of 50 GB left · resets 2026-01-31", or "" when Mozilla has not reported the data yet. */
    fun quotaText(): String = fxQuotaText(unlimited, limitBytes, remainingBytes, resetDate)

    /** The stored sign-in no longer works: the person has to sign in again. */
    val needsSignIn: Boolean get() = status.contains("reauth", ignoreCase = true)
}

/** One sign-in as the core reports it; [step] is working, need_*, done, failed or cancelled. */
data class FxSignIn(
    val id: String,
    val step: String,
    val message: String,
    val error: String,
    val errorCode: String,
    val captcha: String,
) {
    val finished: Boolean get() = step == "done" || step == "failed" || step == "cancelled"
    val waitsForPerson: Boolean get() = step.startsWith("need_")
}

/**
 * Runs the Firefox VPN core (libfxcore.so) as a child process, like [CoreProcess] runs Aether.
 *
 * The core listens as a SOCKS5 / HTTP proxy on the address 8 VPN gives it, so the rest of the app
 * (probes, sing-box, sharing) treats it like any other core. Its private API on a loopback port is
 * protected by the token in its data folder; this class talks to it with a tiny HTTP client over a
 * plain socket (no cleartext-traffic rules to configure).
 */
class FirefoxCore(private val ctx: Context) : CoreHandle {
    private var proc: Process? = null
    @Volatile private var addr: String? = null
    @Volatile private var token: String? = null

    override val alive: Boolean get() = proc?.isAlive == true
    val apiReady: Boolean get() = addr != null && token != null

    /**
     * Starts the core. With [off] it only manages accounts and locations: the proxy stays closed and
     * nothing connects to Mozilla until an account signs in.
     */
    fun start(s: Settings, off: Boolean, upstream: String? = null) {
        val nl = ctx.applicationInfo.nativeLibraryDir
        val dir = Fx.dataDir(ctx).apply { mkdirs() }
        val args = arrayListOf(
            "$nl/libfxcore.so",
            "-data-dir", dir.path,
            "-listen", "${s.socksBind()}:${s.socksPort}",
            "-country", s.fxCountryArg(),
            "-transport", if (upstream != null) "h2" else s.fxTransport,
            "-ip-version", s.fxIpVersion,
        )
        if (off) args += "-off"
        if (upstream != null) args += listOf("-upstream", upstream)
        val pb = ProcessBuilder(args).directory(dir).redirectErrorStream(true)
        pb.environment().apply {
            put("HOME", dir.path)
            put("TMPDIR", ctx.cacheDir.path)
        }
        // A token left by an earlier run must never be mistaken for this run's.
        runCatching { File(dir, "local-api.token").delete() }
        Engine.log("exec: firefox core " + args.drop(1).joinToString(" "))
        val p = pb.start()
        proc = p
        thread(isDaemon = true, name = "firefox-log") {
            try {
                p.inputStream.bufferedReader().forEachLine { line ->
                    if (line.startsWith("FXCORE_READY ")) {
                        val a = line.removePrefix("FXCORE_READY ").trim()
                        token = readToken(dir)
                        addr = a
                    } else {
                        Engine.log(line)
                    }
                }
            } catch (_: Exception) { }
            val code = try { if (p.waitFor(3, TimeUnit.SECONDS)) p.exitValue() else null } catch (_: Exception) { null }
            Engine.log("firefox core exited (code ${code ?: "unknown"})")
        }
    }

    private fun readToken(dir: File): String? {
        val f = File(dir, "local-api.token")
        repeat(20) {
            val t = runCatching { f.readText().trim() }.getOrNull()
            if (!t.isNullOrEmpty()) return t
            try { Thread.sleep(100) } catch (_: InterruptedException) { }
        }
        return null
    }

    /** Waits until the API answers; false when the process died or [timeoutMs] passed. */
    fun awaitApi(timeoutMs: Long): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (apiReady) return true
            if (!alive) return false
            try { Thread.sleep(150) } catch (_: InterruptedException) { return false }
        }
        return apiReady
    }

    override fun stop(graceMs: Long) {
        val p = proc ?: return
        proc = null
        addr = null
        token = null
        // Closing the pipes ends the core's standard input, which stops it cleanly; SIGTERM does the same.
        p.destroy()
        try {
            if (!p.waitFor(graceMs, TimeUnit.MILLISECONDS)) {
                p.destroyForcibly()
                // Wait until it is really gone: a new core must never meet the old one's lock or port.
                p.waitFor(2000, TimeUnit.MILLISECONDS)
            }
        } catch (_: InterruptedException) {
            p.destroyForcibly()
        }
    }

    // ------------------------------------------------------------------ API

    class Resp(val code: Int, val bytes: ByteArray) {
        val body: String get() = String(bytes, Charsets.UTF_8)
        val ok: Boolean get() = code in 200..299
        fun json(): JSONObject? = try { JSONObject(body) } catch (_: Exception) { null }

        /** The core's own words for a refused request ({"error": "..."}), or "". */
        fun errorText(): String = json()?.optString("error").orEmpty()
    }

    /** One HTTP/1.1 request to the core's private API; null when it cannot be reached. */
    fun call(method: String, path: String, body: JSONObject? = null, timeoutMs: Int = 15_000, limit: Int = 4_000_000): Resp? {
        val a = addr ?: return null
        val t = token ?: return null
        val host = a.substringBeforeLast(':')
        val port = a.substringAfterLast(':').toIntOrNull() ?: return null
        return try {
            Socket().use { s ->
                s.connect(InetSocketAddress(host, port), 3000)
                s.soTimeout = timeoutMs
                val get = method == "GET"
                val payload = if (get) ByteArray(0) else (body?.toString() ?: "{}").toByteArray(Charsets.UTF_8)
                val head = StringBuilder()
                    .append("$method /api$path HTTP/1.1\r\n")
                    .append("Host: $a\r\n")
                    .append("X-Local-Token: $t\r\n")
                    .append("Accept: application/json\r\n")
                    .append("Connection: close\r\n")
                if (!get) head.append("Content-Type: application/json\r\nContent-Length: ${payload.size}\r\n")
                head.append("\r\n")
                val o = s.getOutputStream()
                o.write(head.toString().toByteArray(Charsets.ISO_8859_1))
                o.write(payload)
                o.flush()
                parse(readAll(s.getInputStream(), limit))
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun readAll(i: java.io.InputStream, limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (out.size() < limit) {
            val n = i.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun parse(raw: ByteArray): Resp? {
        val sep = indexOf(raw, "\r\n\r\n".toByteArray())
        if (sep < 0) return null
        val head = String(raw, 0, sep, Charsets.ISO_8859_1)
        val code = head.lineSequence().firstOrNull()?.split(' ')?.getOrNull(1)?.toIntOrNull() ?: return null
        var body = raw.copyOfRange(sep + 4, raw.size)
        if (head.contains("transfer-encoding: chunked", ignoreCase = true)) body = dechunk(body)
        return Resp(code, body)
    }

    private fun indexOf(b: ByteArray, pat: ByteArray, from: Int = 0): Int {
        var i = from
        while (i <= b.size - pat.size) {
            var k = 0
            while (k < pat.size && b[i + k] == pat[k]) k++
            if (k == pat.size) return i
            i++
        }
        return -1
    }

    private fun dechunk(b: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        var i = 0
        val crlf = "\r\n".toByteArray()
        while (i < b.size) {
            val eol = indexOf(b, crlf, i)
            if (eol < 0) break
            val size = String(b, i, eol - i, Charsets.ISO_8859_1).trim().substringBefore(';').toIntOrNull(16) ?: break
            i = eol + 2
            if (size == 0) break
            val end = minOf(i + size, b.size)
            out.write(b, i, end - i)
            i = end + 2
        }
        return out.toByteArray()
    }

    // ------------------------------------------------------------- calls

    fun status(): JSONObject? = call("GET", "/status", timeoutMs = 8_000)?.takeIf { it.ok }?.json()

    fun locations(): List<FxLocation>? {
        val r = call("GET", "/locations", timeoutMs = 45_000)?.takeIf { it.ok }?.json() ?: return null
        val arr = r.optJSONArray("locations") ?: return null
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val code = o.optString("code").uppercase()
            if (code.length != 2) null
            else FxLocation(code, o.optString("name", code), o.optString("city"), o.optBoolean("recommended"), o.optLong("ping_ms"), o.optString("ping_error"))
        }
    }

    /** Measures the delay of every location through the running tunnel (the core answers 409 when it is off). */
    fun pingLocations(): Boolean = call("POST", "/locations/ping", JSONObject().put("fresh", true), timeoutMs = 150_000)?.ok == true

    /** The stored accounts in priority order, and the share of data (percent) after which the next one takes over. */
    class AccountList(
        val accounts: List<FxAccountInfo>, val thresholdPercent: Double,
        /** From ClubWizard's `failover` object (absent on older cores): data left before the switch (percent, -1 = unknown) and the next account's e-mail. */
        val remainingToSwitch: Int = -1, val nextAccount: String = "",
    )

    fun accountList(): AccountList? {
        val r = call("GET", "/accounts")?.takeIf { it.ok }?.json() ?: return null
        val threshold = r.optDouble("switch_threshold_percent", 95.0)
        // ClubWizard adds `failover` to /status; best effort, an older core simply has none.
        val fo = status()?.optJSONObject("failover")
        val remain = if (fo != null && fo.has("active_remaining_to_threshold_percent")) fo.optDouble("active_remaining_to_threshold_percent", -1.0).toInt() else -1
        val next = fo?.optJSONObject("next")?.optString("name").orEmpty()
        val arr = r.optJSONArray("accounts") ?: return AccountList(emptyList(), threshold, remain, next)
        val list = (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            FxAccountInfo(
                id = o.optString("id"), email = o.optString("email"), status = o.optString("status"),
                reason = o.optString("reason"), usedPercent = o.optDouble("used_percent", 0.0), active = o.optBoolean("active"),
                unlimited = o.optJSONObject("usage")?.optBoolean("unlimited") ?: false,
                limitBytes = o.optJSONObject("usage")?.optLong("limit_bytes") ?: 0,
                remainingBytes = o.optJSONObject("usage")?.optLong("remaining_bytes") ?: 0,
                resetDate = o.optJSONObject("usage")?.optString("reset_at").orEmpty().take(10).takeIf { !it.startsWith("0001") } ?: "",
                enabled = o.optBoolean("enabled", true),
                hasPassword = o.optBoolean("has_password"),
            )
        }
        return AccountList(list, threshold, remain, next)
    }

    fun accounts(): List<FxAccountInfo>? = accountList()?.accounts

    private fun signInOf(r: Resp?): FxSignIn? {
        val o = r?.json() ?: return null
        if (!r.ok) {
            // The core answers {"error": "..."} for a refused request.
            return FxSignIn("", "failed", "", o.optString("error", "error"), "", "")
        }
        return FxSignIn(
            id = o.optString("id"), step = o.optString("step"), message = o.optString("message"),
            error = o.optString("error"), errorCode = o.optString("error_code"), captcha = o.optString("captcha"),
        )
    }

    fun signInStart(email: String, password: String): FxSignIn? =
        signInOf(call("POST", "/signin", JSONObject().put("email", email).put("password", password)))

    fun signInGet(id: String): FxSignIn? = signInOf(call("GET", "/signin/$id"))

    fun signInAnswer(id: String, value: String): FxSignIn? =
        signInOf(call("POST", "/signin/$id", JSONObject().put("value", value)))

    fun signInCancel(id: String) { call("DELETE", "/signin/$id") }

    fun removeAccount(id: String): Boolean = call("DELETE", "/accounts/$id")?.ok == true

    // ------------------------------------------------- account management

    /** The outcome of a request that answers only "done" or a reason; [error] is "" when the core could not be reached. */
    class Op(val ok: Boolean, val error: String = "")

    private fun op(r: Resp?): Op = when {
        r == null -> Op(false)
        r.ok -> Op(true)
        else -> Op(false, r.errorText())
    }

    /** Puts the accounts in this order; [ids] must list every stored account once. */
    fun setAccountOrder(ids: List<String>): Op =
        op(call("POST", "/accounts/order", JSONObject().put("ids", JSONArray(ids))))

    /** Takes an account in or out of rotation. */
    fun setAccountEnabled(id: String, enabled: Boolean): Op =
        op(call("POST", "/accounts/$id/enabled", JSONObject().put("enabled", enabled)))

    /** Asks Mozilla for the account's data left now (needs a way to Mozilla, so it can take a while). */
    fun refreshAccount(id: String): Op =
        op(call("POST", "/accounts/$id/refresh", JSONObject(), timeoutMs = 70_000))

    /** Switches the running tunnel to this account now. Only meaningful while a session runs. */
    fun activateAccount(id: String): Op =
        op(call("POST", "/accounts/$id/activate", JSONObject(), timeoutMs = 30_000))

    /**
     * Sets the share of an account's data (percent) after which the next account takes over. The core
     * keeps every setting it has when it takes the whole settings object back, so the current one is
     * read, one number changed, and sent again.
     */
    fun setSwitchThreshold(percent: Double): Op {
        val cur = call("GET", "/settings")?.takeIf { it.ok }?.json() ?: return Op(false)
        val cfg = cur.optJSONObject("config") ?: return Op(false)
        val acc = cfg.optJSONObject("accounts") ?: JSONObject().also { cfg.put("accounts", it) }
        acc.put("switch_threshold_percent", percent)
        return op(call("PUT", "/settings", JSONObject().put("config", cfg), timeoutMs = 20_000))
    }

    // ------------------------------------------------------ sign-in again

    /**
     * Signs an account in again with the password the core keeps, so only a code may be asked.
     * When the core has no password for it the answer is a failure with the error code "need_password".
     */
    fun signInAgain(accountId: String): FxSignIn? {
        val r = call("POST", "/signin", JSONObject().put("account_id", accountId)) ?: return null
        if (r.code == 409) return FxSignIn("", "failed", "", "", "need_password", "")
        return signInOf(r)
    }

    // ------------------------------------------------------ browser sign-in

    /** Opens the core's helper proxy for the sign-in page: its address ("127.0.0.1:port"), or null. */
    fun openSignInProxy(): String? =
        call("POST", "/signin/browser/proxy", JSONObject().put("port", 0))
            ?.takeIf { it.ok }?.json()?.optString("address")?.takeIf { it.isNotEmpty() }

    fun closeSignInProxy() {
        call("DELETE", "/signin/browser/proxy", timeoutMs = 5_000)
    }

    /** Hands the session Mozilla's page signed in with to the core, which follows it until it is confirmed. */
    fun signInBrowser(email: String, sessionToken: String): FxSignIn? =
        signInOf(call("POST", "/signin/browser", JSONObject().put("email", email).put("session_token", sessionToken)))

    // ------------------------------------------------------ backup

    class BackupAccount(val email: String, val hasPassword: Boolean, val exists: Boolean)
    class BackupPeek(val ok: Boolean, val accounts: List<BackupAccount> = emptyList(), val error: String = "")
    class BackupDone(val ok: Boolean, val added: Int = 0, val updated: Int = 0, val error: String = "")

    /** The backup file (a zip of the account data), or null. */
    fun backupExport(): ByteArray? =
        call("GET", "/backup", timeoutMs = 30_000, limit = 20_000_000)?.takeIf { it.ok }?.bytes

    private fun backupBody(zip: ByteArray) = JSONObject().put("data", Base64.encodeToString(zip, Base64.NO_WRAP))

    /** Says which accounts a backup file holds, without taking anything in. */
    fun backupInspect(zip: ByteArray): BackupPeek {
        val r = call("POST", "/backup/inspect", backupBody(zip), timeoutMs = 30_000) ?: return BackupPeek(false)
        if (!r.ok) return BackupPeek(false, error = r.errorText())
        val arr = r.json()?.optJSONArray("accounts") ?: return BackupPeek(true)
        val list = (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            BackupAccount(o.optString("email"), o.optBoolean("has_password"), o.optBoolean("exists"))
        }
        return BackupPeek(true, list)
    }

    /** Takes a backup's accounts in. */
    fun backupImport(zip: ByteArray): BackupDone {
        val r = call("POST", "/backup/import", backupBody(zip), timeoutMs = 60_000) ?: return BackupDone(false)
        if (!r.ok) return BackupDone(false, error = r.errorText())
        val o = r.json()
        return BackupDone(true, o?.optInt("added") ?: 0, o?.optInt("updated") ?: 0)
    }
}

/**
 * Process-wide helper for everything about the Firefox core that is not the VPN session itself:
 * the data folder, whether an account exists, and a short-lived "management" core (proxy off) that
 * the sign-in screen and the location list talk to while the VPN is not running.
 */
object Fx {
    /** The running VPN session's core, set by [TunnelService] while it runs. */
    @Volatile var session: FirefoxCore? = null

    /** True when at least one Firefox account is stored on this device. */
    val hasAccount = MutableStateFlow(false)

    /** The account list as last read: the account screen opens with it at once and refreshes in the background. */
    val cachedAccounts = MutableStateFlow<List<FxAccountInfo>?>(null)

    private var adhoc: FirefoxCore? = null
    private var adhocUpstream: String? = null

    /** "127.0.0.1:port" of the running tunnel's exit while a non-Firefox route is connected, else null. */
    private fun liveUpstream(): String? {
        val s = SettingsStore.current
        if (Engine.status.value.phase != Phase.CONNECTED || s.route.usesFirefox) return null
        return "127.0.0.1:${ArgBuilder.exitPort(s)}"
    }

    fun dataDir(ctx: Context): File = File(ctx.filesDir, "firefox")

    /** A core whose API is up right now (never starts one), or null. */
    fun peek(): FirefoxCore? {
        val running = session
        if (running != null && running.alive && running.apiReady) return running
        val a = synchronized(this) { adhoc }
        return if (a != null && a.alive && a.apiReady) a else null
    }

    /** True while a VPN session's own Firefox core runs. */
    val sessionRunning: Boolean get() = session?.alive == true

    fun accountCount(ctx: Context): Int =
        File(dataDir(ctx), "accounts").listFiles()?.count { it.isDirectory } ?: 0

    fun refresh(ctx: Context) {
        hasAccount.value = accountCount(ctx) > 0
    }

    /**
     * Runs [block] against a core whose API answers: the VPN session's own while it runs, else a
     * management core started for the purpose (and kept until [releaseManagement]). Null when no
     * core could be reached.
     */
    suspend fun <T> withApi(ctx: Context, block: (FirefoxCore) -> T?): T? = withContext(Dispatchers.IO) {
        // The VPN session owns the data folder while it runs: talk to its core, never start a second one.
        val running = session
        if (running != null && running.alive) {
            return@withContext if (running.awaitApi(20_000)) block(running) else null
        }
        // Connected through Aether, Psiphon or Tor: the app itself is outside the VPN, so the account
        // calls to Mozilla (filtered on many networks) go through that tunnel's local SOCKS exit instead.
        val up = liveUpstream()
        val c: FirefoxCore? = synchronized(this@Fx) {
            var cur = adhoc
            if (cur != null && cur.alive && adhocUpstream != up) {
                cur.stop()
                adhoc = null
                cur = null
            }
            if (cur == null || !cur.alive) {
                cur = FirefoxCore(ctx.applicationContext)
                try {
                    cur.start(SettingsStore.current, off = true, upstream = up)
                    adhoc = cur
                    adhocUpstream = up
                } catch (e: Exception) {
                    Engine.log("Could not start the Firefox core: ${e.message}")
                    cur = null
                }
            }
            cur
        }
        if (c == null) return@withContext null
        if (!c.awaitApi(20_000)) {
            // Dead or stuck: drop it, so the next try (the screen retries by itself) starts a fresh core.
            synchronized(this@Fx) { if (adhoc === c) adhoc = null }
            c.stop()
            return@withContext null
        }
        val r = block(c)
        if (r == null && !c.alive) synchronized(this@Fx) { if (adhoc === c) adhoc = null }
        r
    }

    /** Stops the management core (the VPN session's core is left alone). */
    fun releaseManagement() {
        val c = synchronized(this) { adhoc.also { adhoc = null } }
        c?.stop()
    }
}

private fun gb(b: Long): String = String.format(java.util.Locale.US, "%.1f GB", b / 1_073_741_824.0)

fun fxQuotaText(unlimited: Boolean, limit: Long, remaining: Long, reset: String): String {
    if (unlimited) return "Unlimited"
    if (limit <= 0) return ""
    return "${gb(remaining.coerceAtLeast(0))} / ${gb(limit)}" + if (reset.isNotBlank()) " · $reset" else ""
}

/** What the Firefox location list holds when no core could be asked: the last list that was fetched. */
object FxLocationCache {
    private const val KEY = "locations"

    fun load(ctx: Context): List<FxLocation> = try {
        val arr = org.json.JSONArray(ctx.getSharedPreferences("fx", Context.MODE_PRIVATE).getString(KEY, "[]"))
        (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            FxLocation(o.getString("c"), o.optString("n"), o.optString("t"), o.optBoolean("r"))
        }
    } catch (_: Exception) {
        emptyList()
    }

    fun save(ctx: Context, list: List<FxLocation>) {
        val arr = org.json.JSONArray()
        list.forEach { arr.put(JSONObject().put("c", it.code).put("n", it.name).put("t", it.city).put("r", it.recommended)) }
        ctx.getSharedPreferences("fx", Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply()
    }
}
