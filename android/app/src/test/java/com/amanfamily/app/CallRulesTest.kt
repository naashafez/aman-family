package com.amanfamily.app

import com.amanfamily.app.data.ContactsPolicy
import com.amanfamily.app.data.TrustedContact
import com.amanfamily.app.guard.CallRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallRulesTest {
    private val grandma = TrustedContact("Grandma", "+90 555 123 45 67")

    @Test fun trustedNumbersMatchInAnyFormat() {
        val p = ContactsPolicy(blockUnknownCalls = true, trusted = listOf(grandma))
        assertTrue(CallRules.trusted(p, "05551234567"))
        assertTrue(CallRules.trusted(p, "+905551234567"))
        assertFalse(CallRules.trusted(p, "+905551234568"))
        assertFalse(CallRules.trusted(p, ""))
    }

    @Test fun decisions() {
        val block = ContactsPolicy(blockUnknownCalls = true, alertUnknownCalls = false, trusted = listOf(grandma))
        assertEquals(CallRules.Decision(block = true, report = true), CallRules.decide(block, "+1 202 555 0100"))
        assertEquals(CallRules.Decision(block = false, report = false), CallRules.decide(block, "0555 123 45 67"))
        val alertOnly = ContactsPolicy(blockUnknownCalls = false, alertUnknownCalls = true)
        assertEquals(CallRules.Decision(block = false, report = true), CallRules.decide(alertOnly, ""))
        val off = ContactsPolicy(blockUnknownCalls = false, alertUnknownCalls = false)
        assertEquals(CallRules.Decision(block = false, report = false), CallRules.decide(off, "123456"))
    }
}
