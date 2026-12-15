package com.amanfamily.app

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.amanfamily.app.data.Role
import com.amanfamily.app.ui.AmanTheme
import com.amanfamily.app.ui.LocaleHelper
import com.amanfamily.app.ui.WelcomeScreen
import com.amanfamily.app.ui.child.ChildHomeScreen
import com.amanfamily.app.ui.child.ParentAccessScreen
import com.amanfamily.app.ui.child.PairScreen
import com.amanfamily.app.ui.child.SetupScreen
import com.amanfamily.app.ui.parent.AuthScreen
import com.amanfamily.app.ui.parent.ChildDetailScreen
import com.amanfamily.app.ui.parent.NotificationsScreen
import com.amanfamily.app.ui.parent.ParentHomeScreen
import com.amanfamily.app.ui.parent.RequestsScreen
import com.amanfamily.app.ui.parent.SettingsScreen

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(LocaleHelper.wrap(newBase))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        openChat.value = intent?.getStringExtra(com.amanfamily.app.chat.Chat.EXTRA_CONV)
        setContent { AmanTheme { AmanNav() } }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra(com.amanfamily.app.chat.Chat.EXTRA_CONV)?.let { openChat.value = it }
    }

    companion object {
        /** A conversation to open, from a message notification. */
        val openChat = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    }

    override fun onResume() {
        super.onResume()
        com.amanfamily.app.call.Calls.ensureConnected(this)
        val app = AmanApp.get(this)
        if (app.prefs.role != Role.NONE) lifecycleScope.launch {
            com.amanfamily.app.update.Updater.check(app)
        }
    }
}

object Routes {
    const val WELCOME = "welcome"
    const val AUTH = "parent/auth"
    const val HOME = "parent/home"
    const val CHILD = "parent/child/{id}"
    fun child(id: String) = "parent/child/$id"
    const val REQUESTS = "parent/requests"
    const val NOTIFICATIONS = "parent/notifications"
    const val SETTINGS = "parent/settings"
    const val PAIR = "child/pair"
    const val SETUP = "child/setup"
    const val KID_HOME = "child/home"
    const val PARENT_ACCESS = "child/parent"
    const val CHATS = "chat"
    const val CHAT = "chat/{conv}"
    const val MAP = "parent/map"
    const val REPORT = "parent/report"
    const val MAP_CHILD = "parent/map/{id}"
    fun map(id: String) = "parent/map/$id"
}

fun startRoute(app: AmanApp): String = when (app.prefs.role) {
    Role.NONE -> Routes.WELCOME
    Role.PARENT -> if (app.prefs.parentToken != null) Routes.HOME else Routes.AUTH
    Role.CHILD -> when {
        app.prefs.deviceToken == null -> Routes.PAIR
        else -> Routes.KID_HOME
    }
}

fun NavHostController.resetTo(route: String) = navigate(route) { popUpTo(0) { inclusive = true } }

@Composable
private fun AmanNav() {
    val nav = rememberNavController()
    val app = AmanApp.get(androidx.compose.ui.platform.LocalContext.current)
    val expired by app.sessionExpired.collectAsState()
    LaunchedEffect(expired) {
        if (expired) { app.ackSessionExpired(); nav.resetTo(Routes.AUTH) }
    }
    val chat by MainActivity.openChat.collectAsState()
    LaunchedEffect(chat) {
        val c = chat ?: return@LaunchedEffect
        MainActivity.openChat.value = null
        if (app.prefs.role != Role.NONE) nav.navigate(com.amanfamily.app.ui.chat.chatRoute(c))
    }
    NavHost(nav, startDestination = startRoute(app)) {
        composable(Routes.WELCOME) { WelcomeScreen(nav) }
        composable(Routes.AUTH) { AuthScreen(nav) }
        composable(Routes.HOME) { ParentHomeScreen(nav) }
        composable(Routes.CHILD) { ChildDetailScreen(nav, it.arguments?.getString("id").orEmpty()) }
        composable(Routes.REQUESTS) { RequestsScreen(nav) }
        composable(Routes.NOTIFICATIONS) { NotificationsScreen(nav) }
        composable(Routes.SETTINGS) { SettingsScreen(nav) }
        composable(Routes.PAIR) { PairScreen(nav) }
        composable(Routes.SETUP) { SetupScreen(nav) }
        composable(Routes.KID_HOME) { ChildHomeScreen(nav) }
        composable(Routes.PARENT_ACCESS) { ParentAccessScreen(nav) }
        composable(Routes.REPORT) { com.amanfamily.app.ui.parent.ReportScreen(nav) }
        composable(Routes.MAP) { com.amanfamily.app.ui.parent.LocationScreen(nav, null) }
        composable(Routes.MAP_CHILD) { com.amanfamily.app.ui.parent.LocationScreen(nav, it.arguments?.getString("id")) }
        composable(Routes.CHATS) { com.amanfamily.app.ui.chat.ChatListScreen(nav, app.prefs.role == Role.CHILD) }
        composable(Routes.CHAT) {
            com.amanfamily.app.ui.chat.ChatScreen(nav, android.net.Uri.decode(it.arguments?.getString("conv").orEmpty()),
                isChild = app.prefs.role == Role.CHILD, isParent = app.prefs.role == Role.PARENT)
        }
    }
}
