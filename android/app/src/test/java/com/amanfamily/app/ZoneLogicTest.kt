package com.amanfamily.app

import com.amanfamily.app.location.Zone
import com.amanfamily.app.location.ZoneLogic
import com.amanfamily.app.location.distanceM
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ZoneLogicTest {
    private val home = Zone("h", "Home", 41.0082, 28.9784, 150)

    @Test fun distanceIsInMetres() {
        // 0.001 degree of latitude is about 111 m
        assertEquals(111.2, distanceM(41.0, 29.0, 41.001, 29.0), 0.5)
    }

    @Test fun arrivingAndLeavingAreReportedOnce() {
        val (inside, hits) = ZoneLogic.evaluate(listOf(home), emptySet(), 41.0083, 28.9785, 20f)
        assertEquals(setOf("h"), inside)
        assertEquals("enter", hits.single().action)
        // still inside: nothing new
        assertTrue(ZoneLogic.evaluate(listOf(home), inside, 41.0084, 28.9784, 20f).second.isEmpty())
        // a fix just past the edge does not count as leaving (GPS jitter)
        val edge = ZoneLogic.evaluate(listOf(home), inside, 41.0082 + 0.0016, 28.9784, 20f)
        assertEquals(setOf("h"), edge.first)
        assertTrue(edge.second.isEmpty())
        // clearly away: left
        val away = ZoneLogic.evaluate(listOf(home), inside, 41.02, 28.9784, 20f)
        assertTrue(away.first.isEmpty())
        assertEquals("leave", away.second.single().action)
    }

    @Test fun aVeryRoughFixDoesNotCountAsArriving() {
        assertTrue(ZoneLogic.evaluate(listOf(home), emptySet(), 41.0082, 28.9784, 2000f).first.isEmpty())
    }
}
