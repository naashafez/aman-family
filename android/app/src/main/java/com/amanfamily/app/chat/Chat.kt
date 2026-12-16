package com.amanfamily.app.chat

import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.update
import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import android.util.LruCache
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.content.edit
import com.amanfamily.app.AmanApp
import com.amanfamily.app.MainActivity
import com.amanfamily.app.R
import com.amanfamily.app.data.AmanJson
import com.amanfamily.app.data.ApiClient
import com.amanfamily.app.data.ApiException
import com.amanfamily.app.data.Role
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URLEncoder
import java.security.KeyFactory
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.spec.PKCS8EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

// ------------------------------------------------------------------ wire --
@Serializable data class ChatHeader(val v: Int = 1, val eph: String, val iv: String)

@Serializable
data class ChatMsg(
    val id: String,
    val conv: String,
    val seq: Long,
    val created: Long,
    val sender: String,
    @SerialName("sender_name") val senderName: String = "",
    val deleted: Boolean = false,
    val header: ChatHeader? = null,
    val body: String? = null,
    val key: String? = null,
    val files: List<String> = emptyList(),
)

@Serializable
data class ChatFileRef(val id: String, val key: String, val name: String = "", val mime: String = "application/octet-stream", val size: Long = 0)

@Serializable data class ChatPayload(val text: String = "", val files: List<ChatFileRef> = emptyList())

@Serializable
data class ChatConv(
    val id: String,
    val title: String = "",
    val photo: Int = 0,
    val avatar: String = "",
    @SerialName("last_seq") val lastSeq: Long = 0,
    @SerialName("last_at") val lastAt: Long = 0,
    @SerialName("last_sender") val lastSender: String = "",
    val unread: Int = 0,
)

@Serializable data class ChatConvs(val conversations: List<ChatConv>, val me: String)
@Serializable data class ChatRecipient(@SerialName("key_id") val keyId: String, val member: String, @SerialName("public_key") val publicKey: String)
@Serializable private data class Recipients(val keys: List<ChatRecipient>)
@Serializable private data class Messages(val messages: List<ChatMsg>, val receipts: List<Receipt>? = null)
/** How far one member of a conversation has received and read it (message ticks). */
@Serializable data class Receipt(val member: String, val name: String = "", val delivered: Long = 0, val read: Long = 0)
@Serializable private data class Receipts(val receipts: List<Receipt>)

/** A reminder a parent wrote to be sent later (kept encrypted on the server until then). */
@Serializable data class ScheduledMsg(
    val id: String, val conv: String, @SerialName("send_at") val sendAt: Long, val created: Long = 0,
    val sender: String = "", val header: ChatHeader? = null, val body: String? = null, val key: String? = null,
) { fun asMsg() = ChatMsg(id, conv, 0, created, sender, header = header, body = body, key = key) }
@Serializable private data class ScheduledList(val scheduled: List<ScheduledMsg>)
@Serializable private data class ScheduleIn(@SerialName("send_at") val sendAt: Long, val message: SendIn)

/** One tick: sent; two: every other member's app has it; two green: everyone read it. */
enum class Tick { SENT, DELIVERED, READ }

fun tickOf(seq: Long, sender: String, receipts: List<Receipt>): Tick {
    val others = receipts.filter { it.member != sender }
    return when {
        others.isEmpty() -> Tick.SENT
        others.all { it.read >= seq } -> Tick.READ
        others.all { it.delivered >= seq } -> Tick.DELIVERED
        else -> Tick.SENT
    }
}
@Serializable private data class KeyId(@SerialName("key_id") val keyId: String)
@Serializable private data class Uploaded(val id: String)
@Serializable private data class KeyIn(@SerialName("public_key") val publicKey: String)
@Serializable private data class ReadIn(val conv: String, val seq: Long)
@Serializable
private data class SendIn(val conv: String, val header: ChatHeader, val body: String, val keys: Map<String, String>, val files: List<String>)

/** A decrypted message as the UI shows it. */
data class Opened(val state: State, val text: String = "", val files: List<ChatFileRef> = emptyList()) {
    enum class State { OK, DELETED, UNREADABLE, BROKEN }
}

data class Notice(val conv: String, val seq: Long, val from: String, val sender: String, val deleted: String?)

/**
 * Family chat on this phone: the app's key pair (the private key is kept encrypted by the Android
 * Keystore and never leaves the phone), the API calls, decryption with caching, attachments, live notices.
 */
object Chat {
    private const val TAG = "AmanChat"
    const val CHANNEL = "messages"
    const val EXTRA_CONV = "open_chat"
    const val MAX_FILE = 50L * 1024 * 1024 - 64
    private const val STORE_ALIAS = "aman_chat_store"

    private lateinit var app: AmanApp
    private val keyLock = Mutex()
    private var priv: PrivateKey? = null
    private val opened = LruCache<String, Opened>(500)
    private val fileCache = object : LruCache<String, ByteArray>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ByteArray) = value.size
    }

    @Volatile var activeConv: String? = null
    @Volatile var me: String = ""
        private set
    private val _notices = MutableSharedFlow<Notice>(extraBufferCapacity = 32)
    val notices: SharedFlow<Notice> = _notices
    private val _receipts = MutableStateFlow<Map<String, List<Receipt>>>(emptyMap())
    val receipts: StateFlow<Map<String, List<Receipt>>> = _receipts
    private val _unread = MutableStateFlow(0)
    val unread: StateFlow<Int> = _unread

    fun init(context: Context) {
        if (!::app.isInitialized) app = AmanApp.get(context)
    }

    private fun sp() = app.getSharedPreferences("aman_chat", Context.MODE_PRIVATE)

    private fun api(): ApiClient = if (app.prefs.role == Role.CHILD) app.deviceApi.client else app.parentApi.client

    private fun token(): String = (if (app.prefs.role == Role.CHILD) app.prefs.deviceToken else app.prefs.parentToken).orEmpty()

    private fun q(s: String) = URLEncoder.encode(s, "UTF-8")

    // ------------------------------------------------------------ keys
    private fun storeKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(STORE_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(KeyGenParameterSpec.Builder(STORE_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build())
        return gen.generateKey()
    }

    private fun seal(plain: ByteArray): String = runCatching {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, storeKey()) }
        "ks:" + ChatCrypto.b64(c.iv + c.doFinal(plain))
    }.getOrElse { Log.w(TAG, "keystore unavailable", it); "raw:" + ChatCrypto.b64(plain) }

    private fun unseal(s: String): ByteArray = when {
        s.startsWith("ks:") -> ChatCrypto.unb64(s.substring(3)).let { b ->
            Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, storeKey(), GCMParameterSpec(128, b, 0, 12)) }
                .doFinal(b, 12, b.size - 12)
        }
        else -> ChatCrypto.unb64(s.substringAfter(':'))
    }

    private fun tokenTag() = ChatCrypto.b64(MessageDigest.getInstance("SHA-256").digest(token().toByteArray())).take(16)

    /** This phone's key, published for the current login or pairing. Returns its key id. */
    suspend fun ensureKey(): String = keyLock.withLock {
        withContext(Dispatchers.IO) {
            val sp = sp()
            if (priv == null) {
                val stored = sp.getString("priv", null)
                val loaded = stored?.let { s ->
                    runCatching { KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(unseal(s))) }.getOrNull()
                }
                if (loaded != null && sp.getString("pub", null) != null) priv = loaded else {
                    val kp = ChatCrypto.newKeyPair()
                    sp.edit { putString("priv", seal(kp.private.encoded)); putString("pub", ChatCrypto.publicB64(kp.public)); remove("key_id") }
                    priv = kp.private
                }
            }
            val tag = tokenTag()
            sp.getString("key_id", null)?.takeIf { sp.getString("key_tag", null) == tag }?.let { return@withContext it }
            val id = AmanJson.decodeFromString<KeyId>(api().raw("PUT", "/v1/chat/key",
                AmanJson.encodeToString(KeyIn(sp.getString("pub", null)!!)))).keyId
            sp.edit { putString("key_id", id); putString("key_tag", tag) }
            id
        }
    }

    /** Forget everything on sign-out or unpairing: keys, cached messages and decrypted files. */
    fun reset(context: Context) {
        init(context)
        sp().edit { clear() }
        priv = null
        opened.evictAll(); fileCache.evictAll()
        File(context.cacheDir, "chat").deleteRecursively()
        _unread.value = 0
    }

    // ------------------------------------------------------------ API
    suspend fun conversations(): ChatConvs {
        val r = AmanJson.decodeFromString<ChatConvs>(api().raw("GET", "/v1/chat/conversations"))
        me = r.me
        _unread.value = r.conversations.sumOf { it.unread }
        return r
    }

    suspend fun refreshUnread() { runCatching { conversations() } }

    suspend fun messages(conv: String, after: Long = 0, before: Long = 0): List<ChatMsg> {
        val extra = if (after > 0) "&after=$after" else if (before > 0) "&before=$before" else ""
        val r = AmanJson.decodeFromString<Messages>(api().raw("GET", "/v1/chat/messages?conv=${q(conv)}$extra"))
        r.receipts?.let { rec -> _receipts.update { it + (conv to rec) } }
        return r.messages
    }

    suspend fun loadReceipts(conv: String) {
        runCatching {
            val rec = AmanJson.decodeFromString<Receipts>(api().raw("GET", "/v1/chat/receipts?conv=${q(conv)}")).receipts
            _receipts.update { it + (conv to rec) }
        }
    }

    /** The hub says someone received or read messages in [conv]. */
    fun onReceipt(conv: String) {
        if (::app.isInitialized && activeConv == conv) app.scope.launch { loadReceipts(conv) }
    }

    suspend fun open(m: ChatMsg): Opened {
        opened.get(m.id)?.let { if (!m.deleted) return it }
        val o = when {
            m.deleted -> Opened(Opened.State.DELETED)
            m.key == null || m.header == null || m.body == null -> Opened(Opened.State.UNREADABLE)
            else -> runCatching {
                val keyId = ensureKey()
                val json = withContext(Dispatchers.Default) {
                    ChatCrypto.decrypt(m.conv, m.header.eph, m.header.iv, m.body, m.key, priv!!, keyId)
                }
                val p = AmanJson.decodeFromString<ChatPayload>(json)
                Opened(Opened.State.OK, p.text, p.files)
            }.getOrElse { Log.w(TAG, "cannot open ${m.id}", it); Opened(Opened.State.BROKEN) }
        }
        opened.put(m.id, o)
        return o
    }

    suspend fun markRead(conv: String, seq: Long) {
        runCatching { api().raw("POST", "/v1/chat/read", AmanJson.encodeToString(ReadIn(conv, seq))) }
        refreshUnread()
    }

    suspend fun delete(id: String) {
        api().raw("DELETE", "/v1/chat/messages/$id")
        opened.remove(id)
    }

    class Outgoing(val uri: Uri, val name: String, val mime: String, val size: Long)

    fun describe(context: Context, uri: Uri): Outgoing {
        var name = "file"
        var size = -1L
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                c.getString(0)?.let { name = it }
                if (!c.isNull(1)) size = c.getLong(1)
            }
        }
        val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
        return Outgoing(uri, name.take(200), mime, size)
    }

    /** Large photos are resized (orientation kept) so they travel quickly; everything else is sent as is. */
    private fun prepare(context: Context, o: Outgoing): Triple<ByteArray, String, String> {
        val big = o.size < 0 || o.size > 1_500_000
        if (Build.VERSION.SDK_INT >= 28 && big && o.mime.startsWith("image/") && o.mime != "image/gif") {
            runCatching {
                val bmp = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, o.uri)) { d, info, _ ->
                    val s = info.size
                    val scale = 2048f / maxOf(s.width, s.height)
                    if (scale < 1f) d.setTargetSize((s.width * scale).toInt(), (s.height * scale).toInt())
                    d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
                val out = ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.JPEG, 85, out)
                return Triple(out.toByteArray(), o.name.substringBeforeLast('.') + ".jpg", "image/jpeg")
            }
        }
        val bytes = context.contentResolver.openInputStream(o.uri)!!.use { it.readBytes() }
        return Triple(bytes, o.name, o.mime)
    }

    /** Reminders waiting to be sent in [conv] (parents only), with their text. */
    suspend fun scheduled(conv: String): List<Pair<ScheduledMsg, Opened>> {
        val list = AmanJson.decodeFromString<ScheduledList>(api().raw("GET", "/v1/chat/scheduled?conv=${q(conv)}")).scheduled
        return list.map { it to open(it.asMsg()) }
    }

    /** Encrypts [text] now for everyone in [conv]; the server sends it at [atEpochSec]. */
    suspend fun schedule(conv: String, text: String, atEpochSec: Long) = withContext(Dispatchers.IO) {
        ensureKey()
        val payload = AmanJson.encodeToString(ChatPayload(text, emptyList()))
        suspend fun attempt() {
            val rec = AmanJson.decodeFromString<Recipients>(api().raw("GET", "/v1/chat/recipients?conv=${q(conv)}")).keys
            val sealed = ChatCrypto.encrypt(conv, payload, rec.associate { it.keyId to it.publicKey })
            api().raw("POST", "/v1/chat/scheduled", AmanJson.encodeToString(ScheduleIn(atEpochSec,
                SendIn(conv, ChatHeader(1, sealed.eph, sealed.iv), sealed.body, sealed.keys, emptyList()))))
        }
        try { attempt() } catch (e: ApiException) {
            if (e.code != "no_key") throw e
            sp().edit { remove("key_id") }; ensureKey(); attempt()
        }
    }

    suspend fun unschedule(id: String) { api().raw("DELETE", "/v1/chat/scheduled/$id") }

    /** Encrypts and sends a message with optional attachments. */
    suspend fun send(context: Context, conv: String, text: String, attachments: List<Outgoing>): ChatMsg = withContext(Dispatchers.IO) {
        val keyId = ensureKey()
        val refs = attachments.map { o ->
            if (o.size > MAX_FILE) throw ApiException(413, "too_large")
            val (bytes, name, mime) = prepare(context, o)
            if (bytes.size > MAX_FILE) throw ApiException(413, "too_large")
            val (stored, fkey) = ChatCrypto.encryptFile(bytes)
            val id = AmanJson.decodeFromString<Uploaded>(api().upload("/v1/chat/files?conv=${q(conv)}", stored)).id
            fileCache.put(id, bytes)
            ChatFileRef(id, fkey, name, mime, bytes.size.toLong())
        }
        val payload = AmanJson.encodeToString(ChatPayload(text, refs))
        suspend fun attempt(): ChatMsg {
            val rec = AmanJson.decodeFromString<Recipients>(api().raw("GET", "/v1/chat/recipients?conv=${q(conv)}")).keys
            val sealed = ChatCrypto.encrypt(conv, payload, rec.associate { it.keyId to it.publicKey })
            return AmanJson.decodeFromString(api().raw("POST", "/v1/chat/messages", AmanJson.encodeToString(
                SendIn(conv, ChatHeader(1, sealed.eph, sealed.iv), sealed.body, sealed.keys, refs.map { it.id }))))
        }
        val m = try { attempt() } catch (e: ApiException) {
            if (e.code != "no_key") throw e
            sp().edit { remove("key_id") }; ensureKey(); attempt()
        }
        opened.put(m.id, Opened(Opened.State.OK, text, refs))
        if (keyId.isEmpty()) Log.w(TAG, "no key id")
        m
    }

    /** Encrypts any JSON for the apps that may read conversation [recipientsConv] ("child:<id>"), bound to [aad]
     *  (e.g. "loc:<id>"). Used for locations and safe places. */
    suspend fun encryptFor(aad: String, json: String, recipientsConv: String): Triple<ChatHeader, String, Map<String, String>> =
        withContext(Dispatchers.IO) {
            ensureKey()
            val rec = AmanJson.decodeFromString<Recipients>(api().raw("GET", "/v1/chat/recipients?conv=${q(recipientsConv)}")).keys
            val sealed = ChatCrypto.encrypt(aad, json, rec.associate { it.keyId to it.publicKey })
            Triple(ChatHeader(1, sealed.eph, sealed.iv), sealed.body, sealed.keys)
        }

    /** The JSON inside something sealed by [encryptFor], or null if it was not encrypted for this app. */
    suspend fun decryptWith(aad: String, header: ChatHeader?, body: String?, key: String?): String? {
        if (header == null || body == null || key == null) return null
        return runCatching {
            val keyId = ensureKey()
            withContext(Dispatchers.Default) { ChatCrypto.decrypt(aad, header.eph, header.iv, body, key, priv!!, keyId) }
        }.getOrNull()
    }

    suspend fun fileBytes(ref: ChatFileRef): ByteArray {
        fileCache.get(ref.id)?.let { return it }
        val plain = withContext(Dispatchers.IO) { ChatCrypto.decryptFile(api().download("/v1/chat/files/${ref.id}"), ref.key) }
        if (plain.size <= 8 * 1024 * 1024) fileCache.put(ref.id, plain)
        return plain
    }

    /** Decrypts an attachment into the app's private cache and returns a temporary link for a viewer app. */
    suspend fun shareUri(context: Context, ref: ChatFileRef): Uri = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "chat/${ref.id}").apply { mkdirs() }
        val safe = ref.name.replace(Regex("[^\\p{L}\\p{N}._ -]"), "_").ifBlank { "file" }
        val f = File(dir, safe)
        if (!f.exists() || f.length() != ref.size) f.writeBytes(fileBytes(ref))
        FileProvider.getUriForFile(context, context.packageName + ".files", f)
    }

    // ------------------------------------------------------------ live notices
    fun createChannel(context: Context) {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.channel_messages), NotificationManager.IMPORTANCE_HIGH))
    }

    /** From the hub ({t:"chat"}) or a push message. */
    fun onNotice(context: Context, n: Notice) {
        init(context)
        _notices.tryEmit(n)
        if (n.deleted != null || n.sender == me || (me.isEmpty() && n.sender.isEmpty())) return
        // Tell the sender this phone has the message (their second tick), even before it is opened.
        if (activeConv != n.conv) app.scope.launch {
            runCatching {
                if (n.seq > 0) api().raw("POST", "/v1/chat/delivered", AmanJson.encodeToString(ReadIn(n.conv, n.seq)))
                else messages(n.conv)  // a push carries no number: fetching marks the newest as received
            }
        }
        if (activeConv == n.conv) return
        _unread.value = _unread.value + 1
        notify(context, n)
    }

    private fun notify(context: Context, n: Notice) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val open = Intent(context, MainActivity::class.java).putExtra(EXTRA_CONV, n.conv)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pi = PendingIntent.getActivity(context, n.conv.hashCode(), open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        // Content stays private: the notification names the sender only, never the message.
        val text = if (n.from.isNotBlank()) context.getString(R.string.chat_new_from, n.from) else context.getString(R.string.chat_new)
        val note = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle(context.getString(R.string.chat_title))
            .setContentText(text)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setContentIntent(pi)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(n.conv.hashCode(), note) }
    }

    fun cancelNotification(context: Context, conv: String) {
        NotificationManagerCompat.from(context).cancel(conv.hashCode())
    }
}
