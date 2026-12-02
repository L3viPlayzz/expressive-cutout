package com.ekoehler.expressivecutout.nexora

import org.junit.Assert.*
import org.junit.Test

class NexoraPolicyTest {
    @Test fun benchmarkRejectsWrongQueuedPreview(){
        assertTrue(NexoraBenchmark.matchesStep("energy","FAST","energy","FAST"))
        assertFalse(NexoraBenchmark.matchesStep("energy","SLOW","energy","FAST"))
        assertFalse(NexoraBenchmark.matchesStep("message","","energy",""))
        assertTrue(NexoraBenchmark.matchesStep("message","UNKNOWN","message",""))
    }
    @Test fun obsoleteRemovalDoesNotClearReplacement(){
        assertFalse(NexoraPolicy.removalMatches(200L,100L))
        assertTrue(NexoraPolicy.removalMatches(200L,200L))
        assertTrue(NexoraPolicy.removalMatches(null,100L))
    }
    @Test fun invalidGestureCannotBecomeTap(){
        assertEquals(3,NexoraPolicy.gesture(Float.NaN,0f,20f,10L))
        assertEquals(3,NexoraPolicy.gesture(0f,0f,0f,10L))
        assertEquals(3,NexoraPolicy.gesture(0f,0f,20f,-1L))
    }
    @Test fun unlockRequiresObservedLockAndBothGatesClear(){
        assertTrue(NexoraPolicy.confirmedUnlockAllowed(true,true,false,false))
        assertFalse(NexoraPolicy.confirmedUnlockAllowed(false,true,false,false))
        assertFalse(NexoraPolicy.confirmedUnlockAllowed(true,true,true,false))
        assertFalse(NexoraPolicy.confirmedUnlockAllowed(true,true,false,true))
        assertFalse(NexoraPolicy.confirmedUnlockAllowed(true,false,false,false))
    }
    @Test fun queuedNotificationsRespectCurrentSettings(){
        assertTrue(NexoraPolicy.notificationCardAllowed("message",true,true,true,true,false))
        assertFalse(NexoraPolicy.notificationCardAllowed("message",true,false,true,true,false))
        assertFalse(NexoraPolicy.notificationCardAllowed("message",false,true,true,false,false))
        assertFalse(NexoraPolicy.notificationCardAllowed("progress",true,true,false,false,false))
        assertFalse(NexoraPolicy.notificationCardAllowed("message",true,true,true,false,true))
        assertTrue(NexoraPolicy.notificationCardAllowed("energy",false,false,false,false,false))
    }
    @Test fun inboxRecoveryOnlyReplaysFreshUndeliveredPosts(){
        assertTrue(NexoraPolicy.recoverNotification(null,null,1000L,1200L))
        assertTrue(NexoraPolicy.recoverNotification(900L,900L,1000L,1200L))
        assertFalse(NexoraPolicy.recoverNotification(1000L,null,1000L,1200L))
        assertFalse(NexoraPolicy.recoverNotification(null,1000L,1000L,1200L))
        assertFalse(NexoraPolicy.recoverNotification(null,null,1000L,10000L))
        assertFalse(NexoraPolicy.recoverNotification(null,null,1200L,1000L))
    }
    @Test fun mediaUpdatesPreserveTransientNotifications(){
        assertTrue(NexoraPolicy.protectTransient("message",1000L,3000L))
        assertTrue(NexoraPolicy.protectTransient("energy",1000L,3000L))
        assertFalse(NexoraPolicy.protectTransient("message",3000L,3000L))
        assertFalse(NexoraPolicy.protectTransient("music",1000L,3000L))
    }
    @Test fun notificationTouchRejectsUpdatedContent(){
        assertTrue(NexoraPolicy.sameTouchCard("a","a",1L,1L,"title","title","body","body",true))
        assertFalse(NexoraPolicy.sameTouchCard("a","a",1L,2L,"title","title","body","body",true))
        assertFalse(NexoraPolicy.sameTouchCard("a","a",1L,1L,"title","title","body","new",true))
        assertFalse(NexoraPolicy.sameTouchCard("a","b",1L,1L,"title","title","body","body",false))
    }
    @Test fun lockMusicRespectsPlaybackAndPrivacySettings(){
        assertTrue(NexoraPolicy.lockMusicVisible(true,true,true,false,false))
        assertFalse(NexoraPolicy.lockMusicVisible(false,true,true,false,false))
        assertFalse(NexoraPolicy.lockMusicVisible(true,false,true,false,false))
        assertFalse(NexoraPolicy.lockMusicVisible(true,true,false,false,false))
        assertFalse(NexoraPolicy.lockMusicVisible(true,true,true,true,false))
        assertFalse(NexoraPolicy.lockMusicVisible(true,true,true,false,true))
        assertEquals(1,NexoraPolicy.lockActivityIndex(listOf("lock","music")))
        assertEquals(1,NexoraPolicy.lockActivityIndex(listOf("music","energy")))
        assertEquals(1,NexoraPolicy.lockActivityIndex(listOf("music","call")))
        assertEquals(-1,NexoraPolicy.lockActivityIndex(emptyList()))
    }
    @Test fun inboxSwipeRequiresDeliberateHorizontalMotion(){
        assertEquals(3000L,NexoraPolicy.NOTIFICATION_DWELL_MS)
        assertTrue(NexoraPolicy.inboxSwipe(90f,12f,60f))
        assertTrue(NexoraPolicy.inboxSwipe(-90f,12f,60f))
        assertFalse(NexoraPolicy.inboxSwipe(90f,100f,60f))
        assertFalse(NexoraPolicy.inboxSwipe(40f,0f,60f))
        assertFalse(NexoraPolicy.inboxSwipe(Float.NaN,0f,60f))
    }
    @Test fun collapseKeepsCenterThroughEveryFrame(){
        for(i in 0..340){val q=NexoraPolicy.motionPosition(i/340f,0f);val w=NexoraPolicy.lerp(324f,152f,q);val left=NexoraPolicy.centeredLeft(200f,w);assertEquals(200f,left+w/2f,.001f)}
    }
    @Test fun centeredMorphUsesMeasuredHostWidth(){
        assertEquals(86f,NexoraPolicy.centeredDrawOffset(124f,152f,324f,200f),.001f)
        assertEquals(0f,NexoraPolicy.centeredDrawOffset(124f,152f,152f,200f),.001f)
        assertEquals(43f,NexoraPolicy.centeredDrawOffset(81f,238f,324f,200f),.001f)
    }
    @Test fun activeRendererExpandedBodyIsConsistent(){
        assertEquals(140,NexoraPolicy.expandedBodyDp("music"))
        assertEquals(100,NexoraPolicy.expandedBodyDp("energy"))
        assertEquals(224,NexoraPolicy.expandedBodyDp("inbox"))
    }
    @Test fun benchmarkScoreIsBounded(){
        assertEquals(30000,NexoraBenchmark.ratioScore(10,10,30000))
        assertEquals(15000,NexoraBenchmark.ratioScore(5,10,30000))
        assertEquals(0,NexoraBenchmark.ratioScore(0,0,30000))
        assertEquals(30000,NexoraBenchmark.ratioScore(20,10,30000))
    }
    @Test fun inboxHitTestingRejectsInvalidRows(){
        assertNull(NexoraPolicy.inboxIndex(-1f,60f,3))
        assertNull(NexoraPolicy.inboxIndex(Float.NaN,60f,3))
        assertNull(NexoraPolicy.inboxIndex(180f,60f,3))
        assertEquals(2,NexoraPolicy.inboxIndex(179f,60f,3)!!)
        assertNull(NexoraPolicy.inboxIndex(0f,0f,3))
    }
    @Test fun invalidBatterySamplesNeverClaimSpeed(){
        assertEquals(ChargeRate.UNKNOWN,ChargeRate.classify(listOf(Float.NaN,20f,20f),40))
        assertEquals(ChargeRate.UNKNOWN,ChargeRate.classify(listOf(-1f,20f,20f),40))
        assertEquals(ChargeRate.UNKNOWN,ChargeRate.classify(listOf(101f,101f,101f),40))
    }
    @Test fun delayedCollapseRetainsCompactDwell(){
        assertEquals(9000L,NexoraPolicy.compactDeadline(6000L,7000L,3000L))
        assertEquals(9000L,NexoraPolicy.compactDeadline(4000L,9000L,3000L))
        assertEquals(5001L,NexoraPolicy.nextRefresh(5000L,4000L,7000L)!!)
        assertEquals(7000L,NexoraPolicy.nextRefresh(5000L,0L,7000L)!!)
        assertNull(NexoraPolicy.nextRefresh(5000L,0L,0L))
    }
    @Test fun staticActivitiesDoNotPoll(){
        assertNull(NexoraPolicy.refreshDelay(1000,null,false))
        assertEquals(3000L,NexoraPolicy.refreshDelay(1000,4000,false)!!)
        assertEquals(1000L,NexoraPolicy.refreshDelay(1000,4000,true)!!)
        assertEquals(50L,NexoraPolicy.refreshDelay(1000,1050,true)!!)
    }
    @Test fun batterySpeedUsesMeasuredNetPower(){
        assertEquals(12f,ChargeRate.watts(3_000_000,4000)!!,.001f)
        assertNull(ChargeRate.watts(Int.MIN_VALUE,4000))
        assertNull(ChargeRate.watts(0,4000))
        assertEquals(ChargeRate.SLOW,ChargeRate.classify(listOf(2f,2.1f,2.2f),45))
        assertEquals(ChargeRate.SLOW,ChargeRate.classify(listOf(5f,6f,6f),45))
        assertEquals(ChargeRate.NORMAL,ChargeRate.classify(listOf(15f,16f,16f),45))
        assertEquals(ChargeRate.FAST,ChargeRate.classify(listOf(21f,22f,22f),45))
        assertEquals(ChargeRate.SUPERFAST,ChargeRate.classify(listOf(40f,42f,42f),45))
        assertEquals(ChargeRate.UNKNOWN,ChargeRate.classify(listOf(11f,12f,12f),95))
        assertEquals(ChargeRate.UNKNOWN,ChargeRate.classify(listOf(2f,12f,15f),45))
    }
    @Test fun nativeMotion(){
        assertEquals(0f,NexoraPolicy.pulse(0f,.1f,.9f),.0001f)
        assertEquals(1f,NexoraPolicy.pulse(.5f,.1f,.9f),.0001f)
        assertEquals(0f,NexoraPolicy.pulse(1f,.1f,.9f),.0001f)
        assertEquals(.85f,NexoraPolicy.entrySlope(100f,0f,325),.0001f)
        assertEquals(0f,NexoraPolicy.breath(0f,1.8f),.0001f)
        assertEquals(1f,NexoraPolicy.breath(.9f,1.8f),.0001f)
    }
    @Test fun notchDoubleTapRequiresTimingAndDistance(){
        assertTrue(NexoraPolicy.isDoubleTap(180,300,8f,24f,true))
        assertFalse(NexoraPolicy.isDoubleTap(301,300,8f,24f,true))
        assertFalse(NexoraPolicy.isDoubleTap(180,300,25f,24f,true))
        assertFalse(NexoraPolicy.isDoubleTap(180,300,8f,24f,false))
        assertEquals(NotchAction.INBOX,NotchGesture.TAP.defaultAction)
        assertEquals(NotchAction.NONE,NotchGesture.DOUBLE.defaultAction)
        assertEquals(NotchAction.QUICK_SETTINGS,NotchGesture.HOLD.defaultAction)
        assertEquals(NotchAction.QUICK_SETTINGS,NotchAction.read("HUB",NotchAction.NONE))
        assertEquals(NotchAction.NONE,NotchAction.read("invalid",NotchAction.NONE))
    }
    @Test fun inboxPagesNeverExposeEmptyPage() {
        assertEquals(0,NexoraPolicy.inboxPages(0))
        assertEquals(1,NexoraPolicy.inboxPages(3))
        assertEquals(2,NexoraPolicy.inboxPages(4))
        assertEquals(34,NexoraPolicy.inboxPages(100))
        assertEquals(0,NexoraPolicy.inboxPage(9,0))
        assertEquals(1,NexoraPolicy.inboxPage(9,4))
        assertEquals(0,NexoraPolicy.inboxPage(-1,4))
    }
    @Test fun foregroundIntegrationAndShadeGesture() {
        assertTrue(NexoraPolicy.hideDuplicate(true,"player","player"))
        assertFalse(NexoraPolicy.hideDuplicate(false,"player","player"))
        assertFalse(NexoraPolicy.hideDuplicate(true,"launcher","player"))
        assertFalse(NexoraPolicy.hideDuplicate(true,null,null))
        assertEquals(5,NexoraPolicy.gesture(1f,50f,30f,150))
    }
    @Test fun stableScreenGestures() {
        assertEquals(0,NexoraPolicy.gesture(0f,0f,30f,150))
        assertEquals(1,NexoraPolicy.gesture(-50f,3f,30f,150))
        assertEquals(-1,NexoraPolicy.gesture(50f,3f,30f,150))
        assertEquals(2,NexoraPolicy.gesture(1f,-50f,30f,150))
        assertEquals(3,NexoraPolicy.gesture(45f,45f,30f,150))
        assertEquals(4,NexoraPolicy.gesture(1f,2f,30f,600))
    }
    @Test fun retargetMotionIsBoundedAndLandsAtRest() {
        for(slope in listOf(0f,.4f,1f,2f,2.8f,3.5f)){
            var last=0f
            for(i in 0..100){
                val v=NexoraPolicy.motionPosition(i/100f,slope)
                assertTrue(v in 0f..1f)
                assertTrue(v>=last-.00001f)
                last=v
            }
            assertEquals(1f,last,.00001f)
            assertEquals(0f,NexoraPolicy.motionVelocity(1f,slope),.00001f)
        }
        assertEquals(1f,NexoraPolicy.initialSlope(100f,.25f,400),.0001f)
        assertEquals(0f,NexoraPolicy.initialSlope(-100f,.25f,400),.0001f)
        assertEquals(0f,NexoraPolicy.glyphSize(20f,-1f,24f),.0001f)
        assertEquals(12f,NexoraPolicy.glyphSize(22f,12f,20f),.0001f)
    }
    @Test fun fluidAxesStayInsideHostWindow() {
        for(vertical in listOf(false,true)) for(opening in listOf(false,true)) {
            assertEquals(0f,NexoraPolicy.morphAxis(0f,vertical,opening),.0001f)
            assertEquals(1f,NexoraPolicy.morphAxis(1f,vertical,opening),.0001f)
            var previous=0f
            for(i in 0..100) {
                val value=NexoraPolicy.morphAxis(i/100f,vertical,opening)
                assertTrue(value in 0f..1f)
                assertTrue(value>=previous)
                previous=value
            }
        }
        assertEquals(0f,NexoraPolicy.phase(.1f,.2f,.8f),.0001f)
        assertEquals(1f,NexoraPolicy.phase(.9f,.2f,.8f),.0001f)
    }
    @Test fun onlyInteractiveDisplayCanDraw() {
        assertTrue(NexoraPolicy.canDraw(true,true))
        assertFalse(NexoraPolicy.canDraw(false,true))
        assertFalse(NexoraPolicy.canDraw(true,false))
        assertFalse(NexoraPolicy.canDraw(false,false))
    }
    @Test fun timingDefaultsAndClamps() {
        assertEquals(3000L,NexoraPolicy.expandedMillis(3))
        assertEquals(1000L,NexoraPolicy.expandedMillis(-1))
        assertEquals(8000L,NexoraPolicy.expandedMillis(99))
        assertEquals(0L,NexoraPolicy.compactMillis(0))
        assertEquals(10000L,NexoraPolicy.compactMillis(99))
    }
    @Test fun ringingIsNeverAutoCollapsed() {
        assertFalse(NexoraPolicy.shouldCollapse(9000,3000,true))
        assertFalse(NexoraPolicy.shouldCollapse(2999,3000,false))
        assertTrue(NexoraPolicy.shouldCollapse(3000,3000,false))
        assertFalse(NexoraPolicy.shouldCollapse(9000,0,false))
    }
    @Test fun cameraClearanceAndSliders() {
        assertEquals(24,NexoraPolicy.safeHeight(24,20))
        assertEquals(25,NexoraPolicy.safeHeight(20,25))
        assertEquals(44,NexoraPolicy.safeHeight(44,25))
    }
    @Test fun motionProfilesAndMorphEndpoints() {
        assertEquals(340L,NexoraPolicy.motionMillis(340,100,false))
        assertEquals(255L,NexoraPolicy.motionMillis(340,75,false))
        assertEquals(100L,NexoraPolicy.motionMillis(340,100,true))
        assertEquals(0f,NexoraPolicy.smoothstep(-1f),0.0001f)
        assertEquals(.5f,NexoraPolicy.smoothstep(.5f),0.0001f)
        assertEquals(1f,NexoraPolicy.smoothstep(2f),0.0001f)
        assertTrue(NexoraPolicy.smoothstep(.25f)<NexoraPolicy.smoothstep(.75f))
    }
}
