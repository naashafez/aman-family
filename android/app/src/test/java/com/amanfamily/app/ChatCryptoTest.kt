package com.amanfamily.app

import com.amanfamily.app.chat.ChatCrypto
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.security.KeyFactory
import java.security.spec.PKCS8EncodedKeySpec

/** The phone must read what the web dashboard and the server's reference implementation write, and back. */
class ChatCryptoTest {
    // Made with server/tools/chat_crypto.py (the reference implementation).
    private val priv = "MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQgnf1gYXfNHuaEmc/dijXCGF6pEqdRm8n89vAOr5gICQChRANCAARNj4/g6fNVVUK6B4GWCsPeavLExhwGg/CjM8IuZ+rZc5j2mpzbEJFUUU7i/kWivTv/KuRzMthphhvmUpJIbQ13"
    private val conv = "child:00000000-0000-0000-0000-000000000001"
    private val eph = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEvV33b0Fy3o/gg7f3XWWWITTJetYYymj9sgDfnzm7YYynQecwL3c3G1NyC0B8splXTk0uua0NCnBH06OII0Mn4Q=="
    private val iv = "R+5qs7uAV79Cy1b3"
    private val body = "h3q7W0HEgAABj1S67wfyx5e7eoU4KTf362XSjcD0/SjttC0+YYQjpq7vMvI9g8dK9OvnI+SQZhrInSiM54gCwFvoV8wp3cgDhMCroA7yNOe/6UiAtGnF/E6jJwpN7Xcwebyc19dDJM1EUwDHKA=="
    private val wrapped = "jzZPkSdJlcfUSOUhW86wQcf0eOnk/8FmxQ6Z6Oi868uTISIRVBEzQt5Wb5u0Q/GZwz6yj2fMJ2fZbq27"
    private val file = "75tyE6vEMxmpBwKLrD5F6V2DyFFpWOL165b0LRXrwEwQy9UpsxI="
    private val fileKey = "+pgidZKHdaVPuyMoV+nOZKnDkGsLKqAG4l4ecBafNAs="

    private fun key() = KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(ChatCrypto.unb64(priv)))

    @Test fun readsAMessageFromTheReferenceImplementation() {
        val json = ChatCrypto.decrypt(conv, eph, iv, body, wrapped, key(), "kid-1")
        assertEquals("مرحبا يوسف 👋", Json.parseToJsonElement(json).jsonObject["text"]!!.jsonPrimitive.content)
        assertEquals("hello file", String(ChatCrypto.decryptFile(ChatCrypto.unb64(file), fileKey)))
    }

    @Test fun aMessageCannotBeMovedToAnotherConversationOrOpenedWithAnotherKeyId() {
        assertThrows(Exception::class.java) { ChatCrypto.decrypt("family", eph, iv, body, wrapped, key(), "kid-1") }
        assertThrows(Exception::class.java) { ChatCrypto.decrypt(conv, eph, iv, body, wrapped, key(), "kid-2") }
    }

    @Test fun roundTripForSeveralRecipients() {
        val a = ChatCrypto.newKeyPair()
        val b = ChatCrypto.newKeyPair()
        val s = ChatCrypto.encrypt("family", """{"text":"hi"}""",
            mapOf("a" to ChatCrypto.publicB64(a.public), "b" to ChatCrypto.publicB64(b.public)))
        assertEquals("""{"text":"hi"}""", ChatCrypto.decrypt("family", s.eph, s.iv, s.body, s.keys["a"]!!, a.private, "a"))
        assertEquals("""{"text":"hi"}""", ChatCrypto.decrypt("family", s.eph, s.iv, s.body, s.keys["b"]!!, b.private, "b"))
        val (stored, k) = ChatCrypto.encryptFile(ByteArray(100_000) { it.toByte() })
        assertEquals(100_000, ChatCrypto.decryptFile(stored, k).size)
    }
}
