package com.ekoehler.expressivecutout.notifications

import android.content.Context
import com.ekoehler.expressivecutout.core.CutoutSignal
import com.ekoehler.expressivecutout.core.IslandEventBus
import com.ekoehler.expressivecutout.core.SystemEventPayload
import com.ekoehler.expressivecutout.core.SystemEventType

/** Consumer never posts DEV test notifications and does not request POST_NOTIFICATIONS. */
object TestNotifier {
    const val NOTIFICATION_ID = 4711
    const val PROGRESS_NOTIFICATION_ID = 4712
    const val PLAIN_NOTIFICATION_ID = 4713
    const val SECOND_NOTIFICATION_ID = 4714
    const val MULTILINE_NOTIFICATION_ID = 4715

    fun canPost(context: Context): Boolean = false
    fun send(context: Context) = Unit
    fun sendMultiline(context: Context) = Unit
    fun sendPlain(context: Context) = Unit
    fun sendPair(context: Context) = Unit
    fun sendProgress(context: Context) = Unit
    fun sendSystemEvent(type: SystemEventType, batteryLevel: Int? = null) {
        IslandEventBus.emit(CutoutSignal.System(type, batteryLevel))
    }
    fun sendSystemEvent(payload: SystemEventPayload) = Unit
}
