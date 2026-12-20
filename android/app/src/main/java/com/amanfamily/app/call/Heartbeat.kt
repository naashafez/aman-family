package com.amanfamily.app.call

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.amanfamily.app.AmanApp
import com.amanfamily.app.data.Role
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Wakes the phone every few minutes, also in deep sleep (Doze), to check the live line to the family
 * server and reconnect it when the phone's sleep cut it. Without it a phone left on the table stops
 * receiving calls and messages until someone turns its screen on: the app's own timers do not run
 * while the processor sleeps. Android groups these wake-ups with other apps' to save battery.
 */
object Heartbeat {
    private const val TAG = "AmanBeat"
    private const val EVERY_MS = 5 * 60_000L

    fun schedule(c: Context) {
        val app = AmanApp.get(c)
        if (app.prefs.role == Role.NONE) return
        val am = c.getSystemService(AlarmManager::class.java) ?: return
        runCatching {
            am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + EVERY_MS, intent(c))
        }.onFailure { Log.w(TAG, "could not schedule", it) }
    }

    fun cancel(c: Context) {
        runCatching { c.getSystemService(AlarmManager::class.java)?.cancel(intent(c)) }
    }

    private fun intent(c: Context) = PendingIntent.getBroadcast(c, 7350, Intent(c, Receiver::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    /** Holds the processor awake for a moment while the line is checked or reconnected. */
    fun awake(c: Context, ms: Long) {
        runCatching {
            c.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "aman:line")
                .apply { setReferenceCounted(false) }.acquire(ms)
        }
    }

    class Receiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val app = AmanApp.get(context)
            if (app.prefs.role == Role.NONE) return
            schedule(app)  // the next beat first, whatever happens below
            val done = goAsync()
            awake(app, 25_000)
            app.scope.launch {
                try {
                    withTimeoutOrNull(20_000) {
                        LinkService.start(app)
                        Calls.verify(app)
                        if (app.prefs.role == Role.CHILD) {
                            runCatching { com.amanfamily.app.guard.ProtectionWatch.check(app) }
                            runCatching { com.amanfamily.app.guard.DeviceSync.get(app).sync() }
                            runCatching { com.amanfamily.app.guard.TimeLeft.refresh(app) }
                        }
                    }
                } finally {
                    done.finish()
                }
            }
        }
    }
}
