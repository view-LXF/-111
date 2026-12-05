package com.echoguard.shared

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * EG2 envelope: AES-256-CBC + HMAC-SHA256 (encrypt then MAC).
 * The randomly generated 80-bit connection code must be entered on both devices.
 * No transcript or command is accepted before authentication and replay checks.
 */
class AuthenticatedSyncCodec(code: String) {
    private val key = MessageDigest.getInstance("SHA-512")
        .digest(("EchoGuard|sync|v2|" + normalizeCode(code)).toByteArray(Charsets.UTF_8))
    private val random = SecureRandom()
    private val seen = LinkedHashMap<String, Long>()

    fun encode(payload: String, nowMs: Long = System.currentTimeMillis()): String {
        require(payload.toByteArray(Charsets.UTF_8).size <= 8192)
        val iv = ByteArray(16).also(random::nextBytes)
        val nonce = ByteArray(12).also(random::nextBytes)
        val plain = nowMs.toString() + "\n" + b64(nonce) + "\n" + payload
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key.copyOfRange(0, 32), "AES"), IvParameterSpec(iv))
        val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val body = "EG2." + b64(iv + encrypted)
        return body + "." + b64(mac(body))
    }

    @Synchronized
    fun decode(envelope: String, nowMs: Long = System.currentTimeMillis()): String? = runCatching {
        if (envelope.length > 16384) return null
        val parts = envelope.split('.')
        if (parts.size != 3 || parts[0] != "EG2") return null
        val body = parts[0] + "." + parts[1]
        if (!MessageDigest.isEqual(mac(body), unb64(parts[2]))) return null
        val bytes = unb64(parts[1])
        if (bytes.size < 32 || (bytes.size - 16) % 16 != 0) return null
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key.copyOfRange(0, 32), "AES"),
            IvParameterSpec(bytes.copyOfRange(0, 16)))
        val plain = cipher.doFinal(bytes.copyOfRange(16, bytes.size)).toString(Charsets.UTF_8).split('\n', limit = 3)
        if (plain.size != 3) return null
        val timestamp = plain[0].toLongOrNull() ?: return null
        if (timestamp < nowMs - 120_000 || timestamp > nowMs + 30_000) return null
        seen.entries.removeAll { nowMs - it.value > 150_000 }
        if (seen.containsKey(plain[1])) return null
        if (seen.size >= 512) seen.remove(seen.keys.first())
        seen[plain[1]] = timestamp
        plain[2]
    }.getOrNull()

    private fun mac(body: String): ByteArray = Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(key.copyOfRange(32, 64), "HmacSHA256"))
        doFinal(body.toByteArray(Charsets.US_ASCII))
    }

    companion object {
        private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        fun generateCode(): String {
            val random = SecureRandom()
            return (1..16).map { ALPHABET[random.nextInt(ALPHABET.length)] }.joinToString("")
        }
        fun normalizeCode(code: String): String {
            val compact = code.uppercase().replace(Regex("[\\s-]"), "")
            require(compact.length == 16 && compact.all { it in ALPHABET }) { "连接码应为 16 位字母或数字" }
            return compact
        }
        fun displayCode(code: String): String = normalizeCode(code).chunked(4).joinToString("-")
        private fun b64(bytes: ByteArray) = Base64.getEncoder().encodeToString(bytes)
        private fun unb64(text: String) = Base64.getDecoder().decode(text)
    }
}
