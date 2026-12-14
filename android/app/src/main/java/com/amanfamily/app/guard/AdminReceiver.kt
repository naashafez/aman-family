package com.amanfamily.app.guard

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent
import com.amanfamily.app.AmanApp
import com.amanfamily.app.R
import kotlinx.coroutines.launch

/**
 * Device administrator: Android requires it to be switched off before the app can be
 * uninstalled, which gives the accessibility service a chance to protect that screen.
 * It requests no device policies (no wipe, no password rules).
 */
class AdminReceiver : DeviceAdminReceiver() {
    override fun onDisableRequested(context: Context, intent: Intent): CharSequence =
        context.getString(R.string.admin_disable_warning)

    override fun onDisabled(context: Context, intent: Intent) {
        val app = AmanApp.get(context)
        app.scope.launch { DeviceSync.get(app).report("protection_off", detail = "device_admin_disabled", throttleMs = 60_000) }
    }
}
