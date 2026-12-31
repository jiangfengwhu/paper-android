package com.example.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import com.example.data.local.PageEntity
import com.example.data.model.CoverCatalog
import com.example.data.model.PaperTemplate
import com.example.ui.components.JournalCoverStudioSheet
import com.example.ui.components.PageActionDropdown
import com.example.ui.components.applyCoverCropGesture
import com.example.ui.theme.InkPaperTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class CoverStudioSheetUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun coverStudioSheet_rendersLivePreviewAllSixTemplatesAndConfirmsSelection() {
        var confirmedTitle = ""
        var confirmedCoverType = ""
        var confirmedCoverValue = ""
        var confirmedTemplate: PaperTemplate? = null

        composeRule.setContent {
            InkPaperTheme {
                JournalCoverStudioSheet(
                    initialTitle = "",
                    initialCoverType = "BUILTIN",
                    initialCoverValue = CoverCatalog.builtInCovers.first().id,
                    initialTemplate = PaperTemplate.PURE_WHITE,
                    isEditing = false,
                    onDismiss = {},
                    onImportCustomCover = { _, _ -> },
                    onConfirm = { title, cType, cVal, tmpl ->
                        confirmedTitle = title
                        confirmedCoverType = cType
                        confirmedCoverValue = cVal
                        confirmedTemplate = tmpl
                    }
                )
            }
        }

        composeRule.onNodeWithTag("cover_studio_preview_card").assertIsDisplayed()
        composeRule.onNodeWithTag("cover_studio_preview_spine").assertIsDisplayed()

        // All 6 templates must exist in the horizontal template row
        PaperTemplate.entries.forEach { tmpl ->
            composeRule.onNodeWithTag("cover_studio_template_${tmpl.name}").assertExists()
        }

        // Update title and choose DOT_GRID template
        composeRule.onNodeWithTag("journal_title_input").performTextReplacement("2026 灵感手帐")
        composeRule.onNodeWithTag("cover_studio_template_${PaperTemplate.DOT_GRID.name}")
            .performScrollTo()
            .performClick()

        composeRule.onNodeWithTag("journal_confirm_button")
            .performScrollTo()
            .performClick()

        assertEquals("2026 灵感手帐", confirmedTitle)
        assertEquals("BUILTIN", confirmedCoverType)
        assertEquals(CoverCatalog.builtInCovers.first().id, confirmedCoverValue)
        assertEquals(PaperTemplate.DOT_GRID, confirmedTemplate)
    }

    @Test
    fun coverStudioSheet_editModeShowsPagePickerAndSwitchesToCustomSelectedState() {
        val samplePages = listOf(
            PageEntity(
                id = "p-1",
                journalId = "j-1",
                pageIndex = 0,
                title = "京都樱花速写",
                paperTemplate = PaperTemplate.PURE_WHITE.name,
                updatedAt = 1000L
            ),
            PageEntity(
                id = "p-2",
                journalId = "j-1",
                pageIndex = 1,
                title = "咖啡馆草图",
                paperTemplate = PaperTemplate.DOT_GRID.name,
                updatedAt = 2000L
            )
        )

        var selectedPageId: String? = null
        var confirmedCoverType = ""
        var confirmedCoverValue = ""

        composeRule.setContent {
            InkPaperTheme {
                JournalCoverStudioSheet(
                    initialTitle = "京都游记",
                    initialCoverType = "BUILTIN",
                    initialCoverValue = CoverCatalog.builtInCovers.first().id,
                    initialTemplate = PaperTemplate.CREAM_JOURNAL,
                    isEditing = true,
                    onDismiss = {},
                    onImportCustomCover = { _, _ -> },
                    onConfirm = { _, cType, cVal, _ ->
                        confirmedCoverType = cType
                        confirmedCoverValue = cVal
                    },
                    journalPages = samplePages,
                    onSelectPageAsCover = { page, onSaved ->
                        selectedPageId = page.id
                        onSaved("/tmp/mock_page_cover_${page.id}.png")
                    }
                )
            }
        }

        // Initially no custom selected badge
        assertEquals(0, composeRule.onAllNodesWithTag("cover_studio_custom_selected_badge").fetchSemanticsNodes().size)

        // Pick page 2 as cover
        composeRule.onNodeWithTag("cover_studio_page_picker_row").performScrollTo()
        composeRule.onNodeWithTag("cover_studio_page_item_p-2").performClick()

        assertEquals("p-2", selectedPageId)
        composeRule.onNodeWithTag("cover_studio_custom_selected_badge").assertExists()

        // Confirm saves CUSTOM_PHOTO with the rasterized page path
        composeRule.onNodeWithTag("journal_confirm_button")
            .performScrollTo()
            .performClick()

        assertEquals("CUSTOM_PHOTO", confirmedCoverType)
        assertEquals("/tmp/mock_page_cover_p-2.png", confirmedCoverValue)
    }

    @Test
    fun pageActionDropdown_rendersSetAsJournalCoverMenuItemAndTriggersCallback() {
        var setAsCoverClicked = false

        composeRule.setContent {
            InkPaperTheme {
                PageActionDropdown(
                    expanded = true,
                    index = 0,
                    totalCount = 2,
                    canMoveToOtherJournal = false,
                    onDismiss = {},
                    onEditPaper = {},
                    onDuplicate = {},
                    onMoveOrder = {},
                    onRequestCrossJournalMove = {},
                    onDelete = {},
                    onSetAsJournalCover = { setAsCoverClicked = true }
                )
            }
        }

        composeRule.onNodeWithText("设为笔记本封面").assertIsDisplayed()
        composeRule.onNodeWithTag("page_menu_set_as_cover").performClick()
        assertTrue("Clicking 设为笔记本封面 must invoke onSetAsJournalCover", setAsCoverClicked)
    }

    @Test
    fun coverStudioSheet_previewCardOmitsForcedDarkTitleOverlayAndRendersUnifiedBitmap() {
        composeRule.setContent {
            InkPaperTheme {
                JournalCoverStudioSheet(
                    initialTitle = "京都旅途",
                    initialCoverType = "BUILTIN",
                    initialCoverValue = "cloth_oat",
                    initialTemplate = PaperTemplate.CREAM_JOURNAL,
                    isEditing = false,
                    onDismiss = {},
                    onImportCustomCover = { _, _ -> },
                    onConfirm = { _, _, _, _ -> }
                )
            }
        }

        composeRule.onNodeWithTag("cover_studio_preview_card").assertIsDisplayed()
        composeRule.onNodeWithTag("cover_studio_preview_spine").assertIsDisplayed()

        // Forced bottom black gradient + white title overlay must no longer exist on preview card
        assertEquals(
            0,
            composeRule.onAllNodesWithTag("cover_studio_preview_title").fetchSemanticsNodes().size
        )

        // Wait for async CoverBitmapFactory.renderJournalCover preview bitmap to appear
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("cover_studio_preview_bitmap").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("cover_studio_preview_bitmap").assertIsDisplayed()
    }

    @Test
    fun coverStudioSheet_pagePickerRendersRealThumbnailsAndHandlesLoadingAndFallbackStates() {
        val pages = listOf(
            PageEntity(
                id = "p-thumb-1",
                journalId = "j-1",
                pageIndex = 0,
                title = "京都樱花速写",
                paperTemplate = PaperTemplate.CREAM_JOURNAL.name,
                updatedAt = 1001L
            ),
            PageEntity(
                id = "p-thumb-2",
                journalId = "j-1",
                pageIndex = 1,
                title = "手冲咖啡笔记",
                paperTemplate = PaperTemplate.DOT_GRID.name,
                updatedAt = 2002L
            )
        )

        composeRule.setContent {
            InkPaperTheme {
                JournalCoverStudioSheet(
                    initialTitle = "旅途手帐",
                    initialCoverType = "BUILTIN",
                    initialCoverValue = "cloth_espresso",
                    initialTemplate = PaperTemplate.PURE_WHITE,
                    isEditing = true,
                    onDismiss = {},
                    onImportCustomCover = { _, _ -> },
                    onConfirm = { _, _, _, _ -> },
                    journalPages = pages,
                    onSelectPageAsCover = { _, onSaved -> onSaved("/tmp/mock.png") }
                )
            }
        }

        composeRule.onNodeWithTag("cover_studio_page_picker_row").performScrollTo()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("cover_studio_page_thumb_p-thumb-1", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty() &&
                composeRule.onAllNodesWithTag("cover_studio_page_thumb_p-thumb-2", useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("cover_studio_page_thumb_p-thumb-1", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("cover_studio_page_thumb_p-thumb-2", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("第 1 页", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("第 2 页", useUnmergedTree = true).assertExists()
    }

    @Test
    fun coverStudioSheet_pagePickerShowsLoadingPlaceholderAndDegradesOnRenderFailure() {
        val pendingGate = CompletableDeferred<Unit>()
        val pages = listOf(
            PageEntity(
                id = "p-loading",
                journalId = "j-2",
                pageIndex = 0,
                title = "渲染中的画页",
                paperTemplate = PaperTemplate.PURE_WHITE.name,
                updatedAt = 3001L
            ),
            PageEntity(
                id = "p-failed",
                journalId = "j-2",
                pageIndex = 1,
                title = "降级展示画页",
                paperTemplate = PaperTemplate.CREAM_JOURNAL.name,
                updatedAt = 3002L
            )
        )

        composeRule.setContent {
            InkPaperTheme {
                JournalCoverStudioSheet(
                    initialTitle = "异常降级测试",
                    initialCoverType = "BUILTIN",
                    initialCoverValue = "cloth_sage",
                    initialTemplate = PaperTemplate.PURE_WHITE,
                    isEditing = true,
                    onDismiss = {},
                    onImportCustomCover = { _, _ -> },
                    onConfirm = { _, _, _, _ -> },
                    journalPages = pages,
                    onSelectPageAsCover = { _, onSaved -> onSaved("/tmp/mock.png") },
                    pageThumbnailRenderer = { _, page ->
                        if (page.id == "p-loading") {
                            pendingGate.await()
                            null
                        } else {
                            throw IllegalStateException("Simulated thumbnail render failure")
                        }
                    }
                )
            }
        }

        composeRule.onNodeWithTag("cover_studio_page_picker_row").performScrollTo()
        composeRule.onNodeWithTag("cover_studio_page_loading_p-loading", useUnmergedTree = true).assertExists()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("cover_studio_page_fallback_p-failed", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("cover_studio_page_fallback_p-failed", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("降级展示画页", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("第 2 页", useUnmergedTree = true).assertExists()

        pendingGate.complete(Unit)
    }

    @Test
    fun coverStudioSheet_proceduralClothShowsTitleSwitchAndTogglesConfirmedMetadata() {
        var confirmedShowTitle: Boolean? = null

        composeRule.setContent {
            InkPaperTheme {
                JournalCoverStudioSheet(
                    initialTitle = "无字布面测试",
                    initialCoverType = "BUILTIN",
                    initialCoverValue = "cloth_oat",
                    initialTemplate = PaperTemplate.CREAM_JOURNAL,
                    isEditing = false,
                    onDismiss = {},
                    onImportCustomCover = { _, _ -> },
                    onConfirm = { _, _, _, _ -> },
                    onConfirmWithMeta = { _, _, _, _, _, _, _, showTitle ->
                        confirmedShowTitle = showTitle
                    }
                )
            }
        }

        // Procedural cloth cover displays the title switch, defaulted to OFF
        composeRule.onNodeWithTag("cover_studio_show_title_switch").assertIsDisplayed().assertIsOff()

        // Switching to an illustrated drawable cover hides the cloth title switch
        composeRule.onNodeWithTag("cover_studio_builtin_showcase_atelier").performClick()
        assertEquals(
            0,
            composeRule.onAllNodesWithTag("cover_studio_show_title_switch").fetchSemanticsNodes().size
        )

        // Switching back to a procedural cloth cover reveals the switch and lets user enable it
        composeRule.onNodeWithTag("cover_studio_builtin_grid")
            .performScrollTo()
            .performScrollToNode(hasTestTag("cover_studio_builtin_cloth_oat"))
        composeRule.onNodeWithTag("cover_studio_builtin_cloth_oat").performClick()
        composeRule.onNodeWithTag("cover_studio_show_title_switch")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsOff()
            .performClick()
            .assertIsOn()

        composeRule.onNodeWithTag("journal_confirm_button")
            .performScrollTo()
            .performClick()

        assertEquals(true, confirmedShowTitle)
    }

    @Test
    fun coverStudioSheet_customCoverPreservesInitialCropAndOneTapResetRestoresDefaults() {
        var confirmedScale = -1f
        var confirmedOffsetX = -1f
        var confirmedOffsetY = -1f

        composeRule.setContent {
            InkPaperTheme {
                JournalCoverStudioSheet(
                    initialTitle = "二次微调封面",
                    initialCoverType = "CUSTOM_PHOTO",
                    initialCoverValue = "/tmp/nonexistent_custom_cover.jpg",
                    initialTemplate = PaperTemplate.PURE_WHITE,
                    isEditing = true,
                    initialCoverCropScale = 2.2f,
                    initialCoverCropOffsetX = 0.25f,
                    initialCoverCropOffsetY = -0.15f,
                    onDismiss = {},
                    onImportCustomCover = { _, _ -> },
                    onConfirm = { _, _, _, _ -> },
                    onConfirmWithMeta = { _, _, _, _, scale, offX, offY, _ ->
                        confirmedScale = scale
                        confirmedOffsetX = offX
                        confirmedOffsetY = offY
                    }
                )
            }
        }

        composeRule.onNodeWithTag("cover_studio_crop_hint").assertIsDisplayed()
        composeRule.onNodeWithTag("cover_studio_reset_crop_button").assertIsDisplayed()

        // Tap one-tap reset -> reset button disappears and confirmed metadata returns to (1f, 0f, 0f)
        composeRule.onNodeWithTag("cover_studio_reset_crop_button").performClick()
        assertEquals(
            0,
            composeRule.onAllNodesWithTag("cover_studio_reset_crop_button").fetchSemanticsNodes().size
        )

        composeRule.onNodeWithTag("journal_confirm_button")
            .performScrollTo()
            .performClick()

        assertEquals(1f, confirmedScale, 0.0001f)
        assertEquals(0f, confirmedOffsetX, 0.0001f)
        assertEquals(0f, confirmedOffsetY, 0.0001f)
    }

    @Test
    fun coverStudioSheet_cameraAndAlbumButtonsExistAndCameraHandlesUnavailableAppSafely() {
        val reportedMessages = mutableListOf<String>()

        composeRule.setContent {
            InkPaperTheme {
                JournalCoverStudioSheet(
                    initialTitle = "相机拍封测试",
                    initialCoverType = "BUILTIN",
                    initialCoverValue = "cloth_espresso",
                    initialTemplate = PaperTemplate.PURE_WHITE,
                    isEditing = false,
                    onDismiss = {},
                    onImportCustomCover = { _, _ -> },
                    onShowMessage = { reportedMessages += it },
                    onConfirm = { _, _, _, _ -> }
                )
            }
        }

        composeRule.onNodeWithTag("cover_studio_pick_album_button").assertExists()
        composeRule.onNodeWithTag("cover_studio_take_photo_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()

        // In Robolectric (no system camera app registered), tapping camera must show clear feedback without crashing
        assertTrue(
            "Expected unavailable camera app message, got $reportedMessages",
            reportedMessages.any { it.contains("相机") }
        )
        composeRule.onNodeWithTag("cover_studio_inline_message").assertExists()
    }

    @Test
    fun applyCoverCropGesture_zoomsAndPansWithinClampedBounds() {
        val zoomed = applyCoverCropGesture(
            currentScale = 1f,
            currentOffsetX = 0f,
            currentOffsetY = 0f,
            pan = Offset(30f, -20f),
            zoom = 2f,
            centroid = Offset(140f, 175f),
            cardWidth = 256f,
            cardHeight = 350f,
            srcWidth = 1200f,
            srcHeight = 800f
        )
        assertEquals(2f, zoomed.scale, 0.0001f)
        assertTrue(zoomed.offsetX in -zoomed.maxOffsetX..zoomed.maxOffsetX)
        assertTrue(zoomed.offsetY in -zoomed.maxOffsetY..zoomed.maxOffsetY)
        assertFalse("Panning + zooming should move away from default (0, 0)", zoomed.offsetX == 0f && zoomed.offsetY == 0f)
    }
}
