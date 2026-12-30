package com.example.ui

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.BackupRestoreSummary
import com.example.data.local.CredentialCipher
import com.example.data.local.DeletedPagesSnapshot
import com.example.data.local.InkPaperBackupPayload
import com.example.data.local.InkPaperRepository
import com.example.data.local.PageEntity
import com.example.data.local.PagePhotoPathExtractor
import com.example.data.local.PreferencesRepository
import com.example.data.local.RestoreConflictStrategy
import com.example.data.local.SecretKeyAesGcmCipher
import com.example.data.local.StagedBackupRestore
import com.example.data.local.WebDavCredentialStore
import com.example.data.local.WebDavPasswordReadResult
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.CollagePhotoItem
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AsyncRestoreAndCredentialOffloadTest {

    private lateinit var app: Application
    private val tempDirs = mutableListOf<File>()

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        tempDirs.forEach { runCatching { it.deleteRecursively() } }
        tempDirs.clear()
        Dispatchers.resetMain()
    }

    private fun createStagedRestore(tag: String): StagedBackupRestore {
        val dir = File(app.cacheDir, "test_stage_${tag}_${UUID.randomUUID()}").apply {
            mkdirs()
            File(this, "library.json").writeText("{}")
            File(this, "assets/collage").apply {
                mkdirs()
                File(this, "sample.jpg").writeBytes(byteArrayOf(1, 2, 3, 4))
            }
        }
        tempDirs += dir
        return StagedBackupRestore(
            stagingDir = dir,
            payload = InkPaperBackupPayload(
                exportedAt = System.currentTimeMillis(),
                journals = emptyList(),
                pages = emptyList()
            ),
            stagedAssetsByRelPath = emptyMap(),
            summary = BackupRestoreSummary(
                journalCount = 0,
                pageCount = 0,
                conflictJournalCount = 0,
                conflictPageCount = 0
            )
        )
    }

    private fun buildValidBackupZipBytes(repo: InkPaperRepository): ByteArray {
        val payload = InkPaperBackupPayload(
            formatVersion = 1,
            exportedAt = System.currentTimeMillis(),
            journals = emptyList(),
            pages = emptyList()
        )
        val json = repo.moshi.adapter(InkPaperBackupPayload::class.java).toJson(payload)
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            zos.putNextEntry(ZipEntry("library.json"))
            zos.write(json.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
        return out.toByteArray()
    }

    private fun setPendingRestoreForTest(vm: InkPaperViewModel, staged: StagedBackupRestore) {
        val field = InkPaperViewModel::class.java.getDeclaredField("_pendingRestore")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val stateFlow = field.get(vm) as kotlinx.coroutines.flow.MutableStateFlow<PendingRestoreConfirmation?>
        stateFlow.value = PendingRestoreConfirmation(staged = staged)
    }

    private fun invokeOnClearedForTest(vm: InkPaperViewModel) {
        val method = InkPaperViewModel::class.java.getDeclaredMethod("onCleared")
        method.isAccessible = true
        method.invoke(vm)
    }

    private fun setActiveSyncJobForTest(vm: InkPaperViewModel, job: kotlinx.coroutines.Job?) {
        val field = InkPaperViewModel::class.java.getDeclaredField("activeSyncJob")
        field.isAccessible = true
        field.set(vm, job)
    }

    private fun setLastDeletedSnapshotForTest(vm: InkPaperViewModel, snapshot: DeletedPagesSnapshot) {
        val field = InkPaperViewModel::class.java.getDeclaredField("lastDeletedPagesSnapshot")
        field.isAccessible = true
        field.set(vm, snapshot)
    }

    @Test
    fun cancelPendingRestore_discardsStagedDirOffMainThreadAndEmitsSnackbarImmediately() = runBlocking {
        val mainThread = Thread.currentThread()
        val vm = InkPaperViewModel(app, autoSeed = false, parseDispatcher = Dispatchers.Default)
        val staged = createStagedRestore("cancel")
        setPendingRestoreForTest(vm, staged)

        val discardThread = AtomicReference<Thread>()
        val discardDone = CompletableDeferred<Unit>()
        vm.stagedBackupDiscarder = { target ->
            discardThread.set(Thread.currentThread())
            vm.repository.discardStagedBackupAsync(target)
            discardDone.complete(Unit)
        }

        val snackbars = CopyOnWriteArrayList<SnackbarEvent>()
        val collectJob = launch(Dispatchers.Unconfined) {
            vm.snackbarEvent.collect { snackbars.add(it) }
        }

        vm.cancelPendingRestore()

        assertNull(vm.pendingRestore.value)
        assertTrue(snackbars.any { it.message == "已取消恢复" })
        withTimeout(3_000L) { discardDone.await() }
        collectJob.cancel()

        assertNotEquals("cancelPendingRestore must discard off main thread", mainThread, discardThread.get())
        assertFalse("Staging dir must be deleted", staged.stagingDir.exists())
    }

    @Test
    fun confirmPendingRestore_whenBusy_discardsStagedDirOffMainThread() = runBlocking {
        val mainThread = Thread.currentThread()
        val vm = InkPaperViewModel(app, autoSeed = false, parseDispatcher = Dispatchers.Default)
        val staged = createStagedRestore("confirm_busy")
        setPendingRestoreForTest(vm, staged)

        val blocker = CompletableDeferred<Unit>()
        val busyJob = launch(Dispatchers.Default) { blocker.await() }
        setActiveSyncJobForTest(vm, busyJob)

        val discardThread = AtomicReference<Thread>()
        val discardDone = CompletableDeferred<Unit>()
        vm.stagedBackupDiscarder = { target ->
            discardThread.set(Thread.currentThread())
            vm.repository.discardStagedBackupAsync(target)
            discardDone.complete(Unit)
        }

        val snackbars = CopyOnWriteArrayList<SnackbarEvent>()
        val collectJob = launch(Dispatchers.Unconfined) {
            vm.snackbarEvent.collect { snackbars.add(it) }
        }

        vm.confirmPendingRestore(RestoreConflictStrategy.KEEP_NEWER)

        assertNull(vm.pendingRestore.value)
        assertTrue(snackbars.isNotEmpty())
        withTimeout(3_000L) { discardDone.await() }
        blocker.complete(Unit)
        busyJob.cancel()
        collectJob.cancel()

        assertNotEquals("confirmPendingRestore busy branch must discard off main thread", mainThread, discardThread.get())
        assertFalse("Staging dir must be deleted", staged.stagingDir.exists())
    }

    @Test
    fun importInkPaperBackup_replacingPendingRestore_discardsPreviousOffMainThread() = runBlocking {
        val mainThread = Thread.currentThread()
        val vm = InkPaperViewModel(app, autoSeed = false, parseDispatcher = Dispatchers.Default)
        val previousStaged = createStagedRestore("import_prev")
        setPendingRestoreForTest(vm, previousStaged)

        val discardThread = AtomicReference<Thread>()
        val discardDone = CompletableDeferred<Unit>()
        vm.stagedBackupDiscarder = { target ->
            vm.repository.discardStagedBackupAsync(target)
            discardThread.set(Thread.currentThread())
            discardDone.complete(Unit)
        }

        val zipBytes = buildValidBackupZipBytes(vm.repository)
        vm.importInkPaperBackup(ByteArrayInputStream(zipBytes))

        withTimeout(5_000L) { discardDone.await() }
        assertFalse("Previous staging dir must be deleted", previousStaged.stagingDir.exists())
        assertTrue(vm.pendingRestore.value != null)
        // Clean up new pending restore
        vm.pendingRestore.value?.staged?.let { vm.repository.discardStagedBackup(it) }
        assertNotEquals(
            "discardStagedBackupAsync inside importInkPaperBackup should not block main thread",
            mainThread,
            Looper.getMainLooper().thread.takeIf { discardThread.get() == mainThread }
        )
    }

    @Test
    fun syncDownloadWebDav_replacingPendingRestore_discardsPreviousOffMainThread() = runBlocking {
        val vmForZip = InkPaperViewModel(app, autoSeed = false, parseDispatcher = Dispatchers.Default)
        val zipBytes = buildValidBackupZipBytes(vmForZip.repository)

        val fakeClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(zipBytes.toResponseBody("application/zip".toMediaType()))
                    .build()
            }
            .build()

        val vm = InkPaperViewModel(
            application = app,
            autoSeed = false,
            httpClient = fakeClient,
            parseDispatcher = Dispatchers.Default
        )
        val previousStaged = createStagedRestore("webdav_prev")
        setPendingRestoreForTest(vm, previousStaged)

        val discardDone = CompletableDeferred<Unit>()
        vm.stagedBackupDiscarder = { target ->
            vm.repository.discardStagedBackupAsync(target)
            discardDone.complete(Unit)
        }

        vm.syncDownloadWebDav("https://dav.example.com/backup.inkpaper", "alice", "secret")

        withTimeout(5_000L) { discardDone.await() }
        assertFalse("Previous staging dir must be deleted on WebDAV download replace", previousStaged.stagingDir.exists())
        vm.pendingRestore.value?.staged?.let { vm.repository.discardStagedBackup(it) }
        Unit
    }

    @Test
    fun onCleared_discardsPendingRestoreOnFallbackDispatcherOffMainThread() = runBlocking {
        val fallbackExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "test-fallback-discard")
        }
        val fallbackDispatcher = fallbackExecutor.asCoroutineDispatcher()
        try {
            val vm = InkPaperViewModel(app, autoSeed = false, parseDispatcher = Dispatchers.Default).apply {
                flushFallbackDispatcher = fallbackDispatcher
            }
            val staged = createStagedRestore("on_cleared")
            setPendingRestoreForTest(vm, staged)

            val discardThreadName = AtomicReference<String>()
            val discardDone = CompletableDeferred<Unit>()
            vm.stagedBackupDiscarder = { target ->
                discardThreadName.set(Thread.currentThread().name)
                vm.repository.discardStagedBackupAsync(target)
                discardDone.complete(Unit)
            }

            invokeOnClearedForTest(vm)

            withTimeout(3_000L) { discardDone.await() }
            assertTrue(
                "Expected fallback dispatcher thread, got ${discardThreadName.get()}",
                discardThreadName.get()?.startsWith("test-fallback-discard") == true
            )
            assertFalse("Staging dir must be deleted on onCleared", staged.stagingDir.exists())
        } finally {
            fallbackDispatcher.close()
            fallbackExecutor.shutdownNow()
        }
    }

    @Test
    fun protectedUndoMediaPathsAsync_usesStreamingExtractorOnParseDispatcherAndOutperformsFullParse() = runBlocking {
        val parseExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "test-parse-dispatcher")
        }
        val parseDispatcher = parseExecutor.asCoroutineDispatcher()
        try {
            val vm = InkPaperViewModel(app, autoSeed = false, parseDispatcher = parseDispatcher)
            val heavyStrokes = (0 until 60).map { s ->
                CanvasStroke(
                    id = "st_$s",
                    tool = BrushTool.FOUNTAIN_PEN.name,
                    colorArgb = 0xFF1F1C19L,
                    baseSize = 4f,
                    points = (0 until 80).map { p ->
                        StrokePoint(
                            x = (p % 20) * 0.04f,
                            y = (s % 20) * 0.04f,
                            pressure = 0.6f,
                            timestamp = 1_700_000_000_000L + s * 100L + p
                        )
                    }
                )
            }
            val photo1 = CollagePhotoItem(
                id = "ph1",
                filePath = "  /data/user/0/com.example/files/collage/p1.jpg  ",
                centerX = 0.3f,
                centerY = 0.4f,
                widthNorm = 0.4f,
                aspectRatio = 1.2f
            )
            val photo2 = CollagePhotoItem(
                id = "ph2",
                filePath = "/data/user/0/com.example/files/collage/p2.jpg",
                centerX = 0.6f,
                centerY = 0.7f,
                widthNorm = 0.3f,
                aspectRatio = 0.9f
            )
            val heavyJson = vm.repository.serializePageContent(
                PageContent(strokes = heavyStrokes, photos = listOf(photo1, photo2))
            )
            val deletedPage = PageEntity(
                id = "p_deleted_heavy",
                journalId = "j_1",
                pageIndex = 0,
                title = "重笔迹页",
                paperTemplate = PaperTemplate.PURE_WHITE.name,
                contentJson = heavyJson,
                updatedAt = 1_000L
            )
            setLastDeletedSnapshotForTest(
                vm,
                DeletedPagesSnapshot(journalId = "j_1", deletedPages = listOf(deletedPage))
            )

            val expectedPaths = vm.repository.parsePageContent(heavyJson)
                .photos
                .map { it.filePath.trim() }
                .filter { it.isNotEmpty() }
                .toSet()

            assertEquals(expectedPaths, vm.protectedUndoMediaPaths())
            assertEquals(expectedPaths, vm.protectedUndoMediaPathsAsync())

            // Warm up JIT for both paths before timing
            repeat(10) {
                vm.repository.parsePageContent(heavyJson)
                PagePhotoPathExtractor.extractPhotoFilePaths(heavyJson)
            }
            var streamingNs = 0L
            var fullParseNs = 0L
            repeat(20) {
                val t0 = System.nanoTime()
                assertEquals(2, vm.repository.parsePageContent(heavyJson).photos.size)
                fullParseNs += System.nanoTime() - t0

                val t1 = System.nanoTime()
                assertEquals(2, PagePhotoPathExtractor.extractPhotoFilePaths(heavyJson).size)
                streamingNs += System.nanoTime() - t1
            }

            println(
                "ProtectedMediaPathBenchmark: streaming=${String.format("%.2f", streamingNs / 1_000_000.0)}ms vs " +
                    "fullParse=${String.format("%.2f", fullParseNs / 1_000_000.0)}ms"
            )
            assertTrue(
                "Streaming extractor (${streamingNs}ns) should be faster than full Moshi parse (${fullParseNs}ns)",
                streamingNs < fullParseNs
            )
        } finally {
            parseDispatcher.close()
            parseExecutor.shutdownNow()
        }
    }

    @Test
    fun webDavOperations_whenCredentialDecryptionFails_checkOnBackgroundThreadAndBlockRequests() = runBlocking {
        val mainThread = Thread.currentThread()
        val workingCipher = SecretKeyAesGcmCipher()
        val seedStore = WebDavCredentialStore(app, workingCipher)
        assertTrue(seedStore.savePasswordAsync("saved-secret"))

        val decryptThreads = CopyOnWriteArrayList<Thread>()
        val failingCipher = object : CredentialCipher {
            override fun encrypt(plaintext: String): String? = null
            override fun decrypt(ciphertext: String): String? {
                decryptThreads.add(Thread.currentThread())
                return null
            }
        }
        val failingStore = WebDavCredentialStore(app, failingCipher)
        val prefs = PreferencesRepository(app, failingStore)

        val networkCalls = AtomicInteger(0)
        val countingClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                networkCalls.incrementAndGet()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("".toResponseBody("text/plain".toMediaType()))
                    .build()
            }
            .build()

        val vm = InkPaperViewModel(
            application = app,
            autoSeed = false,
            httpClient = countingClient,
            parseDispatcher = Dispatchers.Default,
            preferencesRepository = prefs
        )

        val snackbars = CopyOnWriteArrayList<SnackbarEvent>()
        val collectJob = launch(Dispatchers.Unconfined) {
            vm.snackbarEvent.collect { snackbars.add(it) }
        }

        try {
            vm.testWebDavConnection("https://dav.example.com/dav", "alice", "")
            withTimeout(3_000L) { while (snackbars.size < 1) delay(10) }

            failingStore.invalidateCacheForTest()
            vm.syncUploadWebDav("https://dav.example.com/dav", "alice", "")
            withTimeout(3_000L) { while (snackbars.size < 2) delay(10) }

            failingStore.invalidateCacheForTest()
            vm.syncDownloadWebDav("https://dav.example.com/dav", "alice", "")
            withTimeout(3_000L) { while (snackbars.size < 3) delay(10) }

            assertEquals(3, snackbars.size)
            assertTrue(snackbars.all { it.message == "已保存密码解密失败，请重新输入并测试连接" })
            assertEquals("No network requests should be made when credential decryption fails", 0, networkCalls.get())
            assertTrue("Expected decrypt calls on IO thread", decryptThreads.size >= 3)
            assertTrue(
                "All credential decrypt checks must run off main thread",
                decryptThreads.none { it == mainThread }
            )
        } finally {
            collectJob.cancel()
            seedStore.clearPassword()
        }
    }

    @Test
    fun webDavOperations_whenBusy_doNotLaunchDuplicateCredentialCheck() = runBlocking {
        val workingCipher = SecretKeyAesGcmCipher()
        val seedStore = WebDavCredentialStore(app, workingCipher)
        assertTrue(seedStore.savePasswordAsync("saved-secret"))

        val decryptEntered = CountDownLatch(1)
        val releaseDecrypt = CountDownLatch(1)
        val decryptCount = AtomicInteger(0)
        val blockingCipher = object : CredentialCipher {
            override fun encrypt(plaintext: String): String? = workingCipher.encrypt(plaintext)
            override fun decrypt(ciphertext: String): String? {
                decryptCount.incrementAndGet()
                decryptEntered.countDown()
                releaseDecrypt.await(3, TimeUnit.SECONDS)
                return null
            }
        }
        val store = WebDavCredentialStore(app, blockingCipher)
        val prefs = PreferencesRepository(app, store)
        val vm = InkPaperViewModel(
            application = app,
            autoSeed = false,
            parseDispatcher = Dispatchers.Default,
            preferencesRepository = prefs
        )

        val snackbars = CopyOnWriteArrayList<SnackbarEvent>()
        val collectJob = launch(Dispatchers.Unconfined) {
            vm.snackbarEvent.collect { snackbars.add(it) }
        }

        try {
            vm.testWebDavConnection("https://dav.example.com/dav", "alice", "")
            assertTrue("First credential check should start on background thread", decryptEntered.await(3, TimeUnit.SECONDS))

            // Second rapid clicks while first check is in progress must hit busy guard on main thread
            vm.syncUploadWebDav("https://dav.example.com/dav", "alice", "")
            vm.syncDownloadWebDav("https://dav.example.com/dav", "alice", "")

            assertEquals(1, decryptCount.get())
            assertTrue(snackbars.size >= 2)

            releaseDecrypt.countDown()
            withTimeout(3_000L) {
                while (snackbars.none { it.message == "已保存密码解密失败，请重新输入并测试连接" }) {
                    delay(10)
                }
            }
            assertEquals("Busy guard must prevent duplicate credential checks", 1, decryptCount.get())
        } finally {
            releaseDecrypt.countDown()
            collectJob.cancel()
            seedStore.clearPassword()
        }
    }

    @Test
    fun webDavCredentialStore_asyncSaveAndRead_runOffMainThreadAndReuseCache() = runBlocking {
        val mainThread = Thread.currentThread()
        val encryptThread = AtomicReference<Thread>()
        val decryptThread = AtomicReference<Thread>()
        val decryptCalls = AtomicInteger(0)
        val delegate = SecretKeyAesGcmCipher()
        val recordingCipher = object : CredentialCipher {
            override fun encrypt(plaintext: String): String? {
                encryptThread.set(Thread.currentThread())
                return delegate.encrypt(plaintext)
            }

            override fun decrypt(ciphertext: String): String? {
                decryptThread.set(Thread.currentThread())
                decryptCalls.incrementAndGet()
                return delegate.decrypt(ciphertext)
            }
        }
        val store = WebDavCredentialStore(app, recordingCipher)
        try {
            assertTrue(store.savePasswordAsync("async-pass-1"))
            assertNotEquals(mainThread, encryptThread.get())
            assertEquals(WebDavPasswordReadResult.Decrypted("async-pass-1"), store.readPasswordStateAsync())
            assertEquals("Write-through cache should avoid immediate decrypt", 0, decryptCalls.get())

            store.invalidateCacheForTest()
            assertEquals(WebDavPasswordReadResult.Decrypted("async-pass-1"), store.readPasswordStateAsync())
            assertEquals(1, decryptCalls.get())
            assertNotEquals(mainThread, decryptThread.get())
        } finally {
            store.clearPassword()
        }
    }
}
