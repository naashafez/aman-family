package com.amanfamily.app.ui.parent

import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.Button
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import com.amanfamily.app.data.DeviceInfo
import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreTime
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.amanfamily.app.AmanApp
import com.amanfamily.app.R
import com.amanfamily.app.Routes
import com.amanfamily.app.data.ChildSummary
import com.amanfamily.app.ui.AVATARS
import com.amanfamily.app.ui.AmanScaffold
import com.amanfamily.app.ui.Avatar
import com.amanfamily.app.ui.EmptyState
import com.amanfamily.app.ui.ErrorState
import com.amanfamily.app.ui.Loading
import com.amanfamily.app.ui.Pill
import com.amanfamily.app.ui.SectionCard
import com.amanfamily.app.ui.UsageRing
import com.amanfamily.app.ui.errorText
import com.amanfamily.app.ui.minutesText
import com.amanfamily.app.ui.rememberActions
import com.amanfamily.app.ui.rememberRemote

@Composable
fun ParentHomeScreen(nav: NavHostController) {
    val app = AmanApp.get(LocalContext.current)
    val family = rememberRemote(pollMs = 60_000) { app.parentApi.family() }
    val snack = remember { SnackbarHostState() }
    val act = rememberActions(snack)
    var addChild by remember { mutableStateOf(false) }
    var lockFor by remember { mutableStateOf<ChildSummary?>(null) }

    if (Build.VERSION.SDK_INT >= 33) {
        val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
        LaunchedEffect(Unit) { launcher.launch(Manifest.permission.POST_NOTIFICATIONS) }
    }
    // publish this phone's key early, so the children's locations are encrypted for it too
    LaunchedEffect(Unit) { runCatching { com.amanfamily.app.chat.Chat.ensureKey() } }

    AmanScaffold(
        title = family.data?.name ?: stringResource(R.string.app_name),
        snackbar = snack,
        actions = {
            val f = family.data
            val unreadChat by com.amanfamily.app.chat.Chat.unread.collectAsState()
            IconButton(onClick = { nav.navigate(Routes.CHATS) }, modifier = Modifier.semantics { contentDescription = "open-messages" }) {
                BadgedBox(badge = { if (unreadChat > 0) Badge { Text("$unreadChat") } }) {
                    Icon(Icons.AutoMirrored.Filled.Chat, stringResource(R.string.chat_title))
                }
            }
            IconButton(onClick = { nav.navigate(Routes.MAP) }, modifier = Modifier.semantics { contentDescription = "open-map" }) {
                Icon(Icons.Default.LocationOn, stringResource(R.string.loc_title))
            }
            IconButton(onClick = { nav.navigate(Routes.NOTIFICATIONS) }) {
                BadgedBox(badge = { if ((f?.unreadAlerts ?: 0) > 0) Badge { Text("${f!!.unreadAlerts}") } }) {
                    Icon(Icons.Default.Notifications, stringResource(R.string.notifications))
                }
            }
            IconButton(onClick = { nav.navigate(Routes.SETTINGS) }) { Icon(Icons.Default.Settings, stringResource(R.string.settings)) }
        },
        floating = {
            ExtendedFloatingActionButton(onClick = { addChild = true }, icon = { Icon(Icons.Default.Add, null) },
                text = { Text(stringResource(R.string.add_child)) })
        },
    ) { mod ->
        val f = family.data
        when {
            f == null && family.loading -> Loading(mod)
            f == null -> ErrorState(errorText(family.error!!), family::reload, mod)
            else -> PullToRefreshBox(isRefreshing = family.loading, onRefresh = family::reload, modifier = mod.fillMaxSize()) {
                LazyColumn(contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp, 8.dp, 16.dp, 96.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    item { com.amanfamily.app.ui.UpdateBanner() }
                    val pending = f.children.sumOf { it.pendingRequests }
                    if (pending > 0) item {
                        Card(onClick = { nav.navigate(Routes.REQUESTS) }, colors = CardDefaults.cardColors(MaterialTheme.colorScheme.tertiaryContainer)) {
                            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.MoreTime, null)
                                Spacer(Modifier.width(12.dp))
                                Text(stringResource(R.string.pending_requests_banner, pending), Modifier.weight(1f))
                                Text(stringResource(R.string.review), style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                    if (!f.hasPin) item {
                        Card(onClick = { nav.navigate(Routes.SETTINGS) }, colors = CardDefaults.cardColors(MaterialTheme.colorScheme.errorContainer)) {
                            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Warning, null)
                                Spacer(Modifier.width(12.dp))
                                Text(stringResource(R.string.no_pin_banner), Modifier.weight(1f))
                            }
                        }
                    }
                    if (f.children.isEmpty()) item {
                        EmptyState(Icons.Default.Groups, stringResource(R.string.no_children))
                    }
                    items(f.children, key = { it.id }) { c ->
                        ChildCard(c, onOpen = { nav.navigate(Routes.child(c.id)) },
                            onLock = {
                                // One device: the button simply locks or opens it. Several: choose which.
                                if (c.locked && c.devices.size <= 1) act.run(onSuccess = family::reload) { app.parentApi.lock(c.id, 0) }
                                else lockFor = c
                            },
                            onBonus = { act.run(app.getString(R.string.bonus_added), family::reload) { app.parentApi.bonus(c.id, 15) } })
                    }
                }
            }
        }
    }

    if (addChild) AddChildDialog(onDismiss = { addChild = false }) { name, year, avatar ->
        addChild = false
        act.run(onSuccess = family::reload) {
            val c = app.parentApi.addChild(name, year, avatar)
            nav.navigate(Routes.child(c.id))
        }
    }
    lockFor?.let { c ->
        LockDialog(c, onDismiss = { lockFor = null }, onUnlock = { deviceId ->
            lockFor = null
            act.run(onSuccess = family::reload) { app.parentApi.lock(c.id, 0, false, deviceId) }
        }) { minutes, full, deviceId ->
            lockFor = null
            act.run(app.getString(R.string.locked_now), family::reload) { app.parentApi.lock(c.id, minutes, full, deviceId) }
        }
    }
}

@Composable
private fun ChildCard(c: ChildSummary, onOpen: () -> Unit, onLock: () -> Unit, onBonus: () -> Unit) {
    val limit = c.today.limitMinutes?.plus(c.today.bonusMinutes)
    val offline = c.devices.isEmpty()
    val unhealthy = c.devices.any { d -> d.health?.let { !it.accessibility || !it.usageAccess } ?: false }
    SectionCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Card(onClick = onOpen, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Avatar(c.name, c.avatar)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(c.name, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            when {
                                c.locked -> Pill(stringResource(R.string.status_locked), MaterialTheme.colorScheme.error)
                                offline -> Pill(stringResource(R.string.status_no_device), MaterialTheme.colorScheme.outline)
                                unhealthy -> Pill(stringResource(R.string.status_protection_off), MaterialTheme.colorScheme.error)
                                else -> Pill(stringResource(R.string.status_protected), MaterialTheme.colorScheme.primary)
                            }
                            if (c.points > 0) Pill("★ ${c.points}", MaterialTheme.colorScheme.tertiary)
                        }
                    }
                }
            }
            UsageRing(c.today.usedMinutes, limit, size = 76.dp, stroke = 8.dp) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(minutesText(c.today.usedMinutes), style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        Text(
            if (limit == null) stringResource(R.string.no_daily_limit)
            else stringResource(R.string.used_of_limit, minutesText(c.today.usedMinutes), minutesText(limit)),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = onLock, modifier = Modifier.weight(1f)) {
                Icon(if (c.locked) Icons.Default.LockOpen else Icons.Default.Lock, null)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(if (c.locked) R.string.unlock else R.string.lock_now))
            }
            FilledTonalButton(onClick = onBonus, modifier = Modifier.weight(1f)) {
                Icon(Icons.Default.MoreTime, null)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.plus_15))
            }
        }
    }
}

@Composable
fun AddChildDialog(
    initialName: String = "", initialYear: Int? = null, initialAvatar: String = "star", title: Int = R.string.add_child,
    onDismiss: () -> Unit, onSave: (String, Int?, String) -> Unit,
) {
    var name by remember { mutableStateOf(initialName) }
    var year by remember { mutableStateOf(initialYear?.toString() ?: "") }
    var avatar by remember { mutableStateOf(initialAvatar) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(name, { name = it.take(60) }, label = { Text(stringResource(R.string.child_name)) }, singleLine = true)
                OutlinedTextField(year, { year = it.filter(Char::isDigit).take(4) }, label = { Text(stringResource(R.string.birth_year)) },
                    singleLine = true, keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number))
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AVATARS.forEach { (key, emoji) -> FilterChip(avatar == key, { avatar = key }, label = { Text(emoji) }) }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(name.trim(), year.toIntOrNull()?.takeIf { it in 1990..2100 }, avatar) },
                enabled = name.isNotBlank()) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun LockDialog(c: ChildSummary, onDismiss: () -> Unit, onUnlock: (String?) -> Unit, onLock: (Int, Boolean, String?) -> Unit) {
    var full by remember { mutableStateOf(true) }
    // null = all devices of the child
    var target by remember { mutableStateOf<String?>(null) }
    val now = System.currentTimeMillis() / 1000
    fun lockedDevice(d: DeviceInfo) = (d.lockUntil ?: 0) > now
    val targetLocked = if (target == null) c.lockedAll || (c.devices.isNotEmpty() && c.devices.all(::lockedDevice))
        else c.lockedAll || c.devices.firstOrNull { it.id == target }?.let(::lockedDevice) == true
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.lock_title, c.name)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (c.devices.size > 1) {
                    Text(stringResource(R.string.lock_which), style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(target == null, { target = null }, label = { Text(stringResource(R.string.lock_all_devices)) })
                        c.devices.forEach { d ->
                            FilterChip(target == d.id, { target = d.id },
                                label = { Text(d.name) },
                                leadingIcon = if (lockedDevice(d) || c.lockedAll) { { Icon(Icons.Default.Lock, null, Modifier.size(16.dp)) } } else null)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
                if (targetLocked || (target == null && c.locked)) {
                    Button(onClick = { onUnlock(target) }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.LockOpen, null); Spacer(Modifier.width(6.dp))
                        Text(if (target == null) stringResource(R.string.unlock)
                             else stringResource(R.string.unlock_device, c.devices.first { it.id == target }.name))
                    }
                    Spacer(Modifier.height(8.dp))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.lock_full_option), style = MaterialTheme.typography.titleSmall)
                        Text(stringResource(R.string.lock_full_desc), style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(full, { full = it })
                }
                Text(stringResource(R.string.lock_for), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
                listOf(30, 60, 120, 24 * 60).forEach { m ->
                    TextButton(onClick = { onLock(m, full, target) }, modifier = Modifier.fillMaxWidth()) {
                        Text(if (m == 24 * 60) stringResource(R.string.lock_until_tomorrow) else minutesText(m))
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
