package com.officinastock.app

import org.junit.Assert.*
import org.junit.Test

/** 4.31: audit fixes on the floor-plan map, without Android. */
class Audit431MapTest {
    private fun place(id: Long, kind: String, x: Float, y: Float, w: Float, d: Float) =
        Placement(id, 1, kind, "$kind $id", x, y, false, w, d, 0f)

    @Test fun aTapPicksTheRealStructureNotTheNewestFlatOne() {
        val shelf = place(1, "Scaffale", 5f, 5f, 2f, .75f)
        val corridor = place(2, "Corridoio", 5f, 5f, 3f, 1.2f)   // created later, drawn over the shelf
        val door = place(3, "Porta", 6.2f, 5f, .9f, .2f)
        assertEquals(1L, PlanGeometry.hitTest(PointMetres(5f, 5f), listOf(shelf, corridor, door))?.id)
        // On the shelf, inside the door's margin only: the exact hit wins.
        assertEquals(1L, PlanGeometry.hitTest(PointMetres(5.9f, 5.2f), listOf(shelf, door))?.id)
        // On the corridor only: the corridor.
        assertEquals(2L, PlanGeometry.hitTest(PointMetres(6.4f, 5.5f), listOf(shelf, corridor))?.id)
        // Two real structures overlapping: the newest, as before.
        assertEquals(4L, PlanGeometry.hitTest(PointMetres(5f, 5f), listOf(shelf, place(4, "Banco", 5f, 5f, 1f, 1f)))?.id)
        assertNull(PlanGeometry.hitTest(PointMetres(-1f, 5f), listOf(shelf, corridor)))
    }

    @Test fun nextLabelNeverOverflows() {
        assertEquals("S12345678901234567891", PlanGeometry.nextLabel("S12345678901234567890"))
        assertEquals("S0100", PlanGeometry.nextLabel("S0099"))
        assertEquals("S100000000000000000000", PlanGeometry.nextLabel("S99999999999999999999"))
    }

    @Test fun anUnroutedWalkGivesNoMetres() {
        val gate = Placement(1, 1, "Cancello", "ingresso", 5f, 9.9f, false, 2f, .2f, 0f)
        val target = place(2, "Scaffale", 5f, 2f, 1.25f, .65f)
        val box = listOf(Wall(2, 1, 3f, 1f, 7f, 1f, "m"), Wall(3, 1, 7f, 1f, 7f, 3f, "m"), Wall(4, 1, 7f, 3f, 3f, 3f, "m"), Wall(5, 1, 3f, 3f, 3f, 1f, "m"))
        val shut = MapRoute.walk(listOf(gate, target), target, box, 10f, 10f)!!
        assertFalse(shut.routed)
        val text = MapRoute.describe(shut)
        assertEquals("Percorso indicativo: nessun passaggio libero trovato", text)
        assertFalse(text.contains(" m "))
    }

    @Test fun aOneMetreGapStaysOpenInALargeRoom() {
        // 100 × 60 m: the grid cell grows to 0.45 m. The wall sits on a column of cell centres, the gap is 30.1–31.1 m.
        val x = 49.725f
        val walls = listOf(Wall(1, 1, x, 0f, x, 30.1f, "m"), Wall(2, 1, x, 31.1f, x, 60f, "m"))
        val gate = Placement(1, 1, "Cancello", "ingresso", 2f, 30.6f, false, 2f, .2f, 90f)
        val target = place(2, "Scaffale", 90f, 30.6f, 1.25f, .65f)
        val walk = MapRoute.walk(listOf(gate, target), target, walls, 100f, 60f)!!
        assertTrue("a 1 m opening is passable", walk.routed)
        for ((a, b) in walk.path.zipWithNext()) for (w in walls) assertFalse("goes through the wall", MapPath.crosses(a, b, w))
        // Closed wall: no way through, and a step across the thin wall is never taken.
        val closed = MapRoute.walk(listOf(gate, target), target, listOf(Wall(3, 1, x, 0f, x, 60f, "m")), 100f, 60f)!!
        assertFalse(closed.routed)
    }
}
