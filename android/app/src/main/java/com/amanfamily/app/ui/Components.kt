package com.amanfamily.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.amanfamily.app.R
import androidx.compose.ui.unit.sp
import com.amanfamily.app.data.ApiException

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AmanScaffold(
    title: String,
    onBack: (() -> Unit)? = null,
    snackbar: SnackbarHostState? = null,
    actions: @Composable RowScope.() -> Unit = {},
    floating: @Composable () -> Unit = {},
    content: @Composable (Modifier) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    if (onBack != null) IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                    }
                },
                actions = actions,
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        snackbarHost = { snackbar?.let { SnackbarHost(it) } },
        floatingActionButton = floating,
        containerColor = MaterialTheme.colorScheme.background,
    ) { pad -> content(Modifier.padding(pad)) }
}

@Composable
fun SectionCard(
    modifier: Modifier = Modifier,
    title: String? = null,
    container: Color = MaterialTheme.colorScheme.surface,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = container),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (title != null) Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            content()
        }
    }
}

@Composable
fun Loading(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}

@Composable
fun ErrorState(message: String, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center) {
        Icon(Icons.Default.ErrorOutline, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.error)
        Spacer(Modifier.height(12.dp))
        Text(message, textAlign = TextAlign.Center)
        Spacer(Modifier.height(16.dp))
        Button(onClick = onRetry) { Text(stringResource(R.string.retry)) }
    }
}

@Composable
fun EmptyState(icon: ImageVector, text: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(vertical = 40.dp, horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.outline)
        Spacer(Modifier.height(12.dp))
        Text(text, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** User-facing text for an error thrown by the API layer. */
@Composable
fun errorText(e: Throwable): String {
    val code = (e as? ApiException)?.code ?: "unknown"
    val id = when (code) {
        "network" -> R.string.err_network
        "invalid_credentials" -> R.string.err_credentials
        "email_taken" -> R.string.err_email_taken
        "invalid_code" -> R.string.err_invalid_code
        "rate_limited" -> R.string.err_rate_limited
        "invalid_input" -> R.string.err_invalid_input
        "too_many_pending" -> R.string.err_too_many_pending
        "family_not_empty" -> R.string.err_family_not_empty
        "forbidden" -> R.string.err_forbidden
        "not_enough_points" -> R.string.err_not_enough_points
        "redeem_limit" -> R.string.err_redeem_limit
        "unauthorized", "device_unlinked" -> R.string.err_session
        else -> R.string.err_unknown
    }
    return stringResource(id)
}

/** Ring showing used vs allowed minutes. */
@Composable
fun UsageRing(used: Int, limit: Int?, size: Dp = 120.dp, stroke: Dp = 12.dp, label: @Composable () -> Unit) {
    val fraction = if (limit == null || limit == 0) 0f else (used.toFloat() / limit).coerceIn(0f, 1f)
    val anim by animateFloatAsState(fraction, label = "ring")
    val track = MaterialTheme.colorScheme.surfaceVariant
    val color = when {
        limit == null -> MaterialTheme.colorScheme.primary
        fraction >= 1f -> MaterialTheme.colorScheme.error
        fraction >= 0.8f -> Amber
        else -> MaterialTheme.colorScheme.primary
    }
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val s = stroke.toPx()
            val d = this.size.minDimension - s
            val tl = Offset(s / 2, s / 2)
            drawArc(track, 0f, 360f, false, tl, Size(d, d), style = Stroke(s, cap = StrokeCap.Round))
            if (limit != null) drawArc(color, -90f, 360f * anim, false, tl, Size(d, d), style = Stroke(s, cap = StrokeCap.Round))
        }
        label()
    }
}

/**
 * Minutes inside a small ring, always fitting: the number on top ("45", or "2:05" past an hour) and a short
 * unit under it, instead of a long phrase that spilled out of the circle.
 */
@Composable
fun RingMinutes(minutes: Int) {
    val h = minutes / 60
    val big = if (h == 0) "$minutes" else "%d:%02d".format(java.util.Locale.ROOT, h, minutes % 60)
    val unit = stringResource(if (h == 0) R.string.unit_min_short else R.string.unit_hour_short)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(big, style = MaterialTheme.typography.labelLarge.copy(
            fontSize = if (big.length > 4) 11.sp else 14.sp, lineHeight = 14.sp,
            textDirection = androidx.compose.ui.text.style.TextDirection.Ltr),
            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, maxLines = 1, softWrap = false)
        Text(unit, style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, lineHeight = 10.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false)
    }
}

/** Simple bar chart for daily minutes. */
@Composable
fun BarChart(values: List<Int>, labels: List<String>, limit: Int?, modifier: Modifier = Modifier) {
    val max = (values + listOfNotNull(limit) + 1).max().toFloat()
    val bar = MaterialTheme.colorScheme.primary
    val over = MaterialTheme.colorScheme.error
    val line = MaterialTheme.colorScheme.tertiary
    Column(modifier) {
        Canvas(Modifier.fillMaxWidth().height(140.dp)) {
            val n = values.size.coerceAtLeast(1)
            val slot = size.width / n
            val w = slot * 0.56f
            values.forEachIndexed { i, v ->
                val h = size.height * (v / max)
                drawRoundRect(if (limit != null && v > limit) over else bar,
                    Offset(i * slot + (slot - w) / 2, size.height - h), Size(w, h), CornerRadius(8f, 8f))
            }
            if (limit != null) {
                val y = size.height * (1 - limit / max)
                drawLine(line, Offset(0f, y), Offset(size.width, y), strokeWidth = 3f)
            }
        }
        Row(Modifier.fillMaxWidth()) {
            // A long chart (a month) gets one label for every five bars so the numbers stay readable.
            if (labels.size > 12) labels.chunked(5).forEach { group ->
                Text(group.first(), Modifier.weight(group.size.toFloat()), maxLines = 1, style = MaterialTheme.typography.labelSmall)
            }
            else labels.forEach { Text(it, Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall) }
        }
    }
}

@Composable
fun Avatar(name: String, avatar: String, size: Dp = 48.dp) {
    val colors = listOf(Indigo, Violet, Amber, Sky, Coral, Grass, Teal)
    val color = colors[(avatar.hashCode() and 0x7fffffff) % colors.size]
    Box(Modifier.size(size).clip(CircleShape).background(color.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
        Text(AVATARS[avatar] ?: name.take(1).uppercase(), style = MaterialTheme.typography.titleLarge,
            color = color, fontWeight = FontWeight.Bold)
    }
}

val AVATARS = linkedMapOf("star" to "⭐", "rocket" to "🚀", "cat" to "🐱", "lion" to "🦁", "flower" to "🌸",
    "ball" to "⚽", "book" to "📘", "rainbow" to "🌈", "panda" to "🐼", "car" to "🚗")

@Composable
fun minutesText(m: Int): String {
    val h = m / 60
    val r = m % 60
    return when {
        h == 0 -> stringResource(R.string.fmt_minutes, r)
        r == 0 -> stringResource(R.string.fmt_hours, h)
        else -> stringResource(R.string.fmt_hours_minutes, h, r)
    }
}

/** ISO weekday chips, starting the week on Saturday for Arabic, Monday otherwise. */
@Composable
fun DaysSelector(selected: List<Int>, onChange: (List<Int>) -> Unit) {
    val names = androidx.compose.ui.res.stringArrayResource(R.array.weekday_short) // index 0 = Monday
    val order = if (androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language == "ar") listOf(6, 7, 1, 2, 3, 4, 5)
    else listOf(1, 2, 3, 4, 5, 6, 7)
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        order.forEach { d ->
            FilterChip(selected = d in selected, onClick = {
                onChange(if (d in selected) selected - d else (selected + d).sorted())
            }, label = { Text(names[d - 1]) })
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeField(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { open = true }, modifier = modifier) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, style = MaterialTheme.typography.labelSmall)
            Text(value, style = MaterialTheme.typography.titleMedium)
        }
    }
    if (open) {
        val parts = value.split(":")
        val state = rememberTimePickerState(parts[0].toIntOrNull() ?: 0, parts.getOrNull(1)?.toIntOrNull() ?: 0, is24Hour = true)
        AlertDialog(
            onDismissRequest = { open = false },
            confirmButton = { TextButton(onClick = { onChange("%02d:%02d".format(state.hour, state.minute)); open = false }) { Text(stringResource(R.string.ok)) } },
            dismissButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.cancel)) } },
            text = { TimePicker(state) },
        )
    }
}

@Composable
fun Stepper(value: Int, onChange: (Int) -> Unit, step: Int = 15, min: Int = 0, max: Int = 1440, format: @Composable (Int) -> String = { minutesText(it) }) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(onClick = { onChange((value - step).coerceAtLeast(min)) }, enabled = value > min) { Text("−") }
        Text(format(value), Modifier.width(120.dp), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
        OutlinedButton(onClick = { onChange((value + step).coerceAtMost(max)) }, enabled = value < max) { Text("+") }
    }
}

@Composable
fun ConfirmDialog(title: String, text: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit, danger: Boolean = false) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = { onConfirm(); onDismiss() }) {
                Text(confirm, color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
fun TextInputDialog(
    title: String, label: String, initial: String = "", confirm: String, numeric: Boolean = false,
    onConfirm: (String) -> Unit, onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(text, { text = it }, label = { Text(label) }, singleLine = true,
                keyboardOptions = if (numeric) androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number)
                else androidx.compose.foundation.text.KeyboardOptions.Default)
        },
        confirmButton = { TextButton(onClick = { onConfirm(text.trim()) }, enabled = text.isNotBlank()) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
fun Pill(text: String, color: Color) {
    Box(Modifier.clip(CircleShape).background(color.copy(alpha = 0.15f)).padding(horizontal = 10.dp, vertical = 4.dp)) {
        Text(text, color = color, style = MaterialTheme.typography.labelMedium)
    }
}


/** A big rounded card painted with the brand gradient; content is white. */
@Composable
fun HeroCard(modifier: Modifier = Modifier, brush: androidx.compose.ui.graphics.Brush = BrandGradient,
             content: @Composable ColumnScope.() -> Unit) {
    Box(modifier.fillMaxWidth().clip(MaterialTheme.shapes.extraLarge).background(brush)) {
        // soft light circles give the gradient some depth
        Canvas(Modifier.matchParentSize()) {
            drawCircle(Color.White.copy(alpha = 0.10f), radius = size.height * 0.9f, center = Offset(size.width * 1.05f, -size.height * 0.15f))
            drawCircle(Color.White.copy(alpha = 0.07f), radius = size.height * 0.55f, center = Offset(-size.width * 0.05f, size.height * 1.1f))
        }
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides Color.White) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
        }
    }
}

/** A round, colourful action button with its label underneath (messages, call, video, location). */
@Composable
fun QuickAction(icon: ImageVector, label: String, brush: androidx.compose.ui.graphics.Brush, modifier: Modifier = Modifier,
                badge: Int = 0, size: Dp = 58.dp, tag: String? = null, onClick: () -> Unit) {
    Column(modifier.clip(MaterialTheme.shapes.medium).clickable(onClick = onClick).padding(vertical = 6.dp, horizontal = 4.dp)
        .let { m -> if (tag != null) m.semantics { contentDescription = tag } else m },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box {
            Box(Modifier.size(size).clip(CircleShape).background(brush), contentAlignment = Alignment.Center) {
                Icon(icon, null, Modifier.size(size * 0.45f), tint = Color.White)
            }
            if (badge > 0) Box(Modifier.align(Alignment.TopEnd).size(22.dp).clip(CircleShape).background(Rose),
                contentAlignment = Alignment.Center) {
                Text(if (badge > 9) "9+" else "$badge", color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
            }
        }
        Text(label, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center, maxLines = 1,
            color = MaterialTheme.colorScheme.onSurface)
    }
}
