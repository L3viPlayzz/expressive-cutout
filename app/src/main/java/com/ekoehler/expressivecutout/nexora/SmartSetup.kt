package com.ekoehler.expressivecutout.nexora

import android.content.Context
import android.os.SystemClock
import com.ekoehler.expressivecutout.core.CutoutMetrics
import com.ekoehler.expressivecutout.permissions.Permissions
import com.ekoehler.expressivecutout.service.CutoutNotificationListenerService
import kotlin.math.ceil

internal object SetupPolicy{
    fun height(cameraHeightDp:Float,compatible:Boolean):Int=
        if(compatible && cameraHeightDp.isFinite() && cameraHeightDp>0f)maxOf(28,ceil(cameraHeightDp+3f).toInt()).coerceAtMost(44) else 28
    fun mayRetry(granted:Boolean,bound:Boolean,now:Long,last:Long):Boolean=granted && !bound && now>=0L && (last<0L || (now>=last && now-last>=30000L))
}
internal object SmartSetup{
    private var lastRebind=-1L
    fun apply(context:Context,replace:Boolean=false){
        val prefs=context.getSharedPreferences("nexora",Context.MODE_PRIVATE)
        val dm=context.resources.displayMetrics
        val bounds=CutoutMetrics.displayCutoutBoundsPx(context)
        val compatible=bounds?.let{PlacementPolicy.cameraFits(it.centerX(),it.centerY(),it.width(),it.height(),dm.widthPixels.toFloat(),dm.density)}==true
        val editor=prefs.edit()
        fun setInt(key:String,value:Int){if(replace || !prefs.contains(key))editor.putInt(key,value)}
        setInt("island_width",100)
        setInt("island_height_v2",SetupPolicy.height((bounds?.height() ?: 0f)/dm.density,compatible))
        setInt("island_x",0);setInt("island_y_v2",0)
        if(replace || !prefs.contains("floating_fallback"))editor.putBoolean("floating_fallback",true)
        editor.apply()
    }
    fun recover(context:Context):Boolean{
        val now=SystemClock.elapsedRealtime()
        if(CutoutNotificationListenerService.bound.value){lastRebind=-1L;return false}
        if(!SetupPolicy.mayRetry(Permissions.isNotificationAccessGranted(context),false,now,lastRebind))return false
        lastRebind=now
        CutoutNotificationListenerService.requestRebind(context)
        return true
    }
    fun geometryLabel(context:Context):String{
        val dm=context.resources.displayMetrics
        val bounds=CutoutMetrics.displayCutoutBoundsPx(context)
        return if(bounds?.let{PlacementPolicy.cameraFits(it.centerX(),it.centerY(),it.width(),it.height(),dm.widthPixels.toFloat(),dm.density)}==true)"Camera island" else "Floating island"
    }
}
