package com.family.mantel

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import java.io.File
import java.security.MessageDigest

/**
 * One of up to [MAX] NAS folders. Each has its own login, connection, photo list
 * and saved copies, so one being off or removed never touches the others.
 */
class NasLocation(private val context: Context, private val prefs: Prefs, private val slot: Int) {
    private val suffix = if (slot == 0) "" else "$slot"
    private val index = File(context.filesDir, "nas-index$suffix.tsv")
    val cache = File(context.filesDir, "nas-cache$suffix").apply { mkdirs() }

    private var nas: Nas? = null
    private var restUntil = 0L

    /** Empty while this place is unused. */
    val address get() = prefs.nasAddress(suffix)
    val login get() = prefs.nasLogin(suffix)

    fun files(): List<NasFile> {
        if (address.isEmpty() || !index.exists()) return emptyList()
        return index.readLines().mapNotNull { line ->
            val p = line.split('\t', limit = 3)
            if (p.size == 3) NasFile(p[2], p[0].toLong(), p[1].toLong()) else null
        }
    }

    /** Saves the login only if the NAS answers. Returns how many photos it holds. */
    fun connect(login: NasLogin): Int {
        val fresh = Nas(requireNotNull(login.config()))
        val files = try { fresh.list() } catch (e: Exception) { fresh.close(); throw e }
        forget()
        prefs.saveNas(suffix, login)
        synchronized(this) { nas = fresh }
        saveIndex(files)
        return files.size
    }

    fun forget() {
        synchronized(this) { nas?.close(); nas = null; restUntil = 0 }
        prefs.clearNas(suffix)
        index.delete()
        cache.listFiles()?.forEach { it.delete() }
    }

    /** Looks for new photos. If the NAS is off, the old listing stays. */
    fun refresh() {
        val n = connection() ?: return
        try { saveIndex(n.list()) } catch (e: Exception) { rest(e) }
    }

    /** Opens a photo, from its saved copy when there is one. */
    fun load(f: NasFile, maxPx: Int): Bitmap? {
        val saved = File(cache, sha1("${f.path}|${f.size}|${f.modified}") + ".jpg")
        if (saved.exists()) {
            saved.setLastModified(System.currentTimeMillis())
            return decodePhoto(maxPx) { saved.inputStream() }
        }
        val n = connection() ?: return null
        val tmp = File.createTempFile("nas", null, context.cacheDir)
        try {
            try { n.download(f.path, tmp) } catch (e: Exception) {
                if (!Nas.isMissing(e)) rest(e)
                return null
            }
            val bmp = decodePhoto(maxPx) { tmp.inputStream() } ?: return null
            // Keep a screen-sized copy, so the frame still works when the NAS is off.
            val part = File(saved.path + ".part")
            val ok = runCatching { part.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) } }.getOrDefault(false)
            if (ok) part.renameTo(saved) else part.delete()
            return bmp
        } finally { tmp.delete() }
    }

    private fun saveIndex(files: List<NasFile>) {
        val tmp = File(index.path + ".part")
        tmp.bufferedWriter().use { w -> files.forEach { w.write("${it.size}\t${it.modified}\t${it.path}\n") } }
        tmp.renameTo(index)
    }

    @Synchronized
    private fun connection(): Nas? {
        if (SystemClock.elapsedRealtime() < restUntil) return null
        return nas ?: login.config()?.let { Nas(it) }?.also { nas = it }
    }

    /** After a failure, live on saved photos for a while instead of waiting on every slide. */
    @Synchronized
    private fun rest(why: Exception) {
        // A rejected password waits much longer: many NAS boxes lock out repeated wrong logins.
        val minutes = if (Nas.isRejected(why)) 60 else 1
        restUntil = SystemClock.elapsedRealtime() + minutes * 60_000L
    }

    companion object { const val MAX = 5 }
}

private fun sha1(s: String) = MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
