package com.example.data.local

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import androidx.room.withTransaction
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.engine.ExportEngine
import com.squareup.moshi.JsonClass
import com.squareup.moshi.JsonReader
import com.squareup.moshi.JsonWriter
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
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import okio.buffer
import okio.sink
import okio.source
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.math.max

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
    val deletedAt: Long? = null,
    val coverCropScale: Float = 1f,
    val coverCropOffsetX: Float = 0f,
    val coverCropOffsetY: Float = 0f,
    val coverShowTitle: Boolean = false,
    val coverSpineColorArgb: Long? = null,
    val defaultPageBackgroundArgb: Long? = null,
    val defaultPaperGrainEnabled: Boolean = true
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

data class BackupApplyResult(
    val appliedJournalCount: Int,
    val appliedPageCount: Int,
    val skippedOrphanPageCount: Int = 0,
    val affectedJournalCount: Int = appliedJournalCount,
    val affectedJournalIds: Set<String> = emptySet(),
    val affectedPageIds: Set<String> = emptySet()
)

data class StagedBackupRestore(
    val stagingDir: File,
    val payload: InkPaperBackupPayload? = null,
    val stagedAssetsByRelPath: Map<String, File>,
    val summary: BackupRestoreSummary,
    val sourceLabel: String = "本地备份",
    val remoteTargetUrl: String? = null,
    val remoteSyncToken: String? = null,
    val stagedLibraryFile: File? = null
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

data class JournalTemplateSnapshot(
    val journalId: String,
    val defaultTemplate: PaperTemplate,
    val pageTemplates: Map<String, PaperTemplate>
)

data class JournalGrainSnapshot(
    val journalId: String,
    val defaultPaperGrainEnabled: Boolean,
    val pageGrains: Map<String, Boolean>
)

data class JournalBackgroundTintSnapshot(
    val journalId: String,
    val defaultPageBackgroundArgb: Long?,
    val pageBackgrounds: Map<String, Long?>
)

data class BackupRestoreLimits(
    val maxEntryCount: Int = InkPaperRepository.DEFAULT_BACKUP_MAX_ENTRY_COUNT,
    val maxLibraryJsonBytes: Long = InkPaperRepository.DEFAULT_BACKUP_MAX_LIBRARY_JSON_BYTES,
    val maxAssetFileBytes: Long = InkPaperRepository.DEFAULT_BACKUP_MAX_ASSET_FILE_BYTES,
    val maxTotalUncompressedBytes: Long = InkPaperRepository.DEFAULT_BACKUP_MAX_TOTAL_UNCOMPRESSED_BYTES
) {
    init {
        require(maxEntryCount > 0) { "maxEntryCount must be positive" }
        require(maxLibraryJsonBytes > 0L) { "maxLibraryJsonBytes must be positive" }
        require(maxAssetFileBytes > 0L) { "maxAssetFileBytes must be positive" }
        require(maxTotalUncompressedBytes > 0L) { "maxTotalUncompressedBytes must be positive" }
    }
}

class InkPaperRepository(
    private val context: Context,
    private val dao: InkPaperDao,
    val preferences: PreferencesRepository,
    private val database: InkPaperDatabase? = null,
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val parseDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val clock: () -> Long = System::currentTimeMillis,
    private val orphanMediaGraceWindowMs: Long = DEFAULT_ORPHAN_MEDIA_GRACE_WINDOW_MS,
    private val backupRestoreLimits: BackupRestoreLimits = BackupRestoreLimits()
) {
    internal data class ReferencedMediaFiles(
        val coverFileNames: Set<String>,
        val collageFileNames: Set<String>
    )

    private data class ValidatedMediaPath(
        val dirName: String,
        val fileName: String
    ) {
        val relativePath: String
            get() = "$dirName/$fileName"
    }

    companion object {
        internal const val SQLITE_DELETE_CHUNK_SIZE = 500
        internal const val SQLITE_BATCH_CASE_UPDATE_CHUNK_SIZE = 250
        internal const val ORPHAN_MEDIA_PAGE_QUERY_CHUNK_SIZE = 50
        internal const val BACKUP_PAGE_BATCH_SIZE = 32
        internal const val STAGED_LIBRARY_JSON_FILE_NAME = "library.json"
        internal const val WEBDAV_UPLOAD_TEMP_FILE_NAME = "inkpaper_webdav_upload.inkpaper"
        internal const val WEBDAV_DOWNLOAD_TEMP_PREFIX = "inkpaper_webdav_download_"
        internal const val DEFAULT_ORPHAN_MEDIA_GRACE_WINDOW_MS = 10L * 60L * 1000L
        internal const val DEFAULT_BACKUP_MAX_ENTRY_COUNT = 5_000
        internal const val DEFAULT_BACKUP_MAX_LIBRARY_JSON_BYTES = 16L * 1024L * 1024L
        internal const val DEFAULT_BACKUP_MAX_ASSET_FILE_BYTES = 25L * 1024L * 1024L
        internal const val DEFAULT_BACKUP_MAX_TOTAL_UNCOMPRESSED_BYTES = 512L * 1024L * 1024L
        internal const val COLLAGE_IMAGE_MAX_EDGE_PX = 2048
        internal const val COVER_IMAGE_MAX_EDGE_PX = 1280
        internal const val IMPORTED_IMAGE_JPEG_QUALITY = 85
        internal const val WEBDAV_CONTROL_CONNECT_TIMEOUT_SECONDS = 15L
        internal const val WEBDAV_CONTROL_IO_TIMEOUT_SECONDS = 30L
        internal const val WEBDAV_TRANSFER_CONNECT_TIMEOUT_SECONDS = 15L
        internal const val WEBDAV_TRANSFER_READ_TIMEOUT_SECONDS = 180L
        internal const val WEBDAV_TRANSFER_WRITE_TIMEOUT_SECONDS = 180L
        internal const val PROGRESS_REPORT_MIN_BYTES = 64L * 1024L
        internal const val PROGRESS_REPORT_MIN_INTERVAL_MS = 100L
        private const val BACKUP_STREAM_BUFFER_SIZE = 8 * 1024
        internal const val RESTORE_STAGE_PREFIX = "inkpaper_restore_stage_"
        private val ALLOWED_BACKUP_MEDIA_DIRS = setOf("covers", "collage")
        private val ALLOWED_BACKUP_DIR_ENTRIES = setOf("assets/", "assets/covers/", "assets/collage/")

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(WEBDAV_CONTROL_CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(WEBDAV_CONTROL_IO_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .writeTimeout(WEBDAV_CONTROL_IO_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()

        fun defaultTransferHttpClient(baseClient: OkHttpClient = defaultHttpClient()): OkHttpClient =
            baseClient.newBuilder()
                .connectTimeout(WEBDAV_TRANSFER_CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .readTimeout(WEBDAV_TRANSFER_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .writeTimeout(WEBDAV_TRANSFER_WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .build()

        internal fun isPrivateLanHost(host: String): Boolean {
            val normalized = host.trim().trimStart('[').trimEnd(']').lowercase(Locale.ROOT)
            if (normalized.isEmpty()) return false
            if (normalized == "localhost" || (normalized.endsWith(".local") && normalized.length > ".local".length)) {
                return true
            }
            if (normalized == "::1" || normalized == "0:0:0:0:0:0:0:1") {
                return true
            }
            if (normalized.contains(':') &&
                normalized.count { it == ':' } >= 2 &&
                normalized.all { it in '0'..'9' || it in 'a'..'f' || it == ':' || it == '.' }
            ) {
                val firstHextet = normalized.substringBefore(':')
                val firstValue = if (firstHextet.length in 1..4) firstHextet.toIntOrNull(16) else null
                return firstValue != null && (firstValue in 0xfc00..0xfdff || firstValue in 0xfe80..0xfebf)
            }
            val parts = normalized.split('.')
            if (parts.size == 4) {
                val octets = parts.map { part ->
                    if (part.isEmpty() || part.length > 3 || !part.all { it.isDigit() }) return false
                    val value = part.toIntOrNull() ?: return false
                    if (value !in 0..255) return false
                    value
                }
                val first = octets[0]
                val second = octets[1]
                return first == 10 ||
                    (first == 172 && second in 16..31) ||
                    (first == 192 && second == 168) ||
                    first == 127 ||
                    (first == 169 && second == 254)
            }
            return false
        }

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

        internal fun formatWebDavHttpError(code: Int, operationLabel: String): String {
            return when (code) {
                in 300..399 -> "WebDAV 服务端返回了重定向响应，已为保护凭据安全阻止自动跳转；请检查并直接填写最终的 HTTPS 或局域网目标地址 (HTTP $code)"
                401, 403 -> "WebDAV 认证失败，请检查账号或应用密码 (HTTP $code)"
                404, 409 -> "远端目录不存在，请先在网盘或 NAS 中创建该目录后重试 (HTTP $code)"
                else -> "$operationLabel (HTTP $code)"
            }
        }

        internal fun effectiveJournalTimestamp(updatedAt: Long, deletedAt: Long?): Long {
            return maxOf(updatedAt, deletedAt ?: 0L)
        }

        /**
         * Compares an incoming backup journal against an existing local journal under
         * [RestoreConflictStrategy.KEEP_NEWER] using [effectiveJournalTimestamp].
         *
         * Returns `> 0` when the incoming journal wins (should overwrite local), `< 0` when
         * the local journal wins (should be preserved), and `0` on an exact tie with identical
         * soft-delete state (no overwrite needed). When effective timestamps are equal and only
         * one side is soft-deleted, deterministically converges to the soft-deleted state.
         */
        internal fun compareJournalForKeepNewer(
            localUpdatedAt: Long,
            localDeletedAt: Long?,
            incomingUpdatedAt: Long,
            incomingDeletedAt: Long?
        ): Int {
            val localEffective = effectiveJournalTimestamp(localUpdatedAt, localDeletedAt)
            val incomingEffective = effectiveJournalTimestamp(incomingUpdatedAt, incomingDeletedAt)
            if (incomingEffective != localEffective) {
                return incomingEffective.compareTo(localEffective)
            }
            val localDeleted = localDeletedAt != null
            val incomingDeleted = incomingDeletedAt != null
            return when {
                incomingDeleted && !localDeleted -> 1
                !incomingDeleted && localDeleted -> -1
                else -> 0
            }
        }

        internal fun shouldIncomingJournalOverwriteLocal(
            local: JournalEntity?,
            incomingUpdatedAt: Long,
            incomingDeletedAt: Long?
        ): Boolean {
            if (local == null) return true
            return compareJournalForKeepNewer(
                localUpdatedAt = local.updatedAt,
                localDeletedAt = local.deletedAt,
                incomingUpdatedAt = incomingUpdatedAt,
                incomingDeletedAt = incomingDeletedAt
            ) > 0
        }
    }

    private val transferHttpClient: OkHttpClient = defaultTransferHttpClient(httpClient)
    internal var mediaFileMigrator: (File, File) -> Unit = ::defaultMigrateStagedMediaFile

    internal fun controlHttpClientForTest(): OkHttpClient = httpClient

    internal fun transferHttpClientForTest(): OkHttpClient = transferHttpClient

    private suspend fun <T> inTransaction(block: suspend () -> T): T {
        return if (database != null) {
            database.withTransaction { block() }
        } else {
            block()
        }
    }

    private suspend fun updatePageIndicesBatch(updates: List<Pair<String, Int>>) {
        if (updates.isEmpty()) return
        if (updates.size == 1) {
            val (id, idx) = updates[0]
            dao.updatePageIndex(id, idx)
            return
        }
        val db = database
        if (db == null) {
            updates.forEach { (id, idx) -> dao.updatePageIndex(id, idx) }
            return
        }
        val writableDb = db.openHelper.writableDatabase
        updates.chunked(SQLITE_BATCH_CASE_UPDATE_CHUNK_SIZE).forEach { chunk ->
            if (chunk.size == 1) {
                val (id, idx) = chunk[0]
                dao.updatePageIndex(id, idx)
            } else {
                val sql = buildString {
                    append("UPDATE pages SET pageIndex = CASE id")
                    repeat(chunk.size) { append(" WHEN ? THEN ?") }
                    append(" END WHERE id IN (")
                    repeat(chunk.size) { idx ->
                        if (idx > 0) append(',')
                        append('?')
                    }
                    append(')')
                }
                val bindArgs = Array<Any>(chunk.size * 3) { "" }
                var argIdx = 0
                chunk.forEach { (id, pageIndex) ->
                    bindArgs[argIdx++] = id
                    bindArgs[argIdx++] = pageIndex
                }
                chunk.forEach { (id, _) ->
                    bindArgs[argIdx++] = id
                }
                writableDb.execSQL(sql, bindArgs)
            }
        }
    }

    private suspend fun movePageColumnsBatch(
        moves: List<Pair<String, Int>>,
        targetJournalId: String,
        updatedAt: Long
    ) {
        if (moves.isEmpty()) return
        if (moves.size == 1) {
            val (id, idx) = moves[0]
            dao.movePageColumns(
                pageId = id,
                targetJournalId = targetJournalId,
                pageIndex = idx,
                updatedAt = updatedAt
            )
            return
        }
        val db = database
        if (db == null) {
            moves.forEach { (id, idx) ->
                dao.movePageColumns(
                    pageId = id,
                    targetJournalId = targetJournalId,
                    pageIndex = idx,
                    updatedAt = updatedAt
                )
            }
            return
        }
        val writableDb = db.openHelper.writableDatabase
        moves.chunked(SQLITE_BATCH_CASE_UPDATE_CHUNK_SIZE).forEach { chunk ->
            if (chunk.size == 1) {
                val (id, idx) = chunk[0]
                dao.movePageColumns(
                    pageId = id,
                    targetJournalId = targetJournalId,
                    pageIndex = idx,
                    updatedAt = updatedAt
                )
            } else {
                val sql = buildString {
                    append("UPDATE pages SET journalId = ?, pageIndex = CASE id")
                    repeat(chunk.size) { append(" WHEN ? THEN ?") }
                    append(" END, updatedAt = ? WHERE id IN (")
                    repeat(chunk.size) { idx ->
                        if (idx > 0) append(',')
                        append('?')
                    }
                    append(')')
                }
                val bindArgs = Array<Any>(chunk.size * 3 + 2) { "" }
                var argIdx = 0
                bindArgs[argIdx++] = targetJournalId
                chunk.forEach { (id, pageIndex) ->
                    bindArgs[argIdx++] = id
                    bindArgs[argIdx++] = pageIndex
                }
                bindArgs[argIdx++] = updatedAt
                chunk.forEach { (id, _) ->
                    bindArgs[argIdx++] = id
                }
                writableDb.execSQL(sql, bindArgs)
            }
        }
    }

    private suspend fun reindexChangedPageProjections(orderedPages: List<PageIndexProjection>) {
        val updates = ArrayList<Pair<String, Int>>()
        orderedPages.forEachIndexed { idx, page ->
            if (page.pageIndex != idx) {
                updates.add(page.id to idx)
            }
        }
        updatePageIndicesBatch(updates)
    }

    private suspend fun normalizePageIndicesForJournalsInTx(journalIds: Collection<String>) {
        if (journalIds.isEmpty()) return
        val updates = ArrayList<Pair<String, Int>>()
        for (journalId in journalIds) {
            kotlin.coroutines.coroutineContext.ensureActive()
            val orderedPages = dao.getPageNormalizationProjectionsForJournalOnce(journalId)
                .sortedWith(
                    compareBy<PageNormalizationProjection> { it.pageIndex }
                        .thenBy { it.updatedAt }
                        .thenBy { it.id }
                )
            orderedPages.forEachIndexed { targetIndex, page ->
                if (page.pageIndex != targetIndex) {
                    updates.add(page.id to targetIndex)
                }
            }
        }
        updatePageIndicesBatch(updates)
    }

    private suspend fun getPagesByIdsChunked(pageIds: List<String>): Map<String, PageEntity> {
        if (pageIds.isEmpty()) return emptyMap()
        val distinctIds = pageIds.distinct()
        val result = LinkedHashMap<String, PageEntity>(distinctIds.size)
        distinctIds.chunked(SQLITE_DELETE_CHUNK_SIZE).forEach { chunk ->
            dao.getPagesByIds(chunk).forEach { page ->
                result[page.id] = page
            }
        }
        return result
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
    private val backupJournalAdapter = moshi.adapter(BackupJournalDto::class.java)
    private val backupPageAdapter = moshi.adapter(BackupPageDto::class.java)

    val activeJournals: Flow<List<JournalEntity>> = dao.observeActiveJournals()
    val trashedJournals: Flow<List<JournalEntity>> = dao.observeTrashedJournals()
    val journalPageCounts: Flow<List<JournalPageCount>> = dao.observeJournalPageCounts()

    fun observePages(journalId: String): Flow<List<PageEntity>> =
        dao.observePagesForJournal(journalId)

    fun observePage(pageId: String): Flow<PageEntity?> =
        dao.observePage(pageId)

    private data class SearchSessionCache(
        val query: String,
        val version: Long,
        val matchedRows: List<PageSearchRow>
    )

    private val searchCacheVersion = AtomicLong(0L)

    @Volatile
    private var searchSessionCache: SearchSessionCache? = null

    fun invalidateSearchCache() {
        searchCacheVersion.incrementAndGet()
        searchSessionCache = null
    }

    suspend fun searchPagesPaged(
        query: String,
        limit: Int = 12,
        offset: Int = 0
    ): PageSearchPage {
        val trimmed = query.trim()
        if (trimmed.isEmpty() || limit <= 0 || offset < 0) return PageSearchPage()
        return withContext(Dispatchers.IO) {
            val currentVersion = searchCacheVersion.get()
            val cached = searchSessionCache
            val matchedRows = if (
                offset > 0 &&
                cached != null &&
                cached.query == trimmed &&
                cached.version == currentVersion
            ) {
                cached.matchedRows
            } else {
                val versionBeforeQuery = searchCacheVersion.get()
                val fetchedRows = dao.searchActivePageIndexMatches(trimmed)
                if (searchCacheVersion.get() == versionBeforeQuery) {
                    searchSessionCache = SearchSessionCache(
                        query = trimmed,
                        version = versionBeforeQuery,
                        matchedRows = fetchedRows
                    )
                }
                fetchedRows
            }
            val totalCount = matchedRows.size
            if (totalCount == 0 || offset >= totalCount) {
                return@withContext PageSearchPage(items = emptyList(), totalCount = totalCount)
            }
            val endIndex = (offset.toLong() + limit.toLong()).coerceAtMost(totalCount.toLong()).toInt()
            val results = ArrayList<PageSearchResult>(endIndex - offset)
            for (index in offset until endIndex) {
                val row = matchedRows[index]
                results.add(
                    PageSearchResult(
                        id = row.id,
                        journalId = row.journalId,
                        pageIndex = row.pageIndex,
                        title = row.title,
                        matchedNoteSnippet = PageNoteTextExtractor.buildSnippet(row.noteSearchText, trimmed)
                    )
                )
            }
            PageSearchPage(items = results, totalCount = totalCount)
        }
    }

    suspend fun searchPages(
        query: String,
        limit: Int = 12,
        offset: Int = 0
    ): List<PageSearchResult> {
        return searchPagesPaged(query = query, limit = limit, offset = offset).items
    }

    suspend fun ensureSeededAndPurgeTrash() = withContext(Dispatchers.IO) {
        val thirtyDaysAgo = clock() - 30L * 24L * 60L * 60L * 1000L
        dao.purgeExpiredTrash(thirtyDaysAgo)
        invalidateSearchCache()

        val totalJournals = dao.countAllJournals()
        val initialSeedCompleted = preferences.isInitialSeedCompleted()

        if (totalJournals == 0 && !initialSeedCompleted) {
            // Fresh install or cleared data: seed full bookshelf with Showcase Journal first
            val showcaseAssets = ShowcaseAssetManager.ensureExtracted(context)
            val (seedJournals, seedPages) = SeedContentFactory.createVideoShowcaseSeed(moshi, showcaseAssets)
            dao.upsertJournals(seedJournals)
            dao.upsertPages(seedPages)
            invalidateSearchCache()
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
                invalidateSearchCache()
                preferences.markShowcaseJournalSeeded()
            }
        }

        runCatching {
            pruneStaleBackupAndWebDavCacheFiles(graceWindowMs = 0L)
        }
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
        invalidateSearchCache()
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

    suspend fun getPageIdsOnce(journalId: String): List<String> = withContext(Dispatchers.IO) {
        dao.getPageIdsForJournalOnce(journalId)
    }

    suspend fun getJournalOnce(journalId: String): JournalEntity? = withContext(Dispatchers.IO) {
        dao.getJournalById(journalId)
    }

    suspend fun getPageOnce(pageId: String): PageEntity? = withContext(Dispatchers.IO) {
        dao.getPageById(pageId)
    }

    suspend fun getPageJournalProjectionsByIds(pageIds: List<String>): List<PageJournalProjection> =
        withContext(Dispatchers.IO) {
            if (pageIds.isEmpty()) return@withContext emptyList()
            val distinctIds = pageIds.filter { it.isNotBlank() }.distinct()
            if (distinctIds.isEmpty()) return@withContext emptyList()
            val fetched = ArrayList<PageJournalProjection>(distinctIds.size)
            distinctIds.chunked(SQLITE_DELETE_CHUNK_SIZE).forEach { chunk ->
                fetched.addAll(dao.getPageJournalProjectionsByIds(chunk))
            }
            val byId = fetched.associateBy { it.id }
            distinctIds.mapNotNull { byId[it] }
        }

    suspend fun createJournal(
        title: String,
        coverType: String,
        coverValue: String,
        defaultTemplate: PaperTemplate,
        coverCropScale: Float = 1f,
        coverCropOffsetX: Float = 0f,
        coverCropOffsetY: Float = 0f,
        coverShowTitle: Boolean = false,
        coverSpineColorArgb: Long? = null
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
            updatedAt = now,
            coverCropScale = com.example.engine3d.CoverBitmapFactory.sanitizeCropScale(coverCropScale),
            coverCropOffsetX = com.example.engine3d.CoverBitmapFactory.sanitizeCropOffset(coverCropOffsetX),
            coverCropOffsetY = com.example.engine3d.CoverBitmapFactory.sanitizeCropOffset(coverCropOffsetY),
            coverShowTitle = coverShowTitle,
            coverSpineColorArgb = coverSpineColorArgb
        )
        dao.upsertJournal(journal)
        val firstPage = PageEntity(
            id = "p_${UUID.randomUUID()}",
            journalId = journal.id,
            pageIndex = 0,
            title = "第 1 页",
            paperTemplate = journal.defaultTemplate,
            paperGrainEnabled = journal.defaultPaperGrainEnabled,
            contentJson = serializePageContent(PageContent(pageBackgroundArgb = journal.defaultPageBackgroundArgb)),
            noteSearchText = "",
            updatedAt = now
        )
        dao.upsertPage(firstPage)
        invalidateSearchCache()
        journal
    }

    suspend fun updateJournalMeta(
        journal: JournalEntity,
        newTitle: String,
        newCoverType: String,
        newCoverValue: String,
        newTemplate: PaperTemplate? = null,
        newCoverCropScale: Float = journal.coverCropScale,
        newCoverCropOffsetX: Float = journal.coverCropOffsetX,
        newCoverCropOffsetY: Float = journal.coverCropOffsetY,
        newCoverShowTitle: Boolean = journal.coverShowTitle,
        newCoverSpineColorArgb: Long? = journal.coverSpineColorArgb
    ) = withContext(Dispatchers.IO) {
        val now = clock()
        val replacedCustomCover = journal.coverType == "CUSTOM_PHOTO" &&
            (newCoverType != "CUSTOM_PHOTO" || newCoverValue != journal.coverValue)
        val updated = journal.copy(
            title = newTitle.ifBlank { journal.title },
            coverType = newCoverType,
            coverValue = newCoverValue,
            defaultTemplate = newTemplate?.name ?: journal.defaultTemplate,
            updatedAt = now,
            coverCropScale = com.example.engine3d.CoverBitmapFactory.sanitizeCropScale(newCoverCropScale),
            coverCropOffsetX = com.example.engine3d.CoverBitmapFactory.sanitizeCropOffset(newCoverCropOffsetX),
            coverCropOffsetY = com.example.engine3d.CoverBitmapFactory.sanitizeCropOffset(newCoverCropOffsetY),
            coverShowTitle = newCoverShowTitle,
            coverSpineColorArgb = newCoverSpineColorArgb
        )
        dao.updateJournal(updated)
        invalidateSearchCache()
        if (replacedCustomCover) {
            pruneOrphanedMediaFiles()
        }
    }

    suspend fun renameJournal(
        journal: JournalEntity,
        newTitle: String,
        maxLength: Int = 60
    ): JournalEntity? = withContext(Dispatchers.IO) {
        val sanitized = newTitle.trim().take(maxLength.coerceAtLeast(1)).trimEnd()
        if (sanitized.isEmpty() || sanitized == journal.title) {
            return@withContext null
        }
        val updated = journal.copy(
            title = sanitized,
            updatedAt = clock()
        )
        dao.updateJournal(updated)
        invalidateSearchCache()
        updated
    }

    suspend fun reorderJournals(orderedIds: List<String>) = withContext(Dispatchers.IO) {
        val current = dao.getAllJournalsOnce().associateBy { it.id }
        val updated = orderedIds.mapIndexedNotNull { idx, id ->
            current[id]?.copy(sortOrder = idx)
        }
        if (updated.isNotEmpty()) {
            dao.updateJournals(updated)
            invalidateSearchCache()
        }
    }

    suspend fun softDeleteJournal(journalId: String) = withContext(Dispatchers.IO) {
        dao.softDeleteJournal(journalId, System.currentTimeMillis())
        invalidateSearchCache()
    }

    suspend fun restoreJournal(journalId: String) = withContext(Dispatchers.IO) {
        dao.restoreJournal(journalId, System.currentTimeMillis())
        invalidateSearchCache()
    }

    suspend fun permanentlyDeleteJournal(journalId: String) = withContext(Dispatchers.IO) {
        dao.permanentlyDeleteJournal(journalId)
        invalidateSearchCache()
        pruneOrphanedMediaFiles()
    }

    suspend fun createPage(
        journalId: String,
        template: PaperTemplate? = null,
        insertAfterIndex: Int? = null
    ): PageEntity = withContext(Dispatchers.IO) {
        inTransaction {
            createPageInTx(journalId, template, insertAfterIndex)
        }.also { invalidateSearchCache() }
    }

    private suspend fun createPageInTx(
        journalId: String,
        template: PaperTemplate? = null,
        insertAfterIndex: Int? = null
    ): PageEntity {
        val now = System.currentTimeMillis()
        val journal = dao.getJournalById(journalId)
        val existingPages = dao.getPageIndexProjectionsForJournalOnce(journalId)
        val targetTemplate = template?.name ?: journal?.defaultTemplate ?: PaperTemplate.PURE_WHITE.name
        val targetGrainEnabled = journal?.defaultPaperGrainEnabled ?: true
        val targetBackgroundArgb = journal?.defaultPageBackgroundArgb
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
            paperGrainEnabled = targetGrainEnabled,
            contentJson = serializePageContent(PageContent(pageBackgroundArgb = targetBackgroundArgb)),
            noteSearchText = "",
            updatedAt = now
        )
        dao.insertPage(newPage)
        val ordered = existingPages.toMutableList().apply {
            add(insertIndex, PageIndexProjection(id = newPage.id, pageIndex = newPage.pageIndex))
        }
        reindexChangedPageProjections(ordered)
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
                val existingProjections = dao.getPageIndexProjectionsForJournalOnce(journalId)
                val existingIds = existingProjections.map { it.id }.toSet()
                val selectedIds = groupPages.map { it.id }.toSet()
                val selectedExistingIds = existingProjections
                    .mapNotNull { projection -> projection.id.takeIf { it in selectedIds } }
                val selectedPagesById = getPagesByIdsChunked(selectedExistingIds)

                val createdInJournal = mutableListOf<PageEntity>()
                val finalOrder = ArrayList<PageIndexProjection>(existingProjections.size + groupPages.size)
                val newPagesById = HashMap<String, PageEntity>(groupPages.size)

                existingProjections.forEach { current ->
                    finalOrder.add(current)
                    val selectedPage = selectedPagesById[current.id]
                    if (selectedPage != null) {
                        val copy = selectedPage.copy(
                            id = "p_${UUID.randomUUID()}",
                            title = "${selectedPage.title} 副本",
                            updatedAt = now
                        )
                        newPagesById[copy.id] = copy
                        finalOrder.add(PageIndexProjection(id = copy.id, pageIndex = copy.pageIndex))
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
                        newPagesById[copy.id] = copy
                        val insertAt = (fallbackPage.pageIndex + 1).coerceIn(0, finalOrder.size)
                        finalOrder.add(insertAt, PageIndexProjection(id = copy.id, pageIndex = copy.pageIndex))
                    }

                val indexUpdates = mutableListOf<Pair<String, Int>>()
                finalOrder.forEachIndexed { idx, item ->
                    val newPage = newPagesById[item.id]
                    if (newPage != null) {
                        createdInJournal.add(newPage.copy(pageIndex = idx))
                    } else if (item.pageIndex != idx) {
                        indexUpdates.add(item.id to idx)
                    }
                }

                if (createdInJournal.isNotEmpty()) {
                    dao.insertPages(createdInJournal)
                }
                updatePageIndicesBatch(indexUpdates)
                allCreated.addAll(createdInJournal)
            }

            allCreated
        }.also { invalidateSearchCache() }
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
            val existingProjections = dao.getPageIndexProjectionsForJournalOnce(journalId)
            val existingIdSet = existingProjections.map { it.id }.toSet()
            val matchingIds = targetIds.filter { it in existingIdSet }
            val existingTargetsById = getPagesByIdsChunked(matchingIds)
            val snapshots = matchingIds
                .mapNotNull { id -> existingTargetsById[id] }
                .ifEmpty { targetPages }
                .sortedBy { it.pageIndex }

            if (snapshots.isEmpty()) {
                return@inTransaction DeletedPagesSnapshot(journalId = journalId, deletedPages = emptyList())
            }

            val deletedIds = snapshots.map { it.id }
            val deletedIdSet = deletedIds.toSet()
            deletePageIdsChunked(deletedIds)

            val remaining = existingProjections.filterNot { it.id in deletedIdSet }
            val replacementPageId = if (remaining.isEmpty()) {
                createPageInTx(journalId).id
            } else {
                reindexChangedPageProjections(remaining)
                null
            }
            DeletedPagesSnapshot(
                journalId = journalId,
                deletedPages = snapshots,
                autoCreatedReplacementPageId = replacementPageId
            )
        }.also { invalidateSearchCache() }
    }

    suspend fun restoreDeletedPages(snapshot: DeletedPagesSnapshot) = withContext(Dispatchers.IO) {
        if (snapshot.deletedPages.isEmpty() || snapshot.journalId.isBlank()) return@withContext
        inTransaction {
            val journal = dao.getJournalById(snapshot.journalId) ?: return@inTransaction
            val currentProjections = dao.getPageIndexProjectionsForJournalOnce(snapshot.journalId).toMutableList()

            snapshot.autoCreatedReplacementPageId?.let { replacementId ->
                if (currentProjections.any { it.id == replacementId }) {
                    val replacement = dao.getPageById(replacementId)
                    if (replacement != null) {
                        val content = parsePageContent(replacement.contentJson)
                        val isUntouchedBlank = content.strokes.isEmpty() && content.photos.isEmpty() && content.notes.isEmpty()
                        if (isUntouchedBlank) {
                            dao.deletePageById(replacementId)
                            currentProjections.removeAll { it.id == replacementId }
                        }
                    }
                }
            }

            val existingIds = currentProjections.map { it.id }.toSet()
            val pagesToRestore = snapshot.deletedPages
                .filterNot { it.id in existingIds }
                .sortedBy { it.pageIndex }

            if (pagesToRestore.isEmpty()) return@inTransaction

            val restoreById = pagesToRestore.associateBy { it.id }
            pagesToRestore.forEach { restored ->
                val insertAt = restored.pageIndex.coerceIn(0, currentProjections.size)
                currentProjections.add(insertAt, PageIndexProjection(id = restored.id, pageIndex = restored.pageIndex))
            }

            val toInsert = mutableListOf<PageEntity>()
            val indexUpdates = mutableListOf<Pair<String, Int>>()
            currentProjections.forEachIndexed { idx, projection ->
                val restoredPage = restoreById[projection.id]
                if (restoredPage != null) {
                    toInsert.add(restoredPage.copy(pageIndex = idx))
                } else if (projection.pageIndex != idx) {
                    indexUpdates.add(projection.id to idx)
                }
            }

            if (toInsert.isNotEmpty()) {
                dao.insertPages(toInsert)
            }
            updatePageIndicesBatch(indexUpdates)
            dao.updateJournal(journal.copy(updatedAt = System.currentTimeMillis()))
        }
        invalidateSearchCache()
    }

    suspend fun reorderPages(journalId: String, orderedPageIds: List<String>) = withContext(Dispatchers.IO) {
        inTransaction {
            val existing = dao.getPageIndexProjectionsForJournalOnce(journalId).associateBy { it.id }
            val orderedPages = orderedPageIds.mapNotNull { existing[it] }
            reindexChangedPageProjections(orderedPages)
        }
        invalidateSearchCache()
    }

    internal data class PageMoveResult(
        val movedPageIds: List<String>,
        val sourceJournalIds: Set<String>,
        val targetJournalId: String,
        val firstTargetPageIndex: Int,
        val sourceRemainingCounts: Map<String, Int>
    )

    suspend fun movePageToJournal(pageId: String, targetJournalId: String): Boolean = withContext(Dispatchers.IO) {
        val journalId = dao.getPageJournalId(pageId) ?: return@withContext false
        movePageProjectionsToJournalInternal(
            listOf(PageJournalProjection(id = pageId, journalId = journalId)),
            targetJournalId
        ) != null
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
        return movePageProjectionsToJournalInternal(
            pages.map { PageJournalProjection(id = it.id, journalId = it.journalId) },
            targetJournalId
        )
    }

    internal suspend fun movePageProjectionsToJournalInternal(
        pages: List<PageJournalProjection>,
        targetJournalId: String
    ): PageMoveResult? {
        val candidates = pages.filter { it.journalId != targetJournalId }
        if (candidates.isEmpty()) return null
        val result = inTransaction {
            val targetJournal = dao.getJournalById(targetJournalId)?.takeIf { it.deletedAt == null }
                ?: return@inTransaction null
            val groupedBySource = candidates.groupBy { it.journalId }
            val orderedToMove = mutableListOf<PageIndexProjection>()
            val remainingBySource = linkedMapOf<String, List<PageIndexProjection>>()

            groupedBySource.forEach { (sourceJournalId, sourceCandidates) ->
                val sourcePages = dao.getPageIndexProjectionsForJournalOnce(sourceJournalId)
                val moveIds = sourceCandidates.map { it.id }.toSet()
                val movingFromSource = sourcePages.filter { it.id in moveIds }
                if (movingFromSource.isNotEmpty()) {
                    orderedToMove.addAll(movingFromSource)
                    remainingBySource[sourceJournalId] = sourcePages.filterNot { it.id in moveIds }
                }
            }

            if (orderedToMove.isEmpty()) return@inTransaction null

            val targetPages = dao.getPageIndexProjectionsForJournalOnce(targetJournalId)
            reindexChangedPageProjections(targetPages)
            val firstTargetIndex = targetPages.size
            var nextTargetIndex = firstTargetIndex
            val now = clock()

            val columnMoves = orderedToMove.map { page -> page.id to nextTargetIndex++ }
            movePageColumnsBatch(
                moves = columnMoves,
                targetJournalId = targetJournalId,
                updatedAt = now
            )

            val sourceRemainingCounts = linkedMapOf<String, Int>()
            remainingBySource.forEach { (sourceJournalId, remaining) ->
                if (remaining.isEmpty()) {
                    createPageInTx(sourceJournalId)
                    sourceRemainingCounts[sourceJournalId] = 1
                } else {
                    reindexChangedPageProjections(remaining)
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

        preferences.applyPageMovePreferenceUpdates(
            sourceRemainingCounts = result.sourceRemainingCounts,
            targetJournalId = result.targetJournalId,
            targetPageIndex = result.firstTargetPageIndex,
            movedPageIds = result.movedPageIds.toSet()
        )
        invalidateSearchCache()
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
                val noteSearchText = PageNoteTextExtractor.buildSearchText(content.notes)
                val canonicalCollageDir = if (content.photos.isNotEmpty()) {
                    runCatching { File(context.filesDir, "collage").canonicalFile }.getOrNull()
                } else {
                    null
                }
                val photoFileNames = PagePhotoPathExtractor.buildPhotoFileNames(
                    photos = content.photos,
                    canonicalCollageDir = canonicalCollageDir
                )
                pageSavePostSerializeHookForTest?.invoke(pageId, sequence)
                if (sequence < state.latestSequence.get()) {
                    return@withLock
                }
                val now = clock()
                inTransaction {
                    dao.updatePageContent(
                        pageId = pageId,
                        contentJson = json,
                        noteSearchText = noteSearchText,
                        hasPhotos = photoFileNames.isNotEmpty(),
                        photoFileNames = photoFileNames,
                        updatedAt = now
                    )
                    dao.getPageJournalId(pageId)?.let { jId ->
                        dao.getJournalById(jId)?.let { journal ->
                            dao.updateJournal(journal.copy(updatedAt = now))
                        }
                    }
                }
                invalidateSearchCache()
            }
        }
    }

    suspend fun getJournalTemplateSnapshot(journalId: String): JournalTemplateSnapshot? =
        withContext(Dispatchers.IO) {
            val journal = dao.getJournalById(journalId) ?: return@withContext null
            val defaultTemplate = PaperTemplate.entries.firstOrNull { it.name == journal.defaultTemplate }
                ?: PaperTemplate.PURE_WHITE
            val pageTemplates = dao.getPageTemplatesForJournalOnce(journalId).associate { page ->
                val template = PaperTemplate.entries.firstOrNull { it.name == page.paperTemplate }
                    ?: PaperTemplate.PURE_WHITE
                page.id to template
            }
            JournalTemplateSnapshot(
                journalId = journalId,
                defaultTemplate = defaultTemplate,
                pageTemplates = pageTemplates
            )
        }

    suspend fun restoreJournalTemplateSnapshot(snapshot: JournalTemplateSnapshot) =
        withContext(Dispatchers.IO) {
            val now = clock()
            inTransaction {
                val existingPageIds = dao.getPageIdsForJournalOnce(snapshot.journalId)
                    .toHashSet()
                val groupedByTemplate = linkedMapOf<PaperTemplate, MutableList<String>>()
                snapshot.pageTemplates.forEach { (pageId, template) ->
                    if (pageId in existingPageIds) {
                        groupedByTemplate.getOrPut(template) { mutableListOf() }.add(pageId)
                    }
                }
                groupedByTemplate.forEach { (template, pageIds) ->
                    pageIds.chunked(SQLITE_DELETE_CHUNK_SIZE).forEach { chunk ->
                        dao.updatePagesTemplateByIds(chunk, template.name, now)
                    }
                }
                dao.getJournalById(snapshot.journalId)?.let { journal ->
                    dao.updateJournal(
                        journal.copy(
                            defaultTemplate = snapshot.defaultTemplate.name,
                            updatedAt = now
                        )
                    )
                }
            }
            invalidateSearchCache()
        }

    suspend fun setPageTemplate(pageId: String, template: PaperTemplate, applyToJournalId: String? = null) =
        withContext(Dispatchers.IO) {
            val now = clock()
            if (applyToJournalId != null) {
                inTransaction {
                    dao.updateJournalPagesTemplate(applyToJournalId, template.name, now)
                    dao.getJournalById(applyToJournalId)?.let {
                        dao.updateJournal(it.copy(defaultTemplate = template.name, updatedAt = now))
                    }
                }
            } else {
                inTransaction {
                    dao.updatePageTemplate(pageId, template.name, now)
                    dao.getPageJournalId(pageId)?.let { jId ->
                        dao.getJournalById(jId)?.let { journal ->
                            dao.updateJournal(journal.copy(updatedAt = now))
                        }
                    }
                }
            }
            invalidateSearchCache()
        }

    suspend fun getJournalGrainSnapshot(journalId: String): JournalGrainSnapshot? =
        withContext(Dispatchers.IO) {
            val journal = dao.getJournalById(journalId) ?: return@withContext null
            val pageGrains = dao.getPageGrainsForJournalOnce(journalId).associate { page ->
                page.id to page.paperGrainEnabled
            }
            JournalGrainSnapshot(
                journalId = journalId,
                defaultPaperGrainEnabled = journal.defaultPaperGrainEnabled,
                pageGrains = pageGrains
            )
        }

    suspend fun restoreJournalGrainSnapshot(snapshot: JournalGrainSnapshot) =
        withContext(Dispatchers.IO) {
            val now = clock()
            inTransaction {
                val existingPageIds = dao.getPageIdsForJournalOnce(snapshot.journalId).toHashSet()
                val groupedByGrain = linkedMapOf<Boolean, MutableList<String>>()
                snapshot.pageGrains.forEach { (pageId, enabled) ->
                    if (pageId in existingPageIds) {
                        groupedByGrain.getOrPut(enabled) { mutableListOf() }.add(pageId)
                    }
                }
                groupedByGrain.forEach { (enabled, pageIds) ->
                    pageIds.chunked(SQLITE_DELETE_CHUNK_SIZE).forEach { chunk ->
                        dao.updatePagesGrainByIds(chunk, enabled, now)
                    }
                }
                dao.getJournalById(snapshot.journalId)?.let { journal ->
                    dao.updateJournal(
                        journal.copy(
                            defaultPaperGrainEnabled = snapshot.defaultPaperGrainEnabled,
                            updatedAt = now
                        )
                    )
                }
            }
            invalidateSearchCache()
        }

    suspend fun setPageGrain(
        pageId: String,
        enabled: Boolean,
        applyToJournalId: String? = null
    ) = withContext(Dispatchers.IO) {
        val now = clock()
        if (applyToJournalId != null) {
            inTransaction {
                dao.updateJournalPagesGrain(applyToJournalId, enabled, now)
                dao.getJournalById(applyToJournalId)?.let { journal ->
                    dao.updateJournal(
                        journal.copy(
                            defaultPaperGrainEnabled = enabled,
                            updatedAt = now
                        )
                    )
                }
            }
        } else {
            inTransaction {
                dao.updatePageGrain(pageId, enabled, now)
                dao.getPageJournalId(pageId)?.let { jId ->
                    dao.getJournalById(jId)?.let { journal ->
                        dao.updateJournal(journal.copy(updatedAt = now))
                    }
                }
            }
        }
        invalidateSearchCache()
    }

    suspend fun getJournalBackgroundTintSnapshot(journalId: String): JournalBackgroundTintSnapshot? =
        withContext(Dispatchers.IO) {
            val journal = dao.getJournalById(journalId) ?: return@withContext null
            val pageBackgrounds = dao.getPageContentsForJournalOnce(journalId).associate { page ->
                page.id to parsePageContent(page.contentJson).pageBackgroundArgb
            }
            JournalBackgroundTintSnapshot(
                journalId = journalId,
                defaultPageBackgroundArgb = journal.defaultPageBackgroundArgb,
                pageBackgrounds = pageBackgrounds
            )
        }

    suspend fun setJournalBackgroundTint(journalId: String, tintArgb: Long?) =
        withContext(Dispatchers.IO) {
            val now = clock()
            inTransaction {
                val pages = dao.getPageContentsForJournalOnce(journalId)
                pages.forEach { page ->
                    val parsed = parsePageContent(page.contentJson)
                    if (parsed.pageBackgroundArgb != tintArgb) {
                        val updatedJson = serializePageContent(parsed.copy(pageBackgroundArgb = tintArgb))
                        dao.updatePageContentJsonOnly(page.id, updatedJson, now)
                    }
                }
                dao.getJournalById(journalId)?.let { journal ->
                    dao.updateJournal(
                        journal.copy(
                            defaultPageBackgroundArgb = tintArgb,
                            updatedAt = now
                        )
                    )
                }
            }
            invalidateSearchCache()
        }

    suspend fun restoreJournalBackgroundTintSnapshot(snapshot: JournalBackgroundTintSnapshot) =
        withContext(Dispatchers.IO) {
            val now = clock()
            inTransaction {
                val pages = dao.getPageContentsForJournalOnce(snapshot.journalId)
                pages.forEach { page ->
                    if (page.id in snapshot.pageBackgrounds) {
                        val targetBg = snapshot.pageBackgrounds[page.id]
                        val parsed = parsePageContent(page.contentJson)
                        if (parsed.pageBackgroundArgb != targetBg) {
                            val updatedJson = serializePageContent(parsed.copy(pageBackgroundArgb = targetBg))
                            dao.updatePageContentJsonOnly(page.id, updatedJson, now)
                        }
                    }
                }
                dao.getJournalById(snapshot.journalId)?.let { journal ->
                    dao.updateJournal(
                        journal.copy(
                            defaultPageBackgroundArgb = snapshot.defaultPageBackgroundArgb,
                            updatedAt = now
                        )
                    )
                }
            }
            invalidateSearchCache()
        }

    /**
     * Imports a user-picked photo (from zero-permission Android Photo Picker) into app-private storage,
     * rejecting corrupted/non-image files, applying EXIF orientation correction, and downsampling to
     * bounded dimensions so covers and collage items stay compact and backup-friendly.
     */
    suspend fun importPickedImage(uri: Uri, folderName: String): Pair<String, Float>? =
        withContext(Dispatchers.IO) {
            val dir = File(context.filesDir, folderName).apply { mkdirs() }
            val tempRaw = File(dir, "img_raw_${UUID.randomUUID()}.tmp")
            val dest = File(dir, "img_${UUID.randomUUID()}.jpg")
            var decoded: Bitmap? = null
            var oriented: Bitmap? = null
            try {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(tempRaw).use { output -> input.copyTo(output) }
                } ?: return@withContext null

                if (!tempRaw.exists() || tempRaw.length() <= 0L) {
                    return@withContext null
                }

                val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(tempRaw.absolutePath, boundsOpts)
                val orientation = runCatching {
                    ExifInterface(tempRaw.absolutePath).getAttributeInt(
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
                val effectiveWidth = if (swapDimensions) boundsOpts.outHeight else boundsOpts.outWidth
                val effectiveHeight = if (swapDimensions) boundsOpts.outWidth else boundsOpts.outHeight
                if (effectiveWidth <= 0 || effectiveHeight <= 0) {
                    return@withContext null
                }

                val maxLongEdge = if (folderName == "covers") {
                    COVER_IMAGE_MAX_EDGE_PX
                } else {
                    COLLAGE_IMAGE_MAX_EDGE_PX
                }
                val srcLongEdge = max(boundsOpts.outWidth, boundsOpts.outHeight)
                var sampleSize = 1
                while (srcLongEdge / (sampleSize * 2) >= maxLongEdge) {
                    sampleSize *= 2
                }

                val decodeOpts = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                decoded = BitmapFactory.decodeFile(tempRaw.absolutePath, decodeOpts)
                    ?: return@withContext null

                val matrix = Matrix()
                when (orientation) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
                    ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
                    ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
                    ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
                    ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
                    ExifInterface.ORIENTATION_TRANSPOSE -> {
                        matrix.postRotate(90f)
                        matrix.postScale(-1f, 1f)
                    }
                    ExifInterface.ORIENTATION_TRANSVERSE -> {
                        matrix.postRotate(270f)
                        matrix.postScale(-1f, 1f)
                    }
                }

                val postRotateWidth = if (swapDimensions) decoded.height else decoded.width
                val postRotateHeight = if (swapDimensions) decoded.width else decoded.height
                val postRotateLongEdge = max(postRotateWidth, postRotateHeight)
                if (postRotateLongEdge > maxLongEdge) {
                    val scale = maxLongEdge.toFloat() / postRotateLongEdge.toFloat()
                    matrix.postScale(scale, scale)
                }

                oriented = if (!matrix.isIdentity) {
                    Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
                } else {
                    decoded
                }
                if (oriented.width <= 0 || oriented.height <= 0) {
                    return@withContext null
                }

                val compressed = FileOutputStream(dest).use { out ->
                    oriented.compress(Bitmap.CompressFormat.JPEG, IMPORTED_IMAGE_JPEG_QUALITY, out)
                }
                if (!compressed || !dest.exists() || dest.length() <= 0L) {
                    dest.delete()
                    return@withContext null
                }

                val aspect = oriented.width.toFloat() / oriented.height.toFloat()
                dest.absolutePath to aspect
            } catch (ce: CancellationException) {
                dest.delete()
                throw ce
            } catch (_: Throwable) {
                dest.delete()
                null
            } finally {
                if (oriented != null && oriented !== decoded && !oriented.isRecycled) {
                    oriented.recycle()
                }
                if (decoded != null && !decoded.isRecycled) {
                    decoded.recycle()
                }
                if (tempRaw.exists()) {
                    tempRaw.delete()
                }
            }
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
                newCoverValue = file.absolutePath,
                newCoverCropScale = 1f,
                newCoverCropOffsetX = 0f,
                newCoverCropOffsetY = 0f
            )
            file.absolutePath
        }

    private val mediaCleanupMutex = Mutex()
    internal var protectedMediaPathsProvider: () -> Set<String> = { emptySet() }
    private val activeBackupTempPaths: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private fun canonicalPathOrNull(file: File): String? {
        return runCatching { file.canonicalFile.absolutePath }.getOrNull()
    }

    private fun registerActiveBackupTempPath(file: File): String? {
        return canonicalPathOrNull(file)?.also { activeBackupTempPaths.add(it) }
    }

    private fun unregisterActiveBackupTempPath(canonicalPath: String?) {
        if (canonicalPath != null) {
            activeBackupTempPaths.remove(canonicalPath)
        }
    }

    private fun unregisterActiveBackupTempPath(file: File) {
        canonicalPathOrNull(file)?.let { activeBackupTempPaths.remove(it) }
    }

    private fun resolveCanonicalMediaDir(dirName: String): File? {
        return runCatching { File(context.filesDir, dirName).canonicalFile }.getOrNull()
    }

    internal fun extractCanonicalMediaFileName(
        rawPath: String,
        expectedDirName: String,
        canonicalExpectedDir: File? = null
    ): String? {
        val trimmed = rawPath.trim()
        if (trimmed.isEmpty()) return null
        val resolvedExpectedDir = canonicalExpectedDir ?: run {
            val normalized = trimmed.replace('\\', '/').removePrefix("./")
            if (normalized.startsWith('/')) {
                resolveCanonicalMediaDir(expectedDirName) ?: return null
            } else {
                null
            }
        }
        return PagePhotoPathExtractor.extractCanonicalMediaFileName(
            rawPath = trimmed,
            expectedDirName = expectedDirName,
            canonicalExpectedDir = resolvedExpectedDir
        )
    }

    /**
     * Collects canonical filenames under `covers/` and `collage/` that are still referenced by
     * any journal (including soft-deleted journals in Recycle Bin) or any existing page.
     */
    internal fun collectReferencedMediaFiles(
        journals: List<JournalEntity>,
        pages: List<PageEntity>
    ): ReferencedMediaFiles {
        val canonicalCoversDir = if (journals.any { it.coverType == "CUSTOM_PHOTO" }) {
            resolveCanonicalMediaDir("covers")
        } else {
            null
        }
        val referencedCovers = linkedSetOf<String>()
        journals.forEach { journal ->
            if (journal.coverType == "CUSTOM_PHOTO") {
                extractCanonicalMediaFileName(journal.coverValue, "covers", canonicalCoversDir)
                    ?.let { referencedCovers.add(it) }
            }
        }

        val canonicalCollageDir = if (pages.isNotEmpty()) {
            resolveCanonicalMediaDir("collage")
        } else {
            null
        }
        val referencedCollages = linkedSetOf<String>()
        pages.forEach { page ->
            if (page.hasPhotos && page.photoFileNames.isNotBlank()) {
                PagePhotoPathExtractor.parsePhotoFileNames(page.photoFileNames).forEach { fileName ->
                    referencedCollages.add(fileName)
                }
            } else {
                PagePhotoPathExtractor.extractPhotoFilePaths(page.contentJson).forEach { filePath ->
                    extractCanonicalMediaFileName(filePath, "collage", canonicalCollageDir)
                        ?.let { referencedCollages.add(it) }
                }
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
                val coversDir = File(context.filesDir, "covers")
                val coverCandidateFiles = if (coversDir.isDirectory) {
                    coversDir.listFiles()?.filter { it.isFile }.orEmpty()
                } else {
                    emptyList()
                }
                val collageDir = File(context.filesDir, "collage")
                val collageCandidateFiles = if (collageDir.isDirectory) {
                    collageDir.listFiles()?.filter { it.isFile }.orEmpty()
                } else {
                    emptyList()
                }

                val canonicalCoversDir = if (coverCandidateFiles.isNotEmpty()) {
                    runCatching { coversDir.canonicalFile }.getOrNull()
                } else {
                    null
                }
                val canonicalCollageDir = if (collageCandidateFiles.isNotEmpty()) {
                    runCatching { collageDir.canonicalFile }.getOrNull()
                } else {
                    null
                }

                val referencedCovers = linkedSetOf<String>()
                if (coverCandidateFiles.isNotEmpty()) {
                    dao.getCustomPhotoCoverValues().forEach { coverValue ->
                        extractCanonicalMediaFileName(coverValue, "covers", canonicalCoversDir)
                            ?.let { referencedCovers.add(it) }
                    }
                }

                val referencedCollages = linkedSetOf<String>()
                if (collageCandidateFiles.isNotEmpty()) {
                    dao.getPhotoFileNamesForPagesWithPhotos().forEach { summary ->
                        PagePhotoPathExtractor.parsePhotoFileNames(summary).forEach { fileName ->
                            extractCanonicalMediaFileName(fileName, "collage", canonicalCollageDir)
                                ?.let { referencedCollages.add(it) }
                        }
                    }
                }

                val allProtectedPaths = buildSet {
                    addAll(protectedPaths)
                    addAll(protectedMediaPathsProvider())
                }
                val protectedCoverNames = if (coverCandidateFiles.isNotEmpty() && allProtectedPaths.isNotEmpty()) {
                    allProtectedPaths
                        .mapNotNull { extractCanonicalMediaFileName(it, "covers", canonicalCoversDir) }
                        .toSet()
                } else {
                    emptySet()
                }
                val protectedCollageNames = if (collageCandidateFiles.isNotEmpty() && allProtectedPaths.isNotEmpty()) {
                    allProtectedPaths
                        .mapNotNull { extractCanonicalMediaFileName(it, "collage", canonicalCollageDir) }
                        .toSet()
                } else {
                    emptySet()
                }
                val canonicalProtectedPaths = if (allProtectedPaths.isNotEmpty()) {
                    allProtectedPaths
                        .mapNotNull { raw ->
                            val trimmed = raw.trim()
                            if (trimmed.isEmpty()) null
                            else runCatching { File(trimmed).canonicalFile.absolutePath }.getOrNull()
                        }
                        .toSet()
                } else {
                    emptySet()
                }
                val cutoffMillis = clock() - graceWindowMs.coerceAtLeast(0L)

                var deletedCount = 0
                listOf(
                    Triple(canonicalCoversDir, coverCandidateFiles, referencedCovers + protectedCoverNames),
                    Triple(canonicalCollageDir, collageCandidateFiles, referencedCollages + protectedCollageNames)
                ).forEach { (canonicalDir, candidateFiles, referencedNames) ->
                    if (candidateFiles.isEmpty() || canonicalDir == null) return@forEach
                    candidateFiles.forEach { file ->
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
                deletedCount += pruneStaleBackupAndWebDavCacheFiles(
                    graceWindowMs = graceWindowMs,
                    protectedPaths = protectedPaths
                )
                deletedCount
            }.getOrDefault(0)
        }
    }

    /**
     * Scans top-level entries under `context.cacheDir` and removes orphaned backup restore staging
     * directories (`inkpaper_restore_stage_*`) and WebDAV temporary files
     * (`inkpaper_webdav_upload.inkpaper`, `inkpaper_webdav_download_*`) that are not actively used
     * by the current process or listed in [protectedPaths].
     */
    internal fun pruneStaleBackupAndWebDavCacheFiles(
        graceWindowMs: Long = orphanMediaGraceWindowMs,
        protectedPaths: Set<String> = emptySet()
    ): Int {
        val cacheDir = context.cacheDir
        if (!cacheDir.isDirectory) return 0
        val canonicalCacheDir = runCatching { cacheDir.canonicalFile }.getOrNull() ?: return 0
        val entries = cacheDir.listFiles() ?: return 0
        if (entries.isEmpty()) return 0

        val allProtectedPaths = buildSet {
            addAll(protectedPaths)
            addAll(protectedMediaPathsProvider())
        }
        val canonicalProtectedPaths = if (allProtectedPaths.isNotEmpty()) {
            allProtectedPaths
                .mapNotNull { raw ->
                    val trimmed = raw.trim()
                    if (trimmed.isEmpty()) null
                    else runCatching { File(trimmed).canonicalFile.absolutePath }.getOrNull()
                }
                .toSet()
        } else {
            emptySet()
        }
        val normalizedGraceWindowMs = graceWindowMs.coerceAtLeast(0L)
        val cutoffMillis = clock() - normalizedGraceWindowMs

        var deletedCount = 0
        entries.forEach { entry ->
            runCatching {
                val name = entry.name
                val isRestoreStageDir = entry.isDirectory && name.startsWith(RESTORE_STAGE_PREFIX)
                val isWebDavTempFile = entry.isFile && (
                    name == WEBDAV_UPLOAD_TEMP_FILE_NAME ||
                        name.startsWith(WEBDAV_DOWNLOAD_TEMP_PREFIX)
                    )
                if (!isRestoreStageDir && !isWebDavTempFile) return@runCatching

                val canonicalEntry = entry.canonicalFile
                if (canonicalEntry.parentFile != canonicalCacheDir) return@runCatching

                val canonicalPath = canonicalEntry.absolutePath
                if (canonicalPath in activeBackupTempPaths) return@runCatching
                if (canonicalPath in canonicalProtectedPaths) return@runCatching

                val expired = if (normalizedGraceWindowMs == 0L) {
                    true
                } else {
                    val lastModified = canonicalEntry.lastModified()
                    lastModified in 1L until cutoffMillis
                }
                if (!expired) return@runCatching

                val deleted = if (isRestoreStageDir) {
                    canonicalEntry.deleteRecursively()
                } else {
                    canonicalEntry.delete()
                }
                if (deleted) {
                    deletedCount++
                }
            }
        }
        return deletedCount
    }

    /**
     * Builds a self-contained `.inkpaper` ZIP backup archive containing all journals, pages,
     * and only the custom covers and collage photos still referenced in the database.
     *
     * Streams `library.json` directly into the [ZipOutputStream] using cursor-paginated DB queries
     * and Moshi [JsonWriter] so heap usage stays bounded by a single page batch.
     */
    suspend fun exportBackupToStream(outputStream: OutputStream): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            coroutineContext.ensureActive()
            val journals = dao.getAllJournalsOnce()
            val canonicalCoversDir = resolveCanonicalMediaDir("covers")
            val canonicalCollageDir = resolveCanonicalMediaDir("collage")
            val referencedCovers = linkedSetOf<String>()
            journals.forEach { journal ->
                if (journal.coverType == "CUSTOM_PHOTO") {
                    extractCanonicalMediaFileName(journal.coverValue, "covers", canonicalCoversDir)
                        ?.let { referencedCovers.add(it) }
                }
            }
            val referencedCollages = linkedSetOf<String>()

            val zos = ZipOutputStream(BufferedOutputStream(outputStream))
            var primaryError: Throwable? = null
            try {
                coroutineContext.ensureActive()
                zos.putNextEntry(ZipEntry(STAGED_LIBRARY_JSON_FILE_NAME))
                val sink = zos.sink().buffer()
                val writer = JsonWriter.of(sink)
                writer.beginObject()
                writer.name("formatVersion").value(1)
                writer.name("exportedAt").value(clock())
                writer.name("journals")
                writer.beginArray()
                journals.forEach { journal ->
                    coroutineContext.ensureActive()
                    backupJournalAdapter.toJson(
                        writer,
                        BackupJournalDto(
                            id = journal.id,
                            title = journal.title,
                            coverType = journal.coverType,
                            coverValue = journal.coverValue,
                            defaultTemplate = journal.defaultTemplate,
                            sortOrder = journal.sortOrder,
                            createdAt = journal.createdAt,
                            updatedAt = journal.updatedAt,
                            deletedAt = journal.deletedAt,
                            coverCropScale = journal.coverCropScale,
                            coverCropOffsetX = journal.coverCropOffsetX,
                            coverCropOffsetY = journal.coverCropOffsetY,
                            coverShowTitle = journal.coverShowTitle,
                            coverSpineColorArgb = journal.coverSpineColorArgb,
                            defaultPageBackgroundArgb = journal.defaultPageBackgroundArgb,
                            defaultPaperGrainEnabled = journal.defaultPaperGrainEnabled
                        )
                    )
                }
                writer.endArray()
                writer.name("pages")
                writer.beginArray()
                var lastPageId = ""
                while (true) {
                    coroutineContext.ensureActive()
                    val pageBatch = dao.getPagesBatchAfterId(lastPageId, BACKUP_PAGE_BATCH_SIZE)
                    if (pageBatch.isEmpty()) break
                    pageBatch.forEach { page ->
                        coroutineContext.ensureActive()
                        if (page.hasPhotos && page.photoFileNames.isNotBlank()) {
                            PagePhotoPathExtractor.parsePhotoFileNames(page.photoFileNames).forEach { fileName ->
                                referencedCollages.add(fileName)
                            }
                        } else {
                            PagePhotoPathExtractor.extractPhotoFilePaths(page.contentJson).forEach { filePath ->
                                extractCanonicalMediaFileName(filePath, "collage", canonicalCollageDir)
                                    ?.let { referencedCollages.add(it) }
                            }
                        }
                        backupPageAdapter.toJson(
                            writer,
                            BackupPageDto(
                                id = page.id,
                                journalId = page.journalId,
                                pageIndex = page.pageIndex,
                                title = page.title,
                                paperTemplate = page.paperTemplate,
                                paperGrainEnabled = page.paperGrainEnabled,
                                contentJson = page.contentJson,
                                updatedAt = page.updatedAt
                            )
                        )
                    }
                    writer.flush()
                    sink.flush()
                    if (pageBatch.size < BACKUP_PAGE_BATCH_SIZE) break
                    lastPageId = pageBatch.last().id
                }
                writer.endArray()
                writer.endObject()
                writer.flush()
                sink.flush()
                zos.closeEntry()

                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                listOf(
                    "covers" to referencedCovers,
                    "collage" to referencedCollages
                ).forEach { (dirName, referencedNames) ->
                    val dir = File(context.filesDir, dirName)
                    if (!dir.isDirectory || referencedNames.isEmpty()) return@forEach
                    val canonicalDir = dir.canonicalFile
                    referencedNames.sorted().forEach { fileName ->
                        coroutineContext.ensureActive()
                        val file = File(canonicalDir, fileName).canonicalFile
                        if (file.parentFile == canonicalDir && file.isFile) {
                            zos.putNextEntry(ZipEntry("assets/$dirName/${file.name}"))
                            FileInputStream(file).use { fis ->
                                while (true) {
                                    coroutineContext.ensureActive()
                                    val bytesRead = fis.read(buffer)
                                    if (bytesRead < 0) break
                                    if (bytesRead > 0) {
                                        zos.write(buffer, 0, bytesRead)
                                    }
                                }
                            }
                            zos.closeEntry()
                        }
                    }
                }
            } catch (t: Throwable) {
                primaryError = t
                throw t
            } finally {
                try {
                    zos.close()
                } catch (closeErr: Throwable) {
                    if (primaryError != null) {
                        primaryError.addSuppressed(closeErr)
                    } else {
                        throw closeErr
                    }
                }
            }
            journals.size
        }.onFailure { err ->
            if (err is CancellationException) throw err
        }
    }

    private fun validateAllowedMediaRelativePath(rawRelPath: String): ValidatedMediaPath {
        if (rawRelPath.isBlank() ||
            rawRelPath.contains('\\') ||
            rawRelPath.contains('\u0000') ||
            rawRelPath.startsWith("/") ||
            rawRelPath.endsWith("/")
        ) {
            throw SecurityException("备份文件包含非法资源路径")
        }
        val segments = rawRelPath.split('/')
        if (segments.size != 2) {
            if (segments.any { it == "." || it == ".." }) {
                throw SecurityException("检测到路径遍历风险，已阻止恢复")
            }
            throw SecurityException("备份文件仅允许 covers/ 与 collage/ 单层资源目录")
        }
        val dirName = segments[0]
        val fileName = segments[1]
        if (dirName !in ALLOWED_BACKUP_MEDIA_DIRS) {
            if (dirName == "." || dirName == "..") {
                throw SecurityException("检测到路径遍历风险，已阻止恢复")
            }
            throw SecurityException("备份文件包含不允许的资源目录")
        }
        if (fileName.isBlank() || fileName == "." || fileName == "..") {
            throw SecurityException("备份文件包含非法资源文件名")
        }
        return ValidatedMediaPath(dirName = dirName, fileName = fileName)
    }

    private fun copyStreamWithLimits(
        input: InputStream,
        output: OutputStream,
        maxEntryBytes: Long,
        maxTotalBytes: Long,
        totalBytesBeforeEntry: Long,
        entryLimitErrorMessage: String,
        totalLimitErrorMessage: String,
        checkActive: () -> Unit
    ): Long {
        val buffer = ByteArray(BACKUP_STREAM_BUFFER_SIZE)
        var entryBytes = 0L
        var totalBytes = totalBytesBeforeEntry
        while (true) {
            checkActive()
            val read = input.read(buffer)
            if (read < 0) break
            if (read == 0) continue
            entryBytes += read
            if (entryBytes > maxEntryBytes) {
                throw IllegalArgumentException(entryLimitErrorMessage)
            }
            totalBytes += read
            if (totalBytes > maxTotalBytes) {
                throw IllegalArgumentException(totalLimitErrorMessage)
            }
            output.write(buffer, 0, read)
        }
        return totalBytes
    }

    private fun ensureNonNullTokenAndSkip(reader: JsonReader) {
        if (reader.peek() == JsonReader.Token.NULL) {
            error("备份数据解析失败")
        }
        reader.skipValue()
    }

    private fun scanStagedLibrarySummary(
        libraryFile: File,
        localJournalsById: Map<String, JournalEntity>,
        localPagesById: Map<String, PageTimestampProjection>,
        checkActive: () -> Unit
    ): BackupRestoreSummary {
        var exportedAt = 0L
        var hasExportedAt = false
        var hasJournals = false
        var hasPages = false
        var journalCount = 0
        var conflictJournals = 0
        var localNewerJournals = 0
        var pageCount = 0
        var conflictPages = 0
        var localNewerPages = 0

        FileInputStream(libraryFile).source().buffer().use { source ->
            val reader = JsonReader.of(source)
            reader.beginObject()
            while (reader.hasNext()) {
                checkActive()
                when (reader.nextName()) {
                    "formatVersion" -> {
                        reader.nextInt()
                    }
                    "exportedAt" -> {
                        exportedAt = reader.nextLong()
                        hasExportedAt = true
                    }
                    "journals" -> {
                        hasJournals = true
                        reader.beginArray()
                        while (reader.hasNext()) {
                            checkActive()
                            val dto = backupJournalAdapter.fromJson(reader) ?: error("备份数据解析失败")
                            journalCount++
                            val local = localJournalsById[dto.id]
                            if (local != null) {
                                conflictJournals++
                                if (compareJournalForKeepNewer(
                                        localUpdatedAt = local.updatedAt,
                                        localDeletedAt = local.deletedAt,
                                        incomingUpdatedAt = dto.updatedAt,
                                        incomingDeletedAt = dto.deletedAt
                                    ) < 0
                                ) {
                                    localNewerJournals++
                                }
                            }
                        }
                        reader.endArray()
                    }
                    "pages" -> {
                        hasPages = true
                        reader.beginArray()
                        while (reader.hasNext()) {
                            checkActive()
                            reader.beginObject()
                            var pageId: String? = null
                            var updatedAt = 0L
                            var hasUpdatedAt = false
                            var hasJournalId = false
                            var hasPageIndex = false
                            var hasTitle = false
                            var hasPaperTemplate = false
                            var hasPaperGrainEnabled = false
                            var hasContentJson = false
                            while (reader.hasNext()) {
                                when (reader.nextName()) {
                                    "id" -> pageId = reader.nextString()
                                    "updatedAt" -> {
                                        updatedAt = reader.nextLong()
                                        hasUpdatedAt = true
                                    }
                                    "journalId" -> {
                                        ensureNonNullTokenAndSkip(reader)
                                        hasJournalId = true
                                    }
                                    "pageIndex" -> {
                                        ensureNonNullTokenAndSkip(reader)
                                        hasPageIndex = true
                                    }
                                    "title" -> {
                                        ensureNonNullTokenAndSkip(reader)
                                        hasTitle = true
                                    }
                                    "paperTemplate" -> {
                                        ensureNonNullTokenAndSkip(reader)
                                        hasPaperTemplate = true
                                    }
                                    "paperGrainEnabled" -> {
                                        ensureNonNullTokenAndSkip(reader)
                                        hasPaperGrainEnabled = true
                                    }
                                    "contentJson" -> {
                                        if (reader.peek() != JsonReader.Token.STRING) {
                                            error("备份数据解析失败")
                                        }
                                        reader.skipValue()
                                        hasContentJson = true
                                    }
                                    else -> reader.skipValue()
                                }
                            }
                            reader.endObject()
                            val validPageId = pageId
                            if (validPageId == null ||
                                !hasUpdatedAt ||
                                !hasJournalId ||
                                !hasPageIndex ||
                                !hasTitle ||
                                !hasPaperTemplate ||
                                !hasPaperGrainEnabled ||
                                !hasContentJson
                            ) {
                                error("备份数据解析失败")
                            }
                            pageCount++
                            val local = localPagesById[validPageId]
                            if (local != null) {
                                conflictPages++
                                if (local.updatedAt > updatedAt) {
                                    localNewerPages++
                                }
                            }
                        }
                        reader.endArray()
                    }
                    else -> reader.skipValue()
                }
            }
            reader.endObject()
            if (reader.peek() != JsonReader.Token.END_DOCUMENT) {
                error("备份数据解析失败")
            }
        }

        if (!hasExportedAt || !hasJournals || !hasPages) {
            error("备份数据解析失败")
        }

        return BackupRestoreSummary(
            journalCount = journalCount,
            pageCount = pageCount,
            conflictJournalCount = conflictJournals,
            conflictPageCount = conflictPages,
            localNewerJournalCount = localNewerJournals,
            localNewerPageCount = localNewerPages,
            exportedAt = exportedAt
        )
    }

    private fun readJournalsFromStagedLibraryFile(
        libraryFile: File,
        checkActive: () -> Unit
    ): List<BackupJournalDto> {
        val journals = ArrayList<BackupJournalDto>()
        var hasJournals = false
        FileInputStream(libraryFile).source().buffer().use { source ->
            val reader = JsonReader.of(source)
            reader.beginObject()
            while (reader.hasNext()) {
                checkActive()
                when (reader.nextName()) {
                    "journals" -> {
                        hasJournals = true
                        reader.beginArray()
                        while (reader.hasNext()) {
                            checkActive()
                            val dto = backupJournalAdapter.fromJson(reader) ?: error("备份数据解析失败")
                            journals.add(dto)
                        }
                        reader.endArray()
                    }
                    else -> reader.skipValue()
                }
            }
            reader.endObject()
        }
        if (!hasJournals) {
            error("备份数据解析失败")
        }
        return journals
    }

    private suspend fun forEachPageInStagedLibraryFile(
        libraryFile: File,
        checkActive: () -> Unit,
        onPage: suspend (BackupPageDto) -> Unit
    ) {
        var hasPages = false
        FileInputStream(libraryFile).source().buffer().use { source ->
            val reader = JsonReader.of(source)
            reader.beginObject()
            while (reader.hasNext()) {
                checkActive()
                when (reader.nextName()) {
                    "pages" -> {
                        hasPages = true
                        reader.beginArray()
                        while (reader.hasNext()) {
                            checkActive()
                            val dto = backupPageAdapter.fromJson(reader) ?: error("备份数据解析失败")
                            onPage(dto)
                        }
                        reader.endArray()
                    }
                    else -> reader.skipValue()
                }
            }
            reader.endObject()
        }
        if (!hasPages) {
            error("备份数据解析失败")
        }
    }

    private fun preparePageEntityForRestore(
        dto: BackupPageDto,
        hasCollageAssets: Boolean,
        destByRelPath: Map<String, File>,
        canonicalCollageDir: File? = null
    ): PageEntity {
        val extractedPhotoPaths = if (hasCollageAssets) {
            PagePhotoPathExtractor.extractPhotoFilePaths(dto.contentJson)
        } else {
            null
        }
        var needsJsonRewrite = false
        if (extractedPhotoPaths != null) {
            extractedPhotoPaths.forEach { rawPath ->
                val fileName = extractCanonicalMediaFileName(rawPath, "collage", canonicalCollageDir)
                val relPath = fileName?.let { "collage/$it" }
                val destFile = relPath?.let { destByRelPath[it] }
                if (relPath != null && destFile != null && rawPath != destFile.absolutePath) {
                    needsJsonRewrite = true
                }
            }
        }

        val finalContentJson: String
        val noteSearchText: String
        val photoFileNames: String
        if (needsJsonRewrite) {
            val parsed = parsePageContent(dto.contentJson)
            var anyPhotoChanged = false
            val updatedPhotos = parsed.photos.map { photo ->
                val fileName = extractCanonicalMediaFileName(photo.filePath, "collage", canonicalCollageDir)
                val relPath = fileName?.let { "collage/$it" }
                val destFile = relPath?.let { destByRelPath[it] }
                if (relPath != null && destFile != null && photo.filePath != destFile.absolutePath) {
                    anyPhotoChanged = true
                    photo.copy(filePath = destFile.absolutePath)
                } else {
                    photo
                }
            }
            finalContentJson = if (anyPhotoChanged) {
                serializePageContent(parsed.copy(photos = updatedPhotos))
            } else {
                dto.contentJson
            }
            noteSearchText = PageNoteTextExtractor.buildSearchText(parsed.notes)
            photoFileNames = PagePhotoPathExtractor.buildPhotoFileNames(updatedPhotos, canonicalCollageDir)
        } else {
            finalContentJson = dto.contentJson
            noteSearchText = PageNoteTextExtractor.buildSearchTextFromJson(dto.contentJson)
            photoFileNames = if (extractedPhotoPaths != null) {
                PagePhotoPathExtractor.buildPhotoFileNamesFromPaths(extractedPhotoPaths, canonicalCollageDir)
            } else {
                PagePhotoPathExtractor.buildPhotoFileNamesFromJson(dto.contentJson, canonicalCollageDir)
            }
        }

        return PageEntity(
            id = dto.id,
            journalId = dto.journalId,
            pageIndex = dto.pageIndex,
            title = dto.title,
            paperTemplate = dto.paperTemplate,
            paperGrainEnabled = dto.paperGrainEnabled,
            contentJson = finalContentJson,
            noteSearchText = noteSearchText,
            hasPhotos = photoFileNames.isNotEmpty(),
            photoFileNames = photoFileNames,
            updatedAt = dto.updatedAt
        )
    }

    /**
     * Phase 1 of safe restore: extracts the `.inkpaper` ZIP archive into an isolated directory under
     * `cacheDir` with strict media directory whitelist validation and streaming decompression quotas,
     * stages `library.json` on disk without buffering it in heap memory, and streams `library.json`
     * with Moshi [JsonReader] (skipping `contentJson`) to compute a conflict summary against local
     * journals and pages without modifying DB or filesDir.
     */
    suspend fun stageBackupForRestore(
        inputStream: InputStream,
        sourceLabel: String = "本地备份",
        remoteTargetUrl: String? = null,
        remoteSyncToken: String? = null
    ): Result<StagedBackupRestore> = withContext(Dispatchers.IO) {
        val stagingDir = File(context.cacheDir, "$RESTORE_STAGE_PREFIX${UUID.randomUUID()}")
        val activeStagePath = registerActiveBackupTempPath(stagingDir)
        try {
            if (!stagingDir.mkdirs() && !stagingDir.isDirectory) {
                error("无法创建备份暂存目录")
            }
            val canonicalStageRoot = stagingDir.canonicalFile

            var stagedLibraryFile: File? = null
            var entryCount = 0
            var totalUncompressedBytes = 0L
            val seenEntryNames = hashSetOf<String>()
            val stagedAssetsByRelPath = linkedMapOf<String, File>()

            ZipInputStream(BufferedInputStream(inputStream)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    coroutineContext.ensureActive()
                    entryCount++
                    if (entryCount > backupRestoreLimits.maxEntryCount) {
                        throw IllegalArgumentException("备份文件包含过多条目，已中止恢复")
                    }

                    val name = entry.name
                    if (name.isEmpty() || name.contains('\\') || name.contains('\u0000')) {
                        throw SecurityException("备份文件包含非法条目路径")
                    }
                    if (!seenEntryNames.add(name)) {
                        throw SecurityException("备份文件包含重复条目")
                    }

                    when {
                        entry.isDirectory -> {
                            if (name !in ALLOWED_BACKUP_DIR_ENTRIES) {
                                throw SecurityException("备份文件包含不允许的目录路径")
                            }
                        }
                        name == STAGED_LIBRARY_JSON_FILE_NAME -> {
                            if (stagedLibraryFile != null) {
                                throw SecurityException("备份文件包含重复条目")
                            }
                            val targetLibraryFile = File(canonicalStageRoot, STAGED_LIBRARY_JSON_FILE_NAME).canonicalFile
                            if (targetLibraryFile.parentFile != canonicalStageRoot) {
                                throw SecurityException("检测到路径遍历风险，已阻止解压")
                            }
                            BufferedOutputStream(FileOutputStream(targetLibraryFile), BACKUP_STREAM_BUFFER_SIZE).use { fos ->
                                totalUncompressedBytes = copyStreamWithLimits(
                                    input = zis,
                                    output = fos,
                                    maxEntryBytes = backupRestoreLimits.maxLibraryJsonBytes,
                                    maxTotalBytes = backupRestoreLimits.maxTotalUncompressedBytes,
                                    totalBytesBeforeEntry = totalUncompressedBytes,
                                    entryLimitErrorMessage = "备份索引文件过大，已中止恢复",
                                    totalLimitErrorMessage = "备份文件解压后体积超过上限，已中止恢复",
                                    checkActive = { coroutineContext.ensureActive() }
                                )
                            }
                            stagedLibraryFile = targetLibraryFile
                        }
                        name.startsWith("assets/") -> {
                            val validated = validateAllowedMediaRelativePath(name.removePrefix("assets/"))
                            if (stagedAssetsByRelPath.containsKey(validated.relativePath)) {
                                throw SecurityException("备份文件包含重复条目")
                            }
                            val canonicalStageDir = File(canonicalStageRoot, validated.dirName).canonicalFile
                            val targetFile = File(canonicalStageDir, validated.fileName).canonicalFile
                            if (canonicalStageDir.parentFile != canonicalStageRoot ||
                                targetFile.parentFile != canonicalStageDir
                            ) {
                                throw SecurityException("检测到路径遍历风险，已阻止解压")
                            }
                            canonicalStageDir.mkdirs()
                            FileOutputStream(targetFile).use { fos ->
                                totalUncompressedBytes = copyStreamWithLimits(
                                    input = zis,
                                    output = fos,
                                    maxEntryBytes = backupRestoreLimits.maxAssetFileBytes,
                                    maxTotalBytes = backupRestoreLimits.maxTotalUncompressedBytes,
                                    totalBytesBeforeEntry = totalUncompressedBytes,
                                    entryLimitErrorMessage = "备份中的单个媒体文件过大，已中止恢复",
                                    totalLimitErrorMessage = "备份文件解压后体积超过上限，已中止恢复",
                                    checkActive = { coroutineContext.ensureActive() }
                                )
                            }
                            stagedAssetsByRelPath[validated.relativePath] = targetFile
                        }
                        else -> {
                            throw SecurityException("备份文件包含不允许的条目路径")
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }

            coroutineContext.ensureActive()
            val libraryFile = stagedLibraryFile ?: error("备份文件损坏：未找到 library.json")
            val localJournalsById = dao.getAllJournalsOnce().associateBy { it.id }
            val localPagesById = dao.getAllPageTimestampsOnce().associateBy { it.id }
            val summary = scanStagedLibrarySummary(
                libraryFile = libraryFile,
                localJournalsById = localJournalsById,
                localPagesById = localPagesById,
                checkActive = { coroutineContext.ensureActive() }
            )

            Result.success(
                StagedBackupRestore(
                    stagingDir = stagingDir,
                    payload = null,
                    stagedAssetsByRelPath = stagedAssetsByRelPath,
                    summary = summary,
                    sourceLabel = sourceLabel,
                    remoteTargetUrl = remoteTargetUrl,
                    remoteSyncToken = remoteSyncToken,
                    stagedLibraryFile = libraryFile
                )
            )
        } catch (ce: CancellationException) {
            try {
                stagingDir.deleteRecursively()
            } finally {
                unregisterActiveBackupTempPath(activeStagePath)
            }
            throw ce
        } catch (t: Throwable) {
            try {
                stagingDir.deleteRecursively()
            } finally {
                unregisterActiveBackupTempPath(activeStagePath)
            }
            Result.failure(t)
        }
    }

    /**
     * Discards a staged restore and deletes its temporary directory without writing to DB or filesDir.
     */
    fun discardStagedBackup(staged: StagedBackupRestore) {
        try {
            staged.stagingDir.deleteRecursively()
        } finally {
            unregisterActiveBackupTempPath(staged.stagingDir)
        }
    }

    /**
     * Asynchronously discards a staged restore on [Dispatchers.IO] without blocking the caller thread.
     */
    suspend fun discardStagedBackupAsync(staged: StagedBackupRestore) {
        withContext(Dispatchers.IO) {
            try {
                runCatching { staged.stagingDir.deleteRecursively() }
            } finally {
                unregisterActiveBackupTempPath(staged.stagingDir)
            }
        }
    }

    /**
     * Phase 2 of safe restore: validates staged assets and conflict merge plan, migrates and verifies
     * referenced media files to `filesDir` with rollback protection BEFORE committing the Room
     * transaction, rolls back migrated files if either migration or DB commit fails, prunes orphaned
     * media only after commit succeeds, and always cleans up the staging directory in `finally`.
     */
    suspend fun applyStagedBackup(
        staged: StagedBackupRestore,
        strategy: RestoreConflictStrategy = RestoreConflictStrategy.KEEP_NEWER,
        protectedMediaPaths: Set<String> = emptySet()
    ): Result<BackupApplyResult> = withContext(Dispatchers.IO) {
        data class MigratedFileRollback(
            val destFile: File,
            val backupCopy: File?
        )

        val migratedRollbacks = ArrayList<MigratedFileRollback>()
        fun rollbackMigratedFiles() {
            for (index in migratedRollbacks.lastIndex downTo 0) {
                val entry = migratedRollbacks[index]
                val backupCopy = entry.backupCopy
                if (backupCopy != null && backupCopy.exists()) {
                    runCatching {
                        entry.destFile.parentFile?.mkdirs()
                        if (entry.destFile.exists()) {
                            entry.destFile.delete()
                        }
                        if (!backupCopy.renameTo(entry.destFile)) {
                            FileInputStream(backupCopy).use { input ->
                                FileOutputStream(entry.destFile).use { output ->
                                    input.copyTo(output, BACKUP_STREAM_BUFFER_SIZE)
                                    output.flush()
                                }
                            }
                        }
                    }
                } else {
                    runCatching {
                        if (entry.destFile.exists()) {
                            entry.destFile.delete()
                        }
                    }
                }
            }
            migratedRollbacks.clear()
        }

        try {
            if (!staged.stagingDir.exists()) {
                error("恢复暂存文件已失效，请重新选择备份")
            }
            val canonicalStageRoot = staged.stagingDir.canonicalFile
            val stageRootPrefix = canonicalStageRoot.path + File.separator
            val canonicalFilesRoot = context.filesDir.canonicalFile

            val validatedStagedAssetsByRelPath = linkedMapOf<String, File>()
            val destByRelPath = linkedMapOf<String, File>()

            staged.stagedAssetsByRelPath.forEach { (rel, stagedFile) ->
                val validated = validateAllowedMediaRelativePath(rel)
                if (destByRelPath.containsKey(validated.relativePath)) {
                    throw SecurityException("备份文件包含重复资源路径")
                }
                val canonicalStagedFile = stagedFile.canonicalFile
                if (!canonicalStagedFile.path.startsWith(stageRootPrefix)) {
                    throw SecurityException("检测到暂存文件路径异常")
                }
                val canonicalDestDir = File(canonicalFilesRoot, validated.dirName).canonicalFile
                val destFile = File(canonicalDestDir, validated.fileName).canonicalFile
                if (canonicalDestDir.parentFile != canonicalFilesRoot ||
                    destFile.parentFile != canonicalDestDir
                ) {
                    throw SecurityException("检测到目标目录路径遍历风险")
                }
                validatedStagedAssetsByRelPath[validated.relativePath] = canonicalStagedFile
                destByRelPath[validated.relativePath] = destFile
            }

            val validatedStagedLibraryFile = staged.stagedLibraryFile?.let { file ->
                val canonicalLibraryFile = file.canonicalFile
                if (!canonicalLibraryFile.path.startsWith(stageRootPrefix)) {
                    throw SecurityException("检测到暂存文件路径异常")
                }
                if (!canonicalLibraryFile.exists() || !canonicalLibraryFile.isFile) {
                    error("恢复暂存文件已失效，请重新选择备份")
                }
                canonicalLibraryFile
            }
            val legacyPayload = staged.payload
            if (validatedStagedLibraryFile == null && legacyPayload == null) {
                error("恢复暂存文件已失效，请重新选择备份")
            }

            val hasCollageAssets = destByRelPath.keys.any { it.startsWith("collage/") }

            val initialLocalJournals = if (strategy == RestoreConflictStrategy.KEEP_NEWER) {
                dao.getAllJournalsOnce()
            } else {
                emptyList()
            }
            val initialLocalJournalsById: Map<String, JournalEntity>
            val initialLocalPageUpdatedAt: Map<String, Long>
            if (strategy == RestoreConflictStrategy.KEEP_NEWER) {
                initialLocalJournalsById = initialLocalJournals.associateBy { it.id }
                initialLocalPageUpdatedAt = dao.getAllPageTimestampsOnce().associate { it.id to it.updatedAt }
            } else {
                initialLocalJournalsById = emptyMap()
                initialLocalPageUpdatedAt = emptyMap()
            }

            val allJournalDtos = if (validatedStagedLibraryFile != null) {
                readJournalsFromStagedLibraryFile(
                    libraryFile = validatedStagedLibraryFile,
                    checkActive = { coroutineContext.ensureActive() }
                )
            } else {
                legacyPayload!!.journals
            }

            val candidateJournalDtos = allJournalDtos.filter { dto ->
                when (strategy) {
                    RestoreConflictStrategy.OVERWRITE_ALL -> true
                    RestoreConflictStrategy.KEEP_NEWER -> shouldIncomingJournalOverwriteLocal(
                        local = initialLocalJournalsById[dto.id],
                        incomingUpdatedAt = dto.updatedAt,
                        incomingDeletedAt = dto.deletedAt
                    )
                }
            }

            val canonicalCoversDir = resolveCanonicalMediaDir("covers")
            val canonicalCollageDir = resolveCanonicalMediaDir("collage")
            val preparedJournals = candidateJournalDtos.map { dto ->
                var referencedCoverRelPath: String? = null
                val resolvedCover = if (dto.coverType == "CUSTOM_PHOTO") {
                    val fileName = extractCanonicalMediaFileName(dto.coverValue, "covers", canonicalCoversDir)
                    val relPath = fileName?.let { "covers/$it" }
                    val destFile = relPath?.let { destByRelPath[it] }
                    if (relPath != null && destFile != null) {
                        referencedCoverRelPath = relPath
                        destFile.absolutePath
                    } else {
                        dto.coverValue
                    }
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
                    deletedAt = dto.deletedAt,
                    coverCropScale = com.example.engine3d.CoverBitmapFactory.sanitizeCropScale(dto.coverCropScale),
                    coverCropOffsetX = com.example.engine3d.CoverBitmapFactory.sanitizeCropOffset(dto.coverCropOffsetX),
                    coverCropOffsetY = com.example.engine3d.CoverBitmapFactory.sanitizeCropOffset(dto.coverCropOffsetY),
                    coverShowTitle = dto.coverShowTitle,
                    coverSpineColorArgb = dto.coverSpineColorArgb,
                    defaultPageBackgroundArgb = dto.defaultPageBackgroundArgb,
                    defaultPaperGrainEnabled = dto.defaultPaperGrainEnabled
                ) to referencedCoverRelPath
            }

            val plannedRelPathsToMigrate = if (strategy == RestoreConflictStrategy.OVERWRITE_ALL) {
                destByRelPath.keys.toList()
            } else {
                val plannedValidJournalIds = buildSet(initialLocalJournals.size + preparedJournals.size) {
                    initialLocalJournals.forEach { add(it.id) }
                    preparedJournals.forEach { (entity, _) -> add(entity.id) }
                }
                val plannedSet = linkedSetOf<String>()
                preparedJournals.forEach { (_, coverRel) ->
                    if (coverRel != null) plannedSet.add(coverRel)
                }
                if (hasCollageAssets) {
                    val inspectPageForCollages: suspend (BackupPageDto) -> Unit = { dto ->
                        coroutineContext.ensureActive()
                        val localUpdatedAt = initialLocalPageUpdatedAt[dto.id]
                        val isNewerOrNew = localUpdatedAt == null || dto.updatedAt > localUpdatedAt
                        if (isNewerOrNew && dto.journalId in plannedValidJournalIds) {
                            PagePhotoPathExtractor.extractPhotoFilePaths(dto.contentJson).forEach { rawPath ->
                                val fileName = extractCanonicalMediaFileName(rawPath, "collage", canonicalCollageDir)
                                val relPath = fileName?.let { "collage/$it" }
                                if (relPath != null && destByRelPath.containsKey(relPath)) {
                                    plannedSet.add(relPath)
                                }
                            }
                        }
                    }
                    if (validatedStagedLibraryFile != null) {
                        forEachPageInStagedLibraryFile(
                            libraryFile = validatedStagedLibraryFile,
                            checkActive = { coroutineContext.ensureActive() },
                            onPage = inspectPageForCollages
                        )
                    } else {
                        legacyPayload!!.pages.forEach { inspectPageForCollages(it) }
                    }
                }
                plannedSet.toList()
            }

            val rollbackBackupDir = File(canonicalStageRoot, ".restore_rollback_backup")
            val applyResult = try {
                // Step 1: Migrate and verify all required media files BEFORE committing DB metadata.
                plannedRelPathsToMigrate.forEach { rel ->
                    coroutineContext.ensureActive()
                    val stagedFile = validatedStagedAssetsByRelPath[rel] ?: return@forEach
                    val destFile = destByRelPath[rel] ?: return@forEach
                    if (!stagedFile.exists() || !stagedFile.isFile) return@forEach

                    val expectedLength = stagedFile.length()
                    val backupCopy = if (destFile.exists() && destFile.isFile) {
                        if (!rollbackBackupDir.exists() && !rollbackBackupDir.mkdirs() && !rollbackBackupDir.isDirectory) {
                            throw IOException("恢复媒体文件失败：无法创建回滚保护目录")
                        }
                        val copyFile = File(rollbackBackupDir, "bak_${migratedRollbacks.size}_${destFile.name}")
                        FileInputStream(destFile).use { input ->
                            FileOutputStream(copyFile).use { output ->
                                input.copyTo(output, BACKUP_STREAM_BUFFER_SIZE)
                                output.flush()
                            }
                        }
                        copyFile
                    } else {
                        null
                    }
                    migratedRollbacks.add(MigratedFileRollback(destFile = destFile, backupCopy = backupCopy))

                    mediaFileMigrator(stagedFile, destFile)

                    if (!destFile.exists() || !destFile.isFile || destFile.length() != expectedLength) {
                        throw IOException("恢复媒体文件校验失败：${destFile.name} 未完整落盘")
                    }
                }

                // Step 2: Commit journals and pages atomically in Room in bounded batches only after media files are safely on disk.
                inTransaction {
                    val existingLocalJournals = dao.getAllJournalsOnce()
                    val existingLocalJournalIds = existingLocalJournals.mapTo(HashSet()) { it.id }
                    val latestLocalJournalsById: Map<String, JournalEntity>
                    val latestLocalPageUpdatedAt: Map<String, Long>
                    val survivingJournals: List<Pair<JournalEntity, String?>>
                    if (strategy == RestoreConflictStrategy.KEEP_NEWER) {
                        latestLocalJournalsById = existingLocalJournals.associateBy { it.id }
                        latestLocalPageUpdatedAt = dao.getAllPageTimestampsOnce().associate { it.id to it.updatedAt }
                        survivingJournals = preparedJournals.filter { (entity, _) ->
                            shouldIncomingJournalOverwriteLocal(
                                local = latestLocalJournalsById[entity.id],
                                incomingUpdatedAt = entity.updatedAt,
                                incomingDeletedAt = entity.deletedAt
                            )
                        }
                    } else {
                        latestLocalJournalsById = emptyMap()
                        latestLocalPageUpdatedAt = emptyMap()
                        survivingJournals = preparedJournals
                    }

                    val journalsToUpsert = survivingJournals.map { it.first }
                    val validJournalIds = buildSet(existingLocalJournalIds.size + journalsToUpsert.size) {
                        addAll(existingLocalJournalIds)
                        journalsToUpsert.forEach { add(it.id) }
                    }
                    if (journalsToUpsert.isNotEmpty()) {
                        dao.upsertJournals(journalsToUpsert)
                    }

                    val affectedJournalIds = LinkedHashSet<String>()
                    journalsToUpsert.forEach { affectedJournalIds.add(it.id) }
                    val affectedPageIds = LinkedHashSet<String>()
                    var appliedPageCount = 0
                    var skippedOrphanPageCount = 0
                    val pageBatch = ArrayList<PageEntity>(BACKUP_PAGE_BATCH_SIZE)

                    suspend fun flushPageBatch() {
                        if (pageBatch.isNotEmpty()) {
                            coroutineContext.ensureActive()
                            dao.upsertPages(pageBatch)
                            pageBatch.clear()
                        }
                    }

                    val processPageDto: suspend (BackupPageDto) -> Unit = { dto ->
                        coroutineContext.ensureActive()
                        val shouldApply = when (strategy) {
                            RestoreConflictStrategy.OVERWRITE_ALL -> true
                            RestoreConflictStrategy.KEEP_NEWER -> {
                                val localUpdatedAt = latestLocalPageUpdatedAt[dto.id]
                                localUpdatedAt == null || dto.updatedAt > localUpdatedAt
                            }
                        }
                        if (shouldApply) {
                            if (dto.journalId in validJournalIds) {
                                val entity = preparePageEntityForRestore(
                                    dto = dto,
                                    hasCollageAssets = hasCollageAssets,
                                    destByRelPath = destByRelPath,
                                    canonicalCollageDir = canonicalCollageDir
                                )
                                pageBatch.add(entity)
                                appliedPageCount++
                                affectedJournalIds.add(entity.journalId)
                                affectedPageIds.add(entity.id)
                                if (pageBatch.size >= BACKUP_PAGE_BATCH_SIZE) {
                                    flushPageBatch()
                                }
                            } else {
                                skippedOrphanPageCount++
                            }
                        }
                    }

                    if (validatedStagedLibraryFile != null) {
                        forEachPageInStagedLibraryFile(
                            libraryFile = validatedStagedLibraryFile,
                            checkActive = { coroutineContext.ensureActive() },
                            onPage = processPageDto
                        )
                    } else {
                        legacyPayload!!.pages.forEach { processPageDto(it) }
                    }
                    flushPageBatch()
                    normalizePageIndicesForJournalsInTx(affectedJournalIds)

                    BackupApplyResult(
                        appliedJournalCount = journalsToUpsert.size,
                        appliedPageCount = appliedPageCount,
                        skippedOrphanPageCount = skippedOrphanPageCount,
                        affectedJournalCount = affectedJournalIds.size,
                        affectedJournalIds = affectedJournalIds,
                        affectedPageIds = affectedPageIds
                    )
                }
            } catch (t: Throwable) {
                rollbackMigratedFiles()
                throw t
            }

            invalidateSearchCache()
            pruneOrphanedMediaFiles(protectedPaths = protectedMediaPaths)
            Result.success(applyResult)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            try {
                staged.stagingDir.deleteRecursively()
            } finally {
                unregisterActiveBackupTempPath(staged.stagingDir)
            }
        }
    }

    internal fun defaultMigrateStagedMediaFile(stagedFile: File, destFile: File) {
        val parentDir = destFile.parentFile
            ?: throw IOException("恢复媒体文件失败：无法确定目标目录 (${destFile.name})")
        if (!parentDir.exists() && !parentDir.mkdirs() && !parentDir.isDirectory) {
            throw IOException("恢复媒体文件失败：无法创建目标目录 (${parentDir.name})")
        }
        if (stagedFile.renameTo(destFile)) {
            return
        }
        val tempFile = File.createTempFile(".restore_tmp_", ".part", parentDir)
        try {
            FileInputStream(stagedFile).use { input ->
                FileOutputStream(tempFile).use { output ->
                    input.copyTo(output, BACKUP_STREAM_BUFFER_SIZE)
                    output.flush()
                }
            }
            if (!tempFile.renameTo(destFile)) {
                if (destFile.exists() && destFile.delete() && tempFile.renameTo(destFile)) {
                    return
                }
                throw IOException("恢复媒体文件失败：无法写入 ${destFile.name}，请检查存储空间后重试")
            }
        } catch (t: Throwable) {
            tempFile.delete()
            if (t is IOException) throw t
            throw IOException("恢复媒体文件失败：无法写入 ${destFile.name}，请检查存储空间后重试", t)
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
        return applyStagedBackup(staged, strategy).map { it.appliedJournalCount }
    }

    internal fun resolveWebDavTargetUrl(url: String): String {
        val cleanUrl = url.trim().trimEnd('/')
        val parsed = cleanUrl.toHttpUrlOrNull()
            ?: throw IllegalArgumentException("请输入有效的 WebDAV 地址（公网请使用 https://，局域网 NAS 可使用 http://）")
        if (parsed.scheme.equals("http", ignoreCase = true) && !isPrivateLanHost(parsed.host)) {
            throw IllegalArgumentException(
                "公网 WebDAV 地址必须使用 https:// 加密连接以保护账号密码安全；仅局域网 NAS（如 192.168.x.x、10.x.x.x、.local）允许使用 http://"
            )
        }
        return if (cleanUrl.endsWith(".inkpaper", ignoreCase = true)) {
            cleanUrl
        } else {
            "$cleanUrl/InkPaper_Backup.inkpaper"
        }
    }

    internal fun resolveWebDavParentDirectoryUrl(targetUrl: String): String {
        val parsed = targetUrl.toHttpUrlOrNull()
            ?: throw IllegalArgumentException("无法解析 WebDAV 目录地址")
        val builder = parsed.newBuilder()
        val segments = parsed.pathSegments
        if (segments.isNotEmpty()) {
            builder.removePathSegment(segments.size - 1)
        }
        val remaining = builder.build().pathSegments
        if (remaining.isEmpty() || remaining.last().isNotEmpty()) {
            builder.addPathSegment("")
        }
        return builder.build().toString()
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

    private class ProgressFileRequestBody(
        private val file: File,
        private val mediaType: MediaType,
        private val clock: () -> Long,
        private val onProgress: (bytesTransferred: Long, totalBytes: Long) -> Unit
    ) : RequestBody() {
        override fun contentType(): MediaType = mediaType

        override fun contentLength(): Long = file.length()

        override fun writeTo(sink: BufferedSink) {
            val total = file.length()
            var transferred = 0L
            var lastReportedBytes = 0L
            var lastReportedAt = clock()
            onProgress(0L, total)
            file.source().use { source ->
                while (true) {
                    val read = source.read(sink.buffer, BACKUP_STREAM_BUFFER_SIZE.toLong())
                    if (read == -1L) break
                    transferred += read
                    sink.emitCompleteSegments()
                    val now = clock()
                    val reachedEnd = total > 0L && transferred >= total
                    if (reachedEnd ||
                        transferred - lastReportedBytes >= PROGRESS_REPORT_MIN_BYTES ||
                        now - lastReportedAt >= PROGRESS_REPORT_MIN_INTERVAL_MS
                    ) {
                        lastReportedBytes = transferred
                        lastReportedAt = now
                        onProgress(transferred, total)
                    }
                }
            }
            if (transferred != lastReportedBytes) {
                onProgress(transferred, total)
            }
        }
    }

    private fun verifyWebDavParentDirectoryExists(
        parentDirUrl: String,
        username: String,
        password: String,
        onCallCreated: (Call) -> Unit
    ): Result<Unit> {
        fun checkDirectoryResponse(code: Int, allowFallback: Boolean): Result<Unit>? {
            return when (code) {
                200, 204, 207 -> Result.success(Unit)
                405, 501 -> if (allowFallback) null else error(formatWebDavHttpError(code, "WebDAV 父目录校验失败"))
                else -> error(formatWebDavHttpError(code, "WebDAV 父目录校验失败"))
            }
        }

        val propfindReq = buildWebDavRequestBuilder(parentDirUrl, username, password)
            .header("Depth", "0")
            .method("PROPFIND", ByteArray(0).toRequestBody(null))
            .build()
        val propfindCall = httpClient.newCall(propfindReq)
        onCallCreated(propfindCall)
        propfindCall.execute().use { resp ->
            checkDirectoryResponse(resp.code, allowFallback = true)?.let { return it }
        }

        val headReq = buildWebDavRequestBuilder(parentDirUrl, username, password).head().build()
        val headCall = httpClient.newCall(headReq)
        onCallCreated(headCall)
        headCall.execute().use { resp ->
            checkDirectoryResponse(resp.code, allowFallback = true)?.let { return it }
        }

        val optionsReq = buildWebDavRequestBuilder(parentDirUrl, username, password)
            .method("OPTIONS", null)
            .build()
        val optionsCall = httpClient.newCall(optionsReq)
        onCallCreated(optionsCall)
        optionsCall.execute().use { resp ->
            return checkDirectoryResponse(resp.code, allowFallback = false)!!
        }
    }

    /**
     * Verifies WebDAV reachability, authentication, and parent directory existence without writing
     * or overwriting remote data.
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
                    response.isSuccessful -> Result.success(Unit)
                    response.code == 404 -> {
                        val parentDirUrl = resolveWebDavParentDirectoryUrl(targetUrl)
                        verifyWebDavParentDirectoryExists(
                            parentDirUrl = parentDirUrl,
                            username = username,
                            password = password,
                            onCallCreated = onCallCreated
                        )
                    }
                    else -> error(formatWebDavHttpError(response.code, "WebDAV 连接失败"))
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
     * guarded by a pre-upload `HEAD` ETag / Last-Modified check, tiered transfer timeouts,
     * throttled byte progress reporting, and guaranteed `finally` temp cleanup.
     */
    suspend fun uploadBackupToWebDav(
        url: String,
        username: String,
        password: String,
        forceOverwrite: Boolean = false,
        onStageChanged: (String) -> Unit = {},
        onProgress: (bytesTransferred: Long, totalBytes: Long) -> Unit = { _, _ -> },
        onCallCreated: (Call) -> Unit = {}
    ): Result<WebDavUploadOutcome> = withContext(Dispatchers.IO) {
        val tempFile = File(context.cacheDir, WEBDAV_UPLOAD_TEMP_FILE_NAME)
        val activeTempPath = registerActiveBackupTempPath(tempFile)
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
                        else -> {
                            error(formatWebDavHttpError(headResp.code, "WebDAV 检查远端状态失败"))
                        }
                    }
                }
            }

            coroutineContext.ensureActive()
            onStageChanged("正在打包")
            FileOutputStream(tempFile).use { exportBackupToStream(it).getOrThrow() }

            coroutineContext.ensureActive()
            onStageChanged("正在上传")
            val requestBody = ProgressFileRequestBody(
                file = tempFile,
                mediaType = "application/octet-stream".toMediaType(),
                clock = clock,
                onProgress = onProgress
            )
            val putReq = buildWebDavRequestBuilder(targetUrl, username, password)
                .put(requestBody)
                .build()
            val putCall = transferHttpClient.newCall(putReq)
            onCallCreated(putCall)
            val newSyncToken = putCall.execute().use { response ->
                if (!response.isSuccessful) {
                    error(formatWebDavHttpError(response.code, "WebDAV 上传失败"))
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
            try {
                if (tempFile.exists()) {
                    tempFile.delete()
                }
            } finally {
                unregisterActiveBackupTempPath(activeTempPath)
            }
        }
    }

    /**
     * Downloads `.inkpaper` backup from WebDAV into an isolated staging directory for preview &
     * user confirmation before applying any local DB/filesDir changes, using tiered transfer
     * timeouts and throttled byte progress reporting.
     */
    suspend fun downloadBackupFromWebDavForStaging(
        url: String,
        username: String,
        password: String,
        onStageChanged: (String) -> Unit = {},
        onProgress: (bytesTransferred: Long, totalBytes: Long) -> Unit = { _, _ -> },
        onCallCreated: (Call) -> Unit = {}
    ): Result<StagedBackupRestore> = withContext(Dispatchers.IO) {
        val tempDownloadFile = File(context.cacheDir, "${WEBDAV_DOWNLOAD_TEMP_PREFIX}${UUID.randomUUID()}.inkpaper")
        val activeDownloadPath = registerActiveBackupTempPath(tempDownloadFile)
        try {
            val targetUrl = resolveWebDavTargetUrl(url)
            onStageChanged("正在下载")
            val req = buildWebDavRequestBuilder(targetUrl, username, password).get().build()
            val call = transferHttpClient.newCall(req)
            onCallCreated(call)
            val remoteToken = call.execute().use { response ->
                if (!response.isSuccessful) {
                    error(formatWebDavHttpError(response.code, "WebDAV 下载失败"))
                }
                val token = extractRemoteSyncToken(
                    response.header("ETag"),
                    response.header("Last-Modified")
                )
                val body = response.body ?: error("空响应内容")
                val totalBytes = body.contentLength().takeIf { it > 0L }
                    ?: response.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0L }
                    ?: -1L
                onProgress(0L, totalBytes)
                var downloaded = 0L
                var lastReportedBytes = 0L
                var lastReportedAt = clock()
                body.byteStream().use { input ->
                    BufferedOutputStream(FileOutputStream(tempDownloadFile)).use { output ->
                        val buffer = ByteArray(BACKUP_STREAM_BUFFER_SIZE)
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            val now = clock()
                            val reachedEnd = totalBytes > 0L && downloaded >= totalBytes
                            if (reachedEnd ||
                                downloaded - lastReportedBytes >= PROGRESS_REPORT_MIN_BYTES ||
                                now - lastReportedAt >= PROGRESS_REPORT_MIN_INTERVAL_MS
                            ) {
                                lastReportedBytes = downloaded
                                lastReportedAt = now
                                onProgress(downloaded, totalBytes)
                            }
                        }
                        output.flush()
                    }
                }
                if (downloaded != lastReportedBytes) {
                    onProgress(downloaded, totalBytes)
                }
                token
            }
            coroutineContext.ensureActive()
            onStageChanged("正在预检")
            FileInputStream(tempDownloadFile).use { fileStream ->
                stageBackupForRestore(
                    inputStream = fileStream,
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
        } finally {
            try {
                if (tempDownloadFile.exists()) {
                    tempDownloadFile.delete()
                }
            } finally {
                unregisterActiveBackupTempPath(activeDownloadPath)
            }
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
        return applyStagedBackup(staged, strategy).map { it.appliedJournalCount }
    }
}
