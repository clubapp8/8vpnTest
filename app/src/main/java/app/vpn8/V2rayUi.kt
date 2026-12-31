package app.vpn8

import android.content.ClipboardManager
import android.content.Context
import java.text.DateFormat
import java.util.Date
import org.json.JSONObject
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import android.widget.Toast
import android.util.Base64
import android.net.Uri
import android.content.Intent
import android.content.ClipData
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun nodeName(link: String) = runCatching { V2Links.parse(link).let { it.name to it.kind } }.getOrNull()

/** The row under the helper chips: what is chosen now; opens the proxy page. */
@Composable
fun V2rayRow(enabled: Boolean, onClick: () -> Unit) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { V2Store.load(ctx) }
    val d by V2Store.flow.collectAsState()
    val chosen = if (d.selected.isEmpty()) stringResource(R.string.v2_auto) else nodeName(d.selected)?.first ?: ""
    ActionRow(Ico.GLOBE, stringResource(R.string.v2_row, d.all.size, chosen), enabled = enabled, onClick = onClick)
}

/** The small "proxies" button under the connect button, like the location buttons of the other routes. */
@Composable
fun V2rayPill(enabled: Boolean, onClick: () -> Unit) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { V2Store.load(ctx) }
    val d by V2Store.flow.collectAsState()
    val chosen = if (d.selected.isEmpty()) stringResource(R.string.v2_auto) else nodeName(d.selected)?.first.orEmpty()
    LocationPill("", listOf(stringResource(R.string.v2_proxies), chosen).filter { it.isNotEmpty() }.joinToString(" · "), enabled, onClick)
}

/** Full-screen page: add proxies or subscriptions, then choose automatically or by hand. */
@Composable
fun V2rayPage(onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BackHandler(onBack = onClose)
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { V2rayList(onClose) }
    }
}

@Composable
private fun V2rayList(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { V2Store.load(ctx) }
    val d by V2Store.flow.collectAsState()
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val nodes = remember(d.manual, d.subs) { d.all.mapNotNull { l -> nodeName(l)?.let { l to it } } }
    val testing by V2Tester.progress.collectAsState()
    var menu by remember { mutableStateOf(false) }
    var askDelete by remember { mutableStateOf(false) }
    var picked by rememberSaveable { mutableStateOf(TAB_ALL) }
    // A subscription that is gone, or an empty "manual" tab, falls back to "all".
    val tab = picked.takeIf { t -> (t == TAB_MANUAL && d.manual.isNotEmpty()) || d.subs.any { it.url == t } } ?: TAB_ALL
    val tabSub = d.subs.find { it.url == tab }
    val tabLinks = remember(d.manual, d.subs, tab) {
        when (tab) {
            TAB_ALL -> d.all
            TAB_MANUAL -> d.manual
            else -> tabSub?.links.orEmpty()
        }.toHashSet()
    }
    var tabMenu by remember { mutableStateOf(false) }
    var editNode by remember { mutableStateOf<String?>(null) }
    var editSub by remember { mutableStateOf<V2Sub?>(null) }
    val backup = rememberAppBackup()
    var subsPage by remember { mutableStateOf(false) }
    var addSub by remember { mutableStateOf(false) }
    var dropSub by remember { mutableStateOf<V2Sub?>(null) }
    val shown = remember(nodes, d.delays, d.sorted, tabLinks) {
        val list = nodes.filter { it.first in tabLinks }
        if (d.sorted) list.sortedBy { V2Pick.rank(d.delays[it.first]) } else list
    }
    val failed = stringResource(R.string.v2_failed)
    val nothing = stringResource(R.string.v2_nothing)

    fun loadSub(url: String, name: String = "") {
        busy = true
        message = null
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { V2Subs.fetch(url) } }
            r.onSuccess { links ->
                V2Store.update(ctx) { s ->
                    val sub = s.subs.find { it.url == url }?.copy(links = links, updated = System.currentTimeMillis()) ?: V2Sub(url, links, name = name)
                    s.copy(subs = if (s.subs.any { it.url == url }) s.subs.map { if (it.url == url) sub else it } else s.subs + sub)
                }
                input = ""
            }.onFailure { message = "$failed: ${it.message}" }
            busy = false
        }
    }

    fun add(text: String) {
        val t = text.trim()
        if (t.startsWith("http://", true) || t.startsWith("https://", true)) { loadSub(t); return }
        val links = V2Links.extract(t).filter { nodeName(it) != null }
        if (links.isEmpty()) { message = nothing; return }
        message = null
        input = ""
        V2Store.update(ctx) { it.copy(manual = (it.manual + links).distinct()) }
    }

    fun updateAll() {
        val urls = d.subs.map { it.url }
        if (urls.isEmpty()) { message = ctx.getString(R.string.v2_no_subs); return }
        busy = true
        message = null
        scope.launch {
            var ok = 0
            for (url in urls) {
                val links = withContext(Dispatchers.IO) { runCatching { V2Subs.fetch(url) } }.getOrNull() ?: continue
                // A subscription deleted in the meantime stays deleted.
                V2Store.update(ctx) { s -> s.copy(subs = s.subs.map { if (it.url == url) it.copy(links = links, updated = System.currentTimeMillis()) else it }) }
                ok++
            }
            message = ctx.getString(R.string.v2_updated, ok, urls.size)
            busy = false
        }
    }

    fun paste() {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString()?.let { add(it) }
    }

    val scanner = rememberLauncherForActivityResult(ScanContract()) { r -> r.contents?.let { add(it) } }

    fun scan() = scanner.launch(
        ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setBeepEnabled(false)
            .setCaptureActivity(PortraitCaptureActivity::class.java).setOrientationLocked(false).setPrompt("")
    )

    fun remove(links: Set<String>) {
        V2Store.remove(ctx, links)
        message = ctx.getString(R.string.v2_removed, links.size)
    }

    fun removeDuplicates() {
        // Same server settings under another name; the one picked by hand is kept.
        val seen = HashSet<String>()
        val order = d.all.sortedByDescending { it == d.selected }
        remove(order.filter { l -> runCatching { !seen.add(V2Links.parse(l).json.toString()) }.getOrDefault(false) }.toSet())
    }

    fun copy(text: String) {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("v2ray", text))
        Toast.makeText(ctx, R.string.v2_copied, Toast.LENGTH_SHORT).show()
    }

    fun share(text: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        runCatching { ctx.startActivity(Intent.createChooser(send, null)) }
    }

    fun test(links: Collection<String>) {
        if (testing == null) V2Tester.start(ctx, links)
    }

    fun deleteSub(sub: V2Sub) = V2Store.update(ctx) { s -> s.copy(subs = s.subs.filter { it.url != sub.url }) }

    fun saveNode(old: String, link: String) {
        if (nodeName(link) == null) { message = nothing; return }
        message = null
        V2Store.update(ctx) { s ->
            // An edited proxy of a subscription is kept as a manual copy: an update would undo the change.
            val manual = if (old in s.manual) s.manual.map { if (it == old) link else it } else s.manual + link
            val next = s.copy(manual = manual.distinct())
            if (s.selected == old) next.copy(selected = link) else next
        }
    }

    fun saveSub(old: V2Sub, name: String, url: String) {
        val valid = url.startsWith("http://", true) || url.startsWith("https://", true)
        if (!valid || (url != old.url && d.subs.any { it.url == url })) { message = nothing; return }
        message = null
        V2Store.update(ctx) { s -> s.copy(subs = s.subs.map { if (it.url == old.url) it.copy(url = url, name = name) else it }) }
        if (url != old.url) { picked = url; loadSub(url) }
    }

    if (subsPage) Dialog(onDismissRequest = { subsPage = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BackHandler { subsPage = false }
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            LazyColumn(
                Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 12.dp)
            ) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            IconBtn(Ico.BACK, { subsPage = false })
                            Text(stringResource(R.string.v2_subs), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                            IconBtn(Ico.PLUS, { addSub = true }, enabled = !busy)
                        }
                        TonalPill(Ico.REFRESH, stringResource(R.string.v2_update_all), enabled = !busy && d.subs.isNotEmpty()) { updateAll() }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            TonalPill(Ico.UP, stringResource(R.string.app_backup_short_save)) { backup.save() }
                            TonalPill(Ico.DOWN, stringResource(R.string.app_backup_short_restore)) { backup.restore() }
                        }
                        if (busy) Hint(stringResource(R.string.v2_loading))
                        message?.let { Hint(it, error = true) }
                        if (d.subs.isEmpty()) Hint(stringResource(R.string.v2_no_subs))
                    }
                }
                items(d.subs, key = { it.url }) { sub ->
                    AppCard {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(subTitle(sub), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                sub.url, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            val date = if (sub.updated > 0) " · " + DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(sub.updated)) else ""
                            Hint(stringResource(R.string.v2_sub_count, sub.links.size) + date)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                IconBtn(Ico.REFRESH, { loadSub(sub.url) }, enabled = !busy)
                                IconBtn(Ico.SHARE, { share(sub.url) })
                                IconBtn(Ico.COPY, { copy(sub.url) })
                                IconBtn(Ico.EDIT, { editSub = sub })
                                IconBtn(Ico.TRASH, { dropSub = sub }, tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
    }

    // Declared after the page, so that they open on top of it.
    if (addSub) {
        var name by remember { mutableStateOf("") }
        var url by remember { mutableStateOf("") }
        EditDialog(
            title = R.string.v2_sub_add,
            onDismiss = { addSub = false },
            onSave = {
                addSub = false
                val u = url.trim()
                if (u.startsWith("http://", true) || u.startsWith("https://", true)) loadSub(u, name.trim()) else message = nothing
            },
        ) {
            TextRow(stringResource(R.string.v2_name), name) { name = it }
            TextRow(stringResource(R.string.v2_link), url, "https://…", singleLine = false, maxHeight = 160.dp) { url = it }
        }
    }

    dropSub?.let { sub ->
        AlertDialog(
            onDismissRequest = { dropSub = null },
            title = { Text(subTitle(sub)) },
            text = { Text(stringResource(R.string.v2_sub_delete_ask)) },
            confirmButton = { TextButton(onClick = { dropSub = null; deleteSub(sub) }) { Text(stringResource(R.string.v2_yes)) } },
            dismissButton = { TextButton(onClick = { dropSub = null }) { Text(stringResource(R.string.v2_no)) } },
        )
    }

    editNode?.let { old ->
        val oldName = remember(old) { nodeName(old)?.first.orEmpty() }
        var name by remember(old) { mutableStateOf(oldName) }
        var link by remember(old) { mutableStateOf(old) }
        EditDialog(
            onDismiss = { editNode = null },
            onSave = {
                editNode = null
                val typed = link.trim()
                saveNode(old, if (name.trim() != oldName && name.isNotBlank()) renameLink(typed, name.trim()) else typed)
            },
        ) {
            TextRow(stringResource(R.string.v2_name), name) { name = it }
            TextRow(stringResource(R.string.v2_link), link, singleLine = false, maxHeight = 160.dp) { link = it }
            if (old !in d.manual) Hint(stringResource(R.string.v2_edit_copy_hint))
        }
    }

    editSub?.let { old ->
        var name by remember(old.url) { mutableStateOf(old.name) }
        var url by remember(old.url) { mutableStateOf(old.url) }
        EditDialog(onDismiss = { editSub = null }, onSave = { editSub = null; saveSub(old, name.trim(), url.trim()) }) {
            TextRow(stringResource(R.string.v2_name), name) { name = it }
            TextRow(stringResource(R.string.v2_link), url, singleLine = false, maxHeight = 160.dp) { url = it }
        }
    }

    if (askDelete) AlertDialog(
        onDismissRequest = { askDelete = false },
        text = { Text(stringResource(R.string.v2_remove_all_ask)) },
        confirmButton = {
            TextButton(onClick = {
                askDelete = false
                V2Tester.stop()
                V2Store.update(ctx) { V2Data(sorted = it.sorted) }
            }) { Text(stringResource(R.string.v2_yes)) }
        },
        dismissButton = { TextButton(onClick = { askDelete = false }) { Text(stringResource(R.string.v2_no)) } },
    )

    @Composable
    fun Entry(text: Int, enabled: Boolean = true, onClick: () -> Unit) {
        DropdownMenuItem(text = { Text(stringResource(text)) }, enabled = enabled, onClick = { menu = false; onClick() })
    }

    LazyColumn(
        Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 12.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconBtn(Ico.BACK, onClose)
                    Text(stringResource(R.string.v2_title), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    Box {
                        IconBtn(Ico.MORE, { menu = true })
                        DropdownMenu(menu, { menu = false }) {
                            Entry(R.string.v2_subs) { subsPage = true }
                            Entry(R.string.v2_update_all, !busy) { updateAll() }
                            Entry(R.string.v2_paste, !busy) { paste() }
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.v2_sort)) },
                                trailingIcon = { if (d.sorted) Icon8(Ico.CHECK, MaterialTheme.colorScheme.primary) },
                                onClick = { menu = false; V2Store.update(ctx) { it.copy(sorted = !it.sorted) } },
                            )
                            Entry(R.string.v2_remove_failed, testing == null) { remove(d.delays.filterValues { it < 0 }.keys) }
                            Entry(R.string.v2_remove_dup, testing == null) { removeDuplicates() }
                            Entry(R.string.v2_remove_all) { askDelete = true }
                            Entry(R.string.app_backup_save) { backup.save() }
                            Entry(R.string.app_backup_restore) { backup.restore() }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TonalPill(Ico.QR, stringResource(R.string.v2_scan), enabled = !busy) { scan() }
                    if (testing == null) TonalPill(Ico.BOLT, stringResource(R.string.v2_test), enabled = shown.isNotEmpty()) { V2Tester.start(ctx, shown.map { it.first }) }
                    else TonalPill(Ico.PAUSE, stringResource(R.string.v2_test_stop)) { V2Tester.stop() }
                }
                SwitchRow(stringResource(R.string.v2_auto), d.selected.isEmpty()) { auto ->
                    // Off = keep one proxy: the fastest tested one, else the first.
                    V2Store.update(ctx) { s ->
                        s.copy(selected = if (auto) "" else s.all.minByOrNull { V2Pick.rank(s.delays[it]) } ?: "")
                    }
                }
                Hint(stringResource(R.string.v2_auto_hint))
                testing?.let { (done, total) -> Hint(stringResource(R.string.v2_testing, done, total)) }
                TextRow(
                    stringResource(R.string.v2_add), input, "vless:// · vmess:// · https://…",
                    singleLine = false, maxHeight = 140.dp
                ) { input = it }
                TonalPill(Ico.CHECK, stringResource(if (busy) R.string.v2_loading else R.string.v2_add_btn), enabled = !busy && input.isNotBlank()) { add(input) }
                TonalPill(Ico.PASTE, stringResource(R.string.v2_paste), enabled = !busy) { paste() }
                message?.let { Hint(it, error = true) }
            }
        }
        if (d.subs.isNotEmpty()) item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SubTab("${stringResource(R.string.v2_all)} (${d.all.size})", tab == TAB_ALL, { picked = TAB_ALL }, { picked = TAB_ALL; tabMenu = true })
                    if (d.manual.isNotEmpty()) SubTab(
                        "${stringResource(R.string.v2_manual)} (${d.manual.size})", tab == TAB_MANUAL,
                        { picked = TAB_MANUAL }, { picked = TAB_MANUAL; tabMenu = true },
                    )
                    d.subs.forEach { sub ->
                        SubTab("${subTitle(sub)} (${sub.links.size})", tab == sub.url, { picked = sub.url }, { picked = sub.url; tabMenu = true })
                    }
                }
                Box {
                    IconBtn(Ico.MORE, { tabMenu = true })
                    DropdownMenu(tabMenu, { tabMenu = false }) {
                        @Composable
                        fun Item(text: Int, enabled: Boolean = true, onClick: () -> Unit) {
                            DropdownMenuItem(text = { Text(stringResource(text)) }, enabled = enabled, onClick = { tabMenu = false; onClick() })
                        }
                        Item(R.string.v2_test, testing == null) { test(shown.map { it.first }) }
                        if (tabSub != null) {
                            Item(R.string.v2_update, !busy) { loadSub(tabSub.url) }
                            Item(R.string.v2_share) { share(tabSub.url) }
                            Item(R.string.v2_copy) { copy(tabSub.url) }
                            Item(R.string.v2_edit) { editSub = tabSub }
                            Item(R.string.v2_delete) { dropSub = tabSub }
                        } else {
                            if (tab == TAB_ALL) Item(R.string.v2_update_all, !busy) { updateAll() }
                            Item(R.string.v2_share, shown.isNotEmpty()) { share(shown.joinToString("\n") { it.first }) }
                            Item(R.string.v2_copy, shown.isNotEmpty()) { copy(shown.joinToString("\n") { it.first }) }
                        }
                    }
                }
            }
        }
        items(shown, key = { it.first }) { (link, info) ->
            val ms = d.delays[link]
            val ping = when {
                ms == null -> null
                ms < 0 -> stringResource(R.string.v2_failed_mark)
                else -> "\u2066$ms ms\u2069"
            }
            val delete: (() -> Unit)? = if (link in d.manual) ({ V2Store.remove(ctx, setOf(link)) }) else null
            V2Item(
                info.first, info.second, ping, pingColor(ms), d.selected == link, delete,
                actions = listOf(
                    R.string.v2_test_one to { test(listOf(link)) },
                    R.string.v2_share to { share(link) },
                    R.string.v2_copy to { copy(link) },
                    R.string.v2_edit to { editNode = link },
                    R.string.v2_delete to { V2Store.remove(ctx, setOf(link)) },
                ),
            ) { V2Store.update(ctx) { it.copy(selected = link) } }
        }
    }
}

/** Green up to 800 ms, orange up to 1500 ms, red above that and for a failed test. */
@Composable
private fun pingColor(ms: Int?): Color = when {
    ms == null || ms < 0 || ms > 1500 -> MaterialTheme.colorScheme.error
    ms > 800 -> Color(0xFFE68A00)
    else -> Color(0xFF22A862)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun V2Item(title: String, kind: String, ping: String?, color: Color, selected: Boolean, onDelete: (() -> Unit)?, actions: List<Pair<Int, () -> Unit>>, onPick: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    AppCard {
        DropdownMenu(menu, { menu = false }) {
            actions.forEach { (text, run) -> DropdownMenuItem(text = { Text(stringResource(text)) }, onClick = { menu = false; run() }) }
        }
        Row(Modifier.fillMaxWidth().combinedClickable(onClick = onPick, onLongClick = { menu = true }).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Hint(kind)
                    if (ping != null) Text(ping, color = color, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                }
            }
            if (selected) Icon8(Ico.CHECK, MaterialTheme.colorScheme.primary)
            if (onDelete != null) IconBtn(Ico.TRASH, onDelete, tint = MaterialTheme.colorScheme.error)
        }
    }
}

private const val TAB_ALL = "all"
private const val TAB_MANUAL = "manual"

private fun subTitle(sub: V2Sub) = sub.name.ifEmpty { runCatching { java.net.URI(sub.url).host }.getOrNull() ?: sub.url }

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SubTab(text: String, selected: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Text(
        text,
        Modifier.clip(RoundedCornerShape(50)).background(if (selected) c.primary else c.surfaceContainerHigh)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick).padding(horizontal = 14.dp, vertical = 9.dp),
        color = if (selected) c.onPrimary else c.onSurface, style = MaterialTheme.typography.bodySmall, maxLines = 1,
    )
}

@Composable
private fun EditDialog(onDismiss: () -> Unit, onSave: () -> Unit, title: Int = R.string.v2_edit, content: @Composable () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { content() } },
        confirmButton = { TextButton(onClick = onSave) { Text(stringResource(R.string.v2_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** [link] under another name: vmess (old style) and JSON outbounds keep it inside, the others after "#". */
private fun renameLink(link: String, name: String): String {
    val scheme = link.substringBefore("://").lowercase()
    val field = when {
        scheme == "vmess" && '@' !in link.substringAfter("://").substringBefore('#').substringBefore('?') -> "ps"
        scheme == "singbox" -> "name"
        else -> return link.substringBefore('#') + "#" + Uri.encode(name)
    }
    return runCatching {
        val o = JSONObject(String(V2Links.b64d(link.substringAfter("://").substringBefore('#')), Charsets.UTF_8)).put(field, name)
        val flags = if (scheme == "singbox") Base64.NO_WRAP or Base64.URL_SAFE or Base64.NO_PADDING else Base64.NO_WRAP
        "$scheme://" + Base64.encodeToString(o.toString().toByteArray(), flags)
    }.getOrDefault(link)
}
