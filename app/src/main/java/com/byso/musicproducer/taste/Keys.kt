package com.byso.musicproducer.taste

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.byso.musicproducer.BuildConfig
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** API keys, encrypted with a key that never leaves this phone's secure storage. */
object Keys {
    private const val ALIAS = "api_keys"
    private fun prefs(c: Context) = c.getSharedPreferences("keys", Context.MODE_PRIVATE)

    private fun secret(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    /** Key built in from the repo's secrets, or null. One typed in Settings wins over it. */
    fun builtIn(ai: Ai): String? {
        val b = Base64.decode(when (ai) { Ai.ASTRA -> BuildConfig.KEY_ASTRA; Ai.GEMINI -> BuildConfig.KEY_GEMINI }, Base64.NO_WRAP)
        return String(ByteArray(b.size) { (b[it].toInt() xor (0x5A + it % 31)).toByte() }).ifBlank { null }
    }
    fun typed(c: Context, ai: Ai) = prefs(c).contains(ai.name)
    fun has(c: Context, ai: Ai) = typed(c, ai) || builtIn(ai) != null
    fun remove(c: Context, ai: Ai) = prefs(c).edit().remove(ai.name).apply()

    fun save(c: Context, ai: Ai, key: String) {
        val x = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, secret()) }
        prefs(c).edit().putString(ai.name, Base64.encodeToString(x.iv + x.doFinal(key.toByteArray()), Base64.NO_WRAP)).apply()
    }

    fun get(c: Context, ai: Ai): String? = prefs(c).getString(ai.name, null)?.let { s ->
        runCatching {
            val b = Base64.decode(s, Base64.NO_WRAP)
            val x = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(128, b, 0, 12)) }
            String(x.doFinal(b, 12, b.size - 12))
        }.getOrNull()
    } ?: builtIn(ai)

    fun chosen(c: Context): Ai = prefs(c).getString("ai", null)?.let { n -> Ai.entries.firstOrNull { it.name == n } } ?: Ai.ASTRA
    fun choose(c: Context, ai: Ai) = prefs(c).edit().putString("ai", ai.name).apply()
}
