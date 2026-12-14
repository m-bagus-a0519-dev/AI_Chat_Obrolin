package com.obrolin.data.secure

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Menyimpan API key per penyedia.
 * - "plain"  = opsi Mudah: SharedPreferences biasa.
 * - "secure" = opsi Aman: EncryptedSharedPreferences (kunci di Android Keystore).
 * Key tidak pernah ditaruh di kode/APK dan tidak ikut backup (allowBackup=false).
 */
class ApiKeyStore(context: Context) {
    private val plain: SharedPreferences =
        context.getSharedPreferences("keys_plain", Context.MODE_PRIVATE)

    private val secure: SharedPreferences by lazy {
        val master = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            "keys_secure",
            master,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    private fun prefs(storage: String) = if (storage == "plain") plain else secure
    private fun name(providerId: String) = "key_$providerId"

    fun get(providerId: String, storage: String): String? =
        prefs(storage).getString(name(providerId), null)?.takeIf { it.isNotBlank() }

    fun set(providerId: String, storage: String, key: String?) {
        val p = prefs(storage).edit()
        if (key.isNullOrBlank()) p.remove(name(providerId)) else p.putString(name(providerId), key.trim())
        p.apply()
    }

    /** Pindahkan key saat opsi Mudah/Aman diganti. */
    fun move(providerId: String, from: String, to: String) {
        if (from == to) return
        val k = get(providerId, from)
        set(providerId, to, k)
        set(providerId, from, null)
    }

    fun clear(providerId: String) {
        set(providerId, "plain", null)
        set(providerId, "secure", null)
    }
}

/**
 * Enkripsi isi chat privat dengan AES-GCM; kunci disimpan di Android Keystore
 * (tidak bisa diekstrak). Hasil: "enc:" + Base64(iv + ciphertext).
 */
class PrivateCrypto {
    private val alias = "obrolin_private_v1"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    fun seal(plain: String): String {
        if (plain.startsWith(PREFIX)) return plain
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val out = c.iv + c.doFinal(plain.toByteArray(Charsets.UTF_8))
        return PREFIX + Base64.encodeToString(out, Base64.NO_WRAP)
    }

    fun unseal(text: String): String {
        if (!text.startsWith(PREFIX)) return text
        return try {
            val bytes = Base64.decode(text.removePrefix(PREFIX), Base64.NO_WRAP)
            val iv = bytes.copyOfRange(0, 12)
            val body = bytes.copyOfRange(12, bytes.size)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            String(c.doFinal(body), Charsets.UTF_8)
        } catch (e: Exception) {
            "[tidak bisa didekripsi]"
        }
    }

    companion object { const val PREFIX = "enc:" }
}

/** Status buka/kunci ruang Chat privat (hanya di memori). */
class PrivateVault {
    @Volatile private var openUntil: Long = 0
    @Volatile var backgroundSince: Long = 0

    val isOpen: Boolean get() = System.currentTimeMillis() < openUntil

    fun open() { openUntil = Long.MAX_VALUE }
    fun close() { openUntil = 0 }

    /** Dipanggil saat app kembali ke depan. */
    fun onForeground(timeoutMin: Int) {
        val since = backgroundSince
        if (since > 0 && System.currentTimeMillis() - since > timeoutMin * 60_000L) close()
        backgroundSince = 0
    }
}
