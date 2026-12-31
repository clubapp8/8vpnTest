package app.vpn8

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The two Aether cores the app ships. The home screen switch picks which one runs. */

const val TOR_PORT = 1820
const val PSIPHON_PORT = 1821
const val DEFAULT_MAX_TRIES = 3
const val DEFAULT_RETRY_DELAY_MS = 1000

enum class Family { AETHER, PSIPHON, TOR, FIREFOX, WARP, OPENRUNG, LANTERN, V2RAY }

enum class Route(val family: Family) {
    AETHER(Family.AETHER),
    AETHER_PSIPHON(Family.AETHER),
    AETHER_TOR(Family.AETHER),
    /** Aether first, Firefox VPN as the exit: Mozilla is reached through Aether. */
    AETHER_FIREFOX(Family.AETHER),
    /** Aether first, then OpenRung: the broker and the relays are reached through Aether. */
    AETHER_OPENRUNG(Family.AETHER),
    PSIPHON_ONLY(Family.PSIPHON),
    PSIPHON_REVERSE(Family.PSIPHON),
    TOR_ONLY(Family.TOR),
    TOR_REVERSE(Family.TOR),
    /** Firefox VPN (Mozilla's servers): its own core, never chained with another one. */
    FIREFOX(Family.FIREFOX),
    /** WARP over MASQUE (warpcore): its own core, never chained. TCP only. */
    WARP(Family.WARP),
    /** OpenRung volunteer relays (orcore + sing-box) on their own. */
    OPENRUNG(Family.OPENRUNG),
    /** Lantern (lancore): its own core, never chained. */
    LANTERN(Family.LANTERN),
    /** The user's own V2Ray proxies (sing-box) on their own. */
    V2RAY(Family.V2RAY);

    val usesPsiphon get() = this == AETHER_PSIPHON || this == PSIPHON_ONLY || this == PSIPHON_REVERSE
    val usesFirefox get() = this == FIREFOX || this == AETHER_FIREFOX
    val usesWarp get() = this == WARP
    val usesOpenRung get() = this == OPENRUNG || this == AETHER_OPENRUNG
    val usesLantern get() = this == LANTERN
    val usesV2ray get() = this == V2RAY
    val usesTor get() = this == AETHER_TOR || this == TOR_ONLY || this == TOR_REVERSE
    val noWarp get() = this == PSIPHON_ONLY || this == TOR_ONLY
    val reverse get() = this == PSIPHON_REVERSE || this == TOR_REVERSE
    val slow get() = usesPsiphon || usesTor
}

enum class Protocol(val label: String) {
    MASQUE("MASQUE"),
    WIREGUARD("WireGuard"),
    GOOL("WARP-in-MASQUE (Gool)"),
    GOOL_CLASSIC("WARP-in-WARP (Gool classic)"),
    MIM("MASQUE-in-MASQUE")
}

data class Settings(
    val language: String = "en",
    val theme: String = "dark",
    val dynamicColor: Boolean = false,
    val vpnMode: Boolean = true,
    val tunEngine: String = "singbox", // "singbox" (sing-box + gVisor, default), "hev" (hev-socks5-tunnel), "hev-tcp" (hev, TCP only, names resolved remotely) or "tun2socks" (not built by default)
    val autoStart: Boolean = false,
    val keepAwake: Boolean = true,
    val route: Route = Route.AETHER,
    val protocol: Protocol = Protocol.MASQUE,
    val carrier: String = "h2", // MASQUE transport: HTTP/2 by default
    val scan: String = "turbo",
    val noize: String = "default",
    val quickReconnect: Boolean = true,
    val maxTries: Int = DEFAULT_MAX_TRIES,           // connection attempts before giving up
    val retryDelayMs: Int = DEFAULT_RETRY_DELAY_MS,  // pause between two attempts
    val pingFails: Int = 3,        // failed probes in a row before the link counts as dead
    val pingIntervalSec: Int = 5,  // seconds between two probes
    val tunMtu: Int = 1500,        // MTU of the local TUN device (not the tunnel MTU)
    val tcpBufferKb: Int = 256,    // TCP buffer of the TUN engine, in KB
    val freshAfterDrop: Boolean = true, // after a real drop, scan for a new gateway instead of reusing the last one
    val perf: String = "auto",     // Aether resource profile: auto | low | medium | high
    val extraArgs: String = "",    // extra Aether command line arguments, appended last
    val ipVersion: String = "4",
    val upstream: String = "",
    val endpoint: String = "",  // custom gateway ip:port (outer hop); empty = scan
    val endpoint2: String = "", // second hop (inner) for Gool / Gool classic / MASQUE-in-MASQUE
    val routeBlock: String = "",
    val routeDirect: String = "",
    val dns: String = "",
    val psiphonRegion: String = "",
    val psiphonMode: String = "auto",
    val torBridges: String = "auto",
    val torCustomBridges: String = "",
    val socksPort: Int = 1819,
    val httpEnabled: Boolean = false,
    val httpPort: Int = 1822,
    val socksShare: Boolean = false, // SOCKS5 listens on socksHost (hotspot / USB tethering) instead of 127.0.0.1 only
    val socksHost: String = "0.0.0.0",
    val httpShare: Boolean = false,  // HTTP proxy listens on httpHost instead of 127.0.0.1 only
    val httpHost: String = "0.0.0.0",
    val shareAll: Boolean = false,   // one address + port (SOCKS5 and HTTP together) carrying the final output of the current mode
    val shareAllHost: String = "0.0.0.0",
    val shareAllPort: Int = 1830,
    val splitMode: String = "off",
    val splitApps: Set<String> = emptySet(),
    // Firefox VPN
    val fxMode: String = "auto",       // "auto" (Mozilla's recommended server), "fast" (lowest delay) or "pick" (a country)
    val fxCountry: String = "",        // country code, used when fxMode is "pick"
    val fxTransport: String = "h2",    // "h2" (HTTP/2) or "h3" (HTTP/3, QUIC)
    val fxIpVersion: String = "auto",  // IP version used to reach Mozilla: auto, ipv4 or ipv6
    val fxFallback: Boolean = true,    // Firefox alone cannot reach Mozilla: try again through Aether
    val exitLoc: String = "",          // Aether --exit-loc: refuse a tunnel whose exit country is not wanted, e.g. "!IR" or "DE,NL". Empty = off
    val sniMode: String = "auto",      // MASQUE server name: "auto" (core picks the best), "base" (www.cloudflare.com) or "custom"
    val sniList: String = "chatgpt.com", // custom mode: any number of names, one per line (or comma separated)
    val fxPingFails: Int = 5,          // Firefox routes only: failed probes in a row before the link counts as dead
    val fxAlertPercent: Int = 90,      // alert when an account has used this share of its data (0 = alerts off)
    // Aether --handshake-via: what helps with the handshake: "off", "psiphon", "openrung", "lantern", "tor" or "firefox".
    val hvMode: String = "off",
    val hvRegion: String = "DE",       // Psiphon country of the helper
    val hvStopAfter: Boolean = false,  // stop a proxy helper once Aether is connected (not Psiphon, which Aether runs itself)
    val aetherVer: String = AETHER_250, // which Aether core runs: AETHER_250 (default) or AETHER_288
)

// Section resets (Settings screen): each one puts back only what its own section shows.

fun Settings.resetCore(): Settings {
    val d = Settings()
    return copy(
        protocol = d.protocol, carrier = d.carrier, sniMode = d.sniMode, sniList = d.sniList,
        scan = d.scan, noize = d.noize, ipVersion = d.ipVersion,
        quickReconnect = d.quickReconnect, freshAfterDrop = d.freshAfterDrop,
        maxTries = d.maxTries, retryDelayMs = d.retryDelayMs,
        pingFails = d.pingFails, pingIntervalSec = d.pingIntervalSec,
        endpoint = d.endpoint, endpoint2 = d.endpoint2, upstream = d.upstream,
        hvMode = d.hvMode, hvRegion = d.hvRegion, hvStopAfter = d.hvStopAfter,
        aetherVer = d.aetherVer,
    )
}

fun Settings.resetPsiphon(): Settings {
    val d = Settings()
    return copy(psiphonRegion = d.psiphonRegion, psiphonMode = d.psiphonMode)
}

/** The bridge lines the person typed are kept: they can be hard to get again. */
fun Settings.resetTor(): Settings = copy(torBridges = Settings().torBridges)

/** The account and the usage alert are not part of this section. */
fun Settings.resetFirefox(): Settings {
    val d = Settings()
    return copy(
        fxMode = d.fxMode, fxCountry = d.fxCountry, fxTransport = d.fxTransport,
        fxIpVersion = d.fxIpVersion, fxFallback = d.fxFallback, fxPingFails = d.fxPingFails,
    )
}

private fun Settings.fxModeLabel(): String = when (fxMode) {
    "fast" -> "Fast"
    "pick" -> fxCountry.trim().uppercase().ifEmpty { "Auto" }
    else -> "Auto"
}

/** Internal SOCKS5 port of Aether when it feeds another core (Aether → Firefox, Aether → OpenRung). Loopback only. */
const val AETHER_FX_PORT = 1823

/** SOCKS port of OpenRung, Lantern, Tor or Firefox VPN while it helps with the handshake of Aether 2. Loopback only. */
const val AETHER_HV_PORT = 1824

const val AETHER_250 = "2.5.0"
const val AETHER_288 = "2.8.8"

/** What the Firefox core's -country flag gets: "" = recommended, "fastest", or a country code. */
fun Settings.fxCountryArg(): String = when (fxMode) {
    "fast" -> "fastest"
    "pick" -> fxCountry.trim().uppercase().takeIf { it.length == 2 } ?: ""
    else -> ""
}


/** --handshake-via needs an HTTP/3 hop: MASQUE, Gool or MASQUE-in-MASQUE. */
val Settings.helperPossible: Boolean
    get() = route == Route.AETHER && aetherVer == AETHER_250 && // 2.8.8 has no --handshake-via
        (protocol == Protocol.MASQUE || protocol == Protocol.GOOL || protocol == Protocol.MIM)
val Settings.helperActive: Boolean get() = helperPossible && hvMode != "off"

/** Exit-country filter helpers (Aether --exit-loc): "!IR,RU" blocks those countries, "DE,NL" allows only those. */
object ExitLoc {
    private val re = Regex("^!?[A-Za-z]{2}(,[A-Za-z]{2})*$")
    fun clean(v: String): String? = v.replace(" ", "").uppercase().takeIf { re.matches(it) }
    fun valid(v: String) = v.isBlank() || clean(v) != null

    /** True = the listed countries are refused ("!IR"); false = only the listed countries are accepted ("DE,NL"). */
    fun isBlock(v: String) = v.trim().startsWith("!")
    fun codes(v: String): List<String> = (clean(v) ?: "").trimStart('!').split(',').filter { it.length == 2 }
    fun build(block: Boolean, codes: Collection<String>): String =
        if (codes.isEmpty()) "" else (if (block) "!" else "") + codes.joinToString(",")

    /** Every country the person can pick (ISO 3166 codes), sorted by display name in the app language. */
    fun allCodes(lang: String): List<String> =
        java.util.Locale.getISOCountries().sortedBy { PsiphonRegions.name(it, lang) }
}

/** Listen-address helpers for the proxy sharing options. */
object Hosts {
    fun valid(v: String): Boolean {
        val p = v.trim().split('.')
        return p.size == 4 && p.all { it.isNotEmpty() && it.length <= 3 && it.all(Char::isDigit) && it.toInt() <= 255 }
    }
    fun clean(v: String): String = if (valid(v)) v.trim() else "0.0.0.0"
}

fun Settings.socksBind(): String = if (socksShare) Hosts.clean(socksHost) else "127.0.0.1"
fun Settings.httpBind(): String = if (httpShare) Hosts.clean(httpHost) else "127.0.0.1"
/** The HTTP proxy runs when it is switched on for this phone, for other devices, or both: the two switches are independent. */
val Settings.httpActive: Boolean get() = httpEnabled || httpShare

/** Address this app itself uses to reach its own SOCKS5 listener. */
fun Settings.localHost(): String = socksBind().let { if (it == "0.0.0.0") "127.0.0.1" else it }

/** Set when a connection starts, so probes and the TUN engine talk to the address the core really bound. */
object LocalHost { @Volatile var host: String = "127.0.0.1" }

/** Custom gateway helpers. Aether wants `ip:port` (IPv6 as `[addr]:port`). */
object Endpoints {
    private val re = Regex("""^(\d{1,3}(\.\d{1,3}){3}|\[[0-9a-fA-F:.]+\]):(\d{1,5})$""")

    /** Returns the trimmed endpoint if it is a valid ip:port, else null. */
    fun clean(v: String): String? {
        val t = v.trim()
        val m = re.matchEntire(t) ?: return null
        val port = m.groupValues[3].toIntOrNull() ?: return null
        if (port !in 1..65535) return null
        if (!t.startsWith("[") && t.substringBefore(':').split('.').any { (it.toIntOrNull() ?: 256) > 255 }) return null
        return t
    }

    fun valid(v: String) = v.isBlank() || clean(v) != null
}


fun Settings.activeLabel(
    warpEngine: String = WarpStore.engine.value,
): String = when (route) {
    Route.AETHER -> protocol.label
    Route.AETHER_PSIPHON -> "${protocol.label} → Psiphon"
    Route.AETHER_TOR -> "${protocol.label} → Tor"
    Route.PSIPHON_ONLY -> "Psiphon only"
    Route.PSIPHON_REVERSE -> "Psiphon → Aether · MASQUE (HTTP/2)"
    Route.TOR_ONLY -> "Tor only"
    Route.TOR_REVERSE -> "Tor → Aether · MASQUE (HTTP/2)"
    Route.AETHER_FIREFOX -> "${protocol.label} → Firefox · " + fxModeLabel()
    Route.FIREFOX -> "Firefox VPN · " + fxModeLabel()
    Route.WARP -> if (warpEngine == "go") "WARP · MASQUE" else "WARP · Aether · MASQUE"
    Route.OPENRUNG -> "OpenRung"
    Route.LANTERN -> "Lantern"
    Route.V2RAY -> "V2Ray"
    Route.AETHER_OPENRUNG -> "${protocol.label} → OpenRung"
}

object SettingsStore {
    private lateinit var prefs: SharedPreferences
    private val _flow = MutableStateFlow(Settings())
    val flow: StateFlow<Settings> = _flow
    val current: Settings get() = _flow.value

    fun init(ctx: Context) {
        if (::prefs.isInitialized) return
        prefs = ctx.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
        _flow.value = load()
        val schema = prefs.getInt("schema", 0)
        if (schema < 5) {
            // One-time reset of the defaults: Aether + WireGuard first, MASQUE over HTTP/2,
            // quick reconnect on, and hev as the TUN engine.
            val d = Settings()
            val next = _flow.value.copy(
                route = d.route, protocol = d.protocol, carrier = d.carrier,
                quickReconnect = d.quickReconnect, tunEngine = d.tunEngine,
            )
            _flow.value = next
            save(next)
            prefs.edit().putInt("schema", 5).apply()
        }
        if (prefs.getInt("schema", 0) < 6) {
            // Base engine is hev again; tun2socks stays selectable in Settings.
            val next = _flow.value.copy(tunEngine = Settings().tunEngine)
            _flow.value = next
            save(next)
            prefs.edit().putInt("schema", 6).apply()
        }
        if (prefs.getInt("schema", 0) < 8) {
            // One-time tuning reset for weak / unstable networks. Language, theme, ports and
            // split-tunnel apps are kept; everything that shapes the connection is reset.
            val d = Settings()
            val next = _flow.value.copy(
                route = d.route, protocol = d.protocol, carrier = d.carrier,
                scan = d.scan, noize = d.noize, ipVersion = d.ipVersion,
                quickReconnect = d.quickReconnect, freshAfterDrop = d.freshAfterDrop,
                maxTries = d.maxTries, retryDelayMs = d.retryDelayMs,
                pingFails = d.pingFails, pingIntervalSec = d.pingIntervalSec,
                sniMode = d.sniMode, sniList = d.sniList,
                tunEngine = d.tunEngine, tunMtu = d.tunMtu, tcpBufferKb = d.tcpBufferKb,
                perf = d.perf, dns = d.dns, endpoint = d.endpoint, endpoint2 = d.endpoint2,
                extraArgs = d.extraArgs,
            )
            _flow.value = next
            save(next)
            prefs.edit().putInt("schema", 8).apply()
        }
        if (prefs.getInt("schema", 0) < 9) {
            // The default TUN engine is tun2socks (the same data path FCAE VPN uses), with an
            // automatic fallback to hev when it cannot start.
            val next = _flow.value.copy(tunEngine = Settings().tunEngine)
            _flow.value = next
            save(next)
            prefs.edit().putInt("schema", 9).apply()
        }
        if (prefs.getInt("schema", 0) < 10) {
            // Failed probes in a row before the link counts as dead: 4 -> 3. Connection attempts: 5 -> 3.
            val next = _flow.value.copy(pingFails = Settings().pingFails, maxTries = Settings().maxTries)
            _flow.value = next
            save(next)
            prefs.edit().putInt("schema", 10).apply()
        }
        if (prefs.getInt("schema", 0) < 11) {
            // The default TUN engine is now sing-box (falls back to hev when its library is missing).
            val next = _flow.value.copy(tunEngine = Settings().tunEngine)
            _flow.value = next
            save(next)
            prefs.edit().putInt("schema", 11).apply()
        }
        if (prefs.getInt("schema", 0) < 12) {
            // The MASQUE server name now defaults to custom with chatgpt.com (auto could pick a name that
            // the network cuts after the test). Only the old default (auto) is moved; a name the person
            // chose themselves (base, or a custom list) stays.
            val cur = _flow.value
            if (cur.sniMode == "auto") {
                val d = Settings()
                val next = cur.copy(sniMode = d.sniMode, sniList = d.sniList)
                _flow.value = next
                save(next)
            }
            prefs.edit().putInt("schema", 12).apply()
        }
        if (prefs.getInt("schema", 0) < 13) {
            prefs.edit().putInt("schema", 13).apply()
        }
        if (prefs.getInt("schema", 0) < 14) {
            // www.cloudflare.com is no longer in the default custom list. Only the untouched list that
            // had it as its 4th name is shortened; a list the person edited stays as it is.
            val cur = _flow.value
            if (cur.sniMode == "custom" && Sni.names(cur.sniList) == listOf("chatgpt.com", "discord.com", "spotify.com", "www.cloudflare.com")) {
                val next = cur.copy(sniList = Settings().sniList)
                _flow.value = next
                save(next)
            }
            prefs.edit().putInt("schema", 14).apply()
        }
        if (prefs.getInt("schema", 0) < 15) {
            // The custom SNI list is now only chatgpt.com.
            val cur = _flow.value
            if (cur.sniMode == "custom") {
                val next = cur.copy(sniList = Settings().sniList)
                _flow.value = next
                save(next)
            }
            prefs.edit().putInt("schema", 15).apply()
        }
        if (prefs.getInt("schema", 0) < 16) {
            // Same reset again (in case the previous build already ran step 15): custom SNI = chatgpt.com only.
            val cur = _flow.value
            if (cur.sniMode == "custom") {
                val next = cur.copy(sniList = Settings().sniList)
                _flow.value = next
                save(next)
            }
            prefs.edit().putInt("schema", 16).apply()
        }
        if (prefs.getInt("schema", 0) < 17) {
            // 8.9: the MASQUE server name is back to auto (the 8.9 core tests several names and keeps the
            // best one, so networks that cut chatgpt.com still connect). Only the old default (custom with
            // chatgpt.com alone) is moved; base, or a custom list the person made, stays.
            val cur = _flow.value
            if (cur.sniMode == "custom" && Sni.names(cur.sniList) == listOf("chatgpt.com")) {
                val next = cur.copy(sniMode = Settings().sniMode)
                _flow.value = next
                save(next)
            }
            prefs.edit().putInt("schema", 17).apply()
        }
        if (prefs.getInt("schema", 0) < 18) {
            // Every install and every update puts the MASQUE server name on auto, whatever it was before
            // (custom list or base). The custom list text is kept, so choosing custom again still shows it.
            val cur = _flow.value
            if (cur.sniMode != "auto") {
                val next = cur.copy(sniMode = "auto")
                _flow.value = next
                save(next)
            }
            prefs.edit().putInt("schema", 18).apply()
        }
        if (prefs.getInt("schema", 0) < 19) {
            // 8.10: every install and every update starts from the base mode: MASQUE over HTTP/2 with the
            // server name on auto. The "SNI custom" button on the main screen switches it to custom by hand
            // (for Wi-Fi / ADSL lines where only a custom name connects).
            // The custom list is set back to chatgpt.com alone: with more names ADSL lines no longer connect.
            val cur = _flow.value
            val next = cur.copy(protocol = Protocol.MASQUE, carrier = "h2", sniMode = "auto", sniList = Settings().sniList)
            if (next != cur) {
                _flow.value = next
                save(next)
            }
            prefs.edit().putInt("schema", 19).apply()
        }
        if (prefs.getInt("schema", 0) < 20) {
            // HTTP/3 mostly fails in Iran: put every install and update back on HTTP/2 once.
            val cur = _flow.value
            if (cur.carrier != "h2") {
                val next = cur.copy(carrier = "h2")
                _flow.value = next
                save(next)
            }
            prefs.edit().putInt("schema", 20).apply()
        }
    }

    /** Reads the preferences again, after a backup wrote them. */
    fun reload() {
        _flow.value = sanitize(load())
    }

    fun update(f: (Settings) -> Settings) {
        val next = sanitize(f(_flow.value))
        _flow.value = next
        save(next)
    }

    private fun sanitize(s: Settings): Settings {
        val socks = if (s.socksPort in 1024..65535 && s.socksPort != TOR_PORT && s.socksPort != PSIPHON_PORT && s.socksPort != AETHER_FX_PORT && s.socksPort != AETHER_HV_PORT) s.socksPort else 1819
        var http = if (s.httpPort in 1024..65535 && s.httpPort != TOR_PORT && s.httpPort != PSIPHON_PORT) s.httpPort else 1822
        if (http == socks) http = if (socks == 1822) 1824 else 1822
        var all = if (s.shareAllPort in 1024..65535 && s.shareAllPort != TOR_PORT && s.shareAllPort != PSIPHON_PORT) s.shareAllPort else 1830
        if (all == socks || all == http) all = listOf(1830, 1831, 1832, 1833).first { it != socks && it != http }
        return s.copy(socksPort = socks, httpPort = http, shareAllPort = all)
    }

    private fun load(): Settings {
        val d = Settings()
        fun str(k: String, def: String) = prefs.getString(k, def) ?: def
        return Settings(
            language = str("language", d.language),
            theme = str("theme", d.theme),
            dynamicColor = prefs.getBoolean("dynamicColor", d.dynamicColor),
            vpnMode = prefs.getBoolean("vpnMode", d.vpnMode),
            tunEngine = str("tunEngine", d.tunEngine).let { if (it == "tun2socks") "singbox" else it }.takeIf { it == "singbox" || it == "hev" || it == "hev-tcp" } ?: d.tunEngine,
            autoStart = prefs.getBoolean("autoStart", d.autoStart),
            keepAwake = prefs.getBoolean("keepAwake", d.keepAwake),
            route = Route.values().firstOrNull { it.name == prefs.getString("route", null) } ?: d.route,
            protocol = Protocol.values().firstOrNull { it.name == prefs.getString("protocol", null) } ?: d.protocol,
            carrier = str("carrier", d.carrier),
            scan = str("scan", d.scan),
            noize = str("noize", d.noize),
            quickReconnect = prefs.getBoolean("quickReconnect", d.quickReconnect),
            maxTries = prefs.getInt("maxTries", d.maxTries),
            retryDelayMs = prefs.getInt("retryDelayMs", d.retryDelayMs),
            pingFails = prefs.getInt("pingFails", d.pingFails),
            pingIntervalSec = prefs.getInt("pingIntervalSec", d.pingIntervalSec),
            tunMtu = prefs.getInt("tunMtu", d.tunMtu),
            tcpBufferKb = prefs.getInt("tcpBufferKb", d.tcpBufferKb),
            freshAfterDrop = prefs.getBoolean("freshAfterDrop", d.freshAfterDrop),
            perf = str("perf", d.perf).takeIf { it in setOf("auto", "low", "medium", "high") } ?: d.perf,
            extraArgs = str("extraArgs", d.extraArgs),
            ipVersion = str("ipVersion", d.ipVersion),
            upstream = str("upstream", d.upstream),
            endpoint = str("endpoint", d.endpoint),
            endpoint2 = str("endpoint2", d.endpoint2),
            routeBlock = str("routeBlock", d.routeBlock),
            routeDirect = str("routeDirect", d.routeDirect),
            dns = str("dns", d.dns),
            psiphonRegion = str("psiphonRegion", d.psiphonRegion),
            psiphonMode = str("psiphonMode", d.psiphonMode),
            torBridges = str("torBridges", d.torBridges),
            torCustomBridges = str("torCustomBridges", d.torCustomBridges),
            socksPort = prefs.getInt("socksPort", d.socksPort),
            httpEnabled = prefs.getBoolean("httpEnabled", d.httpEnabled),
            httpPort = prefs.getInt("httpPort", d.httpPort),
            socksShare = prefs.getBoolean("socksShare", prefs.getBoolean("lanShare", d.socksShare)),
            socksHost = str("socksHost", d.socksHost),
            httpShare = prefs.getBoolean("httpShare", prefs.getBoolean("lanShare", d.httpShare)),
            httpHost = str("httpHost", d.httpHost),
            shareAll = prefs.getBoolean("shareAll", d.shareAll),
            shareAllHost = str("shareAllHost", d.shareAllHost),
            shareAllPort = prefs.getInt("shareAllPort", d.shareAllPort),
            splitMode = str("splitMode", d.splitMode),
            splitApps = prefs.getStringSet("splitApps", emptySet()) ?: emptySet(),
            fxMode = str("fxMode", d.fxMode).takeIf { it in setOf("auto", "fast", "pick") } ?: d.fxMode,
            fxCountry = str("fxCountry", d.fxCountry),
            fxTransport = str("fxTransport", d.fxTransport).takeIf { it == "h2" || it == "h3" } ?: d.fxTransport,
            fxFallback = prefs.getBoolean("fxFallback", d.fxFallback),
            fxPingFails = prefs.getInt("fxPingFails", d.fxPingFails),
            exitLoc = str("exitLoc", d.exitLoc),
            sniMode = str("sniMode", d.sniMode).takeIf { it == "auto" || it == "base" || it == "custom" } ?: d.sniMode,
            sniList = str("sniList", d.sniList),
            aetherVer = str("aetherVer", d.aetherVer).takeIf { it == AETHER_250 || it == AETHER_288 } ?: d.aetherVer,
            fxIpVersion = str("fxIpVersion", d.fxIpVersion).takeIf { it in setOf("auto", "ipv4", "ipv6") } ?: d.fxIpVersion,
            hvMode = str("hvMode", d.hvMode).takeIf { it in setOf("off", "psiphon", "openrung", "lantern", "tor", "firefox", "v2ray") } ?: d.hvMode,
            hvRegion = str("hvRegion", d.hvRegion).takeIf { it.length == 2 } ?: d.hvRegion,
            hvStopAfter = prefs.getBoolean("hvStopAfter", d.hvStopAfter),
            fxAlertPercent = prefs.getInt("fxAlertPercent", d.fxAlertPercent).coerceIn(0, 100),
        )
    }

    private fun save(s: Settings) {
        prefs.edit()
            .putString("language", s.language).putString("theme", s.theme)
            .putBoolean("dynamicColor", s.dynamicColor).putBoolean("vpnMode", s.vpnMode)
            .putString("tunEngine", s.tunEngine)
            .putBoolean("autoStart", s.autoStart).putBoolean("keepAwake", s.keepAwake)
            .putString("route", s.route.name).putString("protocol", s.protocol.name)
            .putString("carrier", s.carrier).putString("scan", s.scan).putString("noize", s.noize)
            .putBoolean("quickReconnect", s.quickReconnect).putString("ipVersion", s.ipVersion)
            .putInt("maxTries", s.maxTries).putInt("retryDelayMs", s.retryDelayMs)
            .putInt("pingFails", s.pingFails).putInt("pingIntervalSec", s.pingIntervalSec)
            .putInt("tunMtu", s.tunMtu).putInt("tcpBufferKb", s.tcpBufferKb)
            .putBoolean("freshAfterDrop", s.freshAfterDrop).putString("perf", s.perf).putString("extraArgs", s.extraArgs)
            .putString("upstream", s.upstream).putString("endpoint", s.endpoint).putString("endpoint2", s.endpoint2)
            .putString("routeBlock", s.routeBlock)
            .putString("routeDirect", s.routeDirect).putString("dns", s.dns)
            .putString("psiphonRegion", s.psiphonRegion).putString("psiphonMode", s.psiphonMode)
            .putString("torBridges", s.torBridges).putString("torCustomBridges", s.torCustomBridges).putInt("socksPort", s.socksPort)
            .putBoolean("httpEnabled", s.httpEnabled).putInt("httpPort", s.httpPort)
            .putBoolean("socksShare", s.socksShare).putString("socksHost", s.socksHost)
            .putBoolean("httpShare", s.httpShare).putString("httpHost", s.httpHost)
            .putBoolean("shareAll", s.shareAll).putString("shareAllHost", s.shareAllHost).putInt("shareAllPort", s.shareAllPort)
            .putString("splitMode", s.splitMode).putStringSet("splitApps", HashSet(s.splitApps))
            .putString("fxMode", s.fxMode).putString("fxCountry", s.fxCountry)
            .putString("fxTransport", s.fxTransport).putString("fxIpVersion", s.fxIpVersion).putBoolean("fxFallback", s.fxFallback).putInt("fxPingFails", s.fxPingFails)
            .putString("exitLoc", s.exitLoc)
            .putString("sniMode", s.sniMode).putString("sniList", s.sniList)
            .putString("aetherVer", s.aetherVer)
            .putInt("fxAlertPercent", s.fxAlertPercent)
            .putString("hvMode", s.hvMode).putString("hvRegion", s.hvRegion)
            .putBoolean("hvStopAfter", s.hvStopAfter)
            .apply()
    }
}

// Values typed in Settings are kept as typed (so the field is not rewritten while the user types);
// they are clamped to a safe range only where they are used.
fun Settings.tries() = maxTries.coerceIn(1, 999)
fun Settings.retryMs(): Long = retryDelayMs.coerceIn(100, 60_000).toLong()
// Firefox routes have their own limit (Settings -> Firefox VPN); every other route uses pingFails.
fun Settings.pingLimit() = (if (route.usesFirefox) fxPingFails else pingFails).coerceIn(1, 20)
fun Settings.pingEverySec() = pingIntervalSec.coerceIn(1, 60)
fun Settings.mtu() = tunMtu.coerceIn(1280, 9000)
fun Settings.tcpKb() = tcpBufferKb.coerceIn(16, 4096)


/** Custom Tor bridge lines typed or pasted by the user (obfs4 and webtunnel work; the app ships lyrebird only). */
object TorBridges {
    private val supported = setOf("obfs4", "webtunnel")

    /** Cleans the text: one bridge per line, blank lines and # comments dropped, a leading "Bridge " removed. */
    fun lines(text: String): List<String> = text.lines()
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("#") }
        .map { it.replace(Regex("^bridge\\s+", RegexOption.IGNORE_CASE), "").trim() }
        .filter { it.isNotEmpty() }

    /** The transport word of a line, or "" for a plain bridge (IP:port ...). */
    fun transport(line: String): String {
        val first = line.substringBefore(' ').lowercase()
        return if (first.isNotEmpty() && !first[0].isDigit() && first[0] != '[') first else ""
    }

    /** True when the app can run this bridge: plain, obfs4 or webtunnel. */
    fun usable(line: String): Boolean = transport(line).let { it.isEmpty() || it in supported }

    /** The file content in torrc shape (each line starts with "Bridge "), only usable lines. */
    fun fileText(text: String): String = lines(text).filter { usable(it) }.joinToString("\n") { "Bridge $it" }
}
