package com.example.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.data.local.JournalEntity
import com.example.data.local.PageEntity
import com.example.data.local.StudioSettings
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.engine3d.SceneHudSnapshot
import com.example.engine3d.SceneMode
import com.example.ui.CanvasToolState
import com.example.ui.PagesHudOverlay
import com.example.ui.canvas.PhysicalToolTray
import com.example.ui.theme.InkPaperTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PaperTemplatesAndCustomTintTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun paperTemplateEnum_supportsIsometricAndPlannerWithBackwardCompatibleDeserialization() {
        assertEquals(PaperTemplate.ISOMETRIC, PaperTemplate.fromNameOrDefault("ISOMETRIC"))
        assertEquals(PaperTemplate.PLANNER, PaperTemplate.fromNameOrDefault("PLANNER"))
        assertEquals(PaperTemplate.DOT_GRID, PaperTemplate.fromNameOrDefault("DOT_GRID"))
        assertEquals(PaperTemplate.PURE_WHITE, PaperTemplate.fromNameOrDefault("UNKNOWN_FUTURE_TEMPLATE"))
        assertEquals(PaperTemplate.CREAM_JOURNAL, PaperTemplate.fromNameOrDefault(null, PaperTemplate.CREAM_JOURNAL))
        assertTrue(PaperTemplate.entries.contains(PaperTemplate.ISOMETRIC))
        assertTrue(PaperTemplate.entries.contains(PaperTemplate.PLANNER))
    }

    @Test
    fun paperRenderer_drawsIsometricAndPlannerWithAdaptiveContrastOnLightAndDarkCustomColors() {
        val lightCustomArgb = 0xFFF5EFE2L
        val darkCustomArgb = 0xFF1F2A38L

        for (template in listOf(PaperTemplate.ISOMETRIC, PaperTemplate.PLANNER)) {
            val lightBmp = Bitmap.createBitmap(480, 360, Bitmap.Config.ARGB_8888)
            val darkBmp = Bitmap.createBitmap(480, 360, Bitmap.Config.ARGB_8888)

            PaperRenderer.drawPaperBackground(
                canvas = Canvas(lightBmp),
                width = 480f,
                height = 360f,
                template = template,
                grainEnabled = false,
                customTintArgb = lightCustomArgb
            )
            PaperRenderer.drawPaperBackground(
                canvas = Canvas(darkBmp),
                width = 480f,
                height = 360f,
                template = template,
                grainEnabled = true,
                customTintArgb = darkCustomArgb
            )

            val lightDiff = countPixelsDifferingFrom(lightBmp, lightCustomArgb.toInt())
            val darkDiff = countPixelsDifferingFrom(darkBmp, darkCustomArgb.toInt())
            assertTrue("${template.name} on light custom paper must draw visible template lines ($lightDiff)", lightDiff > 500)
            assertTrue("${template.name} on dark custom paper must draw visible adaptive lines ($darkDiff)", darkDiff > 500)
        }
    }

    @Test
    fun hslAndArgbRoundTrip_producesOpaqueArgbForArbitraryCustomPaperColors() {
        val samples = listOf(0xFF28A994L, 0xFFC9262FL, 0xFF4783C9L, 0xFFF5EFE2L, 0xFF2B241FL)
        for (color in samples) {
            val hsl = PaperRenderer.argbToHsl(color)
            val reconstructed = PaperRenderer.hslToOpaqueArgb(hsl[0], hsl[1], hsl[2])
            assertEquals("Alpha must be opaque 0xFF", 0xFFL, (reconstructed ushr 24) and 0xFFL)
            val rDiff = kotlin.math.abs(((color shr 16) and 0xFFL) - ((reconstructed shr 16) and 0xFFL))
            val gDiff = kotlin.math.abs(((color shr 8) and 0xFFL) - ((reconstructed shr 8) and 0xFFL))
            val bDiff = kotlin.math.abs((color and 0xFFL) - (reconstructed and 0xFFL))
            assertTrue("RGB round-trip drift should be <= 2", rDiff <= 2 && gDiff <= 2 && bDiff <= 2)
        }
        assertTrue(PaperRenderer.isDarkColor(0xFF1F2A38.toInt()))
        assertFalse(PaperRenderer.isDarkColor(0xFFF5EFE2.toInt()))
    }

    @Test
    fun pagesHudOverlay_showsMoveToJournalSelectorAndAppliesCustomPaperTint() {
        val j1 = JournalEntity(
            id = "j-1",
            title = "素描本",
            coverType = "BUILTIN",
            coverValue = "cloth_espresso",
            defaultTemplate = PaperTemplate.PURE_WHITE.name,
            sortOrder = 0,
            createdAt = 1L,
            updatedAt = 1L
        )
        val j2 = j1.copy(id = "j-2", title = "日程本", sortOrder = 1)
        val page = PageEntity(
            id = "p-1",
            journalId = j1.id,
            pageIndex = 0,
            title = "第 1 页",
            paperTemplate = PaperTemplate.PLANNER.name,
            updatedAt = 1L
        )

        var movedPair: Pair<PageEntity, JournalEntity>? = null
        var appliedTint: Pair<String, Long?>? = null

        composeRule.setContent {
            InkPaperTheme {
                PagesHudOverlay(
                    hud = SceneHudSnapshot(
                        mode = SceneMode.FAN_SPREAD,
                        focusedJournalId = j1.id,
                        currentPageIndex = 0,
                        openProgress = 1f,
                        gridFanBlend = 0f
                    ),
                    journal = j1,
                    pages = listOf(page),
                    allJournals = listOf(j1, j2),
                    settings = StudioSettings(),
                    parsePageContent = { PageContent() },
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
                    onMovePageToJournal = { pg, dest -> movedPair = pg to dest },
                    onMovePagesToJournal = { _, _ -> },
                    onApplyTemplate = { _, _, _ -> },
                    onToggleGrain = { _, _ -> },
                    onSetPageTint = { pid, tint -> appliedTint = pid to tint },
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

        // 1. Direct "移至其他画册" button is displayed and moves page in 1 tap on target journal
        composeRule.onNodeWithTag("pages_move_to_journal_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("move_destination_j-2").assertIsDisplayed().performClick()
        assertEquals(page.id, movedPair?.first?.id)
        assertEquals(j2.id, movedPair?.second?.id)

        // 2. Paper style sheet supports custom ARGB tint selection
        composeRule.onNodeWithTag("pages_more_button").performClick()
        composeRule.onNodeWithText("彩页底色与纸张底纹").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("paper_style_custom_tint_toggle").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("paper_style_apply_custom_tint_button").assertIsDisplayed().performClick()
        assertEquals(page.id, appliedTint?.first)
        assertNotNull(appliedTint?.second)
        assertEquals(0xFF000000L, appliedTint!!.second!! and 0xFF000000L)
    }

    @Test
    fun physicalToolTray_templateDrawerSupportsBrushColorAndCustomTintApply() {
        val brushArgb = 0xFF3E6860L
        val appliedTints = mutableListOf<Long?>()
        val appliedTemplates = mutableListOf<PaperTemplate>()

        composeRule.setContent {
            InkPaperTheme {
                PhysicalToolTray(
                    toolState = CanvasToolState(activeColorArgb = brushArgb, trayExpanded = true),
                    favoriteColors = emptyList(),
                    currentTemplate = PaperTemplate.PURE_WHITE,
                    grainEnabled = true,
                    pageBackgroundArgb = null,
                    pageIndexLabel = "1 / 1",
                    palmRejectionEnabled = false,
                    isEyedropperActive = false,
                    onToggleEyedropper = {},
                    onSelectTool = {},
                    onToggleEraserSoftness = {},
                    onSelectColor = {},
                    onSelectPaletteIndex = {},
                    onOpenColorMixer = {},
                    onSetTrayExpanded = {},
                    onPickPhoto = {},
                    onAddTextNote = {},
                    onOpenExport = {},
                    onTogglePalmRejection = {},
                    onToggleSpreadMode = {},
                    onFlipPage = {},
                    onClearCanvas = {},
                    onApplyTemplate = { tmpl, _ -> appliedTemplates.add(tmpl) },
                    onToggleGrain = {},
                    onSetPageTint = { appliedTints.add(it) }
                )
            }
        }

        // Open template drawer -> expand tint sub-row -> tap "用画笔色" & "自定义底色"
        composeRule.onNodeWithTag("canvas_template_drawer_button").performClick()
        composeRule.onNodeWithTag("template_card_${PaperTemplate.ISOMETRIC.name}").performScrollTo().performClick()
        composeRule.onNodeWithTag("template_card_${PaperTemplate.PLANNER.name}").performScrollTo().performClick()
        assertEquals(listOf(PaperTemplate.ISOMETRIC, PaperTemplate.PLANNER), appliedTemplates)

        composeRule.onNodeWithTag("template_tint_plus_card").performScrollTo().performClick()
        composeRule.onNodeWithTag("template_tint_use_brush").performScrollTo().performClick()
        assertEquals(brushArgb, appliedTints.last())

        composeRule.onNodeWithTag("template_custom_tint_toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("template_custom_tint_apply").performClick()
        assertTrue(appliedTints.size >= 2)
        assertNotNull(appliedTints.last())
    }

    private fun countPixelsDifferingFrom(bmp: Bitmap, baseColor: Int): Int {
        var count = 0
        for (y in 0 until bmp.height step 2) {
            for (x in 0 until bmp.width step 2) {
                if (bmp.getPixel(x, y) != baseColor) count++
            }
        }
        return count
    }
}
