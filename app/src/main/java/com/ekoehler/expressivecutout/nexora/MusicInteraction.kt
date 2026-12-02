package com.ekoehler.expressivecutout.nexora

/** Geometry and position conversion shared by music rendering and gesture handling. */
internal object MusicInteraction {
    const val RAIL_MARGIN_DP=21f
    const val RAIL_Y_DP=68f
    const val CONTROL_Y_DP=111f
    const val DEMO_DURATION_MS=240000L
    /** A gesture belongs to the exact transport and track on which it began. */
    fun sameSession(previous:Any?,current:Any?,previousMediaId:String?,currentMediaId:String?):Boolean =
        previous!=null && previous===current && previousMediaId==currentMediaId
    fun fraction(x:Float,width:Float,margin:Float):Float? {
        val span=width-2f*margin
        if(!x.isFinite() || !span.isFinite() || !margin.isFinite() || margin<0f || span<=0f)return null
        return ((x-margin)/span).coerceIn(0f,1f)
    }
    fun position(fraction:Float,duration:Long):Long? =
        if(!fraction.isFinite() || duration<=0L)null else (fraction.coerceIn(0f,1f).toDouble()*duration).toLong().coerceIn(0L,duration)
    fun railHit(x:Float,y:Float,width:Float,top:Float,density:Float):Boolean{
        if(!x.isFinite() || !y.isFinite() || !top.isFinite() || !width.isFinite() || !density.isFinite() || density<=0f || width<=2*RAIL_MARGIN_DP*density)return false
        return x in (RAIL_MARGIN_DP-8f)*density..width-(RAIL_MARGIN_DP-8f)*density &&
            y in top+52f*density..top+89f*density
    }
    /** -1 previous, 0 play/pause, 1 next; null outside the actual controls. */
    fun control(x:Float,y:Float,width:Float,top:Float,density:Float):Int?{
        if(!x.isFinite() || !y.isFinite() || !top.isFinite() || !width.isFinite() || width<=0f || density<=0f || !density.isFinite())return null
        if(kotlin.math.abs(y-top-CONTROL_Y_DP*density)>22f*density)return null
        val reach=minOf(23f*density,width*.08f)
        return when {
            kotlin.math.abs(x-width*.34f)<=reach -> -1
            kotlin.math.abs(x-width*.50f)<=reach -> 0
            kotlin.math.abs(x-width*.66f)<=reach -> 1
            else -> null
        }
    }
    fun confirmed(position:Long,target:Long,duration:Long):Boolean {
        if(duration<=0L || position !in 0L..duration || target !in 0L..duration)return false
        val tolerance=minOf(2000L,maxOf(250L,duration/100L))
        return kotlin.math.abs(position.toDouble()-target.toDouble())<=tolerance
    }
}
