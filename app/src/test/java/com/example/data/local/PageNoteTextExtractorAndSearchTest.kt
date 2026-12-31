package com.example.data.local

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.CanvasTextNote
import com.example.data.model.CollagePhotoItem
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PageNoteTextExtractorAndSearchTest {

    private lateinit var context: Context
    private lateinit var db: InkPaperDatabase
    private lateinit var dao: InkPaperDao
    private lateinit var prefs: PreferencesRepository
    private lateinit var repo: InkPaperRepository
    private val executedSql = CopyOnWriteArrayList<String>()
    private val queryExecutor = Executors.newSingleThreadExecutor()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        executedSql.clear()
        db = Room.inMemoryDatabaseBuilder(context, InkPaperDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryCallback(
                RoomDatabase.QueryCallback { sqlQuery, _ ->
                    executedSql.add(sqlQuery)
                },
                queryExecutor
            )
            .build()
        dao = db.dao()
        prefs = PreferencesRepository(context)
        repo = InkPaperRepository(context, dao, prefs, db)
    }

    @After
    fun tearDown() {
        db.close()
        queryExecutor.shutdownNow()
    }

    @Test
    fun extractor_readsOnlyNotesTextAndSkipsStrokesAndPhotos() {
        val content = PageContent(
            strokes = listOf(
                CanvasStroke(
                    id = "stroke-1",
                    tool = BrushTool.FOUNTAIN_PEN.name,
                    colorArgb = 0xFF1F1C19L,
                    baseSize = 4f,
                    opacity = 1f,
                    points = listOf(StrokePoint(x = 0.1f, y = 0.2f, pressure = 0.5f, timestamp = 1000L))
                )
            ),
            photos = listOf(
                CollagePhotoItem(
                    id = "photo-1",
                    filePath = "/storage/emulated/0/DCIM/FOUNTAIN_PEN_secret.jpg",
                    centerX = 0.2f,
                    centerY = 0.3f
                )
            ),
            notes = listOf(
                CanvasTextNote(id = "n-1", text = "第一条便签：春季架构复盘", x = 0.1f, y = 0.1f),
                CanvasTextNote(id = "n-2", text = "   ", x = 0.2f, y = 0.2f),
                CanvasTextNote(id = "n-3", text = "第二条便签：待办清单", x = 0.3f, y = 0.3f)
            )
        )
        val json = repo.serializePageContent(content)
        val extracted = PageNoteTextExtractor.extractNoteTexts(json)
        assertEquals(listOf("第一条便签：春季架构复盘", "第二条便签：待办清单"), extracted)
    }

    @Test
    fun extractor_handlesNullEmptyMalformedAndLegacyJsonSafely() {
        assertEquals(emptyList<String>(), PageNoteTextExtractor.extractNoteTexts(null))
        assertEquals(emptyList<String>(), PageNoteTextExtractor.extractNoteTexts(""))
        assertEquals(emptyList<String>(), PageNoteTextExtractor.extractNoteTexts("   "))
        assertEquals(emptyList<String>(), PageNoteTextExtractor.extractNoteTexts("{broken json"))
        assertEquals(emptyList<String>(), PageNoteTextExtractor.extractNoteTexts("[]"))
        assertEquals(emptyList<String>(), PageNoteTextExtractor.extractNoteTexts("""{"strokes":[]}"""))
        assertEquals(emptyList<String>(), PageNoteTextExtractor.extractNoteTexts("""{"notes":null}"""))
        assertEquals(
            listOf("有效便签"),
            PageNoteTextExtractor.extractNoteTexts("""{"notes":[{"text":null},{"text":"有效便签"},123]}""")
        )
    }

    @Test
    fun buildSnippet_normalizesWhitespaceAndAddsEllipsis() {
        val longText = "这是一段很长的前置背景说明文字用于测试摘录窗口裁剪能力，" +
            "关键节点：季度复盘会议纪要\n包含后续跟进事项与详细行动计划以及更长的尾部补充内容。"
        val snippet = PageNoteTextExtractor.buildSnippet(listOf(longText), "季度复盘", radiusChars = 8)
        assertTrue("Expected non-null snippet", snippet != null)
        assertTrue("Expected snippet to contain query", snippet!!.contains("季度复盘"))
        assertTrue("Expected leading ellipsis", snippet.startsWith("…"))
        assertTrue("Expected trailing ellipsis", snippet.endsWith("…"))
        assertTrue("Expected newlines normalized", !snippet.contains("\n"))

        val caseInsensitive = PageNoteTextExtractor.buildSnippet(listOf("Design System Notes"), "system")
        assertEquals("Design System Notes", caseInsensitive)

        assertNull(PageNoteTextExtractor.buildSnippet(listOf("无关内容"), "不存在"))
    }

    @Test
    fun searchPages_zeroJsonFalsePositives_andReturnsMatchedNoteSnippet() = runBlocking {
        val journal = JournalEntity(
            id = "j-1",
            title = "工作记录",
            coverType = "BUILTIN",
            coverValue = "cloth_espresso",
            defaultTemplate = PaperTemplate.PURE_WHITE.name,
            sortOrder = 0,
            createdAt = 1000L,
            updatedAt = 2000L
        )
        dao.upsertJournal(journal)

        val strokeAndPhotoOnlyContent = PageContent(
            strokes = listOf(
                CanvasStroke(
                    id = "s-1",
                    tool = BrushTool.FOUNTAIN_PEN.name,
                    colorArgb = 0xFF1F1C19L,
                    baseSize = 4f,
                    opacity = 1f,
                    points = listOf(StrokePoint(x = 0.2f, y = 0.3f, pressure = 0.7f, timestamp = 1234L))
                )
            ),
            photos = listOf(
                CollagePhotoItem(
                    id = "ph-1",
                    filePath = "/data/user/0/photos/HANDWRITING_scan.png",
                    centerX = 0.1f,
                    centerY = 0.1f
                )
            )
        )
        val withNoteContent = PageContent(
            notes = listOf(
                CanvasTextNote(
                    id = "note-1",
                    text = "下周优先完成钢笔压感曲线调优与离线备份验证",
                    x = 0.1f,
                    y = 0.2f
                )
            )
        )
        val strokeAndPhotoOnly = PageEntity(
            id = "p-1",
            journalId = journal.id,
            pageIndex = 0,
            title = "手绘草图",
            paperTemplate = PaperTemplate.PURE_WHITE.name,
            contentJson = repo.serializePageContent(strokeAndPhotoOnlyContent),
            noteSearchText = PageNoteTextExtractor.buildSearchText(strokeAndPhotoOnlyContent.notes),
            updatedAt = 2001L
        )
        val withNote = PageEntity(
            id = "p-2",
            journalId = journal.id,
            pageIndex = 1,
            title = "周会纪要",
            paperTemplate = PaperTemplate.PURE_WHITE.name,
            contentJson = repo.serializePageContent(withNoteContent),
            noteSearchText = PageNoteTextExtractor.buildSearchText(withNoteContent.notes),
            updatedAt = 2002L
        )
        dao.upsertPage(strokeAndPhotoOnly)
        dao.upsertPage(withNote)

        queryExecutor.submit {}.get()
        executedSql.clear()
        // JSON structural keys, enum names, and local photo file paths must produce zero hits
        for (falsePositiveQuery in listOf(
            "strokes",
            "FOUNTAIN_PEN",
            "photos",
            "HANDWRITING",
            "notes",
            "colorArgb",
            "HANDWRITING_scan.png"
        )) {
            val results = repo.searchPages(falsePositiveQuery, limit = 50)
            assertTrue(
                "Expected 0 false positives for '$falsePositiveQuery', got ${results.map { it.id }}",
                results.isEmpty()
            )
        }

        // Real note match returns snippet
        val noteHits = repo.searchPages("压感曲线", limit = 50)
        assertEquals(listOf("p-2"), noteHits.map { it.id })
        assertTrue(noteHits.first().matchedNoteSnippet?.contains("压感曲线") == true)

        // Title match works even without note match
        val titleHits = repo.searchPages("手绘草图", limit = 50)
        assertEquals(listOf("p-1"), titleHits.map { it.id })
        assertNull(titleHits.first().matchedNoteSnippet)

        // Drain query callback executor and assert zero contentJson reads/scans in all search SQL
        queryExecutor.submit {}.get()
        val contentJsonQueries = executedSql.filter { it.contains("contentJson", ignoreCase = true) }
        assertTrue(
            "Global search must never read or scan contentJson, saw: $contentJsonQueries",
            contentJsonQueries.isEmpty()
        )
    }

    @Test
    fun searchPages_zeroContentJsonScan_survivesStrokeOnlySaves_andReflectsNoteUpdates() = runBlocking {
        val journal = JournalEntity(
            id = "j-sync",
            title = "索引同步测试",
            coverType = "BUILTIN",
            coverValue = "cloth_espresso",
            defaultTemplate = PaperTemplate.PURE_WHITE.name,
            sortOrder = 0,
            createdAt = 1000L,
            updatedAt = 2000L
        )
        dao.upsertJournal(journal)

        val page = repo.createPage(journal.id)
        val initialNote = CanvasTextNote(id = "n-1", text = "初版方案：探索手势导航", x = 0.1f, y = 0.1f)
        repo.savePageContent(page.id, PageContent(notes = listOf(initialNote)))

        // First search must not touch contentJson
        queryExecutor.submit {}.get()
        executedSql.clear()
        val firstPage = repo.searchPagesPaged("手势导航", limit = 12, offset = 0)
        assertEquals(1, firstPage.totalCount)
        assertEquals(listOf(page.id), firstPage.items.map { it.id })
        queryExecutor.submit {}.get()
        assertTrue(
            "Search must not read contentJson, saw: $executedSql",
            executedSql.none { it.contains("contentJson", ignoreCase = true) }
        )

        // Consecutive stroke-only saves bump updatedAt without invalidating noteSearchText or triggering JSON reads
        for (i in 1..3) {
            repo.savePageContent(
                page.id,
                PageContent(
                    strokes = listOf(
                        CanvasStroke(
                            id = "s-$i",
                            tool = BrushTool.FOUNTAIN_PEN.name,
                            colorArgb = 0xFF1F1C19L,
                            baseSize = 4f,
                            opacity = 1f,
                            points = listOf(StrokePoint(x = 0.1f * i, y = 0.2f, pressure = 0.6f, timestamp = 1000L + i))
                        )
                    ),
                    notes = listOf(initialNote)
                )
            )
        }

        queryExecutor.submit {}.get()
        executedSql.clear()
        val afterStrokes = repo.searchPagesPaged("手势导航", limit = 12, offset = 0)
        assertEquals(1, afterStrokes.totalCount)
        assertEquals(listOf(page.id), afterStrokes.items.map { it.id })
        assertTrue(afterStrokes.items.single().matchedNoteSnippet?.contains("手势导航") == true)
        queryExecutor.submit {}.get()
        assertTrue(
            "Search after stroke-only saves must never touch contentJson, saw: $executedSql",
            executedSql.none { it.contains("contentJson", ignoreCase = true) }
        )

        // Updating note text via savePageContent updates noteSearchText immediately
        repo.savePageContent(
            page.id,
            PageContent(
                notes = listOf(CanvasTextNote(id = "n-1", text = "修订版：全新快捷键体系", x = 0.1f, y = 0.1f))
            )
        )
        assertEquals(0, repo.searchPagesPaged("手势导航", limit = 12, offset = 0).totalCount)
        val updatedHits = repo.searchPagesPaged("快捷键体系", limit = 12, offset = 0)
        assertEquals(1, updatedHits.totalCount)
        assertTrue(updatedHits.items.single().matchedNoteSnippet?.contains("快捷键体系") == true)
    }

    @Test
    fun searchPagesPaged_paginatesInBatchesWithExactTotalCountAndUpdatedAtDescOrder() = runBlocking {
        val journal = JournalEntity(
            id = "j-paged",
            title = "分页测试手账",
            coverType = "BUILTIN",
            coverValue = "cloth_espresso",
            defaultTemplate = PaperTemplate.PURE_WHITE.name,
            sortOrder = 0,
            createdAt = 1000L,
            updatedAt = 2000L
        )
        dao.upsertJournal(journal)

        val pages = (1..15).map { idx ->
            val noteText = "季度复盘第 $idx 页便签内容"
            PageEntity(
                id = "p-$idx",
                journalId = journal.id,
                pageIndex = idx - 1,
                title = "画页 $idx",
                paperTemplate = PaperTemplate.PURE_WHITE.name,
                contentJson = repo.serializePageContent(
                    PageContent(notes = listOf(CanvasTextNote(id = "n-$idx", text = noteText, x = 0.1f, y = 0.1f)))
                ),
                noteSearchText = PageNoteTextExtractor.buildSearchTextFromTexts(listOf(noteText)),
                updatedAt = 10_000L + idx * 100L
            )
        }
        dao.upsertPages(pages)

        queryExecutor.submit {}.get()
        executedSql.clear()
        val batch1 = repo.searchPagesPaged("季度复盘", limit = 12, offset = 0)
        assertEquals(15, batch1.totalCount)
        assertEquals(12, batch1.items.size)
        assertEquals((15 downTo 4).map { "p-$it" }, batch1.items.map { it.id })

        val batch2 = repo.searchPagesPaged("季度复盘", limit = 12, offset = 12)
        assertEquals(15, batch2.totalCount)
        assertEquals(3, batch2.items.size)
        assertEquals(listOf("p-3", "p-2", "p-1"), batch2.items.map { it.id })

        val batch3 = repo.searchPagesPaged("季度复盘", limit = 12, offset = 15)
        assertEquals(15, batch3.totalCount)
        assertTrue(batch3.items.isEmpty())

        queryExecutor.submit {}.get()
        assertTrue(
            "Paginated search must never touch contentJson, saw: $executedSql",
            executedSql.none { it.contains("contentJson", ignoreCase = true) }
        )
        val searchQueries = executedSql.filter { it.contains("page_search_index", ignoreCase = true) }
        assertEquals(
            "Paginated search across 3 batches must execute exactly 1 scan against page_search_index, saw: $executedSql",
            1,
            searchQueries.size
        )
        assertTrue(
            "Paginated search must not execute COUNT(*) double-scan, saw: $executedSql",
            executedSql.none { it.contains("COUNT(*)", ignoreCase = true) }
        )
        assertTrue(
            "Paginated search must not scan main pages table, saw: $executedSql",
            executedSql.none { it.contains("FROM pages", ignoreCase = true) }
        )
    }

    @Test
    fun seedContentFactory_populatesNoteSearchTextForAllSeededPages() = runBlocking {
        val (seedJournals, seedPages) = SeedContentFactory.createVideoShowcaseSeed(repo.moshi)
        dao.upsertJournals(seedJournals)
        dao.upsertPages(seedPages)

        assertTrue(seedPages.all { it.noteSearchText.isNotBlank() })
        val hits = repo.searchPagesPaged("手冲咖啡", limit = 12, offset = 0)
        assertTrue("Expected seeded note '手冲咖啡' to be searchable", hits.totalCount >= 1)
        assertTrue(hits.items.any { it.matchedNoteSnippet?.contains("手冲咖啡") == true })
    }

    @Test
    fun normalizeAndSearch_stripsLineFormattingPrefixesAndIgnoresPrefixOnlyLines() = runBlocking {
        val rawMultiline = listOf(
            "# 季度复盘标题",
            " - [ ]  ",
            "#   ",
            "- [ ] 整理会议纪要",
            "- [x] 完成架构设计",
            "• 同步版本计划"
        ).joinToString("\n")

        val normalizedIndex = PageNoteTextExtractor.buildSearchTextFromTexts(listOf(rawMultiline))
        assertEquals("季度复盘标题 整理会议纪要 完成架构设计 同步版本计划", normalizedIndex)

        // Prefix-only lines produce empty search text and null snippet
        val prefixOnly = " - [ ]  \n#   \n•   \n- [x]   "
        assertEquals("", PageNoteTextExtractor.buildSearchTextFromTexts(listOf(prefixOnly)))
        assertNull(PageNoteTextExtractor.buildSnippet(listOf(prefixOnly), "["))

        // Persist formatted note and verify search index and snippets have no raw markup tokens
        val journal = JournalEntity(
            id = "j-fmt",
            title = "格式剥离测试",
            coverType = "BUILTIN",
            coverValue = "cloth_espresso",
            defaultTemplate = PaperTemplate.PURE_WHITE.name,
            sortOrder = 0,
            createdAt = 1000L,
            updatedAt = 2000L
        )
        dao.upsertJournal(journal)
        val page = repo.createPage(journal.id)
        repo.savePageContent(
            page.id,
            PageContent(
                notes = listOf(
                    CanvasTextNote(id = "n-fmt-1", text = rawMultiline, x = 0.1f, y = 0.1f),
                    CanvasTextNote(id = "n-fmt-empty", text = prefixOnly, x = 0.2f, y = 0.2f)
                )
            )
        )

        for (markupToken in listOf("#", "x", "- [ ]", "- [x]", "•")) {
            val falseHits = repo.searchPages(markupToken, limit = 50)
            assertTrue(
                "Expected 0 hits for formatting token '$markupToken', got ${falseHits.map { it.id }}",
                falseHits.isEmpty()
            )
        }

        val headingHits = repo.searchPages("季度复盘标题", limit = 50)
        assertEquals(listOf(page.id), headingHits.map { it.id })
        val headingSnippet = headingHits.single().matchedNoteSnippet!!
        assertTrue(headingSnippet.contains("季度复盘标题"))
        assertTrue(!headingSnippet.contains("#"))
        assertTrue(!headingSnippet.contains("- [ ]"))
        assertTrue(!headingSnippet.contains("- [x]"))
        assertTrue(!headingSnippet.contains("•"))

        val checklistHits = repo.searchPages("完成架构设计", limit = 50)
        assertEquals(listOf(page.id), checklistHits.map { it.id })
        val checklistSnippet = checklistHits.single().matchedNoteSnippet!!
        assertTrue(checklistSnippet.contains("完成架构设计"))
        assertTrue(!checklistSnippet.contains("[x]"))
    }
}
