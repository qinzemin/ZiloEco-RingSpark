package com.ringspark.app.crypto

import android.util.Base64
import com.ringspark.app.BuildConfig
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal object CredentialCrypto {
    private const val PACKAGE_NAME = "com.ringspark.app"

    fun deriveKey(): ByteArray {
        val salt = Base64.decode(BuildConfig.CREDENTIALS_SALT, Base64.DEFAULT)
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(salt)
        digest.update(PACKAGE_NAME.toByteArray(Charsets.UTF_8))
        return digest.digest()
    }

    fun encryptString(plain: String): String {
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(deriveKey(), "AES"), GCMParameterSpec(128, iv))
        val out = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val tag = out.copyOfRange(out.size - 16, out.size)
        val ciphertext = out.copyOfRange(0, out.size - 16)
        return Base64.encodeToString(iv + tag + ciphertext, Base64.NO_WRAP)
    }

    fun decryptString(blob: String): String {
        val bytes = runCatching { Base64.decode(blob, Base64.NO_WRAP) }.getOrNull() ?: return ""
        if (bytes.size < 28) return ""
        val iv = bytes.copyOfRange(0, 12)
        val tag = bytes.copyOfRange(12, 28)
        val ciphertext = bytes.copyOfRange(28, bytes.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(deriveKey(), "AES"), GCMParameterSpec(128, iv))
        val cipherAndTag = ByteArray(ciphertext.size + tag.size)
        ciphertext.copyInto(cipherAndTag, 0)
        tag.copyInto(cipherAndTag, ciphertext.size)
        return runCatching { cipher.doFinal(cipherAndTag).toString(Charsets.UTF_8) }.getOrDefault("")
    }
}
