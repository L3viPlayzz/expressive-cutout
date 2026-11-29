package com.ekoehler.expressivecutout.nexora
import org.junit.Assert.*
import org.junit.Test
class FinalDesignTest{
    @Test fun autoUsesKnownPixelDialer(){
        assertTrue(FinalDesign.systemCall("auto","Google","Pixel 8 Pro",36,"com.google.android.dialer"))
        assertFalse(FinalDesign.systemCall("auto","Samsung","Galaxy",29,"com.google.android.dialer"))
        assertFalse(FinalDesign.systemCall("auto","Google","Pixel 8 Pro",36,"com.whatsapp"))
        assertFalse(FinalDesign.systemCall("nexora","Google","Pixel 8 Pro",36,"com.google.android.dialer"))
        assertTrue(FinalDesign.systemCall("system","Other","Unknown",29,"dialer"))
    }
    @Test fun neutralIconsUseFallback(){
        val fallback=0xffb9a5ef.toInt()
        assertEquals(fallback,FinalDesign.iconAccent(intArrayOf(0,-1,0xff888888.toInt()),fallback))
        val green=FinalDesign.iconAccent(intArrayOf(-1,-1,0xff19cd63.toInt()),fallback)
        assertTrue(((green ushr 8) and 255)>((green ushr 16) and 255))
    }
}
