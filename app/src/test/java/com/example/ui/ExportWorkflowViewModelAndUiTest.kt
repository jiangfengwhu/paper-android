package com.example.ui

import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.ExportProgressOverlay
import com.example.ExportShareFallbackDialog
import com.example.copyExportImageToClipboard
import com.example.saveExportImageToGallery
import com.example.data.local.JournalEntity
import com.example.data.local.PageEntity
import com.example.data.local.StudioSettings
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.engine.ExportEngine
import com.example.engine3d.SceneHudSnapshot
import com.example.engine3d.SceneMode
import com.example.ui.theme.InkPaperTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.util.Random
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class ExportWorkflowViewModelAndUiTest {

    @get:Rule
    val composeRule = createComposeRule()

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

    private fun pumpUntil(timeoutMs: Long = 5_000, predicate: () -> Boolean) = runBlocking {
        withTimeout(timeoutMs) {
            while (!predicate()) {
                testDispatcher.scheduler.runCurrent()
                Thread.sleep(10)
            }
        }
    }

    private fun sampleJournal(id: String = "j_1", title: String = "旅行手账"): JournalEntity = JournalEntity(
        id = id,
        title = title,
        coverType = "BUILTIN",
        coverValue = "cloth_espresso",
        defaultTemplate = PaperTemplate.PURE_WHITE.name,
        sortOrder = 0,
        createdAt = 1000L,
        updatedAt = 2000L
    )

    private fun samplePage(id: String, index: Int): PageEntity = PageEntity(
        id = id,
        journalId = "j_1",
        pageIndex = index,
        title = "第 ${index + 1} 页",
        paperTemplate = PaperTemplate.PURE_WHITE.name,
        paperGrainEnabled = false,
        contentJson = "{}",
        updatedAt = 2000L + index
    )

    @Test
    fun exportCurrentPage_whenNoActivePage_emitsChineseFeedbackInsteadOfSilentReturn() = runBlocking {
        val vm = InkPaperViewModel(application, autoSeed = false)
        val snackbars = mutableListOf<SnackbarEvent>()
        val collector = launch(Dispatchers.Unconfined) {
            vm.snackbarEvent.collect { snackbars += it }
        }

        vm.exportCurrentPage(asPng = true, transparentBackground = false)
        testDispatcher.scheduler.runCurrent()

        assertTrue("Expected non-empty snackbar", snackbars.isNotEmpty())
        assertTrue(
            "Expected Chinese empty-page guidance, got ${snackbars.first().message}",
            snackbars.first().message.contains("没有可导出的画页")
        )
        assertNull(vm.exportProgress.value)
        collector.cancel()
    }

    @Test
    fun exportJournalPdf_whenEmpty_showsChineseSnackbarAndDoesNotInvokeExporter() = runBlocking {
        val vm = InkPaperViewModel(application, autoSeed = false)
        val exportCalls = AtomicInteger(0)
        vm.journalPagesLoader = { emptyList() }
        vm.journalPdfExporter = { _, _, _, _ ->
            exportCalls.incrementAndGet()
            Result.failure(AssertionError("Exporter must not be called for empty journal"))
        }

        val snackbars = mutableListOf<SnackbarEvent>()
        val collector = launch(Dispatchers.Unconfined) {
            vm.snackbarEvent.collect { snackbars += it }
        }

        vm.exportJournalPdf(sampleJournal(), twoPageSpread = false)
        pumpUntil { snackbars.isNotEmpty() && vm.exportProgress.value == null }

        assertEquals(0, exportCalls.get())
        assertTrue(snackbars.any { it.message.contains("暂无可导出的画页") })
        collector.cancel()
    }

    @Test
    fun exportJournalPdf_preventsReEntryUpdatesPerPageProgressAndSupportsCancellation() = runBlocking {
        val vm = InkPaperViewModel(application, autoSeed = false)
        val started = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val exporterCalls = AtomicInteger(0)

        vm.journalPagesLoader = { listOf(samplePage("p1", 0), samplePage("p2", 1), samplePage("p3", 2)) }
        vm.journalPdfExporter = { _, pages, _, onProgress ->
            exporterCalls.incrementAndGet()
            onProgress?.invoke(1, pages.size)
            started.complete(Unit)
            gate.await()
            val out = File.createTempFile("vm_pdf_", ".pdf").apply { deleteOnExit() }
            Result.success(ExportEngine.ExportFileResult(file = out))
        }

        val snackbars = mutableListOf<SnackbarEvent>()
        val collector = launch(Dispatchers.Unconfined) {
            vm.snackbarEvent.collect { snackbars += it }
        }

        val journal = sampleJournal()
        vm.exportJournalPdf(journal, twoPageSpread = false)
        pumpUntil { started.isCompleted }

        // Per-page progress must be reflected in exportProgress
        val progress = vm.exportProgress.value
        assertNotNull(progress)
        assertEquals(1, progress!!.currentPage)
        assertEquals(3, progress.totalPages)
        assertEquals("正在导出第 1 / 3 页", progress.stageMessage)
        assertTrue(vm.isBusy.value)

        // Second concurrent export call must be blocked (re-entry guard)
        vm.exportJournalPdf(journal, twoPageSpread = true)
        testDispatcher.scheduler.runCurrent()
        assertEquals("Re-entry export must be ignored", 1, exporterCalls.get())
        assertTrue(snackbars.any { it.message.contains("正在进行") })

        // Cancel active export -> clears state and notifies user
        vm.cancelActiveExport()
        testDispatcher.scheduler.runCurrent()

        assertNull(vm.exportProgress.value)
        assertFalse(vm.isBusy.value)
        assertTrue(snackbars.any { it.message.contains("已取消导出") })
        collector.cancel()
    }

    @Test
    fun exportSuccessWithMissingPhotos_notifiesUserExplicitly() = runBlocking {
        val vm = InkPaperViewModel(application, autoSeed = false)
        val outFile = File.createTempFile("vm_missing_photo_", ".png").apply {
            deleteOnExit()
            writeBytes(byteArrayOf(1, 2, 3))
        }
        vm.singlePageExporter = { _, _, _, _, _, _ ->
            Result.success(ExportEngine.ExportFileResult(file = outFile, totalPhotos = 2, failedPhotos = 1))
        }

        val snackbars = mutableListOf<SnackbarEvent>()
        val events = mutableListOf<ExportResultEvent>()
        val snackJob = launch(Dispatchers.Unconfined) { vm.snackbarEvent.collect { snackbars += it } }
        val exportJob = launch(Dispatchers.Unconfined) { vm.exportEvent.collect { events += it } }

        vm.exportPageEntity(samplePage("p1", 0), asPng = true, transparentBackground = false)
        pumpUntil { events.isNotEmpty() && vm.exportProgress.value == null }

        assertEquals(1, events.first().failedPhotos)
        assertTrue(
            "Should warn user about missing photos, got ${snackbars.map { it.message }}",
            snackbars.any { it.message.contains("1 张拼贴照片") && it.message.contains("缺失") }
        )
        snackJob.cancel()
        exportJob.cancel()
    }

    @Test
    fun shareFailureRecovery_supportsRetryShareAndSaveToLocalStream() = runBlocking {
        val vm = InkPaperViewModel(application, autoSeed = false)
        val payload = "PDF_CONTENT_BYTES_12345".toByteArray(Charsets.UTF_8)
        val exportedFile = File.createTempFile("share_fallback_", ".pdf").apply {
            deleteOnExit()
            writeBytes(payload)
        }
        val event = ExportResultEvent(
            file = exportedFile,
            mimeType = "application/pdf",
            label = "单页高清 PDF"
        )

        val reEmitted = mutableListOf<ExportResultEvent>()
        val snackbars = mutableListOf<SnackbarEvent>()
        val exportJob = launch(Dispatchers.Unconfined) { vm.exportEvent.collect { reEmitted += it } }
        val snackJob = launch(Dispatchers.Unconfined) { vm.snackbarEvent.collect { snackbars += it } }

        // 1. Share fails -> enters shareFailureExport recovery state
        vm.onExportShareFailed(event)
        assertEquals(event, vm.shareFailureExport.value)

        // 2. Retry share -> clears recovery state and re-emits ExportResultEvent
        vm.retryShareFailedExport()
        assertNull(vm.shareFailureExport.value)
        assertEquals(1, reEmitted.size)
        assertEquals(event, reEmitted.first())

        // 3. Share fails again -> user chooses Save to Local via SAF OutputStream
        vm.onExportShareFailed(event)
        val targetStream = ByteArrayOutputStream()
        vm.saveExportFileToStream(event, targetStream)
        pumpUntil { vm.shareFailureExport.value == null && snackbars.isNotEmpty() }

        assertArrayEquals(payload, targetStream.toByteArray())
        assertTrue(snackbars.any { it.message.contains("已保存到本地") })

        exportJob.cancel()
        snackJob.cancel()
    }

    @Test
    fun exportProgressOverlay_blocksUnderlyingClicksShowsProgressAndTriggersCancel() {
        var underlyingClicks = 0
        var cancelClicks = 0

        composeRule.setContent {
            InkPaperTheme {
                Box(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clickable { underlyingClicks++ }
                            .testTag("underlying_target")
                    )
                    ExportProgressOverlay(
                        state = ExportProgressState(
                            stageMessage = "正在导出第 2 / 5 页",
                            currentPage = 2,
                            totalPages = 5,
                            cancellable = true
                        ),
                        onCancel = { cancelClicks++ },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }

        composeRule.onNodeWithTag("export_progress_overlay").assertIsDisplayed()
        composeRule.onNodeWithTag("export_progress_message").assertTextEquals("正在导出第 2 / 5 页")
        composeRule.onNodeWithTag("export_progress_bar").assertIsDisplayed()

        // Tapping the overlay backdrop must consume touches and never reach underlying content
        composeRule.onNodeWithTag("export_progress_scrim").performClick()
        assertEquals(0, underlyingClicks)

        // Clicking Cancel triggers onCancel
        composeRule.onNodeWithTag("export_cancel_button").performClick()
        assertEquals(1, cancelClicks)
    }

    @Test
    fun exportShareFallbackDialog_offersSaveLocalAndRetryShareActions() {
        var saveLocalClicks = 0
        var retryClicks = 0
        var dismissClicks = 0
        val dummyFile = File("/tmp/InkPaper_Test.pdf")

        composeRule.setContent {
            InkPaperTheme {
                ExportShareFallbackDialog(
                    event = ExportResultEvent(
                        file = dummyFile,
                        mimeType = "application/pdf",
                        label = "单页高清 PDF",
                        failedPhotos = 2
                    ),
                    onSaveToLocal = { saveLocalClicks++ },
                    onRetryShare = { retryClicks++ },
                    onDismiss = { dismissClicks++ }
                )
            }
        }

        composeRule.onNodeWithTag("export_share_fallback_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("无法唤起系统分享").assertIsDisplayed()
        composeRule.onNodeWithTag("export_save_local_button").performClick()
        composeRule.onNodeWithTag("export_retry_share_button").performClick()
        composeRule.onNodeWithTag("export_fallback_dismiss_button").performClick()

        assertEquals(1, saveLocalClicks)
        assertEquals(1, retryClicks)
        assertEquals(1, dismissClicks)
    }

    @Test
    fun canvasExportSheet_displaysDynamicResolutionAndAccessibleSwitchRow() {
        val landscapeRatio = 16f / 9f
        val (expectedW, expectedH) = ExportEngine.computeSinglePageExportSize(landscapeRatio)
        var exportedAsPng: Boolean? = null
        var exportedTransparentBg: Boolean? = null

        composeRule.setContent {
            InkPaperTheme {
                com.example.ui.canvas.CanvasExportSheet(
                    canvasAspectRatio = landscapeRatio,
                    onDismiss = {},
                    onExportImage = { asPng, transparentBg ->
                        exportedAsPng = asPng
                        exportedTransparentBg = transparentBg
                    }
                )
            }
        }

        composeRule.onNodeWithTag("canvas_export_resolution_text")
            .assertIsDisplayed()
            .assertTextEquals("$expectedW × $expectedH 高清分辨率输出")

        val switchRow = composeRule.onNodeWithTag("canvas_export_transparent_bg_row")
        switchRow.assertIsDisplayed()
        switchRow.assert(
            androidx.compose.ui.test.SemanticsMatcher.expectValue(
                androidx.compose.ui.semantics.SemanticsProperties.Role,
                androidx.compose.ui.semantics.Role.Switch
            )
        )
        switchRow.assert(
            androidx.compose.ui.test.SemanticsMatcher.expectValue(
                androidx.compose.ui.semantics.SemanticsProperties.ToggleableState,
                androidx.compose.ui.state.ToggleableState.Off
            )
        )

        val allSwitchNodes = composeRule.onAllNodes(
            androidx.compose.ui.test.SemanticsMatcher.expectValue(
                androidx.compose.ui.semantics.SemanticsProperties.Role,
                androidx.compose.ui.semantics.Role.Switch
            )
        ).fetchSemanticsNodes()
        assertEquals("Expected single merged Switch node for transparent background row", 1, allSwitchNodes.size)

        switchRow.performClick()
        composeRule.waitForIdle()
        switchRow.assert(
            androidx.compose.ui.test.SemanticsMatcher.expectValue(
                androidx.compose.ui.semantics.SemanticsProperties.ToggleableState,
                androidx.compose.ui.state.ToggleableState.On
            )
        )

        composeRule.onNodeWithTag("canvas_export_png_button").performClick()
        assertEquals(true, exportedAsPng)
        assertEquals(true, exportedTransparentBg)
    }

    @Test
    fun canvasExportSheet_nullAspectRatioFallsBackToDefaultResolution() {
        val (defaultW, defaultH) = ExportEngine.computeSinglePageExportSize(null)
        composeRule.setContent {
            InkPaperTheme {
                com.example.ui.canvas.CanvasExportSheet(
                    onDismiss = {},
                    onExportImage = { _, _ -> }
                )
            }
        }

        composeRule.onNodeWithTag("canvas_export_resolution_text")
            .assertIsDisplayed()
            .assertTextEquals("$defaultW × $defaultH 高清分辨率输出")
    }

    @Test
    fun canvasExportSheet_saveToGalleryAndCopyImageButtonsDispatchActionsWithTransparentState() {
        val dispatched = mutableListOf<Triple<Boolean, Boolean, ExportAction>>()

        composeRule.setContent {
            InkPaperTheme {
                com.example.ui.canvas.CanvasExportSheet(
                    onDismiss = {},
                    onExportImage = { _, _ -> },
                    onExportImageWithAction = { asPng, transparentBg, action ->
                        dispatched += Triple(asPng, transparentBg, action)
                    }
                )
            }
        }

        composeRule.onNodeWithTag("canvas_export_save_gallery_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("canvas_export_copy_image_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("canvas_export_png_button").performClick()
        composeRule.onNodeWithTag("canvas_export_jpg_button").performClick()

        // Toggle transparent background on and verify quick actions forward transparentBg = true
        composeRule.onNodeWithTag("canvas_export_transparent_bg_row").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("canvas_export_save_gallery_button").performClick()
        composeRule.onNodeWithTag("canvas_export_copy_image_button").performClick()

        assertEquals(
            listOf(
                Triple(true, false, ExportAction.SAVE_TO_GALLERY),
                Triple(true, false, ExportAction.COPY_TO_CLIPBOARD),
                Triple(true, false, ExportAction.SHARE),
                Triple(false, false, ExportAction.SHARE),
                Triple(true, true, ExportAction.SAVE_TO_GALLERY),
                Triple(true, true, ExportAction.COPY_TO_CLIPBOARD)
            ),
            dispatched
        )
    }

    @Test
    fun exportPageEntity_propagatesExportActionToExportResultEventAndDefaultsToShare() = runBlocking {
        val vm = InkPaperViewModel(application, autoSeed = false)
        val outFile = File.createTempFile("vm_action_test_", ".png").apply {
            deleteOnExit()
            writeBytes(byteArrayOf(1, 2, 3, 4))
        }
        vm.singlePageExporter = { _, _, _, _, _, _ ->
            Result.success(ExportEngine.ExportFileResult(file = outFile))
        }

        val events = mutableListOf<ExportResultEvent>()
        val exportJob = launch(Dispatchers.Unconfined) { vm.exportEvent.collect { events += it } }

        vm.exportPageEntity(samplePage("p1", 0), asPng = true, transparentBackground = false)
        pumpUntil { events.size == 1 && vm.exportProgress.value == null }

        vm.exportPageEntity(
            samplePage("p1", 0),
            asPng = true,
            transparentBackground = true,
            action = ExportAction.SAVE_TO_GALLERY
        )
        pumpUntil { events.size == 2 && vm.exportProgress.value == null }

        vm.exportPageEntity(
            samplePage("p1", 0),
            asPng = true,
            transparentBackground = true,
            action = ExportAction.COPY_TO_CLIPBOARD
        )
        pumpUntil { events.size == 3 && vm.exportProgress.value == null }

        assertEquals(
            listOf(ExportAction.SHARE, ExportAction.SAVE_TO_GALLERY, ExportAction.COPY_TO_CLIPBOARD),
            events.map { it.action }
        )
        exportJob.cancel()
    }

    @Test
    fun copyExportImageToClipboard_setsFileProviderUriAndProtectsFromImmediateCacheEviction() {
        val exportDir = File(application.cacheDir, "exports").apply { mkdirs() }
        val copiedFile = File(exportDir, "InkPaper_Clipboard_Test.png").apply {
            writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47))
            deleteOnExit()
        }
        val otherFile = File(exportDir, "InkPaper_Old_Test.png").apply {
            writeBytes(byteArrayOf(1, 2, 3))
            deleteOnExit()
        }
        val event = ExportResultEvent(
            file = copiedFile,
            mimeType = "image/png",
            label = "高清 PNG",
            action = ExportAction.COPY_TO_CLIPBOARD
        )

        try {
            val result = copyExportImageToClipboard(application, event)
            assertTrue("Expected clipboard copy to succeed, got ${result.exceptionOrNull()}", result.isSuccess)

            val clipboard = application.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = clipboard.primaryClip
            assertNotNull("Expected primary clip to be populated", clip)
            assertEquals(1, clip!!.itemCount)
            val clipUri = clip.getItemAt(0).uri
            assertNotNull("Expected FileProvider content URI in ClipData", clipUri)
            assertEquals("content", clipUri!!.scheme)
            assertTrue(clipUri.authority!!.endsWith(".fileprovider"))

            // Subsequent cache cleanup with maxRetainedFiles = 0 must NOT delete the active clipboard file
            ExportEngine.cleanupExportCache(
                exportDir = exportDir,
                excludeFile = null,
                maxRetainedFiles = 0,
                maxAgeMillis = 0L,
                nowMillis = System.currentTimeMillis() + 10_000L
            )
            assertTrue("Copied export file must be protected from immediate cache eviction", copiedFile.exists())
            assertFalse("Unprotected stale export file should be cleaned up", otherFile.exists())
        } finally {
            ExportEngine.protectClipboardExportFile(null)
            copiedFile.delete()
            otherFile.delete()
            runCatching {
                val cacheField = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache")
                cacheField.isAccessible = true
                (cacheField.get(null) as? MutableMap<*, *>)?.clear()
            }
        }
    }

    @Test
    fun saveExportImageToGallery_belowAndroid10ReturnsFailureForSmoothSafFallback() {
        val dummyFile = File.createTempFile("gallery_fallback_", ".png").apply {
            writeBytes(byteArrayOf(1, 2, 3))
            deleteOnExit()
        }
        val event = ExportResultEvent(
            file = dummyFile,
            mimeType = "image/png",
            label = "高清 PNG",
            action = ExportAction.SAVE_TO_GALLERY
        )

        val result = saveExportImageToGallery(application, event, sdkInt = 28)
        assertTrue("Expected API < 29 to return failure so caller falls back to SAF", result.isFailure)
    }

    @Test
    fun exportInkPaperBackup_whenCancelled_doesNotEmitBackupExportFailureSnackbar() = runBlocking {
        val vm = InkPaperViewModel(application, autoSeed = false)
        val coversDir = File(application.filesDir, "covers").apply { mkdirs() }
        val coverFile = File(coversDir, "backup_cancel_test_cover.bin").apply {
            val bytes = ByteArray(128 * 1024)
            Random(7L).nextBytes(bytes)
            writeBytes(bytes)
        }
        val journal = vm.repository.createJournal(
            title = "取消备份导出测试",
            coverType = "CUSTOM_PHOTO",
            coverValue = coverFile.absolutePath,
            defaultTemplate = PaperTemplate.PURE_WHITE
        )

        val snackbars = mutableListOf<SnackbarEvent>()
        val snackJob = launch(Dispatchers.Unconfined) {
            vm.snackbarEvent.collect { snackbars += it }
        }

        val writeStarted = CountDownLatch(1)
        val releaseWrite = CountDownLatch(1)
        val streamClosed = CountDownLatch(1)
        val blockingOutput = object : OutputStream() {
            override fun write(b: Int) {
                writeStarted.countDown()
                releaseWrite.await(5, TimeUnit.SECONDS)
            }

            override fun write(b: ByteArray, off: Int, len: Int) {
                writeStarted.countDown()
                releaseWrite.await(5, TimeUnit.SECONDS)
            }

            override fun close() {
                streamClosed.countDown()
            }
        }

        try {
            vm.exportInkPaperBackup(blockingOutput)
            pumpUntil { writeStarted.count == 0L }

            vm.cancelActiveSyncOperation()
            testDispatcher.scheduler.runCurrent()

            releaseWrite.countDown()
            assertTrue("Expected cancelled backup stream to close", streamClosed.await(5, TimeUnit.SECONDS))
            // Drain any pending main-thread continuations from the cancelled coroutine
            repeat(5) {
                testDispatcher.scheduler.runCurrent()
                Thread.sleep(10)
            }

            assertNull(vm.syncOperationState.value)
            assertFalse(vm.isBusy.value)
            assertTrue(
                "Expected cancel snackbar, got ${snackbars.map { it.message }}",
                snackbars.any { it.message.contains("已取消当前操作") }
            )
            assertFalse(
                "Cancelled backup export must NOT emit failure snackbar, got ${snackbars.map { it.message }}",
                snackbars.any { it.message.contains("备份导出失败") }
            )
        } finally {
            releaseWrite.countDown()
            snackJob.cancel()
            vm.repository.permanentlyDeleteJournal(journal.id)
            coverFile.delete()
        }
    }

    @Test
    fun cancelActiveExport_thenImmediatelyStartNewExport_oldFinallyDoesNotClearNewProgressOrLock() = runBlocking {
        val vm = InkPaperViewModel(application, autoSeed = false)
        val firstStarted = CompletableDeferred<Unit>()
        val firstGate = CompletableDeferred<Unit>()
        val oldFinallyReached = CompletableDeferred<Unit>()
        val releaseOldFinally = CompletableDeferred<Unit>()
        val secondStarted = CompletableDeferred<Unit>()
        val secondGate = CompletableDeferred<Unit>()
        val exporterCalls = AtomicInteger(0)

        vm.journalPagesLoader = { listOf(samplePage("p1", 0), samplePage("p2", 1)) }
        vm.journalPdfExporter = { _, pages, _, onProgress ->
            val callNum = exporterCalls.incrementAndGet()
            if (callNum == 1) {
                onProgress?.invoke(1, pages.size)
                firstStarted.complete(Unit)
                try {
                    firstGate.await()
                } finally {
                    withContext(NonCancellable) {
                        oldFinallyReached.complete(Unit)
                        releaseOldFinally.await()
                    }
                }
            } else {
                onProgress?.invoke(1, pages.size)
                secondStarted.complete(Unit)
                secondGate.await()
            }
            val out = File.createTempFile("vm_pdf_race_", ".pdf").apply { deleteOnExit() }
            Result.success(ExportEngine.ExportFileResult(file = out))
        }

        val snackbars = mutableListOf<SnackbarEvent>()
        val snackJob = launch(Dispatchers.Unconfined) {
            vm.snackbarEvent.collect { snackbars += it }
        }

        try {
            val journal = sampleJournal()
            vm.exportJournalPdf(journal, twoPageSpread = false)
            pumpUntil { firstStarted.isCompleted }

            // Cancel first export; its unwinding pauses inside exporter's NonCancellable finally
            vm.cancelActiveExport()
            pumpUntil { oldFinallyReached.isCompleted }

            // Immediately launch second export while first coroutine hasn't run VM's finally yet
            vm.exportJournalPdf(journal, twoPageSpread = true)
            pumpUntil { secondStarted.isCompleted }

            // Now let first coroutine unwind and execute its VM finally block
            releaseOldFinally.complete(Unit)
            repeat(5) {
                testDispatcher.scheduler.runCurrent()
                Thread.sleep(10)
            }

            // Second export's progress overlay and concurrency lock must remain intact
            assertNotNull("Old export finally must not clear new export progress", vm.exportProgress.value)
            assertTrue("isBusy must remain true for active second export", vm.isBusy.value)

            // Third concurrent export must still be rejected by activeExportJob mutex
            vm.exportJournalPdf(journal, twoPageSpread = false)
            testDispatcher.scheduler.runCurrent()
            assertEquals("Third concurrent export must be blocked while second is active", 2, exporterCalls.get())
            assertTrue(snackbars.any { it.message.contains("正在进行") })

            // Completing second export cleans up normally
            secondGate.complete(Unit)
            pumpUntil { vm.exportProgress.value == null && !vm.isBusy.value }
        } finally {
            firstGate.complete(Unit)
            releaseOldFinally.complete(Unit)
            secondGate.complete(Unit)
            snackJob.cancel()
        }
    }

    @Test
    fun cancelActiveSyncOperation_thenImmediatelyStartNewBackupExport_oldFinallyDoesNotClearNewProgressOrLock() = runBlocking {
        val vm = InkPaperViewModel(application, autoSeed = false)
        val coversDir = File(application.filesDir, "covers").apply { mkdirs() }
        val coverFile = File(coversDir, "sync_race_test_cover.bin").apply {
            val bytes = ByteArray(128 * 1024)
            Random(13L).nextBytes(bytes)
            writeBytes(bytes)
        }
        val journal = vm.repository.createJournal(
            title = "同步取消重入测试",
            coverType = "CUSTOM_PHOTO",
            coverValue = coverFile.absolutePath,
            defaultTemplate = PaperTemplate.PURE_WHITE
        )

        val snackbars = mutableListOf<SnackbarEvent>()
        val snackJob = launch(Dispatchers.Unconfined) {
            vm.snackbarEvent.collect { snackbars += it }
        }

        val firstStarted = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val firstClosed = CountDownLatch(1)
        val firstStream = object : OutputStream() {
            override fun write(b: Int) {
                firstStarted.countDown()
                releaseFirst.await(5, TimeUnit.SECONDS)
            }

            override fun write(b: ByteArray, off: Int, len: Int) {
                firstStarted.countDown()
                releaseFirst.await(5, TimeUnit.SECONDS)
            }

            override fun close() {
                firstClosed.countDown()
            }
        }

        val secondStarted = CountDownLatch(1)
        val releaseSecond = CountDownLatch(1)
        val secondStream = object : OutputStream() {
            override fun write(b: Int) {
                secondStarted.countDown()
                releaseSecond.await(5, TimeUnit.SECONDS)
            }

            override fun write(b: ByteArray, off: Int, len: Int) {
                secondStarted.countDown()
                releaseSecond.await(5, TimeUnit.SECONDS)
            }
        }

        try {
            vm.exportInkPaperBackup(firstStream)
            pumpUntil { firstStarted.count == 0L }

            // Cancel first backup export and immediately start second while first is still unwinding
            vm.cancelActiveSyncOperation()
            testDispatcher.scheduler.runCurrent()

            vm.exportInkPaperBackup(secondStream)
            pumpUntil { secondStarted.count == 0L }

            // Release first stream so old coroutine exits and runs its finally block
            releaseFirst.countDown()
            assertTrue("Expected first backup stream to close", firstClosed.await(5, TimeUnit.SECONDS))
            repeat(5) {
                testDispatcher.scheduler.runCurrent()
                Thread.sleep(10)
            }

            // Second sync operation's progress overlay and concurrency lock must remain intact
            assertNotNull("Old sync finally must not clear new sync progress", vm.syncOperationState.value)
            assertEquals(SyncOperationType.BACKUP_EXPORT, vm.syncOperationState.value?.type)
            assertTrue("isBusy must remain true for active second sync task", vm.isBusy.value)
            assertFalse(
                "Cancelled first backup export must not emit failure snackbar",
                snackbars.any { it.message.contains("备份导出失败") }
            )

            // Third concurrent sync call must still be blocked by activeSyncJob mutex
            val thirdStreamClosed = CountDownLatch(1)
            vm.exportInkPaperBackup(object : OutputStream() {
                override fun write(b: Int) {}
                override fun close() {
                    thirdStreamClosed.countDown()
                }
            })
            testDispatcher.scheduler.runCurrent()
            assertTrue("Blocked third backup stream should be closed immediately", thirdStreamClosed.await(2, TimeUnit.SECONDS))
            assertTrue(
                "Expected busy guard snackbar, got ${snackbars.map { it.message }}",
                snackbars.any { it.message == InkPaperViewModel.BUSY_SYNC_OR_EXPORT_MESSAGE }
            )

            // Release second backup export and verify clean completion
            releaseSecond.countDown()
            pumpUntil { vm.syncOperationState.value == null && !vm.isBusy.value }
            assertTrue(
                "Expected second backup export success snackbar, got ${snackbars.map { it.message }}",
                snackbars.any { it.message.contains("已导出 .inkpaper 整库备份") }
            )
        } finally {
            releaseFirst.countDown()
            releaseSecond.countDown()
            snackJob.cancel()
            vm.repository.permanentlyDeleteJournal(journal.id)
            coverFile.delete()
        }
    }

    @Test
    fun pagesHudOverlay_exportSheetDisplaysSharedSinglePageControlsAndPdfSectionAndForwardsActions() {
        val journal = sampleJournal("j_pages_export")
        val landscapeRatio = 16f / 9f
        val (expectedW, expectedH) = ExportEngine.computeSinglePageExportSize(landscapeRatio)
        val focusedPage = samplePage("p_focused", 0).copy(
            journalId = journal.id,
            title = "风景速写",
            contentJson = """{"canvasAspectRatio":$landscapeRatio}"""
        )
        data class ExportCall(
            val pageId: String,
            val asPng: Boolean,
            val transparentBg: Boolean,
            val action: ExportAction
        )
        val imageExports = mutableListOf<ExportCall>()
        val pdfExports = mutableListOf<Pair<String, Boolean>>()

        composeRule.setContent {
            InkPaperTheme {
                PagesHudOverlay(
                    hud = SceneHudSnapshot(
                        mode = SceneMode.FAN_SPREAD,
                        focusedJournalIndex = 0,
                        focusedJournalId = journal.id,
                        currentPageIndex = 0,
                        openProgress = 1f,
                        gridFanBlend = 0f,
                        canvasZoomProgress = 0f
                    ),
                    journal = journal,
                    pages = listOf(focusedPage),
                    allJournals = listOf(journal),
                    settings = StudioSettings(),
                    parsePageContent = { PageContent(canvasAspectRatio = landscapeRatio) },
                    onBackToShelf = {},
                    onToggleGridAndFan = {},
                    onSetMultiSelect = {},
                    onScrollToFanPage = {},
                    onOpenJournal = {},
                    onOpenPageDirect = { _, _ -> },
                    onCreatePageAfter = { _, _ -> },
                    onCreatePageWithPhoto = {},
                    onCreatePageWithNote = { _, _ -> },
                    onDuplicatePage = {},
                    onDuplicatePages = {},
                    onDeletePage = {},
                    onDeletePages = {},
                    onReorderPage = { _, _ -> },
                    onMovePageToJournal = { _, _ -> },
                    onMovePagesToJournal = { _, _ -> },
                    onApplyTemplate = { _, _, _ -> },
                    onToggleGrain = { _, _ -> },
                    onSetPageTint = { _, _ -> },
                    onExportPageImage = { _, _, _ -> },
                    onExportPageImageWithAction = { page, asPng, transparentBg, action ->
                        imageExports += ExportCall(page.id, asPng, transparentBg, action)
                    },
                    onExportPdf = { j, spread -> pdfExports += j.id to spread },
                    onReportSafeAreaRatios = { _, _ -> },
                    onTogglePalmRejection = {},
                    onToggleRewind = {},
                    onToggleSmartShape = {},
                    onToggleBarrelEraser = {},
                    onSelectStylusPreset = {},
                    onTriggerBackupExport = {},
                    onTriggerBackupImport = {},
                    onUploadWebDav = { _, _, _ -> },
                    onDownloadWebDav = { _, _, _ -> }
                )
            }
        }

        // Open export sheet and verify dynamic resolution preview, shared single-page actions, and PDF section
        composeRule.onNodeWithTag("pages_export_pdf_button").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("canvas_export_resolution_text")
            .assertIsDisplayed()
            .assertTextEquals("$expectedW × $expectedH 高清分辨率输出")
        composeRule.onNodeWithTag("canvas_export_transparent_bg_row").assertIsDisplayed()
        composeRule.onNodeWithTag("canvas_export_png_button").assertIsDisplayed()
        composeRule.onNodeWithTag("canvas_export_jpg_button").assertIsDisplayed()
        composeRule.onNodeWithTag("canvas_export_save_gallery_button").assertIsDisplayed()
        composeRule.onNodeWithTag("canvas_export_copy_image_button").assertIsDisplayed()
        composeRule.onNodeWithText("整本高清 PDF").assertIsDisplayed()
        composeRule.onNodeWithText("单页排版 PDF").assertIsDisplayed()
        composeRule.onNodeWithText("双页装订 PDF").assertIsDisplayed()

        // Toggle transparent background ON -> Share PNG forwards transparentBg = true, SHARE
        composeRule.onNodeWithTag("canvas_export_transparent_bg_row").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("canvas_export_png_button").performClick()
        composeRule.waitForIdle()

        // Re-open -> Toggle transparent background ON -> Share JPG forces transparentBg = false
        composeRule.onNodeWithTag("pages_export_pdf_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("canvas_export_transparent_bg_row").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("canvas_export_jpg_button").performClick()
        composeRule.waitForIdle()

        // Re-open -> Toggle transparent background ON -> Save to Gallery forwards SAVE_TO_GALLERY + transparentBg = true
        composeRule.onNodeWithTag("pages_export_pdf_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("canvas_export_transparent_bg_row").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("canvas_export_save_gallery_button").performClick()
        composeRule.waitForIdle()

        // Re-open -> Copy Image with default transparentBg = false forwards COPY_TO_CLIPBOARD
        composeRule.onNodeWithTag("pages_export_pdf_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("canvas_export_copy_image_button").performClick()
        composeRule.waitForIdle()

        // Re-open -> Full journal PDF export remains wired
        composeRule.onNodeWithTag("pages_export_pdf_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("双页装订 PDF").performClick()
        composeRule.waitForIdle()

        assertEquals(
            listOf(
                ExportCall(focusedPage.id, asPng = true, transparentBg = true, action = ExportAction.SHARE),
                ExportCall(focusedPage.id, asPng = false, transparentBg = false, action = ExportAction.SHARE),
                ExportCall(focusedPage.id, asPng = true, transparentBg = true, action = ExportAction.SAVE_TO_GALLERY),
                ExportCall(focusedPage.id, asPng = true, transparentBg = false, action = ExportAction.COPY_TO_CLIPBOARD)
            ),
            imageExports
        )
        assertEquals(listOf(journal.id to true), pdfExports)
    }
}
