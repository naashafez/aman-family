package com.amanfamily.app

import com.amanfamily.app.data.AmanApi
import com.amanfamily.app.data.ApiClient
import com.amanfamily.app.data.ApiException
import com.amanfamily.app.data.AppRule
import com.amanfamily.app.data.AppUsage
import com.amanfamily.app.data.DeviceHealth
import com.amanfamily.app.data.InstalledApp
import com.amanfamily.app.data.UsageUpload
import com.amanfamily.app.engine.BlockReason
import com.amanfamily.app.engine.EngineInput
import com.amanfamily.app.engine.Pin
import com.amanfamily.app.engine.PolicyEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.time.LocalDateTime

/**
 * End-to-end check of the app's real API client against a running AMAN server.
 * Runs only when AMAN_TEST_SERVER is set (CI starts the server), e.g. http://127.0.0.1:8765
 */
class ServerIntegrationTest {
    private val url = System.getenv("AMAN_TEST_SERVER")

    @Test fun parentAndChildFlow() = runBlocking {
        assumeTrue("AMAN_TEST_SERVER not set", url != null)
        var parentToken: String? = null
        var deviceToken: String? = null
        val parent = AmanApi(ApiClient(url!!, { parentToken }))
        val device = AmanApi(ApiClient(url, { deviceToken }))
        val email = "it-${System.nanoTime()}@example.com"

        // parent signs up, adds a child, sets PIN and rules
        parentToken = parent.register(email, "integration-pass-1", "Parent", "ar").token
        val child = parent.addChild("Lina", 2016, "cat")
        parent.setPin("2580")
        val detail = parent.child(child.id)
        val policy = detail.policy!!.copy(dailyLimitMinutes = 60,
            appRules = listOf(AppRule("com.roblox.client", "limit", 20), AppRule("com.zhiliaoapp.musically", "block")))
        assertEquals(detail.policyVersion + 1, parent.savePolicy(child.id, policy).version)

        // child phone pairs and receives the policy and PIN hash
        val code = parent.pairingCode(child.id).code
        val paired = device.pair(code, "Lina phone", "Test Model", "Android 15", "2.0.0", "Asia/Riyadh")
        deviceToken = paired.token
        val state = device.deviceState()
        assertEquals("Lina", state.child.name)
        assertEquals(60, state.policy.dailyLimitMinutes)
        assertTrue(Pin.verify(state.pinHash, "2580"))

        // the engine on the phone enforces what the parent set
        val input = EngineInput(state.policy, LocalDateTime.of(2026, 12, 15, 12, 0), 0, 30,
            mapOf("com.roblox.client" to 20), state.grants)
        assertEquals(BlockReason.APP_LIMIT, PolicyEngine.decide(input, "com.roblox.client", "game", false).reason)
        assertEquals(BlockReason.APP_BLOCKED, PolicyEngine.decide(input, "com.zhiliaoapp.musically", "video", false).reason)
        assertTrue(PolicyEngine.decide(input, "org.khanacademy.android", "productivity", false).allowed)

        // phone uploads apps, usage and health; parent sees them
        device.uploadApps(listOf(InstalledApp("com.roblox.client", "Roblox", "game")))
        device.uploadUsage(UsageUpload(state.day, 45, listOf(AppUsage("com.roblox.client", "Roblox", 20, "game")), 2))
        device.uploadHealth(DeviceHealth(accessibility = true, usageAccess = true, vpn = true, deviceAdmin = true, timezone = "Asia/Riyadh"))
        val seen = parent.child(child.id)
        assertEquals(45, seen.today.usedMinutes)
        assertEquals("com.roblox.client", seen.apps.single().`package`)
        assertTrue(seen.devices.single().health!!.vpn)
        assertEquals("com.roblox.client", parent.usage(child.id).topApps.first().`package`)

        // extra-time request round trip
        device.requestTime("extra_time", 30, null, "finish homework video")
        val req = parent.requests().requests.single()
        parent.decide(req.id, true, 20)
        val after = device.deviceState()
        assertEquals(20, after.grants.sumOf { it.minutes })
        assertEquals(80, PolicyEngine.todayLimit(after.policy, LocalDateTime.of(2026, 12, 15, 12, 0), after.grants))

        // task with reward
        parent.addTask(child.id, "Read 10 pages", 15, 5)
        val task = device.deviceState().tasks.single()
        device.submitTask(task.id, "done")
        parent.decideTask(task.id, true)
        assertEquals(5, device.deviceState().child.points)

        // alerts reach the parent; unlinking revokes the phone
        assertTrue(parent.notifications(alertsOnly = true).events.any { it.kind == "time_request" })
        parent.unlinkDevice(seen.devices.single().id)
        val err = runCatching { device.deviceState() }.exceptionOrNull() as ApiException
        assertEquals(401, err.status)
        assertFalse(Pin.verify(state.pinHash, "0000"))
        parent.deleteAccount()
    }
}
