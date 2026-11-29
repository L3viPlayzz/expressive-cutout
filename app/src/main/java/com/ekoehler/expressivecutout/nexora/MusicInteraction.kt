package com.ekoehler.expressivecutout.nexora

/** Geometry and position conversion shared by music rendering and gesture handling. */
internal object MusicInteraction {
    const val RAIL_MARGIN_DP=21f
    const val RAIL_Y_DP=68f
    const val CONTROL_Y_DP=111f
    const val DEMO_DURATION_MS=240000L
    fun fraction(x:Float,width:Float,margin:Float):Float? {
        val span=width-2f*margin
        if(!x.isFinite() || !span.isFinite() || !margin.isFinite() || margin<0f || span<=0f)return null
        return ((x-margin)/span).coerceIn(0f,1f)
    }
    fun position(fraction:Float,duration:Long):Long? =
        if(!fraction.isFinite() || duration<=0L)null else (fraction.coerceIn(0f,1f).toDouble()*duration).toLong().coerceIn(0L,duration)
    fun railHit(x:Float,y:Float,width:Float,top:Float,density:Float):Boolean{
        if(!density.isFinite() || density<=0f || width<=2*RAIL_MARGIN_DP*density)return false
        return x in (RAIL_MARGIN_DP-8f)*density..width-(RAIL_MARGIN_DP-8f)*density &&
            y in top+52f*density..top+89f*density
    }
    /** -1 previous, 0 play/pause, 1 next; null outside the actual controls. */
    fun control(x:Float,y:Float,width:Float,top:Float,density:Float):Int?{
        if(!width.isFinite() || width<=0f || density<=0f || !density.isFinite())return null
        if(kotlin.math.abs(y-top-CONTROL_Y_DP*density)>22f*density)return null
        val reach=minOf(23f*density,width*.08f)
        return listOf(-1 to .34f,0 to .50f,1 to .66f).firstOrNull{kotlin.math.abs(x-width*it.second)<=reach}?.first
    }
    fun confirmed(position:Long,target:Long,duration:Long):Boolean {
        val tolerance=minOf(2000L,maxOf(250L,duration/100L))
        return kotlin.math.abs(position.toDouble()-target.toDouble())<=tolerance
    }
}
