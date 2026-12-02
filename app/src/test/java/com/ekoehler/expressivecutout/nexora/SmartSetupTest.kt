package com.ekoehler.expressivecutout.nexora
import org.junit.Assert.*
import org.junit.Test
class SmartSetupTest{
    @Test fun cameraSafeDefaults(){
        assertEquals(28,SetupPolicy.height(12f,true))
        assertEquals(35,SetupPolicy.height(32f,true))
        assertEquals(28,SetupPolicy.height(80f,false))
        assertEquals(28,SetupPolicy.height(Float.NaN,true))
    }
    @Test fun recoveryNeverGrantsAccessOrLoops(){
        assertTrue(SetupPolicy.mayRetry(true,false,0,-1))
        assertFalse(SetupPolicy.mayRetry(false,false,40000,0))
        assertFalse(SetupPolicy.mayRetry(true,true,40000,0))
        assertFalse(SetupPolicy.mayRetry(true,false,29999,0))
        assertTrue(SetupPolicy.mayRetry(true,false,30000,0))
        assertFalse(SetupPolicy.mayRetry(true,false,0,1000))
        assertFalse(SetupPolicy.mayRetry(true,false,-1,-1))
    }
    @Test fun savedLanguageSelectionIsAlwaysSupported(){
        assertEquals("system",NexoraLanguage.selection(null))
        assertEquals("system",NexoraLanguage.selection("removed"))
        assertEquals("nl",NexoraLanguage.selection("nl"))
    }
    @Test fun languageFallback(){
        assertEquals("nl",NexoraLanguage.resolve("system","nl-NL"))
        assertEquals("fr",NexoraLanguage.resolve("fr-FR","en"))
        assertEquals("en",NexoraLanguage.resolve("system","sw"))
        assertEquals("en",NexoraLanguage.resolve("xx","nl"))
        assertEquals("pt",NexoraLanguage.resolve("system","pt-BR"))
    }
}
