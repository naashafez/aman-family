package com.amanfamily.app.guard

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.amanfamily.app.AmanApp
import com.amanfamily.app.data.Role

/** Restarts the website filter and sync after a reboot or an app update. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val app = AmanApp.get(context)
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) com.amanfamily.app.update.Updater.installDone(app)
        if (app.prefs.role == Role.NONE) return
        SyncWorker.schedule(app)
        com.amanfamily.app.call.Heartbeat.schedule(app)
        com.amanfamily.app.call.LinkService.start(app) // calls and messages keep arriving after a restart
        if (app.prefs.role == Role.CHILD && app.prefs.vpnWanted) DnsVpnService.start(app)
        if (app.prefs.role == Role.CHILD) { runCatching { OwnerMode.apply(app) }; ProtectionWatch.check(app) }
    }
}
