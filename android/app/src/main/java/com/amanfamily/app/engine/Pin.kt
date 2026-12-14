package com.amanfamily.app.engine

import java.security.MessageDigest
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** Verifies the guardian PIN against the server's "pbkdf2_sha256$iter$salt$hash" format, offline. */
object Pin {
    fun verify(stored: String?, pin: String): Boolean {
        if (stored.isNullOrBlank() || pin.isEmpty()) return false
        val parts = stored.split('$')
        if (parts.size != 4 || parts[0] != "pbkdf2_sha256") return false
        val iterations = parts[1].toIntOrNull() ?: return false
        if (iterations !in 1_000..2_000_000) return false
        val salt = hex(parts[2]) ?: return false
        val expected = hex(parts[3]) ?: return false
        val spec = PBEKeySpec(pin.toCharArray(), salt, iterations, expected.size * 8)
        val actual = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return MessageDigest.isEqual(actual, expected)
    }

    private fun hex(s: String): ByteArray? {
        if (s.length % 2 != 0) return null
        return runCatching { ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() } }.getOrNull()
    }
}
