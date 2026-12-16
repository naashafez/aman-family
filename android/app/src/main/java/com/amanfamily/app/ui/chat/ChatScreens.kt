package com.amanfamily.app.ui.chat

import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.runtime.collectAsState
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Done
import com.amanfamily.app.chat.Receipt
import com.amanfamily.app.chat.tickOf
import com.amanfamily.app.chat.Tick
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.FamilyRestroom
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Call
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.ChildCare
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material3.Badge
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.amanfamily.app.R
import com.amanfamily.app.chat.Chat
import com.amanfamily.app.chat.ChatFileRef
import com.amanfamily.app.chat.ChatMsg
import com.amanfamily.app.chat.Opened
import com.amanfamily.app.ui.AmanScaffold
import com.amanfamily.app.ui.ConfirmDialog
import com.amanfamily.app.ui.EmptyState
import com.amanfamily.app.ui.ErrorState
import com.amanfamily.app.ui.Loading
import com.amanfamily.app.ui.errorText
import com.amanfamily.app.ui.rememberRemote
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.text.DateFormat
import java.util.Date

/** The conversations this person takes part in: the family group and one per child. */
@Composable
fun ChatListScreen(nav: NavHostController, isChild: Boolean) {
    val convs = rememberRemote(pollMs = 30_000) { Chat.conversations() }
    LaunchedEffect(Unit) { Chat.notices.collect { convs.reload() } }
    AmanScaffold(title = stringResource(R.string.chat_title), onBack = { nav.popBackStack() }) { mod ->
        val data = convs.data
        when {
            data != null -> LazyColumn(mod.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item { E2eNote() }
                items(data.conversations, key = { it.id }) { c ->
                    val family = c.id == "family"
                    val title = when {
                        family -> stringResource(R.string.chat_family)
                        isChild -> stringResource(R.string.chat_with_parents)
                        else -> c.title
                    }
                    val sub = if (family) stringResource(R.string.chat_family_sub) else stringResource(R.string.chat_with_sub, c.title)
                    Card(Modifier.fillMaxWidth().clickable { nav.navigate(chatRoute(c.id)) }.semantics { contentDescription = "chat-conv-${c.id}" },
                        shape = MaterialTheme.shapes.large,
                        colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (family || isChild) Box(Modifier.size(48.dp).clip(CircleShape).background(com.amanfamily.app.ui.BrandGradient),
                                contentAlignment = Alignment.Center) {
                                Icon(if (family) Icons.Default.Groups else Icons.Default.FamilyRestroom, null, tint = Color.White)
                            }
                            else com.amanfamily.app.ui.ChildPhoto(c.id.removePrefix("child:"), c.photo, c.title, c.avatar.ifEmpty { "star" }, 48.dp)
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                Text(title, style = MaterialTheme.typography.titleMedium)
                                Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (c.unread > 0) Badge { Text("${c.unread}") }
                        }
                    }
                }
            }
            convs.error != null -> ErrorState(errorText(convs.error!!), { convs.reload() }, mod)
            else -> Loading(mod)
        }
    }
}

fun chatRoute(conv: String) = "chat/" + Uri.encode(conv)

@Composable
private fun E2eNote() {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.Lock, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.size(6.dp))
        Text(stringResource(R.string.chat_e2e), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatScreen(nav: NavHostController, conv: String, isChild: Boolean, isParent: Boolean) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    val msgs = remember { mutableStateListOf<ChatMsg>() }
    val opened = remember { mutableStateMapOf<String, Opened>() }
    var error by remember { mutableStateOf<Throwable?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var toDelete by remember { mutableStateOf<ChatMsg?>(null) }
    var info by remember { mutableStateOf<ChatMsg?>(null) }
    var camMenu by remember { mutableStateOf(false) }
    var scheduling by remember { mutableStateOf(false) }
    var showScheduled by remember { mutableStateOf(false) }
    val waiting = remember { mutableStateListOf<Pair<com.amanfamily.app.chat.ScheduledMsg, Opened>>() }
    suspend fun loadScheduled() {
        if (!isParent) return
        runCatching { Chat.scheduled(conv) }.onSuccess { waiting.clear(); waiting.addAll(it) }
    }
    val allReceipts by Chat.receipts.collectAsState()
    val receipts = allReceipts[conv].orEmpty()
    val list = rememberLazyListState()
    val lock = remember { Mutex() }
    val title = when {
        conv == "family" -> stringResource(R.string.chat_family)
        isChild -> stringResource(R.string.chat_with_parents)
        else -> produceState("", conv) { value = runCatching { Chat.conversations().conversations.first { it.id == conv }.title }.getOrDefault("") }.value
    }

    suspend fun refresh() = lock.withLock {
        runCatching {
            val after = msgs.lastOrNull()?.seq ?: 0
            val fresh = Chat.messages(conv, after = after)
            val have = msgs.map { it.id }.toSet()
            for (m in fresh) if (m.id !in have) { msgs.add(m); opened[m.id] = Chat.open(m) }
            loaded = true; error = null
            msgs.lastOrNull()?.let { Chat.markRead(conv, it.seq) }
        }.onFailure { if (!loaded) error = it }
    }

    DisposableEffect(conv) {
        Chat.activeConv = conv
        Chat.cancelNotification(ctx, conv)
        onDispose { if (Chat.activeConv == conv) Chat.activeConv = null }
    }
    // Publish this phone's key first so messages sent from now on can be opened here.
    LaunchedEffect(conv) { runCatching { Chat.ensureKey() }; refresh(); loadScheduled() }
    LaunchedEffect(conv) {
        Chat.notices.collect { n ->
            if (n.conv != conv) return@collect
            n.deleted?.let { id ->
                val i = msgs.indexOfFirst { it.id == id }
                if (i >= 0) { msgs[i] = msgs[i].copy(deleted = true); opened[id] = Opened(Opened.State.DELETED) }
            }
            refresh()
            loadScheduled()
        }
    }
    LaunchedEffect(conv) { while (true) { kotlinx.coroutines.delay(20_000); refresh() } }  // safety net without live notices
    LaunchedEffect(msgs.size) { if (msgs.isNotEmpty()) list.animateScrollToItem(msgs.size - 1) }

    val pending = remember { mutableStateListOf<Uri>() }
    fun sendNow(uris: List<Uri> = emptyList()) {
        val body = text.trim()
        if (body.isEmpty() && uris.isEmpty()) return
        sending = true
        scope.launch {
            runCatching {
                val out = uris.map { Chat.describe(ctx, it) }
                if (out.any { it.size > Chat.MAX_FILE }) { Toast.makeText(ctx, R.string.chat_too_large, Toast.LENGTH_LONG).show(); return@runCatching }
                Chat.send(ctx, conv, body, out)
                text = ""
                refresh()
            }.onFailure { snack.showSnackbar(errorTextPlain(ctx, it)) }
            sending = false
            pending.clear()
        }
    }
    val pickMedia = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { uris ->
        if (uris.isNotEmpty()) sendNow(uris)
    }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) sendNow(uris.take(10))
    }
    // Camera: take a photo or record a video right here and send it, like a messenger.
    var shot by remember { mutableStateOf<Uri?>(null) }
    val takePhoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val u = shot; if (ok && u != null) sendNow(listOf(u))
    }
    val takeVideo = rememberLauncherForActivityResult(ActivityResultContracts.CaptureVideo()) { ok ->
        val u = shot; if (ok && u != null) sendNow(listOf(u))
    }
    var camVideo by remember { mutableStateOf(false) }
    fun launchCamera(video: Boolean) {
        val dir = java.io.File(ctx.cacheDir, "chat").apply { mkdirs() }
        val f = java.io.File(dir, "camera-" + System.currentTimeMillis() + if (video) ".mp4" else ".jpg")
        val u = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
        shot = u
        runCatching { if (video) takeVideo.launch(u) else takePhoto.launch(u) }
            .onFailure { Toast.makeText(ctx, R.string.err_unknown, Toast.LENGTH_SHORT).show() }
    }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) launchCamera(camVideo)
    }
    fun camera(video: Boolean) {
        camVideo = video
        if (androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.CAMERA) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED) launchCamera(video)
        else cameraPermission.launch(android.Manifest.permission.CAMERA)
    }

    // Like a messenger: call the other side straight from the conversation.
    val callTarget: Pair<String, String>? = when {
        isChild -> "parents" to stringResource(R.string.call_my_parents)
        conv.startsWith("child:") && title.isNotEmpty() -> conv.removePrefix("child:") to title
        else -> null
    }
    AmanScaffold(title = title, onBack = { nav.popBackStack() }, snackbar = snack, actions = {
        callTarget?.let { (id, name) ->
            IconButton(onClick = { com.amanfamily.app.call.CallActivity.start(ctx, id, name, false) },
                modifier = Modifier.semantics { contentDescription = "chat-call" }) {
                Icon(Icons.Default.Call, stringResource(R.string.call_voice), tint = MaterialTheme.colorScheme.primary)
            }
            IconButton(onClick = { com.amanfamily.app.call.CallActivity.start(ctx, id, name, true) },
                modifier = Modifier.semantics { contentDescription = "chat-video" }) {
                Icon(Icons.Default.Videocam, stringResource(R.string.call_video), tint = MaterialTheme.colorScheme.primary)
            }
        }
    }) { mod ->
        Column(mod.fillMaxSize().imePadding()) {
            if (waiting.isNotEmpty()) androidx.compose.material3.Surface(onClick = { showScheduled = true },
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "chat-scheduled" }) {
                Text("⏰ " + stringResource(R.string.chat_scheduled_n, waiting.size), Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    style = MaterialTheme.typography.labelLarge)
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    error != null -> ErrorState(errorText(error!!), { scope.launch { refresh() } })
                    !loaded -> Loading()
                    else -> LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp).semantics { contentDescription = "chat-list" },
                        state = list, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        item { E2eNote() }
                        if (msgs.isEmpty()) item { EmptyState(Icons.Default.Groups, stringResource(R.string.chat_empty)) }
                        items(msgs, key = { it.id }) { m ->
                            val o = opened[m.id] ?: Opened(Opened.State.BROKEN)
                            val mine = m.sender == Chat.me
                            Bubble(m, o, mine, if (mine && !m.deleted) tickOf(m.seq, m.sender, receipts) else null,
                                onLongPress = { if (!m.deleted && (mine || isParent)) info = m })
                        }
                    }
                }
            }
            if (sending) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.size(8.dp))
                Text(stringResource(R.string.chat_sending), style = MaterialTheme.typography.bodySmall)
            }
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box {
                    IconButton(onClick = { menu = true }, enabled = !sending) { Icon(Icons.Default.AttachFile, stringResource(R.string.chat_attach)) }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.chat_attach_media)) }, onClick = {
                            menu = false
                            pickMedia.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                        })
                        DropdownMenuItem(text = { Text(stringResource(R.string.chat_attach_file)) }, onClick = {
                            menu = false
                            pickFile.launch(arrayOf("*/*"))
                        })
                        if (isParent) DropdownMenuItem(text = { Text("⏰ " + stringResource(R.string.chat_schedule)) }, onClick = {
                            menu = false
                            scheduling = true
                        })
                    }
                }
                Box {
                    IconButton(onClick = { camMenu = true }, enabled = !sending,
                        modifier = Modifier.semantics { contentDescription = "chat-camera" }) {
                        Icon(Icons.Default.PhotoCamera, stringResource(R.string.chat_camera))
                    }
                    DropdownMenu(camMenu, { camMenu = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.chat_camera_photo)) }, onClick = { camMenu = false; camera(false) })
                        DropdownMenuItem(text = { Text(stringResource(R.string.chat_camera_video)) }, onClick = { camMenu = false; camera(true) })
                    }
                }
                OutlinedTextField(text, { if (it.length <= 4000) text = it }, Modifier.weight(1f).semantics { contentDescription = "chat-input" },
                    placeholder = { Text(stringResource(R.string.chat_placeholder)) }, maxLines = 5, shape = RoundedCornerShape(24.dp))
                IconButton(onClick = { sendNow() }, enabled = !sending && text.isNotBlank(),
                    modifier = Modifier.semantics { contentDescription = "chat-send" }) {
                    Icon(Icons.AutoMirrored.Filled.Send, stringResource(R.string.send), tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }

    val scheduledOk = stringResource(R.string.chat_scheduled_ok)
    if (scheduling) ScheduleDialog(text, onDismiss = { scheduling = false }) { body, at ->
        scheduling = false
        scope.launch {
            runCatching { Chat.schedule(conv, body, at) }
                .onSuccess { if (body == text.trim()) text = ""; loadScheduled(); snack.showSnackbar(scheduledOk) }
                .onFailure { snack.showSnackbar(errorTextPlain(ctx, it)) }
        }
    }
    if (showScheduled) androidx.compose.material3.AlertDialog(
        onDismissRequest = { showScheduled = false },
        title = { Text(stringResource(R.string.chat_scheduled_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                if (waiting.isEmpty()) Text(stringResource(R.string.chat_empty))
                waiting.forEach { (s, o) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(s.sendAt * 1000)),
                                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            Text(if (o.state == Opened.State.OK) o.text else stringResource(R.string.chat_unreadable),
                                style = MaterialTheme.typography.bodyMedium)
                        }
                        androidx.compose.material3.TextButton(onClick = {
                            scope.launch { runCatching { Chat.unschedule(s.id) }; loadScheduled() }
                        }) { Text(stringResource(R.string.cancel), color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = { showScheduled = false }) { Text(stringResource(R.string.ok)) } },
    )
    info?.let { m ->
        MessageInfo(m, receipts, onDelete = { info = null; toDelete = m }, onDismiss = { info = null })
    }
    toDelete?.let { m ->
        ConfirmDialog(stringResource(R.string.chat_delete), stringResource(R.string.chat_delete_q), stringResource(R.string.delete), onConfirm = {
            toDelete = null
            scope.launch {
                runCatching { Chat.delete(m.id) }.onSuccess {
                    val i = msgs.indexOfFirst { it.id == m.id }
                    if (i >= 0) { msgs[i] = msgs[i].copy(deleted = true); opened[m.id] = Opened(Opened.State.DELETED) }
                }.onFailure { snack.showSnackbar(errorTextPlain(ctx, it)) }
            }
        }, onDismiss = { toDelete = null }, danger = true)
    }
}

private fun errorTextPlain(ctx: android.content.Context, e: Throwable): String = when ((e as? com.amanfamily.app.data.ApiException)?.code) {
    "too_large" -> ctx.getString(R.string.chat_too_large)
    "network" -> ctx.getString(R.string.err_network)
    else -> ctx.getString(R.string.err_unknown)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Bubble(m: ChatMsg, o: Opened, mine: Boolean, tick: Tick?, onLongPress: () -> Unit) {
    val color = if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface
    // a small "tail" corner on the sender's side, like modern messengers
    val shape = if (mine) RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp) else RoundedCornerShape(20.dp, 20.dp, 20.dp, 6.dp)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
        Column(
            Modifier.widthIn(max = 300.dp).clip(shape).background(color)
                .combinedClickable(onClick = {}, onLongClick = onLongPress)
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .semantics { contentDescription = "chat-msg-${o.state.name.lowercase()}" },
        ) {
            if (!mine) Text(m.senderName, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            when (o.state) {
                Opened.State.OK -> {
                    if (o.text.isNotEmpty()) Text(o.text, style = MaterialTheme.typography.bodyLarge)
                    o.files.forEach { Attachment(it) }
                }
                Opened.State.DELETED -> Text(stringResource(R.string.chat_deleted), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Opened.State.UNREADABLE -> Text(stringResource(R.string.chat_unreadable), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Opened.State.BROKEN -> Text(stringResource(R.string.chat_broken), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(Modifier.align(Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                Text(DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(m.created * 1000)),
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                tick?.let { Spacer(Modifier.size(4.dp)); TickIcon(it) }
            }
        }
    }
}

private val ReadGreen = androidx.compose.ui.graphics.Color(0xFF16A34A)

@Composable
private fun TickIcon(t: Tick, size: androidx.compose.ui.unit.Dp = 16.dp) {
    Icon(if (t == Tick.SENT) Icons.Default.Done else Icons.Default.DoneAll,
        stringResource(when (t) { Tick.SENT -> R.string.chat_tick_sent; Tick.DELIVERED -> R.string.chat_tick_delivered; Tick.READ -> R.string.chat_tick_read }),
        Modifier.size(size).semantics { contentDescription = "tick-" + t.name.lowercase() },
        tint = if (t == Tick.READ) ReadGreen else MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Who has this message and who has read it, like a messenger's "message info". */
@Composable
private fun MessageInfo(m: ChatMsg, receipts: List<Receipt>, onDelete: () -> Unit, onDismiss: () -> Unit) {
    val others = receipts.filter { it.member != m.sender }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.chat_info)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (others.isEmpty()) Text(stringResource(R.string.chat_info_none), style = MaterialTheme.typography.bodyMedium)
                others.forEach { r ->
                    val t = when { r.read >= m.seq -> Tick.READ; r.delivered >= m.seq -> Tick.DELIVERED; else -> Tick.SENT }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics { contentDescription = "receipt-${r.name}" }) {
                        TickIcon(t, 20.dp)
                        Spacer(Modifier.size(10.dp))
                        Column {
                            Text(r.name.ifBlank { "—" }, style = MaterialTheme.typography.titleSmall)
                            Text(stringResource(when (t) { Tick.READ -> R.string.chat_tick_read; Tick.DELIVERED -> R.string.chat_tick_delivered; Tick.SENT -> R.string.chat_tick_waiting }),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (t == Tick.READ) ReadGreen else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text(stringResource(R.string.ok)) } },
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = onDelete) {
                Text(stringResource(R.string.chat_delete), color = MaterialTheme.colorScheme.error)
            }
        },
    )
}

private val thumbLock = Mutex()

@Composable
private fun Attachment(f: ChatFileRef) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val image = f.mime.startsWith("image/")
    val bitmap by produceState<android.graphics.Bitmap?>(null, f.id) {
        if (image) value = thumbLock.withLock {
            runCatching {
                val bytes = Chat.fileBytes(f)
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 900) sample *= 2
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            }.getOrNull()
        }
    }
    fun openIt() = scope.launch {
        runCatching {
            val uri = Chat.shareUri(ctx, f)
            ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, f.mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure {
            Toast.makeText(ctx, if (it is ActivityNotFoundException) R.string.chat_no_app else R.string.chat_broken, Toast.LENGTH_LONG).show()
        }
    }
    val b = bitmap
    if (image && b != null) {
        Image(b.asImageBitmap(), f.name, Modifier.padding(top = 4.dp).heightIn(max = 260.dp).clip(RoundedCornerShape(10.dp))
            .clickable { openIt() }.semantics { contentDescription = "chat-image" }, contentScale = ContentScale.Fit)
    } else {
        val video = f.mime.startsWith("video/")
        Row(Modifier.padding(top = 4.dp).clip(RoundedCornerShape(10.dp)).clickable { openIt() }.padding(4.dp)
            .semantics { contentDescription = "chat-file" }, verticalAlignment = Alignment.CenterVertically) {
            if (image) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            else Icon(if (video) Icons.Default.PlayCircle else Icons.Default.Description, null, Modifier.size(32.dp),
                tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.size(8.dp))
            Column {
                Text(f.name.ifBlank { stringResource(if (video) R.string.chat_video else R.string.chat_file) },
                    style = MaterialTheme.typography.bodyMedium, maxLines = 2, textAlign = TextAlign.Start)
                Text(sizeText(f.size), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun sizeText(n: Long): String = when {
    n >= 1024 * 1024 -> "%.1f MB".format(n / 1024.0 / 1024.0)
    n >= 1024 -> "${n / 1024} KB"
    else -> "$n B"
}

/** Write a reminder and pick the day and time it is sent. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun ScheduleDialog(initial: String, onDismiss: () -> Unit, onSchedule: (String, Long) -> Unit) {
    var body by remember { mutableStateOf(initial.trim()) }
    val start = remember { java.time.LocalDateTime.now().plusHours(1).withMinute(0).withSecond(0).withNano(0) }
    var date by remember { mutableStateOf(start.toLocalDate()) }
    var time by remember { mutableStateOf("%02d:%02d".format(start.hour, start.minute)) }
    var pickDate by remember { mutableStateOf(false) }
    val at = remember(date, time) {
        val (hh, mm) = time.split(":").map { it.toInt() }
        date.atTime(hh, mm).atZone(java.time.ZoneId.systemDefault()).toEpochSecond()
    }
    val future = at > System.currentTimeMillis() / 1000 + 30
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.chat_schedule)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.chat_schedule_hint), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(body, { if (it.length <= 4000) body = it }, Modifier.fillMaxWidth().semantics { contentDescription = "schedule-text" },
                    placeholder = { Text(stringResource(R.string.chat_placeholder)) }, minLines = 2, maxLines = 5)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    androidx.compose.material3.OutlinedButton(onClick = { pickDate = true }, modifier = Modifier.weight(1f)) {
                        Text(date.format(java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM)))
                    }
                    com.amanfamily.app.ui.TimeField(stringResource(R.string.chat_schedule_time), time, { time = it }, Modifier.weight(1f))
                }
                if (!future) Text(stringResource(R.string.chat_schedule_past), color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = { onSchedule(body.trim(), at) }, enabled = body.isNotBlank() && future,
                modifier = Modifier.semantics { contentDescription = "schedule-ok" }) { Text(stringResource(R.string.chat_schedule_ok)) }
        },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
    if (pickDate) {
        val state = androidx.compose.material3.rememberDatePickerState(
            initialSelectedDateMillis = date.atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli())
        androidx.compose.material3.DatePickerDialog(onDismissRequest = { pickDate = false }, confirmButton = {
            androidx.compose.material3.TextButton(onClick = {
                state.selectedDateMillis?.let { date = java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneOffset.UTC).toLocalDate() }
                pickDate = false
            }) { Text(stringResource(R.string.ok)) }
        }) { androidx.compose.material3.DatePicker(state) }
    }
}
