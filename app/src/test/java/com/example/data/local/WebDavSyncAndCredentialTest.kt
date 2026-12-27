package com.example.data.local

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.SocketTimeoutException
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WebDavSyncAndCredentialTest {

    private lateinit var context: Context
    private lateinit var db: InkPaperDatabase
    private lateinit var dao: InkPaperDao
    private lateinit var prefs: PreferencesRepository

    @Before
    fun setUp() {
        runBlocking {
            context = ApplicationProvider.getApplicationContext()
            db = Room.inMemoryDatabaseBuilder(context, InkPaperDatabase::class.java)
                .allowMainThreadQueries()
                .build()
            dao = db.dao()
            prefs = PreferencesRepository(context)
            prefs.clearWebDavConfigForTest()
            File(context.cacheDir, InkPaperRepository.WEBDAV_UPLOAD_TEMP_FILE_NAME).delete()
        }
    }

    @After
    fun tearDown() {
        runBlocking {
            prefs.clearWebDavConfigForTest()
            File(context.cacheDir, InkPaperRepository.WEBDAV_UPLOAD_TEMP_FILE_NAME).delete()
            db.close()
        }
    }

    private fun buildClient(handler: (okhttp3.Request) -> Response): OkHttpClient {
        return OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain -> handler(chain.request()) })
            .build()
    }

    private fun responseFor(
        request: okhttp3.Request,
        code: Int,
        headers: Map<String, String> = emptyMap(),
        body: String = ""
    ): Response {
        val builder = Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("HTTP $code")
            .body(body.toResponseBody("application/octet-stream".toMediaType()))
        headers.forEach { (k, v) -> builder.header(k, v) }
        return builder.build()
    }

    @Test
    fun uploadBackupToWebDav_deletesTempFileOnTimeoutAndHttp412AndHttp500() = runBlocking {
        val tempFile = File(context.cacheDir, InkPaperRepository.WEBDAV_UPLOAD_TEMP_FILE_NAME)

        // 1. SocketTimeoutException during PUT
        val timeoutRepo = InkPaperRepository(
            context, dao, prefs, db,
            httpClient = buildClient { req ->
                if (req.method == "HEAD") {
                    responseFor(req, 404)
                } else {
                    assertTrue("temp file should exist during PUT", tempFile.exists())
                    throw SocketTimeoutException("Read timed out")
                }
            }
        )
        val timeoutRes = timeoutRepo.uploadBackupToWebDav("https://dav.example.com/dav", "user", "secret-pass-123")
        assertTrue(timeoutRes.isFailure)
        assertFalse("temp file must be deleted on timeout", tempFile.exists())
        assertFalse(timeoutRes.exceptionOrNull()?.message.orEmpty().contains("secret-pass-123"))

        // 2. HTTP 412 Precondition Failed
        val http412Repo = InkPaperRepository(
            context, dao, prefs, db,
            httpClient = buildClient { req ->
                if (req.method == "HEAD") responseFor(req, 404) else responseFor(req, 412)
            }
        )
        val res412 = http412Repo.uploadBackupToWebDav("https://dav.example.com/dav", "user", "secret-pass-123")
        assertTrue(res412.isFailure)
        assertFalse("temp file must be deleted on HTTP 412", tempFile.exists())

        // 3. HTTP 500 Internal Server Error
        val http500Repo = InkPaperRepository(
            context, dao, prefs, db,
            httpClient = buildClient { req ->
                if (req.method == "HEAD") responseFor(req, 404) else responseFor(req, 500)
            }
        )
        val res500 = http500Repo.uploadBackupToWebDav("https://dav.example.com/dav", "user", "secret-pass-123")
        assertTrue(res500.isFailure)
        assertFalse("temp file must be deleted on HTTP 500", tempFile.exists())
    }

    @Test
    fun uploadBackupToWebDav_detectsRemoteEtagAndLastModifiedChange_blocksSilentPut() = runBlocking {
        val targetUrl = "https://dav.example.com/dav/InkPaper_Backup.inkpaper"
        prefs.saveWebDavSyncMetadata(targetUrl, "\"etag-v1\"", 1_700_000_000_000L)

        val methodsSeen = CopyOnWriteArrayList<String>()
        val repo = InkPaperRepository(
            context, dao, prefs, db,
            httpClient = buildClient { req ->
                methodsSeen.add(req.method)
                when (req.method) {
                    "HEAD" -> responseFor(req, 200, headers = mapOf("ETag" to "\"etag-v2\""))
                    "PUT" -> responseFor(req, 201, headers = mapOf("ETag" to "\"etag-v3\""))
                    else -> responseFor(req, 405)
                }
            }
        )

        // Without forceOverwrite, HEAD detects ETag change and aborts before PUT
        val outcome = repo.uploadBackupToWebDav("https://dav.example.com/dav", "user", "pass").getOrThrow()
        assertTrue(outcome is WebDavUploadOutcome.RemoteConflict)
        assertEquals(listOf("HEAD"), methodsSeen)
        assertFalse(File(context.cacheDir, InkPaperRepository.WEBDAV_UPLOAD_TEMP_FILE_NAME).exists())

        // With forceOverwrite = true, PUT executes and returns new ETag
        val forced = repo.uploadBackupToWebDav(
            "https://dav.example.com/dav", "user", "pass", forceOverwrite = true
        ).getOrThrow()
        assertTrue(forced is WebDavUploadOutcome.Success)
        assertEquals("\"etag-v3\"", (forced as WebDavUploadOutcome.Success).remoteSyncToken)
        assertTrue(methodsSeen.contains("PUT"))

        // Fallback to Last-Modified when ETag is absent
        prefs.saveWebDavSyncMetadata(targetUrl, "Mon, 01 Jan 2026 00:00:00 GMT", 1_700_000_000_000L)
        val lastModRepo = InkPaperRepository(
            context, dao, prefs, db,
            httpClient = buildClient { req ->
                responseFor(req, 200, headers = mapOf("Last-Modified" to "Tue, 02 Jan 2026 12:00:00 GMT"))
            }
        )
        val lastModOutcome = lastModRepo.uploadBackupToWebDav("https://dav.example.com/dav", "user", "pass").getOrThrow()
        assertTrue(lastModOutcome is WebDavUploadOutcome.RemoteConflict)
    }

    @Test
    fun credentialStore_aesGcmEncryptsAndMigratesLegacyPlaintextPassword() = runBlocking {
        val cipher = SecretKeyAesGcmCipher()
        val store = WebDavCredentialStore(context, cipher)
        val customPrefs = PreferencesRepository(context, store)

        // Simulate upgrade from legacy version that stored plaintext webdav_pass in DataStore
        customPrefs.writeLegacyPlaintextPasswordForTest("my-legacy-secret-999")
        assertTrue(customPrefs.hasLegacyPlaintextWebDavPassword())

        // Reading settingsFlow triggers automatic encryption migration & removal of plaintext key
        val settings = customPrefs.settingsFlow.first()
        assertEquals("my-legacy-secret-999", settings.webDavPass)
        assertFalse("legacy plaintext key must be removed", customPrefs.hasLegacyPlaintextWebDavPassword())

        val storedCiphertext = store.rawStoredCiphertext()
        assertNotNull(storedCiphertext)
        assertTrue(storedCiphertext!!.startsWith("v1:"))
        assertNotEquals("my-legacy-secret-999", storedCiphertext)
        assertFalse(storedCiphertext.contains("my-legacy-secret-999"))
        assertEquals("my-legacy-secret-999", store.readPassword())

        // Saving a new config also keeps plaintext absent from DataStore
        customPrefs.saveWebDavConfig("https://dav.example.com/dav", "alice", "new-app-pass")
        assertFalse(customPrefs.hasLegacyPlaintextWebDavPassword())
        assertEquals("new-app-pass", customPrefs.settingsFlow.first().webDavPass)
        assertFalse(store.rawStoredCiphertext().orEmpty().contains("new-app-pass"))
    }

    @Test
    fun backupAndDataExtractionRules_excludeCredentialAndPreferenceFiles() {
        val backupRulesFile = File("src/main/res/xml/backup_rules.xml")
        val extractionRulesFile = File("src/main/res/xml/data_extraction_rules.xml")
        assertTrue("backup_rules.xml should exist", backupRulesFile.exists())
        assertTrue("data_extraction_rules.xml should exist", extractionRulesFile.exists())

        val backupXml = backupRulesFile.readText()
        val extractionXml = extractionRulesFile.readText()

        assertTrue(backupXml.contains("inkpaper_secure_credentials.xml"))
        assertTrue(backupXml.contains("datastore/inkpaper_studio_prefs.preferences_pb"))
        assertTrue(backupXml.contains("<exclude"))

        assertTrue(extractionXml.contains("<cloud-backup>"))
        assertTrue(extractionXml.contains("<device-transfer>"))
        assertTrue(extractionXml.contains("inkpaper_secure_credentials.xml"))
        assertTrue(extractionXml.contains("datastore/inkpaper_studio_prefs.preferences_pb"))
    }

    @Test
    fun androidKeystoreCipher_selfHealsAfterKeyPermanentlyInvalidatedException() = runBlocking {
        val deletedAliases = mutableListOf<String>()
        var keyGeneration = 0
        var activeKey = SecretKeyAesGcmCipher.generateAesKey()
        var encryptAttempts = 0

        val cipher = AndroidKeystoreAesGcmCipher(
            keyAlias = "test_self_heal_alias",
            secretKeyProvider = { activeKey },
            keyDeleter = { alias ->
                deletedAliases += alias
                keyGeneration += 1
                activeKey = SecretKeyAesGcmCipher.generateAesKey()
            },
            encryptor = { key, plaintext ->
                encryptAttempts += 1
                if (encryptAttempts == 1) {
                    throw android.security.keystore.KeyPermanentlyInvalidatedException("Key invalidated")
                }
                val iv = ByteArray(12) { (it + 1).toByte() }
                val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
                c.init(javax.crypto.Cipher.ENCRYPT_MODE, key, javax.crypto.spec.GCMParameterSpec(128, iv))
                iv to c.doFinal(plaintext)
            },
            decryptor = { key, iv, encrypted ->
                val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
                c.init(javax.crypto.Cipher.DECRYPT_MODE, key, javax.crypto.spec.GCMParameterSpec(128, iv))
                c.doFinal(encrypted)
            }
        )

        val encrypted = cipher.encrypt("top-secret-password")
        assertNotNull("Cipher should self-heal and return ciphertext", encrypted)
        assertTrue(encrypted!!.startsWith("v1:"))
        assertEquals(listOf("test_self_heal_alias"), deletedAliases)
        assertEquals(1, keyGeneration)
        assertEquals(2, encryptAttempts)
        assertEquals("top-secret-password", cipher.decrypt(encrypted))
    }

    @Test
    fun androidKeystoreCipher_returnsNullAndControlledFailureWhenKeystoreUnavailable() = runBlocking {
        val deletedAliases = mutableListOf<String>()
        val failingCipher = AndroidKeystoreAesGcmCipher(
            keyAlias = "test_broken_alias",
            secretKeyProvider = { throw java.security.ProviderException("OEM Keystore unavailable") },
            keyDeleter = { alias -> deletedAliases += alias },
            encryptor = { _, _ -> error("Should not reach encryptor") },
            decryptor = { _, _, _ -> error("Should not reach decryptor") }
        )

        val encrypted = failingCipher.encrypt("secret-pass")
        assertEquals(null, encrypted)
        assertEquals(listOf("test_broken_alias"), deletedAliases)

        val store = WebDavCredentialStore(context, failingCipher)
        assertFalse(store.savePassword("secret-pass"))

        val customPrefs = PreferencesRepository(context, store)
        val saveResult = customPrefs.saveWebDavConfig("https://dav.example.com/dav", "alice", "secret-pass")
        assertTrue("saveWebDavConfig must return controlled failure", saveResult.isFailure)
        assertEquals(
            PreferencesRepository.KEYSTORE_PASSWORD_SAVE_ERROR,
            saveResult.exceptionOrNull()?.message
        )
    }
}
