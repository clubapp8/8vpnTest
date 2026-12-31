package app.vpn8

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlin.coroutines.resume

// ════════════════════════════════════════════════════════════════════════════════════════════
//  Browser sign-in
//
//  For when Mozilla refuses the direct sign-in (its security check, a blocked network, an account
//  made with Google or Apple). The person signs in on Mozilla's own page inside the app. The page
//  reports the signed-in session over its WebChannel (the "fxaccounts:login" message), exactly as
//  Firefox desktop receives it; the session token goes to the Firefox core, which exchanges it for
//  the account's own tokens. The password never reaches the app.
//
//  The page reaches Mozilla through a small helper proxy of the core (it only carries HTTPS to the
//  hosts a sign-in uses), so it connects the way the core's own account requests do.
// ════════════════════════════════════════════════════════════════════════════════════════════

/** accounts.firefox.com only speaks its WebChannel to what looks like Firefox. */
private const val FX_UA = "Mozilla/5.0 (Android 14; Mobile; rv:145.0) Gecko/145.0 Firefox/145.0"

private fun fxLoginUrl(email: String): String {
    val b = Uri.Builder().scheme("https").authority("accounts.firefox.com").path("/")
        .appendQueryParameter("context", "fx_desktop_v3")
        .appendQueryParameter("service", "sync")
        .appendQueryParameter("action", "email")
    if (email.isNotEmpty()) b.appendQueryParameter("email", email)
    return b.build().toString()
}

/** Forwards the page's WebChannel messages to the app and lets the app answer them. Installed once per page. */
private const val FX_HOOK_JS = """
(function () {
  if (window.__vpn8Hooked) return;
  window.__vpn8Hooked = true;
  var send = function (o) { try { Vpn8Fx.postMessage(JSON.stringify(o)); } catch (e) {} };
  var onChannel = function (e) {
    var d = e.detail;
    if (typeof d === 'string') { try { d = JSON.parse(d); } catch (x) { return; } }
    if (d && d.message) send({ kind: 'webchannel', detail: d });
  };
  window.addEventListener('WebChannelMessageToChrome', onChannel);
  document.addEventListener('WebChannelMessageToChrome', onChannel);
  window.__vpn8Reply = function (id, messageId, command, data) {
    var detail = { id: id, message: { messageId: messageId, command: command, data: data } };
    window.dispatchEvent(new CustomEvent('WebChannelMessageToContent', { detail: detail }));
    document.dispatchEvent(new CustomEvent('WebChannelMessageToContent', { detail: detail }));
  };
})();
"""

/** Hosts whose pages may talk to the app through the bridge: Mozilla's sign-in page only. */
private fun fxTrustedHost(url: String?): Boolean {
    val host = try { Uri.parse(url ?: "").host?.lowercase() } catch (_: Exception) { null } ?: return false
    return host == "accounts.firefox.com" || host.endsWith(".accounts.firefox.com")
}

private val FX_TOKEN = Regex("^[0-9a-f]{64}$")

/** The object the page's injected script calls. It runs on a WebView thread, so the work moves to the main one. */
private class FxaBridge(private val onMessage: (String) -> Unit) {
    private val main = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun postMessage(json: String) {
        main.post { onMessage(json) }
    }
}

/** Sends the app's WebViews through the helper proxy at [address], or straight out again when it is null. */
private suspend fun setViewProxy(ctx: Context, address: String?): Boolean {
    if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) return false
    return suspendCancellableCoroutine { cont ->
        val exec = ContextCompat.getMainExecutor(ctx)
        val done = Runnable { if (cont.isActive) cont.resume(true) }
        try {
            if (address.isNullOrEmpty()) {
                ProxyController.getInstance().clearProxyOverride(exec, done)
            } else {
                ProxyController.getInstance().setProxyOverride(ProxyConfig.Builder().addProxyRule(address).build(), exec, done)
            }
        } catch (_: Exception) {
            if (cont.isActive) cont.resume(false)
        }
    }
}

/** Escapes a value for the JavaScript call that answers the page. */
private fun jsValue(v: Any?): String = when (v) {
    is String -> JSONObject.quote(v)
    is Number, is Boolean -> v.toString()
    else -> "null"
}

/**
 * The browser sign-in page. It opens Mozilla's sign-in in a WebView, follows the session the page
 * reports, and calls [onDone] when the core has added the account.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun FxBrowserPage(email: String, back: () -> Unit, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val c = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()

    var ready by remember { mutableStateOf(false) }
    var noProxy by remember { mutableStateOf(false) }
    var pageLoading by remember { mutableStateOf(true) }
    var pageError by remember { mutableStateOf(false) }
    var following by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<FxSignIn?>(null) }
    var reload by remember { mutableStateOf(0) }
    // The core's sign-in being followed; a new session replaces it, which restarts the follow loop.
    var followKey by remember { mutableStateOf<String?>(null) }

    // What cleaning up needs to know, kept apart from what the screen shows.
    val state = remember { FxBrowserState() }
    state.typedEmail = email

    BackHandler(enabled = true) { back() }

    // The helper proxy first, then the page: the proxy override must be in place before the first request.
    LaunchedEffect(Unit) {
        val addr = Fx.withApi(ctx) { it.openSignInProxy() }
        if (addr != null) {
            state.proxyOpened = true
            state.proxySet = setViewProxy(ctx, addr)
        }
        noProxy = !state.proxySet
        ready = true
    }

    // Follow the core's sign-in until it is done or failed, while the page stays open for any code.
    LaunchedEffect(followKey) {
        val id = followKey ?: return@LaunchedEffect
        while (true) {
            delay(1000)
            val n = Fx.withApi(ctx) { it.signInGet(id) } ?: continue
            if (id != state.followId) return@LaunchedEffect
            if (n.step == "done") {
                state.followFinished = true
                onDone()
                return@LaunchedEffect
            }
            if (n.step == "failed" || n.step == "cancelled") {
                state.followFinished = true
                following = false
                error = n
                return@LaunchedEffect
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            state.disposed = true
            val id = state.followId
            val finished = state.followFinished
            val proxyOpened = state.proxyOpened
            val proxySet = state.proxySet
            val app = ctx.applicationContext
            // Nothing here may depend on this screen's scope: it is gone by now.
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                if (id != null && !finished) Fx.peek()?.signInCancel(id)
                if (proxyOpened) Fx.peek()?.closeSignInProxy()
            }
            if (proxySet) CoroutineScope(SupervisorJob() + Dispatchers.Main).launch { setViewProxy(app, null) }
            // Mozilla's cookies and storage must not stay in the app.
            try {
                CookieManager.getInstance().removeAllCookies(null)
                CookieManager.getInstance().flush()
                WebStorage.getInstance().deleteAllData()
            } catch (_: Exception) { }
        }
    }

    fun gotSession(sessionEmail: String, token: String) {
        val address = sessionEmail.ifBlank { state.typedEmail }
        if (address.isBlank()) {
            error = FxSignIn("", "failed", "", ctx.getString(R.string.fx_e_failed), "", "")
            return
        }
        // Signed in again in the page: the earlier session is not followed any more.
        state.followId?.let { old -> if (!state.followFinished) scope.launch { Fx.withApi(ctx) { it.signInCancel(old) } } }
        state.followFinished = false
        error = null
        scope.launch {
            val r = Fx.withApi(ctx) { it.signInBrowser(address, token) }
            if (state.disposed) {
                if (r != null && r.id.isNotEmpty()) Fx.peek()?.signInCancel(r.id)
                return@launch
            }
            if (r == null || r.step == "failed" || r.id.isEmpty()) {
                error = r ?: FxSignIn("", "failed", "", ctx.getString(R.string.fx_core_failed), "", "")
                following = false
            } else {
                state.followId = r.id
                followKey = r.id
                following = true
            }
        }
    }

    Page(stringResource(R.string.fx_browser_title), back) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when {
                error != null -> {
                    val f = error!!
                    Hint(fxErrorText(ctx, f), error = true)
                    Row8 {
                        TonalPill(Ico.REFRESH, stringResource(R.string.fx_browser_retry)) {
                            error = null
                            following = false
                            state.followId = null
                            followKey = null
                            pageError = false
                            pageLoading = true
                            reload++
                        }
                        TonalPill(Ico.BACK, stringResource(R.string.cancel), danger = true) { back() }
                    }
                }
                following -> Hint(stringResource(R.string.fx_browser_following))
                noProxy && ready -> Hint(stringResource(R.string.fx_browser_noproxy))
                pageError -> Hint(stringResource(R.string.fx_e_network), error = true)
                pageLoading || !ready -> Hint(stringResource(R.string.fx_loading))
                else -> Hint(stringResource(R.string.fx_browser_hint))
            }
            if (ready) {
                // A new key starts a fresh WebView when the person retries.
                androidx.compose.runtime.key(reload) {
                    Box(Modifier.fillMaxSize().padding(bottom = 12.dp).clip(RoundedCornerShape(16.dp))) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { vc ->
                                val bridge = FxaBridge { raw -> handleChannel(state, raw) }
                                WebView(vc).apply {
                                    setBackgroundColor(android.graphics.Color.WHITE)
                                    settings.javaScriptEnabled = true
                                    settings.domStorageEnabled = true
                                    settings.userAgentString = FX_UA
                                    settings.allowFileAccess = false
                                    settings.allowContentAccess = false
                                    settings.setSupportMultipleWindows(false)
                                    addJavascriptInterface(bridge, "Vpn8Fx")
                                    state.web = this
                                    state.onSession = { e, t -> gotSession(e, t) }
                                    webViewClient = object : WebViewClient() {
                                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                                            request.url.scheme != "https"

                                        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                                            state.pageUrl = url
                                            if (fxTrustedHost(url)) view.evaluateJavascript(FX_HOOK_JS, null)
                                        }

                                        override fun onPageFinished(view: WebView, url: String?) {
                                            state.pageUrl = url
                                            if (fxTrustedHost(url)) view.evaluateJavascript(FX_HOOK_JS, null)
                                            pageLoading = false
                                        }

                                        override fun onReceivedError(view: WebView, request: WebResourceRequest, err: WebResourceError) {
                                            if (request.isForMainFrame) pageError = true
                                        }
                                    }
                                    loadUrl(fxLoginUrl(state.typedEmail))
                                }
                            },
                            onRelease = { w ->
                                if (state.web === w) state.web = null
                                w.stopLoading()
                                w.removeJavascriptInterface("Vpn8Fx")
                                w.clearCache(true)
                                w.destroy()
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Row8(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    androidx.compose.foundation.layout.Row(
        Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), content = content
    )
}

/** Plain holder for what the WebView callbacks and the clean-up share. */
private class FxBrowserState {
    @Volatile var web: WebView? = null
    @Volatile var pageUrl: String? = null
    @Volatile var typedEmail: String = ""
    @Volatile var followId: String? = null
    @Volatile var followFinished: Boolean = false
    @Volatile var proxyOpened: Boolean = false
    @Volatile var proxySet: Boolean = false
    @Volatile var disposed: Boolean = false
    var onSession: (String, String) -> Unit = { _, _ -> }
    private var lastToken: String = ""

    fun acceptToken(t: String): Boolean {
        if (t == lastToken) return false
        lastToken = t
        return true
    }
}

/** Answers Mozilla's page like Firefox desktop would, and passes on the session it signs in with. */
private fun handleChannel(state: FxBrowserState, raw: String) {
    // Only Mozilla's own sign-in page may talk to the app.
    if (state.disposed || !fxTrustedHost(state.pageUrl)) return
    val m = try { JSONObject(raw) } catch (_: Exception) { return }
    if (m.optString("kind") != "webchannel") return
    val detail = m.optJSONObject("detail") ?: return
    val id = detail.optString("id")
    val message = detail.optJSONObject("message") ?: return
    if (id.isEmpty()) return
    val command = message.optString("command")
    val messageId = message.opt("messageId")

    fun reply(data: JSONObject) {
        val js = "window.__vpn8Reply(${JSONObject.quote(id)}, ${jsValue(messageId)}, ${JSONObject.quote(command)}, $data)"
        state.web?.evaluateJavascript(js, null)
    }

    when (command) {
        // What the page asks its browser before the sign-in: nobody is signed in, and linking is fine.
        "fxaccounts:fxa_status" -> reply(JSONObject().put("capabilities", JSONObject()).put("signedInUser", JSONObject.NULL))
        "fxaccounts:can_link_account" -> reply(JSONObject().put("ok", true))
        "fxaccounts:login", "fxaccounts:oauth_login" -> {
            val data = message.optJSONObject("data") ?: return
            val token = data.optString("sessionToken").ifEmpty { data.optString("token") }
            if (!FX_TOKEN.matches(token)) return
            // The page may repeat its message (once the session is confirmed, for one).
            if (!state.acceptToken(token)) return
            state.onSession(data.optString("email"), token)
        }
    }
}

// ════════════════════════════════════════════════════════════════════════════════════════════
//  Encrypted backup file
//
//  The core's backup is a zip of the account data, passwords and the key that decrypts them
//  included, so anyone holding the file holds the accounts. The app therefore locks the file with
//  a password of the person's choosing before it leaves the app. File layout:
//     "8VPNBK1" | salt (16) | iv (12) | AES-256-GCM(zip)        key = PBKDF2-HMAC-SHA256(password, salt)
//  A plain zip (the core's own backup, from another app) is still accepted when restoring.
// ════════════════════════════════════════════════════════════════════════════════════════════

object FxBackupCrypto : BackupCrypto("8VPNBK1")

/** Password lock shared by the backup files; [magic] tells the kinds apart. */
open class BackupCrypto(magic: String) {
    private val MAGIC = magic.toByteArray(Charsets.US_ASCII)
    private val SALT = 16
    private val IV = 12
    private val ROUNDS = 200_000

    fun isEncrypted(b: ByteArray): Boolean =
        b.size > MAGIC.size + SALT + IV + 16 && b.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)

    /** A zip file starts with "PK". */
    fun isZip(b: ByteArray): Boolean = b.size > 4 && b[0] == 'P'.code.toByte() && b[1] == 'K'.code.toByte()

    private fun key(password: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, ROUNDS, 256)
        try {
            val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            return SecretKeySpec(bytes, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    fun encrypt(plain: ByteArray, password: String): ByteArray {
        val rnd = SecureRandom()
        val salt = ByteArray(SALT).also { rnd.nextBytes(it) }
        val iv = ByteArray(IV).also { rnd.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(password, salt), GCMParameterSpec(128, iv))
        cipher.updateAAD(MAGIC)
        return MAGIC + salt + iv + cipher.doFinal(plain)
    }

    /** The zip inside, or null when the password is wrong or the file is damaged. */
    fun decrypt(blob: ByteArray, password: String): ByteArray? = try {
        val salt = blob.copyOfRange(MAGIC.size, MAGIC.size + SALT)
        val iv = blob.copyOfRange(MAGIC.size + SALT, MAGIC.size + SALT + IV)
        val body = blob.copyOfRange(MAGIC.size + SALT + IV, blob.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(password, salt), GCMParameterSpec(128, iv))
        cipher.updateAAD(MAGIC)
        cipher.doFinal(body)
    } catch (_: Exception) {
        null
    }
}
