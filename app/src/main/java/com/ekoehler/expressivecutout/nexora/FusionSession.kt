package com.ekoehler.expressivecutout.nexora

import android.os.SystemClock
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import kotlinx.coroutines.flow.MutableSharedFlow

/** Explicit foreground offer, single-use, bounded and never persisted. */
internal object FusionSession {
    const val SESSION_MS = 60_000L
    private var payload: ByteArray? = null
    private var code: String? = null
    private var expires = 0L
    private var attempts = 0
    val offered = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    @Synchronized fun arm(contact: FusionProtocol.Contact): String? {
        clear()
        payload = FusionProtocol.encode(contact) ?: return null
        val token = String.format(Locale.ROOT, "%06d", SecureRandom().nextInt(1_000_000))
        code = token
        expires = SystemClock.elapsedRealtime() + SESSION_MS
        return token
    }

    @Synchronized fun active(): Boolean {
        if (SystemClock.elapsedRealtime() >= expires) clear()
        return payload != null && attempts < 3
    }

    /** Constant-time code comparison; a valid request consumes the offer before returning data. */
    @Synchronized fun consume(input: String): ByteArray? {
        if (!active()) return null
        val expected = code ?: return null
        if (!MessageDigest.isEqual(input.toByteArray(Charsets.US_ASCII), expected.toByteArray(Charsets.US_ASCII))) {
            attempts++
            if (attempts >= 3) clear()
            return null
        }
        val result = payload?.copyOf()
        clear()
        if (result != null) offered.tryEmit(Unit)
        return result
    }

    @Synchronized fun clear() {
        payload?.fill(0)
        payload = null
        code = null
        expires = 0L
        attempts = 0
    }
}
