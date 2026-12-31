package app.vpn8

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** The saved Lantern account; [email] null = not signed in. [expiresAt] is in Unix seconds, 0 = unknown. */
data class LanternUser(val email: String?, val pro: Boolean, val expiresAt: Long)

data class LanternDevice(val id: String, val name: String)

/** What the last or the running account command says. */
data class LanternAccountState(
    val user: LanternUser = LanternUser(null, false, 0L),
    val busy: Boolean = false,
    /** True when the command did not finish; [error] is lancore's text, which may be empty. */
    val failed: Boolean = false,
    val error: String = "",
    /** Not empty when a sign-in was refused because the account has no room for this device. */
    val devices: List<LanternDevice> = emptyList(),
)

/**
 * Runs lancore's "account", "login" and "logout". They use the same data folder as "connect", so call
 * them only while disconnected; a connect started meanwhile kills them (Leftovers). The state is kept
 * here so that closing the Settings section does not lose a result.
 */
object LanternAccount {
    private fun prefs(ctx: Context, profile: LanternProfile) = ctx.getSharedPreferences(profile.store, Context.MODE_PRIVATE)

    private fun savedUser(ctx: Context, profile: LanternProfile): LanternUser = prefs(ctx, profile).let {
        LanternUser(
            it.getString("account_email", null)?.ifEmpty { null },
            it.getBoolean("account_pro", false), it.getLong("account_expires", 0L),
        )
    }

    fun load(ctx: Context, profile: LanternProfile) {
        val state = profile.account
        if (!state.value.busy) state.value = state.value.copy(user = savedUser(ctx, profile))
    }

    fun refresh(ctx: Context, profile: LanternProfile) = run(ctx, profile, "account", null)

    /** [removeDevice] = the ID of a device to unlink first. The password is only written to stdin. */
    fun login(ctx: Context, profile: LanternProfile, email: String, password: String, removeDevice: String? = null) =
        run(ctx, profile, "login", JSONObject().put("email", email).put("password", password).putOpt("remove_device", removeDevice))

    fun logout(ctx: Context, profile: LanternProfile) = run(ctx, profile, "logout", null)

    /**
     * Deletes lancore's data folder (anonymous user and device ID); the next run of lancore creates new
     * ones. Only while disconnected and signed out: deleting does not unlink the device on the server.
     */
    @Synchronized
    fun recreate(context: Context, profile: LanternProfile) {
        val ctx = context.applicationContext
        val state = profile.account
        if (state.value.busy || savedUser(ctx, profile).email != null) return
        state.value = LanternAccountState(savedUser(ctx, profile), busy = true)
        thread(isDaemon = true, name = "lantern-recreate") {
            val ok = runCatching { File(ctx.filesDir, profile.store).deleteRecursively() }.getOrDefault(false)
            if (ok) {
                prefs(ctx, profile).edit().remove("account_email").remove("account_pro").remove("account_expires").apply()
                LanternCore.forgetAccountData(ctx, profile)
            }
            Engine.log(if (ok) "Lantern account: data deleted" else "Lantern account: could not delete data")
            state.value = LanternAccountState(savedUser(ctx, profile), failed = !ok)
        }
    }

    @Synchronized
    private fun run(context: Context, profile: LanternProfile, command: String, input: JSONObject?) {
        val state = profile.account
        if (state.value.busy) return
        val ctx = context.applicationContext
        state.value = LanternAccountState(savedUser(ctx, profile), busy = true)
        thread(isDaemon = true, name = "lantern-account") {
            var answered = false
            var error = ""
            var devices = emptyList<LanternDevice>()
            try {
                val dir = File(ctx.filesDir, profile.store).apply { mkdirs() }
                val lib = File(ctx.applicationInfo.nativeLibraryDir, "liblantern.so")
                val p = ProcessBuilder(lib.path, command, "-data-dir", dir.path).directory(dir).redirectErrorStream(true).apply {
                    environment()["HOME"] = dir.path
                    environment()["TMPDIR"] = ctx.cacheDir.path
                }.start()
                // Longer than lancore's own 90 s limit.
                thread(isDaemon = true) {
                    if (!p.waitFor(110, TimeUnit.SECONDS)) p.destroyForcibly()
                }
                p.outputStream.use { out ->
                    if (input != null) out.write("$input\n".toByteArray())
                }
                p.inputStream.bufferedReader().forEachLine { line ->
                    val e = runCatching { JSONObject(line) }.getOrNull() ?: return@forEachLine
                    when (e.optString("event")) {
                        "account" -> {
                            store(ctx, profile, command, e)
                            answered = true
                        }
                        "device_limit" -> {
                            val list = e.optJSONArray("devices")
                            devices = (0 until (list?.length() ?: 0)).mapNotNull { list?.optJSONObject(it) }
                                .map { LanternDevice(it.optString("id"), it.optString("name")) }
                            answered = true
                        }
                        // "error" is not fatal; "status" with "failed" is.
                        "error", "status" -> e.optString("error").takeIf { it.isNotEmpty() }?.let { error = it }
                    }
                }
            } catch (e: Exception) {
                error = e.message.orEmpty()
            }
            if (error.isNotEmpty()) Engine.log("Lantern account: $error")
            state.value = LanternAccountState(savedUser(ctx, profile), failed = !answered, error = error, devices = devices)
        }
    }

    private fun store(ctx: Context, profile: LanternProfile, command: String, e: JSONObject) {
        val old = savedUser(ctx, profile)
        val email = if (e.optBoolean("logged_in")) e.optString("email") else ""
        val pro = e.optBoolean("pro")
        prefs(ctx, profile).edit().putString("account_email", email).putBoolean("account_pro", pro)
            .putLong("account_expires", e.optLong("expires_at")).apply()
        // The allowance and the server list belong to the account and its plan.
        if (command != "account" || email != old.email.orEmpty() || pro != old.pro) LanternCore.forgetAccountData(ctx, profile)
    }
}
