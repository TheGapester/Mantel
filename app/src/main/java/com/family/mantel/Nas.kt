package com.family.mantel

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mserref.NtStatus
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.mssmb2.SMBApiException
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.share.DiskShare
import java.io.Closeable
import java.io.File
import java.util.EnumSet
import java.util.concurrent.TimeUnit

data class NasConfig(
    val host: String, val share: String, val folder: String,
    val user: String = "", val password: String = "",
)

/** What the person typed. */
data class NasLogin(val address: String, val user: String, val password: String) {
    fun config(): NasConfig? = parseNasAddress(address)?.copy(user = user, password = password)
}

data class NasFile(val path: String, val size: Long, val modified: Long)

/** Accepts 192.168.1.20/photos/Family, smb://nas/photos or \\nas\photos. */
fun parseNasAddress(text: String): NasConfig? {
    val parts = text.trim().replace('\\', '/').removePrefix("smb:").split('/').map { it.trim() }.filter { it.isNotEmpty() }
    if (parts.size < 2) return null
    return NasConfig(parts[0], parts[1], parts.drop(2).joinToString("\\"))
}

/** True when one folder is, or sits inside, the other, which would show photos twice. */
fun overlaps(a: NasConfig, b: NasConfig): Boolean {
    if (!a.host.equals(b.host, true) || !a.share.equals(b.share, true)) return false
    fun path(c: NasConfig) = if (c.folder.isEmpty()) "" else c.folder.lowercase() + "\\"
    return path(a).startsWith(path(b)) || path(b).startsWith(path(a))
}

private val PHOTO_TYPES = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "bmp")
fun isPhotoName(name: String) = !name.startsWith(".") && name.substringAfterLast('.', "").lowercase() in PHOTO_TYPES

/** Thumbnails, recycle bins and hidden folders that NAS boxes add. */
fun isSkippedFolder(name: String) = name.startsWith(".") || name.startsWith("@") || name.startsWith("#") || name == "\$RECYCLE.BIN"

/** One connection to the NAS. It only ever reads. */
class Nas(private val config: NasConfig) : Closeable {
    private var client: SMBClient? = null
    private var share: DiskShare? = null

    private fun connect(): DiskShare {
        share?.takeIf { it.isConnected }?.let { return it }
        close()
        val c = SMBClient(SmbConfig.builder().withTimeout(20, TimeUnit.SECONDS).withSoTimeout(30, TimeUnit.SECONDS).build())
        client = c
        val auth = if (config.user.isBlank()) AuthenticationContext.guest() else {
            val domain = config.user.substringBefore('\\', "")
            AuthenticationContext(config.user.substringAfter('\\'), config.password.toCharArray(), domain)
        }
        return (c.connect(config.host).authenticate(auth).connectShare(config.share) as DiskShare).also { share = it }
    }

    /** Runs [block], reconnecting once if the connection had gone stale. */
    @Synchronized
    private fun <T> withShare(block: (DiskShare) -> T): T {
        val reused = share != null
        return try {
            block(connect())
        } catch (e: Exception) {
            if (e is SMBApiException && share?.isConnected == true) throw e
            close()
            if (!reused) throw e
            block(connect())
        }
    }

    fun list(limit: Int = 20_000): List<NasFile> = withShare { disk ->
        val found = ArrayList<NasFile>()
        val folders = ArrayDeque(listOf(config.folder))
        while (folders.isNotEmpty() && found.size < limit) {
            val folder = folders.removeFirst()
            val entries = try {
                disk.list(folder)
            } catch (e: SMBApiException) {
                if (folder == config.folder) throw e else continue // no access to one subfolder
            }
            for (e in entries) {
                val path = if (folder.isEmpty()) e.fileName else folder + "\\" + e.fileName
                if (e.fileAttributes and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value != 0L) {
                    if (e.fileName != "." && e.fileName != ".." && !isSkippedFolder(e.fileName)) folders.add(path)
                } else if (isPhotoName(e.fileName) && e.endOfFile > 0) {
                    found.add(NasFile(path, e.endOfFile, e.lastWriteTime.toEpochMillis()))
                }
            }
        }
        found.sortedBy { it.path.lowercase() }
    }

    fun download(path: String, to: File) = withShare { disk ->
        disk.openFile(
            path, EnumSet.of(AccessMask.GENERIC_READ), null, SMB2ShareAccess.ALL,
            SMB2CreateDisposition.FILE_OPEN, null,
        ).use { f -> f.inputStream.use { i -> to.outputStream().use { o -> i.copyTo(o, 1 shl 17) } } }
        Unit
    }

    @Synchronized
    override fun close() {
        runCatching { client?.close() }
        client = null; share = null
    }

    companion object {
        private fun status(e: Throwable) = generateSequence(e) { it.cause }.filterIsInstance<SMBApiException>().firstOrNull()?.status

        fun isMissing(e: Throwable) = status(e) in setOf(NtStatus.STATUS_OBJECT_NAME_NOT_FOUND, NtStatus.STATUS_OBJECT_PATH_NOT_FOUND)
        fun isRejected(e: Throwable) = status(e) in setOf(NtStatus.STATUS_LOGON_FAILURE, NtStatus.STATUS_PASSWORD_EXPIRED, NtStatus.STATUS_ACCOUNT_DISABLED)

        /** Says what went wrong and what to do about it. */
        fun explain(e: Throwable): String {
            return when (status(e)) {
                NtStatus.STATUS_LOGON_FAILURE, NtStatus.STATUS_PASSWORD_EXPIRED, NtStatus.STATUS_ACCOUNT_DISABLED ->
                    "The NAS didn't accept that user name and password."
                NtStatus.STATUS_ACCESS_DENIED ->
                    "The NAS refused access. Check that this user is allowed to read the shared folder."
                NtStatus.STATUS_BAD_NETWORK_NAME ->
                    "There's no shared folder with that name. The part after the first slash must match its name on the NAS."
                NtStatus.STATUS_OBJECT_NAME_NOT_FOUND, NtStatus.STATUS_OBJECT_PATH_NOT_FOUND, NtStatus.STATUS_NOT_A_DIRECTORY ->
                    "The shared folder is there, but the folder inside it wasn't found. Check the spelling."
                else -> "Can't reach the NAS. Check that it's on, that the tablet is on the same Wi-Fi, and that you used its IP address."
            }
        }
    }
}
