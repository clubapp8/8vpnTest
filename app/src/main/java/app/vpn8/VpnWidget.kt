package app.vpn8

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.widget.RemoteViews

/**
 * Home-screen widget: state, connect / disconnect button, data left on the Firefox account and, when it
 * is tall enough, a 7-day bar chart. Plain RemoteViews and one small bitmap: no extra library.
 * It is redrawn only when something changes (the service calls [refresh]), never on a timer.
 */
class VpnWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        SettingsStore.init(context)
        for (id in ids) manager.updateAppWidget(id, build(context, manager.getAppWidgetOptions(id)))
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, newOptions: Bundle) {
        SettingsStore.init(context)
        manager.updateAppWidget(id, build(context, newOptions))
    }

    companion object {
        /** Redraws every placed widget (nothing happens when there is none). */
        fun refresh(ctx: Context) {
            VpnWidgetSmall.refresh(ctx)
            VpnWidgetMini.refresh(ctx)
            val app = ctx.applicationContext
            val mgr = AppWidgetManager.getInstance(app)
            val ids = mgr.getAppWidgetIds(ComponentName(app, VpnWidget::class.java))
            if (ids.isEmpty()) return
            SettingsStore.init(app)
            for (id in ids) runCatching { mgr.updateAppWidget(id, build(app, mgr.getAppWidgetOptions(id))) }
        }

        private fun build(base: Context, options: Bundle?): RemoteViews {
            val ctx = LocaleHelper.wrap(base.applicationContext)
            val s = SettingsStore.current
            val phase = Engine.status.value.phase
            val paused = Engine.paused.value && phase == Phase.CONNECTED
            val rv = RemoteViews(ctx.packageName, R.layout.widget_vpn)

            val status = when {
                paused -> R.string.vpn_paused
                phase == Phase.IDLE -> R.string.disconnected
                phase == Phase.CONNECTING -> R.string.connecting
                phase == Phase.RECONNECTING -> R.string.reconnecting
                phase == Phase.STOPPING -> R.string.stopping
                else -> R.string.connected
            }
            rv.setTextViewText(R.id.w_status, ctx.getString(status))

            // Second line: the data left for Firefox VPN or Lantern, else the route (or a hint).
            val email = Engine.fxAccount.value
            val left = Engine.fxLeft.value
            val fx = if (email != null && left != null) FxSummary(email, left) else FxUsage.summary(ctx)
            val lantern = if (s.route == Route.LANTERN) lanternWidgetLine(ctx, phase == Phase.CONNECTED) else null
            val detail = when {
                lantern != null -> lantern
                s.route.usesFirefox && fx != null ->
                    FxUsage.shortName(fx.email) + " · " + ctx.getString(R.string.fx_data_left, fx.leftText)
                phase == Phase.CONNECTED -> s.activeLabel()
                phase == Phase.IDLE -> ctx.getString(R.string.tap_to_connect)
                else -> s.activeLabel()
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
                PendingIntent.getActivity(ctx, 10, Intent(ctx, ToggleActivity::class.java).setAction(ToggleActivity.ACTION), flags)
            )
            rv.setOnClickPendingIntent(
                R.id.widget_root,
                PendingIntent.getActivity(ctx, 11, Intent(ctx, MainActivity::class.java), flags)
            )

            // The chart only when the widget is tall enough for it.
            val heightDp = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 110) ?: 110
            val showChart = heightDp >= 100 && FxUsage.hasData(ctx)
            if (showChart) {
                val days = FxUsage.daily(ctx, null, 7)
                rv.setImageViewBitmap(R.id.w_chart, chart(ctx, days))
                rv.setTextViewText(R.id.w_chart_label, ctx.getString(R.string.widget_week, FxUsage.size(days.sumOf { it.bytes })))
            }
            val vis = if (showChart) android.view.View.VISIBLE else android.view.View.GONE
            rv.setViewVisibility(R.id.w_chart, vis)
            rv.setViewVisibility(R.id.w_chart_label, vis)
            return rv
        }

        /** Seven rounded bars on a transparent background; today's bar in the accent color. */
        private fun chart(ctx: Context, days: List<DayUsage>): Bitmap {
            val w = 560
            val h = 120
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            val max = (days.maxOfOrNull { it.bytes } ?: 0L).coerceAtLeast(1L)
            val gap = 18f
            val barW = (w - gap * (days.size - 1)) / days.size
            days.forEachIndexed { i, d ->
                val x = i * (barW + gap)
                val bh = if (d.bytes <= 0) 6f else (d.bytes.toFloat() / max * (h - 6f)).coerceAtLeast(10f) + 6f
                paint.color = when {
                    d.bytes <= 0 -> ctx.getColor(R.color.widget_bar_empty)
                    i == days.lastIndex -> ctx.getColor(R.color.widget_bar_today)
                    else -> ctx.getColor(R.color.widget_bar)
                }
                c.drawRoundRect(RectF(x, h - bh, x + barW, h.toFloat()), 8f, 8f, paint)
            }
            return bmp
        }
    }
}
