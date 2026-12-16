package com.amanfamily.app.guard

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import com.amanfamily.app.AmanApp
import com.amanfamily.app.R
import kotlinx.coroutines.launch

/** "Allow" / "Block" on the notification about a new app on the child's phone. */
class AppDecisionReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val app = AmanApp.get(c)
        val child = i.getStringExtra(EXTRA_CHILD) ?: return
        val pkg = i.getStringExtra(EXTRA_PACKAGE) ?: return
        val allow = i.getBooleanExtra(EXTRA_ALLOW, false)
        val id = i.getIntExtra(EXTRA_NOTIFICATION, 0)
        val done = goAsync()
        app.scope.launch {
            val ok = runCatching { app.parentApi.appDecision(child, pkg, allow) }.isSuccess
            NotificationManagerCompat.from(c).cancel(id)
            if (!ok) Notifier.show(app, id, app.getString(R.string.app_name), app.getString(R.string.app_decision_failed))
            done.finish()
        }
    }

    companion object {
        private const val EXTRA_CHILD = "child"
        private const val EXTRA_PACKAGE = "package"
        private const val EXTRA_ALLOW = "allow"
        private const val EXTRA_NOTIFICATION = "notification"

        fun intent(c: Context, notification: Int, child: String, pkg: String, allow: Boolean): PendingIntent =
            PendingIntent.getBroadcast(c, notification * 2 + (if (allow) 1 else 0),
                Intent(c, AppDecisionReceiver::class.java).putExtra(EXTRA_CHILD, child).putExtra(EXTRA_PACKAGE, pkg)
                    .putExtra(EXTRA_ALLOW, allow).putExtra(EXTRA_NOTIFICATION, notification),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
}
