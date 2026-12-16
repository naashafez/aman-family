package com.amanfamily.app.call

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.amanfamily.app.R
import com.amanfamily.app.ui.AmanTheme
import com.amanfamily.app.ui.LocaleHelper
import kotlinx.coroutines.delay
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack

/** Full-screen call UI for incoming, outgoing and active calls. The call itself lives in [Calls]. */
class CallActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(LocaleHelper.wrap(newBase))

    private var afterPermission: (() -> Unit)? = null
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        val next = afterPermission
        afterPermission = null
        if (granted[Manifest.permission.RECORD_AUDIO] == true || has(Manifest.permission.RECORD_AUDIO)) next?.invoke()
        else { if (Calls.state.value.phase == Phase.INCOMING) Calls.decline(); finish() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true) } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        handle(intent)
        setContent { AmanTheme { CallScreen() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    private fun handle(i: Intent) {
        val to = i.getStringExtra(EXTRA_TO)
        if (to != null) {
            i.removeExtra(EXTRA_TO)
            val video = i.getBooleanExtra(EXTRA_VIDEO, false)
            val mode = i.getStringExtra(EXTRA_MODE) ?: "call"
            // Asking to listen or watch needs only our microphone (to speak to the child if needed).
            withPermissions(video && mode == "call") { Calls.call(this, to, i.getStringExtra(EXTRA_NAME).orEmpty(), video, mode) }
        } else if (i.action == ACTION_ACCEPT) {
            i.action = null
            accept()
        } else if (Calls.state.value.phase == Phase.IDLE) {
            finish()
        }
    }

    private fun accept() = withPermissions(Calls.state.value.video) { Calls.accept() }

    private fun has(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun withPermissions(video: Boolean, then: () -> Unit) {
        val need = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (video) add(Manifest.permission.CAMERA)
        }.filterNot(::has)
        if (need.isEmpty()) then() else { afterPermission = then; permissions.launch(need.toTypedArray()) }
    }

    @Composable
    private fun CallScreen() {
        val s by Calls.state.collectAsState()
        LaunchedEffect(s.phase) { if (s.phase == Phase.IDLE) finish() }
        var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
        LaunchedEffect(s.phase) { while (s.phase == Phase.ACTIVE) { now = System.currentTimeMillis(); delay(1_000) } }
        val showVideo = s.video && (s.phase == Phase.ACTIVE || s.phase == Phase.CONNECTING)
        Box(Modifier.fillMaxSize().background(Color(0xFF0E1A1F))) {
            if (showVideo) s.remoteVideo?.let { VideoView(it, Modifier.fillMaxSize(), mirror = false, overlay = false) }
            Column(Modifier.fillMaxSize().systemBarsPadding().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Spacer(Modifier.height(48.dp))
                if (!showVideo || s.remoteVideo == null) {
                    Box(Modifier.size(112.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
                        contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Person, null, Modifier.size(64.dp), tint = Color.White)
                    }
                    Spacer(Modifier.height(20.dp))
                }
                Text(s.peerName, style = MaterialTheme.typography.headlineMedium, color = Color.White, textAlign = TextAlign.Center)
                Spacer(Modifier.height(8.dp))
                Text(statusText(s, now), style = MaterialTheme.typography.titleMedium, color = Color.White.copy(alpha = 0.8f),
                    modifier = Modifier.semantics { contentDescription = "call-status-${s.phase.name.lowercase()}" })
                if (s.oneWay && s.phase != Phase.ENDED) {
                    // Say plainly what is shared, on both phones, for the whole time it is shared.
                    Spacer(Modifier.height(16.dp))
                    val text = when {
                        s.phase == Phase.INCOMING -> if (s.mode == "listen") R.string.ask_listen_consent else R.string.ask_watch_consent
                        s.outgoing -> if (s.mode == "listen") R.string.listening_to else R.string.watching
                        else -> if (s.mode == "listen") R.string.parent_listening else R.string.parent_watching
                    }
                    Text(stringResource(text, s.peerName), color = Color.White, textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.clip(RoundedCornerShape(16.dp)).background(Color.White.copy(alpha = 0.14f)).padding(14.dp)
                            .semantics { contentDescription = "share-notice" })
                }
                Spacer(Modifier.weight(1f))
                when (s.phase) {
                    Phase.INCOMING -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        RoundButton(Icons.Default.CallEnd, stringResource(R.string.call_decline), Color(0xFFD93025)) { Calls.decline() }
                        RoundButton(if (s.video) Icons.Default.Videocam else Icons.Default.Call,
                            stringResource(if (s.oneWay) R.string.ask_allow else R.string.call_accept), Color(0xFF1E8E3E)) { accept() }
                    }
                    Phase.ENDED -> Unit
                    else -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            SmallButton(if (s.muted) Icons.Default.MicOff else Icons.Default.Mic, stringResource(R.string.call_mute), s.muted) { Calls.toggleMute() }
                            SmallButton(if (s.speaker) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff,
                                stringResource(R.string.call_speaker), s.speaker) { Calls.toggleSpeaker() }
                            if (s.mode == "watch" && s.outgoing) {
                                SmallButton(Icons.Default.Cameraswitch,
                                    stringResource(if (s.remoteBack) R.string.watch_use_front else R.string.watch_use_back), false) { Calls.remoteCamera(!s.remoteBack) }
                            }
                            if (s.video && !s.oneWay) {
                                SmallButton(if (s.cameraOn) Icons.Default.Videocam else Icons.Default.VideocamOff,
                                    stringResource(R.string.call_camera), !s.cameraOn) { Calls.toggleCamera() }
                                SmallButton(Icons.Default.Cameraswitch, stringResource(R.string.call_switch_camera), false) { Calls.switchCamera() }
                            }
                        }
                        Spacer(Modifier.height(28.dp))
                        RoundButton(Icons.Default.CallEnd, stringResource(if (s.oneWay && !s.outgoing) R.string.ask_stop else R.string.call_hang_up),
                            Color(0xFFD93025)) { Calls.hangup() }
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
            if (s.video && s.cameraOn && s.phase != Phase.INCOMING) s.localVideo?.let {
                VideoView(it, Modifier.systemBarsPadding().padding(16.dp).size(110.dp, 160.dp).clip(RoundedCornerShape(12.dp))
                    .align(Alignment.TopEnd), mirror = true, overlay = true)
            }
        }
    }

    @Composable
    private fun statusText(s: CallState, now: Long): String = when (s.phase) {
        Phase.OUTGOING -> stringResource(when {
            s.ringing -> if (s.oneWay) R.string.ask_waiting else R.string.call_ringing  // the other phone really rings
            s.reach == 0 -> R.string.call_unreachable                                   // no phone of theirs is online
            else -> R.string.call_calling
        })
        Phase.INCOMING -> stringResource(when (s.mode) {
            "listen" -> R.string.ask_listen_incoming
            "watch" -> R.string.ask_watch_incoming
            else -> if (s.video) R.string.call_incoming_video else R.string.call_incoming
        })
        Phase.CONNECTING -> stringResource(R.string.call_connecting)
        Phase.ACTIVE -> ((now - s.since) / 1000).coerceAtLeast(0).let { "%d:%02d".format(it / 60, it % 60) }
        Phase.ENDED -> stringResource(when (s.reason) {
            "busy" -> R.string.call_busy
            "no_device" -> R.string.call_no_device
            "no_answer" -> R.string.call_no_answer
            "declined" -> R.string.call_declined
            "network", "failed", "disconnected" -> R.string.call_failed
            else -> R.string.call_ended
        })
        Phase.IDLE -> ""
    }

    @Composable
    private fun RoundButton(icon: ImageVector, label: String, color: Color, onClick: () -> Unit) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            FilledIconButton(onClick, Modifier.size(72.dp).semantics { contentDescription = label },
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = color, contentColor = Color.White)) {
                Icon(icon, null, Modifier.size(34.dp))
            }
            Spacer(Modifier.height(6.dp))
            Text(label, color = Color.White)
        }
    }

    @Composable
    private fun SmallButton(icon: ImageVector, label: String, on: Boolean, onClick: () -> Unit) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            FilledIconButton(onClick, Modifier.size(56.dp).semantics { contentDescription = label },
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = if (on) Color.White else Color.White.copy(alpha = 0.18f),
                    contentColor = if (on) Color.Black else Color.White)) { Icon(icon, null) }
            Spacer(Modifier.height(4.dp))
            Text(label, color = Color.White, style = MaterialTheme.typography.bodySmall)
        }
    }

    @Composable
    private fun VideoView(track: VideoTrack, modifier: Modifier, mirror: Boolean, overlay: Boolean) {
        val renderer = remember(track) {
            SurfaceViewRenderer(this).apply {
                init(RtcEngine.egl.eglBaseContext, null)
                setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL)
                setMirror(mirror)
                setZOrderMediaOverlay(overlay)
            }
        }
        DisposableEffect(track) {
            runCatching { track.addSink(renderer) }
            onDispose { runCatching { track.removeSink(renderer) }; renderer.release() }
        }
        AndroidView({ renderer }, modifier)
    }

    companion object {
        const val ACTION_ACCEPT = "com.amanfamily.app.call.ACCEPT"
        private const val EXTRA_TO = "to"
        private const val EXTRA_NAME = "name"
        private const val EXTRA_VIDEO = "video"
        private const val EXTRA_MODE = "mode"

        /** [to]: a child id when a parent calls, "parents" when the child calls. [mode]: "call", "listen" or "watch". */
        fun start(c: Context, to: String, name: String, video: Boolean, mode: String = "call") {
            c.startActivity(Intent(c, CallActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(EXTRA_TO, to).putExtra(EXTRA_NAME, name).putExtra(EXTRA_VIDEO, video).putExtra(EXTRA_MODE, mode))
        }
    }
}
