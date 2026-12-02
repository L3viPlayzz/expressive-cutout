package com.ekoehler.expressivecutout.nexora

import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.nfc.NfcAdapter
import android.nfc.cardemulation.CardEmulation
import android.nfc.tech.IsoDep
import android.os.Bundle
import android.os.Build
import android.os.SystemClock
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.provider.Settings
import android.text.InputType
import android.view.WindowManager
import android.view.View
import android.view.MotionEvent
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import java.util.concurrent.atomic.AtomicBoolean

/** User-driven NFC exchange. All contact fields and pairing state stay in memory. */
class FusionActivity : ComponentActivity() {
    private val handler = Handler(Looper.getMainLooper())
    private var adapter: NfcAdapter? = null
    @Volatile private var resumed = false
    @Volatile private var generation = 0
    private var role = 0
    private lateinit var status: TextView
    private lateinit var name: EditText
    private lateinit var phone: EditText
    private lateinit var email: EditText
    private lateinit var code: EditText
    private lateinit var save: Button
    private var received: FusionProtocol.Contact? = null
    private val timeout = Runnable { stopSession(); status.text = "Session ended. Start again." }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun unlocked() = getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (Build.VERSION.SDK_INT >= 31) window.setHideOverlayWindows(true)
        adapter = NfcAdapter.getDefaultAdapter(this)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            isSaveEnabled = false
            setPadding(dp(24), dp(28), dp(24), dp(28))
            setBackgroundColor(0xFF101017.toInt())
        }
        fun label(value: String, size: Float): TextView = TextView(this).apply {
            text = value; textSize = size; setTextColor(Color.WHITE)
            setPadding(0, dp(8), 0, dp(8)); layout.addView(this)
        }
        fun field(hintText: String, type: Int): EditText = EditText(this).apply {
            hint = hintText; inputType = type; setTextColor(Color.WHITE); setHintTextColor(0xFFAAAAB8.toInt())
            isSaveEnabled = false; filterTouchesWhenObscured = true
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            filters = arrayOf(android.text.InputFilter.LengthFilter(220))
            layout.addView(this)
        }
        fun button(title: String, action: () -> Unit): Button = Button(this).apply {
            text = title; isAllCaps = false; filterTouchesWhenObscured = true
            setOnTouchListener { _, event -> (event.flags and (MotionEvent.FLAG_WINDOW_IS_OBSCURED or MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED)) != 0 }
            setOnClickListener { action() }; layout.addView(this)
        }
        label("NEXORA FUSION", 27f)
        label("Touch to connect • experimental", 15f)
        label("Both phones must be unlocked with Fusion open. Choose Send on one and Receive on the other. The contact is offered once, for 60 seconds. NFC is short range, not encrypted. Share only information you intend to give to the other person.", 14f)
        status = label("Ready", 16f)
        label("Your contact", 19f)
        name = field("Name", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS)
        phone = field("Phone (optional)", InputType.TYPE_CLASS_PHONE)
        email = field("Email (optional)", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
        button("Send my contact") { startSend() }
        label("Receive a contact", 19f)
        code = field("Six-digit code from sender", InputType.TYPE_CLASS_NUMBER)
        code.filters = arrayOf(android.text.InputFilter.LengthFilter(6))
        button("Receive via NFC") { startReceive() }
        save = button("Save received contact") { saveContact() }.apply { isEnabled = false }
        button("Stop / clear") { stopSession(); clearReceived(); clearFields(); status.text = "Ready" }
        button("NFC settings") { runCatching { startActivity(Intent(Settings.ACTION_NFC_SETTINGS)) } }
        setContentView(ScrollView(this).apply { addView(layout) })
        lifecycleScope.launch {
            FusionSession.offered.collect {
                if (resumed && role == 1 && !FusionSession.active()) {
                    stopSession()
                    status.text = "Contact offered. Ask the receiver to confirm it arrived."
                }
            }
        }
        if (adapter == null) status.text = "NFC is not supported on this device."
    }

    override fun onResume() { super.onResume(); resumed = true }
    override fun onPause() {
        resumed = false
        stopSession()
        clearReceived()
        clearFields()
        status.text = "Session ended"
        super.onPause()
    }

    /** Restore normal NFC routing and discard the offer on every exit. */
    private fun stopSession() {
        generation++
        handler.removeCallbacks(timeout)
        FusionSession.clear()
        if (role == 1) adapter?.let { runCatching { CardEmulation.getInstance(it).unsetPreferredService(this) } }
        if (role == 2) adapter?.let { runCatching { it.disableReaderMode(this) } }
        role = 0
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun clearReceived() { received = null; save.isEnabled = false }

    /** Do not retain input after explicit cancellation or leaving the page. */
    private fun clearFields() { name.text?.clear(); phone.text?.clear(); email.text?.clear(); code.text?.clear() }

    private fun ready(): NfcAdapter? {
        val nfc = adapter
        if (!resumed || !unlocked() || nfc?.isEnabled != true) {
            status.text = "Unlock your phone and enable NFC."
            return null
        }
        return nfc
    }

    private fun startSend() {
        stopSession(); clearReceived()
        val nfc = ready() ?: return
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_NFC_HOST_CARD_EMULATION)) {
            status.text = "This phone cannot send using NFC card emulation."
            return
        }
        val contact = FusionProtocol.Contact(name.text.toString().trim(), phone.text.toString().trim(), email.text.toString().trim())
        val token = FusionSession.arm(contact) ?: run { status.text = "Enter a name and a short contact (maximum 220 UTF-8 bytes including framing)."; return }
        role = 1
        val preferred = runCatching { CardEmulation.getInstance(nfc).setPreferredService(this, ComponentName(this, FusionCardService::class.java)) }.getOrDefault(false)
        if (!preferred) { stopSession(); status.text = "NFC card routing unavailable."; return }
        status.text = "Share code: " + token + "\nReceiver: enter this code, choose Receive and touch phone backs."
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        handler.postDelayed(timeout, FusionSession.SESSION_MS)
    }

    private fun startReceive() {
        stopSession(); clearReceived()
        val nfc = ready() ?: return
        val command = FusionProtocol.read(code.text.toString()) ?: run { status.text = "Enter the sender's six-digit code."; return }
        role = 2
        val current = generation
        val began = SystemClock.elapsedRealtime()
        fun currentSession(): Boolean = resumed && generation == current &&
            FusionProtocol.sessionValid(SystemClock.elapsedRealtime(), began, FusionSession.SESSION_MS) && unlocked()
        val busy = AtomicBoolean(false)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        status.text = "Hold the backs of both phones together."
        val started = runCatching {
            nfc.enableReaderMode(this, { tag ->
                if (currentSession() && busy.compareAndSet(false, true)) {
                    val contact = runCatching {
                        val iso = IsoDep.get(tag) ?: return@runCatching null
                        iso.use {
                            it.connect(); it.timeout = 2500
                            if (!currentSession() || !it.transceive(FusionProtocol.select).contentEquals(FusionProtocol.ok) || !currentSession()) null
                            else FusionProtocol.responseContact(it.transceive(command))
                        }
                    }.getOrNull()
                    runOnUiThread {
                        busy.set(false)
                        if (currentSession()) {
                            if (contact == null) status.text = "No contact received. Check the code and reposition the phones."
                            else {
                                stopSession()
                                received = contact
                                status.text = "Contact received\n" + contact.name + "\n" + contact.phone + "\n" + contact.email
                                save.isEnabled = true
                                NexoraCalibration.requests.tryEmit("fusion_received")
                            }
                        }
                    }
                }
            }, NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK, null)
        }.isSuccess
        if (!started) { stopSession(); status.text = "NFC reader unavailable."; return }
        handler.postDelayed(timeout, FusionSession.SESSION_MS)
    }

    /** Android's own editor handles the final, explicit save; no contact permission required. */
    private fun saveContact() {
        if (!unlocked()) return
        val contact = received ?: return
        val intent = Intent(Intent.ACTION_INSERT).setType(ContactsContract.Contacts.CONTENT_TYPE)
            .putExtra(ContactsContract.Intents.Insert.NAME, contact.name)
            .putExtra(ContactsContract.Intents.Insert.PHONE, contact.phone)
            .putExtra(ContactsContract.Intents.Insert.EMAIL, contact.email)
        if (runCatching { startActivity(intent) }.isFailure) status.text = "No contact editor is available."
    }
}
