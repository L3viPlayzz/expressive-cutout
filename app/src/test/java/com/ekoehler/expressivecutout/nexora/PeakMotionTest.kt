package com.ekoehler.expressivecutout.nexora

import org.junit.Assert.*
import org.junit.Test

class PeakMotionTest {
    @Test fun batteryPercentRejectsUnknownAndOverflow(){
        assertEquals(50,ChargeRate.percent(1,2))
        assertEquals(100,ChargeRate.percent(Int.MAX_VALUE,Int.MAX_VALUE))
        assertNull(ChargeRate.percent(-1,100))
        assertNull(ChargeRate.percent(101,100))
        assertNull(ChargeRate.percent(1,0))
    }
    @Test fun batterySamplingRequiresActualCharging(){
        assertTrue(ChargeRate.canSample(true,true))
        assertFalse(ChargeRate.canSample(true,false))
        assertFalse(ChargeRate.canSample(false,true))
    }
    @Test fun chargePulseHasDistinctCadence(){
        assertEquals(0f,PeakMotion.chargePulse(0f,ChargeRate.FAST),.001f)
        assertEquals(0f,PeakMotion.chargePulse(Float.NaN,ChargeRate.FAST),.001f)
        assertNotEquals(PeakMotion.chargePulse(.8f,ChargeRate.SLOW),PeakMotion.chargePulse(.8f,ChargeRate.SUPERFAST))
    }
    @Test fun profilesAreRelatedButDistinct() {
        val rates=listOf(ChargeRate.SLOW,ChargeRate.NORMAL,ChargeRate.FAST,ChargeRate.SUPERFAST)
        assertEquals(listOf(0,1,2,3),rates.map{PeakMotion.tier(it)})
        assertEquals(listOf(2.3f,2.1f,2f,1.9f),rates.map{PeakMotion.horizonSeconds(it)})
        assertEquals(1,PeakMotion.tier(ChargeRate.UNKNOWN))
        assertEquals(.5f,PeakMotion.effectAge(2f,.5f),.0001f)
        assertEquals(2f,PeakMotion.effectAge(2f,10f),.0001f)
        assertEquals(0f,PeakMotion.effectAge(-1f,2f),.0001f)
        for(tier in 0..3){
            val offsets=(0..tier).map{PeakMotion.waveOffset(tier,it)}
            assertEquals(0f,offsets.first(),.0001f)
            assertTrue(offsets.zipWithNext().all{(a,b)->b>a})
            assertTrue(offsets.last()+.64f<=1f)
        }
    }
}
