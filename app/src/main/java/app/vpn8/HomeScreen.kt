@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.vpn8

import android.app.Activity
import android.net.VpnService
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun up(f: (Settings) -> Settings) = SettingsStore.update(f)


private fun fmtRate(b: Long): String = when {
    b < 0 -> "—"
    b >= 1_048_576 -> String.format(Locale.US, "%.1f MB/s", b / 1_048_576.0)
    b >= 1024 -> String.format(Locale.US, "%.0f KB/s", b / 1024.0)
    else -> "$b B/s"
}

/** Core tabs of the home screen. */
private enum class HomeTab(val family: Family) {
    AETHER(Family.AETHER), PSIPHON(Family.PSIPHON), TOR(Family.TOR),
    FIREFOX(Family.FIREFOX), OPENRUNG(Family.OPENRUNG), LANTERN(Family.LANTERN), WARP(Family.WARP), V2RAY(Family.V2RAY)
}

/** The version written under the Aether tab: the core that is picked. */
private fun tabVersions(s: Settings) = mapOf(HomeTab.AETHER to "v${s.aetherVer}")

private fun homeTab(family: Family): HomeTab = HomeTab.values().first { it.family == family }

@Composable
fun HomeScreen(openSettings: () -> Unit, openLogs: () -> Unit, openFxAccount: () -> Unit) {
    val ctx = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val s by SettingsStore.flow.collectAsStateWithLifecycle()
    val st by Engine.status.collectAsStateWithLifecycle()
    val ping by Engine.pingMs.collectAsStateWithLifecycle()
    val rx by Engine.rxBps.collectAsStateWithLifecycle()
    val tx by Engine.txBps.collectAsStateWithLifecycle()
    val exit by Engine.exitInfo.collectAsStateWithLifecycle()
    val exitCc by Engine.exitCountry.collectAsStateWithLifecycle()
    val speed by Engine.speedBps.collectAsStateWithLifecycle()
    val logs by Engine.logs.collectAsStateWithLifecycle()

    val idle = st.phase == Phase.IDLE
    val scope = rememberCoroutineScope()
    val paused by Engine.paused.collectAsStateWithLifecycle()
    var testing by remember { mutableStateOf(false) }
    val fxHas by Fx.hasAccount.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { Fx.refresh(ctx) }
    val warpDevice by WarpStore.registered.collectAsStateWithLifecycle()
    val warpEngine by WarpStore.engine.collectAsStateWithLifecycle()
    val warpReady = warpDevice || warpEngine != "go" // Aether registers its own device

    // The result goes into the Ping box of the stats card above; no separate text next to the button.
    fun runPing() {
        if (testing || st.phase != Phase.CONNECTED) return
        testing = true
        val port = ArgBuilder.exitPort(s)
        scope.launch {
            val ms: Long? = withContext(Dispatchers.IO) {
                Socks.httpGet(port, "cp.cloudflare.com", "/generate_204", 8000)?.first
            }
            if (ms != null) Engine.pingMs.value = ms.toInt()
            testing = false
        }
    }
    val vpnLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) TunnelService.start(ctx)
    }

    fun toggle() {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        if (idle && s.route.usesFirefox && !fxHas) {
            // Firefox VPN needs a Firefox Account: send the person to sign in or create one.
            openFxAccount()
        } else if (idle && s.route.usesWarp && !warpReady) {
            // WARP needs a registered device: make it right here, then the next tap connects.
            scope.launch { WarpStore.register() }
        } else if (idle) {
            val i = if (s.vpnMode) VpnService.prepare(ctx) else null
            if (i != null) vpnLauncher.launch(i) else TunnelService.start(ctx)
        } else if (st.phase != Phase.STOPPING) {
            TunnelService.stop(ctx)
        }
    }

    fun switchTo(route: Route) {
        val i = if (s.vpnMode) VpnService.prepare(ctx) else null
        if (i != null) {
            // The launcher starts the service, which reads the saved route.
            up { it.copy(route = route) }
            vpnLauncher.launch(i)
        } else {
            TunnelService.switchTo(ctx, route)
        }
    }

    val c = MaterialTheme.colorScheme
    val x = LocalExtra.current
    val title = when (st.phase) {
        Phase.IDLE -> R.string.disconnected
        Phase.CONNECTING -> R.string.connecting
        Phase.CONNECTED -> if (paused) R.string.vpn_paused else R.string.connected
        Phase.RECONNECTING -> R.string.reconnecting
        Phase.STOPPING -> R.string.stopping
    }
    val statusColor = when (st.phase) {
        Phase.CONNECTED -> if (paused) x.busy else x.a
        Phase.IDLE -> c.onSurfaceVariant
        else -> x.busy
    }
    val live = st.phase == Phase.CONNECTED

    var panelOpen by remember { mutableStateOf(false) }
    // Connected: the core tabs are locked, but the Firefox tab still opens the account button.
    var fxPeek by remember { mutableStateOf(false) }
    LaunchedEffect(idle) { if (idle) fxPeek = false }
    val panelShown = panelOpen && idle

    Column(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // ---- Top bar
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            LogoMark(36.dp)
            Spacer(Modifier.width(10.dp))
            Text(
                stringResource(R.string.app_name), Modifier.weight(1f),
                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold
            )
            // "One address for everything" on / off; applied to a running connection without dropping it.
            IconBtn(Ico.BROADCAST, {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                val on = !s.shareAll
                up { it.copy(shareAll = on) }
                if (!idle) TunnelService.applyShare(ctx)
                val msg = if (!on) R.string.share_toast_off else if (idle) R.string.share_toast_on_idle else R.string.share_toast_on
                android.widget.Toast.makeText(ctx, ctx.getString(msg), android.widget.Toast.LENGTH_SHORT).show()
            }, active = s.shareAll)
            Spacer(Modifier.width(8.dp))
            IconBtn(Ico.LOGS, openLogs)
            Spacer(Modifier.width(8.dp))
            IconBtn(Ico.SETTINGS, openSettings)
        }

        // ---- Hero: connect button + status
        Spacer(Modifier.height(8.dp))
        ConnectButton(st.phase, ::toggle, 158.dp)
        Spacer(Modifier.height(4.dp))
        Row(
            Modifier.clip(RoundedCornerShape(50)).background(statusColor.copy(alpha = 0.12f)).padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(statusColor))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = statusColor)
            // Country flag of the exit IP, shown next to "Connected" (like the Windows app).
            val flagCc = if (live && !paused) exitCc ?: s.psiphonRegion.takeIf { s.route.usesPsiphon && it.length == 2 } else null
            if (live && !paused && s.route.family == Family.TOR) {
                // Tor: the exit changes all the time, so show the same "auto" globe as the region picker.
                Spacer(Modifier.width(8.dp))
                Text("\uD83C\uDF10", style = MaterialTheme.typography.titleMedium)
            } else if (flagCc != null) {
                Spacer(Modifier.width(8.dp))
                CountryFlag(flagCc)
            }
        }
        Spacer(Modifier.height(8.dp))
        val showAttempt = st.phase == Phase.RECONNECTING || (st.phase == Phase.CONNECTING && st.attempt > 1)
        if (showAttempt) {
            Text(stringResource(R.string.attempt_of, st.attempt, s.tries()), style = MaterialTheme.typography.bodySmall, color = x.busy)
        } else if (idle && st.error != null) {
            Text(st.error!!, style = MaterialTheme.typography.bodySmall, color = c.error, textAlign = TextAlign.Center)
        } else if (idle) {
            Text(stringResource(R.string.tap_to_connect), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
        } else if (live && paused) {
            Text(stringResource(R.string.paused_hint), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant, textAlign = TextAlign.Center)
        } else if (live) {
            Text(
                s.activeLabel() + (exit?.let { "  ·  $it" } ?: ""),
                style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant, textAlign = TextAlign.Center
            )
        }
        val fxQuota by Engine.fxQuota.collectAsStateWithLifecycle()
        if (live && s.route.usesFirefox && fxQuota != null) {
            Text(
                stringResource(R.string.fx_data_left, fxQuota!!), style = MaterialTheme.typography.bodySmall,
                color = c.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp)
            )
        }
        val reason by Engine.lastReason.collectAsStateWithLifecycle()
        reason?.let {
            Text(
                stringResource(R.string.last_drop, it), style = MaterialTheme.typography.bodySmall,
                color = c.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp)
            )
        }

        // The "choose location" button under the connect button: Psiphon and Firefox, like OpenRung below.
        if (s.route.usesPsiphon) {
            Spacer(Modifier.height(10.dp))
            PsiphonLocationPill(s, enabled = st.phase != Phase.STOPPING) {
                if (!idle) TunnelService.relocate(ctx)
            }
        }
        if (s.route.usesFirefox) {
            Spacer(Modifier.height(10.dp))
            FxLocationPill(s, enabled = st.phase != Phase.STOPPING, hasAccount = fxHas, openAccount = openFxAccount) {
                if (!idle) TunnelService.relocate(ctx)
            }
        }

        if (s.route.usesOpenRung) {
            Spacer(Modifier.height(10.dp))
            OpenRungLocationButton(enabled = st.phase != Phase.STOPPING) {
                if (!idle) TunnelService.relocate(ctx)
            }
        }

        // The helper's location can be changed here while connected; Aether then starts again.
        if (s.helperActive && !idle) {
            Spacer(Modifier.height(10.dp))
            HelperLocation(s, enabled = st.phase != Phase.STOPPING, idle = false, inPanel = false) { mode ->
                if (mode == "lantern") TunnelService.selectLantern(ctx) else TunnelService.relocate(ctx)
            }
        }

        if (s.route.usesV2ray) {
            Spacer(Modifier.height(10.dp))
            var page by remember { mutableStateOf(false) }
            var before by remember { mutableStateOf("") }
            V2rayPill(enabled = st.phase != Phase.STOPPING) {
                before = V2Store.load(ctx).selected
                page = true
            }
            if (page) V2rayPage {
                page = false
                // Another choice while connected: start again with it.
                if (!idle && V2Store.load(ctx).selected != before) TunnelService.relocate(ctx)
            }
        }

        if (s.route.usesLantern) {
            Spacer(Modifier.height(10.dp))
            LanternLocationButton(enabled = st.phase != Phase.STOPPING, idle = idle) {
                if (!idle) TunnelService.selectLantern(ctx)
            }
            LanternUsageBar()
            LanternSwitchButtons(enabled = st.phase != Phase.STOPPING) { switchTo(it) }
        }

        // ---- Stats
        Spacer(Modifier.height(18.dp))
        AppCard {
            Row(Modifier.padding(horizontal = 6.dp, vertical = 16.dp)) {
                Stat(Ico.BOLT, stringResource(R.string.ping), ping?.let { stringResource(R.string.ms_fmt, it) } ?: "—", Modifier.weight(1f))
                Stat(Ico.DOWN, stringResource(R.string.download), if (s.vpnMode && live) fmtRate(rx) else "—", Modifier.weight(1f))
                Stat(Ico.UP, stringResource(R.string.upload), if (s.vpnMode && live) fmtRate(tx) else "—", Modifier.weight(1f))
                Stat(Ico.GLOBE, stringResource(R.string.link_speed), if (live) speed?.let { fmtRate(it) } ?: "…" else "—", Modifier.weight(1f))
            }
        }
        if (!s.vpnMode) {
            Spacer(Modifier.height(10.dp))
            AppCard {
                Text(
                    stringResource(R.string.proxy_info, "127.0.0.1:${s.socksPort}") +
                        if (s.httpActive) "   " + stringResource(R.string.http_info, "127.0.0.1:${if (s.route.usesFirefox || s.route.usesOpenRung || s.route.usesLantern || s.route.usesV2ray) s.socksPort else s.httpPort}") else "",
                    modifier = Modifier.padding(14.dp), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace
                )
            }
        }

        // ---- Actions: only while connected, so there are no dead buttons
        if (live) {
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TonalPill(Ico.BOLT, if (testing) stringResource(R.string.ping_testing) else stringResource(R.string.ping_test), enabled = !testing && !paused) { runPing() }
                // Start / Stop: Stop switches the VPN interface off but keeps the core running,
                // so Start brings the VPN back at once (handy for banking apps that dislike VPNs).
                if (s.vpnMode) {
                    TonalPill(
                        if (paused) Ico.PLAY else Ico.PAUSE,
                        stringResource(if (paused) R.string.vpn_start else R.string.vpn_stop),
                        danger = !paused
                    ) {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        if (paused) TunnelService.resume(ctx) else TunnelService.pause(ctx)
                    }
                }
                if (s.route.family == Family.AETHER) {
                    TonalPill(Ico.REFRESH, stringResource(R.string.rescan)) { TunnelService.rescan(ctx) }
                }
            }
        }

        // ---- Firefox needs an account: say so, with the sign-up links
        if (s.route.usesFirefox && !fxHas) {
            Spacer(Modifier.height(14.dp))
            FxNoAccountCard(openFxAccount)
        }

        // ---- WARP needs a registered device: say so, with a button that makes it
        if (s.route.usesWarp && !warpReady) {
            Spacer(Modifier.height(14.dp))
            WarpNoIdentityCard()
        }

        // ---- Connection setup: mode, core, collapsible options
        Spacer(Modifier.height(14.dp))
        AppCard(Modifier.animateContentSize()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // Two rows of cores: the first ones, then the added ones below them.
                val selectedFamily = if (!idle && fxPeek) Family.FIREFOX else s.route.family
                val currentTab = homeTab(s.route.family)
                val selectedTab = homeTab(selectedFamily)
                // While connected only two tabs work: Firefox (shows the account button) and the
                // tab that is connected right now (leaves the Firefox view again).
                val stillEnabled = setOf(HomeTab.FIREFOX, currentTab)
                val pickTab: (HomeTab) -> Unit = { tab ->
                    val fam = tab.family
                    if (!idle) {
                        if (tab == HomeTab.FIREFOX && s.route.family != Family.FIREFOX) fxPeek = !fxPeek
                        else if (tab == currentTab) fxPeek = false
                    } else up {
                        val route = if (it.route.family == fam) it.route else when (fam) { Family.AETHER -> Route.AETHER; Family.PSIPHON -> Route.PSIPHON_ONLY; Family.TOR -> Route.TOR_ONLY; Family.FIREFOX -> Route.FIREFOX; Family.WARP -> Route.WARP; Family.OPENRUNG -> Route.OPENRUNG; Family.LANTERN -> Route.LANTERN; Family.V2RAY -> Route.V2RAY }
                        it.copy(route = route)
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Segmented(
                        listOf(
                            HomeTab.AETHER to stringResource(R.string.core_aether),
                            HomeTab.PSIPHON to stringResource(R.string.core_psiphon),
                            HomeTab.TOR to stringResource(R.string.core_tor),
                            HomeTab.WARP to stringResource(R.string.core_warp)
                        ),
                        selectedTab, idle, stillEnabled, tabVersions(s), pickTab
                    )
                    Segmented(
                        listOf(
                            HomeTab.FIREFOX to stringResource(R.string.core_firefox),
                            HomeTab.OPENRUNG to stringResource(R.string.core_openrung),
                            HomeTab.LANTERN to stringResource(R.string.core_lantern),
                            HomeTab.V2RAY to stringResource(R.string.core_v2ray)
                        ),
                        selectedTab, idle, stillEnabled, tabVersions(s), pickTab
                    )
                }
                // Collected here so the summary follows a change of the WARP choices at once.
                val summary = s.activeLabel(warpEngine)
                val chevron by animateFloatAsState(if (panelShown) 180f else 0f, label = "chev")
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.surfaceContainerHigh)
                        .clickable(enabled = idle) { panelOpen = !panelOpen }.padding(horizontal = 14.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        summary, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    if (!idle) Icon8(Ico.LOCK, c.onSurfaceVariant, 18.dp)
                    else Icon8(Ico.CHEVRON, c.onSurfaceVariant, 20.dp, Modifier.rotate(chevron))
                }
                if (!idle) Hint(stringResource(R.string.locked_hint))
                if (s.route.family == Family.AETHER) {
                    Hint(stringResource(R.string.aether_version_line, "Aether ${s.aetherVer}"))
                }
                // Not on plain Aether (Route.AETHER): there the filter has no effect, so the switch is hidden. Same for Aether → OpenRung (the exit is the relay).
                if (s.route.family == Family.AETHER && s.route != Route.AETHER && !s.route.usesOpenRung) ExitFilterQuick(s, idle)
                // Connected: the options above are locked, but adding a Firefox account must stay possible
                // (Mozilla is filtered on many networks, so the account is made while another core is on).
                // It shows when Firefox is the route, or when the person taps the Firefox tab.
                if (!idle && (s.route.usesFirefox || fxPeek)) FxAccountRow(openFxAccount)
                if (panelShown) {
                    Column(Modifier.padding(horizontal = 2.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        FamilyPanel(s.route.family, s, idle, openFxAccount, openSettings)
                    }
                }
            }
        }

        if (logs.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            AppCard(Modifier.clip(RoundedCornerShape(22.dp)).clickable(onClick = openLogs)) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                    logs.takeLast(2).forEach {
                        Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = c.onSurfaceVariant)
                    }
                }
            }
        }
        // Addresses for other devices (hotspot / USB / Wi-Fi), shown as soon as sharing is on, at the bottom under the log
        if (s.socksShare || s.httpShare || s.shareAll) {
            Spacer(Modifier.height(12.dp))
            ShareBox(s, st.phase)
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun Stat(ico: Ico, label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Icon8(ico, LocalExtra.current.a, 18.dp)
        Spacer(Modifier.height(8.dp))
        Text(
            value, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, textAlign = TextAlign.Center,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(2.dp))
        Text(
            label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun FamilyPanel(fam: Family, s: Settings, enabled: Boolean, openFxAccount: () -> Unit, openSettings: () -> Unit) {
    var regionDialog by remember { mutableStateOf(false) }
    when (fam) {
        Family.AETHER -> {
            // Core version, above SNI custom. Each version keeps its own account and caches.
            Field(stringResource(R.string.core_version)) {
                Chips(listOf(AETHER_250 to "Aether $AETHER_250", AETHER_288 to "Aether $AETHER_288"), s.aetherVer, enabled) { v -> up { it.copy(aetherVer = v) } }
            }
            if (s.aetherVer == AETHER_288) Hint(stringResource(R.string.aether288_hint))
            // SNI custom, above Route: on = the MASQUE handshake uses the names below (default chatgpt.com).
            // Gool is included: its outer hop is MASQUE.
            if (s.protocol == Protocol.MASQUE || s.protocol == Protocol.GOOL || s.protocol == Protocol.MIM) SniCustomQuick(s, enabled)
            Field(stringResource(R.string.route)) {
                Chips(
                    listOf(Route.AETHER to "Aether", Route.AETHER_PSIPHON to "Aether → Psiphon", Route.AETHER_TOR to "Aether → Tor", Route.AETHER_FIREFOX to "Aether → Firefox", Route.AETHER_OPENRUNG to "Aether → OpenRung"),
                    s.route, enabled
                ) { v -> up { it.copy(route = v) } }
            }
            // The Psiphon region belongs to the route choice, so it opens right under it.
            if (s.route == Route.AETHER_PSIPHON) RegionButton(s, enabled) { regionDialog = true }
            if (s.route == Route.AETHER_TOR) TorBridgePanel(s, enabled)
            // OpenRung as the exit: its location row opens right under the route, like the Psiphon region.
            if (s.route == Route.AETHER_OPENRUNG) {
                OpenRungLocationButton(enabled = enabled, inPanel = true) {}
                Text(stringResource(R.string.openrung_via_aether_hint), style = MaterialTheme.typography.bodySmall)
            }
            // Firefox as the exit: the server choice (Auto / Fast / a country) and the account.
            if (s.route == Route.AETHER_FIREFOX) {
                FxServerFields(s, enabled)
                FxAccountRow(openFxAccount)
            }
            Field(stringResource(R.string.protocol)) {
                Chips(Protocol.values().map { it to it.label }, s.protocol, enabled) { v -> up { it.copy(protocol = v) } }
            }
            // Something that helps with the handshake.
            if (s.helperPossible) HelperFields(s, enabled, openFxAccount)
            if (s.helperActive) Text(stringResource(R.string.helper_no_transport), style = MaterialTheme.typography.bodySmall)
            if ((s.protocol == Protocol.MASQUE || s.protocol == Protocol.MIM || s.protocol == Protocol.GOOL) && !s.helperActive) {
                Field(stringResource(R.string.transport)) {
                    Chips(listOf("h3" to "HTTP/3 (QUIC)", "h2" to "HTTP/2 (TCP)"), s.carrier, enabled) { v -> up { it.copy(carrier = v) } }
                }
            }
        }
        Family.PSIPHON -> {
            Field(stringResource(R.string.route)) {
                Chips(
                    listOf(Route.PSIPHON_ONLY to "Psiphon only", Route.PSIPHON_REVERSE to "Psiphon → Aether"),
                    s.route, enabled
                ) { v -> up { it.copy(route = v) } }
            }
            RegionButton(s, enabled) { regionDialog = true }
            Field(stringResource(R.string.psiphon_mode)) {
                Chips(listOf("auto" to "Auto", "cdn" to "CDN"), s.psiphonMode, enabled) { v -> up { it.copy(psiphonMode = v) } }
            }
        }
        Family.TOR -> {
            Field(stringResource(R.string.route)) {
                Chips(
                    listOf(Route.TOR_ONLY to "Tor only", Route.TOR_REVERSE to "Tor → Aether"),
                    s.route, enabled
                ) { v -> up { it.copy(route = v) } }
            }
            TorBridgePanel(s, enabled)
        }
        Family.FIREFOX -> {
            FxServerFields(s, enabled)
            FxAccountRow(openFxAccount)
        }
        Family.OPENRUNG -> {
            // The panel only opens while disconnected, so there is nothing to reconnect here.
            OpenRungLocationButton(enabled = enabled, inPanel = true) {}
            Text(stringResource(R.string.openrung_hint), style = MaterialTheme.typography.bodySmall)
        }
        Family.LANTERN -> {
            // As with OpenRung, the panel is only open while disconnected, so there is nothing to reconnect.
            LanternLocationButton(enabled = enabled, idle = enabled, inPanel = true) {}
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                LanternRoutingChips(enabled = enabled) {}
            }
            Text(stringResource(R.string.lantern_hint), style = MaterialTheme.typography.bodySmall)
        }
        Family.V2RAY -> {
            var page by remember { mutableStateOf(false) }
            V2rayRow(enabled) { page = true }
            if (page) V2rayPage { page = false }
            Text(stringResource(R.string.v2_hint), style = MaterialTheme.typography.bodySmall)
        }
        Family.WARP -> WarpQuickPanel(enabled) {
            SettingsJump.section = "warp"
            openSettings()
        }
    }
    // Every other core gets the same shortcut to its section of Settings (WARP has it in its own panel).
    val section: Pair<String, Int>? = when (fam) {
        Family.AETHER -> "core" to R.string.core_aether
        Family.PSIPHON -> "psiphon" to R.string.core_psiphon
        Family.TOR -> "tor" to R.string.core_tor
        Family.FIREFOX -> "firefox" to R.string.core_firefox
        Family.OPENRUNG -> "openrung" to R.string.core_openrung
        Family.LANTERN -> "lantern" to R.string.core_lantern
        Family.WARP -> null
        Family.V2RAY -> null
    }
    if (section != null) {
        val (id, name) = section
        ActionRow(Ico.SETTINGS, stringResource(R.string.core_all_settings, stringResource(name))) {
            SettingsJump.section = id
            openSettings()
        }
        // Lantern account reset, right under "All Lantern settings"; it asks before doing anything.
        if (fam == Family.LANTERN) LanternRecreateButton(enabled, LanternProfile.MAIN)
    }
    if (regionDialog) RegionDialog(s.psiphonRegion, onPick = { cc -> up { it.copy(psiphonRegion = cc) }; regionDialog = false }) { regionDialog = false }
}

/** The small location button under the connect button (Psiphon, Firefox and OpenRung look the same). */
@Composable
internal fun LocationPill(cc: String, text: String, enabled: Boolean, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(
        Modifier.alpha(if (enabled) 1f else 0.5f).clip(RoundedCornerShape(14.dp)).background(c.surfaceContainerHigh)
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (cc.length == 2) CountryFlag(cc) else Icon8(Ico.GLOBE, c.onSurfaceVariant, 20.dp)
        Text(text, style = MaterialTheme.typography.bodyMedium)
        Icon8(Ico.CHEVRON, c.onSurfaceVariant, 18.dp, Modifier.rotate(-90f))
    }
}

/** --handshake-via of Aether: which helper, and where it is (Home panel and Settings). */
@Composable
internal fun HelperFields(s: Settings, enabled: Boolean, openFxAccount: () -> Unit) {
    var v2Page by remember { mutableStateOf(false) }
    Field(stringResource(R.string.helper_title)) {
        Chips(
            listOf("off" to stringResource(R.string.helper_off), "psiphon" to "Psiphon", "openrung" to "OpenRung", "lantern" to "Lantern", "tor" to "Tor", "firefox" to "Firefox", "v2ray" to "V2Ray"),
            s.hvMode, enabled
        ) { v -> up { it.copy(hvMode = v) } }
    }
    if (v2Page) V2rayPage { v2Page = false }
    if (s.hvMode != "off") {
        HelperLocation(s, enabled, idle = enabled, inPanel = true) {}
        // Tor needs its bridges and Firefox VPN its server and account.
        if (s.hvMode == "v2ray") V2rayRow(enabled) { v2Page = true }
        if (s.hvMode == "tor") {
            TorBridgePanel(s, enabled)
            Hint(stringResource(R.string.helper_tor_hint))
        }
        if (s.hvMode == "firefox") {
            FxServerFields(s, enabled)
            FxAccountRow(openFxAccount)
        }
        // Psiphon is run by Aether itself, so the app cannot stop it.
        if (s.hvMode != "psiphon") {
            SwitchRow(stringResource(R.string.helper_stop_after), s.hvStopAfter) { v ->
                if (enabled) up { it.copy(hvStopAfter = v) }
            }
            Hint(stringResource(R.string.helper_stop_after_hint))
        }
        Hint(stringResource(R.string.helper_hint))
    }
}

/** The location button of the chosen helper. [onChanged] gets the helper's name after a new choice. */
@Composable
private fun HelperLocation(s: Settings, enabled: Boolean, idle: Boolean, inPanel: Boolean, onChanged: (String) -> Unit) {
    when (s.hvMode) {
        "openrung" -> OpenRungLocationButton(enabled = enabled, inPanel = inPanel) { onChanged("openrung") }
        "lantern" -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
            LanternLocationButton(enabled = enabled, idle = idle, inPanel = inPanel, profile = LanternProfile.HANDSHAKE) { onChanged("lantern") }
            LanternUsageBar(LanternProfile.HANDSHAKE)
        }
        "psiphon" -> {
            var open by remember { mutableStateOf(false) }
            val name = PsiphonRegions.name(s.hvRegion, s.language)
            LocationPill(s.hvRegion, "Psiphon · $name", enabled) { open = true }
            // Psiphon needs a country here, so "automatic" means the default one.
            if (open) RegionDialog(s.hvRegion, onPick = { picked ->
                open = false
                val cc = picked.ifEmpty { Settings().hvRegion }
                if (cc != s.hvRegion) {
                    up { it.copy(hvRegion = cc) }
                    onChanged("psiphon")
                }
            }) { open = false }
        }
    }
}

@Composable
private fun PsiphonLocationPill(s: Settings, enabled: Boolean, onChanged: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val cc = s.psiphonRegion
    val text = if (cc.isBlank()) stringResource(R.string.region_auto) else PsiphonRegions.name(cc, s.language)
    LocationPill(cc, text, enabled) { open = true }
    if (open) RegionDialog(cc, onPick = { picked ->
        open = false
        if (picked != cc) {
            up { it.copy(psiphonRegion = picked) }
            onChanged()
        }
    }) { open = false }
}

/** Without a Firefox Account there is no location list, so the button opens the account screen. */
@Composable
private fun FxLocationPill(s: Settings, enabled: Boolean, hasAccount: Boolean, openAccount: () -> Unit, onChanged: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val picked = s.fxMode == "pick" && s.fxCountry.length == 2
    val text = when {
        picked -> PsiphonRegions.name(s.fxCountry, s.language)
        s.fxMode == "fast" -> stringResource(R.string.fx_mode_fast)
        else -> stringResource(R.string.fx_mode_auto)
    }
    LocationPill(if (picked) s.fxCountry else "", text, enabled) { if (hasAccount) open = true else openAccount() }
    if (open) FxLocationDialog(
        current = if (picked) s.fxCountry else "",
        onPick = { cc ->
            open = false
            if (!picked || !cc.equals(s.fxCountry, true)) {
                up { it.copy(fxMode = "pick", fxCountry = cc) }
                onChanged()
            }
        },
        onDismiss = { open = false },
        // Back to automatic without the panel, which is locked while connected.
        autoSelected = s.fxMode == "auto",
        onAuto = {
            open = false
            if (s.fxMode != "auto") {
                up { it.copy(fxMode = "auto") }
                onChanged()
            }
        }
    )
}

/** The "SNI custom" switch of the Home screen, with the name list that opens under it while it is on. */
@Composable
private fun SniCustomQuick(s: Settings, enabled: Boolean) {
    val on = s.sniMode == "custom"
    Column(Modifier.padding(horizontal = 2.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SwitchRow(stringResource(R.string.sni_custom_btn), on) { v ->
            if (enabled) up {
                // On with an empty or unusable list: start from the default name (chatgpt.com).
                val list = if (v && Sni.names(it.sniList).isEmpty()) Settings().sniList else it.sniList
                it.copy(sniMode = if (v) "custom" else "auto", sniList = list)
            }
        }
        if (on) {
            val bad = Sni.invalid(s.sniList)
            val good = Sni.names(s.sniList)
            TextRow(
                stringResource(R.string.sni_list), s.sniList, stringResource(R.string.sni_list_hint),
                singleLine = false, isError = bad.isNotEmpty() || good.isEmpty(),
                minHeight = 80.dp, maxHeight = 180.dp
            ) { v -> if (enabled) up { it.copy(sniList = v) } }
            when {
                good.isEmpty() -> Hint(stringResource(R.string.sni_empty), error = true)
                bad.isNotEmpty() -> Hint(stringResource(R.string.sni_invalid, bad.joinToString(", ")), error = true)
                good.size == 1 -> Hint(stringResource(R.string.sni_one_note))
                else -> Hint(stringResource(R.string.sni_many_note, good.size))
            }
        } else Hint(stringResource(R.string.sni_custom_off_note))
    }
}

/** Exit country filter (Aether --exit-loc): pick the countries from a list, no typing. Block them or allow only them. */
@Composable
private fun ExitFilterQuick(s: Settings, enabled: Boolean) {
    val on = s.exitLoc.isNotBlank()
    val block = ExitLoc.isBlock(s.exitLoc) || !on
    val codes = ExitLoc.codes(s.exitLoc)
    var dialog by remember { mutableStateOf(false) }
    Column(Modifier.padding(horizontal = 2.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SwitchRow(stringResource(R.string.exit_filter_btn), on) { v ->
            if (enabled) up { it.copy(exitLoc = if (v) "!IR" else "") }
        }
        if (on) {
            Chips(
                listOf(true to stringResource(R.string.exit_filter_block), false to stringResource(R.string.exit_filter_allow)),
                block, enabled
            ) { v -> if (enabled) up { it.copy(exitLoc = ExitLoc.build(v, ExitLoc.codes(it.exitLoc))) } }
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .clickable(enabled = enabled) { dialog = true }.padding(horizontal = 14.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    codes.joinToString("  ") { PsiphonRegions.flag(it) + " " + it }.ifEmpty { stringResource(R.string.exit_filter_choose) },
                    Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis
                )
                Icon8(Ico.CHEVRON, MaterialTheme.colorScheme.onSurfaceVariant, 20.dp)
            }
            Hint(stringResource(R.string.exit_filter_note))
        }
    }
    if (dialog) ExitCountryDialog(
        codes.toSet(),
        onDone = { picked -> up { it.copy(exitLoc = ExitLoc.build(ExitLoc.isBlock(it.exitLoc), picked.sorted())) }; dialog = false }
    ) { dialog = false }
}

/** Multi-select country list with search; Done saves the picked countries (none picked = filter off). */
@Composable
fun ExitCountryDialog(initial: Set<String>, onDone: (Set<String>) -> Unit, onDismiss: () -> Unit) {
    val lang = SettingsStore.current.language
    var q by remember { mutableStateOf("") }
    var sel by remember { mutableStateOf(initial) }
    val all = remember(lang) { ExitLoc.allCodes(lang).map { it to PsiphonRegions.name(it, lang) } }
    val list = all.filter { q.isBlank() || it.second.contains(q, true) || it.first.contains(q, true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        confirmButton = { TextButton(onClick = { onDone(sel) }) { Text(stringResource(R.string.ok)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
        title = { Text(stringResource(R.string.exit_filter_btn), fontWeight = FontWeight.Bold) },
        text = {
            Column {
                SearchField(q, { q = it }, stringResource(R.string.search))
                Spacer(Modifier.height(8.dp))
                LazyColumn(Modifier.height(320.dp)) {
                    items(list.size) { i ->
                        val (cc, name) = list[i]
                        RegionRow(PsiphonRegions.flag(cc), "$name  ($cc)", cc in sel) {
                            sel = if (cc in sel) sel - cc else sel + cc
                        }
                    }
                }
            }
        }
    )
}

/** Tor bridge choice on the Home screen, including custom bridges and the button for the Telegram bridge bot. */
@Composable
private fun TorBridgePanel(s: Settings, enabled: Boolean) {
    Field(stringResource(R.string.bridges)) {
        Chips(
            listOf(
                "auto" to stringResource(R.string.bridges_auto),
                "always" to stringResource(R.string.bridges_always),
                "never" to stringResource(R.string.bridges_never),
                "custom" to stringResource(R.string.bridges_custom)
            ),
            s.torBridges, enabled
        ) { v -> up { it.copy(torBridges = v) } }
    }
    if (s.torBridges == "custom") BridgeEditor(s, enabled)
}

@Composable
fun RegionButton(s: Settings, enabled: Boolean, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val text = if (s.psiphonRegion.isBlank()) stringResource(R.string.region_auto)
    else PsiphonRegions.name(s.psiphonRegion, s.language)
    val flag = if (s.psiphonRegion.isBlank()) "🌐" else PsiphonRegions.flag(s.psiphonRegion)
    Field(stringResource(R.string.region)) {
        Row(
            Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.5f).clip(RoundedCornerShape(14.dp)).background(c.surfaceContainerHigh)
                .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(flag, fontSize = 20.sp)
            Spacer(Modifier.width(12.dp))
            Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Icon8(Ico.CHEVRON, c.onSurfaceVariant, 20.dp, Modifier.rotate(-90f))
        }
    }
}

/** Big round power button with soft expanding rings while the link is up or being set up. */
@Composable
fun ConnectButton(phase: Phase, onClick: () -> Unit, diameter: Dp = 158.dp) {
    val c = MaterialTheme.colorScheme
    val x = LocalExtra.current
    val live = phase == Phase.CONNECTED
    val busy = phase == Phase.CONNECTING || phase == Phase.RECONNECTING || phase == Phase.STOPPING

    val inf = rememberInfiniteTransition(label = "hero")
    val t by inf.animateFloat(0f, 1f, infiniteRepeatable(tween(2600, easing = LinearEasing)), label = "rings")
    val breathe by inf.animateFloat(
        0.95f, 1.04f, infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "breathe"
    )
    val glow by animateFloatAsState(if (live) 1f else if (busy) 0.75f else 0f, tween(500), label = "glow")
    val liveA by animateFloatAsState(if (live) 1f else 0f, tween(450), label = "liveA")
    val busyA by animateFloatAsState(if (busy) 1f else 0f, tween(300), label = "busyA")
    val ring = if (busy) x.busy else x.a
    val fg by animateColorAsState(
        when { live -> Color.White; busy -> Color(0xFF2B1E00); else -> c.onSurfaceVariant }, label = "fg"
    )

    Box(Modifier.size(diameter * 1.5f), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            if (glow > 0.01f) {
                val outer = this.size.minDimension / 2f
                val core = outer / 1.5f
                drawCircle(
                    Brush.radialGradient(listOf(ring.copy(alpha = 0.26f * glow), Color.Transparent), radius = outer),
                    radius = outer
                )
                for (i in 0 until 3) {
                    val p = (t + i / 3f) % 1f
                    drawCircle(
                        color = ring.copy(alpha = (1f - p) * 0.30f * glow),
                        radius = core + (outer - core) * p,
                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.5.dp.toPx())
                    )
                }
            }
        }
        Box(
            Modifier.size(diameter).scale(if (busy) breathe else 1f).clip(CircleShape)
                .background(c.surfaceContainerHigh).border(1.dp, c.outlineVariant, CircleShape)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            Box(Modifier.fillMaxSize().alpha(liveA).background(x.gradient))
            Box(Modifier.fillMaxSize().alpha(busyA).background(x.busy))
            Icon8(Ico.POWER, fg, diameter * 0.40f, strokeW = 2.3f)
        }
    }
}

@Composable
fun RegionDialog(current: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val lang = SettingsStore.current.language
    var q by remember { mutableStateOf("") }
    val all = remember(lang) { PsiphonRegions.codes.map { it to PsiphonRegions.name(it, lang) } }
    val list = all.filter { q.isBlank() || it.second.contains(q, true) || it.first.contains(q, true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
        title = { Text(stringResource(R.string.region), fontWeight = FontWeight.Bold) },
        text = {
            Column {
                SearchField(q, { q = it }, stringResource(R.string.search))
                Spacer(Modifier.height(8.dp))
                LazyColumn(Modifier.height(320.dp)) {
                    item { RegionRow("🌐", stringResource(R.string.region_auto), current.isBlank()) { onPick("") } }
                    items(list.size) { i ->
                        val (cc, name) = list[i]
                        RegionRow(PsiphonRegions.flag(cc), "$name  ($cc)", cc == current) { onPick(cc) }
                    }
                }
            }
        }
    )
}

@Composable
private fun RegionRow(flag: String, name: String, selected: Boolean, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(12.dp))
            .background(if (selected) c.primary.copy(alpha = 0.14f) else Color.Transparent)
            .clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(flag, fontSize = 22.sp)
        Spacer(Modifier.width(12.dp))
        Text(name, Modifier.weight(1f), color = if (selected) c.primary else c.onSurface)
        if (selected) Icon8(Ico.CHECK, c.primary, 18.dp, strokeW = 2.6f)
    }
}
