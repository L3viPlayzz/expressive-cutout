package com.ekoehler.expressivecutout.nexora

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/** Bounded contact-only NFC protocol; no URI execution, file transfer or arbitrary commands. */
internal object FusionProtocol {
    data class Contact(val name: String, val phone: String, val email: String)

    private const val MAX_BYTES = 220

    /** Elapsed time, not wall-clock time; reject a response at or after expiry. */
    fun sessionValid(now: Long, started: Long, duration: Long): Boolean =
        started >= 0L && now >= started && duration > 0L && now - started < duration
    val select: ByteArray get() = byteArrayOf(0, 0xA4.toByte(), 4, 0, 8, 0xF0.toByte(), 0x4E, 0x45, 0x58, 0x4F, 0x52, 0x41, 1, 0)
    val ok: ByteArray get() = byteArrayOf(0x90.toByte(), 0)
    val denied: ByteArray get() = byteArrayOf(0x69, 0x85.toByte())
    val invalid: ByteArray get() = byteArrayOf(0x6A, 0x80.toByte())

    /** Each field is UTF-8 with a single-byte length. Reject controls and oversize inputs. */
    fun encode(contact: Contact): ByteArray? {
        val fields = listOf(contact.name, contact.phone, contact.email)
        if (contact.name.isBlank() || fields.any { field -> field.any { it.isISOControl() } }) return null
        val bytes = fields.map { it.toByteArray(Charsets.UTF_8) }
        if (bytes.sumOf { it.size + 1 } + 1 > MAX_BYTES) return null
        return byteArrayOf(1) + bytes.fold(byteArrayOf()) { acc, field -> acc + byteArrayOf(field.size.toByte()) + field }
    }

    /** Reject malformed UTF-8, unknown versions and trailing bytes. */
    fun decode(bytes: ByteArray): Contact? = runCatching {
        require(bytes.size in 4..MAX_BYTES && bytes[0] == 1.toByte())
        val buffer = ByteBuffer.wrap(bytes, 1, bytes.size - 1)
        val fields = List(3) {
            val size = buffer.get().toInt() and 255
            require(size <= buffer.remaining())
            val field = ByteArray(size)
            buffer.get(field)
            Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(field)).toString()
        }
        require(!buffer.hasRemaining())
        Contact(fields[0], fields[1], fields[2]).also { require(encode(it) != null) }
    }.getOrNull()

    fun read(code: String): ByteArray? =
        if (code.length == 6 && code.all { it in '0'..'9' }) byteArrayOf(0x80.toByte(), 0x10, 0, 0, 6) + code.toByteArray(Charsets.US_ASCII) + byteArrayOf(0) else null

    /** Only the exact version-one read command is accepted. */
    fun readCode(command: ByteArray): String? {
        if (command.size != 12 || !command.copyOfRange(0, 5).contentEquals(byteArrayOf(0x80.toByte(), 0x10, 0, 0, 6)) || command.last() != 0.toByte()) return null
        val code = command.copyOfRange(5, 11).toString(Charsets.US_ASCII)
        return code.takeIf { read(it) != null }
    }

    fun responseContact(response: ByteArray): Contact? =
        if (response.size in 6..222 && response.takeLast(2).toByteArray().contentEquals(ok)) decode(response.copyOf(response.size - 2)) else null
}
