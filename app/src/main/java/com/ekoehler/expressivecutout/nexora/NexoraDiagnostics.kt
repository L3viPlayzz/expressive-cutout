package com.ekoehler.expressivecutout.nexora

import com.ekoehler.expressivecutout.BuildConfig
import kotlin.math.max

/** Opt-in local diagnostics. No notification text, identifiers or uploads. */
internal object NexoraDiagnostics {
    var enabled = false
        private set
    private var last = 0L
    private var count = 0
    private var sum = 0.0
    private var worst = 0.0
    private var late = 0
    private var draws = 0
    private val events = java.util.ArrayDeque<String>()
    fun reset(active:Boolean) {
        enabled=BuildConfig.NEXORA_DEV && active
        last=0L;count=0;sum=0.0;worst=0.0;late=0;draws=0;events.clear()
    }
    fun boundary(event:String) {
        if(!enabled)return
        last=0L
        if(events.size>=12)events.removeFirst()
        events.addLast(event)
    }
    fun frame(now:Long,hz:Float,continuous:Boolean=true) {
        if(!enabled)return
        draws++
        if(last!=0L && continuous && hz.isFinite() && hz>0f){
            val ms=(now-last)/1_000_000.0
            // Do not count deliberate idle gaps as missed frames.
            if(ms<=250.0 && ms>0){
                count++;sum+=ms;worst=max(worst,ms)
                if(ms>1500.0/hz.coerceAtLeast(1f))late++
            }
        }
        last=now
    }
    fun intervals()=count
    fun lateIntervals()=late
    fun summary():String {
        if(count==0)return "Draws: $draws • No continuous intervals sampled"
        return java.lang.String.format(java.util.Locale.ROOT,"Draws: %d • continuous intervals: %d • mean %.2f ms • max %.2f ms • late %d",draws,count,sum/count,worst,late)
    }
    fun log():String=events.joinToString(" → ").ifBlank{"No events yet"}
}
