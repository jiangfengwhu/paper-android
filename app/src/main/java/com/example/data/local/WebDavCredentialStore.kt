package com.example.data.local

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface CredentialCipher {
    fun encrypt(plaintext: String): String
    fun decrypt(ciphertext: String): String?
}

/**
 * Native Android Keystore AES-256-GCM cipher (API 23+, compatible with minSdk = 24).
 */
class AndroidKeystoreAesGcmCipher(
    private val keyAlias: String = DEFAULT_KEY_ALIAS
) : CredentialCipher {

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(keyAlias, null) as? SecretKey
        if (existing != null) return existing

        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    override fun encrypt(plaintext: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val iv = cipher.iv
        val encrypted = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
        val ctB64 = Base64.encodeToString(encrypted, Base64.NO_WRAP)
        return "$PAYLOAD_PREFIX$ivB64:$ctB64"
    }

    override fun decrypt(ciphertext: String): String? {
        if (!ciphertext.startsWith(PAYLOAD_PREFIX)) return null
        return runCatching {
            val parts = ciphertext.removePrefix(PAYLOAD_PREFIX).split(":")
            if (parts.size != 2) return null
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val encrypted = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(encrypted), Charsets.UTF_8)
        }.getOrNull()
    }

    companion object {
        const val DEFAULT_KEY_ALIAS = "inkpaper_webdav_aes_gcm_key_v1"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private const val PAYLOAD_PREFIX = "v1:"
    }
}

/**
 * Pure JCE AES-256-GCM cipher backed by an in-memory SecretKey.
 * Used exclusively in Robolectric JVM unit tests where AndroidKeyStore provider is unavailable.
 */
internal class SecretKeyAesGcmCipher(
    private val secretKey: SecretKey = generateAesKey()
) : CredentialCipher {

    private val secureRandom = SecureRandom()

    override fun encrypt(plaintext: String): String {
        val iv = ByteArray(GCM_IV_BYTES).also { secureRandom.nextBytes(it) }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
        val encrypted = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
        val ctB64 = Base64.encodeToString(encrypted, Base64.NO_WRAP)
        return "$PAYLOAD_PREFIX$ivB64:$ctB64"
    }

    override fun decrypt(ciphertext: String): String? {
        if (!ciphertext.startsWith(PAYLOAD_PREFIX)) return null
        return runCatching {
            val parts = ciphertext.removePrefix(PAYLOAD_PREFIX).split(":")
            if (parts.size != 2) return null
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val encrypted = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(encrypted), Charsets.UTF_8)
        }.getOrNull()
    }

    companion object {
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_IV_BYTES = 12
        private const val GCM_TAG_BITS = 128
        private const val PAYLOAD_PREFIX = "v1:"

        fun generateAesKey(): SecretKey {
            val keyGenerator = KeyGenerator.getInstance("AES")
            keyGenerator.init(256)
            return keyGenerator.generateKey()
        }
    }
}

/**
 * Isolated encrypted storage for WebDAV credentials.
 * Persists only AES-GCM ciphertext in a dedicated private SharedPreferences file
 * excluded from Android Auto Backup and device transfer.
 */
class WebDavCredentialStore(
    context: Context,
    private val cipher: CredentialCipher = defaultCipher()
) {
    private val appContext = context.applicationContext ?: context
    private val prefs = appContext.getSharedPreferences(PREFS_FILE_NAME, Context.MODE_PRIVATE)

    private val _passwordVersion = MutableStateFlow(0L)
    internal val passwordVersion: StateFlow<Long> = _passwordVersion.asStateFlow()

    fun savePassword(password: String) {
        if (password.isEmpty()) {
            clearPassword()
            return
        }
        val encrypted = cipher.encrypt(password)
        prefs.edit().putString(KEY_WEBDAV_PASS_ENC, encrypted).apply()
        _passwordVersion.value = _passwordVersion.value + 1
    }

    fun readPassword(): String {
        val raw = prefs.getString(KEY_WEBDAV_PASS_ENC, null) ?: return ""
        return cipher.decrypt(raw).orEmpty()
    }

    fun hasEncryptedPassword(): Boolean {
        return !prefs.getString(KEY_WEBDAV_PASS_ENC, null).isNullOrBlank()
    }

    fun clearPassword() {
        prefs.edit().remove(KEY_WEBDAV_PASS_ENC).apply()
        _passwordVersion.value = _passwordVersion.value + 1
    }

    internal fun rawStoredCiphertext(): String? {
        return prefs.getString(KEY_WEBDAV_PASS_ENC, null)
    }

    companion object {
        const val PREFS_FILE_NAME = "inkpaper_secure_credentials"
        private const val KEY_WEBDAV_PASS_ENC = "webdav_pass_enc"

        private val robolectricFallbackCipher: CredentialCipher by lazy { SecretKeyAesGcmCipher() }

        private fun defaultCipher(): CredentialCipher {
            return if (Build.FINGERPRINT == "robolectric") {
                robolectricFallbackCipher
            } else {
                AndroidKeystoreAesGcmCipher()
            }
        }
    }
}
