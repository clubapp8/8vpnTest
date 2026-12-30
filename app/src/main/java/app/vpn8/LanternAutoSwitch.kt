package app.vpn8

import android.content.Context
import java.time.OffsetDateTime
import java.util.concurrent.TimeUnit
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource

/** "Switch by itself" when the data of Lantern is used up: off by default, with the order of the other routes. */
object LanternAutoSwitch {
    private val DEFAULT = listOf(Route.OPENRUNG, Route.WARP, Route.PSIPHON_ONLY)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("lantern", Context.MODE_PRIVATE)

    fun enabled(ctx: Context): Boolean = prefs(ctx).getBoolean("auto_switch", false)

    fun setEnabled(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean("auto_switch", on).apply()
    }

    /** All routes in the chosen order, also the ones that are unchecked or cannot be used now. */
    fun order(ctx: Context): List<Route> {
        val saved = prefs(ctx).getString("auto_switch_order", "").orEmpty().split(",")
            .mapNotNull { name -> DEFAULT.firstOrNull { it.name == name } }
        return (saved + DEFAULT).distinct()
    }

    fun setOrder(ctx: Context, order: List<Route>) {
        prefs(ctx).edit().putString("auto_switch_order", order.joinToString(",") { it.name }).apply()
    }

    fun skipped(ctx: Context): Set<Route> {
        val names = prefs(ctx).getString("auto_switch_skip", "").orEmpty().split(",")
        return DEFAULT.filter { it.name in names }.toSet()
    }

    fun setSkipped(ctx: Context, routes: Set<Route>) {
        prefs(ctx).edit().putString("auto_switch_skip", routes.joinToString(",") { it.name }).apply()
    }

    /** The routes to try now, first one first; empty when the switch is off. */
    fun targets(ctx: Context): List<Route> {
        if (!enabled(ctx)) return emptyList()
        val usable = LanternQuotaAlert.otherRoutes(ctx).map { it.first }
        val skip = skipped(ctx)
        return order(ctx).filter { it in usable && it !in skip }
    }

    // ------------------------------------------------------------ back to Lantern

    fun returnEnabled(ctx: Context): Boolean = prefs(ctx).getBoolean("auto_return", false)

    fun setReturnEnabled(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean("auto_return", on).apply()
    }

    /**
     * Remembers that the app (not the person) left Lantern for [route]. The time to go back is kept while
     * it is still ahead, so moving on to the next route does not push it further.
     */
    fun markSwitched(ctx: Context, route: Route) {
        val now = System.currentTimeMillis()
        val kept = prefs(ctx).getLong("return_at", 0L).takeIf { it > now }
        val reset = LanternCore.allowance.value?.resetAt
            ?.let { runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() }
            ?.takeIf { it > now }
        // A little after the reset, so that the new data is really there. Without a reset time: a day.
        val at = kept ?: ((reset ?: (now + TimeUnit.DAYS.toMillis(1))) + TimeUnit.MINUTES.toMillis(2))
        prefs(ctx).edit().putString("return_from", route.name).putLong("return_at", at).apply()
    }

    fun forgetReturn(ctx: Context) {
        prefs(ctx).edit().remove("return_from").remove("return_at").apply()
    }

    /**
     * True, once, when it is time to go back to Lantern from [current]. A route that is not the one the
     * app chose means the person chose since then: the return is forgotten.
     */
    fun takeDue(ctx: Context, current: Route): Boolean {
        val from = prefs(ctx).getString("return_from", null) ?: return false
        if (from != current.name || !LanternCore(ctx).available) {
            forgetReturn(ctx)
            return false
        }
        if (!enabled(ctx) || !returnEnabled(ctx) || System.currentTimeMillis() < prefs(ctx).getLong("return_at", 0L)) return false
        forgetReturn(ctx)
        return true
    }

    fun reset(ctx: Context) {
        forgetReturn(ctx)
        prefs(ctx).edit().remove("auto_return").apply()
        prefs(ctx).edit().remove("auto_switch").remove("auto_switch_order").remove("auto_switch_skip").apply()
    }
}

/** The switch and the order, inside the Lantern section of Settings. Nothing here restarts the core. */
@Composable
fun LanternAutoSwitchRows() {
    val ctx = LocalContext.current
    var on by remember { mutableStateOf(LanternAutoSwitch.enabled(ctx)) }
    var order by remember { mutableStateOf(LanternAutoSwitch.order(ctx)) }
    var skip by remember { mutableStateOf(LanternAutoSwitch.skipped(ctx)) }
    var back by remember { mutableStateOf(LanternAutoSwitch.returnEnabled(ctx)) }

    SwitchRow(stringResource(R.string.lantern_auto_switch), on) {
        on = it
        LanternAutoSwitch.setEnabled(ctx, it)
    }
    Hint(stringResource(R.string.lantern_auto_switch_hint))
    if (!on) return

    val labels = LanternQuotaAlert.otherRoutes(ctx).toMap()
    val shown = order.filter { it in labels }
    // Swaps two visible rows; a hidden route keeps its place.
    fun swap(a: Route, b: Route) {
        order = order.map { if (it == a) b else if (it == b) a else it }
        LanternAutoSwitch.setOrder(ctx, order)
    }
    shown.forEachIndexed { i, route ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = route !in skip, onCheckedChange = { checked ->
                skip = if (checked) skip - route else skip + route
                LanternAutoSwitch.setSkipped(ctx, skip)
            })
            Text("${i + 1}. ${labels[route]}", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            TextButton(enabled = i > 0, onClick = { swap(route, shown[i - 1]) }) { Text("↑") }
            TextButton(enabled = i < shown.lastIndex, onClick = { swap(route, shown[i + 1]) }) { Text("↓") }
        }
    }
    if (shown.all { it in skip }) Hint(stringResource(R.string.lantern_auto_switch_none), error = true)

    SwitchRow(stringResource(R.string.lantern_auto_return), back) {
        back = it
        LanternAutoSwitch.setReturnEnabled(ctx, it)
    }
    Hint(stringResource(R.string.lantern_auto_return_hint))
}
