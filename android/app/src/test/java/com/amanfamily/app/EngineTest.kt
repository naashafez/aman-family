package com.amanfamily.app

import com.amanfamily.app.data.AppRule
import com.amanfamily.app.data.Grant
import com.amanfamily.app.data.Policy
import com.amanfamily.app.data.Schedule
import com.amanfamily.app.data.WebPolicy
import com.amanfamily.app.engine.BlockReason
import com.amanfamily.app.engine.DnsPacket
import com.amanfamily.app.engine.DomainFilter
import com.amanfamily.app.engine.EngineInput
import com.amanfamily.app.engine.Pin
import com.amanfamily.app.engine.PolicyEngine
import com.amanfamily.app.engine.UsageCalculator
import com.amanfamily.app.engine.UsageCalculator.Ev
import com.amanfamily.app.engine.UsageCalculator.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class EngineTest {
    // 2026-12-14 is a Monday (ISO 1).
    private fun at(h: Int, m: Int = 0, day: Int = 14) = LocalDateTime.of(2026, 12, day, h, m)

    private fun input(
        p: Policy, now: LocalDateTime = at(15), total: Int = 0, apps: Map<String, Int> = emptyMap(),
        grants: List<Grant> = emptyList(), pin: Long = 0, focus: Long = 0,
    ) = EngineInput(p, now, 1_000_000L, total, apps, grants, pin, focus)

    private val bedtime = Schedule("bed", "bedtime", days = listOf(1, 2, 3, 4, 5, 6, 7), start = "21:30", end = "07:00")
    private val schoolNights = Schedule("bed", "bedtime", days = listOf(7, 1, 2, 3, 4), start = "21:30", end = "07:00")

    @Test fun newAppWaitsForParents() {
        val p = Policy()
        val waiting = EngineInput(p, at(15), 1_000_000L, 0, emptyMap(), emptyList(), pendingApps = setOf("new.game"))
        assertEquals(BlockReason.APP_PENDING, PolicyEngine.decide(waiting, "new.game", "game", false).reason)
        assertTrue(PolicyEngine.decide(waiting, "other.app", "other", false).allowed)
        // the phone itself, the parent PIN and "always allowed" still win
        assertTrue(PolicyEngine.decide(waiting, "new.game", "game", essential = true).allowed)
        assertTrue(PolicyEngine.decide(waiting.copy(pinUnlockedUntilMs = 2_000_000L), "new.game", "game", false).allowed)
        assertTrue(PolicyEngine.decide(waiting.copy(policy = p.copy(alwaysAllowed = listOf("new.game"))), "new.game", "game", false).allowed)
    }

    @Test fun dailyLimitWithBonus() {
        val p = Policy(dailyLimitMinutes = 60)
        assertTrue(PolicyEngine.decide(input(p, total = 59), "a.b", "other", false).allowed)
        val d = PolicyEngine.decide(input(p, total = 60), "a.b", "other", false)
        assertEquals(BlockReason.DAILY_LIMIT, d.reason)
        val g = listOf(Grant(15, null, "request"))
        assertEquals(5, PolicyEngine.decide(input(p, total = 70, grants = g), "a.b", "other", false).remainingMinutes)
        // a grant for one app does not extend the whole day
        assertFalse(PolicyEngine.decide(input(p, total = 70, grants = listOf(Grant(30, "x.y"))), "a.b", "other", false).allowed)
    }

    @Test fun weekendLimitUsesWeekendDays() {
        val p = Policy(dailyLimitMinutes = 60, weekendLimitMinutes = 120, weekendDays = listOf(5, 6))
        val friday = at(12, day = 18)
        assertEquals(120, PolicyEngine.todayLimit(p, friday, emptyList()))
        assertEquals(60, PolicyEngine.todayLimit(p, at(12), emptyList()))
        assertNull(PolicyEngine.todayLimit(Policy(dailyLimitMinutes = null), at(12), emptyList()))
    }

    @Test fun dayLimitsReplaceDailyAndWeekend() {
        // Monday first; day 18 is a Friday (ISO 5)
        val p = Policy(dailyLimitMinutes = 60, weekendLimitMinutes = 120, dayLimits = listOf(10, 20, 30, 40, 200, null, 70))
        assertEquals(200, PolicyEngine.todayLimit(p, at(12, day = 18), emptyList()))
        assertEquals(215, PolicyEngine.todayLimit(p, at(12, day = 18), listOf(Grant(15, null, "request"))))
        assertNull(PolicyEngine.todayLimit(p, at(12, day = 19), emptyList()))
    }

    @Test fun overnightScheduleSpansMidnight() {
        assertTrue(PolicyEngine.isActive(bedtime, at(22)))
        assertTrue(PolicyEngine.isActive(bedtime, at(6, 59)))
        assertFalse(PolicyEngine.isActive(bedtime, at(7)))
        assertFalse(PolicyEngine.isActive(bedtime, at(21, 29)))
        // Sun-Thu school nights: Friday 23:00 is free, Saturday 02:00 (Friday night) is free,
        // Monday 02:00 belongs to Sunday night and is blocked.
        assertFalse(PolicyEngine.isActive(schoolNights, at(23, day = 18)))
        assertFalse(PolicyEngine.isActive(schoolNights, at(2, day = 19)))
        assertTrue(PolicyEngine.isActive(schoolNights, at(2, day = 14)))
        assertEquals(30, PolicyEngine.minutesUntilEnd(bedtime, at(6, 30)))
        assertEquals(570, PolicyEngine.minutesUntilEnd(bedtime, at(21, 30)))
    }

    @Test fun scheduleBlocksExceptAllowedAndEssential() {
        val study = Schedule("s", "study", days = listOf(1), start = "16:00", end = "18:00",
            allowedPackages = listOf("org.khanacademy.android"))
        val p = Policy(dailyLimitMinutes = null, schedules = listOf(study, bedtime))
        val d = PolicyEngine.decide(input(p, now = at(17)), "com.roblox.client", "game", false)
        assertEquals(BlockReason.SCHEDULE, d.reason)
        assertEquals("s", d.schedule?.id)
        assertTrue(PolicyEngine.decide(input(p, now = at(17)), "org.khanacademy.android", "productivity", false).allowed)
        assertTrue(PolicyEngine.decide(input(p, now = at(17)), "com.android.dialer", "other", true).allowed)
        assertTrue(PolicyEngine.decide(input(p, now = at(19)), "com.roblox.client", "game", false).allowed)
        // disabled schedules are ignored
        val off = p.copy(schedules = listOf(study.copy(enabled = false)))
        assertTrue(PolicyEngine.decide(input(off, now = at(17)), "com.roblox.client", "game", false).allowed)
    }

    @Test fun examOutranksStudyWhenOverlapping() {
        val study = Schedule("s", "study", days = listOf(1), start = "16:00", end = "18:00")
        val exam = Schedule("e", "exam", days = listOf(1), start = "17:00", end = "19:00")
        assertEquals("e", PolicyEngine.activeSchedule(listOf(study, exam), at(17, 30))?.id)
    }

    @Test fun appRulesCategoriesAndGrants() {
        val p = Policy(dailyLimitMinutes = 300, blockedCategories = listOf("social"), appRules = listOf(
            AppRule("com.zhiliaoapp.musically", "block"),
            AppRule("com.roblox.client", "limit", 30),
            AppRule("com.whatsapp", "allow")))
        assertEquals(BlockReason.APP_BLOCKED, PolicyEngine.decide(input(p), "com.zhiliaoapp.musically", "video", false).reason)
        assertEquals(BlockReason.CATEGORY_BLOCKED, PolicyEngine.decide(input(p), "com.instagram.android", "social", false).reason)
        assertTrue(PolicyEngine.decide(input(p), "com.whatsapp", "social", false).allowed)
        assertEquals(10, PolicyEngine.decide(input(p, apps = mapOf("com.roblox.client" to 20)), "com.roblox.client", "game", false).remainingMinutes)
        assertEquals(BlockReason.APP_LIMIT,
            PolicyEngine.decide(input(p, apps = mapOf("com.roblox.client" to 30)), "com.roblox.client", "game", false).reason)
        val unblock = listOf(Grant(20, "com.zhiliaoapp.musically", "request"))
        assertTrue(PolicyEngine.decide(input(p, grants = unblock, apps = mapOf("com.zhiliaoapp.musically" to 5)),
            "com.zhiliaoapp.musically", "video", false).allowed)
    }

    @Test fun lockPinPauseAndFocus() {
        val p = Policy(dailyLimitMinutes = null, lockUntil = 2_000L) // epoch seconds -> 2_000_000 ms > now
        assertEquals(BlockReason.LOCKED, PolicyEngine.decide(input(p), "a.b", "other", false).reason)
        assertTrue(PolicyEngine.decide(input(p, pin = 2_000_000L), "a.b", "other", false).allowed)
        assertTrue(PolicyEngine.decide(input(p.copy(paused = true)), "a.b", "other", false).allowed)
        assertTrue(PolicyEngine.decide(input(p.copy(lockUntil = 999L)), "a.b", "other", false).allowed)
        val free = Policy(dailyLimitMinutes = null)
        assertEquals(BlockReason.FOCUS, PolicyEngine.decide(input(free, focus = 1_500_000L), "a.b", "game", false).reason)
        assertTrue(PolicyEngine.decide(input(free, focus = 1_500_000L), "a.b", "productivity", false).allowed)
        assertTrue(PolicyEngine.decide(input(p.copy(alwaysAllowed = listOf("a.b"))), "a.b", "other", false).allowed)
    }

    @Test fun usageCalculatorCountsForegroundTime() {
        val min = 60_000L
        val day = 0L
        val ev = listOf(
            Ev(-10 * min, "com.game", Kind.RESUMED), // started before midnight
            Ev(5 * min, "com.game", Kind.PAUSED),
            Ev(6 * min, "com.launcher", Kind.RESUMED),
            Ev(7 * min, "com.video", Kind.RESUMED),
            Ev(20 * min, "com.video", Kind.SCREEN_OFF),
            Ev(30 * min, "com.chat", Kind.RESUMED),
        )
        val r = UsageCalculator.compute(ev, day, 40 * min, setOf("com.launcher"))
        assertEquals(5, r.minutes("com.game"))
        assertEquals(13, r.minutes("com.video"))
        assertEquals(10, r.minutes("com.chat"))
        assertEquals(0, r.minutes("com.launcher"))
        assertEquals(28, r.totalMinutes)
        assertEquals("com.chat", r.currentPkg)
    }

    @Test fun domainFilter() {
        val f = DomainFilter(WebPolicy(blockedCategories = listOf("social"), blockedDomains = listOf("bad.example"),
            allowedDomains = listOf("kids.facebook.com")))
        assertTrue(f.check("www.instagram.com.") is DomainFilter.Verdict.Block)
        assertTrue(f.check("cdn.bad.example") is DomainFilter.Verdict.Block)
        assertTrue(f.check("notbad.example") is DomainFilter.Verdict.Allow)
        assertTrue(f.check("kids.facebook.com") is DomainFilter.Verdict.Allow)
        assertTrue(f.check("www.google.com") is DomainFilter.Verdict.Rewrite)
        assertTrue(f.check("www.google.com.tr") is DomainFilter.Verdict.Rewrite)
        assertTrue(f.check("accounts.google.com") is DomainFilter.Verdict.Allow)
        assertTrue(f.check("m.youtube.com") is DomainFilter.Verdict.Rewrite)
        assertEquals("1.1.1.3", f.upstream.first())
        assertTrue(DomainFilter(WebPolicy(enabled = false, blockedDomains = listOf("bad.example"))).check("bad.example") is DomainFilter.Verdict.Allow)
    }

    @Test fun dnsPacketRoundTrip() {
        val query = buildQuery("www.Example.com", DnsPacket.TYPE_A)
        val q = DnsPacket.parse(query, query.size)!!
        assertEquals("www.Example.com", q.name)
        assertEquals(DnsPacket.TYPE_A, q.qtype)
        assertEquals(40000, q.srcPort)
        val nx = DnsPacket.answer(q, null)
        assertEquals(0x1234, DnsPacket.u16(nx, 0))
        assertEquals(3, nx[3].toInt() and 0x0F)
        val a = DnsPacket.answer(q, byteArrayOf(1, 2, 3, 4))
        assertEquals(1, DnsPacket.u16(a, 6))
        assertEquals(listOf<Byte>(1, 2, 3, 4), a.takeLast(4))
        val ip = DnsPacket.wrap(q, a)
        assertEquals(0, DnsPacket.checksum(ip, 0, 20)) // valid header checksum
        assertEquals(53, DnsPacket.u16(ip, 20))
        assertEquals(40000, DnsPacket.u16(ip, 22))
        assertEquals(listOf<Byte>(10, 0, 0, 1), ip.copyOfRange(12, 16).toList())
        assertEquals(listOf<Byte>(10, 0, 0, 2), ip.copyOfRange(16, 20).toList())
        val aaaa = buildQuery("www.google.com", DnsPacket.TYPE_AAAA)
        val q6 = DnsPacket.parse(aaaa, aaaa.size)!!
        assertEquals(0, DnsPacket.u16(DnsPacket.answer(q6, byteArrayOf(1, 2, 3, 4)), 6))
        assertNull(DnsPacket.parse(ByteArray(10), 10))
    }

    @Test fun pinMatchesServerFormat() {
        // Generated by the server: security.hash_pin("4826", bytes(range(16)))
        val stored = "pbkdf2_sha256\$120000\$000102030405060708090a0b0c0d0e0f\$" +
            "2497e41fe56f78db046c2e2fbe82320c17b011b2b08d811adbde38e56a33d656"
        assertTrue(Pin.verify(stored, "4826"))
        assertFalse(Pin.verify(stored, "0000"))
        assertFalse(Pin.verify("garbage", "4826"))
        assertFalse(Pin.verify(null, "4826"))
    }

    private fun buildQuery(name: String, qtype: Int): ByteArray {
        val dns = java.io.ByteArrayOutputStream()
        dns.write(byteArrayOf(0x12, 0x34, 0x01, 0x00, 0, 1, 0, 0, 0, 0, 0, 0))
        name.split('.').forEach { dns.write(it.length); dns.write(it.toByteArray()) }
        dns.write(0)
        dns.write(byteArrayOf(0, qtype.toByte(), 0, 1))
        val payload = dns.toByteArray()
        val total = 28 + payload.size
        val p = ByteArray(total)
        p[0] = 0x45; p[2] = (total shr 8).toByte(); p[3] = total.toByte(); p[8] = 64; p[9] = 17
        byteArrayOf(10, 0, 0, 2).copyInto(p, 12)
        byteArrayOf(10, 0, 0, 1).copyInto(p, 16)
        p[20] = (40000 shr 8).toByte(); p[21] = 40000.toByte(); p[22] = 0; p[23] = 53
        p[24] = ((8 + payload.size) shr 8).toByte(); p[25] = (8 + payload.size).toByte()
        payload.copyInto(p, 28)
        return p
    }

    @Test fun fullLockCoversHomeScreenButNotCalls() {
        val p = Policy(dailyLimitMinutes = null, lockUntil = 2_000L, lockFull = true)
        val launcher = PolicyEngine.decide(input(p), "com.miui.home", "other", essential = true)
        assertEquals(BlockReason.FULL_LOCK, launcher.reason)
        assertTrue(PolicyEngine.decide(input(p), "com.android.incallui", "other", true, callApp = true).allowed)
        // The parent PIN, an expired lock or a normal lock leave the home screen alone.
        assertTrue(PolicyEngine.decide(input(p, pin = 2_000_000L), "com.miui.home", "other", true).allowed)
        assertTrue(PolicyEngine.decide(input(p.copy(lockUntil = 999L)), "com.miui.home", "other", true).allowed)
        assertTrue(PolicyEngine.decide(input(p.copy(lockFull = false)), "com.miui.home", "other", true).allowed)
    }
}
