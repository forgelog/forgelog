package dev.bishnoi.forgelog.mobile.ui.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Loads the remote exercise pictures (RN `<Image source={{ uri }}>`). Kept behind an interface so
 * tests can run without a network.
 */
interface ExerciseImageLoader {
    /** A picture already decoded for [targetPx], from memory, without suspending, or null. */
    fun cached(url: String, targetPx: Int): ImageBitmap?

    /** Downloads (or reads from the disk cache) and decodes [url] at about [targetPx] pixels wide; null on failure. */
    suspend fun load(url: String, targetPx: Int): ImageBitmap?
}

/** Used by tests and previews: never shows a picture. */
object NoExerciseImages : ExerciseImageLoader {
    override fun cached(url: String, targetPx: Int): ImageBitmap? = null

    override suspend fun load(url: String, targetPx: Int): ImageBitmap? = null
}

val LocalExerciseImageLoader = staticCompositionLocalOf<ExerciseImageLoader?> { null }

private const val MEMORY_CACHE_BYTES = 24 * 1024 * 1024
private const val MAX_PARALLEL_DOWNLOADS = 4
private const val CONNECT_TIMEOUT_MS = 10_000
private const val READ_TIMEOUT_MS = 15_000

/** Network + disk + memory cache loader. Decoding and I/O run on [Dispatchers.IO], never on the main thread. */
private class NetworkExerciseImageLoader(context: Context) : ExerciseImageLoader {
    private val directory = File(context.cacheDir, "exercise-images").apply { mkdirs() }
    private val downloads = Semaphore(MAX_PARALLEL_DOWNLOADS)
    private val memory = object : LruCache<String, Bitmap>(MEMORY_CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    override fun cached(url: String, targetPx: Int): ImageBitmap? = memory.get(memoryKey(url, targetPx))?.asImageBitmap()

    override suspend fun load(url: String, targetPx: Int): ImageBitmap? {
        cached(url, targetPx)?.let { return it }
        return withContext(Dispatchers.IO) {
            try {
                val bytes = readBytes(url) ?: return@withContext null
                ensureActive()
                val bitmap = decode(bytes, targetPx)
                if (bitmap == null) {
                    // Not an image (e.g. a Wi-Fi login page): forget it, so the next load downloads again.
                    fileFor(url).delete()
                    return@withContext null
                }
                memory.put(memoryKey(url, targetPx), bitmap)
                bitmap.asImageBitmap()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
    }

    /** The size is part of the key, so a list thumbnail is never shown enlarged on the detail screen. */
    private fun memoryKey(url: String, targetPx: Int) = "$targetPx|$url"

    private fun fileFor(url: String) = File(directory, sha256(url))

    private suspend fun readBytes(url: String): ByteArray? {
        val file = fileFor(url)
        if (file.isFile) {
            try {
                return file.readBytes()
            } catch (_: Exception) {
                file.delete()
            }
        }
        return downloads.withPermit {
            currentCoroutineContext().ensureActive()
            val connection = URL(url).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = CONNECT_TIMEOUT_MS
                connection.readTimeout = READ_TIMEOUT_MS
                if (connection.responseCode != HttpURLConnection.HTTP_OK) return@withPermit null
                val bytes = connection.inputStream.use { it.readBytes() }
                val temp = File(directory, "${file.name}.tmp")
                temp.writeBytes(bytes)
                if (!temp.renameTo(file)) temp.delete()
                bytes
            } finally {
                connection.disconnect()
            }
        }
    }

    private fun decode(bytes: ByteArray, targetPx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= targetPx) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }
}

@Volatile
private var sharedLoader: ExerciseImageLoader? = null

private fun sharedLoader(context: Context): ExerciseImageLoader =
    sharedLoader ?: synchronized(NetworkExerciseImageLoader::class.java) {
        sharedLoader ?: NetworkExerciseImageLoader(context.applicationContext).also { sharedLoader = it }
    }

/**
 * A remote picture clipped to [shape]. While loading (or if loading fails) only the optional
 * [placeholder] colour shows, like an RN `Image` with a background.
 */
@Composable
internal fun ExerciseImage(
    url: String,
    targetPx: Int,
    shape: Shape,
    modifier: Modifier = Modifier,
    placeholder: Color = Color.Transparent,
) {
    val context = LocalContext.current
    val loader = LocalExerciseImageLoader.current ?: remember(context) { sharedLoader(context) }
    var bitmap by remember(url, targetPx) { mutableStateOf(loader.cached(url, targetPx)) }
    LaunchedEffect(url, targetPx, loader) {
        if (bitmap == null) bitmap = loader.load(url, targetPx)
    }
    Box(modifier.clip(shape).background(placeholder)) {
        bitmap?.let { Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize()) }
    }
}
