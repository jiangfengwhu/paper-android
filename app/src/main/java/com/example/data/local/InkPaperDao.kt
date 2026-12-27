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

    @Query("SELECT * FROM pages")
    suspend fun getAllPagesOnce(): List<PageEntity>

    @Query("SELECT * FROM pages WHERE id = :pageId")
    fun observePage(pageId: String): Flow<PageEntity?>

    @Query("SELECT * FROM pages WHERE id = :pageId")
    suspend fun getPageById(pageId: String): PageEntity?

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

    @Query("UPDATE pages SET contentJson = :contentJson, updatedAt = :updatedAt WHERE id = :pageId")
    suspend fun updatePageContent(pageId: String, contentJson: String, updatedAt: Long)

    @Query("UPDATE pages SET paperTemplate = :template, updatedAt = :updatedAt WHERE id = :pageId")
    suspend fun updatePageTemplate(pageId: String, template: String, updatedAt: Long)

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

    @Query("SELECT * FROM pages ORDER BY updatedAt DESC")
    fun observeAllPages(): Flow<List<PageEntity>>

    @Query("DELETE FROM pages")
    suspend fun deleteAllPages()

    @Query("DELETE FROM journals")
    suspend fun deleteAllJournals()
}

data class JournalPageCount(
    val journalId: String,
    val pageCount: Int
)
