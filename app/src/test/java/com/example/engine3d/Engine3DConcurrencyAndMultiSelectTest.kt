package com.example.engine3d

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.JournalEntity
import com.example.data.local.PageEntity
import com.example.data.local.StudioSettings
import com.example.data.model.PageContent
import com.example.data.model.PageTintCatalog
import com.example.data.model.PaperTemplate
import com.example.ui.PagesHudOverlay
import com.example.ui.theme.InkPaperTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class Engine3DConcurrencyAndMultiSelectTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleJournal(id: String = "journal-1") = JournalEntity(
        id = id,
        title = "并发与无障碍测试手账",
        coverType = "BUILTIN",
        coverValue = "terracotta_linen",
        defaultTemplate = PaperTemplate.PURE_WHITE.name,
        sortOrder = 0,
        createdAt = 1L,
        updatedAt = 1L
    )

    private fun samplePages(count: Int, journalId: String = "journal-1"): MutableList<PageEntity> =
        MutableList(count) { idx ->
            PageEntity(
                id = "page-$idx",
                journalId = journalId,
                pageIndex = idx,
                title = "第 ${idx + 1} 页",
                paperTemplate = PaperTemplate.PURE_WHITE.name,
                paperGrainEnabled = true,
                updatedAt = idx.toLong() + 1L
            )
        }

    private fun stepUntilSettled(controller: Unified3DSceneController, maxSteps: Int = 240) {
        repeat(maxSteps) {
            val (active, _) = controller.stepPhysicsAndCaptureSnapshot(1f / 60f)
            if (!active) return
        }
    }

    private fun createController(
        onHudSnapshotChanged: (SceneHudSnapshot) -> Unit = {}
    ): Unified3DSceneController = Unified3DSceneController(
        onHudSnapshotChanged = onHudSnapshotChanged,
        onJournalOpened = {},
        onReturnedToShelf = {},
        onCanvasAligned = { _, _ -> },
        onHapticTick = {},
        onRequestFrame = {}
    )

    @Test
    fun renderSnapshotPagesRemainImmutableWhenControllerPagesMutatedOrClearedConcurrently() {
        val journal = sampleJournal()
        val mutablePages = samplePages(5)
        val controller = createController()
        controller.setViewport(1080, 1920)
        controller.updateData(
            newJournals = listOf(journal),
            newPages = mutablePages,
            currentJournalId = journal.id
        )
        controller.openJournal(journal.id)
        stepUntilSettled(controller)
        controller.scrollToFanPage(3)
        stepUntilSettled(controller)

        // Capture atomic RenderSnapshot on simulated GL thread
        val (_, snapshot) = controller.stepPhysicsAndCaptureSnapshot(1f / 60f)
        assertEquals(5, snapshot.pages.size)
        assertEquals(1, snapshot.journals.size)

        // Mutate the caller's original list AND clear controller.pages concurrently on UI thread
        mutablePages.clear()
        controller.updateData(
            newJournals = emptyList(),
            newPages = emptyList(),
            currentJournalId = null
        )

        // Snapshot remains intact and self-consistent with zero out-of-bounds risk
        assertEquals(5, snapshot.pages.size)
        assertEquals(1, snapshot.journals.size)
        assertEquals("page-3", snapshot.pages[3].id)

        // Stepped fan layout using snapshot.pages.size succeeds even though controller.pages is now empty
        val layout = controller.computeSteppedFanLayout(
            fanPos = snapshot.fanPage,
            unfoldProgress = 1f,
            pageCount = snapshot.pages.size
        )
        assertEquals(5, layout.spreads.size)
        val activeIdx = if (layout.frac >= 0.5f) layout.nextIdx else layout.baseIdx
        assertTrue(activeIdx in snapshot.pages.indices)
        assertEquals("page-3", snapshot.pages.getOrNull(activeIdx)?.id)

        // And with pageCount = 0 (empty snapshot), computeSteppedFanLayout returns empty spreads safely
        val emptyLayout = controller.computeSteppedFanLayout(
            fanPos = snapshot.fanPage,
            unfoldProgress = 1f,
            pageCount = 0
        )
        assertTrue(emptyLayout.spreads.isEmpty())
    }

    @Test
    fun gridMultiSelectModeBlocksPinchBypassAndZoomIntoPageResetsMultiSelectState() {
        val journal = sampleJournal()
        val pages = samplePages(4)
        var latestHud: SceneHudSnapshot? = null
        val controller = createController(
            onHudSnapshotChanged = { latestHud = it }
        )
        controller.setViewport(1080, 1920)
        controller.updateData(
            newJournals = listOf(journal),
            newPages = pages,
            currentJournalId = journal.id
        )
        controller.openJournal(journal.id)
        stepUntilSettled(controller)

        // Enter GRID mode and enable multi-select
        controller.toggleGridAndFanMode()
        stepUntilSettled(controller)
        assertEquals(SceneMode.GRID, controller.mode)

        controller.setMultiSelectEnabled(true)
        // Tap a grid card to select at least one page
        controller.onSingleTap(540f, 960f)
        assertTrue(controller.isMultiSelectMode)
        val selectedBeforePinch = controller.selectedPageIds

        // 1. Pinch-out in GRID multi-select must NOT bypass multi-select to enter CANVAS_HANDOFF
        controller.onPinchBegin(540f, 960f)
        controller.onPinchScale(1.8f)
        controller.onPinchEnd()
        stepUntilSettled(controller)
        assertEquals(SceneMode.GRID, controller.mode)
        assertTrue(controller.isMultiSelectMode)
        assertEquals(selectedBeforePinch, controller.selectedPageIds)
        assertNull(controller.zoomingPageId)

        // 2. Pinch-in in GRID multi-select must NOT fold back to SHELF
        controller.onPinchBegin(540f, 960f)
        controller.onPinchScale(0.45f)
        controller.onPinchEnd()
        stepUntilSettled(controller)
        assertEquals(SceneMode.GRID, controller.mode)
        assertTrue(controller.isMultiSelectMode)
        assertEquals(selectedBeforePinch, controller.selectedPageIds)

        // 3. Explicit zoomIntoPage automatically clears isMultiSelectMode and selectedPageIds
        controller.zoomIntoPage(pages[1].id)
        val (_, zoomSnap) = controller.stepPhysicsAndCaptureSnapshot(1f / 60f)
        assertEquals(SceneMode.CANVAS_HANDOFF, controller.mode)
        assertFalse(controller.isMultiSelectMode)
        assertTrue(controller.selectedPageIds.isEmpty())
        assertFalse(zoomSnap.isMultiSelectMode)
        assertTrue(zoomSnap.selectedPageIds.isEmpty())
        assertFalse(latestHud?.isMultiSelectMode ?: true)
        assertTrue(latestHud?.selectedPageIds.orEmpty().isEmpty())
    }

    @Test
    fun anisotropyCapabilityCacheQueriesOncePerContextAndResetsOnContextLifecycle() {
        var extQueries = 0
        var maxAnisoQueries = 0
        var hwMax = 16f
        val cache = AnisotropyCapabilityCache(
            queryExtensions = {
                extQueries++
                "GL_OES_texture_half_float GL_EXT_texture_filter_anisotropic"
            },
            queryMaxAnisotropy = {
                maxAnisoQueries++
                hwMax
            }
        )

        // Repeated calls within the same EGL context hit the cache after the first query
        assertEquals(4f, cache.resolveTargetAnisotropy(4f))
        assertEquals(4f, cache.resolveTargetAnisotropy(4f))
        assertEquals(8f, cache.resolveTargetAnisotropy(8f))
        assertEquals(1, extQueries)
        assertEquals(1, maxAnisoQueries)

        // Resetting for a recreated EGL context triggers a fresh capability query
        hwMax = 2f
        cache.reset()
        assertEquals(2f, cache.resolveTargetAnisotropy(4f))
        assertEquals(2, extQueries)
        assertEquals(2, maxAnisoQueries)

        // Verify LodTextureManager resets context cache on both initSystemTextures() and releaseOnGlThread()
        var resetCalls = 0
        var nextTexId = 10
        val countingOps = object : GlTextureOps {
            override fun uploadBitmap(bitmap: Bitmap, recycle: Boolean): Int {
                if (recycle && !bitmap.isRecycled) bitmap.recycle()
                return nextTexId++
            }
            override fun deleteTextures(textureIds: IntArray) = Unit
            override fun resetContextCache() {
                resetCalls++
            }
        }
        val manager = LodTextureManager(
            context = ApplicationProvider.getApplicationContext(),
            parsePageContent = { PageContent() },
            onTextureReady = {},
            glOps = countingOps
        )
        manager.initSystemTextures()
        assertEquals(1, resetCalls)
        manager.releaseOnGlThread()
        assertEquals(2, resetCalls)
    }

    @Test
    fun paperStyleBottomSheetSwatchesExposeContentDescriptionSelectedStateAndButtonRole() {
        val journal = sampleJournal()
        val selectedTint = PageTintCatalog.swatches[2].first // e.g., non-default swatch
        var currentTint by mutableStateOf<Long?>(selectedTint)
        val page = samplePages(1).first()

        composeRule.setContent {
            InkPaperTheme {
                PagesHudOverlay(
                    hud = SceneHudSnapshot(
                        mode = SceneMode.FAN_SPREAD,
                        focusedJournalId = journal.id,
                        currentPageIndex = 0,
                        openProgress = 1f,
                        gridFanBlend = 0f
                    ),
                    journal = journal,
                    pages = listOf(page),
                    allJournals = listOf(journal),
                    settings = StudioSettings(),
                    parsePageContent = { PageContent(pageBackgroundArgb = currentTint) },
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
                    onSetPageTint = { _, tint -> currentTint = tint },
                    onExportPageImage = { _, _, _ -> },
                    onExportPdf = { _, _ -> },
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

        // Open PaperStyleBottomSheet
        composeRule.onNodeWithTag("pages_more_button").performClick()
        composeRule.onNodeWithText("彩页底色与纸张底纹").performClick()
        composeRule.waitForIdle()

        val isButtonRole = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)
        PageTintCatalog.swatches.forEach { (tintArgb, label) ->
            val tag = "paper_style_tint_${tintArgb?.toString(16) ?: "default"}"
            val node = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
            node.assert(isButtonRole)
            if (tintArgb == selectedTint) {
                node.assertContentDescriptionEquals(label)
                node.assertIsSelected()
            } else {
                node.assertContentDescriptionEquals("纸张底色：$label")
                node.assertIsNotSelected()
            }
        }

        // Custom tint swatch also exposes TalkBack semantics
        composeRule.onNodeWithTag("paper_style_custom_tint_toggle", useUnmergedTree = true)
            .assertContentDescriptionEquals("自定义底色")
            .assert(isButtonRole)
            .assertIsNotSelected()
    }
}
