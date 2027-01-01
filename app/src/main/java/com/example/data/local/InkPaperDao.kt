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

    @Query("UPDATE journals SET deletedAt = :timestamp, updatedAt = :timestamp WHERE id = :id")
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

    @Query(
        "SELECT id, pageIndex, updatedAt FROM pages " +
            "WHERE journalId = :journalId " +
            "ORDER BY pageIndex ASC, updatedAt ASC, id ASC"
    )
    suspend fun getPageNormalizationProjectionsForJournalOnce(journalId: String): List<PageNormalizationProjection>

    @Query("SELECT id, paperTemplate FROM pages WHERE journalId = :journalId ORDER BY pageIndex ASC")
    suspend fun getPageTemplatesForJournalOnce(journalId: String): List<PageTemplateProjection>

    @Query("SELECT id, paperGrainEnabled FROM pages WHERE journalId = :journalId ORDER BY pageIndex ASC")
    suspend fun getPageGrainsForJournalOnce(journalId: String): List<PageGrainProjection>

    @Query("SELECT id, contentJson FROM pages WHERE journalId = :journalId ORDER BY pageIndex ASC")
    suspend fun getPageContentsForJournalOnce(journalId: String): List<PageContentProjection>

    @Query("SELECT * FROM pages")
    suspend fun getAllPagesOnce(): List<PageEntity>

    @Query("SELECT * FROM pages WHERE id > :lastId ORDER BY id ASC LIMIT :limit")
    suspend fun getPagesBatchAfterId(lastId: String, limit: Int): List<PageEntity>

    @Query("SELECT id, updatedAt FROM pages")
    suspend fun getAllPageTimestampsOnce(): List<PageTimestampProjection>

    @Query("SELECT journalId FROM pages WHERE id = :pageId")
    suspend fun getPageJournalId(pageId: String): String?

    @Query("SELECT photoFileNames FROM pages WHERE hasPhotos = 1")
    suspend fun getPhotoFileNamesForPagesWithPhotos(): List<String>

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
    suspend fun insertPageRaw(page: PageEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertPagesRaw(pages: List<PageEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPageRaw(page: PageEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPagesRaw(pages: List<PageEntity>)

    suspend fun insertPage(page: PageEntity) {
        insertPageRaw(ensurePhotoIndexFields(page))
    }

    suspend fun insertPages(pages: List<PageEntity>) {
        if (pages.isEmpty()) return
        insertPagesRaw(pages.map(::ensurePhotoIndexFields))
    }

    suspend fun upsertPage(page: PageEntity) {
        upsertPageRaw(ensurePhotoIndexFields(page))
    }

    suspend fun upsertPages(pages: List<PageEntity>) {
        if (pages.isEmpty()) return
        upsertPagesRaw(pages.map(::ensurePhotoIndexFields))
    }

    @Query("UPDATE pages SET pageIndex = :pageIndex WHERE id = :pageId")
    suspend fun updatePageIndex(pageId: String, pageIndex: Int)

    @Query("UPDATE pages SET journalId = :targetJournalId, pageIndex = :pageIndex, updatedAt = :updatedAt WHERE id = :pageId")
    suspend fun movePageColumns(pageId: String, targetJournalId: String, pageIndex: Int, updatedAt: Long)

    @Query(
        "UPDATE pages SET contentJson = :contentJson, noteSearchText = :noteSearchText, " +
            "hasPhotos = :hasPhotos, photoFileNames = :photoFileNames, updatedAt = :updatedAt WHERE id = :pageId"
    )
    suspend fun updatePageContent(
        pageId: String,
        contentJson: String,
        noteSearchText: String,
        hasPhotos: Boolean,
        photoFileNames: String,
        updatedAt: Long
    )

    suspend fun updatePageContent(
        pageId: String,
        contentJson: String,
        noteSearchText: String,
        updatedAt: Long
    ) {
        val photoFileNames = PagePhotoPathExtractor.buildPhotoFileNamesFromJson(contentJson)
        updatePageContent(
            pageId = pageId,
            contentJson = contentJson,
            noteSearchText = noteSearchText,
            hasPhotos = photoFileNames.isNotEmpty(),
            photoFileNames = photoFileNames,
            updatedAt = updatedAt
        )
    }

    suspend fun updatePageContent(pageId: String, contentJson: String, updatedAt: Long) {
        val photoFileNames = PagePhotoPathExtractor.buildPhotoFileNamesFromJson(contentJson)
        updatePageContent(
            pageId = pageId,
            contentJson = contentJson,
            noteSearchText = PageNoteTextExtractor.buildSearchTextFromJson(contentJson),
            hasPhotos = photoFileNames.isNotEmpty(),
            photoFileNames = photoFileNames,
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

    @Query("UPDATE pages SET paperGrainEnabled = :enabled, updatedAt = :updatedAt WHERE id IN (:pageIds)")
    suspend fun updatePagesGrainByIds(pageIds: List<String>, enabled: Boolean, updatedAt: Long)

    @Query("UPDATE pages SET paperGrainEnabled = :enabled, updatedAt = :updatedAt WHERE journalId = :journalId")
    suspend fun updateJournalPagesGrain(journalId: String, enabled: Boolean, updatedAt: Long)

    @Query("UPDATE pages SET contentJson = :contentJson, updatedAt = :updatedAt WHERE id = :pageId")
    suspend fun updatePageContentJsonOnly(pageId: String, contentJson: String, updatedAt: Long)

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
        SELECT idx.pageId AS id, idx.journalId, idx.pageIndex, idx.title, idx.noteSearchText, idx.updatedAt
        FROM page_search_index idx
        INNER JOIN journals j ON idx.journalId = j.id
        WHERE j.deletedAt IS NULL
          AND (
              INSTR(LOWER(idx.title), LOWER(:query)) > 0
              OR INSTR(LOWER(idx.noteSearchText), LOWER(:query)) > 0
          )
        ORDER BY idx.updatedAt DESC
        """
    )
    suspend fun searchActivePageIndexMatches(query: String): List<PageSearchRow>

    @Query("DELETE FROM pages")
    suspend fun deleteAllPages()

    @Query("DELETE FROM journals")
    suspend fun deleteAllJournals()

    companion object {
        internal fun ensurePhotoIndexFields(page: PageEntity): PageEntity {
            val hasStoredNames = page.photoFileNames.isNotBlank()
            if (page.hasPhotos && hasStoredNames) {
                // Fast path: already populated and contentJson still references a filePath
                if (page.contentJson.contains("\"filePath\"")) {
                    return page
                }
            }
            if (!page.hasPhotos && !hasStoredNames) {
                // Fast path: no photo references in contentJson
                if (!page.contentJson.contains("\"photos\"") || !page.contentJson.contains("\"filePath\"")) {
                    return page
                }
            }
            val computedNames = PagePhotoPathExtractor.buildPhotoFileNamesFromJson(page.contentJson)
            val computedHasPhotos = computedNames.isNotEmpty()
            return if (page.hasPhotos == computedHasPhotos && page.photoFileNames == computedNames) {
                page
            } else {
                page.copy(
                    hasPhotos = computedHasPhotos,
                    photoFileNames = computedNames
                )
            }
        }
    }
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

data class PageNormalizationProjection(
    val id: String,
    val pageIndex: Int,
    val updatedAt: Long
)

data class PageTemplateProjection(
    val id: String,
    val paperTemplate: String
)

data class PageGrainProjection(
    val id: String,
    val paperGrainEnabled: Boolean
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
