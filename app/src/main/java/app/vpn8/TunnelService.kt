package app.vpn8

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.net.ConnectivityManager
import android.net.Network
import android.net.VpnService
import android.os.Looper
import android.os.Handler
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.widget.Toast
import android.net.wifi.WifiManager
import android.os.SystemClock
import hev.htproxy.TProxyService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Foreground service that owns the whole session:
 *   apps -> TUN -> sing-box (or hev-socks5-tunnel) -> local SOCKS5 -> Aether (+ Psiphon / Tor) -> internet
 * In proxy-only mode the TUN and hev are skipped.
 */
class TunnelService : VpnService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    private var statsJob: Job? = null
    @Volatile private var core: CoreHandle? = null
    /** Why a Firefox session cannot go on and must not be retried (no account, quota used up, ...). */
    @Volatile private var fxFatal: String? = null
    /** Firefox alone could not reach Mozilla in this session, so it now goes through Aether. */
    @Volatile private var fxChained = false
    private var tun: ParcelFileDescriptor? = null
    private var hevOn = false
    private var t2sOn = false
    private var sbOn = false
    @Volatile private var foreground = false
    /** Serialises every notify / stopForeground so a late redraw cannot re-post the notification after it was removed. */
    private val notifLock = Any()
    private var stopping = false
    @Volatile private var rescanRequested = false
    @Volatile private var relocateRequested = false
    /** Routes still to try if the one chosen by the automatic switch cannot connect. */
    @Volatile private var autoQueue: List<Route> = emptyList()
    @Volatile private var networkChanged = false
    private var netCb: ConnectivityManager.NetworkCallback? = null
    private var lastNet: Network? = null
    @Volatile private var connectedAt = 0L
    /** Last time the TUN engine reported data arriving for the apps (SystemClock.elapsedRealtime). */
    @Volatile private var lastRxAt = 0L
    private var psiSlot = 0
    @Volatile private var curSettings: Settings? = null
    @Volatile private var curPort = 0
    private var wake: PowerManager.WakeLock? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var wifi: WifiManager.WifiLock? = null
    private val shareLock = Any()
    /** Exit (host, port) of the running session for the shared port; null while there is none. Guarded by [shareLock]. */
    private var shareExit: Pair<String, Int>? = null

    override fun attachBaseContext(base: Context) = super.attachBaseContext(LocaleHelper.wrap(base))

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW)
        )
        // Status, pause and the Firefox or Lantern data left all change what the notification, the widget and the
        // icon shortcut show: one collector redraws the three (StateFlow skips equal values).
        scope.launch {
            kotlinx.coroutines.flow.combine(Engine.status, Engine.paused, Engine.fxLeft, Engine.fxAccount, LanternCore.allowance) { _, _, _, _, _ -> 0 }
                .collect {
                    synchronized(notifLock) {
                        // Never redraw once the session is over: a notify() after stopForeground() would
                        // leave a stale "Disconnected" notification that nothing removes.
                        if (foreground && Engine.status.value.phase != Phase.IDLE) {
                            nm.notify(NOTIF_ID, notification(textFor(Engine.status.value)))
                        }
                    }
                    VpnWidget.refresh(this@TunnelService)
                    VpnShortcuts.update(this@TunnelService)
                }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> stopSession()
            // Only meaningful while a link is up; the monitor loop picks the flag up.
            ACTION_PAUSE -> pauseVpn()
            ACTION_RESUME -> resumeVpn()
            ACTION_RESCAN -> if (Engine.status.value.phase == Phase.CONNECTED) rescanRequested = true
            // The OpenRung exit was changed: restart only the core, the VPN interface stays up.
            ACTION_RELOCATE -> if (job?.isActive == true) relocateRequested = true else stopSelf(startId)
            // The Lantern server was changed.
            ACTION_LANTERN_SELECT -> if (job?.isActive == true) selectLantern() else stopSelf(startId)
            // Another route instead of Lantern, from the used-up-data buttons.
            ACTION_SWITCH -> switchRoute(intent.getStringExtra(EXTRA_ROUTE))
            // "Share everything on one address" was switched on or off during a session.
            ACTION_SHARE -> if (job?.isActive == true) toggleShare() else stopSelf(startId)
            else -> {
                autoQueue = emptyList()
                // The data of Lantern was renewed while disconnected: connect with Lantern again.
                val from = SettingsStore.current.route
                val back = !stopping && job?.isActive != true && LanternAutoSwitch.takeDue(this, from)
                if (back) prepareReturn(from)
                startSession()
                if (back) Engine.log("Lantern data was renewed: going back to Lantern")
            }
        }
        // STICKY: if the system or the phone maker's battery manager kills the process while the VPN
        // is on, Android starts the service again and it reconnects, instead of staying off.
        return START_STICKY
    }

    /** Saves the new route and connects with it, ending a running session first. */
    private fun switchRoute(name: String?) {
        // startForegroundService: the service must be in the foreground even when nothing follows.
        promote()
        if (stopping) return
        autoQueue = emptyList()
        LanternAutoSwitch.forgetReturn(this)
        val route = Route.values().firstOrNull { it.name == name }
        if (route != null) {
            SettingsStore.update { it.copy(route = route) }
            LanternQuotaAlert.dismiss(this)
        }
        val running = job?.isActive == true
        if (route == null) {
            if (!running) scope.launch { finish(null) }
            return
        }
        if (!running) {
            // A notification button cannot show the VPN permission dialog.
            if (SettingsStore.current.vpnMode && VpnService.prepare(this) != null) {
                scope.launch { finish(getString(R.string.vpn_iface_failed)) }
            } else {
                startSession()
            }
            return
        }
        restartSession()
    }

    /** Ends the running session and starts one with the saved settings; the service stays in the foreground. */
    private fun restartSession(paused: Boolean = false, then: () -> Unit = {}) {
        stopping = true
        Engine.status.value = Status(Phase.STOPPING)
        scope.launch {
            // The same order as stopSession, but the service stays in the foreground.
            job?.cancel()
            withContext(Dispatchers.IO) {
                stopTunSide()
                val c = core
                core = null
                Fx.session = null
                c?.stop()
            }
            job?.join()
            teardown()
            curSettings = null
            relocateRequested = false
            rescanRequested = false
            // startSession belongs to the main thread; [stopping] stays set until it has run.
            mainHandler.post {
                stopping = false
                startSession(paused)
                then()
            }
        }
    }

    /**
     * The data of Lantern is used up, or the route picked for that reason did not connect: go to the
     * next route of the list. False when there is none. Call on the main thread.
     */
    private fun autoSwitch(targets: List<Route>): Boolean {
        val route = targets.firstOrNull() ?: return false
        if (stopping) return false
        val label = LanternQuotaAlert.otherRoutes(this).firstOrNull { it.first == route }?.second ?: route.name
        autoQueue = targets.drop(1)
        SettingsStore.update { it.copy(route = route) }
        LanternAutoSwitch.markSwitched(this, route)
        // A VPN that the person paused stays paused.
        restartSession(Engine.paused.value) {
            Engine.log("Lantern data is used up: switched to $label")
            LanternQuotaAlert.switched(this, R.string.lantern_data_used_up, getString(R.string.lantern_switched_to, label))
        }
        return true
    }

    /** Selects Lantern again; [from] is the way back if Lantern does not connect. */
    private fun prepareReturn(from: Route) {
        SettingsStore.update { it.copy(route = Route.LANTERN) }
        autoQueue = listOf(from)
        LanternQuotaAlert.clear(this)
        LanternCore.loadQuota(this)
    }

    /** The data was renewed during a session on [from]. Call on the main thread. */
    private fun returnToLantern(from: Route) {
        if (stopping || job?.isActive != true || Engine.status.value.phase != Phase.CONNECTED) return
        // Checked again here: the person may have chosen another route in the meantime.
        if (!LanternAutoSwitch.takeDue(this, SettingsStore.current.route) || SettingsStore.current.route != from) return
        prepareReturn(from)
        restartSession(Engine.paused.value) {
            Engine.log("Lantern data was renewed: going back to Lantern")
            LanternQuotaAlert.switched(this, R.string.lantern_returned_title, getString(R.string.lantern_returned_text))
        }
    }

    /** Lantern did not connect after the return: go back to the route used before. Call on the main thread. */
    private fun leaveLantern(): Boolean {
        val route = autoQueue.firstOrNull() ?: return false
        if (stopping) return false
        autoQueue = emptyList()
        SettingsStore.update { it.copy(route = route) }
        restartSession(Engine.paused.value) { Engine.log("Lantern did not connect: going back to the previous route") }
        return true
    }

    /** From the run loop, when it is about to give up. True when another route takes over. */
    private suspend fun tryNextRoute(): Boolean {
        if (autoQueue.isEmpty()) return false
        val self = currentCoroutineContext()[Job]
        return withContext(Dispatchers.Main.immediate) {
            job === self && if (SettingsStore.current.route == Route.LANTERN) leaveLantern() else autoSwitch(autoQueue)
        }
    }

    /** A connected core changes server itself; an attempt still in progress starts again. */
    private fun selectLantern() {
        val c = core as? LanternCore
        if (c == null || !c.ready) { relocateRequested = true; return }
        scope.launch(Dispatchers.IO) {
            if (!c.select(LanternCore.savedServer(this@TunnelService, c.profile))) relocateRequested = true
        }
    }

    /** Starts or stops the shared port to match the saved setting. Returns an error text if it could not open. */
    private fun applyShare(): String? = synchronized(shareLock) {
        val (host, port) = shareExit ?: return@synchronized null // run() applies it once the session is ready
        val now = SettingsStore.current
        if (!now.shareAll) {
            ShareGateway.stop()
            null
        } else {
            ShareGateway.start(Hosts.clean(now.shareAllHost), now.shareAllPort, host, port)
        }
    }

    /** The switch was used during a session: the connection itself is left alone. */
    private fun toggleShare() {
        scope.launch(Dispatchers.IO) {
            val err = applyShare()
            if (err != null) {
                SettingsStore.update { it.copy(shareAll = false) }
                val text = getString(R.string.share_all_failed, err)
                Engine.log(text)
                mainHandler.post { Toast.makeText(this@TunnelService, text, Toast.LENGTH_LONG).show() }
            } else if (!SettingsStore.current.shareAll) {
                Engine.log("Share gateway off")
            }
        }
    }

    override fun onRevoke() {
        stopSession()
    }

    override fun onDestroy() {
        scope.cancel()
        mainHandler.removeCallbacksAndMessages(null)
        teardownBlocking()
        synchronized(notifLock) {
            foreground = false
            getSystemService(NotificationManager::class.java)?.cancel(NOTIF_ID)
        }
        super.onDestroy()
    }

    // ---------------------------------------------------------------- session

    private fun startSession(paused: Boolean = false) {
        promote()
        if (stopping || job?.isActive == true) return
        val s = SettingsStore.current
        Engine.logs.value = emptyList()
        Engine.lastReason.value = null
        Engine.resetLive()
        Engine.paused.value = paused
        Engine.status.value = Status(Phase.CONNECTING, 1)
        networkChanged = false
        psiSlot = 0
        fxChained = false
        clearCacheIfNewNetwork()
        watchNetwork()
        job = scope.launch { run(s) }
    }

    /** Stop button: closes the VPN interface (key icon gone) but leaves the core running. */
    private fun pauseVpn() {
        if (stopping || Engine.paused.value) return
        if (Engine.status.value.phase != Phase.CONNECTED || !SettingsStore.current.vpnMode) return
        Engine.paused.value = true
        scope.launch {
            withContext(Dispatchers.IO) { stopTunSide() }
            Engine.rxBps.value = 0
            Engine.txBps.value = 0
            Engine.log("VPN paused: interface off, core still running")
        }
    }

    /** Start button: brings the VPN interface back on the already running core, so it is instant. */
    private fun resumeVpn() {
        if (stopping || !Engine.paused.value) return
        val s = curSettings ?: return
        val port = curPort
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                synchronized(this@TunnelService) { if (tun == null) bringUpTun(s, port) else true }
            }
            if (ok) {
                lastRxAt = SystemClock.elapsedRealtime()
                Engine.paused.value = false
                Engine.log("VPN resumed")
            } else {
                Engine.log("Could not bring the VPN back, try again")
            }
        }
    }

    private fun stopSession() {
        if (stopping) return
        stopping = true
        autoQueue = emptyList()
        Engine.status.value = Status(Phase.STOPPING)
        scope.launch {
            // Cancel first so the run loop cannot start a new core, then close the TUN and kill the
            // core right away: probes blocked on the local SOCKS port fail at once instead of
            // waiting for their 8-20 s timeouts, and the VPN key icon disappears immediately.
            job?.cancel()
            withContext(Dispatchers.IO) {
                stopTunSide()
                val c = core
                core = null
                Fx.session = null
                c?.stop()
            }
            job?.join()
            finish(null)
            stopping = false
        }
    }

    private suspend fun finish(error: String?) {
        teardown()
        Fx.refresh(this)
        Engine.resetLive()
        Engine.paused.value = false
        Engine.status.value = Status(Phase.IDLE, error = error)
        VpnWidget.refresh(this)
        VpnShortcuts.update(this)
        synchronized(notifLock) {
            foreground = false
            stopForeground(STOP_FOREGROUND_REMOVE)
            getSystemService(NotificationManager::class.java)?.cancel(NOTIF_ID)
        }
        stopSelf()
    }

    private suspend fun run(base: Settings) {
        var s = base
        V2rayCore.newSession()
        // orcore and lancore listen on loopback only; other devices reach them through "share all".
        val loopbackOnly = s.route.usesOpenRung || s.route.usesLantern || s.route.usesV2ray
        LocalHost.host = if (loopbackOnly) "127.0.0.1" else s.localHost()
        if (loopbackOnly && (s.socksShare || s.httpShare)) {
            Engine.log("${if (s.route.usesLantern) "Lantern" else if (s.route.usesV2ray) "V2Ray" else "OpenRung"}: SOCKS/HTTP sharing is not available, use \"share all\"")
        }
        val port = ArgBuilder.exitPort(s)
        curPort = port
        var failures = 0
        var cycle = 0
        var everUp = false
        var forceFresh = false
        acquireWake(s)

        // Helpers left behind by an earlier run would hold our ports, and a stale core would make
        // the port check below look like a working connection.
        val killed = withContext(Dispatchers.IO) { Leftovers.kill() }
        if (killed > 0) {
            Engine.log("Stopped $killed leftover helper process(es) from an earlier run")
            delay(400)
        }
        val ports = buildList {
            add(s.socksPort)
            if (s.route.usesPsiphon && s.route != Route.PSIPHON_ONLY) add(PSIPHON_PORT)
            if (s.route.usesTor && s.route != Route.TOR_ONLY) add(TOR_PORT)
            if (s.httpActive && !s.route.usesFirefox && !s.route.usesWarp && !s.route.usesOpenRung && !s.route.usesLantern && !s.route.usesV2ray) add(s.httpPort)
            if (s.helperActive && s.hvMode != "psiphon") add(AETHER_HV_PORT)
            if (s.route == Route.AETHER_FIREFOX || s.route == Route.AETHER_OPENRUNG || (s.route == Route.FIREFOX && s.fxFallback)) add(AETHER_FX_PORT)
        }.distinct()
        val busy = withContext(Dispatchers.IO) { ports.firstOrNull { portOpen(it) } }
        if (busy != null) {
            finish(getString(R.string.port_busy, busy))
            return
        }
        // One address + port that shares the final output of the current mode (Aether / Psiphon / Tor) with other devices.
        // Read from the saved settings, so a tap made while the session was starting counts.
        val shareError = withContext(Dispatchers.IO) {
            synchronized(shareLock) {
                shareExit = LocalHost.host to port
                applyShare()
            }
        }
        if (shareError != null) {
            finish(getString(R.string.share_all_failed, shareError))
            return
        }

        while (currentCoroutineContext().isActive) {
            val attempt = failures + 1
            Engine.status.value = Status(if (everUp) Phase.RECONNECTING else Phase.CONNECTING, attempt)
            if (everUp) awaitNetwork()
            val fresh = cycle > 0 || forceFresh
            forceFresh = false
            // A location picked on the Home screen during the session is read again for every attempt.
            // Cleared first, so a change made from here on is not lost.
            relocateRequested = false
            val now = SettingsStore.current
            s = s.copy(psiphonRegion = now.psiphonRegion, hvRegion = now.hvRegion, fxMode = now.fxMode, fxCountry = now.fxCountry)
            Engine.log("Starting core, attempt $attempt of ${s.tries()}" + if (fresh) " (fresh scan)" else "")

            if (startCore(s, port, fresh = fresh)) {
                curSettings = s
                // While paused (Stop button) the core runs but the VPN interface stays off.
                if (s.vpnMode && tun == null && !Engine.paused.value && !bringUpTun(s, port)) {
                    finish(getString(R.string.vpn_iface_failed))
                    return
                }
                everUp = true
                // It connected: a later drop is handled as usual, not by moving on.
                autoQueue = emptyList()
                failures = 0
                cycle = 0
                networkChanged = false
                connectedAt = SystemClock.elapsedRealtime()
                lastRxAt = connectedAt
                Engine.status.value = Status(Phase.CONNECTED)
                Engine.log("Connected via ${s.activeLabel()}")
                scope.launch { fetchExit(port) }
                // Subscriptions older than a day are updated now, through this connection.
                scope.launch(Dispatchers.IO) { V2Subs.refreshStale(this@TunnelService) }
                // Have the location list ready before the screen is opened.
                if (s.route.usesOpenRung) scope.launch(Dispatchers.IO) { OpenRungRelays.refreshIfStale(this@TunnelService) }
                if (s.route.usesFirefox) scope.launch { pollFxQuota() }
                val speedJob = scope.launch {
                    // Only measures and shows the speed. It no longer restarts the core: a restart
                    // in the middle of a user's download cuts that download.
                    checkSpeed(port)
                }
                // Watches for the renewal of Lantern's data while another route is in use.
                val returnJob = if (s.route.usesLantern) null else scope.launch {
                    while (true) {
                        delay(30_000)
                        mainHandler.post { returnToLantern(s.route) }
                    }
                }
                monitor(s, port)
                returnJob?.cancel()
                speedJob.cancel()
                Engine.pingMs.value = null
                Engine.exitInfo.value = null
                Engine.exitCountry.value = null
                Engine.speedBps.value = null
                if (networkChanged) {
                    // Wi-Fi <-> mobile data (or a new Wi-Fi / another SIM): the old sockets are dead,
                    // and the gateway and server name that suited the old network may be a poor
                    // (or blocked) choice on the new one, so reconnect at once with a fresh scan
                    // and without the saved server name.
                    networkChanged = false
                    forceFresh = true
                    Engine.log("Network changed: reconnecting right away with a fresh scan")
                    stopCore()
                    clearAetherSniCache()
                    delay(s.retryMs())
                    continue
                }
                if (relocateRequested) {
                    Engine.log("Location changed, reconnecting")
                    stopCore()
                    continue
                }
                if (rescanRequested) {
                    Engine.lastReason.value = getString(R.string.reason_rescan)
                    rescanRequested = false
                    forceFresh = true
                    clearAetherSniCache()
                    Engine.log("Rescan requested: restarting the core with a fresh scan")
                    stopCore()
                    delay(1000)
                    continue
                }
                // The gateway that just dropped is often the very one being throttled, so a drop is
                // followed by a fresh scan instead of reusing it (same rule as the Windows app).
                if (s.freshAfterDrop) forceFresh = true
                // V2Ray (on its own or as the handshake helper): test the proxies again first.
                if (s.route.usesV2ray || (s.helperActive && s.hvMode == "v2ray")) V2rayCore.rescanDue = true
                // The link died after being up. QUIC (h3) is often cut by the network after a few
                // seconds, so fall back to h2. h2 is never switched to h3.
                if (s.route.family == Family.AETHER && !s.route.noWarp &&
                    s.carrier == "h3" &&
                    (s.protocol == Protocol.MASQUE || s.protocol == Protocol.MIM || s.protocol == Protocol.GOOL)
                ) {
                    Engine.log("Link dropped. Trying H2 on the next attempt")
                    s = s.copy(carrier = "h2")
                }
            } else {
                val fatal = fxFatal
                if (fatal != null) {
                    // Retrying cannot fix this (no account, used-up quota, ...): say so and stop.
                    fxFatal = null
                    stopCore()
                    if (tryNextRoute()) return
                    finish(fatal)
                    return
                }
                // The attempt was cut short by a new location: not a failure.
                if (relocateRequested) {
                    failures = 0
                    cycle = 0
                    stopCore()
                    continue
                }
                failures++
                Engine.lastReason.value = getString(R.string.reason_start, attempt)
                // A return to Lantern gets one attempt: nobody may be watching, and the VPN is off meanwhile.
                if (!everUp && s.route == Route.LANTERN && autoQueue.isNotEmpty()) {
                    stopCore()
                    if (tryNextRoute()) return
                }
                if (s.route.usesPsiphon && (core as? CoreProcess)?.datastoreFailed == true) {
                    psiSlot++
                    Engine.log("Psiphon could not open its data folder: the next attempt uses a fresh one")
                }
                if (failures >= s.tries()) {
                    failures = 0
                    cycle++
                    if (cycle >= 2) {
                        if (!everUp) {
                            stopCore()
                            if (tryNextRoute()) return
                            finish(getString(R.string.connect_failed))
                            return
                        }
                        // The link worked before, so a failure now is usually the phone being offline
                        // (screen off, Doze, no signal). Do not turn the VPN off: keep trying slowly
                        // and come back by itself when the network returns.
                        cycle = 1
                        Engine.log("Still offline. The VPN stays on and keeps trying every 20 s")
                        stopCore()
                        // A new location ends the wait early.
                        var waited = 0
                        while (waited < 20_000 && !relocateRequested) { delay(500); waited += 500 }
                    }
                    Engine.log("No luck. Dropping everything and starting over with a fresh scan")
                }
            }
            stopCore()
            delay(s.retryMs())
        }
    }

    /** Reads the active Firefox account's data left every half minute while the session runs. */
    private suspend fun pollFxQuota() {
        var round = 0
        while (currentCoroutineContext().isActive) {
            val c = Fx.session
            if (c == null || !c.alive) return
            val u = withContext(Dispatchers.IO) { c.status() }?.optJSONObject("active_account")?.optJSONObject("usage")
            if (u != null) {
                val t = fxQuotaText(u.optBoolean("unlimited"), u.optLong("limit_bytes"), u.optLong("remaining_bytes"), u.optString("reset_at").take(10).takeIf { !it.startsWith("0001") } ?: "")
                if (t.isNotEmpty()) Engine.fxQuota.value = t
            }
            // Every account once a minute: the daily usage, the low-data alert and the account-changed notice.
            if (round % 2 == 0) {
                val list = withContext(Dispatchers.IO) { c.accountList() }?.accounts
                if (list != null) {
                    val st = SettingsStore.current
                    withContext(Dispatchers.IO) { FxUsage.record(this@TunnelService, list, st.fxAlertPercent, notifySwitch = true) }
                    list.firstOrNull { it.active }?.let { a ->
                        Engine.fxAccount.value = a.email
                        Engine.fxLeft.value = if (a.unlimited) getString(R.string.fx_unlimited) else if (a.limitBytes > 0) FxUsage.gb(a.remainingBytes) else null
                    }
                }
            }
            round++
            delay(30_000)
        }
    }

    /** Waits (without burning connection attempts) until the phone has a real network again. */
    private suspend fun awaitNetwork() {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        var logged = false
        while (currentCoroutineContext().isActive && cm.activeNetwork == null) {
            if (!logged) { Engine.log("No network. Waiting for it to come back"); logged = true }
            delay(2000)
        }
    }

    // ------------------------------------------------------------------- core

    private suspend fun startCore(s: Settings, port: Int, fresh: Boolean): Boolean {
        if (s.route == Route.WARP) return startWarp(s, port, fresh)
        if (s.route == Route.OPENRUNG) return startOpenRung(port)
        if (s.route == Route.LANTERN) return startLantern(port)
        if (s.route == Route.V2RAY) {
            withContext(Dispatchers.IO) { Leftovers.kill() }
            fxFatal = null
            // A new proxy choice asks for a reconnect; this start already reads it.
            relocateRequested = false
            return startV2ray(port)
        }
        if (s.route == Route.AETHER_OPENRUNG) return startChainedOpenRung(s, port, fresh)
        if (s.route == Route.FIREFOX) {
            if (!fxChained) {
                if (startFirefox(s, port)) return true
                // Cut short by a new location: that says nothing about the direct way.
                if (relocateRequested) return false
                // Retrying cannot fix an account problem, and the person may have switched the fallback off.
                if (fxFatal != null || !s.fxFallback) return false
                Engine.log("Mozilla could not be reached directly: trying through Aether")
                stopCore()
                fxChained = true
            }
            if (startChained(s, port, fresh)) return true
            // The direct way gets another chance on the next attempt.
            if (fxFatal == null && !relocateRequested) fxChained = false
            return false
        }
        if (s.route == Route.AETHER_FIREFOX) return startChained(s, port, fresh)
        if (s.helperActive && s.hvMode != "psiphon") return startWithHelper(s, port, fresh)
        return startAether(s, port, fresh)
    }

    /** OpenRung, Lantern, Tor or Firefox VPN on their own port first; Aether then makes its handshake through it. */
    private suspend fun startWithHelper(s: Settings, port: Int, fresh: Boolean): Boolean {
        withContext(Dispatchers.IO) { Leftovers.kill() }
        fxFatal = null
        relocateRequested = false
        // The other cores as helpers: each listens on the loopback helper port only.
        val own = s.copy(socksPort = AETHER_HV_PORT, socksShare = false, httpEnabled = false, httpShare = false, hvMode = "off")
        val up = if (s.hvMode == "v2ray") {
            startV2ray(AETHER_HV_PORT)
        } else if (s.hvMode == "tor") {
            // A second Aether process that runs Tor alone; ready once a real request got through.
            startAether(own.copy(route = Route.TOR_ONLY), AETHER_HV_PORT, fresh)
        } else if (s.hvMode == "firefox") {
            startFirefox(own, AETHER_HV_PORT)
        } else if (s.hvMode == "lantern") {
            if (!LanternCore(this).available) { fxFatal = getString(R.string.lantern_err_missing); return false }
            // The helper has its own account and server. No automatic route switch for it.
            val hs = LanternProfile.HANDSHAKE
            runLantern(AETHER_HV_PORT, LanternCore.savedServer(this, hs), switchWhenUsedUp = false, profile = hs)
        } else {
            if (!OpenRungCore(this).available) { fxFatal = getString(R.string.openrung_err_missing); return false }
            // Same start as the OpenRung route: a chosen relay that is down falls back to its country.
            startOpenRung(AETHER_HV_PORT)
        }
        if (!up) return false
        val helper = core ?: return false
        Engine.log("The helper is up, starting Aether with --handshake-via")
        if (!startAether(s, port, fresh, helper)) return false
        if (s.hvStopAfter) stopHelper(helper, port)
        return true
    }

    /**
     * Stops the helper of a connected Aether, but only after a real request has gone through the tunnel;
     * otherwise it stays. Aether is then the only core. If the link drops, the next attempt starts both again.
     */
    private suspend fun stopHelper(helper: CoreHandle, port: Int) {
        val chain = core as? ChainCore ?: return
        delay(3000) // let the connection move to the direct line
        val works = withContext(Dispatchers.IO) {
            Socks.httpGet(port, "cp.cloudflare.com", "/generate_204", 10_000) != null
        }
        if (!works) {
            Engine.log("The tunnel did not answer yet: the helper stays on")
            return
        }
        if (core !== chain) return
        core = chain.last
        if (helper is FirefoxCore) Fx.session = null
        withContext(Dispatchers.IO) { helper.stop(3000L) }
        Engine.log("Connected: the helper was stopped")
    }

    /**
     * sing-box with the user's proxies; ready once a real request has gone through it. In automatic
     * mode, when nothing answers, the proxies are tested again (once) and it starts over.
     */
    private suspend fun startV2ray(port: Int): Boolean {
        val c = V2rayCore(this)
        if (!c.available) { fxFatal = getString(R.string.v2_err_missing); return false }
        val data = withContext(Dispatchers.IO) { V2Store.load(this@TunnelService) }
        val mayRescan = data.selected.isEmpty() && data.all.size > 1
        if (mayRescan && V2rayCore.rescanDue) rescanV2ray()
        core = c
        // A shorter first wait when a rescan can still follow.
        val first = if (mayRescan && !V2rayCore.rescanned) 25_000L else 60_000L
        if (runV2ray(c, port, first)) return true
        if (!mayRescan || V2rayCore.rescanned || fxFatal != null || !currentCoroutineContext().isActive) return false
        withContext(Dispatchers.IO) { c.stop() }
        rescanV2ray()
        core = c
        return runV2ray(c, port, 60_000L)
    }

    private suspend fun rescanV2ray() {
        V2rayCore.rescanDue = false
        V2rayCore.rescanned = true
        Engine.log("V2Ray: no ping, testing the proxies again")
        try {
            if (!V2Tester.rescan(this)) Engine.log("V2Ray: no proxy answered the test")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Engine.log("V2Ray: test failed: ${e.message}")
        }
    }

    private suspend fun runV2ray(c: V2rayCore, port: Int, waitMs: Long): Boolean {
        val started = try {
            withContext(Dispatchers.IO) { c.start(port) }
        } catch (e: Exception) {
            Engine.log("Could not start the V2Ray core: ${e.message}")
            return false
        }
        if (!started) { fxFatal = getString(R.string.v2_err_empty); return false }
        val deadline = SystemClock.elapsedRealtime() + waitMs
        while (currentCoroutineContext().isActive && SystemClock.elapsedRealtime() < deadline) {
            if (!c.alive) return false
            if (withContext(Dispatchers.IO) { Socks.httpGet(port, "cp.cloudflare.com", "/generate_204", 8_000) } != null) {
                c.connected()
                return true
            }
            delay(1000)
        }
        if (currentCoroutineContext().isActive) c.skipStarted()
        return false
    }

    /** WARP over MASQUE: the core listens on the app's SOCKS port and is ready once it prints WARPCORE_READY. Problems retrying cannot fix go to [fxFatal]. */
    private suspend fun startWarp(s: Settings, port: Int, fresh: Boolean): Boolean {
        // Default: Aether with the settings ZedSecure uses for MASQUE. The standalone Go core is the other choice.
        if (WarpStore.engine.value != "go") return startAether(WarpAether.settings(s, port), port, fresh)
        withContext(Dispatchers.IO) { Leftovers.kill() }
        fxFatal = null
        if (!WarpStore.registered.value) { fxFatal = getString(R.string.warp_err_no_identity); return false }
        val c = WarpCore(this)
        core = c
        try {
            withContext(Dispatchers.IO) { c.start(port, s.socksBind(), WarpStore.endpoint.value, WarpStore.sni.value, WarpStore.transport.value) }
        } catch (e: Exception) {
            Engine.log("Could not start the WARP core: ${e.message}")
            return false
        }
        val deadline = SystemClock.elapsedRealtime() + 30_000L
        while (currentCoroutineContext().isActive && SystemClock.elapsedRealtime() < deadline) {
            if (!c.alive) return false
            if (c.ready && withContext(Dispatchers.IO) { portOpen(port) }) {
                Engine.log("WARP: ready on port $port")
                return true
            }
            delay(300)
        }
        return false
    }

    /** Lantern on the app's SOCKS port. A saved server that fails is replaced once by the automatic one. */
    private suspend fun startLantern(port: Int): Boolean {
        withContext(Dispatchers.IO) { Leftovers.kill() }
        fxFatal = null
        // A request left over from an OpenRung session would end the monitor at once, again and again.
        relocateRequested = false
        if (!LanternCore(this).available) { fxFatal = getString(R.string.lantern_err_missing); return false }
        val saved = LanternCore.savedServer(this)
        if (runLantern(port, saved)) return true
        // A new choice cut the attempt short: the next one reads it.
        if (relocateRequested || saved == null || !currentCoroutineContext().isActive) return false
        Engine.log("Lantern: the saved server did not connect, trying automatic")
        stopCore()
        return runLantern(port, null)
    }

    /** Ready once lancore reports "connected". */
    private suspend fun runLantern(
        port: Int, server: String?, switchWhenUsedUp: Boolean = true, profile: LanternProfile = LanternProfile.MAIN,
    ): Boolean {
        val c = LanternCore(this, profile)
        core = c
        if (switchWhenUsedUp) c.onUsedUp = {
            mainHandler.post {
                // Only while this core is still the one of a running session.
                if (core === c && job?.isActive == true) autoSwitch(LanternAutoSwitch.targets(this))
            }
        }
        try {
            withContext(Dispatchers.IO) { c.start(port, server) }
        } catch (e: Exception) {
            Engine.log("Could not start the Lantern core: ${e.message}")
            return false
        }
        // Longer than lancore's own 90 s limit, so that its error reaches the log.
        val deadline = SystemClock.elapsedRealtime() + 120_000L
        while (currentCoroutineContext().isActive && SystemClock.elapsedRealtime() < deadline) {
            if (!c.alive || c.failure != null || relocateRequested) return false
            if (c.ready && withContext(Dispatchers.IO) { portOpen(port) }) return true
            delay(300)
        }
        return false
    }

    /** Aether first, on its own loopback port; orcore then reaches the broker and the relays through it. */
    private suspend fun startChainedOpenRung(s: Settings, port: Int, fresh: Boolean): Boolean {
        // Also cleared here: if Aether fails, an old request must not keep the attempt from being counted.
        relocateRequested = false
        // Do not spend minutes on Aether when the OpenRung core is not in this build.
        if (!OpenRungCore(this).available) { fxFatal = getString(R.string.openrung_err_missing); return false }
        val inner = s.copy(
            route = Route.AETHER, socksPort = AETHER_FX_PORT,
            socksShare = false, httpEnabled = false, httpShare = false, hvMode = "off"
        )
        if (!startAether(inner, AETHER_FX_PORT, fresh)) return false
        val aether = core ?: return false
        OpenRungRelays.via = aether
        Engine.log("Aether is up, starting OpenRung behind it")
        return startOpenRung(port, parent = aether)
    }

    /** OpenRung: ready once orcore reports "connected". [parent] = the Aether it goes through. */
    private suspend fun startOpenRung(port: Int, parent: CoreHandle? = null): Boolean {
        // A chained start must not kill the Aether that was just started.
        if (parent == null) withContext(Dispatchers.IO) { Leftovers.kill() }
        // Cleared before the choice is read, so a change made from here on is not lost.
        relocateRequested = false
        val choice = withContext(Dispatchers.IO) {
            if (OpenRungRelays.choice(this@TunnelService).relayId.isNotEmpty()) OpenRungRelays.refreshIfStale(this@TunnelService)
            OpenRungRelays.resolve(this@TunnelService)
        }
        val first = OpenRungCore(this)
        var ok = runOpenRung(first, port, choice, parent)
        // The chosen relay does not answer: stay in its country.
        if (!ok && !relocateRequested && choice.relayId.isNotEmpty() && choice.country.isNotEmpty() && currentCoroutineContext().isActive) {
            Engine.log("OpenRung: relay unavailable, trying ${choice.country}")
            // Only orcore is stopped; Aether stays up.
            withContext(Dispatchers.IO) { first.stop(3000L) }
            ok = runOpenRung(OpenRungCore(this), port, choice.copy(relayId = ""), parent)
        }
        if (ok) OpenRungRelays.addRecent(this, choice)
        return ok
    }

    private suspend fun runOpenRung(c: OpenRungCore, port: Int, choice: OrChoice, parent: CoreHandle?): Boolean {
        if (parent == null) withContext(Dispatchers.IO) { Leftovers.kill() }
        fxFatal = null
        if (!c.available) { fxFatal = getString(R.string.openrung_err_missing); return false }
        core = if (parent != null) ChainCore(parent, c) else c
        try {
            withContext(Dispatchers.IO) { c.start(port, choice, upstream = parent?.let { "127.0.0.1:$AETHER_FX_PORT" }) }
        } catch (e: Exception) {
            Engine.log("Could not start the OpenRung core: ${e.message}")
            return false
        }
        val deadline = SystemClock.elapsedRealtime() + 120_000L
        while (currentCoroutineContext().isActive && SystemClock.elapsedRealtime() < deadline) {
            if (!c.alive || parent?.alive == false || relocateRequested) return false
            if (c.ready && withContext(Dispatchers.IO) { portOpen(port) }) return true
            delay(300)
        }
        return false
    }

    /** Aether first, on its own loopback port; the Firefox core then reaches Mozilla through it. */
    private suspend fun startChained(s: Settings, port: Int, fresh: Boolean): Boolean {
        val inner = s.copy(
            route = Route.AETHER, socksPort = AETHER_FX_PORT,
            socksShare = false, httpEnabled = false, httpShare = false, hvMode = "off"
        )
        if (!startAether(inner, AETHER_FX_PORT, fresh)) return false
        Engine.log("Aether is up, starting Firefox VPN behind it")
        return startFirefox(s, port, upstream = "127.0.0.1:$AETHER_FX_PORT", parent = core)
    }

    /** [helper] = a running core that must stay up: it is stopped together with Aether. */
    private suspend fun startAether(s: Settings, port: Int, fresh: Boolean, helper: CoreHandle? = null): Boolean {
        withContext(Dispatchers.IO) {
            if (helper == null) Leftovers.kill()
            cleanPsiphonDirs()
        }
        val c = CoreProcess(this)
        core = if (helper != null) ChainCore(helper, c) else c
        try {
            c.start(ArgBuilder.build(this, s, fresh, psiSlot), s.aetherVer)
        } catch (e: Exception) {
            Engine.log("Could not start core: ${e.message}")
            return false
        }
        // How long a first route search may take before it counts as a failed attempt. Same numbers
        // as the Windows app: a slow search on a bad network is not a failure.
        val limit = when {
            s.route.usesTor -> 720_000L
            s.route.usesPsiphon || s.helperActive -> 420_000L
            else -> 300_000L
        }
        val deadline = SystemClock.elapsedRealtime() + limit
        // Tor opens its SOCKS port at once, long before a circuit works. So for Tor routes the
        // connection only counts as up after a real request has gone through it.
        var torOk = !s.route.usesTor
        var lastTorProbe = 0L
        var torLogged = false
        while (currentCoroutineContext().isActive && SystemClock.elapsedRealtime() < deadline) {
            if (!c.alive) return false
            // A new location restarts the attempt. OpenRung reads its choice after Aether is up, so it need not.
            if (relocateRequested && !SettingsStore.current.route.usesOpenRung) return false
            val waited = SystemClock.elapsedRealtime() - (deadline - limit)
            // Aether opens the Psiphon/Tor port immediately and only starts the SOCKS port once the
            // WARP tunnel is validated, so wait for both, plus Psiphon's own "ready" line.
            val ready = withContext(Dispatchers.IO) {
                portOpen(port) && (port == s.socksPort || portOpen(s.socksPort))
            } && (!s.route.usesPsiphon || c.psiphonReady || waited > 60_000) &&
                // Plain Aether: the port can accept connections before the tunnel is validated, so do
                // not bring up the VPN (or show Connected) until Aether says it is really ready.
                (s.route != Route.AETHER || c.socksReady || waited > (if (s.helperActive) 360_000 else 90_000))
            if (ready && !torOk) {
                val now = SystemClock.elapsedRealtime()
                if (now - lastTorProbe >= 3_000) {
                    lastTorProbe = now
                    if (!torLogged) { Engine.log("Waiting until Tor really carries traffic"); torLogged = true }
                    torOk = withContext(Dispatchers.IO) {
                        Socks.httpGet(port, "cp.cloudflare.com", "/generate_204", 15_000)
                            ?: Socks.httpGet(port, "www.gstatic.com", "/generate_204", 15_000)
                    } != null
                    if (torOk) Engine.log("Tor is carrying traffic")
                }
            }
            if (ready && torOk) return true
            delay(500)
        }
        return false
    }

    /**
     * Firefox VPN: starts the Firefox core on the SOCKS port and waits until it has really opened a
     * session to Mozilla. Problems that retrying cannot fix are left in [fxFatal].
     */
    private suspend fun startFirefox(s: Settings, port: Int, upstream: String? = null, parent: CoreHandle? = null): Boolean {
        withContext(Dispatchers.IO) {
            // A chained start must not kill the Aether that was just started.
            if (parent == null) Leftovers.kill()
            Fx.releaseManagement()
        }
        fxFatal = null
        if (Fx.accountCount(this) == 0) {
            Engine.log("Firefox VPN: no account yet")
            fxFatal = getString(R.string.fx_err_no_account)
            return false
        }
        val c = FirefoxCore(this)
        core = if (parent != null) ChainCore(parent, c) else c
        Fx.session = c
        try {
            withContext(Dispatchers.IO) { c.start(s, off = false, upstream = upstream) }
        } catch (e: Exception) {
            Engine.log("Could not start the Firefox core: ${e.message}")
            return false
        }
        // The core gives up a connection attempt by itself after about a minute; allow a little more.
        val deadline = SystemClock.elapsedRealtime() + 150_000L
        while (currentCoroutineContext().isActive && SystemClock.elapsedRealtime() < deadline) {
            if (!c.alive || relocateRequested) return false
            if (!c.apiReady) { delay(300); continue }
            val st = withContext(Dispatchers.IO) { c.status() }
            if (st != null) {
                val state = st.optJSONObject("state")
                val phase = state?.optString("phase").orEmpty()
                val code = state?.optString("code").orEmpty()
                val failure = st.optString("connect_failure")
                when {
                    code == "no_accounts" -> { fxFatal = getString(R.string.fx_err_no_account); return false }
                    code == "no_usable_account" -> {
                        fxFatal = getString(R.string.fx_err_no_usable, state?.optString("message").orEmpty())
                        return false
                    }
                    failure == "sign_in" -> { fxFatal = getString(R.string.fx_err_sign_in); return false }
                    failure == "quota" -> { fxFatal = getString(R.string.fx_err_quota); return false }
                    failure == "not_entitled" -> { fxFatal = getString(R.string.fx_err_not_entitled); return false }
                    failure == "region" -> { fxFatal = getString(R.string.fx_err_region); return false }
                    failure == "location_refused" -> { fxFatal = getString(R.string.fx_err_location); return false }
                    failure.isNotEmpty() -> {
                        Engine.log("Firefox VPN: connecting failed ($failure)")
                        return false
                    }
                }
                val pending = st.optBoolean("connect_pending")
                if (phase == "running" && !pending && st.optJSONObject("proxy") != null &&
                    withContext(Dispatchers.IO) { portOpen(port) }
                ) {
                    Engine.log("Firefox VPN: connected to Mozilla")
                    return true
                }
            }
            delay(500)
        }
        return false
    }

    /** Deletes Psiphon data folders from earlier slots (a failed one may be broken or locked). */
    private fun cleanPsiphonDirs() {
        val keep = if (psiSlot == 0) "psiphon" else "psiphon-$psiSlot"
        listOf(AETHER_250, AETHER_288).flatMap { File(filesDir, ArgBuilder.coreDirName(it)).listFiles()?.toList().orEmpty() }.forEach {
            if (it.isDirectory && (it.name == "psiphon" || it.name.startsWith("psiphon-")) && it.name != keep) {
                it.deleteRecursively()
            }
        }
    }

    private suspend fun stopCore() {
        val c = core ?: return
        core = null
        Fx.session = null
        withContext(Dispatchers.IO) { c.stop() }
    }

    private fun portOpen(port: Int): Boolean = try {
        Socket().use { it.connect(InetSocketAddress(LocalHost.host, port), 300) }
        true
    } catch (_: Exception) {
        false
    }

    /**
     * Returns when the link is considered dead: core exited, or too many probes in a row failed
     * while no data was flowing either.
     *
     * Psiphon and Tor are slow to answer and often stall a single new connection for many seconds
     * while the rest of the traffic is fine, so for those routes the monitor is more patient:
     * longer probe timeout, a higher failure limit, a longer pause between probes, and any data
     * that arrived in the last 20 s proves the link is alive. Dropping a working link is worse
     * than waiting a little longer: every drop restarts the core and throws the gateway away.
     */
    private suspend fun monitor(s: Settings, port: Int) {
        val slow = s.route.slow
        // Firefox VPN goes through Mozilla's proxy, which can answer slowly on a weak network. It is
        // given a patient monitor of its own: a longer probe timeout (two hosts are tried, so a dead
        // link is noticed after about 2 x 12 s), at least 10 s between probes, and data that arrived
        // in the last 20 s counts as proof that the link is alive. The failure limit is its own setting.
        val fx = s.route.usesFirefox
        // OpenRung and Lantern move to another server by themselves, so they get the same patience as Firefox VPN.
        val selfHealing = s.route.usesOpenRung || s.route.usesLantern || s.route.usesV2ray
        val timeout = if (slow) 25_000 else if (fx || selfHealing) 12_000 else 8_000
        val limit = if (slow) maxOf(s.pingLimit(), 5) else s.pingLimit()
        val ticks = (if (slow) maxOf(s.pingEverySec(), 8) else if (fx || selfHealing) maxOf(s.pingEverySec(), 10) else s.pingEverySec()) * 2
        val aliveWindowMs = if (slow || fx || selfHealing) 20_000L else 0L
        var fails = 0
        while (currentCoroutineContext().isActive) {
            if (rescanRequested || networkChanged || relocateRequested) return
            if (core?.alive != true) {
                Engine.log("Core is not running anymore")
                Engine.lastReason.value = getString(R.string.reason_core)
                return
            }
            val r = withContext(Dispatchers.IO) {
                Socks.httpGet(port, "cp.cloudflare.com", "/generate_204", timeout)
                    ?: Socks.httpGet(port, "www.gstatic.com", "/generate_204", timeout)
            }
            if (networkChanged || relocateRequested) return
            val now = SystemClock.elapsedRealtime()
            val recentData = Engine.rxBps.value > 0 || (aliveWindowMs > 0 && now - lastRxAt < aliveWindowMs)
            if (r != null) {
                fails = 0
                Engine.pingMs.value = r.first.toInt()
            } else if (recentData) {
                // The probe is starved by a busy download or is just slow, but data is arriving: the link is alive.
                fails = 0
                Engine.pingMs.value = null
            } else {
                fails++
                Engine.pingMs.value = null
                Engine.log("Ping failed ($fails/$limit), last data ${(now - lastRxAt) / 1000} s ago")
                if (fails >= limit) {
                    Engine.lastReason.value = getString(R.string.reason_pings, limit)
                    return
                }
            }
            // Wait between probes, but react to a rescan request or a network change within half a second.
            repeat(ticks) {
                if (rescanRequested || networkChanged || relocateRequested) return
                delay(500)
            }
        }
    }

    /**
     * Downloads a small file through the tunnel and publishes the speed. Returns true when the link
     * is clearly too slow (a reason to look for a better gateway); false when it is fine or when
     * the test could not run at all.
     */
    private suspend fun checkSpeed(port: Int): Boolean {
        delay(2000) // let the tunnel settle
        val hosts = listOf(
            "speed.cloudflare.com" to "/__down?bytes=1000000",
            "cachefly.cachefly.net" to "/1mb.test",
            "ipv4.download.thinkbroadband.com" to "/1MB.zip",
        )
        for ((host, path) in hosts) {
            val r = withContext(Dispatchers.IO) { Socks.download(port, host, path, 1_000_000, 10_000) } ?: continue
            val (status, bytes, ms) = r
            if (status != 200 || bytes <= 0 || ms <= 0) continue
            val bps = bytes * 1000 / ms
            Engine.speedBps.value = bps
            Engine.log("Speed test: ${bps / 1024} KB/s ($bytes bytes in $ms ms via $host)")
            return bps < SLOW_BPS
        }
        Engine.log("Speed test: no result")
        return false
    }

    private suspend fun fetchExit(port: Int) {
        // The tunnel (especially Psiphon) may need a moment: retry a few times before giving up.
        var r: Pair<Long, String>? = null
        for (i in 0 until 4) {
            r = withContext(Dispatchers.IO) { Socks.httpGet(port, "www.cloudflare.com", "/cdn-cgi/trace", 15_000) }
            if (r != null) break
            delay(3000)
        }
        if (r == null) return
        val map = r.second.lines().mapNotNull { l -> l.split("=", limit = 2).takeIf { it.size == 2 } }.associate { it[0] to it[1].trim() }
        val ip = map["ip"] ?: return
        Engine.exitInfo.value = if (map["loc"] != null) "$ip (${map["loc"]})" else ip
        Engine.exitCountry.value = map["loc"]?.trim()?.uppercase()?.takeIf { it.length == 2 && it.all { ch -> ch in 'A'..'Z' } }
    }

    // ---------------------------------------------------------------- network

    /**
     * Watches the physical default network. This app is excluded from its own VPN, so the default
     * network it sees is the real Wi-Fi / mobile one, not the TUN.
     */
    private fun watchNetwork() {
        if (netCb != null) return
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val prev = lastNet
                lastNet = network
                if (prev != null && prev != network &&
                    Engine.status.value.phase == Phase.CONNECTED &&
                    SystemClock.elapsedRealtime() - connectedAt > 3000
                ) {
                    Engine.lastReason.value = getString(R.string.reason_network)
                    Engine.log("Default network changed")
                    networkChanged = true
                } else if (prev != null && prev != network) {
                    // Still connecting (or paused) when the network changed: the saved gateway and server
                    // name belong to the old network, so they are cleared here as well.
                    clearAetherSniCache()
                }
            }
        }
        try {
            cm.registerDefaultNetworkCallback(cb)
            netCb = cb
        } catch (e: Exception) {
            Engine.log("Network watcher unavailable: ${e.message}")
        }
    }

    /**
     * Forgets what the core saved for the old network: the last working gateway and the server name
     * (SNI) that passed the test there (`aether-lastconn*.toml`, `aether-sni*.toml` in the core folder),
     * so the next start scans and tests again instead of trusting a choice made on another network.
     * Accounts, Psiphon and Tor data are not touched. The core never needs these files to exist.
     */
    private fun clearAetherSniCache() {
        runCatching {
            for (ver in listOf(AETHER_250, AETHER_288)) File(filesDir, ArgBuilder.coreDirName(ver)).listFiles()?.forEach {
                if (it.isFile && (it.name.startsWith("aether-lastconn") || it.name.startsWith("aether-sni"))) it.delete()
            }
        }
    }

    /**
     * A session that starts on a network other than the one of the previous session (new Wi-Fi, another
     * SIM, Wi-Fi after mobile data) begins with that cache cleared. Same network: the cache is kept,
     * so a quick reconnect still works.
     */
    private fun clearCacheIfNewNetwork() {
        runCatching {
            val cm = getSystemService(ConnectivityManager::class.java) ?: return
            val net = cm.activeNetwork ?: return
            val caps = cm.getNetworkCapabilities(net)
            val kind = when {
                caps == null -> "?"
                caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
                caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) -> "cell"
                caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET) -> "eth"
                else -> "other"
            }
            val sig = "$kind:${net.networkHandle}"
            val sp = getSharedPreferences("net_state", MODE_PRIVATE)
            if (sp.getString("last", null) != sig) {
                clearAetherSniCache()
                Engine.log("New network: saved gateway and server name cleared")
            }
            sp.edit().putString("last", sig).apply()
        }
    }

    private fun unwatchNetwork() {
        val cb = netCb ?: return
        netCb = null
        lastNet = null
        runCatching { getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb) }
    }

    // -------------------------------------------------------------------- tun

    private fun bringUpTun(s: Settings, port: Int): Boolean {
        val b = Builder()
            .setSession("8 VPN")
            .setMtu(s.mtu())
            .addAddress("198.18.0.1", 32)
            .addRoute("0.0.0.0", 0)

        // IPv6 on the TUN only when the exit can carry it. With an IPv4-only exit (the default, and
        // always for Psiphon/Tor), an IPv6 address + ::/0 route makes apps connect to the AAAA
        // answer first; the core cannot dial it and downloads stall or get cut.
        // "Remote names" mode: Psiphon/Tor exits (TCP only) and the hev-tcp engine. Apps ask hev's
        // local DNS (198.18.0.2) which hands out fake addresses; the core resolves the real name.
        // No UDP goes through the tunnel at all in this mode.
        // With sing-box the names are resolved by sing-box itself (DNS over TCP through the proxy),
        // so the TUN keeps real resolver addresses and no fake-address mode is needed.
        val useSb = s.tunEngine == "singbox" && SingBox.available
        if (s.tunEngine == "singbox" && !useSb) Engine.log("sing-box library is not in this build, using hev-socks5-tunnel")
        val remoteDns = !useSb && (s.route.slow || s.route.usesFirefox || s.route.usesWarp || s.route.usesOpenRung || s.route.usesLantern || s.route.usesV2ray || s.tunEngine == "hev-tcp")
        val v6 = s.ipVersion != "4" && !s.route.slow && !remoteDns
        if (v6) {
            b.addAddress("fc00::1", 128)
            b.addRoute("::", 0)
        }

        // Real resolvers, reached through the tunnel (UDP/53 -> hev -> SOCKS UDP ASSOCIATE -> core).
        // Apps and Android then cache the answers and connect by IP, instead of every new TCP
        // connection making the core do its own uncached DNS lookup over the slow link.
        // Psiphon/Tor exits carry TCP only, so there names are resolved remotely (hev mapdns).
        if (remoteDns) b.addDnsServer("198.18.0.2") else tunDnsServers(s).forEach { runCatching { b.addDnsServer(it) } }

        val apps = s.splitApps
        try {
            if (s.splitMode == "include" && apps.isNotEmpty()) {
                apps.forEach { runCatching { b.addAllowedApplication(it) } }
            } else {
                // The core's own sockets must never loop back into the tunnel.
                b.addDisallowedApplication(packageName)
                if (s.splitMode == "exclude") apps.forEach { runCatching { b.addDisallowedApplication(it) } }
            }
        } catch (e: Exception) {
            Engine.log("Split tunneling error: ${e.message}")
        }

        val fd = b.establish() ?: return false
        tun = fd
        Engine.log("TUN up: engine=${s.tunEngine}, mtu=${s.mtu()}, dns=" + (if (remoteDns) "remote" else tunDnsServers(s).joinToString(",")))

        if (useSb) {
            if (startSingBox(fd, port, s, v6)) return true
            Engine.log("sing-box failed to start, falling back to hev-socks5-tunnel")
            runCatching { fd.close() }
            tun = null
            return bringUpTun(s.copy(tunEngine = "hev"), port)
        }

        if (s.tunEngine == "tun2socks") {
            if (s.route.slow) {
                Engine.log("Psiphon/Tor routes need hev-socks5-tunnel (remote DNS); not using tun2socks")
            } else if (!Tun2Socks.available) {
                Engine.log("tun2socks library is not in this build, using hev-socks5-tunnel")
            } else if (startTun2Socks(fd, port, s)) {
                return true
            } else {
                Engine.log("tun2socks failed to start, falling back to hev-socks5-tunnel")
            }
        }

        val cfg = File(filesDir, "hev.yml")
        val yml = ArrayList<String>()
        yml += listOf("tunnel:", "  mtu: ${s.mtu()}", "  ipv4: 198.18.0.1")
        if (v6) yml += "  ipv6: 'fc00::1'"
        yml += listOf("socks5:", "  port: $port", "  address: ${LocalHost.host}")
        // Standard SOCKS5 UDP ASSOCIATE for every engine mode except hev-tcp. Leaving this line out
        // is not "no UDP": hev then defaults to its own UDP-over-TCP command (0x05), which Psiphon's
        // SOCKS proxy rejects once per flow, so apps that retry QUIC flood it with refused connections.
        if (s.tunEngine != "hev-tcp") yml += "  udp: 'udp'"
        if (remoteDns) {
            yml += listOf(
                "mapdns:", "  address: 198.18.0.2", "  port: 53", "  network: 100.64.0.0",
                "  netmask: 255.192.0.0", "  cache-size: 10000"
            )
        }
        // Bigger TCP buffer and longer timeouts than hev's defaults (64 KB / 5 s connect), which
        // are too tight for a WARP link. Keys unknown to a given hev version are ignored.
        yml += listOf(
            "misc:", "  tcp-buffer-size: ${s.tcpKb() * 1024}", "  connect-timeout: ${if (s.route.slow) 30000 else 15000}",
            "  tcp-read-write-timeout: 300000", "  udp-read-write-timeout: 60000",
            "  max-session-count: ${if (s.route.slow) 1024 else 0}", "  log-level: warn"
        )
        cfg.writeText(yml.joinToString("\n") + "\n")
        hevOn = try {
            TProxyService.TProxyStartService(cfg.path, fd.fd)
        } catch (e: Throwable) {
            Engine.log("hev-socks5-tunnel failed to start: ${e.message}")
            false
        }
        if (!hevOn) {
            fd.close()
            tun = null
            return false
        }
        startStats()
        return true
    }

    /** Starts sing-box on the TUN that bringUpTun just established. */
    private fun startSingBox(fd: ParcelFileDescriptor, port: Int, s: Settings, v6: Boolean): Boolean {
        val config = SingBox.buildConfig(s, port, v6, tunDnsServers(s).first())
        val err = SingBox.start(this, fd, config) { protect(it) }
        if (err != null) {
            Engine.log("sing-box: $err")
            return false
        }
        sbOn = true
        // sing-box has no byte counters here, so the speed shown (and the "link is alive" check in
        // monitor()) comes from this app's own network counters: the core runs under the same uid.
        startUidStats()
        Engine.log("sing-box (gVisor) running on the TUN")
        return true
    }

    /**
     * IPv4 resolver addresses for the TUN: the user's DNS setting if it has any. Empty: Google DNS on the Firefox
     * routes (with 1.1.1.1 some apps such as Instagram got the ISP's fake 10.10.34.x answers and timed out),
     * Cloudflare on the other routes.
     */
    private fun tunDnsServers(s: Settings): List<String> {
        val custom = s.dns.split(',', ' ', ';', '\n')
            .map { it.trim().removeSuffix(":53") }
            .filter { it.isNotEmpty() && it.all { c -> c.isDigit() || c == '.' } }
        return custom.ifEmpty {
            if (s.route.usesFirefox) listOf("8.8.8.8", "8.8.4.4") else listOf("1.1.1.1", "1.0.0.1")
        }
    }

    /** Hands a dup of the TUN fd to tun2socks (it closes that dup itself on stop). */
    private fun startTun2Socks(fd: ParcelFileDescriptor, port: Int, s: Settings): Boolean {
        val raw = try {
            ParcelFileDescriptor.dup(fd.fileDescriptor).detachFd()
        } catch (e: Exception) {
            Engine.log("tun2socks: could not duplicate the TUN fd: ${e.message}")
            return false
        }
        val rc = try {
            Tun2Socks.start(raw, port, s.mtu(), s.tcpKb())
        } catch (e: Throwable) {
            Engine.log("tun2socks: ${e.message}")
            -9
        }
        if (rc != 0) {
            runCatching { ParcelFileDescriptor.adoptFd(raw).close() }
            Engine.log("tun2socks start failed (code $rc)")
            return false
        }
        t2sOn = true
        // tun2socks has no byte counters, so the speed shown (and the "link is alive" check in
        // monitor()) comes from this app's own network counters: the core runs under the same uid.
        startUidStats()
        Engine.log("tun2socks (Go + gVisor) running on the TUN")
        return true
    }

    private fun startUidStats() {
        statsJob?.cancel()
        statsJob = scope.launch {
            val uid = android.os.Process.myUid()
            var lastTx = android.net.TrafficStats.getUidTxBytes(uid)
            var lastRx = android.net.TrafficStats.getUidRxBytes(uid)
            while (isActive) {
                delay(1000)
                val tx = android.net.TrafficStats.getUidTxBytes(uid)
                val rx = android.net.TrafficStats.getUidRxBytes(uid)
                if (tx >= 0 && rx >= 0 && lastTx >= 0 && lastRx >= 0) {
                    Engine.txBps.value = (tx - lastTx).coerceAtLeast(0)
                    Engine.rxBps.value = (rx - lastRx).coerceAtLeast(0)
                    if (rx > lastRx) lastRxAt = SystemClock.elapsedRealtime()
                } else {
                    Engine.txBps.value = -1
                    Engine.rxBps.value = -1
                }
                lastTx = tx
                lastRx = rx
            }
        }
    }

    /**
     * Reads hev's byte counters once a second (speed display + "link is alive" check) and watches
     * the TUN data path. The ping probes go straight to the local SOCKS port and never touch the
     * TUN, so a healthy core with a stuck TUN engine looks perfect to them. If the apps keep
     * sending for 20 s and not one byte comes back, only hev is restarted (same TUN, same core,
     * same gateway), which clears every stuck session without a slow Psiphon / Tor reconnect.
     */
    private fun startStats() {
        statsJob = scope.launch {
            var lastTx = -1L
            var lastRx = -1L
            var stallSince = 0L
            var stallTicks = 0
            var lastRecycle = 0L
            while (isActive) {
                val st = try { TProxyService.TProxyGetStats() } catch (_: Throwable) { null }
                if (st != null && st.size >= 4) {
                    val now = SystemClock.elapsedRealtime()
                    if (lastTx < 0 || st[1] < lastTx || st[3] < lastRx) {
                        // First sample, or the counters restarted with the engine: new baseline.
                        lastTx = st[1]
                        lastRx = st[3]
                    }
                    val dTx = (st[1] - lastTx).coerceAtLeast(0)
                    val dRx = (st[3] - lastRx).coerceAtLeast(0)
                    Engine.txBps.value = dTx
                    Engine.rxBps.value = dRx
                    if (dRx > 0) {
                        lastRxAt = now
                        stallSince = 0L
                        stallTicks = 0
                    } else if (dTx > 0 && Engine.status.value.phase == Phase.CONNECTED) {
                        if (stallSince == 0L) stallSince = now
                        stallTicks++
                    }
                    lastTx = st[1]
                    lastRx = st[3]
                    if (stallSince != 0L && now - stallSince >= 20_000 && stallTicks >= 8 && now - lastRecycle >= 60_000) {
                        Engine.log("VPN data stall: apps kept sending for ${(now - stallSince) / 1000} s but nothing came back. Restarting the TUN engine (core and gateway stay)")
                        lastRecycle = now
                        stallSince = 0L
                        stallTicks = 0
                        if (recycleHev()) {
                            lastTx = -1L
                            lastRx = -1L
                        }
                    }
                }
                delay(1000)
            }
        }
    }

    /** Stops and restarts hev on the same TUN fd with the same config file. */
    private suspend fun recycleHev(): Boolean = withContext(Dispatchers.IO) {
        synchronized(this@TunnelService) {
            val fd = tun ?: return@synchronized false
            if (!hevOn || stopping) return@synchronized false
            runCatching { TProxyService.TProxyStopService() }
            try { Thread.sleep(300) } catch (_: InterruptedException) { }
            hevOn = try {
                TProxyService.TProxyStartService(File(filesDir, "hev.yml").path, fd.fd)
            } catch (e: Throwable) {
                Engine.log("hev restart failed: ${e.message}")
                false
            }
            hevOn
        }
    }

    // --------------------------------------------------------------- teardown

    private suspend fun teardown() {
        withContext(Dispatchers.IO) { teardownBlocking() }
    }

    /** Stops the TUN engine (tun2socks or hev) and closes the TUN. Safe to call twice. */
    @Synchronized
    private fun stopTunSide() {
        statsJob?.cancel()
        statsJob = null
        if (sbOn) {
            runCatching { SingBox.stop() }
            sbOn = false
        }
        if (t2sOn) {
            runCatching { Tun2Socks.stop() }
            t2sOn = false
        }
        if (hevOn) {
            runCatching { TProxyService.TProxyStopService() }
            hevOn = false
        }
        runCatching { tun?.close() }
        tun = null
    }

    private fun teardownBlocking() {
        synchronized(shareLock) {
            shareExit = null
            runCatching { ShareGateway.stop() }
        }
        unwatchNetwork()
        stopTunSide()
        val c = core
        Fx.session = null
        c?.stop()
        core = null
        wake?.let { if (it.isHeld) it.release() }
        wake = null
        wifi?.let { if (it.isHeld) it.release() }
        wifi = null
    }

    private fun acquireWake(s: Settings) {
        if (!s.keepAwake) return
        val pm = getSystemService(PowerManager::class.java)
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "8vpn:core").apply {
            setReferenceCounted(false)
            acquire()
        }
        // Without this, Wi-Fi may go to power save when the screen is off and the tunnel stalls.
        runCatching {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION")
            wifi = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "8vpn:wifi").apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    // ----------------------------------------------------------- notification

    private fun textFor(st: Status): String = when (st.phase) {
        Phase.CONNECTED -> if (Engine.paused.value) getString(R.string.vpn_paused) else getString(R.string.connected) + " · " + SettingsStore.current.activeLabel()
        Phase.CONNECTING -> getString(R.string.connecting)
        Phase.RECONNECTING -> getString(R.string.reconnecting) + " " + getString(R.string.attempt_of, st.attempt, SettingsStore.current.tries())
        Phase.STOPPING -> getString(R.string.stopping)
        Phase.IDLE -> getString(R.string.disconnected)
    }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(
            this, 1, Intent(this, TunnelService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
        )
        // Firefox VPN: the data left on the active account sits in the header line, so it shows collapsed.
        val left = Engine.fxLeft.value?.takeIf { Engine.status.value.phase == Phase.CONNECTED && SettingsStore.current.route.usesFirefox }
        val who = Engine.fxAccount.value?.let { FxUsage.shortName(it) }
        val b = Notification.Builder(this, CHANNEL)
        if (left != null) {
            b.setSubText(getString(R.string.fx_data_left, left))
            b.setStyle(Notification.BigTextStyle().bigText(text + "\n" + (who?.let { "$it · " } ?: "") + getString(R.string.fx_data_left, left)))
        }
        return b
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, R.drawable.ic_stat), getString(R.string.disconnect), stop
                ).build()
            )
            .build()
    }

    private fun promote() {
        if (foreground) return
        val n = notification(getString(R.string.connecting))
        if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(NOTIF_ID, n)
        foreground = true
    }

    companion object {
        private const val CHANNEL = "vpn"
        private const val NOTIF_ID = 8
        const val ACTION_STOP = "app.vpn8.STOP"
        const val ACTION_RESCAN = "app.vpn8.RESCAN"
        const val ACTION_PAUSE = "app.vpn8.PAUSE"
        const val ACTION_RESUME = "app.vpn8.RESUME"
        const val ACTION_RELOCATE = "app.vpn8.RELOCATE"
        const val ACTION_LANTERN_SELECT = "app.vpn8.LANTERN_SELECT"
        private const val ACTION_SWITCH = "app.vpn8.SWITCH_ROUTE"
        private const val ACTION_SHARE = "app.vpn8.SHARE_APPLY"
        private const val EXTRA_ROUTE = "route"
        private const val SLOW_BPS = 150_000L // below ~150 KB/s the link is treated as unusable

        fun pause(ctx: Context) {
            ctx.startService(Intent(ctx, TunnelService::class.java).setAction(ACTION_PAUSE))
        }

        fun resume(ctx: Context) {
            ctx.startService(Intent(ctx, TunnelService::class.java).setAction(ACTION_RESUME))
        }

        fun rescan(ctx: Context) {
            ctx.startService(Intent(ctx, TunnelService::class.java).setAction(ACTION_RESCAN))
        }

        fun relocate(ctx: Context) {
            ctx.startService(Intent(ctx, TunnelService::class.java).setAction(ACTION_RELOCATE))
        }

        fun selectLantern(ctx: Context) {
            ctx.startService(Intent(ctx, TunnelService::class.java).setAction(ACTION_LANTERN_SELECT))
        }

        fun applyShare(ctx: Context) {
            ctx.startService(Intent(ctx, TunnelService::class.java).setAction(ACTION_SHARE))
        }

        fun switchIntent(ctx: Context, route: Route): Intent =
            Intent(ctx, TunnelService::class.java).setAction(ACTION_SWITCH).putExtra(EXTRA_ROUTE, route.name)

        fun switchTo(ctx: Context, route: Route) {
            ctx.startForegroundService(switchIntent(ctx, route))
        }

        fun start(ctx: Context) {
            ctx.startForegroundService(Intent(ctx, TunnelService::class.java))
        }

        fun stop(ctx: Context) {
            ctx.startService(Intent(ctx, TunnelService::class.java).setAction(ACTION_STOP))
        }
    }
}
