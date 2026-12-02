package com.ekoehler.expressivecutout.nexora

import android.app.KeyguardManager
import android.nfc.cardemulation.HostApduService
import android.os.Bundle
import android.os.PowerManager

/** Non-payment HCE service. Android alone can bind; it serves an explicitly armed contact only. */
class FusionCardService : HostApduService() {
    private var selected = false

    override fun processCommandApdu(commandApdu: ByteArray?, extras: Bundle?): ByteArray {
        val command = commandApdu ?: return FusionProtocol.invalid
        if (getSystemService(KeyguardManager::class.java)?.isKeyguardLocked != false ||
            getSystemService(PowerManager::class.java)?.isInteractive != true || !FusionSession.active()) {
            selected = false
            FusionSession.clear()
            return FusionProtocol.denied
        }
        if (command.contentEquals(FusionProtocol.select)) {
            selected = true
            return FusionProtocol.ok
        }
        if (!selected) return FusionProtocol.denied
        selected = false
        val code = FusionProtocol.readCode(command) ?: return FusionProtocol.invalid
        val payload = FusionSession.consume(code) ?: return FusionProtocol.denied
        NexoraCalibration.requests.tryEmit("fusion_sent")
        return (payload + FusionProtocol.ok).also { payload.fill(0) }
    }

    override fun onDeactivated(reason: Int) { selected = false }
}
