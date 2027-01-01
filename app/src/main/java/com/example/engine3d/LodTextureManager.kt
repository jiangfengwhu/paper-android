package com.example.engine3d

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.opengl.GLES30
import android.opengl.GLUtils
import com.example.data.local.JournalEntity
import com.example.data.local.PageEntity
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.engine.ExportEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.LinkedHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.ensureActive

internal data class TextureFilterSpec(
    val minFilter: Int,
    val magFilter: Int,
    val generateMipmap: Boolean,
    val maxAnisotropyCap: Float
)

internal interface GlTextureOps {
    val filterSpec: TextureFilterSpec
        get() = DEFAULT_TEXTURE_FILTER_SPEC

    fun uploadBitmap(bitmap: Bitmap, recycle: Boolean): Int
    fun deleteTextures(textureIds: IntArray)
    fun resetContextCache() = Unit

    companion object {
        const val GL_TEXTURE_MAX_ANISOTROPY_EXT = 0x84FE
        const val GL_MAX_TEXTURE_MAX_ANISOTROPY_EXT = 0x84FF
        const val MAX_ANISOTROPY_CAP = 4f

        val DEFAULT_TEXTURE_FILTER_SPEC = TextureFilterSpec(
            minFilter = GLES30.GL_LINEAR_MIPMAP_LINEAR,
            magFilter = GLES30.GL_LINEAR,
            generateMipmap = true,
            maxAnisotropyCap = MAX_ANISOTROPY_CAP
        )
    }
}

internal class AnisotropyCapabilityCache(
    private val queryExtensions: () -> String? = {
        runCatching { GLES30.glGetString(GLES30.GL_EXTENSIONS) }.getOrNull()
    },
    private val queryMaxAnisotropy: () -> Float = {
        val maxAnisoBuf = FloatArray(1)
        GLES30.glGetFloatv(GlTextureOps.GL_MAX_TEXTURE_MAX_ANISOTROPY_EXT, maxAnisoBuf, 0)
        maxAnisoBuf[0]
    }
) {
    @Volatile private var cachedAnisotropyChecked: Boolean = false
    @Volatile private var cachedMaxAnisotropy: Float = 0f

    fun resolveTargetAnisotropy(maxCap: Float): Float? {
        if (maxCap <= 1f) return null
        if (!cachedAnisotropyChecked) {
            cachedAnisotropyChecked = true
            val extensions = queryExtensions()
            cachedMaxAnisotropy = if (extensions != null && extensions.contains("GL_EXT_texture_filter_anisotropic")) {
                val hwMax = queryMaxAnisotropy()
                if (hwMax.isFinite() && hwMax > 1f) hwMax else 0f
            } else {
                0f
            }
        }
        val hwMax = cachedMaxAnisotropy
        return if (hwMax > 1f) hwMax.coerceAtMost(maxCap) else null
    }

    fun reset() {
        cachedAnisotropyChecked = false
        cachedMaxAnisotropy = 0f
    }
}

internal object AndroidGlTextureOps : GlTextureOps {
    override val filterSpec: TextureFilterSpec = GlTextureOps.DEFAULT_TEXTURE_FILTER_SPEC
    internal val anisotropyCache: AnisotropyCapabilityCache = AnisotropyCapabilityCache()

    override fun uploadBitmap(bitmap: Bitmap, recycle: Boolean): Int {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        val texId = ids[0]
        if (texId == 0) {
            if (recycle && !bitmap.isRecycled) bitmap.recycle()
            return 0
        }
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, filterSpec.minFilter)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, filterSpec.magFilter)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        applyAnisotropicFilteringIfSupported(filterSpec.maxAnisotropyCap)
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)
        if (filterSpec.generateMipmap) {
            GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        }
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        if (recycle && !bitmap.isRecycled) bitmap.recycle()
        return texId
    }

    private fun applyAnisotropicFilteringIfSupported(maxCap: Float) {
        val target = anisotropyCache.resolveTargetAnisotropy(maxCap) ?: return
        GLES30.glTexParameterf(GLES30.GL_TEXTURE_2D, GlTextureOps.GL_TEXTURE_MAX_ANISOTROPY_EXT, target)
    }

    override fun resetContextCache() {
        anisotropyCache.reset()
    }

    override fun deleteTextures(textureIds: IntArray) {
        if (textureIds.isNotEmpty()) {
            GLES30.glDeleteTextures(textureIds.size, textureIds, 0)
        }
    }
}

/**
 * 3-Tier LOD GPU Texture Pool (Anti-OOM Streaming Manager):
 * - L0 Covers (512x700): Bounded LRU GPU texture pool (default max 16) keyed by stable `cover_<journalId>`.
 * - L0 Pages (360x270): Bounded LRU GPU texture pool (default max 64) keyed by stable `p0_<pageId>` for Shelf & Grid overview.
 * - L1 (960x720 high-res spread): Dynamically sized LRU GPU texture pool (default 20, hard-capped at 24) keyed by
 *   stable `p1_43_<pageId>` / `p1_vp_<pageId>` for active Fan ±2 window & visible Grid working set; automatically queues
 *   `glDeleteTextures` on eviction, metadata replacement, and page invalidation so VRAM stays strictly bounded.
 * - L2 (Full-res 2D Drawing Canvas): Handled by DrawingSurfaceView; exiting Canvas invalidates the page ID
 *   so old GPU handles are deleted on the GL thread and the latest strokes immediately re-rasterize.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LodTextureManager internal constructor(
    private val context: Context,
    private val parsePageContent: (String) -> PageContent,
    private val onTextureReady: () -> Unit,
    private val glOps: GlTextureOps = AndroidGlTextureOps,
    private val coroutineDispatcher: CoroutineDispatcher =
        Dispatchers.Default.limitedParallelism(DEFAULT_RASTER_PARALLELISM),
    private val maxL0Capacity: Int = DEFAULT_MAX_L0_CAPACITY,
    private val maxL1Capacity: Int = DEFAULT_MAX_L1_CAPACITY,
    private val coverRenderer: (Context, JournalEntity) -> Bitmap = { ctx, journal ->
        CoverBitmapFactory.renderJournalCover(ctx, journal, width = 512, height = 700)
    },
    private val pageRenderer: (Context, PageContent, PaperTemplate, Boolean, Int, Int) -> Bitmap =
        { ctx, content, tmpl, grainEnabled, width, height ->
            ExportEngine.renderPageToBitmap(
                context = ctx,
                content = content,
                template = tmpl,
                grainEnabled = grainEnabled,
                width = width,
                height = height,
                isSpreadGutter = false
            )
        },
    private val maxL0CoverCapacity: Int = maxL0Capacity.coerceAtMost(DEFAULT_MAX_L0_COVER_CAPACITY),
    private val maxPendingUploads: Int = DEFAULT_MAX_PENDING_UPLOADS
) {
    constructor(
        context: Context,
        parsePageContent: (String) -> PageContent,
        onTextureReady: () -> Unit
    ) : this(
        context = context,
        parsePageContent = parsePageContent,
        onTextureReady = onTextureReady,
        glOps = AndroidGlTextureOps
    )

    private val scopeLock = Any()
    private var isAttached: Boolean = true
    private var scope: CoroutineScope = createScope()

    /**
     * Immutable per-frame snapshot of the active 3D viewport page window synced from [Paper3DTextureView].
     * - [zoomTargetPageId] has highest upload priority (rank 0).
     * - [focusedPageId] has second-highest upload priority (rank 1).
     * - [visiblePageDistances] maps currently visible page IDs to their distance from viewport center (smaller = higher priority, rank 2).
     * - [prefetchPageDistances] maps adjacent hysteresis buffer page IDs to their distance from viewport center (rank 3).
     * Pages absent from all four fields are considered offscreen and have their in-flight rasterization jobs cancelled
     * and queued pending uploads pruned before consuming the per-frame GL upload budget.
     */
    data class ActivePageWindow(
        val visiblePageDistances: Map<String, Float> = emptyMap(),
        val prefetchPageDistances: Map<String, Float> = emptyMap(),
        val focusedPageId: String? = null,
        val zoomTargetPageId: String? = null
    ) {
        fun containsPage(pageId: String): Boolean =
            pageId == zoomTargetPageId ||
                pageId == focusedPageId ||
                pageId in visiblePageDistances ||
                pageId in prefetchPageDistances
    }

    private class TrackedPageJob(
        val job: Job,
        val flightKeys: List<String>,
        val enqueuedFlag: AtomicBoolean
    )

    private data class CachedTexture(
        val texId: Int,
        val signature: String,
        val aspectBucket: Int = 0,
        val invalidationGeneration: Long = 0L
    )

    private data class PendingUpload(
        val key: String,
        val signature: String,
        val inFlightKey: String,
        val tier: Int, // TIER_L0_COVER, TIER_L0_PAGE, TIER_L1_PAGE
        val bitmap: Bitmap,
        val pageId: String? = null,
        val aspectBucket: Int = 0,
        val invalidationGeneration: Long = 0L,
        val isViewportAspect: Boolean = false,
        val enqueueSeq: Long = 0L
    )

    private val pendingUploadLock = Any()
    private val effectiveMaxPendingUploads: Int = maxPendingUploads.coerceAtLeast(1)
    private val pendingUploads = ArrayList<PendingUpload>(effectiveMaxPendingUploads + 1)
    private val enqueueSequence = AtomicLong(0L)
    @Volatile private var activePageWindow: ActivePageWindow? = null

    private val inFlightKeys = ConcurrentHashMap.newKeySet<String>()
    private val inFlightPageJobs = ConcurrentHashMap<String, MutableSet<TrackedPageJob>>()
    private val inFlightCoverJobs = ConcurrentHashMap<String, MutableSet<Job>>()
    private val latestRequestedSignatures = ConcurrentHashMap<String, String>()
    private val cachedL1Signatures = ConcurrentHashMap<String, String>()
    private val invalidationGenerations = ConcurrentHashMap<String, Long>()
    private val coverInvalidationGenerations = ConcurrentHashMap<String, Long>()
    private val pendingInvalidatedPageIds = ConcurrentLinkedQueue<String>()
    private val pendingInvalidatedCoverJournalIds = ConcurrentLinkedQueue<String>()
    private val pendingTextureDeletes = ConcurrentLinkedQueue<Int>()

    private val effectiveMaxL0CoverCapacity: Int = maxL0CoverCapacity.coerceAtLeast(1)
    private val effectiveMaxL0PageCapacity: Int = maxL0Capacity.coerceAtLeast(1)
    private val baseL1Capacity: Int = maxL1Capacity.coerceIn(1, MAX_L1_CAPACITY_CAP)
    @Volatile private var effectiveMaxL1Capacity: Int = baseL1Capacity

    // GL-thread-only LRU maps (access-ordered, keyed by stable entity IDs)
    private val l0CoverTextures = object : LinkedHashMap<String, CachedTexture>(effectiveMaxL0CoverCapacity + 4, 0.75f, true) {}
    private val l0PageTextures = object : LinkedHashMap<String, CachedTexture>(effectiveMaxL0PageCapacity + 16, 0.75f, true) {}
    private val l1Textures = object : LinkedHashMap<String, CachedTexture>(MAX_L1_CAPACITY_CAP + 4, 0.75f, true) {}

    @Volatile private var viewportAspectRatio: Float = DEFAULT_L1_ASPECT

    data class ResolvedPageTexture(
        val texId: Int,
        val aspectRatio: Float
    )

    var whiteFallbackTex: Int = 0
        private set
    var paperEdgeTex: Int = 0
        private set
    var endpaperTex: Int = 0
        private set
    var coverBadgeTex: Int = 0
        private set
    var selectRingBadgeTex: Int = 0
        private set
    var selectCheckedBadgeTex: Int = 0
        private set

    val currentMaxL1Capacity: Int
        get() = effectiveMaxL1Capacity

    internal val l0CoverCacheSize: Int
        get() = l0CoverTextures.size

    internal val l0PageCacheSize: Int
        get() = l0PageTextures.size

    internal val l0CacheSize: Int
        get() = l0CoverTextures.size + l0PageTextures.size

    internal val l1CacheSize: Int
        get() = l1Textures.size

    internal var l0CoverEvictionCount: Int = 0
        private set

    internal var l0PageEvictionCount: Int = 0
        private set

    internal var l1EvictionCount: Int = 0
        private set

    internal val pendingDeleteCount: Int
        get() = pendingTextureDeletes.size

    internal val pendingUploadCount: Int
        get() = synchronized(pendingUploadLock) { pendingUploads.size }

    internal val maxPendingUploadCapacity: Int
        get() = effectiveMaxPendingUploads

    internal var cancelledOffscreenJobCount: Int = 0
        private set

    internal var discardedOffscreenUploadCount: Int = 0
        private set

    internal var evictedOverflowUploadCount: Int = 0
        private set

    internal val inFlightKeyCount: Int
        get() = inFlightKeys.size

    fun hasPendingUploads(): Boolean = synchronized(pendingUploadLock) { pendingUploads.isNotEmpty() }

    /**
     * Synchronizes the current active viewport window (visible pages, prefetch hysteresis buffer,
     * focused page, and zoom target page) from [Paper3DTextureView] on the GL thread.
     * Immediately cancels any in-flight background rasterization jobs for pages that have left the active window.
     */
    fun updateActivePageWindow(window: ActivePageWindow) {
        activePageWindow = window
        cancelOffscreenPageJobs(window)
    }

    /**
     * Clears the active viewport window filter (restoring untracked mode where all pages are treated as active).
     */
    fun clearActivePageWindow() {
        activePageWindow = null
    }

    private fun isPageActiveOrUntracked(pageId: String, window: ActivePageWindow? = activePageWindow): Boolean =
        window == null || window.containsPage(pageId)

    private fun cancelOffscreenPageJobs(window: ActivePageWindow) {
        val iterator = inFlightPageJobs.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            val pageId = entry.key
            if (!window.containsPage(pageId)) {
                val jobs = inFlightPageJobs.remove(pageId) ?: continue
                for (tracked in jobs) {
                    if (tracked.job.isActive) {
                        tracked.job.cancel()
                        cancelledOffscreenJobCount++
                    }
                    if (!tracked.enqueuedFlag.get()) {
                        for (flightKey in tracked.flightKeys) {
                            inFlightKeys.remove(flightKey)
                        }
                    }
                }
            }
        }
    }

    internal val isScopeActive: Boolean
        get() = synchronized(scopeLock) { isAttached && scope.isActive }

    internal val textureFilterSpec: TextureFilterSpec
        get() = glOps.filterSpec

    /**
     * Dynamically aligns the L1 LRU pool capacity with the active 3D grid working set plus [headroom],
     * while staying strictly bounded within `[baseL1Capacity, MAX_L1_CAPACITY_CAP]` so VRAM never grows unbounded.
     */
    fun updateL1CapacityForWorkingSet(
        workingSetSize: Int,
        headroom: Int = DEFAULT_L1_HEADROOM
    ): Int {
        val desired = (workingSetSize.coerceAtLeast(0) + headroom.coerceAtLeast(0))
            .coerceIn(baseL1Capacity, MAX_L1_CAPACITY_CAP)
        effectiveMaxL1Capacity = desired
        return desired
    }

    private fun createScope(): CoroutineScope =
        CoroutineScope(SupervisorJob() + coroutineDispatcher)

    /**
     * Starts or restores background texture loading when the hosting TextureView attaches to a window.
     * Safe to call repeatedly across detach/reattach cycles.
     */
    fun attach() {
        synchronized(scopeLock) {
            isAttached = true
            if (!scope.isActive) {
                scope = createScope()
            }
        }
    }

    /**
     * Cancels active in-flight decode/rasterization jobs when the hosting TextureView detaches from a window,
     * while keeping the manager reusable for subsequent [attach] calls.
     */
    fun detach() {
        synchronized(scopeLock) {
            isAttached = false
            scope.coroutineContext.cancelChildren()
        }
        inFlightKeys.clear()
        inFlightPageJobs.clear()
        inFlightCoverJobs.clear()
    }

    private fun trackPageJob(pageId: String, tracked: TrackedPageJob) {
        val jobs = inFlightPageJobs.computeIfAbsent(pageId) { ConcurrentHashMap.newKeySet() }
        jobs.add(tracked)
        tracked.job.invokeOnCompletion {
            jobs.remove(tracked)
            if (jobs.isEmpty()) {
                inFlightPageJobs.remove(pageId, jobs)
            }
        }
    }

    private fun trackCoverJob(journalId: String, job: Job) {
        val jobs = inFlightCoverJobs.computeIfAbsent(journalId) { ConcurrentHashMap.newKeySet() }
        jobs.add(job)
        job.invokeOnCompletion {
            jobs.remove(job)
            if (jobs.isEmpty()) {
                inFlightCoverJobs.remove(journalId, jobs)
            }
        }
    }

    private fun activeScopeOrNull(): CoroutineScope? = synchronized(scopeLock) {
        if (!isAttached) return null
        if (!scope.isActive) {
            scope = createScope()
        }
        scope
    }

    fun initSystemTextures() {
        glOps.resetContextCache()
        whiteFallbackTex = uploadBitmapToGl(CoverBitmapFactory.createSolidColorBitmap(Color.parseColor("#FAF8F2")), recycle = true)
        paperEdgeTex = uploadBitmapToGl(CoverBitmapFactory.createPaperBlockEdgeBitmap(256), recycle = true)
        endpaperTex = uploadBitmapToGl(CoverBitmapFactory.createEndpaperBitmap(256), recycle = true)
        coverBadgeTex = uploadBitmapToGl(CoverBitmapFactory.createCoverBadgeBitmap(160), recycle = true)
        selectRingBadgeTex = uploadBitmapToGl(CoverBitmapFactory.createSelectRingBadgeBitmap(128), recycle = true)
        selectCheckedBadgeTex = uploadBitmapToGl(CoverBitmapFactory.createSelectCheckedBadgeBitmap(128), recycle = true)
    }

    /**
     * Must be called once per frame on the EGL Render Thread before drawing.
     * Drains invalidated pages and queued GL deletions, then uploads at most [maxPerFrame] pending Bitmaps
     * so 120fps frame pacing never hitches!
     *
     * @return `true` if [pendingUploads] still has remaining bitmaps to upload on subsequent frames.
     */
    fun processPendingUploadsOnGlThread(maxPerFrame: Int = 2): Boolean {
        drainInvalidatedPagesOnGlThread()
        drainInvalidatedCoversOnGlThread()

        val window = activePageWindow
        pruneStalePendingUploadsOnGlThread(window)

        val uploadLimit = maxPerFrame.coerceAtLeast(1)
        var uploaded = 0
        while (uploaded < uploadLimit) {
            val item = pollHighestPriorityPendingUpload(window) ?: break
            inFlightKeys.remove(item.inFlightKey)
            if (item.bitmap.isRecycled) continue

            // Discard stale uploads superseded by a newer page invalidation, metadata signature, or offscreen shift
            if (isStaleUpload(item, window)) {
                if (isOffscreenPageUpload(item, window)) {
                    discardedOffscreenUploadCount++
                }
                item.bitmap.recycle()
                continue
            }

            val texId = uploadBitmapToGl(item.bitmap, recycle = true)
            if (texId == 0) continue

            val entry = CachedTexture(
                texId = texId,
                signature = item.signature,
                aspectBucket = item.aspectBucket,
                invalidationGeneration = item.invalidationGeneration
            )

            when (item.tier) {
                TIER_L0_COVER -> {
                    l0CoverTextures.put(item.key, entry)?.let { old -> enqueueTextureDelete(old.texId) }
                    evictExcessL0Covers()
                }
                TIER_L0_PAGE -> {
                    l0PageTextures.put(item.key, entry)?.let { old -> enqueueTextureDelete(old.texId) }
                    evictExcessL0Pages()
                }
                else -> {
                    l1Textures.put(item.key, entry)?.let { old -> enqueueTextureDelete(old.texId) }
                    cachedL1Signatures[item.key] = item.signature
                    evictExcessL1()
                }
            }
            uploaded++
        }

        if (l1Textures.size > effectiveMaxL1Capacity) {
            evictExcessL1()
        }
        drainPendingTextureDeletesOnGlThread()
        return hasPendingUploads()
    }

    private fun isOffscreenPageUpload(item: PendingUpload, window: ActivePageWindow?): Boolean {
        if (window == null) return false
        val pageId = item.pageId ?: return false
        return !window.containsPage(pageId)
    }

    private fun isStaleUpload(item: PendingUpload, window: ActivePageWindow? = activePageWindow): Boolean {
        if (item.tier == TIER_L0_COVER) {
            val journalId = item.key.removePrefix("cover_")
            val currentGen = coverInvalidationGenerations[journalId] ?: 0L
            if (item.invalidationGeneration < currentGen) return true
        }
        val pageId = item.pageId
        if (pageId != null) {
            val currentGen = invalidationGenerations[pageId] ?: 0L
            if (item.invalidationGeneration < currentGen) return true
            if (window != null && !window.containsPage(pageId)) return true
        }
        val latestSig = latestRequestedSignatures[item.key]
        if (latestSig != null && latestSig != item.signature) return true
        return false
    }

    /**
     * Lower rank value = higher upload priority.
     * - 0: Zoom target page (or viewport-aspect L1 when untracked)
     * - 1: Focused page
     * - 2: Visible pages (ordered by distance from viewport center) and shelf covers
     * - 3: Prefetch hysteresis buffer pages (ordered by distance from viewport center)
     * - 4: Stale or offscreen pages (always pruned/evicted first)
     */
    private fun computePriorityRank(item: PendingUpload, window: ActivePageWindow?): Int {
        if (isStaleUpload(item, window)) return PRIORITY_RANK_STALE_OR_OFFSCREEN
        if (window == null) {
            return if (item.isViewportAspect) PRIORITY_RANK_ZOOM_TARGET else PRIORITY_RANK_VISIBLE
        }
        val pageId = item.pageId ?: return PRIORITY_RANK_VISIBLE
        return when {
            pageId == window.zoomTargetPageId -> PRIORITY_RANK_ZOOM_TARGET
            pageId == window.focusedPageId -> PRIORITY_RANK_FOCUSED
            pageId in window.visiblePageDistances -> PRIORITY_RANK_VISIBLE
            pageId in window.prefetchPageDistances -> PRIORITY_RANK_PREFETCH
            else -> PRIORITY_RANK_STALE_OR_OFFSCREEN
        }
    }

    private fun computePriorityDistance(item: PendingUpload, window: ActivePageWindow?): Float {
        if (window == null) return 0f
        val pageId = item.pageId ?: return 0f
        return window.visiblePageDistances[pageId]
            ?: window.prefetchPageDistances[pageId]
            ?: Float.MAX_VALUE
    }

    private fun computeTierSubRank(item: PendingUpload): Int = when {
        item.isViewportAspect -> 0
        item.tier == TIER_L1_PAGE -> 1
        else -> 2
    }

    /**
     * Returns negative if [a] has higher upload priority than [b], positive if [b] has higher priority.
     */
    private fun compareUploadPriority(a: PendingUpload, b: PendingUpload, window: ActivePageWindow?): Int {
        val rankA = computePriorityRank(a, window)
        val rankB = computePriorityRank(b, window)
        if (rankA != rankB) return rankA - rankB

        if (window != null && (rankA == PRIORITY_RANK_VISIBLE || rankA == PRIORITY_RANK_PREFETCH)) {
            val distA = computePriorityDistance(a, window)
            val distB = computePriorityDistance(b, window)
            val distCmp = distA.compareTo(distB)
            if (distCmp != 0) return distCmp
        }

        if (window != null || rankA == PRIORITY_RANK_ZOOM_TARGET) {
            val tierA = computeTierSubRank(a)
            val tierB = computeTierSubRank(b)
            if (tierA != tierB) return tierA - tierB
        }

        return a.enqueueSeq.compareTo(b.enqueueSeq)
    }

    private fun pruneStalePendingUploadsOnGlThread(window: ActivePageWindow?) {
        var discarded: ArrayList<PendingUpload>? = null
        synchronized(pendingUploadLock) {
            var i = pendingUploads.size - 1
            while (i >= 0) {
                val item = pendingUploads[i]
                if (item.bitmap.isRecycled || isStaleUpload(item, window)) {
                    pendingUploads.removeAt(i)
                    val list = discarded ?: ArrayList<PendingUpload>().also { discarded = it }
                    list.add(item)
                }
                i--
            }
        }
        discarded?.forEach { item ->
            inFlightKeys.remove(item.inFlightKey)
            if (isOffscreenPageUpload(item, window)) {
                discardedOffscreenUploadCount++
            }
            if (!item.bitmap.isRecycled) {
                item.bitmap.recycle()
            }
        }
    }

    private fun pollHighestPriorityPendingUpload(window: ActivePageWindow?): PendingUpload? =
        synchronized(pendingUploadLock) {
            if (pendingUploads.isEmpty()) return null
            var bestIdx = 0
            var bestItem = pendingUploads[0]
            for (i in 1 until pendingUploads.size) {
                val candidate = pendingUploads[i]
                if (compareUploadPriority(candidate, bestItem, window) < 0) {
                    bestIdx = i
                    bestItem = candidate
                }
            }
            pendingUploads.removeAt(bestIdx)
        }

    /**
     * Enqueues [item] into the bounded priority queue.
     * - Immediately rejects & recycles stale/offscreen items.
     * - On capacity overflow, evicts the lowest-priority (offscreen/farthest) item and recycles its Bitmap
     *   outside [pendingUploadLock], or rejects [item] if it has lower priority than every queued item.
     * @return `true` if [item] was accepted into the queue.
     */
    private fun enqueuePendingUpload(item: PendingUpload): Boolean {
        val window = activePageWindow
        if (item.bitmap.isRecycled || isStaleUpload(item, window)) {
            inFlightKeys.remove(item.inFlightKey)
            if (isOffscreenPageUpload(item, window)) {
                discardedOffscreenUploadCount++
            }
            if (!item.bitmap.isRecycled) item.bitmap.recycle()
            return false
        }

        var evicted: PendingUpload? = null
        val accepted: Boolean
        synchronized(pendingUploadLock) {
            val currentWindow = activePageWindow
            if (isStaleUpload(item, currentWindow)) {
                evicted = item
                accepted = false
            } else if (pendingUploads.size < effectiveMaxPendingUploads) {
                pendingUploads.add(item)
                accepted = true
            } else {
                var worstIdx = 0
                var worstItem = pendingUploads[0]
                for (i in 1 until pendingUploads.size) {
                    val candidate = pendingUploads[i]
                    if (compareUploadPriority(candidate, worstItem, currentWindow) > 0) {
                        worstIdx = i
                        worstItem = candidate
                    }
                }
                val worstIsStale = isStaleUpload(worstItem, currentWindow)
                if (worstIsStale || compareUploadPriority(item, worstItem, currentWindow) < 0) {
                    pendingUploads[worstIdx] = item
                    evicted = worstItem
                    accepted = true
                } else {
                    evicted = item
                    accepted = false
                }
            }
        }

        evicted?.let { dropped ->
            inFlightKeys.remove(dropped.inFlightKey)
            if (dropped === item && isOffscreenPageUpload(dropped, activePageWindow)) {
                discardedOffscreenUploadCount++
            } else {
                evictedOverflowUploadCount++
            }
            if (!dropped.bitmap.isRecycled) {
                dropped.bitmap.recycle()
            }
        }
        return accepted
    }

    private fun buildCoverKey(journalId: String): String = "cover_$journalId"

    internal fun buildCoverSignature(journal: JournalEntity): String =
        "${journal.coverType}|${journal.coverValue}|${journal.title}|" +
            "${journal.coverCropScale}|${journal.coverCropOffsetX}|${journal.coverCropOffsetY}|" +
            "${journal.coverShowTitle}|${journal.coverSpineColorArgb ?: "auto"}"

    private fun buildL0PageKey(pageId: String): String = "p0_$pageId"

    private fun buildPageSignature(page: PageEntity): String =
        "${page.updatedAt}|${page.paperTemplate}|${page.paperGrainEnabled}"

    private fun buildL1Key(pageId: String, matchViewportAspect: Boolean): String {
        val ns = if (matchViewportAspect) "p1_vp" else "p1_43"
        return "${ns}_$pageId"
    }

    private fun buildL1Signature(page: PageEntity, aspectBucket: Int): String =
        "${page.updatedAt}|${page.paperTemplate}|${page.paperGrainEnabled}|ar$aspectBucket"

    private fun buildInFlightKey(stableKey: String, signature: String, generation: Long = 0L): String =
        "$stableKey#$signature#$generation"

    fun getCoverTexture(journal: JournalEntity): Int {
        val stableKey = buildCoverKey(journal.id)
        val signature = buildCoverSignature(journal)
        val gen = coverInvalidationGenerations[journal.id] ?: 0L
        latestRequestedSignatures[stableKey] = signature

        val cached = l0CoverTextures[stableKey]
        if (cached != null && cached.signature == signature && cached.invalidationGeneration == gen) {
            return cached.texId
        }

        val activeScope = activeScopeOrNull()
        val flightKey = buildInFlightKey(stableKey, signature, gen)
        if (activeScope != null && inFlightKeys.add(flightKey)) {
            val job = activeScope.launch {
                var bmp: Bitmap? = null
                try {
                    val rendered = coverRenderer(context, journal)
                    bmp = rendered
                    coroutineContext.ensureActive()
                    val accepted = enqueuePendingUpload(
                        PendingUpload(
                            key = stableKey,
                            signature = signature,
                            inFlightKey = flightKey,
                            tier = TIER_L0_COVER,
                            bitmap = rendered,
                            invalidationGeneration = gen,
                            enqueueSeq = enqueueSequence.incrementAndGet()
                        )
                    )
                    bmp = null
                    if (accepted) {
                        onTextureReady()
                    }
                } catch (ce: CancellationException) {
                    bmp?.let { if (!it.isRecycled) it.recycle() }
                    inFlightKeys.remove(flightKey)
                    throw ce
                } catch (_: Throwable) {
                    bmp?.let { if (!it.isRecycled) it.recycle() }
                    inFlightKeys.remove(flightKey)
                }
            }
            trackCoverJob(journal.id, job)
        }
        return cached?.texId ?: whiteFallbackTex
    }

    fun setViewportAspectRatio(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        setViewportAspectRatio(width.toFloat() / height.toFloat())
    }

    fun setViewportAspectRatio(aspectRatio: Float) {
        if (!aspectRatio.isFinite() || aspectRatio <= 0f) return
        viewportAspectRatio = aspectRatio.coerceIn(MIN_VIEWPORT_ASPECT, MAX_VIEWPORT_ASPECT)
    }

    internal fun currentViewportAspectRatio(): Float = viewportAspectRatio

    internal fun computeL1Dimensions(matchViewportAspect: Boolean = false): Pair<Int, Int> {
        val aspect = if (matchViewportAspect) viewportAspectRatio else DEFAULT_L1_ASPECT
        return if (aspect >= 1f) {
            val w = L1_MAX_DIMENSION
            val h = (w / aspect).toInt().coerceIn(L1_MIN_DIMENSION, L1_MAX_DIMENSION)
            w to h
        } else {
            val h = L1_MAX_DIMENSION
            val w = (h * aspect).toInt().coerceIn(L1_MIN_DIMENSION, L1_MAX_DIMENSION)
            w to h
        }
    }

    internal fun l1AspectBucket(matchViewportAspect: Boolean = false): Int {
        val (w, h) = computeL1Dimensions(matchViewportAspect)
        return ((w.toFloat() / h.toFloat()) * 100f).toInt().coerceAtLeast(1)
    }

    /**
     * Asynchronously pre-warms the viewport-aspect L1 texture for a page about to enter/exit
     * the 2D Drawing Canvas so the transition frame is immediately pixel-aligned with CanvasScreen.
     * Safe to call from either UI or GL thread; never evicts the 4:3 3D book page texture.
     */
    fun prewarmViewportPageTexture(page: PageEntity) {
        val (l1W, l1H) = computeL1Dimensions(matchViewportAspect = true)
        val aspectBucket = l1AspectBucket(matchViewportAspect = true)
        val l1Key = buildL1Key(page.id, matchViewportAspect = true)
        val l1Sig = buildL1Signature(page, aspectBucket)
        val gen = invalidationGenerations[page.id] ?: 0L
        latestRequestedSignatures[l1Key] = l1Sig

        if (cachedL1Signatures[l1Key] == l1Sig) return
        val activeScope = activeScopeOrNull() ?: return
        val flightKey = buildInFlightKey(l1Key, l1Sig, gen)
        if (inFlightKeys.add(flightKey)) {
            val enqueuedFlag = AtomicBoolean(false)
            val job = activeScope.launch {
                var bmp: Bitmap? = null
                try {
                    coroutineContext.ensureActive()
                    val content = parsePageContent(page.contentJson)
                    coroutineContext.ensureActive()
                    val tmpl = PaperTemplate.entries.firstOrNull { it.name == page.paperTemplate } ?: PaperTemplate.PURE_WHITE
                    val rendered = pageRenderer(context, content, tmpl, page.paperGrainEnabled, l1W, l1H)
                    bmp = rendered
                    coroutineContext.ensureActive()
                    val accepted = enqueuePendingUpload(
                        PendingUpload(
                            key = l1Key,
                            signature = l1Sig,
                            inFlightKey = flightKey,
                            tier = TIER_L1_PAGE,
                            bitmap = rendered,
                            pageId = page.id,
                            aspectBucket = aspectBucket,
                            invalidationGeneration = gen,
                            isViewportAspect = true,
                            enqueueSeq = enqueueSequence.incrementAndGet()
                        )
                    )
                    bmp = null
                    if (accepted) {
                        enqueuedFlag.set(true)
                        onTextureReady()
                    }
                } catch (ce: CancellationException) {
                    bmp?.let { if (!it.isRecycled) it.recycle() }
                    inFlightKeys.remove(flightKey)
                    throw ce
                } catch (_: Throwable) {
                    bmp?.let { if (!it.isRecycled) it.recycle() }
                    inFlightKeys.remove(flightKey)
                }
            }
            trackPageJob(page.id, TrackedPageJob(job = job, flightKeys = listOf(flightKey), enqueuedFlag = enqueuedFlag))
        }
    }

    /**
     * Returns best available GPU texture for a 3D book page (defaults to strict 4:3 geometry aspect
     * so Fan Spread & Grid cards render with 0% stretch across portrait, landscape, and tablet).
     * When [preferCachedHighRes] is true and [requestHighRes] is false, an already-resident fresh L1
     * texture is retained instead of downgrading to L0 (eliminates L1 -> L0 -> L1 flicker during fast flips).
     */
    fun getPageTexture(
        page: PageEntity,
        requestHighRes: Boolean,
        matchViewportAspect: Boolean = false,
        preferCachedHighRes: Boolean = false
    ): Int =
        getPageTextureWithAspect(
            page = page,
            requestHighRes = requestHighRes,
            matchViewportAspect = matchViewportAspect,
            preferCachedHighRes = preferCachedHighRes
        ).texId

    /**
     * Returns best available GPU texture along with the rasterized texture's true width/height aspect ratio.
     * Defaults to `matchViewportAspect = false` (4:3) for 3D book pages; pass `matchViewportAspect = true`
     * only for full-screen 2D Canvas zoom transitions so both texture sets coexist without evicting each other.
     */
    fun getPageTextureWithAspect(
        page: PageEntity,
        requestHighRes: Boolean,
        matchViewportAspect: Boolean = false,
        preferCachedHighRes: Boolean = false
    ): ResolvedPageTexture {
        val (l1W, l1H) = computeL1Dimensions(matchViewportAspect)
        val aspectBucket = l1AspectBucket(matchViewportAspect)
        val l1Aspect = l1W.toFloat() / l1H.toFloat()
        val l1Key = buildL1Key(page.id, matchViewportAspect = matchViewportAspect)
        val l1Sig = buildL1Signature(page, aspectBucket)
        val l0Key = buildL0PageKey(page.id)
        val l0Sig = buildPageSignature(page)
        val gen = invalidationGenerations[page.id] ?: 0L

        if (!requestHighRes && preferCachedHighRes && !matchViewportAspect) {
            val cachedL1 = l1Textures[l1Key]
            if (cachedL1 != null && cachedL1.signature == l1Sig && cachedL1.invalidationGeneration == gen) {
                return ResolvedPageTexture(cachedL1.texId, l1Aspect)
            }
        }

        if (requestHighRes) {
            latestRequestedSignatures[l1Key] = l1Sig
            val cachedL1 = l1Textures[l1Key]
            val l1Fresh = cachedL1 != null &&
                cachedL1.signature == l1Sig &&
                cachedL1.invalidationGeneration == gen
            if (l1Fresh) {
                return ResolvedPageTexture(cachedL1.texId, l1Aspect)
            }

            val activeScope = activeScopeOrNull()
            if (!matchViewportAspect) {
                latestRequestedSignatures[l0Key] = l0Sig
                val cachedL0 = l0PageTextures[l0Key]
                val l0Fresh = cachedL0 != null &&
                    cachedL0.signature == l0Sig &&
                    cachedL0.invalidationGeneration == gen
                val l1FlightKey = buildInFlightKey(l1Key, l1Sig, gen)
                val l0FlightKey = buildInFlightKey(l0Key, l0Sig, gen)
                if (activeScope != null && inFlightKeys.add(l1FlightKey)) {
                    val deriveL0 = !l0Fresh && inFlightKeys.add(l0FlightKey)
                    val flightKeys = if (deriveL0) listOf(l1FlightKey, l0FlightKey) else listOf(l1FlightKey)
                    val enqueuedFlag = AtomicBoolean(false)
                    val job = activeScope.launch {
                        var l1Bmp: Bitmap? = null
                        var l0Bmp: Bitmap? = null
                        try {
                            coroutineContext.ensureActive()
                            if (!isPageActiveOrUntracked(page.id)) {
                                inFlightKeys.remove(l1FlightKey)
                                if (deriveL0) inFlightKeys.remove(l0FlightKey)
                                return@launch
                            }
                            val content = parsePageContent(page.contentJson)
                            coroutineContext.ensureActive()
                            val tmpl = PaperTemplate.entries.firstOrNull { it.name == page.paperTemplate } ?: PaperTemplate.PURE_WHITE
                            val renderedL1 = pageRenderer(context, content, tmpl, page.paperGrainEnabled, l1W, l1H)
                            l1Bmp = renderedL1
                            coroutineContext.ensureActive()
                            if (!isPageActiveOrUntracked(page.id)) {
                                if (!renderedL1.isRecycled) renderedL1.recycle()
                                l1Bmp = null
                                inFlightKeys.remove(l1FlightKey)
                                if (deriveL0) inFlightKeys.remove(l0FlightKey)
                                return@launch
                            }
                            if (deriveL0) {
                                val scaled = Bitmap.createScaledBitmap(
                                    renderedL1,
                                    DEFAULT_L0_WIDTH,
                                    DEFAULT_L0_HEIGHT,
                                    true
                                )
                                l0Bmp = if (scaled === renderedL1) {
                                    renderedL1.copy(renderedL1.config ?: Bitmap.Config.ARGB_8888, false)
                                } else {
                                    scaled
                                }
                            }
                            coroutineContext.ensureActive()
                            val l1Accepted = enqueuePendingUpload(
                                PendingUpload(
                                    key = l1Key,
                                    signature = l1Sig,
                                    inFlightKey = l1FlightKey,
                                    tier = TIER_L1_PAGE,
                                    bitmap = renderedL1,
                                    pageId = page.id,
                                    aspectBucket = aspectBucket,
                                    invalidationGeneration = gen,
                                    isViewportAspect = false,
                                    enqueueSeq = enqueueSequence.incrementAndGet()
                                )
                            )
                            l1Bmp = null
                            var l0Accepted = false
                            l0Bmp?.let { derived ->
                                l0Accepted = enqueuePendingUpload(
                                    PendingUpload(
                                        key = l0Key,
                                        signature = l0Sig,
                                        inFlightKey = l0FlightKey,
                                        tier = TIER_L0_PAGE,
                                        bitmap = derived,
                                        pageId = page.id,
                                        invalidationGeneration = gen,
                                        enqueueSeq = enqueueSequence.incrementAndGet()
                                    )
                                )
                                l0Bmp = null
                            }
                            if (l1Accepted || l0Accepted) {
                                enqueuedFlag.set(true)
                                onTextureReady()
                            }
                        } catch (ce: CancellationException) {
                            l0Bmp?.let { if (!it.isRecycled) it.recycle() }
                            l1Bmp?.let { if (!it.isRecycled) it.recycle() }
                            inFlightKeys.remove(l1FlightKey)
                            if (deriveL0) inFlightKeys.remove(l0FlightKey)
                            throw ce
                        } catch (_: Throwable) {
                            l0Bmp?.let { if (!it.isRecycled) it.recycle() }
                            l1Bmp?.let { if (!it.isRecycled) it.recycle() }
                            inFlightKeys.remove(l1FlightKey)
                            if (deriveL0) inFlightKeys.remove(l0FlightKey)
                        }
                    }
                    trackPageJob(page.id, TrackedPageJob(job = job, flightKeys = flightKeys, enqueuedFlag = enqueuedFlag))
                }
                return when {
                    cachedL1 != null -> ResolvedPageTexture(cachedL1.texId, l1Aspect)
                    cachedL0 != null -> ResolvedPageTexture(cachedL0.texId, DEFAULT_L0_ASPECT)
                    else -> ResolvedPageTexture(whiteFallbackTex, DEFAULT_L0_ASPECT)
                }
            }

            val l1FlightKey = buildInFlightKey(l1Key, l1Sig, gen)
            if (activeScope != null && inFlightKeys.add(l1FlightKey)) {
                val enqueuedFlag = AtomicBoolean(false)
                val job = activeScope.launch {
                    var bmp: Bitmap? = null
                    try {
                        coroutineContext.ensureActive()
                        if (!isPageActiveOrUntracked(page.id)) {
                            inFlightKeys.remove(l1FlightKey)
                            return@launch
                        }
                        val content = parsePageContent(page.contentJson)
                        coroutineContext.ensureActive()
                        val tmpl = PaperTemplate.entries.firstOrNull { it.name == page.paperTemplate } ?: PaperTemplate.PURE_WHITE
                        val rendered = pageRenderer(context, content, tmpl, page.paperGrainEnabled, l1W, l1H)
                        bmp = rendered
                        coroutineContext.ensureActive()
                        val accepted = enqueuePendingUpload(
                            PendingUpload(
                                key = l1Key,
                                signature = l1Sig,
                                inFlightKey = l1FlightKey,
                                tier = TIER_L1_PAGE,
                                bitmap = rendered,
                                pageId = page.id,
                                aspectBucket = aspectBucket,
                                invalidationGeneration = gen,
                                isViewportAspect = true,
                                enqueueSeq = enqueueSequence.incrementAndGet()
                            )
                        )
                        bmp = null
                        if (accepted) {
                            enqueuedFlag.set(true)
                            onTextureReady()
                        }
                    } catch (ce: CancellationException) {
                        bmp?.let { if (!it.isRecycled) it.recycle() }
                        inFlightKeys.remove(l1FlightKey)
                        throw ce
                    } catch (_: Throwable) {
                        bmp?.let { if (!it.isRecycled) it.recycle() }
                        inFlightKeys.remove(l1FlightKey)
                    }
                }
                trackPageJob(page.id, TrackedPageJob(job = job, flightKeys = listOf(l1FlightKey), enqueuedFlag = enqueuedFlag))
            }
            // Reuse stale viewport L1 only when its orientation aspect bucket still matches;
            // never reuse a portrait L1 texture after rotating to landscape (or vice versa).
            if (cachedL1 != null && cachedL1.aspectBucket == aspectBucket) {
                return ResolvedPageTexture(cachedL1.texId, l1Aspect)
            }
            // If viewport-aspect L1 is still decoding, fall back to crisp cached 4:3 L1 before blurry L0
            val (l1W43, l1H43) = computeL1Dimensions(matchViewportAspect = false)
            val key43 = buildL1Key(page.id, matchViewportAspect = false)
            l1Textures[key43]?.let { return ResolvedPageTexture(it.texId, l1W43.toFloat() / l1H43.toFloat()) }
        }

        latestRequestedSignatures[l0Key] = l0Sig
        val cachedL0 = l0PageTextures[l0Key]
        if (cachedL0 != null && cachedL0.signature == l0Sig && cachedL0.invalidationGeneration == gen) {
            return ResolvedPageTexture(cachedL0.texId, DEFAULT_L0_ASPECT)
        }

        val activeScope = activeScopeOrNull()
        val l0FlightKey = buildInFlightKey(l0Key, l0Sig, gen)
        if (activeScope != null && inFlightKeys.add(l0FlightKey)) {
            val enqueuedFlag = AtomicBoolean(false)
            val job = activeScope.launch {
                var bmp: Bitmap? = null
                try {
                    coroutineContext.ensureActive()
                    if (!isPageActiveOrUntracked(page.id)) {
                        inFlightKeys.remove(l0FlightKey)
                        return@launch
                    }
                    val content = parsePageContent(page.contentJson)
                    coroutineContext.ensureActive()
                    val tmpl = PaperTemplate.entries.firstOrNull { it.name == page.paperTemplate } ?: PaperTemplate.PURE_WHITE
                    val rendered = pageRenderer(context, content, tmpl, page.paperGrainEnabled, DEFAULT_L0_WIDTH, DEFAULT_L0_HEIGHT)
                    bmp = rendered
                    coroutineContext.ensureActive()
                    val accepted = enqueuePendingUpload(
                        PendingUpload(
                            key = l0Key,
                            signature = l0Sig,
                            inFlightKey = l0FlightKey,
                            tier = TIER_L0_PAGE,
                            bitmap = rendered,
                            pageId = page.id,
                            invalidationGeneration = gen,
                            enqueueSeq = enqueueSequence.incrementAndGet()
                        )
                    )
                    bmp = null
                    if (accepted) {
                        enqueuedFlag.set(true)
                        onTextureReady()
                    }
                } catch (ce: CancellationException) {
                    bmp?.let { if (!it.isRecycled) it.recycle() }
                    inFlightKeys.remove(l0FlightKey)
                    throw ce
                } catch (_: Throwable) {
                    bmp?.let { if (!it.isRecycled) it.recycle() }
                    inFlightKeys.remove(l0FlightKey)
                }
            }
            trackPageJob(page.id, TrackedPageJob(job = job, flightKeys = listOf(l0FlightKey), enqueuedFlag = enqueuedFlag))
        }

        return ResolvedPageTexture(
            cachedL0?.texId
                ?: l1Textures[buildL1Key(page.id, matchViewportAspect = false)]?.texId
                ?: whiteFallbackTex,
            DEFAULT_L0_ASPECT
        )
    }

    /**
     * L2 -> L1/L0 writeback invalidation when returning from the 2D Drawing Canvas or editing page styling.
     * Uses stale-retain-until-replacement: bumps the page's invalidation generation and cancels superseded
     * in-flight rasterization jobs while keeping resident GPU textures visible until the fresh generation
     * uploads and atomically replaces/deletes the old handles on the GL thread (zero white-card flash).
     */
    fun invalidatePage(pageId: String) {
        invalidationGenerations.compute(pageId) { _, prev -> (prev ?: 0L) + 1L }
        inFlightPageJobs.remove(pageId)?.forEach { it.job.cancel() }
        val l0Prefix = "${buildL0PageKey(pageId)}#"
        val l143Prefix = "${buildL1Key(pageId, matchViewportAspect = false)}#"
        val l1VpPrefix = "${buildL1Key(pageId, matchViewportAspect = true)}#"
        inFlightKeys.removeAll {
            it.startsWith(l0Prefix) ||
                it.startsWith(l143Prefix) ||
                it.startsWith(l1VpPrefix)
        }
        cachedL1Signatures.remove(buildL1Key(pageId, matchViewportAspect = false))
        cachedL1Signatures.remove(buildL1Key(pageId, matchViewportAspect = true))
    }

    /**
     * Invalidates a journal's cached 3D shelf cover texture using stale-retain-until-replacement:
     * bumps the cover's invalidation generation and cancels superseded in-flight rasterization jobs
     * while keeping the resident GPU texture visible until the fresh generation uploads and
     * atomically replaces/deletes the old handle on the GL thread (zero white-cover flash).
     */
    fun invalidateCover(journalId: String) {
        coverInvalidationGenerations.compute(journalId) { _, prev -> (prev ?: 0L) + 1L }
        inFlightCoverJobs.remove(journalId)?.forEach { it.cancel() }
        val coverPrefix = "${buildCoverKey(journalId)}#"
        inFlightKeys.removeAll { it.startsWith(coverPrefix) }
    }

    private fun drainInvalidatedCoversOnGlThread() {
        // Stale-retain-until-replacement policy: keep resident stale cover GPU texture
        // visible until the newer generation's PendingUpload atomically replaces and deletes it.
        pendingInvalidatedCoverJournalIds.clear()
    }

    private fun drainInvalidatedPagesOnGlThread() {
        // Stale-retain-until-replacement policy: keep resident stale L0/L1 GPU textures
        // visible until the newer generation's PendingUpload atomically replaces and deletes them.
        pendingInvalidatedPageIds.clear()
    }

    private fun evictExcessL0Covers() {
        val it = l0CoverTextures.entries.iterator()
        while (l0CoverTextures.size > effectiveMaxL0CoverCapacity && it.hasNext()) {
            val oldest = it.next()
            enqueueTextureDelete(oldest.value.texId)
            it.remove()
            l0CoverEvictionCount++
        }
    }

    private fun evictExcessL0Pages() {
        val it = l0PageTextures.entries.iterator()
        while (l0PageTextures.size > effectiveMaxL0PageCapacity && it.hasNext()) {
            val oldest = it.next()
            enqueueTextureDelete(oldest.value.texId)
            it.remove()
            l0PageEvictionCount++
        }
    }

    private fun evictExcessL1() {
        val it = l1Textures.entries.iterator()
        while (l1Textures.size > effectiveMaxL1Capacity && it.hasNext()) {
            val oldest = it.next()
            enqueueTextureDelete(oldest.value.texId)
            cachedL1Signatures.remove(oldest.key)
            it.remove()
            l1EvictionCount++
        }
    }

    private fun enqueueTextureDelete(id: Int) {
        if (id != 0) {
            pendingTextureDeletes.offer(id)
        }
    }

    private fun drainPendingTextureDeletesOnGlThread() {
        val toDelete = ArrayList<Int>()
        while (true) {
            val id = pendingTextureDeletes.poll() ?: break
            if (id != 0) toDelete.add(id)
        }
        if (toDelete.isNotEmpty()) {
            glOps.deleteTextures(toDelete.toIntArray())
        }
    }

    private fun uploadBitmapToGl(bitmap: Bitmap, recycle: Boolean): Int =
        glOps.uploadBitmap(bitmap, recycle)

    private fun deleteTex(id: Int) {
        if (id != 0) glOps.deleteTextures(intArrayOf(id))
    }

    fun releaseOnGlThread() {
        val drained = synchronized(pendingUploadLock) {
            val copy = ArrayList(pendingUploads)
            pendingUploads.clear()
            copy
        }
        for (item in drained) {
            if (!item.bitmap.isRecycled) item.bitmap.recycle()
        }
        inFlightKeys.clear()
        inFlightPageJobs.clear()
        inFlightCoverJobs.clear()
        latestRequestedSignatures.clear()
        cachedL1Signatures.clear()
        pendingInvalidatedPageIds.clear()
        pendingInvalidatedCoverJournalIds.clear()
        l0CoverTextures.values.forEach { enqueueTextureDelete(it.texId) }
        l0CoverTextures.clear()
        l0PageTextures.values.forEach { enqueueTextureDelete(it.texId) }
        l0PageTextures.clear()
        l1Textures.values.forEach { enqueueTextureDelete(it.texId) }
        l1Textures.clear()
        drainPendingTextureDeletesOnGlThread()
        deleteTex(whiteFallbackTex); whiteFallbackTex = 0
        deleteTex(paperEdgeTex); paperEdgeTex = 0
        deleteTex(endpaperTex); endpaperTex = 0
        deleteTex(coverBadgeTex); coverBadgeTex = 0
        deleteTex(selectRingBadgeTex); selectRingBadgeTex = 0
        deleteTex(selectCheckedBadgeTex); selectCheckedBadgeTex = 0
        glOps.resetContextCache()
    }

    /**
     * Cancels active loading jobs without permanently terminating the scope so reattached views can resume loading.
     */
    fun destroy() {
        detach()
    }

    companion object {
        private const val TIER_L0_COVER = 0
        private const val TIER_L0_PAGE = 1
        private const val TIER_L1_PAGE = 2

        private const val PRIORITY_RANK_ZOOM_TARGET = 0
        private const val PRIORITY_RANK_FOCUSED = 1
        private const val PRIORITY_RANK_VISIBLE = 2
        private const val PRIORITY_RANK_PREFETCH = 3
        private const val PRIORITY_RANK_STALE_OR_OFFSCREEN = 4

        const val DEFAULT_MAX_PENDING_UPLOADS = 32
        const val DEFAULT_MAX_L0_COVER_CAPACITY = 16
        const val DEFAULT_MAX_L0_CAPACITY = 64
        const val DEFAULT_MAX_L1_CAPACITY = 20
        const val MAX_L1_CAPACITY_CAP = 24
        const val DEFAULT_L1_HEADROOM = 4
        const val DEFAULT_RASTER_PARALLELISM = 2
        const val DEFAULT_L0_WIDTH = 360
        const val DEFAULT_L0_HEIGHT = 270
        const val DEFAULT_L0_ASPECT = 4f / 3f
        const val DEFAULT_L1_ASPECT = 4f / 3f
        const val L1_MAX_DIMENSION = 960
        const val L1_MIN_DIMENSION = 360
        const val MIN_VIEWPORT_ASPECT = 0.38f
        const val MAX_VIEWPORT_ASPECT = 2.50f
    }
}
