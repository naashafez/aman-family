package com.amanfamily.app.guard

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.amanfamily.app.AmanApp
import com.amanfamily.app.MainActivity
import com.amanfamily.app.R
import com.amanfamily.app.engine.BlockReason
import com.amanfamily.app.ui.AmanTheme
import com.amanfamily.app.ui.LocaleHelper
import kotlinx.coroutines.launch

/** Friendly full-screen explanation shown when an app is blocked. */
class BlockActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(LocaleHelper.wrap(newBase))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = goHome()
        })
        render(intent)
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
            BlockReason.LOCKED -> Triple(Icons.Default.Lock, R.string.block_locked_title, R.string.block_locked_body)
            BlockReason.SCHEDULE -> when (schedule) {
                "bedtime" -> Triple(Icons.Default.Bedtime, R.string.block_bedtime_title, R.string.block_bedtime_body)
                else -> Triple(Icons.Default.MenuBook, R.string.block_schedule_title, R.string.block_schedule_body)
            }
            BlockReason.DAILY_LIMIT -> Triple(Icons.Default.Timer, R.string.block_daily_title, R.string.block_daily_body)
            BlockReason.APP_LIMIT -> Triple(Icons.Default.Timer, R.string.block_app_limit_title, R.string.block_app_limit_body)
            BlockReason.FOCUS -> Triple(Icons.Default.MenuBook, R.string.block_focus_title, R.string.block_focus_body)
            BlockReason.PROTECTED_SETTINGS -> Triple(Icons.Default.Shield, R.string.block_settings_title, R.string.block_settings_body)
            else -> Triple(Icons.Default.Block, R.string.block_app_title, R.string.block_app_body)
        }
        val canAsk = reason in setOf(BlockReason.DAILY_LIMIT, BlockReason.APP_LIMIT, BlockReason.APP_BLOCKED, BlockReason.CATEGORY_BLOCKED)
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(
                Modifier.fillMaxSize().systemBarsPadding().padding(28.dp),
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
                OutlinedButton(onClick = {
                    startActivity(Intent(this@BlockActivity, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    finish()
                }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.block_open_aman)) }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { goHome() }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.block_go_home)) }
            }
        }
    }

    companion object {
        const val EXTRA_PACKAGE = "pkg"
        const val EXTRA_REASON = "reason"
        const val EXTRA_SCHEDULE = "schedule"
    }
}
