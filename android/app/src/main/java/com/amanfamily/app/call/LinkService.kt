package com.amanfamily.app.call

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.amanfamily.app.AmanApp
import com.amanfamily.app.MainActivity
import com.amanfamily.app.R
import com.amanfamily.app.data.Role
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Keeps the app's live line to the family server open while the app is closed, so calls, messages
 * and alerts arrive at once even without Firebase. Android requires a quiet ongoing notification
 * for this; it sits at the lowest priority and can be hidden from the system's notification settings.
 */
class LinkService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = AmanApp.get(this)
        if (app.prefs.role == Role.NONE) { stopSelf(); return START_NOT_STICKY }
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        val ok = runCatching { ServiceCompat.startForeground(this, ID, notification(), type) }.isSuccess
        if (!ok) { stopSelf(); return START_NOT_STICKY }
        running = true
        if (app.prefs.role == Role.CHILD && packages == null) {
            // A new app is reported at once, so it waits for the parents' answer from the first minute.
            packages = object : android.content.BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    if (i.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return
                    scope.launch { runCatching { com.amanfamily.app.guard.DeviceSync.get(app).sync(force = true) } }
                }
            }.also {
                androidx.core.content.ContextCompat.registerReceiver(this,
                    it, android.content.IntentFilter(Intent.ACTION_PACKAGE_ADDED).apply { addDataScheme("package") },
                    androidx.core.content.ContextCompat.RECEIVER_EXPORTED)
            }
        }
        if (app.prefs.role == Role.CHILD && watching == null) {
            // Protection switched off: cover the phone within seconds, and again whenever the screen comes on.
            watching = scope.launch {
                while (isActive) { runCatching { com.amanfamily.app.guard.ProtectionWatch.check(app) }; delay(8_000) }
            }
            screen = object : android.content.BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) { runCatching { com.amanfamily.app.guard.ProtectionWatch.check(app) } }
            }.also {
                androidx.core.content.ContextCompat.registerReceiver(this, it,
                    android.content.IntentFilter(Intent.ACTION_USER_PRESENT).apply { addAction(Intent.ACTION_SCREEN_ON) },
                    androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
            }
        }
        Heartbeat.schedule(app)
        if (wake == null) {
            // Screen on, or the phone leaving deep sleep: check the line at once (it may have been cut while asleep).
            wake = object : android.content.BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    val pm = c.getSystemService(android.os.PowerManager::class.java)
                    if (i.action == android.os.PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED && pm.isDeviceIdleMode) return
                    Heartbeat.awake(c, 15_000)
                    Calls.wake(c)
                }
            }.also {
                androidx.core.content.ContextCompat.registerReceiver(this, it,
                    android.content.IntentFilter(Intent.ACTION_SCREEN_ON).apply {
                        addAction(Intent.ACTION_USER_PRESENT)
                        addAction(android.os.PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED)
                    },
                    androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
            }
        }
        if (!looping) {
            looping = true
            scope.launch {
                var tick = 0
                while (isActive) {
                    if (app.prefs.role == Role.NONE) { stopSelf(); break }
                    Calls.ensureConnected(app)
                    // Report the phone's state even when the protection service was stopped by the phone,
                    // so the parents learn about it.
                    if (app.prefs.role == Role.CHILD && tick % 5 == 0 && !com.amanfamily.app.guard.GuardAccessibilityService.running)
                        runCatching { com.amanfamily.app.guard.DeviceSync.get(app).sync() }
                    if (app.prefs.role == Role.CHILD) runCatching { com.amanfamily.app.guard.TimeLeft.refresh(app) }
                    if (app.prefs.role == Role.CHILD && tick % 10 == 0) runCatching { com.amanfamily.app.guard.OwnerMode.apply(app) }
                    if (app.prefs.role == Role.PARENT && tick % 5 == 0)
                        runCatching { com.amanfamily.app.guard.EveningSummary.maybeSend(app) }
                    tick++
                    delay(60_000)
                }
            }
        }
        return START_STICKY
    }

    private var looping = false
    private var packages: android.content.BroadcastReceiver? = null
    private var screen: android.content.BroadcastReceiver? = null
    private var wake: android.content.BroadcastReceiver? = null
    private var watching: kotlinx.coroutines.Job? = null

    private fun notification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.channel_link), NotificationManager.IMPORTANCE_MIN)
            .apply { setShowBadge(false) })
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle(getString(R.string.link_title))
            .setContentText(getString(R.string.link_body))
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setOngoing(true).setSilent(true).setShowWhen(false)
            .setContentIntent(open)
            .build()
    }

    override fun onDestroy() {
        packages?.let { runCatching { unregisterReceiver(it) } }; packages = null
        screen?.let { runCatching { unregisterReceiver(it) } }; screen = null
        wake?.let { runCatching { unregisterReceiver(it) } }; wake = null
        running = false
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val ID = 7301
        const val CHANNEL = "link"
        @Volatile var running = false
            private set

        /** Start (or keep) the background line. Android may refuse while the app is in the background; that is fine. */
        fun start(context: Context) {
            if (running) return
            val app = AmanApp.get(context)
            if (app.prefs.role == Role.NONE) return
            runCatching { context.startForegroundService(Intent(context, LinkService::class.java)) }
        }

        fun stop(context: Context) = runCatching { context.stopService(Intent(context, LinkService::class.java)) }
    }
}
