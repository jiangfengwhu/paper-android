package com.example.ui

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AndroidKeystoreAesGcmCipher
import com.example.data.local.PageEntity
import com.example.data.local.PreferencesRepository
import com.example.data.local.WebDavCredentialStore
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import com.example.openBackupExportStreamOrNotify
import com.example.openBackupImportStreamOrNotify
import com.example.openExportSaveAsStreamOrNotify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.GeneralSecurityException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class KeystoreAutoSaveSafFeedbackTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var application: Application

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        application = ApplicationProvider.getApplicationContext()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun sampleStroke(id: String): CanvasStroke {
        return CanvasStroke(
            id = id,
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF1F1C19L,
            baseSize = 4f,
            points = listOf(
                StrokePoint(0.1f, 0.2f, 0.5f, 0f),
                StrokePoint(0.3f, 0.4f, 0.6f, 0f)
            )
        )
    }

    private fun pageEntity(viewModel: InkPaperViewModel, pageId: String): PageEntity {
        return PageEntity(
            id = pageId,
            journalId = "j_test",
            pageIndex = 0,
            title = "Page $pageId",
            paperTemplate = PaperTemplate.PURE_WHITE.name,
            contentJson = viewModel.repository.serializePageContent(PageContent()),
            updatedAt = 1000L
        )
    }

    @Test
    fun saveWebDavConfig_whenKeystoreFails_emitsChineseErrorWithoutCrashing() = runTest(testDispatcher) {
        val brokenCipher = AndroidKeystoreAesGcmCipher(
            keyAlias = "broken_vm_alias",
            secretKeyProvider = { throw GeneralSecurityException("Keystore corrupted") },
            keyDeleter = {},
            encryptor = { _, _ -> error("Unreachable") },
            decryptor = { _, _, _ -> error("Unreachable") }
        )
        val brokenPrefs = PreferencesRepository(
            application,
            WebDavCredentialStore(application, brokenCipher)
        )
        val vm = InkPaperViewModel(
            application = application,
            autoSeed = false,
            parseDispatcher = testDispatcher,
            preferencesRepository = brokenPrefs
        )

        val snackbars = mutableListOf<String>()
        val collectJob = launch(Dispatchers.Unconfined) {
            vm.snackbarEvent.collect { snackbars += it.message }
        }

        vm.saveWebDavConfig("https://dav.example.com/dav", "alice", "my-pass")
        advanceUntilIdle()

        assertEquals(listOf(PreferencesRepository.KEYSTORE_PASSWORD_SAVE_ERROR), snackbars)
        collectJob.cancel()
    }

    @Test
    fun pageContentSaver_firstFailureRetriesOnceAndSucceedsWithoutAlert() = runTest(testDispatcher) {
        val vm = InkPaperViewModel(
            application = application,
            autoSeed = false,
            parseDispatcher = testDispatcher
        ).apply {
            lastLocationSaver = { _, _ -> }
            flushFallbackDispatcher = testDispatcher
            pageSaveDebounceMillis = 50L
            pageSaveRetryDelayMillis = 100L
        }

        val attempts = AtomicInteger(0)
        val savedIds = mutableListOf<String>()
        vm.pageLoader = { pageId -> pageEntity(vm, pageId) }
        vm.pageContentSaver = { pageId, _ ->
            if (attempts.incrementAndGet() == 1) {
                throw IOException("Transient SQLite busy")
            }
            savedIds += pageId
        }

        val snackbars = mutableListOf<String>()
        val collectJob = launch(Dispatchers.Unconfined) {
            vm.snackbarEvent.collect { snackbars += it.message }
        }

        vm.openPageCanvas("j_test", "p_retry_ok")
        advanceUntilIdle()

        vm.addStroke(sampleStroke("s1"))
        advanceUntilIdle()

        assertEquals(2, attempts.get())
        assertEquals(listOf("p_retry_ok"), savedIds)
        assertTrue("Retry success must not emit failure alert", snackbars.isEmpty())
        collectJob.cancel()
    }

    @Test
    fun pageContentSaver_consecutiveFailuresEmitDebouncedAlertAndKeepConsumerAlive() = runTest(testDispatcher) {
        var nowMs = 1_000L
        val vm = InkPaperViewModel(
            application = application,
            autoSeed = false,
            parseDispatcher = testDispatcher
        ).apply {
            lastLocationSaver = { _, _ -> }
            flushFallbackDispatcher = testDispatcher
            pageSaveDebounceMillis = 50L
            pageSaveRetryDelayMillis = 100L
            pageSaveErrorAlertCooldownMillis = 10_000L
            currentTimeMillisProvider = { nowMs }
        }

        var shouldFail = true
        val attempts = AtomicInteger(0)
        val recoveredSaves = mutableListOf<String>()
        vm.pageLoader = { pageId -> pageEntity(vm, pageId) }
        vm.pageContentSaver = { pageId, _ ->
            attempts.incrementAndGet()
            if (shouldFail) {
                throw IOException("ENOSPC: No space left on device")
            }
            recoveredSaves += pageId
        }

        val snackbars = mutableListOf<String>()
        val collectJob = launch(Dispatchers.Unconfined) {
            vm.snackbarEvent.collect { snackbars += it.message }
        }

        vm.openPageCanvas("j_test", "p_fail")
        advanceUntilIdle()

        // First save fails twice -> triggers 1 alert
        vm.addStroke(sampleStroke("s1"))
        advanceUntilIdle()
        assertEquals(2, attempts.get())
        assertEquals(listOf(InkPaperViewModel.PAGE_SAVE_FAILURE_MESSAGE), snackbars)

        // Second save within cooldown fails twice -> debounced, still only 1 alert
        nowMs += 3_000L
        vm.addStroke(sampleStroke("s2"))
        advanceUntilIdle()
        assertEquals(4, attempts.get())
        assertEquals(1, snackbars.size)

        // Third save after cooldown fails twice -> emits a second alert
        nowMs += 11_000L
        vm.addStroke(sampleStroke("s3"))
        advanceUntilIdle()
        assertEquals(6, attempts.get())
        assertEquals(2, snackbars.size)

        // Consumer stays alive and succeeds once disk space recovers
        shouldFail = false
        vm.addStroke(sampleStroke("s4"))
        advanceUntilIdle()
        assertEquals(listOf("p_fail"), recoveredSaves)

        collectJob.cancel()
    }

    @Test
    fun concurrentBackupAndWebDavCalls_emitBusyMessageAndCloseUnusedStreams() = runBlocking {
        val requestStarted = CountDownLatch(1)
        val releaseRequest = CountDownLatch(1)

        val blockingClient = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                requestStarted.countDown()
                releaseRequest.await(5, TimeUnit.SECONDS)
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(ByteArray(0).toResponseBody("application/octet-stream".toMediaType()))
                    .build()
            })
            .build()

        val vm = InkPaperViewModel(application, autoSeed = false, httpClient = blockingClient)
        val snackbars = mutableListOf<String>()
        val collectJob = launch(Dispatchers.Unconfined) {
            vm.snackbarEvent.collect { snackbars += it.message }
        }

        // Start an in-flight WebDAV test job
        vm.testWebDavConnection("https://dav.example.com/dav", "alice", "pass")
        testDispatcher.scheduler.runCurrent()
        assertTrue("Initial request should start", requestStarted.await(3, TimeUnit.SECONDS))

        val exportClosed = AtomicBoolean(false)
        val trackingOut = object : ByteArrayOutputStream() {
            override fun close() {
                exportClosed.set(true)
                super.close()
            }
        }
        val importClosed = AtomicBoolean(false)
        val trackingIn = object : ByteArrayInputStream(ByteArray(0)) {
            override fun close() {
                importClosed.set(true)
                super.close()
            }
        }

        vm.exportInkPaperBackup(trackingOut)
        vm.importInkPaperBackup(trackingIn)
        vm.testWebDavConnection("https://dav.example.com/dav", "alice", "pass")
        vm.syncUploadWebDav("https://dav.example.com/dav", "alice", "pass")
        vm.syncDownloadWebDav("https://dav.example.com/dav", "alice", "pass")

        assertTrue("Rejected export stream should be closed", exportClosed.get())
        assertTrue("Rejected import stream should be closed", importClosed.get())
        assertEquals(
            5,
            snackbars.count { it == InkPaperViewModel.BUSY_SYNC_OR_EXPORT_MESSAGE }
        )

        releaseRequest.countDown()
        vm.cancelActiveSyncOperation()
        collectJob.cancel()
    }

    @Test
    fun safStreamHelpers_notifyClearChineseErrorsOnNullAndExceptions() {
        val errors = mutableListOf<String>()
        var readyCount = 0

        // Null streams
        openBackupExportStreamOrNotify(
            openStream = { null },
            onStreamReady = { readyCount += 1 },
            onError = { errors += it }
        )
        openBackupImportStreamOrNotify(
            openStream = { null },
            onStreamReady = { readyCount += 1 },
            onError = { errors += it }
        )
        openExportSaveAsStreamOrNotify(
            openStream = { null },
            onStreamReady = { readyCount += 1 },
            onError = { errors += it }
        )

        // SecurityException & IOException
        openBackupExportStreamOrNotify(
            openStream = { throw SecurityException("Permission denied") },
            onStreamReady = { readyCount += 1 },
            onError = { errors += it }
        )
        openBackupImportStreamOrNotify(
            openStream = { throw IOException("Read failed") },
            onStreamReady = { readyCount += 1 },
            onError = { errors += it }
        )
        openExportSaveAsStreamOrNotify(
            openStream = { throw SecurityException("Revoked URI permission") },
            onStreamReady = { readyCount += 1 },
            onError = { errors += it }
        )

        assertEquals(0, readyCount)
        assertEquals(6, errors.size)
        assertTrue(errors[0].contains("无法创建备份文件"))
        assertTrue(errors[1].contains("无法读取所选备份文件"))
        assertTrue(errors[2].contains("无法创建本地保存文件"))
        assertTrue(errors[3].contains("权限不足"))
        assertTrue(errors[4].contains("Read failed"))
        assertTrue(errors[5].contains("权限不足"))

        // Valid stream succeeds without error
        openBackupExportStreamOrNotify(
            openStream = { ByteArrayOutputStream() },
            onStreamReady = { readyCount += 1 },
            onError = { errors += it }
        )
        assertEquals(1, readyCount)
        assertEquals(6, errors.size)
    }
}
