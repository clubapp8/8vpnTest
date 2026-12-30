package app.vpn8

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.runtime.mutableFloatStateOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// Mozilla's own names and links are the only ones this feature shows.
const val MOZILLA_URL = "https://www.mozilla.org"
const val FX_ACCOUNTS_MOZILLA = "https://accounts.mozilla.org"
const val FX_ACCOUNTS_FIREFOX = "https://accounts.firefox.com"
const val TEMP_MAIL_URL = "https://boomlify.com/"

private fun up(f: (Settings) -> Settings) = SettingsStore.update(f)

// ───────────────────────── Firefox panel (Home and Settings) ─────────────────────────

/** Server choice: Auto, Fast, or a country picked from Mozilla's list. */
@Composable
fun FxServerFields(s: Settings, enabled: Boolean) {
    var dialog by remember { mutableStateOf(false) }
    Field(stringResource(R.string.fx_server)) {
        Chips(
            listOf(
                "auto" to stringResource(R.string.fx_mode_auto),
                "fast" to stringResource(R.string.fx_mode_fast),
                "pick" to stringResource(R.string.fx_mode_pick),
            ),
            s.fxMode, enabled
        ) { v ->
            up { it.copy(fxMode = v) }
            // Choosing "pick" with no country yet opens the list at once.
            if (v == "pick" && s.fxCountry.isBlank()) dialog = true
        }
        Hint(
            stringResource(
                when (s.fxMode) {
                    "fast" -> R.string.fx_mode_fast_hint
                    "pick" -> R.string.fx_mode_pick_hint
                    else -> R.string.fx_mode_auto_hint
                }
            )
        )
    }
    // Always visible right under Auto / Fast / Choose (like the Psiphon region row): tapping it opens the
    // list, and picking a location switches the mode to "Choose" by itself (see onPick below).
    FxLocationButton(s, enabled) { dialog = true }
    if (dialog) {
        FxLocationDialog(
            current = if (s.fxMode == "pick") s.fxCountry else "",
            onPick = { cc -> up { it.copy(fxMode = "pick", fxCountry = cc) }; dialog = false },
            onDismiss = { dialog = false }
        )
    }
}

@Composable
private fun FxLocationButton(s: Settings, enabled: Boolean, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    // Only a location that is really in use (mode "Choose") is shown as picked; with Auto / Fast the row is a prompt.
    val has = s.fxMode == "pick" && s.fxCountry.length == 2
    val text = if (has) PsiphonRegions.name(s.fxCountry, s.language) + "  (${s.fxCountry.uppercase()})" else stringResource(R.string.fx_pick_location)
    Field(stringResource(R.string.fx_location)) {
        Row(
            Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.5f).clip(RoundedCornerShape(14.dp)).background(c.surfaceContainerHigh)
                .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(if (has) PsiphonRegions.flag(s.fxCountry) else "🌐", fontSize = 20.sp)
            Spacer(Modifier.width(12.dp))
            Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Icon8(Ico.CHEVRON, c.onSurfaceVariant, 20.dp, Modifier.rotate(-90f))
        }
    }
}

/** Country list from Mozilla's server list (the core fetches it); the last list is kept for offline use. */
@Composable
fun FxLocationDialog(
    current: String,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
    autoSelected: Boolean = false,
    onAuto: (() -> Unit)? = null,
) {
    val ctx = LocalContext.current
    val lang = SettingsStore.current.language
    var q by remember { mutableStateOf("") }
    var list by remember { mutableStateOf(FxLocationCache.load(ctx)) }
    var loading by remember { mutableStateOf(Fx.cachedAccounts.value == null) }
    remember { Fx.refresh(ctx) } // is there a stored account? known before the core answers
    var failed by remember { mutableStateOf(false) }
    var pinging by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val connected = Fx.session?.alive == true && Engine.status.value.phase == Phase.CONNECTED

    LaunchedEffect(Unit) {
        val r = Fx.withApi(ctx) { it.locations() }
        if (r != null && r.isNotEmpty()) {
            list = r
            FxLocationCache.save(ctx, r)
        } else if (list.isEmpty()) {
            failed = true
        }
        loading = false
    }
    DisposableEffect(Unit) { onDispose { if (Engine.status.value.phase == Phase.IDLE) Fx.releaseManagement() } }

    val shown = list.filter { !it.recommended }.sortedWith(compareBy({ if (it.pingMs > 0) 0 else 1 }, { it.pingMs })).filter {
        q.isBlank() || it.name.contains(q, true) || it.code.contains(q, true) || it.city.contains(q, true) ||
            PsiphonRegions.name(it.code, lang).contains(q, true)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
        title = { Text(stringResource(R.string.fx_location), fontWeight = FontWeight.Bold) },
        text = {
            Column {
                SearchField(q, { q = it }, stringResource(R.string.search))
                Spacer(Modifier.height(8.dp))
                if (connected) {
                    TonalPill(Ico.BOLT, stringResource(if (pinging) R.string.ping_testing else R.string.fx_ping_all), enabled = !pinging) {
                        pinging = true
                        scope.launch {
                            val r = Fx.withApi(ctx) { c -> if (c.pingLocations()) c.locations() else null }
                            if (r != null) { list = r; FxLocationCache.save(ctx, r) }
                            pinging = false
                        }
                    }
                } else {
                    Hint(stringResource(R.string.fx_ping_need_connect))
                }
                Spacer(Modifier.height(8.dp))
                if (loading && list.isEmpty()) Hint(stringResource(R.string.fx_loading_locations))
                if (failed) Hint(stringResource(R.string.fx_locations_failed), error = true)
                LazyColumn(Modifier.height(320.dp)) {
                    if (onAuto != null) item {
                        FxLocationRow("🌐", stringResource(R.string.fx_mode_auto), autoSelected, onAuto)
                    }
                    items(shown) { loc ->
                        val name = PsiphonRegions.name(loc.code, lang).let { if (it == loc.code) loc.name else it }
                        FxLocationRow(
                            PsiphonRegions.flag(loc.code),
                            name + (if (loc.city.isNotBlank()) " · ${loc.city}" else "") +
                                (if (loc.pingMs > 0) "  ·  ${loc.pingMs} ms" else if (loc.pingError.isNotBlank()) "  ·  ✕" else ""),
                            loc.code.equals(current, true)
                        ) { onPick(loc.code) }
                    }
                }
            }
        }
    )
}

@Composable
private fun FxLocationRow(flag: String, name: String, selected: Boolean, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(12.dp))
            .background(if (selected) c.primary.copy(alpha = 0.14f) else androidx.compose.ui.graphics.Color.Transparent)
            .clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(flag, fontSize = 22.sp)
        Spacer(Modifier.width(12.dp))
        Text(name, Modifier.weight(1f), color = if (selected) c.primary else c.onSurface)
        if (selected) Icon8(Ico.CHECK, c.primary, 18.dp, strokeW = 2.6f)
    }
}

/** The account line shown in the Firefox panel and in Settings: who is signed in, or a way to sign in. */
@Composable
fun FxAccountRow(openAccount: () -> Unit) {
    val ctx = LocalContext.current
    val has by Fx.hasAccount.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { Fx.refresh(ctx) }
    ActionRow(Ico.LOCK, stringResource(if (has) R.string.fx_account_manage else R.string.fx_account_add), onClick = openAccount)
}

// ───────────────────────── "You need an account" ─────────────────────────

/** Tells the person to make a Firefox Account, with buttons to Mozilla's sign-up pages and a temporary mail. */
@Composable
fun FxNoAccountCard(openAccount: (() -> Unit)?) {
    val c = MaterialTheme.colorScheme
    AppCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.fx_noacc_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = c.primary)
            Text(stringResource(R.string.fx_noacc_text), style = MaterialTheme.typography.bodyMedium)
            FxLinks()
            if (openAccount != null) {
                TonalPill(Ico.LOCK, stringResource(R.string.fx_signin_here), onClick = openAccount)
            }
        }
    }
}

/** The three buttons: Mozilla's two account sites and the temporary mail. */
@Composable
fun FxLinks() {
    val uri = LocalUriHandler.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        UrlButton(stringResource(R.string.fx_create_account), "accounts.mozilla.org") { uri.openUri(FX_ACCOUNTS_MOZILLA) }
        UrlButton(stringResource(R.string.fx_create_account), "accounts.firefox.com") { uri.openUri(FX_ACCOUNTS_FIREFOX) }
        UrlButton(stringResource(R.string.fx_temp_mail), "boomlify.com") { uri.openUri(TEMP_MAIL_URL) }
        Hint(stringResource(R.string.fx_temp_mail_note))
    }
}

@Composable
private fun UrlButton(title: String, host: String, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surfaceContainerHigh)
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(c.primary.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
            Icon8(Ico.GLOBE, c.primary, 20.dp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Text(host, fontSize = 12.sp, color = c.onSurfaceVariant, fontFamily = FontFamily.Monospace)
        }
        Icon8(Ico.CHEVRON, c.onSurfaceVariant, 20.dp, Modifier.rotate(-90f))
    }
}

// ───────────────────────── Account screen ─────────────────────────

@Composable
fun FxAccountScreen(back: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val c = MaterialTheme.colorScheme
    var accounts by remember { mutableStateOf<List<FxAccountInfo>?>(Fx.cachedAccounts.value) }
    var threshold by remember { mutableFloatStateOf(95f) }
    var failRemain by remember { mutableStateOf(-1) }
    var failNext by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var coreFailed by remember { mutableStateOf(false) }
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var answer by remember { mutableStateOf("") }
    var flow by remember { mutableStateOf<FxSignIn?>(null) }
    var busy by remember { mutableStateOf(false) }
    var addMore by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf<FxAccountInfo?>(null) }
    var browserOpen by remember { mutableStateOf(false) }

    // Account actions: the account being worked on, and the last result shown at the top.
    var workingId by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var noticeError by remember { mutableStateOf(false) }
    // Every error opens as a floating window in the middle of the screen (like a system message) with an OK
    // button, so it cannot be missed (a red line at the top of a long page was out of sight).
    var errorDialog by remember { mutableStateOf<String?>(null) }
    var flowTick by remember { mutableStateOf(0) }

    // Backup and restore.
    var backupBusy by remember { mutableStateOf(false) }
    var exportAsk by remember { mutableStateOf(false) }
    var exportPass by remember { mutableStateOf("") }
    var exportPass2 by remember { mutableStateOf("") }
    var pendingExport by remember { mutableStateOf<ByteArray?>(null) }
    var importLocked by remember { mutableStateOf<ByteArray?>(null) }
    var importPass by remember { mutableStateOf("") }
    var importZip by remember { mutableStateOf<ByteArray?>(null) }
    var importPeek by remember { mutableStateOf<FirefoxCore.BackupPeek?>(null) }

    fun say(text: String, error: Boolean = false) {
        if (error) {
            notice = null
            noticeError = false
            errorDialog = text
        } else {
            notice = text
            noticeError = false
        }
    }
    fun coreFailedText() = ctx.getString(R.string.fx_core_failed)

    suspend fun load() {
        val r = Fx.withApi(ctx) { it.accountList() }
        coreFailed = r == null
        // When the core cannot be reached, whatever is shown stays: the error is only a red line at the top.
        if (r != null) {
            accounts = r.accounts
            Fx.cachedAccounts.value = r.accounts
            threshold = r.thresholdPercent.toFloat().coerceIn(50f, 100f)
            failRemain = r.remainingToSwitch
            failNext = r.nextAccount
        }
        Fx.refresh(ctx)
    }
    fun reload() {
        scope.launch {
            if (accounts == null) loading = true // a refresh behind a list that is already shown must not blank the page
            load()
            loading = false
        }
    }
    LaunchedEffect(Unit) { reload() }
    // The core did not answer: try again by itself (3 s, 6 s, 9 s ... up to 15 s) until it does.
    LaunchedEffect(coreFailed, loading) {
        if (!coreFailed || loading) return@LaunchedEffect
        var wait = 3000L
        while (true) {
            delay(wait)
            load()
            if (!coreFailed) break
            wait = (wait + 3000L).coerceAtMost(15_000L)
        }
    }
    DisposableEffect(Unit) {
        onDispose { if (Engine.status.value.phase == Phase.IDLE) Fx.releaseManagement() }
    }

    // While the core works on a step, ask it again every second until it needs the person or finishes.
    LaunchedEffect(flow?.id, flow?.step) {
        val f = flow ?: return@LaunchedEffect
        if (f.id.isEmpty() || f.finished || f.waitsForPerson) return@LaunchedEffect
        while (true) {
            delay(1000)
            val n = Fx.withApi(ctx) { it.signInGet(f.id) } ?: continue
            flow = n
            if (n.finished || n.waitsForPerson) break
        }
    }
    // A sign-in that failed, or a step that was answered wrongly: tell it in the floating window.
    LaunchedEffect(flowTick, flow?.id, flow?.step, flow?.error) {
        val f = flow ?: return@LaunchedEffect
        if (f.step != "cancelled" && (f.step == "failed" || f.error.isNotBlank())) {
            errorDialog = fxErrorText(ctx, f)
        }
    }
    LaunchedEffect(flow?.step) {
        if (flow?.step == "done") {
            password = ""
            answer = ""
            email = ""
            flow = null
            addMore = false
            reload()
        }
    }

    fun start() {
        if (busy || email.isBlank() || password.isEmpty()) return
        busy = true
        scope.launch {
            val r = Fx.withApi(ctx) { it.signInStart(email.trim(), password) }
            flow = r ?: FxSignIn("", "failed", "", coreFailedText(), "", "")
            flowTick++
            busy = false
        }
    }

    fun send() {
        val f = flow ?: return
        if (busy || answer.isBlank()) return
        busy = true
        scope.launch {
            val sent = answer.trim()
            var r = Fx.withApi(ctx) { it.signInAnswer(f.id, sent) }
            // The core may still report the step that was just answered (same step, same picture).
            // Showing that again makes the person type the captcha twice, so wait until it moves on.
            if (r != null && r.id == f.id && r.step == f.step && r.captcha == f.captcha) {
                var tries = 0
                while (tries < 30) {
                    delay(500)
                    val n = Fx.withApi(ctx) { it.signInGet(f.id) } ?: break
                    r = n
                    if (n.step != f.step || n.captcha != f.captcha || n.error.isNotBlank()) break
                    tries++
                }
            }
            if (r != null) flow = r
            flowTick++
            answer = ""
            busy = false
        }
    }

    fun cancel() {
        val f = flow
        flow = null
        password = ""
        answer = ""
        if (f != null && f.id.isNotEmpty()) scope.launch { Fx.withApi(ctx) { it.signInCancel(f.id) } }
    }

    /** Signs an account in again: with the password the core keeps when it has one (then only a code may be asked), else the form. */
    fun signInAgain(a: FxAccountInfo) {
        if (busy) return
        email = a.email
        password = ""
        if (!a.hasPassword) {
            addMore = true
            return
        }
        busy = true
        scope.launch {
            val r = Fx.withApi(ctx) { it.signInAgain(a.id) }
            busy = false
            if (r == null) {
                flow = FxSignIn("", "failed", "", coreFailedText(), "", "")
            } else if (r.errorCode == "need_password") {
                addMore = true
            } else {
                flow = r
            }
            flowTick++
        }
    }

    /** One request about one account, then the list is read again. */
    fun act(a: FxAccountInfo, block: (FirefoxCore) -> FirefoxCore.Op) {
        if (workingId != null) return
        workingId = a.id
        notice = null
        scope.launch {
            val r = Fx.withApi(ctx) { block(it) }
            if (r == null || !r.ok) say(r?.error?.takeIf { it.isNotBlank() } ?: coreFailedText(), error = true)
            load()
            workingId = null
        }
    }

    fun move(i: Int, delta: Int) {
        val list = accounts ?: return
        val j = i + delta
        if (j !in list.indices) return
        val ids = list.map { it.id }.toMutableList()
        ids.add(j, ids.removeAt(i))
        act(list[i]) { it.setAccountOrder(ids) }
    }

    fun saveThreshold() {
        val v = threshold.toDouble()
        scope.launch {
            val r = Fx.withApi(ctx) { it.setSwitchThreshold(v) }
            if (r == null || !r.ok) say(r?.error?.takeIf { it.isNotBlank() } ?: coreFailedText(), error = true)
            else say(ctx.getString(R.string.fx_saved))
        }
    }

    // ---- Backup: saved and opened with the system's own file dialogs (no storage permission).
    val createLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val bytes = pendingExport
        pendingExport = null
        if (uri != null && bytes != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching { ctx.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } != null }.getOrDefault(false)
                }
                if (ok) say(ctx.getString(R.string.fx_backup_saved)) else say(ctx.getString(R.string.fx_backup_failed), error = true)
            }
        }
    }

    suspend fun inspectImport(zip: ByteArray) {
        val peek = Fx.withApi(ctx) { it.backupInspect(zip) }
        if (peek == null) {
            // The core did not answer: that says nothing about the file.
            say(ctx.getString(R.string.fx_core_failed), error = true)
        } else if (!peek.ok || peek.accounts.isEmpty()) {
            say(peek.error.takeIf { it.isNotBlank() } ?: ctx.getString(R.string.fx_backup_not_backup), error = true)
        } else {
            importZip = zip
            importPeek = peek
        }
    }

    val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                backupBusy = true
                val bytes = withContext(Dispatchers.IO) {
                    runCatching { ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
                }
                if (bytes == null || bytes.isEmpty() || bytes.size > 17_000_000) {
                    say(ctx.getString(R.string.fx_backup_read_failed), error = true)
                } else if (FxBackupCrypto.isEncrypted(bytes)) {
                    importPass = ""
                    importLocked = bytes
                } else if (FxBackupCrypto.isZip(bytes)) {
                    inspectImport(bytes)
                } else {
                    say(ctx.getString(R.string.fx_backup_not_backup), error = true)
                }
                backupBusy = false
            }
        }
    }

    fun startExport() {
        val pw = exportPass
        exportPass = ""
        exportPass2 = ""
        backupBusy = true
        scope.launch {
            val zip = Fx.withApi(ctx) { it.backupExport() }
            if (zip == null) {
                say(ctx.getString(R.string.fx_backup_failed), error = true)
                backupBusy = false
                return@launch
            }
            val data = if (pw.isEmpty()) zip else withContext(Dispatchers.Default) { FxBackupCrypto.encrypt(zip, pw) }
            val day = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
            pendingExport = data
            backupBusy = false
            createLauncher.launch("8VPN-accounts-$day" + if (pw.isEmpty()) ".zip" else ".8vbk")
        }
    }

    fun unlockImport() {
        val blob = importLocked ?: return
        val pw = importPass
        importPass = ""
        importLocked = null
        backupBusy = true
        scope.launch {
            val zip = withContext(Dispatchers.Default) { FxBackupCrypto.decrypt(blob, pw) }
            if (zip == null) say(ctx.getString(R.string.fx_backup_wrong), error = true) else inspectImport(zip)
            backupBusy = false
        }
    }

    fun doImport() {
        val zip = importZip ?: return
        importZip = null
        importPeek = null
        backupBusy = true
        scope.launch {
            val r = Fx.withApi(ctx) { it.backupImport(zip) }
            if (r != null && r.ok) {
                say(ctx.getString(R.string.fx_backup_imported, r.added, r.updated))
                load()
            } else {
                say(if (r == null) ctx.getString(R.string.fx_core_failed) else r.error.takeIf { it.isNotBlank() } ?: ctx.getString(R.string.fx_backup_failed), error = true)
            }
            backupBusy = false
        }
    }

    // ---- The browser sign-in page replaces this screen while it is open.
    if (browserOpen) {
        FxBrowserPage(
            email = email.trim(),
            back = { browserOpen = false },
            onDone = {
                browserOpen = false
                addMore = false
                flow = null
                password = ""
                reload()
            },
        )
        return
    }

    Page(stringResource(R.string.fx_account_title), back) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            val list = accounts.orEmpty()
            val needsSignIn = list.any { it.needsSignIn }
            val hasStored by Fx.hasAccount.collectAsStateWithLifecycle()

            notice?.let { Hint(it, error = noticeError) }

            // A thin bar that keeps its height, so nothing below it moves when the loading ends.
            Box(Modifier.fillMaxWidth().height(3.dp)) {
                if (loading && accounts == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            if (coreFailed && !loading) Hint(stringResource(R.string.fx_core_failed), error = true)

            // ---- Add account and the sites (create an account, temporary mail) in one box, at the top.
            // With nothing stored the form is there at once; it does not wait for the core to answer.
            val nothingStored = accounts == null && !hasStored
            val formOpen = nothingStored || (!loading && list.isEmpty() && !coreFailed) || needsSignIn || addMore || flow != null
            run {
                AppCard {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (formOpen) {
                            Text(stringResource(R.string.fx_signin), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = c.primary)
                            val f = flow
                            if (f == null || f.step == "failed" || f.step == "cancelled") {
                                val offerBrowser = f != null && fxBrowserMayHelp(f)
                                if (f != null) {
                                    Hint(fxErrorText(ctx, f), error = true)
                                }
                                // The in-app sign-in did not work: Mozilla's own page may.
                                if (offerBrowser) {
                                    Column(
                                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.primary.copy(alpha = 0.10f)).padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Text(stringResource(R.string.fx_browser_offer), style = MaterialTheme.typography.bodySmall)
                                        TonalPill(Ico.GLOBE, stringResource(R.string.fx_browser_signin)) { browserOpen = true }
                                    }
                                }
                                TextRow(stringResource(R.string.fx_email), email, "name@example.com", keyboard = androidx.compose.ui.text.input.KeyboardType.Email) { email = it }
                                TextRow(stringResource(R.string.fx_password), password, "", password = true) { password = it }
                                TonalPill(Ico.LOCK, stringResource(R.string.fx_signin), enabled = !busy && email.isNotBlank() && password.isNotEmpty()) { start() }
                                Hint(stringResource(R.string.fx_password_note))
                                // Always there for anyone who prefers it (the box above already holds the button after a failure).
                                if (!offerBrowser) {
                                    Text(stringResource(R.string.fx_or), style = MaterialTheme.typography.labelMedium, color = c.onSurfaceVariant)
                                    TonalPill(Ico.GLOBE, stringResource(R.string.fx_browser_signin)) { browserOpen = true }
                                    Hint(stringResource(R.string.fx_browser_note))
                                }
                            } else {
                                FxStep(f, answer, { answer = it }, busy, ::send, ::cancel)
                            }
                        } else {
                            Text(stringResource(R.string.fx_account_add), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = c.primary)
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TonalPill(Ico.LOCK, stringResource(R.string.fx_add_another)) { addMore = true; email = ""; password = "" }
                                TonalPill(Ico.GLOBE, stringResource(R.string.fx_add_browser)) { email = ""; password = ""; browserOpen = true }
                            }
                        }

                        // Sites: right under the sign-in, in the same box.
                        Box(Modifier.fillMaxWidth().height(1.dp).background(c.outlineVariant))
                        if (nothingStored || (!loading && list.isEmpty())) {
                            Text(stringResource(R.string.fx_noacc_text), style = MaterialTheme.typography.bodyMedium)
                        }
                        FxLinks()
                        if (list.isNotEmpty()) Hint(stringResource(R.string.fx_multi_note))
                    }
                }
            }

            // ---- Signed-in accounts: order, on/off, data left
            if (list.isNotEmpty()) {
                AppCard {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text(stringResource(R.string.fx_signed_in), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = c.primary)
                        list.forEachIndexed { i, a ->
                            FxAccountItem(
                                a = a, index = i, last = i == list.lastIndex,
                                working = workingId == a.id, locked = workingId != null || busy,
                                sessionRunning = Fx.sessionRunning,
                                onUp = { move(i, -1) }, onDown = { move(i, 1) },
                                onToggle = { on -> act(a) { it.setAccountEnabled(a.id, on) } },
                                onRefresh = { act(a) { it.refreshAccount(a.id) } },
                                onUseNow = { act(a) { it.activateAccount(a.id) } },
                                onSignInAgain = { signInAgain(a) },
                                onRemove = { confirmRemove = a },
                            )
                        }
                    }
                }
            }

            // ---- Daily use (chart) and the low-data alert
            if (list.isNotEmpty()) {
                FxUsageCard(list)
                FxAlertCard()
            }

            // ---- When the next account takes over
            if (list.size > 1) {
                AppCard {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.fx_threshold_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = c.primary)
                        Text(stringResource(R.string.fx_threshold_value, threshold.toInt()), fontWeight = FontWeight.SemiBold)
                        Slider(
                            value = threshold, onValueChange = { threshold = it },
                            valueRange = 50f..100f, steps = 9,
                            onValueChangeFinished = { saveThreshold() },
                        )
                        Hint(stringResource(R.string.fx_threshold_note))
                        if (failRemain >= 0) Hint(stringResource(R.string.fx_failover_left, failRemain))
                        if (failNext.isNotEmpty()) Hint(stringResource(R.string.fx_failover_next, failNext))
                    }
                }
            }

            // ---- Backup and restore: always shown; the buttons wait while the core is busy or down.
            run {
                val coreReady = !loading && !coreFailed
                AppCard {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(stringResource(R.string.fx_backup_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = c.primary)
                        Hint(stringResource(R.string.fx_backup_note))
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (list.isNotEmpty()) {
                                TonalPill(Ico.UP, stringResource(R.string.fx_backup_save), enabled = !backupBusy && coreReady) {
                                    exportPass = ""
                                    exportPass2 = ""
                                    exportAsk = true
                                }
                            }
                            TonalPill(Ico.DOWN, stringResource(R.string.fx_backup_restore), enabled = !backupBusy && coreReady) {
                                openLauncher.launch(arrayOf("*/*"))
                            }
                        }
                    }
                }
            }

            AppCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.fx_credit_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = c.primary)
                    Text(stringResource(R.string.fx_credit_text), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                    val uri = LocalUriHandler.current
                    UrlButton("Mozilla", "mozilla.org") { uri.openUri(MOZILLA_URL) }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    errorDialog?.let { msg ->
        AlertDialog(
            onDismissRequest = { errorDialog = null },
            shape = RoundedCornerShape(28.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text(stringResource(R.string.fx_error_title), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error) },
            text = { Text(msg) },
            confirmButton = { TextButton(onClick = { errorDialog = null }) { Text(stringResource(R.string.ok)) } }
        )
    }

    confirmRemove?.let { a ->
        AlertDialog(
            onDismissRequest = { confirmRemove = null },
            shape = RoundedCornerShape(28.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text(stringResource(R.string.fx_remove), fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.fx_remove_warn, a.email)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmRemove = null
                    scope.launch {
                        Fx.withApi(ctx) { it.removeAccount(a.id) }
                        reload()
                    }
                }) { Text(stringResource(R.string.confirm)) }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = null }) { Text(stringResource(R.string.cancel)) } }
        )
    }

    // Password for a new backup file (left empty, the file is not protected).
    if (exportAsk) {
        val match = exportPass == exportPass2
        val valid = exportPass.isEmpty() || (exportPass.length >= 6 && match)
        AlertDialog(
            onDismissRequest = { exportAsk = false; exportPass = ""; exportPass2 = "" },
            shape = RoundedCornerShape(28.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text(stringResource(R.string.fx_backup_pass_title), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Hint(stringResource(R.string.fx_backup_pass_rule))
                    TextRow(stringResource(R.string.fx_password), exportPass, "", password = true) { exportPass = it }
                    TextRow(stringResource(R.string.fx_backup_pass2), exportPass2, "", password = true, isError = exportPass2.isNotEmpty() && !match) { exportPass2 = it }
                    if (exportPass.isEmpty()) Hint(stringResource(R.string.fx_backup_nopass_warn), error = true)
                }
            },
            confirmButton = {
                TextButton(enabled = valid, onClick = { exportAsk = false; startExport() }) { Text(stringResource(R.string.fx_backup_save)) }
            },
            dismissButton = { TextButton(onClick = { exportAsk = false; exportPass = ""; exportPass2 = "" }) { Text(stringResource(R.string.cancel)) } }
        )
    }

    // Password of a protected backup being restored.
    if (importLocked != null) {
        AlertDialog(
            onDismissRequest = { importLocked = null; importPass = "" },
            shape = RoundedCornerShape(28.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text(stringResource(R.string.fx_backup_locked_title), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Hint(stringResource(R.string.fx_backup_locked_text))
                    TextRow(stringResource(R.string.fx_password), importPass, "", password = true) { importPass = it }
                }
            },
            confirmButton = { TextButton(enabled = importPass.isNotEmpty(), onClick = { unlockImport() }) { Text(stringResource(R.string.confirm)) } },
            dismissButton = { TextButton(onClick = { importLocked = null; importPass = "" }) { Text(stringResource(R.string.cancel)) } }
        )
    }

    // What a backup holds, before anything is taken in.
    importPeek?.let { peek ->
        AlertDialog(
            onDismissRequest = { importPeek = null; importZip = null },
            shape = RoundedCornerShape(28.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text(stringResource(R.string.fx_backup_import_title), fontWeight = FontWeight.Bold) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.fx_backup_import_text, peek.accounts.size))
                    peek.accounts.forEach { a ->
                        Column {
                            Text(a.email, fontWeight = FontWeight.SemiBold)
                            Hint(stringResource(if (a.exists) R.string.fx_backup_update else R.string.fx_backup_new))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { doImport() }) { Text(stringResource(R.string.fx_backup_import_confirm)) } },
            dismissButton = { TextButton(onClick = { importPeek = null; importZip = null }) { Text(stringResource(R.string.cancel)) } }
        )
    }
}

/** The browser sign-in can help unless the failure was the person's own input (wrong password, code or email). */
private fun fxBrowserMayHelp(f: FxSignIn): Boolean =
    f.errorCode !in setOf("no_account", "wrong_password", "wrong_code", "wrong_totp", "unblock_code_rejected", "too_many_attempts", "too_many_codes")

/** One stored account: its place in the order, a switch for it, its data, and what can be done with it. */
@Composable
private fun FxAccountItem(
    a: FxAccountInfo, index: Int, last: Boolean, working: Boolean, locked: Boolean, sessionRunning: Boolean,
    onUp: () -> Unit, onDown: () -> Unit, onToggle: (Boolean) -> Unit, onRefresh: () -> Unit, onUseNow: () -> Unit,
    onSignInAgain: () -> Unit, onRemove: () -> Unit,
) {
    val c = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.alpha(if (a.enabled) 1f else 0.7f)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(a.email, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.fx_priority, index + 1), style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant)
            }
            IconBtn(Ico.UP, onUp, enabled = !locked && index > 0)
            IconBtn(Ico.DOWN, onDown, enabled = !locked && !last)
        }
        SwitchRow(stringResource(if (a.enabled) R.string.fx_account_on else R.string.fx_account_off), a.enabled) { if (!locked) onToggle(it) }

        val status = when {
            a.needsSignIn -> stringResource(R.string.fx_status_signin)
            !a.enabled -> stringResource(R.string.fx_status_disabled)
            a.active -> stringResource(R.string.fx_status_active)
            else -> stringResource(R.string.fx_status_ready)
        }
        Text(
            if (a.needsSignIn || a.unlimited || a.limitBytes <= 0) status
            else status + "  ·  " + stringResource(R.string.fx_used, a.usedPercent.toInt()),
            style = MaterialTheme.typography.bodySmall,
            color = if (a.needsSignIn) c.error else c.onSurfaceVariant
        )
        if (!a.unlimited && a.limitBytes > 0 && !a.needsSignIn) {
            LinearProgressIndicator(
                progress = { (a.usedPercent / 100.0).toFloat().coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
            )
        }
        a.quotaText().takeIf { it.isNotEmpty() }?.let {
            Text(stringResource(R.string.fx_data_left, it), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
        }
        if (!a.needsSignIn && !a.unlimited && a.limitBytes > 0) {
            val uctx = LocalContext.current
            val today = remember(a.id, a.remainingBytes) { FxUsage.daily(uctx, a.id, 1).lastOrNull()?.bytes ?: 0L }
            Text(stringResource(R.string.fx_account_today, FxUsage.size(today)), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
        }
        if (!a.needsSignIn && a.reason.isNotBlank() && !a.status.equals("ready", ignoreCase = true)) {
            Hint(a.reason)
        }
        if (working) Hint(stringResource(R.string.fx_working))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (a.needsSignIn) TonalPill(Ico.LOCK, stringResource(R.string.fx_signin_again), enabled = !locked, onClick = onSignInAgain)
            else TonalPill(Ico.REFRESH, stringResource(R.string.fx_refresh_data), enabled = !locked, onClick = onRefresh)
            if (sessionRunning && a.enabled && !a.active && !a.needsSignIn) {
                TonalPill(Ico.BOLT, stringResource(R.string.fx_use_now), enabled = !locked, onClick = onUseNow)
            }
            TonalPill(Ico.TRASH, stringResource(R.string.fx_remove), enabled = !locked, danger = true, onClick = onRemove)
        }
    }
}

/** One step of a running sign-in: what Mozilla asks for, with its input and a cancel button. */
@Composable
private fun FxStep(f: FxSignIn, answer: String, onAnswer: (String) -> Unit, busy: Boolean, send: () -> Unit, cancel: () -> Unit) {
    val ctx = LocalContext.current
    val msg = when (f.step) {
        "need_email_code" -> stringResource(R.string.fx_step_email_code)
        "need_totp" -> stringResource(R.string.fx_step_totp)
        "need_unblock_code" -> stringResource(R.string.fx_step_unblock)
        "need_captcha" -> stringResource(R.string.fx_step_captcha)
        "need_email_link" -> stringResource(R.string.fx_step_link)
        else -> stringResource(R.string.fx_step_working)
    }
    Text(msg, style = MaterialTheme.typography.bodyMedium)
    // The core's own wording of a step it knows better than we do (kept in English).
    if (f.step.startsWith("need_") && f.message.isNotBlank() && f.step !in KNOWN_STEPS) Hint(f.message)
    if (f.error.isNotBlank()) Hint(fxErrorText(ctx, f), error = true)
    if (f.step == "need_captcha" && f.captcha.startsWith("data:image")) {
        val bmp = remember(f.captcha) {
            runCatching {
                val bytes = Base64.decode(f.captcha.substringAfter("base64,"), Base64.DEFAULT)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            }.getOrNull()
        }
        if (bmp != null) {
            Image(bmp, contentDescription = null, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(androidx.compose.ui.graphics.Color.White))
        }
    }
    when (f.step) {
        "need_email_code", "need_totp", "need_unblock_code", "need_captcha" -> {
            TextRow(stringResource(R.string.fx_code), answer, "") { onAnswer(it) }
            TonalPill(Ico.SEND, stringResource(R.string.fx_send), enabled = !busy && answer.isNotBlank(), onClick = send)
        }
        "need_email_link" -> Hint(stringResource(R.string.fx_step_link_hint))
        else -> Unit
    }
    TonalPill(Ico.BACK, stringResource(R.string.cancel), danger = true, onClick = cancel)
}

private val KNOWN_STEPS = setOf("need_email_code", "need_totp", "need_unblock_code", "need_captcha", "need_email_link")

/** A sign-in error in the app's language when the core gave a code for it, else the core's own text. */
internal fun fxErrorText(ctx: android.content.Context, f: FxSignIn): String {
    val id = when (f.errorCode) {
        "no_account" -> R.string.fx_e_no_account
        "wrong_password" -> R.string.fx_e_wrong_password
        "no_password" -> R.string.fx_e_no_password
        "too_many_attempts", "too_many_codes" -> R.string.fx_e_too_many
        "unblock_code_rejected", "wrong_code", "wrong_totp" -> R.string.fx_e_wrong_code
        "timed_out" -> R.string.fx_e_timed_out
        "network" -> R.string.fx_e_network
        "blocked", "token_blocked" -> R.string.fx_e_blocked
        else -> 0
    }
    return if (id != 0) ctx.getString(id) else f.error.ifBlank { ctx.getString(R.string.fx_e_failed) }
}
