package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface InkPaperDao {
    @Query("SELECT * FROM journals WHERE deletedAt IS NULL ORDER BY sortOrder ASC, updatedAt DESC")
    fun observeActiveJournals(): Flow<List<JournalEntity>>

    @Query("SELECT * FROM journals WHERE deletedAt IS NOT NULL ORDER BY deletedAt DESC")
    fun observeTrashedJournals(): Flow<List<JournalEntity>>

    @Query("SELECT * FROM journals WHERE id = :id")
    suspend fun getJournalById(id: String): JournalEntity?

    @Query("SELECT * FROM journals ORDER BY sortOrder ASC")
    suspend fun getAllJournalsOnce(): List<JournalEntity>

    @Query("SELECT coverValue FROM journals WHERE coverType = 'CUSTOM_PHOTO'")
    suspend fun getCustomPhotoCoverValues(): List<String>

    @Query("SELECT COUNT(*) FROM journals")
    suspend fun countAllJournals(): Int

    @Upsert
    suspend fun upsertJournal(journal: JournalEntity)

    @Upsert
    suspend fun upsertJournals(journals: List<JournalEntity>)

    @Update
    suspend fun updateJournal(journal: JournalEntity)

    @Update
    suspend fun updateJournals(journals: List<JournalEntity>)

    @Query("UPDATE journals SET deletedAt = :timestamp WHERE id = :id")
    suspend fun softDeleteJournal(id: String, timestamp: Long)

    @Query("UPDATE journals SET deletedAt = NULL, updatedAt = :timestamp WHERE id = :id")
    suspend fun restoreJournal(id: String, timestamp: Long)

    @Query("DELETE FROM journals WHERE id = :id")
    suspend fun permanentlyDeleteJournal(id: String)

    @Query("DELETE FROM journals WHERE deletedAt IS NOT NULL AND deletedAt < :cutoffMillis")
    suspend fun purgeExpiredTrash(cutoffMillis: Long)

    // Pages
    @Query("SELECT * FROM pages WHERE journalId = :journalId ORDER BY pageIndex ASC")
    fun observePagesForJournal(journalId: String): Flow<List<PageEntity>>

    @Query("SELECT * FROM pages WHERE journalId = :journalId ORDER BY pageIndex ASC")
    suspend fun getPagesForJournalOnce(journalId: String): List<PageEntity>

    @Query("SELECT id FROM pages WHERE journalId = :journalId ORDER BY pageIndex ASC")
    suspend fun getPageIdsForJournalOnce(journalId: String): List<String>

    @Query("SELECT id, pageIndex FROM pages WHERE journalId = :journalId ORDER BY pageIndex ASC")
    suspend fun getPageIndexProjectionsForJournalOnce(journalId: String): List<PageIndexProjection>

    @Query("SELECT id, paperTemplate FROM pages WHERE journalId = :journalId ORDER BY pageIndex ASC")
    suspend fun getPageTemplatesForJournalOnce(journalId: String): List<PageTemplateProjection>

    @Query("SELECT * FROM pages")
    suspend fun getAllPagesOnce(): List<PageEntity>

    @Query("SELECT * FROM pages WHERE id > :lastId ORDER BY id ASC LIMIT :limit")
    suspend fun getPagesBatchAfterId(lastId: String, limit: Int): List<PageEntity>

    @Query("SELECT id, updatedAt FROM pages")
    suspend fun getAllPageTimestampsOnce(): List<PageTimestampProjection>

    @Query("SELECT journalId FROM pages WHERE id = :pageId")
    suspend fun getPageJournalId(pageId: String): String?

    @Query("SELECT id FROM pages WHERE INSTR(contentJson, '\"photos\"') > 0 AND INSTR(contentJson, '\"filePath\"') > 0")
    suspend fun getPageIdsWithPhotos(): List<String>

    @Query("SELECT id, contentJson FROM pages WHERE id IN (:pageIds)")
    suspend fun getPageContentsByIds(pageIds: List<String>): List<PageContentProjection>

    @Query("SELECT id, journalId FROM pages WHERE id IN (:pageIds)")
    suspend fun getPageJournalProjectionsByIds(pageIds: List<String>): List<PageJournalProjection>

    @Query("SELECT * FROM pages WHERE id = :pageId")
    fun observePage(pageId: String): Flow<PageEntity?>

    @Query("SELECT * FROM pages WHERE id = :pageId")
    suspend fun getPageById(pageId: String): PageEntity?

    @Query("SELECT * FROM pages WHERE id IN (:pageIds)")
    suspend fun getPagesByIds(pageIds: List<String>): List<PageEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertPage(page: PageEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertPages(pages: List<PageEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPage(page: PageEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPages(pages: List<PageEntity>)

    @Query("UPDATE pages SET pageIndex = :pageIndex WHERE id = :pageId")
    suspend fun updatePageIndex(pageId: String, pageIndex: Int)

    @Query("UPDATE pages SET journalId = :targetJournalId, pageIndex = :pageIndex, updatedAt = :updatedAt WHERE id = :pageId")
    suspend fun movePageColumns(pageId: String, targetJournalId: String, pageIndex: Int, updatedAt: Long)

    @Query("UPDATE pages SET contentJson = :contentJson, noteSearchText = :noteSearchText, updatedAt = :updatedAt WHERE id = :pageId")
    suspend fun updatePageContent(pageId: String, contentJson: String, noteSearchText: String, updatedAt: Long)

    suspend fun updatePageContent(pageId: String, contentJson: String, updatedAt: Long) {
        updatePageContent(
            pageId = pageId,
            contentJson = contentJson,
            noteSearchText = PageNoteTextExtractor.buildSearchTextFromJson(contentJson),
            updatedAt = updatedAt
        )
    }

    @Query("UPDATE pages SET paperTemplate = :template, updatedAt = :updatedAt WHERE id = :pageId")
    suspend fun updatePageTemplate(pageId: String, template: String, updatedAt: Long)

    @Query("UPDATE pages SET paperTemplate = :template, updatedAt = :updatedAt WHERE id IN (:pageIds)")
    suspend fun updatePagesTemplateByIds(pageIds: List<String>, template: String, updatedAt: Long)

    @Query("UPDATE pages SET paperTemplate = :template, updatedAt = :updatedAt WHERE journalId = :journalId")
    suspend fun updateJournalPagesTemplate(journalId: String, template: String, updatedAt: Long)

    @Query("UPDATE pages SET paperGrainEnabled = :enabled, updatedAt = :updatedAt WHERE id = :pageId")
    suspend fun updatePageGrain(pageId: String, enabled: Boolean, updatedAt: Long)

    @Query("DELETE FROM pages WHERE id = :pageId")
    suspend fun deletePageById(pageId: String)

    @Query("DELETE FROM pages WHERE id IN (:pageIds)")
    suspend fun deletePagesByIds(pageIds: List<String>)

    @Query("SELECT COUNT(*) FROM pages WHERE journalId = :journalId")
    suspend fun countPagesInJournal(journalId: String): Int

    @Query("SELECT journalId, COUNT(*) as pageCount FROM pages GROUP BY journalId")
    fun observeJournalPageCounts(): Flow<List<JournalPageCount>>

    @Query(
        """
        SELECT p.id, p.journalId, p.pageIndex, p.title, p.noteSearchText, p.updatedAt
        FROM pages p
        INNER JOIN journals j ON p.journalId = j.id
        WHERE j.deletedAt IS NULL
          AND (
              INSTR(LOWER(p.title), LOWER(:query)) > 0
              OR INSTR(LOWER(p.noteSearchText), LOWER(:query)) > 0
          )
        ORDER BY p.updatedAt DESC
        LIMIT :limit OFFSET :offset
        """
    )
    suspend fun searchActivePagesPage(query: String, limit: Int, offset: Int): List<PageSearchRow>

    @Query(
        """
        SELECT COUNT(*)
        FROM pages p
        INNER JOIN journals j ON p.journalId = j.id
        WHERE j.deletedAt IS NULL
          AND (
              INSTR(LOWER(p.title), LOWER(:query)) > 0
              OR INSTR(LOWER(p.noteSearchText), LOWER(:query)) > 0
          )
        """
    )
    suspend fun countActivePageSearchMatches(query: String): Int

    @Query("DELETE FROM pages")
    suspend fun deleteAllPages()

    @Query("DELETE FROM journals")
    suspend fun deleteAllJournals()
}

data class JournalPageCount(
    val journalId: String,
    val pageCount: Int
)

data class PageContentProjection(
    val id: String,
    val contentJson: String
)

data class PageJournalProjection(
    val id: String,
    val journalId: String
)

data class PageIndexProjection(
    val id: String,
    val pageIndex: Int
)

data class PageTemplateProjection(
    val id: String,
    val paperTemplate: String
)

data class PageTimestampProjection(
    val id: String,
    val updatedAt: Long
)

data class PageSearchRow(
    val id: String,
    val journalId: String,
    val pageIndex: Int,
    val title: String,
    val noteSearchText: String,
    val updatedAt: Long
)

data class PageSearchResult(
    val id: String,
    val journalId: String,
    val pageIndex: Int,
    val title: String,
    val matchedNoteSnippet: String? = null
)

data class PageSearchPage(
    val items: List<PageSearchResult> = emptyList(),
    val totalCount: Int = 0
) {
    val hasMore: Boolean
        get() = items.size < totalCount
}
