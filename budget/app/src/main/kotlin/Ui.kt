@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
package com.budgethq.app

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.budgethq.core.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

val LocalHide = compositionLocalOf { false }

/** Tabular figures so columns of money line up. */
@Composable fun Amount(v: Long, modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.bodyLarge, color: Color = Color.Unspecified, prefix: String = "", weight: FontWeight = FontWeight.SemiBold) {
    val hide = LocalHide.current
    Text(if (hide) "••••" else prefix + v.money, modifier.semantics { if (hide) contentDescription = "Amount hidden" }, style = style.copy(fontFeatureSettings = "tnum"), color = color, fontWeight = weight, maxLines = 1)
}

@Composable fun Page(title: String, back: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}, bottom: @Composable () -> Unit = {}, content: LazyListScope.() -> Unit) {
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val extra = LocalExtra.current
        TopAppBar(title = { Text(title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() }) }, actions = { actions(); extra(title) },
            navigationIcon = { if (back != null) IconButton(back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } }, colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background))
        // Comfortable reading width on tablets and foldables.
        Box(Modifier.weight(1f).fillMaxWidth(), Alignment.TopCenter) { LazyColumn(Modifier.widthIn(max = 720.dp).fillMaxHeight(), contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content) }
        bottom()
    }
}

/** A form page: fields scroll, the save button stays visible above the keyboard. */
@Composable fun FormPage(title: String, back: () -> Unit, save: String, enabled: Boolean, onSave: () -> Unit, actions: @Composable RowScope.() -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    Page(title, back, actions, bottom = { Surface(color = MaterialTheme.colorScheme.surfaceContainer) { Box(Modifier.fillMaxWidth().padding(16.dp, 10.dp), Alignment.Center) { Button(onSave, Modifier.widthIn(max = 688.dp).fillMaxWidth().height(50.dp), enabled) { Text(save) } } } }) {
        item { Column(verticalArrangement = Arrangement.spacedBy(14.dp), content = content) }
    }
}

@Composable fun Panel(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, color: Color = MaterialTheme.colorScheme.surfaceContainer, content: @Composable ColumnScope.() -> Unit) {
    val s = RoundedCornerShape(16.dp); val inner: @Composable () -> Unit = { Column(Modifier.padding(16.dp), content = content) }
    if (onClick != null) Surface(onClick, modifier.fillMaxWidth(), shape = s, color = color) { inner() } else Surface(modifier.fillMaxWidth(), shape = s, color = color) { inner() }
}

@Composable fun Section(title: String, action: String? = null, onAction: () -> Unit = {}) = Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    if (action != null) TextButton(onAction) { Text(action) }
}

@Composable fun Line(title: String, sub: String? = null, icon: ImageVector? = null, onClick: (() -> Unit)? = null, trailing: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().let { if (onClick != null) it.clickable(onClick = onClick) else it }.heightIn(min = 52.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (icon != null) Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f)) { Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis); if (!sub.isNullOrBlank()) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        trailing()
    }
}

@Composable fun Fact(label: String, value: String, strong: Boolean = false) = Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = if (strong) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = if (strong) FontWeight.SemiBold else null)
    Text(if (LocalHide.current && '$' in value) "••••" else value, style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"), fontWeight = if (strong) FontWeight.Bold else FontWeight.Medium, textAlign = TextAlign.End)
}
@Composable fun Fact(label: String, v: Long, strong: Boolean = false) = Fact(label, v.money, strong)

@Composable fun Hint(text: String, modifier: Modifier = Modifier) = Text(text, modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable fun Empty(title: String, text: String, action: String? = null, onAction: () -> Unit = {}) = Panel {
    Text(title, style = MaterialTheme.typography.titleMedium); Spacer(Modifier.height(4.dp)); Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (action != null) { Spacer(Modifier.height(12.dp)); FilledTonalButton(onAction) { Text(action) } }
}

@Composable fun Notice(text: String, icon: ImageVector = Icons.Default.Info, onClick: (() -> Unit)? = null, action: String? = null) = Panel(onClick = onClick, color = MaterialTheme.colorScheme.secondaryContainer) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSecondaryContainer); Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
        if (action != null) Text(action, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    }
}

// --- inputs

@Composable fun TextInput(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, support: String? = null, single: Boolean = true, keyboard: KeyboardType = KeyboardType.Text) =
    OutlinedTextField(value, onChange, modifier.fillMaxWidth(), label = { Text(label) }, singleLine = single, supportingText = support?.let { { Text(it) } }, keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, keyboardType = keyboard), shape = RoundedCornerShape(12.dp))

@Composable fun MoneyInput(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, support: String? = null, allowNegative: Boolean = false) {
    val v = Money.parse(value); val bad = value.isNotBlank() && (v == null || (!allowNegative && v < 0))
    OutlinedTextField(value, { onChange(it.take(18)) }, modifier.fillMaxWidth(), label = { Text(label) }, prefix = { Text("$") }, singleLine = true, isError = bad, supportingText = if (bad) ({ Text("Enter an amount like 42.50") }) else support?.let { { Text(it) } },
        keyboardOptions = KeyboardOptions(keyboardType = if (allowNegative) KeyboardType.Text else KeyboardType.Decimal), shape = RoundedCornerShape(12.dp))
}

@Composable fun DateInput(label: String, value: LocalDate, onChange: (LocalDate) -> Unit, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedTextField(value.nice, {}, Modifier.fillMaxWidth(), readOnly = true, singleLine = true, label = { Text(label) }, trailingIcon = { Icon(Icons.Default.CalendarMonth, null) }, shape = RoundedCornerShape(12.dp))
        Box(Modifier.matchParentSize().clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = "Change", role = Role.Button) { open = true }.semantics { contentDescription = "$label, ${value.nice}" })
    }
    if (open) { val s = rememberDatePickerState(value.toEpochDay() * 86_400_000L)
        DatePickerDialog({ open = false }, { TextButton({ s.selectedDateMillis?.let { onChange(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }; open = false }) { Text("OK") } }, dismissButton = { TextButton({ open = false }) { Text("Cancel") } }) { DatePicker(s) } }
}

@Composable fun <T> Pick(label: String, options: List<T>, selected: T, name: (T) -> String, onPick: (T) -> Unit, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(open, { open = it }, modifier) {
        OutlinedTextField(name(selected), {}, Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryNotEditable), readOnly = true, singleLine = true, label = { Text(label) }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) }, shape = RoundedCornerShape(12.dp))
        ExposedDropdownMenu(open, { open = false }) { options.forEach { o -> DropdownMenuItem({ Text(name(o)) }, { onPick(o); open = false }) } }
    }
}

@Composable fun <T> Chips(options: List<T>, selected: T, name: (T) -> String, onPick: (T) -> Unit) = FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { options.forEach { FilterChip(it == selected, { onPick(it) }, { Text(name(it)) }) } }

@Composable fun Toggle(title: String, sub: String? = null, on: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth().toggleableRow(on, enabled, onChange).heightIn(min = 52.dp).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) { Text(title); if (sub != null) Hint(sub) }; Switch(on, null, enabled = enabled) }
private fun Modifier.toggleableRow(on: Boolean, enabled: Boolean, f: (Boolean) -> Unit) = this.then(Modifier.selectableToggle(on, enabled, f))
private fun Modifier.selectableToggle(on: Boolean, enabled: Boolean, f: (Boolean) -> Unit) = clickable(enabled, role = Role.Switch) { f(!on) }.semantics { toggleableState = androidx.compose.ui.state.ToggleableState(on) }

@Composable fun Confirm(title: String, text: String, yes: String, onYes: () -> Unit, onNo: () -> Unit) = AlertDialog(onNo, { TextButton({ onYes(); onNo() }) { Text(yes, color = MaterialTheme.colorScheme.error) } }, dismissButton = { TextButton(onNo) { Text("Cancel") } }, title = { Text(title) }, text = { Text(text) })

@Composable fun rememberText(v: String = "") = rememberSaveable { mutableStateOf(v) }
@Composable fun rememberDate(v: LocalDate) = rememberSaveable { mutableStateOf(v) }

// --- charts, drawn with Compose

@Composable fun Progress(fraction: Float, over: Boolean = false) = LinearProgressIndicator({ fraction.coerceIn(0f, 1f) }, Modifier.fillMaxWidth().height(8.dp), color = if (over) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary, trackColor = MaterialTheme.colorScheme.surfaceVariant, drawStopIndicator = {}, gapSize = 0.dp)

/** Step line: a balance holds steady until the next event. */
@Composable fun BalanceChart(points: List<DayPoint>, buffer: Long, height: Dp = 150.dp, low: Boolean = true) {
    if (points.size < 2) return
    val lo = minOf(0L, points.minOf { it.balance }); val hi = maxOf(points.maxOf { it.balance }, lo + 1); val line = MaterialTheme.colorScheme.primary; val zero = MaterialTheme.colorScheme.outline; val warn = MaterialTheme.colorScheme.error
    val lowest = points.minBy { it.balance }; val hide = LocalHide.current
    Column(Modifier.clearAndSetSemantics { contentDescription = if (hide) "Projected balance chart, amounts hidden" else "Projected balance from ${points.first().balance.money} to ${points.last().balance.money}. Lowest ${lowest.balance.money} on ${lowest.date.nice}" }) {
        Row(Modifier.fillMaxWidth()) { Hint(if (hide) "" else hi.money, Modifier.weight(1f)); if (low) Hint("Low point: ${if (hide) "••••" else lowest.balance.money}, ${lowest.date.nice}") }
        Canvas(Modifier.fillMaxWidth().height(height).padding(vertical = 6.dp)) {
            fun y(v: Long) = size.height * (1f - (v - lo).toFloat() / (hi - lo))
            fun x(i: Int) = size.width * i / (points.size - 1)
            val p = Path().apply { moveTo(0f, y(points[0].balance)); for (i in 1 until points.size) { lineTo(x(i), y(points[i - 1].balance)); lineTo(x(i), y(points[i].balance)) } }
            val area = Path().apply { addPath(p); lineTo(size.width, y(lo)); lineTo(0f, y(lo)); close() }
            drawPath(area, line.copy(alpha = .13f)); drawLine(zero, Offset(0f, y(0)), Offset(size.width, y(0)), 1.dp.toPx())
            if (buffer in (lo + 1) until hi) drawLine(warn.copy(alpha = .7f), Offset(0f, y(buffer)), Offset(size.width, y(buffer)), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))
            drawPath(p, line, style = Stroke(2.dp.toPx(), join = StrokeJoin.Round)); if (low) drawCircle(if (lowest.balance < 0) warn else line, 4.dp.toPx(), Offset(x(points.indexOf(lowest)), y(lowest.balance)))
        }
        Row(Modifier.fillMaxWidth()) { Hint(points.first().date.nice, Modifier.weight(1f)); Hint(points.last().date.nice) }
        if (buffer in (lo + 1) until hi) Hint("Dashed line: your safety buffer")
    }
}

/** Past bills solid; the estimate is outlined, so it reads differently without relying on colour. */
@Composable fun BillChart(bills: List<Bill>, next: Prediction?) {
    val shown = bills.takeLast(if (next != null) 11 else 12); val max = maxOf(shown.maxOfOrNull { it.amountMinor } ?: 0, next?.amount ?: 0).coerceAtLeast(1); val c = MaterialTheme.colorScheme.primary; val hide = LocalHide.current
    val all = shown.map { Triple(it.billDate, it.amountMinor, false) } + listOfNotNull(next?.let { Triple(it.date, it.amount, true) })
    Row(Modifier.fillMaxWidth().height(150.dp).clearAndSetSemantics { contentDescription = if (hide) "Bill history chart, amounts hidden" else all.joinToString { "${it.first.nice} ${it.second.money}${if (it.third) " estimated" else ""}" } }, horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.Bottom) {
        all.forEach { (d, v, est) -> Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            if (!hide) Text("${v / 100}", fontSize = 10.sp, maxLines = 1, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Canvas(Modifier.fillMaxWidth().height(104.dp)) { val h = size.height * v / max; val r = androidx.compose.ui.geometry.CornerRadius(4.dp.toPx())
                if (est) drawRoundRect(c, Offset(1.dp.toPx(), size.height - h), Size(size.width - 2.dp.toPx(), h), r, Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)))) else drawRoundRect(c, Offset(0f, size.height - h), Size(size.width, h), r) }
            Text(d.month.name.take(3).lowercase().replaceFirstChar { it.uppercase() }, fontSize = 10.sp, maxLines = 1, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
    }
}

/** Something EverKit adds at the end of every title bar. It is given the page's title. */
val LocalExtra = androidx.compose.runtime.staticCompositionLocalOf<@Composable (String) -> Unit> { {} }
