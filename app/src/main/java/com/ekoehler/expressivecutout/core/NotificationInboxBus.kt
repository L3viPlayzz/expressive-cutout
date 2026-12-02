package com.ekoehler.expressivecutout.core

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Keeps a small, in-memory snapshot of the notifications already visible to the listener. */
object NotificationInboxBus {
    private val _items = MutableStateFlow<List<InboxNotification>>(emptyList())
    val items: StateFlow<List<InboxNotification>> = _items.asStateFlow()

    private val _removed=MutableSharedFlow<String>(extraBufferCapacity=64,onBufferOverflow=BufferOverflow.DROP_OLDEST)
    val removed=_removed.asSharedFlow()
    /** Ignore a removal callback for an older revision of a notification still in the inbox. */
    fun remove(key:String,postTime:Long?=null){
        val existing=_items.value.firstOrNull{it.key==key}
        if(!com.ekoehler.expressivecutout.nexora.NexoraPolicy.removalMatches(existing?.postTimeMs,postTime))return
        _items.value=_items.value.filterNot{it.key==key};_removed.tryEmit(key)
    }

    /** Publishes current entries without storing them on disk. */
    fun update(items: List<InboxNotification>) {
        _items.value = items
    }
}
