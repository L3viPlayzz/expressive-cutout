package com.ekoehler.expressivecutout.nexora

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import kotlin.math.min
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.abs

internal enum class PerformanceTier(val effectsHz:Int,val icons:Int,val colors:Int){
    LITE(30,12,24), BALANCED(60,24,40), ULTRA(144,40,64)
}

/** A conservative starting point; runtime pressure and actual draw cadence refine it. */
internal object PerformancePolicy{
    fun initial(ramMiB:Long,cores:Int,lowRam:Boolean,sdk:Int):PerformanceTier=when{
        lowRam || (ramMiB in 1..3584) || cores in 1..4 -> PerformanceTier.LITE
        ramMiB>=7168 && cores>=6 && sdk>=31 -> PerformanceTier.ULTRA
        else -> PerformanceTier.BALANCED
    }
    fun ceiling(base:PerformanceTier,availableMiB:Long,lowMemory:Boolean,saver:Boolean,thermal:Int):PerformanceTier{
        val limit=when{
            lowMemory || availableMiB in 1..192 || thermal>=3 -> PerformanceTier.LITE
            saver || availableMiB in 193..384 || thermal in 1..2 -> PerformanceTier.BALANCED
            else -> PerformanceTier.ULTRA
        }
        return PerformanceTier.entries[min(base.ordinal,limit.ordinal)]
    }
    /** Invalid or unknown overrides must preserve automatic cadence adaptation. */
    fun normalizeOverride(value:String?):String=PerformanceTier.entries.firstOrNull{it.name.equals(value,true)}?.name ?: "auto"
    fun lower(tier:PerformanceTier)=PerformanceTier.entries[(tier.ordinal-1).coerceAtLeast(0)]
    fun higher(tier:PerformanceTier)=PerformanceTier.entries[(tier.ordinal+1).coerceAtMost(PerformanceTier.ULTRA.ordinal)]
    fun effectHz(tier:PerformanceTier,displayHz:Float):Float=min(tier.effectsHz.toFloat(),displayHz.takeIf{it.isFinite() && it>=24f} ?: 60f)
    fun lateInterval(gap:Float,expected:Float):Boolean=gap.isFinite() && expected.isFinite() && expected>0f && gap in (expected*1.65f)..250f
}

/** Main-thread, process-local. No timer, uploads, benchmark at startup or forced display mode. */
internal class AdaptivePerformance(context:Context){
    private val am=context.getSystemService(ActivityManager::class.java)
    private val power=context.getSystemService(PowerManager::class.java)
    private val prefs=context.getSharedPreferences("nexora",Context.MODE_PRIVATE)
    private val memory=ActivityManager.MemoryInfo()
    private val cores=Runtime.getRuntime().availableProcessors()
    private var totalMiB=0L
    private var availableMiB=0L
    private var lowRam=am?.isLowRamDevice==true
    private var thermal=0
    private var saver=false
    private var sampledAt=-10000L
    private var lastStep=-30000L
    private var trimUntil=0L
    private var previousOverride="auto"
    private var limit=PerformanceTier.BALANCED
    private var cadenceCap=PerformanceTier.ULTRA
    private var lastDraw=0L
    private var expectedMs=0f
    private var intervals=0
    private var late=0
    private var badWindows=0
    private var goodWindows=0
    private var displayHz=60f
    var tier=PerformanceTier.BALANCED
        private set
    init{refresh(60f,true)}

    fun refresh(hz:Float,force:Boolean=false):Boolean{
        val now=SystemClock.uptimeMillis()
        displayHz=hz.takeIf{it.isFinite() && it>=24f} ?: 60f
        if(!force && now-sampledAt<5000L)return false
        sampledAt=now
        runCatching{am?.getMemoryInfo(memory)}
        totalMiB=memory.totalMem/1048576L;availableMiB=memory.availMem/1048576L
        saver=power?.isPowerSaveMode==true
        thermal=runCatching{power?.currentThermalStatus ?: 0}.getOrDefault(0)
        val base=PerformancePolicy.initial(totalMiB,cores,lowRam,Build.VERSION.SDK_INT)
        val override=if(com.ekoehler.expressivecutout.BuildConfig.NEXORA_DEV)PerformancePolicy.normalizeOverride(prefs.getString("performance_override","auto")) else "auto"
        if(override!=previousOverride){previousOverride=override;cadenceCap=PerformanceTier.ULTRA;resetCadence()}
        val chosen=PerformanceTier.entries.firstOrNull{it.name.equals(override,true)} ?: base
        limit=PerformancePolicy.ceiling(chosen,availableMiB,memory.lowMemory || now<trimUntil,saver,thermal)
        val next=PerformanceTier.entries[min(limit.ordinal,if(override=="auto")cadenceCap.ordinal else PerformanceTier.ULTRA.ordinal)]
        val changed=next!=tier
        if(changed){tier=next;resetCadence();lastStep=now}
        publish()
        return changed
    }

    /** Only count intervals when our own preceding draw requested another effect frame.
     * Exclude idle, geometry retargets, and unusually long scheduling gaps. Not GPU FPS. */
    fun frame(now:Long):Boolean{
        if(expectedMs<=0f || lastDraw<=0L){lastDraw=now;return false}
        val gap=(now-lastDraw).toFloat();lastDraw=now
        val expected=expectedMs;expectedMs=0f
        if(gap<expected*.5f || gap>250f || gap<=0f){if(gap>250f || gap<=0f)resetCadence();return false}
        intervals++
        if(PerformancePolicy.lateInterval(gap,expected))late++
        if(intervals<48)return false
        val slow=late*100>=intervals*35
        val good=late*100<=intervals*10
        badWindows=if(slow)badWindows+1 else 0
        goodWindows=if(good)goodWindows+1 else 0
        intervals=0;late=0
        if(com.ekoehler.expressivecutout.BuildConfig.NEXORA_DEV && PerformancePolicy.normalizeOverride(prefs.getString("performance_override","auto"))!="auto")return false
        val old=tier
        if(badWindows>=2 && now-lastStep>=5000L && tier!=PerformanceTier.LITE){
            cadenceCap=PerformancePolicy.lower(tier);badWindows=0;goodWindows=0
        }else if(goodWindows>=3 && now-lastStep>=20000L && cadenceCap.ordinal<limit.ordinal){
            cadenceCap=PerformancePolicy.higher(cadenceCap);badWindows=0;goodWindows=0
        }else return false
        refresh(displayHz,true)
        return old!=tier
    }
    fun requested(now:Long,interval:Float){if(interval.isFinite() && interval>0f){lastDraw=now;expectedMs=interval}else resetCadence()}
    fun resetCadence(){lastDraw=0L;expectedMs=0f;intervals=0;late=0;badWindows=0;goodWindows=0}
    /** Temporarily cap effects during memory pressure without permanently lowering the cadence profile. */
    fun onTrim(){trimUntil=SystemClock.uptimeMillis()+30000L;refresh(displayHz,true)}
    fun report():String{
        val soc=if(Build.VERSION.SDK_INT>=31)listOf(Build.SOC_MANUFACTURER,Build.SOC_MODEL).filter{it.isNotBlank() && it!="unknown"}.joinToString(" ") else Build.HARDWARE
        return "${tier.name} • ${PerformancePolicy.effectHz(tier,displayHz).toInt()} Hz effect target\nRAM: $totalMiB MiB total • $availableMiB MiB available\nCPU: $cores available cores • ${soc.ifBlank{"Unknown"}}\nAndroid API ${Build.VERSION.SDK_INT} • display ${displayHz.toInt()} Hz\nPower saver: $saver • thermal status: $thermal"
    }
    private fun publish(){if(com.ekoehler.expressivecutout.BuildConfig.NEXORA_DEV)AdaptivePerformanceStatus.report=report()}
}

internal object AdaptivePerformanceStatus{
    var report="Overlay not connected"
    fun clear(){report="Overlay not connected"}
}

/** Physical camera when safe, otherwise a virtual anchor below the status bar. */
internal object PlacementPolicy{
    fun cameraFits(centerX:Float,centerY:Float,width:Float,height:Float,screenWidth:Float,density:Float):Boolean=
        centerX in screenWidth*.25f..screenWidth*.75f && centerY>0f && centerY<64f*density &&
            width in 1f..72f*density && height in 1f..44f*density
    /** Shift the visual center while growing the capsule only as needed to cover the camera. */
    fun cameraVertical(center:Float,half:Float,baseHeight:Int,offset:Float):Pair<Int,Int>{
        val height=maxOf(baseHeight,ceil(2f*(half+abs(offset))+2f).toInt())
        val top=(center+offset-height/2f).roundToInt().coerceAtLeast(0)
        val safeTop=minOf(top,floor(center-half).toInt().coerceAtLeast(0))
        return safeTop to maxOf(height,ceil(center+half-safeTop).toInt())
    }
    /** A floating island can move upward only within its existing status-bar gap. */
    fun floatingOffset(base:Int,gap:Int,offset:Float):Int=
        (base+offset.roundToInt()).coerceAtLeast((base-gap).coerceAtLeast(0))
    fun floatingTop(statusTop:Int,cutoutBottom:Int,gap:Int):Int=maxOf(statusTop,cutoutBottom,0)+gap.coerceAtLeast(0)
}
