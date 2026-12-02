package com.ekoehler.expressivecutout.nexora

import org.junit.Assert.*
import org.junit.Test

class AdaptivePerformanceTest{
    @Test fun unknownPerformanceOverrideUsesAuto(){
        assertEquals("auto",PerformancePolicy.normalizeOverride(null))
        assertEquals("auto",PerformancePolicy.normalizeOverride("invalid"))
        assertEquals("LITE",PerformancePolicy.normalizeOverride("lite"))
    }
    @Test fun baselineFitsOldAndNewDevices(){
        assertEquals(PerformanceTier.LITE,PerformancePolicy.initial(2048,4,true,29))
        assertEquals(PerformanceTier.BALANCED,PerformancePolicy.initial(6144,8,false,34))
        assertEquals(PerformanceTier.ULTRA,PerformancePolicy.initial(11264,8,false,36))
        assertEquals(PerformanceTier.BALANCED,PerformancePolicy.initial(0,0,false,29))
    }
    @Test fun pressureCapsAndScreenRate(){
        assertEquals(PerformanceTier.LITE,PerformancePolicy.ceiling(PerformanceTier.ULTRA,120,false,false,0))
        assertEquals(PerformanceTier.LITE,PerformancePolicy.ceiling(PerformanceTier.ULTRA,4000,false,false,3))
        assertEquals(PerformanceTier.BALANCED,PerformancePolicy.ceiling(PerformanceTier.ULTRA,4000,false,true,0))
        assertEquals(PerformanceTier.BALANCED,PerformancePolicy.ceiling(PerformanceTier.ULTRA,4000,false,false,1))
        assertEquals(PerformanceTier.LITE,PerformancePolicy.ceiling(PerformanceTier.LITE,4000,false,false,1))
        assertEquals(PerformanceTier.ULTRA,PerformancePolicy.ceiling(PerformanceTier.ULTRA,4000,false,false,0))
        assertEquals(30f,PerformancePolicy.effectHz(PerformanceTier.LITE,120f),0f)
        assertEquals(60f,PerformancePolicy.effectHz(PerformanceTier.ULTRA,60f),0f)
        assertEquals(144f,PerformancePolicy.effectHz(PerformanceTier.ULTRA,144f),0f)
        assertEquals(PerformanceTier.LITE,PerformancePolicy.lower(PerformanceTier.LITE))
    }
    @Test fun cadenceUsesRequestedProfile(){
        assertFalse(PerformancePolicy.lateInterval(34f,1000f/30f))
        assertTrue(PerformancePolicy.lateInterval(34f,1000f/60f))
        assertFalse(PerformancePolicy.lateInterval(500f,16.7f))
        assertFalse(PerformancePolicy.lateInterval(Float.NaN,16.7f))
    }
    @Test fun verticalOffsetMovesCenterAndPreservesCamera(){
        val zero=PlacementPolicy.cameraVertical(40f,12f,28,0f)
        val down=PlacementPolicy.cameraVertical(40f,12f,28,10f)
        val up=PlacementPolicy.cameraVertical(40f,12f,28,-10f)
        assertTrue(down.first+down.second/2f > zero.first+zero.second/2f)
        assertTrue(up.first+up.second/2f < zero.first+zero.second/2f)
        for((top,height) in listOf(zero,down,up)){
            assertTrue(top<=28)
            assertTrue(top+height>=52)
        }
        assertEquals(110,PlacementPolicy.floatingOffset(100,6,10f))
        assertEquals(94,PlacementPolicy.floatingOffset(100,6,-10f))
    }
    @Test fun safePlacement(){
        assertTrue(PlacementPolicy.cameraFits(540f,35f,45f,45f,1080f,3f))
        assertFalse(PlacementPolicy.cameraFits(70f,35f,45f,45f,1080f,3f))
        assertFalse(PlacementPolicy.cameraFits(540f,35f,400f,45f,1080f,3f))
        assertEquals(84,PlacementPolicy.floatingTop(72,40,12))
        assertEquals(112,PlacementPolicy.floatingTop(72,100,12))
    }
}
