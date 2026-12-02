package com.ekoehler.expressivecutout.nexora

import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import com.ekoehler.expressivecutout.BuildConfig
import com.ekoehler.expressivecutout.R
import com.ekoehler.expressivecutout.notifications.TestCaller
import com.ekoehler.expressivecutout.notifications.TestNotifier
import android.content.Intent
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import com.ekoehler.expressivecutout.permissions.Permissions
import com.ekoehler.expressivecutout.data.StatusBarPreferences
import com.ekoehler.expressivecutout.data.StatusBarHideMode
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import com.ekoehler.expressivecutout.core.*
import com.ekoehler.expressivecutout.service.CutoutAccessibilityService
import com.ekoehler.expressivecutout.service.CutoutNotificationListenerService
import com.ekoehler.expressivecutout.system.ShizukuState
import com.ekoehler.expressivecutout.system.ShizukuStatus

class NexoraActivity : ComponentActivity() {
    private val navigationBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            sequenceJob?.cancel()
            stopBenchmark()
            if(calibrating) exitCalibration() else {page="home";drawPage()}
        }
    }
    private val blue = Color.rgb(99,202,255)
    private val violet = if(BuildConfig.NEXORA_DEV)Color.rgb(117,217,255) else Color.rgb(185,165,239)
    private val white = Color.WHITE
    private val muted = Color.rgb(166,173,190)
    private val prefs by lazy { getSharedPreferences("nexora", Context.MODE_PRIVATE) }
    private lateinit var content: LinearLayout
    private var homeStatusTitle:TextView?=null
    private fun homeStatus():String=when{
        !CutoutAccessibilityService.bound.value || !CutoutNotificationListenerService.bound.value->"Finish setup"
        !prefs.getBoolean("enabled",!isDev)->"Island paused"
        prefs.getBoolean("focus_mode",false)->"Focus mode active"
        else->"Island ready"
    }
    private var calibrating = false
    private var calibrationMode = 1
    private var page = "home"
    private var languageSelection=NexoraLanguage.SYSTEM
    private var firstLanguage=false
    private fun tr(value:String)=NexoraLanguage.text(this,value)
    private fun selectLanguage(){
        firstLanguage=NexoraLanguage.chosen(this)==null
        languageSelection=NexoraLanguage.chosen(this) ?: NexoraLanguage.SYSTEM
        page="language";drawPage()
    }
    private fun drawLanguage(){
        pageFrame("Choose your language","Change language at any time in Settings.")
        val options=listOf(NexoraLanguage.SYSTEM)+NexoraLanguage.tags
        val group=RadioGroup(this).apply{orientation=RadioGroup.VERTICAL}
        options.forEach{tag->
            val row=RadioButton(this).apply{id=View.generateViewId();text=if(tag==NexoraLanguage.SYSTEM)tr("System language")+" • "+NexoraLanguage.name(NexoraLanguage.systemTag()) else NexoraLanguage.name(tag);setTextColor(white);textSize=16f;minHeight=dp(48);isChecked=tag==languageSelection;setOnClickListener{languageSelection=tag}}
            group.addView(row);if(tag==languageSelection)group.check(row.id)
        }
        add(group,12)
        add(label(tr("Some advanced text is available in English only."),13f,muted))
        button("Continue",""){NexoraLanguage.select(this,languageSelection);SmartSetup.apply(this);page=if(firstLanguage)"access" else "home";firstLanguage=false;drawPage()}
    }
    private var granting=false
    private var grantAfterConsent=false
    private var grantSummary:String?=null
    private var statusJob:kotlinx.coroutines.Job?=null
    private var pageEpoch=0
    private var sequenceJob:kotlinx.coroutines.Job?=null
    private var benchmarkJob:kotlinx.coroutines.Job?=null
    private var benchmarkResult:String?=null
    private fun pssMiB():Int {val m=android.os.Debug.MemoryInfo();android.os.Debug.getMemoryInfo(m);return m.totalPss/1024}
    private fun stopBenchmark(){benchmarkJob?.cancel();benchmarkJob=null;if(NexoraBenchmark.running){NexoraBenchmark.cancel();NexoraDiagnostics.reset(false);NexoraCalibration.requests.tryEmit("demo_clear")}}
    private fun runBenchmark(){
        if(!isDev || NexoraBenchmark.running)return
        if(OnCallBus.state.value!=null){Toast.makeText(this,tr("End the call before benchmarking"),Toast.LENGTH_SHORT).show();return}
        if(!CutoutAccessibilityService.bound.value || !prefs.getBoolean("enabled",false) || prefs.getBoolean("focus_mode",false) || prefs.getBoolean("reduce_motion",false) || !android.animation.ValueAnimator.areAnimatorsEnabled()){Toast.makeText(this,tr("Enable Island, disable Focus and Reduced motion first"),Toast.LENGTH_LONG).show();return}
        sequenceJob?.cancel();benchmarkResult=null;NexoraDiagnostics.reset(true);NexoraBenchmark.start(pssMiB());drawPage()
        benchmarkJob=mainScope.launch{
            try {
                val events=listOf("demo_slow","demo_charge","demo_fast","demo_super","demo_wifi","demo_bluetooth","demo_face","demo_lock","demo_message")
                // Full dwell, then sustained retargeting. No real device changes.
                for(event in events){NexoraBenchmark.step(event,android.os.SystemClock.uptimeMillis());requestIsland(event);delay(6800);NexoraBenchmark.memory(pssMiB())}
                repeat(5){for(event in events){NexoraBenchmark.step(event,android.os.SystemClock.uptimeMillis());requestIsland(event);delay(450)};NexoraBenchmark.memory(pssMiB())}
                delay(7000)
                benchmarkResult=NexoraBenchmark.report(NexoraDiagnostics.intervals(),NexoraDiagnostics.lateIntervals())
                NexoraBenchmark.cancel();NexoraDiagnostics.reset(false);requestIsland("demo_clear");if(page=="lab")drawPage()
            } finally {if(NexoraBenchmark.running){NexoraBenchmark.cancel();NexoraDiagnostics.reset(false);NexoraCalibration.requests.tryEmit("demo_clear")}}
        }
    }
    private val isDev=BuildConfig.NEXORA_DEV
    private val mainScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob()+kotlinx.coroutines.Dispatchers.Main.immediate)
    private fun dp(v:Int) = (v*resources.displayMetrics.density).toInt()
    private fun surface(c:Int,r:Int=22)=GradientDrawable().apply{setColor(c);cornerRadius=dp(r).toFloat()}
    private fun feedback(background:android.graphics.drawable.Drawable)=android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf((violet and 0x00FFFFFF) or 0x24000000),background,null)
    private fun brandHeader(title:String,subtitle:String){
        val row=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=android.view.Gravity.CENTER_VERTICAL}
        val icon=ImageView(this).apply{setImageResource(R.mipmap.ic_launcher);scaleType=ImageView.ScaleType.FIT_CENTER;importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO}
        row.addView(icon,LinearLayout.LayoutParams(dp(64),dp(64)).apply{marginEnd=dp(12)})
        val words=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        words.addView(label(title,27f,white,true).apply{letterSpacing=.055f})
        words.addView(label(subtitle,11f,violet,true).apply{letterSpacing=.035f})
        row.addView(words,LinearLayout.LayoutParams(0,-2,1f))
        add(row,24)
    }
    private fun configureLaunch(){
        // Native launch surface only. No splash activity, sleep, bitmap or artificial dwell.
        window.setBackgroundDrawableResource(android.R.color.black)
        if(android.os.Build.VERSION.SDK_INT>=31){
            splashScreen.setOnExitAnimationListener{view->
                if(isFinishing || isDestroyed || prefs.getBoolean("reduce_motion",false) || !android.animation.ValueAnimator.areAnimatorsEnabled())view.remove()
                else view.animate().alpha(0f).setDuration(140L).withEndAction{view.remove()}.start()
            }
        }
    }
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        configureLaunch()
        onBackPressedDispatcher.addCallback(this,navigationBack)
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window,false)
        androidx.core.view.WindowCompat.getInsetsController(window,window.decorView).apply{isAppearanceLightStatusBars=false;isAppearanceLightNavigationBars=false}
        firstLanguage=NexoraLanguage.chosen(this)==null
        languageSelection=NexoraLanguage.selection(savedInstanceState?.getString("languageSelection") ?: NexoraLanguage.chosen(this))
        page=if(firstLanguage)"language" else savedInstanceState?.getString("page") ?: "home"
        if(!firstLanguage)SmartSetup.apply(this)
        if(!isDev && page in setOf("lab","statusbar"))page="home"
        if(isDev && !prefs.contains("enabled"))prefs.edit().putBoolean("enabled",false).apply()
        calibrating=savedInstanceState?.getBoolean("calibrating") ?: false
        calibrationMode=savedInstanceState?.getInt("calibrationMode",1) ?: 1
        if(calibrating)drawCalibration() else drawPage()
        mainScope.launch{CutoutAccessibilityService.bound.collect{if(!calibrating && page in setOf("home","access") && !isFinishing && !isDestroyed)drawPage()}}
        mainScope.launch{CutoutNotificationListenerService.bound.collect{connected->
            if(connected)SmartSetup.recover(this@NexoraActivity)
            if(!calibrating && page in setOf("home","access") && !isFinishing && !isDestroyed)drawPage()
        }}
        if(isDev)statusJob=mainScope.launch{
            ShizukuState.status.collect{state->
                if(state==ShizukuStatus.READY && grantAfterConsent){grantAfterConsent=false;grantAll()}
                else if(page=="access" && !granting && !isFinishing && !isDestroyed)drawPage()
            }
        }
    }
    override fun onSaveInstanceState(outState:Bundle){
        outState.putString("languageSelection",languageSelection);outState.putString("page",page);outState.putBoolean("calibrating",calibrating);outState.putInt("calibrationMode",calibrationMode)
        super.onSaveInstanceState(outState)
    }
    override fun onResume(){
        super.onResume()
        if(isDev)ShizukuState.refresh()
        if(page!="language")SmartSetup.recover(this)
        if(calibrating) drawCalibration() else drawPage()
    }
    override fun onPause(){
        NexoraCalibration.mode.value=0
        sequenceJob?.cancel()
        stopBenchmark()
        super.onPause()
    }
    override fun onDestroy(){
        NexoraCalibration.mode.value=0
        homeStatusTitle=null
        stopBenchmark()
        grantAfterConsent=false
        statusJob?.cancel()
        mainScope.cancel()
        super.onDestroy()
    }
    private fun label(value:String,size:Float=14f,color:Int=white,bold:Boolean=false)=TextView(this).apply{
        text=value;textSize=size;setTextColor(color);if(bold)typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)
    }
    private fun add(v:View, gap:Int=10){content.addView(v,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(gap)})}
    private fun heading(s:String){add(label(tr(s),12f,violet,true),8)}
    private fun button(title:String,sub:String,action:()->Unit){
        val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(18),dp(16),dp(18),dp(16));background=feedback(surface(Color.rgb(19,21,30)));isClickable=true;isFocusable=true;minimumHeight=dp(56);setOnClickListener{action()}}
        box.addView(label(tr(title),17f,white,true));if(sub.isNotBlank())box.addView(label(tr(sub),13f,muted));add(box)
    }
    private fun toggle(title:String,sub:String,key:String,default:Boolean=true){
        val row=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=android.view.Gravity.CENTER_VERTICAL;setPadding(dp(18),dp(14),dp(18),dp(14));background=surface(Color.rgb(19,21,30))}
        val text=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;addView(label(tr(title),16f,white,true));addView(label(tr(sub),12f,muted))}
        row.addView(text,LinearLayout.LayoutParams(0,-2,1f));row.addView(Switch(this).apply{isChecked=prefs.getBoolean(key,default);contentDescription=tr(title);thumbTintList=android.content.res.ColorStateList.valueOf(white);trackTintList=android.content.res.ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked),intArrayOf()),intArrayOf(if(isDev)0xFF427A96.toInt() else 0xFF7560B1.toInt(),0xFF444752.toInt()));setOnCheckedChangeListener{_,checked->prefs.edit().putBoolean(key,checked).apply();if(page=="home" && key in setOf("enabled","focus_mode"))homeStatusTitle?.text=tr(homeStatus())}});add(row)
    }
    private fun open(action:String){runCatching{startActivity(Intent(action))}.onFailure{Toast.makeText(this,tr("Settings unavailable"),Toast.LENGTH_SHORT).show()}}
    private fun preview(type:SystemEventType,level:Int?=null){
        if(!CutoutAccessibilityService.bound.value){Toast.makeText(this,tr("Enable NEXORA accessibility first"),Toast.LENGTH_LONG).show();return}
        IslandEventBus.emit(CutoutSignal.System(type,level))
    }
    private fun exitCalibration(){
        NexoraCalibration.mode.value=0
        calibrating=false
        page="appearance"
        drawPage()
    }
    private fun adjustment(title:String,key:String,low:Int,high:Int,default:Int,unit:String){
        val section=LinearLayout(this).apply{
            orientation=LinearLayout.VERTICAL
            setPadding(dp(16),dp(12),dp(16),dp(10))
            background=surface(Color.rgb(19,21,30))
        }
        val initial=prefs.getInt(key,default).coerceIn(low,high)
        val caption=label("${tr(title)}  •  $initial$unit",15f,white,true)
        section.addView(caption)
        val slider=SeekBar(this).apply{
            this.max=high-low
            progress=initial-low
            contentDescription=title
            progressTintList=android.content.res.ColorStateList.valueOf(blue)
            thumbTintList=android.content.res.ColorStateList.valueOf(violet)
            setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
                override fun onProgressChanged(bar:SeekBar?,progress:Int,fromUser:Boolean){
                    val value=progress+low
                    caption.text="${tr(title)}  •  $value$unit"
                    if(fromUser)prefs.edit().putInt(key,value).apply()
                }
                override fun onStartTrackingTouch(bar:SeekBar?)=Unit
                override fun onStopTrackingTouch(bar:SeekBar?)=Unit
            })
        }
        section.addView(slider,LinearLayout.LayoutParams(-1,dp(44)))
        add(section)
    }
    private fun drawCalibration(){
        val scroll=ScrollView(this).apply{setBackgroundColor(Color.rgb(39,40,46));isFillViewport=true;clipToPadding=false}
        content=LinearLayout(this).apply{
            orientation=LinearLayout.VERTICAL
            setPadding(dp(20),dp(178),dp(20),dp(32))
        }
        scroll.addView(content);attachPage(scroll)
        NexoraCalibration.mode.value=calibrationMode
        add(label(tr("Size & position"),27f,white,true),8)
        add(label(tr("LIVE PREVIEW"),12f,violet,true),8)
        add(label(tr("Adjust the actual island above. Changes are saved automatically."),14f,muted),14)
        if(!CutoutAccessibilityService.bound.value){
            button("Enable accessibility","Required to see the real island preview"){discloseAccess(true)}
        }
        val modes=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
        listOf("Compact","Expanded","Charging").forEachIndexed{i,name->
            val b=Button(this).apply{
                text=tr(name);isAllCaps=false;textSize=12f
                setTextColor(if(calibrationMode==i+1)Color.BLACK else white)
                background=surface(if(calibrationMode==i+1)blue else Color.rgb(29,32,42),16)
                setOnClickListener{calibrationMode=i+1;drawCalibration()}
            }
            modes.addView(b,LinearLayout.LayoutParams(0,dp(44),1f).apply{marginEnd=dp(4)})
        }
        add(modes,14)
        adjustment("Width","island_width",85,120,100,"%")
        val cameraBounds=CutoutMetrics.displayCutoutBoundsPx(this)
        val cameraMin=kotlin.math.ceil((cameraBounds?.height() ?: dp(12).toFloat()) / resources.displayMetrics.density + 3f).toInt().coerceAtLeast(20)
        if(cameraMin<=44) adjustment("Height","island_height_v2",cameraMin,44,28," dp")
        else add(label("Minimum safe height: ${cameraMin} dp (device camera clearance)",14f,muted))
        add(label("Minimum safe height on this display: ${cameraMin} dp",12f,muted),8)
        adjustment("Horizontal offset","island_x",-24,24,0," dp")
        adjustment("Vertical offset","island_y_v2",-10,10,0," dp")
        add(label(tr("Height and offset adjust the capsule. It grows when necessary to cover the camera; the screen edge limits upward movement."),12f,muted))
        button("Reset to default","Restore the approved proportions"){
            prefs.edit().remove("island_width").remove("island_height").remove("island_height_v2").remove("island_x").remove("island_y").remove("island_y_v2").apply()
            drawCalibration()
        }
        button("Done","Close preview and return to invisible standby when idle"){exitCalibration()}
    }
    private fun go(target:String){sequenceJob?.cancel();stopBenchmark();page=if(target=="lab" && !isDev)"home" else target;drawPage()}
    private fun attachPage(scroll:ScrollView){
        navigationBack.isEnabled=calibrating || (page!="home" && !firstLanguage)
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(scroll){view,insets->
            val safe=insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars() or androidx.core.view.WindowInsetsCompat.Type.displayCutout())
            view.setPadding(safe.left,safe.top,safe.right,safe.bottom)
            insets
        }
        setContentView(scroll)
        androidx.core.view.ViewCompat.requestApplyInsets(scroll)
    }
    private fun discloseAccess(accessibility:Boolean){
        val message=if(accessibility) "NEXORA uses Android Accessibility to draw the island above other apps and identify the foreground app by its package name, so it can avoid duplicate controls. It does not retrieve screen content or type on your behalf. This can operate while other apps are open. Data is processed on your device." else "NEXORA reads notification titles, message content, app identity and available notification actions to display live activities and its inbox, including when you are using other apps. Notification and media information stays on your device. You can turn access off at any time in Android settings."
        android.app.AlertDialog.Builder(this).setTitle(tr(if(accessibility)"Accessibility access" else "Notification access")).setMessage(tr(message))
            .setNegativeButton(tr("Not now"),null).setPositiveButton(tr("Agree & open settings")){_,_->
                if(accessibility)Permissions.openAccessibilitySettings(this)else Permissions.openNotificationAccessSettings(this)
            }.show()
    }
    private fun pageFrame(title:String,subtitle:String){
        homeStatusTitle=null
        pageEpoch++
        val scroll=ScrollView(this).apply{setBackgroundColor(Color.BLACK);isFillViewport=true;clipToPadding=false}
        content=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(20),dp(24),dp(20),dp(32))}
        scroll.addView(content);attachPage(scroll)
        if(page!="home" && !firstLanguage){
            val back=label(tr("‹  NEXORA"),15f,violet,true).apply{setPadding(0,dp(8),0,dp(12));minimumHeight=dp(48);gravity=android.view.Gravity.CENTER_VERTICAL;isClickable=true;isFocusable=true;contentDescription=tr("Back to NEXORA home");setOnClickListener{go("home")}}
            add(back,6)
        }
        if(page=="home")brandHeader(title,subtitle)
        else {add(label(tr(title),30f,white,true),5);add(label(tr(subtitle),14f,muted),22)}
    }
    private fun postTest(action:()->Unit){
        if(!isDev)return
        if(!CutoutAccessibilityService.bound.value || !CutoutNotificationListenerService.bound.value || !prefs.getBoolean("enabled",false)){
            Toast.makeText(this,tr("Enable NEXORA accessibility first")+" / "+tr("Notification access"),Toast.LENGTH_LONG).show();return
        }
        if(!TestNotifier.canPost(this)){if(android.os.Build.VERSION.SDK_INT>=33){requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),602);Toast.makeText(this,tr("Grant permission and tap the test again"),Toast.LENGTH_SHORT).show()};return}
        val manager=getSystemService(android.app.NotificationManager::class.java)
        if(manager==null || !manager.areNotificationsEnabled() || manager.getNotificationChannel("test")?.importance==android.app.NotificationManager.IMPORTANCE_NONE){Toast.makeText(this,tr("Test notifications")+" • "+tr("Not granted"),Toast.LENGTH_LONG).show();return}
        runCatching{action()}.onFailure{Toast.makeText(this,tr("Test notifications")+" • "+tr("Settings unavailable"),Toast.LENGTH_LONG).show()}
    }
    private fun testCall(kind:TestCaller.Kind){
        if(!isDev || !CutoutAccessibilityService.bound.value || !prefs.getBoolean("enabled",false))return
        val call=OnCallBus.state.value
        if(call!=null && call.packageName!=packageName){Toast.makeText(this,tr("A real call is active"),Toast.LENGTH_SHORT).show();return}
        TestCaller.toggle(this,kind)
    }
    private fun requestIsland(kind:String){
        if(kind.startsWith("demo_") && !isDev)return
        if(!CutoutAccessibilityService.bound.value){Toast.makeText(this,tr("Enable accessibility first"),Toast.LENGTH_LONG).show();return}
        if(kind.startsWith("demo_") && !prefs.getBoolean("enabled",!isDev)){Toast.makeText(this,tr("Enable NEXORA Island first"),Toast.LENGTH_SHORT).show();return}
        if(!NexoraCalibration.requests.tryEmit(kind))Toast.makeText(this,tr("Island busy; try again"),Toast.LENGTH_SHORT).show()
    }
    private fun choice(title:String,key:String,choices:List<Pair<String,Int>>,default:Int){
        add(label(title,15f,white,true),7)
        val row=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
        choices.forEach{(name,value)->
            val selected=prefs.getInt(key,default)==value
            val b=Button(this).apply{
                text=name;isAllCaps=false;textSize=12f
                setTextColor(if(selected)Color.BLACK else white)
                background=surface(if(selected)blue else Color.rgb(29,32,42),16)
                setOnClickListener{prefs.edit().putInt(key,value).apply();drawPage()}
            }
            row.addView(b,LinearLayout.LayoutParams(0,dp(46),1f).apply{marginEnd=dp(5)})
        }
        add(row,15)
    }
    private fun confirmGrantAll(){
        if(ShizukuState.status.value==ShizukuStatus.NOT_INSTALLED || ShizukuState.status.value==ShizukuStatus.NOT_RUNNING){
            Permissions.openShizuku(this);return
        }
        android.app.AlertDialog.Builder(this).setTitle(tr("Grant NEXORA permissions?"))
            .setMessage("Allow Shizuku to enable NEXORA accessibility, notification access, battery exemption and phone state"+(if(isDev)" and optional test notifications" else "")+". Other apps and accessibility services will be kept. You can revoke grants in Android settings.")
            .setNegativeButton(tr("Cancel"),null)
            .setPositiveButton("Grant all"){_,_->
                if(ShizukuState.status.value==ShizukuStatus.READY)grantAll()
                else {grantAfterConsent=true;ShizukuState.requestPermission()}
            }.show()
    }
    private fun grantAll(){
        if(granting)return
        granting=true;grantSummary=null
        if(page=="access")drawPage()
        mainScope.launch{
            val commandsOk=withContext(Dispatchers.IO){runCatching{Permissions.grantMissingWithShizuku(applicationContext)}.getOrDefault(false)}
            delay(800)
            val missing=buildList{
                if(!Permissions.isAccessibilityGranted(this@NexoraActivity))add("Accessibility")
                if(!Permissions.isNotificationAccessGranted(this@NexoraActivity))add("Notification access")
                if(!Permissions.isBatteryOptimizationIgnored(this@NexoraActivity))add("Battery exemption")
                if(!Permissions.isPhoneStateGranted(this@NexoraActivity))add("Phone state")
                if(isDev && !Permissions.isPostNotificationGranted(this@NexoraActivity))add("Test notifications")
            }
            grantSummary=if(missing.isEmpty())"All requested permissions verified." else "Still missing: "+missing.joinToString(", ")+". Use the individual settings below."
            if(!commandsOk && missing.isEmpty())grantSummary="All requested permissions verified."
            granting=false
            if(page=="access" && !isFinishing && !isDestroyed)drawPage()
        }
    }
    private fun statusMode(title:String,current:StatusBarHideMode,write:suspend(StatusBarHideMode)->Unit){
        add(label(title,15f,white,true),8)
        val row=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
        StatusBarHideMode.entries.forEach{mode->
            val b=Button(this).apply{
                text=mode.name.lowercase().replaceFirstChar{it.uppercase()};isAllCaps=false
                setTextColor(if(mode==current)Color.BLACK else white)
                background=surface(if(mode==current)blue else Color.rgb(29,32,42),16)
                setOnClickListener{mainScope.launch{write(mode);drawPage()}}
            }
            row.addView(b,LinearLayout.LayoutParams(0,dp(44),1f).apply{marginEnd=dp(5)})
        }
        add(row,14)
    }
    private fun drawMenu(){page="home";drawPage()}
    private fun drawPage(){
        when(page){
            "language"->drawLanguage()
            "home" -> {
                pageFrame(if(isDev)"NEXORA DEV" else "NEXORA",if(isDev)"BEYOND THE ISLAND • DEVELOPER EDITION" else "BEYOND THE ISLAND")
                val status=LinearLayout(this).apply{
                    orientation=LinearLayout.VERTICAL
                    background=feedback(GradientDrawable(GradientDrawable.Orientation.TL_BR,if(isDev)intArrayOf(0xFF10232F.toInt(),0xFF101820.toInt())else intArrayOf(0xFF1D172B.toInt(),0xFF14111C.toInt())).apply{cornerRadius=dp(25).toFloat()})
                    isClickable=true;isFocusable=true
                    setPadding(dp(20),dp(20),dp(20),dp(20))
                    addView(label(tr(homeStatus()),23f,white,true).also{homeStatusTitle=it})
                    addView(label(tr("Invisible at rest. Alive when it matters."),13f,muted))
                    addView(label(if(CutoutAccessibilityService.bound.value)"●  Overlay connected" else "○  Overlay not connected",13f,if(CutoutAccessibilityService.bound.value)0xFF59EBA4.toInt() else white))
                    addView(label(if(CutoutNotificationListenerService.bound.value)"●  Notifications connected" else "○  Notifications not connected",13f,if(CutoutNotificationListenerService.bound.value)0xFF59EBA4.toInt() else white))
                    setOnClickListener{go("access")}
                }
                add(status,20)
                toggle("NEXORA Island","Master switch","enabled",!isDev)
                toggle("Focus mode","Pause non-call activities without dismissing Android notifications","focus_mode",false)
                heading("PERSONALIZE")
                button("Appearance","Size, position and live preview"){go("appearance")}
                button("Motion","Animation accessibility and haptics"){go("motion")}
                button("Live activities","Music, timers, charging and connections"){go("activities")}
                button("Notifications","Privacy, queue and inbox"){go("notifications")}
                button("Notification Inbox","Single tap on the camera"){go("notch")}
                button("Gestures","Island touch preferences"){go("gestures")}
                if(isDev){heading("DEVELOPER");button("Motion Lab","Simulated events, real test notifications and diagnostics"){go("lab")}}
                heading("SYSTEM")
                button("Language",NexoraLanguage.name(NexoraLanguage.current(this))){selectLanguage()}
                button(if(isDev)"Setup & Shizuku" else "Setup","Permissions in one place"){go("access")}
                if(isDev)button("Status bar","Optional Shizuku status bar controls"){go("statusbar")}
                button("About","Version, credits and source code"){go("about")}
            }
            "appearance"->{
                pageFrame("Appearance","The original NEXORA silhouette. Pure black, no border.")
                button("Size & position","Adjust the real overlay with three live preview modes"){calibrating=true;calibrationMode=1;drawCalibration()}
                heading("PROPORTIONS")
                toggle("Floating fallback","Use a floating island below the status bar on phones without a compatible centered camera","floating_fallback")
                button("Recommended • Pixel","Clean centered geometry, full motion and quiet notifications"){
                    android.app.AlertDialog.Builder(this).setTitle(tr("Apply recommended settings?")).setMessage("Updates NEXORA appearance, motion, notification and activity preferences. Permissions and app exclusions stay unchanged.").setNegativeButton(tr("Cancel"),null).setPositiveButton("Apply"){_,_->
                        prefs.edit().putInt("island_width",100).putInt("island_height_v2",28).putInt("island_x",0).putInt("island_y_v2",0)
                            .putBoolean("focus_mode",false).putBoolean("haptics",true).putBoolean("reduce_motion",false)
                            .putBoolean("music",true).putBoolean("hide_in_player",true).putBoolean("timers",true).putBoolean("events",true)
                            .putBoolean("event_energy",true).putBoolean("charge_live",false).putBoolean("event_connect",true).putBoolean("event_unlock",true).putBoolean("lock_wake",false).putBoolean("event_system",false).putBoolean("hide_in_dialer",true)
                            .putBoolean("notifications",true).putBoolean("silent_notifications",true).putBoolean("message_text",true).putBoolean("queue_events",false).putBoolean("live_progress",true).putBoolean("inbox",true).putBoolean("notch_inbox",true).putBoolean("swipe_switch",true).putBoolean("swipe_close",true).putBoolean("swipe_shade",false).apply()
                        calibrating=true;calibrationMode=1;drawCalibration()
                    }.show()
                }
                button("Slim preset","136 dp music base • 24 dp height • centered"){
                    prefs.edit().putInt("island_width",95).putInt("island_height_v2",24).putInt("island_x",0).putInt("island_y_v2",0).apply()
                    calibrating=true;calibrationMode=1;drawCalibration()
                }
                button("Original preset","Restore the approved default layout"){
                    prefs.edit().putInt("island_width",100).putInt("island_height_v2",28).putInt("island_x",0).putInt("island_y_v2",0).apply()
                    calibrating=true;calibrationMode=1;drawCalibration()
                }
            }
            "motion"->{
                pageFrame("Motion","Beyond the Island • Momentum motion, camera-safe shared elements and signature effects.")
                add(label(tr("Native motion • 3 seconds expanded, 3 seconds compact. Incoming calls stay open."),14f,muted),14)
                toggle("Haptic touch","Subtle system feedback on island touches","haptics")
                toggle("Reduced motion","Short transitions and static waveform","reduce_motion",false)
            }
            "lab"->{
                if(!isDev){go("home");return}
                pageFrame("Motion Lab","DEV ONLY • Local previews, no real calls or connection changes.")
                add(label(tr("Use only one NEXORA overlay at a time. Disable the consumer accessibility service while testing this edition."),13f,muted),14)
                heading("ADAPTIVE PERFORMANCE")
                val profileModes=arrayOf("auto","lite","balanced","ultra")
                val profileNames=arrayOf("Automatic","Lite","Balanced","Ultra")
                val profileIndex=profileModes.indexOf(prefs.getString("performance_override","auto")).coerceAtLeast(0)
                button("Performance profile",profileNames[profileIndex]){
                    android.app.AlertDialog.Builder(this).setTitle(tr("Performance profile")).setSingleChoiceItems(profileNames,profileIndex){dialog,index->prefs.edit().putString("performance_override",profileModes[index]).apply();dialog.dismiss();drawPage()}.setNegativeButton(tr("Cancel"),null).show()
                }
                add(label(AdaptivePerformanceStatus.report,13f,muted),8)
                button("Refresh performance report","Local hardware and runtime profile snapshot"){drawPage()}
                button("Copy performance report","No message contents or device identifiers"){val clipboard=getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager;clipboard.setPrimaryClip(android.content.ClipData.newPlainText("NEXORA performance",AdaptivePerformanceStatus.report))}
                heading("NEXORA BENCHMARK")
                if(NexoraBenchmark.running){
                    add(label(tr("Benchmark running • keep this screen open. No real notifications or connections are changed."),14f,muted))
                    button("Stop benchmark","Cancel without generating a score"){stopBenchmark();drawPage()}
                    return
                }
                button("Run full benchmark","54 synthetic events • full motion and rapid stress • scored report"){runBenchmark()}
                benchmarkResult?.let{result->add(label(result,14f,white));button("Copy report","Copy measured benchmark results"){val clipboard=getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager;clipboard.setPrimaryClip(android.content.ClipData.newPlainText("NEXORA benchmark",result))}}
                heading("SIGNATURE MOTION")
                button("Notification Morph","Color Fusion • local sample"){requestIsland("demo_message")}
                button("Silent mode","Bell to muted bell • local sample"){requestIsland("demo_silent")}
                button("Charging • 16.4 W","Lightning Strike • simulated battery power"){requestIsland("demo_charge")}
                button("Charging • 23.1 W","Lightning Strike • simulated battery power"){requestIsland("demo_fast")}
                button("Music • AMOLED Fusion","Simulated music player • try the seek rail"){requestIsland("demo_music")}
                button("Charging • 45.0 W","Lightning Strike • simulated battery power"){requestIsland("demo_super")}
                button("Charging • 5.2 W","Lightning Strike • simulated battery power"){requestIsland("demo_slow")}
                button("Wi-Fi connection","Sample network: NEXORA Lab"){requestIsland("demo_wifi")}
                button("Bluetooth connection","Sample accessory: NEXORA Buds"){requestIsland("demo_bluetooth")}
                button("Wake Signature","Sample locked capsule"){requestIsland("demo_lock")}
                button("Unlock • Face concept","DEV simulation only • no biometric detection"){requestIsland("demo_face")}
                button("Unlock • Fingerprint concept","DEV simulation only • no biometric detection"){requestIsland("demo_fingerprint")}
                button("Music preview","Real size calibration with sample artwork"){calibrating=true;calibrationMode=2;drawCalibration()}
                button("Rapid event sequence","Eight local events, 450 ms apart; stresses interrupted transitions"){
                    if(!CutoutAccessibilityService.bound.value || !prefs.getBoolean("enabled",false)){Toast.makeText(this,tr("Enable the Dev Island first"),Toast.LENGTH_SHORT).show();return@button}
                    sequenceJob?.cancel()
                    sequenceJob=mainScope.launch{
                        for(event in listOf("demo_message","demo_fast","demo_wifi","demo_bluetooth","demo_slow","demo_charge","demo_super","demo_face")){
                            requestIsland(event);delay(450)
                        }
                    }
                }
                button("Showcase sequence","Four simulated wattages and unlock • full animation time"){
                    if(!CutoutAccessibilityService.bound.value || !prefs.getBoolean("enabled",false)){Toast.makeText(this,tr("Enable the Dev Island first"),Toast.LENGTH_SHORT).show();return@button}
                    sequenceJob?.cancel();sequenceJob=mainScope.launch{
                        for(event in listOf("demo_slow","demo_charge","demo_fast","demo_super","demo_face")){requestIsland(event);delay(6800)}
                    }
                }
                button("Stop sequence","Cancel remaining simulated events"){sequenceJob?.cancel();requestIsland("demo_clear")}
                heading("ANDROID NOTIFICATION PIPELINE")
                button("Send test notification","Actual local Android notification"){postTest{TestNotifier.send(this)}}
                button("Multiple notifications","Exercise the inbox and queue"){postTest{TestNotifier.sendPair(this)}}
                button("Download progress","Exercise live progress"){postTest{TestNotifier.sendProgress(this)}}
                heading("ADAPTIVE CALL • EXPERIMENTAL")
                button("Active call mode",prefs.getString("active_call_mode","auto") ?: "auto"){go("activities")}
                add(label(tr("Real call only. Keep the NEXORA call tile visible and the Android chip visible. Select NEXORA for active calls before testing. Tests only the Android call-chip flag for up to 45 seconds. No other status icons are changed."),13f,muted))
                add(label(DevCallChipProbe.report,13f,white))
                button("Test system call chip","Temporarily hide the original chip • Shizuku required"){
                    DevCallChipProbe.start(applicationContext)
                    Toast.makeText(this,DevCallChipProbe.report,Toast.LENGTH_LONG).show()
                    drawPage()
                }
                button("Restore system call chip","Clear only the temporary test flag"){
                    DevCallChipProbe.restore(applicationContext);drawPage()
                }
                button("Refresh call chip result","Read the latest test status"){drawPage()}
                button("Copy call chip report","Copy API status without caller details"){
                    val clipboard=getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("NEXORA call chip",DevCallChipProbe.report))
                }
                heading("CALL SIMULATION")
                button("Incoming test call","No real call; answer and decline test buttons"){testCall(TestCaller.Kind.INCOMING)}
                button("Connected test call","Test call duration"){testCall(TestCaller.Kind.CONNECTED)}
                button("End simulated call","Does not end real calls"){if(OnCallBus.state.value?.packageName==packageName)TestCaller.end()}
                heading("DIAGNOSTICS")
                button(if(NexoraDiagnostics.enabled)"Stop frame sampling" else "Start frame sampling","Actual overlay draw intervals; not GPU presentation FPS"){
                    if(NexoraDiagnostics.enabled){val report=NexoraDiagnostics.summary();val log=NexoraDiagnostics.log();NexoraDiagnostics.reset(false);android.app.AlertDialog.Builder(this).setTitle(tr("Motion report")).setMessage(report+"\\n"+log).setPositiveButton(tr("OK"),null).show();drawPage()}
                    else {NexoraDiagnostics.reset(true);drawPage()}
                }
                if(NexoraDiagnostics.enabled){add(label(NexoraDiagnostics.summary(),13f,muted),4);add(label(NexoraDiagnostics.log(),12f,muted),8)}
                add(label("Version: "+BuildConfig.VERSION_NAME+" • "+packageName,13f,muted),4)
                add(label("Overlay: "+CutoutAccessibilityService.bound.value+" • Listener: "+CutoutNotificationListenerService.bound.value,13f,muted),4)
                add(label("Shizuku: "+ShizukuState.status.value.name+" • Android API "+android.os.Build.VERSION.SDK_INT,13f,muted),4)
                add(label("Display refresh mode: "+resources.displayMetrics.densityDpi+" dpi • "+(if(android.os.Build.VERSION.SDK_INT>=30)display?.refreshRate else windowManager.defaultDisplay.refreshRate)+" Hz (not measured Island FPS)",13f,muted),4)
                add(label("Active notifications: "+NotificationInboxBus.items.value.size,13f,muted),12)
                val memory=android.os.Debug.MemoryInfo();android.os.Debug.getMemoryInfo(memory)
                add(label("Process PSS: "+(memory.totalPss/1024)+" MiB • snapshot, not GPU memory",13f,muted),8)
                button("Refresh diagnostics","Read current local state"){drawPage()}
            }
            "activities"->{
                pageFrame("Live activities","Choose what can appear on the Island.")
                toggle("Sound Flow","Album art, transport and playback progress","music")
                toggle("Music on lock screen","Show album art and playback activity before unlocking","music_on_lock")
                toggle("Hide in music app","Avoid duplicate controls while the player is open","hide_in_player")
                toggle("Timers","Supported clock app timers and stopwatches","timers")
                toggle("Signature events","Master switch for system events","events")
                heading("SYSTEM EVENTS")
                toggle("Charging & battery","Power connected, full and low battery","event_energy")
                toggle("Live charging","Keep the real battery level compact while plugged in","charge_live",false)
                toggle("Connectivity","Wi-Fi, Bluetooth, VPN, headphones and hotspot","event_connect")
                toggle("Unlock","Confirmed device unlock, not biometric scanning","event_unlock",true)
                toggle("Wake island","Show the compact lock while the lock screen is awake, never on AOD","lock_wake",false)
                toggle("Other system events","USB, debugging and ringer mode","event_system")
                heading("CALLS")
                val callModes=arrayOf("auto","nexora","system")
                val callLabels=arrayOf("Automatic","NEXORA","System")
                val callMode=prefs.getString("active_call_mode","auto") ?: "auto"
                button("Active calls",callLabels[callModes.indexOf(callMode).coerceAtLeast(0)]){
                    android.app.AlertDialog.Builder(this).setTitle(tr("Active calls")).setSingleChoiceItems(callLabels,callModes.indexOf(callMode).coerceAtLeast(0)){dialog,index->prefs.edit().putString("active_call_mode",callModes[index]).apply();dialog.dismiss();drawPage()}.setNegativeButton(tr("Cancel"),null).show()
                }
                toggle("Hide active call in dialer","Keep the full phone app unobstructed; incoming calls still get priority","hide_in_dialer")
                add(label(tr("Incoming calls always get priority. Supported answer and decline actions stay available until the dialer confirms the call state."),14f,muted))
            }
            "notifications"->{
                pageFrame("Notifications","Your messages stay in the Android notification shade.")
                toggle("Notification morph","Show new notifications in the island","notifications")
                toggle("Silent notifications","Also include notifications marked silent by Android","silent_notifications")
                toggle("Message previews","Show message content while the phone is unlocked","message_text")
                toggle("Quick Reply","Answer supported notifications with the Android keyboard","quick_reply")
                toggle("Smart queue","Optional • let new events wait rather than interrupt each other","queue_events",false)
                toggle("Live progress","Downloads and uploads stay visible while Android reports progress","live_progress")
                toggle("Notification inbox","Scroll through active notifications in the island","inbox")
                button("Camera inbox","Single tap to view notifications"){go("notch")}
                button("Open inbox","Browse active notifications on the real island"){requestIsland("inbox")}
                button("Notification list","View and open active notifications in NEXORA"){go("inbox")}
                button("Apps & exclusions","Choose which apps may appear"){go("apps")}
                add(label(tr("Lock screen message contents stay private. Android heads-up alerts remain enabled unless you explicitly change the Status bar settings."),13f,muted))
            }
            "apps"->{
                pageFrame("Apps & exclusions","Turn off notifications and music for individual apps.")
                val container=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
                val search=EditText(this).apply{
                    hint=tr("Search apps");setHintTextColor(muted);setTextColor(white);setSingleLine(true)
                    background=surface(Color.rgb(24,26,34),16);setPadding(dp(14),dp(10),dp(14),dp(10))
                }
                add(search);add(container)
                val pm=packageManager
                val store=com.ekoehler.expressivecutout.data.AppPreferences(this)
                val epoch=pageEpoch
                mainScope.launch {
                    val apps=withContext(Dispatchers.IO){
                        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),0)
                            .mapNotNull{info->runCatching{info.activityInfo.packageName to info.loadLabel(pm).toString()}.getOrNull()}.distinctBy{it.first}.filter{it.first!=packageName}.sortedBy{it.second.lowercase(java.util.Locale.ROOT)}
                    }
                    val disabled=store.disabledPackages.first().toMutableSet()
                    fun fill(q:String){
                        container.removeAllViews()
                        apps.filter{it.second.contains(q,true)||it.first.contains(q,true)}.forEach{(pkg,name)->
                            val sw=Switch(this@NexoraActivity).apply{
                                text=name;setTextColor(white);isChecked=pkg !in disabled;setPadding(dp(8),dp(9),dp(8),dp(9))
                                setOnCheckedChangeListener{_,checked->
                                    if(checked)disabled.remove(pkg) else disabled.add(pkg)
                                    mainScope.launch{store.setEnabled(pkg,checked)}
                                }
                            }
                            container.addView(sw,LinearLayout.LayoutParams(-1,-2))
                        }
                    }
                    if(page=="apps" && pageEpoch==epoch && !isFinishing && !isDestroyed){
                        fill(search.text.toString())
                        search.addTextChangedListener(object:android.text.TextWatcher{
                            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int)=Unit
                            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){fill(s?.toString().orEmpty())}
                            override fun afterTextChanged(s:android.text.Editable?)=Unit
                        })
                    }
                }
            }
            "inbox"->{
                pageFrame("Inbox","Active notifications on your device. Nothing is stored.")
                val epoch=pageEpoch
                mainScope.launch{
                    val mutedApps=com.ekoehler.expressivecutout.data.AppPreferences(this@NexoraActivity).disabledPackages.first()
                    if(page!="inbox" || pageEpoch!=epoch || isFinishing || isDestroyed)return@launch
                    val items=if(prefs.getBoolean("notifications",true) && prefs.getBoolean("inbox",true) && !prefs.getBoolean("focus_mode",false))NotificationInboxBus.items.value.filter{it.packageName !in mutedApps && (prefs.getBoolean("silent_notifications",true) || !it.silent)}else emptyList()
                    if(items.isEmpty())add(label(tr("No active eligible notifications"),14f,muted))
                    items.forEach{item->
                        button(if(prefs.getBoolean("message_text",true))item.title.ifBlank{item.appName}else item.appName,item.appName){
                            CutoutNotificationListenerService.openFromInbox(item.key,this@NexoraActivity,item.packageName)
                        }
                        if(item.replyAvailable && prefs.getBoolean("message_text",true) && prefs.getBoolean("quick_reply",true))button("Reply",item.appName){if(!QuickReply.open(this@NexoraActivity,item.key,item.packageName,item.postTimeMs))Toast.makeText(this@NexoraActivity,"Reply unavailable",Toast.LENGTH_SHORT).show()}
                    }
                    button("Refresh","Read the current notification snapshot"){drawPage()}
                }
            }
            "notch"->{
                pageFrame("Notification Inbox","Tap the camera or floating indicator once to view active notifications in the island.")
                toggle("Tap camera to open inbox","Available while the phone is awake and unlocked","notch_inbox")
                add(label(tr("Notifications expand for three seconds. Tap the indicator to open the inbox. Swipe individual rows to hide them from NEXORA without clearing Android notifications."),14f,muted))
            }
            "gestures"->{
                pageFrame("Gestures & controls","Stay in control without opening another app.")
                button("Camera inbox","Single tap to view notifications"){go("notch")}
                toggle("Swipe horizontally","Switch between live activities","swipe_switch")
                toggle("Swipe up","Dismiss the temporary island view","swipe_close")
                toggle("Swipe down","Open Android notifications from the compact island","swipe_shade")
                heading("TOUCH")
                add(label(tr("Tap the camera opening for the notification inbox. Scroll vertically; tap a notification to open its app. Tap outside the camera area to expand a live activity. Incoming calls override navigation gestures until answered or declined."),14f,muted))
            }
            "access"->{
                pageFrame(if(isDev)"Setup & Shizuku" else "Setup","Grant the permissions needed for NEXORA.")
                if(isDev){
                button("Shizuku",ShizukuState.status.value.name.replace('_',' ')){
                    if(ShizukuState.status.value==ShizukuStatus.PERMISSION_REQUIRED)ShizukuState.requestPermission()
                    else if(ShizukuState.status.value!=ShizukuStatus.READY)Permissions.openShizuku(this)
                    else Toast.makeText(this,tr("Shizuku connected"),Toast.LENGTH_SHORT).show()
                }
                button(if(granting)"Applying permissions…" else "Grant all with Shizuku",if(granting)"Checking Android permissions" else "Accessibility, notifications, battery exemption, phone state"+(if(isDev)" and test alerts" else "")){
                    if(!granting)confirmGrantAll()
                }
                grantSummary?.let{add(label(it,14f,muted),12)}
                }
                heading("Smart Setup")
                add(label(tr(SmartSetup.geometryLabel(this))+" • "+tr("Automatic"),14f,white,true))
                button("Recommended settings","Apply recommended geometry without changing permissions or other settings."){
                    android.app.AlertDialog.Builder(this).setTitle(tr("Recommended settings")).setMessage(tr("Apply recommended geometry without changing permissions or other settings.")).setNegativeButton(tr("Cancel"),null).setPositiveButton(tr("Apply")){_,_->SmartSetup.apply(this,true);drawPage()}.show()
                }
                add(label(tr("No permissions are granted automatically."),13f,muted))
                button("Smart Recovery","Reconnect notification service if already permitted."){SmartSetup.recover(this);drawPage()}
                heading("INDIVIDUAL PERMISSIONS")
                button("Accessibility overlay",if(Permissions.isAccessibilityGranted(this))"Granted"+if(CutoutAccessibilityService.bound.value)" • connected" else " • waiting for service" else "Not granted"){discloseAccess(true)}
                button("Notification access",if(Permissions.isNotificationAccessGranted(this))"Granted"+if(CutoutNotificationListenerService.bound.value)" • connected" else " • waiting for service" else "Not granted"){discloseAccess(false)}
                button("Battery optimization",if(Permissions.isBatteryOptimizationIgnored(this))"Exempt" else "Optional • review Android battery settings"){if(isDev)Permissions.requestIgnoreBatteryOptimization(this)else open(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)}
                button("Phone permission",if(Permissions.isPhoneStateGranted(this))"Granted" else "Optional • improve call-end detection"){
                    requestPermissions(arrayOf(android.Manifest.permission.READ_PHONE_STATE),601)
                }
                if(isDev && android.os.Build.VERSION.SDK_INT>=33)button("Test notifications",if(Permissions.isPostNotificationGranted(this))"Granted" else "Optional • allow NEXORA test notifications"){
                    requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),602)
                }
                heading("OPTIONAL CONNECTION DETAILS")
                if(android.os.Build.VERSION.SDK_INT>=31)button("Bluetooth device names",if(checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT)==android.content.pm.PackageManager.PERMISSION_GRANTED)"Granted" else "Nearby devices permission • show connected accessory names"){
                    requestPermissions(arrayOf(android.Manifest.permission.BLUETOOTH_CONNECT),603)
                }
                button("Wi-Fi network name",if(checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)==android.content.pm.PackageManager.PERMISSION_GRANTED)"Precise location granted • Android may still restrict background SSID access" else "Optional • Android requires location access to reveal the network name"){
                    requestPermissions(arrayOf(android.Manifest.permission.ACCESS_COARSE_LOCATION,android.Manifest.permission.ACCESS_FINE_LOCATION),604)
                }
                add(label(tr("Only connection labels are used. No location tracking or background location permission. Names are shown when Android makes them available."),13f,muted))
                button("Refresh status","Recheck actual Android grants"){if(isDev)ShizukuState.refresh();SmartSetup.recover(this);drawPage()}
                if(isDev)add(label(tr("Shizuku is optional. Android or device restrictions may block individual grants; these remain available above."),13f,muted))
            }
            "statusbar"->{
                pageFrame("Status bar","Optional Shizuku controls. System alerts are kept by default.")
                if(ShizukuState.status.value!=ShizukuStatus.READY){
                    button("Connect Shizuku","Required for these controls"){go("access")}
                } else {
                    val store=StatusBarPreferences(this)
                    val epoch=pageEpoch
                    mainScope.launch{
                        val icons=store.notificationIconsMode.first()
                        val system=store.systemInfoMode.first()
                        val clock=store.clockMode.first()
                        val silent=store.silenceAlerts.first()
                        if(page=="statusbar" && pageEpoch==epoch && !isFinishing && !isDestroyed){
                            statusMode("Notification icons",icons){store.setNotificationIconsMode(it)}
                            statusMode("System information",system){store.setSystemInfoMode(it)}
                            statusMode("Clock",clock){store.setClockMode(it)}
                            val sw=Switch(this@NexoraActivity).apply{
                                text="Silence Android system alerts";setTextColor(white);isChecked=silent;setPadding(dp(8),dp(12),dp(8),dp(12))
                                setOnCheckedChangeListener{_,checked->
                                    if(checked)android.app.AlertDialog.Builder(this@NexoraActivity)
                                        .setTitle(tr("Silence system alerts?"))
                                        .setMessage("Android may suppress sounds or heads-up alerts globally, including apps excluded from NEXORA. Notifications remain in the shade. Enable only if you accept this.")
                                        .setNegativeButton("Cancel"){_,_->drawPage()}
                                        .setPositiveButton("Enable"){_,_->mainScope.launch{store.setSilenceAlerts(true);drawPage()}}.show()
                                    else mainScope.launch{store.setSilenceAlerts(false)}
                                }
                            }
                            add(sw)
                            add(label(tr("Auto hides selected status icons only when the island expands. Behavior varies by Android version."),13f,muted))
                        }
                    }
                }
            }
            "privacy"->{
                pageFrame("Privacy policy","NEXORA • On-device processing")
                add(label(tr("NEXORA uses accessibility for the overlay and foreground app identification, notification access for notifications and media, and optional permissions for connection names and call state. It has no Internet permission and does not send this information to a server. Preferences are stored locally. You can revoke permissions through Android settings or clear app data. DEV-only diagnostics and Shizuku experiments are optional."),14f,muted))
                button("Full privacy policy","Public source repository"){startActivity(Intent(Intent.ACTION_VIEW,android.net.Uri.parse("https://github.com/L3viPlayzz/expressive-cutout/blob/nexora-momentum/PRIVACY.md")))}
                button("Back","About NEXORA"){go("about")}
            }
            "licenses"->{
                pageFrame("Open-source licenses","Copyright and source code")
                add(label(tr("NEXORA includes modified code from Expressive Cutout by Evan Koehler and contributors. NEXORA modifications by L3viPlayzz. Distributed under GNU General Public License v3.0, without warranty."),14f,muted))
                button("NEXORA source code","Corresponding source and full GPL-3.0 license"){startActivity(Intent(Intent.ACTION_VIEW,android.net.Uri.parse("https://github.com/L3viPlayzz/expressive-cutout/tree/nexora-momentum")))}
                button("Full license","GNU General Public License v3.0"){startActivity(Intent(Intent.ACTION_VIEW,android.net.Uri.parse("https://github.com/L3viPlayzz/expressive-cutout/blob/nexora-momentum/LICENSE")))}
                button("Back","About NEXORA"){go("about")}
            }
            "about"->{
                pageFrame(if(isDev)"About NEXORA Dev" else "About NEXORA",BuildConfig.VERSION_NAME+" • Beyond the Island")
                add(ImageView(this).apply{setImageResource(R.mipmap.ic_launcher);scaleType=ImageView.ScaleType.FIT_CENTER;adjustViewBounds=true;maxHeight=dp(96);importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO},14)
                add(label(tr("Independent Canvas interface, powered by Android media sessions, notification access and accessibility. No network permission."),15f,muted))
                add(label(tr("NEXORA • Developed by L3viPlayzz"),13f,muted))
                button("Open-source licenses","GPL-3.0 • Copyright, credits and source code"){go("licenses")}
                button("Privacy policy","How NEXORA handles information on your device"){go("privacy")}
                button("User guide","Optional help and troubleshooting"){runCatching{startActivity(Intent(Intent.ACTION_VIEW,android.net.Uri.parse("https://github.com/L3viPlayzz/expressive-cutout/blob/nexora-momentum/USER_GUIDE.md")))}}
                button("Reset NEXORA preferences","Restore renderer settings; permissions are not removed"){
                    android.app.AlertDialog.Builder(this).setTitle(tr("Reset NEXORA?")).setMessage("This restores the new renderer settings.").setNegativeButton(tr("Cancel"),null).setPositiveButton("Reset"){_,_->prefs.edit().clear().putBoolean("enabled",!isDev).apply();go("home")}.show()
                }
            }
        }
    }
}
