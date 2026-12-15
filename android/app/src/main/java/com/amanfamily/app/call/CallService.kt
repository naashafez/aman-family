package com.amanfamily.app.call

import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.amanfamily.app.R

/** Keeps the microphone (and camera) working while a call runs and the screen is off or another app is open. */
class CallService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val video = intent?.getBooleanExtra(EXTRA_VIDEO, false) == true
        val open = PendingIntent.getActivity(this, 4, Intent(this, CallActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(this, Calls.CHANNEL)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle(getString(R.string.call_ongoing))
            .setContentText(Calls.state.value.peerName)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(open)
            .build()
        var type = 0
        if (Build.VERSION.SDK_INT >= 30) {
            type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            if (video) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        }
        runCatching { ServiceCompat.startForeground(this, ID, n, type) }
            .onFailure { runCatching { ServiceCompat.startForeground(this, ID, n, 0) } }
        return START_NOT_STICKY
    }

    companion object {
        private const val ID = 7302
        private const val EXTRA_VIDEO = "video"
        fun start(c: Context, video: Boolean) {
            runCatching { ContextCompat.startForegroundService(c, Intent(c, CallService::class.java).putExtra(EXTRA_VIDEO, video)) }
        }
        fun stop(c: Context) { runCatching { c.stopService(Intent(c, CallService::class.java)) } }
    }
}
