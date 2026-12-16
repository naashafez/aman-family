package com.amanfamily.app.guard

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.amanfamily.app.AmanApp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Phone makers add their own "battery savers" that stop background apps, and hide the switches in different
 * places. This knows the common ones, so the setup can open the right screen and say exactly what to tap.
 */
object Oem {
    enum class Brand { XIAOMI, SAMSUNG, OPPO, VIVO, HUAWEI, OTHER }

    val brand: Brand by lazy {
        val m = (Build.MANUFACTURER + " " + Build.BRAND).lowercase()
        when {
            listOf("xiaomi", "redmi", "poco").any { it in m } -> Brand.XIAOMI
            "samsung" in m -> Brand.SAMSUNG
            listOf("oppo", "realme", "oneplus").any { it in m } -> Brand.OPPO
            listOf("vivo", "iqoo").any { it in m } -> Brand.VIVO
            listOf("huawei", "honor").any { it in m } -> Brand.HUAWEI
            else -> Brand.OTHER
        }
    }

    /** The maker's "start in background / autostart" screen, when this phone has one. */
    fun autostartIntents(c: Context): List<Intent> = when (brand) {
        Brand.XIAOMI -> listOf(component("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"))
        Brand.OPPO -> listOf(
            component("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
            component("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
            component("com.oplus.battery", "com.oplus.startupapp.view.StartupAppListActivity"),
        )
        Brand.VIVO -> listOf(
            component("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
            component("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),
        )
        Brand.HUAWEI -> listOf(
            component("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
            component("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"),
        )
        else -> emptyList()
    }.map { it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) } + appDetails(c)

    /** Xiaomi's own permission page for the app (background pop-ups, show on lock screen). */
    fun miuiPermissions(c: Context): List<Intent> = listOf(
        Intent("miui.intent.action.APP_PERM_EDITOR").setClassName("com.miui.securitycenter",
            "com.miui.permcenter.permissions.PermissionsEditorActivity").putExtra("extra_pkgname", c.packageName),
        Intent("miui.intent.action.APP_PERM_EDITOR").putExtra("extra_pkgname", c.packageName),
    ).map { it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) } + appDetails(c)

    fun appDetails(c: Context) = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
        .setData(Uri.fromParts("package", c.packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /**
     * Straight to this app's switch in Accessibility where the phone allows it, with the item highlighted
     * on phones that support it; else the Accessibility list.
     */
    fun accessibilityIntents(c: Context): List<Intent> {
        val me = ComponentName(c, GuardAccessibilityService::class.java).flattenToString()
        val highlight = android.os.Bundle().apply { putString(":settings:fragment_args_key", me) }
        return listOfNotNull(
            if (Build.VERSION.SDK_INT >= 33) Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS")
                .putExtra(Intent.EXTRA_COMPONENT_NAME, me) else null,
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                .putExtra(":settings:fragment_args_key", me).putExtra(":settings:show_fragment_args", highlight),
        ).map { it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
    }

    /** Opens the first of [intents] this phone knows. Returns false when none could be opened. */
    fun open(c: Context, intents: List<Intent>): Boolean {
        for (i in intents) {
            if (runCatching { c.startActivity(i) }.isSuccess) return true
        }
        return false
    }

    private fun component(pkg: String, cls: String) = Intent().setComponent(ComponentName(pkg, cls))

    // ------------------------------------------------------------ coming back by itself
    private var watcher: Job? = null

    /**
     * While the user is in a settings screen, watch for [granted] to come true, then bring Aman back to the front
     * so they don't have to find their way back. Some phones refuse to bring an app forward; then nothing happens
     * and the user returns with Back as before.
     */
    fun returnWhen(c: Context, granted: () -> Boolean) {
        val app = AmanApp.get(c)
        watcher?.cancel()
        watcher = app.scope.launch {
            delay(1_500)
            repeat(300) {  // up to about three minutes
                if (AmanApp.resumedScreens > 0) return@launch  // already back
                if (runCatching(granted).getOrDefault(false)) {
                    delay(600)  // let the switch animation finish
                    app.packageManager.getLaunchIntentForPackage(app.packageName)?.let { launch ->
                        runCatching { app.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)) }
                    }
                    return@launch
                }
                delay(600)
            }
        }
    }
}
