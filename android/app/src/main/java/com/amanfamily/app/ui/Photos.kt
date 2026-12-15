package com.amanfamily.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.amanfamily.app.AmanApp
import com.amanfamily.app.data.ChildSummary
import com.amanfamily.app.data.Role
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

/** Children's profile photos: fetched once per version and kept on the phone. */
object Photos {
    private val memory = HashMap<String, ImageBitmap>()

    private fun dir(c: Context) = File(c.filesDir, "photos").apply { mkdirs() }
    private fun file(c: Context, id: String, v: Int) = File(dir(c), "${id}_$v.img")

    suspend fun load(c: Context, childId: String, version: Int): ImageBitmap? {
        if (version <= 0) return null
        val key = "${childId}_$version"
        memory[key]?.let { return it }
        return withContext(Dispatchers.IO) {
            val app = AmanApp.get(c)
            val f = file(c, childId, version)
            val bytes = if (f.exists()) f.readBytes() else try {
                val api = if (app.prefs.role == Role.CHILD) app.deviceApi.client else app.parentApi.client
                api.download("/v1/children/$childId/photo").also { b ->
                    dir(c).listFiles { x -> x.name.startsWith(childId + "_") }?.forEach { it.delete() }
                    f.writeBytes(b)
                }
            } catch (e: Exception) { return@withContext null }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()?.also { memory[key] = it }
        }
    }

    /** A square, small JPEG of the picked image (no location or camera details are kept). */
    suspend fun prepare(c: Context, uri: Uri): ByteArray? = withContext(Dispatchers.IO) {
        try {
            val src: Bitmap = if (Build.VERSION.SDK_INT >= 28) {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.contentResolver, uri)) { d, info, _ ->
                    val s = info.size; val scale = 1024f / maxOf(s.width, s.height)
                    if (scale < 1f) d.setTargetSize((s.width * scale).toInt(), (s.height * scale).toInt())
                    d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            } else c.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it) }
            val side = minOf(src.width, src.height)
            val sq = Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)
            val out = Bitmap.createScaledBitmap(sq, 512, 512, true)
            ByteArrayOutputStream().use { o -> out.compress(Bitmap.CompressFormat.JPEG, 86, o); o.toByteArray() }
        } catch (e: Exception) { null }
    }

    suspend fun upload(app: AmanApp, childId: String, jpeg: ByteArray): ChildSummary =
        com.amanfamily.app.data.AmanJson.decodeFromString(ChildSummary.serializer(),
            app.parentApi.client.putBytes("/v1/children/$childId/photo", jpeg, "image/jpeg"))

    suspend fun remove(app: AmanApp, childId: String) { app.parentApi.client.raw("DELETE", "/v1/children/$childId/photo") }
}

/** The child's photo when there is one, otherwise the emoji avatar or initial. */
@Composable
fun ChildPhoto(childId: String, photo: Int, name: String, avatar: String, size: Dp = 48.dp, ring: Color? = null) {
    val ctx = LocalContext.current
    var img by remember(childId, photo) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(childId, photo) { img = Photos.load(ctx, childId, photo) }
    val m = Modifier.size(size).let { if (ring != null) it.border(2.dp, ring, CircleShape) else it }
    val bmp = img
    if (bmp == null) Box(m, contentAlignment = Alignment.Center) { Avatar(name, avatar, if (ring != null) size - 4.dp else size) }
    else Box(m.clip(CircleShape).background(Color.White), contentAlignment = Alignment.Center) {
        Image(bmp, name, Modifier.size(if (ring != null) size - 4.dp else size).clip(CircleShape), contentScale = ContentScale.Crop)
    }
}
