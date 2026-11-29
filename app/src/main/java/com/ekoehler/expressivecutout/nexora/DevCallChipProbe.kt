package com.ekoehler.expressivecutout.nexora

import android.content.Context
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import com.ekoehler.expressivecutout.BuildConfig
import com.ekoehler.expressivecutout.core.OnCallBus
import com.ekoehler.expressivecutout.service.CutoutAccessibilityService
import com.ekoehler.expressivecutout.system.ShizukuState
import com.ekoehler.expressivecutout.system.ShizukuStatus
import kotlinx.coroutines.*
import rikka.shizuku.ShizukuBinderWrapper
import rikka.shizuku.SystemServiceHelper

/** Explicit, nonpersistent DEV probe. A separate process-lifetime token isolates other flags. */
internal object DevCallChipProbe {
    private const val FLAG = 0x04000000 // AOSP DISABLE_ONGOING_CALL_CHIP, NOT disable2.
    private val token = Binder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private var stopRequested = false
    private var needsRestore = false
    var report = "Not tested yet"
        private set

    private fun eligible(context: Context): Boolean {
        val prefs = context.getSharedPreferences("nexora", Context.MODE_PRIVATE)
        val call = OnCallBus.state.value
        return BuildConfig.NEXORA_DEV && Build.VERSION.SDK_INT >= 31 &&
            CutoutAccessibilityService.bound.value && prefs.getBoolean("enabled", false) &&
            !prefs.getBoolean("focus_mode", false) && call?.ongoing == true &&
            call.packageName != context.packageName
    }

    private fun ready() = ShizukuState.status.value == ShizukuStatus.READY

    fun start(context: Context) {
        if (!BuildConfig.NEXORA_DEV) return
        if (job?.isActive == true) return
        if (needsRestore) { report = "Restore the previous test first"; return }
        if (!ready()) { report = "Shizuku is not READY. Check Setup & Shizuku."; return }
        if (!eligible(context)) { report = "Requires Android 12+, enabled DEV Island and a real connected call."; return }
        stopRequested = false
        report = "Sending call-chip-only flag…"
        job = scope.launch {
            val result = withContext(Dispatchers.IO) { applyFlag(context, FLAG) }
            if (result != null) {
                report = "API rejected the test: $result"
                // A failed reply may have followed a successful transaction; clear our token anyway.
                finish(context, report)
                return@launch
            }
            needsRestore = true
            report = "API accepted • visually verify the system chip. Auto restore in 45 seconds."
            val until = SystemClock.elapsedRealtime() + 45_000L
            while (!stopRequested && eligible(context) && ready() && SystemClock.elapsedRealtime() < until) delay(250)
            finish(context, "Test ended")
        }
    }

    fun restore(context: Context) {
        if (!BuildConfig.NEXORA_DEV) return
        stopRequested = true
        if (job?.isActive == true) { report = "Restoring…"; return }
        job = scope.launch { finish(context, "Manual restore") }
    }

    private suspend fun finish(context: Context, prefix: String) {
        val failure = withContext(Dispatchers.IO) { applyFlag(context, 0) }
        needsRestore = failure != null
        report = if (failure == null) "$prefix • system flag cleared."
            else "$prefix • restore failed: $failure. Reconnect Shizuku and tap Restore, or force stop NEXORA Dev to release its binder token."
        // No automatic reapplication. If Shizuku disappeared, retry clearing on reconnect.
        if (needsRestore && !ready()) {
            while (!ready() && !stopRequested) delay(1000)
            if (ready()) {
                val retry = withContext(Dispatchers.IO) { applyFlag(context, 0) }
                needsRestore = retry != null
                if (retry == null) report = "$prefix • flag cleared after reconnect."
            }
        }
    }

    private fun applyFlag(context: Context, flags: Int): String? = runCatching {
        check(BuildConfig.NEXORA_DEV)
        check(flags == 0 || flags == FLAG)
        check(ready()) { "Shizuku unavailable" }
        val raw = requireNotNull(SystemServiceHelper.getSystemService("statusbar"))
        val binder = ShizukuBinderWrapper(raw)
        val stub = Class.forName("com.android.internal.statusbar.IStatusBarService\$Stub")
        val proxy = requireNotNull(stub.getMethod("asInterface", IBinder::class.java).invoke(null, binder))
        val api = Class.forName("com.android.internal.statusbar.IStatusBarService")
        val disable = api.getMethod("disable", Int::class.javaPrimitiveType, IBinder::class.java, String::class.java)
        disable.invoke(proxy, flags, token, context.packageName)
        null
    }.getOrElse { error ->
        val cause = (error as? java.lang.reflect.InvocationTargetException)?.targetException ?: error
        Log.w("NexoraCallChip", "Call chip flag request failed", cause)
        cause.javaClass.simpleName + ": " + (cause.message ?: "No details")
    }
}
