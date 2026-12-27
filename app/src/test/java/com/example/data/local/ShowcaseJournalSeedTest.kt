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
import com.example.engine.CollagePhotoRenderer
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
    fun `all built-in drawable covers and bundled showcase assets decode cleanly`() {
        val drawableCovers = CoverCatalog.builtInCovers.filter { it.type == CoverArtType.DRAWABLE }
        assertTrue("Should provide at least 9 built-in photo/art covers", drawableCovers.size >= 9)
        for (cover in drawableCovers) {
            assertNotNull("Drawable cover ${cover.id} should have non-null drawableRes", cover.drawableRes)
            assertTrue("Cover title ${cover.id} should be non-blank", cover.title.isNotBlank())
            val bmp = BitmapFactory.decodeResource(context.resources, cover.drawableRes!!)
            assertNotNull("Cover drawable ${cover.id} should decode cleanly", bmp)
            assertTrue("Cover ${cover.id} width should be >= 600px", bmp.width >= 600)
            assertTrue("Cover ${cover.id} height should be >= 800px", bmp.height >= 800)
            bmp.recycle()
        }

        val showcaseCover = CoverCatalog.findById(ShowcaseJournalBuilder.SHOWCASE_COVER_ID)
        assertEquals(ShowcaseJournalBuilder.SHOWCASE_COVER_ID, showcaseCover.id)
        assertEquals(CoverArtType.DRAWABLE, showcaseCover.type)

        assertEquals(22, ShowcaseAssetManager.allSpecs.size)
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
    fun `showcase journal builder creates 8 full-bleed 2026 summary pages with one photo and concise Chinese notes`() {
        val assets = ShowcaseAssetManager.ensureExtracted(context)
        val (journal, pages) = ShowcaseJournalBuilder.build(moshi, assets, sortOrder = 0)

        assertEquals(ShowcaseJournalBuilder.SHOWCASE_JOURNAL_ID, journal.id)
        assertEquals("2026 年度总结", journal.title)
        assertEquals(ShowcaseJournalBuilder.SHOWCASE_TITLE, journal.title)
        assertEquals("BUILTIN", journal.coverType)
        assertEquals(ShowcaseJournalBuilder.SHOWCASE_COVER_ID, journal.coverValue)
        assertEquals(8, ShowcaseJournalBuilder.SHOWCASE_PAGE_COUNT)
        assertEquals(8, pages.size)

        val adapter = moshi.adapter(PageContent::class.java)
        pages.forEachIndexed { idx, page ->
            assertEquals(idx, page.pageIndex)
            assertEquals(journal.id, page.journalId)
            assertTrue("Page title should not be blank", page.title.isNotBlank())

            val parsed = adapter.fromJson(page.contentJson)
            assertNotNull("Page ${page.id} JSON must parse cleanly", parsed)
            assertTrue("Page ${page.id} should stay clean with zero cluttered strokes", parsed!!.strokes.isEmpty())
            assertTrue("Page ${page.id} should have concise editorial notes", parsed.notes.isNotEmpty())
            assertEquals("Page ${page.id} should have exactly 1 full-bleed photo", 1, parsed.photos.size)

            val photo = parsed.photos.single()
            val f = File(photo.filePath)
            assertTrue("Photo path must exist on disk: ${photo.filePath}", f.exists() && f.length() > 0L)
            assertEquals("RECT", photo.cropShape)
            assertEquals(0f, photo.rotationDeg, 0.001f)
            assertTrue(
                "Page ${page.id} photo must cover 960x720 landscape canvas full-bleed",
                CollagePhotoRenderer.isPhotoCoveringPage(photo, 960f, 720f)
            )
            assertTrue(
                "Page ${page.id} photo must cover 720x960 portrait canvas full-bleed",
                CollagePhotoRenderer.isPhotoCoveringPage(photo, 720f, 960f)
            )
        }
    }

    @Test
    fun `fresh repository seed creates exactly 5 showcase journals with flagship journal first`() = runTest {
        val prefs = PreferencesRepository(context)
        val repo = InkPaperRepository(context, db.dao(), prefs)

        repo.ensureSeededAndPurgeTrash()

        val journals = db.dao().getAllJournalsOnce()
        assertEquals(SeedContentFactory.SEED_JOURNAL_COUNT, journals.size)
        assertEquals(5, journals.size)
        assertEquals(ShowcaseJournalBuilder.SHOWCASE_JOURNAL_ID, journals.first().id)
        assertEquals(ShowcaseJournalBuilder.SHOWCASE_JOURNAL_ID, SeedContentFactory.FEATURED_2025_JOURNAL_ID)

        // All 5 seeded journals must use distinct built-in drawable covers and non-blank Chinese titles
        val coverIds = journals.map { it.coverValue }.toSet()
        assertEquals("All 5 showcase journals should have distinct covers", 5, coverIds.size)
        journals.forEach { j ->
            assertTrue("Journal title must not be blank", j.title.isNotBlank())
            val builtIn = CoverCatalog.findById(j.coverValue)
            assertEquals(CoverArtType.DRAWABLE, builtIn.type)
            assertNotNull(builtIn.drawableRes)
        }

        val showcasePages = db.dao().getPagesForJournalOnce(ShowcaseJournalBuilder.SHOWCASE_JOURNAL_ID)
        assertEquals(ShowcaseJournalBuilder.SHOWCASE_PAGE_COUNT, showcasePages.size)

        // Idempotency check
        repo.ensureSeededAndPurgeTrash()
        assertEquals(5, db.dao().getAllJournalsOnce().size)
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
    fun `all 5 showcase covers and 8 flagship pages render cleanly in landscape and portrait`() {
        val assets = ShowcaseAssetManager.ensureExtracted(context)
        val (journals, _) = SeedContentFactory.createVideoShowcaseSeed(moshi, assets)
        val (_, pages) = ShowcaseJournalBuilder.build(moshi, assets, sortOrder = 0)
        val adapter = moshi.adapter(PageContent::class.java)
        val dumpPreviews = System.getenv("SHOWCASE_DUMP_PREVIEWS") == "1"
        val outDir = if (dumpPreviews) File("/tmp/showcase_previews").apply { mkdirs() } else null

        // Render all 5 3D hardcover textures
        journals.forEachIndexed { idx, journal ->
            val coverBmp = CoverBitmapFactory.renderJournalCover(context, journal, width = 512, height = 700)
            assertEquals(512, coverBmp.width)
            assertEquals(700, coverBmp.height)
            if (outDir != null) {
                FileOutputStream(File(outDir, "cover_${idx + 1}_${journal.coverValue}.png")).use {
                    coverBmp.compress(Bitmap.CompressFormat.PNG, 95, it)
                }
            }
            coverBmp.recycle()
        }

        // Render all 8 flagship pages in landscape (960x720) and portrait (720x960)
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
