package com.ekoehler.expressivecutout.nexora

/** Net battery input, not adapter output. Thresholds are deliberately conservative. */
internal enum class ChargeRate(val title:String,val badge:String) {
    UNKNOWN("Charging",""), SLOW("Slow charging","Slow"), NORMAL("Charging","Normal"), FAST("Fast charging","Fast"), SUPERFAST("Superfast charging","Super");
    companion object {
        /** A plugged-in device is not necessarily charging. */
        fun canSample(plugged:Boolean,charging:Boolean):Boolean=plugged && charging
        /** Return unknown rather than inventing a battery reading; use wide arithmetic. */
        fun percent(level:Int,scale:Int):Int?=if(scale>0 && level in 0..scale)(level.toLong()*100L/scale).toInt() else null
        fun watts(currentMicroamps:Int,voltageMillivolts:Int):Float? {
            if(currentMicroamps<=0 || voltageMillivolts !in 2500..10000)return null
            return (currentMicroamps.toDouble()*voltageMillivolts/1_000_000_000.0).toFloat().takeIf{it in .1f..100f}
        }
        fun classify(samples:List<Float>,level:Int):ChargeRate {
            // Near full, normal tapering must not be mistaken for a slow charger.
            if(samples.size<3 || level !in 0..79 || samples.any{!it.isFinite() || it !in .1f..100f})return UNKNOWN
            val v=samples.sorted()
            if(v.last()-v.first()>maxOf(2f,v[v.size/2]*.45f))return UNKNOWN
            return when {v[v.size/2]<15f->SLOW;v[v.size/2]<20f->NORMAL;v[v.size/2]<40f->FAST;else->SUPERFAST}
        }
    }
}
