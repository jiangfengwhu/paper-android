package com.example.data.local

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface CredentialCipher {
    fun encrypt(plaintext: String): String?
    fun decrypt(ciphertext: String): String?
}

/**
 * Native Android Keystore AES-256-GCM cipher (API 23+, compatible with minSdk = 24).
 */
class AndroidKeystoreAesGcmCipher internal constructor(
    private val keyAlias: String = DEFAULT_KEY_ALIAS,
    private val secretKeyProvider: (String) -> SecretKey,
    private val keyDeleter: (String) -> Unit,
    private val encryptor: (SecretKey, ByteArray) -> Pair<ByteArray, ByteArray>,
    private val decryptor: (SecretKey, ByteArray, ByteArray) -> ByteArray
) : CredentialCipher {

    constructor(keyAlias: String = DEFAULT_KEY_ALIAS) : this(
        keyAlias = keyAlias,
        secretKeyProvider = ::defaultGetOrCreateSecretKey,
        keyDeleter = ::defaultDeleteKey,
        encryptor = ::defaultEncrypt,
        decryptor = ::defaultDecrypt
    )

    private fun encryptOnce(plaintext: String): String {
        val secretKey = secretKeyProvider(keyAlias)
        val (iv, encrypted) = encryptor(secretKey, plaintext.toByteArray(Charsets.UTF_8))
        val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
        val ctB64 = Base64.encodeToString(encrypted, Base64.NO_WRAP)
        return "$PAYLOAD_PREFIX$ivB64:$ctB64"
    }

    override fun encrypt(plaintext: String): String? {
        try {
            return encryptOnce(plaintext)
        } catch (e: KeyPermanentlyInvalidatedException) {
            runCatching { Log.w(TAG, "Keystore key permanently invalidated; recreating alias=$keyAlias", e) }
        } catch (e: GeneralSecurityException) {
            runCatching { Log.w(TAG, "Keystore encrypt security error; recreating alias=$keyAlias", e) }
        } catch (e: ProviderException) {
            runCatching { Log.w(TAG, "Keystore provider error during encrypt; recreating alias=$keyAlias", e) }
        }

        // Self-heal once: delete stale alias and regenerate AES-GCM key, then retry
        runCatching { keyDeleter(keyAlias) }
            .onFailure { err ->
                runCatching { Log.w(TAG, "Failed to delete stale Keystore alias=$keyAlias", err) }
            }

        return try {
            encryptOnce(plaintext)
        } catch (e: KeyPermanentlyInvalidatedException) {
            runCatching { Log.e(TAG, "Keystore key still invalidated after regeneration; alias=$keyAlias", e) }
            null
        } catch (e: GeneralSecurityException) {
            runCatching { Log.e(TAG, "Keystore encrypt failed after retry; alias=$keyAlias", e) }
            null
        } catch (e: ProviderException) {
            runCatching { Log.e(TAG, "Keystore provider unavailable after retry; alias=$keyAlias", e) }
            null
        }
    }

    override fun decrypt(ciphertext: String): String? {
        if (!ciphertext.startsWith(PAYLOAD_PREFIX)) return null
        return runCatching {
            val parts = ciphertext.removePrefix(PAYLOAD_PREFIX).split(":")
            if (parts.size != 2) return null
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val encrypted = Base64.decode(parts[1], Base64.NO_WRAP)
            val secretKey = secretKeyProvider(keyAlias)
            String(decryptor(secretKey, iv, encrypted), Charsets.UTF_8)
        }.getOrNull()
    }

    companion object {
        const val DEFAULT_KEY_ALIAS = "inkpaper_webdav_aes_gcm_key_v1"
        private const val TAG = "AndroidKeystoreCipher"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private const val PAYLOAD_PREFIX = "v1:"

        private fun defaultGetOrCreateSecretKey(alias: String): SecretKey {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val existing = keyStore.getKey(alias, null) as? SecretKey
            if (existing != null) return existing

            val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            val spec = KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            keyGenerator.init(spec)
            return keyGenerator.generateKey()
        }

        private fun defaultDeleteKey(alias: String) {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (keyStore.containsAlias(alias)) {
                keyStore.deleteEntry(alias)
            }
        }

        private fun defaultEncrypt(secretKey: SecretKey, plaintextBytes: ByteArray): Pair<ByteArray, ByteArray> {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            return cipher.iv to cipher.doFinal(plaintextBytes)
        }

        private fun defaultDecrypt(secretKey: SecretKey, iv: ByteArray, encryptedBytes: ByteArray): ByteArray {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            return cipher.doFinal(encryptedBytes)
        }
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

    override fun encrypt(plaintext: String): String? {
        return runCatching {
            val iv = ByteArray(GCM_IV_BYTES).also { secureRandom.nextBytes(it) }
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            val encrypted = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
            val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
            val ctB64 = Base64.encodeToString(encrypted, Base64.NO_WRAP)
            "$PAYLOAD_PREFIX$ivB64:$ctB64"
        }.getOrNull()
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

sealed class WebDavPasswordReadResult {
    data object NotSet : WebDavPasswordReadResult()
    data class Decrypted(val password: String) : WebDavPasswordReadResult()
    data object DecryptionFailed : WebDavPasswordReadResult()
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
    private val prefs by lazy {
        appContext.getSharedPreferences(PREFS_FILE_NAME, Context.MODE_PRIVATE)
    }

    private val _passwordVersion = MutableStateFlow(0L)
    internal val passwordVersion: StateFlow<Long> = _passwordVersion.asStateFlow()

    private val cacheLock = Any()
    private var cachedCiphertext: String? = null
    private var cachedState: WebDavPasswordReadResult? = null

    fun savePassword(password: String): Boolean {
        if (password.isEmpty()) {
            clearPassword()
            return true
        }
        val encrypted = runCatching { cipher.encrypt(password) }.getOrNull()
        if (encrypted.isNullOrBlank()) {
            return false
        }
        synchronized(cacheLock) {
            prefs.edit().putString(KEY_WEBDAV_PASS_ENC, encrypted).apply()
            cachedCiphertext = encrypted
            cachedState = WebDavPasswordReadResult.Decrypted(password)
            _passwordVersion.value = _passwordVersion.value + 1
        }
        return true
    }

    suspend fun savePasswordAsync(password: String): Boolean = withContext(Dispatchers.IO) {
        savePassword(password)
    }

    fun readPasswordState(): WebDavPasswordReadResult {
        val raw = prefs.getString(KEY_WEBDAV_PASS_ENC, null)
        if (raw.isNullOrBlank()) {
            synchronized(cacheLock) {
                if (prefs.getString(KEY_WEBDAV_PASS_ENC, null).isNullOrBlank()) {
                    cachedCiphertext = null
                    cachedState = WebDavPasswordReadResult.NotSet
                }
            }
            return WebDavPasswordReadResult.NotSet
        }
        synchronized(cacheLock) {
            val cached = cachedState
            if (cached != null && cachedCiphertext == raw) {
                return cached
            }
        }
        val decrypted = runCatching { cipher.decrypt(raw) }.getOrNull()
        val result = if (decrypted != null) {
            WebDavPasswordReadResult.Decrypted(decrypted)
        } else {
            WebDavPasswordReadResult.DecryptionFailed
        }
        synchronized(cacheLock) {
            if (prefs.getString(KEY_WEBDAV_PASS_ENC, null) == raw) {
                cachedCiphertext = raw
                cachedState = result
            }
        }
        return result
    }

    suspend fun readPasswordStateAsync(): WebDavPasswordReadResult = withContext(Dispatchers.IO) {
        readPasswordState()
    }

    fun readPassword(): String {
        return when (val state = readPasswordState()) {
            is WebDavPasswordReadResult.Decrypted -> state.password
            WebDavPasswordReadResult.NotSet,
            WebDavPasswordReadResult.DecryptionFailed -> ""
        }
    }

    fun hasEncryptedPassword(): Boolean {
        return !prefs.getString(KEY_WEBDAV_PASS_ENC, null).isNullOrBlank()
    }

    suspend fun hasEncryptedPasswordAsync(): Boolean = withContext(Dispatchers.IO) {
        hasEncryptedPassword()
    }

    fun clearPassword() {
        synchronized(cacheLock) {
            prefs.edit().remove(KEY_WEBDAV_PASS_ENC).apply()
            cachedCiphertext = null
            cachedState = WebDavPasswordReadResult.NotSet
            _passwordVersion.value = _passwordVersion.value + 1
        }
    }

    suspend fun clearPasswordAsync() = withContext(Dispatchers.IO) {
        clearPassword()
    }

    internal fun invalidateCacheForTest() {
        synchronized(cacheLock) {
            cachedCiphertext = null
            cachedState = null
        }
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
