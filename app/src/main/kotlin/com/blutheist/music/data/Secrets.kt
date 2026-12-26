package com.blutheist.music.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Seals and opens a secret (electron/secrets.ts). */
interface SecretBox {
    fun seal(value: String): String
    fun open(sealed: String?): String
}

/**
 * Secret storage on the Android Keystore: an AES-256-GCM key that never leaves the secure hardware/OS store. Sealed values are
 * `enc:<base64(iv ‖ ciphertext)>`, like the desktop's `enc:` prefix; `plain:` and unprefixed legacy values open as they are.
 * A value that can't be decrypted (key lost after a restore or a screen-lock reset) reads as gone: the listener signs in again.
 */
class KeystoreSecrets(private val alias: String = "blutheist_secrets") : SecretBox {
    private fun key(): SecretKey? = try {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
            generateKey()
        }
    } catch (_: Throwable) { null }

    override fun seal(value: String): String {
        if (value.isEmpty()) return ""
        val k = key() ?: return "plain:$value"
        return try {
            val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, k) }
            "enc:" + Base64.encodeToString(c.iv + c.doFinal(value.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
        } catch (_: Throwable) { "plain:$value" }
    }

    override fun open(sealed: String?): String {
        if (sealed.isNullOrEmpty()) return ""
        if (sealed.startsWith("enc:")) return try {
            val raw = Base64.decode(sealed.substring(4), Base64.NO_WRAP)
            val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key() ?: return "", GCMParameterSpec(128, raw, 0, 12)) }
            String(c.doFinal(raw, 12, raw.size - 12), Charsets.UTF_8)
        } catch (_: Throwable) { "" }
        if (sealed.startsWith("plain:")) return sealed.substring(6)
        return sealed
    }
}
