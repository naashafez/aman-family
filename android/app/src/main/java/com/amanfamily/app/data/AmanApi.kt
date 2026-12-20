package com.amanfamily.app.data

/** Typed access to the AMAN server. One instance per token kind (parent or device). */
class AmanApi(val client: ApiClient) {
    // ---- parent: account
    suspend fun register(email: String, password: String, name: String, locale: String): AuthResponse =
        client.post("/v1/auth/register", mapOf("email" to email, "password" to password, "name" to name,
            "locale" to locale), auth = false)

    suspend fun login(email: String, password: String): AuthResponse =
        client.post("/v1/auth/login", mapOf("email" to email, "password" to password), auth = false)

    suspend fun logout() = client.send("POST", "/v1/auth/logout")
    suspend fun me(): MeResponse = client.get("/v1/me")
    suspend fun setLocale(locale: String) = client.send("PATCH", "/v1/me", mapOf("locale" to locale))
    suspend fun setPushToken(token: String) = client.send("PUT", "/v1/me/push-token", mapOf("token" to token))
    suspend fun exportData(): String = client.raw("GET", "/v1/me/export")
    suspend fun deleteAccount() = client.send("DELETE", "/v1/me")

    // ---- parent: family
    suspend fun family(): Family = client.get("/v1/family")
    suspend fun setPin(pin: String) = client.send("PUT", "/v1/family/pin", mapOf("pin" to pin))
    suspend fun invite(): CodeResponse = client.post("/v1/family/invites")
    suspend fun join(code: String) = client.send("POST", "/v1/family/join", mapOf("code" to code))
    suspend fun removeGuardian(id: String) = client.send("DELETE", "/v1/family/guardians/$id")

    // ---- parent: children
    suspend fun addChild(name: String, birthYear: Int?, avatar: String): ChildSummary =
        client.post("/v1/children", mapOf("name" to name, "birth_year" to birthYear, "avatar" to avatar))

    suspend fun child(id: String): ChildSummary = client.get("/v1/children/$id")
    suspend fun updateChild(id: String, name: String, birthYear: Int?, avatar: String) =
        client.send("PATCH", "/v1/children/$id", mapOf("name" to name, "birth_year" to birthYear, "avatar" to avatar))

    suspend fun deleteChild(id: String) = client.send("DELETE", "/v1/children/$id")
    suspend fun savePolicy(id: String, policy: Policy): PolicyResponse = client.put("/v1/children/$id/policy", policy)
    /** [deviceId] null locks (or with 0 minutes, opens) every device of the child. */
    suspend fun lock(id: String, minutes: Int, full: Boolean = false, deviceId: String? = null) =
        client.send("POST", "/v1/children/$id/lock",
            if (deviceId == null) mapOf("minutes" to minutes, "full" to full)
            else mapOf("minutes" to minutes, "full" to full, "device_id" to deviceId))
    suspend fun givePoints(id: String, delta: Int, reason: String = "") =
        client.send("POST", "/v1/children/$id/points", mapOf("delta" to delta, "reason" to reason))

    /** Answer a new app on the child's phone: allow it, or keep it blocked. */
    suspend fun appDecision(id: String, pkg: String, allow: Boolean) =
        client.send("POST", "/v1/children/$id/apps/decision", mapOf("package" to pkg, "allow" to allow))
    /** Make the child's phone ring loudly, even on silent. */
    suspend fun findPhone(id: String) {
        val r: FindOut = client.post("/v1/children/$id/find", emptyMap<String, String>())
        if (r.devices == 0) throw ApiException(0, "child_offline")  // the push may still reach it; say so honestly
    }
    suspend fun bonus(id: String, minutes: Int) = client.send("POST", "/v1/children/$id/bonus", mapOf("minutes" to minutes))
    suspend fun pairingCode(id: String): CodeResponse = client.post("/v1/children/$id/pairing-code")
    suspend fun weeklyReport(): WeeklyReport = client.get("/v1/reports/weekly")
    suspend fun monthlyReport(): WeeklyReport = client.get("/v1/reports/monthly")

    suspend fun usage(id: String, days: Int = 7): UsageReport = client.get("/v1/children/$id/usage?days=$days")
    suspend fun unlinkDevice(id: String) = client.send("DELETE", "/v1/devices/$id")

    // ---- parent: requests, tasks, notifications
    suspend fun requests(status: String = "pending"): RequestsResponse = client.get("/v1/requests?status=$status")
    suspend fun decide(id: String, approve: Boolean, minutes: Int?): DecideResult =
        client.post("/v1/requests/$id/decide", mapOf("approve" to approve, "minutes" to minutes))

    suspend fun tasks(childId: String): TasksResponse = client.get("/v1/children/$childId/tasks")
    suspend fun addTask(childId: String, title: String, rewardMinutes: Int, rewardPoints: Int) =
        client.send("POST", "/v1/children/$childId/tasks",
            mapOf("title" to title, "reward_minutes" to rewardMinutes, "reward_points" to rewardPoints))

    suspend fun decideTask(id: String, approve: Boolean) = client.send("POST", "/v1/tasks/$id/decide", mapOf("approve" to approve))
    suspend fun deleteTask(id: String) = client.send("DELETE", "/v1/tasks/$id")
    suspend fun notifications(alertsOnly: Boolean = false): EventsResponse =
        client.get("/v1/notifications?alerts_only=$alertsOnly&limit=100")

    suspend fun markRead() = client.send("POST", "/v1/notifications/read")
    suspend fun clearNotification(id: String) = client.send("DELETE", "/v1/notifications/$id")
    suspend fun clearNotifications() = client.send("DELETE", "/v1/notifications")

    // ---- device
    suspend fun pair(code: String, name: String, model: String, os: String, appVersion: String, tz: String): PairResponse =
        client.post("/v1/device/pair", mapOf("code" to code, "name" to name, "model" to model, "os_version" to os,
            "app_version" to appVersion, "timezone" to tz), auth = false)

    suspend fun deviceState(): DeviceState = client.get("/v1/device/state")

    suspend fun redeem(minutes: Int) = client.send("POST", "/v1/device/redeem", mapOf("minutes" to minutes))
    suspend fun setDevicePushToken(token: String) = client.send("PUT", "/v1/device/push-token", mapOf("token" to token))
    suspend fun uploadApps(apps: List<InstalledApp>) = client.send("PUT", "/v1/device/apps", AppsUpload(apps))
    suspend fun uploadUsage(u: UsageUpload) = client.send("PUT", "/v1/device/usage", u)
    suspend fun uploadHealth(h: DeviceHealth) = client.send("PUT", "/v1/device/health", h)
    suspend fun deviceEvent(kind: String, pkg: String? = null, detail: String = "") =
        client.send("POST", "/v1/device/events", mapOf("kind" to kind, "package" to pkg, "detail" to detail))

    suspend fun requestTime(kind: String, minutes: Int, pkg: String?, reason: String) =
        client.send("POST", "/v1/device/requests", mapOf("kind" to kind, "minutes" to minutes, "package" to pkg, "reason" to reason))

    /** Opens a locked phone with the one-time code the parent created on request. */
    suspend fun unlockWithCode(code: String) = client.send("POST", "/v1/device/unlock", mapOf("code" to code))

    suspend fun withdrawRequest(id: String) = client.send("DELETE", "/v1/device/requests/$id")
    suspend fun submitTask(id: String, note: String) = client.send("POST", "/v1/device/tasks/$id/submit", mapOf("note" to note))
    suspend fun deviceUnlink() = client.send("POST", "/v1/device/unlink")
}
