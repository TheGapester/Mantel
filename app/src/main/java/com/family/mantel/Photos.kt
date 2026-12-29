package com.family.mantel

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.InputStream

sealed interface Photo {
    /** The file name to show. Empty for phone photos sent before names were kept. */
    val name: String

    data class FromPhone(val file: File) : Photo {
        override val name get() = file.name.substringAfter('_', "") // see UploadServer
    }
    data class OnTablet(val uri: Uri, override val name: String) : Photo
    data class OnNas(val location: NasLocation, val file: NasFile) : Photo {
        override val name get() = file.path.substringAfterLast('\\')
    }
}

data class Album(val id: String, val name: String, val count: Int)

/** Finds photos from all three places and turns them into pictures. */
class PhotoLibrary private constructor(private val context: Context) {
    val prefs = Prefs(context)
    val fromPhone = File(context.filesDir, "from-phone").apply { mkdirs() }
    val nas = List(NasLocation.MAX) { NasLocation(context, prefs, it) }

    fun phonePhotos(): List<File> =
        fromPhone.listFiles { f -> !f.name.endsWith(".part") }?.sortedByDescending { it.name } ?: emptyList()

    /** Quick: uses the last known NAS listings. */
    fun list(): List<Photo> = buildList {
        phonePhotos().forEach { add(Photo.FromPhone(it)) }
        if (prefs.tabletOn) runCatching { addAll(tabletPhotos(prefs.albums)) }
        nas.forEach { place -> place.files().forEach { add(Photo.OnNas(place, it)) } }
    }

    // ---- Tablet ----

    private fun tabletPhotos(albums: Set<String>): List<Photo> {
        val out = ArrayList<Photo>()
        val images = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        context.contentResolver.query(
            images, arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.BUCKET_ID, MediaStore.Images.Media.DISPLAY_NAME),
            null, null, MediaStore.Images.Media.DATE_ADDED + " DESC",
        )?.use { c ->
            while (c.moveToNext()) {
                if (albums.isEmpty() || c.getString(1) in albums) {
                    out.add(Photo.OnTablet(ContentUris.withAppendedId(images, c.getLong(0)), c.getString(2) ?: ""))
                }
            }
        }
        return out
    }

    fun albums(): List<Album> = runCatching {
        val names = HashMap<String, String>()
        val counts = HashMap<String, Int>()
        context.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Images.Media.BUCKET_ID, MediaStore.Images.Media.BUCKET_DISPLAY_NAME), null, null, null,
        )?.use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0) ?: continue
                names[id] = c.getString(1) ?: "Unnamed album"
                counts[id] = (counts[id] ?: 0) + 1
            }
        }
        counts.map { (id, n) -> Album(id, names[id]!!, n) }.sortedByDescending { it.count }
    }.getOrDefault(emptyList())

    // ---- Loading ----

    fun load(photo: Photo, maxPx: Int): Bitmap? = try {
        when (photo) {
            is Photo.FromPhone -> decodePhoto(maxPx) { photo.file.inputStream() }
            is Photo.OnTablet -> decodePhoto(maxPx) { context.contentResolver.openInputStream(photo.uri) }
            is Photo.OnNas -> photo.location.load(photo.file, maxPx).also { trim(nas.map(NasLocation::cache), CACHE_BYTES) }
        }
    } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }

    companion object {
        private const val CACHE_BYTES = 1_000_000_000L
        @Volatile private var instance: PhotoLibrary? = null
        fun get(context: Context) = instance ?: synchronized(this) {
            instance ?: PhotoLibrary(context.applicationContext).also { instance = it }
        }
    }
}

/** Keeps [folders] together under [maxBytes] by dropping the photos shown longest ago. */
internal fun trim(folders: List<File>, maxBytes: Long) {
    val files = folders.flatMap { it.listFiles()?.asList() ?: emptyList() }
    var total = files.sumOf { it.length() }
    if (total <= maxBytes) return
    for (f in files.sortedBy { it.lastModified() }) {
        total -= f.length(); f.delete()
        if (total <= maxBytes * 9 / 10) return
    }
}

/** Decodes no larger than [maxPx] on the long side, the right way up. */
fun decodePhoto(maxPx: Int, open: () -> InputStream?): Bitmap? {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    open()?.use { BitmapFactory.decodeStream(it, null, o) } ?: Unit
    val long = maxOf(o.outWidth, o.outHeight)
    if (long <= 0) return null
    var sample = 1
    while (long / (sample * 2) >= maxPx) sample *= 2
    val raw = open()?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) } ?: return null

    val m = Matrix()
    val scale = maxPx.toFloat() / maxOf(raw.width, raw.height)
    if (scale < 1f) m.postScale(scale, scale)
    when (runCatching { open()?.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) } }.getOrNull()) {
        2 -> m.postScale(-1f, 1f)
        3 -> m.postRotate(180f)
        4 -> m.postScale(1f, -1f)
        5 -> { m.postRotate(90f); m.postScale(-1f, 1f) }
        6 -> m.postRotate(90f)
        7 -> { m.postRotate(270f); m.postScale(-1f, 1f) }
        8 -> m.postRotate(270f)
    }
    return if (m.isIdentity) raw else Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true)
}
