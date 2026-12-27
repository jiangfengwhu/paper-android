package com.example.data.local

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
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
import java.util.concurrent.TimeUnit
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

data class DeletedPagesSnapshot(
    val journalId: String,
    val deletedPages: List<PageEntity>,
    val autoCreatedReplacementPageId: String? = null
)

class InkPaperRepository(
    private val context: Context,
    private val dao: InkPaperDao,
    val preferences: PreferencesRepository
) {
    val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val pageContentAdapter = moshi.adapter(PageContent::class.java)
    private val backupAdapter = moshi.adapter(InkPaperBackupPayload::class.java)

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    val activeJournals: Flow<List<JournalEntity>> = dao.observeActiveJournals()
    val trashedJournals: Flow<List<JournalEntity>> = dao.observeTrashedJournals()
    val journalPageCounts: Flow<List<JournalPageCount>> = dao.observeJournalPageCounts()
    val allPages: Flow<List<PageEntity>> = dao.observeAllPages()

    fun observePages(journalId: String): Flow<List<PageEntity>> =
        dao.observePagesForJournal(journalId)

    fun observePage(pageId: String): Flow<PageEntity?> =
        dao.observePage(pageId)

    suspend fun ensureSeededAndPurgeTrash() = withContext(Dispatchers.IO) {
        val thirtyDaysAgo = System.currentTimeMillis() - 30L * 24L * 60L * 60L * 1000L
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
        val now = System.currentTimeMillis()
        val updated = journal.copy(
            title = newTitle.ifBlank { journal.title },
            coverType = newCoverType,
            coverValue = newCoverValue,
            defaultTemplate = newTemplate?.name ?: journal.defaultTemplate,
            updatedAt = now
        )
        dao.updateJournal(updated)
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
    }

    suspend fun createPage(
        journalId: String,
        template: PaperTemplate? = null,
        insertAfterIndex: Int? = null
    ): PageEntity = withContext(Dispatchers.IO) {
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
        val reindexed = existingPages.toMutableList().apply { add(insertIndex, newPage) }
            .mapIndexed { idx, p -> p.copy(pageIndex = idx) }
        dao.upsertPages(reindexed)
        journal?.let { dao.updateJournal(it.copy(updatedAt = now)) }
        newPage
    }

    suspend fun duplicatePage(page: PageEntity): PageEntity = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val existing = dao.getPagesForJournalOnce(page.journalId)
        val copy = page.copy(
            id = "p_${UUID.randomUUID()}",
            title = "${page.title} 副本",
            updatedAt = now
        )
        val insertAt = (page.pageIndex + 1).coerceIn(0, existing.size)
        val reindexed = existing.toMutableList().apply { add(insertAt, copy) }
            .mapIndexed { idx, p -> p.copy(pageIndex = idx) }
        dao.upsertPages(reindexed)
        copy
    }

    suspend fun deletePage(page: PageEntity) {
        deletePagesWithSnapshot(listOf(page))
    }

    suspend fun deletePagesWithSnapshot(pages: List<PageEntity>): DeletedPagesSnapshot = withContext(Dispatchers.IO) {
        if (pages.isEmpty()) {
            return@withContext DeletedPagesSnapshot(journalId = "", deletedPages = emptyList())
        }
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
            return@withContext DeletedPagesSnapshot(journalId = journalId, deletedPages = emptyList())
        }

        snapshots.forEach { dao.deletePageById(it.id) }
        val remaining = dao.getPagesForJournalOnce(journalId)
        val replacementPageId = if (remaining.isEmpty()) {
            createPage(journalId).id
        } else {
            dao.upsertPages(remaining.mapIndexed { idx, p -> p.copy(pageIndex = idx) })
            null
        }
        DeletedPagesSnapshot(
            journalId = journalId,
            deletedPages = snapshots,
            autoCreatedReplacementPageId = replacementPageId
        )
    }

    suspend fun restoreDeletedPages(snapshot: DeletedPagesSnapshot) = withContext(Dispatchers.IO) {
        if (snapshot.deletedPages.isEmpty() || snapshot.journalId.isBlank()) return@withContext
        val journal = dao.getJournalById(snapshot.journalId) ?: return@withContext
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

        if (pagesToRestore.isEmpty()) return@withContext

        pagesToRestore.forEach { restored ->
            val insertAt = restored.pageIndex.coerceIn(0, currentPages.size)
            currentPages.add(insertAt, restored)
        }

        val now = System.currentTimeMillis()
        val reindexed = currentPages.mapIndexed { idx, page ->
            page.copy(pageIndex = idx)
        }
        dao.upsertPages(reindexed)
        dao.updateJournal(journal.copy(updatedAt = now))
    }

    suspend fun reorderPages(journalId: String, orderedPageIds: List<String>) = withContext(Dispatchers.IO) {
        val existing = dao.getPagesForJournalOnce(journalId).associateBy { it.id }
        val updated = orderedPageIds.mapIndexedNotNull { idx, id ->
            existing[id]?.copy(pageIndex = idx)
        }
        dao.upsertPages(updated)
    }

    suspend fun movePageToJournal(page: PageEntity, targetJournalId: String) = withContext(Dispatchers.IO) {
        if (page.journalId == targetJournalId) return@withContext
        val now = System.currentTimeMillis()
        val targetPages = dao.getPagesForJournalOnce(targetJournalId)
        val moved = page.copy(
            journalId = targetJournalId,
            pageIndex = targetPages.size,
            updatedAt = now
        )
        dao.upsertPage(moved)
        val sourceRemaining = dao.getPagesForJournalOnce(page.journalId)
        if (sourceRemaining.isEmpty()) {
            createPage(page.journalId)
        } else {
            dao.upsertPages(sourceRemaining.mapIndexed { idx, p -> p.copy(pageIndex = idx) })
        }
    }

    suspend fun savePageContent(pageId: String, content: PageContent) = withContext(Dispatchers.IO) {
        val json = serializePageContent(content)
        dao.updatePageContent(pageId, json, System.currentTimeMillis())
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
                val aspect = if (opts.outWidth > 0 && opts.outHeight > 0) {
                    opts.outWidth.toFloat() / opts.outHeight.toFloat()
                } else {
                    1f
                }
                dest.absolutePath to aspect
            }.getOrNull()
        }

    /**
     * Builds a self-contained `.inkpaper` ZIP backup archive containing all journals, pages,
     * custom covers, and collage photos.
     */
    suspend fun exportBackupToStream(outputStream: OutputStream): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val journals = dao.getAllJournalsOnce()
            val pages = dao.getAllPagesOnce()
            val payload = InkPaperBackupPayload(
                exportedAt = System.currentTimeMillis(),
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

                listOf("covers", "collage").forEach { dirName ->
                    val dir = File(context.filesDir, dirName)
                    dir.listFiles()?.forEach { file ->
                        if (file.isFile) {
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
     * Restores a `.inkpaper` ZIP backup archive into local Room DB & app storage.
     */
    suspend fun importBackupFromStream(inputStream: InputStream): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            var jsonString: String? = null
            val restoredFiles = mutableMapOf<String, String>()

            ZipInputStream(BufferedInputStream(inputStream)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val name = entry.name
                    when {
                        name == "library.json" -> {
                            jsonString = zis.readBytes().toString(Charsets.UTF_8)
                        }
                        name.startsWith("assets/") && !entry.isDirectory -> {
                            val rel = name.removePrefix("assets/")
                            if (!rel.contains("..")) {
                                val outFile = File(context.filesDir, rel)
                                outFile.parentFile?.mkdirs()
                                FileOutputStream(outFile).use { fos -> zis.copyTo(fos) }
                                restoredFiles[outFile.name] = outFile.absolutePath
                            }
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }

            val raw = jsonString ?: error("备份文件损坏：未找到 library.json")
            val payload = backupAdapter.fromJson(raw) ?: error("备份数据解析失败")

            val journals = payload.journals.map { dto ->
                val resolvedCover = if (dto.coverType == "CUSTOM_PHOTO") {
                    val fileName = File(dto.coverValue).name
                    restoredFiles[fileName] ?: dto.coverValue
                } else dto.coverValue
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
            val pages = payload.pages.map { dto ->
                val parsed = parsePageContent(dto.contentJson)
                val updatedPhotos = parsed.photos.map { photo ->
                    val fName = File(photo.filePath).name
                    photo.copy(filePath = restoredFiles[fName] ?: photo.filePath)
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

            dao.upsertJournals(journals)
            dao.upsertPages(pages)
            journals.size
        }
    }

    /**
     * Real WebDAV upload of `.inkpaper` backup package via OkHttp PUT (for Jianguoyun / NAS).
     */
    suspend fun uploadBackupToWebDav(
        url: String,
        username: String,
        password: String
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanUrl = url.trim().trimEnd('/')
            require(cleanUrl.startsWith("http://") || cleanUrl.startsWith("https://")) {
                "请输入有效的 WebDAV 地址（需包含 https://）"
            }
            val tempFile = File(context.cacheDir, "inkpaper_webdav_upload.inkpaper")
            FileOutputStream(tempFile).use { exportBackupToStream(it).getOrThrow() }

            val targetUrl = if (cleanUrl.endsWith(".inkpaper")) cleanUrl else "$cleanUrl/InkPaper_Backup.inkpaper"
            val reqBuilder = Request.Builder()
                .url(targetUrl)
                .put(tempFile.asRequestBody("application/octet-stream".toMediaType()))
            if (username.isNotBlank()) {
                reqBuilder.header("Authorization", Credentials.basic(username, password))
            }
            httpClient.newCall(reqBuilder.build()).execute().use { response ->
                tempFile.delete()
                if (!response.isSuccessful) {
                    error("WebDAV 上传失败 (HTTP ${response.code})")
                }
                "已同步至 WebDAV：$targetUrl"
            }
        }
    }

    suspend fun downloadBackupFromWebDav(
        url: String,
        username: String,
        password: String
    ): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanUrl = url.trim().trimEnd('/')
            require(cleanUrl.startsWith("http://") || cleanUrl.startsWith("https://")) {
                "请输入有效的 WebDAV 地址"
            }
            val targetUrl = if (cleanUrl.endsWith(".inkpaper")) cleanUrl else "$cleanUrl/InkPaper_Backup.inkpaper"
            val reqBuilder = Request.Builder().url(targetUrl).get()
            if (username.isNotBlank()) {
                reqBuilder.header("Authorization", Credentials.basic(username, password))
            }
            httpClient.newCall(reqBuilder.build()).execute().use { response ->
                if (!response.isSuccessful) {
                    error("WebDAV 下载失败 (HTTP ${response.code})")
                }
                val stream = response.body?.byteStream() ?: error("空响应内容")
                importBackupFromStream(stream).getOrThrow()
            }
        }
    }
}
