package com.example.ui.space

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.JournalEntity
import com.example.data.model.CoverCatalog
import com.example.data.model.PaperTemplate
import com.example.engine3d.CoverBitmapFactory
import com.example.ui.components.JournalCoverStudioSheet
import com.example.ui.theme.InkPaperTheme
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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

    @Test
    fun continuousCustomPhotoCropGesture_usesGpuLivePreviewAndCoalescesSingleRenderAfterRelease() {
        val context: Context = ApplicationProvider.getApplicationContext()
        CoverBitmapFactory.clearThumbnailCache()
        CoverBitmapFactory.resetSpineColorExtractionCountForTest()
        val photoFile = File(context.cacheDir, "live_crop_gesture_coalesce_test.png")
        val srcBmp = Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(srcBmp)
        val paint = Paint()
        paint.color = Color.rgb(215, 60, 60); canvas.drawRect(0f, 0f, 320f, 180f, paint)
        paint.color = Color.rgb(55, 185, 80); canvas.drawRect(320f, 0f, 640f, 180f, paint)
        paint.color = Color.rgb(50, 95, 220); canvas.drawRect(0f, 180f, 320f, 360f, paint)
        paint.color = Color.rgb(235, 195, 45); canvas.drawRect(320f, 180f, 640f, 360f, paint)
        FileOutputStream(photoFile).use { out ->
            srcBmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        srcBmp.recycle()

        val renderedBitmaps = CopyOnWriteArrayList<Bitmap>()
        val renderedJournals = CopyOnWriteArrayList<JournalEntity>()
        var showSheet by mutableStateOf(true)

        try {
            composeRule.setContent {
                InkPaperTheme {
                    if (showSheet) {
                        JournalCoverStudioSheet(
                            initialTitle = "手势合并测试",
                            initialCoverType = "CUSTOM_PHOTO",
                            initialCoverValue = photoFile.absolutePath,
                            initialTemplate = PaperTemplate.PURE_WHITE,
                            isEditing = true,
                            initialCoverCropScale = 2.0f,
                            onDismiss = { showSheet = false },
                            onImportCustomCover = { _, _ -> },
                            onConfirm = { _, _, _, _ -> },
                            coverPreviewRenderer = { ctx, journal ->
                                withContext(Dispatchers.IO) {
                                    renderedJournals.add(journal)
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

            // Wait for initial custom photo preview bitmap to settle
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                renderedJournals.size >= 1 &&
                    composeRule.onAllNodesWithTag("cover_studio_preview_bitmap")
                        .fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitForIdle()
            val baselineRenderCount = renderedJournals.size

            // Begin continuous drag gesture WITHOUT lifting the finger yet
            composeRule.onNodeWithTag("cover_studio_preview_card").performTouchInput {
                down(center)
                repeat(10) {
                    moveBy(Offset(6f, -4f), delayMillis = 16L)
                }
            }
            composeRule.waitForIdle()

            // While gesture is active: GPU live preview must be displayed and ZERO extra full renders triggered
            composeRule.onNodeWithTag("cover_studio_preview_live_crop").assertIsDisplayed()
            composeRule.onNodeWithTag("cover_studio_preview_spine").assertIsDisplayed()
            assertEquals(
                "Continuous crop drag must not trigger coverPreviewRenderer while gesture is active",
                baselineRenderCount,
                renderedJournals.size
            )

            // Lift finger to end the gesture -> triggers a single coalesced full cover synthesis
            composeRule.onNodeWithTag("cover_studio_preview_card").performTouchInput {
                up()
            }

            composeRule.waitUntil(timeoutMillis = 5_000L) {
                renderedJournals.size == baselineRenderCount + 1 &&
                    composeRule.onAllNodesWithTag("cover_studio_preview_bitmap")
                        .fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitForIdle()

            assertEquals(
                "Ending continuous crop gesture must coalesce into exactly one coverPreviewRenderer call",
                baselineRenderCount + 1,
                renderedJournals.size
            )
            val finalRendered = renderedJournals.last()
            assertTrue(
                "Final coalesced render should reflect updated crop offsets (offX=${finalRendered.coverCropOffsetX}, offY=${finalRendered.coverCropOffsetY})",
                abs(finalRendered.coverCropOffsetX) > 0.001f || abs(finalRendered.coverCropOffsetY) > 0.001f
            )
            composeRule.onNodeWithTag("cover_studio_preview_bitmap").assertIsDisplayed()
            assertEquals(
                "Spine color pixel scan must run only once for the same custom photo across gesture synthesis",
                1,
                CoverBitmapFactory.spineColorExtractionCountForTest
            )
            assertTrue(
                "Rendered preview bitmaps must remain unrecycled",
                renderedBitmaps.none { it.isRecycled }
            )

            composeRule.runOnIdle { showSheet = false }
            composeRule.waitForIdle()
        } finally {
            photoFile.delete()
            CoverBitmapFactory.clearThumbnailCache()
        }
    }
}
