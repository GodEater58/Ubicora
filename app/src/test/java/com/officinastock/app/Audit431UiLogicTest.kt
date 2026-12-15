package com.officinastock.app

import org.junit.Assert.*
import org.junit.Test

/** 4.31: burst quantity last step and the guided-pick "Salta" rule (plain logic). */
class Audit431UiLogicTest {
    private fun stop(id: Long, skipped: Boolean) = PickStop(PickLine(id, 1.0, skipped),
        StockItem(id, 1, "S$id", "A$id", "Ricambi", 10.0, 1.0, "pz", null, ""), null)

    @Test fun burstLastStepReachesTheFractionalRemainder() {
        assertEquals(2.0, BurstQty.more(1.0, 2.5), 0.0)
        assertEquals(2.5, BurstQty.more(2.0, 2.5), 0.0)
        assertEquals(2.5, BurstQty.more(2.5, 2.5), 0.0)
    }

    @Test fun skipOnlyWhenItCanChangeTheNextArticle() {
        assertFalse(PickRoute.canSkip(emptyList()))
        assertFalse(PickRoute.canSkip(listOf(stop(1, false))))
        assertTrue(PickRoute.canSkip(listOf(stop(1, false), stop(2, false))))
        assertFalse(PickRoute.canSkip(listOf(stop(1, false), stop(2, true))))
        assertFalse(PickRoute.canSkip(listOf(stop(1, true), stop(2, true))))
    }
}
