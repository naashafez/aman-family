package com.amanfamily.app.guard

import androidx.compose.material.icons.filled.HourglassTop
import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.amanfamily.app.AmanApp
import com.amanfamily.app.R
import com.amanfamily.app.engine.BlockReason
import com.amanfamily.app.ui.AmanTheme
import com.amanfamily.app.ui.LocaleHelper
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * A full-screen cover drawn by the accessibility service itself. Some phones (Xiaomi, Oppo, Vivo,
 * some Samsung builds) silently refuse to open the block screen from the background; a window of
 * type TYPE_ACCESSIBILITY_OVERLAY is not subject to that rule, so the lock always holds. It carries
 * its own number pad for the unlock code because the keyboard can sit underneath it.
 */
class LockOverlay(private val service: AccessibilityService) {
    private val wm = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var view: ComposeView? = null
    private var owner: Owner? = null
    private val state = mutableStateOf<Shown?>(null)

    data class Shown(val pkg: String, val reason: BlockReason, val schedule: String?)

    val showing: Boolean get() = view != null
    val reason: BlockReason? get() = state.value?.reason

    fun show(pkg: String, reason: BlockReason, schedule: String?, onHome: () -> Unit) {
        state.value = Shown(pkg, reason, schedule)
        if (view != null) return
        val ctx = LocaleHelper.wrap(service)
        val o = Owner().also { it.start() }
        val v = ComposeView(ctx).apply {
            setViewTreeLifecycleOwner(o)
            setViewTreeSavedStateRegistryOwner(o)
            setContent { AmanTheme { state.value?.let { Content(it, onHome) } } }
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.OPAQUE,
        ).apply { gravity = Gravity.TOP or Gravity.START; title = TITLE }
        val added = runCatching { wm.addView(v, lp) }.isSuccess
        if (added) { view = v; owner = o } else o.stop()
    }

    fun hide() {
        val v = view ?: return
        view = null
        runCatching { wm.removeViewImmediate(v) }
        owner?.stop(); owner = null
        state.value = null
    }

    @Composable
    private fun Content(s: Shown, onHome: () -> Unit) {
        val app = AmanApp.get(service)
        val scope = rememberCoroutineScope()
        val (icon, title, body) = when (s.reason) {
            BlockReason.FULL_LOCK -> Triple(Icons.Default.Lock, R.string.block_full_title, R.string.block_full_body)
            BlockReason.LOCKED -> Triple(Icons.Default.Lock, R.string.block_locked_title, R.string.block_locked_body)
            BlockReason.SCHEDULE -> if (s.schedule == "bedtime") Triple(Icons.Default.Bedtime, R.string.block_bedtime_title, R.string.block_bedtime_body)
                else Triple(Icons.Default.MenuBook, R.string.block_schedule_title, R.string.block_schedule_body)
            BlockReason.DAILY_LIMIT -> Triple(Icons.Default.Timer, R.string.block_daily_title, R.string.block_daily_body)
            BlockReason.APP_LIMIT -> Triple(Icons.Default.Timer, R.string.block_app_limit_title, R.string.block_app_limit_body)
            BlockReason.FOCUS -> Triple(Icons.Default.MenuBook, R.string.block_focus_title, R.string.block_focus_body)
            BlockReason.PROTECTED_SETTINGS -> Triple(Icons.Default.Shield, R.string.block_settings_title, R.string.block_settings_body)
            BlockReason.APP_PENDING -> Triple(Icons.Default.HourglassTop, R.string.block_pending_title, R.string.block_pending_body)
            else -> Triple(Icons.Default.Block, R.string.block_app_title, R.string.block_app_body)
        }
        val isLock = s.reason == BlockReason.LOCKED || s.reason == BlockReason.FULL_LOCK
        val canAsk = s.reason in setOf(BlockReason.DAILY_LIMIT, BlockReason.APP_LIMIT, BlockReason.APP_BLOCKED, BlockReason.CATEGORY_BLOCKED)
        var sent by remember(s) { mutableStateOf(false) }
        Surface(Modifier.fillMaxSize().testTag("lock-overlay"), color = MaterialTheme.colorScheme.background) {
            Column(
                Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(icon, null, Modifier.size(72.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.height(16.dp))
                Text(stringResource(title), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
                if (s.pkg.isNotEmpty() && !isLock && s.reason != BlockReason.PROTECTED_SETTINGS) {
                    Spacer(Modifier.height(4.dp))
                    Text(Guard.get(service).catalog.label(s.pkg), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                }
                Spacer(Modifier.height(8.dp))
                Text(stringResource(body), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(20.dp))
                if (isLock) {
                    UnlockPad(onUnlocked = { hide(); onHome() })
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = {
                        runCatching { com.amanfamily.app.call.CallActivity.start(service, "parents", service.getString(R.string.call_my_parents), false) }
                    }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.Call, null); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.call_my_parents))
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = {
                        runCatching { service.startActivity(Intent(Intent.ACTION_DIAL).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.Call, null); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.block_call))
                    }
                }
                if (canAsk) {
                    Button(onClick = {
                        scope.launch {
                            val kind = if (s.reason == BlockReason.DAILY_LIMIT) "extra_time" else "unblock_app"
                            sent = runCatching { app.deviceApi.requestTime(kind, 15, s.pkg.takeIf { kind == "unblock_app" }, "") }.isSuccess
                        }
                    }, enabled = !sent, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(if (sent) R.string.block_request_sent else R.string.block_request_more))
                    }
                    Spacer(Modifier.height(8.dp))
                }
                if (s.reason != BlockReason.FULL_LOCK) {
                    OutlinedButton(onClick = { hide(); onHome() }, modifier = Modifier.fillMaxWidth().testTag("overlay-home")) {
                        Text(stringResource(R.string.block_go_home))
                    }
                }
            }
        }
    }

    /** Ask for a one-time code, then type it on this pad (no keyboard needed). */
    @Composable
    private fun UnlockPad(onUnlocked: () -> Unit) {
        val app = AmanApp.get(service)
        val scope = rememberCoroutineScope()
        var askedAt by remember { mutableLongStateOf(BlockActivity.unlockAskedAt) }
        var code by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf<Throwable?>(null) }
        var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
        LaunchedEffect(Unit) { while (true) { nowMs = System.currentTimeMillis(); delay(1_000) } }
        val asked = askedAt > 0 && nowMs - askedAt < 15 * 60_000
        Button(
            onClick = {
                busy = true; error = null
                scope.launch {
                    runCatching { app.deviceApi.requestTime("unlock_code", 15, null, "") }
                        .onSuccess { BlockActivity.unlockAskedAt = System.currentTimeMillis(); askedAt = BlockActivity.unlockAskedAt }
                        .onFailure { error = it }
                    busy = false
                }
            },
            enabled = !busy && nowMs - askedAt > 60_000, modifier = Modifier.fillMaxWidth().testTag("overlay-ask-code"),
        ) { Text(stringResource(if (asked) R.string.unlock_ask_again else R.string.unlock_ask)) }
        if (asked) {
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.unlock_asked), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(10.dp))
            Text(
                code.padEnd(6, '•').toCharArray().joinToString(" "),
                fontSize = 28.sp, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.testTag("overlay-code"),
            )
            Spacer(Modifier.height(10.dp))
            val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("<", "0", "ok"))
            for (row in rows) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (k in row) {
                        val m = Modifier.weight(1f).height(52.dp).testTag("key-$k")
                        when (k) {
                            "<" -> FilledTonalButton(onClick = { code = code.dropLast(1) }, modifier = m) {
                                Icon(Icons.AutoMirrored.Filled.Backspace, stringResource(R.string.unlock_code))
                            }
                            "ok" -> Button(
                                onClick = {
                                    busy = true; error = null
                                    scope.launch {
                                        runCatching { app.deviceApi.unlockWithCode(code) }
                                            .onSuccess {
                                                BlockActivity.unlockAskedAt = 0
                                                DeviceSync.get(app).sync(force = true)
                                                onUnlocked()
                                            }
                                            .onFailure { error = it; code = "" }
                                        busy = false
                                    }
                                },
                                enabled = !busy && code.length == 6, modifier = m,
                            ) { Text(stringResource(R.string.unlock_open), maxLines = 1) }
                            else -> FilledTonalButton(onClick = { if (code.length < 6) code += k }, modifier = m) { Text(k, fontSize = 20.sp) }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
        error?.let {
            Spacer(Modifier.height(6.dp))
            Text(com.amanfamily.app.ui.errorText(it), color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
        }
    }

    /** The minimum a Compose view needs when it lives in a plain window instead of an activity. */
    private class Owner : LifecycleOwner, SavedStateRegistryOwner {
        private val registry = LifecycleRegistry(this)
        private val saved = SavedStateRegistryController.create(this)
        override val lifecycle: Lifecycle get() = registry
        override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry
        fun start() {
            saved.performRestore(null)
            registry.currentState = Lifecycle.State.RESUMED
        }
        fun stop() { registry.currentState = Lifecycle.State.DESTROYED }
    }

    companion object { const val TITLE = "AmanLockOverlay" }
}
