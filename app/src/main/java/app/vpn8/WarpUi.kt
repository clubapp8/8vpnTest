package app.vpn8

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Shown on Home while the WARP route has no registered device: one button makes it. */
@Composable
fun WarpNoIdentityCard() {
    val busy by WarpStore.busy.collectAsState()
    val err by WarpStore.error.collectAsState()
    val scope = rememberCoroutineScope()
    AppCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.warp_noid_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            Text(stringResource(R.string.warp_noid_text), style = MaterialTheme.typography.bodyMedium)
            TonalPill(Ico.LOCK, stringResource(if (busy) R.string.warp_registering else R.string.warp_register), enabled = !busy) {
                scope.launch { WarpStore.register() }
            }
            if (err.isNotEmpty()) Hint(stringResource(R.string.warp_reg_failed, err), error = true)
        }
    }
}

/** Every WARP option (Settings → WARP): engine, transport, gateway, SNI, TLS options, scan, reset. */
@Composable
fun WarpPanel(enabled: Boolean) {
    val deviceRegistered by WarpStore.registered.collectAsState()
    val engine by WarpStore.engine.collectAsState()
    val registered = deviceRegistered || engine != "go"
    val endpoint by WarpStore.endpoint.collectAsState()
    val sni by WarpStore.sni.collectAsState()
    val transport by WarpStore.transport.collectAsState()
    val fingerprint by WarpStore.fingerprint.collectAsState()
    val ech by WarpStore.ech.collectAsState()
    val fragment by WarpStore.fragment.collectAsState()
    val scan by WarpStore.scan.collectAsState()
    val opener by WarpStore.opener.collectAsState()
    val ipVersion by WarpStore.ipVersion.collectAsState()
    Field(stringResource(R.string.warp_engine)) {
        Chips(listOf("aether" to stringResource(R.string.warp_engine_aether), "go" to "warpcore (Go)"), engine, enabled) { v -> WarpStore.setEngine(v) }
    }
    Hint(stringResource(R.string.warp_engine_hint))
    val aether by WarpStore.aetherVersion.collectAsState()
    if (engine == "aether") AetherVersionField(aether, enabled) { v -> WarpStore.setAetherVersion(v) }
    if (engine == "go") Hint(stringResource(if (registered) R.string.warp_ready else R.string.warp_err_no_identity), error = !registered)
    WarpTransportField(transport, enabled)
    TextRow(
        stringResource(R.string.warp_endpoint), endpoint, stringResource(R.string.warp_endpoint_hint),
        isError = !WarpStore.endpointOk(endpoint)
    ) { v -> if (enabled) WarpStore.setEndpoint(v) }
    TextRow(
        stringResource(R.string.warp_sni), sni, stringResource(R.string.warp_sni_hint),
        isError = !WarpStore.sniOk(sni)
    ) { v -> if (enabled) WarpStore.setSni(v) }
    Field(stringResource(R.string.warp_fingerprint)) {
        Chips(
            if (engine == "go") listOf("chrome" to "Chrome", "chrome-120" to "Chrome 120", "firefox" to "Firefox", "safari" to "Safari", "ios" to "iOS", "edge" to "Edge", "go" to "Go")
            else listOf("chrome" to "Chrome", "chrome-120" to "Chrome 120", "firefox" to "Firefox", "semi-python" to "Semi-Python", "go" to "Go"),
            fingerprint, enabled
        ) { v -> WarpStore.setFingerprint(v) }
    }
    SwitchRow(stringResource(R.string.warp_ech), ech) { v -> if (enabled) WarpStore.setEch(v) }
    if (ech) Hint(stringResource(R.string.warp_ech_hint))
    SwitchRow(stringResource(R.string.warp_fragment), fragment) { v -> if (enabled) WarpStore.setFragment(v) }
    WarpScanField(scan, engine, enabled)
    // Aether 2.8.8 has no opener option, so the choice is hidden there.
    if (engine == "go" || aether == AETHER_V250) Field(stringResource(R.string.warp_opener)) {
        Chips(
            if (engine == "go") listOf("off" to "Off", "stun" to "STUN", "noise" to "Noise", "quic-v2" to "QUIC v2")
            else listOf("off" to "Off", "stun" to "STUN", "quic-v2" to "QUIC v2"),
            opener, enabled
        ) { v -> WarpStore.setOpener(v) }
    }
    Field(stringResource(R.string.warp_ip)) {
        Chips(listOf("4" to "IPv4", "6" to "IPv6", "dual" to "Dual"), ipVersion, enabled) { v -> WarpStore.setIpVersion(v) }
    }
    if (engine == "go" && deviceRegistered && enabled) ActionRow(Ico.LOCK, stringResource(R.string.warp_reset), danger = true) { WarpStore.reset() }
    if (engine == "go") Hint(stringResource(R.string.warp_tcp_only))
}

/** The few WARP options that stay under the connect button; the rest is in Settings. */
@Composable
fun WarpQuickPanel(enabled: Boolean, openAll: () -> Unit) {
    val registered by WarpStore.registered.collectAsState()
    val engine by WarpStore.engine.collectAsState()
    val transport by WarpStore.transport.collectAsState()
    val scan by WarpStore.scan.collectAsState()
    val aether by WarpStore.aetherVersion.collectAsState()
    // Without a device, the card above (WarpNoIdentityCard) offers to register one.
    if (engine == "go" && registered) Hint(stringResource(R.string.warp_ready))
    if (engine == "aether") AetherVersionField(aether, enabled) { v -> WarpStore.setAetherVersion(v) }
    WarpTransportField(transport, enabled)
    WarpScanField(scan, engine, enabled)
    ActionRow(Ico.SETTINGS, stringResource(R.string.warp_all_settings), onClick = openAll)
}

/** The two Aether buttons: used by WARP and by Psiphon → Aether / Tor → Aether. */
@Composable
internal fun AetherVersionField(version: String, enabled: Boolean, onPick: (String) -> Unit) {
    Field(stringResource(R.string.aether_pick)) {
        Chips(
            listOf(AETHER_V288 to stringResource(R.string.core_aether), AETHER_V250 to stringResource(R.string.core_aether2)),
            version, enabled
        ) { v -> onPick(v) }
    }
}

@Composable
private fun WarpTransportField(transport: String, enabled: Boolean) {
    Field(stringResource(R.string.transport)) {
        Chips(listOf("h2" to "HTTP/2 (TCP)", "h3" to "HTTP/3 (QUIC)", "auto" to "Auto"), transport, enabled) { v -> WarpStore.setTransport(v) }
    }
}

@Composable
private fun WarpScanField(scan: String, engine: String, enabled: Boolean) {
    Field(stringResource(R.string.warp_scan)) {
        Chips(
            if (engine == "go") listOf("balanced" to "Balanced", "turbo" to "Turbo", "thorough" to "Thorough", "off" to "Off")
            else listOf("balanced" to "Balanced", "turbo" to "Turbo", "thorough" to "Thorough", "verified" to "Verified", "ironclad" to "Ironclad"),
            scan, enabled
        ) { v -> WarpStore.setScan(v) }
    }
}
