package com.officinastock.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Map3DProjectionTest {
    private fun at(x: Float, y: Float, z: Float, yaw: Float = 0f, pitch: Float = 50f) =
        Map3DProjection.project(x, y, z, 10f, 6f, yaw, pitch, 1f, 800f, 600f)

    @Test fun roomCentreProjectsToCanvasCentre() {
        val p = at(5f, 3f, 0f, yaw = 37f, pitch = 45f)
        assertEquals(400f, p.x, .01f)
        assertEquals(300f, p.y, .01f)
    }

    @Test fun higherPointIsHigherOnScreen() {
        assertTrue(at(5f, 3f, 2f).y < at(5f, 3f, 0f).y)
    }

    @Test fun yawQuarterTurnMovesEastToSouthOnScreen() {
        val flat = at(6f, 3f, 0f, yaw = 0f, pitch = 90f)
        assertTrue(flat.x > 400f); assertEquals(300f, flat.y, .01f)
        val turned = at(6f, 3f, 0f, yaw = 90f, pitch = 90f)
        assertEquals(400f, turned.x, .01f); assertTrue(turned.y > 300f)
    }

    @Test fun nearerBoxHasMoreDepth() {
        val far = at(5f, 1f, 0f); val near = at(5f, 5f, 0f)
        assertTrue(near.depth > far.depth)
        // Seen from the other side the order flips.
        assertTrue(at(5f, 1f, 0f, yaw = 180f).depth > at(5f, 5f, 0f, yaw = 180f).depth)
    }

    @Test fun tinyCanvasDoesNotBreak() {
        val p = Map3DProjection.project(1f, 1f, 1f, 10f, 6f, 10f, 40f, 1f, 1f, 1f)
        assertTrue(p.x.isFinite() && p.y.isFinite())
    }

    @Test fun flatKindsAreNotExtruded() {
        assertEquals(0f, Map3DProjection.boxHeightM("Porta", 3), 0f)
        assertEquals(2.4f, Map3DProjection.boxHeightM("Scaffale", 10), 0f)
        assertEquals(.9f, Map3DProjection.boxHeightM("Scaffale", 1), 0f)
    }

    @Test fun aNameBehindANearerBoxIsHiddenButNotByItsOwnBox() {
        val far = androidx.compose.ui.geometry.Rect(0f, 0f, 100f, 100f) to 1f
        val near = androidx.compose.ui.geometry.Rect(40f, 40f, 200f, 200f) to 5f
        val solids = listOf(far, near)
        assertTrue(Map3DProjection.hiddenBehind(60f, 60f, 0, solids))        // far shelf's name over the near box
        assertFalse(Map3DProjection.hiddenBehind(20f, 20f, 0, solids))       // clear of it
        assertFalse(Map3DProjection.hiddenBehind(60f, 60f, 1, solids))       // the near one is never hidden by the far one
    }
}
