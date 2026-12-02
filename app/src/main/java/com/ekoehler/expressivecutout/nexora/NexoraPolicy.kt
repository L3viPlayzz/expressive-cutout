package com.ekoehler.expressivecutout.nexora

/** Pure, testable rules used by the renderer and calibration screen. */
internal object NexoraPolicy {
    const val NOTIFICATION_DWELL_MS=3000L
    /** An old callback may not delete a replacement with the same notification key. */
    fun removalMatches(active:Long?,removed:Long?):Boolean=active==null || removed==null || active==removed
    /** Waking a device is not proof of an unlock; both Android lock gates must be clear. */
    fun confirmedUnlockAllowed(wasLocked:Boolean,awake:Boolean,keyguardLocked:Boolean,deviceLocked:Boolean):Boolean =
        wasLocked && awake && !keyguardLocked && !deviceLocked
    /** Pending and visible cards must follow the current notification settings. */
    fun notificationCardAllowed(kind:String,notifications:Boolean,silentEnabled:Boolean,progressEnabled:Boolean,silent:Boolean,muted:Boolean):Boolean =
        !muted && (kind !in setOf("message","progress") || (notifications && (silentEnabled || !silent) && (kind!="progress" || progressEnabled)))
    /** Only a changed, recent inbox revision missing from direct delivery is eligible for recovery. */
    fun recoverNotification(previous:Long?,received:Long?,posted:Long,now:Long):Boolean =
        posted>0L && now>=posted && now-posted<=8000L && previous!=posted && received!=posted
    /** Media updates must not cut short a temporary notification or charging event. */
    fun protectTransient(kind:String?,now:Long,expiry:Long):Boolean =
        (kind=="message" || kind=="energy") && now<expiry
    /** Revisions and visible content must still match when a notification gesture ends. */
    fun sameTouchCard(oldId:String?,newId:String,oldTime:Long,newTime:Long,oldTitle:String,newTitle:String,oldDetail:String,newDetail:String,notification:Boolean):Boolean =
        oldId==newId && (!notification || (oldTime==newTime && oldTitle==newTitle && oldDetail==newDetail))
    /** Respect the master music switch, lock-screen preference, Focus and app exclusions. */
    fun lockMusicVisible(music:Boolean,lockMusic:Boolean,playing:Boolean,focus:Boolean,muted:Boolean):Boolean =
        music && lockMusic && playing && !focus && !muted
    /** Incoming calls are handled before this; temporary power events outrank passive music. */
    fun lockActivityIndex(kinds:List<String>):Int {
        for(kind in listOf("energy","call","music","lock","unlock")){
            val index=kinds.indexOf(kind)
            if(index>=0)return index
        }
        return -1
    }
    /** Horizontal row dismissal must not be confused with vertical scrolling. */
    fun inboxSwipe(dx:Float,dy:Float,threshold:Float):Boolean =
        dx.isFinite() && dy.isFinite() && threshold.isFinite() && threshold>0f && kotlin.math.abs(dx)>=threshold && kotlin.math.abs(dx)>kotlin.math.abs(dy)*1.35f
    /** A delayed UI callback must still deliver a complete compact dwell. */
    fun compactDeadline(now:Long, previous:Long, dwell:Long):Long = maxOf(previous,now+dwell.coerceAtLeast(0L))
    fun nextRefresh(now:Long,collapse:Long,expiry:Long):Long? = listOf(collapse,expiry).filter{it>0L}.minOrNull()?.let{maxOf(now+1L,it)}
    fun inboxIndex(position:Float,rowHeight:Float,count:Int):Int? = if(!position.isFinite() || !rowHeight.isFinite() || position<0f || rowHeight<=0f || count<=0)null else (position/rowHeight).toInt().takeIf{it in 0 until count}
    fun isDoubleTap(elapsed:Long,timeout:Long,distance:Float,slop:Float,pending:Boolean):Boolean = pending && elapsed in 0L..timeout && distance<=slop
    fun refreshDelay(now:Long,deadline:Long?,ticking:Boolean):Long? {
        val remaining=deadline?.let{(it-now).coerceAtLeast(1L)}
        return if(ticking)minOf(1000L,remaining ?: 1000L)else remaining
    }
    fun inboxPages(count:Int):Int = if(count<=0)0 else (count-1)/3+1
    fun inboxPage(requested:Int,count:Int):Int = requested.coerceIn(0,(inboxPages(count)-1).coerceAtLeast(0))
    fun canDraw(interactive:Boolean, displayOn:Boolean):Boolean = interactive && displayOn
    fun hideDuplicate(enabled:Boolean,foreground:String?,source:String?):Boolean=enabled && source!=null && foreground==source
    fun expandedMillis(seconds:Int):Long = seconds.coerceIn(1,8)*1000L
    fun compactMillis(seconds:Int):Long = seconds.coerceIn(0,10)*1000L
    fun shouldCollapse(now:Long, deadline:Long, ringing:Boolean):Boolean =
        !ringing && deadline>0L && now>=deadline
    fun centeredLeft(center:Float,width:Float):Float = center-width/2f
    fun centeredDrawOffset(left:Float,shapeWidth:Float,hostWidth:Float,hostCenter:Float):Float = (hostWidth-shapeWidth)/2f+(left+shapeWidth/2f-hostCenter)
    fun expandedBodyDp(kind:String):Int = when(kind){"inbox"->224;"music"->140;else->100}
    fun safeHeight(requested:Int, cameraMinimum:Int):Int = maxOf(requested,cameraMinimum,1)
    fun motionMillis(base:Long, tempo:Int, reduced:Boolean):Long =
        if(reduced)100L else base*tempo.coerceIn(60,150)/100L
    fun lerp(a:Float,b:Float,t:Float):Float=a+(b-a)*t.coerceIn(0f,1f)
    fun phase(time:Float,start:Float,end:Float):Float=smoothstep((time-start)/(end-start).coerceAtLeast(.001f))
    /** Bounded, independent axes; the host window never needs overshoot space. */
    fun morphAxis(time:Float,vertical:Boolean,opening:Boolean):Float {
        val u=time.coerceIn(0f,1f)
        val lead=if(vertical==opening) .10f else 0f
        val q=((u-lead)/(1f-lead)).coerceIn(0f,1f)
        return q*q*(3f-2f*q)
    }
    // Monotone Hermite motion: retain useful incoming velocity on a retarget,
    // land at zero velocity, and never overshoot the allocated window.
    fun entrySlope(delta:Float,velocity:Float,durationMs:Long):Float = if(kotlin.math.abs(delta)<.01f)0f else if(kotlin.math.abs(velocity)<.001f) .85f else initialSlope(delta,velocity,durationMs)
    fun pulse(time:Float,start:Float,end:Float):Float {
        val q=((time-start)/(end-start).coerceAtLeast(.001f)).coerceIn(0f,1f)
        return (16f*q*q*(1f-q)*(1f-q)).coerceIn(0f,1f)
    }
    fun breath(age:Float,period:Float):Float = (.5f-.5f*kotlin.math.cos(2f*kotlin.math.PI.toFloat()*age/period.coerceAtLeast(.1f))).coerceIn(0f,1f)
    fun initialSlope(delta:Float,velocity:Float,durationMs:Long):Float =
        if(kotlin.math.abs(delta)<.01f)0f else (velocity*durationMs/delta).coerceIn(0f,2.8f)
    fun motionPosition(t:Float,slope:Float):Float {
        val q=t.coerceIn(0f,1f)
        val s=slope.coerceIn(0f,2.8f)
        return (q*q*(3f-2f*q)+s*q*(1f-q)*(1f-q)).coerceIn(0f,1f)
    }
    fun motionVelocity(t:Float,slope:Float):Float {
        val q=t.coerceIn(0f,1f)
        return (6f*q*(1f-q)+slope.coerceIn(0f,2.8f)*(1f-q)*(1f-3f*q)).coerceAtLeast(0f)
    }
    fun glyphSize(requested:Float,room:Float,height:Float):Float =
        minOf(requested,room,height).coerceAtLeast(0f)
    /** Gestures use screen coordinates, never coordinates of the animated window. */
    fun gesture(dx:Float,dy:Float,slop:Float,heldMs:Long):Int {
        if(!dx.isFinite() || !dy.isFinite() || !slop.isFinite() || slop<=0f || heldMs<0L)return 3
        val x=kotlin.math.abs(dx);val y=kotlin.math.abs(dy)
        return when {
            x>=slop && x>y*1.35f -> if(dx<0f)1 else -1
            dy<=-slop && y>x*1.35f -> 2
            dy>=slop && y>x*1.35f -> 5
            x>slop || y>slop -> 3
            heldMs>=500L -> 4
            else -> 0
        }
    }
    fun smoothstep(fraction:Float):Float {
        val t=fraction.coerceIn(0f,1f)
        return t*t*(3f-2f*t)
    }
}
