package com.amanfamily.app.chat

import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * End-to-end encryption for family chat, scheme v1 (identical to server/tools/chat_crypto.py and the web
 * dashboard): P-256 ECDH with a one-time sender key, HKDF-SHA256 to wrap a random AES-256-GCM message key
 * for each recipient app, and the conversation as associated data. Pure JVM code, so it is unit-tested.
 */
object ChatCrypto {
    private const val V = "aman-chat-v1"
    private val rnd = SecureRandom()
    private val enc: Base64.Encoder = Base64.getEncoder()
    private val dec: Base64.Decoder = Base64.getDecoder()

    class Sealed(val eph: String, val iv: String, val body: String, val keys: Map<String, String>)

    fun b64(b: ByteArray): String = enc.encodeToString(b)
    fun unb64(s: String): ByteArray = dec.decode(s)
    fun random(n: Int) = ByteArray(n).also(rnd::nextBytes)

    fun newKeyPair(): KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1"), rnd) }.generateKeyPair()

    fun publicB64(k: PublicKey): String = b64(k.encoded)  // X.509 SubjectPublicKeyInfo

    fun loadPublic(b64: String): PublicKey = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(unb64(b64)))

    private fun hkdf(ikm: ByteArray, info: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(ByteArray(32), "HmacSHA256"))
        val prk = mac.doFinal(ikm)
        mac.init(SecretKeySpec(prk, "HmacSHA256"))
        mac.update(info)
        mac.update(1)
        return mac.doFinal().copyOf(32)
    }

    private fun wrapKey(priv: PrivateKey, pub: PublicKey, keyId: String): ByteArray {
        val ka = KeyAgreement.getInstance("ECDH")
        ka.init(priv)
        ka.doPhase(pub, true)
        return hkdf(ka.generateSecret(), "$V wrap|$keyId".toByteArray())
    }

    private fun gcm(mode: Int, key: ByteArray, iv: ByteArray, data: ByteArray, aad: ByteArray? = null): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        aad?.let(c::updateAAD)
        return c.doFinal(data)
    }

    /** recipients: key id to base64 public key. */
    fun encrypt(conv: String, payloadJson: String, recipients: Map<String, String>): Sealed {
        val k = random(32)
        val iv = random(12)
        val body = gcm(Cipher.ENCRYPT_MODE, k, iv, payloadJson.toByteArray(), "$V|$conv".toByteArray())
        val eph = newKeyPair()
        val keys = recipients.mapValues { (id, pub) ->
            val wiv = random(12)
            b64(wiv + gcm(Cipher.ENCRYPT_MODE, wrapKey(eph.private, loadPublic(pub), id), wiv, k))
        }
        return Sealed(publicB64(eph.public), b64(iv), b64(body), keys)
    }

    fun decrypt(conv: String, eph: String, iv: String, body: String, wrapped: String, myKey: PrivateKey, myKeyId: String): String {
        val w = unb64(wrapped)
        val k = gcm(Cipher.DECRYPT_MODE, wrapKey(myKey, loadPublic(eph), myKeyId), w.copyOfRange(0, 12), w.copyOfRange(12, w.size))
        return String(gcm(Cipher.DECRYPT_MODE, k, unb64(iv), unb64(body), "$V|$conv".toByteArray()))
    }

    /** Returns (bytes to upload, base64 key that travels inside the encrypted message). */
    fun encryptFile(data: ByteArray): Pair<ByteArray, String> {
        val f = random(32)
        val iv = random(12)
        return (iv + gcm(Cipher.ENCRYPT_MODE, f, iv, data)) to b64(f)
    }

    fun decryptFile(stored: ByteArray, key: String): ByteArray =
        gcm(Cipher.DECRYPT_MODE, unb64(key), stored.copyOfRange(0, 12), stored.copyOfRange(12, stored.size))
}
