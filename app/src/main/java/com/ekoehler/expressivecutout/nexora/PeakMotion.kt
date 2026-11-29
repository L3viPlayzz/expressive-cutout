package com.ekoehler.expressivecutout.nexora

/** NEXORA visual timing only; never drives WindowManager geometry or charge measurement. */
internal object PeakMotion {
    fun effectAge(age:Float,rateAge:Float):Float = minOf(age,rateAge).coerceAtLeast(0f)
    fun waveOffset(tier:Int,index:Int):Float = if(tier<=0)0f else .30f*index.coerceIn(0,tier)/tier
    fun tier(rate:ChargeRate)=when(rate){ChargeRate.SLOW->0;ChargeRate.FAST->2;ChargeRate.SUPERFAST->3;else->1}
    fun horizonSeconds(rate:ChargeRate)=when(rate){ChargeRate.SLOW->2.3f;ChargeRate.NORMAL->2.1f;ChargeRate.FAST->2f;ChargeRate.SUPERFAST->1.9f;else->2.1f}
}
