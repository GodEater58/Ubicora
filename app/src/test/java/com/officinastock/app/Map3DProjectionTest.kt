package com.officinastock.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import androidx.compose.ui.geometry.Offset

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

    private fun box(l: Float, t: Float, r: Float, b: Float) = Map3DProjection.hull(listOf(Offset(l, t), Offset(r, t), Offset(r, b), Offset(l, b), Offset((l + r) / 2f, (t + b) / 2f)))

    @Test fun aNameBehindANearerBoxIsHiddenButNotByItsOwnBox() {
        val far = box(0f, 0f, 100f, 100f) to 1f
        val near = box(40f, 40f, 200f, 200f) to 5f
        val solids = listOf(far, near)
        assertTrue(Map3DProjection.hiddenBehind(60f, 60f, 0, solids))        // far shelf's name over the near box
        assertFalse(Map3DProjection.hiddenBehind(20f, 20f, 0, solids))       // clear of it
        assertFalse(Map3DProjection.hiddenBehind(60f, 60f, 1, solids))       // the near one is never hidden by the far one
    }

    @Test fun aTurnedShelfHidesOnlyWhatIsReallyBehindItsOutline() {
        // A diamond (a shelf turned 45°): its bounding square would cover (15, 15), its outline does not.
        val diamond = listOf(Offset(50f, 0f), Offset(100f, 50f), Offset(50f, 100f), Offset(0f, 50f))
        val solids = listOf(box(0f, 0f, 10f, 10f) to 1f, diamond to 5f)
        assertFalse(Map3DProjection.hiddenBehind(15f, 15f, 0, solids))
        assertTrue(Map3DProjection.hiddenBehind(50f, 50f, 0, solids))
        assertEquals(4, Map3DProjection.hull(diamond + Offset(50f, 50f)).size)   // inner point dropped
    }

    @Test fun aTouchPicksTheNearestBoxUnderTheFinger() {
        val solids = listOf(box(0f, 0f, 100f, 100f) to 1f, box(50f, 50f, 150f, 150f) to 5f)
        assertEquals(1, Map3DProjection.hit(75f, 75f, solids))
        assertEquals(0, Map3DProjection.hit(20f, 20f, solids))
        assertNull(Map3DProjection.hit(300f, 300f, solids))
    }

    @Test fun theCellOfAnArticleIsItsLevelFromTheBottomAndItsPosition() {
        val shelf = Placement(1, 1, "Scaffale", "A", 5f, 3f, false, width = 2f, depth = .5f, levels = 4, slots = 2)
        val h = Map3DProjection.boxHeightM(shelf.kind, shelf.levels)
        val c = Map3DProjection.cellBand(shelf, h, 1, 2)!!
        assertEquals(0f, c[0], .001f); assertEquals(1f, c[1], .001f)          // right half of the width
        assertEquals(0f, c[2], .001f); assertEquals(h / 4f, c[3], .001f)      // bottom level
        val levelOnly = Map3DProjection.cellBand(shelf, h, 4, null)!!
        assertEquals(-1f, levelOnly[0], .001f); assertEquals(1f, levelOnly[1], .001f); assertEquals(h, levelOnly[3], .001f)
        assertNull(Map3DProjection.cellBand(shelf, h, 9, 7))                  // out of range: nothing to light
        assertNull(Map3DProjection.cellBand(shelf.copy(levels = 1, slots = 1), h, 1, 1))
    }

    @Test fun aFocusAsBigAsTheRoomFramesLikeNoFocus() {
        val plain = Map3DProjection.camera(3f, 2f, 20f, 50f, 1f, 800f, 600f).project(.5f, .5f, 1f)
        val room = Map3DProjection.camera(3f, 2f, 20f, 50f, 1f, 800f, 600f, floatArrayOf(0f, 0f, 3f, 2f)).project(.5f, .5f, 1f)
        assertEquals(plain.x, room.x, .01f); assertEquals(plain.y, room.y, .01f)
    }
}
