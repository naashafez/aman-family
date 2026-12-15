package com.amanfamily.app.ui.child

import android.os.Build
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhonelinkLock
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.amanfamily.app.AmanApp
import com.amanfamily.app.BuildConfig
import com.amanfamily.app.R
import com.amanfamily.app.Routes
import com.amanfamily.app.data.Role
import com.amanfamily.app.guard.Push
import com.amanfamily.app.guard.SyncWorker
import com.amanfamily.app.resetTo
import com.amanfamily.app.ui.LanguagePicker
import com.amanfamily.app.ui.errorText
import kotlinx.coroutines.launch
import java.util.TimeZone

@Composable
fun PairScreen(nav: NavHostController) {
    val ctx = LocalContext.current
    val app = AmanApp.get(ctx)
    val scope = rememberCoroutineScope()
    var code by remember { mutableStateOf("") }
    var name by remember { mutableStateOf(Build.MODEL ?: "Android") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Throwable?>(null) }

    Column(
        Modifier.fillMaxSize().systemBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Spacer(Modifier.height(16.dp))
        Icon(Icons.Default.PhonelinkLock, null, Modifier.size(64.dp), tint = MaterialTheme.colorScheme.primary)
        Text(stringResource(R.string.pair_title), style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
        Text(stringResource(R.string.pair_desc), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
        LanguagePicker()
        OutlinedTextField(code, { code = it.filter(Char::isDigit).map { c -> Character.forDigit(Character.digit(c, 10), 10) }.joinToString("").take(8) }, Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.pairing_code)) }, singleLine = true,
            textStyle = MaterialTheme.typography.headlineMedium.copy(fontFamily = FontFamily.Monospace, letterSpacing = 6.sp, textAlign = TextAlign.Center),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
        OutlinedTextField(name, { name = it.take(80) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.device_name)) }, singleLine = true)
        error?.let { Text(errorText(it), color = MaterialTheme.colorScheme.error) }
        Button(
            onClick = {
                busy = true; error = null
                scope.launch {
                    try {
                        val r = app.deviceApi.pair(code, name.trim().ifBlank { "Android" }, "${Build.MANUFACTURER} ${Build.MODEL}".take(80),
                            "Android ${Build.VERSION.RELEASE}", BuildConfig.VERSION_NAME, TimeZone.getDefault().id)
                        app.prefs.deviceToken = r.token
                        app.prefs.protectedSince = System.currentTimeMillis()
                        app.prefs.saveState(r.state())
                        app.prefs.role = Role.CHILD
                        app.prefs.setupUntil = System.currentTimeMillis() + 30 * 60_000
                        SyncWorker.schedule(app)
                        Push.register(app)
                        nav.resetTo(Routes.SETUP)
                    } catch (e: Exception) {
                        error = e
                    } finally {
                        busy = false
                    }
                }
            },
            enabled = code.length == 8 && !busy, modifier = Modifier.fillMaxWidth().height(52.dp),
        ) {
            if (busy) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp) else Text(stringResource(R.string.link))
        }
        TextButton(onClick = { app.prefs.role = Role.NONE; nav.resetTo(Routes.WELCOME) }) { Text(stringResource(R.string.change_role)) }
    }
}
