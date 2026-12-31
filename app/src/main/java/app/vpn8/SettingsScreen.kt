package app.vpn8

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.File

private fun up(f: (Settings) -> Settings) = SettingsStore.update(f)

/** Set before opening Settings to land on one section: it opens and scrolls into view (read once). */
object SettingsJump {
    @Volatile var section: String? = null
}

/** Wraps one section, so that it scrolls into view when Settings was opened for it ([jump]). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun JumpTarget(id: String, jump: String, content: @Composable () -> Unit) {
    val view = remember { BringIntoViewRequester() }
    LaunchedEffect(Unit) {
        if (jump == id) {
            kotlinx.coroutines.delay(250) // let the section open first
            view.bringIntoView()
        }
    }
    Column(Modifier.bringIntoViewRequester(view)) { content() }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SettingsScreen(
    back: () -> Unit,
    openLogs: () -> Unit,
    openAbout: () -> Unit,
    openSplit: () -> Unit,
    openFxAccount: () -> Unit,
    onLanguageChanged: () -> Unit,
) {
    val ctx = LocalContext.current
    val s by SettingsStore.flow.collectAsStateWithLifecycle()
    val st by Engine.status.collectAsStateWithLifecycle()
    var confirmClear by remember { mutableStateOf(false) }
    var regionDialog by remember { mutableStateOf(false) }
    // One section open at a time; tap the header again to close it.
    val jump: String = rememberSaveable { (SettingsJump.section ?: "").also { SettingsJump.section = null } }
    var open by rememberSaveable { mutableStateOf<String?>(jump.ifEmpty { null }) }
    fun toggle(id: String) { open = if (open == id) null else id }
    val idle = st.phase == Phase.IDLE
    val backup = rememberAppBackup()

    Page(stringResource(R.string.settings), back, actions = {
        IconBtn(Ico.LOGS, openLogs)
        IconBtn(Ico.INFO, openAbout)
    }) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Banner(stringResource(R.string.restart_note))

            // ---- General
            CollapsibleGroup(
                stringResource(R.string.sec_general), open == "general", { toggle("general") },
                subtitle = stringResource(if (s.vpnMode) R.string.mode_vpn else R.string.mode_proxy) + "  ·  " +
                    (if (s.language == "fa") "فارسی" else "English")
            ) {
                Field(stringResource(R.string.language)) {
                    Chips(listOf("en" to "English", "fa" to "فارسی"), s.language) { v ->
                        if (v != s.language) { up { it.copy(language = v) }; onLanguageChanged() }
                    }
                }
                Field(stringResource(R.string.theme)) {
                    Chips(
                        listOf("system" to stringResource(R.string.theme_system), "dark" to stringResource(R.string.theme_dark), "light" to stringResource(R.string.theme_light)),
                        s.theme
                    ) { v -> up { it.copy(theme = v) } }
                }
                if (Build.VERSION.SDK_INT >= 31) SwitchRow(stringResource(R.string.dynamic_color), s.dynamicColor) { v -> up { it.copy(dynamicColor = v) } }
                Field(stringResource(R.string.default_mode)) {
                    Chips(listOf(true to stringResource(R.string.mode_vpn), false to stringResource(R.string.mode_proxy)), s.vpnMode, enabled = idle) { v -> up { it.copy(vpnMode = v) } }
                    if (!idle) Hint(stringResource(R.string.locked_hint))
                }
                Field(stringResource(R.string.tun_engine)) {
                    Chips(listOf("singbox" to "sing-box", "hev" to "hev-socks5-tunnel", "hev-tcp" to "hev (TCP only)"), s.tunEngine) { v -> up { it.copy(tunEngine = v) } }
                }
                SwitchRow(stringResource(R.string.auto_start), s.autoStart) { v -> up { it.copy(autoStart = v) } }
                ActionRow(Ico.BOLT, stringResource(R.string.tile_add)) {
                    if (Build.VERSION.SDK_INT >= 33) {
                        val sb = ctx.getSystemService(android.app.StatusBarManager::class.java)
                        sb.requestAddTileService(
                            android.content.ComponentName(ctx, QsTile::class.java),
                            ctx.getString(R.string.app_name),
                            android.graphics.drawable.Icon.createWithResource(ctx, R.drawable.ic_stat),
                            ctx.mainExecutor
                        ) { }
                    } else {
                        Toast.makeText(ctx, ctx.getString(R.string.tile_add_hint), Toast.LENGTH_LONG).show()
                    }
                }
                SwitchRow(stringResource(R.string.keep_awake), s.keepAwake) { v -> up { it.copy(keepAwake = v) } }
                val batteryOk = ctx.getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)
                ActionRow(Ico.BOLT, stringResource(if (batteryOk) R.string.battery_row_ok else R.string.battery_row_ask)) {
                    if (batteryOk) {
                        Toast.makeText(ctx, ctx.getString(R.string.battery_already), Toast.LENGTH_SHORT).show()
                    } else {
                        runCatching {
                            ctx.startActivity(
                                android.content.Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    }
                }
            }

            // ---- Split tunneling (its own section)
            CollapsibleGroup(
                stringResource(R.string.sec_split), open == "split", { toggle("split") },
                subtitle = when (s.splitMode) {
                    "include" -> stringResource(R.string.split_include) + "  ·  " + stringResource(R.string.split_summary, s.splitApps.size)
                    "exclude" -> stringResource(R.string.split_exclude) + "  ·  " + stringResource(R.string.split_summary, s.splitApps.size)
                    else -> stringResource(R.string.split_off)
                }
            ) {
                Field(stringResource(R.string.split_tunnel)) {
                    Chips(
                        listOf("off" to stringResource(R.string.split_off), "include" to stringResource(R.string.split_include), "exclude" to stringResource(R.string.split_exclude)),
                        s.splitMode
                    ) { v -> up { it.copy(splitMode = v) } }
                }
                if (s.splitMode != "off") {
                    ActionRow(Ico.SETTINGS, stringResource(R.string.split_summary, s.splitApps.size), onClick = openSplit)
                }
                if (!s.vpnMode) Hint(stringResource(R.string.split_vpn_only))
            }

            // ---- Core and protocol
            JumpTarget("core", jump) {
                val warpEngine by WarpStore.engine.collectAsStateWithLifecycle()
                CollapsibleGroup(
                    stringResource(R.string.sec_core), open == "core", { toggle("core") },
                    subtitle = s.activeLabel(warpEngine)
                ) {
                    // Aether core version, the same choice as on Home; locked while connected.
                    Field(stringResource(R.string.core_version)) {
                        Chips(listOf(AETHER_250 to "Aether $AETHER_250", AETHER_288 to "Aether $AETHER_288"), s.aetherVer, idle) { v -> up { it.copy(aetherVer = v) } }
                        if (!idle) Hint(stringResource(R.string.locked_hint))
                    }
                    if (s.aetherVer == AETHER_288) Hint(stringResource(R.string.aether288_hint))
                    Field(stringResource(R.string.protocol)) {
                        Chips(Protocol.values().map { it to it.label }, s.protocol) { v -> up { it.copy(protocol = v) } }
                    }
                    // Handshake helper, locked while connected like on Home.
                    if (s.helperPossible) HelperFields(s, idle, openFxAccount)
                    if (s.helperActive) Text(stringResource(R.string.helper_no_transport), style = MaterialTheme.typography.bodySmall)
                    // The helper always uses HTTP/3, so there is no transport to choose with it.
                    if (!s.helperActive) Field(stringResource(R.string.transport)) {
                        Chips(listOf("h3" to "HTTP/3 (QUIC)", "h2" to "HTTP/2 (TCP)"), s.carrier) { v -> up { it.copy(carrier = v) } }
                    }
                    if (s.protocol == Protocol.MASQUE || s.protocol == Protocol.GOOL || s.protocol == Protocol.MIM) {
                        Field(stringResource(R.string.sni_mode)) {
                            Chips(
                                listOf("auto" to stringResource(R.string.sni_auto), "base" to stringResource(R.string.sni_base), "custom" to stringResource(R.string.sni_custom)),
                                s.sniMode
                            ) { v -> up { it.copy(sniMode = v) } }
                        }
                        when (s.sniMode) {
                            "custom" -> {
                                val bad = Sni.invalid(s.sniList)
                                val good = Sni.names(s.sniList)
                                TextRow(
                                    stringResource(R.string.sni_list), s.sniList, stringResource(R.string.sni_list_hint),
                                    singleLine = false, isError = bad.isNotEmpty() || good.isEmpty(),
                                    minHeight = 110.dp, maxHeight = 220.dp
                                ) { v -> up { it.copy(sniList = v) } }
                                when {
                                    good.isEmpty() -> Hint(stringResource(R.string.sni_empty), error = true)
                                    bad.isNotEmpty() -> Hint(stringResource(R.string.sni_invalid, bad.joinToString(", ")), error = true)
                                    good.size == 1 -> Hint(stringResource(R.string.sni_one_note))
                                    else -> Hint(stringResource(R.string.sni_many_note, good.size))
                                }
                            }
                            "base" -> Hint(stringResource(R.string.sni_base_note))
                            else -> Hint(stringResource(R.string.sni_auto_note))
                        }
                    }
                    Field(stringResource(R.string.scan_level)) {
                        Chips(listOf("turbo", "balanced", "thorough", "verified", "ironclad").map { it to it }, s.scan) { v -> up { it.copy(scan = v) } }
                    }
                    Field(stringResource(R.string.noize)) {
                        Chips(
                            listOf("default" to stringResource(R.string.noize_default)) + listOf("off", "light", "firewall", "balanced", "gfw", "aggressive").map { it to it },
                            s.noize
                        ) { v -> up { it.copy(noize = v) } }
                    }
                    Field(stringResource(R.string.ip_version)) {
                        Chips(listOf("4" to "IPv4", "6" to "IPv6", "dual" to "IPv4 + IPv6"), s.ipVersion) { v -> up { it.copy(ipVersion = v) } }
                    }
                    SwitchRow(stringResource(R.string.quick_reconnect), s.quickReconnect) { v -> up { it.copy(quickReconnect = v) } }
                    SwitchRow(stringResource(R.string.fresh_after_drop), s.freshAfterDrop) { v -> up { it.copy(freshAfterDrop = v) } }
                    NumberRow(stringResource(R.string.max_tries), s.maxTries) { v -> up { it.copy(maxTries = v) } }
                    NumberRow(stringResource(R.string.retry_delay), s.retryDelayMs) { v -> up { it.copy(retryDelayMs = v) } }
                    NumberRow(stringResource(R.string.ping_fails), s.pingFails) { v -> up { it.copy(pingFails = v) } }
                    NumberRow(stringResource(R.string.ping_interval), s.pingIntervalSec) { v -> up { it.copy(pingIntervalSec = v) } }
                    TextRow(
                        stringResource(if (s.protocol == Protocol.GOOL || s.protocol == Protocol.GOOL_CLASSIC || s.protocol == Protocol.MIM) R.string.endpoint_outer else R.string.endpoint),
                        s.endpoint, stringResource(R.string.endpoint_hint), isError = !Endpoints.valid(s.endpoint)
                    ) { v -> up { it.copy(endpoint = v.trim()) } }
                    if (s.protocol == Protocol.GOOL || s.protocol == Protocol.GOOL_CLASSIC || s.protocol == Protocol.MIM) {
                        TextRow(stringResource(R.string.endpoint_inner), s.endpoint2, stringResource(R.string.endpoint_hint), isError = !Endpoints.valid(s.endpoint2)) { v -> up { it.copy(endpoint2 = v.trim()) } }
                    }
                    if (!Endpoints.valid(s.endpoint) || !Endpoints.valid(s.endpoint2)) {
                        Hint(stringResource(R.string.endpoint_invalid), error = true)
                    } else {
                        Hint(stringResource(R.string.endpoint_note))
                    }
                    TextRow(stringResource(R.string.upstream), s.upstream, stringResource(R.string.upstream_hint)) { v -> up { it.copy(upstream = v) } }
                    ResetButton(stringResource(R.string.core_reset)) { up { it.resetCore() } }
                }
            }

            // ---- Routing
            CollapsibleGroup(stringResource(R.string.sec_routing), open == "routing", { toggle("routing") }) {
                TextRow(stringResource(R.string.route_block), s.routeBlock, stringResource(R.string.route_hint)) { v -> up { it.copy(routeBlock = v) } }
                TextRow(stringResource(R.string.route_direct), s.routeDirect, stringResource(R.string.route_hint)) { v -> up { it.copy(routeDirect = v) } }
                TextRow(stringResource(R.string.dns), s.dns, stringResource(R.string.dns_hint)) { v -> up { it.copy(dns = v) } }
            }

            // ---- Firefox VPN
            JumpTarget("firefox", jump) {
                CollapsibleGroup(
                    stringResource(R.string.sec_firefox), open == "firefox", { toggle("firefox") },
                    subtitle = Route.FIREFOX.let { s.copy(route = it).activeLabel() }
                ) {
                    FxAccountRow(openFxAccount)
                    FxServerFields(s, idle)
                    Field(stringResource(R.string.fx_transport)) {
                        Chips(listOf("h2" to "HTTP/2 (TCP)", "h3" to "HTTP/3 (QUIC)"), s.fxTransport, idle) { v -> up { it.copy(fxTransport = v) } }
                    }
                    Field(stringResource(R.string.ip_version)) {
                        Chips(listOf("auto" to "Auto", "ipv4" to "IPv4", "ipv6" to "IPv6"), s.fxIpVersion, idle) { v -> up { it.copy(fxIpVersion = v) } }
                    }
                    NumberRow(stringResource(R.string.fx_ping_fails), s.fxPingFails) { v -> up { it.copy(fxPingFails = v) } }
                    SwitchRow(stringResource(R.string.fx_fallback), s.fxFallback) { v -> up { it.copy(fxFallback = v) } }
                    Hint(stringResource(R.string.fx_fallback_note))
                    Hint(stringResource(R.string.fx_core_credit))
                    if (!idle) Hint(stringResource(R.string.locked_hint))
                    Hint(stringResource(R.string.fx_http_note))
                    ResetButton(stringResource(R.string.firefox_reset), enabled = idle) { up { it.resetFirefox() } }
                }
            }

            // ---- WARP
            JumpTarget("warp", jump) {
                CollapsibleGroup(stringResource(R.string.core_warp), open == "warp", { toggle("warp") }) {
                    val warpDevice by WarpStore.registered.collectAsStateWithLifecycle()
                    val warpEngine by WarpStore.engine.collectAsStateWithLifecycle()
                    if (warpEngine == "go" && !warpDevice) WarpNoIdentityCard()
                    WarpPanel(idle)
                    ResetButton(stringResource(R.string.warp_settings_reset), stringResource(R.string.warp_settings_reset_note), enabled = idle) { WarpStore.resetSettings() }
                    if (!idle) Hint(stringResource(R.string.locked_hint))
                }
            }

            // ---- OpenRung
            JumpTarget("openrung", jump) {
                CollapsibleGroup(stringResource(R.string.core_openrung), open == "openrung", { toggle("openrung") }) {
                    OpenRungPanel()
                }
            }

            // ---- Lantern
            JumpTarget("lantern", jump) {
                CollapsibleGroup(stringResource(R.string.core_lantern), open == "lantern", { toggle("lantern") }) {
                    // The Lantern route and the handshake helper are set up separately.
                    var profile by rememberSaveable { mutableStateOf(LanternProfile.MAIN) }
                    Segmented(
                        listOf(LanternProfile.MAIN to "Lantern", LanternProfile.HANDSHAKE to stringResource(R.string.lantern_tab_handshake)),
                        profile, true,
                    ) { profile = it }
                    // Everything below starts over when the tab changes, so nothing typed or read is carried across.
                    key(profile) {
                        val handshake = profile == LanternProfile.HANDSHAKE
                        val inUse = if (handshake) s.helperActive && s.hvMode == "lantern" else s.route.usesLantern
                        if (handshake) Hint(stringResource(R.string.lantern_handshake_hint))
                        LanternAccountPanel(idle, profile)
                        LanternUsageBar(profile)
                        LanternLocationButton(enabled = st.phase != Phase.STOPPING, idle = idle, inPanel = true, profile = profile) {
                            if (!idle && inUse) TunnelService.selectLantern(ctx)
                        }
                        LanternPanel(profile, enabled = st.phase != Phase.STOPPING) {
                            // Another route that is running must not be restarted for this.
                            if (!idle && inUse) TunnelService.relocate(ctx)
                        }
                        LanternRecreateButton(idle, profile)
                    }
                }
            }

            // ---- Psiphon
            JumpTarget("psiphon", jump) {
                CollapsibleGroup(stringResource(R.string.sec_psiphon), open == "psiphon", { toggle("psiphon") }) {
                    RegionButton(s, true) { regionDialog = true }
                    Field(stringResource(R.string.psiphon_mode)) {
                        Chips(listOf("auto" to "Auto", "cdn" to "CDN"), s.psiphonMode) { v -> up { it.copy(psiphonMode = v) } }
                    }
                    ResetButton(stringResource(R.string.psiphon_reset)) { up { it.resetPsiphon() } }
                }
            }

            // ---- Tor
            JumpTarget("tor", jump) {
                CollapsibleGroup(
                    stringResource(R.string.sec_tor), open == "tor", { toggle("tor") },
                    subtitle = stringResource(R.string.bridges) + ": " + when (s.torBridges) {
                        "always" -> stringResource(R.string.bridges_always)
                        "never" -> stringResource(R.string.bridges_never)
                        "custom" -> stringResource(R.string.bridges_custom)
                        else -> stringResource(R.string.bridges_auto)
                    }
                ) {
                    Field(stringResource(R.string.bridges)) {
                        Chips(
                            listOf(
                                "auto" to stringResource(R.string.bridges_auto), "always" to stringResource(R.string.bridges_always),
                                "never" to stringResource(R.string.bridges_never), "custom" to stringResource(R.string.bridges_custom)
                            ),
                            s.torBridges
                        ) { v -> up { it.copy(torBridges = v) } }
                    }
                    if (s.torBridges == "custom") BridgeEditor(s)
                    ResetButton(stringResource(R.string.tor_reset), stringResource(R.string.tor_reset_note)) { up { it.resetTor() } }
                }
            }

            // ---- Share SOCKS5 / HTTP: ports, sharing and the addresses you can connect to
            val exitPort = ArgBuilder.exitPort(s)
            val socksAll = Hosts.clean(s.socksHost) == "0.0.0.0"
            val httpAll = Hosts.clean(s.httpHost) == "0.0.0.0"
            // Local addresses only work when the proxy listens on this phone's loopback (not shared) or on every network.
            val socksLocalOk = !s.socksShare || socksAll
            val httpLocalOk = s.httpEnabled && (!s.httpShare || httpAll)
            CollapsibleGroup(
                stringResource(R.string.sec_share), open == "share", { toggle("share") },
                subtitle = (if (socksLocalOk) stringResource(R.string.proxy_info, "127.0.0.1:$exitPort") else "SOCKS5") +
                    if (s.httpActive) "  ·  " + stringResource(R.string.http_info, "127.0.0.1:${s.httpPort}") else ""
            ) {
                // Every address and port, live: shown as soon as sharing is switched on, before any device connects
                ShareBox(s, st.phase)

                // One address + port for SOCKS5 and HTTP that always carries the final output of the current mode
                SwitchRow(stringResource(R.string.share_all), s.shareAll) { v ->
                    up { it.copy(shareAll = v) }
                    if (st.phase != Phase.IDLE) TunnelService.applyShare(ctx)
                }
                if (s.shareAll) {
                    PortRow(
                        stringResource(R.string.share_all_port), s.shareAllPort, s.socksPort, stringResource(R.string.port_invalid),
                        otherPort2 = if (s.httpActive) s.httpPort else -1
                    ) { v -> up { it.copy(shareAllPort = v) } }
                    TextRow(stringResource(R.string.share_all_addr), s.shareAllHost, "0.0.0.0", isError = !Hosts.valid(s.shareAllHost)) { v -> up { it.copy(shareAllHost = v.trim()) } }
                    if (!Hosts.valid(s.shareAllHost)) Hint(stringResource(R.string.addr_invalid), error = true)
                    Hint(stringResource(R.string.share_all_note))
                }

                // SOCKS5 (always running: the app itself uses it)
                PortRow(stringResource(R.string.socks_port), s.socksPort, if (s.httpActive) s.httpPort else -1, stringResource(R.string.port_invalid), otherPort2 = if (s.shareAll) s.shareAllPort else -1) { v -> up { it.copy(socksPort = v) } }
                SwitchRow(stringResource(R.string.socks_share), s.socksShare) { v -> up { it.copy(socksShare = v) } }
                if (s.socksShare) {
                    TextRow(stringResource(R.string.socks_addr), s.socksHost, "0.0.0.0", isError = !Hosts.valid(s.socksHost)) { v -> up { it.copy(socksHost = v.trim()) } }
                    if (!Hosts.valid(s.socksHost)) Hint(stringResource(R.string.addr_invalid), error = true)
                }

                // HTTP proxy: "this phone" and "other devices" are two separate switches
                SwitchRow(stringResource(R.string.http_proxy), s.httpEnabled) { v -> up { it.copy(httpEnabled = v) } }
                SwitchRow(stringResource(R.string.http_share), s.httpShare) { v -> up { it.copy(httpShare = v) } }
                if (s.httpActive) {
                    PortRow(stringResource(R.string.http_port), s.httpPort, s.socksPort, stringResource(R.string.port_invalid), otherPort2 = if (s.shareAll) s.shareAllPort else -1) { v -> up { it.copy(httpPort = v) } }
                }
                if (s.httpShare) {
                    TextRow(stringResource(R.string.http_addr), s.httpHost, "0.0.0.0", isError = !Hosts.valid(s.httpHost)) { v -> up { it.copy(httpHost = v.trim()) } }
                    if (!Hosts.valid(s.httpHost)) Hint(stringResource(R.string.addr_invalid), error = true)
                }

                if (s.socksShare || s.httpShare || s.shareAll) {
                    Hint(stringResource(R.string.lan_howto))
                    Hint(stringResource(R.string.lan_warn), error = true)
                }
                Hint(stringResource(R.string.ports_note))
            }

            // ---- Advanced
            // ---- Backup of Firefox accounts and V2Ray proxies
            CollapsibleGroup(stringResource(R.string.sec_backup), open == "backup", { toggle("backup") }, subtitle = stringResource(R.string.settings) + "  ·  Firefox  ·  V2Ray") {
                Hint(stringResource(R.string.sec_backup_note))
                ActionRow(Ico.UP, stringResource(R.string.app_backup_save)) { backup.save() }
                ActionRow(Ico.DOWN, stringResource(R.string.app_backup_restore)) { backup.restore() }
            }

            CollapsibleGroup(stringResource(R.string.sec_advanced), open == "advanced", { toggle("advanced") }) {
                Field(stringResource(R.string.perf_profile)) {
                    Chips(listOf("auto" to "Auto", "low" to "Low", "medium" to "Medium", "high" to "High"), s.perf) { v -> up { it.copy(perf = v) } }
                }
                TextRow(stringResource(R.string.extra_args), s.extraArgs, stringResource(R.string.extra_args_hint)) { v -> up { it.copy(extraArgs = v) } }
                NumberRow(stringResource(R.string.tun_mtu), s.tunMtu) { v -> up { it.copy(tunMtu = v) } }
                NumberRow(stringResource(R.string.tcp_buffer), s.tcpBufferKb) { v -> up { it.copy(tcpBufferKb = v) } }
                Hint(stringResource(R.string.tunnel_note))
                ActionRow(Ico.LOGS, stringResource(R.string.open_logs), onClick = openLogs)
            }

            // ---- Clear cache (its own section)
            CollapsibleGroup(
                stringResource(R.string.sec_cache), open == "cache", { toggle("cache") },
                subtitle = stringResource(R.string.clear_cache), danger = true
            ) {
                Hint(stringResource(R.string.clear_cache_warn))
                ActionRow(Ico.TRASH, stringResource(R.string.clear_cache), enabled = idle, danger = true) { confirmClear = true }
                if (!idle) Hint(stringResource(R.string.locked_hint))
            }
            Spacer(Modifier.height(32.dp))
        }
    }

    if (regionDialog) RegionDialog(s.psiphonRegion, onPick = { cc -> up { it.copy(psiphonRegion = cc) }; regionDialog = false }) { regionDialog = false }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            shape = RoundedCornerShape(28.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text(stringResource(R.string.clear_cache), fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.clear_cache_warn)) },
            confirmButton = {
                TextButton(onClick = {
                    File(ctx.filesDir, "aether").deleteRecursively()
                    File(ctx.filesDir, "aether288").deleteRecursively()
                    ctx.cacheDir.deleteRecursively()
                    confirmClear = false
                    Toast.makeText(ctx, R.string.cleared, Toast.LENGTH_SHORT).show()
                }) { Text(stringResource(R.string.confirm)) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.cancel)) } }
        )
    }
}


/** A section's reset button; it asks first, because typed values are lost. */
@Composable
private fun ResetButton(label: String, note: String = "", enabled: Boolean = true, onReset: () -> Unit) {
    val ctx = LocalContext.current
    var ask by remember { mutableStateOf(false) }
    TextButton(enabled = enabled, onClick = { ask = true }) { Text(label) }
    if (ask) {
        AlertDialog(
            onDismissRequest = { ask = false },
            shape = RoundedCornerShape(28.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text(label, fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.reset_section_warn) + if (note.isEmpty()) "" else "\n\n$note") },
            confirmButton = {
                TextButton(enabled = enabled, onClick = {
                    onReset()
                    ask = false
                    Toast.makeText(ctx, R.string.reset_done, Toast.LENGTH_SHORT).show()
                }) { Text(stringResource(R.string.confirm)) }
            },
            dismissButton = { TextButton(onClick = { ask = false }) { Text(stringResource(R.string.cancel)) } }
        )
    }
}


/** One eye-catching box holding every address and port; tap a line to copy its host:port. */
@Composable
fun AddrBox(ctx: Context, title: String, lines: List<Pair<String, String>>, status: String) {
    val c = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(18.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape)
            .background(Brush.linearGradient(listOf(c.primary.copy(alpha = 0.30f), c.tertiary.copy(alpha = 0.24f))))
            .border(1.5.dp, c.primary, shape).padding(14.dp),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp)
    ) {
        Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = c.primary)
        for ((label, addr) in lines) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.surface.copy(alpha = 0.55f))
                    .clickable {
                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("proxy", addr))
                        Toast.makeText(ctx, ctx.getString(R.string.copied_addr, addr), Toast.LENGTH_SHORT).show()
                    }.padding(horizontal = 12.dp, vertical = 9.dp)
            ) {
                Text(label, style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant)
                Text(addr, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = c.onSurface)
            }
        }
        Text(status, style = MaterialTheme.typography.bodySmall, color = c.onSurface)
    }
}


/**
 * The box with every address you can use for SOCKS5 / HTTP: this phone, and other devices over the
 * hotspot / USB / Wi-Fi. It refreshes every 2 s, so the hotspot address appears the moment you turn the
 * hotspot on, and it already shows the ports while nothing is connected. Used in Settings and on Home.
 */
@Composable
fun ShareBox(s: Settings, phase: Phase) {
    val ctx = LocalContext.current
    val exitPort = ArgBuilder.exitPort(s)
    val httpPortEff = if (s.route.usesFirefox || s.route.usesOpenRung || s.route.usesLantern || s.route.usesV2ray) exitPort else s.httpPort
    val socksAll = Hosts.clean(s.socksHost) == "0.0.0.0"
    val httpAll = Hosts.clean(s.httpHost) == "0.0.0.0"
    val socksLocalOk = !s.socksShare || socksAll
    val httpLocalOk = s.httpEnabled && (!s.httpShare || httpAll)
    val lan by produceState(initialValue = LanShare.addresses()) {
        while (true) {
            delay(2000)
            value = withContext(Dispatchers.IO) { LanShare.addresses() }
        }
    }
    val socksT = if (s.socksShare) LanShare.targets(Hosts.clean(s.socksHost), lan) else emptyList()
    val httpT = if (s.httpShare) LanShare.targets(Hosts.clean(s.httpHost), lan) else emptyList()
    // No hotspot / tethering address yet: show the ports on the usual default addresses instead of an empty box.
    val allAll = Hosts.clean(s.shareAllHost) == "0.0.0.0"
    val allT = if (s.shareAll) LanShare.targets(Hosts.clean(s.shareAllHost), lan) else emptyList()
    val noIpYet = (s.socksShare && socksAll && socksT.isEmpty()) || (s.httpShare && httpAll && httpT.isEmpty()) ||
        (s.shareAll && allAll && allT.isEmpty())
    val guess = stringResource(R.string.addr_guess)

    val lines = buildList {
        // The one shared address: SOCKS5 and HTTP on the same port, carrying the final output of the current mode
        if (s.shareAll) {
            if (allAll || Hosts.clean(s.shareAllHost) == "127.0.0.1") add(stringResource(R.string.addr_all_local) to "127.0.0.1:${s.shareAllPort}")
            for (a in allT) add(stringResource(R.string.addr_all_lan, LanShare.kind(a.iface)) to "${a.ip}:${s.shareAllPort}")
            if (allAll && allT.isEmpty()) {
                for (g in LanShare.guesses) add(stringResource(R.string.addr_all_lan, LanShare.kind(g.iface)) + " · " + guess to "${g.ip}:${s.shareAllPort}")
            }
        }
        if (socksLocalOk) add(stringResource(R.string.addr_socks_local) to "127.0.0.1:$exitPort")
        if (httpLocalOk) add(stringResource(R.string.addr_http_local) to "127.0.0.1:${httpPortEff}")
        for (a in socksT) add(stringResource(R.string.addr_socks_lan, LanShare.kind(a.iface)) to "${a.ip}:$exitPort")
        for (a in httpT) add(stringResource(R.string.addr_http_lan, LanShare.kind(a.iface)) to "${a.ip}:${httpPortEff}")
        if (s.socksShare && socksAll && socksT.isEmpty()) {
            for (g in LanShare.guesses) add(stringResource(R.string.addr_socks_lan, LanShare.kind(g.iface)) + " · " + guess to "${g.ip}:$exitPort")
        }
        if (s.httpShare && httpAll && httpT.isEmpty()) {
            for (g in LanShare.guesses) add(stringResource(R.string.addr_http_lan, LanShare.kind(g.iface)) + " · " + guess to "${g.ip}:${httpPortEff}")
        }
    }
    AddrBox(
        ctx, stringResource(R.string.share_current_title), lines,
        stringResource(if (phase == Phase.CONNECTED) R.string.share_active else R.string.share_inactive)
    )
    if (noIpYet) Hint(stringResource(R.string.lan_no_ip))
}

/** Opens the Tor Project's Telegram bot that hands out bridges (the Telegram app if installed, else the web link). */
fun openBridgeBot(ctx: Context) {
    val flags = android.content.Intent.FLAG_ACTIVITY_NEW_TASK
    val tg = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("tg://resolve?domain=GetBridgesBot")).addFlags(flags)
    val web = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://t.me/GetBridgesBot")).addFlags(flags)
    try {
        ctx.startActivity(tg)
    } catch (_: Exception) {
        try { ctx.startActivity(web) } catch (_: Exception) {
            Toast.makeText(ctx, ctx.getString(R.string.bridge_bot_failed), Toast.LENGTH_LONG).show()
        }
    }
}

/**
 * Custom Tor bridges: the text box, a button that opens the Telegram bot to get bridges, and a button that
 * pastes what you copied there. Used in Settings and on the Home screen.
 */
@Composable
fun BridgeEditor(s: Settings, enabled: Boolean = true) {
    val ctx = LocalContext.current
    val all = TorBridges.lines(s.torCustomBridges)
    val bad = all.filterNot { TorBridges.usable(it) }
    TextRow(
        stringResource(R.string.bridges_custom_title), s.torCustomBridges,
        stringResource(R.string.bridges_custom_hint), singleLine = false, isError = bad.isNotEmpty() || all.isEmpty(),
        minHeight = 120.dp, maxHeight = 200.dp
    ) { v -> if (enabled) up { it.copy(torCustomBridges = v) } }
    androidx.compose.foundation.layout.Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
        TonalPill(Ico.SEND, stringResource(R.string.bridge_get_bot), enabled = true) { openBridgeBot(ctx) }
        TonalPill(Ico.PASTE, "", enabled = enabled) {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = cm.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty()
            val add = TorBridges.lines(clip)
            if (add.isEmpty()) {
                Toast.makeText(ctx, ctx.getString(R.string.bridge_paste_empty), Toast.LENGTH_SHORT).show()
            } else {
                val merged = (TorBridges.lines(s.torCustomBridges) + add).distinct().joinToString("\n")
                up { it.copy(torCustomBridges = merged) }
                Toast.makeText(ctx, ctx.getString(R.string.bridge_pasted, add.size), Toast.LENGTH_SHORT).show()
            }
        }
    }
    when {
        all.isEmpty() -> Hint(stringResource(R.string.bridges_custom_empty), error = true)
        bad.isNotEmpty() -> Hint(stringResource(R.string.bridges_custom_unsupported, bad.size, bad.map { TorBridges.transport(it) }.distinct().joinToString(", ")), error = true)
        else -> Hint(stringResource(R.string.bridges_custom_count, all.size))
    }
    Hint(stringResource(R.string.bridges_custom_note))
}
