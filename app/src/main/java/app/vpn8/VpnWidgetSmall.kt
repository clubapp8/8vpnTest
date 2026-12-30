package app.vpn8

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

/**
 * The small home-screen widget (2 x 1): state, one line of detail and the connect / disconnect button.
 * No chart. It is redrawn together with the big one ([VpnWidget.refresh] calls [refresh]).
 */
class VpnWidgetSmall : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        SettingsStore.init(context)
        for (id in ids) manager.updateAppWidget(id, build(context))
    }

    companion object {
        fun refresh(ctx: Context) {
            val app = ctx.applicationContext
            val mgr = AppWidgetManager.getInstance(app)
            val ids = mgr.getAppWidgetIds(ComponentName(app, VpnWidgetSmall::class.java))
            if (ids.isEmpty()) return
            SettingsStore.init(app)
            for (id in ids) runCatching { mgr.updateAppWidget(id, build(app)) }
        }

        private fun build(base: Context): RemoteViews {
            val ctx = LocaleHelper.wrap(base.applicationContext)
            val s = SettingsStore.current
            val phase = Engine.status.value.phase
            val paused = Engine.paused.value && phase == Phase.CONNECTED
            val rv = RemoteViews(ctx.packageName, R.layout.widget_vpn_small)

            val status = when {
                paused -> R.string.vpn_paused
                phase == Phase.IDLE -> R.string.disconnected
                phase == Phase.CONNECTING -> R.string.connecting
                phase == Phase.RECONNECTING -> R.string.reconnecting
                phase == Phase.STOPPING -> R.string.stopping
                else -> R.string.connected
            }
            rv.setTextViewText(R.id.w_status, ctx.getString(status))

            val email = Engine.fxAccount.value
            val left = Engine.fxLeft.value
            val fx = if (email != null && left != null) FxSummary(email, left) else FxUsage.summary(ctx)
            val lantern = if (s.route == Route.LANTERN) lanternWidgetLine(ctx, phase == Phase.CONNECTED) else null
            val detail = if (lantern != null) {
                lantern
            } else if (s.route.usesFirefox && fx != null) {
                FxUsage.shortName(fx.email) + " \u00b7 " + ctx.getString(R.string.fx_data_left, fx.leftText)
            } else {
                s.activeLabel()
            }
            rv.setTextViewText(R.id.w_detail, detail)

            val on = phase == Phase.IDLE || phase == Phase.STOPPING || paused
            rv.setTextViewText(
                R.id.w_toggle,
                ctx.getString(if (paused) R.string.action_resume else if (on) R.string.action_connect else R.string.disconnect)
            )
            rv.setInt(R.id.w_toggle, "setBackgroundResource", if (on) R.drawable.widget_btn_on else R.drawable.widget_btn_off)
            rv.setTextColor(R.id.w_toggle, ctx.getColor(if (on) R.color.widget_btn_on_text else R.color.widget_btn_off_text))

            val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            rv.setOnClickPendingIntent(
                R.id.w_toggle,
                PendingIntent.getActivity(ctx, 12, Intent(ctx, ToggleActivity::class.java).setAction(ToggleActivity.ACTION), flags)
            )
            rv.setOnClickPendingIntent(
                R.id.widget_root,
                PendingIntent.getActivity(ctx, 13, Intent(ctx, MainActivity::class.java), flags)
            )
            return rv
        }
    }
}
