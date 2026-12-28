package com.example.ui.space

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import com.example.data.model.CoverCatalog
import com.example.data.model.PaperTemplate
import com.example.engine3d.CoverBitmapFactory
import com.example.ui.components.JournalCoverStudioSheet
import com.example.ui.theme.InkPaperTheme
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class CoverStudioBitmapLifecycleTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun rapidCoverSwitchTitleEditsAndDismiss_neverSynchronouslyRecyclesBoundPreviewBitmaps() {
        val renderedBitmaps = CopyOnWriteArrayList<Bitmap>()
        val renderedKeys = CopyOnWriteArrayList<String>()
        var showSheet by mutableStateOf(true)
        val firstFourCovers = CoverCatalog.builtInCovers.take(4)
        assertTrue("Expected at least 4 built-in covers for lifecycle test", firstFourCovers.size >= 4)

        composeRule.setContent {
            InkPaperTheme {
                if (showSheet) {
                    JournalCoverStudioSheet(
                        initialTitle = "初始标题",
                        initialCoverType = "BUILTIN",
                        initialCoverValue = firstFourCovers[0].id,
                        initialTemplate = PaperTemplate.PURE_WHITE,
                        isEditing = false,
                        onDismiss = { showSheet = false },
                        onImportCustomCover = { _, _ -> },
                        onConfirm = { _, _, _, _ -> },
                        coverPreviewRenderer = { ctx, journal ->
                            withContext(Dispatchers.IO) {
                                CoverBitmapFactory.renderJournalCover(
                                    context = ctx,
                                    journal = journal,
                                    width = 256,
                                    height = 350
                                ).also {
                                    renderedBitmaps.add(it)
                                    renderedKeys.add("${journal.coverValue}|${journal.title}")
                                }
                            }
                        }
                    )
                }
            }
        }

        // Wait for initial preview bitmap to bind and render
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            renderedKeys.any { it == "${firstFourCovers[0].id}|初始标题" } &&
                composeRule.onAllNodesWithTag("cover_studio_preview_bitmap")
                    .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("cover_studio_preview_bitmap").assertIsDisplayed()

        // Switch through multiple built-in covers (colors/materials)
        for (i in 1 until firstFourCovers.size) {
            val targetId = firstFourCovers[i].id
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("cover_studio_builtin_$targetId")
                .performClick()
            composeRule.waitForIdle()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                renderedKeys.any { it == "$targetId|初始标题" }
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("cover_studio_preview_bitmap").assertIsDisplayed()
            assertTrue(
                "Previously rendered preview bitmaps must not be synchronously recycled while switching covers (renderedKeys=$renderedKeys)",
                renderedBitmaps.none { it.isRecycled }
            )
        }

        // Rapidly edit title multiple times (exercises 120ms debounce) and wait for final preview
        val lastCoverId = firstFourCovers.last().id
        composeRule.onNodeWithTag("journal_title_input").performTextReplacement("京都")
        composeRule.onNodeWithTag("journal_title_input").performTextReplacement("京都手帐")
        composeRule.onNodeWithTag("journal_title_input").performTextReplacement("2026 京都灵感手帐")

        composeRule.waitUntil(timeoutMillis = 10_000L) {
            renderedKeys.any { it == "$lastCoverId|2026 京都灵感手帐" }
        }
        composeRule.onNodeWithTag("cover_studio_preview_bitmap").assertIsDisplayed()
        assertTrue(
            "Preview bitmaps must remain non-recycled after title updates",
            renderedBitmaps.none { it.isRecycled }
        )

        // Dismiss / unmount the sheet and verify no bound bitmap is synchronously recycled on dispose
        composeRule.runOnIdle {
            showSheet = false
        }
        composeRule.waitForIdle()

        assertTrue(
            "Expected multiple preview bitmaps to have been rendered across cover & title changes (renderedKeys=$renderedKeys)",
            renderedBitmaps.size >= firstFourCovers.size + 1
        )
        renderedBitmaps.forEachIndexed { index, bitmap ->
            assertFalse(
                "Preview bitmap #$index must not be synchronously recycled on sheet dismissal",
                bitmap.isRecycled
            )
        }
    }

    @Test
    fun switchingBetweenClothMaterialAndIllustratedCovers_displaysNewPreviewWithoutRecyclingPrevious() {
        val renderedBitmaps = CopyOnWriteArrayList<Bitmap>()
        val clothCover = CoverCatalog.builtInCovers.first { it.drawableRes == null }
        val illustratedCover = CoverCatalog.builtInCovers.first { it.drawableRes != null }
        var showSheet by mutableStateOf(true)

        composeRule.setContent {
            InkPaperTheme {
                if (showSheet) {
                    JournalCoverStudioSheet(
                        initialTitle = "材质切换测试",
                        initialCoverType = "BUILTIN",
                        initialCoverValue = clothCover.id,
                        initialTemplate = PaperTemplate.CREAM_JOURNAL,
                        isEditing = false,
                        onDismiss = { showSheet = false },
                        onImportCustomCover = { _, _ -> },
                        onConfirm = { _, _, _, _ -> },
                        coverPreviewRenderer = { ctx, journal ->
                            withContext(Dispatchers.IO) {
                                CoverBitmapFactory.renderJournalCover(
                                    context = ctx,
                                    journal = journal,
                                    width = 256,
                                    height = 350
                                ).also { renderedBitmaps.add(it) }
                            }
                        }
                    )
                }
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            renderedBitmaps.size >= 1 &&
                composeRule.onAllNodesWithTag("cover_studio_preview_bitmap")
                    .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()
        val initialBitmap = renderedBitmaps.first()

        // Switch from cloth cover to illustrated cover
        composeRule.onNodeWithTag("cover_studio_builtin_${illustratedCover.id}").performClick()
        composeRule.waitForIdle()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            renderedBitmaps.size >= 2
        }
        composeRule.waitForIdle()

        // Previous cloth preview bitmap must not be synchronously recycled
        assertFalse(
            "Initial cloth preview bitmap must not be recycled when replaced by new cover preview",
            initialBitmap.isRecycled
        )
        composeRule.onNodeWithTag("cover_studio_preview_bitmap").assertIsDisplayed()

        // Dismiss sheet and verify all rendered bitmaps stay unrecycled
        composeRule.runOnIdle {
            showSheet = false
        }
        composeRule.waitForIdle()
        renderedBitmaps.forEach { bitmap ->
            assertFalse(
                "Bound preview bitmap must not be recycled on sheet dispose",
                bitmap.isRecycled
            )
        }
    }
}
