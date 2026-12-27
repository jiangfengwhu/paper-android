package com.example.data.local

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.net.Uri
import androidx.room.withTransaction
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.engine.ExportEngine
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@JsonClass(generateAdapter = true)
data class InkPaperBackupPayload(
    val formatVersion: Int = 1,
    val exportedAt: Long,
    val journals: List<BackupJournalDto>,
    val pages: List<BackupPageDto>
)

@JsonClass(generateAdapter = true)
data class BackupJournalDto(
    val id: String,
    val title: String,
    val coverType: String,
    val coverValue: String,
    val defaultTemplate: String,
    val sortOrder: Int,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long? = null
)

@JsonClass(generateAdapter = true)
data class BackupPageDto(
    val id: String,
    val journalId: String,
    val pageIndex: Int,
    val title: String,
    val paperTemplate: String,
    val paperGrainEnabled: Boolean,
    val contentJson: String,
    val updatedAt: Long
)

enum class RestoreConflictStrategy {
    KEEP_NEWER,
    OVERWRITE_ALL
}

data class BackupRestoreSummary(
    val journalCount: Int,
    val pageCount: Int,
    val conflictJournalCount: Int,
    val conflictPageCount: Int,
    val localNewerJournalCount: Int = 0,
    val localNewerPageCount: Int = 0,
    val exportedAt: Long = 0L
) {
    val totalConflictCount: Int
        get() = conflictJournalCount + conflictPageCount
}

data class StagedBackupRestore(
    val stagingDir: File,
    val payload: InkPaperBackupPayload,
    val stagedAssetsByRelPath: Map<String, File>,
    val summary: BackupRestoreSummary,
    val sourceLabel: String = "本地备份",
    val remoteTargetUrl: String? = null,
    val remoteSyncToken: String? = null
)

sealed class WebDavUploadOutcome {
    data class Success(
        val message: String,
        val targetUrl: String,
        val remoteSyncToken: String?,
        val syncedAt: Long
    ) : WebDavUploadOutcome()

    data class RemoteConflict(
        val targetUrl: String,
        val localSyncToken: String,
        val remoteSyncToken: String
    ) : WebDavUploadOutcome()
}

data class DeletedPagesSnapshot(
    val journalId: String,
    val deletedPages: List<PageEntity>,
    val autoCreatedReplacementPageId: String? = null
)

class InkPaperRepository(
    private val context: Context,
    private val dao: InkPaperDao,
    val preferences: PreferencesRepository,
    private val database: InkPaperDatabase? = null,
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val parseDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val clock: () -> Long = System::currentTimeMillis,
    private val orphanMediaGraceWindowMs: Long = DEFAULT_ORPHAN_MEDIA_GRACE_WINDOW_MS
) {
    internal data class ReferencedMediaFiles(
        val coverFileNames: Set<String>,
        val collageFileNames: Set<String>
    )

    companion object {
        internal const val SQLITE_DELETE_CHUNK_SIZE = 500
        internal const val WEBDAV_UPLOAD_TEMP_FILE_NAME = "inkpaper_webdav_upload.inkpaper"
        internal const val DEFAULT_ORPHAN_MEDIA_GRACE_WINDOW_MS = 10L * 60L * 1000L
        private const val RESTORE_STAGE_PREFIX = "inkpaper_restore_stage_"

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()

        internal fun sanitizeSensitiveText(raw: String?, secret: String = ""): String {
            if (raw.isNullOrBlank()) return ""
            var sanitized = raw
            if (secret.isNotEmpty()) {
                sanitized = sanitized.replace(secret, "***")
            }
            sanitized = sanitized.replace(Regex("(?i)Authorization\\s*:\\s*[^\\r\\n]+"), "Authorization: [REDACTED]")
            sanitized = sanitized.replace(Regex("(?i)Basic\\s+[A-Za-z0-9+/=]+"), "Basic [REDACTED]")
            return sanitized
        }
    }

    private suspend fun <T> inTransaction(block: suspend () -> T): T {
        return if (database != null) {
            database.withTransaction { block() }
        } else {
            block()
        }
    }

    private suspend fun reindexChangedPages(orderedPages: List<PageEntity>) {
        orderedPages.forEachIndexed { idx, page ->
            if (page.pageIndex != idx) {
                dao.updatePageIndex(page.id, idx)
            }
        }
    }

    private suspend fun deletePageIdsChunked(pageIds: List<String>) {
        if (pageIds.isEmpty()) return
        pageIds.chunked(SQLITE_DELETE_CHUNK_SIZE).forEach { chunk ->
            dao.deletePagesByIds(chunk)
        }
    }
    val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val pageContentAdapter = moshi.adapter(PageContent::class.java)
    private val backupAdapter = moshi.adapter(InkPaperBackupPayload::class.java)

    val activeJournals: Flow<List<JournalEntity>> = dao.observeActiveJournals()
    val trashedJournals: Flow<List<JournalEntity>> = dao.observeTrashedJournals()
    val journalPageCounts: Flow<List<JournalPageCount>> = dao.observeJournalPageCounts()

    fun observePages(journalId: String): Flow<List<PageEntity>> =
        dao.observePagesForJournal(journalId)

    fun observePage(pageId: String): Flow<PageEntity?> =
        dao.observePage(pageId)

    private data class CachedPageNotes(
        val updatedAt: Long,
        val noteTexts: List<String>
    )

    private val noteTextCache = java.util.concurrent.ConcurrentHashMap<String, CachedPageNotes>()

    internal fun clearNoteTextSearchCacheForTest() {
        noteTextCache.clear()
    }

    internal fun cachedNoteTextsForTest(pageId: String): Pair<Long, List<String>>? {
        return noteTextCache[pageId]?.let { it.updatedAt to it.noteTexts }
    }

    suspend fun searchPages(query: String, limit: Int = 12): List<PageSearchResult> {
        val trimmed = query.trim()
        if (trimmed.isEmpty() || limit <= 0) return emptyList()
        return withContext(Dispatchers.IO) {
            val candidates = dao.searchActivePageCandidates(trimmed)
            if (candidates.isEmpty()) return@withContext emptyList()

            val uncachedCandidates = candidates.filter { candidate ->
                val cached = noteTextCache[candidate.id]
                cached == null || cached.updatedAt != candidate.updatedAt
            }
            if (uncachedCandidates.isNotEmpty()) {
                val updatedAtById = uncachedCandidates.associate { it.id to it.updatedAt }
                uncachedCandidates
                    .map { it.id }
                    .chunked(SQLITE_DELETE_CHUNK_SIZE)
                    .forEach { chunk ->
                        dao.getPageContentsByIds(chunk).forEach { row ->
                            val version = updatedAtById[row.id] ?: return@forEach
                            val extracted = PageNoteTextExtractor.extractNoteTexts(row.contentJson)
                            noteTextCache[row.id] = CachedPageNotes(version, extracted)
                        }
                    }
            }

            val verified = ArrayList<PageSearchResult>(minOf(candidates.size, limit))
            for (candidate in candidates) {
                val noteTexts = noteTextCache[candidate.id]?.noteTexts.orEmpty()
                val titleMatched = candidate.title.contains(trimmed, ignoreCase = true)
                val noteSnippet = PageNoteTextExtractor.buildSnippet(noteTexts, trimmed)
                if (titleMatched || noteSnippet != null) {
                    verified.add(
                        PageSearchResult(
                            id = candidate.id,
                            journalId = candidate.journalId,
                            pageIndex = candidate.pageIndex,
                            title = candidate.title,
                            matchedNoteSnippet = noteSnippet
                        )
                    )
                    if (verified.size >= limit) break
                }
            }
            verified
        }
    }

    suspend fun ensureSeededAndPurgeTrash() = withContext(Dispatchers.IO) {
        val thirtyDaysAgo = clock() - 30L * 24L * 60L * 60L * 1000L
        dao.purgeExpiredTrash(thirtyDaysAgo)

        val totalJournals = dao.countAllJournals()
        val initialSeedCompleted = preferences.isInitialSeedCompleted()

        if (totalJournals == 0 && !initialSeedCompleted) {
            // Fresh install or cleared data: seed full bookshelf with Showcase Journal first
            val showcaseAssets = ShowcaseAssetManager.ensureExtracted(context)
            val (seedJournals, seedPages) = SeedContentFactory.createVideoShowcaseSeed(moshi, showcaseAssets)
            dao.upsertJournals(seedJournals)
            dao.upsertPages(seedPages)
            preferences.markInitialSeedCompleted()
            preferences.markShowcaseJournalSeeded()
        } else if (totalJournals > 0) {
            if (!initialSeedCompleted) {
                preferences.markInitialSeedCompleted()
            }
            if (
                !preferences.isShowcaseJournalSeeded() &&
                dao.getJournalById(SeedContentFactory.SHOWCASE_JOURNAL_ID) == null
            ) {
                // Smooth upgrade path: prepend Showcase Journal once without disturbing existing user journals
                val showcaseAssets = ShowcaseAssetManager.ensureExtracted(context)
                val existing = dao.getAllJournalsOnce()
                val minOrder = existing.minOfOrNull { it.sortOrder } ?: 0
                val (showcaseJournal, showcasePages) = SeedContentFactory.createShowcaseJournalOnly(
                    moshi = moshi,
                    showcaseAssets = showcaseAssets,
                    sortOrder = minOrder - 1
                )
                dao.upsertJournal(showcaseJournal)
                dao.upsertPages(showcasePages)
                preferences.markShowcaseJournalSeeded()
            }
        }

        pruneOrphanedMediaFiles()
    }

    suspend fun duplicateJournal(source: JournalEntity): JournalEntity = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val existing = dao.getAllJournalsOnce()
        val nextOrder = (existing.maxOfOrNull { it.sortOrder } ?: -1) + 1
        val newJournal = source.copy(
            id = "j_${UUID.randomUUID()}",
            title = "${source.title} 副本",
            sortOrder = nextOrder,
            createdAt = now,
            updatedAt = now,
            deletedAt = null
        )
        dao.upsertJournal(newJournal)
        val sourcePages = dao.getPagesForJournalOnce(source.id)
        val copiedPages = sourcePages.map { p ->
            p.copy(
                id = "p_${UUID.randomUUID()}",
                journalId = newJournal.id,
                updatedAt = now
            )
        }
        dao.upsertPages(copiedPages)
        newJournal
    }

    fun parsePageContent(json: String): PageContent {
        return runCatching { pageContentAdapter.fromJson(json) }.getOrNull() ?: PageContent()
    }

    suspend fun parsePageContentAsync(json: String): PageContent = withContext(parseDispatcher) {
        parsePageContent(json)
    }

    suspend fun parsePagesContentAsync(pages: List<PageEntity>): List<Pair<PageEntity, PageContent>> =
        withContext(parseDispatcher) {
            pages.map { page ->
                ensureActive()
                page to parsePageContent(page.contentJson)
            }
        }

    fun serializePageContent(content: PageContent): String {
        return pageContentAdapter.toJson(content)
    }

    suspend fun getPagesOnce(journalId: String): List<PageEntity> = withContext(Dispatchers.IO) {
        dao.getPagesForJournalOnce(journalId)
    }

    suspend fun getJournalOnce(journalId: String): JournalEntity? = withContext(Dispatchers.IO) {
        dao.getJournalById(journalId)
    }

    suspend fun getPageOnce(pageId: String): PageEntity? = withContext(Dispatchers.IO) {
        dao.getPageById(pageId)
    }

    suspend fun createJournal(
        title: String,
        coverType: String,
        coverValue: String,
        defaultTemplate: PaperTemplate
    ): JournalEntity = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val existing = dao.getAllJournalsOnce()
        val nextOrder = (existing.maxOfOrNull { it.sortOrder } ?: -1) + 1
        val journal = JournalEntity(
            id = "j_${UUID.randomUUID()}",
            title = title.ifBlank { "未命名手帐" },
            coverType = coverType,
            coverValue = coverValue,
            defaultTemplate = defaultTemplate.name,
            sortOrder = nextOrder,
            createdAt = now,
            updatedAt = now
        )
        dao.upsertJournal(journal)
        val firstPage = PageEntity(
            id = "p_${UUID.randomUUID()}",
            journalId = journal.id,
            pageIndex = 0,
            title = "第 1 页",
            paperTemplate = defaultTemplate.name,
            paperGrainEnabled = true,
            contentJson = serializePageContent(PageContent()),
            updatedAt = now
        )
        dao.upsertPage(firstPage)
        journal
    }

    suspend fun updateJournalMeta(
        journal: JournalEntity,
        newTitle: String,
        newCoverType: String,
        newCoverValue: String,
        newTemplate: PaperTemplate? = null
    ) = withContext(Dispatchers.IO) {
        val now = clock()
        val replacedCustomCover = journal.coverType == "CUSTOM_PHOTO" &&
            (newCoverType != "CUSTOM_PHOTO" || newCoverValue != journal.coverValue)
        val updated = journal.copy(
            title = newTitle.ifBlank { journal.title },
            coverType = newCoverType,
            coverValue = newCoverValue,
            defaultTemplate = newTemplate?.name ?: journal.defaultTemplate,
            updatedAt = now
        )
        dao.updateJournal(updated)
        if (replacedCustomCover) {
            pruneOrphanedMediaFiles()
        }
    }

    suspend fun reorderJournals(orderedIds: List<String>) = withContext(Dispatchers.IO) {
        val current = dao.getAllJournalsOnce().associateBy { it.id }
        val updated = orderedIds.mapIndexedNotNull { idx, id ->
            current[id]?.copy(sortOrder = idx)
        }
        if (updated.isNotEmpty()) {
            dao.updateJournals(updated)
        }
    }

    suspend fun softDeleteJournal(journalId: String) = withContext(Dispatchers.IO) {
        dao.softDeleteJournal(journalId, System.currentTimeMillis())
    }

    suspend fun restoreJournal(journalId: String) = withContext(Dispatchers.IO) {
        dao.restoreJournal(journalId, System.currentTimeMillis())
    }

    suspend fun permanentlyDeleteJournal(journalId: String) = withContext(Dispatchers.IO) {
        dao.permanentlyDeleteJournal(journalId)
        pruneOrphanedMediaFiles()
    }

    suspend fun createPage(
        journalId: String,
        template: PaperTemplate? = null,
        insertAfterIndex: Int? = null
    ): PageEntity = withContext(Dispatchers.IO) {
        inTransaction {
            createPageInTx(journalId, template, insertAfterIndex)
        }
    }

    private suspend fun createPageInTx(
        journalId: String,
        template: PaperTemplate? = null,
        insertAfterIndex: Int? = null
    ): PageEntity {
        val now = System.currentTimeMillis()
        val journal = dao.getJournalById(journalId)
        val existingPages = dao.getPagesForJournalOnce(journalId)
        val targetTemplate = template?.name ?: journal?.defaultTemplate ?: PaperTemplate.PURE_WHITE.name
        val insertIndex = if (insertAfterIndex != null && insertAfterIndex in 0 until existingPages.size) {
            insertAfterIndex + 1
        } else {
            existingPages.size
        }
        val newPage = PageEntity(
            id = "p_${UUID.randomUUID()}",
            journalId = journalId,
            pageIndex = insertIndex,
            title = "第 ${existingPages.size + 1} 页",
            paperTemplate = targetTemplate,
            paperGrainEnabled = true,
            contentJson = serializePageContent(PageContent()),
            updatedAt = now
        )
        dao.insertPage(newPage)
        val ordered = existingPages.toMutableList().apply { add(insertIndex, newPage) }
        reindexChangedPages(ordered)
        journal?.let { dao.updateJournal(it.copy(updatedAt = now)) }
        return newPage
    }

    suspend fun duplicatePage(page: PageEntity): PageEntity = duplicatePages(listOf(page)).first()

    suspend fun duplicatePages(pages: List<PageEntity>): List<PageEntity> = withContext(Dispatchers.IO) {
        if (pages.isEmpty()) return@withContext emptyList()
        inTransaction {
            val now = System.currentTimeMillis()
            val allCreated = mutableListOf<PageEntity>()
            val grouped = pages.groupBy { it.journalId }

            grouped.forEach { (journalId, groupPages) ->
                val existing = dao.getPagesForJournalOnce(journalId)
                val existingIds = existing.map { it.id }.toSet()
                val selectedIds = groupPages.map { it.id }.toSet()

                val createdInJournal = mutableListOf<PageEntity>()
                val finalOrder = mutableListOf<PageEntity>()
                val newPageIds = mutableSetOf<String>()

                existing.forEach { current ->
                    finalOrder.add(current)
                    if (current.id in selectedIds) {
                        val copy = current.copy(
                            id = "p_${UUID.randomUUID()}",
                            title = "${current.title} 副本",
                            updatedAt = now
                        )
                        newPageIds.add(copy.id)
                        finalOrder.add(copy)
                    }
                }

                // Fallback for any caller-supplied page not currently found in existing
                groupPages
                    .filter { it.id !in existingIds }
                    .sortedBy { it.pageIndex }
                    .forEach { fallbackPage ->
                        val copy = fallbackPage.copy(
                            id = "p_${UUID.randomUUID()}",
                            title = "${fallbackPage.title} 副本",
                            updatedAt = now
                        )
                        newPageIds.add(copy.id)
                        val insertAt = (fallbackPage.pageIndex + 1).coerceIn(0, finalOrder.size)
                        finalOrder.add(insertAt, copy)
                    }

                val indexUpdates = mutableListOf<Pair<String, Int>>()
                finalOrder.forEachIndexed { idx, item ->
                    if (item.id in newPageIds) {
                        createdInJournal.add(item.copy(pageIndex = idx))
                    } else if (item.pageIndex != idx) {
                        indexUpdates.add(item.id to idx)
                    }
                }

                if (createdInJournal.isNotEmpty()) {
                    dao.insertPages(createdInJournal)
                }
                indexUpdates.forEach { (id, newIndex) ->
                    dao.updatePageIndex(id, newIndex)
                }
                allCreated.addAll(createdInJournal)
            }

            allCreated
        }
    }

    suspend fun deletePage(page: PageEntity) {
        deletePagesWithSnapshot(listOf(page))
    }

    suspend fun deletePages(pages: List<PageEntity>) {
        deletePagesWithSnapshot(pages)
    }

    suspend fun deletePagesWithSnapshot(pages: List<PageEntity>): DeletedPagesSnapshot = withContext(Dispatchers.IO) {
        if (pages.isEmpty()) {
            return@withContext DeletedPagesSnapshot(journalId = "", deletedPages = emptyList())
        }
        inTransaction {
            val journalId = pages.first().journalId
            val targetPages = pages.filter { it.journalId == journalId }
            val targetIds = targetPages.map { it.id }.toSet()
            val existingPages = dao.getPagesForJournalOnce(journalId)
            val existingById = existingPages.associateBy { it.id }
            val snapshots = targetIds
                .mapNotNull { id -> existingById[id] }
                .ifEmpty { targetPages }
                .sortedBy { it.pageIndex }

            if (snapshots.isEmpty()) {
                return@inTransaction DeletedPagesSnapshot(journalId = journalId, deletedPages = emptyList())
            }

            val deletedIds = snapshots.map { it.id }
            val deletedIdSet = deletedIds.toSet()
            deletePageIdsChunked(deletedIds)

            val remaining = existingPages.filterNot { it.id in deletedIdSet }
            val replacementPageId = if (remaining.isEmpty()) {
                createPageInTx(journalId).id
            } else {
                reindexChangedPages(remaining)
                null
            }
            DeletedPagesSnapshot(
                journalId = journalId,
                deletedPages = snapshots,
                autoCreatedReplacementPageId = replacementPageId
            )
        }
    }

    suspend fun restoreDeletedPages(snapshot: DeletedPagesSnapshot) = withContext(Dispatchers.IO) {
        if (snapshot.deletedPages.isEmpty() || snapshot.journalId.isBlank()) return@withContext
        inTransaction {
            val journal = dao.getJournalById(snapshot.journalId) ?: return@inTransaction
            val currentPages = dao.getPagesForJournalOnce(snapshot.journalId).toMutableList()

            snapshot.autoCreatedReplacementPageId?.let { replacementId ->
                val replacement = currentPages.firstOrNull { it.id == replacementId }
                if (replacement != null) {
                    val content = parsePageContent(replacement.contentJson)
                    val isUntouchedBlank = content.strokes.isEmpty() && content.photos.isEmpty() && content.notes.isEmpty()
                    if (isUntouchedBlank) {
                        dao.deletePageById(replacementId)
                        currentPages.removeAll { it.id == replacementId }
                    }
                }
            }

            val existingIds = currentPages.map { it.id }.toSet()
            val pagesToRestore = snapshot.deletedPages
                .filterNot { it.id in existingIds }
                .sortedBy { it.pageIndex }

            if (pagesToRestore.isEmpty()) return@inTransaction

            val restoreIds = pagesToRestore.map { it.id }.toSet()
            pagesToRestore.forEach { restored ->
                val insertAt = restored.pageIndex.coerceIn(0, currentPages.size)
                currentPages.add(insertAt, restored)
            }

            val toInsert = mutableListOf<PageEntity>()
            val indexUpdates = mutableListOf<Pair<String, Int>>()
            currentPages.forEachIndexed { idx, page ->
                if (page.id in restoreIds) {
                    toInsert.add(page.copy(pageIndex = idx))
                } else if (page.pageIndex != idx) {
                    indexUpdates.add(page.id to idx)
                }
            }

            if (toInsert.isNotEmpty()) {
                dao.insertPages(toInsert)
            }
            indexUpdates.forEach { (id, newIndex) ->
                dao.updatePageIndex(id, newIndex)
            }
            dao.updateJournal(journal.copy(updatedAt = System.currentTimeMillis()))
        }
    }

    suspend fun reorderPages(journalId: String, orderedPageIds: List<String>) = withContext(Dispatchers.IO) {
        inTransaction {
            val existing = dao.getPagesForJournalOnce(journalId).associateBy { it.id }
            val orderedPages = orderedPageIds.mapNotNull { existing[it] }
            reindexChangedPages(orderedPages)
        }
    }

    internal data class PageMoveResult(
        val movedPageIds: List<String>,
        val sourceJournalIds: Set<String>,
        val targetJournalId: String,
        val firstTargetPageIndex: Int,
        val sourceRemainingCounts: Map<String, Int>
    )

    suspend fun movePageToJournal(pageId: String, targetJournalId: String): Boolean = withContext(Dispatchers.IO) {
        val page = dao.getPageById(pageId) ?: return@withContext false
        movePagesToJournalInternal(listOf(page), targetJournalId) != null
    }

    suspend fun movePageToJournal(page: PageEntity, targetJournalId: String) {
        movePagesToJournal(listOf(page), targetJournalId)
    }

    suspend fun movePagesToJournal(pages: List<PageEntity>, targetJournalId: String) {
        withContext(Dispatchers.IO) {
            movePagesToJournalInternal(pages, targetJournalId)
        }
    }

    internal suspend fun movePagesToJournalInternal(
        pages: List<PageEntity>,
        targetJournalId: String
    ): PageMoveResult? {
        val candidates = pages.filter { it.journalId != targetJournalId }
        if (candidates.isEmpty()) return null
        val result = inTransaction {
            val targetJournal = dao.getJournalById(targetJournalId)?.takeIf { it.deletedAt == null }
                ?: return@inTransaction null
            val groupedBySource = candidates.groupBy { it.journalId }
            val orderedToMove = mutableListOf<PageEntity>()
            val remainingBySource = linkedMapOf<String, List<PageEntity>>()

            groupedBySource.forEach { (sourceJournalId, sourceCandidates) ->
                val sourcePages = dao.getPagesForJournalOnce(sourceJournalId)
                val moveIds = sourceCandidates.map { it.id }.toSet()
                val movingFromSource = sourcePages.filter { it.id in moveIds }
                if (movingFromSource.isNotEmpty()) {
                    orderedToMove.addAll(movingFromSource)
                    remainingBySource[sourceJournalId] = sourcePages.filterNot { it.id in moveIds }
                }
            }

            if (orderedToMove.isEmpty()) return@inTransaction null

            val targetPages = dao.getPagesForJournalOnce(targetJournalId)
            reindexChangedPages(targetPages)
            val firstTargetIndex = targetPages.size
            var nextTargetIndex = firstTargetIndex
            val now = clock()

            orderedToMove.forEach { page ->
                dao.movePageColumns(
                    pageId = page.id,
                    targetJournalId = targetJournalId,
                    pageIndex = nextTargetIndex++,
                    updatedAt = now
                )
            }

            val sourceRemainingCounts = linkedMapOf<String, Int>()
            remainingBySource.forEach { (sourceJournalId, remaining) ->
                if (remaining.isEmpty()) {
                    createPageInTx(sourceJournalId)
                    sourceRemainingCounts[sourceJournalId] = 1
                } else {
                    reindexChangedPages(remaining)
                    sourceRemainingCounts[sourceJournalId] = remaining.size
                    dao.getJournalById(sourceJournalId)?.let { srcJournal ->
                        dao.updateJournal(srcJournal.copy(updatedAt = now))
                    }
                }
            }

            dao.updateJournal(targetJournal.copy(updatedAt = now))
            PageMoveResult(
                movedPageIds = orderedToMove.map { it.id },
                sourceJournalIds = remainingBySource.keys.toSet(),
                targetJournalId = targetJournalId,
                firstTargetPageIndex = firstTargetIndex,
                sourceRemainingCounts = sourceRemainingCounts
            )
        } ?: return null

        val rememberedIndices = preferences.getJournalLastPageIndices()
        result.sourceRemainingCounts.forEach { (sourceJournalId, remainingCount) ->
            val prevIdx = rememberedIndices[sourceJournalId]
            if (prevIdx != null) {
                val clamped = prevIdx.coerceIn(0, (remainingCount - 1).coerceAtLeast(0))
                if (clamped != prevIdx) {
                    preferences.saveJournalLastPageIndex(sourceJournalId, clamped)
                }
            }
        }
        preferences.saveJournalLastPageIndex(result.targetJournalId, result.firstTargetPageIndex)
        val (_, lastPageId) = preferences.getLastLocation()
        if (lastPageId in result.movedPageIds) {
            preferences.saveLastLocation(result.targetJournalId, lastPageId)
        }
        return result
    }

    private class PageWriteState {
        val mutex = Mutex()
        val latestSequence = AtomicLong(0L)
    }

    private val pageWriteStates = ConcurrentHashMap<String, PageWriteState>()

    internal var pageSavePreLockHookForTest: (suspend (pageId: String, sequence: Long) -> Unit)? = null
    internal var pageSavePostSerializeHookForTest: (suspend (pageId: String, sequence: Long) -> Unit)? = null

    private fun pageWriteStateFor(pageId: String): PageWriteState {
        return pageWriteStates.computeIfAbsent(pageId) { PageWriteState() }
    }

    suspend fun savePageContent(pageId: String, content: PageContent) {
        val state = pageWriteStateFor(pageId)
        val sequence = state.latestSequence.incrementAndGet()
        withContext(Dispatchers.IO) {
            pageSavePreLockHookForTest?.invoke(pageId, sequence)
            if (sequence < state.latestSequence.get()) {
                return@withContext
            }
            state.mutex.withLock {
                if (sequence < state.latestSequence.get()) {
                    return@withLock
                }
                val json = serializePageContent(content)
                pageSavePostSerializeHookForTest?.invoke(pageId, sequence)
                if (sequence < state.latestSequence.get()) {
                    return@withLock
                }
                dao.updatePageContent(pageId, json, System.currentTimeMillis())
            }
        }
    }

    suspend fun setPageTemplate(pageId: String, template: PaperTemplate, applyToJournalId: String? = null) =
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            if (applyToJournalId != null) {
                dao.updateJournalPagesTemplate(applyToJournalId, template.name, now)
                dao.getJournalById(applyToJournalId)?.let {
                    dao.updateJournal(it.copy(defaultTemplate = template.name, updatedAt = now))
                }
            } else {
                dao.updatePageTemplate(pageId, template.name, now)
            }
        }

    suspend fun setPageGrain(pageId: String, enabled: Boolean) = withContext(Dispatchers.IO) {
        dao.updatePageGrain(pageId, enabled, System.currentTimeMillis())
    }

    /**
     * Copies a user-picked photo (from zero-permission Android Photo Picker) into app-private storage
     * so covers and collage items remain readable forever offline.
     */
    suspend fun importPickedImage(uri: Uri, folderName: String): Pair<String, Float>? =
        withContext(Dispatchers.IO) {
            runCatching {
                val dir = File(context.filesDir, folderName).apply { mkdirs() }
                val dest = File(dir, "img_${UUID.randomUUID()}.jpg")
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(dest).use { output -> input.copyTo(output) }
                } ?: return@withContext null

                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(dest.absolutePath, opts)
                val orientation = runCatching {
                    ExifInterface(dest.absolutePath).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL
                    )
                }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
                val swapDimensions = when (orientation) {
                    ExifInterface.ORIENTATION_ROTATE_90,
                    ExifInterface.ORIENTATION_ROTATE_270,
                    ExifInterface.ORIENTATION_TRANSPOSE,
                    ExifInterface.ORIENTATION_TRANSVERSE -> true
                    else -> false
                }
                val effectiveWidth = if (swapDimensions) opts.outHeight else opts.outWidth
                val effectiveHeight = if (swapDimensions) opts.outWidth else opts.outHeight
                val aspect = if (effectiveWidth > 0 && effectiveHeight > 0) {
                    effectiveWidth.toFloat() / effectiveHeight.toFloat()
                } else {
                    1f
                }
                dest.absolutePath to aspect
            }.getOrNull()
        }

    /**
     * Rasterizes a hand-drawn page offscreen and saves it into app-private `covers` storage
     * so it can be used directly as a CUSTOM_PHOTO journal cover (backup-compatible).
     */
    suspend fun renderPageAsCoverFile(
        page: PageEntity,
        width: Int = 512,
        height: Int = 700
    ): File? = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(context.filesDir, "covers").apply { mkdirs() }
            val dest = File(dir, "page_cover_${UUID.randomUUID()}.jpg")
            val content = parsePageContent(page.contentJson)
            val template = PaperTemplate.entries.firstOrNull { it.name == page.paperTemplate }
                ?: PaperTemplate.PURE_WHITE
            val bmp = ExportEngine.renderPageToBitmap(
                context = context,
                content = content,
                template = template,
                grainEnabled = page.paperGrainEnabled,
                transparentBackground = false,
                width = width,
                height = height
            )
            try {
                FileOutputStream(dest).use { out ->
                    bmp.compress(Bitmap.CompressFormat.JPEG, 92, out)
                }
            } finally {
                if (!bmp.isRecycled) bmp.recycle()
            }
            dest
        }.getOrNull()
    }

    /**
     * Rasterizes [page] into the app-private `covers` folder and updates [journal] to use it
     * as a `CUSTOM_PHOTO` cover. Returns the saved file path on success.
     */
    suspend fun setPageAsJournalCover(journal: JournalEntity, page: PageEntity): String? =
        withContext(Dispatchers.IO) {
            val file = renderPageAsCoverFile(page) ?: return@withContext null
            updateJournalMeta(
                journal = journal,
                newTitle = journal.title,
                newCoverType = "CUSTOM_PHOTO",
                newCoverValue = file.absolutePath
            )
            file.absolutePath
        }

    private val mediaCleanupMutex = Mutex()
    internal var protectedMediaPathsProvider: () -> Set<String> = { emptySet() }

    private fun extractCanonicalMediaFileName(rawPath: String, expectedDirName: String): String? {
        val trimmed = rawPath.trim()
        if (trimmed.isEmpty()) return null
        val normalized = trimmed.replace('\\', '/').removePrefix("./")
        val file = File(normalized)
        val candidateName = if (file.isAbsolute) {
            val canonical = runCatching { file.canonicalFile }.getOrElse { return null }
            val expectedDir = runCatching { File(context.filesDir, expectedDirName).canonicalFile }
                .getOrElse { return null }
            if (canonical.parentFile == expectedDir || canonical.parentFile?.name == expectedDirName) {
                canonical.name
            } else {
                null
            }
        } else {
            val prefix = "$expectedDirName/"
            when {
                normalized.startsWith(prefix) -> {
                    val remainder = normalized.removePrefix(prefix)
                    if ('/' !in remainder) remainder else null
                }
                '/' !in normalized -> normalized
                else -> null
            }
        }
        return candidateName?.takeIf { it.isNotBlank() && it != "." && it != ".." }
    }

    /**
     * Collects canonical filenames under `covers/` and `collage/` that are still referenced by
     * any journal (including soft-deleted journals in Recycle Bin) or any existing page.
     */
    internal fun collectReferencedMediaFiles(
        journals: List<JournalEntity>,
        pages: List<PageEntity>
    ): ReferencedMediaFiles {
        val referencedCovers = linkedSetOf<String>()
        journals.forEach { journal ->
            if (journal.coverType == "CUSTOM_PHOTO") {
                extractCanonicalMediaFileName(journal.coverValue, "covers")
                    ?.let { referencedCovers.add(it) }
            }
        }

        val referencedCollages = linkedSetOf<String>()
        pages.forEach { page ->
            val content = parsePageContent(page.contentJson)
            content.photos.forEach { photo ->
                extractCanonicalMediaFileName(photo.filePath, "collage")
                    ?.let { referencedCollages.add(it) }
            }
        }

        return ReferencedMediaFiles(
            coverFileNames = referencedCovers,
            collageFileNames = referencedCollages
        )
    }

    /**
     * Safely deletes orphaned files under `filesDir/covers`, `filesDir/collage`, and
     * `cacheDir/camera` that are no longer referenced by any DB journal (including Recycle Bin)
     * or page, are not in [protectedPaths] (such as an active page-delete undo window), and whose
     * `lastModified` is older than [graceWindowMs] so freshly imported in-flight files are never removed.
     */
    suspend fun pruneOrphanedMediaFiles(
        graceWindowMs: Long = orphanMediaGraceWindowMs,
        protectedPaths: Set<String> = emptySet()
    ): Int = withContext(Dispatchers.IO) {
        mediaCleanupMutex.withLock {
            runCatching {
                val journals = dao.getAllJournalsOnce()
                val pages = dao.getAllPagesOnce()
                val referenced = collectReferencedMediaFiles(journals, pages)
                val allProtectedPaths = buildSet {
                    addAll(protectedPaths)
                    addAll(protectedMediaPathsProvider())
                }
                val protectedCoverNames = allProtectedPaths
                    .mapNotNull { extractCanonicalMediaFileName(it, "covers") }
                    .toSet()
                val protectedCollageNames = allProtectedPaths
                    .mapNotNull { extractCanonicalMediaFileName(it, "collage") }
                    .toSet()
                val canonicalProtectedPaths = allProtectedPaths
                    .mapNotNull { raw ->
                        val trimmed = raw.trim()
                        if (trimmed.isEmpty()) null
                        else runCatching { File(trimmed).canonicalFile.absolutePath }.getOrNull()
                    }
                    .toSet()
                val cutoffMillis = clock() - graceWindowMs.coerceAtLeast(0L)

                var deletedCount = 0
                listOf(
                    "covers" to (referenced.coverFileNames + protectedCoverNames),
                    "collage" to (referenced.collageFileNames + protectedCollageNames)
                ).forEach { (dirName, referencedNames) ->
                    val dir = File(context.filesDir, dirName)
                    if (!dir.isDirectory) return@forEach
                    val canonicalDir = dir.canonicalFile
                    dir.listFiles()?.forEach { file ->
                        if (!file.isFile) return@forEach
                        val canonicalFile = runCatching { file.canonicalFile }.getOrNull() ?: return@forEach
                        if (canonicalFile.parentFile != canonicalDir) return@forEach
                        if (canonicalFile.name in referencedNames) return@forEach
                        if (canonicalFile.absolutePath in canonicalProtectedPaths) return@forEach
                        val lastModified = canonicalFile.lastModified()
                        if (lastModified in 1L until cutoffMillis) {
                            if (runCatching { canonicalFile.delete() }.getOrDefault(false)) {
                                deletedCount++
                            }
                        }
                    }
                }

                val cameraCacheDir = File(context.cacheDir, "camera")
                if (cameraCacheDir.isDirectory) {
                    val canonicalCameraDir = cameraCacheDir.canonicalFile
                    cameraCacheDir.listFiles()?.forEach { file ->
                        if (!file.isFile) return@forEach
                        val canonicalFile = runCatching { file.canonicalFile }.getOrNull() ?: return@forEach
                        if (canonicalFile.parentFile != canonicalCameraDir) return@forEach
                        if (canonicalFile.absolutePath in canonicalProtectedPaths) return@forEach
                        val lastModified = canonicalFile.lastModified()
                        if (lastModified in 1L until cutoffMillis) {
                            if (runCatching { canonicalFile.delete() }.getOrDefault(false)) {
                                deletedCount++
                            }
                        }
                    }
                }
                deletedCount
            }.getOrDefault(0)
        }
    }

    /**
     * Builds a self-contained `.inkpaper` ZIP backup archive containing all journals, pages,
     * and only the custom covers and collage photos still referenced in the database.
     */
    suspend fun exportBackupToStream(outputStream: OutputStream): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val journals = dao.getAllJournalsOnce()
            val pages = dao.getAllPagesOnce()
            val referencedMedia = collectReferencedMediaFiles(journals, pages)
            val payload = InkPaperBackupPayload(
                exportedAt = clock(),
                journals = journals.map {
                    BackupJournalDto(
                        id = it.id,
                        title = it.title,
                        coverType = it.coverType,
                        coverValue = it.coverValue,
                        defaultTemplate = it.defaultTemplate,
                        sortOrder = it.sortOrder,
                        createdAt = it.createdAt,
                        updatedAt = it.updatedAt,
                        deletedAt = it.deletedAt
                    )
                },
                pages = pages.map {
                    BackupPageDto(
                        id = it.id,
                        journalId = it.journalId,
                        pageIndex = it.pageIndex,
                        title = it.title,
                        paperTemplate = it.paperTemplate,
                        paperGrainEnabled = it.paperGrainEnabled,
                        contentJson = it.contentJson,
                        updatedAt = it.updatedAt
                    )
                }
            )
            val jsonBytes = backupAdapter.toJson(payload).toByteArray(Charsets.UTF_8)

            ZipOutputStream(BufferedOutputStream(outputStream)).use { zos ->
                zos.putNextEntry(ZipEntry("library.json"))
                zos.write(jsonBytes)
                zos.closeEntry()

                listOf(
                    "covers" to referencedMedia.coverFileNames,
                    "collage" to referencedMedia.collageFileNames
                ).forEach { (dirName, referencedNames) ->
                    val dir = File(context.filesDir, dirName)
                    if (!dir.isDirectory || referencedNames.isEmpty()) return@forEach
                    val canonicalDir = dir.canonicalFile
                    referencedNames.sorted().forEach { fileName ->
                        val file = File(canonicalDir, fileName).canonicalFile
                        if (file.parentFile == canonicalDir && file.isFile) {
                            zos.putNextEntry(ZipEntry("assets/$dirName/${file.name}"))
                            FileInputStream(file).use { fis -> fis.copyTo(zos) }
                            zos.closeEntry()
                        }
                    }
                }
            }
            journals.size
        }
    }

    /**
     * Phase 1 of safe restore: extracts the `.inkpaper` ZIP archive into an isolated directory under
     * `cacheDir` with strict canonical-path traversal validation, parses `library.json`, and
     * computes a conflict summary against local journals and pages without modifying DB or filesDir.
     */
    suspend fun stageBackupForRestore(
        inputStream: InputStream,
        sourceLabel: String = "本地备份",
        remoteTargetUrl: String? = null,
        remoteSyncToken: String? = null
    ): Result<StagedBackupRestore> = withContext(Dispatchers.IO) {
        val stagingDir = File(context.cacheDir, "$RESTORE_STAGE_PREFIX${UUID.randomUUID()}")
        try {
            if (!stagingDir.mkdirs() && !stagingDir.isDirectory) {
                error("无法创建备份暂存目录")
            }
            val canonicalStageRoot = stagingDir.canonicalFile
            val stageRootPrefix = canonicalStageRoot.path + File.separator

            var jsonString: String? = null
            val stagedAssetsByRelPath = linkedMapOf<String, File>()

            ZipInputStream(BufferedInputStream(inputStream)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    coroutineContext.ensureActive()
                    val name = entry.name
                    when {
                        name == "library.json" -> {
                            jsonString = zis.readBytes().toString(Charsets.UTF_8)
                        }
                        name.startsWith("assets/") && !entry.isDirectory -> {
                            val rel = name.removePrefix("assets/").replace('\\', '/')
                            if (rel.isBlank() || rel.startsWith("/") || rel.startsWith("\\")) {
                                throw SecurityException("备份文件包含非法资源路径")
                            }
                            val targetFile = File(canonicalStageRoot, rel).canonicalFile
                            if (!targetFile.path.startsWith(stageRootPrefix)) {
                                throw SecurityException("检测到路径遍历风险，已阻止解压")
                            }
                            targetFile.parentFile?.mkdirs()
                            FileOutputStream(targetFile).use { fos -> zis.copyTo(fos) }
                            stagedAssetsByRelPath[rel] = targetFile
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }

            coroutineContext.ensureActive()
            val raw = jsonString ?: error("备份文件损坏：未找到 library.json")
            val payload = backupAdapter.fromJson(raw) ?: error("备份数据解析失败")

            val localJournalsById = dao.getAllJournalsOnce().associateBy { it.id }
            val localPagesById = dao.getAllPagesOnce().associateBy { it.id }

            var conflictJournals = 0
            var localNewerJournals = 0
            payload.journals.forEach { dto ->
                val local = localJournalsById[dto.id]
                if (local != null) {
                    conflictJournals++
                    if (local.updatedAt > dto.updatedAt) {
                        localNewerJournals++
                    }
                }
            }

            var conflictPages = 0
            var localNewerPages = 0
            payload.pages.forEach { dto ->
                val local = localPagesById[dto.id]
                if (local != null) {
                    conflictPages++
                    if (local.updatedAt > dto.updatedAt) {
                        localNewerPages++
                    }
                }
            }

            Result.success(
                StagedBackupRestore(
                    stagingDir = stagingDir,
                    payload = payload,
                    stagedAssetsByRelPath = stagedAssetsByRelPath,
                    summary = BackupRestoreSummary(
                        journalCount = payload.journals.size,
                        pageCount = payload.pages.size,
                        conflictJournalCount = conflictJournals,
                        conflictPageCount = conflictPages,
                        localNewerJournalCount = localNewerJournals,
                        localNewerPageCount = localNewerPages,
                        exportedAt = payload.exportedAt
                    ),
                    sourceLabel = sourceLabel,
                    remoteTargetUrl = remoteTargetUrl,
                    remoteSyncToken = remoteSyncToken
                )
            )
        } catch (ce: CancellationException) {
            stagingDir.deleteRecursively()
            throw ce
        } catch (t: Throwable) {
            stagingDir.deleteRecursively()
            Result.failure(t)
        }
    }

    /**
     * Discards a staged restore and deletes its temporary directory without writing to DB or filesDir.
     */
    fun discardStagedBackup(staged: StagedBackupRestore) {
        staged.stagingDir.deleteRecursively()
    }

    /**
     * Phase 2 of safe restore: applies a previously staged backup inside a Room transaction using
     * the chosen conflict strategy, migrates referenced asset files atomically after DB validation,
     * and always cleans up the staging directory in `finally`.
     */
    suspend fun applyStagedBackup(
        staged: StagedBackupRestore,
        strategy: RestoreConflictStrategy = RestoreConflictStrategy.KEEP_NEWER
    ): Result<Int> = withContext(Dispatchers.IO) {
        try {
            if (!staged.stagingDir.exists()) {
                error("恢复暂存文件已失效，请重新选择备份")
            }
            val canonicalFilesRoot = context.filesDir.canonicalFile
            val filesRootPrefix = canonicalFilesRoot.path + File.separator

            val destByRelPath = linkedMapOf<String, File>()
            val destPathByFileName = linkedMapOf<String, String>()
            val relPathByFileName = linkedMapOf<String, String>()

            staged.stagedAssetsByRelPath.forEach { (rel, stagedFile) ->
                val normalizedRel = rel.replace('\\', '/')
                if (normalizedRel.isBlank() || normalizedRel.startsWith("/")) {
                    throw SecurityException("非法资源路径")
                }
                val destFile = File(canonicalFilesRoot, normalizedRel).canonicalFile
                if (!destFile.path.startsWith(filesRootPrefix)) {
                    throw SecurityException("检测到目标目录路径遍历风险")
                }
                destByRelPath[normalizedRel] = destFile
                destPathByFileName[stagedFile.name] = destFile.absolutePath
                relPathByFileName[stagedFile.name] = normalizedRel
            }

            val appliedCount = inTransaction {
                val localJournalsById = dao.getAllJournalsOnce().associateBy { it.id }
                val localPagesById = dao.getAllPagesOnce().associateBy { it.id }

                val selectedJournalDtos = staged.payload.journals.filter { dto ->
                    when (strategy) {
                        RestoreConflictStrategy.OVERWRITE_ALL -> true
                        RestoreConflictStrategy.KEEP_NEWER -> {
                            val local = localJournalsById[dto.id]
                            local == null || dto.updatedAt > local.updatedAt
                        }
                    }
                }
                val selectedPageDtos = staged.payload.pages.filter { dto ->
                    when (strategy) {
                        RestoreConflictStrategy.OVERWRITE_ALL -> true
                        RestoreConflictStrategy.KEEP_NEWER -> {
                            val local = localPagesById[dto.id]
                            local == null || dto.updatedAt > local.updatedAt
                        }
                    }
                }

                val referencedRelPaths = linkedSetOf<String>()

                val journalsToUpsert = selectedJournalDtos.map { dto ->
                    val resolvedCover = if (dto.coverType == "CUSTOM_PHOTO") {
                        val fileName = File(dto.coverValue).name
                        relPathByFileName[fileName]?.let { referencedRelPaths.add(it) }
                        destPathByFileName[fileName] ?: dto.coverValue
                    } else {
                        dto.coverValue
                    }
                    JournalEntity(
                        id = dto.id,
                        title = dto.title,
                        coverType = dto.coverType,
                        coverValue = resolvedCover,
                        defaultTemplate = dto.defaultTemplate,
                        sortOrder = dto.sortOrder,
                        createdAt = dto.createdAt,
                        updatedAt = dto.updatedAt,
                        deletedAt = dto.deletedAt
                    )
                }

                val pagesToUpsert = selectedPageDtos.map { dto ->
                    val parsed = parsePageContent(dto.contentJson)
                    val updatedPhotos = parsed.photos.map { photo ->
                        val fName = File(photo.filePath).name
                        relPathByFileName[fName]?.let { referencedRelPaths.add(it) }
                        photo.copy(filePath = destPathByFileName[fName] ?: photo.filePath)
                    }
                    PageEntity(
                        id = dto.id,
                        journalId = dto.journalId,
                        pageIndex = dto.pageIndex,
                        title = dto.title,
                        paperTemplate = dto.paperTemplate,
                        paperGrainEnabled = dto.paperGrainEnabled,
                        contentJson = serializePageContent(parsed.copy(photos = updatedPhotos)),
                        updatedAt = dto.updatedAt
                    )
                }

                if (journalsToUpsert.isNotEmpty()) {
                    dao.upsertJournals(journalsToUpsert)
                }
                if (pagesToUpsert.isNotEmpty()) {
                    dao.upsertPages(pagesToUpsert)
                }

                val relPathsToCopy = if (strategy == RestoreConflictStrategy.OVERWRITE_ALL) {
                    staged.stagedAssetsByRelPath.keys
                } else {
                    referencedRelPaths
                }

                relPathsToCopy.forEach { rel ->
                    val stagedFile = staged.stagedAssetsByRelPath[rel] ?: return@forEach
                    val destFile = destByRelPath[rel] ?: return@forEach
                    if (stagedFile.exists()) {
                        destFile.parentFile?.mkdirs()
                        stagedFile.copyTo(destFile, overwrite = true)
                    }
                }

                journalsToUpsert.size
            }

            pruneOrphanedMediaFiles()
            Result.success(appliedCount)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            staged.stagingDir.deleteRecursively()
        }
    }

    /**
     * Convenience wrapper that stages and applies a `.inkpaper` ZIP backup archive transactionally.
     * Defaults to OVERWRITE_ALL for direct legacy callers; interactive restore flows use
     * [stageBackupForRestore] + [applyStagedBackup] with [RestoreConflictStrategy.KEEP_NEWER] default.
     */
    suspend fun importBackupFromStream(
        inputStream: InputStream,
        strategy: RestoreConflictStrategy = RestoreConflictStrategy.OVERWRITE_ALL
    ): Result<Int> {
        val stagedResult = stageBackupForRestore(inputStream)
        val staged = stagedResult.getOrElse { return Result.failure(it) }
        return applyStagedBackup(staged, strategy)
    }

    private fun resolveWebDavTargetUrl(url: String): String {
        val cleanUrl = url.trim().trimEnd('/')
        require(cleanUrl.startsWith("http://") || cleanUrl.startsWith("https://")) {
            "请输入有效的 WebDAV 地址（需包含 https://）"
        }
        return if (cleanUrl.endsWith(".inkpaper")) cleanUrl else "$cleanUrl/InkPaper_Backup.inkpaper"
    }

    private fun buildWebDavRequestBuilder(
        targetUrl: String,
        username: String,
        password: String
    ): Request.Builder {
        val builder = Request.Builder().url(targetUrl)
        if (username.isNotBlank()) {
            builder.header("Authorization", Credentials.basic(username, password))
        }
        return builder
    }

    private fun extractRemoteSyncToken(etag: String?, lastModified: String?): String? {
        return etag?.trim()?.takeIf { it.isNotEmpty() }
            ?: lastModified?.trim()?.takeIf { it.isNotEmpty() }
    }

    /**
     * Verifies WebDAV reachability and authentication without writing or overwriting remote data.
     */
    suspend fun testWebDavConnection(
        url: String,
        username: String,
        password: String,
        onCallCreated: (Call) -> Unit = {}
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val targetUrl = resolveWebDavTargetUrl(url)
            val request = buildWebDavRequestBuilder(targetUrl, username, password).head().build()
            val call = httpClient.newCall(request)
            onCallCreated(call)
            call.execute().use { response ->
                when {
                    response.isSuccessful || response.code == 404 -> Result.success(Unit)
                    response.code == 401 || response.code == 403 -> {
                        error("WebDAV 认证失败，请检查账号或应用密码 (HTTP ${response.code})")
                    }
                    else -> error("WebDAV 连接失败 (HTTP ${response.code})")
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(
                IllegalStateException(
                    sanitizeSensitiveText(t.message, password).ifBlank { "WebDAV 连接测试失败" }
                )
            )
        }
    }

    /**
     * Real WebDAV upload of `.inkpaper` backup package via OkHttp PUT (for Jianguoyun / NAS),
     * guarded by a pre-upload `HEAD` ETag / Last-Modified check and guaranteed `finally` temp cleanup.
     */
    suspend fun uploadBackupToWebDav(
        url: String,
        username: String,
        password: String,
        forceOverwrite: Boolean = false,
        onStageChanged: (String) -> Unit = {},
        onCallCreated: (Call) -> Unit = {}
    ): Result<WebDavUploadOutcome> = withContext(Dispatchers.IO) {
        val tempFile = File(context.cacheDir, WEBDAV_UPLOAD_TEMP_FILE_NAME)
        try {
            val targetUrl = resolveWebDavTargetUrl(url)

            if (!forceOverwrite) {
                onStageChanged("正在检查远端状态")
                val headReq = buildWebDavRequestBuilder(targetUrl, username, password).head().build()
                val headCall = httpClient.newCall(headReq)
                onCallCreated(headCall)
                headCall.execute().use { headResp ->
                    when {
                        headResp.isSuccessful -> {
                            val remoteToken = extractRemoteSyncToken(
                                headResp.header("ETag"),
                                headResp.header("Last-Modified")
                            )
                            val localToken = preferences.getLastWebDavSyncToken(targetUrl)
                            if (remoteToken != null && remoteToken != localToken) {
                                return@withContext Result.success(
                                    WebDavUploadOutcome.RemoteConflict(
                                        targetUrl = targetUrl,
                                        localSyncToken = localToken,
                                        remoteSyncToken = remoteToken
                                    )
                                )
                            }
                        }
                        headResp.code == 404 -> {
                            // Remote backup does not exist yet; safe to upload directly.
                        }
                        headResp.code == 401 || headResp.code == 403 -> {
                            error("WebDAV 认证失败，请检查账号或应用密码 (HTTP ${headResp.code})")
                        }
                        else -> {
                            error("WebDAV 检查远端状态失败 (HTTP ${headResp.code})")
                        }
                    }
                }
            }

            coroutineContext.ensureActive()
            onStageChanged("正在打包")
            FileOutputStream(tempFile).use { exportBackupToStream(it).getOrThrow() }

            coroutineContext.ensureActive()
            onStageChanged("正在上传")
            val putReq = buildWebDavRequestBuilder(targetUrl, username, password)
                .put(tempFile.asRequestBody("application/octet-stream".toMediaType()))
                .build()
            val putCall = httpClient.newCall(putReq)
            onCallCreated(putCall)
            val newSyncToken = putCall.execute().use { response ->
                if (!response.isSuccessful) {
                    error("WebDAV 上传失败 (HTTP ${response.code})")
                }
                extractRemoteSyncToken(
                    response.header("ETag"),
                    response.header("Last-Modified")
                )
            } ?: runCatching {
                val followUpHead = httpClient.newCall(
                    buildWebDavRequestBuilder(targetUrl, username, password).head().build()
                )
                onCallCreated(followUpHead)
                followUpHead.execute().use { resp ->
                    if (resp.isSuccessful) {
                        extractRemoteSyncToken(resp.header("ETag"), resp.header("Last-Modified"))
                    } else null
                }
            }.getOrNull()

            Result.success(
                WebDavUploadOutcome.Success(
                    message = "已同步至 WebDAV：$targetUrl",
                    targetUrl = targetUrl,
                    remoteSyncToken = newSyncToken,
                    syncedAt = System.currentTimeMillis()
                )
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(
                IllegalStateException(
                    sanitizeSensitiveText(t.message, password).ifBlank { "WebDAV 上传失败" }
                )
            )
        } finally {
            if (tempFile.exists()) {
                tempFile.delete()
            }
        }
    }

    /**
     * Downloads `.inkpaper` backup from WebDAV into an isolated staging directory for preview &
     * user confirmation before applying any local DB/filesDir changes.
     */
    suspend fun downloadBackupFromWebDavForStaging(
        url: String,
        username: String,
        password: String,
        onStageChanged: (String) -> Unit = {},
        onCallCreated: (Call) -> Unit = {}
    ): Result<StagedBackupRestore> = withContext(Dispatchers.IO) {
        try {
            val targetUrl = resolveWebDavTargetUrl(url)
            onStageChanged("正在下载")
            val req = buildWebDavRequestBuilder(targetUrl, username, password).get().build()
            val call = httpClient.newCall(req)
            onCallCreated(call)
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    if (response.code == 401 || response.code == 403) {
                        error("WebDAV 认证失败，请检查账号或应用密码 (HTTP ${response.code})")
                    }
                    error("WebDAV 下载失败 (HTTP ${response.code})")
                }
                val remoteToken = extractRemoteSyncToken(
                    response.header("ETag"),
                    response.header("Last-Modified")
                )
                val stream = response.body?.byteStream() ?: error("空响应内容")
                coroutineContext.ensureActive()
                onStageChanged("正在预检")
                stageBackupForRestore(
                    inputStream = stream,
                    sourceLabel = "WebDAV 云端备份",
                    remoteTargetUrl = targetUrl,
                    remoteSyncToken = remoteToken
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(
                IllegalStateException(
                    sanitizeSensitiveText(t.message, password).ifBlank { "WebDAV 下载失败" }
                )
            )
        }
    }

    suspend fun downloadBackupFromWebDav(
        url: String,
        username: String,
        password: String,
        strategy: RestoreConflictStrategy = RestoreConflictStrategy.KEEP_NEWER
    ): Result<Int> {
        val staged = downloadBackupFromWebDavForStaging(url, username, password)
            .getOrElse { return Result.failure(it) }
        return applyStagedBackup(staged, strategy)
    }
}
