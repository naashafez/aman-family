package com.amanfamily.app.ui.parent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.height
import androidx.navigation.NavHostController
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.filled.Close
import com.amanfamily.app.AmanApp
import com.amanfamily.app.R
import com.amanfamily.app.data.TaskItem
import com.amanfamily.app.data.TimeRequest
import com.amanfamily.app.guard.Notifier
import com.amanfamily.app.ui.Actions
import com.amanfamily.app.ui.AmanScaffold
import com.amanfamily.app.ui.EmptyState
import com.amanfamily.app.ui.ErrorState
import com.amanfamily.app.ui.Loading
import com.amanfamily.app.ui.Pill
import com.amanfamily.app.ui.SectionCard
import com.amanfamily.app.ui.Stepper
import com.amanfamily.app.ui.errorText
import com.amanfamily.app.ui.minutesText
import com.amanfamily.app.ui.rememberActions
import com.amanfamily.app.ui.rememberRemote
import java.text.DateFormat
import java.util.Date

// -------------------------------------------------------------------- tasks --
@Composable
fun TasksTab(childId: String, act: Actions, policy: com.amanfamily.app.data.Policy, onPolicy: (com.amanfamily.app.data.Policy) -> Unit) {
    val app = AmanApp.get(LocalContext.current)
    val tasks = rememberRemote(childId, pollMs = 60_000) { app.parentApi.tasks(childId) }
    var adding by remember { mutableStateOf(false) }
    var giving by remember { mutableStateOf(false) }
    val data = tasks.data
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 96.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.points_total, data?.points ?: 0), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Button(onClick = { adding = true }) { Icon(Icons.Default.Add, null); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.new_task)) }
            }
        }
        item { RewardsCard(policy.rewards, { onPolicy(policy.copy(rewards = it)) }) { giving = true } }
        when {
            data == null && tasks.loading -> item { Loading() }
            data == null -> item { Text(errorText(tasks.error!!)) }
            data.tasks.isEmpty() -> item { EmptyState(Icons.Default.TaskAlt, stringResource(R.string.no_tasks)) }
            else -> items(data.tasks, key = { it.id }) { t -> TaskCard(t, act, tasks::reload) }
        }
    }
    if (giving) GivePointsDialog({ giving = false }) { n ->
        giving = false
        act.run(app.getString(R.string.saved), tasks::reload) { app.parentApi.givePoints(childId, n) }
    }
    if (adding) NewTaskDialog({ adding = false }) { title, minutes, points ->
        adding = false
        act.run(onSuccess = tasks::reload) { app.parentApi.addTask(childId, title, minutes, points) }
    }
}

@Composable
private fun RewardsCard(r: com.amanfamily.app.data.RewardsPolicy, onChange: (com.amanfamily.app.data.RewardsPolicy) -> Unit, onGive: () -> Unit) {
    SectionCard(title = "★ " + stringResource(R.string.rewards)) {
        Text(stringResource(R.string.rewards_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.rewards_enabled), Modifier.weight(1f))
            androidx.compose.material3.Switch(r.enabled, { onChange(r.copy(enabled = it)) })
        }
        if (r.enabled) {
            Text(stringResource(R.string.rewards_cost), style = MaterialTheme.typography.labelLarge)
            Stepper(r.cost15, { onChange(r.copy(cost15 = it)) }, step = 5, min = 5, max = 500, format = { "★ $it" })
            Text(stringResource(R.string.rewards_max), style = MaterialTheme.typography.labelLarge)
            Stepper(r.dailyMaxMinutes, { onChange(r.copy(dailyMaxMinutes = it)) }, step = 15, min = 0, max = 240)
        }
        FilledTonalButton(onClick = onGive, modifier = Modifier.fillMaxWidth()) { Text("★ " + stringResource(R.string.give_points)) }
    }
}

@Composable
private fun GivePointsDialog(onDismiss: () -> Unit, onGive: (Int) -> Unit) {
    var n by remember { mutableIntStateOf(10) }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.give_points)) },
        text = { Stepper(n, { n = if (it == 0) (if (n > 0) -5 else 5) else it }, step = 5, min = -100, max = 100, format = { if (it > 0) "+$it ★" else "$it ★" }) },
        confirmButton = { TextButton(onClick = { onGive(n) }) { Text(stringResource(R.string.give_now)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } })
}

@Composable
private fun TaskCard(t: TaskItem, act: Actions, reload: () -> Unit) {
    val app = AmanApp.get(LocalContext.current)
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(t.title, style = MaterialTheme.typography.titleMedium)
                Text(listOfNotNull(
                    t.rewardMinutes.takeIf { it > 0 }?.let { "+${minutesText(it)}" },
                    t.rewardPoints.takeIf { it > 0 }?.let { "★ $it" }).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
            }
            val (label, color) = when (t.status) {
                "submitted" -> R.string.task_submitted to MaterialTheme.colorScheme.tertiary
                "approved" -> R.string.task_approved to MaterialTheme.colorScheme.primary
                "rejected" -> R.string.task_rejected to MaterialTheme.colorScheme.error
                else -> R.string.task_open to MaterialTheme.colorScheme.outline
            }
            Pill(stringResource(label), color)
            IconButton(onClick = { act.run(onSuccess = reload) { app.parentApi.deleteTask(t.id) } }) {
                Icon(Icons.Default.Delete, stringResource(R.string.delete))
            }
        }
        if (t.note.isNotBlank()) Text("“${t.note}”", style = MaterialTheme.typography.bodyMedium)
        if (t.status == "submitted" || t.status == "open") Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { act.run(app.getString(R.string.task_reward_given), reload) { app.parentApi.decideTask(t.id, true) } },
                modifier = Modifier.weight(1f)) { Text(stringResource(R.string.approve_done)) }
            if (t.status == "submitted") OutlinedButton(onClick = { act.run(onSuccess = reload) { app.parentApi.decideTask(t.id, false) } },
                modifier = Modifier.weight(1f)) { Text(stringResource(R.string.not_yet)) }
        }
    }
}

@Composable
private fun NewTaskDialog(onDismiss: () -> Unit, onSave: (String, Int, Int) -> Unit) {
    var title by remember { mutableStateOf("") }
    var minutes by remember { mutableIntStateOf(15) }
    var points by remember { mutableIntStateOf(10) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.new_task)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(title, { title = it.take(120) }, label = { Text(stringResource(R.string.task_title)) })
                Text(stringResource(R.string.reward_time), style = MaterialTheme.typography.labelLarge)
                Stepper(minutes, { minutes = it }, step = 5, max = 240)
                Text(stringResource(R.string.reward_points), style = MaterialTheme.typography.labelLarge)
                Stepper(points, { points = it }, step = 5, max = 1000, format = { "★ $it" })
            }
        },
        confirmButton = { TextButton(onClick = { onSave(title.trim(), minutes, points) }, enabled = title.isNotBlank()) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

// ----------------------------------------------------------------- requests --
@Composable
fun RequestsScreen(nav: NavHostController) {
    val app = AmanApp.get(LocalContext.current)
    val reqs = rememberRemote(pollMs = 30_000) { app.parentApi.requests("pending").requests }
    val snack = remember { SnackbarHostState() }
    val act = rememberActions(snack)
    AmanScaffold(stringResource(R.string.requests), onBack = { nav.popBackStack() }, snackbar = snack) { mod ->
        val list = reqs.data
        when {
            list == null && reqs.loading -> Loading(mod)
            list == null -> ErrorState(errorText(reqs.error!!), reqs::reload, mod)
            list.isEmpty() -> EmptyState(Icons.Default.Inbox, stringResource(R.string.no_requests), mod)
            else -> LazyColumn(mod, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(list, key = { it.id }) { r -> RequestCard(r, act, reqs::reload) }
            }
        }
    }
}

@Composable
private fun RequestCard(r: TimeRequest, act: Actions, reload: () -> Unit) {
    val app = AmanApp.get(LocalContext.current)
    var minutes by remember(r.id) { mutableIntStateOf(r.minutes) }
    var shownCode by remember(r.id) { mutableStateOf<String?>(null) }
    if (r.kind == "unlock_code") {
        SectionCard {
            Text(r.childName, style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.req_unlock_code))
            Text(DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(r.created * 1000)), style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { act.run { shownCode = app.parentApi.decide(r.id, true, null).unlockCode } },
                    modifier = Modifier.weight(1f)) { Text(stringResource(R.string.give_unlock_code)) }
                OutlinedButton(onClick = { act.run(onSuccess = reload) { app.parentApi.decide(r.id, false, null) } },
                    modifier = Modifier.weight(1f)) { Text(stringResource(R.string.deny)) }
            }
        }
        shownCode?.let { code ->
            AlertDialog(
                onDismissRequest = {},
                title = { Text(stringResource(R.string.unlock_code_title)) },
                text = {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                        Text("\u2066" + code.chunked(3).joinToString(" ") + "\u2069", fontSize = 40.sp,
                            fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.height(8.dp))
                        Text(stringResource(R.string.unlock_code_msg, r.childName), style = MaterialTheme.typography.bodyMedium)
                    }
                },
                confirmButton = { TextButton(onClick = { shownCode = null; reload() }) { Text(stringResource(R.string.done)) } },
            )
        }
        return
    }
    SectionCard {
        Text(r.childName, style = MaterialTheme.typography.titleLarge)
        Text(if (r.kind == "unblock_app") stringResource(R.string.req_unblock, r.`package` ?: "")
        else stringResource(R.string.req_extra, minutesText(r.minutes)))
        if (r.reason.isNotBlank()) Text("“${r.reason}”", style = MaterialTheme.typography.bodyMedium)
        Text(DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(r.created * 1000)), style = MaterialTheme.typography.bodySmall)
        Stepper(minutes, { minutes = it }, step = 5, min = 5, max = 240)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { act.run(app.getString(R.string.approved_msg), reload) { app.parentApi.decide(r.id, true, minutes) } },
                modifier = Modifier.weight(1f)) { Text(stringResource(R.string.approve)) }
            OutlinedButton(onClick = { act.run(onSuccess = reload) { app.parentApi.decide(r.id, false, null) } },
                modifier = Modifier.weight(1f)) { Text(stringResource(R.string.deny)) }
        }
    }
}

// ------------------------------------------------------------ notifications --
@Composable
fun NotificationsScreen(nav: NavHostController) {
    val ctx = LocalContext.current
    val app = AmanApp.get(ctx)
    val events = rememberRemote { app.parentApi.notifications().events }
    LaunchedEffect(events.data) { if (events.data?.any { !it.read } == true) runCatching { app.parentApi.markRead() } }
    // Cleared ones leave the list at once; the server keeps them for the reports.
    var cleared by remember { mutableStateOf(setOf<String>()) }
    var askAll by remember { mutableStateOf(false) }
    val list = events.data?.filter { it.id !in cleared }
    if (askAll) AlertDialog(onDismissRequest = { askAll = false },
        text = { Text(stringResource(R.string.notif_clear_confirm)) },
        confirmButton = {
            TextButton(onClick = {
                askAll = false
                cleared = cleared + events.data.orEmpty().map { it.id }
                app.scope.launch { runCatching { app.parentApi.clearNotifications() } }
            }, modifier = Modifier.testTag("clear-all-yes")) { Text(stringResource(R.string.notif_clear_all)) }
        },
        dismissButton = { TextButton(onClick = { askAll = false }) { Text(stringResource(R.string.cancel)) } })
    AmanScaffold(stringResource(R.string.notifications), onBack = { nav.popBackStack() }, actions = {
        if (!list.isNullOrEmpty()) TextButton(onClick = { askAll = true }, modifier = Modifier.testTag("clear-all")) {
            Text(stringResource(R.string.notif_clear_all))
        }
    }) { mod ->
        when {
            list == null && events.loading -> Loading(mod)
            list == null -> ErrorState(errorText(events.error!!), events::reload, mod)
            list.isEmpty() -> EmptyState(Icons.Default.NotificationsNone, stringResource(R.string.no_notifications), mod)
            else -> LazyColumn(mod, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(list, key = { it.id }) { e ->
                    SectionCard(container = if (e.alert && !e.read) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surface) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(e.childName.ifBlank { stringResource(R.string.family) }, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                            Text(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(e.created * 1000)),
                                style = MaterialTheme.typography.bodySmall)
                            IconButton(onClick = {
                                cleared = cleared + e.id
                                app.scope.launch { runCatching { app.parentApi.clearNotification(e.id) } }
                            }, modifier = Modifier.size(36.dp).testTag("clear-${e.id}")) {
                                Icon(Icons.Default.Close, stringResource(R.string.delete), Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Text(Notifier.describe(ctx, e.kind, e.data))
                        if (e.kind == "time_request" || e.kind == "task_submitted") FilledTonalButton(onClick = {
                            if (e.kind == "time_request") nav.navigate(com.amanfamily.app.Routes.REQUESTS)
                            else e.childId?.let { nav.navigate(com.amanfamily.app.Routes.child(it)) }
                        }) { Text(stringResource(R.string.review)) }
                    }
                }
            }
        }
    }
}
