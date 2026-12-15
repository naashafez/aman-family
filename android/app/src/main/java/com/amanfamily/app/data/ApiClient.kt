package com.amanfamily.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Error from the API. [code] is the server's machine-readable detail, or "network". */
class ApiException(val status: Int, val code: String) : Exception(code)

class ApiClient(
    baseUrl: String,
    private val tokenProvider: () -> String?,
    private val onUnauthorized: () -> Unit = {},
    client: OkHttpClient? = null,
) {
    private val base = baseUrl.trimEnd('/').toHttpUrl()
    private val http = client ?: OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .followRedirects(false)
        .build()
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    suspend fun raw(method: String, path: String, body: String? = null, auth: Boolean = true): String =
        withContext(Dispatchers.IO) {
            val url = base.newBuilder().encodedPath(base.encodedPath.trimEnd('/') + path.substringBefore('?'))
                .apply { path.substringAfter('?', "").takeIf { it.isNotEmpty() }?.let { encodedQuery(it) } }
                .build()
            val reqBody = when {
                body != null -> body.toRequestBody(jsonType)
                method == "POST" || method == "PUT" || method == "PATCH" -> "{}".toRequestBody(jsonType)
                else -> null
            }
            val builder = Request.Builder().url(url).method(method, reqBody).header("Accept", "application/json")
            if (auth) tokenProvider()?.let { builder.header("Authorization", "Bearer $it") }
            try {
                http.newCall(builder.build()).execute().use { resp ->
                    val text = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        val code = runCatching {
                            AmanJson.parseToJsonElement(text).let { (it as JsonObject)["detail"]!!.jsonPrimitive.content }
                        }.getOrDefault("http_${resp.code}")
                        if (resp.code == 401 && auth) onUnauthorized()
                        throw ApiException(resp.code, code)
                    }
                    text
                }
            } catch (e: IOException) {
                throw ApiException(0, "network")
            }
        }

    /** Long transfers (encrypted chat attachments): generous timeouts, raw bytes both ways. */
    private val bulk by lazy {
        http.newBuilder().writeTimeout(5, TimeUnit.MINUTES).readTimeout(5, TimeUnit.MINUTES).build()
    }

    suspend fun upload(path: String, bytes: ByteArray): String = transfer(path, bytes).decodeToString()

    suspend fun download(path: String): ByteArray = transfer(path, null)

    /** PUT raw bytes (a picture) and return the JSON answer. */
    suspend fun putBytes(path: String, bytes: ByteArray, mime: String): String = transfer(path, bytes, "PUT", mime).decodeToString()

    private suspend fun transfer(path: String, bytes: ByteArray?, method: String = "POST",
                                 mime: String = "application/octet-stream"): ByteArray = withContext(Dispatchers.IO) {
        val url = base.newBuilder().encodedPath(base.encodedPath.trimEnd('/') + path.substringBefore('?'))
            .apply { path.substringAfter('?', "").takeIf { it.isNotEmpty() }?.let { encodedQuery(it) } }
            .build()
        val b = Request.Builder().url(url)
        if (bytes != null) b.method(method, bytes.toRequestBody(mime.toMediaType()))
        tokenProvider()?.let { b.header("Authorization", "Bearer $it") }
        try {
            bulk.newCall(b.build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val text = resp.body?.string().orEmpty()
                    val code = runCatching {
                        AmanJson.parseToJsonElement(text).let { (it as JsonObject)["detail"]!!.jsonPrimitive.content }
                    }.getOrDefault("http_${resp.code}")
                    if (resp.code == 401) onUnauthorized()
                    throw ApiException(resp.code, code)
                }
                resp.body?.bytes() ?: ByteArray(0)
            }
        } catch (e: IOException) {
            throw ApiException(0, "network")
        }
    }

    suspend inline fun <reified T> get(path: String): T = AmanJson.decodeFromString(raw("GET", path))
    suspend inline fun <reified T> post(path: String, body: Any? = null, auth: Boolean = true): T =
        AmanJson.decodeFromString(raw("POST", path, encode(body), auth))
    suspend inline fun <reified T> put(path: String, body: Any?): T = AmanJson.decodeFromString(raw("PUT", path, encode(body)))
    suspend fun send(method: String, path: String, body: Any? = null) { raw(method, path, encode(body)) }

    @PublishedApi
    internal fun encode(body: Any?): String? = when (body) {
        null -> null
        is String -> body
        is Map<*, *> -> AmanJson.encodeToString(JsonObject(body.entries.associate { (k, v) -> k as String to toJson(v) }))
        else -> encodeSerializable(body)
    }

    private fun toJson(v: Any?): kotlinx.serialization.json.JsonElement = when (v) {
        null -> kotlinx.serialization.json.JsonNull
        is Number -> kotlinx.serialization.json.JsonPrimitive(v)
        is Boolean -> kotlinx.serialization.json.JsonPrimitive(v)
        is String -> kotlinx.serialization.json.JsonPrimitive(v)
        else -> AmanJson.parseToJsonElement(encodeSerializable(v))
    }

    private fun encodeSerializable(v: Any): String = when (v) {
        is Policy -> AmanJson.encodeToString(v)
        is DeviceHealth -> AmanJson.encodeToString(v)
        is UsageUpload -> AmanJson.encodeToString(v)
        is AppsUpload -> AmanJson.encodeToString(v)
        else -> throw IllegalArgumentException("Unsupported body: ${v::class}")
    }
}

@kotlinx.serialization.Serializable
data class UsageUpload(
    val day: String,
    @kotlinx.serialization.SerialName("total_minutes") val totalMinutes: Int,
    val apps: List<AppUsage>,
    @kotlinx.serialization.SerialName("blocked_attempts") val blockedAttempts: Int,
)

@kotlinx.serialization.Serializable
data class AppsUpload(val apps: List<InstalledApp>)
