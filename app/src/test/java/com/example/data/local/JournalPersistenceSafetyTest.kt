package com.example.data.local

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.CanvasTextNote
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class JournalPersistenceSafetyTest {

    private lateinit var context: Context
    private lateinit var db: InkPaperDatabase
    private lateinit var dao: InkPaperDao
    private lateinit var prefs: PreferencesRepository
    private lateinit var repo: InkPaperRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, InkPaperDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.dao()
        prefs = PreferencesRepository(context)
        repo = InkPaperRepository(context, dao, prefs)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `reorderJournals updates sort order while preserving all child pages and content`() = runTest {
        val j1 = repo.createJournal("手账 A", "BUILTIN", "cloth_espresso", PaperTemplate.PURE_WHITE)
        val j2 = repo.createJournal("手账 B", "BUILTIN", "cloth_sage", PaperTemplate.DOT_GRID)
        val j3 = repo.createJournal("手账 C", "BUILTIN", "cloth_navy", PaperTemplate.CREAM_JOURNAL)

        val j1Extra = repo.createPage(j1.id)
        val customNote = CanvasTextNote(
            id = "note_keep_1",
            text = "重要手绘记录",
            x = 0.2f,
            y = 0.3f,
            colorArgb = 0xFF222222L
        )
        repo.savePageContent(j1Extra.id, PageContent(notes = listOf(customNote)))
        val j2Extra = repo.createPage(j2.id)

        val j1PagesBefore = dao.getPagesForJournalOnce(j1.id)
        val j2PagesBefore = dao.getPagesForJournalOnce(j2.id)
        val j3PagesBefore = dao.getPagesForJournalOnce(j3.id)
        assertEquals(2, j1PagesBefore.size)
        assertEquals(2, j2PagesBefore.size)
        assertEquals(1, j3PagesBefore.size)

        // Reorder journals: C -> A -> B
        repo.reorderJournals(listOf(j3.id, j1.id, j2.id))

        val reordered = dao.getAllJournalsOnce()
        assertEquals(listOf(j3.id, j1.id, j2.id), reordered.map { it.id })
        assertEquals(listOf(0, 1, 2), reordered.map { it.sortOrder })

        // Verify all child pages and their content remain completely intact
        val j1PagesAfter = dao.getPagesForJournalOnce(j1.id)
        val j2PagesAfter = dao.getPagesForJournalOnce(j2.id)
        val j3PagesAfter = dao.getPagesForJournalOnce(j3.id)
        assertEquals(j1PagesBefore.map { it.id }, j1PagesAfter.map { it.id })
        assertEquals(j2PagesBefore.map { it.id }, j2PagesAfter.map { it.id })
        assertEquals(j3PagesBefore.map { it.id }, j3PagesAfter.map { it.id })

        val restoredContent = repo.parsePageContent(dao.getPageById(j1Extra.id)!!.contentJson)
        assertEquals(1, restoredContent.notes.size)
        assertEquals("重要手绘记录", restoredContent.notes.first().text)
        assertNotNull(dao.getPageById(j2Extra.id))
    }

    @Test
    fun `upsertJournal and upsertJournals update existing rows in place without cascading page deletes`() = runTest {
        val journal = repo.createJournal("原始标题", "BUILTIN", "cloth_espresso", PaperTemplate.PURE_WHITE)
        val extraPage = repo.createPage(journal.id)
        assertEquals(2, dao.countPagesInJournal(journal.id))

        // Single @Upsert on existing journal ID
        dao.upsertJournal(journal.copy(title = "单条原地更新", updatedAt = journal.updatedAt + 100))
        assertEquals("单条原地更新", dao.getJournalById(journal.id)?.title)
        assertEquals(2, dao.countPagesInJournal(journal.id))
        assertNotNull(dao.getPageById(extraPage.id))

        // Batch @Upsert on existing journal ID
        dao.upsertJournals(listOf(journal.copy(title = "批量原地更新", sortOrder = 5)))
        assertEquals("批量原地更新", dao.getJournalById(journal.id)?.title)
        assertEquals(5, dao.getJournalById(journal.id)?.sortOrder)
        assertEquals(2, dao.countPagesInJournal(journal.id))
        assertNotNull(dao.getPageById(extraPage.id))
    }

    @Test
    fun `restarting after deleting 2025 seed journal preserves other pages and does not reinsert 2025`() = runTest {
        repo.ensureSeededAndPurgeTrash()
        assertTrue(prefs.isInitialSeedCompleted())
        assertNotNull(dao.getJournalById(SeedContentFactory.LEGACY_2025_JOURNAL_ID))

        // Add a custom user page to another seeded journal
        val targetJournalId = "journal_seed_2024"
        val pagesBefore = dao.getPagesForJournalOnce(targetJournalId)
        val userPage = repo.createPage(targetJournalId)
        assertEquals(pagesBefore.size + 1, dao.countPagesInJournal(targetJournalId))

        // Delete the 2025 seed journal
        repo.permanentlyDeleteJournal(SeedContentFactory.LEGACY_2025_JOURNAL_ID)
        assertNull(dao.getJournalById(SeedContentFactory.LEGACY_2025_JOURNAL_ID))
        assertEquals(0, dao.countPagesInJournal(SeedContentFactory.LEGACY_2025_JOURNAL_ID))

        // Simulate app restart
        repo.ensureSeededAndPurgeTrash()

        assertNull(
            "Deleted 2025 seed journal should not be reinserted on restart",
            dao.getJournalById(SeedContentFactory.LEGACY_2025_JOURNAL_ID)
        )
        assertEquals(pagesBefore.size + 1, dao.countPagesInJournal(targetJournalId))
        assertNotNull(dao.getPageById(userPage.id))
    }

    @Test
    fun `restarting after deleting all seeded journals does not reseed demo bookshelf`() = runTest {
        repo.ensureSeededAndPurgeTrash()
        assertTrue(dao.countAllJournals() > 0)
        assertTrue(prefs.isInitialSeedCompleted())

        // User intentionally deletes every journal
        dao.getAllJournalsOnce().forEach { journal ->
            repo.permanentlyDeleteJournal(journal.id)
        }
        assertEquals(0, dao.countAllJournals())

        // Simulate app restart
        repo.ensureSeededAndPurgeTrash()

        assertEquals(
            "Seed journals should not be recreated once initial seeding has completed",
            0,
            dao.countAllJournals()
        )
    }

    @Test
    fun `legacy existing user without initial seed preference flag is marked completed automatically`() = runTest {
        val existingJournal = JournalEntity(
            id = "j_legacy_user",
            title = "老版本用户手账",
            coverType = "BUILTIN",
            coverValue = "cloth_espresso",
            defaultTemplate = PaperTemplate.RULED_LINES.name,
            sortOrder = 0,
            createdAt = 1000L,
            updatedAt = 2000L
        )
        dao.upsertJournal(existingJournal)
        dao.upsertPage(
            PageEntity(
                id = "p_legacy_1",
                journalId = existingJournal.id,
                pageIndex = 0,
                title = "老版本页面",
                paperTemplate = PaperTemplate.RULED_LINES.name,
                updatedAt = 2000L
            )
        )
        assertFalse(prefs.isInitialSeedCompleted())

        repo.ensureSeededAndPurgeTrash()

        assertTrue(prefs.isInitialSeedCompleted())
        assertEquals(1, dao.countPagesInJournal(existingJournal.id))
        assertNotNull(dao.getPageById("p_legacy_1"))
        assertNull(dao.getJournalById(SeedContentFactory.LEGACY_2025_JOURNAL_ID))
    }

    @Test
    fun `importBackupFromStream updates matching journal in place without cascading delete of local pages`() = runTest {
        val journal = repo.createJournal("备份前标题", "BUILTIN", "cloth_espresso", PaperTemplate.PURE_WHITE)
        val initialPage = dao.getPagesForJournalOnce(journal.id).single()

        // Export backup containing 1 journal and 1 page
        val backupBytes = ByteArrayOutputStream().use { out ->
            val exportResult = repo.exportBackupToStream(out)
            assertTrue(exportResult.isSuccess)
            out.toByteArray()
        }

        // After backup, user updates journal title locally and adds a new local page
        repo.updateJournalMeta(journal, "本地修改标题", "BUILTIN", "cloth_sage")
        val localExtraPage = repo.createPage(journal.id)
        assertEquals(2, dao.countPagesInJournal(journal.id))

        // Import the earlier backup: journal row is updated in place via @Upsert,
        // so existing localExtraPage must NOT be cascade-deleted
        val importResult = repo.importBackupFromStream(ByteArrayInputStream(backupBytes))
        assertTrue(importResult.isSuccess)

        val restoredJournal = dao.getJournalById(journal.id)
        assertNotNull(restoredJournal)
        assertEquals("备份前标题", restoredJournal!!.title)

        val pagesAfterImport = dao.getPagesForJournalOnce(journal.id)
        assertEquals(2, pagesAfterImport.size)
        assertNotNull(dao.getPageById(initialPage.id))
        assertNotNull(
            "Local page not in backup must not be wiped by cascade delete when journal is upserted",
            dao.getPageById(localExtraPage.id)
        )
    }

    @Test
    fun `permanent delete and expired trash purge still cascade delete child pages`() = runTest {
        val jPermanent = repo.createJournal("待永久删除", "BUILTIN", "cloth_espresso", PaperTemplate.PURE_WHITE)
        repo.createPage(jPermanent.id)
        assertEquals(2, dao.countPagesInJournal(jPermanent.id))

        repo.permanentlyDeleteJournal(jPermanent.id)
        assertNull(dao.getJournalById(jPermanent.id))
        assertEquals(0, dao.countPagesInJournal(jPermanent.id))

        val jExpiredTrash = repo.createJournal("过期回收站", "BUILTIN", "cloth_sage", PaperTemplate.DOT_GRID)
        repo.createPage(jExpiredTrash.id)
        val expiredTimestamp = System.currentTimeMillis() - 31L * 24L * 60L * 60L * 1000L
        dao.softDeleteJournal(jExpiredTrash.id, expiredTimestamp)
        assertEquals(2, dao.countPagesInJournal(jExpiredTrash.id))

        repo.ensureSeededAndPurgeTrash()
        assertNull(dao.getJournalById(jExpiredTrash.id))
        assertEquals(0, dao.countPagesInJournal(jExpiredTrash.id))
    }
}
