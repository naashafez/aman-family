package com.amanfamily.app.ui.parent

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.testTag
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.amanfamily.app.AmanApp
import com.amanfamily.app.R
import com.amanfamily.app.data.ChildReport
import com.amanfamily.app.ui.AmanScaffold
import com.amanfamily.app.ui.BarChart
import com.amanfamily.app.ui.ChildPhoto
import com.amanfamily.app.ui.EmptyState
import com.amanfamily.app.ui.ErrorState
import com.amanfamily.app.ui.Loading
import com.amanfamily.app.ui.Pill
import com.amanfamily.app.ui.SectionCard
import com.amanfamily.app.ui.errorText
import com.amanfamily.app.ui.minutesText
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/** The last 7 days for every child, compared with the week before. */
@Composable
fun ReportScreen(nav: NavHostController) {
    val app = AmanApp.get(LocalContext.current)
    var monthly by rememberSaveable { mutableStateOf(false) }
    val report = com.amanfamily.app.ui.rememberRemote(monthly) {
        if (monthly) app.parentApi.monthlyReport() else app.parentApi.weeklyReport()
    }
    AmanScaffold(title = stringResource(if (monthly) R.string.monthly_report else R.string.weekly_report), onBack = { nav.popBackStack() }) { mod ->
        Column(mod) {
            Row(Modifier.fillMaxWidth().padding(16.dp, 8.dp, 16.dp, 0.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(!monthly, { monthly = false }, label = { Text(stringResource(R.string.report_week)) },
                    modifier = Modifier.testTag("report-week"))
                FilterChip(monthly, { monthly = true }, label = { Text(stringResource(R.string.report_month)) },
                    modifier = Modifier.testTag("report-month"))
            }
            val data = report.data
            val inner = Modifier.weight(1f)
            when {
                data == null && report.loading -> Loading(inner)
                data == null -> ErrorState(errorText(report.error!!), report::reload, inner)
                data.children.isEmpty() -> EmptyState(Icons.Default.Insights, stringResource(R.string.no_children_short), inner)
                else -> LazyColumn(inner.fillMaxSize(), contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 32.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(data.children, key = { it.id }) { ChildReportCard(it, monthly) }
                }
            }
        }
    }
}

@Composable
private fun ChildReportCard(c: ChildReport, monthly: Boolean) {
    SectionCard(modifier = Modifier.semantics { contentDescription = "report-${c.name}" }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ChildPhoto(c.id, c.photo, c.name, c.avatar, 44.dp)
            Spacer(Modifier.width(10.dp))
            Text(c.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            c.changePercent?.let { ch ->
                val up = ch > 0
                Pill((if (up) "▲ " else if (ch < 0) "▼ " else "") + "${kotlin.math.abs(ch)}%",
                    if (ch > 10) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Stat(minutesText(c.totalMinutes), stringResource(R.string.report_total), Modifier.weight(1f))
            Stat(minutesText(c.averageMinutes), stringResource(R.string.report_daily_avg), Modifier.weight(1f))
            Stat("${c.tasksDone}", stringResource(R.string.report_tasks), Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Stat("★ ${c.pointsEarned}", stringResource(R.string.report_points), Modifier.weight(1f))
            Stat("${c.blockedAttempts}", stringResource(R.string.report_blocked), Modifier.weight(1f))
            Stat(minutesText(c.extraMinutes), stringResource(R.string.report_extra), Modifier.weight(1f))
        }
        BarChart(c.days.map { it.totalMinutes }, c.days.map {
            val d = LocalDate.parse(it.day)
            if (monthly) "${d.dayOfMonth}/${d.monthValue}" else d.dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.getDefault())
        }, null, Modifier.fillMaxWidth().height(160.dp))
        if (c.previousTotalMinutes > 0 || c.totalMinutes > 0)
            Text(stringResource(if (monthly) R.string.report_prev_month else R.string.report_prev_week, minutesText(c.previousTotalMinutes)),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (c.topApps.isNotEmpty()) {
            Text(stringResource(R.string.top_apps), style = MaterialTheme.typography.titleSmall)
            c.topApps.forEach { a ->
                Row { Text(a.label.ifBlank { a.`package` }, Modifier.weight(1f), maxLines = 1); Text(minutesText(a.minutes)) }
            }
        }
        val icons = mapOf("sos" to "🆘", "tamper_attempt" to "⚠️", "protection_off" to "⚠️", "device_offline" to "📵",
            "battery_low" to "🔋", "power_off" to "📴")
        if (c.alerts.isEmpty()) Text("✓ " + stringResource(R.string.report_no_alerts), color = MaterialTheme.colorScheme.tertiary)
        else Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.alerts_word) + ":", fontWeight = FontWeight.Bold)
            c.alerts.forEach { (k, n) -> Pill("${icons[k] ?: "🔔"} $n", MaterialTheme.colorScheme.error) }
        }
    }
}

@Composable
private fun Stat(value: String, label: String, modifier: Modifier) {
    Column(modifier.clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.background).padding(10.dp)) {
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
    }
}
