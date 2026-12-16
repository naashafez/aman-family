package com.amanfamily.app.guard

import android.util.Log
import com.amanfamily.app.AmanApp
import com.amanfamily.app.BuildConfig
import com.amanfamily.app.data.Role
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Optional Firebase Cloud Messaging. Built in only when the AMAN_FCM_* Gradle properties are set;
 * otherwise the apps keep working with periodic sync (child every 30-60 s, parent alerts every 15 min).
 * Messages are data-only: the parent app builds a localized notification itself and the child app
 * fetches its new rules at once.
 */
object Push {
    private const val TAG = "AmanPush"

    val configured: Boolean
        get() = BuildConfig.FCM_APP_ID.isNotBlank() && BuildConfig.FCM_API_KEY.isNotBlank() &&
            BuildConfig.FCM_PROJECT_ID.isNotBlank() && BuildConfig.FCM_SENDER_ID.isNotBlank()

    fun init(app: AmanApp) {
        if (!configured) return
        runCatching {
            if (FirebaseApp.getApps(app).isEmpty()) {
                FirebaseApp.initializeApp(app, FirebaseOptions.Builder()
                    .setApplicationId(BuildConfig.FCM_APP_ID)
                    .setApiKey(BuildConfig.FCM_API_KEY)
                    .setProjectId(BuildConfig.FCM_PROJECT_ID)
                    .setGcmSenderId(BuildConfig.FCM_SENDER_ID)
                    .build())
            }
        }.onFailure { Log.w(TAG, "Firebase init failed", it) }
        register(app)
    }

    /** Fetch the current token and send it to the server for the signed-in role. */
    fun register(app: AmanApp) {
        com.amanfamily.app.call.Calls.ensureConnected(app)
        if (!configured || FirebaseApp.getApps(app).isEmpty() || app.prefs.role == Role.NONE) return
        runCatching {
            FirebaseMessaging.getInstance().token.addOnSuccessListener { token ->
                app.scope.launch { upload(app, token) }
            }
        }.onFailure { Log.w(TAG, "token request failed", it) }
    }

    suspend fun upload(app: AmanApp, token: String) {
        runCatching {
            when (app.prefs.role) {
                Role.PARENT -> if (app.prefs.parentToken != null) app.parentApi.setPushToken(token)
                Role.CHILD -> if (app.prefs.deviceToken != null) app.deviceApi.setDevicePushToken(token)
                Role.NONE -> Unit
            }
        }.onFailure { Log.w(TAG, "token upload failed", it) }
    }

    /** Called for every incoming message (also from tests). */
    suspend fun handle(app: AmanApp, data: Map<String, String>) {
        when {
            data["type"] == "sync" && app.prefs.role == Role.CHILD -> {
                DeviceSync.get(app).sync(force = true)
                GuardAccessibilityService.recheckNow()
            }
            data["type"] == "alert" && app.prefs.role == Role.PARENT -> SyncWorker.pollParentAlerts(app)
            // An incoming call: connect to the call hub, which rings this phone as soon as it is there.
            data["type"] == "update" && app.prefs.role == Role.CHILD -> com.amanfamily.app.update.Updater.auto(app, askedByParent = true)
            data["type"] == "find" && app.prefs.role == Role.CHILD -> com.amanfamily.app.guard.FindPhone.start(app)
            data["type"] == "locate" && app.prefs.role == Role.CHILD -> com.amanfamily.app.location.Locator.share(app, "request")
            data["type"] == "location" && app.prefs.role == Role.PARENT ->
                data["child_id"]?.let { com.amanfamily.app.location.FamilyLocation.onNotice(it) }
            data["type"] == "call" -> com.amanfamily.app.call.Calls.ensureConnected(app)
            // A new family message (never its content: that is end-to-end encrypted).
            data["type"] == "chat" -> {
                com.amanfamily.app.call.Calls.ensureConnected(app)
                com.amanfamily.app.chat.Chat.onNotice(app, com.amanfamily.app.chat.Notice(data["conv"].orEmpty(), 0, "", "push", null))
            }
        }
    }
}

class AmanMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        val app = AmanApp.get(this)
        app.scope.launch { Push.upload(app, token) }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val app = AmanApp.get(this)
        // Runs on a background thread with a short time budget: finish the work before returning.
        runBlocking { withTimeoutOrNull(15_000) { Push.handle(app, message.data) } }
    }
}
