package com.ekoehler.expressivecutout.nexora

import org.junit.Assert.*
import org.junit.Test

class MusicInteractionTest {
    @Test fun musicGestureRejectsSessionOrTrackChange(){
        val first=Any();val second=Any()
        assertTrue(MusicInteraction.sameSession(first,first,"track1","track1"))
        assertFalse(MusicInteraction.sameSession(first,second,"track1","track1"))
        assertFalse(MusicInteraction.sameSession(first,first,"track1","track2"))
        assertFalse(MusicInteraction.sameSession(null,null,null,null))
    }
    @Test fun railClampsAndRejectsBadGeometry(){
        assertEquals(0f,MusicInteraction.fraction(-5f,300f,21f)!!,0f)
        assertEquals(.5f,MusicInteraction.fraction(150f,300f,21f)!!,.0001f)
        assertEquals(1f,MusicInteraction.fraction(400f,300f,21f)!!,0f)
        assertNull(MusicInteraction.fraction(20f,40f,21f))
        assertNull(MusicInteraction.fraction(Float.NaN,300f,21f))
        assertEquals(120000L,MusicInteraction.position(.5f,240000L))
        assertNull(MusicInteraction.position(.5f,0L))
    }
    @Test fun railAndControlsAreSeparate(){
        assertTrue(MusicInteraction.railHit(150f,96f,300f,28f,1f))
        assertFalse(MusicInteraction.railHit(150f,139f,300f,28f,1f))
        assertEquals(-1,MusicInteraction.control(102f,139f,300f,28f,1f))
        assertEquals(0,MusicInteraction.control(150f,139f,300f,28f,1f))
        assertEquals(1,MusicInteraction.control(198f,139f,300f,28f,1f))
        assertNull(MusicInteraction.control(10f,139f,300f,28f,1f))
        assertNull(MusicInteraction.control(150f,96f,300f,28f,1f))
    }
    @Test fun invalidGeometryCannotTriggerControls(){
        assertNull(MusicInteraction.control(150f,Float.NaN,300f,28f,1f))
        assertNull(MusicInteraction.control(150f,139f,300f,Float.NaN,1f))
        assertFalse(MusicInteraction.railHit(150f,96f,Float.POSITIVE_INFINITY,28f,1f))
    }
    @Test fun confirmationRequiresNearbyPosition(){
        assertTrue(MusicInteraction.confirmed(121000,120000,240000))
        assertFalse(MusicInteraction.confirmed(1000,120000,240000))
        assertFalse(MusicInteraction.confirmed(-1,0,240000))
        assertFalse(MusicInteraction.confirmed(0,0,0))
    }
}
