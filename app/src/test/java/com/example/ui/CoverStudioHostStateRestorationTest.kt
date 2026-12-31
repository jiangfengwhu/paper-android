package com.example.ui

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.core.app.ActivityOptionsCompat
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import com.example.R
import com.example.data.local.JournalEntity
import com.example.data.local.StudioSettings
import com.example.data.model.PaperTemplate
import com.example.engine3d.SceneHudSnapshot
import com.example.engine3d.SceneMode
import com.example.ui.components.CAMERA_TEMP_DIR_NAME
import com.example.ui.components.cleanupCameraTempFilesNow
import com.example.ui.components.cleanupStaleCameraTempFiles
import com.example.ui.components.createCameraTempPhotoFile
import com.example.ui.theme.InkPaperTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class CoverStudioHostStateRestorationTest {

    @get:Rule
    val composeRule = createComposeRule()

    @After
    fun tearDown() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        File(context.cacheDir, CAMERA_TEMP_DIR_NAME).deleteRecursively()
        clearFileProviderCache()
    }

    private fun clearFileProviderCache() {
        runCatching {
            val field = FileProvider::class.java.getDeclaredField("sCache")
            field.isAccessible = true
            val cache = field.get(null) as? MutableMap<*, *>
            cache?.clear()
        }
    }

    private fun prepareCameraEnvironment() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        val shadowPm = shadowOf(app.packageManager)
        val cameraComponent = ComponentName("com.android.camera", "com.android.camera.CameraActivity")
        shadowPm.addActivityIfNotPresent(cameraComponent)
        shadowPm.addIntentFilterForActivity(
            cameraComponent,
            IntentFilter(MediaStore.ACTION_IMAGE_CAPTURE).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
            }
        )
    }

    private fun sampleJournal(
        id: String = "j-1",
        title: String = "京都速写",
        sortOrder: Int = 0,
        updatedAt: Long = 2000L,
        coverShowTitle: Boolean = false
    ): JournalEntity = JournalEntity(
        id = id,
        title = title,
        coverType = "BUILTIN",
        coverValue = "cloth_espresso",
        defaultTemplate = PaperTemplate.CREAM_JOURNAL.name,
        sortOrder = sortOrder,
        createdAt = 1000L,
        updatedAt = updatedAt,
        coverCropScale = 1.25f,
        coverCropOffsetX = 0.08f,
        coverCropOffsetY = -0.04f,
        coverShowTitle = coverShowTitle
    )

    private class DeferredTakePictureRegistry(
        private val context: Context
    ) : ActivityResultRegistry() {
        var pendingRequestCode: Int? = null
        var launchedUri: Uri? = null
        var createdTempFile: File? = null

        override fun <I : Any?, O : Any?> onLaunch(
            requestCode: Int,
            contract: ActivityResultContract<I, O>,
            input: I,
            options: ActivityOptionsCompat?
        ) {
            if (contract is ActivityResultContracts.TakePicture) {
                pendingRequestCode = requestCode
                val uri = input as? Uri
                launchedUri = uri
                val fileName = uri?.lastPathSegment
                if (!fileName.isNullOrBlank()) {
                    val cameraDir = File(context.cacheDir, CAMERA_TEMP_DIR_NAME).apply { mkdirs() }
                    val targetFile = File(cameraDir, fileName)
                    targetFile.writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()))
                    createdTempFile = targetFile
                }
            }
        }

        fun dispatchPendingCameraSuccessIfAny() {
            val code = pendingRequestCode ?: return
            pendingRequestCode = null
            dispatchResult(code, true)
        }
    }

    @Test
    fun createCoverStudio_survivesRecreationWithDraftAndClearsOnConfirm() {
        val restorationTester = StateRestorationTester(composeRule)
        var createdTitle: String? = null
        var createdTemplate: PaperTemplate? = null
        val journal = sampleJournal()

        restorationTester.setContent {
            InkPaperTheme {
                SpaceHudOverlay(
                    hud = SceneHudSnapshot(
                        mode = SceneMode.SHELF,
                        focusedJournalIndex = 0,
                        focusedJournalId = journal.id,
                        openProgress = 0f
                    ),
                    journals = listOf(journal),
                    trashedJournals = emptyList(),
                    journalPageCounts = mapOf(journal.id to 2),
                    settings = StudioSettings(),
                    onSelectJournalFromSearch = {},
                    onOpenFocusedJournalGrid = {},
                    onOpenPageDirect = { _, _ -> },
                    onCreateJournal = { title, _, _, template ->
                        createdTitle = title
                        createdTemplate = template
                    },
                    onCreatePageWithPhotoInJournal = { _, _ -> },
                    onCreatePageWithNoteInJournal = { _, _, _ -> },
                    onUpdateJournal = { _, _, _, _ -> },
                    onDuplicateJournal = {},
                    onExportJournalPdf = { _, _ -> },
                    onMoveJournalOrder = { _, _ -> },
                    onTrashJournal = {},
                    onRestoreJournal = {},
                    onPermanentDeleteJournal = {},
                    onImportCustomCover = { _, _ -> },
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

        // Open create cover studio sheet and modify draft fields
        composeRule.onNodeWithTag("space_new_journal_fab").performClick()
        composeRule.onNodeWithTag("cover_studio_preview_card").assertIsDisplayed()
        composeRule.onNodeWithTag("journal_title_input").performTextReplacement("重建后保留标题")
        composeRule.onNodeWithTag("cover_studio_template_${PaperTemplate.DOT_GRID.name}")
            .performScrollTo()
            .performClick()

        // Emulate Activity recreation
        restorationTester.emulateSavedInstanceStateRestore()

        // Sheet must mount immediately on frame 1 with draft intact
        composeRule.onNodeWithTag("cover_studio_preview_card").assertIsDisplayed()
        composeRule.onNodeWithTag("journal_title_input").assertTextContains("重建后保留标题")

        // Confirm creates journal and clears persisted create state
        composeRule.onNodeWithTag("journal_confirm_button")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        assertEquals("重建后保留标题", createdTitle)
        assertEquals(PaperTemplate.DOT_GRID, createdTemplate)

        // Subsequent recreation must keep the sheet closed
        restorationTester.emulateSavedInstanceStateRestore()
        assertEquals(
            0,
            composeRule.onAllNodesWithTag("cover_studio_preview_card").fetchSemanticsNodes().size
        )
    }

    @Test
    fun editCoverStudio_mountsDuringEmptyRoomTransitionWindowAndRebindsToLatestJournal() {
        val restorationTester = StateRestorationTester(composeRule)
        val initialJournal = sampleJournal(id = "j-edit", title = "旧手帐标题", sortOrder = 1, updatedAt = 1000L)
        val latestJournal = initialJournal.copy(sortOrder = 9, updatedAt = 9999L)

        var journalsState by mutableStateOf(listOf(initialJournal))
        var countsState by mutableStateOf(mapOf(initialJournal.id to 3))
        var coverMenuToken by mutableIntStateOf(0)
        var simulateEmptyRoomOnNextRestore = false

        var updatedJournalArg: JournalEntity? = null
        var updatedTitleArg: String? = null
        var updatedShowTitleArg: Boolean? = null
        var requestedPagesForId: String? = null

        restorationTester.setContent {
            DisposableEffect(Unit) {
                onDispose {
                    if (simulateEmptyRoomOnNextRestore) {
                        simulateEmptyRoomOnNextRestore = false
                        journalsState = emptyList()
                        countsState = emptyMap()
                        requestedPagesForId = null
                    }
                }
            }
            InkPaperTheme {
                SpaceHudOverlay(
                    hud = SceneHudSnapshot(
                        mode = SceneMode.SHELF,
                        focusedJournalIndex = 0,
                        focusedJournalId = initialJournal.id,
                        openProgress = 0f
                    ),
                    coverMenuRequestToken = coverMenuToken,
                    journals = journalsState,
                    trashedJournals = emptyList(),
                    journalPageCounts = countsState,
                    settings = StudioSettings(),
                    onSelectJournalFromSearch = {},
                    onOpenFocusedJournalGrid = {},
                    onOpenPageDirect = { _, _ -> },
                    onCreateJournal = { _, _, _, _ -> },
                    onCreatePageWithPhotoInJournal = { _, _ -> },
                    onCreatePageWithNoteInJournal = { _, _, _ -> },
                    onUpdateJournal = { _, _, _, _ -> },
                    onUpdateJournalWithMeta = { journal, title, _, _, _, _, _, _, showTitle ->
                        updatedJournalArg = journal
                        updatedTitleArg = title
                        updatedShowTitleArg = showTitle
                    },
                    onRequestJournalPages = { requestedPagesForId = it },
                    onDuplicateJournal = {},
                    onExportJournalPdf = { _, _ -> },
                    onMoveJournalOrder = { _, _ -> },
                    onTrashJournal = {},
                    onRestoreJournal = {},
                    onPermanentDeleteJournal = {},
                    onImportCustomCover = { _, _ -> },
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

        // Open cover menu -> Edit cover studio
        coverMenuToken = 1
        composeRule.waitForIdle()
        composeRule.onNodeWithText("自定义封面与名称").performClick()
        composeRule.onNodeWithTag("cover_studio_preview_card").assertIsDisplayed()

        // Make unsaved edits to title and show-title switch
        composeRule.onNodeWithTag("journal_title_input").performTextReplacement("旋转后的新标题")
        composeRule.onNodeWithTag("cover_studio_show_title_switch")
            .performScrollTo()
            .performClick()
        composeRule.onNodeWithTag("cover_studio_show_title_switch").assertIsOn()

        // Simulate Activity recreation while Room list has not yet emitted (empty transition window)
        simulateEmptyRoomOnNextRestore = true
        restorationTester.emulateSavedInstanceStateRestore()

        // Frame 1 during transition window: sheet MUST stay mounted & preserve unsaved edits
        composeRule.onNodeWithTag("cover_studio_preview_card").assertIsDisplayed()
        composeRule.onNodeWithTag("journal_title_input").assertTextContains("旋转后的新标题")
        composeRule.onNodeWithTag("cover_studio_show_title_switch")
            .performScrollTo()
            .assertIsOn()
        assertEquals(initialJournal.id, requestedPagesForId)

        // Room finishes loading with the latest JournalEntity instance
        journalsState = listOf(latestJournal)
        countsState = mapOf(latestJournal.id to 3)
        composeRule.waitForIdle()

        // Confirm must bind to latestJournal and preserve unsaved edits
        composeRule.onNodeWithTag("journal_confirm_button")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        assertEquals(latestJournal, updatedJournalArg)
        assertEquals("旋转后的新标题", updatedTitleArg)
        assertEquals(true, updatedShowTitleArg)

        // State must be cleared after confirm
        restorationTester.emulateSavedInstanceStateRestore()
        assertEquals(
            0,
            composeRule.onAllNodesWithTag("cover_studio_preview_card").fetchSemanticsNodes().size
        )
    }

    @Test
    fun createCoverStudio_receivesFirstFrameCameraResultAfterRecreationAndCleansTempFile() {
        prepareCameraEnvironment()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val restorationTester = StateRestorationTester(composeRule)
        val registry = DeferredTakePictureRegistry(context)
        val registryOwner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = registry
        }

        val journal = sampleJournal()
        var importedUri: Uri? = null
        var confirmedCoverType: String? = null
        var confirmedCoverValue: String? = null
        val shownMessages = mutableListOf<String>()

        restorationTester.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                // When StateRestorationTester disposes the old composition before mounting frame 1,
                // dispatch the pending TakePicture result into ActivityResultRegistry so it is
                // delivered immediately on frame 1 registration.
                DisposableEffect(Unit) {
                    onDispose {
                        registry.dispatchPendingCameraSuccessIfAny()
                    }
                }
                InkPaperTheme {
                    SpaceHudOverlay(
                        hud = SceneHudSnapshot(
                            mode = SceneMode.SHELF,
                            focusedJournalIndex = 0,
                            focusedJournalId = journal.id,
                            openProgress = 0f
                        ),
                        journals = listOf(journal),
                        trashedJournals = emptyList(),
                        journalPageCounts = mapOf(journal.id to 1),
                        settings = StudioSettings(),
                        onSelectJournalFromSearch = {},
                        onOpenFocusedJournalGrid = {},
                        onOpenPageDirect = { _, _ -> },
                        onCreateJournal = { _, coverType, coverValue, _ ->
                            confirmedCoverType = coverType
                            confirmedCoverValue = coverValue
                        },
                        onCreatePageWithPhotoInJournal = { _, _ -> },
                        onCreatePageWithNoteInJournal = { _, _, _ -> },
                        onUpdateJournal = { _, _, _, _ -> },
                        onDuplicateJournal = {},
                        onExportJournalPdf = { _, _ -> },
                        onMoveJournalOrder = { _, _ -> },
                        onTrashJournal = {},
                        onRestoreJournal = {},
                        onPermanentDeleteJournal = {},
                        onImportCustomCover = { _, _ -> },
                        onImportCameraCover = { uri, onSaved, cleanup ->
                            importedUri = uri
                            onSaved("/tmp/imported_camera_cover.jpg")
                            cleanup()
                        },
                        onShowUserMessage = { shownMessages += it },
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
        }

        // Open create sheet, enter title, launch camera
        composeRule.onNodeWithTag("space_new_journal_fab").performClick()
        composeRule.onNodeWithTag("journal_title_input").performTextReplacement("拍照封面测试")
        composeRule.onNodeWithText(context.getString(R.string.cover_studio_custom_from_camera))
            .performScrollTo()
            .performClick()

        val tempFile = registry.createdTempFile
        assertNotNull(
            "Camera launch should have created a temp photo file (messages=$shownMessages, launchedUri=${registry.launchedUri})",
            tempFile
        )
        assertTrue("Temp photo file should exist before camera result is consumed", tempFile!!.exists())

        // Recreate Activity while camera result is pending
        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()

        // First-frame registration must have received the camera result, imported it, and deleted temp file
        assertNotNull("onImportCameraCover must receive restored camera Uri on first frame", importedUri)
        assertFalse("Temp camera file must be cleaned up after import", tempFile.exists())
        composeRule.onNodeWithTag("cover_studio_custom_selected_badge").assertExists()

        // Confirm saves CUSTOM_PHOTO cover
        composeRule.onNodeWithTag("journal_confirm_button")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        assertEquals("CUSTOM_PHOTO", confirmedCoverType)
        assertEquals("/tmp/imported_camera_cover.jpg", confirmedCoverValue)
    }

    @Test
    fun editCoverStudio_receivesFirstFrameCameraResultDuringEmptyRoomTransitionAndUpdatesLatestJournal() {
        prepareCameraEnvironment()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val restorationTester = StateRestorationTester(composeRule)
        val registry = DeferredTakePictureRegistry(context)
        val registryOwner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = registry
        }

        val initialJournal = sampleJournal(id = "j-cam-edit", title = "相机编辑测试", sortOrder = 2, updatedAt = 1000L)
        val latestJournal = initialJournal.copy(sortOrder = 5, updatedAt = 8888L)

        var journalsState by mutableStateOf(listOf(initialJournal))
        var countsState by mutableStateOf(mapOf(initialJournal.id to 2))
        var coverMenuToken by mutableIntStateOf(0)
        var simulateEmptyRoomOnNextRestore = false

        var importedUri: Uri? = null
        var updatedJournalArg: JournalEntity? = null
        var updatedCoverTypeArg: String? = null
        var updatedCoverValueArg: String? = null

        restorationTester.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                DisposableEffect(Unit) {
                    onDispose {
                        if (simulateEmptyRoomOnNextRestore) {
                            simulateEmptyRoomOnNextRestore = false
                            journalsState = emptyList()
                            countsState = emptyMap()
                        }
                        registry.dispatchPendingCameraSuccessIfAny()
                    }
                }
                InkPaperTheme {
                    SpaceHudOverlay(
                        hud = SceneHudSnapshot(
                            mode = SceneMode.SHELF,
                            focusedJournalIndex = 0,
                            focusedJournalId = initialJournal.id,
                            openProgress = 0f
                        ),
                        coverMenuRequestToken = coverMenuToken,
                        journals = journalsState,
                        trashedJournals = emptyList(),
                        journalPageCounts = countsState,
                        settings = StudioSettings(),
                        onSelectJournalFromSearch = {},
                        onOpenFocusedJournalGrid = {},
                        onOpenPageDirect = { _, _ -> },
                        onCreateJournal = { _, _, _, _ -> },
                        onCreatePageWithPhotoInJournal = { _, _ -> },
                        onCreatePageWithNoteInJournal = { _, _, _ -> },
                        onUpdateJournal = { _, _, _, _ -> },
                        onUpdateJournalWithMeta = { journal, _, coverType, coverValue, _, _, _, _, _ ->
                            updatedJournalArg = journal
                            updatedCoverTypeArg = coverType
                            updatedCoverValueArg = coverValue
                        },
                        onDuplicateJournal = {},
                        onExportJournalPdf = { _, _ -> },
                        onMoveJournalOrder = { _, _ -> },
                        onTrashJournal = {},
                        onRestoreJournal = {},
                        onPermanentDeleteJournal = {},
                        onImportCustomCover = { _, _ -> },
                        onImportCameraCover = { uri, onSaved, cleanup ->
                            importedUri = uri
                            onSaved("/tmp/imported_edit_camera_cover.jpg")
                            cleanup()
                        },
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
        }

        // Open edit sheet and launch camera
        coverMenuToken = 1
        composeRule.waitForIdle()
        composeRule.onNodeWithText("自定义封面与名称").performClick()
        composeRule.onNodeWithText(context.getString(R.string.cover_studio_custom_from_camera))
            .performScrollTo()
            .performClick()

        val tempFile = registry.createdTempFile
        assertNotNull("Camera launch in edit mode should create temp photo file", tempFile)
        assertTrue(tempFile!!.exists())

        // Recreate Activity with empty Room transition window while camera result is pending
        simulateEmptyRoomOnNextRestore = true
        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()

        // First-frame mount must receive camera result even while journals is still empty
        assertNotNull("Edit mode must receive first-frame camera result", importedUri)
        assertFalse("Temp camera file must be cleaned up after import", tempFile.exists())
        composeRule.onNodeWithTag("cover_studio_custom_selected_badge").assertExists()

        // Backfill Room with latestJournal and confirm
        journalsState = listOf(latestJournal)
        countsState = mapOf(latestJournal.id to 2)
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("journal_confirm_button")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        assertEquals(latestJournal, updatedJournalArg)
        assertEquals("CUSTOM_PHOTO", updatedCoverTypeArg)
        assertEquals("/tmp/imported_edit_camera_cover.jpg", updatedCoverValueArg)
    }

    @Test
    fun editCoverStudio_autoClosesNotifiesAndCleansTempFilesWhenTargetDeletedAfterLoad() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val restorationTester = StateRestorationTester(composeRule)
        val targetJournal = sampleJournal(id = "j-deleted", title = "将被删除的笔记本")
        val remainingJournal = sampleJournal(id = "j-other", title = "保留的笔记本")

        var journalsState by mutableStateOf(listOf(targetJournal, remainingJournal))
        var countsState by mutableStateOf(mapOf(targetJournal.id to 1, remainingJournal.id to 1))
        var coverMenuToken by mutableIntStateOf(0)
        var simulateEmptyRoomOnNextRestore = false
        val shownMessages = mutableListOf<String>()
        var updateCalled = false

        restorationTester.setContent {
            DisposableEffect(Unit) {
                onDispose {
                    if (simulateEmptyRoomOnNextRestore) {
                        simulateEmptyRoomOnNextRestore = false
                        journalsState = emptyList()
                        countsState = emptyMap()
                    }
                }
            }
            InkPaperTheme {
                SpaceHudOverlay(
                    hud = SceneHudSnapshot(
                        mode = SceneMode.SHELF,
                        focusedJournalIndex = 0,
                        focusedJournalId = targetJournal.id,
                        openProgress = 0f
                    ),
                    coverMenuRequestToken = coverMenuToken,
                    journals = journalsState,
                    trashedJournals = emptyList(),
                    journalPageCounts = countsState,
                    settings = StudioSettings(),
                    onSelectJournalFromSearch = {},
                    onOpenFocusedJournalGrid = {},
                    onOpenPageDirect = { _, _ -> },
                    onCreateJournal = { _, _, _, _ -> },
                    onCreatePageWithPhotoInJournal = { _, _ -> },
                    onCreatePageWithNoteInJournal = { _, _, _ -> },
                    onUpdateJournal = { _, _, _, _ -> updateCalled = true },
                    onDuplicateJournal = {},
                    onExportJournalPdf = { _, _ -> },
                    onMoveJournalOrder = { _, _ -> },
                    onTrashJournal = {},
                    onRestoreJournal = {},
                    onPermanentDeleteJournal = {},
                    onImportCustomCover = { _, _ -> },
                    onShowUserMessage = { shownMessages += it },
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

        // Open edit sheet for targetJournal
        coverMenuToken = 1
        composeRule.waitForIdle()
        composeRule.onNodeWithText("自定义封面与名称").performClick()
        composeRule.onNodeWithTag("cover_studio_preview_card").assertIsDisplayed()

        // Plant an unconsumed temp camera file
        val orphanTemp = createCameraTempPhotoFile(context).apply { writeBytes(byteArrayOf(1, 2, 3)) }
        assertTrue(orphanTemp.exists())

        // Recreate with empty transition window first -> sheet stays mounted
        simulateEmptyRoomOnNextRestore = true
        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.onNodeWithTag("cover_studio_preview_card").assertIsDisplayed()
        assertTrue("Must not show missing notice during empty transition window", shownMessages.isEmpty())

        // Room finishes loading without targetJournal
        journalsState = listOf(remainingJournal)
        countsState = mapOf(remainingJournal.id to 1)
        composeRule.waitForIdle()

        // Sheet must auto-close, notify user, avoid invalid update, and clean temp camera file
        assertEquals(
            0,
            composeRule.onAllNodesWithTag("cover_studio_preview_card").fetchSemanticsNodes().size
        )
        assertFalse(updateCalled)
        assertTrue(
            "Expected missing-journal notice in $shownMessages",
            shownMessages.contains(context.getString(R.string.cover_studio_editing_journal_missing))
        )
        assertFalse("Unconsumed camera temp file should be cleaned up", orphanTemp.exists())
    }

    @Test
    fun cleanupStaleCameraTempFiles_removesExpiredOnlyAndRespectsExclusions() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cameraDir = File(context.cacheDir, CAMERA_TEMP_DIR_NAME).apply { mkdirs() }
        val nowMs = 1_000_000_000L
        val maxAgeMs = 60_000L

        val expiredFile = File(cameraDir, "capture_expired_1.jpg").apply {
            writeBytes(byteArrayOf(1))
            setLastModified(nowMs - maxAgeMs - 5_000L)
        }
        val excludedExpiredFile = File(cameraDir, "capture_active_pending.jpg").apply {
            writeBytes(byteArrayOf(2))
            setLastModified(nowMs - maxAgeMs - 10_000L)
        }
        val freshFile = File(cameraDir, "capture_fresh_1.jpg").apply {
            writeBytes(byteArrayOf(3))
            setLastModified(nowMs - 5_000L)
        }
        val unrelatedFile = File(cameraDir, "other_cache.txt").apply {
            writeText("keep")
            setLastModified(nowMs - maxAgeMs - 50_000L)
        }

        val deletedCount = cleanupStaleCameraTempFiles(
            context = context,
            maxAgeMs = maxAgeMs,
            nowMs = nowMs,
            excludePaths = setOf(excludedExpiredFile.absolutePath)
        )

        assertEquals(1, deletedCount)
        assertFalse("Expired capture file must be deleted", expiredFile.exists())
        assertTrue("Excluded pending capture file must be preserved", excludedExpiredFile.exists())
        assertTrue("Fresh capture file must be preserved", freshFile.exists())
        assertTrue("Unrelated file must not be deleted", unrelatedFile.exists())

        // Immediate cleanup removes remaining non-excluded capture files
        val immediateDeleted = cleanupCameraTempFilesNow(context)
        assertEquals(2, immediateDeleted)
        assertFalse(excludedExpiredFile.exists())
        assertFalse(freshFile.exists())
        assertTrue(unrelatedFile.exists())
    }
}
