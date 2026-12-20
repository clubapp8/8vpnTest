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

/** The WARP tab on Home: device state, optional gateway and SNI, reset. */
@Composable
fun WarpPanel(enabled: Boolean) {
    val registered by WarpStore.registered.collectAsState()
    val endpoint by WarpStore.endpoint.collectAsState()
    val sni by WarpStore.sni.collectAsState()
    val transport by WarpStore.transport.collectAsState()
    Hint(stringResource(if (registered) R.string.warp_ready else R.string.warp_err_no_identity), error = !registered)
    Field(stringResource(R.string.transport)) {
        Chips(listOf("h2" to "HTTP/2 (TCP)", "h3" to "HTTP/3 (QUIC)", "auto" to "Auto"), transport, enabled) { v -> WarpStore.setTransport(v) }
    }
    TextRow(
        stringResource(R.string.warp_endpoint), endpoint, stringResource(R.string.warp_endpoint_hint),
        isError = !WarpStore.endpointOk(endpoint)
    ) { v -> if (enabled) WarpStore.setEndpoint(v) }
    TextRow(
        stringResource(R.string.warp_sni), sni, stringResource(R.string.warp_sni_hint),
        isError = !WarpStore.sniOk(sni)
    ) { v -> if (enabled) WarpStore.setSni(v) }
    if (registered && enabled) ActionRow(Ico.LOCK, stringResource(R.string.warp_reset), danger = true) { WarpStore.reset() }
    Hint(stringResource(R.string.warp_tcp_only))
}
