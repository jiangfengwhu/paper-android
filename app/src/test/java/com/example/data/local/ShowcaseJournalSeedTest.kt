package com.example.data.local

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.CoverArtType
import com.example.data.model.CoverCatalog
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.engine.ExportEngine
import com.example.engine3d.CoverBitmapFactory
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShowcaseJournalSeedTest {

    private lateinit var context: Context
    private lateinit var db: InkPaperDatabase
    private lateinit var moshi: Moshi

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, InkPaperDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        moshi = Moshi.Builder()
            .addLast(KotlinJsonAdapterFactory())
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `all bundled showcase assets and cover drawable decode cleanly`() {
        val cover = CoverCatalog.findById(ShowcaseJournalBuilder.SHOWCASE_COVER_ID)
        assertEquals(ShowcaseJournalBuilder.SHOWCASE_COVER_ID, cover.id)
        assertEquals(CoverArtType.DRAWABLE, cover.type)
        assertNotNull("Showcase cover drawableRes should be non-null", cover.drawableRes)

        val coverBmp = BitmapFactory.decodeResource(context.resources, cover.drawableRes!!)
        assertNotNull("Cover drawable should decode into a valid Bitmap", coverBmp)
        assertTrue("Cover bitmap width should be >= 500px", coverBmp.width >= 500)
        assertTrue("Cover bitmap height should be >= 700px", coverBmp.height >= 700)
        coverBmp.recycle()

        assertEquals(18, ShowcaseAssetManager.allSpecs.size)
        for (spec in ShowcaseAssetManager.allSpecs) {
            val stream = context.assets.open("${ShowcaseAssetManager.ASSET_DIR}/${spec.fileName}")
            val bmp = stream.use { BitmapFactory.decodeStream(it) }
            assertNotNull("Asset ${spec.fileName} should decode cleanly", bmp)
            assertTrue("Asset ${spec.fileName} width >= 500", bmp.width >= 500)
            assertTrue("Asset ${spec.fileName} height >= 500", bmp.height >= 500)
            val measuredAspect = bmp.width.toFloat() / bmp.height.toFloat()
            assertEquals(
                "Aspect ratio mismatch for ${spec.fileName}",
                spec.aspectRatio,
                measuredAspect,
                0.02f
            )
            bmp.recycle()
        }
    }

    @Test
    fun `asset manager extracts all showcase images idempotently to collage directory`() {
        val first = ShowcaseAssetManager.ensureExtracted(context)
        assertEquals(ShowcaseAssetManager.allSpecs.size, first.size)
        first.values.forEach { resolved ->
            val file = File(resolved.absolutePath)
            assertTrue("Extracted file must exist: ${file.name}", file.exists())
            assertTrue("Extracted file must be non-empty: ${file.name}", file.length() > 5_000L)
        }

        val second = ShowcaseAssetManager.ensureExtracted(context)
        assertEquals(first.keys, second.keys)
        first.forEach { (k, v) ->
            assertEquals(v.absolutePath, second[k]?.absolutePath)
        }
    }

    @Test
    fun `showcase journal builder creates 14 video-aligned pages with rainbow backgrounds and existing photos`() {
        val assets = ShowcaseAssetManager.ensureExtracted(context)
        val (journal, pages) = ShowcaseJournalBuilder.build(moshi, assets, sortOrder = 0)

        assertEquals(ShowcaseJournalBuilder.SHOWCASE_JOURNAL_ID, journal.id)
        assertEquals(ShowcaseJournalBuilder.SHOWCASE_TITLE, journal.title)
        assertEquals("BUILTIN", journal.coverType)
        assertEquals(ShowcaseJournalBuilder.SHOWCASE_COVER_ID, journal.coverValue)
        assertEquals(ShowcaseJournalBuilder.SHOWCASE_PAGE_COUNT, pages.size)
        assertEquals("hello 2025", pages.first().title)
        assertEquals("bye 2025", pages.last().title)

        val adapter = moshi.adapter(PageContent::class.java)
        val backgroundsSeen = mutableSetOf<Long?>()
        pages.forEachIndexed { idx, page ->
            assertEquals(idx, page.pageIndex)
            assertEquals(journal.id, page.journalId)
            assertTrue("Page title should not be blank", page.title.isNotBlank())

            val parsed = adapter.fromJson(page.contentJson)
            assertNotNull("Page ${page.id} JSON must parse cleanly", parsed)
            assertTrue("Page ${page.id} should have editable strokes", parsed!!.strokes.isNotEmpty())
            assertTrue("Page ${page.id} should have editorial notes", parsed.notes.isNotEmpty())
            backgroundsSeen += parsed.pageBackgroundArgb

            // Monthly spreads (pages 2..13, indices 1..12) must feature rich photo & sticker collages
            if (idx in 1..12) {
                assertTrue(
                    "Monthly spread ${page.title} should have at least 6 collage items",
                    parsed.photos.size >= 6
                )
            }

            parsed.photos.forEach { photo ->
                val f = File(photo.filePath)
                assertTrue("Photo path must exist on disk: ${photo.filePath}", f.exists() && f.length() > 0L)
            }
        }

        assertTrue(
            "Rainbow accordion wings should have at least 10 distinct page background colors",
            backgroundsSeen.filterNotNull().size >= 10
        )
    }

    @Test
    fun `fresh repository seed places showcase journal first and focused`() = runTest {
        val prefs = PreferencesRepository(context)
        val repo = InkPaperRepository(context, db.dao(), prefs)

        repo.ensureSeededAndPurgeTrash()

        val journals = db.dao().getAllJournalsOnce()
        assertTrue("Should seed multiple journals", journals.size >= 6)
        assertEquals(ShowcaseJournalBuilder.SHOWCASE_JOURNAL_ID, journals.first().id)
        assertEquals(ShowcaseJournalBuilder.SHOWCASE_JOURNAL_ID, SeedContentFactory.FEATURED_2025_JOURNAL_ID)

        val showcasePages = db.dao().getPagesForJournalOnce(ShowcaseJournalBuilder.SHOWCASE_JOURNAL_ID)
        assertEquals(ShowcaseJournalBuilder.SHOWCASE_PAGE_COUNT, showcasePages.size)

        // Idempotency check
        repo.ensureSeededAndPurgeTrash()
        assertEquals(journals.size, db.dao().getAllJournalsOnce().size)
        assertEquals(
            ShowcaseJournalBuilder.SHOWCASE_PAGE_COUNT,
            db.dao().getPagesForJournalOnce(ShowcaseJournalBuilder.SHOWCASE_JOURNAL_ID).size
        )
    }

    @Test
    fun `upgrade path prepends showcase journal without overwriting existing user journals`() = runTest {
        val userJournal = JournalEntity(
            id = "j_existing_user",
            title = "我的私人笔记",
            coverType = "BUILTIN",
            coverValue = "cloth_espresso",
            defaultTemplate = PaperTemplate.RULED_LINES.name,
            sortOrder = 0,
            createdAt = 1000L,
            updatedAt = 2000L
        )
        db.dao().upsertJournal(userJournal)
        db.dao().upsertPage(
            PageEntity(
                id = "p_user_1",
                journalId = userJournal.id,
                pageIndex = 0,
                title = "用户原稿",
                paperTemplate = PaperTemplate.RULED_LINES.name,
                updatedAt = 2000L
            )
        )

        val prefs = PreferencesRepository(context)
        val repo = InkPaperRepository(context, db.dao(), prefs)
        repo.ensureSeededAndPurgeTrash()

        val allJournals = db.dao().getAllJournalsOnce()
        assertEquals(2, allJournals.size)
        assertEquals(ShowcaseJournalBuilder.SHOWCASE_JOURNAL_ID, allJournals[0].id)
        assertEquals("j_existing_user", allJournals[1].id)
        assertEquals("我的私人笔记", allJournals[1].title)
        assertEquals(1, db.dao().getPagesForJournalOnce("j_existing_user").size)
        assertEquals(
            ShowcaseJournalBuilder.SHOWCASE_PAGE_COUNT,
            db.dao().getPagesForJournalOnce(ShowcaseJournalBuilder.SHOWCASE_JOURNAL_ID).size
        )

        // If user later permanently deletes the showcase journal, re-running seed should respect deletion
        repo.permanentlyDeleteJournal(ShowcaseJournalBuilder.SHOWCASE_JOURNAL_ID)
        repo.ensureSeededAndPurgeTrash()
        val afterDelete = db.dao().getAllJournalsOnce()
        assertEquals(1, afterDelete.size)
        assertFalse(afterDelete.any { it.id == ShowcaseJournalBuilder.SHOWCASE_JOURNAL_ID })
    }

    @Test
    fun `all showcase pages and cover render cleanly in both landscape and portrait`() {
        val assets = ShowcaseAssetManager.ensureExtracted(context)
        val (journal, pages) = ShowcaseJournalBuilder.build(moshi, assets, sortOrder = 0)
        val adapter = moshi.adapter(PageContent::class.java)
        val dumpPreviews = System.getenv("SHOWCASE_DUMP_PREVIEWS") == "1"
        val outDir = if (dumpPreviews) File("/tmp/showcase_previews").apply { mkdirs() } else null

        // Render 3D cover bitmap
        val coverBmp = CoverBitmapFactory.renderJournalCover(context, journal, width = 512, height = 700)
        assertEquals(512, coverBmp.width)
        assertEquals(700, coverBmp.height)
        if (outDir != null) {
            FileOutputStream(File(outDir, "cover_showcase.png")).use {
                coverBmp.compress(Bitmap.CompressFormat.PNG, 95, it)
            }
        }
        coverBmp.recycle()

        // Render all 14 pages in landscape (3D Grid & Concertina 960x720) and portrait (Canvas/PDF 720x960)
        pages.forEachIndexed { idx, page ->
            val content = adapter.fromJson(page.contentJson)!!
            val tmpl = PaperTemplate.entries.first { it.name == page.paperTemplate }

            val landBmp = ExportEngine.renderPageToBitmap(
                context = context,
                content = content,
                template = tmpl,
                grainEnabled = page.paperGrainEnabled,
                width = 960,
                height = 720
            )
            assertEquals(960, landBmp.width)
            assertEquals(720, landBmp.height)
            if (outDir != null) {
                FileOutputStream(File(outDir, "page_${idx + 1}_landscape.png")).use {
                    landBmp.compress(Bitmap.CompressFormat.PNG, 95, it)
                }
            }
            landBmp.recycle()

            val portBmp = ExportEngine.renderPageToBitmap(
                context = context,
                content = content,
                template = tmpl,
                grainEnabled = page.paperGrainEnabled,
                width = 720,
                height = 960
            )
            assertEquals(720, portBmp.width)
            assertEquals(960, portBmp.height)
            if (outDir != null) {
                FileOutputStream(File(outDir, "page_${idx + 1}_portrait.png")).use {
                    portBmp.compress(Bitmap.CompressFormat.PNG, 95, it)
                }
            }
            portBmp.recycle()
        }
    }
}
