package com.ekoehler.expressivecutout.nexora

/** NEXORA visual timing only; never drives WindowManager geometry or charge measurement. */
internal object PeakMotion {
    fun effectAge(age:Float,rateAge:Float):Float = minOf(age,rateAge).coerceAtLeast(0f)
    fun waveOffset(tier:Int,index:Int):Float = if(tier<=0)0f else .30f*index.coerceIn(0,tier)/tier
    fun tier(rate:ChargeRate)=when(rate){ChargeRate.SLOW->0;ChargeRate.FAST->2;ChargeRate.SUPERFAST->3;else->1}
    /** Shared lightning pulse with a cadence proportional to the estimated charging tier. */
    fun chargePulse(age:Float,rate:ChargeRate):Float {
        if(!age.isFinite() || age<.34f)return 0f
        val period=when(rate){ChargeRate.SLOW->1.45f;ChargeRate.NORMAL->1.05f;ChargeRate.FAST->.72f;ChargeRate.SUPERFAST->.48f;ChargeRate.UNKNOWN->1.45f}
        return NexoraPolicy.pulse((age-.34f)%period,0f,period)
    }
    fun horizonSeconds(rate:ChargeRate)=when(rate){ChargeRate.SLOW->2.3f;ChargeRate.NORMAL->2.1f;ChargeRate.FAST->2f;ChargeRate.SUPERFAST->1.9f;else->2.1f}
}
