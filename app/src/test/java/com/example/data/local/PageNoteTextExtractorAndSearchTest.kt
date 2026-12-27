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

        val strokeAndPhotoOnly = PageEntity(
            id = "p-1",
            journalId = journal.id,
            pageIndex = 0,
            title = "手绘草图",
            paperTemplate = PaperTemplate.PURE_WHITE.name,
            contentJson = repo.serializePageContent(
                PageContent(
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
            ),
            updatedAt = 2001L
        )
        val withNote = PageEntity(
            id = "p-2",
            journalId = journal.id,
            pageIndex = 1,
            title = "周会纪要",
            paperTemplate = PaperTemplate.PURE_WHITE.name,
            contentJson = repo.serializePageContent(
                PageContent(
                    notes = listOf(
                        CanvasTextNote(
                            id = "note-1",
                            text = "下周优先完成钢笔压感曲线调优与离线备份验证",
                            x = 0.1f,
                            y = 0.2f
                        )
                    )
                )
            ),
            updatedAt = 2002L
        )
        dao.upsertPage(strokeAndPhotoOnly)
        dao.upsertPage(withNote)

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
    }

    @Test
    fun searchPages_cachesNoteTextByUpdatedAt_andInvalidatesOnUpdate() = runBlocking {
        val journal = JournalEntity(
            id = "j-cache",
            title = "缓存测试",
            coverType = "BUILTIN",
            coverValue = "cloth_espresso",
            defaultTemplate = PaperTemplate.PURE_WHITE.name,
            sortOrder = 0,
            createdAt = 1000L,
            updatedAt = 2000L
        )
        dao.upsertJournal(journal)

        val initialPage = PageEntity(
            id = "p-cache",
            journalId = journal.id,
            pageIndex = 0,
            title = "第一页",
            paperTemplate = PaperTemplate.PURE_WHITE.name,
            contentJson = repo.serializePageContent(
                PageContent(
                    notes = listOf(CanvasTextNote(id = "n-1", text = "初版方案：探索手势导航", x = 0.1f, y = 0.1f))
                )
            ),
            updatedAt = 3000L
        )
        dao.upsertPage(initialPage)

        // First search hydrates cache via getPageContentsByIds
        executedSql.clear()
        val firstHits = repo.searchPages("手势导航", limit = 50)
        assertEquals(1, firstHits.size)
        val firstContentReads = executedSql.count { it.contains("SELECT id, contentJson FROM pages", ignoreCase = true) }
        assertEquals(1, firstContentReads)

        // Second search with same updatedAt reuses cache without reloading contentJson
        executedSql.clear()
        val secondHits = repo.searchPages("手势导航", limit = 50)
        assertEquals(1, secondHits.size)
        val secondContentReads = executedSql.count { it.contains("SELECT id, contentJson FROM pages", ignoreCase = true) }
        assertEquals(0, secondContentReads)

        // Update page content and bump updatedAt -> cache invalidates and reflects new note text
        dao.upsertPage(
            initialPage.copy(
                contentJson = repo.serializePageContent(
                    PageContent(
                        notes = listOf(CanvasTextNote(id = "n-1", text = "修订版：全新快捷键体系", x = 0.1f, y = 0.1f))
                    )
                ),
                updatedAt = 4000L
            )
        )
        assertTrue(repo.searchPages("手势导航", limit = 50).isEmpty())
        val updatedHits = repo.searchPages("快捷键体系", limit = 50)
        assertEquals(1, updatedHits.size)
        assertTrue(updatedHits.first().matchedNoteSnippet?.contains("快捷键体系") == true)
    }
}
