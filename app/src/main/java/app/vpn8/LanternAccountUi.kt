package app.vpn8

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.File
import java.text.DateFormat
import java.util.Date

/** The account part of the Lantern section of Settings. [idle] = disconnected. */
@Composable
fun LanternAccountPanel(idle: Boolean) {
    val ctx = LocalContext.current
    val st by LanternAccount.state.collectAsStateWithLifecycle()
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmLogout by remember { mutableStateOf(false) }
    var remove by remember { mutableStateOf<LanternDevice?>(null) }
    val available = remember { File(ctx.applicationInfo.nativeLibraryDir, "liblantern.so").exists() }
    val enabled = idle && available && !st.busy
    val signedIn = st.user.email

    LaunchedEffect(Unit) { LanternAccount.load(ctx) }
    // The password is not kept once it has been accepted.
    LaunchedEffect(signedIn) {
        if (signedIn != null) password = ""
        confirmLogout = false
    }

    Field(stringResource(R.string.lantern_account)) {
        if (signedIn != null) {
            Text(signedIn)
            Hint(stringResource(if (st.user.pro) R.string.lantern_plan_pro else R.string.lantern_plan_free))
            if (st.user.pro && st.user.expiresAt > 0L) Hint(
                stringResource(
                    R.string.lantern_expires,
                    DateFormat.getDateInstance().format(Date(st.user.expiresAt * 1000L)),
                )
            )
            TextButton(enabled = enabled, onClick = { LanternAccount.refresh(ctx) }) {
                Text(stringResource(R.string.lantern_account_refresh))
            }
            TextButton(enabled = enabled, onClick = {
                if (confirmLogout) LanternAccount.logout(ctx) else confirmLogout = true
            }) { Text(stringResource(if (confirmLogout) R.string.lantern_sign_out_confirm else R.string.lantern_sign_out)) }
        } else {
            Hint(stringResource(R.string.lantern_account_hint))
            TextRow(stringResource(R.string.lantern_email), email, keyboard = KeyboardType.Email) {
                email = it
                remove = null
            }
            TextRow(stringResource(R.string.lantern_password), password, password = true) {
                password = it
                remove = null
            }
            val filled = email.isNotBlank() && password.isNotEmpty()
            TextButton(enabled = enabled && filled, onClick = {
                remove = null
                LanternAccount.login(ctx, email.trim(), password)
            }) { Text(stringResource(R.string.lantern_sign_in)) }

            if (st.devices.isNotEmpty()) {
                Hint(stringResource(R.string.lantern_device_limit), error = true)
                st.devices.forEach { d ->
                    TextButton(enabled = enabled && filled, onClick = { remove = d }) { Text(d.name.ifEmpty { d.id }) }
                }
                remove?.let { d ->
                    TextButton(enabled = enabled && filled, onClick = {
                        remove = null
                        LanternAccount.login(ctx, email.trim(), password, d.id)
                    }) { Text(stringResource(R.string.lantern_device_remove, d.name.ifEmpty { d.id })) }
                }
            }
        }

        LanternRecreateButton(idle)

        if (st.busy) Hint(stringResource(R.string.lantern_account_busy))
        if (st.failed) Hint(listOf(stringResource(R.string.lantern_account_failed), st.error).filter { it.isNotEmpty() }.joinToString("\n"), error = true)
        if (!available) Hint(stringResource(R.string.lantern_err_missing), error = true)
        else if (!idle) Hint(stringResource(R.string.lantern_account_locked))
    }
}

/**
 * Makes a new anonymous Lantern account, for Settings, to repair a broken one. Not shown while signed in:
 * that account has to be signed out first, so that its device is not left linked. [idle] = disconnected.
 * Disabled while the data is used up: this is not a way around the allowance.
 */
@Composable
fun LanternRecreateButton(idle: Boolean) {
    val ctx = LocalContext.current
    val st by LanternAccount.state.collectAsStateWithLifecycle()
    var ask by remember { mutableStateOf(false) }
    val available = remember { File(ctx.applicationInfo.nativeLibraryDir, "liblantern.so").exists() }
    val quota by LanternCore.allowance.collectAsStateWithLifecycle()
    val usedUp = quota?.usedUp == true
    val enabled = idle && available && !st.busy && !usedUp

    LaunchedEffect(Unit) { LanternCore.loadQuota(ctx) }
    LaunchedEffect(Unit) { LanternAccount.load(ctx) }
    if (st.user.email != null) return

    TextButton(enabled = enabled, onClick = { ask = true }) { Text(stringResource(R.string.lantern_recreate)) }
    if (ask) {
        AlertDialog(
            onDismissRequest = { ask = false },
            title = { Text(stringResource(R.string.lantern_recreate)) },
            text = { Text(stringResource(R.string.lantern_recreate_warn)) },
            confirmButton = {
                TextButton(enabled = enabled, onClick = {
                    ask = false
                    LanternAccount.recreate(ctx)
                }) { Text(stringResource(R.string.confirm)) }
            },
            dismissButton = { TextButton(onClick = { ask = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}
