package com.family.mantel

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Everything the person can change, kept on the tablet. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("mantel", Context.MODE_PRIVATE)

    var intervalSec by int("interval", 15)
    var shuffle by bool("shuffle", true)
    var fill by bool("fill", false)
    var zoom by bool("zoom", true)
    var clock by bool("clock", true)
    var fileName by bool("fileName", false)

    var night by bool("night", false)
    var nightStart by int("nightStart", 22)
    var nightEnd by int("nightEnd", 7)

    var tabletOn by bool("tabletOn", false)

    /** Album ids to show. Empty means every album. */
    var albums: Set<String>
        get() = sp.getStringSet("albums", emptySet())!!.toSet()
        set(v) = sp.edit().putStringSet("albums", v).apply()

    // Each NAS place keeps its own keys, told apart by [suffix].
    fun nasAddress(suffix: String): String = sp.getString("nasAddress$suffix", "")!!

    fun nasLogin(suffix: String) = NasLogin(
        nasAddress(suffix),
        sp.getString("nasUser$suffix", "")!!,
        sp.getString("nasPassword$suffix", null)?.let(Secret::open) ?: "",
    )

    /** The password is encrypted with a key that never leaves this tablet. */
    fun saveNas(suffix: String, login: NasLogin) = sp.edit()
        .putString("nasAddress$suffix", login.address)
        .putString("nasUser$suffix", login.user)
        .putString("nasPassword$suffix", if (login.password.isEmpty()) null else Secret.seal(login.password))
        .apply()

    fun clearNas(suffix: String) = sp.edit()
        .remove("nasAddress$suffix").remove("nasUser$suffix").remove("nasPassword$suffix").apply()

    private fun bool(key: String, def: Boolean) = object : kotlin.properties.ReadWriteProperty<Any?, Boolean> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = sp.getBoolean(key, def)
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: Boolean) = sp.edit().putBoolean(key, value).apply()
    }

    private fun int(key: String, def: Int) = object : kotlin.properties.ReadWriteProperty<Any?, Int> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = sp.getInt(key, def)
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: Int) = sp.edit().putInt(key, value).apply()
    }
}

private object Secret {
    private const val ALIAS = "nas-password"

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build()
            )
            generateKey()
        }
    }

    fun seal(text: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(c.iv + c.doFinal(text.toByteArray()), Base64.NO_WRAP)
    }

    fun open(sealed: String): String? = runCatching {
        val b = Base64.decode(sealed, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, 12))
        String(c.doFinal(b, 12, b.size - 12))
    }.getOrNull()
}

/** True when [hour] falls in the night window, which may cross midnight. */
fun isNight(hour: Int, start: Int, end: Int): Boolean =
    if (start <= end) hour in start until end else hour >= start || hour < end
