package com.family.mantel

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.os.Build
import androidx.core.app.PendingIntentCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URL

data class Update(val code: Int, val version: String, val notes: String)

/**
 * New versions from Mantel's GitHub releases. Android itself refuses an app file
 * that isn't signed with Mantel's key, so a tampered download can't be installed.
 */
object Updates {
    private const val LATEST = "https://github.com/TheGapester/Mantel/releases/latest/download"
    private const val STATUS = "com.family.mantel.INSTALL_STATUS"

    /** The newest version, or null when this one is current. Throws when GitHub can't be reached. */
    fun check(from: String = LATEST): Update? {
        val json = JSONObject(open("$from/update.json").inputStream.use { it.readBytes() }.decodeToString())
        return Update(json.getInt("code"), json.getString("version"), json.getString("notes"))
            .takeIf { it.code > BuildConfig.VERSION_CODE }
    }

    /** Downloads and installs. Returns what went wrong; on success Android closes the app. */
    suspend fun install(context: Context): String {
        val installer = context.packageManager.packageInstaller
        val id = try {
            withContext(Dispatchers.IO) { download(installer, context.packageName) }
        } catch (_: Exception) {
            return "The download didn't finish. Check the Wi-Fi and try again."
        }
        val outcome = CompletableDeferred<Int>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, result: Intent) {
                val status = result.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
                val prompt = IntentCompat.getParcelableExtra(result, Intent.EXTRA_INTENT, Intent::class.java)
                if (status == PackageInstaller.STATUS_PENDING_USER_ACTION && prompt != null) context.startActivity(prompt)
                else outcome.complete(status)
            }
        }
        // Not exported: only this app, through Android, can report an install result.
        ContextCompat.registerReceiver(context, receiver, IntentFilter(STATUS), ContextCompat.RECEIVER_NOT_EXPORTED)
        try {
            val report = PendingIntentCompat.getBroadcast(
                context, 0, Intent(STATUS).setPackage(context.packageName), PendingIntent.FLAG_UPDATE_CURRENT, true,
            )!!
            installer.openSession(id).use { it.commit(report.intentSender) }
            return when (outcome.await()) {
                PackageInstaller.STATUS_FAILURE_ABORTED -> "The update was cancelled."
                PackageInstaller.STATUS_FAILURE_STORAGE -> "There isn't enough space on the tablet."
                else -> "Android refused the update."
            }
        } finally { context.unregisterReceiver(receiver) }
    }

    /** Streams the app file straight into Android's installer. Returns the install session. */
    private fun download(installer: PackageInstaller, packageName: String): Int {
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(packageName)
        if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        val id = installer.createSession(params)
        try {
            val file = open("$LATEST/Mantel.apk")
            installer.openSession(id).use { session ->
                session.openWrite("Mantel.apk", 0, file.contentLengthLong).use { out ->
                    file.inputStream.use { it.copyTo(out) }
                    session.fsync(out)
                }
            }
            return id
        } catch (e: Exception) { installer.abandonSession(id); throw e }
    }

    private fun open(url: String) = URL(url).openConnection().apply {
        connectTimeout = 10_000; readTimeout = 20_000
    }
}
