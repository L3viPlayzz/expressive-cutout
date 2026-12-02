package com.ekoehler.expressivecutout.nexora

import org.junit.Assert.*
import org.junit.Test

class FusionProtocolTest {
    @Test fun expiredOrInvalidSessionsNeverAcceptData() {
        assertTrue(FusionProtocol.sessionValid(59999L, 0L, 60000L))
        assertFalse(FusionProtocol.sessionValid(60000L, 0L, 60000L))
        assertFalse(FusionProtocol.sessionValid(99L, 100L, 60000L))
        assertFalse(FusionProtocol.sessionValid(100L, 100L, 0L))
    }
    @Test fun contactRoundTrip() {
        val contact = FusionProtocol.Contact("Zoë", "+31 123", "test@example.org")
        val encoded = requireNotNull(FusionProtocol.encode(contact))
        assertEquals(contact, FusionProtocol.responseContact(encoded + FusionProtocol.ok))
        assertNull(FusionProtocol.decode(encoded + byteArrayOf(0)))
        assertNull(FusionProtocol.responseContact(encoded + FusionProtocol.denied))
    }
    @Test fun rejectsInvalidContactAndCommands() {
        assertNull(FusionProtocol.encode(FusionProtocol.Contact("", "", "")))
        assertNull(FusionProtocol.encode(FusionProtocol.Contact("A".repeat(220), "", "")))
        assertNull(FusionProtocol.encode(FusionProtocol.Contact("A\nB", "", "")))
        assertNull(FusionProtocol.decode(byteArrayOf(1, 1, 0xFF.toByte(), 0, 0)))
        assertNull(FusionProtocol.read("12345"))
        assertEquals("012345", FusionProtocol.readCode(requireNotNull(FusionProtocol.read("012345"))))
        assertNull(FusionProtocol.readCode(FusionProtocol.select))
    }
}
