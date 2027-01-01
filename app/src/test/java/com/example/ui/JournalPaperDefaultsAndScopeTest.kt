package com.example.ui

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.R
import com.example.data.local.BackupJournalDto
import com.example.data.local.InkPaperDatabase
import com.example.data.local.InkPaperRepository
import com.example.data.local.JournalEntity
import com.example.data.local.PageEntity
import com.example.data.local.PreferencesRepository
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.CanvasTextNote
import com.example.data.model.CollagePhotoItem
import com.example.data.model.PageContent
import com.example.data.model.PageTintCatalog
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import com.example.ui.canvas.PhysicalToolTray
import com.example.ui.theme.InkPaperTheme
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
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
import java.io.File
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class JournalPaperDefaultsAndScopeTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application
    private lateinit var context: Context

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        context = app
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun awaitCondition(timeoutMs: Long = 3_000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!predicate() && System.currentTimeMillis() < deadline) {
            Thread.sleep(20)
        }
        assertTrue("Condition did not become true within ${timeoutMs}ms", predicate())
    }

    @Test
    fun migration7to8_preservesDataSetsDefaultsAndDeserializesLegacyBackupDto() = runBlocking {
        val dbName = "migration_v7_v8_${UUID.randomUUID()}.db"
        context.deleteDatabase(dbName)

        val v7Helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(7) {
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
                                `coverCropScale` REAL NOT NULL DEFAULT 1.0,
                                `coverCropOffsetX` REAL NOT NULL DEFAULT 0.0,
                                `coverCropOffsetY` REAL NOT NULL DEFAULT 0.0,
                                `coverShowTitle` INTEGER NOT NULL DEFAULT 0,
                                `coverSpineColorArgb` INTEGER DEFAULT NULL,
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
                                `noteSearchText` TEXT NOT NULL DEFAULT '',
                                `hasPhotos` INTEGER NOT NULL DEFAULT 0,
                                `photoFileNames` TEXT NOT NULL DEFAULT '',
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

        v7Helper.writableDatabase.apply {
            execSQL(
                "INSERT INTO journals VALUES ('j_v7_1', '素描本', 'BUILTIN', 'cloth_oat', 'DOT_GRID', 0, 1000, 2000, NULL, 1.0, 0.0, 0.0, 1, 4281545523)"
            )
            execSQL(
                "INSERT INTO pages VALUES ('p_v7_1', 'j_v7_1', 0, '第 1 页', 'DOT_GRID', 1, '{\"strokes\":[],\"photos\":[],\"notes\":[]}', 3000, '', 0, '')"
            )
        }
        v7Helper.close()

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

        try {
            val migrated = migratedDb.dao().getJournalById("j_v7_1")
            assertNotNull(migrated)
            assertEquals("DOT_GRID", migrated!!.defaultTemplate)
            assertNull("v7->v8 migration must default defaultPageBackgroundArgb to null", migrated.defaultPageBackgroundArgb)
            assertTrue("v7->v8 migration must default defaultPaperGrainEnabled to true", migrated.defaultPaperGrainEnabled)

            val existingPage = migratedDb.dao().getPageById("p_v7_1")
            assertNotNull(existingPage)
            assertEquals("DOT_GRID", existingPage!!.paperTemplate)

            // Verify legacy BackupJournalDto JSON without new fields deserializes safely
            val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
            val adapter = moshi.adapter(BackupJournalDto::class.java)
            val legacyJson = """
                {
                  "id": "j_legacy",
                  "title": "旧版备份本",
                  "coverType": "BUILTIN",
                  "coverValue": "cloth_espresso",
                  "defaultTemplate": "CREAM_JOURNAL",
                  "sortOrder": 0,
                  "createdAt": 1000,
                  "updatedAt": 2000
                }
            """.trimIndent()
            val parsed = adapter.fromJson(legacyJson)
            assertNotNull(parsed)
            assertNull(parsed!!.defaultPageBackgroundArgb)
            assertTrue(parsed.defaultPaperGrainEnabled)
        } finally {
            migratedDb.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun repository_wholeJournalPaperDefaults_updateAllPagesPreserveContentAndInheritOnNewPage() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, InkPaperDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.dao()
            val prefs = PreferencesRepository(context)
            val repo = InkPaperRepository(context, dao, prefs, db)

            val journal = repo.createJournal(
                title = "整本测试本",
                coverType = "BUILTIN",
                coverValue = "cloth_espresso",
                defaultTemplate = PaperTemplate.PURE_WHITE
            )
            val p1 = dao.getPagesForJournalOnce(journal.id).first()
            val p2 = repo.createPage(journal.id)

            // Seed strokes, collage photo, and text note on p1 and p2
            val richContent1 = PageContent(
                strokes = listOf(
                    CanvasStroke(
                        id = "s1",
                        tool = BrushTool.FOUNTAIN_PEN.name,
                        colorArgb = 0xFF1F1C19L,
                        baseSize = 4f,
                        opacity = 1f,
                        points = listOf(
                            StrokePoint(x = 0.1f, y = 0.1f, pressure = 0.5f, timestamp = 100L),
                            StrokePoint(x = 0.4f, y = 0.4f, pressure = 0.6f, timestamp = 120L)
                        )
                    )
                ),
                photos = listOf(
                    CollagePhotoItem(
                        id = "ph1",
                        filePath = "/tmp/fake_photo_1.jpg",
                        centerX = 0.5f,
                        centerY = 0.5f,
                        widthNorm = 0.4f,
                        aspectRatio = 1.2f
                    )
                ),
                notes = listOf(
                    CanvasTextNote(
                        id = "n1",
                        text = "保留便签内容",
                        x = 0.2f,
                        y = 0.3f,
                        colorArgb = 0xFF222222L
                    )
                ),
                pageBackgroundArgb = null
            )
            val richContent2 = PageContent(
                notes = listOf(
                    CanvasTextNote(
                        id = "n2",
                        text = "第二页便签",
                        x = 0.3f,
                        y = 0.3f,
                        colorArgb = 0xFF333333L
                    )
                ),
                pageBackgroundArgb = 0xFFF3EFE6L
            )
            repo.savePageContent(p1.id, richContent1)
            repo.savePageContent(p2.id, richContent2)

            val warmGrayTint = 0xFFEAE5DCL
            repo.setPageTemplate(p1.id, PaperTemplate.DOT_GRID, applyToJournalId = journal.id)
            repo.setPageGrain(p1.id, enabled = false, applyToJournalId = journal.id)
            repo.setJournalBackgroundTint(journal.id, warmGrayTint)

            // Verify journal defaults updated
            val updatedJournal = dao.getJournalById(journal.id)!!
            assertEquals(PaperTemplate.DOT_GRID.name, updatedJournal.defaultTemplate)
            assertFalse(updatedJournal.defaultPaperGrainEnabled)
            assertEquals(warmGrayTint, updatedJournal.defaultPageBackgroundArgb)

            // Verify existing pages updated AND strokes/photos/notes preserved
            val updatedP1 = dao.getPageById(p1.id)!!
            val updatedP2 = dao.getPageById(p2.id)!!
            assertEquals(PaperTemplate.DOT_GRID.name, updatedP1.paperTemplate)
            assertEquals(PaperTemplate.DOT_GRID.name, updatedP2.paperTemplate)
            assertFalse(updatedP1.paperGrainEnabled)
            assertFalse(updatedP2.paperGrainEnabled)

            val parsedP1 = repo.parsePageContent(updatedP1.contentJson)
            val parsedP2 = repo.parsePageContent(updatedP2.contentJson)
            assertEquals(warmGrayTint, parsedP1.pageBackgroundArgb)
            assertEquals(warmGrayTint, parsedP2.pageBackgroundArgb)
            assertEquals(richContent1.strokes, parsedP1.strokes)
            assertEquals(richContent1.photos, parsedP1.photos)
            assertEquals(richContent1.notes, parsedP1.notes)
            assertEquals(richContent2.notes, parsedP2.notes)

            // Verify newly created page inherits all three defaults
            val p3 = repo.createPage(journal.id)
            assertEquals(PaperTemplate.DOT_GRID.name, p3.paperTemplate)
            assertFalse(p3.paperGrainEnabled)
            assertEquals(warmGrayTint, repo.parsePageContent(p3.contentJson).pageBackgroundArgb)
        } finally {
            db.close()
        }
    }

    @Test
    fun viewModel_singlePageModeDoesNotAffectSiblingPagesOrJournalDefaults_wholeJournalUndoRestoresAll() = runBlocking {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val vm = InkPaperViewModel(
            application = app,
            autoSeed = false,
            parseDispatcher = Dispatchers.Unconfined
        )
        val db = Room.inMemoryDatabaseBuilder(context, InkPaperDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.dao()
            val prefs = PreferencesRepository(context)
            val repo = InkPaperRepository(context, dao, prefs, db)

            // Wire ViewModel hooks to our isolated in-memory repo
            vm.pageLoader = { pageId -> repo.getPageOnce(pageId) }
            vm.canvasPageOrderLoader = { journalId -> repo.getPageIdsOnce(journalId) }
            vm.pageContentSaver = { pageId, content -> repo.savePageContent(pageId, content) }
            vm.pageTemplateSaver = { pageId, template, jId -> repo.setPageTemplate(pageId, template, jId) }
            vm.journalTemplateSnapshotReader = { jId -> repo.getJournalTemplateSnapshot(jId) }
            vm.journalTemplateSnapshotRestorer = { snap -> repo.restoreJournalTemplateSnapshot(snap) }
            vm.pageGrainSaver = { pageId, enabled -> repo.setPageGrain(pageId, enabled) }
            vm.journalGrainSaver = { jId, enabled -> repo.setPageGrain("", enabled, applyToJournalId = jId) }
            vm.journalGrainSnapshotReader = { jId -> repo.getJournalGrainSnapshot(jId) }
            vm.journalGrainSnapshotRestorer = { snap -> repo.restoreJournalGrainSnapshot(snap) }
            vm.journalBackgroundTintSaver = { jId, tint -> repo.setJournalBackgroundTint(jId, tint) }
            vm.journalBackgroundTintSnapshotReader = { jId -> repo.getJournalBackgroundTintSnapshot(jId) }
            vm.journalBackgroundTintSnapshotRestorer = { snap -> repo.restoreJournalBackgroundTintSnapshot(snap) }

            val journal = repo.createJournal(
                title = "撤销测试本",
                coverType = "BUILTIN",
                coverValue = "cloth_oat",
                defaultTemplate = PaperTemplate.PURE_WHITE
            )
            val p1 = dao.getPagesForJournalOnce(journal.id).first()
            val p2 = repo.createPage(journal.id)
            // Make p2 have its own initial tint and grain so heterogeneous rollback is tested
            repo.setPageGrain(p2.id, enabled = false)
            repo.savePageContent(
                p2.id,
                PageContent(
                    notes = listOf(CanvasTextNote(id = "n_keep", text = "保持完好", x = 0.2f, y = 0.2f, colorArgb = 0xFF111111L)),
                    pageBackgroundArgb = 0xFFE9F2ECL
                )
            )

            vm.openPageCanvas(journal.id, p1.id)
            awaitCondition { vm.activePageMetadata.value?.id == p1.id && !vm.isPageLoading.value }

            // 1. Single-page mode: changing tint & grain on p1 does NOT affect p2 or journal defaults
            val singlePageTint = 0xFF23252AL
            vm.setPageBackgroundTint(p1.id, singlePageTint, applyToWholeJournal = false)
            vm.togglePageGrain(p1.id, enabled = false, applyToWholeJournal = false)
            vm.flushPendingPageSave()
            awaitCondition {
                runBlocking {
                    val p1Db = dao.getPageById(p1.id)!!
                    !p1Db.paperGrainEnabled && repo.parsePageContent(p1Db.contentJson).pageBackgroundArgb == singlePageTint
                }
            }

            val jAfterSingle = dao.getJournalById(journal.id)!!
            val p2AfterSingle = dao.getPageById(p2.id)!!
            assertNull(jAfterSingle.defaultPageBackgroundArgb)
            assertTrue(jAfterSingle.defaultPaperGrainEnabled)
            assertEquals(0xFFE9F2ECL, repo.parsePageContent(p2AfterSingle.contentJson).pageBackgroundArgb)
            assertFalse(p2AfterSingle.paperGrainEnabled)

            // 2. Whole-journal tint change + snackbar confirmation + single-step undo
            val snackbars = mutableListOf<String>()
            val snackbarJob = launch(Dispatchers.Unconfined) {
                vm.snackbarEvent.collect { snackbars += it.message }
            }

            val wholeTint = 0xFFF2E6D8L
            vm.setPageBackgroundTint(p1.id, wholeTint, applyToWholeJournal = true)
            awaitCondition {
                runBlocking {
                    val jDb = dao.getJournalById(journal.id)!!
                    val p2Db = dao.getPageById(p2.id)!!
                    jDb.defaultPageBackgroundArgb == wholeTint &&
                        repo.parsePageContent(p2Db.contentJson).pageBackgroundArgb == wholeTint
                }
            }
            assertEquals(wholeTint, vm.livePageContent.value.pageBackgroundArgb)
            val expectedTintSnackbar = app.getString(R.string.snackbar_journal_tint_applied)
            awaitCondition { expectedTintSnackbar in snackbars }

            // Undo whole-journal tint: restores p1, p2, and journal default
            assertTrue(vm.undo())
            awaitCondition {
                runBlocking {
                    val jDb = dao.getJournalById(journal.id)!!
                    val p2Db = dao.getPageById(p2.id)!!
                    jDb.defaultPageBackgroundArgb == null &&
                        repo.parsePageContent(p2Db.contentJson).pageBackgroundArgb == 0xFFE9F2ECL
                }
            }
            assertEquals(singlePageTint, vm.livePageContent.value.pageBackgroundArgb)
            val p2NotesAfterUndo = repo.parsePageContent(dao.getPageById(p2.id)!!.contentJson).notes
            assertEquals(1, p2NotesAfterUndo.size)
            assertEquals("保持完好", p2NotesAfterUndo.first().text)

            // 3. Whole-journal grain change + snackbar confirmation + single-step undo
            vm.togglePageGrain(p1.id, enabled = true, applyToWholeJournal = true)
            awaitCondition {
                runBlocking {
                    val jDb = dao.getJournalById(journal.id)!!
                    val p1Db = dao.getPageById(p1.id)!!
                    val p2Db = dao.getPageById(p2.id)!!
                    jDb.defaultPaperGrainEnabled && p1Db.paperGrainEnabled && p2Db.paperGrainEnabled
                }
            }
            assertTrue(vm.activePageMetadata.value!!.paperGrainEnabled)

            assertTrue(vm.undo())
            awaitCondition {
                runBlocking {
                    val jDb = dao.getJournalById(journal.id)!!
                    val p1Db = dao.getPageById(p1.id)!!
                    val p2Db = dao.getPageById(p2.id)!!
                    jDb.defaultPaperGrainEnabled && !p1Db.paperGrainEnabled && !p2Db.paperGrainEnabled
                }
            }
            assertFalse(vm.activePageMetadata.value!!.paperGrainEnabled)

            snackbarJob.cancel()
        } finally {
            db.close()
        }
    }

    @Test
    fun physicalToolTray_paperDrawerScopeDefaultsToCurrentPageAndForwardsToAllCallbacks() {
        val templateCalls = mutableListOf<Pair<PaperTemplate, Boolean>>()
        val grainCalls = mutableListOf<Pair<Boolean, Boolean>>()
        val tintCalls = mutableListOf<Pair<Long?, Boolean>>()

        composeRule.setContent {
            InkPaperTheme {
                PhysicalToolTray(
                    toolState = CanvasToolState(trayExpanded = true),
                    favoriteColors = emptyList(),
                    currentTemplate = PaperTemplate.PURE_WHITE,
                    grainEnabled = true,
                    pageBackgroundArgb = null,
                    pageIndexLabel = "1/1",
                    palmRejectionEnabled = false,
                    isEyedropperActive = false,
                    onToggleEyedropper = {},
                    onSelectTool = {},
                    onToggleEraserSoftness = {},
                    onSelectColor = {},
                    onSelectPaletteIndex = {},
                    onOpenColorMixer = {},
                    onCloseColorMixer = {},
                    onSetTrayExpanded = {},
                    onPickPhoto = {},
                    onAddTextNote = {},
                    onOpenExport = {},
                    onTogglePalmRejection = {},
                    onToggleSpreadMode = {},
                    onFlipPage = {},
                    onClearCanvas = {},
                    onApplyTemplate = { tmpl, whole -> templateCalls += tmpl to whole },
                    onToggleGrain = { enabled -> grainCalls += enabled to false },
                    onSetPageTint = { argb -> tintCalls += argb to false },
                    onTogglePaperGrain = { enabled, whole -> grainCalls += enabled to whole },
                    onSetPageBackgroundTint = { argb, whole -> tintCalls += argb to whole }
                )
            }
        }

        // Open template drawer
        composeRule.onNodeWithTag("canvas_template_drawer_button").performClick()
        composeRule.onNodeWithTag("template_scope_toggle").assertIsDisplayed()

        // Defaults to "仅当前页" with >= 48dp touch target height
        composeRule.onNodeWithTag("template_scope_current_page")
            .assertIsSelected()
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("template_scope_whole_journal")
            .assertIsNotSelected()
            .assertHeightIsAtLeast(48.dp)

        // Open tint & grain sub-row and trigger all three callbacks in "仅当前页" mode
        composeRule.onNodeWithTag("template_tint_plus_card").performClick()
        composeRule.onNodeWithTag("template_grain_toggle").performClick()
        composeRule.onNodeWithTag("template_tint_use_brush").performClick()
        composeRule.onNodeWithText(PaperTemplate.DOT_GRID.label).performClick()

        assertEquals(listOf(false to false), grainCalls)
        assertEquals(1, tintCalls.size)
        assertFalse(tintCalls.last().second)
        assertEquals(listOf(PaperTemplate.DOT_GRID to false), templateCalls)

        // Switch to "整本与新页" and trigger all three callbacks again
        composeRule.onNodeWithTag("template_scope_whole_journal").performClick()
        composeRule.onNodeWithTag("template_scope_whole_journal").assertIsSelected()
        composeRule.onNodeWithTag("template_scope_current_page").assertIsNotSelected()

        composeRule.onNodeWithTag("template_grain_toggle").performClick()
        val presetLabel = PageTintCatalog.swatches[1].second
        composeRule.onNodeWithContentDescription(presetLabel).performScrollTo().performClick()
        composeRule.onNodeWithText(PaperTemplate.RULED_LINES.label).performScrollTo().performClick()

        assertEquals(false to true, grainCalls.last())
        assertEquals(PageTintCatalog.swatches[1].first to true, tintCalls.last())
        assertEquals(PaperTemplate.RULED_LINES to true, templateCalls.last())

        // Close and reopen drawer: must reset back to "仅当前页"
        composeRule.onNodeWithTag("canvas_template_drawer_button").performClick()
        composeRule.onNodeWithTag("canvas_template_drawer_button").performClick()
        composeRule.onNodeWithTag("template_scope_current_page").assertIsSelected()
        composeRule.onNodeWithTag("template_scope_whole_journal").assertIsNotSelected()
    }
}
