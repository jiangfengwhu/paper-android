package com.example.ui

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.BackupJournalDto
import com.example.data.local.InkPaperBackupPayload
import com.example.data.local.PreferencesRepository
import com.example.data.local.RestoreConflictStrategy
import com.example.data.model.PaperTemplate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WebDavAndRestoreViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var application: Application

    @Before
    fun setUp() {
        runBlocking {
            Dispatchers.setMain(testDispatcher)
            application = ApplicationProvider.getApplicationContext()
            PreferencesRepository(application).clearWebDavConfigForTest()
        }
    }

    @After
    fun tearDown() {
        runBlocking {
            PreferencesRepository(application).clearWebDavConfigForTest()
            Dispatchers.resetMain()
        }
    }

    private fun buildClient(handler: (okhttp3.Request, Interceptor.Chain) -> Response): OkHttpClient {
        return OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain -> handler(chain.request(), chain) })
            .build()
    }

    private fun responseFor(
        request: okhttp3.Request,
        code: Int,
        headers: Map<String, String> = emptyMap(),
        bodyBytes: ByteArray = ByteArray(0)
    ): Response {
        val builder = Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("HTTP $code")
            .body(bodyBytes.toResponseBody("application/octet-stream".toMediaType()))
        headers.forEach { (k, v) -> builder.header(k, v) }
        return builder.build()
    }

    private fun pumpUntil(timeoutMs: Long = 5_000, predicate: () -> Boolean) = runBlocking {
        withTimeout(timeoutMs) {
            while (!predicate()) {
                testDispatcher.scheduler.runCurrent()
                Thread.sleep(10)
            }
        }
    }

    @Test
    fun failedWebDavAuth_doesNotPersistCredentials_andSanitizesSnackbar() = runBlocking {
        val client = buildClient { req, _ ->
            responseFor(req, 401)
        }
        val vm = InkPaperViewModel(application, autoSeed = false, httpClient = client)

        val snackbars = mutableListOf<SnackbarEvent>()
        val collector = launch(Dispatchers.Unconfined) {
            vm.snackbarEvent.collect { snackbars += it }
        }

        vm.testWebDavConnection("https://dav.example.com/dav", "wrong-user", "super-secret-pwd")
        pumpUntil { snackbars.isNotEmpty() && vm.syncOperationState.value == null }

        val saved = PreferencesRepository(application).settingsFlow.first()
        assertEquals("", saved.webDavUrl)
        assertEquals("", saved.webDavUser)
        assertEquals("", saved.webDavPass)
        assertEquals(0L, saved.lastWebDavSyncAt)

        val msg = snackbars.first().message
        assertFalse("password must never appear in snackbar", msg.contains("super-secret-pwd"))
        assertFalse("Authorization header must never appear in snackbar", msg.contains("Authorization", ignoreCase = true))

        collector.cancel()
    }

    @Test
    fun successfulWebDavUpload_persistsEncryptedCredentialsAndLastSyncTime() = runBlocking {
        val client = buildClient { req, _ ->
            when (req.method) {
                "HEAD" -> responseFor(req, 404)
                "PUT" -> responseFor(req, 201, headers = mapOf("ETag" to "\"etag-ok-1\""))
                else -> responseFor(req, 405)
            }
        }
        val vm = InkPaperViewModel(application, autoSeed = false, httpClient = client)

        val snackbars = mutableListOf<SnackbarEvent>()
        val collector = launch(Dispatchers.Unconfined) {
            vm.snackbarEvent.collect { snackbars += it }
        }

        vm.syncUploadWebDav("https://dav.example.com/dav", "alice", "valid-app-pass")
        pumpUntil { snackbars.isNotEmpty() && vm.syncOperationState.value == null }

        val prefsRepo = PreferencesRepository(application)
        val saved = prefsRepo.settingsFlow.first()
        assertEquals("https://dav.example.com/dav", saved.webDavUrl)
        assertEquals("alice", saved.webDavUser)
        assertEquals("valid-app-pass", saved.webDavPass)
        assertTrue("lastWebDavSyncAt should be recorded", saved.lastWebDavSyncAt > 0L)
        assertFalse("plaintext password must not exist in DataStore", prefsRepo.hasLegacyPlaintextWebDavPassword())

        collector.cancel()
    }

    @Test
    fun webDavDownload_stagesForConfirmation_andCancelDiscardsWithoutApplying() = runBlocking {
        val vmForAdapter = InkPaperViewModel(application, autoSeed = false)
        val payloadJson = vmForAdapter.repository.moshi.adapter(InkPaperBackupPayload::class.java).toJson(
            InkPaperBackupPayload(
                formatVersion = 1,
                exportedAt = 1_700_000_000_000L,
                journals = listOf(
                    BackupJournalDto("remote_j1", "云端手帐", "BUILTIN", "cloth_espresso", PaperTemplate.PURE_WHITE.name, 0, 1000L, 2000L)
                ),
                pages = emptyList()
            )
        )
        val zipBaos = ByteArrayOutputStream()
        ZipOutputStream(zipBaos).use { zos ->
            zos.putNextEntry(ZipEntry("library.json"))
            zos.write(payloadJson.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
        val zipBytes = zipBaos.toByteArray()

        val client = buildClient { req, _ ->
            responseFor(req, 200, headers = mapOf("ETag" to "\"remote-etag-9\""), bodyBytes = zipBytes)
        }
        val vm = InkPaperViewModel(application, autoSeed = false, httpClient = client)

        vm.syncDownloadWebDav("https://dav.example.com/dav", "alice", "valid-pass")
        pumpUntil { vm.pendingRestore.value != null && vm.syncOperationState.value == null }

        val pending = vm.pendingRestore.value
        assertNotNull(pending)
        assertEquals(1, pending!!.staged.summary.journalCount)
        assertTrue(pending.staged.stagingDir.exists())

        // Cancel pending restore -> staging dir deleted asynchronously and remote journal not applied
        vm.cancelPendingRestore()
        assertNull(vm.pendingRestore.value)
        pumpUntil { !pending.staged.stagingDir.exists() }
        assertFalse(pending.staged.stagingDir.exists())
        assertNull(vm.repository.activeJournals.first().firstOrNull { it.id == "remote_j1" })
    }

    @Test
    fun cancelActiveSyncOperation_cancelsInFlightCallAndClearsState() = runBlocking {
        val requestStarted = CountDownLatch(1)
        val releaseLatch = CountDownLatch(1)
        val callWasCanceled = AtomicBoolean(false)

        val client = buildClient { req, chain ->
            requestStarted.countDown()
            try {
                // Wait until cancelled or timeout
                val deadline = System.currentTimeMillis() + 5_000L
                while (System.currentTimeMillis() < deadline) {
                    if (chain.call().isCanceled()) {
                        callWasCanceled.set(true)
                        throw IOException("Canceled")
                    }
                    if (releaseLatch.await(20, TimeUnit.MILLISECONDS)) break
                }
            } finally {
                if (chain.call().isCanceled()) {
                    callWasCanceled.set(true)
                }
            }
            responseFor(req, 200)
        }

        val vm = InkPaperViewModel(application, autoSeed = false, httpClient = client)
        val snackbars = mutableListOf<SnackbarEvent>()
        val collector = launch(Dispatchers.Unconfined) {
            vm.snackbarEvent.collect { snackbars += it }
        }

        vm.testWebDavConnection("https://dav.example.com/dav", "alice", "pass")
        testDispatcher.scheduler.runCurrent()

        assertTrue("HTTP call should start", requestStarted.await(3, TimeUnit.SECONDS))
        assertNotNull(vm.syncOperationState.value)
        assertEquals("正在测试连接", vm.syncOperationState.value?.stageMessage)
        assertTrue(vm.syncOperationState.value?.cancellable == true)

        vm.cancelActiveSyncOperation()
        releaseLatch.countDown()
        pumpUntil { callWasCanceled.get() && vm.syncOperationState.value == null }

        assertNull(vm.syncOperationState.value)
        assertFalse(vm.isBusy.value)
        assertTrue(callWasCanceled.get())
        assertTrue(snackbars.any { it.message.contains("已取消") })

        collector.cancel()
    }

    @Test
    fun testWebDavConnection_missingParentDir_doesNotPersistCredentialsAndShowsDirectoryHint() = runBlocking {
        val client = buildClient { req, _ ->
            when (req.method) {
                "HEAD" -> responseFor(req, 404)
                "PROPFIND" -> responseFor(req, 404)
                else -> responseFor(req, 405)
            }
        }
        val vm = InkPaperViewModel(application, autoSeed = false, httpClient = client)

        val snackbars = mutableListOf<SnackbarEvent>()
        val collector = launch(Dispatchers.Unconfined) {
            vm.snackbarEvent.collect { snackbars += it }
        }

        vm.testWebDavConnection("https://dav.example.com/dav/NonExistentDir", "alice", "secret-dir-pass")
        pumpUntil { snackbars.isNotEmpty() && vm.syncOperationState.value == null }

        val saved = PreferencesRepository(application).settingsFlow.first()
        assertEquals("", saved.webDavUrl)
        assertEquals("", saved.webDavUser)
        assertEquals("", saved.webDavPass)

        val msg = snackbars.first().message
        assertTrue("Expected directory-missing error, got: $msg", msg.contains("目录不存在"))
        assertFalse("Password must be sanitized", msg.contains("secret-dir-pass"))

        collector.cancel()
    }

    @Test
    fun syncDownloadWebDav_reportsTransferProgressToSyncOperationState() = runBlocking {
        val vmForAdapter = InkPaperViewModel(application, autoSeed = false)
        val payloadJson = vmForAdapter.repository.moshi.adapter(InkPaperBackupPayload::class.java).toJson(
            InkPaperBackupPayload(
                formatVersion = 1,
                exportedAt = 1_700_000_000_000L,
                journals = listOf(
                    BackupJournalDto("remote_j_prog", "进度测试", "BUILTIN", "cloth_espresso", PaperTemplate.PURE_WHITE.name, 0, 1000L, 2000L)
                ),
                pages = emptyList()
            )
        )
        val zipBaos = ByteArrayOutputStream()
        ZipOutputStream(zipBaos).use { zos ->
            zos.putNextEntry(ZipEntry("library.json"))
            zos.write(payloadJson.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
        val zipBytes = zipBaos.toByteArray()

        val client = buildClient { req, _ ->
            responseFor(
                req,
                200,
                headers = mapOf(
                    "ETag" to "\"remote-etag-prog\"",
                    "Content-Length" to zipBytes.size.toString()
                ),
                bodyBytes = zipBytes
            )
        }
        val vm = InkPaperViewModel(application, autoSeed = false, httpClient = client)

        val observedStates = mutableListOf<SyncOperationState>()
        val stateCollector = launch(Dispatchers.Unconfined) {
            vm.syncOperationState.collect { state ->
                if (state != null) observedStates += state
            }
        }

        vm.syncDownloadWebDav("http://192.168.1.20:5005/InkPaper/", "alice", "valid-pass")
        pumpUntil { vm.pendingRestore.value != null && vm.syncOperationState.value == null }

        assertTrue(
            "Expected at least one SyncOperationState with totalBytes > 0",
            observedStates.any { it.totalBytes == zipBytes.size.toLong() && it.bytesTransferred > 0L }
        )

        vm.cancelPendingRestore()
        stateCollector.cancel()
    }
}
