package com.amanfamily.app.ui.child

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import com.amanfamily.app.ui.BrandGradient
import com.amanfamily.app.ui.ChildPhoto
import com.amanfamily.app.ui.CoolGradient
import com.amanfamily.app.ui.FreshGradient
import com.amanfamily.app.ui.HeroCard
import com.amanfamily.app.ui.QuickAction
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.platform.testTag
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
    val stalled = remember(now / 5_000) { Protection.accessibilityStalled(ctx) }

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
                // Location is never shared silently: the child always sees it, at the top of the screen.
                val sharing = remember(now / 5_000, s) { com.amanfamily.app.location.Locator.sharing(app) }
                if (s.policy.location.enabled) Row(verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
                        .background(MaterialTheme.colorScheme.surface).padding(horizontal = 12.dp, vertical = 8.dp)
                        .semantics { contentDescription = "location-indicator" }) {
                    Icon(Icons.Default.LocationOn, null, Modifier.size(18.dp),
                        tint = if (sharing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
                    Spacer(Modifier.width(6.dp))
                    val last = com.amanfamily.app.location.Locator.lastSentAt(ctx)
                    Text(stringResource(if (sharing) R.string.loc_shared_with_parents else R.string.loc_permission_off) +
                        if (sharing && last > 0) " · " + android.text.format.DateUtils.getRelativeTimeSpanString(last, now, 60_000) else "",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                // The child is told that chats are checked for danger signs (and that nothing is sent but an alert).
                if (s.policy.riskAlerts) Text("🛡️ " + stringResource(R.string.risk_child_notice), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp))

                com.amanfamily.app.ui.UpdateBanner()

                val callsMissing = remember(now / 5_000, s) {
                    com.amanfamily.app.guard.CallScreener.available(ctx) &&
                        com.amanfamily.app.guard.CallScreener.wanted(s.policy.contacts) && !com.amanfamily.app.guard.CallScreener.held(ctx)
                }
                val roleLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
                    androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) { now = System.currentTimeMillis() }
                if (callsMissing) SectionCard(container = MaterialTheme.colorScheme.secondaryContainer) {
                    Text(stringResource(R.string.perm_calls), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.perm_calls_desc), style = MaterialTheme.typography.bodySmall)
                    FilledTonalButton(onClick = {
                        com.amanfamily.app.guard.CallScreener.requestIntent(ctx)?.let { runCatching { roleLauncher.launch(it) } }
                    }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.turn_on)) }
                }

                // Android's own battery list, separate from the maker's "no restrictions" (Xiaomi, POCO): without it
                // the phone cuts AMAN's line in deep sleep. One tap on "Allow" fixes it.
                val sleepy = remember(now / 5_000) { !Protection.batteryExempt(ctx) }
                if (sleepy) SectionCard(container = MaterialTheme.colorScheme.errorContainer) {
                    Text(stringResource(R.string.battery_bg_title), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.battery_bg_desc), style = MaterialTheme.typography.bodySmall)
                    Button(onClick = {
                        val tries = listOf(Protection.batteryIntent(ctx),
                            android.content.Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                        tries.firstOrNull { runCatching { roleLauncher.launch(it) }.isSuccess }
                    }, modifier = Modifier.fillMaxWidth().testTag("battery-allow")) { Text(stringResource(R.string.turn_on)) }
                }

                if (stalled) SectionCard(container = MaterialTheme.colorScheme.errorContainer) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Warning, null); Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.a11y_stalled), Modifier.weight(1f))
                    }
                    Button(onClick = {
                        runCatching { ctx.startActivity(Protection.accessibilityIntent().addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.a11y_stalled_fix)) }
                }

                if (!a11y) SectionCard(container = MaterialTheme.colorScheme.errorContainer) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Warning, null); Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.protection_incomplete), Modifier.weight(1f))
                    }
                    Button(onClick = { nav.navigate(Routes.PARENT_ACCESS) }) { Text(stringResource(R.string.ask_parent_fix)) }
                }

                // Hero: the child's picture and what is left of today's screen time.
                HeroCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ChildPhoto(s.child.id, s.child.photo, s.child.name, s.child.avatar, 64.dp, ring = Color.White)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.time_left_today), style = MaterialTheme.typography.bodyMedium,
                                color = Color.White.copy(alpha = 0.85f))
                            Text(remaining?.let { minutesText(it) } ?: stringResource(R.string.no_daily_limit),
                                style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.ExtraBold)
                        }
                        val limit = remaining?.let { it + usage.totalMinutes }
                        WhiteRing(usage.totalMinutes, limit) {
                            Text(minutesText(usage.totalMinutes), style = MaterialTheme.typography.labelMedium, color = Color.White)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (s.child.points > 0) GlassPill("★ ${s.child.points}")
                        when {
                            locked -> GlassPill("🔒 " + stringResource(R.string.status_locked))
                            active != null -> GlassPill((if (active.kind == "bedtime") "🌙 " else "📚 ") +
                                stringResource(R.string.mode_active_until, scheduleTitle(active), active.end))
                        }
                    }
                    Button(onClick = { askMore = true }, modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = MaterialTheme.colorScheme.primary)) {
                        Icon(Icons.Default.MoreTime, null); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.ask_more_time))
                    }
                }

                // Family: messages, voice and video calls, side by side like a messenger contact.
                val callCtx = androidx.compose.ui.platform.LocalContext.current
                val parentsLabel = stringResource(R.string.call_my_parents)
                val unreadChat by com.amanfamily.app.chat.Chat.unread.collectAsState()
                SectionCard(title = stringResource(R.string.my_family)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        QuickAction(Icons.AutoMirrored.Filled.Chat, stringResource(R.string.chat_title), BrandGradient,
                            Modifier.weight(1f), badge = unreadChat, tag = "open-messages") { nav.navigate(com.amanfamily.app.Routes.CHATS) }
                        QuickAction(Icons.Default.Call, stringResource(R.string.call_voice), FreshGradient, Modifier.weight(1f)) {
                            com.amanfamily.app.call.CallActivity.start(callCtx, "parents", parentsLabel, false)
                        }
                        QuickAction(Icons.Default.Videocam, stringResource(R.string.call_video), CoolGradient, Modifier.weight(1f)) {
                            com.amanfamily.app.call.CallActivity.start(callCtx, "parents", parentsLabel, true)
                        }
                    }
                }

                // One tap tells the parents how things are, with where the phone is: no typing needed.
                SectionCard(title = stringResource(R.string.checkin_title)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            Triple("checkin_ok", "✅", R.string.checkin_ok),
                            Triple("checkin_pickup", "🚗", R.string.checkin_pickup),
                            Triple("checkin_late", "⏰", R.string.checkin_late),
                        ).forEach { (kind, emoji, label) ->
                            val sent = stringResource(R.string.checkin_sent)
                            FilledTonalButton(onClick = {
                                act.run(sent) {
                                    app.deviceApi.deviceEvent(kind)
                                    app.scope.launch { com.amanfamily.app.location.Locator.share(app, "checkin") }
                                }
                            }, modifier = Modifier.weight(1f).heightIn(min = 64.dp).semantics { contentDescription = kind },
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp, vertical = 8.dp)) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(emoji, style = MaterialTheme.typography.titleLarge)
                                    Text(stringResource(label), style = MaterialTheme.typography.labelMedium, maxLines = 2,
                                        textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                                }
                            }
                        }
                    }
                }

                FocusCard(focusUntil, now) { minutes ->
                    app.prefs.setFocusUntil(if (minutes == 0) 0 else System.currentTimeMillis() + minutes * 60_000L)
                }

                val rw = s.policy.rewards
                if (rw.enabled && rw.dailyMaxMinutes > 0 && (s.child.points > 0 || s.tasks.isNotEmpty())) {
                    val fromPoints = s.grants.filter { it.source == "points" }.sumOf { it.minutes }
                    SectionCard(title = "★ " + stringResource(R.string.my_points, s.child.points)) {
                        Text(stringResource(R.string.swap_points_hint, rw.cost(15)), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(15, 30).forEach { m ->
                                val swapped = stringResource(R.string.points_swapped, minutesText(m))
                                FilledTonalButton(onClick = {
                                    act.run(swapped) {
                                        app.deviceApi.redeem(m); DeviceSync.get(app).sync(force = true)
                                    }
                                }, enabled = s.child.points >= rw.cost(m) && fromPoints + m <= rw.dailyMaxMinutes,
                                    modifier = Modifier.weight(1f).semantics { contentDescription = "redeem-$m" }) {
                                    Text("+${minutesText(m)} · ★${rw.cost(m)}")
                                }
                            }
                        }
                    }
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

                Button(onClick = { sos = true }, modifier = Modifier.fillMaxWidth().height(56.dp),
                    shape = MaterialTheme.shapes.large,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) {
                    Icon(Icons.Default.Sos, null); Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.need_help), style = MaterialTheme.typography.titleMedium)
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
private fun GlassPill(text: String) {
    Box(Modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.2f)).padding(horizontal = 12.dp, vertical = 5.dp)) {
        Text(text, color = Color.White, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

/** Usage ring drawn in white on the hero card. */
@Composable
private fun WhiteRing(used: Int, limit: Int?, label: @Composable () -> Unit) {
    val fraction = if (limit == null || limit == 0) 0f else (used.toFloat() / limit).coerceIn(0f, 1f)
    Box(Modifier.size(78.dp), contentAlignment = Alignment.Center) {
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            val st = 9.dp.toPx(); val d = size.minDimension - st
            val tl = androidx.compose.ui.geometry.Offset(st / 2, st / 2)
            val sz = androidx.compose.ui.geometry.Size(d, d)
            val cap = androidx.compose.ui.graphics.drawscope.Stroke(st, cap = androidx.compose.ui.graphics.StrokeCap.Round)
            drawArc(Color.White.copy(alpha = 0.25f), 0f, 360f, false, tl, sz, style = cap)
            if (limit != null) drawArc(if (fraction >= 1f) Color(0xFFFFD1D1) else Color.White, -90f, 360f * fraction, false, tl, sz, style = cap)
        }
        label()
    }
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
