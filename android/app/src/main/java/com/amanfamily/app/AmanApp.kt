package com.amanfamily.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import com.amanfamily.app.call.Calls
import com.amanfamily.app.data.AmanApi
import com.amanfamily.app.data.ApiClient
import com.amanfamily.app.data.Prefs
import com.amanfamily.app.data.Role
import com.amanfamily.app.guard.Push
import com.amanfamily.app.guard.SyncWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class AmanApp : Application() {
    lateinit var prefs: Prefs
        private set
    lateinit var parentApi: AmanApi
        private set
    lateinit var deviceApi: AmanApi
        private set
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Raised when a stored session is rejected so the UI can return to sign-in / pairing. */
    private val _sessionExpired = MutableStateFlow(false)
    val sessionExpired: StateFlow<Boolean> = _sessionExpired
    fun ackSessionExpired() { _sessionExpired.value = false }

    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        prefs = Prefs(this)
        val url = BuildConfig.API_URL
        parentApi = AmanApi(ApiClient(url, { prefs.parentToken }, {
            prefs.clearParent(); _sessionExpired.value = true
        }))
        deviceApi = AmanApi(ApiClient(url, { prefs.deviceToken }))
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityResumed(a: android.app.Activity) {
                if (resumedScreens++ == 0 && android.os.SystemClock.elapsedRealtime() - wokeAt > 15_000) {
                    // The app came to the front: check the live line now, so a message or call goes out at once.
                    wokeAt = android.os.SystemClock.elapsedRealtime()
                    com.amanfamily.app.call.Calls.wake(this@AmanApp)
                }
                com.amanfamily.app.guard.GuardAccessibilityService.ourScreenShown()
            }
            override fun onActivityPaused(a: android.app.Activity) { resumedScreens = (resumedScreens - 1).coerceAtLeast(0) }
            override fun onActivityCreated(a: android.app.Activity, b: android.os.Bundle?) = Unit
            override fun onActivityStarted(a: android.app.Activity) = Unit
            override fun onActivityStopped(a: android.app.Activity) = Unit
            override fun onActivitySaveInstanceState(a: android.app.Activity, b: android.os.Bundle) = Unit
            override fun onActivityDestroyed(a: android.app.Activity) = Unit
        })
        createChannels()
        Calls.createChannel(this)
        com.amanfamily.app.chat.Chat.init(this)
        com.amanfamily.app.chat.Chat.createChannel(this)
        if (prefs.role != Role.NONE) Calls.ensureConnected(this)
        if (prefs.role != Role.NONE) SyncWorker.schedule(this)
        Push.init(this)
    }

    private fun createChannels() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_ALERTS, getString(R.string.channel_alerts), NotificationManager.IMPORTANCE_HIGH))
        // Leaving a safe place or the usual route: rings like an alarm until the parent looks.
        nm.createNotificationChannel(NotificationChannel(CH_ALARM, getString(R.string.channel_alarm), NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_ALARM),
                android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_ALARM)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 700, 400, 700, 400, 700)
        })
        nm.createNotificationChannel(NotificationChannel(CH_STATUS, getString(R.string.channel_status), NotificationManager.IMPORTANCE_LOW))
    }

    companion object {
        const val CH_ALERTS = "alerts"
        const val CH_STATUS = "status"
        const val CH_ALARM = "alarm"
        fun get(c: Context) = c.applicationContext as AmanApp

        /** How many of our screens are in front right now (0 when another app is). */
        @Volatile var resumedScreens = 0
        private var wokeAt = 0L
            private set
    }
}
