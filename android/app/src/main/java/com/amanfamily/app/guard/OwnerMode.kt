package com.amanfamily.app.guard

import android.Manifest
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.os.Build
import android.os.UserManager
import android.util.Log

/**
 * "Maximum protection": when a parent made this app the phone's device owner (one command from a
 * computer, see the guide in the app), Android itself enforces what the app otherwise has to watch for:
 * the app cannot be uninstalled, force-stopped or have its data cleared, its permissions cannot be
 * taken back, the clock cannot be moved to cheat time limits, and safe mode / factory reset are off.
 * Everything is undone when the parents remove the phone from the family.
 */
object OwnerMode {
    private const val TAG = "AmanOwner"

    private val RESTRICTIONS = listOf(
        UserManager.DISALLOW_APPS_CONTROL,        // no "force stop", "clear data" or disabling apps
        UserManager.DISALLOW_SAFE_BOOT,           // safe mode would start the phone without this app
        UserManager.DISALLOW_FACTORY_RESET,
        UserManager.DISALLOW_ADD_USER,            // a second user would have no protection
        UserManager.DISALLOW_CONFIG_DATE_TIME,    // moving the clock would reset the daily time
    )

    private val PERMISSIONS = buildList {
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        add(Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= 29) add(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        add(Manifest.permission.RECORD_AUDIO)
        add(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        add(Manifest.permission.READ_PHONE_STATE)
    }

    fun active(c: Context): Boolean =
        runCatching { c.getSystemService(DevicePolicyManager::class.java).isDeviceOwnerApp(c.packageName) }.getOrDefault(false)

    /** Turn every safeguard on, or off while the parents switched protection off (safe to call often). */
    fun apply(c: Context) {
        if (!active(c)) return
        val p = com.amanfamily.app.AmanApp.get(c).prefs.state.value?.policy
        if (p != null && !p.uninstallProtection) { relax(c); return }
        val dpm = c.getSystemService(DevicePolicyManager::class.java)
        val admin = Protection.adminComponent(c)
        runCatching { dpm.setUninstallBlocked(admin, c.packageName, true) }.onFailure { Log.w(TAG, "uninstall", it) }
        RESTRICTIONS.forEach { r -> runCatching { dpm.addUserRestriction(admin, r) }.onFailure { Log.w(TAG, r, it) } }
        // Permissions the app holds are locked on, so they cannot be switched off in Settings.
        val pm = c.packageManager
        PERMISSIONS.forEach { p ->
            if (pm.checkPermission(p, c.packageName) == android.content.pm.PackageManager.PERMISSION_GRANTED) runCatching {
                dpm.setPermissionGrantState(admin, c.packageName, p, DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED)
            }
        }
        // The protection service may stay on; other accessibility apps keep working.
        runCatching { dpm.setPermittedAccessibilityServices(admin, null) }
    }

    private fun relax(c: Context) {
        val dpm = c.getSystemService(DevicePolicyManager::class.java)
        val admin = Protection.adminComponent(c)
        runCatching { dpm.setUninstallBlocked(admin, c.packageName, false) }
        RESTRICTIONS.forEach { r -> runCatching { dpm.clearUserRestriction(admin, r) } }
        PERMISSIONS.forEach { p ->
            runCatching { dpm.setPermissionGrantState(admin, c.packageName, p, DevicePolicyManager.PERMISSION_GRANT_STATE_DEFAULT) }
        }
    }

    /** Undo everything and stop being the device owner (the phone leaves the family). */
    fun release(c: Context) {
        if (!active(c)) return
        relax(c)
        val dpm = c.getSystemService(DevicePolicyManager::class.java)
        @Suppress("DEPRECATION")
        runCatching { dpm.clearDeviceOwnerApp(c.packageName) }.onFailure { Log.w(TAG, "clear owner", it) }
    }
}
