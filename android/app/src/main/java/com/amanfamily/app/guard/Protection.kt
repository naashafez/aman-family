package com.amanfamily.app.guard

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.VpnService
import android.os.BatteryManager
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import com.amanfamily.app.BuildConfig
import com.amanfamily.app.data.DeviceHealth
import com.amanfamily.app.AmanApp
import java.util.TimeZone

/** Checks and opens the system settings that the protection depends on. */
object Protection {
    fun accessibilityOn(c: Context): Boolean {
        val enabled = Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val me = ComponentName(c, GuardAccessibilityService::class.java)
        return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
    }

    /**
     * Switched on in Settings but not actually running. Some phones (Samsung, Xiaomi) stop the service after an
     * update or a crash and still show it as on; nothing is enforced until it is switched off and on again.
     */
    fun accessibilityStalled(c: Context): Boolean =
        accessibilityOn(c) && !GuardAccessibilityService.running &&
            android.os.SystemClock.uptimeMillis() -
            maxOf(android.os.Process.getStartUptimeMillis(), GuardAccessibilityService.stoppedAt) > STALL_MS

    /** Android brings the service back by itself after the app restarts; give it this long before calling it stalled. */
    private const val STALL_MS = 120_000L

    /**
     * "Auto-repair": granted once from a computer (adb shell pm grant … WRITE_SECURE_SETTINGS), the app can switch
     * its own protection back on when it is switched off, and restart it when the phone stalls it.
     */
    fun canRepair(c: Context) = c.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) ==
        android.content.pm.PackageManager.PERMISSION_GRANTED

    /** Switches the guard on (restart = off first, then on: what wakes a stalled service). */
    fun repairAccessibility(c: Context, restart: Boolean) {
        val r = c.contentResolver
        val me = ComponentName(c, GuardAccessibilityService::class.java)
        fun others() = (Settings.Secure.getString(r, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: "")
            .split(':').filter { it.isNotBlank() && ComponentName.unflattenFromString(it) != me }
        fun on() = runCatching {
            Settings.Secure.putString(r, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                (others() + me.flattenToString()).joinToString(":"))
            Settings.Secure.putInt(r, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
        }
        if (!restart) { on(); return }
        runCatching { Settings.Secure.putString(r, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, others().joinToString(":")) }
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ on() }, 1_000)
    }

    /** Whether the VPN filter counts as on: just after the app restarts it is still on its way back. */
    private fun vpnHealthy(c: Context) = vpnOn() || (AmanApp.get(c).prefs.vpnWanted && vpnPrepared(c) &&
        android.os.SystemClock.uptimeMillis() - android.os.Process.getStartUptimeMillis() < 90_000)

    /** Really protecting: switched on and running. */
    fun accessibilityWorking(c: Context) = accessibilityOn(c) && !accessibilityStalled(c)

    fun usageAccessOn(c: Context) = Guard.get(c).usage.hasAccess()
    fun vpnPrepared(c: Context) = VpnService.prepare(c) == null
    fun vpnOn() = DnsVpnService.running
    fun adminOn(c: Context) = c.getSystemService(DevicePolicyManager::class.java).isAdminActive(adminComponent(c))

    /** Lets go of the uninstall guard so Android allows removing the app (used when the phone leaves the family). */
    fun releaseAdmin(c: Context) {
        OwnerMode.release(c)  // maximum protection first: an owner app cannot drop its admin rights
        runCatching { if (adminOn(c)) c.getSystemService(DevicePolicyManager::class.java).removeActiveAdmin(adminComponent(c)) }
    }

    /** Android's own "uninstall this app?" question. */
    fun askUninstall(c: Context) {
        runCatching {
            c.startActivity(android.content.Intent(android.content.Intent.ACTION_DELETE, android.net.Uri.parse("package:" + c.packageName))
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
    fun notificationsOn(c: Context) = NotificationManagerCompat.from(c).areNotificationsEnabled()
    fun batteryExempt(c: Context) = c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName)

    /** "Private DNS" set to a specific provider bypasses the local filter; reported to the parent. */
    fun privateDnsStrict(c: Context) = Settings.Global.getString(c.contentResolver, "private_dns_mode") == "hostname"

    fun adminComponent(c: Context) = ComponentName(c, AdminReceiver::class.java)

    fun health(c: Context) = DeviceHealth(
        accessibility = accessibilityWorking(c),
        accessibilityStalled = accessibilityStalled(c),
        lastError = com.amanfamily.app.CrashLog.last(c),
        usageAccess = usageAccessOn(c),
        vpn = vpnHealthy(c),
        deviceAdmin = adminOn(c),
        notifications = notificationsOn(c),
        batteryOptimizationIgnored = batteryExempt(c),
        battery = c.getSystemService(BatteryManager::class.java)?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            ?.takeIf { it in 0..100 },
        charging = c.getSystemService(BatteryManager::class.java)?.isCharging,
        appVersion = BuildConfig.VERSION_NAME,
        timezone = TimeZone.getDefault().id,
        location = com.amanfamily.app.location.Locator.permitted(c) && com.amanfamily.app.location.Locator.background(c),
        callScreening = if (CallScreener.available(c)) CallScreener.held(c) else null,
        deviceOwner = OwnerMode.active(c),
        selfRepair = canRepair(c),
    )

    // ---- intents for the setup wizard
    fun usageAccessIntent(c: Context) = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
        .setData(Uri.fromParts("package", c.packageName, null))

    fun accessibilityIntent() = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)

    fun adminIntent(c: Context, explanation: String) = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
        .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, adminComponent(c))
        .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, explanation)

    @android.annotation.SuppressLint("BatteryLife")
    fun batteryIntent(c: Context) = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
        .setData(Uri.fromParts("package", c.packageName, null))

    fun appDetailsIntent(c: Context) = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
        .setData(Uri.fromParts("package", c.packageName, null))
}
