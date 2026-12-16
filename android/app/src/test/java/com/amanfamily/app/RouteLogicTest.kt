package com.amanfamily.app

import com.amanfamily.app.location.RouteLogic
import com.amanfamily.app.location.RoutePoint
import com.amanfamily.app.location.SafeRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteLogicTest {
    // a straight street going east, about 1.7 km long
    private val school = SafeRoute("r1", "To school", listOf(RoutePoint(41.0, 29.0), RoutePoint(41.0, 29.01), RoutePoint(41.0, 29.02)), 200)

    @Test fun onTheWayIsFine() {
        assertNull(RouteLogic.offRoute(listOf(school), 41.0005, 29.015, 20f)) // ~55 m beside the street
    }

    @Test fun farFromTheWayIsOffRoute() {
        assertNotNull(RouteLogic.offRoute(listOf(school), 41.006, 29.015, 20f)) // ~670 m away
    }

    @Test fun poorAccuracyGivesMoreRoom() {
        // ~330 m away: off with a sharp fix, on with a vague one (margin up to 200 m)
        assertNotNull(RouteLogic.offRoute(listOf(school), 41.003, 29.015, 10f))
        assertNull(RouteLogic.offRoute(listOf(school), 41.003, 29.015, 180f))
    }

    @Test fun beyondTheEndCountsFromTheEndPoint() {
        val d = RouteLogic.distanceToRoute(school, 41.0, 29.03)
        assertTrue("was $d", d in 800.0..900.0)
    }

    @Test fun noRoutesNeverOff() {
        assertEquals(null, RouteLogic.offRoute(emptyList(), 0.0, 0.0, 5f))
    }
}
