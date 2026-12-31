@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package app.vpn8

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// ───────────────────────── Icons (drawn, no extra dependency) ─────────────────────────

enum class Ico {
    BACK, SETTINGS, LOGS, POWER, CHECK, CHEVRON, LOCK, DOWN, UP, BOLT, GLOBE, REFRESH,
    COPY, SHARE, TRASH, INFO, CODE, SEND, PAUSE, PLAY, PASTE, BROADCAST, MORE, QR, PLUS, EDIT
}

@Composable
fun Icon8(ico: Ico, tint: Color, sz: Dp = 22.dp, modifier: Modifier = Modifier, strokeW: Float = 2f) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Canvas(modifier.size(sz)) {
        val u = this.size.width / 24f
        val flip = rtl && (ico == Ico.BACK)
        fun p(x: Float, y: Float) = Offset((if (flip) 24f - x else x) * u, y * u)
        val st = Stroke(width = strokeW * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
            drawLine(tint, p(x1, y1), p(x2, y2), strokeWidth = strokeW * u, cap = StrokeCap.Round)
        fun poly(close: Boolean, vararg pts: Float) {
            val path = Path()
            path.moveTo(p(pts[0], pts[1]).x, p(pts[0], pts[1]).y)
            var i = 2
            while (i < pts.size) {
                path.lineTo(p(pts[i], pts[i + 1]).x, p(pts[i], pts[i + 1]).y)
                i += 2
            }
            if (close) path.close()
            drawPath(path, tint, style = st)
        }
        when (ico) {
            Ico.BACK -> { line(20f, 12f, 5f, 12f); poly(false, 11f, 6f, 5f, 12f, 11f, 18f) }
            Ico.SETTINGS -> {
                line(4f, 7f, 20f, 7f); line(4f, 12f, 20f, 12f); line(4f, 17f, 20f, 17f)
                drawCircle(tint, radius = 2.6f * u, center = p(9f, 7f))
                drawCircle(tint, radius = 2.6f * u, center = p(15f, 12f))
                drawCircle(tint, radius = 2.6f * u, center = p(8f, 17f))
            }
            Ico.LOGS -> {
                drawRoundRect(tint, topLeft = p(5f, 3.5f), size = Size(14f * u, 17f * u), cornerRadius = CornerRadius(3.5f * u), style = st)
                line(8.5f, 9f, 15.5f, 9f); line(8.5f, 13f, 15.5f, 13f); line(8.5f, 17f, 12.5f, 17f)
            }
            Ico.POWER -> {
                drawArc(tint, startAngle = -55f, sweepAngle = 290f, useCenter = false, topLeft = p(4.5f, 5.5f), size = Size(15f * u, 15f * u), style = st)
                line(12f, 3f, 12f, 12f)
            }
            Ico.CHECK -> poly(false, 5f, 12.5f, 10f, 17f, 19f, 7f)
            Ico.CHEVRON -> poly(false, 6f, 9f, 12f, 15f, 18f, 9f)
            Ico.LOCK -> {
                drawRoundRect(tint, topLeft = p(5.5f, 11f), size = Size(13f * u, 9.5f * u), cornerRadius = CornerRadius(3f * u), style = st)
                drawArc(tint, startAngle = 180f, sweepAngle = 180f, useCenter = false, topLeft = p(8.5f, 4.5f), size = Size(7f * u, 7f * u), style = st)
                line(8.5f, 8f, 8.5f, 11f); line(15.5f, 8f, 15.5f, 11f)
            }
            Ico.DOWN -> { line(12f, 4f, 12f, 16f); poly(false, 6f, 11f, 12f, 17f, 18f, 11f); line(5f, 21f, 19f, 21f) }
            Ico.UP -> { line(12f, 20f, 12f, 8f); poly(false, 6f, 13f, 12f, 7f, 18f, 13f); line(5f, 3f, 19f, 3f) }
            Ico.BOLT -> poly(true, 13f, 3f, 5f, 13.5f, 11f, 13.5f, 10f, 21f, 19f, 10f, 13f, 10f)
            Ico.GLOBE -> {
                drawCircle(tint, radius = 9f * u, center = p(12f, 12f), style = st)
                drawOval(tint, topLeft = p(8f, 3f), size = Size(8f * u, 18f * u), style = st)
                line(3f, 12f, 21f, 12f)
            }
            Ico.REFRESH -> {
                drawArc(tint, startAngle = 0f, sweepAngle = 270f, useCenter = false, topLeft = p(4.5f, 5.5f), size = Size(15f * u, 15f * u), style = st)
                poly(false, 8.5f, 2.5f, 12f, 5.5f, 8.5f, 8.5f)
            }
            Ico.COPY -> {
                drawRoundRect(tint, topLeft = p(8.5f, 8.5f), size = Size(11f * u, 11f * u), cornerRadius = CornerRadius(2.5f * u), style = st)
                poly(false, 15f, 5f, 5f, 5f, 5f, 15f, 8f, 15f)
            }
            Ico.SHARE -> {
                drawCircle(tint, radius = 2.6f * u, center = p(6f, 12f), style = st)
                drawCircle(tint, radius = 2.6f * u, center = p(18f, 6f), style = st)
                drawCircle(tint, radius = 2.6f * u, center = p(18f, 18f), style = st)
                line(8.2f, 10.8f, 15.8f, 7.2f); line(8.2f, 13.2f, 15.8f, 16.8f)
            }
            // A transmitting dot: two signal waves on each side.
            Ico.BROADCAST -> {
                drawCircle(tint, radius = 2f * u, center = p(12f, 12f))
                for (r in floatArrayOf(5.5f, 9.5f)) for (start in floatArrayOf(-45f, 135f)) {
                    drawArc(tint, startAngle = start, sweepAngle = 90f, useCenter = false, topLeft = p(12f - r, 12f - r), size = Size(2f * r * u, 2f * r * u), style = st)
                }
            }
            Ico.QR -> {
                for ((x, y) in listOf(3.5f to 3.5f, 14f to 3.5f, 3.5f to 14f))
                    drawRoundRect(tint, topLeft = p(x, y), size = Size(6.5f * u, 6.5f * u), cornerRadius = CornerRadius(1.5f * u), style = st)
                for ((x, y) in listOf(15f to 15f, 19f to 15f, 17f to 17.5f, 15f to 20f, 19f to 20f)) drawCircle(tint, radius = 1.2f * u, center = p(x, y))
            }
            Ico.PLUS -> { line(12f, 5f, 12f, 19f); line(5f, 12f, 19f, 12f) }
            Ico.EDIT -> { poly(true, 4f, 20f, 5f, 15.5f, 16f, 4.5f, 19.5f, 8f, 8.5f, 19f); line(13.5f, 7f, 17f, 10.5f) }
            Ico.MORE -> for (y in floatArrayOf(5.5f, 12f, 18.5f)) drawCircle(tint, radius = 1.8f * u, center = p(12f, y))
            Ico.TRASH -> {
                line(4f, 7f, 20f, 7f)
                poly(false, 6f, 7f, 7f, 20f, 17f, 20f, 18f, 7f)
                poly(false, 9f, 7f, 9f, 4f, 15f, 4f, 15f, 7f)
                line(10f, 11f, 10f, 16f); line(14f, 11f, 14f, 16f)
            }
            Ico.INFO -> {
                drawCircle(tint, radius = 9f * u, center = p(12f, 12f), style = st)
                drawCircle(tint, radius = 1.2f * u, center = p(12f, 7.8f))
                line(12f, 11.5f, 12f, 16.5f)
            }
            Ico.CODE -> { poly(false, 8f, 7f, 3f, 12f, 8f, 17f); poly(false, 16f, 7f, 21f, 12f, 16f, 17f); line(13.5f, 5f, 10.5f, 19f) }
            Ico.PAUSE -> { line(9f, 5f, 9f, 19f); line(15f, 5f, 15f, 19f) }
            Ico.PLAY -> poly(true, 8f, 5f, 19f, 12f, 8f, 19f)
            Ico.SEND -> { poly(true, 21f, 3f, 3f, 10.5f, 10f, 13f, 13f, 20f); line(10f, 13f, 21f, 3f) }
            Ico.PASTE -> {
                drawRoundRect(tint, topLeft = p(5f, 5f), size = Size(14f * u, 16f * u), cornerRadius = CornerRadius(2.5f * u), style = st)
                drawRoundRect(tint, topLeft = p(9f, 2.5f), size = Size(6f * u, 4.5f * u), cornerRadius = CornerRadius(1.5f * u), style = st)
                line(8.5f, 12f, 15.5f, 12f); line(8.5f, 16f, 13.5f, 16f)
            }
        }
    }
}

@Composable
fun LogoMark(sz: Dp) {
    Box(
        Modifier.size(sz).clip(RoundedCornerShape(sz * 0.3f)).background(LocalExtra.current.gradient),
        contentAlignment = Alignment.Center
    ) { Text("8", fontSize = (sz.value * 0.56f).sp, fontWeight = FontWeight.ExtraBold, color = Color.White) }
}

@Composable
fun IconBtn(ico: Ico, onClick: () -> Unit, enabled: Boolean = true, tint: Color = MaterialTheme.colorScheme.onSurface, active: Boolean = false) {
    val c = MaterialTheme.colorScheme
    // An active toggle is filled blue in every theme, dynamic colors included.
    val blue = Color(0xFF2F7BF6)
    Box(
        Modifier.size(42.dp).clip(CircleShape).background(if (active) blue else c.surfaceContainer)
            .border(1.dp, if (active) blue else c.outlineVariant, CircleShape).clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) { Icon8(ico, if (active) Color.White else tint, 20.dp) }
}

// ───────────────────────── Containers ─────────────────────────

@Composable
fun AppCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val c = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier.fillMaxWidth().clip(shape).background(c.surfaceContainer).border(1.dp, c.outlineVariant, shape),
        content = content
    )
}

/** A titled settings group: small heading + one card holding the rows. */
@Composable
fun Group(title: String, content: @Composable ColumnScope.() -> Unit) {
    SectionTitle(title)
    AppCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp), content = content)
    }
}

/**
 * A settings section shown as a button: tap the header to open or close the rows.
 * [subtitle] is a short one-line summary shown under the title while the section is closed.
 */
@Composable
fun CollapsibleGroup(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    subtitle: String? = null,
    danger: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(22.dp)
    val chevron by animateFloatAsState(if (expanded) 180f else 0f, label = "sectionChevron")
    val titleColor = if (danger) c.error else c.onSurface
    Column(
        Modifier.padding(top = 10.dp).fillMaxWidth().clip(shape).background(c.surfaceContainer)
            .border(1.dp, if (expanded) c.primary.copy(alpha = 0.45f) else c.outlineVariant, shape)
            .animateContentSize()
    ) {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(horizontal = 16.dp, vertical = 15.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.width(4.dp).height(16.dp).clip(RoundedCornerShape(2.dp)).background(LocalExtra.current.gradient))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = titleColor)
                if (!expanded && subtitle != null) {
                    Text(
                        subtitle, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Icon8(Ico.CHEVRON, c.onSurfaceVariant, 20.dp, Modifier.rotate(chevron))
        }
        if (expanded) {
            Column(
                Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                content = content
            )
        }
    }
}

@Composable
fun Field(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Label(title)
        content()
    }
}

/** Page frame: safe-area padding, round back button, title and optional actions. */
@Composable
fun Page(title: String, onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBtn(Ico.BACK, onBack)
            Spacer(Modifier.width(12.dp))
            Text(
                title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { actions() }
        }
        content()
    }
}

// ───────────────────────── Text ─────────────────────────

@Composable
fun Label(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
fun SectionTitle(text: String) {
    Row(Modifier.padding(start = 4.dp, top = 22.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(4.dp).height(14.dp).clip(RoundedCornerShape(2.dp)).background(LocalExtra.current.gradient))
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
fun Hint(text: String, error: Boolean = false) {
    Text(
        text, style = MaterialTheme.typography.bodySmall,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    )
}

/** Soft tinted note with an info icon. */
@Composable
fun Banner(text: String) {
    val c = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.primary.copy(alpha = 0.10f)).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon8(Ico.INFO, c.primary, 20.dp)
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = c.onSurface)
    }
}

// ───────────────────────── Selection ─────────────────────────

@Composable
fun Pill(text: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(14.dp)
    val bg by animateColorAsState(if (selected) c.primary.copy(alpha = 0.16f) else c.surfaceContainerHigh, label = "pillBg")
    val fg = if (selected) c.primary else c.onSurfaceVariant
    Row(
        Modifier.alpha(if (enabled) 1f else 0.5f).clip(shape).background(bg)
            .border(1.dp, if (selected) c.primary.copy(alpha = 0.55f) else Color.Transparent, shape)
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (selected) {
            Icon8(Ico.CHECK, fg, 14.dp, strokeW = 2.6f)
            Spacer(Modifier.width(6.dp))
        }
        Text(text, color = fg, fontSize = 13.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
    }
}

@Composable
fun <T> Chips(options: List<Pair<T, String>>, selected: T, enabled: Boolean = true, onSelect: (T) -> Unit) {
    // Wraps onto the next line instead of running off the screen.
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        options.forEach { (v, label) -> Pill(label, v == selected, enabled) { onSelect(v) } }
    }
}

/** Full-width segmented switch (2–3 options) used on the home screen. */
@Composable
fun <T> Segmented(options: List<Pair<T, String>>, selected: T, enabled: Boolean = true, alwaysEnabled: Set<T> = emptySet(), subLabels: Map<T, String> = emptyMap(), onSelect: (T) -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.6f).clip(RoundedCornerShape(16.dp))
            .background(c.surfaceContainerHigh).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        options.forEach { (v, label) ->
            val sel = v == selected
            val bg by animateColorAsState(if (sel) c.primary else Color.Transparent, label = "segBg")
            Box(
                Modifier.weight(1f).height(40.dp).clip(RoundedCornerShape(12.dp)).background(bg)
                    .clickable(enabled = enabled || v in alwaysEnabled) { onSelect(v) },
                contentAlignment = Alignment.Center
            ) {
                // A very small second line inside the same 40 dp, so the button keeps its size.
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        label, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, fontSize = 13.sp,
                        lineHeight = 15.sp,
                        fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (sel) c.onPrimary else c.onSurfaceVariant
                    )
                    subLabels[v]?.let {
                        Text(
                            it, maxLines = 1, softWrap = false, fontSize = 8.sp, lineHeight = 9.sp,
                            color = (if (sel) c.onPrimary else c.onSurfaceVariant).copy(alpha = 0.75f)
                        )
                    }
                }
            }
        }
    }
}

// ───────────────────────── Buttons ─────────────────────────

@Composable
fun TonalPill(ico: Ico, text: String, enabled: Boolean = true, danger: Boolean = false, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val tone = if (danger) c.error else c.primary
    Row(
        Modifier.alpha(if (enabled) 1f else 0.5f).clip(RoundedCornerShape(14.dp)).background(tone.copy(alpha = 0.13f))
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon8(ico, tone, 18.dp)
        if (text.isNotEmpty()) {
            Spacer(Modifier.width(8.dp))
            Text(text, color = tone, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

/** Full-width action row used in settings (battery, logs, clear cache…). */
@Composable
fun ActionRow(ico: Ico, text: String, enabled: Boolean = true, danger: Boolean = false, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val tone = if (danger) c.error else c.onSurface
    Row(
        Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.5f).clip(RoundedCornerShape(16.dp))
            .background(c.surfaceContainerHigh).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon8(ico, if (danger) c.error else c.primary, 20.dp)
        Spacer(Modifier.width(12.dp))
        Text(text, Modifier.weight(1f), color = tone, style = MaterialTheme.typography.bodyMedium)
    }
}

// ───────────────────────── Inputs ─────────────────────────

@Composable
private fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    focusedBorderColor = MaterialTheme.colorScheme.primary,
    unfocusedBorderColor = MaterialTheme.colorScheme.outline,
    errorContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
)

@Composable
fun SearchField(value: String, onChange: (String) -> Unit, hint: String) {
    OutlinedTextField(
        value = value, onValueChange = onChange, singleLine = true, shape = RoundedCornerShape(16.dp),
        placeholder = { Text(hint) }, colors = fieldColors(), modifier = Modifier.fillMaxWidth()
    )
}

@Composable
fun SwitchRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onChange(!checked) },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, Modifier.weight(1f).padding(end = 12.dp), style = MaterialTheme.typography.bodyMedium)
        Switch(
            checked = checked, onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedTrackColor = MaterialTheme.colorScheme.primary,
                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
            )
        )
    }
}

@Composable
fun TextRow(
    title: String, value: String, hint: String = "", singleLine: Boolean = true, isError: Boolean = false,
    minHeight: androidx.compose.ui.unit.Dp = androidx.compose.ui.unit.Dp.Unspecified,
    maxHeight: androidx.compose.ui.unit.Dp = androidx.compose.ui.unit.Dp.Unspecified,
    password: Boolean = false,
    keyboard: androidx.compose.ui.text.input.KeyboardType = androidx.compose.ui.text.input.KeyboardType.Text,
    onChange: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Label(title)
        // With a max height the box stops growing and scrolls inside itself, so a long list never pushes the rest of the page away.
        val size = if (maxHeight != androidx.compose.ui.unit.Dp.Unspecified)
            Modifier.heightIn(min = if (minHeight != androidx.compose.ui.unit.Dp.Unspecified) minHeight else 0.dp, max = maxHeight)
        else Modifier
        OutlinedTextField(
            value = value, onValueChange = onChange, singleLine = singleLine, isError = isError,
            shape = RoundedCornerShape(14.dp), colors = fieldColors(),
            visualTransformation = if (password) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                keyboardType = if (password) androidx.compose.ui.text.input.KeyboardType.Password else keyboard
            ),
            placeholder = { if (hint.isNotEmpty()) Text(hint) }, modifier = Modifier.fillMaxWidth().then(size)
        )
    }
}

@Composable
fun NumberRow(title: String, value: Int, onChange: (Int) -> Unit) {
    var t by remember(value) { mutableStateOf(value.toString()) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Label(title)
        OutlinedTextField(
            value = t,
            onValueChange = { v ->
                t = v.filter { it.isDigit() }.take(5)
                t.toIntOrNull()?.let(onChange)
            },
            singleLine = true, shape = RoundedCornerShape(14.dp), colors = fieldColors(),
            modifier = Modifier.fillMaxWidth()
        )
    }
}

/**
 * Port field. The text is kept exactly as typed and a value is saved only once it is a valid, free
 * port, so a half-typed number never gets rewritten under the user's fingers.
 */
@Composable
fun PortRow(title: String, value: Int, otherPort: Int, errorText: String, otherPort2: Int = -1, onValid: (Int) -> Unit) {
    var t by remember { mutableStateOf(value.toString()) }
    val n = t.toIntOrNull()
    val bad = n == null || n !in 1024..65535 || n == TOR_PORT || n == PSIPHON_PORT || n == otherPort || n == otherPort2
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Label(title)
        OutlinedTextField(
            value = t,
            onValueChange = { v ->
                t = v.filter { it.isDigit() }.take(5)
                val x = t.toIntOrNull()
                if (x != null && x in 1024..65535 && x != TOR_PORT && x != PSIPHON_PORT && x != otherPort && x != otherPort2) onValid(x)
            },
            isError = bad,
            supportingText = if (bad) ({ Text(errorText) }) else null,
            singleLine = true, shape = RoundedCornerShape(14.dp), colors = fieldColors(),
            modifier = Modifier.fillMaxWidth()
        )
    }
}
