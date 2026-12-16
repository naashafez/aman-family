package com.amanfamily.app.guard

import androidx.compose.material.icons.filled.HourglassTop
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.amanfamily.app.AmanApp
import com.amanfamily.app.MainActivity
import com.amanfamily.app.R
import com.amanfamily.app.engine.BlockReason
import com.amanfamily.app.ui.AmanTheme
import com.amanfamily.app.ui.LocaleHelper
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Friendly full-screen explanation shown when an app is blocked. */
class BlockActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(LocaleHelper.wrap(newBase))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            // Under a full lock there is nothing behind this screen to go back to.
            override fun handleOnBackPressed() { if (!Guard.get(this@BlockActivity).fullLock()) goHome() }
        })
        render(intent)
    }

    override fun onResume() {
        super.onResume()
        visible = true
    }

    override fun onPause() {
        visible = false
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        render(intent)
    }

    private fun render(i: Intent) {
        val pkg = i.getStringExtra(EXTRA_PACKAGE).orEmpty()
        val reason = runCatching { BlockReason.valueOf(i.getStringExtra(EXTRA_REASON) ?: "") }.getOrDefault(BlockReason.DAILY_LIMIT)
        val schedule = i.getStringExtra(EXTRA_SCHEDULE)
        val label = if (pkg.isEmpty()) "" else Guard.get(this).catalog.label(pkg)
        setContent { AmanTheme { BlockContent(pkg, label, reason, schedule) } }
    }

    private fun goHome() {
        startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    @Composable
    private fun BlockContent(pkg: String, label: String, reason: BlockReason, schedule: String?) {
        val app = AmanApp.get(this)
        val scope = rememberCoroutineScope()
        var sent by remember { mutableStateOf(false) }
        val (icon, title, body) = when (reason) {
            BlockReason.FULL_LOCK -> Triple(Icons.Default.Lock, R.string.block_full_title, R.string.block_full_body)
            BlockReason.LOCKED -> Triple(Icons.Default.Lock, R.string.block_locked_title, R.string.block_locked_body)
            BlockReason.SCHEDULE -> when (schedule) {
                "bedtime" -> Triple(Icons.Default.Bedtime, R.string.block_bedtime_title, R.string.block_bedtime_body)
                else -> Triple(Icons.Default.MenuBook, R.string.block_schedule_title, R.string.block_schedule_body)
            }
            BlockReason.DAILY_LIMIT -> Triple(Icons.Default.Timer, R.string.block_daily_title, R.string.block_daily_body)
            BlockReason.APP_LIMIT -> Triple(Icons.Default.Timer, R.string.block_app_limit_title, R.string.block_app_limit_body)
            BlockReason.FOCUS -> Triple(Icons.Default.MenuBook, R.string.block_focus_title, R.string.block_focus_body)
            BlockReason.PROTECTED_SETTINGS -> Triple(Icons.Default.Shield, R.string.block_settings_title, R.string.block_settings_body)
            BlockReason.APP_PENDING -> Triple(Icons.Default.HourglassTop, R.string.block_pending_title, R.string.block_pending_body)
            else -> Triple(Icons.Default.Block, R.string.block_app_title, R.string.block_app_body)
        }
        val canAsk = reason in setOf(BlockReason.DAILY_LIMIT, BlockReason.APP_LIMIT, BlockReason.APP_BLOCKED, BlockReason.CATEGORY_BLOCKED)
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(
                Modifier.fillMaxSize().systemBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(icon, null, Modifier.size(88.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.height(20.dp))
                Text(stringResource(title), style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
                if (label.isNotEmpty() && reason != BlockReason.PROTECTED_SETTINGS) {
                    Spacer(Modifier.height(6.dp))
                    Text(label, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                }
                Spacer(Modifier.height(12.dp))
                Text(stringResource(body), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(32.dp))
                val isLock = reason == BlockReason.LOCKED || reason == BlockReason.FULL_LOCK
                if (isLock) {
                    UnlockWithCode(onUnlocked = { goHome() })
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = {
                        com.amanfamily.app.call.CallActivity.start(this@BlockActivity, "parents", getString(R.string.call_my_parents), false)
                    }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.Call, null)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.call_my_parents))
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = {
                        runCatching { startActivity(Intent(Intent.ACTION_DIAL).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.Call, null)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.block_call))
                    }
                    Spacer(Modifier.height(8.dp))
                }
                if (canAsk) {
                    Button(
                        onClick = {
                            scope.launch {
                                val kind = if (reason == BlockReason.DAILY_LIMIT) "extra_time" else "unblock_app"
                                sent = runCatching {
                                    app.deviceApi.requestTime(kind, 15, pkg.takeIf { kind == "unblock_app" }, "")
                                }.isSuccess
                                DeviceSync.get(app).sync()
                            }
                        },
                        enabled = !sent,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(if (sent) R.string.block_request_sent else R.string.block_request_more)) }
                    Spacer(Modifier.height(8.dp))
                }
                if (reason != BlockReason.FULL_LOCK) {
                    OutlinedButton(onClick = {
                        startActivity(Intent(this@BlockActivity, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        finish()
                    }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.block_open_aman)) }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { goHome() }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.block_go_home)) }
                }
            }
        }
    }

    /**
     * The child asks for a one-time code; the parent's app creates it only for that request and the
     * parent reads it out. Entering it lifts the lock on the server, which every device then follows.
     */
    @Composable
    private fun UnlockWithCode(onUnlocked: () -> Unit) {
        val app = AmanApp.get(this)
        val scope = rememberCoroutineScope()
        var askedAt by remember { mutableLongStateOf(unlockAskedAt) }
        var code by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf<Throwable?>(null) }
        var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(Unit) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    nowMs = System.currentTimeMillis()
                    // The parent may also unlock from their phone: leave as soon as the lock is gone.
                    val p = Guard.get(app).policy
                    if (p != null && (p.lockUntil ?: 0) * 1000 <= nowMs) { onUnlocked(); break }
                    delay(1_000)
                }
            }
        }
        val asked = askedAt > 0 && nowMs - askedAt < 15 * 60_000
        val canAskAgain = nowMs - askedAt > 60_000
        Button(
            onClick = {
                busy = true; error = null
                scope.launch {
                    runCatching { app.deviceApi.requestTime("unlock_code", 15, null, "") }
                        .onSuccess { unlockAskedAt = System.currentTimeMillis(); askedAt = unlockAskedAt }
                        .onFailure { error = it }
                    busy = false
                }
            },
            enabled = !busy && canAskAgain, modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(if (asked) R.string.unlock_ask_again else R.string.unlock_ask)) }
        if (asked) {
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.unlock_asked), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                code, { v -> code = v.filter(Char::isDigit).map { c -> Character.forDigit(Character.digit(c, 10), 10) }.joinToString("").take(6) },
                label = { Text(stringResource(R.string.unlock_code)) }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = {
                    busy = true; error = null
                    scope.launch {
                        runCatching { app.deviceApi.unlockWithCode(code) }
                            .onSuccess {
                                unlockAskedAt = 0
                                DeviceSync.get(app).sync(force = true)
                                onUnlocked()
                            }
                            .onFailure { error = it; code = "" }
                        busy = false
                    }
                },
                enabled = !busy && code.length == 6, modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.unlock_open)) }
        }
        error?.let {
            Spacer(Modifier.height(6.dp))
            Text(com.amanfamily.app.ui.errorText(it), color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
        }
    }

    companion object {
        /** When the child last asked for a code; kept for the life of the process (shared with the overlay). */
        @Volatile var unlockAskedAt = 0L

        /** True while the block screen is actually on top (some phones refuse to open it from the background). */
        @Volatile var visible = false
            private set
        const val EXTRA_PACKAGE = "pkg"
        const val EXTRA_REASON = "reason"
        const val EXTRA_SCHEDULE = "schedule"
    }
}
