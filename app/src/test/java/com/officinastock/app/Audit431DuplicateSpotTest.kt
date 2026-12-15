package com.officinastock.app

import org.junit.Assert.*
import org.junit.Test

/** 4.31: a duplicated structure never lands on its original or on a neighbour. */
class Audit431DuplicateSpotTest {
    private fun shelf(id:Long,x:Float,y:Float) = Placement(id,1L,"Scaffale","S$id",x,y,false,width=2f,depth=1f)

    @Test fun goesToTheRightWhenThereIsRoom() {
        val src=shelf(1,2f,4f)
        val spot=DuplicateSpot.find(src,listOf(src),12f,8f)!!
        assertEquals(4.3f,spot.x,1e-4f); assertEquals(4f,spot.y,1e-4f)
    }

    @Test fun againstTheRightWallItGoesLeft() {
        val src=shelf(1,11f,4f)
        val spot=DuplicateSpot.find(src,listOf(src),12f,8f)!!
        assertTrue(spot.x<11f-2f+1e-3f)
        assertTrue(PlanGeometry.collisions(src.copy(id=-1L,x=spot.x,y=spot.y),listOf(src)).isEmpty())
    }

    @Test fun boxedInIsRefused() {
        // Room as big as the shelf: every clamped spot is the original itself.
        val src=shelf(1,1f,.5f)
        assertNull(DuplicateSpot.find(src,listOf(src),2f,1f))
    }

    @Test fun skipsOccupiedSidesAndGoesBelow() {
        val src=shelf(1,6f,2f)
        val right=shelf(2,8.3f,2f); val left=shelf(3,3.7f,2f)
        val spot=DuplicateSpot.find(src,listOf(src,right,left),12f,8f)!!
        assertEquals(6f,spot.x,1e-4f); assertEquals(3.3f,spot.y,1e-4f)
    }
}
