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

    @Test
    fun okHttpClients_useTieredTimeoutsForControlVsTransfer() {
        val repo = InkPaperRepository(context, dao, prefs, db)
        val control = repo.controlHttpClientForTest()
        val transfer = repo.transferHttpClientForTest()

        assertEquals(15_000, control.connectTimeoutMillis)
        assertEquals(30_000, control.readTimeoutMillis)
        assertEquals(30_000, control.writeTimeoutMillis)
        assertFalse("Control client must disable HTTPS->HTTP downgrade redirects", control.followSslRedirects)

        assertEquals(15_000, transfer.connectTimeoutMillis)
        assertEquals(180_000, transfer.readTimeoutMillis)
        assertEquals(180_000, transfer.writeTimeoutMillis)
        assertFalse("Transfer client must disable HTTPS->HTTP downgrade redirects", transfer.followSslRedirects)
        assertFalse(
            "defaultHttpClient() must disable HTTPS->HTTP downgrade redirects",
            InkPaperRepository.defaultHttpClient().followSslRedirects
        )
    }

    @Test
    fun resolveWebDavTargetUrl_allowsLanHttpAndBlocksPublicHttp() {
        val repo = InkPaperRepository(context, dao, prefs, db)

        // Public HTTPS allowed
        assertEquals(
            "https://dav.jianguoyun.com/dav/InkPaper/InkPaper_Backup.inkpaper",
            repo.resolveWebDavTargetUrl("https://dav.jianguoyun.com/dav/InkPaper/")
        )

        // LAN HTTP allowed (RFC1918, localhost, .local, IPv6 loopback / ULA / Link-Local)
        assertEquals(
            "http://192.168.1.10:5005/InkPaper/InkPaper_Backup.inkpaper",
            repo.resolveWebDavTargetUrl("http://192.168.1.10:5005/InkPaper/")
        )
        assertEquals(
            "http://10.0.0.2:8080/dav/InkPaper_Backup.inkpaper",
            repo.resolveWebDavTargetUrl("http://10.0.0.2:8080/dav")
        )
        assertEquals(
            "http://172.16.5.20/dav/InkPaper_Backup.inkpaper",
            repo.resolveWebDavTargetUrl("http://172.16.5.20/dav")
        )
        assertEquals(
            "http://172.31.255.1/dav/InkPaper_Backup.inkpaper",
            repo.resolveWebDavTargetUrl("http://172.31.255.1/dav")
        )
        assertEquals(
            "http://localhost:8080/dav/InkPaper_Backup.inkpaper",
            repo.resolveWebDavTargetUrl("http://localhost:8080/dav")
        )
        assertEquals(
            "http://my-nas.local:5005/InkPaper/InkPaper_Backup.inkpaper",
            repo.resolveWebDavTargetUrl("http://my-nas.local:5005/InkPaper")
        )
        assertEquals(
            "http://[fd12:3456::1]/dav/InkPaper_Backup.inkpaper",
            repo.resolveWebDavTargetUrl("http://[fd12:3456::1]/dav")
        )
        assertEquals(
            "http://[fc00::1]/dav/InkPaper_Backup.inkpaper",
            repo.resolveWebDavTargetUrl("http://[fc00::1]/dav")
        )
        assertEquals(
            "http://[fe80::1]/dav/InkPaper_Backup.inkpaper",
            repo.resolveWebDavTargetUrl("http://[fe80::1]/dav")
        )
        assertEquals(
            "http://[febf::1]/dav/InkPaper_Backup.inkpaper",
            repo.resolveWebDavTargetUrl("http://[febf::1]/dav")
        )
        assertEquals(
            "http://[::1]/dav/InkPaper_Backup.inkpaper",
            repo.resolveWebDavTargetUrl("http://[::1]/dav")
        )

        // Public HTTP must be rejected (including domains starting with fc/fd/fe80 and non-LAN IPv6)
        val blockedUrls = listOf(
            "http://dav.jianguoyun.com/dav/InkPaper/",
            "http://example.com/webdav",
            "http://fcloud.example.com",
            "http://fdrive.org",
            "http://fe80.example.com",
            "http://8.8.8.8/dav",
            "http://172.15.0.1/dav",
            "http://172.32.0.1/dav",
            "http://192.169.1.1/dav",
            "http://[2001:db8::1]/dav",
            "http://[fec0::1]/dav"
        )
        blockedUrls.forEach { badUrl ->
            val err = runCatching { repo.resolveWebDavTargetUrl(badUrl) }.exceptionOrNull()
            assertNotNull("Public HTTP URL should be rejected: $badUrl", err)
            assertTrue(
                "Error message should instruct using https:// for $badUrl, got: ${err?.message}",
                err!!.message.orEmpty().contains("https://")
            )
        }
    }

    @Test
    fun testWebDavConnection_verifiesParentDirectoryOnTarget404_withPropfindAndFallbacks() = runBlocking {
        // 1. Target exists (200) -> succeeds directly without PROPFIND
        val seen1 = CopyOnWriteArrayList<String>()
        val repoTargetExists = InkPaperRepository(
            context, dao, prefs, db,
            httpClient = buildClient { req ->
                seen1.add("${req.method}:${req.url}")
                responseFor(req, 200)
            }
        )
        assertTrue(repoTargetExists.testWebDavConnection("https://dav.example.com/dav/InkPaper", "u", "p").isSuccess)
        assertEquals(listOf("HEAD:https://dav.example.com/dav/InkPaper/InkPaper_Backup.inkpaper"), seen1)

        // 2. Target 404 + parent PROPFIND (Depth: 0) returns 207 -> succeeds
        val seen2 = CopyOnWriteArrayList<String>()
        var sawDepthZero = false
        val repoParentExists = InkPaperRepository(
            context, dao, prefs, db,
            httpClient = buildClient { req ->
                seen2.add("${req.method}:${req.url}")
                when (req.method) {
                    "HEAD" -> responseFor(req, 404)
                    "PROPFIND" -> {
                        sawDepthZero = req.header("Depth") == "0"
                        responseFor(req, 207)
                    }
                    else -> responseFor(req, 405)
                }
            }
        )
        assertTrue(repoParentExists.testWebDavConnection("https://dav.example.com/dav/InkPaper", "u", "p").isSuccess)
        assertTrue("PROPFIND must include Depth: 0 header", sawDepthZero)
        assertEquals(
            listOf(
                "HEAD:https://dav.example.com/dav/InkPaper/InkPaper_Backup.inkpaper",
                "PROPFIND:https://dav.example.com/dav/InkPaper/"
            ),
            seen2
        )

        // 3. Target 404 + parent PROPFIND returns 404 / 409 -> fails with clear Chinese directory error
        listOf(404, 409).forEach { missingCode ->
            val repoMissingParent = InkPaperRepository(
                context, dao, prefs, db,
                httpClient = buildClient { req ->
                    when (req.method) {
                        "HEAD" -> responseFor(req, 404)
                        "PROPFIND" -> responseFor(req, missingCode)
                        else -> responseFor(req, 405)
                    }
                }
            )
            val res = repoMissingParent.testWebDavConnection("https://dav.example.com/dav/Missing", "u", "secret-pw")
            assertTrue("Parent HTTP $missingCode must fail testWebDavConnection", res.isFailure)
            val msg = res.exceptionOrNull()?.message.orEmpty()
            assertTrue("Expected directory-missing hint, got: $msg", msg.contains("目录不存在"))
            assertFalse(msg.contains("secret-pw"))
        }

        // 4. Target 404 + PROPFIND 405 -> falls back to parent HEAD (200 -> success)
        val seenFallbackHead = CopyOnWriteArrayList<String>()
        val repoFallbackHead = InkPaperRepository(
            context, dao, prefs, db,
            httpClient = buildClient { req ->
                seenFallbackHead.add("${req.method}:${req.url}")
                when {
                    req.method == "HEAD" && req.url.encodedPath.endsWith(".inkpaper") -> responseFor(req, 404)
                    req.method == "PROPFIND" -> responseFor(req, 405)
                    req.method == "HEAD" && req.url.encodedPath.endsWith("/InkPaper/") -> responseFor(req, 200)
                    else -> responseFor(req, 500)
                }
            }
        )
        assertTrue(repoFallbackHead.testWebDavConnection("https://dav.example.com/dav/InkPaper", "u", "p").isSuccess)
        assertEquals(
            listOf(
                "HEAD:https://dav.example.com/dav/InkPaper/InkPaper_Backup.inkpaper",
                "PROPFIND:https://dav.example.com/dav/InkPaper/",
                "HEAD:https://dav.example.com/dav/InkPaper/"
            ),
            seenFallbackHead
        )

        // 5. Target 404 + PROPFIND 501 + parent HEAD 405 -> falls back to OPTIONS (200 -> success)
        val seenFallbackOptions = CopyOnWriteArrayList<String>()
        val repoFallbackOptions = InkPaperRepository(
            context, dao, prefs, db,
            httpClient = buildClient { req ->
                seenFallbackOptions.add("${req.method}:${req.url}")
                when {
                    req.method == "HEAD" && req.url.encodedPath.endsWith(".inkpaper") -> responseFor(req, 404)
                    req.method == "PROPFIND" -> responseFor(req, 501)
                    req.method == "HEAD" -> responseFor(req, 405)
                    req.method == "OPTIONS" -> responseFor(req, 200)
                    else -> responseFor(req, 500)
                }
            }
        )
        assertTrue(repoFallbackOptions.testWebDavConnection("https://dav.example.com/dav/InkPaper", "u", "p").isSuccess)
        assertEquals(
            listOf(
                "HEAD:https://dav.example.com/dav/InkPaper/InkPaper_Backup.inkpaper",
                "PROPFIND:https://dav.example.com/dav/InkPaper/",
                "HEAD:https://dav.example.com/dav/InkPaper/",
                "OPTIONS:https://dav.example.com/dav/InkPaper/"
            ),
            seenFallbackOptions
        )
    }

    @Test
    fun uploadAndDownloadWebDav_reportByteProgressAndCleanDownloadTempFile() = runBlocking {
        // Seed a journal so backup ZIP has non-trivial size
        dao.upsertJournals(
            listOf(
                JournalEntity(
                    id = "j_prog_1",
                    title = "进度测试手帐",
                    coverType = "BUILTIN",
                    coverValue = "cloth_espresso",
                    defaultTemplate = "PURE_WHITE",
                    sortOrder = 0,
                    createdAt = 1000L,
                    updatedAt = 2000L
                )
            )
        )

        val uploadedBuffer = okio.Buffer()
        val uploadProgress = CopyOnWriteArrayList<Pair<Long, Long>>()
        val uploadRepo = InkPaperRepository(
            context, dao, prefs, db,
            httpClient = buildClient { req ->
                when (req.method) {
                    "HEAD" -> responseFor(req, 404)
                    "PUT" -> {
                        req.body?.writeTo(uploadedBuffer)
                        responseFor(req, 201, headers = mapOf("ETag" to "\"etag-prog-1\""))
                    }
                    else -> responseFor(req, 405)
                }
            }
        )

        val uploadRes = uploadRepo.uploadBackupToWebDav(
            url = "http://192.168.1.50:5005/InkPaper/",
            username = "nas-user",
            password = "nas-password",
            onProgress = { transferred, total -> uploadProgress.add(transferred to total) }
        )
        assertTrue(uploadRes.isSuccess)
        assertTrue("Upload progress should have been reported", uploadProgress.isNotEmpty())
        assertEquals(0L, uploadProgress.first().first)
        assertTrue(uploadProgress.last().second > 0L)
        assertEquals(uploadProgress.last().second, uploadProgress.last().first)

        val zipBytes = uploadedBuffer.readByteArray()
        val downloadProgress = CopyOnWriteArrayList<Pair<Long, Long>>()
        val downloadRepo = InkPaperRepository(
            context, dao, prefs, db,
            httpClient = buildClient { req ->
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .header("Content-Length", zipBytes.size.toString())
                    .header("ETag", "\"etag-prog-1\"")
                    .body(zipBytes.toResponseBody("application/octet-stream".toMediaType()))
                    .build()
            }
        )

        val stagedRes = downloadRepo.downloadBackupFromWebDavForStaging(
            url = "http://192.168.1.50:5005/InkPaper/",
            username = "nas-user",
            password = "nas-password",
            onProgress = { transferred, total -> downloadProgress.add(transferred to total) }
        )
        assertTrue(stagedRes.isSuccess)
        assertTrue("Download progress should have been reported", downloadProgress.isNotEmpty())
        assertEquals(0L, downloadProgress.first().first)
        assertEquals(zipBytes.size.toLong(), downloadProgress.last().first)
        assertEquals(zipBytes.size.toLong(), downloadProgress.last().second)

        val leftoverDownloadTemps = context.cacheDir.listFiles { f ->
            f.name.startsWith(InkPaperRepository.WEBDAV_DOWNLOAD_TEMP_PREFIX)
        }.orEmpty()
        assertTrue("Temporary download files must be cleaned up", leftoverDownloadTemps.isEmpty())
        downloadRepo.discardStagedBackup(stagedRes.getOrThrow())
    }

    @Test
    fun manifestAndNetworkSecurityConfig_enableControlledLanCleartextSupport() {
        val manifestFile = File("src/main/AndroidManifest.xml")
        val configFile = File("src/main/res/xml/network_security_config.xml")
        assertTrue("AndroidManifest.xml should exist", manifestFile.exists())
        assertTrue("network_security_config.xml should exist", configFile.exists())

        val manifestXml = manifestFile.readText()
        val configXml = configFile.readText()
        assertTrue(manifestXml.contains("android:networkSecurityConfig=\"@xml/network_security_config\""))
        assertTrue(configXml.contains("<network-security-config>"))
        assertTrue(configXml.contains("cleartextTrafficPermitted=\"true\""))
    }
}
