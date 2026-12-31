package app.vpn8

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** [updated] = when [links] were downloaded (ms since 1970), 0 = unknown. */
data class V2Sub(val url: String, val links: List<String>, val updated: Long = System.currentTimeMillis(), val name: String = "")

/**
 * [selected] = the link picked by hand, or "" for automatic choice.
 * [delays] = last test result per link in ms, -1 = failed. [sorted] = fastest first in the list.
 */
data class V2Data(
    val manual: List<String> = emptyList(),
    val subs: List<V2Sub> = emptyList(),
    val selected: String = "",
    val delays: Map<String, Int> = emptyMap(),
    val sorted: Boolean = false,
) {
    val all: List<String> get() = (manual + subs.flatMap { it.links }).distinct()
}

/** Which proxies automatic mode hands to sing-box: only a few, so that it stays light. */
object V2Pick {
    const val SIZE = 8
    private const val UNTESTED_SIZE = 20

    fun auto(all: List<String>, delays: Map<String, Int>, skip: Set<String> = emptySet()): List<String> {
        val pool = all.filter { it !in skip }.ifEmpty { all }
        val good = pool.filter { (delays[it] ?: -1) >= 0 }.sortedBy { delays[it] }.take(SIZE)
        val untested = pool.filter { it !in delays }
        if (good.isEmpty()) return untested.ifEmpty { pool }.take(UNTESTED_SIZE)
        return good + untested.take(SIZE / 2)
    }

    /** Tested proxies first (fastest on top), then untested, then failed. */
    fun rank(delay: Int?): Int = when {
        delay == null -> Int.MAX_VALUE - 1
        delay < 0 -> Int.MAX_VALUE
        else -> delay
    }
}

/** Proxies of the V2Ray handshake helper, kept in their own preferences file. */
object V2Store {
    private val _flow = MutableStateFlow(V2Data())
    val flow: StateFlow<V2Data> = _flow
    private var loaded = false

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("v2helper", Context.MODE_PRIVATE)

    private fun list(a: JSONArray?) = (0 until (a?.length() ?: 0)).map { a!!.getString(it) }

    @Synchronized
    fun load(ctx: Context): V2Data {
        if (!loaded) {
            loaded = true
            runCatching {
                val o = JSONObject(prefs(ctx).getString("data", null) ?: "{}")
                val subs = o.optJSONArray("subs")
                _flow.value = V2Data(
                    list(o.optJSONArray("manual")),
                    (0 until (subs?.length() ?: 0)).map {
                        val s = subs!!.getJSONObject(it)
                        V2Sub(s.getString("url"), list(s.optJSONArray("links")), s.optLong("updated"), s.optString("name"))
                    },
                    o.optString("selected"),
                    o.optJSONObject("delays")?.let { m -> m.keys().asSequence().map { it.toString() }.associateWith { m.getInt(it) } } ?: emptyMap(),
                    o.optBoolean("sorted"),
                )
            }
        }
        return _flow.value
    }

    @Synchronized
    fun update(ctx: Context, f: (V2Data) -> V2Data) {
        var d = f(load(ctx))
        // A proxy that is gone cannot stay selected.
        if (d.selected.isNotEmpty() && d.selected !in d.all) d = d.copy(selected = "")
        // Results of proxies that are gone are dropped with them.
        val known = d.all.toHashSet()
        d = d.copy(delays = d.delays.filterKeys { it in known })
        _flow.value = d
        val o = JSONObject()
            .put("manual", JSONArray(d.manual))
            .put("subs", JSONArray(d.subs.map { JSONObject().put("url", it.url).put("links", JSONArray(it.links)).put("updated", it.updated).put("name", it.name) }))
            .put("selected", d.selected)
            .put("delays", JSONObject(d.delays))
            .put("sorted", d.sorted)
        prefs(ctx).edit().putString("data", o.toString()).apply()
    }

    fun remove(ctx: Context, links: Set<String>) = update(ctx) { s ->
        s.copy(manual = s.manual - links, subs = s.subs.map { it.copy(links = it.links - links) })
    }

    /**
     * Downloads a subscription (plain or base64): through the SOCKS5 proxy [tunnel] when there is
     * one, and directly if that fails. Blocking; call off the main thread.
     */
    fun fetch(url: String, tunnel: InetSocketAddress? = null): List<String> {
        if (tunnel != null) {
            runCatching { download(url, Proxy(Proxy.Type.SOCKS, tunnel)) }.onSuccess { return it }
        }
        return download(url, null)
    }

    private fun download(url: String, proxy: Proxy?): List<String> {
        val u = URL(url)
        val c = (if (proxy != null) u.openConnection(proxy) else u.openConnection()) as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 25_000
        c.setRequestProperty("User-Agent", "v2rayN/7.0")
        try {
            if (c.responseCode !in 200..299) throw java.io.IOException("HTTP ${c.responseCode}")
            val out = java.io.ByteArrayOutputStream()
            c.inputStream.use { i ->
                val buf = ByteArray(16 * 1024)
                while (out.size() < 8 * 1024 * 1024) {
                    val n = i.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                }
            }
            val links = V2Links.extract(String(out.toByteArray(), Charsets.UTF_8))
            if (links.isEmpty()) throw java.io.IOException("no proxies found")
            return links
        } finally {
            c.disconnect()
        }
    }
}

/** sing-box (libsingbox.so) as a local SOCKS5 proxy built from the user's proxies. */
class V2rayCore(private val ctx: Context) : CoreHandle {
    @Volatile private var proc: Process? = null
    @Volatile private var started: List<String> = emptyList()
    private val bin = File(ctx.applicationInfo.nativeLibraryDir, "libsingbox.so")
    private val dir = File(ctx.filesDir, "v2helper")
    private val config = File(dir, "config.json")

    val available get() = bin.exists()
    override val alive: Boolean get() = proc?.isAlive == true

    /** Starts the chosen proxy, or the best few with automatic choice. False when none is usable. Blocking. */
    fun start(port: Int): Boolean {
        dir.mkdirs()
        val data = V2Store.load(ctx)
        val links = if (data.selected.isNotEmpty()) listOf(data.selected) else V2Pick.auto(data.all, data.delays, skip.toSet())
        val nodes = links.mapNotNull { l -> runCatching { l to V2Links.parse(l) }.getOrNull() }.toMutableList()
        if (!prepare(config, nodes) { write(port, it) }) { config.delete(); return false }
        started = nodes.map { it.first }
        Engine.log("V2Ray: ${if (nodes.size == 1) nodes[0].second.kind else "automatic choice among ${nodes.size} proxies"}")
        val p = run("run", "-c", config.path)
        proc = p
        thread(isDaemon = true, name = "v2ray-log") {
            try {
                p.inputStream.bufferedReader().forEachLine { Engine.log("V2Ray: $it") }
            } catch (_: Exception) { }
            Engine.log("V2Ray core exited")
        }
        return true
    }

    /** The proxies of this start did not connect: automatic mode takes other ones next time. */
    fun skipStarted() { if (started.size > 0) skip.addAll(started) }

    /** The connection works: earlier failures are forgotten (they may have been the network's fault). */
    fun forgetSkipped() = skip.clear()

    fun connected() {
        skip.clear()
        rescanned = false
    }

    /**
     * Writes [file] through [write] until sing-box accepts it: one entry it refuses would stop the
     * whole config, so that one is dropped from [nodes]. False when nothing usable is left.
     */
    private fun prepare(
        file: File,
        nodes: MutableList<Pair<String, ParsedLink>>,
        write: (List<ParsedLink>) -> Map<String, List<Int>>,
    ): Boolean {
        var tries = 0
        while (nodes.isNotEmpty() && tries++ < 25) {
            val tags = write(nodes.map { it.second })
            val (ok, out) = check(file)
            if (ok) return true
            val m = Regex("""(outbound|endpoint)s?\[(\d+)\]""").find(out)
            val bad = m?.let { tags[it.groupValues[1]]?.getOrNull(it.groupValues[2].toInt()) }
            if (bad == null) {
                Engine.log("V2Ray: config refused: ${out.takeLast(300)}")
                return false
            }
            Engine.log("V2Ray: skipped a proxy that sing-box does not accept (${nodes[bad].second.kind})")
            nodes.removeAt(bad)
        }
        return false
    }

    /**
     * Sends one real request through each of [batch] (one short-lived sing-box, one local port per
     * proxy). Returns the delays in ms, -1 = failed; null when the test core could not run.
     */
    suspend fun measure(batch: List<Pair<String, ParsedLink>>): Map<String, Int>? {
        dir.mkdirs()
        val file = File(dir, "test.json")
        val nodes = batch.toMutableList()
        var p: Process? = null
        try {
            // Ports the system says are free right now.
            val sockets = List(batch.size) { ServerSocket(0) }
            val ports = sockets.map { it.localPort }
            sockets.forEach { it.close() }
            if (!prepare(file, nodes) { writeTest(file, ports, it) }) return batch.associate { it.first to -1 }
            val proc = run("run", "-c", file.path)
            p = proc
            thread(isDaemon = true, name = "v2ray-test-log") {
                try { proc.inputStream.bufferedReader().forEachLine { } } catch (_: Exception) { }
            }
            var up = false
            for (i in 0 until 50) {
                up = runCatching { Socket("127.0.0.1", ports[0]).close() }.isSuccess
                if (up || !proc.isAlive) break
                delay(100)
            }
            if (!up) return null
            val result = coroutineScope {
                nodes.mapIndexed { i, n ->
                    async(Dispatchers.IO) {
                        n.first to (Socks.httpGet(ports[i], "cp.cloudflare.com", "/generate_204", 6_000, "127.0.0.1")?.first?.toInt() ?: -1)
                    }
                }.awaitAll()
            }
            // Killed from outside (a connection was started): these results mean nothing.
            if (!proc.isAlive) return null
            // Entries sing-box refused count as failed.
            return batch.associate { it.first to -1 } + result
        } finally {
            p?.destroyForcibly()
            file.delete()
        }
    }

    private fun run(vararg args: String): Process =
        ProcessBuilder(listOf(bin.path) + args).directory(dir).redirectErrorStream(true).apply {
            environment()["HOME"] = dir.path
            environment()["TMPDIR"] = ctx.cacheDir.path
        }.start()

    private fun check(file: File): Pair<Boolean, String> {
        val p = run("check", "-c", file.path)
        val out = p.inputStream.bufferedReader().readText()
        return (p.waitFor() == 0) to out
    }

    /** The servers of [nodes], tagged n0, n1, …; [index] says, per section, which node sits where. */
    private class Sections(nodes: List<ParsedLink>) {
        val outbounds = JSONArray()
        val endpoints = JSONArray()
        private val outIdx = ArrayList<Int>()
        private val endIdx = ArrayList<Int>()
        val tags = JSONArray()
        val index get() = mapOf("outbound" to outIdx, "endpoint" to endIdx)

        init {
            nodes.forEachIndexed { i, n ->
                val o = JSONObject(n.json.toString()).put("tag", "n$i")
                if (n.endpoint) { endpoints.put(o); endIdx.add(i) } else { outbounds.put(o); outIdx.add(i) }
                tags.put("n$i")
            }
        }
    }

    private fun save(file: File, s: Sections, inbounds: JSONArray, route: JSONObject) {
        val root = JSONObject()
            .put("log", JSONObject().put("level", "warn"))
            // An app process has no resolver config of its own: names of the servers go to a public resolver.
            .put("dns", JSONObject().put("servers", JSONArray().put(JSONObject().put("type", "udp").put("tag", "dns").put("server", "1.1.1.1"))))
            .put("inbounds", inbounds)
            .put("outbounds", s.outbounds)
            .put("route", route.put("default_domain_resolver", "dns"))
        if (s.endpoints.length() > 0) root.put("endpoints", s.endpoints)
        file.writeText(root.toString())
    }

    private fun mixed(tag: String, port: Int) =
        JSONObject().put("type", "mixed").put("tag", tag).put("listen", "127.0.0.1").put("listen_port", port)

    private fun write(port: Int, nodes: List<ParsedLink>): Map<String, List<Int>> {
        val s = Sections(nodes)
        if (nodes.size > 1) {
            s.outbounds.put(
                JSONObject().put("type", "urltest").put("tag", "auto").put("outbounds", s.tags)
                    .put("url", "https://cp.cloudflare.com/generate_204").put("interval", "5m")
            )
        }
        save(config, s, JSONArray().put(mixed("in", port)), JSONObject().put("final", if (nodes.size > 1) "auto" else "n0"))
        return s.index
    }

    private fun writeTest(file: File, ports: List<Int>, nodes: List<ParsedLink>): Map<String, List<Int>> {
        val s = Sections(nodes)
        val inbounds = JSONArray()
        val rules = JSONArray()
        nodes.indices.forEach { i ->
            inbounds.put(mixed("in$i", ports[i]))
            rules.put(JSONObject().put("inbound", "in$i").put("outbound", "n$i"))
        }
        save(file, s, inbounds, JSONObject().put("rules", rules).put("final", "n0"))
        return s.index
    }

    override fun stop(graceMs: Long) {
        // The config holds the proxies' passwords.
        config.delete()
        val p = proc ?: return
        proc = null
        p.destroy()
        try {
            if (!p.waitFor(graceMs, TimeUnit.MILLISECONDS)) p.destroyForcibly()
        } catch (_: InterruptedException) {
            p.destroyForcibly()
        }
    }

    companion object {
        /** Automatic mode: the link dropped, so test the proxies again before the next start. */
        @Volatile var rescanDue = false
        /** The one rescan allowed until a connection works again has been used. */
        @Volatile var rescanned = false

        fun newSession() {
            rescanDue = false
            rescanned = false
        }

        /** Proxies that did not connect since the last working connection. Memory only. */
        private val skip: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    }
}

/** Delay test of all proxies, on demand only. It goes on when the page is closed. */
object V2Tester {
    private const val BATCH = 12
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    private val lock = Mutex()

    /** null = idle, else tested to total. */
    val progress = MutableStateFlow<Pair<Int, Int>?>(null)

    @Synchronized
    fun start(context: Context, only: Collection<String>? = null) {
        if (job?.isCompleted == false) return
        val ctx = context.applicationContext
        val core = V2rayCore(ctx)
        if (!core.available) return
        job = scope.launch {
            try {
                val nodes = (only?.distinct() ?: V2Store.load(ctx).all).mapNotNull { l -> runCatching { l to V2Links.parse(l) }.getOrNull() }
                var done = 0
                progress.value = 0 to nodes.size
                for (batch in nodes.chunked(BATCH)) {
                    val result = lock.withLock { core.measure(batch) } ?: break
                    ensureActive()
                    V2Store.update(ctx) { it.copy(delays = it.delays + result) }
                    done += batch.size
                    progress.value = done to nodes.size
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Engine.log("V2Ray: test failed: ${e.message}")
            } finally {
                progress.value = null
            }
        }
    }

    fun stop() { job?.cancel() }

    /**
     * The automatic mode's own test while connecting: stops as soon as enough proxies answer.
     * When none answers (usually no internet) the earlier results are left alone.
     */
    suspend fun rescan(context: Context): Boolean {
        val ctx = context.applicationContext
        val core = V2rayCore(ctx)
        val nodes = V2Store.load(ctx).all.mapNotNull { l -> runCatching { l to V2Links.parse(l) }.getOrNull() }
        val results = HashMap<String, Int>()
        for (batch in nodes.chunked(BATCH)) {
            results += lock.withLock { core.measure(batch) } ?: break
            if (results.values.count { it >= 0 } >= V2Pick.SIZE) break
        }
        if (results.values.none { it >= 0 }) return false
        // Older "good" results of proxies not tested now are not to be trusted any more.
        V2Store.update(ctx) { s -> s.copy(delays = s.delays.filterValues { it < 0 } + results) }
        core.forgetSkipped()
        return true
    }
}
