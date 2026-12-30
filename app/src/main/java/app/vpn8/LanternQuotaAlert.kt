package app.vpn8

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import java.time.OffsetDateTime
import java.util.concurrent.TimeUnit

/** The "today's data is used up" notification of Lantern: shown once per allowance period. */
object LanternQuotaAlert {
    private const val CHANNEL = "lantern_quota"
    private const val NOTIF_ID = 10
    private const val SHOWN_UNTIL = "quota_alert_until"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("lantern", Context.MODE_PRIVATE)

    /** The routes offered instead of Lantern, with their button labels. Android shows at most three actions. */
    fun otherRoutes(ctx: Context): List<Pair<Route, String>> = buildList {
        if (OpenRungCore(ctx).available) add(Route.OPENRUNG to "OpenRung")
        // The Go engine of WARP needs a registered device first.
        if (WarpStore.engine.value != "go" || WarpStore.registered.value) add(Route.WARP to "WARP")
        add(Route.PSIPHON_ONLY to "Psiphon")
    }

    /** Takes every allowance that the running core reports. */
    fun update(ctx: Context, q: LanternQuota) {
        // The same rule as the text under the Connect button.
        if (!q.usedUp) {
            clear(ctx)
            return
        }
        val now = System.currentTimeMillis()
        if (now < prefs(ctx).getLong(SHOWN_UNTIL, 0L)) return
        val reset = q.resetAt?.let { runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() }
        // No reset time, or one that has passed: do not ask again for a day.
        val until = reset?.takeIf { it > now } ?: (now + TimeUnit.DAYS.toMillis(1))
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, ctx.getString(R.string.lantern_quota_channel), NotificationManager.IMPORTANCE_DEFAULT)
        )
        // Notifications are off: leave the period unmarked, so a later report can still show it.
        if (!nm.areNotificationsEnabled()) return
        val open = PendingIntent.getActivity(ctx, NOTIF_ID, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val text = ctx.getString(R.string.lantern_quota_notif_text)
        val builder = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(ctx.getString(R.string.lantern_data_used_up))
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            // Gone by itself when the new period starts.
            .setTimeoutAfter(until - now)
        otherRoutes(ctx).forEachIndexed { i, (route, label) ->
            val go = PendingIntent.getForegroundService(
                ctx, NOTIF_ID * 10 + i, TunnelService.switchIntent(ctx, route),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            builder.addAction(Notification.Action.Builder(Icon.createWithResource(ctx, R.drawable.ic_stat), label, go).build())
        }
        val n = builder.build()
        if (runCatching { nm.notify(NOTIF_ID, n) }.isSuccess) {
            prefs(ctx).edit().putLong(SHOWN_UNTIL, until).apply()
        }
    }

    /** Takes the place of the "used up" notification after the app switched by itself. */
    fun switched(ctx: Context, title: Int, text: String) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, ctx.getString(R.string.lantern_quota_channel), NotificationManager.IMPORTANCE_DEFAULT)
        )
        val open = PendingIntent.getActivity(ctx, NOTIF_ID, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(ctx.getString(title))
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(NOTIF_ID, n) }
    }

    /** Removes the notification but remembers that this period's one was shown. */
    fun dismiss(ctx: Context) {
        ctx.getSystemService(NotificationManager::class.java)?.cancel(NOTIF_ID)
    }

    /** Data is available again, or the account changed. */
    fun clear(ctx: Context) {
        dismiss(ctx)
        prefs(ctx).edit().remove(SHOWN_UNTIL).apply()
    }
}
