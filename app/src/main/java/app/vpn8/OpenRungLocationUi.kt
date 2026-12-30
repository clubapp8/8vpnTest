@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.vpn8

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun countryName(cc: String, fallback: String = cc): String =
    if (cc.length == 2) PsiphonRegions.name(cc, SettingsStore.current.language) else fallback

/** Bumped on every new choice, so the button under the connect button and the one in the panel stay the same. */
private var choiceVersion by mutableStateOf(0)

/**
 * The "choose location" button, with the full screen it opens. Under the connect button it is a small pill;
 * with [inPanel] it is a full-width row with a title, like the Psiphon and Firefox rows.
 */
@Composable
fun OpenRungLocationButton(enabled: Boolean, inPanel: Boolean = false, onChanged: () -> Unit) {
    val ctx = LocalContext.current
    var open by remember { mutableStateOf(false) }
    val choice = remember(choiceVersion) { OpenRungRelays.choice(ctx) }
    val c = MaterialTheme.colorScheme
    val relay = remember(choice) {
        if (choice.relayId.isEmpty()) null else OpenRungRelays.cached(ctx).firstOrNull { it.id == choice.relayId }
    }
    val text = if (choice.auto) stringResource(R.string.region_auto)
    else listOfNotNull(countryName(choice.country).ifEmpty { null }, relay?.label).joinToString(" · ")
        .ifEmpty { stringResource(R.string.openrung_relay) }
    if (inPanel) Field(stringResource(R.string.openrung_location)) {
        Row(
            Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.5f).clip(RoundedCornerShape(14.dp)).background(c.surfaceContainerHigh)
                .clickable(enabled = enabled) { open = true }.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (choice.country.length == 2) CountryFlag(choice.country) else Icon8(Ico.GLOBE, c.onSurfaceVariant, 20.dp)
            Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Icon8(Ico.CHEVRON, c.onSurfaceVariant, 20.dp, Modifier.rotate(-90f))
        }
    } else LocationPill(choice.country, text, enabled) { open = true }
    if (open) LocationScreen(choice, onClose = { open = false }) {
        open = false
        if (it != choice) {
            OpenRungRelays.setChoice(ctx, it)
            choiceVersion++
            onChanged()
        }
    }
}

@Composable
private fun LocationScreen(current: OrChoice, onClose: () -> Unit, onPick: (OrChoice) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var relays by remember { mutableStateOf(OpenRungRelays.cached(ctx)) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(current.country.ifEmpty { "-" }) }
    var query by remember { mutableStateOf("") }

    suspend fun load(force: Boolean) {
        if (busy) return
        busy = true
        failed = false
        val ok = withContext(Dispatchers.IO) {
            if (force) OpenRungRelays.refresh(ctx) else OpenRungRelays.refreshIfStale(ctx)
        }
        relays = withContext(Dispatchers.IO) { OpenRungRelays.cached(ctx) }
        failed = (force && !ok) || relays.isEmpty()
        busy = false
    }
    LaunchedEffect(Unit) { load(false) }

    val groups = relays.groupBy { it.countryCode }.toList()
        .map { (cc, list) -> Triple(cc, countryName(cc, list.first().country), list) }
        .filter { (cc, name, _) -> query.isBlank() || name.contains(query, true) || cc.contains(query, true) }
        .sortedBy { it.second }
    val recents = remember { OpenRungRelays.recents(ctx) }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onClose) { Text(stringResource(R.string.cancel)) }
                    Text(
                        stringResource(R.string.openrung_location), Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                    )
                    TextButton(onClick = { scope.launch { load(true) } }, enabled = !busy) {
                        Text(stringResource(if (busy) R.string.openrung_refreshing else R.string.openrung_refresh))
                    }
                }
                SearchField(query, { query = it }, stringResource(R.string.search))
                if (failed) Text(
                    stringResource(R.string.openrung_list_failed), Modifier.padding(top = 8.dp),
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
                )
                LazyColumn(Modifier.weight(1f).padding(top = 8.dp)) {
                    item {
                        PickRow("", stringResource(R.string.region_auto), current.auto) { onPick(OrChoice()) }
                    }
                    if (query.isBlank() && recents.isNotEmpty()) {
                        item { Header(stringResource(R.string.openrung_recents)) }
                        recents.forEach { r ->
                            val relay = relays.firstOrNull { it.id == r.relayId }
                            // A recent relay that has left the list is offered as its country.
                            val pick = if (r.relayId.isNotEmpty() && relay == null) r.copy(relayId = "") else r
                            if (!pick.auto) item {
                                val name = listOfNotNull(countryName(pick.country).ifEmpty { null }, relay?.label)
                                PickRow(pick.country, name.joinToString(" · "), pick == current) { onPick(pick) }
                            }
                        }
                    }
                    item { Header(stringResource(R.string.openrung_countries)) }
                    groups.forEach { (cc, name, list) ->
                        item(key = "c-$cc") {
                            PickRow(cc, "$name  (${list.size})", cc.length == 2 && cc == current.country && current.relayId.isEmpty()) {
                                expanded = if (expanded == cc) "-" else cc
                            }
                        }
                        if (expanded == cc) {
                            if (cc.length == 2) item(key = "a-$cc") {
                                SubRow(stringResource(R.string.openrung_any_relay), "", false, cc) { onPick(OrChoice(cc)) }
                            }
                            list.forEach { r ->
                                item(key = r.id) {
                                    val info = listOf(r.city, r.cls).filter { it.isNotEmpty() }.joinToString(" · ")
                                    SubRow(r.label.ifEmpty { r.id.take(8) }, info, r.id == current.relayId, cc) {
                                        onPick(OrChoice(cc, r.id))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun Header(text: String) = Text(
    text, Modifier.padding(top = 14.dp, bottom = 4.dp),
    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
)

@Composable
internal fun PickRow(cc: String, name: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (cc.length == 2) CountryFlag(cc) else Icon8(Ico.GLOBE, MaterialTheme.colorScheme.onSurfaceVariant, 20.dp)
        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        if (selected) Icon8(Ico.CHECK, MaterialTheme.colorScheme.primary, 20.dp)
    }
}

@Composable
internal fun SubRow(name: String, info: String, selected: Boolean, cc: String = "", onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 36.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (cc.length == 2) {
            CountryFlag(cc)
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyMedium)
            if (info.isNotEmpty()) Text(
                info, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (selected) Icon8(Ico.CHECK, MaterialTheme.colorScheme.primary, 20.dp)
    }
}
