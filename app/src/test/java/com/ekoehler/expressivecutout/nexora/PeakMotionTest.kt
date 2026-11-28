package com.ekoehler.expressivecutout.nexora

import org.junit.Assert.*
import org.junit.Test

class PeakMotionTest {
    @Test fun profilesAreRelatedButDistinct() {
        val rates=listOf(ChargeRate.SLOW,ChargeRate.NORMAL,ChargeRate.FAST,ChargeRate.SUPERFAST)
        assertEquals(listOf(0,1,2,3),rates.map{PeakMotion.tier(it)})
        assertEquals(listOf(2.3f,2.1f,2f,1.9f),rates.map{PeakMotion.horizonSeconds(it)})
        assertEquals(1,PeakMotion.tier(ChargeRate.UNKNOWN))
    }
}
