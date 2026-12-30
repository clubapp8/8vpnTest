package app.vpn8

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType

/** The OpenRung section of Settings. Its values are stored by [OpenRungRelays]. */
@Composable
fun OpenRungPanel() {
    val ctx = LocalContext.current
    var broker by remember { mutableStateOf(OpenRungRelays.broker(ctx)) }
    var ipv4 by remember { mutableStateOf(OpenRungRelays.preferIpv4(ctx)) }
    var hours by remember { mutableStateOf(OpenRungRelays.refreshHours(ctx)) }
    val valid = OpenRungRelays.validBroker(broker)

    TextRow(
        stringResource(R.string.openrung_broker), broker, "https://", isError = !valid,
        keyboard = KeyboardType.Uri,
    ) {
        broker = it
        OpenRungRelays.setBroker(ctx, it)
    }
    Hint(stringResource(if (valid) R.string.openrung_broker_hint else R.string.openrung_broker_invalid), error = !valid)

    Field(stringResource(R.string.openrung_ip)) {
        Chips(
            listOf(false to stringResource(R.string.openrung_ip_auto), true to stringResource(R.string.openrung_ip_v4)),
            ipv4,
        ) {
            ipv4 = it
            OpenRungRelays.setPreferIpv4(ctx, it)
        }
        Hint(stringResource(R.string.openrung_ip_hint))
    }

    Field(stringResource(R.string.openrung_interval)) {
        Chips(
            listOf(
                6 to stringResource(R.string.openrung_interval_6h), 24 to stringResource(R.string.openrung_interval_1d),
                72 to stringResource(R.string.openrung_interval_3d), 168 to stringResource(R.string.openrung_interval_7d),
            ),
            hours,
        ) {
            hours = it
            OpenRungRelays.setRefreshHours(ctx, it)
        }
    }

    TextButton(onClick = {
        OpenRungRelays.resetSettings(ctx)
        broker = ""
        ipv4 = false
        hours = OpenRungRelays.DEFAULT_REFRESH_HOURS
    }) { Text(stringResource(R.string.openrung_reset)) }
}
