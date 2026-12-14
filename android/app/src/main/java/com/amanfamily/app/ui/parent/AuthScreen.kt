package com.amanfamily.app.ui.parent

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
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.amanfamily.app.AmanApp
import com.amanfamily.app.R
import com.amanfamily.app.Routes
import com.amanfamily.app.data.Role
import com.amanfamily.app.guard.Push
import com.amanfamily.app.guard.SyncWorker
import com.amanfamily.app.resetTo
import com.amanfamily.app.ui.LanguagePicker
import com.amanfamily.app.ui.LocaleHelper
import com.amanfamily.app.ui.errorText
import kotlinx.coroutines.launch

@Composable
fun AuthScreen(nav: NavHostController) {
    val ctx = LocalContext.current
    val app = AmanApp.get(ctx)
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var name by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Throwable?>(null) }
    val register = tab == 1
    val valid = email.contains('@') && password.length >= (if (register) 8 else 1) && (!register || name.isNotBlank())

    fun submit() {
        busy = true; error = null
        scope.launch {
            try {
                val r = if (register) app.parentApi.register(email.trim(), password, name.trim(), LocaleHelper.current(ctx))
                else app.parentApi.login(email.trim(), password)
                app.prefs.parentToken = r.token
                app.prefs.parentName = r.account.name
                app.prefs.role = Role.PARENT
                SyncWorker.schedule(app)
                Push.register(app)
                nav.resetTo(Routes.HOME)
            } catch (e: Exception) {
                error = e
            } finally {
                busy = false
            }
        }
    }

    Column(
        Modifier.fillMaxSize().systemBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Spacer(Modifier.height(12.dp))
        Icon(Icons.Default.Shield, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
        Text(stringResource(R.string.parent_account), style = MaterialTheme.typography.headlineMedium)
        LanguagePicker()
        SecondaryTabRow(selectedTabIndex = tab) {
            Tab(tab == 0, { tab = 0; error = null }, text = { Text(stringResource(R.string.sign_in)) })
            Tab(tab == 1, { tab = 1; error = null }, text = { Text(stringResource(R.string.create_account)) })
        }
        if (register) OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.your_name)) }, singleLine = true)
        OutlinedTextField(email, { email = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.email)) },
            singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
        OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.password)) },
            singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
            supportingText = { if (register) Text(stringResource(R.string.password_hint)) },
            trailingIcon = {
                IconButton(onClick = { show = !show }) {
                    Icon(if (show) Icons.Default.VisibilityOff else Icons.Default.Visibility, stringResource(R.string.show_password))
                }
            })
        error?.let { Text(errorText(it), color = MaterialTheme.colorScheme.error) }
        Button(onClick = ::submit, enabled = valid && !busy, modifier = Modifier.fillMaxWidth().height(52.dp)) {
            if (busy) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
            else Text(stringResource(if (register) R.string.create_account else R.string.sign_in))
        }
        TextButton(onClick = { app.prefs.role = Role.NONE; nav.resetTo(Routes.WELCOME) }) {
            Text(stringResource(R.string.change_role))
        }
    }
}
