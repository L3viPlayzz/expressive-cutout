package com.ekoehler.expressivecutout.nexora

import com.ekoehler.expressivecutout.BuildConfig
import kotlin.math.roundToInt

/** Local synthetic overlay benchmark, not a device-wide benchmark. Main thread only. */
internal object NexoraBenchmark {
    var running=false
        private set
    private var expected=0
    private var accepted=0
    private var shown=0
    private var stepShown=false
    private var stepAccepted=false
    private var acceptedId:Long?=null
    private var expectedKind=""
    private var expectedRate=""
    private var sentAt=0L
    private var latencySum=0.0
    private var motionStarts=0
    private var motionEnds=0
    private var maxPss=0
    private var basePss=0
    fun start(pss:Int){running=BuildConfig.NEXORA_DEV;expected=0;accepted=0;shown=0;stepShown=false;stepAccepted=false;acceptedId=null;expectedKind="";expectedRate="";sentAt=0L;latencySum=0.0;motionStarts=0;motionEnds=0;basePss=pss;maxPss=pss}
    fun step(request:String,now:Long){
        if(!running)return
        expected++;stepShown=false;stepAccepted=false;acceptedId=null;sentAt=now
        expectedKind=when(request){"demo_slow","demo_charge","demo_fast","demo_super"->"energy";"demo_wifi","demo_bluetooth"->"connect";"demo_face","demo_fingerprint"->"unlock";"demo_lock"->"lock";else->"message"}
        expectedRate=when(request){"demo_slow"->"SLOW";"demo_charge"->"NORMAL";"demo_fast"->"FAST";"demo_super"->"SUPERFAST";else->""}
    }
    /** Late acceptance of a different queued preview must not score the current step. */
    fun matchesStep(kind:String,rate:String,expectedKind:String,expectedRate:String):Boolean=kind==expectedKind && (expectedRate.isEmpty() || rate==expectedRate)
    fun accept(id:Long?,kind:String,rate:String){if(running && !stepAccepted && id!=null && matchesStep(kind,rate,expectedKind,expectedRate)){accepted++;stepAccepted=true;acceptedId=id}}
    fun draw(id:Long?,kind:String,rate:String,now:Long){if(running && stepAccepted && !stepShown && id!=null && id==acceptedId && matchesStep(kind,rate,expectedKind,expectedRate)){shown++;stepShown=true;latencySum+=(now-sentAt).coerceAtLeast(0L)}}
    fun motionStart(){if(running)motionStarts++}
    fun motionEnd(){if(running)motionEnds++}
    fun memory(pss:Int){if(running)maxPss=maxOf(maxPss,pss)}
    fun cancel(){running=false}
    fun ratioScore(good:Int,total:Int,weight:Int):Int=if(total<=0)0 else (weight*good.coerceIn(0,total).toDouble()/total).roundToInt()
    fun report(intervals:Int,late:Int):String {
        val delivery=ratioScore(accepted,expected,30000)
        val render=ratioScore(shown,expected,30000)
        val smooth=ratioScore((intervals-late).coerceAtLeast(0),intervals,25000)
        val latency=if(shown==0)0 else (15000*(1.0-(latencySum/shown/500.0).coerceIn(0.0,1.0))).roundToInt()
        return "NEXORA SCORE: "+(delivery+render+smooth+latency)+" / 100000\n\nEvent delivery: $delivery / 30000 ($accepted/$expected)\nVisible draw: $render / 30000 ($shown/$expected)\nDraw cadence: $smooth / 25000 ($late late / $intervals)\nFirst draw latency: $latency / 15000\n\nMean request-to-draw: "+(if(shown>0)"%.1f ms".format(java.util.Locale.ROOT,latencySum/shown) else "N/A")+"\nMotion completions: $motionEnds/$motionStarts (retargets can cancel)\nProcess PSS: baseline $basePss MiB, peak sampled $maxPss MiB\n\nSynthetic events only; not GPU FPS, real notification delivery or AnTuTu."
    }
}
