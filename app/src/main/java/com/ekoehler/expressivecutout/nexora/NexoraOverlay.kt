package com.ekoehler.expressivecutout.nexora

import android.accessibilityservice.AccessibilityService
import com.ekoehler.expressivecutout.BuildConfig
import android.animation.ValueAnimator
import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.Context
import android.graphics.*
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.*
import androidx.compose.ui.graphics.asAndroidBitmap
import com.ekoehler.expressivecutout.core.*
import com.ekoehler.expressivecutout.service.CutoutNotificationListenerService
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import kotlin.math.*

/** Process-local only: calibration must never remain visible after leaving the screen. */
internal object NexoraCalibration {
    val mode = kotlinx.coroutines.flow.MutableStateFlow(0) // 0 off, 1 compact, 2 expanded, 3 charging
    val requests = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity=4)
    val integrationEnabled=kotlinx.coroutines.flow.MutableStateFlow(false)
}

/** NEXORA Reborn: independent native Canvas renderer; only the event producers are shared. */
class NexoraOverlay(private val service: AccessibilityService) {
    private val wm = requireNotNull(service.getSystemService(WindowManager::class.java))
    private val power = requireNotNull(service.getSystemService(PowerManager::class.java))
    private val keyguard = requireNotNull(service.getSystemService(KeyguardManager::class.java))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())
    /** Ignore framework callbacks already queued after this overlay has been stopped. */
    private var stopped=false
    private val prefs = service.getSharedPreferences("nexora", Context.MODE_PRIVATE)
    private var language=NexoraLanguage.current(service)
    private fun tr(value:String)=NexoraLanguage.text(service,value,language)
    private var density = service.resources.displayMetrics.density
    private val performance=AdaptivePerformance(service)
    private var floatingPlacement=false
    private var cachedDisplayHz=60f
    private fun displayHz()=cachedDisplayHz
    private fun updateDisplayHz(){cachedDisplayHz=displayManager?.getDisplay(Display.DEFAULT_DISPLAY)?.refreshRate?.takeIf{it.isFinite() && it>=24f} ?: 60f}
    private fun syncPerformance(force:Boolean=false){
        if(performance.refresh(displayHz(),force))applyPerformance()
    }
    private fun applyPerformance(){iconCache.resize(performance.tier.icons);accentCache.resize(performance.tier.colors)}
    fun trimPerformance(){performance.onTrim();applyPerformance();iconCache.trimToSize(6);accentCache.trimToSize(12)}
    private fun compatibleCutout(screen:Int):RectF?=CutoutMetrics.displayCutoutBoundsPx(service)?.takeIf{PlacementPolicy.cameraFits(it.centerX(),it.centerY(),it.width(),it.height(),screen.toFloat(),density)}
    private fun floatingTop():Int {
        val status=if(Build.VERSION.SDK_INT>=30)wm.currentWindowMetrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout()).top else {
            val id=service.resources.getIdentifier("status_bar_height","dimen","android")
            if(id>0)service.resources.getDimensionPixelSize(id) else dp(28f).toInt()
        }
        val bottom=CutoutMetrics.displayCutoutBoundsPx(service)?.bottom?.let{ceil(it).toInt()} ?: 0
        return PlacementPolicy.floatingTop(status,bottom,dp(6f).roundToInt())
    }
    private fun dp(x: Float) = x * density
    private var panel: IslandView? = null
    private var params: WindowManager.LayoutParams? = null
    private var flash: Card? = null
    private val pending = java.util.ArrayDeque<Pair<Long,Card>>()
    private var inboxScroll=0f
    private fun inboxMaxScroll()=max(0f,dp(48f)*inboxRows.size-dp(180f))
    private fun signatureOnly(card:Card?)=when(card?.kind){"unlock","connect","system","lock"->true;else->false}
    private var inboxOpen=false
    private var notchTarget:View?=null
    private var notchBounds:Rect?=null
    private var notchOwner:View?=null
    private var notchStartX=0f
    private var notchStartY=0f
    private var notchStartTime=0L
    private var notchTravel=0f
    private fun notchAllowed()=enabled("enabled") && enabled("notch_inbox") && enabled("inbox") && enabled("notifications") && !focused() && displayAwake() && !keyguard.isKeyguardLocked && !ringing() && NexoraCalibration.mode.value==0 && service.resources.configuration.orientation==android.content.res.Configuration.ORIENTATION_PORTRAIT
    private fun cancelNotchGesture(){notchOwner=null}
    private fun notchTouch(owner:View,e:MotionEvent):Boolean{
        if(!notchAllowed()){cancelNotchGesture();return false}
        when(e.actionMasked){
            MotionEvent.ACTION_DOWN->{
                notchOwner=owner;notchStartX=e.rawX;notchStartY=e.rawY
                notchStartTime=SystemClock.uptimeMillis();notchTravel=0f
            }
            MotionEvent.ACTION_MOVE->if(notchOwner===owner)notchTravel=max(notchTravel,hypot(e.rawX-notchStartX,e.rawY-notchStartY))
            MotionEvent.ACTION_POINTER_DOWN,MotionEvent.ACTION_CANCEL->cancelNotchGesture()
            MotionEvent.ACTION_UP->{
                if(notchOwner!==owner)return true
                cancelNotchGesture()
                val distance=max(notchTravel,hypot(e.rawX-notchStartX,e.rawY-notchStartY))
                if(distance<=dp(12f) && SystemClock.uptimeMillis()-notchStartTime<ViewConfiguration.getLongPressTimeout()){
                    if(enabled("haptics"))owner.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    owner.performClick()
                    if(inboxOpen)closeInbox() else openInbox()
                }
            }
        }
        return true
    }
    private var inboxRows:List<InboxNotification> = emptyList()
    private var inboxSource:List<InboxNotification>?=null
    private var inboxMuted:Set<String>?=null
    private var inboxSilent=false
    private var inboxFiltered:List<InboxNotification> = emptyList()
    /** Locally hidden revisions; Android remains the owner of the actual notifications. */
    private val dismissedInbox=mutableMapOf<String,Long>()
    /** Hide only the selected revision, keeping newer posts with the same key eligible. */
    private fun dismissInbox(item:InboxNotification){
        dismissedInbox[item.key]=item.postTimeMs
        inboxSource=null
        pending.removeAll{it.second.key==item.key && it.second.postTimeMs==item.postTimeMs}
        if(flash?.key==item.key && flash?.postTimeMs==item.postTimeMs){flash=null;flashUntil=0L;autoCollapseAt=0L;autoFocus=null}
        render()
    }
    private fun eligibleInbox():List<InboxNotification>{
        if(focused() || !enabled("inbox") || !enabled("notifications")){inboxSource=null;inboxFiltered=emptyList();return emptyList()}
        val source=NotificationInboxBus.items.value;val silent=enabled("silent_notifications")
        if(source!==inboxSource || mutedApps!=inboxMuted || silent!=inboxSilent){inboxSource=source;inboxMuted=mutedApps;inboxSilent=silent;inboxFiltered=source.filter{it.packageName !in mutedApps && (silent || !it.silent) && dismissedInbox[it.key]!=it.postTimeMs}}
        return inboxFiltered
    }
    private fun openInbox(){
        if(ringing() || focused() || keyguard.isKeyguardLocked || !enabled("enabled") || !displayAwake())return
        val rows=eligibleInbox()
        if(rows.isEmpty())return
        inboxOpen=true;inboxScroll=0f;flash=null;flashUntil=0L;browsing=false;expanded=true;autoCollapseAt=0L;autoFocus="inbox";selectedId=null
        render()
    }
    private fun closeInbox(){
        inboxOpen=false;inboxRows=emptyList();inboxScroll=0f;expanded=false;browsing=false;autoCollapseAt=0L;autoFocus=null;selectedId=null
        render()
    }
    private fun removeNotch(){
        if(notchTarget!=null){
            cancelNotchGesture()
            notchTarget?.let{runCatching{wm.removeViewImmediate(it)}}
        }
        notchTarget=null;notchBounds=null
    }
    private fun syncNotch(){
        // A small transparent target even when idle if a configured shortcut is useful.
        // Never creates a screen-wide overlay or draws on AOD.
        if(panel!=null || !displayVisible || !notchAllowed()){removeNotch();return}
        if(eligibleInbox().isEmpty()){removeNotch();return}
        val screen=if(Build.VERSION.SDK_INT>=30)wm.currentWindowMetrics.bounds.width() else service.resources.displayMetrics.widthPixels
        val bounds=compatibleCutout(screen)
        if(bounds==null && !enabled("floating_fallback")){removeNotch();return}
        val pad=dp(13f)
        val width=max(dp(40f),(bounds?.width() ?: dp(14f))+2*pad).roundToInt().coerceAtMost(screen.coerceAtLeast(1))
        val height=if(bounds!=null)max(dp(22f),bounds.height()+dp(12f)).roundToInt() else dp(24f).roundToInt()
        val x=((bounds?.centerX() ?: screen/2f)-width/2f).roundToInt().coerceIn(0,(screen-width).coerceAtLeast(0))
        val y=if(bounds!=null)(bounds.centerY()-height/2f).roundToInt().coerceAtLeast(0) else PlacementPolicy.floatingOffset(floatingTop(),dp(6f).roundToInt(),dp(prefs.getInt("island_y_v2",0).coerceIn(-10,10).toFloat()))
        val area=Rect(x,y,x+width,y+height)
        if(notchTarget!=null && notchBounds==area)return
        removeNotch()
        val target=object:View(service){
            private val ink=Paint(Paint.ANTI_ALIAS_FLAG)
            override fun onDraw(canvas:Canvas){
                super.onDraw(canvas)
                ink.color=INDICATOR
                canvas.drawCircle(width-dp(6f),height/2f,dp(2f),ink)
            }
            override fun performClick():Boolean{super.performClick();return true}
            override fun onTouchEvent(event:MotionEvent)=notchTouch(this,event)
        }.apply{isClickable=true;contentDescription="NEXORA notification inbox"}
        val lp=WindowManager.LayoutParams(width,height,WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,PixelFormat.TRANSLUCENT)
        lp.gravity=Gravity.TOP or Gravity.LEFT;lp.x=x;lp.y=y
        lp.layoutInDisplayCutoutMode=if(Build.VERSION.SDK_INT>=30)WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        lp.title="NEXORA notification inbox"
        runCatching{wm.addView(target,lp);notchTarget=target;notchBounds=area}
    }
    private var mutedApps:Set<String> = emptySet()
    private var foregroundPackage:String?=null
    private fun hidePlayer(pkg:String?)=NexoraPolicy.hideDuplicate(enabled("hide_in_player"),foregroundPackage,pkg)
    /** The lock screen may show active music only, never paused sessions or notification content. */
    private fun lockMusicCard():Card? {
        val media=NowPlayingBus.state.value ?: return null
        if(!NexoraPolicy.lockMusicVisible(enabled("music"),enabled("music_on_lock"),media.isPlaying,focused(),media.packageName in mutedApps))return null
        return Card("music",media.title ?: "Now playing",media.artist.orEmpty(),VIOLET,packageName=media.packageName)
    }
    private fun systemCallOnly(pkg:String?)=pkg!=null && pkg!=service.packageName && FinalDesign.systemCall(prefs.getString("active_call_mode","auto") ?: "auto",Build.MANUFACTURER,Build.MODEL,Build.VERSION.SDK_INT,pkg)
    private fun hideCall(pkg:String?)=!(BuildConfig.NEXORA_DEV && pkg==service.packageName) && NexoraPolicy.hideDuplicate(enabled("hide_in_dialer"),foregroundPackage,pkg)
    private fun focused()=enabled("focus_mode",false)
    private var batteryLevel = -1
    private val progressKeys=mutableSetOf<String>()
    /** Distinguish fresh posts from existing inbox entries and deduplicate the two delivery paths. */
    private var snapshotRevisions:Map<String,Long>?=null
    private val receivedRevisions=LinkedHashMap<String,Long>()
    private var plugged = false
    private var batteryStatus=-1
    private var batteryVoltage=-1
    private var plugType=0
    private var chargeRate=ChargeRate.UNKNOWN
    private var measuredWatts:Float?=null
    private val chargeSamples=ArrayDeque<Float>(3)
    /** Sample only while a transient charging card or an expanded live card is selected. */
    private fun chargeVisible()=current?.eventType=="CHARGING_STARTED" && current?.demoId==null && ChargeRate.canSample(plugged,batteryStatus==android.os.BatteryManager.BATTERY_STATUS_CHARGING) && (expanded || flash?.eventType=="CHARGING_STARTED")
    private var chargeJob:Job?=null
    private var chargeSession=0
    /** Cancel sampling and discard measurements whenever the selected charge session ends. */
    private fun stopChargeSampling(){
        chargeJob?.cancel();chargeJob=null
        measuredWatts=null;chargeSamples.clear();chargeRate=ChargeRate.UNKNOWN
    }
    private val batteryManager=service.getSystemService(android.os.BatteryManager::class.java)
    private fun updateChargeRate(){
        if(chargeJob?.isActive==true)return
        if(!plugged || batteryStatus!=android.os.BatteryManager.BATTERY_STATUS_CHARGING || !displayAwake() || !chargeVisible() || current?.demoId!=null)return
        val session=chargeSession
        chargeJob=scope.launch {
            while(isActive && plugged && chargeSession==session && displayAwake() && chargeVisible()){
                val voltage=batteryVoltage
                val sample=withContext(Dispatchers.IO){
                    runCatching{
                        val manager=batteryManager ?: return@runCatching null
                        val now=manager.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
                        val current=if(now==Int.MIN_VALUE || now==0)manager.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE)else now
                        ChargeRate.watts(current,voltage)
                    }.getOrNull()
                }
                if(!isActive || chargeSession!=session || !displayAwake() || !chargeVisible())break
                measuredWatts=sample
                if(sample==null)chargeSamples.clear() else {
                    if(chargeSamples.size>=3)chargeSamples.removeFirst()
                    chargeSamples.addLast(sample)
                }
                chargeRate=ChargeRate.classify(chargeSamples.toList(),batteryLevel)
                scheduleRender();delay(400L)
            }
        }
    }
    private fun chargingCard(base:Card):Card {
        if(base.eventType!="CHARGING_STARTED" || !plugged || base.demoId!=null)return base
        val pct=batteryLevel.takeIf{it>=0} ?: base.progress?.let{(it*100).roundToInt()}
        val full=batteryStatus==android.os.BatteryManager.BATTERY_STATUS_FULL
        val paused=batteryStatus==android.os.BatteryManager.BATTERY_STATUS_NOT_CHARGING || batteryStatus==android.os.BatteryManager.BATTERY_STATUS_DISCHARGING
        val title=when{full->"Fully charged";paused->"Charging paused";batteryStatus!=android.os.BatteryManager.BATTERY_STATUS_CHARGING->"Connected";else->chargeRate.title}
        val subtitle=buildString{
            if(pct!=null)append("$pct%")
            if(!full && !paused && batteryStatus==android.os.BatteryManager.BATTERY_STATUS_CHARGING){
                if(isNotEmpty())append(" • ")
                append(measuredWatts?.let{String.format(java.util.Locale.ROOT,"≈ %.1f W",it)} ?: tr("Measuring…"))
            }
        }
        return base.copy(title=title,detail=subtitle,progress=pct?.div(100f),chargeRate=if(full || paused)ChargeRate.UNKNOWN else chargeRate,badge=pct?.let{"$it%"})
    }
    private fun enabled(key:String, fallback:Boolean=true)=prefs.getBoolean(key,if(key=="enabled")!BuildConfig.NEXORA_DEV else fallback)
    private fun expandedMs()=NexoraPolicy.expandedMillis(3)
    private fun compactMs()=NexoraPolicy.compactMillis(3)
    private fun refreshBattery(intent:android.content.Intent?) {
        if(intent==null)return
        val level=intent.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL,-1)
        val scale=intent.getIntExtra(android.os.BatteryManager.EXTRA_SCALE,100)
        batteryLevel=ChargeRate.percent(level,scale) ?: -1
        val oldPlug=plugType;val oldStatus=batteryStatus
        plugType=intent.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED,0)
        plugged=plugType!=0
        batteryVoltage=intent.getIntExtra(android.os.BatteryManager.EXTRA_VOLTAGE,-1)
        batteryStatus=intent.getIntExtra(android.os.BatteryManager.EXTRA_STATUS,-1)
        if(oldPlug!=plugType || oldStatus!=batteryStatus){chargeSession++;stopChargeSampling()}
        if(oldPlug!=0 && !plugged){pending.removeAll{it.second.eventType=="CHARGING_STARTED" && it.second.demoId==null};if(flash?.eventType=="CHARGING_STARTED" && flash?.demoId==null){flash=null;flashUntil=0L;autoCollapseAt=0L;autoFocus=null;expanded=false}}
    }
    private var flashUntil = 0L
    private var autoCollapseAt = 0L
    private var autoFocus: String? = null
    private var selection = 0
    private var selectedId:String?=null
    private var demoSerial=0L
    private fun Card.identity():String=demoId?.let{"demo:$it"} ?: key?.let{"notification:$it"} ?: when(kind){"music","call","timer","energy","unlock","lock"->kind;else->"$kind:${eventType ?: title}"}
    private var expanded = false
    private var browsing = false
    private var mediaIntent: PendingIntent? = null
    private var callIntent: PendingIntent? = null
    private var timerIntent: PendingIntent? = null
    private var callActions: List<CutoutSignal.Notification.Action> = emptyList()
    private var wasRinging = false
    private fun ringing() = OnCallBus.state.value?.ongoing == false
    private var current: Card? = null
    private var leaving = false
    private var geometry: ValueAnimator? = null
    // px/ms, retained across compatible retargets.
    private var vx=0f;private var vy=0f;private var vw=0f;private var vh=0f
    private var reducedMotion=prefs.getBoolean("reduce_motion",false) || !ValueAnimator.areAnimatorsEnabled()
    private val iconCache=android.util.LruCache<String,android.graphics.drawable.Drawable>(performance.tier.icons)
    private val accentCache=android.util.LruCache<String,Int>(performance.tier.colors)
    private fun appAccent(pkg:String?):Int {
        if(pkg==null)return VIOLET
        accentCache.get(pkg)?.let{return it}
        val icon=appIcon(pkg) ?: return VIOLET
        val result=runCatching{
            val bitmap=Bitmap.createBitmap(32,32,Bitmap.Config.ARGB_8888)
            val old=Rect(icon.bounds)
            try{icon.setBounds(0,0,32,32);icon.draw(Canvas(bitmap));val pixels=IntArray(1024);bitmap.getPixels(pixels,0,32,0,0,32,32);FinalDesign.iconAccent(pixels,VIOLET)}finally{icon.setBounds(old);bitmap.recycle()}
        }.getOrDefault(VIOLET)
        accentCache.put(pkg,result);return result
    }
    private fun appIcon(pkg:String):android.graphics.drawable.Drawable? {
        iconCache.get(pkg)?.let{return it}
        return runCatching{service.packageManager.getApplicationIcon(pkg)}.getOrNull()?.also{iconCache.put(pkg,it)}
    }
    private var targetWidth = 0
    private var targetHeight = 0
    private var targetX = 0
    private var targetY = 0
    private var centerX = 0
    private var anchorX = 0
    private var physicalY = 0f
    private var anchorY = 0
    private var screenWidthPx = 0
    private val refresh = Runnable { render() }
    private val queuedRender=Runnable{render()}
    private var renderQueued=false
    private fun scheduleRender(){if(!stopped && !renderQueued){renderQueued=true;handler.post(queuedRender)}}
    private val prefListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key -> if(key=="performance_override")syncPerformance(true);reducedMotion=prefs.getBoolean("reduce_motion",false) || !ValueAnimator.areAnimatorsEnabled();NexoraCalibration.integrationEnabled.value=enabled("enabled");scheduleRender() }
    private val displayManager = service.getSystemService(android.hardware.display.DisplayManager::class.java)
    private var displayListenerRegistered = false
    private var screenReceiverRegistered = false
    private var lastUnlockAt = -10000L
    private var hadLockedScreen = false
    private var displayVisible=false
    private fun displayAwake():Boolean = NexoraPolicy.canDraw(power.isInteractive, displayManager?.getDisplay(Display.DEFAULT_DISPLAY)?.state == Display.STATE_ON)
    private val displayListener = object:android.hardware.display.DisplayManager.DisplayListener {
        override fun onDisplayAdded(id:Int)=Unit
        override fun onDisplayRemoved(id:Int){if(id==Display.DEFAULT_DISPLAY){render()}}
        override fun onDisplayChanged(id:Int){
            if(id==Display.DEFAULT_DISPLAY) {
                updateDisplayHz()
                // Use the same teardown on display sleep as on screen-off broadcasts.
                render()
            }
        }
    }
    private fun confirmedUnlock(){
        if(!NexoraPolicy.confirmedUnlockAllowed(hadLockedScreen,displayAwake(),keyguard.isKeyguardLocked,keyguard.isDeviceLocked))return
        hadLockedScreen=false
        if(!enabled("enabled") || !enabled("events") || !enabled("event_unlock",true) || ringing())return
        val now=SystemClock.uptimeMillis()
        if(now-lastUnlockAt<1300L)return
        lastUnlockAt=now
        hadLockedScreen=false
        if(focused())return
        // Keep playing music in place across unlock rather than interrupting it with a signature.
        if(lockMusicCard()!=null || NexoraPolicy.protectTransient(flash?.kind,now,flashUntil)){render();return}
        // A confirmed OS unlock, never an inferred face scan or a fake authentication prompt.
        activate(Card("unlock","Unlocked","Device unlocked",GREEN),now)
        render()
    }
    private val screenReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: android.content.Intent?) {
            if(stopped)return
            if (intent?.action == android.content.Intent.ACTION_SCREEN_OFF) {
                handler.removeCallbacks(refresh)
                displayVisible=false
                stopChargeSampling()
                pending.clear();  hadLockedScreen=keyguard.isDeviceLocked || keyguard.isKeyguardLocked
                flash = null; expanded = false; browsing = false; current = null; autoCollapseAt = 0L; autoFocus = null
                inboxOpen=false;cancelNotchGesture();removeNotch();remove()
            } else {
                when(intent?.action){
                    android.content.Intent.ACTION_BATTERY_CHANGED -> refreshBattery(intent)
                    android.content.Intent.ACTION_SCREEN_ON -> {if(plugged)updateChargeRate();if(keyguard.isDeviceLocked || keyguard.isKeyguardLocked)hadLockedScreen=true else if(hadLockedScreen)confirmedUnlock()}
                    android.content.Intent.ACTION_USER_PRESENT -> if(hadLockedScreen)confirmedUnlock()
                }
                render()
            }
        }
    }
    private data class Card(val kind: String, val title: String, val detail: String = "", val accent: Int = BLUE,
        val intent: PendingIntent? = null, val key: String? = null, val progress: Float? = null, val appIcon: android.graphics.drawable.Drawable? = null, val actions: List<CutoutSignal.Notification.Action> = emptyList(), val settingsAction:String?=null, val packageName:String?=null, val eventType:String?=null, val chargeRate:ChargeRate=ChargeRate.UNKNOWN, val badge:String?=null,val demoId:Long?=null,val appName:String?=null,val postTimeMs:Long=0L,val silent:Boolean=false)
    companion object {
        private val BLUE = Color.rgb(99, 202, 255)
        private val VIOLET = Color.rgb(181, 151, 255)
        private val INDICATOR=Color.rgb(185,165,239)
        private val GREEN = Color.rgb(89, 235, 164)
        private val RED = Color.rgb(255, 119, 137)
        private const val EXPANDED_MS = 3000L
        private const val COMPACT_EVENT_MS = 3000L
    }

    fun start() {
        updateDisplayHz();syncPerformance(true)
        prefs.registerOnSharedPreferenceChangeListener(prefListener)
        NexoraCalibration.integrationEnabled.value=enabled("enabled")
        hadLockedScreen=keyguard.isDeviceLocked || keyguard.isKeyguardLocked
        displayListenerRegistered=runCatching{displayManager?.registerDisplayListener(displayListener,handler);displayManager!=null}.getOrDefault(false)
        val filter = android.content.IntentFilter().apply {
            addAction(android.content.Intent.ACTION_SCREEN_OFF)
            addAction(android.content.Intent.ACTION_SCREEN_ON)
            addAction(android.content.Intent.ACTION_USER_PRESENT)
            addAction(android.content.Intent.ACTION_BATTERY_CHANGED)
        }
        screenReceiverRegistered = runCatching {
            val sticky=if (Build.VERSION.SDK_INT >= 33) service.registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            else service.registerReceiver(screenReceiver, filter)
            refreshBattery(sticky)
            true
        }.getOrDefault(false)
        scope.launch { IslandEventBus.signals.collect { signal ->
            when (signal) {
                is CutoutSignal.Notification -> receiveNotification(signal)
                is CutoutSignal.System -> if (!focused() && prefs.getBoolean("events", true)) {
                    val t = signal.type.name
                    if(!BuildConfig.NEXORA_DEV && (t.startsWith("ADB_") || t.startsWith("WIRELESS_DEBUGGING_")))return@collect
                    if(t=="CHARGING_STOPPED"){chargeSession++;stopChargeSampling();pending.removeAll{it.second.eventType=="CHARGING_STARTED" && it.second.demoId==null};if(flash?.eventType=="CHARGING_STARTED" && flash?.demoId==null){flash=null;flashUntil=0L;autoCollapseAt=0L;autoFocus=null;expanded=false;selectedId=null};scheduleRender();return@collect}
                    if(t=="DEVICE_LOCKED"){hadLockedScreen=hadLockedScreen || keyguard.isDeviceLocked || keyguard.isKeyguardLocked;return@collect}
                    if(t=="DEVICE_UNLOCKED"){confirmedUnlock();return@collect}
                    val kind = when {
                        t.startsWith("CHARGING") || t == "BATTERY_LOW" -> "energy"
                        t == "DEVICE_UNLOCKED" -> "unlock"
                        t == "DEVICE_LOCKED" -> "lock"
                        t.contains("WIFI") || t.contains("BLUETOOTH") || t.contains("VPN") || t.contains("HEADPHONES") || t.contains("HOTSPOT") -> "connect"
                        else -> "system"
                    }
                    if(!enabled("event_"+kind)) return@collect
                    val accent = when {
                        t.contains("DISCONNECTED") || t == "BATTERY_LOW" || t == "CHARGING_STOPPED" -> RED
                        kind == "energy" || kind == "unlock" -> GREEN
                        else -> BLUE
                    }
                    val charging=t=="CHARGING_STARTED" || t=="CHARGING_COMPLETE"
                    if(t=="CHARGING_STARTED"){chargeSession++;stopChargeSampling()}
                    val pct=signal.payload.collapsedBadgeText?.trim()?.removeSuffix("%")?.toIntOrNull()?.coerceIn(0,100)
                        ?: batteryLevel.takeIf{it>=0}
                    val detail=signal.payload.subtitle.orEmpty()
                    val badge=if(kind=="energy")pct?.let{"$it%"} else if(kind=="connect")detail.takeIf{it.isNotBlank()} ?: signal.payload.collapsedBadgeText else signal.payload.collapsedBadgeText
                    show(Card(kind, signal.payload.title ?: service.getString(signal.type.labelRes),
                        detail.ifBlank{badge.orEmpty()}, accent,
                        progress=if(charging)pct?.div(100f) else null, settingsAction=signal.payload.actionIntentAction,eventType=t,badge=badge))
                }
                is CutoutSignal.SystemEnded -> {
                    val type=signal.type.name
                    pending.removeAll{it.second.eventType==type}
                    if(flash?.eventType==type){flash=null;flashUntil=0L;autoCollapseAt=0L;autoFocus=null;expanded=false;scheduleRender()}
                }
                is CutoutSignal.Music -> {
                    if(NowPlayingBus.state.value?.packageName!=signal.packageName)return@collect
                    mediaIntent = NowPlayingBus.state.value?.sessionIntent ?: signal.contentIntent
                    if(!focused() && prefs.getBoolean("music",true) && signal.packageName !in mutedApps && !keyguard.isKeyguardLocked && !hidePlayer(signal.packageName) && current?.kind!="music") openLive("music")
                    else render()
                }
                is CutoutSignal.Call -> {
                    callIntent = signal.contentIntent; callActions = signal.actions
                    if (!signal.ongoing) openLive("call") else render()
                }
                is CutoutSignal.Timer -> { timerIntent = signal.contentIntent; if(enabled("timers") && !focused() && current?.kind!="timer")openLive("timer") else render() }
            }
        } }
        scope.launch { com.ekoehler.expressivecutout.data.AppPreferences(service).disabledPackages.collect { mutedApps=it; render() } }
        scope.launch { NexoraCalibration.mode.collect { render() } }
        scope.launch { NexoraCalibration.requests.collect { request ->
            if(request.startsWith("demo_") && !BuildConfig.NEXORA_DEV)return@collect
            if(!ringing() && !keyguard.isKeyguardLocked && enabled("enabled")) {
                if(request=="demo_clear"){pending.removeAll{it.second.demoId!=null};if(flash?.demoId==null)return@collect;inboxOpen=false;flash=null;pending.removeAll{it.second.demoId!=null};autoCollapseAt=0L;flashUntil=0L;expanded=false;autoFocus=null;render();return@collect}
                if(request=="demo_wifi" || request=="demo_bluetooth"){
                    val wifi=request=="demo_wifi"
                    show(Card("connect",if(wifi)"Wi-Fi connected" else "Bluetooth connected",if(wifi)"NEXORA Lab" else "NEXORA Buds",BLUE,eventType=if(wifi)"WIFI_CONNECTED" else "BLUETOOTH_CONNECTED",badge=if(wifi)"NEXORA Lab" else "NEXORA Buds",demoId=++demoSerial));return@collect
                }
                if(request in listOf("demo_face","demo_fingerprint")){val style=when(request){"demo_face"->"FACE_PREVIEW";"demo_fingerprint"->"FINGERPRINT_PREVIEW";else->null};show(Card("unlock","Unlocked","Animation preview",GREEN,eventType=style,demoId=++demoSerial));return@collect}
                if(request in listOf("demo_charge","demo_fast","demo_slow","demo_super")){
                    val rate=when(request){"demo_super"->ChargeRate.SUPERFAST;"demo_fast"->ChargeRate.FAST;"demo_slow"->ChargeRate.SLOW;else->ChargeRate.NORMAL}
                    val watts=when(rate){ChargeRate.SLOW->5.2f;ChargeRate.NORMAL->16.4f;ChargeRate.FAST->23.1f;else->45.0f}
                    show(Card("energy","Charging",String.format(java.util.Locale.ROOT,"84%% • ≈ %.1f W • Demo",watts),GREEN,progress=.84f,chargeRate=rate,badge="84%",demoId=++demoSerial));return@collect
                }
                if(request=="demo_music"){show(Card("music","Midnight Drive","NEXORA • Preview",VIOLET,progress=.60f,demoId=++demoSerial));return@collect}
                if(request=="demo_lock"){show(Card("lock","Locked","Animation preview",VIOLET,demoId=++demoSerial));return@collect}
                if(request=="demo_silent"){show(Card("system","Silent mode","Ringtone muted",VIOLET,eventType="RINGER_SILENT",demoId=++demoSerial));return@collect}
                if(request=="demo_message") {
                    show(Card("message","NEXORA preview","Your notification animation",appAccent(service.packageName),appIcon=appIcon(service.packageName),demoId=++demoSerial,appName="NEXORA",postTimeMs=System.currentTimeMillis()))
                    return@collect
                }
                if(request=="inbox"){openInbox();return@collect}
                flash=null; pending.clear(); autoCollapseAt=0L; expanded=true; browsing=request=="inbox"; selection=0; selectedId=null
                autoFocus=if(NotificationInboxBus.items.value.any{it.progress==null})"message" else "progress"; render()
            }
        } }
        scope.launch { ForegroundAppBus.packageName.collect{pkg->
            val previous=foregroundPackage;foregroundPackage=pkg
            if(inboxOpen && previous!=null && pkg!=null && previous!=pkg && pkg!=service.packageName){closeInbox()}else scheduleRender()
        } }
        scope.launch { NowPlayingBus.state.collect { mediaIntent=it?.sessionIntent;scheduleRender() } }
        scope.launch { MediaArtBus.state.collect { if(current?.kind=="music")scheduleRender() } }
        scope.launch { CutoutNotificationListenerService.bound.collect { connected ->
            if(!connected){
                pending.removeAll{it.second.key!=null && it.second.demoId==null}
                if(flash?.kind in listOf("message","progress") && flash?.demoId==null){flash=null;flashUntil=0L;autoCollapseAt=0L;autoFocus=null;expanded=false}
                inboxOpen=false;inboxRows=emptyList();inboxSource=null;inboxFiltered=emptyList();dismissedInbox.clear();progressKeys.clear();snapshotRevisions=null;receivedRevisions.clear();scheduleRender()
            }
        } }
        scope.launch { NotificationInboxBus.removed.collect { key ->
            progressKeys.remove(key);dismissedInbox.remove(key);receivedRevisions.remove(key);pending.removeAll{it.second.key==key}
            if(flash?.key==key){flash=null;flashUntil=0L;autoCollapseAt=0L;autoFocus=null;expanded=false;selectedId=null}
            scheduleRender()
        } }
        scope.launch { OnCallBus.state.collect { call ->
            val incoming = call?.ongoing == false
            if (incoming && !wasRinging) {
                cancelNotchGesture()
                inboxOpen=false;flash=null; flashUntil=0L; browsing=false
                expanded=true; autoCollapseAt=0L; autoFocus="call"
            } else if (wasRinging && !incoming) {
                expanded=false; autoCollapseAt=0L; browsing=false
                autoFocus=if(call!=null)"call" else null
                selection=0
            }
            wasRinging=incoming
            if(call==null){callActions=emptyList();callIntent=null}
            render()
        } }
        scope.launch { RunningTimerBus.state.collect { if(it==null)timerIntent=null;scheduleRender() } }
        scope.launch { DeviceLockBus.locked.collect { locked ->
            if(locked){inboxOpen=false;inboxRows=emptyList();cancelNotchGesture();removeNotch();hadLockedScreen=hadLockedScreen || keyguard.isDeviceLocked || keyguard.isKeyguardLocked;flash=null;pending.clear();browsing=false;expanded=false;autoCollapseAt=0L;autoFocus=null}
            else if(hadLockedScreen)confirmedUnlock()
            render()
        } }
        scope.launch { NotificationInboxBus.items.collect { items ->
            val active=items.filter{it.progress!=null || it.progressIndeterminate}.mapTo(mutableSetOf()){it.key}
            progressKeys.retainAll(active)
            val revisions=items.associate{it.key to it.postTimeMs}
            val previous=snapshotRevisions
            snapshotRevisions=revisions
            if(dismissedInbox.entries.removeAll{revisions[it.key]!=it.value})inboxSource=null
            if(CutoutNotificationListenerService.bound.value){
                // The first StateFlow snapshot can already contain a freshly posted notification
                // whose hot SharedFlow event was emitted before this overlay subscribed.
                // Recover only very recent, unseen revisions; older existing shade entries stay quiet.
                val wall=System.currentTimeMillis()
                items.asReversed().forEach{item->
                    if(NexoraPolicy.recoverNotification(previous?.get(item.key),receivedRevisions[item.key],item.postTimeMs,wall) && notificationAllowed(item.packageName,item.silent)){
                        CutoutNotificationListenerService.recoverNotificationSignal(item.key,item.postTimeMs)?.let(::receiveNotification)
                    }
                }
            }
            scheduleRender()
        } }
        render()
    }
    /** The same visibility gates apply to direct events and recovered posts. */
    private fun notificationAllowed(pkg:String,silent:Boolean)=enabled("enabled") && displayAwake() && !focused() && pkg !in mutedApps && enabled("notifications") && !keyguard.isKeyguardLocked && (!silent || enabled("silent_notifications"))
    /** Recover missing event delivery without replaying the notification on each ranking update. */
    private fun receiveNotification(signal:CutoutSignal.Notification){
        val key=signal.key
        val already=key!=null && receivedRevisions[key]==signal.postTimeMs
        if(key!=null){receivedRevisions[key]=signal.postTimeMs;while(receivedRevisions.size>256)receivedRevisions.remove(receivedRevisions.keys.first())}
        if(!notificationAllowed(signal.packageName,signal.isSilent))return
        val p=signal.progressData
        val live=p!=null && !p.isComplete && enabled("live_progress")
        if(already && !live && flash?.key!=key && key!=null)return
        val duplicate=live && key?.let{!progressKeys.add(it)}==true
        if(duplicate && flash?.key!=key)return
        if(p?.isComplete==true)key?.let{progressKeys.remove(it)}
        val showText=enabled("message_text")
        show(Card(if(live)"progress" else "message",if(showText)signal.title?.takeIf{it.isNotBlank()} ?: signal.appName ?: "Notification" else signal.appName ?: "Notification",
            if(showText)signal.text ?: signal.appName.orEmpty() else signal.appName.orEmpty(),appAccent(signal.packageName),signal.contentIntent,key,
            p?.takeIf{it.max>0}?.let{it.current.toFloat()/it.max},appIcon(signal.packageName),if(showText)signal.actions.sortedByDescending{it.reply!=null}.take(8) else emptyList(),packageName=signal.packageName,appName=signal.appName,postTimeMs=signal.postTimeMs,silent=signal.isSilent))
    }
    private fun openLive(kind: String) {
        if(!enabled("enabled") || !displayAwake() || (keyguard.isKeyguardLocked && kind!="call"))return
        if(kind!="call" && (ringing() || NexoraPolicy.protectTransient(flash?.kind,SystemClock.uptimeMillis(),flashUntil))){scheduleRender();return}
        inboxOpen=false;flash=null; flashUntil=0L
        autoFocus=kind
        browsing=false
        expanded=true
        autoCollapseAt=if(kind=="call" && ringing())0L else SystemClock.uptimeMillis()+expandedMs()
        render()
    }
    private fun show(card: Card) {
        if(!enabled("enabled") || !displayAwake())return
        if(keyguard.isKeyguardLocked && card.kind in setOf("message","progress"))return
        // Incoming calls keep priority until answered or declined.
        val now=SystemClock.uptimeMillis()
        if(card.key!=null && dismissedInbox[card.key]==card.postTimeMs)return
        if(card.eventType=="CHARGING_STARTED" && flash?.eventType=="CHARGING_STARTED"){flash=card;scheduleRender();return}
        if(card.kind=="progress" && card.key!=null && flash?.key!=card.key && NotificationInboxBus.items.value.any{it.key==card.key && (it.progress!=null || it.progressIndeterminate)} && current?.key==card.key){render();return}
        if(card.key!=null && card.key==flash?.key && card.kind==flash?.kind && (card.kind=="progress" || (card.title==flash?.title && card.detail==flash?.detail))){
            flash=card; render(); return
        }
        if(inboxOpen && card.demoId==null && card.kind in setOf("message","progress")){scheduleRender();return}
        if(inboxOpen && !ringing()){inboxOpen=false;inboxRows=emptyList();inboxScroll=0f}
        if(ringing() || (card.demoId==null && flash?.kind=="message" && now<autoCollapseAt && (card.key==null || card.key!=flash?.key)) || (card.demoId==null && flash?.kind=="energy" && card.kind!="energy" && now<flashUntil) || (card.demoId==null && enabled("queue_events",false) && flash!=null && now<autoCollapseAt && (card.key==null || card.key!=flash?.key))){
            if(card.key!=null)pending.removeAll{it.second.key==card.key}
            if(pending.size>=8)pending.removeFirst()
            pending.addLast(now to card)
            return
        }
        activate(card,now)
        render()
    }
    private fun activate(card:Card, now:Long) {
        if(BuildConfig.NEXORA_DEV && card.demoId!=null)NexoraBenchmark.accept(card.demoId,card.kind,card.chargeRate.name)
        inboxOpen=false;flash=card
        val transientSignature=signatureOnly(card)
        autoCollapseAt=now+if(card.kind=="message")NexoraPolicy.NOTIFICATION_DWELL_MS else if(card.kind=="energy" && (card.eventType=="CHARGING_STARTED" || card.demoId!=null))expandedMs()+325L else if(card.kind=="unlock")2400L else if(card.kind=="connect" || card.kind=="system")maxOf(2600L,expandedMs()) else expandedMs()
        flashUntil=autoCollapseAt+if(transientSignature || card.kind=="message")0L else compactMs()
        autoFocus=card.kind
        selection=0
        browsing=false
        expanded=true
    }
    /** Recheck preferences at display time, not only when a post first enters the queue. */
    private fun notificationCardAllowed(card:Card):Boolean = NexoraPolicy.notificationCardAllowed(card.kind,enabled("notifications"),enabled("silent_notifications"),enabled("live_progress"),card.silent,card.packageName in mutedApps)
    private fun cards(): List<Card> {
        val result = mutableListOf<Card>()
        val locked = keyguard.isKeyguardLocked
        val preview = NexoraCalibration.mode.value
        if (!locked && !ringing() && preview != 0) return listOf(
            if (preview == 3) Card("energy", "Charging", "84%", GREEN, progress=.84f)
            else Card("music", "Midnight Drive", "Now playing", VIOLET, progress = .60f)
        )
        val now=SystemClock.uptimeMillis()
        if(NexoraPolicy.shouldCollapse(now,autoCollapseAt,ringing())){
            autoCollapseAt=0L; expanded=false
            if(signatureOnly(flash) || flash?.kind=="message"){flash=null;flashUntil=0L;selectedId=null;selection=0}
            else if(flash!=null)flashUntil=NexoraPolicy.compactDeadline(now,flashUntil,compactMs())
        }
        if(now>=flashUntil || flash?.packageName?.let{it in mutedApps}==true) flash=null
        if(flash?.let{!notificationCardAllowed(it)}==true){flash=null;flashUntil=0L;autoCollapseAt=0L;autoFocus=null;expanded=false;selectedId=null}
        if(focused()){flash=null;pending.clear();inboxOpen=false;browsing=false}
        if(flash==null && !inboxOpen && !ringing() && autoFocus==null && autoCollapseAt>0L && current?.kind in setOf("message","progress","energy","unlock","connect","system")){autoCollapseAt=0L;expanded=false}
        pending.removeAll{(_,card)->!notificationCardAllowed(card) || card.key?.let{dismissedInbox[it]==card.postTimeMs}==true}
        if(flash?.let{card->card.key?.let{dismissedInbox[it]==card.postTimeMs}}==true){flash=null;flashUntil=0L;autoCollapseAt=0L;autoFocus=null;expanded=false}
        while(pending.isNotEmpty() && now-pending.peekFirst()!!.first>30000L)pending.removeFirst()
        if(!locked && !ringing() && !browsing && !inboxOpen && flash==null && pending.isNotEmpty()) activate(pending.removeFirst().second,now)
        flash?.takeIf { !locked || (it.kind != "message" && it.kind != "progress") }?.let {
            if(it.kind in setOf("message","progress") && !enabled("message_text")) result.add(it.copy(title=it.packageName?.let{pkg->runCatching{service.packageManager.getApplicationLabel(service.packageManager.getApplicationInfo(pkg,0)).toString()}.getOrNull()} ?: "Notification",detail="",actions=emptyList())) else if(locked && it.kind=="connect")result.add(it.copy(detail="",badge=null)) else result.add(chargingCard(it))
        }
        if (locked) {
            lockMusicCard()?.let{result.add(it)}
            if(enabled("lock_wake",false) && enabled("events") && keyguard.isDeviceLocked && result.none{it.kind=="lock" || it.kind=="unlock" || it.kind=="music"} && !ringing())result.add(Card("lock","Locked","Unlock your device",VIOLET))
            OnCallBus.state.value?.takeIf{!it.ongoing || !systemCallOnly(it.packageName)}?.let { result.add(Card("call",if(it.ongoing)"On call" else "Incoming call",if(it.ongoing)"Call in progress" else "Unlock to view",GREEN)) }
            return result
        }
        if(ringing())inboxOpen=false
        inboxRows=if(inboxOpen)eligibleInbox()else emptyList()
        if(inboxOpen && inboxRows.isNotEmpty()){
            inboxScroll=inboxScroll.coerceIn(0f,inboxMaxScroll())
            return listOf(Card("inbox","Notifications","",VIOLET))
        }
        if(inboxOpen){inboxOpen=false;expanded=false}
        if(!focused() && enabled("notifications") && enabled("live_progress")) NotificationInboxBus.items.value.filter{it.packageName !in mutedApps && (enabled("silent_notifications") || !it.silent) && (it.progress!=null || it.progressIndeterminate) && it.key!=flash?.key && dismissedInbox[it.key]!=it.postTimeMs}.take(5).forEach{
            result.add(Card("progress",if(enabled("message_text"))it.title.ifBlank{it.appName}else it.appName,it.appName,appAccent(it.packageName),key=it.key,progress=it.progress,appIcon=appIcon(it.packageName),packageName=it.packageName,appName=it.appName,postTimeMs=it.postTimeMs,silent=it.silent))
        }
        if(!focused() && enabled("charge_live",false) && enabled("events") && enabled("event_energy") && plugged && batteryLevel>=0 && flash?.kind!="energy") result.add(chargingCard(Card("energy","Charging","$batteryLevel%",GREEN,progress=batteryLevel/100f,eventType="CHARGING_STARTED",badge="$batteryLevel%")))
        if (!focused() && prefs.getBoolean("music", true)) NowPlayingBus.state.value?.takeIf { it.packageName !in mutedApps && !hidePlayer(it.packageName) && (it.isPlaying || (expanded && current?.kind == "music")) }?.let {
            result.add(Card("music", it.title ?: "Now playing", it.artist.orEmpty(), VIOLET, it.sessionIntent,packageName=it.packageName))
        }
        OnCallBus.state.value?.takeIf{!it.ongoing || (!hideCall(it.packageName) && !systemCallOnly(it.packageName))}?.let { result.add(Card("call", it.callerLabel, if (it.ongoing) "On call" else "Incoming call", GREEN, if(it.notificationKey!=null)it.contentIntent else callIntent,packageName=it.packageName,postTimeMs=it.postTimeMs)) }
        if(!focused() && enabled("timers"))RunningTimerBus.state.value?.let { result.add(Card("timer", it.label ?: "Timer", "", BLUE, if(it.notificationKey!=null)it.contentIntent else timerIntent,packageName=it.packageName,postTimeMs=it.postTimeMs)) }
        if (browsing && !focused() && enabled("inbox") && enabled("notifications")) eligibleInbox().forEach {
            if (it.packageName !in mutedApps && it.key != flash?.key && result.none{card->card.key==it.key} && (enabled("silent_notifications") || !it.silent)) result.add(Card("message", if(enabled("message_text"))it.title else it.appName, it.appName, appAccent(it.packageName), key = it.key, appIcon=appIcon(it.packageName),packageName=it.packageName,appName=it.appName,postTimeMs=it.postTimeMs,silent=it.silent))
        }
        if(browsing && result.none{it.kind=="message" || it.kind=="progress"})browsing=false
        return result
    }
    // Keep the window stable during animation. Only the Canvas geometry morphs per frame;
    // WindowManager gets one resize before the transition and one when it settles.
    private fun settleHost(v:IslandView,x:Int,y:Int,w:Int,h:Int){
        val lp=params ?: return
        if(Build.VERSION.SDK_INT>=33 && !v.preview && v.updateTouchRegion()){
            val left=screenWidthPx/2-lp.width/2+lp.x
            layout(v,left,lp.y,lp.width,lp.height)
        }else {
            layout(v,x,y,w,h,passive=keyguard.isKeyguardLocked || v.preview)
        }
    }
    private fun layout(v: IslandView, x: Int, y: Int, w: Int, h: Int, passive:Boolean=keyguard.isKeyguardLocked) {
        val lp = params ?: return
        val offsetX=x+(w/2)-screenWidthPx/2
        val touchFlags=if(passive)lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        val flags=if(inboxOpen)touchFlags or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH else touchFlags and WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH.inv()
        if(lp.x!=offsetX || lp.y!=y || lp.width!=w || lp.height!=h || lp.flags!=flags) {
            lp.x=offsetX; lp.y=y; lp.width=w; lp.height=h;lp.flags=flags
            runCatching { wm.updateViewLayout(v,lp) }
        }
    }
    private fun place(v: IslandView, x: Float, y: Float, w: Float, h: Float) {
        val lp=params ?: return
        v.visualX=x; v.visualY=y; v.visualWidth=w; v.visualHeight=h
        v.drawX=x-(screenWidthPx/2-lp.width/2+lp.x); v.drawY=y-lp.y
        v.cameraX=centerX-x; v.cameraY=physicalY-y
        v.invalidate()
    }
    private fun morph(v: IslandView, w: Int, h: Int, dismiss: Boolean = false) {
        val lp = params ?: return
        val x=(anchorX-w/2).coerceIn(0,(screenWidthPx-w).coerceAtLeast(0))
        val y=anchorY
        if (!dismiss && !leaving && targetWidth==w && targetHeight==h && targetX==x && targetY==y) return
        if(BuildConfig.NEXORA_DEV)NexoraBenchmark.motionStart()
        if(BuildConfig.NEXORA_DEV)NexoraDiagnostics.boundary(if(dismiss)"dismiss" else if(h>v.visualHeight)"expand" else "collapse")
        v.cancelInput()
        geometry?.cancel()
        targetWidth=w; targetHeight=h; targetX=x; targetY=y
        val fromX=v.visualX; val fromY=v.visualY
        val fromW=v.visualWidth.takeIf{it>0f} ?: lp.width.toFloat()
        val fromH=v.visualHeight.takeIf{it>0f} ?: lp.height.toFloat()
        val currentHostX=screenWidthPx/2-lp.width/2+lp.x
        val hostX=min(currentHostX,min(floor(fromX).toInt(),x))
        val hostY=min(lp.y,min(floor(fromY).toInt(),y))
        val hostW=max(currentHostX+lp.width,max(ceil(fromX+fromW).toInt(),x+w))-hostX
        val hostH=max(lp.y+lp.height,max(ceil(fromY+fromH).toInt(),y+h))-hostY
        layout(v,hostX,hostY,hostW.coerceAtLeast(1),hostH.coerceAtLeast(1),passive=true)
        place(v,fromX,fromY,fromW,fromH)
        val startAlpha=v.alpha
        geometry=ValueAnimator.ofFloat(0f,1f).apply {
            val base=if(dismiss)205L else if(h>fromH+dp(10f))325L else if(h<fromH-dp(10f))340L else 235L
            duration=NexoraPolicy.motionMillis(base,100,reducedMotion)
            interpolator=android.view.animation.LinearInterpolator()
            val dx=x-fromX; val dy=y-fromY;val dw=w-fromW;val dh=h-fromH
            val ms=duration.coerceAtLeast(1L)
            val sx=NexoraPolicy.entrySlope(dx,vx,ms)
            val sy=NexoraPolicy.entrySlope(dy,vy,ms)
            val sw=NexoraPolicy.entrySlope(dw,vw,ms)
            val sh=NexoraPolicy.entrySlope(dh,vh,ms)
            addUpdateListener { a ->
                val t=a.animatedValue as Float
                // X and width share a progress curve, keeping the capsule center stationary
                // during collapse. Independent velocities previously caused lateral drift.
                val horizontal=if(abs(dw)>.01f)sw else sx
                val closing=dismiss || h<fromH-dp(10f)
                val px=if(closing)NexoraPolicy.motionPosition(t,0f)else NexoraPolicy.motionPosition(t,horizontal)
                val py=if(closing)px else NexoraPolicy.motionPosition(t,sy)
                val ph=if(closing)px else NexoraPolicy.motionPosition(t,sh)
                vx=dx*NexoraPolicy.motionVelocity(t,if(closing)0f else horizontal)/ms;vy=dy*NexoraPolicy.motionVelocity(t,if(closing)0f else sy)/ms
                vw=dw*NexoraPolicy.motionVelocity(t,if(closing)0f else horizontal)/ms;vh=dh*NexoraPolicy.motionVelocity(t,if(closing)0f else sh)/ms
                val frameWidth=fromW+dw*px
                val frameCenter=NexoraPolicy.lerp(fromX+fromW/2f,x+w/2f,px)
                place(v,NexoraPolicy.centeredLeft(frameCenter,frameWidth),fromY+dy*py,frameWidth,fromH+dh*ph)
                v.alpha=if(dismiss)startAlpha*(1f-NexoraPolicy.smoothstep(t)) else NexoraPolicy.lerp(startAlpha,1f,NexoraPolicy.smoothstep(t))
            }
            addListener(object:android.animation.AnimatorListenerAdapter(){
                private var cancelled=false
                override fun onAnimationCancel(animation:android.animation.Animator){cancelled=true}
                override fun onAnimationEnd(animation:android.animation.Animator){
                    if(cancelled)return
                    if(BuildConfig.NEXORA_DEV)NexoraBenchmark.motionEnd()
                    geometry=null
                    vx=0f;vy=0f;vw=0f;vh=0f
                    if(dismiss && leaving){remove();syncNotch();return}
                    place(v,x.toFloat(),y.toFloat(),w.toFloat(),h.toFloat());settleHost(v,x,y,w,h)
                    CutoutWidthBus.update(if(v.preview || keyguard.isKeyguardLocked)null else if(v.open)CutoutKind.EXPANDED else CutoutKind.NORMAL,false,false)
                }
            })
            start()
        }
    }

    private fun render() {
        if(stopped)return
        language=NexoraLanguage.current(service)
        reducedMotion=prefs.getBoolean("reduce_motion",false) || !ValueAnimator.areAnimatorsEnabled()
        handler.removeCallbacks(refresh)
        handler.removeCallbacks(queuedRender)
        renderQueued=false
        displayVisible=displayAwake()
        if ((!enabled("enabled") && NexoraCalibration.mode.value == 0) || !displayVisible || service.resources.configuration.orientation != android.content.res.Configuration.ORIENTATION_PORTRAIT) {
            stopChargeSampling();current=null;inboxRows=emptyList();inboxSource=null;inboxFiltered=emptyList();performance.resetCadence()
            inboxOpen=false;cancelNotchGesture();removeNotch();flash = null; pending.clear();  expanded = false; browsing = false; autoCollapseAt=0L; autoFocus=null; remove(); return
        }
        syncPerformance()
        val all = cards()
        if(all.none{it.kind=="energy"})stopChargeSampling()
        if (all.isEmpty()) { selection=0; selectedId=null; autoFocus=null; browsing=false; expanded=false; current=null; hide();syncNotch();return }
        removeNotch()
        val focus=autoFocus
        if(focus!=null){
            val position=all.indexOfFirst{it.kind==focus}
            if(position>=0)selection=position
            else if(focus=="message" || focus=="progress"){
                val fallback=all.indexOfFirst{it.kind=="message" || it.kind=="progress"}
                if(fallback>=0)selection=fallback else {expanded=false;browsing=false}
            }
            autoFocus=null
        } else {
            val previous=selectedId?.let{id->all.indexOfFirst{it.identity()==id}} ?: -1
            if(previous>=0)selection=previous
        }
        if(ringing()) {
            val callIndex=all.indexOfFirst{it.kind=="call"}
            if(callIndex>=0){selection=callIndex; expanded=true; autoCollapseAt=0L; autoFocus=null; browsing=false}
        }
        selection = selection.coerceIn(0, all.lastIndex)
        if(keyguard.isKeyguardLocked && !ringing()) {
            val lockIndex=NexoraPolicy.lockActivityIndex(all.map{it.kind})
            if(lockIndex>=0){selection=lockIndex;if(all[lockIndex].kind=="lock" || all[lockIndex].kind=="music"){expanded=false;autoCollapseAt=0L;autoFocus=null}}
        }
        val next = all[selection]
        val changed = current?.identity()!=next.identity() || ((next.kind=="music" || next.kind=="message") && (current?.title!=next.title || current?.detail!=next.detail || current?.packageName!=next.packageName))
        if(changed && autoCollapseAt==0L && !ringing() && !browsing && !inboxOpen && flash==null)expanded=false
        current = next
        selectedId=next.identity()
        val screenWidth = if (Build.VERSION.SDK_INT >= 30) wm.currentWindowMetrics.bounds.width()
            else service.resources.displayMetrics.widthPixels
        val cutout = compatibleCutout(screenWidth)
        if(cutout==null && !enabled("floating_fallback")){stopChargeSampling();removeNotch();remove();return}
        val floating=cutout==null
        if(floating!=floatingPlacement){remove();floatingPlacement=floating}
        val v = panel ?: IslandView().also { panel = it }
        val cameraX = cutout?.centerX()?.roundToInt() ?: screenWidth/2
        val preview = NexoraCalibration.mode.value.takeUnless { keyguard.isKeyguardLocked || ringing() } ?: 0
        val isExpanded = if (preview != 0) preview == 2 else expanded && !(next.kind=="lock" && keyguard.isKeyguardLocked)
        if(preview!=0 || keyguard.isKeyguardLocked)CutoutWidthBus.update(null,false,false)
        else if(isExpanded)CutoutWidthBus.update(CutoutKind.EXPANDED,false,false)
        else if(params==null || panel?.open==false && geometry?.isRunning!=true)CutoutWidthBus.update(CutoutKind.NORMAL,false,false)
        val scale = prefs.getInt("island_width",100).coerceIn(85,120)/100f
        val requestedHeight = prefs.getInt("island_height_v2",28).coerceIn(20,44)
        val cameraRadius = if(cutout!=null)max(dp(6f), cutout.width() / 2f + dp(1.5f)) else 0f
        val cameraHalfHeight = if(cutout!=null)cutout.height()/2f + dp(1.5f) else 0f
        val verticalOffset=dp(prefs.getInt("island_y_v2",0).coerceIn(-10,10).toFloat())
        val baseHeight=NexoraPolicy.safeHeight(dp(requestedHeight.toFloat()).roundToInt(),ceil(cameraHalfHeight*2).toInt())
        val vertical=if(cutout!=null)PlacementPolicy.cameraVertical(cutout.centerY(),cameraHalfHeight,baseHeight,verticalOffset) else null
        val topHeight=vertical?.second ?: baseHeight
        anchorY=vertical?.first ?: PlacementPolicy.floatingOffset(floatingTop(),dp(6f).roundToInt(),verticalOffset)
        physicalY=cutout?.centerY() ?: (anchorY+topHeight/2f)
        val hasIndicator=eligibleInbox().isNotEmpty() && !keyguard.isKeyguardLocked && !ringing()
        val compactBase=if(next.kind=="message")max(44f,(cutout?.width() ?: dp(14f))/density+27f) else if(next.kind=="music")136f else if(next.kind=="energy")152f else if(next.kind=="lock" || next.kind=="unlock")144f else 176f
        val compactWidth=min(screenWidth-dp(12f).toInt(),dp(compactBase*scale+(if(hasIndicator && next.kind!="message")12f else 0f)).toInt())
        val width=if(isExpanded)min(screenWidth-dp(12f).toInt(),dp(324f*scale).toInt())else compactWidth
        val height = topHeight + if (isExpanded) dp(NexoraPolicy.expandedBodyDp(next.kind).toFloat()).toInt() else 0
        centerX = cameraX
        val maxOffset = (compactWidth/2f-cameraRadius-dp(44f)).coerceAtLeast(0f)
        anchorX = cameraX + dp(prefs.getInt("island_x",0).coerceIn(-24,24).toFloat()).coerceIn(-maxOffset,maxOffset).toInt()
        screenWidthPx = screenWidth
        val x = (anchorX - width / 2).coerceIn(0, (screenWidth-width).coerceAtLeast(0))
        v.floating=floating
        v.cameraRadius = cameraRadius
        v.cameraHalfHeight=cameraHalfHeight
        v.topHeight = topHeight.toFloat()
        v.preview = preview != 0
        v.card = next
        v.hasIndicator=hasIndicator
        if(chargeVisible())updateChargeRate()
        else stopChargeSampling()
        v.updateAssets()
        v.count = all.size
        v.index = selection
        v.open = isExpanded
        val passive=keyguard.isKeyguardLocked || geometry?.isRunning==true || leaving || (Build.VERSION.SDK_INT>=33 && !v.preview && params?.let{it.width>v.visualWidth+1f || it.height>v.visualHeight+1f}==true && !v.updateTouchRegion())
        if (params == null) {
            val seed = min(width, max(dp(28f).toInt(), (v.cameraRadius * 2 + dp(5f)).toInt()))
            val fixed=Build.VERSION.SDK_INT>=33 && preview==0
            val hostWidth=if(fixed)min(screenWidth-dp(12f).toInt(),dp(324f*scale).toInt()).coerceAtLeast(width) else seed
            val hostHeight=if(fixed)topHeight+dp(224f).toInt() else topHeight
            val lp = WindowManager.LayoutParams(hostWidth, hostHeight, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or (if(passive || fixed)WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else 0),
                PixelFormat.TRANSLUCENT)
            lp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            val seedLeft=(anchorX-seed/2).coerceIn(0,(screenWidth-seed).coerceAtLeast(0))
            val hostLeft=(anchorX-hostWidth/2).coerceIn(0,(screenWidth-hostWidth).coerceAtLeast(0))
            lp.x = hostLeft+hostWidth/2-screenWidth/2
            lp.y = anchorY
            lp.layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            lp.title = "NEXORA"
            try { wm.addView(v, lp); params = lp; targetWidth = 0; targetHeight = 0; place(v,seedLeft.toFloat(),lp.y.toFloat(),seed.toFloat(),topHeight.toFloat()); v.alpha=if(preview!=0)1f else .2f; v.enter(); if(fixed)v.updateTouchRegion(); morph(v,width,height) } catch (_: Exception) { panel = null; params = null; return }
        } else {
            params?.let{lp->
                val touchFlags=if(passive)lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                val flags=if(inboxOpen)touchFlags or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH else touchFlags and WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH.inv()
                if(flags!=lp.flags){lp.flags=flags;runCatching{wm.updateViewLayout(v,lp)}}
            }
            if (leaving) { leaving = false; geometry?.cancel(); targetWidth = 0; targetHeight = 0 }
            if (changed) v.enter()
            if (preview != 0) {
                geometry?.cancel(); geometry = null
                vx=0f;vy=0f;vw=0f;vh=0f
                val lp = params ?: return
                layout(v,x,anchorY,width,height)
                place(v,x.toFloat(),anchorY.toFloat(),width.toFloat(),height.toFloat())
                targetWidth=width; targetHeight=height; targetX=x; targetY=anchorY; v.alpha=1f
            } else {
                morph(v,width,height)
            }
        }
        v.invalidate()
        if (preview != 0 || inboxOpen) return
        val now=SystemClock.uptimeMillis()
        val nextDeadline=NexoraPolicy.nextRefresh(now,autoCollapseAt,if(flash!=null)flashUntil else 0L)
        // Static music/charging/connection cards do not need a full render every second.
        // Only a ticking timer or active call needs periodic text updates.
        val tick=next.kind=="timer" || (next.kind=="call" && OnCallBus.state.value?.ongoing==true)
        NexoraPolicy.refreshDelay(now,nextDeadline,tick)?.let{handler.postDelayed(refresh,it)}
    }
    private fun hide() {
        val v = panel ?: return
        if (leaving) return
        leaving = true
        morph(v, max(dp(24f).toInt(),(v.cameraRadius*2+dp(4f)).toInt()), v.topHeight.toInt(), dismiss = true)
    }
    private fun remove() {
        leaving = false
        CutoutWidthBus.update(null,false,false)
        geometry?.cancel(); geometry = null; targetWidth = 0; targetHeight = 0
        vx=0f;vy=0f;vw=0f;vh=0f
        panel?.let { it.cancelInput();it.animate().cancel(); runCatching { wm.removeViewImmediate(it) } }
        panel = null; params = null
    }
    fun onOrientationChanged(orientation: Int) { density=service.resources.displayMetrics.density;updateDisplayHz();iconCache.evictAll();accentCache.evictAll();cancelNotchGesture();removeNotch();remove();render() }
    fun stop() {
        if(stopped)return
        stopped=true
        handler.removeCallbacksAndMessages(null)
        NexoraCalibration.integrationEnabled.value=false
        prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
        if(displayListenerRegistered)runCatching{displayManager?.unregisterDisplayListener(displayListener)}
        displayListenerRegistered=false
        if (screenReceiverRegistered) runCatching { service.unregisterReceiver(screenReceiver) }
        screenReceiverRegistered = false
        stopChargeSampling()
        scope.cancel()
        performance.resetCadence();AdaptivePerformanceStatus.clear();iconCache.evictAll();accentCache.evictAll();inboxSource=null;inboxFiltered=emptyList();inboxRows=emptyList();pending.clear();current=null;flash=null
        cancelNotchGesture();removeNotch();remove()
    }
    private fun swipe(delta: Int,fromNotch:Boolean=false) {
        if(ringing())return
        if(inboxOpen)return
        if(!fromNotch && !enabled("swipe_switch"))return
        val previousBrowsing=browsing
        browsing = enabled("inbox")
        val all = cards()
        if(all.size<=1){browsing=previousBrowsing;return}
        autoCollapseAt=0L; autoFocus=null
        val idx=selectedId?.let{id->all.indexOfFirst{it.identity()==id}}?.takeIf{it>=0} ?: selection.coerceIn(0,all.lastIndex)
        selection=(idx+delta+all.size)%all.size
        selectedId=all[selection].identity()
        expanded = true
        render()
    }
    // Use the dialer's own action intents; never invent answer/decline actions.
    private fun actionRole(title:String):Int {
        val t=title.lowercase(java.util.Locale.ROOT)
        return when {
            listOf("decline","reject","hang up","end call","weigeren","afwijzen","ophangen","beëindigen").any{t.contains(it)} -> -1
            listOf("answer","accept","opnemen","accepteren","beantwoorden").any{t.contains(it)} -> 1
            else -> 0
        }
    }
    private fun callButtons():List<CutoutSignal.Notification.Action> {
        val state=OnCallBus.state.value ?: return emptyList()
        val actions=(if(state.notificationKey!=null)state.actions else if(BuildConfig.NEXORA_DEV && state.packageName==service.packageName)callActions else emptyList()).filter{it.reply==null}
        return if(ringing()) actions.sortedBy{actionRole(it.title)}.let { sorted ->
            val known=sorted.filter{actionRole(it.title)!=0}
            (if(known.isNotEmpty())known else sorted).take(2)
        } else actions.take(2)
    }
    private fun messageActions(c:Card):List<CutoutSignal.Notification.Action>{
        if(!enabled("message_text") || keyguard.isKeyguardLocked)return emptyList()
        val plain=c.actions.filter{it.reply==null}
        val reply=if(c.key!=null && c.packageName!=null && enabled("quick_reply"))c.actions.firstOrNull{it.reply!=null}else null
        return if(reply!=null)listOf(reply)+plain.take(1) else plain.take(2)
    }
    private fun openReply(key:String,pkg:String,postTime:Long){
        if(QuickReply.open(service,key,pkg,postTime)){
            inboxOpen=false;inboxRows=emptyList();inboxScroll=0f;flash=null;flashUntil=0L;autoCollapseAt=0L;autoFocus=null;selectedId=null;expanded=false;browsing=false;render()
        }else android.widget.Toast.makeText(service,"Reply unavailable",android.widget.Toast.LENGTH_SHORT).show()
    }
    private fun tap(x: Float, y: Float) {
        if(keyguard.isKeyguardLocked || !displayAwake() || !enabled("enabled") || !x.isFinite() || !y.isFinite())return
        val c = current ?: return
        if(c.kind in setOf("message","progress","inbox") && (focused() || !enabled("notifications") || !notificationCardAllowed(c)))return
        if(c.kind !in setOf("energy","message","progress","inbox")){autoCollapseAt=0L; autoFocus=null}
        if(c.kind=="inbox"){
            val top=panel?.topHeight ?: return
            if(y<top){closeInbox();return}
            if(y<top+dp(32f) && x>=(panel?.visualWidth ?: 0f)-dp(64f)){
                val revisions=inboxRows.associate{it.key to it.postTimeMs}
                dismissedInbox.putAll(revisions)
                pending.removeAll{(_,card)->card.key!=null && revisions[card.key]==card.postTimeMs}
                inboxSource=null;render();return
            }
            val position=y-top-dp(32f)+inboxScroll
            val row=NexoraPolicy.inboxIndex(position,dp(48f),inboxRows.size) ?: return
            if(y>=top+dp(32f) && y<top+dp(212f) && x>=dp(14f) && x<=(panel?.visualWidth ?: 0f)-dp(14f) && position>=0f)inboxRows.getOrNull(row)?.let{item->
                val width=panel?.visualWidth ?: 0f
                if(item.replyAvailable && enabled("quick_reply") && enabled("message_text") && QuickReplyPolicy.inboxReplyHit(x,width,density))openReply(item.key,item.packageName,item.postTimeMs)
                else if(CutoutNotificationListenerService.openFromInbox(item.key,service,item.packageName))closeInbox() else android.widget.Toast.makeText(service,"Unable to open notification",android.widget.Toast.LENGTH_SHORT).show()
            }
            return
        }
        if(signatureOnly(c)){flash=null;flashUntil=0L;expanded=false;selectedId=null;render();return}
        if (!expanded) { expanded = true;if(flash!=null){autoCollapseAt=SystemClock.uptimeMillis()+expandedMs();flashUntil=autoCollapseAt+compactMs()};render();return }
        if (y < (panel?.topHeight ?: 0f)) { if(!ringing()){expanded = false;if(c.kind=="message"){flash=null;flashUntil=0L;autoCollapseAt=0L;autoFocus=null;browsing=false;selectedId=null}else if(flash!=null){autoCollapseAt=0L;flashUntil=SystemClock.uptimeMillis()+compactMs()};render()}; return }
        if (keyguard.isKeyguardLocked) return
        if (c.kind == "music" && y > (panel?.topHeight ?: 0f) + dp(89f)) {
            if(c.demoId!=null)return
            val v=panel ?: return
            val control=MusicInteraction.control(x,y,v.visualWidth,v.topHeight,density) ?: return
            NowPlayingBus.state.value?.transport?.let{when(control){-1->it.previous();0->it.playPause();1->it.next()}}
        } else if (c.kind == "timer" && y > (panel?.topHeight ?: 0f) + dp(58f)) {
            val timer=RunningTimerBus.state.value ?: return
            timer.actions.firstOrNull()?.intent?.let { CutoutNotificationListenerService.sendTimerAction(timer,it) }
        } else if (c.kind == "call" && y > (panel?.topHeight ?: 0f) + dp(58f)) {
            val actions=callButtons()
            val w=panel?.visualWidth ?: return
            val left=dp(14f)
            val gap=dp(8f)
            if(actions.isNotEmpty() && x>=left && x<=w-left && y<=(panel?.topHeight ?: 0f)+dp(89f)){
                val bw=(w-2*left-gap*(actions.size-1))/actions.size
                val i=actions.indices.firstOrNull{ index ->
                    val start=left+index*(bw+gap)
                    x>=start && x<=start+bw
                }
                i?.let { index ->
                    val state=OnCallBus.state.value ?: return@let
                    if(state.notificationKey!=null)CutoutNotificationListenerService.sendCallAction(state,actions[index].intent)
                    else if(BuildConfig.NEXORA_DEV && state.packageName==service.packageName)runCatching{actions[index].intent.send()}
                }
            }
        } else if(c.kind=="message" && messageActions(c).isNotEmpty() && y in ((panel?.topHeight ?: 0f)+dp(57f))..((panel?.topHeight ?: 0f)+dp(89f))) {
            val w=panel?.visualWidth ?: return
            val actions=messageActions(c)
            val left=dp(14f); val gap=dp(8f);val bw=(w-2*left-gap*(actions.size-1))/actions.size
            val i=actions.indices.firstOrNull{x>=left+it*(bw+gap) && x<=left+it*(bw+gap)+bw} ?: return
            val action=actions[i]
            if(action.reply!=null){val key=c.key ?: return;val pkg=c.packageName ?: return;openReply(key,pkg,c.postTimeMs)}
            else if(c.key!=null && c.packageName!=null && !CutoutNotificationListenerService.sendNotificationAction(c.key,c.packageName,c.postTimeMs,action.intent))android.widget.Toast.makeText(service,"Action unavailable",android.widget.Toast.LENGTH_SHORT).show()
        } else if (c.key != null && c.kind in setOf("message","progress")) {
            if(CutoutNotificationListenerService.openFromInbox(c.key,service,c.packageName)){flash=null;flashUntil=0L;autoCollapseAt=0L;autoFocus=null;expanded=false;selectedId=null;render()}
            else android.widget.Toast.makeText(service,"Unable to open notification",android.widget.Toast.LENGTH_SHORT).show()
        } else if (c.intent != null) runCatching { c.intent.send() }
        else if(c.settingsAction!=null)runCatching{service.startActivity(android.content.Intent(c.settingsAction).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))}
        else if (c.key != null) CutoutNotificationListenerService.openFromInbox(c.key,service,c.packageName)
        else { expanded = false; render() }
    }
    private data class SeekTarget(val transport:MediaTransport?,val title:String?,val artist:String?,val duration:Long,val demoId:Long?,val mediaId:String?=null)
    private data class PendingSeek(val target:SeekTarget,val position:Long,val sentAt:Long,val until:Long)
    private class TextEntry(var value:String="",var width:Int=-1,var size:Float=0f,var bold:Boolean=false,var result:String="")
    private inner class IslandView : View(service) {
        private var seeking:SeekTarget?=null
        private var seekFraction=0f
        private var pendingSeek:PendingSeek?=null
        private var demoSeekId:Long?=null
        private var demoFraction=.60f
        private fun seekTarget():SeekTarget?{
            if(preview || card.kind!="music" || !open)return null
            card.demoId?.let{return SeekTarget(null,card.title,card.detail,MusicInteraction.DEMO_DURATION_MS,it)}
            val state=NowPlayingBus.state.value ?: return null
            val duration=state.progress?.durationMs?.takeIf{it>0L} ?: return null
            if(!state.seekSupported || state.packageName!=card.packageName || (state.title ?: "Now playing")!=card.title || state.artist.orEmpty()!=card.detail)return null
            return SeekTarget(state.transport,state.title,state.artist,duration,null,state.mediaId)
        }
        private fun beginSeek(x:Float,y:Float):Boolean{
            if(card.kind!="music" || !open || !MusicInteraction.railHit(x,y,visualWidth,topHeight,density))return false
            touchActive=false
            val target=seekTarget() ?: return true
            seeking=target;pendingSeek=null
            seekFraction=MusicInteraction.fraction(x,visualWidth,dp(MusicInteraction.RAIL_MARGIN_DP)) ?: 0f
            if(card.demoId==null){autoCollapseAt=0L;autoFocus=null;scheduleRender()}
            if(enabled("haptics"))performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            invalidate();return true
        }
        private fun finishSeek(x:Float){
            val target=seeking ?: return
            seeking=null
            if(target!=seekTarget()){invalidate();return}
            val fraction=MusicInteraction.fraction(x,visualWidth,dp(MusicInteraction.RAIL_MARGIN_DP)) ?: return
            val pos=MusicInteraction.position(fraction,target.duration) ?: return
            if(target.demoId!=null){demoSeekId=target.demoId;demoFraction=fraction;invalidate();return}
            if(target.transport?.seekTo(pos)==true){
                val now=SystemClock.elapsedRealtime()
                pendingSeek=PendingSeek(target,pos,now,now+1500L)
                performClick()
                if(enabled("haptics"))performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
            invalidate()
        }
        private fun visualMediaPosition(media:MediaProgress?,now:Long):Long?{
            if(seeking==null && pendingSeek==null)return media?.positionAt(now)
            val target=seekTarget()
            seeking?.let{if(it==target)return MusicInteraction.position(seekFraction,it.duration) else seeking=null}
            pendingSeek?.let{p->
                val actual=media?.positionAt(now)
                if(target!=p.target || now>=p.until || (actual!=null && (media?.anchorUptimeMs ?: Long.MIN_VALUE)>=p.sentAt && MusicInteraction.confirmed(actual,p.position,p.target.duration)))pendingSeek=null
                else return p.position
            }
            return media?.positionAt(now)
        }
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()
        private val path = Path()
        private val silhouette = Path()
        private val effectPath = Path()
        private val effectMeasure = PathMeasure()
        private val effectSegment = Path()
        private val securityPath=Path()
        private val currentPath=Path()
        private val currentMeasure=PathMeasure()
        private val currentSegment=Path()
        private val cameraMask=Path()
        private val wifiSilk=LinearGradient(-12f,0f,12f,0f,intArrayOf(0xFF458AC8.toInt(),0xFFE5FAFF.toInt(),0xFF87D6FF.toInt()),null,Shader.TileMode.CLAMP)
        private val silkReveal=LinearGradient(0f,0f,1f,0f,intArrayOf(0x00B79FFF,0x40B79FFF,0x00B79FFF),null,Shader.TileMode.CLAMP)
        private val handset=Path().apply { moveTo(-7f,-9f);quadTo(-10f,-9f,-10f,-6f);cubicTo(-9f,2f,-2f,9f,6f,10f);quadTo(9f,10f,9f,7f);lineTo(9f,4f);quadTo(9f,3f,7f,3f);lineTo(3f,1f);lineTo(0f,4f);quadTo(-4f,2f,-6f,-2f);lineTo(-3f,-5f);lineTo(-5f,-9f);close() }
        private val chargeSweep=LinearGradient(0f,0f,1f,0f,intArrayOf(0x00FFFFFF,0x8FFFFFFF.toInt(),0x00FFFFFF),null,Shader.TileMode.CLAMP)
        private val chargeGradient = LinearGradient(0f,0f,1f,0f,intArrayOf(0xFF239A70.toInt(),0xFF59EBA4.toInt(),0xFFB4FFE0.toInt()),null,Shader.TileMode.CLAMP)
        private val normalTypeface = Typeface.create("sans-serif", Typeface.NORMAL)
        private val mediumTypeface = Typeface.create("sans-serif", Typeface.BOLD)
        private val textPaint = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG)
        private val textCache=Array(12){TextEntry()}
        private var textSlot=0
        private val signature = LinearGradient(0f,0f,1f,1f,0xFF75BFFF.toInt(),0xFFB59AFF.toInt(),Shader.TileMode.CLAMP)
        private val gradientMatrix = Matrix()
        private val waveHeights = floatArrayOf(8f,16f,23f,15f,7f)
        private val albumSource = Rect()
        private var began = SystemClock.uptimeMillis()
        private var pageBegan=0L
        private var pageDirection=1
        fun pageTransition(direction:Int){pageDirection=direction;pageBegan=SystemClock.uptimeMillis();invalidate()}
        private var cachedAlbum:android.graphics.Bitmap?=null
        private var previousAlbum:Bitmap?=null
        private var previousAtmosphere:RadialGradient?=null
        private var previousAlbumShader:LinearGradient?=null
        private var albumChangedAt=0L
        private var albumTint=VIOLET
        private var albumShader:LinearGradient=signature
        private var musicAtmosphere=RadialGradient(.5f,.5f,.72f,intArrayOf(0xFF20203F.toInt(),0xFF101322.toInt(),Color.BLACK),floatArrayOf(0f,.55f,1f),Shader.TileMode.CLAMP)
        private var musicRail=LinearGradient(0f,0f,1f,0f,intArrayOf(BLUE,VIOLET,0xFFF2D4FF.toInt()),null,Shader.TileMode.CLAMP)
        private val musicMatrix=Matrix()
        private fun refreshAlbumTint(bitmap:android.graphics.Bitmap?){
            albumTint=VIOLET
            var secondary=BLUE
            if(bitmap!=null && !bitmap.isRecycled){
                val samples=runCatching{intArrayOf(bitmap.getPixel(bitmap.width/4,bitmap.height/4),bitmap.getPixel(bitmap.width*3/4,bitmap.height*3/4),bitmap.getPixel(bitmap.width/2,bitmap.height/2))}.getOrNull()
                if(samples!=null){albumTint=blend(VIOLET,samples[2],.55f);secondary=blend(BLUE,samples[0],.55f)}
            }
            albumShader=LinearGradient(0f,0f,1f,1f,secondary,blend(albumTint,Color.WHITE,.30f),Shader.TileMode.CLAMP)
            musicAtmosphere=RadialGradient(.35f,.2f,.85f,intArrayOf(blend(Color.BLACK,albumTint,.24f),blend(Color.BLACK,secondary,.12f),Color.BLACK),floatArrayOf(0f,.50f,1f),Shader.TileMode.CLAMP)
            musicRail=LinearGradient(0f,0f,1f,0f,intArrayOf(secondary,albumTint,blend(albumTint,Color.WHITE,.65f)),null,Shader.TileMode.CLAMP)
        }
        private var cachedPhoto:android.graphics.Bitmap?=null
        fun updateAssets(){
            if(demoSeekId!=card.demoId){demoSeekId=card.demoId;demoFraction=.60f}
            val playing=if(card.kind=="music" && !preview && card.demoId==null)NowPlayingBus.state.value else null
            val art=playing?.albumArt ?: playing?.let{player->MediaArtBus.state.value?.takeIf{it.packageName==player.packageName}?.art}
            val next=art?.asAndroidBitmap()?.takeUnless{it.isRecycled}
            if(next!==cachedAlbum){
                val crossfade=card.kind=="music" && !reducedMotion && performance.tier!=PerformanceTier.LITE
                previousAlbum=if(crossfade)cachedAlbum else null
                previousAtmosphere=if(crossfade)musicAtmosphere else null
                previousAlbumShader=if(crossfade)albumShader else null
                albumChangedAt=SystemClock.uptimeMillis();cachedAlbum=next;refreshAlbumTint(next)
            }
            if(card.kind!="music"){previousAlbum=null;previousAtmosphere=null;previousAlbumShader=null}
            cachedPhoto=if(card.kind!="call" || keyguard.isKeyguardLocked)null else OnCallBus.state.value?.photo?.asAndroidBitmap()?.takeUnless{it.isRecycled}
        }
        private fun syncDrawOrigin(){val lp=params ?: return;drawX=NexoraPolicy.centeredDrawOffset(visualX,visualWidth,width.toFloat(),screenWidthPx/2f+lp.x);drawY=visualY-lp.y}
        var regionReady=false
            private set
        private val touchRegion=Region()
        fun updateTouchRegion():Boolean {
            if(Build.VERSION.SDK_INT<33 || preview || !isAttachedToWindow)return false
            val surface=rootSurfaceControl ?: return false
            syncDrawOrigin()
            val l=floor(drawX).toInt().coerceIn(0,width)
            val t=floor(drawY).toInt().coerceIn(0,height)
            val r=ceil(drawX+visualWidth).toInt().coerceIn(l,width)
            val b=ceil(drawY+visualHeight).toInt().coerceIn(t,height)
            if(r<=l || b<=t)return false
            touchRegion.set(l,t,r,b)
            regionReady=runCatching{surface.setTouchableRegion(touchRegion);true}.getOrDefault(false)
            return regionReady
        }
        override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int){super.onSizeChanged(w,h,oldw,oldh);if(geometry?.isRunning!=true && !leaving)updateTouchRegion();invalidate()}
        private var downX = 0f; private var downY = 0f
        private var downCard:String?=null
        private var downRevision=0L
        private var downTitle=""
        private var downDetail=""
        private var downMusicTransport:MediaTransport?=null
        private var downMusicId:String?=null
        private var downCall:OnCall?=null
        private var downTimer:RunningTimer?=null
        private var downExpanded=false
        private var touchActive=false
        private var notchRoute=false
        private val inboxScroller=android.widget.OverScroller(service)
        private var inboxVelocity:android.view.VelocityTracker?=null
        private var inboxListTouch=false
        private var inboxDrag=false
        private var inboxStartScroll=0f
        private var inboxDownKey:String?=null
        private var inboxDownRevision:Long?=null
        private var inboxSwipe=0f
        private var maxTravel=0f
        private var downTime = 0L
        var cameraX = 0f; var cameraY = 0f; var cameraRadius = 0f; var cameraHalfHeight=0f; var topHeight = 0f
        var visualX=0f; var visualY=0f; var visualWidth=0f; var visualHeight=0f
        var drawX=0f; var drawY=0f
        var card = Card("system", "")
        var hasIndicator=false
        var floating=false
        var count = 1; var index = 0; var open = false; var preview = false
        init { isClickable = true; contentDescription = "NEXORA live activity" }
        fun cancelInput(){seeking=null;pendingSeek=null;touchActive=false;notchRoute=false;cancelNotchGesture();inboxDrag=false;inboxDownKey=null;inboxDownRevision=null;inboxSwipe=0f;inboxVelocity?.recycle();inboxVelocity=null;inboxScroller.forceFinished(true)}
        fun enter() {
            cancelInput()
            began = SystemClock.uptimeMillis()
            invalidate()
        }
        private fun color(c: Int, a: Int = 255) { paint.color = c; paint.alpha = a; paint.style = Paint.Style.FILL; paint.shader = null }
        private fun text(canvas: Canvas, value: String, x: Float, y: Float, size: Float, col: Int, maxWidth: Float, bold: Boolean = false) {
            if (maxWidth <= 0f) return
            color(col); paint.textSize = dp(size); paint.typeface = if (bold) mediumTypeface else normalTypeface
            val widthPx=maxWidth.toInt()
            var entry:TextEntry?=null
            for(e in textCache)if(e.width==widthPx && e.value==value && e.size==size && e.bold==bold){entry=e;break}
            if(entry==null){
                val slot=textCache[textSlot];textSlot=(textSlot+1)%textCache.size
                slot.value=value;slot.width=widthPx;slot.size=size;slot.bold=bold
                slot.result=android.text.TextUtils.ellipsize(value.replace('\n',' '),textPaint.apply{set(paint)},widthPx.toFloat(),android.text.TextUtils.TruncateAt.END).toString()
                entry=slot
            }
            canvas.drawText(entry.result,x,y,paint)
        }
        // Reference layout: 122:31 compact and 264:105 expanded. Camera stays in physical coordinates.
        private fun gradient(x: Float, y: Float, w: Float, h: Float) {
            color(Color.WHITE)
            gradientMatrix.reset()
            gradientMatrix.setScale(w.coerceAtLeast(1f),h.coerceAtLeast(1f))
            gradientMatrix.postTranslate(x,y)
            val shader=if(card.kind=="music")albumShader else signature
            shader.setLocalMatrix(gradientMatrix)
            paint.shader = shader
        }
        private fun album(canvas: Canvas,x: Float,y: Float,s: Float,r: Float,bitmap:Bitmap?=cachedAlbum,opacity:Int=255,placeholder:LinearGradient?=null) {
            rect.set(x,y,x+s,y+s)
            if(bitmap==null || bitmap.isRecycled) {
                gradient(x,y,s,s);placeholder?.let{it.setLocalMatrix(gradientMatrix);paint.shader=it};paint.alpha=opacity
                canvas.drawRoundRect(rect,r,r,paint)
                paint.shader=null
            } else {
                color(Color.WHITE,opacity)
                paint.isFilterBitmap=true
                canvas.save()
                path.reset(); path.addRoundRect(rect,r,r,Path.Direction.CW);canvas.clipPath(path)
                val side=min(bitmap.width,bitmap.height)
                albumSource.set((bitmap.width-side)/2,(bitmap.height-side)/2,(bitmap.width+side)/2,(bitmap.height+side)/2)
                canvas.drawBitmap(bitmap,albumSource,rect,paint)
                canvas.restore()
            }
        }
        private fun transport(canvas: Canvas,x: Float,y: Float,kind: Int,s: Float) {
            color(Color.WHITE)
            paint.strokeCap=Paint.Cap.ROUND
            paint.strokeWidth=s*.13f
            val paused=!preview && card.demoId==null && NowPlayingBus.state.value?.isPlaying!=true
            if(kind==0 && !paused) {
                canvas.drawLine(x-s*.22f,y-s*.43f,x-s*.22f,y+s*.43f,paint)
                canvas.drawLine(x+s*.22f,y-s*.43f,x+s*.22f,y+s*.43f,paint)
            } else {
                val dir=if(kind<0) -1f else 1f
                path.reset()
                path.moveTo(x-dir*s*.30f,y-s*.48f)
                path.lineTo(x+dir*s*.43f,y)
                path.lineTo(x-dir*s*.30f,y+s*.48f)
                path.close();canvas.drawPath(path,paint)
                if(kind!=0)canvas.drawLine(x+dir*s*.52f,y-s*.43f,x+dir*s*.52f,y+s*.43f,paint)
            }
        }
        private fun musicLayout(canvas: Canvas,w:Float,h:Float,expansion:Float,age:Float) {
            // A single album cover travels between compact and expanded geometry.
            // Its corners and size morph together, rather than fading between duplicate images.
            val t=NexoraPolicy.smoothstep(expansion)
            val mix=if(reducedMotion || performance.tier==PerformanceTier.LITE || previousAlbumShader==null)1f else NexoraPolicy.phase((SystemClock.uptimeMillis()-albumChangedAt)/1000f,0f,.35f)
            if(t>0f){
                musicMatrix.setScale(w,h)
                if(mix<1f)previousAtmosphere?.let{color(Color.WHITE,(255*t).toInt());it.setLocalMatrix(musicMatrix);paint.shader=it;canvas.drawRect(0f,0f,w,h,paint)}
                color(Color.WHITE,(255*t*mix).toInt());musicAtmosphere.setLocalMatrix(musicMatrix);paint.shader=musicAtmosphere
                canvas.drawRect(0f,0f,w,h,paint);paint.shader=null
            }
            if(mix>=1f){previousAlbum=null;previousAtmosphere=null;previousAlbumShader=null}
            val small=NexoraPolicy.glyphSize(dp(20f),cameraX-cameraRadius-dp(13f),2f*min(cameraY,topHeight-cameraY)-dp(4f))
            val artSize=small+(dp(56f)-small)*t
            val artX=dp(9f)+dp(12f)*t
            val morphArtY=(cameraY-small/2)*(1f-t)+(topHeight+dp(2f))*t
            val artRadius=small*.26f+(dp(10f)-small*.26f)*t
            val artAlpha=((w-dp(82f))/dp(40f)).coerceIn(0f,1f)
            if(artSize>0f && artAlpha>0f) {
                if(artAlpha<.999f)canvas.saveLayerAlpha(0f,0f,w,h,(artAlpha*255).toInt()) else canvas.save()
                if(mix<1f && previousAlbumShader!=null)album(canvas,artX,morphArtY,artSize,artRadius,previousAlbum,placeholder=previousAlbumShader)
                album(canvas,artX,morphArtY,artSize,artRadius,opacity=(255*mix).toInt())
                canvas.restore()
            }
            val compactAlpha=(1f-NexoraPolicy.phase(expansion,.03f,.64f))*((w-dp(82f))/dp(40f)).coerceIn(0f,1f)
            if(compactAlpha>0f) {
                if(compactAlpha<.999f) canvas.saveLayerAlpha(0f,0f,w,h,(compactAlpha*255).toInt()) else canvas.save()
                val playing=!reducedMotion && (preview || card.demoId!=null || NowPlayingBus.state.value?.isPlaying==true)
                val waveW=dp(25f)
                val reserve=if(hasIndicator)dp(12f)else 0f
                val start=max(cameraX+cameraRadius+dp(3f),w-dp(8f)-waveW-reserve)
                if(start+waveW<=w-dp(3f)-reserve) {
                    for(i in 0..4) {
                        val envelope=if(playing) .60f+.25f*sin(age*5.2f+i*1.1f)+.12f*sin(age*8.1f-i*.73f) else .22f
                        val bar=NexoraPolicy.glyphSize(dp(waveHeights[i]*envelope),dp(24f),2f*min(cameraY,topHeight-cameraY)-dp(4f))
                        val bx=start+i*dp(5f)
                        if(performance.tier==PerformanceTier.LITE)color(albumTint) else gradient(bx,cameraY-bar/2,dp(3f),bar)
                        canvas.drawRoundRect(bx,cameraY-bar/2,bx+dp(3f),cameraY+bar/2,dp(1.5f),dp(1.5f),paint)
                    }
                }
                canvas.restore()
            }
            val a=NexoraPolicy.phase(expansion,.14f,.92f)
            if(a<=0f)return
            if(a<.999f) canvas.saveLayerAlpha(0f,0f,w,h,(a*255).toInt()) else canvas.save()
            canvas.translate(0f,dp(4f)*(1f-a))
            val y=topHeight
            val margin=dp(MusicInteraction.RAIL_MARGIN_DP)
            val art=dp(56f)
            val artY=y+dp(2f)
            val tx=margin+art+dp(14f)
            text(canvas,tr(if(preview || card.demoId!=null || NowPlayingBus.state.value?.isPlaying==true)"NOW PLAYING" else "PAUSED"),tx,artY+dp(10f),9f,albumTint,w-tx-margin,true)
            text(canvas,card.title,tx,artY+dp(29f),15f,Color.WHITE,w-tx-margin,true)
            text(canvas,card.detail.ifBlank{"Now playing"},tx,artY+dp(46f),12f,0xFFBCC0CA.toInt(),w-tx-margin)
            val barY=y+dp(MusicInteraction.RAIL_Y_DP)
            val media=if(preview || card.demoId!=null)null else NowPlayingBus.state.value?.progress
            val now=SystemClock.elapsedRealtime()
            val total=if(preview || card.demoId!=null)MusicInteraction.DEMO_DURATION_MS else media?.durationMs?.takeIf{it>0L}
            val pos=if(preview || card.demoId!=null)MusicInteraction.position(if(seeking!=null)seekFraction else demoFraction,MusicInteraction.DEMO_DURATION_MS) else visualMediaPosition(media,now)
            val progress=if(pos!=null && total!=null)(pos.toDouble()/total).toFloat().coerceIn(0f,1f)else null
            color(blend(0xFF20232D.toInt(),albumTint,.16f))
            canvas.drawRoundRect(margin,barY,w-margin,barY+dp(4f),dp(2f),dp(2f),paint)
            if(progress!=null && w>2*margin) {
                val end=margin+(w-2*margin)*progress.coerceIn(0f,1f)
                if(performance.tier!=PerformanceTier.LITE){color(albumTint,45);canvas.drawRoundRect(margin,barY-dp(2f),end,barY+dp(6f),dp(4f),dp(4f),paint)}
                color(Color.WHITE);musicMatrix.setScale((w-2*margin).coerceAtLeast(1f),1f);musicMatrix.postTranslate(margin,barY);musicRail.setLocalMatrix(musicMatrix);paint.shader=musicRail
                canvas.drawRoundRect(margin,barY,end,barY+dp(4f),dp(2f),dp(2f),paint);paint.shader=null
                color(blend(albumTint,Color.WHITE,.72f));canvas.drawCircle(end,barY+dp(2f),dp(if(seeking!=null)5f else 3f),paint)
            }
            fun timeLabel(ms:Long):String{val seconds=ms.coerceAtLeast(0L)/1000L;val sec=seconds%60;return (seconds/60).toString()+":"+sec.toString().padStart(2,'0')}
            if(pos!=null)text(canvas,timeLabel(pos),margin,barY+dp(17f),10f,Color.LTGRAY,dp(60f))
            if(total!=null)text(canvas,timeLabel(total),w-margin-dp(38f),barY+dp(17f),10f,Color.LTGRAY,dp(38f))
            if(pendingSeek!=null)text(canvas,tr("Seeking…"),w*.40f,barY+dp(17f),9f,albumTint,w*.25f)
            val buttonsY=y+dp(MusicInteraction.CONTROL_Y_DP)
            val controls=NexoraPolicy.phase(expansion,.38f,.95f)
            if(controls>0f){
                if(controls<.999f)canvas.saveLayerAlpha(0f,0f,w,h,(controls*255).toInt())else canvas.save()
                val gap=dp(5f)*(1f-controls)
                transport(canvas,w*.34f+gap,buttonsY+gap,-1,dp(18f)*(.9f+.1f*controls))
                color(blend(0xFF151824.toInt(),albumTint,.26f));canvas.drawCircle(w*.50f,buttonsY+gap,dp(18f),paint)
                color(blend(albumTint,Color.WHITE,.25f),160);paint.style=Paint.Style.STROKE;paint.strokeWidth=dp(.85f);canvas.drawCircle(w*.50f,buttonsY+gap,dp(17.5f),paint);paint.style=Paint.Style.FILL
                transport(canvas,w*.50f,buttonsY+gap,0,dp(18f))
                transport(canvas,w*.66f-gap,buttonsY+gap,1,dp(18f)*(.9f+.1f*controls))
                canvas.restore()
            }
            canvas.restore()
        }
        private fun trace(canvas:Canvas,source:Path,fraction:Float){
            effectMeasure.setPath(source,false)
            effectSegment.reset()
            effectMeasure.getSegment(0f,effectMeasure.length*fraction.coerceIn(0f,1f),effectSegment,true)
            canvas.drawPath(effectSegment,paint)
        }
        private fun blend(a:Int,b:Int,t:Float):Int {
            val f=t.coerceIn(0f,1f)
            return Color.rgb(NexoraPolicy.lerp(Color.red(a).toFloat(),Color.red(b).toFloat(),f).roundToInt(),
                NexoraPolicy.lerp(Color.green(a).toFloat(),Color.green(b).toFloat(),f).roundToInt(),
                NexoraPolicy.lerp(Color.blue(a).toFloat(),Color.blue(b).toFloat(),f).roundToInt())
        }
        // A single glyph travels and scales with the capsule. Every coordinate is in local
        // drawing space and the outer silhouette is clipped before entering this renderer.
        private fun horizonDuration()=PeakMotion.horizonSeconds(card.chargeRate)
        private fun horizonTier()=PeakMotion.tier(card.chargeRate)
        private fun horizonAge(age:Float)=if(reducedMotion)3f else age
        private fun signatureLayout(canvas:Canvas,w:Float,h:Float,e:Float,rawAge:Float){
            val reduced=reducedMotion
            val age=if(reduced)3f else rawAge
            val t=NexoraPolicy.smoothstep(e)
            val compactRoom=(cameraX-cameraRadius-dp(6f)).coerceAtLeast(0f)
            val compactX=compactRoom*.50f+dp(3f)
            val compactSize=NexoraPolicy.glyphSize(dp(21f),compactRoom-dp(2f),2f*min(cameraY,topHeight-cameraY)-dp(4f))
            val expandedSize=min(dp(46f),(w-dp(80f)).coerceAtLeast(0f)*.24f)
            val gx=NexoraPolicy.lerp(compactX,dp(44f),t)
            val gy=NexoraPolicy.lerp(cameraY,topHeight+dp(37f),t)
            val diameter=NexoraPolicy.lerp(compactSize,expandedSize,t)
            val visibility=NexoraPolicy.phase(w,dp(60f),dp(113f))
            val isEnergy=card.kind=="energy"
            val unlocked=card.kind=="unlock"
            val success=if(unlocked)NexoraPolicy.phase(age,.10f,.68f) else 0f
            val tone=if(isEnergy)card.accent else if(unlocked)blend(VIOLET,GREEN,success) else VIOLET
            if(diameter>0f && visibility>0f){
                if(visibility<.999f)canvas.saveLayerAlpha(0f,0f,w,h,(visibility*255).toInt()) else canvas.save()
                canvas.translate(gx,gy)
                canvas.scale(diameter/48f,diameter/48f)
                if(isEnergy && (card.eventType=="BATTERY_LOW" || card.eventType=="CHARGING_COMPLETE" || card.title=="Fully charged" || card.title=="Charging paused")){
                    val low=card.eventType=="BATTERY_LOW"
                    val paused=card.title=="Charging paused"
                    val amount=(card.progress ?: if(low).15f else if(paused)0f else 1f).coerceIn(0f,1f)
                    color(tone,230);paint.style=Paint.Style.STROKE;paint.strokeWidth=2f
                    canvas.drawRoundRect(-13f,-17f,13f,17f,5f,5f,paint)
                    color(tone);canvas.drawRoundRect(-5f,-21f,5f,-18f,1.5f,1.5f,paint)
                    val level=amount*NexoraPolicy.phase(age,.05f,.95f)
                    if(level>0f){color(blend(tone,Color.BLACK,.30f));canvas.drawRoundRect(-10f,14f-28f*level,10f,14f,3f,3f,paint)}
                    if(!low && !paused){color(Color.WHITE);paint.style=Paint.Style.STROKE;paint.strokeWidth=2.4f;effectPath.reset();effectPath.moveTo(-6f,0f);effectPath.lineTo(-1f,5f);effectPath.lineTo(7f,-5f);trace(canvas,effectPath,NexoraPolicy.phase(age,.55f,1.2f))}
                    if(paused){color(Color.WHITE);paint.strokeWidth=2.8f;canvas.drawLine(-3f,-5f,-3f,5f,paint);canvas.drawLine(3f,-5f,3f,5f,paint)}
                }else if(isEnergy){
                    val strike=if(reduced || e<.45f)1f else NexoraPolicy.phase(age,.34f,.61f)
                    val impact=if(reduced)0f else PeakMotion.chargePulse(age,card.chargeRate)*e
                    if(impact>0f){color(tone,(70*impact).toInt());canvas.drawCircle(0f,0f,19f+(4f+3f*horizonTier())*impact,paint)}
                    canvas.save();canvas.scale(1f+.09f*impact,1f+.09f*impact)
                    effectPath.reset();effectPath.moveTo(3f,-18f);effectPath.lineTo(-12f,2f);effectPath.lineTo(-1f,2f);effectPath.lineTo(-5f,18f);effectPath.lineTo(13f,-5f);effectPath.lineTo(3f,-5f);effectPath.close()
                    color(blend(tone,Color.WHITE,.2f),(255*(.35f+.65f*strike)).toInt());canvas.drawPath(effectPath,paint);canvas.restore()
                } else {
                    // Aperture unlock: corner brackets open into a traced confirmation.
                    val verify=if(unlocked)NexoraPolicy.phase(age,.72f,1.48f) else 0f
                    val intro=if(unlocked)1f-verify else 1f
                    val style=card.eventType
                    if(intro>0f){
                        color(blend(VIOLET,BLUE,.4f),(255*intro).toInt());paint.style=Paint.Style.STROKE;paint.strokeWidth=2f;paint.strokeCap=Paint.Cap.ROUND
                        if(style=="FINGERPRINT_PREVIEW"){
                            canvas.save();canvas.scale(1.7f,1.7f);canvas.translate(-12f,-12f)
                            // Actual fingerprint ridge curves, not radar arcs.
                            val p=NexoraPolicy.phase(age,.03f,.74f)
                            securityPath.reset();securityPath.moveTo(12f,11f);securityPath.cubicTo(12f,15f,11f,18f,10f,21f);trace(canvas,securityPath,p)
                            securityPath.reset();securityPath.moveTo(9f,10f);securityPath.cubicTo(9f,6f,15f,6f,15f,10f);securityPath.cubicTo(15f,15f,14f,19f,13f,22f);trace(canvas,securityPath,p)
                            securityPath.reset();securityPath.moveTo(6f,10f);securityPath.cubicTo(6f,2f,18f,2f,18f,10f);securityPath.cubicTo(18f,15f,18f,18f,16.5f,21f);trace(canvas,securityPath,p)
                            securityPath.reset();securityPath.moveTo(3f,11f);securityPath.cubicTo(3f,-1f,21f,-1f,21f,11f);securityPath.cubicTo(21f,14f,21f,16f,20f,19f);trace(canvas,securityPath,p)
                            securityPath.reset();securityPath.moveTo(6f,13f);securityPath.quadTo(6f,17f,4.7f,19f);trace(canvas,securityPath,p)
                            securityPath.reset();securityPath.moveTo(9f,13f);securityPath.quadTo(9f,17f,7.3f,21f);trace(canvas,securityPath,p)
                            canvas.restore()
                            if(!reduced){val scan=NexoraPolicy.phase(age,.10f,.92f);color(0xFFD8FFFF.toInt(),(180*NexoraPolicy.pulse(age,.10f,.92f)).toInt());paint.style=Paint.Style.STROKE;paint.strokeWidth=1f;canvas.drawLine(-17f,-17f+34f*scan,17f,-17f+34f*scan,paint)}
                        }else if(style=="FACE_PREVIEW"){
                            val open=if(unlocked)NexoraPolicy.phase(age,.05f,.46f)else 0f
                            val r=12f+6f*open
                            for(i in 0..3){
                                canvas.save();canvas.rotate(i*90f)
                                securityPath.reset();securityPath.moveTo(-r+7f,-r);securityPath.lineTo(-r+2f,-r);securityPath.quadTo(-r,-r,-r,-r+2f);securityPath.lineTo(-r,-r+7f)
                                canvas.drawPath(securityPath,paint);canvas.restore()
                            }
                            if(style=="FACE_PREVIEW"){
                                canvas.drawPoint(-5f,-3f,paint);canvas.drawPoint(5f,-3f,paint);canvas.drawArc(-5f,-1f,5f,7f,15f,150f,false,paint)
                            }else{
                                canvas.drawRoundRect(-7f,0f,7f,10f,3f,3f,paint)
                                canvas.drawArc(-5f,-10f,5f,2f,180f,180f-75f*open,false,paint)
                            }
                        }else{
                            canvas.drawRoundRect(-8f,0f,8f,12f,3f,3f,paint)
                            canvas.drawArc(-6f,-11f,6f,2f,180f,180f,false,paint)
                        }
                    }
                    if(verify>0f){
                        val resolve=NexoraPolicy.phase(age,.80f,1.20f)
                        color(GREEN,(190*(1f-resolve)).toInt());paint.style=Paint.Style.STROKE;paint.strokeWidth=1.5f
                        val rr=13f+8f*resolve
                        canvas.drawRoundRect(-rr,-rr,rr,rr,6f+12f*resolve,6f+12f*resolve,paint)
                        color(blend(GREEN,Color.WHITE,.2f));paint.style=Paint.Style.STROKE;paint.strokeWidth=3.1f;paint.strokeCap=Paint.Cap.ROUND;paint.strokeJoin=Paint.Join.ROUND
                        securityPath.reset();securityPath.moveTo(-10f,0f);securityPath.lineTo(-3f,7f);securityPath.lineTo(11f,-8f);trace(canvas,securityPath,verify)
                        if(!reduced){
                            val pulse=NexoraPolicy.pulse(age,.72f,1.20f)
                            color(GREEN,(170*pulse).toInt())
                            for(i in 0..3){val theta=(45f+i*90f)*PI.toFloat()/180f;canvas.drawCircle(rr*cos(theta),rr*sin(theta),1.5f*pulse,paint)}
                        }
                    }
                }
                paint.style=Paint.Style.FILL;canvas.restore()
            }
            if(isEnergy && !reduced && card.accent==GREEN && card.eventType!="CHARGING_COMPLETE" && card.title!="Fully charged" && card.title!="Charging paused" && e>.55f && age in .34f..1.12f){
                val f=NexoraPolicy.phase(age,.34f,.61f)
                val fade=(1f-NexoraPolicy.phase(age,.63f,1.12f))*NexoraPolicy.phase(e,.55f,.9f)
                currentPath.reset();currentPath.moveTo(gx+dp(34f),gy-dp(45f));currentPath.lineTo(gx+dp(23f),gy-dp(31f));currentPath.lineTo(gx+dp(29f),gy-dp(27f));currentPath.lineTo(gx+dp(10f),gy-dp(14f));currentPath.lineTo(gx+dp(16f),gy-dp(10f));currentPath.lineTo(gx,gy)
                if(performance.tier!=PerformanceTier.LITE){color(GREEN,(100*fade).toInt());paint.style=Paint.Style.STROKE;paint.strokeCap=Paint.Cap.ROUND;paint.strokeJoin=Paint.Join.ROUND;paint.strokeWidth=dp(5f);trace(canvas,currentPath,f)}
                color(blend(GREEN,Color.WHITE,.6f),(255*fade).toInt());paint.style=Paint.Style.STROKE;paint.strokeWidth=dp(1.7f);trace(canvas,currentPath,f);paint.style=Paint.Style.FILL
            }
            val labelFade=(1f-NexoraPolicy.phase(e,.08f,.48f))*visibility
            val right=cameraX+cameraRadius+dp(5f)
            val rightWidth=(w-right-dp(if(hasIndicator)19f else 7f)).coerceAtLeast(0f)
            val compactLabel=if(isEnergy)card.badge ?: card.progress?.let{"${(it*100).roundToInt()}%"} ?: "Power" else if(unlocked)"Unlocked" else "Locked"
            if(labelFade>0f && rightWidth>0f){
                if(labelFade<.999f)canvas.saveLayerAlpha(0f,0f,w,h,(labelFade*255).toInt()) else canvas.save()
                val textSize=min(if(isEnergy)14f else 10.5f,(topHeight/density-6f).coerceAtLeast(8f))
                val speed=if(isEnergy && card.eventType=="CHARGING_STARTED" && card.demoId==null)measuredWatts?.let{String.format(java.util.Locale.ROOT,"%.1f W",it)}.orEmpty() else ""
                val twoLines=speed.isNotBlank() && cameraY>=dp(12f) && topHeight-cameraY>=dp(12f)
                text(canvas,compactLabel,right,cameraY+dp(if(twoLines)1f else textSize*.35f),if(twoLines)12f else textSize,tone,rightWidth,true)
                if(twoLines)text(canvas,speed,right,cameraY+dp(10f),8f,tone,rightWidth)
                canvas.restore()
            }
            val detailAlpha=NexoraPolicy.phase(e,.25f,.85f)
            if(detailAlpha<=0f)return
            if(detailAlpha<.999f)canvas.saveLayerAlpha(0f,0f,w,h,(detailAlpha*255).toInt()) else canvas.save()
            canvas.translate(0f,dp(5f)*(1f-detailAlpha))
            val textX=dp(78f)
            val y=topHeight
            val available=(w-textX-dp(17f)).coerceAtLeast(0f)
            text(canvas,tr(card.title),textX,y+dp(29f),17f,Color.WHITE,available,true)
            text(canvas,if(isEnergy)card.detail.ifBlank{"Power connected"} else if(unlocked)"Device unlocked" else "Unlock your device",textX,y+dp(48f),12f,0xFF9DA1AA.toInt(),available)
            if(isEnergy && card.eventType!="CHARGING_COMPLETE" && card.title!="Fully charged" && card.title!="Charging paused" && card.eventType!="BATTERY_LOW")text(canvas,tr(if(card.demoId!=null)"Simulated battery power" else "Battery power"),textX,y+dp(61f),9f,0xFF9DA1AA.toInt(),available)
            if(isEnergy && card.progress!=null){
                val level=card.progress ?: 0f
                val l=dp(22f);val r=w-l;val by=y+dp(71f);val bh=dp(5f)
                val p=(horizonAge(age)/horizonDuration()).coerceIn(0f,1f)
                // Battery level is real data, never reset it when a charging tier becomes known.
                val fill=l+(r-l)*level.coerceIn(0f,1f)
                if(r>l){
                    color(0xFF1B2924.toInt());canvas.drawRoundRect(l,by,r,by+bh,bh/2,bh/2,paint)
                    if(fill>l){
                        color(if(card.accent==RED)RED else Color.WHITE);gradientMatrix.reset();gradientMatrix.setScale(r-l,bh);gradientMatrix.postTranslate(l,by);if(card.accent!=RED){chargeGradient.setLocalMatrix(gradientMatrix);paint.shader=chargeGradient}
                        canvas.drawRoundRect(l,by,fill,by+bh,bh/2,bh/2,paint);paint.shader=null
                        if(!reduced && card.accent==GREEN && card.eventType!="CHARGING_COMPLETE" && card.title!="Fully charged" && card.title!="Charging paused" && p<1f && fill-l>dp(8f)){
                            canvas.save()
                            rect.set(l,by,fill,by+bh);path.reset();path.addRoundRect(rect,bh/2,bh/2,Path.Direction.CW);canvas.clipPath(path)
                            val sweepWidth=dp(24f+12f*horizonTier())
                            val travel=NexoraPolicy.phase(p,.66f,1f)
                            val start=l-sweepWidth+(fill-l+sweepWidth)*travel
                            color(Color.WHITE,(140*NexoraPolicy.pulse(p,.66f,1f)).toInt())
                            gradientMatrix.reset();gradientMatrix.setScale(sweepWidth,bh);gradientMatrix.postTranslate(start,by)
                            chargeSweep.setLocalMatrix(gradientMatrix);paint.shader=chargeSweep
                            canvas.drawRect(start,by,start+sweepWidth,by+bh,paint);paint.shader=null
                            canvas.restore()
                        }
                    }
                }
            } else if(unlocked){
                val line=NexoraPolicy.phase(age,.48f,1.05f)
                color(GREEN,(line*200).toInt());paint.style=Paint.Style.STROKE;paint.strokeWidth=dp(1.5f);paint.strokeCap=Paint.Cap.ROUND
                canvas.drawLine(textX,y+dp(68f),textX+min(dp(50f),available.coerceAtLeast(0f))*line,y+dp(68f),paint)
                paint.style=Paint.Style.FILL
            }
            canvas.restore()
        }
        private fun connectionGlyph(canvas:Canvas,rawAge:Float){
            val age=if(reducedMotion)3f else rawAge
            val kind=card.eventType.orEmpty()
            val t=NexoraPolicy.phase(age,.04f,.72f)
            val disconnect=kind.contains("DISCONNECTED") || kind.endsWith("DISABLED")
            color(card.accent);paint.style=Paint.Style.STROKE;paint.strokeWidth=1.9f;paint.strokeCap=Paint.Cap.ROUND;paint.strokeJoin=Paint.Join.ROUND
            when {
                card.kind=="timer" -> {
                    canvas.drawArc(-10f,-10f,10f,10f,-90f,360f*t,false,paint)
                    effectPath.reset();effectPath.moveTo(0f,-6f);effectPath.lineTo(0f,0f);effectPath.lineTo(5f,3f);trace(canvas,effectPath,NexoraPolicy.phase(age,.22f,.8f))
                }
                kind.contains("BLUETOOTH") -> {
                    val u=NexoraPolicy.phase(age,0f,1.10f)
                    val f=NexoraPolicy.phase(age,.45f,1.42f)
                    val d=12f*(1f-u)+2f
                    if(!reducedMotion && !disconnect && f<1f){
                        for(side in -1..1 step 2){
                            color(blend(BLUE,Color.WHITE,.35f),(220*(1f-f)).toInt());paint.style=Paint.Style.STROKE;paint.strokeWidth=1.6f
                            effectPath.reset();effectPath.moveTo(side*d,-5f*side);effectPath.cubicTo(side*d*.8f,-9f*side,side*d*.3f,9f*side,0f,0f);canvas.drawPath(effectPath,paint)
                            color(0xFFDDF7FF.toInt(),(230*(1f-f)).toInt());canvas.drawCircle(side*d,-5f*side,1.3f,paint)
                        }
                    }
                    effectPath.reset();effectPath.moveTo(0f,-11f);effectPath.lineTo(6f,-5f);effectPath.lineTo(-6f,6f);effectPath.lineTo(0f,0f);effectPath.lineTo(-6f,-6f);effectPath.lineTo(6f,5f);effectPath.lineTo(0f,11f);effectPath.lineTo(0f,-11f)
                    color(card.accent,65);paint.style=Paint.Style.STROKE;paint.strokeWidth=1.8f;canvas.drawPath(effectPath,paint)
                    color(card.accent);paint.style=Paint.Style.STROKE;paint.strokeWidth=1.8f;trace(canvas,effectPath,f)
                    if(disconnect){color(RED);paint.style=Paint.Style.STROKE;paint.strokeWidth=1.8f;canvas.drawLine(-9f,-9f,9f,9f,paint)}
                }
                kind.contains("VPN") -> {
                    color(card.accent);paint.style=Paint.Style.STROKE;paint.strokeWidth=1.7f
                    effectPath.reset();effectPath.moveTo(0f,-11f);effectPath.lineTo(9f,-7f);effectPath.lineTo(9f,1f);effectPath.quadTo(8f,7f,0f,11f);effectPath.quadTo(-8f,7f,-9f,1f);effectPath.lineTo(-9f,-7f);effectPath.close();trace(canvas,effectPath,NexoraPolicy.phase(age,0f,1.1f))
                    effectPath.reset();effectPath.moveTo(-4f,0f);effectPath.lineTo(-1f,3f);effectPath.lineTo(5f,-4f);trace(canvas,effectPath,NexoraPolicy.phase(age,.55f,1.45f))
                }
                kind.contains("HEADPHONES") -> {
                    val f=NexoraPolicy.phase(age,.08f,.68f)
                    val shift=2f*(1f-f)
                    color(card.accent);paint.style=Paint.Style.STROKE;paint.strokeWidth=1.8f
                    canvas.drawArc(-8f,-9f,8f,7f,180f,180f*f,false,paint)
                    color(card.accent,(255*f).toInt())
                    canvas.drawRoundRect(-10f-shift,-2f,-5f-shift,7f,2.5f,2.5f,paint)
                    canvas.drawRoundRect(5f+shift,-2f,10f+shift,7f,2.5f,2.5f,paint)
                }
                else -> {
                    for(n in 0..2){
                        val r=4f+n*3.1f
                        val p=NexoraPolicy.phase(age,n*.19f,1.14f+n*.19f)
                        val f=if(disconnect)1f-p else p
                        color(card.accent);paint.style=Paint.Style.STROKE;paint.strokeWidth=1.8f+.5f*sin(PI.toFloat()*f)
                        if(!disconnect)paint.shader=wifiSilk
                        canvas.drawArc(-r,5f-r,r,5f+r,270f-52f*f,104f*f,false,paint);paint.shader=null
                        if(!disconnect && !reducedMotion){val s=NexoraPolicy.phase(age,.30f+n*.16f,1.55f+n*.16f);val a=(-90f-52f*f+104f*f*s)*PI.toFloat()/180f;color(0xFFE5FAFF.toInt(),(230*NexoraPolicy.pulse(age,.30f+n*.16f,1.55f+n*.16f)).toInt());canvas.drawCircle(r*cos(a),5f+r*sin(a),.8f,paint)}
                    }
                    color(card.accent);canvas.drawCircle(0f,5f,1.5f,paint)
                    if(disconnect){color(RED);paint.style=Paint.Style.STROKE;paint.strokeWidth=1.8f;canvas.drawLine(-9f,-9f,9f,9f,paint)}
                }
            }
            paint.style=Paint.Style.FILL
        }
        private fun systemGlyph(canvas:Canvas,age:Float){
            val p=if(reducedMotion)1f else NexoraPolicy.phase(age,.05f,1.35f)
            val kind=card.eventType.orEmpty()
            color(card.accent);paint.style=Paint.Style.STROKE;paint.strokeWidth=1.7f;paint.strokeCap=Paint.Cap.ROUND;paint.strokeJoin=Paint.Join.ROUND
            if(kind.startsWith("RINGER")){
                canvas.save();if(kind=="RINGER_VIBRATE" && !reducedMotion)canvas.translate(sin(age*28f)*1.5f*(1f-p),0f)
                effectPath.reset();effectPath.moveTo(-9f,6f);effectPath.quadTo(-5f,4f,-5f,-3f);effectPath.cubicTo(-5f,-12f,5f,-12f,5f,-3f);effectPath.quadTo(5f,4f,9f,6f);effectPath.close();canvas.drawPath(effectPath,paint);canvas.drawArc(-3f,7f,3f,11f,0f,180f,false,paint)
                if(kind=="RINGER_SILENT"){color(Color.BLACK);paint.style=Paint.Style.STROKE;paint.strokeWidth=3.5f;canvas.drawLine(-10f,-10f,-10f+20f*p,-10f+20f*p,paint);color(VIOLET);paint.style=Paint.Style.STROKE;paint.strokeWidth=1.8f;canvas.drawLine(-10f,-10f,-10f+20f*p,-10f+20f*p,paint)}else{color(card.accent);paint.style=Paint.Style.STROKE;paint.strokeWidth=1.2f;canvas.drawArc(-12f,-12f,12f,12f,-35f,65f*p,false,paint);canvas.drawArc(-12f,-12f,12f,12f,145f,65f*p,false,paint)};canvas.restore()
            }else if(kind.contains("USB") || kind.contains("ADB") || kind.contains("DEBUGGING")){
                effectPath.reset();effectPath.moveTo(0f,11f);effectPath.lineTo(0f,-10f);effectPath.lineTo(-3f,-7f);effectPath.moveTo(0f,-10f);effectPath.lineTo(3f,-7f);canvas.drawPath(effectPath,paint);canvas.drawLine(0f,4f,-6f,-1f,paint);canvas.drawLine(-6f,-1f,-6f,-5f,paint);canvas.drawLine(0f,7f,6f,2f,paint);canvas.drawLine(6f,2f,6f,-3f,paint);color(card.accent);canvas.drawCircle(-6f,-5f,1.7f,paint);canvas.drawRoundRect(4f,-5f,8f,-1f,1f,1f,paint)
            }else{canvas.drawCircle(0f,0f,8f,paint);color(card.accent);canvas.drawCircle(0f,0f,2f,paint)}
            paint.style=Paint.Style.FILL
        }
        private fun activityGlyph(canvas:Canvas,x:Float,y:Float,size:Float,age:Float){
            if(size<=0f)return
            val radius=size/2f
            val motion=if(reducedMotion)1f else NexoraPolicy.phase(age,.03f,.40f)
            val caller=card.kind=="call"
            val photo=if(caller)cachedPhoto?.takeUnless{it.isRecycled} else null
            val icon=card.appIcon
            canvas.save();canvas.translate(x,y);canvas.scale(.87f+.13f*motion,.87f+.13f*motion)
            if(caller && ringing()){
                val pulse=if(reducedMotion)0f else NexoraPolicy.breath(age,2.1f)
                color(GREEN,(65+65*pulse).toInt());paint.style=Paint.Style.STROKE;paint.strokeWidth=max(dp(.7f),size*.055f)
                canvas.drawCircle(0f,0f,radius-paint.strokeWidth/2,paint)
                
            }
            val r=if(caller)radius*.77f else radius*.85f
            if(photo!=null){
                rect.set(-r,-r,r,r);path.reset();path.addRoundRect(rect,r,r,Path.Direction.CW)
                canvas.save();canvas.clipPath(path);color(Color.WHITE);paint.isFilterBitmap=true
                val side=min(photo.width,photo.height)
                albumSource.set((photo.width-side)/2,(photo.height-side)/2,(photo.width+side)/2,(photo.height+side)/2)
                canvas.drawBitmap(photo,albumSource,rect,paint);canvas.restore()
            } else if(icon!=null){
                icon.setBounds((-r).toInt(),(-r).toInt(),r.toInt(),r.toInt());icon.draw(canvas)
            } else if(card.kind=="system"){
                canvas.save();canvas.scale(r/12f,r/12f);systemGlyph(canvas,age);canvas.restore()
            } else if(card.kind=="connect" || card.kind=="timer"){
                canvas.save();canvas.scale(r/12f,r/12f);connectionGlyph(canvas,age);canvas.restore()
            } else if(caller){
                canvas.save();canvas.scale(r/10f,r/10f)
                if(ringing() && !reducedMotion)canvas.rotate(5f*sin(age*12f))
                color(0xFF17362A.toInt());canvas.drawCircle(0f,0f,11f,paint)
                color(GREEN);canvas.scale(.76f,.76f);canvas.drawPath(handset,paint);canvas.restore()
            } else {
                color(card.accent,50);canvas.drawCircle(0f,0f,r,paint)
                color(card.accent);canvas.drawCircle(0f,0f,r*.52f,paint)
            }
            canvas.restore()
        }
        private fun drawInbox(canvas:Canvas,w:Float,h:Float,e:Float){
            val a=NexoraPolicy.phase(e,.20f,.82f)
            if(a<=0f)return
            if(a<.999f)canvas.saveLayerAlpha(0f,topHeight,w,h,(a*255).toInt())else canvas.save()
            val y=topHeight;val l=dp(14f);val r=w-dp(14f)
            text(canvas,tr("Inbox"),l+dp(4f),y+dp(21f),17f,Color.WHITE,w-dp(130f),true)
            text(canvas,"${inboxRows.size}",r-dp(75f),y+dp(21f),11f,Color.LTGRAY,dp(25f),true)
            val bx=r-dp(22f);val by=y+dp(16f)
            color(if(inboxRows.isNotEmpty())INDICATOR else Color.DKGRAY);paint.style=Paint.Style.STROKE;paint.strokeWidth=dp(1.4f);paint.strokeCap=Paint.Cap.ROUND
            canvas.drawLine(bx-dp(8f),by-dp(5f),bx+dp(8f),by-dp(5f),paint)
            canvas.drawRoundRect(bx-dp(5f),by-dp(4f),bx+dp(5f),by+dp(8f),dp(1.5f),dp(1.5f),paint)
            canvas.drawLine(bx-dp(2f),by-dp(8f),bx+dp(2f),by-dp(8f),paint);paint.style=Paint.Style.FILL
            val listTop=y+dp(32f);val listBottom=min(y+dp(212f),h-dp(9f))
            if(listBottom>listTop){
                canvas.save();canvas.clipRect(l,listTop,r,listBottom)
                val first=(inboxScroll/dp(48f)).toInt()
                for(row in first until min(first+5,inboxRows.size)){
                    val item=inboxRows[row];val yy=listTop+dp(48f)*row-inboxScroll
                    val selected=inboxDownKey==item.key && inboxDownRevision==item.postTimeMs && touchActive
                    val pressed=selected && !inboxDrag
                    canvas.save()
                    if(selected && inboxSwipe!=0f)canvas.translate(inboxSwipe,0f)
                    val tone=appAccent(item.packageName)
                    color(blend(Color.BLACK,tone,if(pressed).32f else .18f))
                    canvas.drawRoundRect(l,yy+dp(2f),r-dp(5f),yy+dp(46f),dp(10f),dp(10f),paint)
                    val icon=appIcon(item.packageName);val size=dp(26f);val ix=l+dp(7f);val iy=yy+dp(11f)
                    if(icon!=null){icon.setBounds(ix.toInt(),iy.toInt(),(ix+size).toInt(),(iy+size).toInt());icon.draw(canvas)}
                    val tx=l+dp(42f);val show=enabled("message_text")
                    val canReply=show && enabled("quick_reply") && item.replyAvailable
                    val available=(r-tx-dp(if(canReply)66f else 48f)).coerceAtLeast(0f)
                    val mins=((System.currentTimeMillis()-item.postTimeMs)/60000L).coerceAtLeast(0L)
                    val stamp=when{mins<1L->"now";mins<60L->"${mins}m";mins<1440L->"${mins/60L}h";else->"${mins/1440L}d"}
                    text(canvas,if(show)item.title.ifBlank{item.appName}else item.appName,tx,yy+dp(19f),12f,Color.WHITE,available,true)
                    text(canvas,if(show)item.body.ifBlank{item.appName}else "Notification",tx,yy+dp(35f),11f,0xFFB7BBC5.toInt(),available+dp(if(canReply)0f else 25f))
                    if(canReply){
                        color(blend(Color.BLACK,tone,.27f));canvas.drawRoundRect(r-dp(61f),yy+dp(7f),r-dp(5f),yy+dp(41f),dp(10f),dp(10f),paint)
                        text(canvas,tr("Reply"),r-dp(49f),yy+dp(27f),11f,tone,dp(43f),true)
                    }else text(canvas,stamp,r-dp(39f),yy+dp(18f),9f,0xFF9DA1AA.toInt(),dp(32f))
                    canvas.restore()
                }
                canvas.restore()
                if(inboxMaxScroll()>0f){
                    val track=listBottom-listTop;val thumb=max(dp(18f),track*180f/(48f*inboxRows.size))
                    val pos=listTop+(track-thumb).coerceAtLeast(0f)*inboxScroll/inboxMaxScroll()
                    color(VIOLET,160);canvas.drawRoundRect(r-dp(2f),pos,r,pos+thumb,dp(1f),dp(1f),paint)
                }
            }
            canvas.restore()
        }
        private val fusionMatrix=Matrix()
        private var fusionTone=0
        private var fusionShader=RadialGradient(0f,0f,1f,intArrayOf(Color.BLACK,Color.BLACK,Color.BLACK),floatArrayOf(0f,.45f,1f),Shader.TileMode.CLAMP)
        private fun expandedTint(canvas:Canvas,w:Float,h:Float,e:Float,age:Float){
            if(e<=0f || card.kind=="music" || card.kind=="inbox")return
            val f=if(reducedMotion)1f else NexoraPolicy.phase(age,.12f,1.32f)
            val tone=card.accent
            if(fusionTone!=tone){fusionTone=tone;fusionShader=RadialGradient(0f,0f,1f,intArrayOf(blend(Color.BLACK,tone,.32f),blend(Color.BLACK,tone,.16f),Color.BLACK),floatArrayOf(0f,.48f,1f),Shader.TileMode.CLAMP)}
            val radius=(dp(18f)+w*.86f*f).coerceAtLeast(1f)
            fusionMatrix.setScale(radius,radius);fusionMatrix.postTranslate(dp(31f),topHeight+dp(27f))
            fusionShader.setLocalMatrix(fusionMatrix);color(Color.WHITE,(255*e*f).toInt());paint.shader=fusionShader;canvas.drawRect(0f,0f,w,h,paint);paint.shader=null
        }
        private var previousEffectHz=0f
        private fun requestEffectFrame(maxHz:Float=Float.MAX_VALUE){
            if(!displayVisible || !isAttachedToWindow)return
            val hz=min(PerformancePolicy.effectHz(performance.tier,displayHz()),maxHz)
            if(!hz.isFinite() || hz<=0f)return
            val interval=1000f/hz
            if(geometry?.isRunning==true){performance.resetCadence();return}
            previousEffectHz=hz
            performance.requested(SystemClock.uptimeMillis(),interval)
            if(hz>=displayHz()-.5f)postInvalidateOnAnimation() else postInvalidateDelayed(interval.toLong().coerceAtLeast(1L))
        }
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if(!displayVisible || !isAttachedToWindow)return
            syncPerformance()
            if(geometry?.isRunning==true)performance.resetCadence() else if(performance.frame(SystemClock.uptimeMillis()))applyPerformance()
            if(BuildConfig.NEXORA_DEV && NexoraDiagnostics.enabled)NexoraDiagnostics.frame(System.nanoTime(),if(geometry?.isRunning==true)displayHz() else previousEffectHz.takeIf{it>0f} ?: displayHz(),geometry?.isRunning==true || previousEffectHz>0f)
            previousEffectHz=0f
            val age = (SystemClock.uptimeMillis() - began) / 1000f
            val w = visualWidth; val h = visualHeight
            if(w<=0f || h<=0f)return
            if(BuildConfig.NEXORA_DEV && card.demoId!=null && alpha>.5f && w>dp(100f))NexoraBenchmark.draw(card.demoId,card.kind,card.chargeRate.name,SystemClock.uptimeMillis())
            syncDrawOrigin()
            canvas.save()
            canvas.translate(drawX,drawY)
            try {
            val accent = card.accent
            val fade = (1f - age / 1.2f).coerceIn(0f,1f)
            val inset = dp(.5f)
            val expansion = ((h-topHeight)/dp(NexoraPolicy.expandedBodyDp(card.kind).toFloat())).coerceIn(0f,1f)
            val radius = ((topHeight-2*inset)/2*(1f-expansion)+dp(31f)*expansion).coerceIn(0f, max(0f,(h-2*inset)/2))
            rect.set(inset, inset, w-inset, h-inset)
            color(Color.BLACK); canvas.drawRoundRect(rect, radius, radius, paint)
            silhouette.reset(); silhouette.addRoundRect(rect,radius,radius,Path.Direction.CW)
            canvas.clipPath(silhouette)
            // Reserve the physical camera area even while an icon travels between sizes.
            if(!floating){cameraMask.reset();cameraMask.addOval(cameraX-cameraRadius,cameraY-cameraHalfHeight,cameraX+cameraRadius,cameraY+cameraHalfHeight,Path.Direction.CW);canvas.clipOutPath(cameraMask)}
            expandedTint(canvas,w,h,expansion,age)
            if(hasIndicator && expansion<.7f && w-cameraX-cameraRadius>dp(9f)){
                val dx=w-dp(6f);if(dx-cameraX>cameraRadius+dp(3f)){color(INDICATOR,(255*(1f-NexoraPolicy.phase(expansion,.1f,.7f))).toInt());canvas.drawCircle(dx,cameraY,dp(2.5f),paint)}
            }
            val reveal=if(reducedMotion || performance.tier==PerformanceTier.LITE)1f else NexoraPolicy.phase(age,0f,.16f)
            if(reveal<.999f)canvas.saveLayerAlpha(0f,0f,w,h,((1f-(1f-reveal)*(1f-reveal))*255).toInt()) else canvas.save()
            try {
            // Reference has a pure black silhouette without a visible outline.
            if(card.kind=="inbox") {
                if(inboxScroller.computeScrollOffset()){inboxScroll=inboxScroller.currY.toFloat().coerceIn(0f,inboxMaxScroll());postInvalidateOnAnimation()}
                drawInbox(canvas,w,h,((h-topHeight)/dp(224f)).coerceIn(0f,1f));if(!reducedMotion && age<.14f)postInvalidateOnAnimation();return}
            if(card.kind=="music") {
                if(w>dp(105f)) musicLayout(canvas,w,h,expansion,age)
                val playing=NowPlayingBus.state.value?.isPlaying==true
                val artAnimating=performance.tier!=PerformanceTier.LITE && (previousAlbum!=null || previousAtmosphere!=null) && SystemClock.uptimeMillis()-albumChangedAt<350L
                if(!reducedMotion && (age<1.3f || artAnimating || (!open && playing) || (!open && card.demoId!=null) || (open && playing && performance.tier==PerformanceTier.ULTRA)))requestEffectFrame(if(keyguard.isKeyguardLocked)15f else Float.MAX_VALUE)
                else if(pendingSeek!=null)postInvalidateDelayed(100L)
                else if(open && playing)postInvalidateDelayed(if(reducedMotion)1000L else 250L)
                return
            }
            if(card.kind=="energy" || card.kind=="unlock" || card.kind=="lock") {
                signatureLayout(canvas,w,h,expansion,age)
                if(!reducedMotion && (age<2.35f || (card.kind=="energy" && card.chargeRate!=ChargeRate.UNKNOWN && (card.demoId!=null || flash?.eventType=="CHARGING_STARTED"))) && (expansion>0f || geometry?.isRunning==true))requestEffectFrame()
                return
            }
            if (w < dp(82f)) { if(age<1.3f && !reducedMotion && geometry?.isRunning==true) requestEffectFrame(); return }
            val contentAlpha = ((w-dp(82f))/dp(38f)).coerceIn(0f,1f)
            if (contentAlpha < .999f) canvas.saveLayerAlpha(0f,0f,w,h,(contentAlpha*255).toInt()) else canvas.save()
            val left = dp(14f)
            val right = cameraX + cameraRadius + dp(9f)
            val cy = cameraY
            val maxRight = (w-right-dp(if(hasIndicator)20f else 12f)).coerceAtLeast(0f)
            val leftRoom=(cameraX-cameraRadius-dp(6f)).coerceAtLeast(0f)
            val iconX=min(left+dp(8f),dp(3f)+leftRoom/2)
            val shared=card.kind=="message" || card.kind=="call" || card.kind=="progress" || card.kind=="connect" || card.kind=="timer" || card.kind=="system"
            val move=NexoraPolicy.smoothstep(expansion)
            val small=NexoraPolicy.glyphSize(dp(22f),leftRoom-dp(2f),2f*min(cy,topHeight-cy)-dp(3f))
            val sharedX=NexoraPolicy.lerp(iconX,left+dp(17f),move)
            val sharedY=NexoraPolicy.lerp(cy,topHeight+dp(27f),move)
            val sharedSize=NexoraPolicy.lerp(small,dp(34f),move)
            color(accent); paint.strokeWidth = dp(2f); paint.strokeCap = Paint.Cap.ROUND
            if(shared){if(card.kind!="message" || expansion>.08f)activityGlyph(canvas,sharedX,sharedY,sharedSize,age)}
            else when(card.kind) {
                "timer" -> {
                    paint.style=Paint.Style.STROKE;canvas.drawCircle(iconX,cy,dp(7f),paint);canvas.drawLine(iconX,cy,iconX,cy-dp(4f),paint);canvas.drawLine(iconX,cy,iconX+dp(3f),cy+dp(2f),paint);paint.style=Paint.Style.FILL
                }
                "connect" -> {
                    paint.style=Paint.Style.STROKE
                    for(i in 1..3){val reveal=((age-i*.075f)/.32f).coerceIn(0f,1f);paint.alpha=(reveal*255).toInt();val r=dp(i*3f+3f);canvas.drawArc(iconX-r,cy-r,iconX+r,cy+r,215f,110f,false,paint)}
                    paint.style=Paint.Style.FILL; paint.alpha=255;canvas.drawCircle(iconX,cy+dp(3f),dp(2f),paint)
                }
                else -> {
                    val icon = card.appIcon
                    if (icon != null) {
                        icon.setBounds((iconX-dp(11f)).toInt(),(cy-dp(11f)).toInt(),(iconX+dp(11f)).toInt(),(cy+dp(11f)).toInt())
                        val reveal=(age/.28f).coerceIn(0f,1f)
                    val eased=1f-(1f-reveal)*(1f-reveal)*(1f-reveal)
                    canvas.save();canvas.scale(.82f+.18f*eased,.82f+.18f*eased,iconX,cy);icon.draw(canvas);canvas.restore()
                    } else { canvas.drawCircle(iconX,cy,dp(5f+2f*fade),paint);color(accent,48);canvas.drawCircle(iconX,cy,dp(10f+2f*fade),paint) }
                }
            }
            val short = when(card.kind) {
                "call" -> {
                    val started=OnCallBus.state.value?.startTimeMs
                    if(started!=null && OnCallBus.state.value?.ongoing==true){
                        val sec=((System.currentTimeMillis()-started)/1000).coerceAtLeast(0L)
                        String.format(java.util.Locale.ROOT,"%02d:%02d",sec/60,sec%60)
                    } else "Call"
                }
                "progress" -> card.progress?.let{"${(it*100).roundToInt()}%"} ?: "Working"
                "energy" -> card.detail.ifBlank { "Power" }
                "music" -> if (NowPlayingBus.state.value?.isPlaying == true) "Playing" else "Paused"
                "unlock" -> "Unlocked"
                "lock" -> "Locked"
                "connect" -> card.badge ?: card.title
                "timer" -> RunningTimerBus.state.value?.let { timer ->
                    val now=SystemClock.elapsedRealtime()
                    val ms=timer.pausedRemainingMs ?: timer.endElapsedRealtimeMs?.let{if(timer.countsUp)now-it else it-now} ?: 0L
                    val sec=ms.coerceAtLeast(0L)/1000
                    String.format(java.util.Locale.ROOT,"%02d:%02d",sec/60,sec%60)
                } ?: "Timer"
                else -> card.title
            }
            val compactProgress=card.progress
            if(card.kind=="progress" && compactProgress!=null){
                val leftBar=right; val rightBar=w-dp(if(hasIndicator)20f else 12f);val yy=cy+dp(7f)
                if(rightBar>leftBar){color(0xFF292929.toInt());canvas.drawRoundRect(leftBar,yy,rightBar,yy+dp(2f),dp(1f),dp(1f),paint);gradient(leftBar,yy,rightBar-leftBar,dp(2f));canvas.drawRoundRect(leftBar,yy,leftBar+(rightBar-leftBar)*compactProgress.coerceIn(0f,1f),yy+dp(2f),dp(1f),dp(1f),paint)}
            }
            val compactTextAlpha=if(card.kind=="message")0f else if(shared)1f-NexoraPolicy.phase(expansion,.12f,.60f) else 1f
            if(compactTextAlpha>0f){
                if(compactTextAlpha<.999f)canvas.saveLayerAlpha(0f,0f,w,h,(compactTextAlpha*255).toInt()) else canvas.save()
                text(canvas,short,right,cy+dp(4f),min(11f,(topHeight/density-5f).coerceAtLeast(8f)),if(card.kind=="message")Color.WHITE else accent,maxRight,true)
                canvas.restore()
            }
            if(expansion > .15f) {
                val reveal=NexoraPolicy.phase(expansion,.18f,.90f)
                if (expansion < .90f) canvas.saveLayerAlpha(0f,topHeight,w,h,(reveal*255).toInt()) else canvas.save()
                canvas.translate(0f,dp(4f)*(1f-reveal))
                val y=topHeight
                val titleX=if(shared)left+dp(44f) else left
                if(card.kind=="message"){
                    text(canvas,card.appName ?: "Notification",titleX,y+dp(9f),10f,accent,w-titleX-left-dp(36f),true)
                    if(card.postTimeMs>0L){val mins=((System.currentTimeMillis()-card.postTimeMs)/60000L).coerceAtLeast(0L);text(canvas,if(mins==0L)"now" else "${mins}m",w-left-dp(32f),y+dp(9f),9f,Color.LTGRAY,dp(32f))}
                }
                text(canvas,if(card.kind=="connect" || card.kind=="system" || card.kind=="energy" || card.kind=="unlock" || card.kind=="lock")tr(card.title) else card.title,titleX,y+dp(if(card.kind=="message")28f else 22f),17f,Color.WHITE,w-titleX-left,true)
                var detail=card.detail
                if(card.kind=="call" && OnCallBus.state.value?.ongoing==true) detail="Call in progress  •  $short"
                if(card.kind=="call" && !keyguard.isKeyguardLocked) OnCallBus.state.value?.startTimeMs?.let { start ->
                    val seconds=((System.currentTimeMillis()-start)/1000).coerceAtLeast(0)
                    detail=String.format(java.util.Locale.ROOT,"%02d:%02d",seconds/60,seconds%60)
                }
                if(card.kind=="timer") RunningTimerBus.state.value?.let { t ->
                    val now=SystemClock.elapsedRealtime(); val ms=t.pausedRemainingMs ?: t.endElapsedRealtimeMs?.let { if(t.countsUp) now-it else it-now } ?: 0L
                    val secs=ms.coerceAtLeast(0)/1000;detail=String.format(java.util.Locale.ROOT,"%02d:%02d",secs/60,secs%60)
                }
                if(card.kind=="message" && enabled("message_text") && detail.isNotBlank()){
                    val f=if(reducedMotion)1f else NexoraPolicy.phase(age,.18f,.85f)
                    if(f>0f){canvas.saveLayerAlpha(0f,topHeight,w,h,(255*f).toInt());text(canvas,detail,titleX,y+dp(46f),12f,Color.LTGRAY,w-titleX-left);canvas.restore()}
                }else if(card.kind!="message" || enabled("message_text"))text(canvas,detail,titleX,y+dp(42f),12f,Color.LTGRAY,w-titleX-left)
                val progress=card.progress
                if(progress!=null && card.kind!="energy"){color(Color.DKGRAY);canvas.drawRoundRect(left,y+dp(49f),w-left,y+dp(52f),dp(2f),dp(2f),paint);color(accent);canvas.drawRoundRect(left,y+dp(49f),left+(w-2*left)*progress.coerceIn(0f,1f),y+dp(52f),dp(2f),dp(2f),paint)}
                val actions=if(card.kind=="call" && !keyguard.isKeyguardLocked) callButtons() else if(card.kind=="message")messageActions(card) else emptyList()
                if(actions.isNotEmpty()){
                    val gap=dp(8f)
                    val bw=(w-2*left-gap*(actions.size-1))/actions.size
                    actions.forEachIndexed{i,action->
                        val bx=left+i*(bw+gap)
                        val role=if(card.kind=="call")actionRole(action.title) else 0
                        color(when{action.reply!=null->blend(Color.BLACK,accent,.28f);role==-1->0xFFCD354A.toInt();role==1->0xFF238C56.toInt();else->0xFF24262A.toInt()})
                        canvas.drawRoundRect(bx,y+dp(57f),bx+bw,y+dp(89f),dp(16f),dp(16f),paint)
                        text(canvas,if(action.reply!=null)tr("Reply") else action.title,bx+dp(10f),y+dp(77f),12f,Color.WHITE,bw-dp(20f),true)
                    }
                } else if(card.kind=="message" && (card.key!=null || card.intent!=null)) {
                    color(0xFF24262A.toInt());canvas.drawRoundRect(left,y+dp(57f),w-left,y+dp(89f),dp(16f),dp(16f),paint)
                    text(canvas,tr("Open"),left+dp(12f),y+dp(77f),12f,Color.WHITE,w-2*left-dp(24f),true)
                } else if(card.kind!="message") {
                    val action=if(card.kind=="timer")RunningTimerBus.state.value?.actions?.firstOrNull()?.title else null
                    text(canvas,action ?: if(card.intent!=null||card.key!=null) "Open  •  Swipe to switch" else if(keyguard.isKeyguardLocked && card.kind=="call") "Unlock to manage call" else "Swipe to switch",left,y+dp(74f),12f,accent,w-2*left)
                }
                if(count>1 && card.kind!="message") for(i in 0 until min(count,8)){color(if(i==index) accent else Color.DKGRAY);canvas.drawCircle(w/2+(i-(min(count,8)-1)/2f)*dp(8f),h-dp(8f),dp(2f),paint)}
                canvas.restore()
            }
            canvas.restore()
            if((age<1.95f || (card.kind=="call" && ringing())) && !reducedMotion) requestEffectFrame()
            } finally { canvas.restore() }
            } finally { canvas.restore() }
        }
        /** Do not activate controls when the message changed while a finger was down. */
        private fun sameTouchCard():Boolean {
            if(!NexoraPolicy.sameTouchCard(downCard,card.identity(),downRevision,card.postTimeMs,downTitle,card.title,downDetail,card.detail,card.kind=="message" || card.kind=="progress" || card.kind=="music"))return false
            if(card.kind=="timer")return downTimer!=null && downTimer==RunningTimerBus.state.value && downTimer?.postTimeMs==card.postTimeMs && downTimer?.packageName==card.packageName
            if(card.kind=="call")return downCall!=null && downCall==OnCallBus.state.value && downCall?.callerLabel==card.title && downCall?.packageName==card.packageName
            if(card.kind!="music" || card.demoId!=null)return true
            val media=NowPlayingBus.state.value ?: return false
            return MusicInteraction.sameSession(downMusicTransport,media.transport,downMusicId,media.mediaId) && media.packageName==card.packageName && (media.title ?: "Now playing")==card.title && media.artist.orEmpty()==card.detail
        }
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if(event.actionMasked==MotionEvent.ACTION_OUTSIDE){if(inboxOpen)closeInbox();return true}
            if(preview)return true
            if(geometry?.isRunning==true || leaving){cancelInput();return true}
            if(keyguard.isKeyguardLocked || !displayAwake() || !enabled("enabled")){cancelInput();return false}
            val localX=event.rawX-visualX;val localY=event.rawY-visualY
            if(!localX.isFinite() || !localY.isFinite()){cancelInput();return false}
            if(event.actionMasked==MotionEvent.ACTION_DOWN){
                cancelInput()
                val pad=dp(6f)
                touchActive=false
                notchRoute=notchAllowed() && geometry?.isRunning!=true && localY in 0f..topHeight &&
                    abs(localX-cameraX)<=cameraRadius+pad+(if(floating)dp(5f)else 0f) && (!floating || eligibleInbox().isNotEmpty())
            }
            if(seeking!=null){
                when(event.actionMasked){
                    MotionEvent.ACTION_MOVE->{if(seeking==seekTarget())MusicInteraction.fraction(localX,visualWidth,dp(MusicInteraction.RAIL_MARGIN_DP))?.let{seekFraction=it} else seeking=null;invalidate()}
                    MotionEvent.ACTION_UP->finishSeek(localX)
                    MotionEvent.ACTION_CANCEL,MotionEvent.ACTION_POINTER_DOWN->{seeking=null;invalidate()}
                }
                return true
            }
            if(notchRoute){
                if(geometry?.isRunning==true){cancelNotchGesture();notchRoute=false;return true}
                val handled=notchTouch(this,event)
                if(event.actionMasked==MotionEvent.ACTION_UP || event.actionMasked==MotionEvent.ACTION_CANCEL)notchRoute=false
                return handled
            }
            when(event.actionMasked){
                MotionEvent.ACTION_DOWN->{
                    if(localX !in 0f..visualWidth || localY !in 0f..visualHeight)return false
                    if(beginSeek(localX,localY))return true
                    // Ignore a touch starting on moving geometry; never classify window motion
                    // as a user swipe, and never trigger a control that moved under a finger.
                    touchActive=geometry?.isRunning!=true
                    downX=event.rawX;downY=event.rawY;downTime=SystemClock.uptimeMillis()
                    downCard=card.identity();downRevision=card.postTimeMs;downTitle=card.title;downDetail=card.detail;downExpanded=open;maxTravel=0f
                    val downMedia=NowPlayingBus.state.value.takeIf{card.kind=="music" && card.demoId==null}
                    downMusicTransport=downMedia?.transport;downMusicId=downMedia?.mediaId
                    downCall=OnCallBus.state.value.takeIf{card.kind=="call"}
                    downTimer=RunningTimerBus.state.value.takeIf{card.kind=="timer"}
                    inboxScroller.forceFinished(true);inboxVelocity?.recycle();inboxVelocity=null
                    inboxDrag=false;inboxSwipe=0f;inboxDownRevision=null;inboxStartScroll=inboxScroll
                    inboxListTouch=card.kind=="inbox" && localY>=topHeight+dp(32f) && localY<topHeight+dp(212f)
                    if(inboxListTouch){inboxVelocity=android.view.VelocityTracker.obtain();inboxVelocity?.addMovement(event)}
                    inboxDownKey=if(card.kind=="inbox" && localY>=topHeight+dp(32f) && localY<topHeight+dp(212f))NexoraPolicy.inboxIndex(localY-topHeight-dp(32f)+inboxScroll,dp(48f),inboxRows.size)?.let{inboxRows[it].key} else null
                    inboxDownRevision=inboxRows.firstOrNull{it.key==inboxDownKey}?.postTimeMs
                    if(touchActive && card.kind!="inbox" && enabled("haptics"))performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    if(card.kind=="inbox")invalidate()
                    return true
                }
                MotionEvent.ACTION_MOVE->{
                    maxTravel=max(maxTravel,hypot(event.rawX-downX,event.rawY-downY))
                    if(!sameTouchCard() || downExpanded!=open || geometry?.isRunning==true){touchActive=false}
                    if(touchActive && card.kind=="inbox" && inboxListTouch){
                        inboxVelocity?.addMovement(event)
                        val dy=event.rawY-downY;val dx=event.rawX-downX
                        val slop=ViewConfiguration.get(service).scaledTouchSlop.toFloat()
                        if(!inboxDrag && inboxDownKey!=null && (inboxSwipe!=0f || NexoraPolicy.inboxSwipe(dx,dy,slop))){inboxSwipe=dx.coerceIn(-visualWidth,visualWidth);invalidate()}
                        else if(inboxSwipe==0f){if(abs(dy)>slop)inboxDrag=true;if(inboxDrag){inboxScroll=(inboxStartScroll-dy).coerceIn(0f,inboxMaxScroll());invalidate()}}
                    }
                    return true
                }
                MotionEvent.ACTION_POINTER_DOWN->{cancelInput();invalidate();return true}
                MotionEvent.ACTION_UP->{
                    val valid=touchActive && sameTouchCard() && downExpanded==open && geometry?.isRunning!=true
                    touchActive=false
                    if(!valid){cancelInput();invalidate();return true}
                    if(card.kind=="inbox"){
                        if(inboxSwipe!=0f){
                            val item=inboxRows.firstOrNull{it.key==inboxDownKey && it.postTimeMs==inboxDownRevision}
                            val dx=event.rawX-downX;val dy=event.rawY-downY
                            inboxSwipe=0f;inboxVelocity?.recycle();inboxVelocity=null
                            if(item!=null && NexoraPolicy.inboxSwipe(dx,dy,max(dp(48f),visualWidth*.24f))){if(enabled("haptics"))performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);dismissInbox(item)}
                            invalidate();return true
                        }
                        if(inboxDrag){
                            inboxVelocity?.addMovement(event);inboxVelocity?.computeCurrentVelocity(1000,ViewConfiguration.get(service).scaledMaximumFlingVelocity.toFloat())
                            val speed=-(inboxVelocity?.yVelocity ?: 0f)
                            if(abs(speed)>ViewConfiguration.get(service).scaledMinimumFlingVelocity){inboxScroller.fling(0,inboxScroll.toInt(),0,speed.toInt(),0,0,0,inboxMaxScroll().toInt());postInvalidateOnAnimation()}
                        }
                        inboxVelocity?.recycle();inboxVelocity=null
                        if(!inboxDrag && maxTravel<ViewConfiguration.get(service).scaledTouchSlop && SystemClock.uptimeMillis()-downTime<ViewConfiguration.getLongPressTimeout()){
                            val key=if(localY>=topHeight+dp(32f) && localY<topHeight+dp(212f))NexoraPolicy.inboxIndex(localY-topHeight-dp(32f)+inboxScroll,dp(48f),inboxRows.size)?.let{inboxRows[it].key} else null
                            if(key==inboxDownKey && (key==null || inboxRows.firstOrNull{it.key==key}?.postTimeMs==inboxDownRevision) && (key!=null || localY<topHeight+dp(32f))){if(enabled("haptics"))performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);performClick();tap(localX,localY)}
                        }
                        inboxDrag=false;invalidate();return true
                    }
                    val dx=event.rawX-downX;val dy=event.rawY-downY
                    val slop=max(dp(32f),ViewConfiguration.get(service).scaledTouchSlop*2f)
                    when(NexoraPolicy.gesture(dx,dy,slop,SystemClock.uptimeMillis()-downTime)){
                        1->swipe(1)
                        -1->swipe(-1)
                        2->if(!ringing() && enabled("swipe_close")){inboxOpen=false;flash=null;pending.clear();expanded=false;browsing=false;selection=0;selectedId=null;autoCollapseAt=0L;autoFocus=null;render()}
                        5->if(enabled("swipe_shade") && !ringing() && !open){service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)}
                        4->Unit // No hidden quick-settings shortcut.
                        0->if(maxTravel<slop && localX in 0f..visualWidth && localY in 0f..visualHeight){performClick();tap(localX,localY)}
                    }
                    return true
                }
                MotionEvent.ACTION_CANCEL->{cancelInput();invalidate();return true}
                else->return true
            }
        }
        override fun performClick(): Boolean { super.performClick(); return true }
    }
}
