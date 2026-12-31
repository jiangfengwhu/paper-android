package com.example.data.local

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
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
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SoftDeleteTimestampAndPageIndexNormalizationTest {

    private lateinit var context: Context
    private lateinit var db: InkPaperDatabase
    private lateinit var dao: InkPaperDao
    private lateinit var prefs: PreferencesRepository
    private lateinit var repo: InkPaperRepository

    @Before
    fun setUp() {
        val application: Application = ApplicationProvider.getApplicationContext()
        context = application
        db = Room.inMemoryDatabaseBuilder(context, InkPaperDatabase::class.java)
            .addCallback(InkPaperDatabase.SEARCH_INDEX_CALLBACK)
            .allowMainThreadQueries()
            .build()
        dao = db.dao()
        prefs = PreferencesRepository(context)
        repo = InkPaperRepository(
            context = context,
            dao = dao,
            preferences = prefs,
            database = db
        )
    }

    @After
    fun tearDown() {
        db.close()
        context.cacheDir.listFiles()
            ?.filter { it.name.startsWith("inkpaper_restore_stage_") }
            ?.forEach { it.deleteRecursively() }
    }

    private fun buildBackupZip(
        journals: List<BackupJournalDto>,
        pages: List<BackupPageDto> = emptyList(),
        exportedAt: Long = 10_000L
    ): ByteArray {
        val adapter = repo.moshi.adapter(InkPaperBackupPayload::class.java)
        val payloadJson = adapter.toJson(
            InkPaperBackupPayload(
                formatVersion = 1,
                exportedAt = exportedAt,
                journals = journals,
                pages = pages
            )
        )
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("library.json"))
            zos.write(payloadJson.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
        return baos.toByteArray()
    }

    private fun journalEntity(
        id: String,
        title: String,
        updatedAt: Long,
        deletedAt: Long? = null,
        createdAt: Long = 1000L
    ) = JournalEntity(
        id = id,
        title = title,
        coverType = "BUILTIN",
        coverValue = "cloth_espresso",
        defaultTemplate = PaperTemplate.PURE_WHITE.name,
        sortOrder = 0,
        createdAt = createdAt,
        updatedAt = updatedAt,
        deletedAt = deletedAt
    )

    private fun backupJournalDto(
        id: String,
        title: String,
        updatedAt: Long,
        deletedAt: Long? = null,
        createdAt: Long = 1000L
    ) = BackupJournalDto(
        id = id,
        title = title,
        coverType = "BUILTIN",
        coverValue = "cloth_espresso",
        defaultTemplate = PaperTemplate.PURE_WHITE.name,
        sortOrder = 0,
        createdAt = createdAt,
        updatedAt = updatedAt,
        deletedAt = deletedAt
    )

    private fun pageEntity(
        id: String,
        journalId: String,
        pageIndex: Int,
        title: String,
        updatedAt: Long
    ) = PageEntity(
        id = id,
        journalId = journalId,
        pageIndex = pageIndex,
        title = title,
        paperTemplate = PaperTemplate.PURE_WHITE.name,
        paperGrainEnabled = true,
        contentJson = repo.serializePageContent(PageContent()),
        updatedAt = updatedAt
    )

    private fun backupPageDto(
        id: String,
        journalId: String,
        pageIndex: Int,
        title: String,
        updatedAt: Long
    ) = BackupPageDto(
        id = id,
        journalId = journalId,
        pageIndex = pageIndex,
        title = title,
        paperTemplate = PaperTemplate.PURE_WHITE.name,
        paperGrainEnabled = true,
        contentJson = repo.serializePageContent(PageContent()),
        updatedAt = updatedAt
    )

    @Test
    fun softDeleteJournal_updatesBothDeletedAtAndUpdatedAt() = runBlocking {
        dao.upsertJournal(journalEntity(id = "j1", title = "手帐一", updatedAt = 1000L, deletedAt = null))

        dao.softDeleteJournal(id = "j1", timestamp = 5000L)

        val deleted = dao.getJournalById("j1")
        assertNotNull(deleted)
        assertEquals(5000L, deleted!!.deletedAt)
        assertEquals(5000L, deleted.updatedAt)

        dao.restoreJournal(id = "j1", timestamp = 7000L)
        val restored = dao.getJournalById("j1")
        assertNotNull(restored)
        assertNull(restored!!.deletedAt)
        assertEquals(7000L, restored.updatedAt)
    }

    @Test
    fun keepNewer_localNewerSoftDelete_isNotResurrectedByOlderBackup() = runBlocking {
        // Case 1: soft-deleted via DAO (both deletedAt and updatedAt bumped to 5000L)
        dao.upsertJournal(journalEntity(id = "j_normal", title = "本地已删", updatedAt = 2000L, deletedAt = null))
        dao.softDeleteJournal(id = "j_normal", timestamp = 5000L)

        // Case 2: legacy local row where only deletedAt was bumped to 5000L while updatedAt stayed 2000L
        dao.upsertJournal(journalEntity(id = "j_legacy_local", title = "旧版已删", updatedAt = 2000L, deletedAt = 5000L))

        val zipBytes = buildBackupZip(
            journals = listOf(
                backupJournalDto(id = "j_normal", title = "远端旧活跃", updatedAt = 4000L, deletedAt = null),
                backupJournalDto(id = "j_legacy_local", title = "远端旧活跃2", updatedAt = 4000L, deletedAt = null)
            )
        )

        val staged = repo.stageBackupForRestore(ByteArrayInputStream(zipBytes)).getOrThrow()
        assertEquals(2, staged.summary.conflictJournalCount)
        assertEquals(2, staged.summary.localNewerJournalCount)

        val result = repo.applyStagedBackup(staged, RestoreConflictStrategy.KEEP_NEWER).getOrThrow()
        assertEquals(0, result.appliedJournalCount)

        val normalAfter = dao.getJournalById("j_normal")!!
        assertEquals(5000L, normalAfter.deletedAt)
        assertEquals(5000L, normalAfter.updatedAt)
        assertEquals("本地已删", normalAfter.title)

        val legacyAfter = dao.getJournalById("j_legacy_local")!!
        assertEquals(5000L, legacyAfter.deletedAt)
        assertEquals("旧版已删", legacyAfter.title)
    }

    @Test
    fun keepNewer_remoteNewerSoftDelete_movesLocalActiveJournalToTrash() = runBlocking {
        dao.upsertJournal(journalEntity(id = "j1", title = "本地活跃", updatedAt = 2000L, deletedAt = null))

        val zipBytes = buildBackupZip(
            journals = listOf(
                backupJournalDto(id = "j1", title = "远端已删", updatedAt = 5000L, deletedAt = 5000L)
            )
        )

        val staged = repo.stageBackupForRestore(ByteArrayInputStream(zipBytes)).getOrThrow()
        assertEquals(1, staged.summary.conflictJournalCount)
        assertEquals(0, staged.summary.localNewerJournalCount)

        val result = repo.applyStagedBackup(staged, RestoreConflictStrategy.KEEP_NEWER).getOrThrow()
        assertEquals(1, result.appliedJournalCount)

        val after = dao.getJournalById("j1")!!
        assertEquals(5000L, after.deletedAt)
        assertEquals(5000L, after.updatedAt)
    }

    @Test
    fun keepNewer_legacyBackupWithOnlyDeletedAtUpdated_andEqualTimestampTieBreak_convergesToSoftDelete() = runBlocking {
        dao.upsertJournals(
            listOf(
                // Legacy backup has deletedAt > updatedAt (updatedAt unchanged at 2000L, deletedAt = 4500L)
                journalEntity(id = "j_legacy_gt", title = "本地活跃1", updatedAt = 2000L, deletedAt = null),
                // Equal effective timestamp (2000L): incoming is soft-deleted, local is active -> incoming wins
                journalEntity(id = "j_tie_remote_del", title = "本地活跃2", updatedAt = 2000L, deletedAt = null),
                // Equal effective timestamp (2000L): local is soft-deleted, incoming is active -> local wins
                journalEntity(id = "j_tie_local_del", title = "本地已删3", updatedAt = 2000L, deletedAt = 2000L)
            )
        )

        val zipBytes = buildBackupZip(
            journals = listOf(
                backupJournalDto(id = "j_legacy_gt", title = "旧备份已删", updatedAt = 2000L, deletedAt = 4500L),
                backupJournalDto(id = "j_tie_remote_del", title = "同刻远端已删", updatedAt = 2000L, deletedAt = 2000L),
                backupJournalDto(id = "j_tie_local_del", title = "同刻远端活跃", updatedAt = 2000L, deletedAt = null)
            )
        )

        val staged = repo.stageBackupForRestore(ByteArrayInputStream(zipBytes)).getOrThrow()
        assertEquals(3, staged.summary.conflictJournalCount)
        // Only j_tie_local_del is preserved locally; the other two converge to incoming soft-delete
        assertEquals(1, staged.summary.localNewerJournalCount)

        val result = repo.applyStagedBackup(staged, RestoreConflictStrategy.KEEP_NEWER).getOrThrow()
        assertEquals(2, result.appliedJournalCount)

        assertEquals(4500L, dao.getJournalById("j_legacy_gt")!!.deletedAt)
        assertEquals(2000L, dao.getJournalById("j_tie_remote_del")!!.deletedAt)
        assertEquals(2000L, dao.getJournalById("j_tie_local_del")!!.deletedAt)
        assertEquals("本地已删3", dao.getJournalById("j_tie_local_del")!!.title)
    }

    @Test
    fun keepNewer_localRestoredFromTrash_isNotReDeletedByOlderSoftDeleteBackup() = runBlocking {
        dao.upsertJournals(
            listOf(
                journalEntity(id = "j1", title = "已恢复1", updatedAt = 1000L, deletedAt = null),
                journalEntity(id = "j2", title = "已恢复2", updatedAt = 1000L, deletedAt = null)
            )
        )
        dao.softDeleteJournal(id = "j1", timestamp = 3000L)
        dao.restoreJournal(id = "j1", timestamp = 6000L)
        dao.softDeleteJournal(id = "j2", timestamp = 3000L)
        dao.restoreJournal(id = "j2", timestamp = 6000L)

        val zipBytes = buildBackupZip(
            journals = listOf(
                backupJournalDto(id = "j1", title = "旧软删备份1", updatedAt = 3000L, deletedAt = 3000L),
                backupJournalDto(id = "j2", title = "旧软删备份2", updatedAt = 1000L, deletedAt = 3000L)
            )
        )

        val staged = repo.stageBackupForRestore(ByteArrayInputStream(zipBytes)).getOrThrow()
        assertEquals(2, staged.summary.conflictJournalCount)
        assertEquals(2, staged.summary.localNewerJournalCount)

        val result = repo.applyStagedBackup(staged, RestoreConflictStrategy.KEEP_NEWER).getOrThrow()
        assertEquals(0, result.appliedJournalCount)

        val j1 = dao.getJournalById("j1")!!
        val j2 = dao.getJournalById("j2")!!
        assertNull(j1.deletedAt)
        assertEquals(6000L, j1.updatedAt)
        assertNull(j2.deletedAt)
        assertEquals(6000L, j2.updatedAt)
    }

    @Test
    fun applyStagedBackup_normalizesDuplicateAndSparsePageIndicesDeterministicallyWithoutModifyingUpdatedAt() = runBlocking {
        dao.upsertJournals(
            listOf(
                journalEntity(id = "j_merge", title = "合并手帐", updatedAt = 5000L),
                journalEntity(id = "j_untouched", title = "未受影响手帐", updatedAt = 5000L)
            )
        )
        dao.upsertPages(
            listOf(
                pageEntity(id = "p_local_0", journalId = "j_merge", pageIndex = 0, title = "SearchToken-L0", updatedAt = 1000L),
                pageEntity(id = "p_local_1_b", journalId = "j_merge", pageIndex = 1, title = "SearchToken-L1B", updatedAt = 2000L),
                pageEntity(id = "p_local_gap", journalId = "j_merge", pageIndex = 5, title = "SearchToken-Gap", updatedAt = 2500L),
                pageEntity(id = "p_other", journalId = "j_untouched", pageIndex = 7, title = "Untouched", updatedAt = 1500L)
            )
        )

        // Remote device concurrently added three pages all with pageIndex = 1
        val zipBytes = buildBackupZip(
            journals = listOf(
                backupJournalDto(id = "j_merge", title = "远端旧标题", updatedAt = 4000L)
            ),
            pages = listOf(
                backupPageDto(id = "p_remote_1_earlier", journalId = "j_merge", pageIndex = 1, title = "SearchToken-R1E", updatedAt = 1800L),
                backupPageDto(id = "p_a_same_ts", journalId = "j_merge", pageIndex = 1, title = "SearchToken-A", updatedAt = 2000L),
                backupPageDto(id = "p_remote_1_z", journalId = "j_merge", pageIndex = 1, title = "SearchToken-R1Z", updatedAt = 2000L)
            )
        )

        val staged = repo.stageBackupForRestore(ByteArrayInputStream(zipBytes)).getOrThrow()
        val applyResult = repo.applyStagedBackup(staged, RestoreConflictStrategy.KEEP_NEWER).getOrThrow()
        assertEquals(0, applyResult.appliedJournalCount)
        assertEquals(3, applyResult.appliedPageCount)
        assertTrue("j_merge" in applyResult.affectedJournalIds)

        // Deterministic order: (pageIndex ASC, updatedAt ASC, id ASC)
        val expectedOrderAndTimestamps = listOf(
            "p_local_0" to 1000L,          // orig idx 0, ts 1000
            "p_remote_1_earlier" to 1800L, // orig idx 1, ts 1800
            "p_a_same_ts" to 2000L,        // orig idx 1, ts 2000, id "p_a_same_ts"
            "p_local_1_b" to 2000L,        // orig idx 1, ts 2000, id "p_local_1_b"
            "p_remote_1_z" to 2000L,       // orig idx 1, ts 2000, id "p_remote_1_z"
            "p_local_gap" to 2500L         // orig idx 5, ts 2500
        )

        val normalizedPages = dao.getPagesForJournalOnce("j_merge")
        assertEquals(expectedOrderAndTimestamps.size, normalizedPages.size)
        normalizedPages.forEachIndexed { idx, page ->
            val (expectedId, expectedUpdatedAt) = expectedOrderAndTimestamps[idx]
            assertEquals("Page ID mismatch at index $idx", expectedId, page.id)
            assertEquals("Page index should be contiguous 0..N-1", idx, page.pageIndex)
            assertEquals("Normalization must not overwrite updatedAt for $expectedId", expectedUpdatedAt, page.updatedAt)
        }

        // Verify page_search_index (used by GlobalSearchDialog) also reflects unique 0..N-1 indices
        val searchMatches = dao.searchActivePageIndexMatches("SearchToken")
        assertEquals(expectedOrderAndTimestamps.size, searchMatches.size)
        assertEquals((0 until expectedOrderAndTimestamps.size).toList(), searchMatches.map { it.pageIndex }.sorted())
        val searchIndexById = searchMatches.associate { it.id to it.pageIndex }
        expectedOrderAndTimestamps.forEachIndexed { idx, (expectedId, _) ->
            assertEquals(idx, searchIndexById[expectedId])
        }

        // Verify untouched journal was not modified
        val untouchedPage = dao.getPageById("p_other")!!
        assertEquals(7, untouchedPage.pageIndex)
        assertEquals(1500L, untouchedPage.updatedAt)
    }
}
