package com.officinastock.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AskQueryTest {
    private fun item(id: Long, name: String) = StockItem(id, 1, "SKU$id", name, "Varie", 3.0, 1.0, "pz", null, "")
    private val items = listOf(item(1, "Fascette nere 200mm"), item(2, "Fascette bianche 100mm"), item(3, "Guanti nitrile M"))

    @Test fun stripsQuestionOpenersAndArticles() {
        assertEquals("fascette", AskQuery.parse("Dove sono le fascette?"))
        assertEquals("avvitatore", AskQuery.parse("dov'è l'avvitatore"))
        assertEquals("avvitatore", AskQuery.parse("Dov’è l’avvitatore?"))
        assertEquals("guanti nitrile", AskQuery.parse("quanti guanti nitrile ho"))
        assertEquals("viti", AskQuery.parse("ho ancora delle viti?"))
    }

    @Test fun keepsWordsThatOnlyStartLikeAnOpener() {
        assertEquals("hobby", AskQuery.parse("hobby"))
        assertEquals("lime", AskQuery.parse("lime"))
    }

    @Test fun blankTextGivesEmptyTerm() {
        assertEquals("", AskQuery.parse("   "))
        assertEquals("", AskQuery.parse("dove sono?"))
        assertTrue(AskQuery.matches(items, "   ").isEmpty())
    }

    @Test fun matchesFindsTheRightItemAndRespectsLimit() {
        assertEquals(listOf(3L), AskQuery.matches(items, "dove sono i guanti?").map { it.id })
        assertEquals(2, AskQuery.matches(items, "fascette").size)
        assertEquals(1, AskQuery.matches(items, "fascette", limit = 1).size)
        assertTrue(AskQuery.matches(items, "martello").isEmpty())
    }
}
