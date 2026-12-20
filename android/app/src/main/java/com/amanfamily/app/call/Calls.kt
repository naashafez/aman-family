package com.amanfamily.app.call

import android.Manifest
import android.app.Notification
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import com.amanfamily.app.AmanApp
import com.amanfamily.app.BuildConfig
import com.amanfamily.app.R
import com.amanfamily.app.data.AmanJson
import com.amanfamily.app.data.Role
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.webrtc.VideoTrack
import java.util.concurrent.TimeUnit

enum class Phase { IDLE, OUTGOING, INCOMING, CONNECTING, ACTIVE, ENDED }

data class CallState(
    val phase: Phase = Phase.IDLE,
    val callId: String? = null,
    val peerName: String = "",
    val video: Boolean = false,
    val since: Long = 0,
    val reason: String = "",
    val muted: Boolean = false,
    val speaker: Boolean = false,
    val cameraOn: Boolean = true,
    val localVideo: VideoTrack? = null,
    val remoteVideo: VideoTrack? = null,
    /** "call", "listen" (the parent hears around the child) or "watch" (the parent sees the child's camera). */
    val mode: String = "call",
    /** True on the phone that asked (the parent's), false on the child's. */
    val outgoing: Boolean = false,
    /** Caller side: the other phone said it is ringing. */
    val ringing: Boolean = false,
    /** Caller side: how many of the other side's phones were connected when we called (-1 = not known yet). */
    val reach: Int = -1,
    /** Watching: which of the child's cameras the parent asked for. */
    val remoteBack: Boolean = true,
) {
    val oneWay: Boolean get() = mode != "call"
}

/**
 * Keeps one WebSocket to the server's call hub while the app is signed in (the child's phone keeps
 * it as long as protection runs), turns its messages into [state], and drives the [RtcEngine].
 */
@OptIn(ExperimentalCoroutinesApi::class)
object Calls {
    private const val TAG = "AmanCall"
    const val CHANNEL = "calls"
    private const val NOTIFICATION_ID = 7320  // must differ from LinkService (7301): a service notice cannot be cancelled

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    private val http = OkHttpClient.Builder().pingInterval(15, TimeUnit.SECONDS).readTimeout(0, TimeUnit.MILLISECONDS).build()
    private lateinit var app: AmanApp

    private val _state = MutableStateFlow(CallState())
    val state: StateFlow<CallState> = _state

    private var ws: WebSocket? = null
    private var ready = false
    private var rejected = false
    private var backoffMs = 2_000L
    private var reconnect: Job? = null
    private var ice = JsonArray(emptyList())
    private var engine: RtcEngine? = null
    private var pendingCall: JsonObject? = null
    private var ringtone: Ringtone? = null
    private var ringback: Job? = null
    private var lastPong = 0L
    private var netWatch = false

    // ----------------------------------------------------------- connection
    private fun token(): String? = when (app.prefs.role) {
        Role.PARENT -> app.prefs.parentToken
        Role.CHILD -> app.prefs.deviceToken
        Role.NONE -> null
    }

    /** Safe to call often: connects only when signed in and not connected yet. */
    fun ensureConnected(context: Context) {
        if (!::app.isInitialized) app = AmanApp.get(context)
        LinkService.start(context)
        watchNetwork()
        scope.launch {
            if (ws != null || token() == null) return@launch
            rejected = false
            open()
        }
    }

    /**
     * A new network (Wi-Fi <-> mobile data, or back from no signal) usually kills the open line without
     * telling us. Reconnect at once instead of waiting for the keep-alive to notice it.
     */
    private fun watchNetwork() {
        if (netWatch) return
        netWatch = true
        runCatching {
            app.getSystemService(android.net.ConnectivityManager::class.java).registerDefaultNetworkCallback(
                object : android.net.ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: android.net.Network) {
                        Heartbeat.awake(app, 15_000)
                        scope.launch { checkLine() }
                    }
                })
        }
    }

    /** Makes sure the line really works: a quick ping, and a fresh connection when no answer comes. */
    private suspend fun checkLine() {
        if (token() == null || rejected) return
        backoffMs = 2_000L
        val socket = ws
        if (socket == null) { reconnect?.cancel(); open(); return }
        val asked = System.currentTimeMillis()
        socket.send(msg("ping").toString())
        delay(5_000)
        if (socket === ws && lastPong < asked) {
            Log.i(TAG, "line silent, reconnecting")
            socket.cancel()  // onFailure -> lost() -> reconnect
        }
    }

    /** Called when the app comes to the front: anything stale is replaced before the parent or child acts. */
    fun wake(context: Context) {
        if (!::app.isInitialized) app = AmanApp.get(context)
        scope.launch { checkLine() }
    }

    /** For the heartbeat: connect if needed, check the line, and return once it answered (or was replaced). */
    suspend fun verify(context: Context) {
        if (!::app.isInitialized) app = AmanApp.get(context)
        LinkService.start(context)
        watchNetwork()
        scope.launch { rejected = false; checkLine() }.join()
        // a fresh connection takes a moment: wait for "ready" while the phone is held awake
        withTimeoutOrNull(10_000) { while (!ready && token() != null) delay(250) }
    }

    fun disconnect() = scope.launch {
        reconnect?.cancel()
        ws?.close(1000, null)
        ws = null; ready = false
    }

    private fun open() {
        val url = BuildConfig.API_URL.trimEnd('/').replaceFirst("http", "ws") + "/v1/calls/ws"
        ws = http.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val t = token() ?: return
                webSocket.send(buildJsonObject { put("t", "auth"); put("token", t) }.toString())
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                scope.launch { if (webSocket === ws) handle(text) }
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { lost(webSocket) }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { lost(webSocket) }
        })
    }

    private fun lost(socket: WebSocket) = scope.launch {
        if (socket !== ws) return@launch
        ws = null; ready = false
        // Without the hub the call cannot be set up; an active call keeps its direct media path.
        val p = _state.value.phase
        if (p == Phase.OUTGOING || p == Phase.INCOMING || p == Phase.CONNECTING) finish("network")
        if (rejected || token() == null) return@launch
        // The phone may be asleep: without this, the retry below would wait until the screen comes on.
        Heartbeat.awake(app, 45_000)
        reconnect?.cancel()
        reconnect = scope.launch {
            delay(backoffMs)
            backoffMs = (backoffMs * 2).coerceAtMost(20_000)
            if (ws == null && token() != null) open()
        }
    }

    private fun send(obj: JsonObject) { ws?.send(obj.toString()) }

    private fun msg(t: String, block: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit = {}) =
        buildJsonObject { put("t", t); block() }

    // ------------------------------------------------------------- messages
    private suspend fun handle(text: String) {
        val m = runCatching { AmanJson.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
        fun s(k: String) = m[k]?.jsonPrimitive?.contentOrNull
        val s = _state.value
        when (s("t")) {
            "ready" -> {
                ready = true; backoffMs = 2_000L; lastPong = System.currentTimeMillis()
                pendingCall?.let { send(it); pendingCall = null }
                scope.launch { com.amanfamily.app.chat.Chat.refreshUnread() }
                // Whatever was sent while the line was down (a lock, new rules, an alert) is fetched now.
                when (app.prefs.role) {
                    Role.CHILD -> scope.launch {
                        com.amanfamily.app.guard.DeviceSync.get(app).sync(force = true)
                        com.amanfamily.app.guard.GuardAccessibilityService.recheckNow()
                    }
                    Role.PARENT -> scope.launch { com.amanfamily.app.guard.SyncWorker.pollParentAlerts(app) }
                    Role.NONE -> Unit
                }
            }
            "pong" -> lastPong = System.currentTimeMillis()
            "chat" -> {
                val conv = s("conv") ?: return
                com.amanfamily.app.chat.Chat.onNotice(app, com.amanfamily.app.chat.Notice(conv,
                    m["seq"]?.jsonPrimitive?.longOrNull ?: 0, s("from").orEmpty(), s("sender").orEmpty(), s("deleted")))
            }
            "chat_receipt" -> s("conv")?.let { com.amanfamily.app.chat.Chat.onReceipt(it) }
            // A parent asks where the child is (child phone), or a new position arrived (parent phone).
            "update" -> scope.launch { com.amanfamily.app.update.Updater.auto(app, askedByParent = true) }
            "find" -> if (app.prefs.role == Role.CHILD) com.amanfamily.app.guard.FindPhone.start(app)
            "locate" -> scope.launch { com.amanfamily.app.location.Locator.share(app, "request") }
            // The parent changed something (lock, rules, extra time): apply it now, not at the next sync.
            "sync" -> scope.launch {
                com.amanfamily.app.guard.DeviceSync.get(app).sync(force = true)
                com.amanfamily.app.guard.GuardAccessibilityService.recheckNow()
            }
            // Something happened that the parents should know about (SOS, lock attempt, battery...).
            "alert" -> scope.launch { com.amanfamily.app.guard.SyncWorker.pollParentAlerts(app) }
            "location" -> s("child")?.let { com.amanfamily.app.location.FamilyLocation.onNotice(it) }
            "calling" -> if (s.phase == Phase.OUTGOING) {
                ice = m["ice"] as? JsonArray ?: ice
                val reach = m["reach"]?.jsonPrimitive?.intOrNull ?: -1
                _state.update { it.copy(callId = s("call"), reach = reach) }
            }
            "ringing" -> if (s.phase == Phase.OUTGOING && s.callId == s("call")) _state.update { it.copy(ringing = true) }
            "ring" -> {
                val id = s("call") ?: return
                if (s.phase != Phase.IDLE && s.phase != Phase.ENDED) {
                    if (s.callId != id) send(msg("decline") { put("call", id) })
                    return
                }
                ice = m["ice"] as? JsonArray ?: ice
                val from = m["from"]?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull ?: ""
                val video = m["video"]?.jsonPrimitive?.booleanOrNull == true
                val mode = s("mode")?.takeIf { it == "listen" || it == "watch" } ?: "call"
                _state.value = CallState(Phase.INCOMING, id, from, video, mode = mode)
                send(msg("ringing") { put("call", id) })  // the caller sees "Ringing…"
                startRinging()
                showIncoming(from, video, mode)
            }
            "accepted" -> if (s.phase == Phase.OUTGOING && s.callId == s("call")) {
                stopRinging()
                _state.update { it.copy(phase = Phase.CONNECTING) }
                startEngine(s.video)
                runCatching { engine?.makeOffer() }.onFailure { hangup("failed") }
            }
            "signal" -> if (s.callId == s("call")) {
                val data = m["data"] as? JsonObject ?: return
                // The watching parent picks the front or back camera of this phone.
                data["camera"]?.jsonPrimitive?.contentOrNull?.let { cam ->
                    if (s.mode == "watch" && !s.outgoing) runCatching { engine?.useCamera(cam == "back") }
                    return
                }
                runCatching { engine?.onSignal(data) }.onFailure { Log.w(TAG, "signal", it) }
            }
            "ended" -> if (s.callId == s("call")) finish(s("reason") ?: "hangup")
            "error" -> {
                val code = s("code") ?: "error"
                if (code == "unauthorized") { rejected = true; ws?.close(1000, null); return }
                if (s.phase == Phase.OUTGOING) finish(code)
            }
        }
    }

    // -------------------------------------------------------------- actions
    /** [to] is a child id (parent calling) or "parents" (child calling). */
    fun call(context: Context, to: String, name: String, video: Boolean, mode: String = "call") {
        ensureConnected(context)
        // The call screen opens at once: switch to "calling" before it draws, so it never sees an idle state and closes.
        val cur = _state.value
        android.util.Log.i("AmanCall", "call to=$to mode=$mode phase=${cur.phase} ready=$ready")
        if (cur.phase != Phase.IDLE && cur.phase != Phase.ENDED) return
        val v = video || mode == "watch"
        // Listening starts with our microphone off so the child's surroundings are heard, not us.
        if (!_state.compareAndSet(cur, CallState(Phase.OUTGOING, null, name, v, speaker = mode != "call" || v, mode = mode,
                outgoing = true, muted = mode == "listen", cameraOn = mode == "call"))) return
        scope.launch {
            CallService.start(app, v && mode == "call")
            startRingback()
            val m = msg("call") { put("to", to); put("video", v); put("mode", mode) }
            if (ready) send(m) else pendingCall = m
            scope.launch {  // give up if the hub never answers
                delay(15_000)
                if (_state.value.phase == Phase.OUTGOING && _state.value.callId == null) finish("network")
            }
        }
    }

    fun accept() = scope.launch {
        val s = _state.value
        if (s.phase != Phase.INCOMING) return@launch
        stopRinging()
        cancelNotification()
        // Listening: the child's phone stays quiet (earpiece), it only sends its microphone.
        _state.update { it.copy(phase = Phase.CONNECTING, speaker = s.video && s.mode != "listen") }
        CallService.start(app, s.video)
        startEngine(s.video)
        send(msg("accept") { put("call", s.callId) })
    }

    fun decline() = scope.launch {
        val s = _state.value
        if (s.phase != Phase.INCOMING) return@launch
        send(msg("decline") { put("call", s.callId) })
        finish("declined_by_me")
    }

    fun hangup(reason: String = "hangup_by_me") = scope.launch {
        val s = _state.value
        if (s.phase == Phase.IDLE || s.phase == Phase.ENDED) return@launch
        s.callId?.let { id -> send(msg("hangup") { put("call", id) }) }
        pendingCall = null
        finish(reason)
    }

    fun toggleMute() = scope.launch {
        val m = !_state.value.muted
        engine?.setMuted(m); _state.update { it.copy(muted = m) }
    }

    fun toggleSpeaker() = scope.launch {
        val v = !_state.value.speaker
        engine?.setSpeaker(v); _state.update { it.copy(speaker = v) }
    }

    fun toggleCamera() = scope.launch {
        val v = !_state.value.cameraOn
        engine?.setCameraOn(v); _state.update { it.copy(cameraOn = v) }
    }

    fun switchCamera() = scope.launch { engine?.switchCamera() }

    /** Parent watching the child's camera: ask the child's phone for its front or back camera. */
    fun remoteCamera(back: Boolean) = scope.launch {
        val s = _state.value
        val id = s.callId ?: return@launch
        if (s.mode != "watch" || !s.outgoing) return@launch
        send(msg("signal") { put("call", id); put("data", buildJsonObject { put("camera", if (back) "back" else "front") }) })
        _state.update { it.copy(remoteBack = back) }
    }

    private fun startEngine(video: Boolean) {
        engine?.close()
        val s = _state.value
        val sendVideo = when (s.mode) { "watch" -> !s.outgoing; "listen" -> false; else -> video }
        val e = RtcEngine(app, ice, video, sendVideo = sendVideo, backCamera = s.mode == "watch" && !s.outgoing,
            sendSignal = { data -> scope.launch { _state.value.callId?.let { id -> send(msg("signal") { put("call", id); put("data", data) }) } } },
            onConnected = { scope.launch { if (_state.value.phase == Phase.CONNECTING) _state.update { it.copy(phase = Phase.ACTIVE, since = System.currentTimeMillis()) } } },
            onFailed = { hangup("failed") },
            onRemoteVideo = { track -> scope.launch { _state.update { it.copy(remoteVideo = track) } } },
        )
        engine = e
        if (s.muted) e.setMuted(true)
        if (s.mode == "listen" && !s.outgoing) e.setSpeaker(false)
        _state.update { it.copy(localVideo = e.localVideo) }
    }

    private fun finish(reason: String) {
        stopRinging()
        cancelNotification()
        engine?.close(); engine = null
        CallService.stop(app)
        val id = _state.value.callId
        _state.update { it.copy(phase = Phase.ENDED, reason = reason, localVideo = null, remoteVideo = null) }
        scope.launch {
            delay(2_000)
            if (_state.value.phase == Phase.ENDED && _state.value.callId == id) _state.value = CallState()
        }
    }

    // ------------------------------------------------------- ringing & UI
    private fun startRinging() {
        runCatching {
            val uri = RingtoneManager.getActualDefaultRingtoneUri(app, RingtoneManager.TYPE_RINGTONE)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            ringtone = RingtoneManager.getRingtone(app, uri)?.apply {
                audioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE).build()
                if (Build.VERSION.SDK_INT >= 28) isLooping = true
                play()
            }
        }
        runCatching {
            app.getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 800, 800), 0))
        }
    }

    private fun startRingback() {
        ringback?.cancel()
        ringback = scope.launch {
            val tone = runCatching { ToneGenerator(AudioManager.STREAM_VOICE_CALL, 60) }.getOrNull() ?: return@launch
            try {
                while (isActive && _state.value.phase == Phase.OUTGOING) {
                    tone.startTone(ToneGenerator.TONE_SUP_RINGTONE, 1_200)
                    delay(4_000)
                }
            } finally { tone.release() }
        }
    }

    private fun stopRinging() {
        ringback?.cancel(); ringback = null
        runCatching { ringtone?.stop() }; ringtone = null
        runCatching { app.getSystemService(Vibrator::class.java)?.cancel() }
    }

    fun createChannel(context: Context) {
        val ch = NotificationChannel(CHANNEL, context.getString(R.string.channel_calls), NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(null, null)  // the ringtone is played while the call rings
        }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
    }

    private fun showIncoming(from: String, video: Boolean, mode: String = "call") {
        val open = Intent(app, CallActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val full = PendingIntent.getActivity(app, 1, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val answer = PendingIntent.getActivity(app, 2, Intent(open).setAction(CallActivity.ACTION_ACCEPT),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val decline = PendingIntent.getBroadcast(app, 3, Intent(app, CallActionReceiver::class.java).setAction(CallActionReceiver.DECLINE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val caller = Person.Builder().setName(from.ifBlank { app.getString(R.string.app_name) }).setImportant(true).build()
        val n = NotificationCompat.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle(from)
            .setContentText(app.getString(when (mode) {
                "listen" -> R.string.ask_listen_incoming
                "watch" -> R.string.ask_watch_incoming
                else -> if (video) R.string.call_incoming_video else R.string.call_incoming
            }))
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setOngoing(true)
            .setFullScreenIntent(full, true)
            .setContentIntent(full)
            .setStyle(NotificationCompat.CallStyle.forIncomingCall(caller, decline, answer))
            .build()
        n.flags = n.flags or Notification.FLAG_INSISTENT
        val canNotify = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (canNotify) runCatching { NotificationManagerCompat.from(app).notify(NOTIFICATION_ID, n) }
        // The child's phone may open the call screen directly (its protection service runs in the background).
        runCatching { app.startActivity(open) }
    }

    private fun cancelNotification() { runCatching { NotificationManagerCompat.from(app).cancel(NOTIFICATION_ID) } }
}
