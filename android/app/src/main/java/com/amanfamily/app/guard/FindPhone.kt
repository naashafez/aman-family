package com.amanfamily.app.guard

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.amanfamily.app.AmanApp
import com.amanfamily.app.R
import com.amanfamily.app.ui.AmanTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * "Where is my phone?": the parents make the child's phone ring loudly for a minute, even on silent
 * (it uses the alarm sound, which Android lets through), with a big button to stop it.
 */
object FindPhone {
    private const val CHANNEL = "find"
    private const val ID = 7311
    private const val RING_MS = 60_000L

    private var player: MediaPlayer? = null
    private var stopper: Job? = null
    private var savedVolume = -1
    @Volatile var ringing = false
        private set

    fun start(c: Context) {
        val app = AmanApp.get(c)
        if (ringing) return
        ringing = true
        val am = app.getSystemService(AudioManager::class.java)
        runCatching {
            savedVolume = am.getStreamVolume(AudioManager.STREAM_ALARM)
            am.setStreamVolume(AudioManager.STREAM_ALARM, am.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0)
        }
        runCatching {
            val uri = RingtoneManager.getActualDefaultRingtoneUri(app, RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            player = MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                setDataSource(app, uri)
                isLooping = true
                prepare()
                start()
            }
        }
        runCatching {
            app.getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 700, 500), 0))
        }
        notify(app)
        runCatching { app.startActivity(Intent(app, FindActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        stopper?.cancel()
        stopper = app.scope.launch { delay(RING_MS); stop(app, found = false) }
    }

    /** [found]: the child (or whoever holds the phone) pressed stop; the parents are told. */
    fun stop(c: Context, found: Boolean) {
        val app = AmanApp.get(c)
        if (!ringing) return
        ringing = false
        stopper?.cancel(); stopper = null
        runCatching { player?.stop() }; runCatching { player?.release() }; player = null
        runCatching { app.getSystemService(Vibrator::class.java)?.cancel() }
        if (savedVolume >= 0) runCatching {
            app.getSystemService(AudioManager::class.java).setStreamVolume(AudioManager.STREAM_ALARM, savedVolume, 0)
        }
        savedVolume = -1
        NotificationManagerCompat.from(app).cancel(ID)
        FindActivity.close?.invoke()
        if (found) app.scope.launch { runCatching { app.deviceApi.deviceEvent("phone_found") } }
    }

    private fun notify(app: AmanApp) {
        val canNotify = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (!canNotify) return
        app.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, app.getString(R.string.find_channel), NotificationManager.IMPORTANCE_HIGH)
                .apply { setSound(null, null) })
        val open = PendingIntent.getActivity(app, 11, Intent(app, FindActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle(app.getString(R.string.find_title))
            .setContentText(app.getString(R.string.find_body))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setOngoing(true)
            .setFullScreenIntent(open, true)
            .setContentIntent(open)
            .build()
        runCatching { NotificationManagerCompat.from(app).notify(ID, n) }
    }
}

class FindActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true) } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        if (!FindPhone.ringing) { finish(); return }
        close = { runOnUiThread { finish() } }
        setContent { AmanTheme { Screen() } }
    }

    override fun onDestroy() {
        if (close != null && isFinishing) close = null
        super.onDestroy()
    }

    @Composable
    private fun Screen() {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.primary) {
            Column(Modifier.fillMaxSize().padding(28.dp), verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Default.NotificationsActive, null, Modifier.size(96.dp), tint = MaterialTheme.colorScheme.onPrimary)
                Text(stringResource(R.string.find_title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimary, textAlign = TextAlign.Center)
                Text(stringResource(R.string.find_body), style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onPrimary, textAlign = TextAlign.Center)
                Button(onClick = { FindPhone.stop(this@FindActivity, found = true); finish() },
                    modifier = Modifier.fillMaxWidth().height(64.dp).semantics { contentDescription = "find-stop" },
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.onPrimary,
                        contentColor = MaterialTheme.colorScheme.primary)) {
                    Text(stringResource(R.string.find_stop), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    companion object {
        @Volatile var close: (() -> Unit)? = null
    }
}
