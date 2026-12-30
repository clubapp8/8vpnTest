package app.vpn8

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Default SOCKS5 port of WarpCore when no port is given. The tunnel service passes the app's own SOCKS port instead. */
const val WARP_CORE_PORT = 1824

/**
 * WARP over MASQUE (CONNECT-IP on HTTP/3): the core is libwarpcore.so, a static Go binary run as a child process,
 * like the Aether and Firefox cores. Its identity (a registered WARP device) lives in files/warp/warp.json.
 */
object WarpStore {
    private lateinit var prefs: SharedPreferences
    private lateinit var appCtx: Context

    /** A device is registered: warp.json exists. */
    val registered = MutableStateFlow(false)
    val busy = MutableStateFlow(false)
    /** Last registration problem, empty when none. */
    val error = MutableStateFlow("")
    /** Optional gateway override, host:port. Empty = the endpoint Cloudflare gave at registration. */
    val endpoint = MutableStateFlow("")
    /** Optional TLS server name. Empty = the core's default. */
    val sni = MutableStateFlow("")
    /** "h2" (TCP, the default: QUIC is blocked on many networks), "h3" or "auto" (h3 first, then h2). */
    val transport = MutableStateFlow("h2")
    /** "aether" (default): the WARP tab runs on Aether with ZedSecure's settings. "go": the standalone warpcore. */
    val engine = MutableStateFlow("aether")
    /** Aether build of the WARP tab (engine "aether"), saved apart from the Home tabs. */
    val aetherVersion = MutableStateFlow(AETHER_V288)
    /** TLS fingerprint of the HTTP/2 carrier (uTLS): chrome, chrome-120, firefox, safari, ios, edge or go. */
    val fingerprint = MutableStateFlow("chrome")
    /** Encrypted ClientHello. The core then uses Go's TLS, so the fingerprint is not applied. */
    val ech = MutableStateFlow(false)
    /** Split the HTTP/2 ClientHello into small pieces. */
    val fragment = MutableStateFlow(false)
    /** Gateway search: off, turbo, balanced or thorough. */
    val scan = MutableStateFlow("balanced")
    /** What goes out before the QUIC handshake: off, stun, noise or quic-v2. */
    val opener = MutableStateFlow("off")
    /** Address family of the gateway search: 4, 6 or dual. */
    val ipVersion = MutableStateFlow("4")

    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
        prefs = appCtx.getSharedPreferences("warp", Context.MODE_PRIVATE)
        load()
        registered.value = file(appCtx).isFile
    }

    /** Reads the saved options; a missing or unknown value gives the default. */
    private fun load() {
        endpoint.value = prefs.getString("endpoint", "") ?: ""
        sni.value = prefs.getString("sni", "") ?: ""
        transport.value = prefs.getString("transport", "h2")?.takeIf { it in setOf("h2", "h3", "auto") } ?: "h2"
        engine.value = prefs.getString("engine", "aether")?.takeIf { it == "aether" || it == "go" } ?: "aether"
        aetherVersion.value = prefs.getString("aetherVersion", AETHER_V288)?.takeIf { it == AETHER_V250 } ?: AETHER_V288
        fingerprint.value = prefs.getString("fingerprint", "chrome")?.takeIf { it in FINGERPRINTS } ?: "chrome"
        ech.value = prefs.getBoolean("ech", false)
        fragment.value = prefs.getBoolean("fragment", false)
        scan.value = prefs.getString("scan", "balanced")?.takeIf { it in SCANS } ?: "balanced"
        opener.value = prefs.getString("opener", "off")?.takeIf { it in OPENERS } ?: "off"
        ipVersion.value = prefs.getString("ip", "4")?.takeIf { it in IPS } ?: "4"
    }

    val FINGERPRINTS = setOf("chrome", "chrome-120", "firefox", "semi-python", "safari", "ios", "edge", "go")
    val SCANS = setOf("off", "turbo", "balanced", "thorough", "verified", "ironclad")
    val OPENERS = setOf("off", "stun", "noise", "quic-v2")
    val IPS = setOf("4", "6", "dual")

    fun file(ctx: Context): File = File(File(ctx.filesDir, "warp").apply { mkdirs() }, "warp.json")

    private val ENDPOINT = Regex("""^(\[[0-9A-Fa-f:.]+\]|[A-Za-z0-9.\-]+):\d{1,5}$""")
    /** One name, "auto", "base", or several names separated by commas. */
    private val NAME = Regex("""^[A-Za-z0-9.\-]{1,253}(\s*,\s*[A-Za-z0-9.\-]{1,253}){0,15}$""")

    /** Empty or a valid host:port. */
    fun endpointOk(v: String) = v.isEmpty() || ENDPOINT.matches(v)
    fun sniOk(v: String) = v.isEmpty() || NAME.matches(v)

    fun setEndpoint(v: String) { endpoint.value = v.trim(); prefs.edit().putString("endpoint", v.trim()).apply() }
    fun setSni(v: String) { sni.value = v.trim(); prefs.edit().putString("sni", v.trim()).apply() }

    fun setTransport(v: String) {
        if (v !in setOf("h2", "h3", "auto")) return
        transport.value = v; prefs.edit().putString("transport", v).apply()
    }

    fun setEngine(v: String) { if (v == "aether" || v == "go") { engine.value = v; prefs.edit().putString("engine", v).apply() } }
    fun setAetherVersion(v: String) {
        if (v != AETHER_V288 && v != AETHER_V250) return
        aetherVersion.value = v; prefs.edit().putString("aetherVersion", v).apply()
    }

    fun setFingerprint(v: String) { if (v in FINGERPRINTS) { fingerprint.value = v; prefs.edit().putString("fingerprint", v).apply() } }
    fun setEch(v: Boolean) { ech.value = v; prefs.edit().putBoolean("ech", v).apply() }
    fun setFragment(v: Boolean) { fragment.value = v; prefs.edit().putBoolean("fragment", v).apply() }
    fun setScan(v: String) { if (v in SCANS) { scan.value = v; prefs.edit().putString("scan", v).apply() } }
    fun setOpener(v: String) { if (v in OPENERS) { opener.value = v; prefs.edit().putString("opener", v).apply() } }
    fun setIpVersion(v: String) { if (v in IPS) { ipVersion.value = v; prefs.edit().putString("ip", v).apply() } }

    /** Puts every WARP option back to its default. The registered device (warp.json) is kept. */
    fun resetSettings() {
        prefs.edit().clear().apply()
        load()
    }

    fun binary(ctx: Context) = File(ctx.applicationInfo.nativeLibraryDir, "libwarpcore.so")

    /** Environment for the core: a static Go binary finds no root CAs on Android by itself, so point it at the roots Android trusts. */
    fun environment(pb: ProcessBuilder, ctx: Context, dir: File) {
        pb.environment().apply {
            put("HOME", dir.path)
            put("TMPDIR", ctx.cacheDir.path)
            val store = if (File(APEX_CERTS).isDirectory) APEX_CERTS else SYSTEM_CERTS
            if (File(store).isDirectory) put("SSL_CERT_DIR", "$store:$USER_CERTS")
        }
    }

    /** Makes a new WARP device (one HTTPS call to Cloudflare) and saves it. Returns true when done. */
    suspend fun register(): Boolean = withContext(Dispatchers.IO) {
        if (busy.value) return@withContext false
        busy.value = true
        error.value = ""
        try {
            val bin = binary(appCtx)
            if (!bin.exists()) { error.value = "libwarpcore.so is missing"; return@withContext false }
            val f = file(appCtx)
            val tmp = File(f.parentFile, "warp.json.new")
            tmp.delete()
            val pb = ProcessBuilder(bin.path, "register", "--out", tmp.path).directory(f.parentFile).redirectErrorStream(true)
            environment(pb, appCtx, f.parentFile!!)
            val p = pb.start()
            val out = StringBuilder()
            val t = thread(isDaemon = true) { runCatching { p.inputStream.bufferedReader().forEachLine { out.appendLine(it) } } }
            if (!p.waitFor(40, TimeUnit.SECONDS)) { p.destroyForcibly(); error.value = "timeout"; return@withContext false }
            t.join(1000)
            if (p.exitValue() != 0 || !tmp.isFile) {
                error.value = out.toString().trim().lines().lastOrNull()?.take(200) ?: "failed"
                Engine.log("warp: register failed: ${error.value}")
                return@withContext false
            }
            f.delete()
            tmp.renameTo(f)
            f.setReadable(false, false); f.setReadable(true, true) // holds the device key: private to this app
            registered.value = true
            Engine.log("warp: device registered")
            true
        } catch (e: Exception) {
            error.value = e.message ?: "failed"
            false
        } finally {
            busy.value = false
        }
    }

    /** Forgets the registered device. The next connect asks for a new registration. */
    fun reset() {
        file(appCtx).delete()
        registered.value = false
    }

    private const val APEX_CERTS = "/apex/com.android.conscrypt/cacerts"
    private const val SYSTEM_CERTS = "/system/etc/security/cacerts"
    private const val USER_CERTS = "/data/misc/keychain/certs-added"
}

class WarpCore(private val ctx: Context) : CoreHandle {
    private var proc: Process? = null

    override val alive: Boolean get() = proc?.isAlive == true

    /** The core printed its READY line: the tunnel is up and the SOCKS5 port is open. */
    @Volatile var ready = false

    /** Throws when the device is not registered or the binary is missing. */
    fun start(port: Int = WARP_CORE_PORT, bind: String = "127.0.0.1", endpoint: String = "", sni: String = "", transport: String = "h2") {
        val cfg = WarpStore.file(ctx)
        require(cfg.isFile) { "WARP device is not registered yet" }
        val bin = WarpStore.binary(ctx)
        check(bin.exists()) { "libwarpcore.so is missing" }
        val args = arrayListOf(bin.path, "--config", cfg.path, "--bind", "$bind:$port")
        if (endpoint.isNotEmpty() && WarpStore.endpointOk(endpoint)) args += listOf("--endpoint", endpoint)
        if (sni.isNotEmpty() && WarpStore.sniOk(sni)) args += listOf("--sni", sni)
        args += listOf("--http", if (transport in setOf("h2", "h3", "auto")) transport else "h2")
        // Options of the core; one it does not need (fragment on h3, say) is ignored there.
        args += listOf("--fingerprint", WarpStore.fingerprint.value)
        if (WarpStore.ech.value) args += "--ech"
        if (WarpStore.fragment.value) args += "--fragment"
        args += listOf("--scan", WarpStore.scan.value.let { if (it == "verified" || it == "ironclad") "thorough" else it })
        if (WarpStore.opener.value != "off") args += listOf("--opener", WarpStore.opener.value)
        if (WarpStore.ipVersion.value != "4") args += listOf("--ip", WarpStore.ipVersion.value)
        val pb = ProcessBuilder(args).directory(cfg.parentFile).redirectErrorStream(true)
        WarpStore.environment(pb, ctx, cfg.parentFile!!)
        ready = false
        Engine.log("core: WARP · MASQUE")
        val p = pb.start()
        proc = p
        thread(isDaemon = true, name = "warpcore-log") {
            try {
                p.inputStream.bufferedReader().forEachLine {
                    if (it.contains("WARPCORE_READY")) ready = true
                    Engine.log(it)
                }
            } catch (_: Exception) { }
            val code = try { if (p.waitFor(3, TimeUnit.SECONDS)) p.exitValue() else null } catch (_: Exception) { null }
            Engine.log("warpcore exited (code ${code ?: "unknown"})")
        }
    }

    override fun stop(graceMs: Long) {
        val p = proc ?: return
        proc = null
        p.destroy()
        try {
            if (!p.waitFor(graceMs, TimeUnit.MILLISECONDS)) p.destroyForcibly()
        } catch (_: InterruptedException) {
            p.destroyForcibly()
        }
    }
}
