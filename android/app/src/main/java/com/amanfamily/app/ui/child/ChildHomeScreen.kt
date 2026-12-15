package com.amanfamily.app.ui.child

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MoreTime
import androidx.compose.material.icons.filled.SelfImprovement
import androidx.compose.material.icons.filled.Sos
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavHostController
import com.amanfamily.app.AmanApp
import com.amanfamily.app.R
import com.amanfamily.app.Routes
import com.amanfamily.app.data.TaskItem
import com.amanfamily.app.engine.PolicyEngine
import com.amanfamily.app.guard.DeviceSync
import com.amanfamily.app.guard.Guard
import com.amanfamily.app.guard.Protection
import com.amanfamily.app.resetTo
import com.amanfamily.app.ui.AmanScaffold
import com.amanfamily.app.ui.Avatar
import com.amanfamily.app.ui.Pill
import com.amanfamily.app.ui.SectionCard
import com.amanfamily.app.ui.UsageRing
import com.amanfamily.app.ui.minutesText
import com.amanfamily.app.ui.parent.scheduleTitle
import com.amanfamily.app.ui.rememberActions
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDateTime

@Composable
fun ChildHomeScreen(nav: NavHostController) {
    val ctx = LocalContext.current
    val app = AmanApp.get(ctx)
    val guard = Guard.get(ctx)
    val state by app.prefs.state.collectAsState()
    val focusUntil by app.prefs.focusUntil.collectAsState()
    val snack = remember { SnackbarHostState() }
    val act = rememberActions(snack)
    val scope = rememberCoroutineScope()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var refreshing by remember { mutableStateOf(false) }
    var askMore by remember { mutableStateOf(false) }
    var submit by remember { mutableStateOf<TaskItem?>(null) }
    var sos by remember { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    LaunchedEffect(Unit) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            launch { DeviceSync.get(app).sync() }
            while (true) { now = System.currentTimeMillis(); guard.usage.invalidate(); delay(1000) }
        }
    }
    val s = state
    if (s == null) {
        LaunchedEffect(Unit) { nav.resetTo(Routes.PAIR) }
        return
    }
    val usage = remember(now / 30_000) { guard.usage.today() }
    val remaining = remember(now / 30_000, s) { guard.remainingToday() }
    val nowLocal = LocalDateTime.now()
    val active = PolicyEngine.activeSchedule(s.policy.schedules, nowLocal)
    val locked = s.policy.lockUntil?.let { it * 1000 > now } == true
    val a11y = remember(now / 5_000) { Protection.accessibilityOn(ctx) && Protection.usageAccessOn(ctx) }

    AmanScaffold(
        title = stringResource(R.string.hello_name, s.child.name),
        snackbar = snack,
        actions = {
            IconButton(onClick = { nav.navigate(Routes.PARENT_ACCESS) }) {
                Icon(Icons.Default.AdminPanelSettings, stringResource(R.string.parent_access))
            }
        },
    ) { mod ->
        PullToRefreshBox(refreshing, onRefresh = {
            scope.launch { refreshing = true; DeviceSync.get(app).sync(force = true); refreshing = false }
        }, modifier = mod.fillMaxSize()) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!a11y) SectionCard(container = MaterialTheme.colorScheme.errorContainer) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Warning, null); Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.protection_incomplete), Modifier.weight(1f))
                    }
                    Button(onClick = { nav.navigate(Routes.PARENT_ACCESS) }) { Text(stringResource(R.string.ask_parent_fix)) }
                }

                SectionCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Avatar(s.child.name, s.child.avatar, 56.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.time_left_today), style = MaterialTheme.typography.titleMedium)
                            Text(remaining?.let { minutesText(it) } ?: stringResource(R.string.no_daily_limit),
                                style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
                            if (s.child.points > 0) Pill("★ ${s.child.points}", MaterialTheme.colorScheme.tertiary)
                        }
                        val limit = remaining?.let { it + usage.totalMinutes }
                        UsageRing(usage.totalMinutes, limit, 88.dp, 10.dp) {
                            Text(minutesText(usage.totalMinutes), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    when {
                        locked -> Pill("🔒 " + stringResource(R.string.status_locked), MaterialTheme.colorScheme.error)
                        active != null -> Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(if (active.kind == "bedtime") Icons.Default.Bedtime else Icons.Default.Lock, null, tint = MaterialTheme.colorScheme.secondary)
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.mode_active_until, scheduleTitle(active), active.end))
                        }
                    }
                    OutlinedButton(onClick = { askMore = true }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.MoreTime, null); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.ask_more_time))
                    }
                }

                // Location is never shared silently: the child sees it here.
                val sharing = remember(now / 5_000, s) { com.amanfamily.app.location.Locator.sharing(app) }
                if (s.policy.location.enabled) SectionCard {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics { contentDescription = "location-indicator" }) {
                        Icon(Icons.Default.LocationOn, null, tint = if (sharing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(if (sharing) R.string.loc_shared_with_parents else R.string.loc_permission_off),
                                style = MaterialTheme.typography.bodyMedium)
                            val last = com.amanfamily.app.location.Locator.lastSentAt(ctx)
                            if (sharing && last > 0) Text(stringResource(R.string.loc_last_sent,
                                android.text.format.DateUtils.getRelativeTimeSpanString(last, now, 60_000).toString()),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                        }
                    }
                }

                FocusCard(focusUntil, now) { minutes ->
                    app.prefs.setFocusUntil(if (minutes == 0) 0 else System.currentTimeMillis() + minutes * 60_000L)
                }

                if (s.tasks.isNotEmpty()) SectionCard(title = stringResource(R.string.my_tasks)) {
                    s.tasks.forEach { t ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(t.title, style = MaterialTheme.typography.titleMedium)
                                Text(listOfNotNull(t.rewardMinutes.takeIf { it > 0 }?.let { "+${minutesText(it)}" },
                                    t.rewardPoints.takeIf { it > 0 }?.let { "★ $it" }).joinToString(" · "),
                                    color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.bodySmall)
                            }
                            if (t.status == "open") FilledTonalButton(onClick = { submit = t }) { Text(stringResource(R.string.i_did_it)) }
                            else Pill(stringResource(R.string.task_waiting), MaterialTheme.colorScheme.outline)
                        }
                    }
                }

                val recent = s.requests.take(3)
                if (recent.isNotEmpty()) SectionCard(title = stringResource(R.string.my_requests)) {
                    recent.forEach { r ->
                        Row {
                            Text(stringResource(R.string.req_extra, minutesText(r.minutes)), Modifier.weight(1f))
                            val (label, color) = when (r.status) {
                                "approved" -> R.string.status_approved to MaterialTheme.colorScheme.primary
                                "denied" -> R.string.status_denied to MaterialTheme.colorScheme.error
                                "pending" -> R.string.status_pending to MaterialTheme.colorScheme.tertiary
                                else -> R.string.status_withdrawn to MaterialTheme.colorScheme.outline
                            }
                            Pill(stringResource(label), color)
                            if (r.status == "pending") TextButton(onClick = {
                                act.run(onSuccess = { scope.launch { DeviceSync.get(app).sync() } }) { app.deviceApi.withdrawRequest(r.id) }
                            }) { Text(stringResource(R.string.withdraw)) }
                        }
                    }
                }

                if (usage.perAppMinutes.isNotEmpty()) SectionCard(title = stringResource(R.string.my_apps_today)) {
                    usage.perAppMinutes.entries.sortedByDescending { it.value }.take(6).forEach { (pkg, m) ->
                        Row {
                            Text(guard.catalog.label(pkg), Modifier.weight(1f), maxLines = 1)
                            Text(minutesText(m), style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }

                val callCtx = androidx.compose.ui.platform.LocalContext.current
                val parentsLabel = stringResource(R.string.call_my_parents)
                val unreadChat by com.amanfamily.app.chat.Chat.unread.collectAsState()
                FilledTonalButton(onClick = { nav.navigate(com.amanfamily.app.Routes.CHATS) },
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = "open-messages" }) {
                    Icon(Icons.AutoMirrored.Filled.Chat, null); Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.chat_title) + if (unreadChat > 0) " ($unreadChat)" else "")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = { com.amanfamily.app.call.CallActivity.start(callCtx, "parents", parentsLabel, false) },
                        modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.Call, null); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.call_voice))
                    }
                    FilledTonalButton(onClick = { com.amanfamily.app.call.CallActivity.start(callCtx, "parents", parentsLabel, true) },
                        modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.Videocam, null); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.call_video))
                    }
                }
                Button(onClick = { sos = true }, modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) {
                    Icon(Icons.Default.Sos, null); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.need_help))
                }
            }
        }
    }

    if (askMore) AskMoreDialog({ askMore = false }) { minutes, reason ->
        askMore = false
        act.run(app.getString(R.string.request_sent), { scope.launch { DeviceSync.get(app).sync() } }) {
            app.deviceApi.requestTime("extra_time", minutes, null, reason)
        }
    }
    submit?.let { t ->
        var note by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { submit = null },
            title = { Text(t.title) },
            text = { OutlinedTextField(note, { note = it.take(300) }, label = { Text(stringResource(R.string.note_optional)) }) },
            confirmButton = {
                TextButton(onClick = {
                    submit = null
                    act.run(app.getString(R.string.task_sent), { scope.launch { DeviceSync.get(app).sync() } }) {
                        app.deviceApi.submitTask(t.id, note.trim())
                    }
                }) { Text(stringResource(R.string.send)) }
            },
            dismissButton = { TextButton(onClick = { submit = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (sos) AlertDialog(
        onDismissRequest = { sos = false },
        title = { Text(stringResource(R.string.need_help)) },
        text = { Text(stringResource(R.string.need_help_desc)) },
        confirmButton = {
            TextButton(onClick = {
                sos = false
                act.run(app.getString(R.string.help_sent)) { app.deviceApi.deviceEvent("sos") }
                // the position goes with the call for help, even if the parents turned sharing off
                app.scope.launch { com.amanfamily.app.location.Locator.share(app, "sos") }
            }) { Text(stringResource(R.string.send)) }
        },
        dismissButton = { TextButton(onClick = { sos = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun FocusCard(focusUntil: Long, now: Long, onSet: (Int) -> Unit) {
    var minutes by remember { mutableIntStateOf(25) }
    SectionCard(title = stringResource(R.string.focus_mode)) {
        if (focusUntil > now) {
            val left = ((focusUntil - now) / 1000).toInt()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.SelfImprovement, null, tint = MaterialTheme.colorScheme.secondary)
                Spacer(Modifier.width(8.dp))
                Text("%d:%02d".format(left / 60, left % 60), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
                OutlinedButton(onClick = { onSet(0) }) { Text(stringResource(R.string.stop)) }
            }
            Text(stringResource(R.string.focus_running_desc), style = MaterialTheme.typography.bodySmall)
        } else {
            Text(stringResource(R.string.focus_desc), style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(15, 25, 45).forEach { m -> FilterChip(minutes == m, { minutes = m }, label = { Text(minutesText(m)) }) }
            }
            Button(onClick = { onSet(minutes) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.start_focus)) }
        }
    }
}

@Composable
private fun AskMoreDialog(onDismiss: () -> Unit, onSend: (Int, String) -> Unit) {
    var minutes by remember { mutableIntStateOf(15) }
    var reason by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ask_more_time)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(15, 30, 60).forEach { m -> FilterChip(minutes == m, { minutes = m }, label = { Text(minutesText(m)) }) }
                }
                OutlinedTextField(reason, { reason = it.take(300) }, label = { Text(stringResource(R.string.why)) })
            }
        },
        confirmButton = { TextButton(onClick = { onSend(minutes, reason.trim()) }) { Text(stringResource(R.string.send)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
