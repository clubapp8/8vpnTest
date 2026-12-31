package app.vpn8

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource

/**
 * The Lantern section of Settings. Its values are stored by [LanternCore], which reads them when the core
 * starts, so [onChanged] is called after a change to start it again.
 */
@Composable
fun LanternPanel(profile: LanternProfile, enabled: Boolean, onChanged: () -> Unit) {
    val ctx = LocalContext.current
    var smart by remember { mutableStateOf(LanternCore.smartRouting(ctx, profile)) }
    var skipDirect by remember { mutableStateOf(LanternCore.skipDirect(ctx, profile)) }
    var adBlock by remember { mutableStateOf(LanternCore.adBlock(ctx, profile)) }
    // Rebuilds the auto-switch rows after a reset.
    var resets by remember { mutableStateOf(0) }

    Field(stringResource(R.string.lantern_routing)) {
        Chips(
            listOf(false to stringResource(R.string.lantern_routing_full), true to stringResource(R.string.lantern_routing_smart)),
            smart, enabled = enabled,
        ) {
            if (it != smart) {
                smart = it
                LanternCore.setSmartRouting(ctx, it, profile)
                onChanged()
            }
        }
        Hint(stringResource(if (smart) R.string.lantern_routing_smart_hint else R.string.lantern_routing_full_hint))
    }

    // Only smart routing has direct rules.
    if (smart) {
        SwitchRow(stringResource(R.string.lantern_skip_direct), skipDirect) {
            if (enabled) {
                skipDirect = it
                LanternCore.setSkipDirect(ctx, it, profile)
                onChanged()
            }
        }
        Hint(stringResource(R.string.lantern_skip_direct_hint))
    }

    SwitchRow(stringResource(R.string.lantern_ad_block), adBlock) {
        if (enabled) {
            adBlock = it
            LanternCore.setAdBlock(ctx, it, profile)
            onChanged()
        }
    }
    Hint(stringResource(R.string.lantern_ad_block_hint))

    // Switching routes by itself is only for the Lantern route, not for the helper.
    if (profile == LanternProfile.MAIN) key(resets) { LanternAutoSwitchRows() }

    TextButton(enabled = enabled, onClick = {
        val changed = smart || skipDirect || adBlock
        LanternCore.resetSettings(ctx, profile)
        if (profile == LanternProfile.MAIN) LanternAutoSwitch.reset(ctx)
        resets++
        smart = false
        skipDirect = false
        adBlock = false
        if (changed) onChanged()
    }) { Text(stringResource(R.string.lantern_reset)) }
}
