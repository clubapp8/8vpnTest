package app.vpn8

import android.app.Activity
import android.content.Context
import android.util.Base64
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

private object AppBackupCrypto : BackupCrypto("8VPNCF1")

/** Settings, Firefox accounts and/or V2Ray proxies in one password-locked file. */
object AppBackup {
    private const val FORMAT = "8vpn-backup"
    private const val MAX_BYTES = 32 * 1024 * 1024

    /** What a file holds; a part that was not saved is null. */
    class Content(val settings: JSONObject?, val firefox: ByteArray?, val proxies: V2Data?)

    private val lantern = setOf("server", "server_cc", "server_city", "smart_routing", "ad_block", "skip_direct")

    /** Preferences file -> the keys that are settings. */
    private val stores: Map<String, (String) -> Boolean> = mapOf(
        "settings" to { k -> k != "schema" },
        "warp" to { _ -> true },
        "openrung" to { k -> k in setOf("broker", "prefer_ipv4", "refresh_hours", "choice") },
        "lantern" to { k -> k in lantern || k in setOf("auto_switch", "auto_switch_order", "auto_switch_skip", "auto_return") },
        "lantern_hs" to { k -> k in lantern },
    )

    private fun prefs(ctx: Context, name: String) = ctx.getSharedPreferences(name, Context.MODE_PRIVATE)

    private fun settings(ctx: Context): JSONObject {
        val all = JSONObject()
        for ((name, wanted) in stores) {
            val o = JSONObject()
            for ((k, v) in prefs(ctx, name).all) {
                if (!wanted(k)) continue
                val (type, value) = when (v) {
                    is Boolean -> "b" to v
                    is Int -> "i" to v
                    is Long -> "l" to v
                    is String -> "s" to v
                    is Set<*> -> "set" to JSONArray(v.toList())
                    else -> continue
                }
                o.put(k, JSONObject().put("t", type).put("v", value))
            }
            all.put(name, o)
        }
        return all
    }

    /** Replaces the settings. Everything is read before anything is written. */
    fun applySettings(ctx: Context, saved: JSONObject) {
        val edits = stores.mapNotNull { (name, wanted) ->
            val o = saved.optJSONObject(name) ?: return@mapNotNull null
            val p = prefs(ctx, name)
            val e = p.edit()
            p.all.keys.filter(wanted).forEach { e.remove(it) }
            for (k in o.keys()) {
                if (!wanted(k)) continue
                val x = o.getJSONObject(k)
                when (x.getString("t")) {
                    "b" -> e.putBoolean(k, x.getBoolean("v"))
                    "i" -> e.putInt(k, x.getInt("v"))
                    "l" -> e.putLong(k, x.getLong("v"))
                    "s" -> e.putString(k, x.getString("v"))
                    "set" -> e.putStringSet(k, strings(x.getJSONArray("v")).toSet())
                }
            }
            e
        }
        edits.forEach { it.apply() }
        SettingsStore.reload()
        WarpStore.reload()
    }

    fun export(ctx: Context, password: String, withSettings: Boolean, firefox: ByteArray?, withV2ray: Boolean): ByteArray {
        val root = JSONObject().put("format", FORMAT).put("version", 2)
        if (withSettings) root.put("prefs", settings(ctx))
        if (firefox != null) root.put("firefox", Base64.encodeToString(firefox, Base64.NO_WRAP))
        if (withV2ray) {
            val d = V2Store.load(ctx)
            val subs = JSONArray()
            d.subs.forEach {
                subs.put(JSONObject().put("url", it.url).put("name", it.name).put("updated", it.updated).put("links", JSONArray(it.links)))
            }
            root.put("v2ray", JSONObject().put("manual", JSONArray(d.manual)).put("subs", subs).put("selected", d.selected).put("sorted", d.sorted))
        }
        return AppBackupCrypto.encrypt(root.toString().toByteArray(), password)
    }

    private fun strings(a: JSONArray) = (0 until a.length()).map { a.getString(it) }

    private fun proxies(v2: JSONObject): V2Data {
        val subs = v2.getJSONArray("subs")
        return V2Data(
            manual = strings(v2.getJSONArray("manual")),
            subs = (0 until subs.length()).map {
                val s = subs.getJSONObject(it)
                V2Sub(s.getString("url"), strings(s.getJSONArray("links")), s.optLong("updated"), s.optString("name"))
            },
            selected = v2.optString("selected"),
            sorted = v2.optBoolean("sorted"),
        )
    }

    /** The file's content, or null when the password is wrong or it is not such a backup. */
    fun open(blob: ByteArray, password: String): Content? = runCatching {
        if (!AppBackupCrypto.isEncrypted(blob)) return@runCatching null
        val root = JSONObject(String(AppBackupCrypto.decrypt(blob, password) ?: return@runCatching null))
        if (root.getString("format") != FORMAT) return@runCatching null
        val firefox = root.optString("firefox").takeIf { it.isNotEmpty() }?.let { Base64.decode(it, Base64.NO_WRAP) }
        val v2 = root.optJSONObject("v2ray")?.let { proxies(it) }
        val prefs = root.optJSONObject("prefs")
        if (prefs == null && firefox == null && v2 == null) null else Content(prefs, firefox, v2)
    }.getOrNull()

    /** Proxies and subscriptions are merged, so none is lost. */
    fun mergeProxies(ctx: Context, b: V2Data) = V2Store.update(ctx) { old ->
        old.copy(
            manual = (old.manual + b.manual).distinct(),
            subs = old.subs + b.subs.filter { s -> old.subs.none { it.url == s.url } },
            selected = old.selected.ifEmpty { b.selected },
        )
    }

    fun read(ctx: Context, uri: android.net.Uri): ByteArray? = runCatching {
        ctx.contentResolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > MAX_BYTES) return@runCatching null
            }
            out.toByteArray()
        }
    }.getOrNull()
}

class AppBackupActions(val save: () -> Unit, val restore: () -> Unit)

@Composable
private fun PartRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.toggleable(value = checked, onValueChange = onChange), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, onCheckedChange = null)
        Text("  $label")
    }
}

/** The file pickers and dialogs of the backup. */
@Composable
fun rememberAppBackup(): AppBackupActions {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    var opened by remember { mutableStateOf<ByteArray?>(null) }
    var content by remember { mutableStateOf<AppBackup.Content?>(null) }
    var pending by remember { mutableStateOf<ByteArray?>(null) }
    var pass by remember { mutableStateOf("") }
    var pass2 by remember { mutableStateOf("") }
    var cfg by remember { mutableStateOf(true) }
    var fx by remember { mutableStateOf(true) }
    var v2 by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }

    fun toast(text: String) = Toast.makeText(ctx, text, Toast.LENGTH_LONG).show()
    fun say(id: Int) = toast(ctx.getString(id))
    fun close() { saving = false; opened = null; pass = ""; pass2 = "" }

    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val bytes = pending
        pending = null
        if (uri != null) scope.launch {
            val ok = bytes != null && withContext(Dispatchers.IO) {
                runCatching { ctx.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } != null }.getOrDefault(false)
            }
            say(if (ok) R.string.app_backup_saved else R.string.app_backup_failed)
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            opened = withContext(Dispatchers.IO) { AppBackup.read(ctx, uri) }
            if (opened == null) say(R.string.app_backup_failed)
        }
    }

    fun export(password: String, withCfg: Boolean, withFx: Boolean, withV2: Boolean) = scope.launch {
        busy = true
        say(R.string.app_backup_wait)
        var zip: ByteArray? = null
        if (withFx) zip = Fx.withApi(ctx) { it.backupExport() }
        if (withFx && zip == null) say(R.string.app_backup_fx_failed)
        else {
            pending = withContext(Dispatchers.Default) { runCatching { AppBackup.export(ctx, password, withCfg, zip, withV2) }.getOrNull() }
            if (pending != null) create.launch("8vpn-backup.8vbk") else say(R.string.app_backup_failed)
        }
        busy = false
    }

    fun restore(c: AppBackup.Content, withCfg: Boolean, withFx: Boolean, withV2: Boolean) = scope.launch {
        busy = true
        val done = mutableListOf<String>()
        val saved = c.settings
        var reloaded = false
        if (withCfg && saved != null) {
            done += if (Engine.status.value.phase != Phase.IDLE) ctx.getString(R.string.app_backup_connected)
            else {
                reloaded = runCatching { AppBackup.applySettings(ctx, saved) }.isSuccess
                ctx.getString(if (reloaded) R.string.app_backup_cfg_done else R.string.app_backup_cfg_failed)
            }
        }
        val proxies = c.proxies
        if (withV2 && proxies != null) {
            val ok = runCatching { AppBackup.mergeProxies(ctx, proxies) }.isSuccess
            done += ctx.getString(if (ok) R.string.app_backup_v2_done else R.string.app_backup_v2_failed)
        }
        val zip = c.firefox
        if (withFx && zip != null) {
            val r = Fx.withApi(ctx) { it.backupImport(zip) }
            done += if (r != null && r.ok) ctx.getString(R.string.fx_backup_imported, r.added, r.updated)
            else ctx.getString(R.string.app_backup_fx_failed)
        }
        toast(done.joinToString("\n"))
        busy = false
        if (reloaded) (ctx as? Activity)?.recreate() // the language may have changed
    }

    if (saving || opened != null) {
        val valid = if (saving) (cfg || fx || v2) && pass.length >= 6 && pass == pass2 else pass.isNotEmpty()
        AlertDialog(
            onDismissRequest = { close() },
            title = { Text(stringResource(R.string.app_backup_pass_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (saving) {
                        PartRow(stringResource(R.string.settings), cfg) { cfg = it }
                        PartRow("Firefox", fx) { fx = it }
                        PartRow("V2Ray", v2) { v2 = it }
                        Hint(stringResource(R.string.app_backup_pass_rule))
                    }
                    TextRow(stringResource(R.string.app_backup_pass), pass, "", password = true) { pass = it }
                    if (saving) TextRow(stringResource(R.string.app_backup_pass2), pass2, "", password = true, isError = pass2.isNotEmpty() && pass != pass2) { pass2 = it }
                }
            },
            confirmButton = {
                TextButton(enabled = valid, onClick = {
                    val password = pass
                    val blob = opened
                    val exporting = saving
                    close()
                    if (exporting) export(password, cfg, fx, v2)
                    else if (blob != null) scope.launch {
                        val c = withContext(Dispatchers.Default) { AppBackup.open(blob, password) }
                        if (c == null) say(R.string.app_backup_wrong)
                        else {
                            cfg = c.settings != null
                            fx = c.firefox != null
                            v2 = c.proxies != null
                            content = c
                        }
                    }
                }) { Text(stringResource(R.string.app_backup_go)) }
            },
            dismissButton = { TextButton(onClick = { close() }) { Text(stringResource(R.string.app_backup_cancel)) } },
        )
    }

    content?.let { c ->
        AlertDialog(
            onDismissRequest = { content = null },
            title = { Text(stringResource(R.string.app_backup_ask)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (c.settings != null) PartRow(stringResource(R.string.settings), cfg) { cfg = it }
                    if (c.firefox != null) PartRow("Firefox", fx) { fx = it }
                    c.proxies?.let { p -> PartRow("V2Ray (${p.all.size})", v2) { v2 = it } }
                    Hint(stringResource(R.string.app_backup_text))
                }
            },
            confirmButton = {
                TextButton(enabled = cfg || fx || v2, onClick = { content = null; restore(c, cfg, fx, v2) }) { Text(stringResource(R.string.app_backup_go)) }
            },
            dismissButton = { TextButton(onClick = { content = null }) { Text(stringResource(R.string.app_backup_cancel)) } },
        )
    }

    return AppBackupActions(
        save = { if (!busy) { close(); cfg = true; fx = true; v2 = true; saving = true } },
        restore = { if (!busy) { close(); pick.launch(arrayOf("*/*")) } },
    )
}
