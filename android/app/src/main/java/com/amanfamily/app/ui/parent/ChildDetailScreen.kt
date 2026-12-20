package com.amanfamily.app.ui.parent

import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.OutlinedButton
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Hearing
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.amanfamily.app.AmanApp
import com.amanfamily.app.R
import com.amanfamily.app.data.ChildSummary
import com.amanfamily.app.data.CodeResponse
import com.amanfamily.app.data.DeviceInfo
import com.amanfamily.app.data.Policy
import com.amanfamily.app.data.UsageReport
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import com.amanfamily.app.ui.BrandGradient
import com.amanfamily.app.ui.ChildPhoto
import com.amanfamily.app.ui.CoolGradient
import com.amanfamily.app.ui.FreshGradient
import com.amanfamily.app.ui.HeroCard
import com.amanfamily.app.ui.QuickAction
import com.amanfamily.app.ui.WarmGradient
import com.amanfamily.app.ui.AmanScaffold
import com.amanfamily.app.ui.Avatar
import com.amanfamily.app.ui.BarChart
import com.amanfamily.app.ui.ConfirmDialog
import com.amanfamily.app.ui.ErrorState
import com.amanfamily.app.ui.Loading
import com.amanfamily.app.ui.Pill
import com.amanfamily.app.ui.SectionCard
import com.amanfamily.app.ui.UsageRing
import com.amanfamily.app.ui.errorText
import com.amanfamily.app.ui.minutesText
import com.amanfamily.app.ui.rememberActions
import com.amanfamily.app.ui.rememberRemote
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Date
import java.util.Locale

@Composable
fun ChildDetailScreen(nav: NavHostController, childId: String) {
    val app = AmanApp.get(LocalContext.current)
    val child = rememberRemote(childId, pollMs = 60_000) { app.parentApi.child(childId) }
    val usage = rememberRemote(childId) { app.parentApi.usage(childId, 7) }
    val snack = remember { SnackbarHostState() }
    val act = rememberActions(snack)
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var draft by remember(childId) { mutableStateOf<Policy?>(null) }
    var menu by remember { mutableStateOf(false) }
    var edit by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    val photoSaved = stringResource(R.string.photo_saved)
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) act.run(photoSaved, child::reload) {
            val jpeg = com.amanfamily.app.ui.Photos.prepare(ctx, uri) ?: throw com.amanfamily.app.data.ApiException(0, "invalid_input")
            com.amanfamily.app.ui.Photos.upload(app, childId, jpeg)
        }
    }
    val pickPhoto = {
        picker.launch(androidx.activity.result.PickVisualMediaRequest(
            androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
    val saved = child.data?.policy
    val dirty = draft != null && draft != saved
    LaunchedEffect(saved) { if (saved != null && !dirty) draft = saved }

    AmanScaffold(
        title = child.data?.name ?: "",
        onBack = { nav.popBackStack() },
        snackbar = snack,
        actions = {
            IconButton(onClick = { menu = true }) { Icon(Icons.Default.Edit, stringResource(R.string.edit)) }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text(stringResource(R.string.edit_profile)) }, { menu = false; edit = true })
                DropdownMenuItem({ Text(stringResource(R.string.choose_photo)) }, { menu = false; pickPhoto() })
                if ((child.data?.photo ?: 0) > 0) DropdownMenuItem({ Text(stringResource(R.string.remove_photo)) }, {
                    menu = false; act.run(onSuccess = child::reload) { com.amanfamily.app.ui.Photos.remove(app, childId) }
                })
                DropdownMenuItem({ Text(stringResource(R.string.delete_child), color = MaterialTheme.colorScheme.error) },
                    { menu = false; confirmDelete = true })
            }
        },
        floating = {
            if (dirty) ExtendedFloatingActionButton(
                onClick = { act.run(app.getString(R.string.saved_sent), child::reload) { app.parentApi.savePolicy(childId, draft!!) } },
                icon = { Icon(Icons.Default.Check, null) }, text = { Text(stringResource(R.string.save_changes)) })
        },
    ) { mod ->
        val c = child.data
        val p = draft
        when {
            c == null && child.loading -> Loading(mod)
            c == null || p == null -> ErrorState(child.error?.let { errorText(it) } ?: "", child::reload, mod)
            else -> Column(mod.fillMaxSize()) {
                val tabs = listOf(R.string.tab_overview, R.string.tab_rules, R.string.tab_apps, R.string.tab_schedules,
                    R.string.tab_web, R.string.tab_tasks)
                PrimaryScrollableTabRow(selectedTabIndex = tab, edgePadding = 8.dp) {
                    tabs.forEachIndexed { i, t -> Tab(tab == i, { tab = i }, text = { Text(stringResource(t)) }) }
                }
                if (tab == 5) {
                    TasksTab(childId, act, p) { draft = it }
                } else {
                    LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp, 12.dp, 16.dp, 96.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        val update: (Policy) -> Unit = { draft = it }
                        when (tab) {
                            0 -> overview(c, usage.data, act, child::reload, nav, pickPhoto)
                            1 -> rulesTab(p, update)
                            2 -> appsTab(p, c.apps, update)
                            3 -> schedulesTab(p, c.apps, update)
                            4 -> webTab(p, update)
                        }
                    }
                }
            }
        }
    }

    val c = child.data
    if (edit && c != null) AddChildDialog(c.name, c.birthYear, c.avatar, R.string.edit_profile, { edit = false }) { n, y, a ->
        edit = false
        act.run(onSuccess = child::reload) { app.parentApi.updateChild(childId, n, y, a) }
    }
    if (confirmDelete && c != null) ConfirmDialog(stringResource(R.string.delete_child), stringResource(R.string.delete_child_confirm, c.name),
        stringResource(R.string.delete), { act.run(onSuccess = { nav.popBackStack() }) { app.parentApi.deleteChild(childId) } },
        { confirmDelete = false }, danger = true)
}

private fun LazyListScope.overview(c: ChildSummary, usage: UsageReport?, act: com.amanfamily.app.ui.Actions, reload: () -> Unit,
                                   nav: NavHostController, pickPhoto: () -> Unit) {
    item {
        HeroCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.clip(CircleShape).clickable(onClick = pickPhoto)) {
                    ChildPhoto(c.id, c.photo, c.name, c.avatar, 72.dp, ring = Color.White)
                    if (c.photo == 0) Box(Modifier.align(Alignment.BottomEnd).size(24.dp).clip(CircleShape).background(Color.White),
                        contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.PhotoCamera, stringResource(R.string.choose_photo), Modifier.size(15.dp),
                            tint = MaterialTheme.colorScheme.primary)
                    }
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(c.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                    val limit = c.today.limitMinutes?.plus(c.today.bonusMinutes)
                    Text(if (limit == null) stringResource(R.string.no_daily_limit)
                    else stringResource(R.string.used_of_limit, minutesText(c.today.usedMinutes), minutesText(limit)),
                        style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.9f))
                    if (c.today.bonusMinutes > 0) Text(stringResource(R.string.bonus_today, c.today.bonusMinutes),
                        style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.85f))
                    if (c.locked) Text("🔒 " + stringResource(R.string.status_locked), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
    item {
        val ctx = LocalContext.current
        SectionCard {
            Row(Modifier.fillMaxWidth()) {
                QuickAction(Icons.AutoMirrored.Filled.Chat, stringResource(R.string.chat_message), BrandGradient, Modifier.weight(1f)) {
                    nav.navigate(com.amanfamily.app.ui.chat.chatRoute("child:" + c.id))
                }
                QuickAction(Icons.Default.Call, stringResource(R.string.call_voice), FreshGradient, Modifier.weight(1f)) {
                    com.amanfamily.app.call.CallActivity.start(ctx, c.id, c.name, false)
                }
                QuickAction(Icons.Default.Videocam, stringResource(R.string.call_video), CoolGradient, Modifier.weight(1f)) {
                    com.amanfamily.app.call.CallActivity.start(ctx, c.id, c.name, true)
                }
                QuickAction(Icons.Default.LocationOn, stringResource(R.string.loc_short), WarmGradient, Modifier.weight(1f)) {
                    nav.navigate(com.amanfamily.app.Routes.map(c.id))
                }
            }
            // Help in a difficult moment: hear around the child or see through their camera. The child's phone
            // asks them first and shows the whole time that it is shared.
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = { com.amanfamily.app.call.CallActivity.start(ctx, c.id, c.name, false, "listen") },
                    modifier = Modifier.weight(1f).semantics { contentDescription = "ask-listen" }) {
                    Icon(Icons.Default.Hearing, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.ask_listen), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(onClick = { com.amanfamily.app.call.CallActivity.start(ctx, c.id, c.name, true, "watch") },
                    modifier = Modifier.weight(1f).semantics { contentDescription = "ask-watch" }) {
                    Icon(Icons.Default.PhotoCamera, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.ask_watch), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Text(stringResource(R.string.ask_share_help), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
            // A lost phone, or a child who does not answer: make it ring loudly, even on silent.
            val app = AmanApp.get(ctx)
            val ringing = stringResource(R.string.find_sent)
            OutlinedButton(onClick = { act.run(ringing) { app.parentApi.findPhone(c.id) } }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp).semantics { contentDescription = "find-phone" }) {
                Icon(Icons.Default.NotificationsActive, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.find_phone), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(stringResource(R.string.find_phone_help), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    // New apps waiting for the parents' answer: closed on the child's phone until then.
    val waiting = c.policy?.pendingApps.orEmpty()
    if (waiting.isNotEmpty()) item {
        val app = AmanApp.get(LocalContext.current)
        SectionCard(title = stringResource(R.string.apps_waiting), container = MaterialTheme.colorScheme.tertiaryContainer) {
            Text(stringResource(R.string.apps_waiting_help), style = MaterialTheme.typography.bodySmall)
            waiting.forEach { pkg ->
                val label = c.apps.firstOrNull { it.`package` == pkg }?.label ?: pkg
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics { contentDescription = "pending-$pkg" }) {
                    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    TextButton(onClick = { act.run(onSuccess = reload) { app.parentApi.appDecision(c.id, pkg, false) } }) {
                        Text(stringResource(R.string.app_block), color = MaterialTheme.colorScheme.error)
                    }
                    Button(onClick = { act.run(onSuccess = reload) { app.parentApi.appDecision(c.id, pkg, true) } }) {
                        Text(stringResource(R.string.app_allow))
                    }
                }
            }
        }
    }
    if (usage != null) {
        item {
            SectionCard(title = stringResource(R.string.last_7_days)) {
                val days = usage.days
                BarChart(days.map { it.totalMinutes }, days.map {
                    LocalDate.parse(it.day).dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.getDefault())
                }, c.today.limitMinutes)
                Text(stringResource(R.string.daily_average, minutesText(usage.averageMinutes)), style = MaterialTheme.typography.bodyMedium)
                val blocked = days.sumOf { it.blockedAttempts }
                if (blocked > 0) Text(stringResource(R.string.blocked_attempts_week, blocked), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (usage.topApps.isNotEmpty()) item {
            SectionCard(title = stringResource(R.string.top_apps)) {
                val max = usage.topApps.first().minutes.coerceAtLeast(1)
                usage.topApps.take(8).forEach { a ->
                    Column {
                        Row {
                            Text(a.label.ifBlank { a.`package` }, Modifier.weight(1f), maxLines = 1)
                            Text(minutesText(a.minutes), style = MaterialTheme.typography.labelLarge)
                        }
                        androidx.compose.material3.LinearProgressIndicator(
                            progress = { a.minutes.toFloat() / max }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                    }
                }
            }
        }
    }
    item { DevicesCard(c, act, reload) }
}

@Composable
private fun DevicesCard(c: ChildSummary, act: com.amanfamily.app.ui.Actions, reload: () -> Unit) {
    val app = AmanApp.get(LocalContext.current)
    var code by remember { mutableStateOf<CodeResponse?>(null) }
    var unlink by remember { mutableStateOf<DeviceInfo?>(null) }
    SectionCard(title = stringResource(R.string.devices)) {
        if (c.devices.isEmpty()) Text(stringResource(R.string.no_devices_hint), color = MaterialTheme.colorScheme.onSurfaceVariant)
        c.devices.forEach { d ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.PhoneAndroid, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(d.name, style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.last_seen, DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                        .format(Date(d.lastSeen * 1000))), style = MaterialTheme.typography.bodySmall)
                    HealthRow(d)
                    UpdateRow(c.id, d, act)
                }
                IconButton(onClick = { unlink = d }) { Icon(Icons.Default.LinkOff, stringResource(R.string.unlink_device)) }
            }
            HorizontalDivider()
        }
        Button(onClick = { act.run { code = app.parentApi.pairingCode(c.id) } }, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Default.QrCode, null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.link_device))
        }
    }
    code?.let { PairingCodeDialog(it, c.name) { code = null; reload() } }
    unlink?.let { d ->
        ConfirmDialog(stringResource(R.string.unlink_device), stringResource(R.string.unlink_confirm, d.name), stringResource(R.string.unlink),
            { act.run(onSuccess = reload) { app.parentApi.unlinkDevice(d.id) } }, { unlink = null }, danger = true)
    }
}

/** The app version on a child's phone, with a button to ask an old one to update. */
@Composable
private fun UpdateRow(childId: String, d: DeviceInfo, act: com.amanfamily.app.ui.Actions) {
    if (d.osVersion.startsWith("Windows") || d.appVersion.isBlank()) return
    val app = AmanApp.get(LocalContext.current)
    val st by com.amanfamily.app.update.Updater.state.collectAsState()
    val latest = st.release?.takeIf { it.available }
    val old = latest != null && com.amanfamily.app.update.Updater.codeOf(d.appVersion) < latest.versionCode
    val asked = stringResource(R.string.update_asked)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.app_version_fmt, d.appVersion.substringBefore("-")), style = MaterialTheme.typography.bodySmall,
            color = if (old) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        if (old) TextButton(onClick = { act.run(asked) { com.amanfamily.app.location.FamilyLocation.askUpdate(app, childId) } }) {
            Text(stringResource(R.string.ask_update))
        }
    }
}

@Composable
private fun HealthRow(d: DeviceInfo) {
    val h = d.health ?: return
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        @Composable fun item(ok: Boolean, label: Int) = Pill((if (ok) "✓ " else "✗ ") + stringResource(label),
            if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
        if (d.osVersion.startsWith("Windows")) {
            item(h.accessibility, R.string.pc_guard_short)
            item(h.usageAccess, R.string.perm_usage_short)
        } else {
            item(h.accessibility, R.string.perm_accessibility_short)
            item(h.usageAccess, R.string.perm_usage_short)
            item(h.vpn, R.string.perm_vpn_short)
            item(h.deviceAdmin, R.string.perm_admin_short)
            // Not exempt from battery saving: the phone may cut its line while asleep (calls and messages stop)
            item(h.batteryOptimizationIgnored, R.string.perm_battery)
        }
        h.location?.let { item(it, R.string.perm_location_short) }
        h.battery?.let { Pill("🔋 $it%", MaterialTheme.colorScheme.outline) }
        if (h.deviceOwner) Pill("🛡️ " + stringResource(R.string.owner_mode_on), MaterialTheme.colorScheme.tertiary)
        if (h.selfRepair) Pill("🔧 " + stringResource(R.string.self_repair_on), MaterialTheme.colorScheme.tertiary)
    }
    if (h.accessibilityStalled) Text(stringResource(R.string.a11y_stalled_parent), style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error)
    h.lastError?.let {
        Text(stringResource(R.string.last_error_fmt, it), style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun PairingCodeDialog(code: CodeResponse, name: String, onDismiss: () -> Unit) {
    var left by remember { mutableIntStateOf(((code.expires - System.currentTimeMillis() / 1000)).toInt().coerceAtLeast(0)) }
    LaunchedEffect(code) { while (left > 0) { delay(1000); left-- } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.link_device_for, name)) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.pair_instructions))
                Text("\u2066" + code.code.chunked(4).joinToString(" ") + "\u2069", fontSize = 40.sp, fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.primary, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                Text(if (left > 0) stringResource(R.string.code_expires_in, "%d:%02d".format(left / 60, left % 60))
                else stringResource(R.string.code_expired), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.done)) } },
    )
}
