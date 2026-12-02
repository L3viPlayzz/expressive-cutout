package com.ekoehler.expressivecutout.nexora

/** Strict, testable guards for user-initiated free-form notification replies. */
internal object QuickReplyPolicy {
    const val MAX_CHARS=2000
    const val OFFER_MS=10000L
    /** Once any event is obscured, refuse the remaining events until a fresh DOWN. */
    fun blockTouch(blocked:Boolean,down:Boolean,obscured:Boolean):Boolean=obscured || (!down && blocked)
    fun validText(text:String):Boolean=text.isNotBlank() && text.length<=MAX_CHARS
    fun sameRevision(expected:Long,current:Long,expectedTitle:String?,currentTitle:String?,expectedBody:String?,currentBody:String?):Boolean=
        expected==current && expectedTitle==currentTitle && expectedBody==currentBody
    fun offerValid(now:Long,created:Long):Boolean=now>=created && now-created<=OFFER_MS
    fun inboxReplyHit(x:Float,width:Float,density:Float):Boolean=
        x.isFinite() && width.isFinite() && density.isFinite() && density>0f && x in width-76f*density..width-14f*density
}
