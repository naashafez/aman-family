package com.amanfamily.app.guard

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.amanfamily.app.AmanApp
import com.amanfamily.app.R
import com.amanfamily.app.data.Role
import com.amanfamily.app.engine.BlockReason
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * Enforcement point on the child's device. Android tells this service which app is in the
 * foreground; when the policy says no, the child is sent home and shown the block screen.
 * It also keeps the device in sync while it runs. The service is enabled by the user in
 * Settings > Accessibility and is fully disclosed in the setup screens.
 */
class GuardAccessibilityService : AccessibilityService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var loop: Job? = null
    @Volatile private var foreground: String? = null
    @Volatile private var lastBlockAt = 0L
    @Volatile private var lastBlockedPkg: String? = null
    @Volatile private var launchRefused = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var guard: Guard
    private lateinit var app: AmanApp
    private lateinit var overlay: LockOverlay

    override fun onServiceConnected() {
        super.onServiceConnected()
        app = AmanApp.get(this)
        guard = Guard.get(this)
        guard.catalog.refresh()
        overlay = LockOverlay(this)
        running = true
        current = this
        app.prefs.guardEverOn = true
        OwnerMode.apply(this)
        runCatching { registerReceiver(shutdown, android.content.IntentFilter(Intent.ACTION_SHUTDOWN)) }
        loop = scope.launch {
            var tick = 0
            while (isActive) {
                if (app.prefs.role == Role.CHILD) {
                    if (tick % 2 == 0) DeviceSync.get(app).sync()
                    com.amanfamily.app.call.Calls.ensureConnected(app)
                    guard.usage.invalidate()
                    foreground?.let { recheck(it) }
                    if (app.prefs.vpnWanted && !DnsVpnService.running && Protection.vpnPrepared(app)) DnsVpnService.start(app)
                }
                tick++
                delay(30_000)
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (!::app.isInitialized || app.prefs.role != Role.CHILD) return
        event.packageName?.toString()?.let { if (it in com.amanfamily.app.engine.RiskScanner.CHAT_APPS) scanForRisk(event, it) }
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            event.eventType != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        // Our own cover window also reports events under our package name; only real screens count.
        if (pkg == packageName && AmanApp.resumedScreens == 0) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            // Ignore keyboards and system overlays so they don't mask the real foreground app.
            if (pkg != "com.android.systemui" && !guard.catalog.isKeyboard(pkg)) foreground = pkg
        }
        // Our own screens (including the block screen) are never re-checked.
        if (pkg == packageName) { hideOverlay(); return }
        if (guard.fullLock()) {
            // Full lock: every window except calls (and the shade or keyboard) is covered.
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
                pkg != "com.android.systemui" && !guard.catalog.isKeyboard(pkg)) check(pkg)
            return
        }
        if (guard.catalog.isSettings(pkg)) {
            // Android's own "allow?" questions from this app must stay usable.
            if (event.className?.toString()?.contains("GrantPermissions") == true) return
            // Settings pages often open inside the same screen (no new window): look again when the content
            // changes, at most a few times a second, so a toggle for this app is never reachable.
            val now = android.os.SystemClock.uptimeMillis()
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || now - lastSettingsCheck > 350) {
                lastSettingsCheck = now
                protectSettings(pkg)
            }
            return
        }
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) check(pkg)
    }

    private fun check(pkg: String) {
        guard.noticeUnknown(pkg)
        val d = guard.decide(pkg)
        if (!d.allowed) block(pkg, d.reason ?: BlockReason.DAILY_LIMIT, d.schedule?.kind)
        else if (overlay.showing) hideOverlay()
    }

    private fun hideOverlay() = mainHandler.post { if (::overlay.isInitialized) overlay.hide() }

    private fun showOverlay(pkg: String, reason: BlockReason, schedule: String?) = mainHandler.post {
        Log.i(TAG, "cover $pkg reason=$reason")
        overlay.show(pkg, reason, schedule) { performGlobalAction(GLOBAL_ACTION_HOME) }
    }

    /**
     * Some phones quietly refuse to open the block screen from the background. A moment after asking
     * for it, look again: if it is not on top and the app in front is still not allowed, cover it.
     */
    private fun verifyBlocked(pkg: String) = mainHandler.postDelayed({
        if (BlockActivity.visible || AmanApp.resumedScreens > 0) return@postDelayed
        val fg = foreground ?: pkg
        if (fg == packageName || guard.catalog.isCallApp(fg)) return@postDelayed
        scope.launch {
            val d = guard.decide(fg)
            if (!d.allowed) {
                launchRefused = true // from now on cover at once instead of waiting
                showOverlay(fg, d.reason ?: BlockReason.DAILY_LIMIT, d.schedule?.kind)
            }
        }
    }, VERIFY_DELAY_MS)

    private fun recheck(pkg: String) {
        if (pkg == packageName) return
        if (guard.catalog.isSettings(pkg) && !guard.fullLock()) return
        check(pkg)
    }

    /**
     * Stops the child from switching protection off: screens in Settings or the package
     * installer that mention this app (app info, accessibility toggle, device admin, uninstall)
     * are closed unless a guardian unlocked the device with the PIN.
     */
    private var lastSettingsCheck = 0L

    private fun protectSettings(pkg: String) {
        val p = guard.policy ?: return
        if (!p.uninstallProtection) return
        val input = guard.input() ?: return
        if (input.pinUnlockedUntilMs > input.nowEpochMs || app.prefs.setupUntil > input.nowEpochMs) return
        if (com.amanfamily.app.update.Updater.installing(this)) return // our own update is being installed
        val root = rootInActiveWindow ?: return
        val names = listOf(getString(R.string.app_name), getString(R.string.app_name_latin), getString(R.string.a11y_service_label))
        val hit = try { names.any { containsText(root, it) } } finally { @Suppress("DEPRECATION") root.recycle() }
        if (hit) {
            block(pkg, BlockReason.PROTECTED_SETTINGS, null)
            scope.launch { DeviceSync.get(app).report("tamper_attempt", pkg) }
        }
    }

    private fun containsText(root: AccessibilityNodeInfo, text: String): Boolean {
        val found = root.findAccessibilityNodeInfosByText(text)
        val hit = found.isNotEmpty()
        @Suppress("DEPRECATION") found.forEach { it.recycle() }
        return hit
    }

    private fun block(pkg: String, reason: BlockReason, scheduleName: String?) {
        val now = System.currentTimeMillis()
        val full = reason == BlockReason.FULL_LOCK
        if (pkg == lastBlockedPkg && now - lastBlockAt < (if (full) 400 else 1_500)) return
        lastBlockAt = now
        lastBlockedPkg = pkg
        Log.i(TAG, "block $pkg reason=$reason")
        if (overlay.showing || launchRefused || forceOverlay()) {
            // Already covered (or the block screen cannot be opened on this phone): just keep the cover current.
            showOverlay(pkg, reason, scheduleName)
            return
        }
        val intent = Intent(this, BlockActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            .putExtra(BlockActivity.EXTRA_PACKAGE, pkg)
            .putExtra(BlockActivity.EXTRA_REASON, reason.name)
            .putExtra(BlockActivity.EXTRA_SCHEDULE, scheduleName)
        if (full) {
            // The home screen is covered too, so there is nowhere to send the child first.
            mainHandler.post { runCatching { startActivity(intent) } }
            verifyBlocked(pkg)
            return
        }
        performGlobalAction(GLOBAL_ACTION_HOME)
        app.prefs.incrementBlocked(LocalDate.now().toString())
        // The HOME action is carried out asynchronously by the system; opening the block screen at
        // once lets the launcher land on top of it. Open it once the launcher is in front.
        mainHandler.postDelayed({ runCatching { startActivity(intent) } }, BLOCK_SCREEN_DELAY_MS)
        verifyBlocked(pkg)
        if (reason == BlockReason.DAILY_LIMIT) scope.launch { DeviceSync.get(app).report("limit_reached", throttleMs = 6 * 3_600_000L) }
    }

    // ------------------------------------------------------------ risk alerts (on-device only)
    private var lastRiskScan = 0L
    private val seenRisk = LinkedHashSet<Int>()

    /**
     * Reads the chat on screen (and what the child types) in chat apps and looks for signs of grooming,
     * bullying or self-harm. Only the category is reported; the text itself never leaves the phone.
     */
    private fun scanForRisk(event: AccessibilityEvent, pkg: String) {
        if (guard.policy?.riskAlerts == false) return
        val texts = ArrayList<String>()
        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> if (!event.isPassword) event.text.joinToString(" ").takeIf { it.isNotBlank() }?.let(texts::add)
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                val t = android.os.SystemClock.uptimeMillis()
                if (t - lastRiskScan < 3_000) return
                lastRiskScan = t
                val root = runCatching { rootInActiveWindow }.getOrNull() ?: return
                collectTexts(root, texts, intArrayOf(400))
            }
            else -> return
        }
        if (texts.isEmpty()) return
        scope.launch {
            for (s in texts) {
                for (cat in com.amanfamily.app.engine.RiskScanner.scan(s)) {
                    val key = s.hashCode() * 31 + cat.hashCode()
                    val fresh = synchronized(seenRisk) {
                        if (seenRisk.size > 500) seenRisk.remove(seenRisk.first())
                        seenRisk.add(key)
                    }
                    if (fresh) DeviceSync.get(app).report("risk_alert", pkg, cat, throttleMs = 30 * 60_000, throttleKey = "risk:$pkg:$cat")
                }
            }
        }
    }

    private fun collectTexts(n: AccessibilityNodeInfo, out: MutableList<String>, budget: IntArray) {
        if (budget[0]-- <= 0) return
        n.text?.toString()?.takeIf { it.length in 3..2000 && !n.isPassword }?.let(out::add)
        for (i in 0 until n.childCount) {
            val c = runCatching { n.getChild(i) }.getOrNull() ?: continue
            collectTexts(c, out, budget)
            if (budget[0] <= 0) return
        }
    }

    /** The child switches the phone off: tell the parents in the few seconds Android gives us. */
    private val shutdown = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: android.content.Context, i: Intent) {
            if (!::app.isInitialized || app.prefs.role != Role.CHILD || app.prefs.deviceToken == null) return
            val pending = goAsync()
            scope.launch {
                try {
                    kotlinx.coroutines.withTimeoutOrNull(4_000) { runCatching { app.deviceApi.deviceEvent("power_off") } }
                } finally { pending.finish() }
            }
        }
    }

    override fun onInterrupt() = Unit

    /** Test hook: a file only adb (run-as) can create makes the service use the cover straight away. */
    private fun forceOverlay() = java.io.File(filesDir, "force-overlay").exists()

    override fun onDestroy() {
        if (::overlay.isInitialized) overlay.hide()
        running = false
        stoppedAt = android.os.SystemClock.uptimeMillis()
        if (current === this) current = null
        runCatching { unregisterReceiver(shutdown) }
        scope.cancel()
        mainHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    companion object {
        private const val TAG = "AmanGuard"
        private const val BLOCK_SCREEN_DELAY_MS = 400L
        private const val VERIFY_DELAY_MS = 1_500L
        @Volatile var running = false
            private set
        /** When Android last stopped the service (uptime), so a restart in progress is not taken for a stall. */
        @Volatile var stoppedAt = 0L
            private set
        @Volatile private var current: GuardAccessibilityService? = null

        /** One of our own screens (block screen, call, the app) came to the front: lift the cover. */
        fun ourScreenShown() { current?.hideOverlay() }

        /** Re-evaluate the app on screen now, e.g. right after a push brought new rules or a lock. */
        fun recheckNow() {
            val s = current ?: return
            s.guard.usage.invalidate()
            s.foreground?.let { pkg -> s.scope.launch { s.recheck(pkg) } }
        }
    }
}
