package com.amanfamily.app.guard

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Telephony
import android.telecom.TelecomManager
import android.view.inputmethod.InputMethodManager
import com.amanfamily.app.data.InstalledApp

/** Knows which apps are installed, their category, and which ones must never be blocked. */
class AppCatalog(private val context: Context) {
    private val pm: PackageManager = context.packageManager
    @Volatile private var categoryCache: Map<String, String> = emptyMap()
    @Volatile private var labelCache: Map<String, String> = emptyMap()
    @Volatile private var essentialCache: Set<String> = emptySet()
    @Volatile private var keyboardCache: Set<String> = emptySet()
    @Volatile private var refreshedAt = 0L

    fun refreshIfStale(maxAgeMs: Long = 10 * 60_000) {
        if (System.currentTimeMillis() - refreshedAt > maxAgeMs) refresh()
    }

    fun refresh() {
        val apps = launchableApps()
        categoryCache = apps.associate { it.`package` to it.category }
        labelCache = apps.associate { it.`package` to it.label }
        keyboardCache = runCatching {
            context.getSystemService(InputMethodManager::class.java)?.inputMethodList?.map { it.packageName }?.toSet()
        }.getOrNull().orEmpty()
        essentialCache = computeEssential() + keyboardCache
        refreshedAt = System.currentTimeMillis()
    }

    fun category(pkg: String): String = categoryCache[pkg] ?: categoryOf(pkg)
    fun label(pkg: String): String = labelCache[pkg] ?: runCatching {
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)

    fun isEssential(pkg: String): Boolean = pkg in essentialCache || pkg in ALWAYS_ESSENTIAL
    fun isKeyboard(pkg: String): Boolean = pkg in keyboardCache

    /** Phone and in-call screens: they stay open even under a full lock, for emergencies. */
    fun isCallApp(pkg: String): Boolean = pkg in CALL_APPS || pkg == dialerPackage || pkg.endsWith(".incallui")
    private val dialerPackage: String? get() =
        runCatching { context.getSystemService(TelecomManager::class.java)?.defaultDialerPackage }.getOrNull()
    fun isSettings(pkg: String): Boolean = pkg in SETTINGS || pkg in INSTALLERS || pkg in GUARDED
    val launchers: Set<String> get() = essentialCache.intersect(homePackages())

    /** Apps a child can open from the launcher, excluding this app. */
    fun launchableApps(): List<InstalledApp> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        @Suppress("DEPRECATION")
        val list = if (Build.VERSION.SDK_INT >= 33) pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
        else pm.queryIntentActivities(intent, 0)
        return list.map { it.activityInfo.applicationInfo }.distinctBy { it.packageName }
            .filter { it.packageName != context.packageName }
            .map { ai ->
                InstalledApp(ai.packageName, pm.getApplicationLabel(ai).toString().take(120), categoryOf(ai),
                    system = ai.packageName in ALWAYS_ESSENTIAL)
            }.sortedBy { it.label.lowercase() }
    }

    private fun categoryOf(pkg: String): String =
        runCatching { categoryOf(pm.getApplicationInfo(pkg, 0)) }.getOrDefault(KNOWN[pkg] ?: "other")

    private fun categoryOf(ai: ApplicationInfo): String {
        KNOWN[ai.packageName]?.let { return it }
        @Suppress("DEPRECATION")
        if (ai.flags and ApplicationInfo.FLAG_IS_GAME != 0) return "game"
        return when (ai.category) {
            ApplicationInfo.CATEGORY_GAME -> "game"
            ApplicationInfo.CATEGORY_SOCIAL -> "social"
            ApplicationInfo.CATEGORY_VIDEO -> "video"
            ApplicationInfo.CATEGORY_AUDIO -> "audio"
            ApplicationInfo.CATEGORY_IMAGE -> "image"
            ApplicationInfo.CATEGORY_NEWS -> "news"
            ApplicationInfo.CATEGORY_MAPS -> "maps"
            ApplicationInfo.CATEGORY_PRODUCTIVITY -> "productivity"
            else -> "other"
        }
    }

    private fun homePackages(): Set<String> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        @Suppress("DEPRECATION")
        return pm.queryIntentActivities(intent, 0).map { it.activityInfo.packageName }.toSet()
    }

    private fun computeEssential(): Set<String> = buildSet {
        add(context.packageName)
        addAll(homePackages())
        runCatching { context.getSystemService(TelecomManager::class.java)?.defaultDialerPackage }.getOrNull()?.let(::add)
        runCatching { Telephony.Sms.getDefaultSmsPackage(context) }.getOrNull()?.let(::add)
    }

    companion object {
        val CALL_APPS = setOf(
            "android", "com.android.phone", "com.android.server.telecom", "com.android.emergency",
            "com.google.android.apps.safetyhub", "com.android.incallui", "com.google.android.dialer",
            "com.android.dialer", "com.samsung.android.incallui", "com.samsung.android.dialer",
            "com.miui.voip", "com.android.contacts",
        )
        val ALWAYS_ESSENTIAL = setOf(
            "android", "com.android.systemui", "com.android.phone", "com.android.server.telecom",
            "com.android.emergency", "com.google.android.apps.safetyhub", "com.android.incallui",
            "com.google.android.dialer", "com.samsung.android.incallui", "com.android.permissioncontroller",
            "com.google.android.permissioncontroller", "com.android.vpndialogs", "com.android.settings.intelligence",
        )
        val SETTINGS = setOf("com.android.settings", "com.samsung.android.settings", "com.miui.securitycenter",
            "com.coloros.safecenter", "com.huawei.systemmanager", "com.oplus.safecenter")
        /**
         * Other places where a permission, battery rule or the app itself can be switched off: Android's
         * permission manager, Digital Wellbeing ("pause app") and the phone makers' battery and cleaner apps.
         * Only screens that name this app are closed; everything else in them keeps working.
         */
        val GUARDED = setOf("com.android.permissioncontroller", "com.google.android.permissioncontroller",
            "com.google.android.apps.wellbeing", "com.samsung.android.wellbeing", "com.samsung.android.lool",
            "com.samsung.android.sm", "com.samsung.android.sm_cn", "com.miui.powerkeeper", "com.miui.cleanmaster",
            "com.miui.permcenter", "com.oplus.battery", "com.coloros.oppoguardelf", "com.coloros.phonemanager",
            "com.transsion.phonemaster", "com.vivo.permissionmanager", "com.iqoo.secure", "com.hihonor.systemmanager")
        val INSTALLERS = setOf("com.android.packageinstaller", "com.google.android.packageinstaller",
            "com.samsung.android.packageinstaller", "com.miui.packageinstaller")

        /** Popular apps that don't declare a category in their manifest. */
        val KNOWN = mapOf(
            "com.zhiliaoapp.musically" to "video", "com.ss.android.ugc.trill" to "video",
            "com.instagram.android" to "social", "com.facebook.katana" to "social", "com.facebook.lite" to "social",
            "com.snapchat.android" to "social", "com.twitter.android" to "social", "com.reddit.frontpage" to "social",
            "com.discord" to "social", "org.telegram.messenger" to "social", "com.pinterest" to "social",
            "com.instagram.barcelona" to "social", "com.google.android.youtube" to "video",
            "com.google.android.apps.youtube.kids" to "video", "com.netflix.mediaclient" to "video",
            "net.mbc.shahid" to "video", "tv.twitch.android.app" to "video", "com.roblox.client" to "game",
            "com.mojang.minecraftpe" to "game", "com.supercell.clashofclans" to "game",
            "com.supercell.brawlstars" to "game", "com.tencent.ig" to "game", "com.dts.freefireth" to "game",
            "com.whatsapp" to "social", "com.google.android.apps.classroom" to "productivity",
            "org.khanacademy.android" to "productivity", "com.duolingo" to "productivity",
        )
    }
}
