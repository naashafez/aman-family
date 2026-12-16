package com.amanfamily.app.ui.parent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.amanfamily.app.R
import com.amanfamily.app.data.AppRule
import com.amanfamily.app.data.InstalledApp
import com.amanfamily.app.data.Policy
import com.amanfamily.app.data.Schedule
import com.amanfamily.app.ui.DaysSelector
import com.amanfamily.app.ui.EmptyState
import com.amanfamily.app.ui.SectionCard
import com.amanfamily.app.ui.Stepper
import com.amanfamily.app.ui.minutesText
import com.amanfamily.app.engine.PolicyEngine
import androidx.compose.ui.platform.testTag
import com.amanfamily.app.ui.TimeField
import java.util.UUID

val APP_CATEGORIES = listOf("game" to R.string.cat_game, "social" to R.string.cat_social, "video" to R.string.cat_video,
    "audio" to R.string.cat_audio, "image" to R.string.cat_image, "news" to R.string.cat_news)
val WEB_CATEGORIES = listOf("adult" to R.string.web_adult, "gambling" to R.string.web_gambling, "social" to R.string.cat_social,
    "games" to R.string.cat_game, "video" to R.string.cat_video)

@Composable
private fun SwitchRow(title: String, subtitle: String? = null, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Switch(checked, onChange)
    }
}

// ------------------------------------------------------------------- rules --
private const val NO_LIMIT = 1455

fun LazyListScope.rulesTab(p: Policy, update: (Policy) -> Unit) {
    item {
        SectionCard(title = stringResource(R.string.daily_screen_time)) {
            val perDay = p.dayLimits?.takeIf { it.size == 7 }
            SwitchRow(stringResource(R.string.day_limits_title), stringResource(R.string.day_limits_desc), checked = perDay != null) { on ->
                update(p.copy(dayLimits = if (on) (1..7).map { PolicyEngine.baseLimit(p.copy(dayLimits = null), it) ?: 120 } else null))
            }
            if (perDay != null) {
                val names = androidx.compose.ui.res.stringArrayResource(R.array.weekday_short)
                val order = if (androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language == "ar") listOf(6, 7, 1, 2, 3, 4, 5)
                else listOf(1, 2, 3, 4, 5, 6, 7)
                val unlimited = stringResource(R.string.no_daily_limit)
                order.forEach { d ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag("day-limit-$d")) {
                        Text(names[d - 1], Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                        // One step above the longest day means "no limit" for that day.
                        Stepper(perDay[d - 1] ?: NO_LIMIT, { v ->
                            update(p.copy(dayLimits = perDay.toMutableList().also { it[d - 1] = if (v > 1440) null else v }))
                        }, max = NO_LIMIT, format = { if (it > 1440) unlimited else minutesText(it) })
                    }
                }
            } else {
                SwitchRow(stringResource(R.string.limit_daily), checked = p.dailyLimitMinutes != null) {
                    update(p.copy(dailyLimitMinutes = if (it) 120 else null))
                }
                p.dailyLimitMinutes?.let { v -> Stepper(v, { update(p.copy(dailyLimitMinutes = it)) }) }
                SwitchRow(stringResource(R.string.weekend_limit), stringResource(R.string.weekend_limit_desc),
                    checked = p.weekendLimitMinutes != null) { update(p.copy(weekendLimitMinutes = if (it) 240 else null)) }
                p.weekendLimitMinutes?.let { v ->
                    Stepper(v, { update(p.copy(weekendLimitMinutes = it)) })
                    Text(stringResource(R.string.weekend_days), style = MaterialTheme.typography.labelLarge)
                    DaysSelector(p.weekendDays) { update(p.copy(weekendDays = it)) }
                }
            }
            if (p.dailyLimitMinutes != null || p.weekendLimitMinutes != null || perDay != null)
                SwitchRow(stringResource(R.string.shared_limit_title), stringResource(R.string.shared_limit_desc),
                    checked = p.sharedLimit) { update(p.copy(sharedLimit = it)) }
        }
    }
    item {
        SectionCard(title = stringResource(R.string.blocked_categories)) {
            Text(stringResource(R.string.blocked_categories_desc), style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                APP_CATEGORIES.forEach { (key, label) ->
                    FilterChip(key in p.blockedCategories, {
                        update(p.copy(blockedCategories = if (key in p.blockedCategories) p.blockedCategories - key else p.blockedCategories + key))
                    }, label = { Text(stringResource(label)) })
                }
            }
        }
    }
    item { ContactsCard(p.contacts) { update(p.copy(contacts = it)) } }
    item {
        SectionCard(title = stringResource(R.string.risk_alerts)) {
            SwitchRow(stringResource(R.string.risk_alerts_switch), stringResource(R.string.risk_alerts_desc), p.riskAlerts) {
                update(p.copy(riskAlerts = it))
            }
        }
    }
    item {
        SectionCard(title = stringResource(R.string.protection)) {
            SwitchRow(stringResource(R.string.uninstall_protection), stringResource(R.string.uninstall_protection_desc),
                p.uninstallProtection) { update(p.copy(uninstallProtection = it)) }
            SwitchRow(stringResource(R.string.approve_new_apps), stringResource(R.string.approve_new_apps_desc),
                p.approveNewApps) { update(p.copy(approveNewApps = it)) }
            SwitchRow(stringResource(R.string.pause_all), stringResource(R.string.pause_all_desc), p.paused) {
                update(p.copy(paused = it))
            }
        }
    }
}

// -------------------------------------------------------------------- apps --
fun LazyListScope.appsTab(p: Policy, apps: List<InstalledApp>, update: (Policy) -> Unit) {
    if (apps.isEmpty()) {
        item { EmptyState(Icons.Default.Apps, stringResource0(R.string.no_apps_yet)) }
        return
    }
    item { Text(stringResource0(R.string.apps_desc), style = MaterialTheme.typography.bodyMedium) }
    items(apps, key = { it.`package` }) { a -> AppRow(a, p, update) }
}

@Composable
private fun stringResource0(id: Int) = stringResource(id)

@Composable
private fun AppRow(a: InstalledApp, p: Policy, update: (Policy) -> Unit) {
    val rule = p.appRules.firstOrNull { it.`package` == a.`package` }
    val always = a.`package` in p.alwaysAllowed
    val mode = when {
        always -> "always"
        rule != null -> rule.mode
        else -> "default"
    }
    fun set(newMode: String) {
        val rules = p.appRules.filterNot { it.`package` == a.`package` }
        val allowed = p.alwaysAllowed - a.`package`
        update(when (newMode) {
            "always" -> p.copy(appRules = rules, alwaysAllowed = allowed + a.`package`)
            "block" -> p.copy(appRules = rules + AppRule(a.`package`, "block"), alwaysAllowed = allowed)
            "limit" -> p.copy(appRules = rules + AppRule(a.`package`, "limit", rule?.limitMinutes ?: 30), alwaysAllowed = allowed)
            else -> p.copy(appRules = rules, alwaysAllowed = allowed)
        })
    }
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(a.label, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                val cat = APP_CATEGORIES.firstOrNull { it.first == a.category }?.second
                Text((cat?.let { stringResource(it) } ?: stringResource(R.string.cat_other)) +
                    if (a.category in p.blockedCategories && mode == "default") " · " + stringResource(R.string.blocked_by_category) else "",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val options = listOf("default" to R.string.mode_default, "limit" to R.string.mode_limit, "block" to R.string.mode_block,
            "always" to R.string.mode_always)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            options.forEachIndexed { i, (key, label) ->
                SegmentedButton(mode == key, { set(key) }, SegmentedButtonDefaults.itemShape(i, options.size)) {
                    Text(stringResource(label), style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
            }
        }
        if (mode == "limit" && rule?.limitMinutes != null) {
            Stepper(rule.limitMinutes, { v ->
                update(p.copy(appRules = p.appRules.map { if (it.`package` == a.`package`) it.copy(limitMinutes = v) else it }))
            }, step = 15, min = 15, max = 600)
        }
    }
}

// --------------------------------------------------------------- schedules --
fun LazyListScope.schedulesTab(p: Policy, apps: List<InstalledApp>, update: (Policy) -> Unit) {
    item { Text(stringResource0(R.string.schedules_desc), style = MaterialTheme.typography.bodyMedium) }
    items(p.schedules, key = { it.id }) { s ->
        ScheduleCard(s, apps,
            onChange = { n -> update(p.copy(schedules = p.schedules.map { if (it.id == s.id) n else it })) },
            onDelete = { update(p.copy(schedules = p.schedules.filterNot { it.id == s.id })) })
    }
    item {
        var adding by remember { mutableStateOf(false) }
        OutlinedButton(onClick = { adding = true }, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.add_schedule))
        }
        if (adding) AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text(stringResource(R.string.add_schedule)) },
            text = {
                Column {
                    listOf("study" to R.string.sched_study, "exam" to R.string.sched_exam, "bedtime" to R.string.sched_bedtime,
                        "custom" to R.string.sched_custom).forEach { (kind, label) ->
                        TextButton(onClick = {
                            adding = false
                            val (start, end) = when (kind) { "bedtime" -> "21:30" to "07:00"; "exam" -> "15:00" to "20:00"; else -> "16:00" to "18:00" }
                            update(p.copy(schedules = p.schedules + Schedule(UUID.randomUUID().toString().take(12), kind,
                                days = listOf(1, 2, 3, 4, 7), start = start, end = end)))
                        }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(label)) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { adding = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
fun scheduleTitle(s: Schedule): String = s.name.ifBlank {
    stringResource(when (s.kind) {
        "bedtime" -> R.string.sched_bedtime; "study" -> R.string.sched_study; "exam" -> R.string.sched_exam; else -> R.string.sched_custom
    })
}

@Composable
private fun ScheduleCard(s: Schedule, apps: List<InstalledApp>, onChange: (Schedule) -> Unit, onDelete: () -> Unit) {
    var pick by remember { mutableStateOf(false) }
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(scheduleTitle(s), style = MaterialTheme.typography.titleMedium)
                Text("${s.start} – ${s.end}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(s.enabled, { onChange(s.copy(enabled = it)) })
            IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, stringResource(R.string.delete)) }
        }
        if (s.enabled) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TimeField(stringResource(R.string.from), s.start, { if (it != s.end) onChange(s.copy(start = it)) }, Modifier.weight(1f))
                TimeField(stringResource(R.string.to), s.end, { if (it != s.start) onChange(s.copy(end = it)) }, Modifier.weight(1f))
            }
            DaysSelector(s.days) { if (it.isNotEmpty()) onChange(s.copy(days = it)) }
            TextButton(onClick = { pick = true }) {
                Text(stringResource(R.string.allowed_during, s.allowedPackages.size))
            }
        }
    }
    if (pick) AppPicker(apps, s.allowedPackages, { pick = false }) { onChange(s.copy(allowedPackages = it)); pick = false }
}

@Composable
private fun AppPicker(apps: List<InstalledApp>, selected: List<String>, onDismiss: () -> Unit, onSave: (List<String>) -> Unit) {
    var chosen by remember { mutableStateOf(selected.toSet()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.allowed_apps)) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                if (apps.isEmpty()) Text(stringResource(R.string.no_apps_yet))
                apps.forEach { a ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(a.`package` in chosen, { chosen = if (it) chosen + a.`package` else chosen - a.`package` })
                        Text(a.label)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(chosen.toList()) }) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

// --------------------------------------------------------------------- web --
private val DOMAIN = Regex("^([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}$")

fun normalizeDomain(input: String): String? {
    val d = input.trim().lowercase().removePrefix("http://").removePrefix("https://").substringBefore('/').removePrefix("www.")
    return d.takeIf { DOMAIN.matches(it) }
}

fun LazyListScope.webTab(p: Policy, update: (Policy) -> Unit) {
    val w = p.web
    item {
        SectionCard(title = stringResource0(R.string.web_filter)) {
            SwitchRow(stringResource(R.string.web_filter_on), stringResource(R.string.web_filter_desc), w.enabled) {
                update(p.copy(web = w.copy(enabled = it)))
            }
            if (w.enabled) SwitchRow(stringResource(R.string.safe_browsing), stringResource(R.string.safe_browsing_desc), w.safeDns) {
                update(p.copy(web = w.copy(safeDns = it)))
            }
        }
    }
    if (!w.enabled) return
    item {
        SectionCard(title = stringResource0(R.string.blocked_site_categories)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                WEB_CATEGORIES.forEach { (key, label) ->
                    FilterChip(key in w.blockedCategories, {
                        update(p.copy(web = w.copy(blockedCategories = if (key in w.blockedCategories) w.blockedCategories - key else w.blockedCategories + key)))
                    }, label = { Text(stringResource(label)) })
                }
            }
        }
    }
    item {
        DomainList(stringResource0(R.string.blocked_sites), w.blockedDomains) { update(p.copy(web = w.copy(blockedDomains = it))) }
    }
    item {
        DomainList(stringResource0(R.string.allowed_sites), w.allowedDomains) { update(p.copy(web = w.copy(allowedDomains = it))) }
    }
}

@Composable
private fun DomainList(title: String, domains: List<String>, onChange: (List<String>) -> Unit) {
    var text by remember { mutableStateOf("") }
    val parsed = normalizeDomain(text)
    SectionCard(title = title) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(text, { text = it }, Modifier.weight(1f), singleLine = true,
                placeholder = { Text("example.com") }, isError = text.isNotBlank() && parsed == null)
            IconButton(onClick = { parsed?.let { onChange((domains + it).distinct().sorted()); text = "" } }, enabled = parsed != null) {
                Icon(Icons.Default.Add, stringResource(R.string.add))
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            domains.forEach { d ->
                InputChip(selected = false, onClick = { onChange(domains - d) }, label = { Text(d) },
                    trailingIcon = { Icon(Icons.Default.Close, stringResource(R.string.remove)) })
            }
        }
    }
}

// --------------------------------------------------------- strangers & calls --
@Composable
private fun ContactsCard(c: com.amanfamily.app.data.ContactsPolicy, onChange: (com.amanfamily.app.data.ContactsPolicy) -> Unit) {
    var adding by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    SectionCard(title = stringResource(R.string.calls_strangers)) {
        Text(stringResource(R.string.calls_strangers_desc), style = MaterialTheme.typography.bodySmall)
        SwitchRow(stringResource(R.string.block_unknown_calls), stringResource(R.string.block_unknown_calls_desc), c.blockUnknownCalls) {
            onChange(c.copy(blockUnknownCalls = it))
        }
        SwitchRow(stringResource(R.string.alert_unknown_calls), null, c.alertUnknownCalls) { onChange(c.copy(alertUnknownCalls = it)) }
        Text(stringResource(R.string.trusted_contacts), style = MaterialTheme.typography.labelLarge)
        if (c.trusted.isEmpty()) Text(stringResource(R.string.trusted_none), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        c.trusted.forEach { t ->
            androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                    Text(t.name, style = MaterialTheme.typography.bodyLarge)
                    Text(t.number, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                androidx.compose.material3.IconButton(onClick = { onChange(c.copy(trusted = c.trusted - t)) }) {
                    androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Default.Delete, stringResource(R.string.delete))
                }
            }
        }
        if (c.trusted.size < 50) androidx.compose.material3.OutlinedButton(onClick = { adding = true }, modifier = Modifier.fillMaxWidth()) {
            Text("+ " + stringResource(R.string.add_trusted))
        }
    }
    if (adding) TrustedDialog({ adding = false }) { t -> adding = false; onChange(c.copy(trusted = c.trusted + t)) }
}

private val PHONE = Regex("^\\+?[0-9 ()-]{3,24}$")

@Composable
private fun TrustedDialog(onDismiss: () -> Unit, onSave: (com.amanfamily.app.data.TrustedContact) -> Unit) {
    var name by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf("") }
    var number by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf("") }
    val ok = name.isNotBlank() && PHONE.matches(number.trim())
    androidx.compose.material3.AlertDialog(onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.add_trusted)) },
        text = {
            androidx.compose.foundation.layout.Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.material3.OutlinedTextField(name, { name = it.take(60) }, label = { Text(stringResource(R.string.contact_name)) }, singleLine = true)
                androidx.compose.material3.OutlinedTextField(number, { number = it.take(24) }, label = { Text(stringResource(R.string.contact_number)) },
                    singleLine = true, keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Phone))
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = { onSave(com.amanfamily.app.data.TrustedContact(name.trim(), number.trim())) }, enabled = ok) { Text(stringResource(R.string.save)) } },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } })
}
