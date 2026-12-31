@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.vpn8

import android.content.Context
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
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/** Bumped on every new choice, so the button under the connect button and the one in the panel stay the same. */
private var lanternChoiceVersion by mutableStateOf(0)

/**
 * The "choose location" button for Lantern, with the full screen it opens. [idle] = disconnected.
 * With [inPanel] it is a full-width row with a title, like the OpenRung row.
 */
@Composable
fun LanternLocationButton(
    enabled: Boolean, idle: Boolean, inPanel: Boolean = false, profile: LanternProfile = LanternProfile.MAIN,
    onChanged: () -> Unit,
) {
    val ctx = LocalContext.current
    var open by remember { mutableStateOf(false) }
    val saved = remember(lanternChoiceVersion, profile) { LanternCore.savedServer(ctx, profile) }
    val inUse by profile.inUse.collectAsStateWithLifecycle()
    val c = MaterialTheme.colorScheme
    // While running, show what is really in use: a failed choice is replaced by the automatic one.
    val live = inUse
    val auto = live?.auto ?: (saved == null)
    val (cc, city) = live?.let { it.countryCode to it.city } ?: remember(saved, profile) {
        if (saved == null) "" to "" else LanternCore.savedPlace(ctx, profile)
    }
    val place = listOf(countryName(cc), city).filter { it.isNotEmpty() }.joinToString(" · ")
    val text = if (auto) listOf(stringResource(R.string.region_auto), place).filter { it.isNotEmpty() }.joinToString(" · ")
    else place.ifEmpty { saved.orEmpty() }
    if (inPanel) Field(stringResource(R.string.openrung_location)) {
        Row(
            Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.5f).clip(RoundedCornerShape(14.dp)).background(c.surfaceContainerHigh)
                .clickable(enabled = enabled) { open = true }.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (cc.length == 2) CountryFlag(cc) else Icon8(Ico.GLOBE, c.onSurfaceVariant, 20.dp)
            Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Icon8(Ico.CHEVRON, c.onSurfaceVariant, 20.dp, Modifier.rotate(-90f))
        }
    } else LocationPill(cc, text, enabled) { open = true }
    if (open) LanternLocationScreen(profile, saved, idle, onClose = { open = false }) { pick ->
        open = false
        // Picking the saved server again still applies it when another one is in use.
        if (pick?.tag != saved || (live != null && live.auto != (pick == null))) {
            LanternCore.choose(ctx, pick, profile)
            lanternChoiceVersion++
            onChanged()
        }
    }
}

/** Full tunnel or Lantern's smart routing. [onChanged] is called after the choice was saved. */
@Composable
fun LanternRoutingChips(enabled: Boolean, onChanged: () -> Unit) {
    val ctx = LocalContext.current
    var smart by remember { mutableStateOf(LanternCore.smartRouting(ctx)) }
    Segmented(
        listOf(false to stringResource(R.string.lantern_routing_full), true to stringResource(R.string.lantern_routing_smart)),
        smart, enabled,
    ) {
        if (it != smart) {
            smart = it
            LanternCore.setSmartRouting(ctx, it)
            onChanged()
        }
    }
    Text(
        stringResource(if (smart) R.string.lantern_routing_smart_hint else R.string.lantern_routing_full_hint),
        Modifier.padding(top = 4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center,
    )
}

/**
 * The data allowance as one line bar: used on the left, the total on the right, in every language.
 * Shows the last known value while disconnected, and nothing when Lantern sends no cap.
 */
@Composable
fun LanternUsageBar(profile: LanternProfile = LanternProfile.MAIN) {
    val ctx = LocalContext.current
    // Read again every minute, so that a value disappears once its period has ended.
    LaunchedEffect(profile) {
        while (true) {
            LanternCore.loadQuota(ctx, profile)
            delay(60_000L)
        }
    }
    val quota by profile.allowance.collectAsStateWithLifecycle()
    val q = quota ?: return
    val c = MaterialTheme.colorScheme
    val spent = q.exhausted || q.bytesLeft == 0L
    val total = q.bytesAllotted
    val used = total?.let { t -> if (spent) t else q.bytesLeft?.let { (t - it).coerceAtLeast(0L) } }
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp)) {
        if (total != null && total > 0L && used != null) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)).background(c.surfaceContainerHigh)) {
                    Box(
                        Modifier.fillMaxWidth((used.toFloat() / total).coerceIn(0f, 1f)).fillMaxHeight()
                            .background(if (spent) c.error else c.primary)
                    )
                }
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(stringResource(R.string.lantern_usage_used, dataSize(used)), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                    Text(stringResource(R.string.lantern_usage_total, dataSize(total)), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                }
            }
        }
        if (spent) Text(
            stringResource(R.string.lantern_data_used_up), Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center, color = c.error,
        )
    }
}

/** Shown when the data is used up: connect through another route. */
@Composable
fun LanternSwitchButtons(enabled: Boolean, onPick: (Route) -> Unit) {
    val ctx = LocalContext.current
    val quota by LanternCore.allowance.collectAsStateWithLifecycle()
    val q = quota ?: return
    if (!q.exhausted && q.bytesLeft != 0L) return
    Text(
        stringResource(R.string.lantern_switch_to), Modifier.padding(top = 8.dp),
        style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center,
    )
    Row(horizontalArrangement = Arrangement.Center) {
        LanternQuotaAlert.otherRoutes(ctx).forEach { (route, label) ->
            TextButton(onClick = { onPick(route) }, enabled = enabled) { Text(label) }
        }
    }
}

/** The widgets' line about the Lantern data, or null when there is no saved allowance. */
fun lanternWidgetLine(ctx: Context, live: Boolean): String? {
    val q = LanternCore.savedQuota(ctx) ?: return null
    val left = q.bytesLeft
    val text = when {
        q.exhausted || left == 0L -> ctx.getString(R.string.lantern_data_used_up)
        left == null -> return null
        live -> ctx.getString(R.string.fx_data_left, dataSize(left))
        else -> ctx.getString(R.string.lantern_data_last, dataSize(left))
    }
    return "Lantern \u00b7 $text"
}

private fun dataSize(bytes: Long): String =
    if (bytes >= 1_073_741_824L) String.format(Locale.US, "%.2f GB", bytes / 1_073_741_824.0)
    else String.format(Locale.US, "%.0f MB", bytes.coerceAtLeast(0L) / 1_048_576.0)

@Composable
private fun LanternLocationScreen(profile: LanternProfile, saved: String?, idle: Boolean, onClose: () -> Unit, onPick: (LanternLocation?) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val fresh by profile.known.collectAsStateWithLifecycle()
    val cached = remember { LanternCore.cached(ctx, profile) }
    val servers = fresh ?: cached
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val st by Engine.status.collectAsStateWithLifecycle()
    val connected = st.phase == Phase.CONNECTED
    // Not while connecting or stopping: the core cannot answer then.
    val canLoad = idle || connected

    suspend fun load() {
        if (busy || !canLoad) return
        busy = true
        failed = false
        failed = !withContext(Dispatchers.IO) { LanternCore.refresh(ctx, profile) }
        busy = false
    }
    // While connected the running core is asked every time; it costs no network request.
    LaunchedEffect(st.phase) { if (connected || cached.isEmpty()) load() }

    val groups = servers.groupBy { it.countryCode }.toList()
        .map { (cc, list) ->
            val name = countryName(cc, list.first().country).ifEmpty { cc }
            val matches = query.isBlank() || name.contains(query, true) || cc.contains(query, true)
            Triple(cc, name, if (matches) list else list.filter { it.city.contains(query, true) })
        }
        .filter { it.third.isNotEmpty() }
        .sortedBy { it.second }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onClose) { Text(stringResource(R.string.cancel)) }
                    Text(
                        stringResource(R.string.openrung_location), Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                    )
                    TextButton(onClick = { scope.launch { load() } }, enabled = canLoad && !busy) {
                        Text(stringResource(if (busy) R.string.openrung_refreshing else R.string.openrung_refresh))
                    }
                }
                SearchField(query, { query = it }, stringResource(R.string.search))
                if (failed || (servers.isEmpty() && !busy)) Text(
                    stringResource(if (failed) R.string.lantern_list_failed else R.string.lantern_list_empty),
                    Modifier.padding(top = 8.dp),
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
                )
                LazyColumn(Modifier.weight(1f).padding(top = 8.dp)) {
                    item { PickRow("", stringResource(R.string.region_auto), saved == null) { onPick(null) } }
                    groups.forEach { (cc, name, list) ->
                        item { Header(name) }
                        list.forEach { s ->
                            item { SubRow(s.city.ifEmpty { name }, s.protocol, s.tag == saved, cc) { onPick(s) } }
                        }
                    }
                }
            }
        }
    }
}
