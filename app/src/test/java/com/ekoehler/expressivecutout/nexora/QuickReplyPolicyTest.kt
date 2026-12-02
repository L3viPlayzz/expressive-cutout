package com.ekoehler.expressivecutout.nexora

import org.junit.Assert.*
import org.junit.Test

class QuickReplyPolicyTest {
    @Test fun obscuredGestureRemainsBlockedUntilNewDown(){
        assertTrue(QuickReplyPolicy.blockTouch(false,true,true))
        assertTrue(QuickReplyPolicy.blockTouch(false,false,true))
        assertTrue(QuickReplyPolicy.blockTouch(true,false,false))
        assertFalse(QuickReplyPolicy.blockTouch(true,true,false))
    }
    @Test fun textMustBeExplicitAndBounded(){
        assertFalse(QuickReplyPolicy.validText("  \n"))
        assertTrue(QuickReplyPolicy.validText("Hallo 👋"))
        assertTrue(QuickReplyPolicy.validText("x".repeat(2000)))
        assertFalse(QuickReplyPolicy.validText("x".repeat(2001)))
    }
    @Test fun changedNotificationCannotReceiveOldDraft(){
        assertTrue(QuickReplyPolicy.sameRevision(10,10,"A","A","B","B"))
        assertFalse(QuickReplyPolicy.sameRevision(10,11,"A","A","B","B"))
        assertFalse(QuickReplyPolicy.sameRevision(10,10,"A","C","B","B"))
        assertFalse(QuickReplyPolicy.sameRevision(10,10,"A","A","B","C"))
    }
    @Test fun launchOfferExpires(){
        assertTrue(QuickReplyPolicy.offerValid(11000,1000))
        assertFalse(QuickReplyPolicy.offerValid(11001,1000))
        assertFalse(QuickReplyPolicy.offerValid(999,1000))
    }
    @Test fun inboxReplyIsSeparateFromMainRow(){
        assertTrue(QuickReplyPolicy.inboxReplyHit(250f,300f,1f))
        assertFalse(QuickReplyPolicy.inboxReplyHit(100f,300f,1f))
        assertFalse(QuickReplyPolicy.inboxReplyHit(299f,300f,1f))
    }
}
