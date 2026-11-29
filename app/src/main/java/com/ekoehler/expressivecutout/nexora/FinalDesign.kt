package com.ekoehler.expressivecutout.nexora

internal object FinalDesign {
    fun systemCall(mode:String,manufacturer:String,model:String,sdk:Int,source:String):Boolean =
        when(mode){
            "system"->true
            "nexora"->false
            else->sdk>=31 && manufacturer.equals("Google",true) && model.startsWith("Pixel",true) && source=="com.google.android.dialer"
        }
    fun iconAccent(pixels:IntArray,fallback:Int):Int{
        val weight=FloatArray(24);val rs=FloatArray(24);val gs=FloatArray(24);val bs=FloatArray(24)
        for(pixel in pixels){
            val alpha=(pixel ushr 24) and 255
            if(alpha<160)continue
            val r=(pixel ushr 16) and 255;val g=(pixel ushr 8) and 255;val b=pixel and 255
            val max=maxOf(r,g,b);val min=minOf(r,g,b);val delta=max-min
            if(max<40 || delta<35)continue
            val sat=delta.toFloat()/max
            if(sat<.24f)continue
            val hue=when(max){r->((g-b).toFloat()/delta+6f)%6f;g->(b-r).toFloat()/delta+2f;else->(r-g).toFloat()/delta+4f}
            val bin=(hue*4f).toInt().coerceIn(0,23)
            val score=sat*sat*(alpha/255f)
            weight[bin]+=score;rs[bin]+=r*score;gs[bin]+=g*score;bs[bin]+=b*score
        }
        val i=weight.indices.maxByOrNull{weight[it]} ?: return fallback
        if(weight[i]<=0f)return fallback
        fun channel(value:Float)=((value/weight[i])*.82f+46f).toInt().coerceIn(0,255)
        return (255 shl 24) or (channel(rs[i]) shl 16) or (channel(gs[i]) shl 8) or channel(bs[i])
    }
}
