package app.vpn8

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Runs orcore (libopenrung.so), which runs sing-box (libsingbox.so). Its stdout is one JSON event per line. */
class OpenRungCore(private val ctx: Context) : CoreHandle {
    @Volatile private var proc: Process? = null

    /** True while orcore reports "connected". */
    @Volatile var ready = false
        private set

    private val lib = File(ctx.applicationInfo.nativeLibraryDir, "libopenrung.so")
    private val singBox = File(ctx.applicationInfo.nativeLibraryDir, "libsingbox.so")

    val available get() = lib.exists() && singBox.exists()
    override val alive: Boolean get() = proc?.isAlive == true

    /** [upstream] = a SOCKS5 server on loopback (without a password) that everything goes through. */
    fun start(port: Int, choice: OrChoice = OrChoice(), upstream: String? = null) {
        val dir = File(ctx.filesDir, "openrung").apply { mkdirs() }
        // A config left by a killed run holds relay credentials.
        dir.listFiles { f -> f.name.startsWith("singbox-") }?.forEach { it.delete() }
        val cmd = listOf(lib.path, "connect", "-data-dir", dir.path, "-sing-box", singBox.path, "-port", port.toString())
        val via = if (upstream == null) emptyList() else listOf("-upstream", upstream)
        val p = ProcessBuilder(cmd + via + choice.args() + OpenRungRelays.connectArgs(ctx)).directory(dir).redirectErrorStream(true).apply {
            environment()["HOME"] = dir.path
            environment()["TMPDIR"] = ctx.cacheDir.path
        }.start()
        proc = p
        thread(isDaemon = true, name = "openrung-log") {
            try {
                p.inputStream.bufferedReader().forEachLine { onLine(it) }
            } catch (_: Exception) { }
            ready = false
            Engine.log("OpenRung core exited")
        }
    }

    private fun onLine(line: String) {
        val e = runCatching { JSONObject(line) }.getOrNull()
        when (e?.optString("event")) {
            "status" -> {
                val status = e.optString("status")
                ready = status == "connected"
                val detail = listOf(e.optString("relay"), e.optString("error")).filter { it.isNotEmpty() }
                Engine.log("OpenRung: $status ${detail.joinToString(" · ")}".trim())
            }
            "log" -> Engine.log(e.optString("line"))
            "proxy" -> Engine.log("OpenRung: local proxy on port ${e.optInt("port")}")
            else -> Engine.log(line)
        }
    }

    /** SIGTERM and a longer wait than other cores: orcore has to stop sing-box first. */
    override fun stop(graceMs: Long) {
        val p = proc ?: return
        proc = null
        ready = false
        p.destroy()
        try {
            if (!p.waitFor(maxOf(graceMs, 6000L), TimeUnit.MILLISECONDS)) p.destroyForcibly()
        } catch (_: InterruptedException) {
            p.destroyForcibly()
        }
    }
}
