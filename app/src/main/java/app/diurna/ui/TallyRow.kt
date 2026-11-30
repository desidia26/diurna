package app.diurna.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.diurna.R
import app.diurna.domain.DailyMetrics
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/** What a typed amount means: a clean add, or null (blank, 0, negative, not a number) and nothing is written. */
private fun parseAmount(s: String): Double? = s.trim().replace(',', '.').toDoubleOrNull()?.let(DailyMetrics::cleanAmount)

/**
 * A tally metric: two lines (the day's total, then how many adds and the latest), one-tap quick add
 * and "+" for any amount. Tapping the lines opens the day's adds, each editable in place.
 */
@Composable
internal fun TallyMetricRow(
    m: DailyMetrics.Def, entries: List<DailyMetrics.TallyEntry>, today: Boolean, open: Boolean,
    onToggle: () -> Unit, onAdd: (Double) -> Unit,
    onSetAmount: (Long, Double) -> Unit, onSetTime: (Long, String) -> Unit, onDelete: (Long) -> Unit,
) {
    val c = MaterialTheme.colorScheme
    var drafting by remember(m.id) { mutableStateOf(false) }
    // Folding drops an unsaved amount.
    LaunchedEffect(open) { if (!open) drafting = false }
    val total = DailyMetrics.total(entries)
    val goal = m.goal
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(bottom = if (goal != null) 3.dp else 0.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    Modifier.weight(1f).clickable(onClickLabel = if (open) "Hide adds" else "Show adds", onClick = onToggle)
                        .padding(vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            m.name, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant,
                        )
                        Text(
                            buildAnnotatedString {
                                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(DailyMetrics.number(total)) }
                                val rest = listOfNotNull(goal?.let { "/ " + DailyMetrics.number(it) }, m.unit?.ifBlank { null }).joinToString(" ")
                                if (rest.isNotEmpty()) withStyle(SpanStyle(color = c.onSurfaceVariant)) { append(" $rest") }
                            },
                            maxLines = 1, style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                        )
                    }
                    Text(DailyMetrics.tallyLine(entries, today), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                }
                val quick = DailyMetrics.quickAmount(m)
                Button(onClick = { onAdd(quick) }, Modifier.height(44.dp), contentPadding = PaddingValues(horizontal = 16.dp)) {
                    Text("+" + DailyMetrics.number(quick))
                }
                FilledTonalIconButton(onClick = { drafting = true; if (!open) onToggle() }, Modifier.size(44.dp)) {
                    Icon(painterResource(R.drawable.ic_add), contentDescription = "Add another amount", Modifier.size(20.dp))
                }
            }
            if (goal != null) {
                Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(c.outline)) {
                    Box(Modifier.fillMaxWidth((total / goal).toFloat().coerceIn(0f, 1f)).fillMaxHeight().background(c.primary))
                }
            }
        }
        if (open && (entries.isNotEmpty() || drafting)) {
            Surface(shape = RoundedCornerShape(10.dp), color = c.surfaceContainerHigh, border = BorderStroke(1.dp, c.outline)) {
                Column {
                    entries.forEachIndexed { i, e ->
                        if (i > 0) HorizontalDivider(color = c.outline)
                        TallyEntryLine(m, e, onSetAmount, onSetTime, onDelete)
                    }
                    if (drafting) {
                        if (entries.isNotEmpty()) HorizontalDivider(color = c.outline)
                        DraftLine(m, onAdd = { onAdd(it); drafting = false }, onCancel = { drafting = false })
                    }
                }
            }
        }
    }
}

@Composable
private fun TallyEntryLine(
    m: DailyMetrics.Def, e: DailyMetrics.TallyEntry,
    onSetAmount: (Long, Double) -> Unit, onSetTime: (Long, String) -> Unit, onDelete: (Long) -> Unit,
) {
    var picking by remember { mutableStateOf(false) }
    if (picking) TimePickerDialog(e.time, onDismiss = { picking = false }) { onSetTime(e.id, it); picking = false }
    // Keyed by the add only: the saved amount echoes back on each keystroke and mustn't fight typing.
    var text by remember(e.id) { mutableStateOf(DailyMetrics.number(e.amount)) }
    Row(
        Modifier.fillMaxWidth().padding(start = 8.dp, top = 4.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedButton(onClick = { picking = true }, Modifier.height(44.dp), contentPadding = PaddingValues(horizontal = 10.dp)) {
            Text(e.time, style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"))
        }
        OutlinedTextField(
            text, { text = it; parseAmount(it)?.let { a -> onSetAmount(e.id, a) } },
            // Leaving it blank or at 0 keeps the saved amount: removing is the bin's job.
            Modifier.weight(1f).onFocusChanged { if (!it.isFocused) text = DailyMetrics.number(e.amount) }
                .semantics { contentDescription = "Amount at ${e.time}" },
            singleLine = true, suffix = m.unit?.ifBlank { null }?.let { u -> { Text(u) } },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        )
        IconButton(onClick = { onDelete(e.id) }) {
            Icon(painterResource(R.drawable.ic_delete), contentDescription = "Remove the ${e.time} add", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** A new add of any amount, at the current minute; Done saves it, a blank or 0 saves nothing. */
@Composable
private fun DraftLine(m: DailyMetrics.Def, onAdd: (Double) -> Unit, onCancel: () -> Unit) {
    val focus = remember { FocusRequester() }
    var text by remember { mutableStateOf("") }
    val now = remember { LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")) }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Row(
        Modifier.fillMaxWidth().padding(start = 18.dp, top = 4.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(now, color = MaterialTheme.colorScheme.onSurfaceVariant, style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"))
        OutlinedTextField(
            text, { text = it },
            Modifier.weight(1f).focusRequester(focus).semantics { contentDescription = "New amount" },
            singleLine = true, placeholder = { Text("amount") }, suffix = m.unit?.ifBlank { null }?.let { u -> { Text(u) } },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { parseAmount(text)?.let(onAdd) ?: onCancel() }),
        )
        IconButton(onClick = onCancel) {
            Icon(painterResource(R.drawable.ic_close), contentDescription = "Cancel the new amount", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
