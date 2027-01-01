package com.example.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.InkPaperDatabase
import com.example.data.local.InkPaperRepository
import com.example.data.local.JournalEntity
import com.example.data.local.PageEntity
import com.example.data.local.PreferencesRepository
import com.example.data.local.RestoreConflictStrategy
import com.example.data.local.StudioSettings
import com.example.data.model.CoverArtType
import com.example.data.model.CoverCatalog
import com.example.data.model.CoverSpineColorCatalog
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.engine3d.CoverBitmapFactory
import com.example.engine3d.LodTextureManager
import com.example.engine3d.SceneHudSnapshot
import com.example.engine3d.SceneMode
import com.example.ui.components.JournalCoverStudioSheet
import com.example.ui.theme.InkPaperTheme
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
class InlineTitleAndCoverSpineColorTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun sampleJournal(
        id: String = "j_1",
        title: String = "未命名笔记本",
        coverValue: String = "cloth_espresso",
        coverShowTitle: Boolean = false,
        coverSpineColorArgb: Long? = null
    ): JournalEntity = JournalEntity(
        id = id,
        title = title,
        coverType = "BUILTIN",
        coverValue = coverValue,
        defaultTemplate = PaperTemplate.PURE_WHITE.name,
        sortOrder = 0,
        createdAt = 1_000L,
        updatedAt = 2_000L,
        coverShowTitle = coverShowTitle,
        coverSpineColorArgb = coverSpineColorArgb
    )

    private fun countDifferingPixels(a: Bitmap, b: Bitmap, startX: Int): Int {
        var diffs = 0
        for (y in 0 until minOf(a.height, b.height)) {
            for (x in startX until minOf(a.width, b.width)) {
                if (a.getPixel(x, y) != b.getPixel(x, y)) {
                    diffs++
                }
            }
        }
        return diffs
    }

    @Test
    fun coverArtType_supportsCoverTitleToggleMatchesExpectedSingleSourceOfTruth() {
        val expectedTrue = setOf(
            CoverArtType.SOLID_CLOTH,
            CoverArtType.LINEN_STRIPE,
            CoverArtType.BOTANICAL_MINIMAL,
            CoverArtType.ARCH_MINIMAL,
            CoverArtType.VIDEO_2023_DIARY,
            CoverArtType.VIDEO_2022_TIGER
        )
        CoverArtType.entries.forEach { type ->
            assertEquals(
                "Unexpected supportsCoverTitleToggle for $type",
                type in expectedTrue,
                type.supportsCoverTitleToggle
            )
        }
    }

    @Test
    fun coverBitmapFactory_classicClothCoversRespectCoverShowTitleIn3dAndThumbnail() {
        val diaryCover = com.example.data.model.BuiltInCover(
            id = "legacy_2023_diary",
            title = "2023 日记",
            type = CoverArtType.VIDEO_2023_DIARY,
            primaryColor = androidx.compose.ui.graphics.Color(0xFF4F5D52),
            secondaryColor = androidx.compose.ui.graphics.Color(0xFF3E4B41),
            accentColor = androidx.compose.ui.graphics.Color(0xFFE9E2D2),
            spineColor = androidx.compose.ui.graphics.Color(0xFFEAE5DC),
            lightText = true
        )
        val tigerCover = com.example.data.model.BuiltInCover(
            id = "legacy_2022_tiger",
            title = "2022 寅虎",
            type = CoverArtType.VIDEO_2022_TIGER,
            primaryColor = androidx.compose.ui.graphics.Color(0xFF9E4432),
            secondaryColor = androidx.compose.ui.graphics.Color(0xFF7D3325),
            accentColor = androidx.compose.ui.graphics.Color(0xFFF3E2C6),
            spineColor = androidx.compose.ui.graphics.Color(0xFFF2EAE2),
            lightText = true
        )

        listOf(diaryCover, tigerCover).forEach { cover ->
            val thumbOff = CoverBitmapFactory.renderBuiltInCoverThumbnail(
                context = context,
                builtIn = cover,
                width = 144,
                height = 196,
                includeTitle = false,
                title = "2026 旅行速写"
            )
            val thumbOn = CoverBitmapFactory.renderBuiltInCoverThumbnail(
                context = context,
                builtIn = cover,
                width = 144,
                height = 196,
                includeTitle = true,
                title = "2026 旅行速写"
            )
            val thumbPanelStartX = (144 * 0.15f).toInt()
            val diffThumb = countDifferingPixels(thumbOff, thumbOn, thumbPanelStartX)
            assertTrue(
                "Thumbnail ${cover.id} should render title pixels when includeTitle=true (diffs=$diffThumb)",
                diffThumb > 20
            )
            thumbOff.recycle()
            thumbOn.recycle()
        }

        val clothCover = CoverCatalog.findById("cloth_espresso")
        val withoutTitle3d = CoverBitmapFactory.renderJournalCover(
            context = context,
            journal = sampleJournal(
                id = "j_${clothCover.id}_off",
                title = "2026 旅行速写",
                coverValue = clothCover.id,
                coverShowTitle = false
            ),
            width = 256,
            height = 350
        )
        val withTitle3d = CoverBitmapFactory.renderJournalCover(
            context = context,
            journal = sampleJournal(
                id = "j_${clothCover.id}_on",
                title = "2026 旅行速写",
                coverValue = clothCover.id,
                coverShowTitle = true
            ),
            width = 256,
            height = 350
        )
        val panelStartX = (256 * 0.15f).toInt()
        val diff3d = countDifferingPixels(withoutTitle3d, withTitle3d, panelStartX)
        assertTrue(
            "3D cover ${clothCover.id} should render title pixels when coverShowTitle=true (diffs=$diff3d)",
            diff3d > 50
        )
        withoutTitle3d.recycle()
        withTitle3d.recycle()
    }

    @Test
    fun coverBitmapFactory_customSpineColorOverridesAutoAndNullFallsBack() {
        val cover = CoverCatalog.builtInCovers.first { it.id == "cloth_oat" }
        val customSpineArgb = 0xFF2B4338L

        assertEquals(
            customSpineArgb.toInt(),
            CoverBitmapFactory.resolveSpineColorForCover(
                coverType = "BUILTIN",
                coverValue = cover.id,
                customSpineColorArgb = customSpineArgb
            )
        )
        assertNotEquals(
            customSpineArgb.toInt(),
            CoverBitmapFactory.resolveSpineColorForCover(
                coverType = "BUILTIN",
                coverValue = cover.id,
                customSpineColorArgb = null
            )
        )

        val autoBmp = CoverBitmapFactory.renderJournalCover(
            context = context,
            journal = sampleJournal(coverValue = cover.id, coverSpineColorArgb = null),
            width = 256,
            height = 350
        )
        val customBmp = CoverBitmapFactory.renderJournalCover(
            context = context,
            journal = sampleJournal(coverValue = cover.id, coverSpineColorArgb = customSpineArgb),
            width = 256,
            height = 350
        )
        // Sample center of spine strip (around x=12, y=175 where sheen is transparent)
        val autoPixel = autoBmp.getPixel(14, 175)
        val customPixel = customBmp.getPixel(14, 175)
        assertNotEquals("Custom spine color must change rendered spine pixel", autoPixel, customPixel)
        assertTrue(
            "Deep forest custom spine should be green-dominant (r=${Color.red(customPixel)}, g=${Color.green(customPixel)}, b=${Color.blue(customPixel)})",
            Color.green(customPixel) > Color.red(customPixel)
        )
        autoBmp.recycle()
        customBmp.recycle()
    }

    @Test
    fun lodTextureManager_buildCoverSignatureChangesWithSpineColor() {
        val mgr = LodTextureManager(
            context = context,
            parsePageContent = { PageContent() },
            onTextureReady = {}
        )
        val autoJournal = sampleJournal(coverSpineColorArgb = null)
        val customJournal = autoJournal.copy(coverSpineColorArgb = 0xFF232220L)
        assertNotEquals(
            mgr.buildCoverSignature(autoJournal),
            mgr.buildCoverSignature(customJournal)
        )
    }

    @Test
    fun migration6To7_addsNullableCoverSpineColorAndBackupRemainsCompatible() = runBlocking {
        val dbName = "test_migration_v6_v7_${UUID.randomUUID()}.db"
        context.deleteDatabase(dbName)

        val v6Helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(6) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `journals` (
                                `id` TEXT NOT NULL,
                                `title` TEXT NOT NULL,
                                `coverType` TEXT NOT NULL,
                                `coverValue` TEXT NOT NULL,
                                `defaultTemplate` TEXT NOT NULL,
                                `sortOrder` INTEGER NOT NULL,
                                `createdAt` INTEGER NOT NULL,
                                `updatedAt` INTEGER NOT NULL,
                                `deletedAt` INTEGER,
                                `coverCropScale` REAL NOT NULL,
                                `coverCropOffsetX` REAL NOT NULL,
                                `coverCropOffsetY` REAL NOT NULL,
                                `coverShowTitle` INTEGER NOT NULL,
                                PRIMARY KEY(`id`)
                            )
                            """.trimIndent()
                        )
                        db.execSQL("CREATE INDEX IF NOT EXISTS `index_journals_deletedAt` ON `journals` (`deletedAt`)")
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `pages` (
                                `id` TEXT NOT NULL,
                                `journalId` TEXT NOT NULL,
                                `pageIndex` INTEGER NOT NULL,
                                `title` TEXT NOT NULL,
                                `paperTemplate` TEXT NOT NULL,
                                `paperGrainEnabled` INTEGER NOT NULL,
                                `contentJson` TEXT NOT NULL,
                                `updatedAt` INTEGER NOT NULL,
                                `noteSearchText` TEXT NOT NULL,
                                `hasPhotos` INTEGER NOT NULL,
                                `photoFileNames` TEXT NOT NULL,
                                PRIMARY KEY(`id`),
                                FOREIGN KEY(`journalId`) REFERENCES `journals`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                            )
                            """.trimIndent()
                        )
                        db.execSQL("CREATE INDEX IF NOT EXISTS `index_pages_journalId_pageIndex` ON `pages` (`journalId`, `pageIndex`)")
                        db.execSQL("CREATE INDEX IF NOT EXISTS `index_pages_hasPhotos` ON `pages` (`hasPhotos`)")
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `page_search_index` (
                                `pageId` TEXT NOT NULL,
                                `journalId` TEXT NOT NULL,
                                `pageIndex` INTEGER NOT NULL,
                                `title` TEXT NOT NULL,
                                `noteSearchText` TEXT NOT NULL,
                                `updatedAt` INTEGER NOT NULL,
                                PRIMARY KEY(`pageId`),
                                FOREIGN KEY(`pageId`) REFERENCES `pages`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                            )
                            """.trimIndent()
                        )
                        db.execSQL("CREATE INDEX IF NOT EXISTS `index_page_search_index_updatedAt` ON `page_search_index` (`updatedAt`)")
                        db.execSQL("CREATE INDEX IF NOT EXISTS `index_page_search_index_journalId` ON `page_search_index` (`journalId`)")
                        InkPaperDatabase.installSearchIndexTriggers(db)
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        v6Helper.writableDatabase.execSQL(
            "INSERT INTO journals VALUES ('j_v6_1', '旧版本笔记', 'BUILTIN', 'cloth_oat', 'PURE_WHITE', 0, 1000, 2000, NULL, 1.0, 0.0, 0.0, 1)"
        )
        v6Helper.close()

        val migratedDb = Room.databaseBuilder(context, InkPaperDatabase::class.java, dbName)
            .addMigrations(
                InkPaperDatabase.MIGRATION_1_2,
                InkPaperDatabase.MIGRATION_2_3,
                InkPaperDatabase.MIGRATION_3_4,
                InkPaperDatabase.MIGRATION_4_5,
                InkPaperDatabase.MIGRATION_5_6,
                InkPaperDatabase.MIGRATION_6_7,
                InkPaperDatabase.MIGRATION_7_8
            )
            .allowMainThreadQueries()
            .build()

        val legacyBackupFile = File(context.cacheDir, "legacy_v6_backup_${UUID.randomUUID()}.zip")
        val roundTripBackupFile = File(context.cacheDir, "v7_backup_${UUID.randomUUID()}.zip")

        try {
            val migratedJournal = migratedDb.dao().getJournalById("j_v6_1")
            assertNotNull(migratedJournal)
            assertNull("Migrated v6 journal must default coverSpineColorArgb to null", migratedJournal!!.coverSpineColorArgb)

            val repo = InkPaperRepository(context, migratedDb.dao(), PreferencesRepository(context), migratedDb)
            val customSpine = CoverSpineColorCatalog.curatedSpineColorsArgb[1]
            repo.updateJournalMeta(
                journal = migratedJournal,
                newTitle = migratedJournal.title,
                newCoverType = migratedJournal.coverType,
                newCoverValue = migratedJournal.coverValue,
                newCoverSpineColorArgb = customSpine
            )
            val persisted = migratedDb.dao().getJournalById("j_v6_1")!!
            assertEquals(customSpine, persisted.coverSpineColorArgb)

            // Verify export/restore round-trip preserves custom spine color
            FileOutputStream(roundTripBackupFile).use { out ->
                val exportResult = repo.exportBackupToStream(out)
                assertTrue("Export should succeed: ${exportResult.exceptionOrNull()}", exportResult.isSuccess)
            }
            // Clear custom spine color locally, then restore with OVERWRITE_ALL
            repo.updateJournalMeta(
                journal = persisted,
                newTitle = persisted.title,
                newCoverType = persisted.coverType,
                newCoverValue = persisted.coverValue,
                newCoverSpineColorArgb = null
            )
            assertNull(migratedDb.dao().getJournalById("j_v6_1")!!.coverSpineColorArgb)
            roundTripBackupFile.inputStream().use { input ->
                val restoreResult = repo.importBackupFromStream(input, RestoreConflictStrategy.OVERWRITE_ALL)
                assertTrue("Restore should succeed: ${restoreResult.exceptionOrNull()}", restoreResult.isSuccess)
            }
            assertEquals(customSpine, migratedDb.dao().getJournalById("j_v6_1")!!.coverSpineColorArgb)

            // Verify legacy backup JSON without coverSpineColorArgb imports cleanly as null
            val legacyJson = """
                {
                  "schemaVersion": 2,
                  "exportedAt": 5000,
                  "journals": [
                    {
                      "id": "j_legacy_backup",
                      "title": "历史备份本",
                      "coverType": "BUILTIN",
                      "coverValue": "cloth_espresso",
                      "defaultTemplate": "PURE_WHITE",
                      "sortOrder": 1,
                      "createdAt": 1000,
                      "updatedAt": 5000
                    }
                  ],
                  "pages": []
                }
            """.trimIndent()
            ZipOutputStream(FileOutputStream(legacyBackupFile)).use { zos ->
                zos.putNextEntry(ZipEntry("library.json"))
                zos.write(legacyJson.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            legacyBackupFile.inputStream().use { input ->
                val legacyResult = repo.importBackupFromStream(input, RestoreConflictStrategy.KEEP_NEWER)
                assertTrue("Legacy restore should succeed: ${legacyResult.exceptionOrNull()}", legacyResult.isSuccess)
            }
            val restoredLegacy = migratedDb.dao().getJournalById("j_legacy_backup")
            assertNotNull(restoredLegacy)
            assertNull("Legacy backup without coverSpineColorArgb must default to null", restoredLegacy!!.coverSpineColorArgb)

            // Verify lightweight renameJournal trims, rejects blank, and caps length at 60
            assertNull(repo.renameJournal(restoredLegacy, "   "))
            val longTitle = "  " + "A".repeat(80) + "  "
            val renamed = repo.renameJournal(restoredLegacy, longTitle)
            assertNotNull(renamed)
            assertEquals(60, renamed!!.title.length)
            assertEquals("A".repeat(60), migratedDb.dao().getJournalById("j_legacy_backup")!!.title)
        } finally {
            migratedDb.close()
            context.deleteDatabase(dbName)
            legacyBackupFile.delete()
            roundTripBackupFile.delete()
        }
    }

    @Test
    fun coverStudioSheet_showsTitleToggleForClassicClothAndPersistsCustomSpineColor() {
        val clothCover = CoverCatalog.findById("cloth_espresso")
        val expectedSpineArgb = CoverSpineColorCatalog.curatedSpineColorsArgb[2]
        var confirmedShowTitle: Boolean? = null
        var confirmedSpineArgb: Long? = -1L

        composeRule.setContent {
            InkPaperTheme {
                JournalCoverStudioSheet(
                    initialTitle = "经典日记本",
                    initialCoverType = "BUILTIN",
                    initialCoverValue = clothCover.id,
                    initialTemplate = PaperTemplate.PURE_WHITE,
                    isEditing = true,
                    initialCoverShowTitle = false,
                    initialCoverSpineColorArgb = null,
                    onDismiss = {},
                    onImportCustomCover = { _, _ -> },
                    onConfirm = { _, _, _, _ -> },
                    onConfirmWithFullMeta = { _, _, _, _, _, _, _, showTitle, spineColorArgb ->
                        confirmedShowTitle = showTitle
                        confirmedSpineArgb = spineColorArgb
                    }
                )
            }
        }

        // Classic cloth cover VIDEO_2023_DIARY must display the title toggle row
        composeRule.onNodeWithTag("cover_studio_show_title_row").assertIsDisplayed()
        composeRule.onNodeWithTag("cover_studio_show_title_switch").performClick()

        // Spine color selector must display Auto and custom color swatches
        composeRule.onNodeWithTag("cover_studio_spine_color_section").assertIsDisplayed()
        composeRule.onNodeWithTag("cover_studio_spine_color_2").performScrollTo().performClick()

        composeRule.onNodeWithTag("journal_confirm_button").performScrollTo().performClick()

        assertEquals(true, confirmedShowTitle)
        assertEquals(expectedSpineArgb, confirmedSpineArgb)
    }

    @Test
    fun spaceHudOverlay_inlineTitleRenameSubmitsTrimmedRejectsBlankAndExitsOnFocusChange() {
        val j1 = sampleJournal(id = "j_1", title = "第一本")
        val j2 = sampleJournal(id = "j_2", title = "第二本")
        var focusedIndex by mutableIntStateOf(0)
        val renames = mutableListOf<Pair<String, String>>()

        composeRule.setContent {
            InkPaperTheme {
                SpaceHudOverlay(
                    hud = SceneHudSnapshot(
                        mode = SceneMode.SHELF,
                        focusedJournalIndex = focusedIndex,
                        focusedJournalId = if (focusedIndex == 0) j1.id else j2.id,
                        openProgress = 0f
                    ),
                    journals = listOf(j1, j2),
                    trashedJournals = emptyList(),
                    journalPageCounts = mapOf(j1.id to 3, j2.id to 1),
                    settings = StudioSettings(),
                    onSelectJournalFromSearch = {},
                    onOpenFocusedJournalGrid = {},
                    onOpenPageDirect = { _, _ -> },
                    onCreateJournal = { _, _, _, _ -> },
                    onCreatePageWithPhotoInJournal = { _, _ -> },
                    onCreatePageWithNoteInJournal = { _, _, _ -> },
                    onUpdateJournal = { _, _, _, _ -> },
                    onRenameJournal = { journal, newTitle -> renames.add(journal.id to newTitle) },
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

        // Click title to open inline editor
        composeRule.onNodeWithTag("space_header_title").performClick()
        composeRule.onNodeWithTag("inline_title_input").assertIsDisplayed()

        // Blank input disables confirm button
        composeRule.onNodeWithTag("inline_title_input").performTextReplacement("   ")
        composeRule.onNodeWithTag("inline_title_confirm_button").assertIsNotEnabled()
        assertTrue(renames.isEmpty())

        // Valid input trims and submits on confirm
        composeRule.onNodeWithTag("inline_title_input").performTextReplacement("  2026 旅行速写  ")
        composeRule.onNodeWithTag("inline_title_confirm_button").performClick()
        assertEquals(listOf("j_1" to "2026 旅行速写"), renames)
        assertTrue(composeRule.onAllNodesWithTag("inline_title_input").fetchSemanticsNodes().isEmpty())

        // Re-open inline editor, then simulate swiping 3D shelf to j2 -> must auto-exit without writing to j2
        composeRule.onNodeWithTag("space_header_title").performClick()
        composeRule.onNodeWithTag("inline_title_input").assertIsDisplayed()
        composeRule.onNodeWithTag("inline_title_input").performTextReplacement("未提交草稿")
        focusedIndex = 1
        composeRule.waitForIdle()
        assertTrue(
            "Inline editor must auto-exit when focused journal changes",
            composeRule.onAllNodesWithTag("inline_title_input").fetchSemanticsNodes().isEmpty()
        )
        assertEquals(1, renames.size)
        composeRule.onNodeWithText("第二本").assertIsDisplayed()
    }

    @Test
    fun pagesHudOverlay_inlineTitleRenameSubmitsViaImeAndAutoExitsOnModeSwitch() {
        val j1 = sampleJournal(id = "j_pages", title = "原画页本")
        val page = PageEntity(
            id = "p_1",
            journalId = j1.id,
            pageIndex = 0,
            title = "第 1 页",
            paperTemplate = PaperTemplate.PURE_WHITE.name,
            updatedAt = 2_000L
        )
        var gridFanBlend by mutableStateOf(0f)
        val renames = mutableListOf<Pair<String, String>>()

        composeRule.setContent {
            InkPaperTheme {
                PagesHudOverlay(
                    hud = SceneHudSnapshot(
                        mode = SceneMode.FAN_SPREAD,
                        focusedJournalIndex = 0,
                        focusedJournalId = j1.id,
                        openProgress = 1f,
                        gridFanBlend = gridFanBlend,
                        canvasZoomProgress = 0f
                    ),
                    journal = j1,
                    pages = listOf(page),
                    allJournals = listOf(j1),
                    settings = StudioSettings(),
                    parsePageContent = { PageContent() },
                    onBackToShelf = {},
                    onRenameJournal = { journal, newTitle -> renames.add(journal.id to newTitle) },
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

        // Portrait accordion mode: click title, edit, submit via IME Done
        composeRule.onNodeWithTag("pages_header_title").performClick()
        composeRule.onNodeWithTag("inline_title_input").assertIsDisplayed()
        composeRule.onNodeWithTag("inline_title_input").performTextReplacement("  新标题  ")
        composeRule.onNodeWithTag("inline_title_input").performImeAction()
        assertEquals(listOf("j_pages" to "新标题"), renames)
        assertTrue(composeRule.onAllNodesWithTag("inline_title_input").fetchSemanticsNodes().isEmpty())

        // Re-open inline editor, then switch from Accordion to Grid mode -> must auto-exit
        composeRule.onNodeWithTag("pages_header_title").performClick()
        composeRule.onNodeWithTag("inline_title_input").assertIsDisplayed()
        gridFanBlend = 1f
        composeRule.waitForIdle()
        assertTrue(
            "Inline editor must auto-exit when switching view mode",
            composeRule.onAllNodesWithTag("inline_title_input").fetchSemanticsNodes().isEmpty()
        )
        // Grid mode title is also clickable to enter inline edit
        composeRule.onNodeWithTag("pages_header_title").performClick()
        composeRule.onNodeWithTag("inline_title_input").assertIsDisplayed()
    }
}
