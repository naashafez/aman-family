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
                    tick++
                    delay(60_000)
                }
            }
        }
        return START_STICKY
    }

    private var looping = false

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
