package com.ekoehler.expressivecutout.nexora

import android.app.Activity
import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import com.ekoehler.expressivecutout.BuildConfig
import com.ekoehler.expressivecutout.core.NotificationInboxBus
import com.ekoehler.expressivecutout.core.OnCallBus
import com.ekoehler.expressivecutout.data.AppPreferences
import com.ekoehler.expressivecutout.service.CutoutNotificationListenerService
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/** A process-local, single-use offer. No draft or message body goes into Activity intent extras. */
internal data class ReplyTicket(
    val key:String,val pkg:String,val appName:String,val postTime:Long,
    val title:String?,val body:String?,val resultKey:String,val action:PendingIntent,
)

internal object QuickReply {
    private var offer:Pair<Long,ReplyTicket>?=null
    private var createdAt=0L
    private var serial=0L
    fun allowed(context:Context):Boolean{
        val prefs=context.getSharedPreferences("nexora",Context.MODE_PRIVATE)
        val power=context.getSystemService(PowerManager::class.java)
        val keyguard=context.getSystemService(KeyguardManager::class.java)
        return power?.isInteractive==true && keyguard?.isKeyguardLocked==false &&
            prefs.getBoolean("enabled",!BuildConfig.NEXORA_DEV) && prefs.getBoolean("notifications",true) &&
            prefs.getBoolean("message_text",true) && prefs.getBoolean("quick_reply",true) &&
            !prefs.getBoolean("focus_mode",false) && OnCallBus.state.value?.ongoing!=false &&
            CutoutNotificationListenerService.bound.value
    }
    fun open(context:Context,key:String,pkg:String,postTime:Long):Boolean{
        if(!allowed(context))return false
        val ticket=CutoutNotificationListenerService.replyTicket(key,pkg,postTime) ?: return false
        val token=++serial
        offer=token to ticket;createdAt=SystemClock.elapsedRealtime()
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({if(offer?.first==token)offer=null},QuickReplyPolicy.OFFER_MS)
        val intent=Intent(context,QuickReplyActivity::class.java).putExtra("offer",token)
        if(context !is Activity)intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching{context.startActivity(intent);true}.getOrElse{offer=null;false}
    }
    fun take(token:Long):ReplyTicket?{
        val pending=offer
        if(pending?.first!=token)return null
        offer=null
        return pending.takeIf{QuickReplyPolicy.offerValid(SystemClock.elapsedRealtime(),createdAt)}?.second
    }
    fun clear(){offer=null}
}

/** Native keyboard and explicit send only. Non-exported; no lock-screen display or saved draft. */
class QuickReplyActivity:ComponentActivity(){
    private var ticket:ReplyTicket?=null
    private var input:EditText?=null
    private var sending=false
    private fun tr(value:String)=NexoraLanguage.text(this,value)
    private fun dp(value:Int)=(value*resources.displayMetrics.density+.5f).toInt()
    private fun label(value:String,size:Float,bold:Boolean=false)=TextView(this).apply{
        text=value;textSize=size;setTextColor(Color.WHITE)
        if(bold)typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)
    }
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if(Build.VERSION.SDK_INT>=31)window.setHideOverlayWindows(true)
        val chosen=QuickReply.take(intent.getLongExtra("offer",-1L))
        if(savedInstanceState!=null || !QuickReply.allowed(this)){finish();return}
        if(chosen==null || !CutoutNotificationListenerService.replyStillValid(chosen)){finish();return}
        ticket=chosen
        val tone=if(BuildConfig.NEXORA_DEV)0xFF75D9FF.toInt() else 0xFFB9A5EF.toInt()
        val root=LinearLayout(this).apply{
            orientation=LinearLayout.VERTICAL;setPadding(dp(20),dp(18),dp(20),dp(16))
            background=GradientDrawable().apply{setColor(0xFF15131B.toInt());cornerRadius=dp(24).toFloat()}
            importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            isSaveEnabled=false
        }
        root.addView(label(chosen.appName,12f,true).apply{setTextColor(tone)})
        root.addView(label(chosen.title?.take(100)?.takeIf{it.isNotBlank()} ?: tr("Reply to notification"),18f,true))
        val editor=EditText(this).apply{
            hint=tr("Write a reply");setTextColor(Color.WHITE);setHintTextColor(0xFFAAA5B4.toInt())
            inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines=2;maxLines=5
            filters=arrayOf(InputFilter.LengthFilter(QuickReplyPolicy.MAX_CHARS))
            imeOptions=EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            isSaveEnabled=false;importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO
            filterTouchesWhenObscured=true
        }
        input=editor
        root.addView(editor,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(12)})
        val actions=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.END}
        val cancel=Button(this).apply{text=tr("Cancel");isAllCaps=false;setOnClickListener{finish()}}
        val send=Button(this).apply{text=tr("Send");isAllCaps=false;isEnabled=false;filterTouchesWhenObscured=true}
        actions.addView(cancel);actions.addView(send);root.addView(actions)
        editor.doAfterTextChanged{send.isEnabled=!sending && QuickReplyPolicy.validText(it?.toString().orEmpty())}
        send.setOnClickListener{
            val value=editor.text?.toString().orEmpty()
            if(sending || !QuickReplyPolicy.validText(value))return@setOnClickListener
            sending=true;send.isEnabled=false
            lifecycleScope.launch{
                val muted=runCatching{AppPreferences(applicationContext).disabledPackages.first()}.getOrNull()
                if(isFinishing || isDestroyed || !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED))return@launch
                if(muted==null || chosen.pkg in muted || !QuickReply.allowed(this@QuickReplyActivity)){
                    Toast.makeText(this@QuickReplyActivity,tr("Reply unavailable"),Toast.LENGTH_SHORT).show();finish();return@launch
                }
                if(CutoutNotificationListenerService.sendReply(chosen,value)){
                    editor.text?.clear()
                    Toast.makeText(this@QuickReplyActivity,"Reply handed to "+chosen.appName,Toast.LENGTH_SHORT).show()
                    finish()
                }else{
                    Toast.makeText(this@QuickReplyActivity,tr("Reply unavailable; notification changed"),Toast.LENGTH_LONG).show()
                    finish()
                }
            }
        }
        setContentView(root)
        window.setLayout(WindowManager.LayoutParams.MATCH_PARENT,WindowManager.LayoutParams.WRAP_CONTENT)
        window.setGravity(Gravity.BOTTOM)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        editor.requestFocus()
        editor.post{if(!isFinishing && !isDestroyed)getSystemService(InputMethodManager::class.java)?.showSoftInput(editor,InputMethodManager.SHOW_IMPLICIT)}
        lifecycleScope.launch{CutoutNotificationListenerService.bound.collect{if(!it)finish()}}
        lifecycleScope.launch{OnCallBus.state.collect{if(it?.ongoing==false)finish()}}
        lifecycleScope.launch{NotificationInboxBus.removed.collect{if(it==chosen.key)finish()}}
        lifecycleScope.launch{AppPreferences(applicationContext).disabledPackages.collect{if(chosen.pkg in it)finish()}}
    }
    private var blockedTouch=false
    /** Filter at the activity boundary before any child can discard an obscured event.
     * Cancel the entire gesture with a clean CANCEL, then refuse all remaining events until DOWN.
     * Native buttons remain compatible with ComponentActivity and accessibility actions.
     */
    override fun dispatchTouchEvent(event:android.view.MotionEvent):Boolean{
        val down=event.actionMasked==android.view.MotionEvent.ACTION_DOWN
        val obscured=(event.flags and (android.view.MotionEvent.FLAG_WINDOW_IS_OBSCURED or android.view.MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED))!=0
        val previouslyBlocked=blockedTouch
        blockedTouch=QuickReplyPolicy.blockTouch(blockedTouch,down,obscured)
        if(blockedTouch){
            if(!previouslyBlocked || down){
                val cancelEvent=android.view.MotionEvent.obtain(event.downTime,event.eventTime,android.view.MotionEvent.ACTION_CANCEL,event.x,event.y,event.metaState)
                try{super.dispatchTouchEvent(cancelEvent)}finally{cancelEvent.recycle()}
            }
            return true
        }
        return super.dispatchTouchEvent(event)
    }
    override fun onResume(){super.onResume();if(!QuickReply.allowed(this))finish()}
    override fun onPause(){input?.text?.clear();finish();super.onPause()}
    override fun onDestroy(){input?.text?.clear();input=null;ticket=null;super.onDestroy()}
}
