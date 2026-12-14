package com.officinastock.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MapDistanceTest {
    @Test fun lengthSumsSegments() {
        val path = listOf(PointMetres(0f, 0f), PointMetres(3f, 0f), PointMetres(3f, 4f))
        assertEquals(7f, MapRoute.lengthMetres(path), 0.001f)
    }

    @Test fun emptyOrSinglePointIsZero() {
        assertEquals(0f, MapRoute.lengthMetres(emptyList()), 0f)
        assertEquals(0f, MapRoute.lengthMetres(listOf(PointMetres(1f, 1f))), 0f)
    }

    @Test fun stepsAreMetresOver075() {
        assertEquals(16, MapRoute.steps(12f))
        assertEquals(0, MapRoute.steps(0f))
    }

    @Test fun noWalkNoText() = assertNull(MapRoute.distanceText(null))
}
