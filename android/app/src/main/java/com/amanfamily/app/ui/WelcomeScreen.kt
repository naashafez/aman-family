package com.amanfamily.app.ui

import android.app.Activity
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChildCare
import androidx.compose.material.icons.filled.FamilyRestroom
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.amanfamily.app.AmanApp
import com.amanfamily.app.R
import com.amanfamily.app.Routes
import com.amanfamily.app.data.Role

@Composable
fun WelcomeScreen(nav: NavHostController) {
    val ctx = LocalContext.current
    val app = AmanApp.get(ctx)
    Column(
        Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Spacer(Modifier.height(24.dp))
        Icon(Icons.Default.Shield, null, Modifier.size(72.dp), tint = MaterialTheme.colorScheme.primary)
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineLarge)
        Text(stringResource(R.string.welcome_tagline), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
        LanguagePicker()
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.welcome_question), style = MaterialTheme.typography.titleMedium)
        RoleCard(Icons.Default.FamilyRestroom, stringResource(R.string.role_parent), stringResource(R.string.role_parent_desc)) {
            app.prefs.role = Role.PARENT
            nav.navigate(Routes.AUTH) { popUpTo(Routes.WELCOME) { inclusive = true } }
        }
        RoleCard(Icons.Default.ChildCare, stringResource(R.string.role_child), stringResource(R.string.role_child_desc)) {
            app.prefs.role = Role.CHILD
            nav.navigate(Routes.PAIR) { popUpTo(Routes.WELCOME) { inclusive = true } }
        }
        Text(stringResource(R.string.welcome_privacy), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun LanguagePicker() {
    val ctx = LocalContext.current
    val app = AmanApp.get(ctx)
    val current = LocaleHelper.current(ctx)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("ar" to "العربية", "tr" to "Türkçe", "en" to "English").forEach { (code, label) ->
            FilterChip(selected = current == code, onClick = {
                if (code != current) {
                    app.prefs.language = code
                    (ctx as? Activity)?.recreate()
                }
            }, label = { Text(label) })
        }
    }
}

@Composable
private fun RoleCard(icon: ImageVector, title: String, desc: String, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Icon(icon, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
            Column {
                Text(title, style = MaterialTheme.typography.titleLarge)
                Text(desc, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
