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
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.LinkedHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.ConcurrentLinkedQueue

internal interface GlTextureOps {
    fun uploadBitmap(bitmap: Bitmap, recycle: Boolean): Int
    fun deleteTextures(textureIds: IntArray)
}

internal object AndroidGlTextureOps : GlTextureOps {
    override fun uploadBitmap(bitmap: Bitmap, recycle: Boolean): Int {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        val texId = ids[0]
        if (texId == 0) {
            if (recycle && !bitmap.isRecycled) bitmap.recycle()
            return 0
        }
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        if (recycle && !bitmap.isRecycled) bitmap.recycle()
        return texId
    }

    override fun deleteTextures(textureIds: IntArray) {
        if (textureIds.isNotEmpty()) {
            GLES30.glDeleteTextures(textureIds.size, textureIds, 0)
        }
    }
}

/**
 * 3-Tier LOD GPU Texture Pool (Anti-OOM Streaming Manager):
 * - L0 (512x700 covers / 360x270 pages): Bounded LRU GPU texture pool (default max 64) for Shelf & Grid overview
 * - L1 (960x720 high-res spread): Dynamically sized LRU GPU texture pool (default 20, hard-capped at 24) for active
 *   Fan ±2 window & visible Grid working set; automatically queues glDeleteTextures on eviction and page invalidation
 *   so VRAM stays strictly bounded.
 * - L2 (Full-res 2D Drawing Canvas): Handled by DrawingSurfaceView; exiting Canvas invalidates the page key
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
        }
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

    private data class PendingUpload(
        val key: String,
        val tier: Int, // 0 = L0 / cover, 1 = L1 LRU
        val evictPrefix: String?,
        val bitmap: Bitmap
    )

    private val pendingUploads = ConcurrentLinkedDeque<PendingUpload>()
    private val inFlightKeys = ConcurrentHashMap.newKeySet<String>()
    private val cachedL1Keys = ConcurrentHashMap.newKeySet<String>()
    private val pendingInvalidatedPageIds = ConcurrentLinkedQueue<String>()
    private val pendingTextureDeletes = ConcurrentLinkedQueue<Int>()

    private val baseL1Capacity: Int = maxL1Capacity.coerceIn(1, MAX_L1_CAPACITY_CAP)
    @Volatile private var effectiveMaxL1Capacity: Int = baseL1Capacity

    // GL-thread-only LRU maps (access-ordered)
    private val l0Textures = object : LinkedHashMap<String, Int>(maxL0Capacity + 16, 0.75f, true) {}
    private val l1Textures = object : LinkedHashMap<String, Int>(MAX_L1_CAPACITY_CAP + 4, 0.75f, true) {}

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

    val currentMaxL1Capacity: Int
        get() = effectiveMaxL1Capacity

    internal val l0CacheSize: Int
        get() = l0Textures.size

    internal val l1CacheSize: Int
        get() = l1Textures.size

    internal var l1EvictionCount: Int = 0
        private set

    internal val pendingDeleteCount: Int
        get() = pendingTextureDeletes.size

    internal val isScopeActive: Boolean
        get() = synchronized(scopeLock) { isAttached && scope.isActive }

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
    }

    private fun activeScopeOrNull(): CoroutineScope? = synchronized(scopeLock) {
        if (!isAttached) return null
        if (!scope.isActive) {
            scope = createScope()
        }
        scope
    }

    fun initSystemTextures() {
        whiteFallbackTex = uploadBitmapToGl(CoverBitmapFactory.createSolidColorBitmap(Color.parseColor("#FAF8F2")), recycle = true)
        paperEdgeTex = uploadBitmapToGl(CoverBitmapFactory.createPaperBlockEdgeBitmap(256), recycle = true)
        endpaperTex = uploadBitmapToGl(CoverBitmapFactory.createEndpaperBitmap(256), recycle = true)
        coverBadgeTex = uploadBitmapToGl(CoverBitmapFactory.createCoverBadgeBitmap(160), recycle = true)
    }

    /**
     * Must be called once per frame on the EGL Render Thread before drawing.
     * Drains invalidated pages and queued GL deletions, then uploads at most [maxPerFrame] pending Bitmaps
     * so 120fps frame pacing never hitches!
     */
    fun processPendingUploadsOnGlThread(maxPerFrame: Int = 2) {
        drainInvalidatedPagesOnGlThread()

        var uploaded = 0
        while (uploaded < maxPerFrame) {
            val item = pendingUploads.poll() ?: break
            inFlightKeys.remove(item.key)
            if (item.bitmap.isRecycled) continue

            val texId = uploadBitmapToGl(item.bitmap, recycle = true)
            if (texId == 0) continue

            if (item.tier == 0) {
                item.evictPrefix?.let { evictOlderPageVersions(l0Textures, it, keepKey = item.key) }
                l0Textures.put(item.key, texId)?.let { old -> enqueueTextureDelete(old) }
                evictExcessL0()
            } else {
                item.evictPrefix?.let { evictOlderPageVersions(l1Textures, it, keepKey = item.key, trackL1Keys = true) }
                l1Textures.put(item.key, texId)?.let { old -> enqueueTextureDelete(old) }
                cachedL1Keys.add(item.key)
                evictExcessL1()
            }
            uploaded++
        }

        if (l1Textures.size > effectiveMaxL1Capacity) {
            evictExcessL1()
        }
        drainPendingTextureDeletesOnGlThread()
    }

    fun getCoverTexture(journal: JournalEntity): Int {
        val key = "cover_${journal.id}_${journal.coverType}_${journal.coverValue}_${journal.title}"
        l0Textures[key]?.let { return it }
        val activeScope = activeScopeOrNull() ?: return whiteFallbackTex
        if (inFlightKeys.add(key)) {
            activeScope.launch {
                try {
                    val bmp = coverRenderer(context, journal)
                    pendingUploads.addLast(PendingUpload(key, tier = 0, evictPrefix = null, bitmap = bmp))
                    onTextureReady()
                } catch (ce: CancellationException) {
                    inFlightKeys.remove(key)
                    throw ce
                } catch (_: Throwable) {
                    inFlightKeys.remove(key)
                }
            }
        }
        return whiteFallbackTex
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

    private fun buildL1Key(page: PageEntity, matchViewportAspect: Boolean, aspectBucket: Int): String {
        val ns = if (matchViewportAspect) "p1_vp" else "p1_43"
        return "${ns}_${page.id}_${page.updatedAt}_${page.paperTemplate}_${page.paperGrainEnabled}_ar$aspectBucket"
    }

    private fun buildL1EvictPrefix(pageId: String, matchViewportAspect: Boolean): String {
        val ns = if (matchViewportAspect) "p1_vp" else "p1_43"
        return "${ns}_${pageId}_"
    }

    /**
     * Asynchronously pre-warms the viewport-aspect L1 texture for a page about to enter/exit
     * the 2D Drawing Canvas so the transition frame is immediately pixel-aligned with CanvasScreen.
     * Safe to call from either UI or GL thread; never evicts the 4:3 3D book page texture.
     */
    fun prewarmViewportPageTexture(page: PageEntity) {
        val (l1W, l1H) = computeL1Dimensions(matchViewportAspect = true)
        val aspectBucket = l1AspectBucket(matchViewportAspect = true)
        val l1Key = buildL1Key(page, matchViewportAspect = true, aspectBucket = aspectBucket)
        if (cachedL1Keys.contains(l1Key)) return
        val activeScope = activeScopeOrNull() ?: return
        if (inFlightKeys.add(l1Key)) {
            val evictPrefix = buildL1EvictPrefix(page.id, matchViewportAspect = true)
            activeScope.launch {
                try {
                    val content = parsePageContent(page.contentJson)
                    val tmpl = PaperTemplate.entries.firstOrNull { it.name == page.paperTemplate } ?: PaperTemplate.PURE_WHITE
                    val bmp = pageRenderer(context, content, tmpl, page.paperGrainEnabled, l1W, l1H)
                    pendingUploads.addFirst(PendingUpload(l1Key, tier = 1, evictPrefix = evictPrefix, bitmap = bmp))
                    onTextureReady()
                } catch (ce: CancellationException) {
                    inFlightKeys.remove(l1Key)
                    throw ce
                } catch (_: Throwable) {
                    inFlightKeys.remove(l1Key)
                }
            }
        }
    }

    /**
     * Returns best available GPU texture for a 3D book page (defaults to strict 4:3 geometry aspect
     * so Fan Spread & Grid cards render with 0% stretch across portrait, landscape, and tablet).
     */
    fun getPageTexture(
        page: PageEntity,
        requestHighRes: Boolean,
        matchViewportAspect: Boolean = false
    ): Int =
        getPageTextureWithAspect(page, requestHighRes, matchViewportAspect = matchViewportAspect).texId

    /**
     * Returns best available GPU texture along with the rasterized texture's true width/height aspect ratio.
     * Defaults to `matchViewportAspect = false` (4:3) for 3D book pages; pass `matchViewportAspect = true`
     * only for full-screen 2D Canvas zoom transitions so both texture sets coexist without evicting each other.
     */
    fun getPageTextureWithAspect(
        page: PageEntity,
        requestHighRes: Boolean,
        matchViewportAspect: Boolean = false
    ): ResolvedPageTexture {
        val (l1W, l1H) = computeL1Dimensions(matchViewportAspect)
        val aspectBucket = l1AspectBucket(matchViewportAspect)
        val l1Aspect = l1W.toFloat() / l1H.toFloat()
        val l1Key = buildL1Key(page, matchViewportAspect = matchViewportAspect, aspectBucket = aspectBucket)
        val l0Key = "p0_${page.id}_${page.updatedAt}_${page.paperTemplate}_${page.paperGrainEnabled}"

        if (requestHighRes) {
            l1Textures[l1Key]?.let { return ResolvedPageTexture(it, l1Aspect) }
            val activeScope = activeScopeOrNull()
            if (!matchViewportAspect) {
                val cachedL0 = l0Textures[l0Key]
                if (activeScope != null && inFlightKeys.add(l1Key)) {
                    val evictPrefix = buildL1EvictPrefix(page.id, matchViewportAspect = false)
                    val deriveL0 = (cachedL0 == null) && inFlightKeys.add(l0Key)
                    activeScope.launch {
                        var l1Bmp: Bitmap? = null
                        var l0Bmp: Bitmap? = null
                        try {
                            val content = parsePageContent(page.contentJson)
                            val tmpl = PaperTemplate.entries.firstOrNull { it.name == page.paperTemplate } ?: PaperTemplate.PURE_WHITE
                            val renderedL1 = pageRenderer(context, content, tmpl, page.paperGrainEnabled, l1W, l1H)
                            l1Bmp = renderedL1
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
                            pendingUploads.addLast(PendingUpload(l1Key, tier = 1, evictPrefix = evictPrefix, bitmap = renderedL1))
                            l1Bmp = null
                            l0Bmp?.let { derived ->
                                pendingUploads.addLast(
                                    PendingUpload(l0Key, tier = 0, evictPrefix = "p0_${page.id}_", bitmap = derived)
                                )
                                l0Bmp = null
                            }
                            onTextureReady()
                        } catch (ce: CancellationException) {
                            l0Bmp?.let { if (!it.isRecycled) it.recycle() }
                            l1Bmp?.let { if (!it.isRecycled) it.recycle() }
                            inFlightKeys.remove(l1Key)
                            if (deriveL0) inFlightKeys.remove(l0Key)
                            throw ce
                        } catch (_: Throwable) {
                            l0Bmp?.let { if (!it.isRecycled) it.recycle() }
                            l1Bmp?.let { if (!it.isRecycled) it.recycle() }
                            inFlightKeys.remove(l1Key)
                            if (deriveL0) inFlightKeys.remove(l0Key)
                        }
                    }
                }
                return if (cachedL0 != null) {
                    ResolvedPageTexture(cachedL0, DEFAULT_L0_ASPECT)
                } else {
                    ResolvedPageTexture(whiteFallbackTex, DEFAULT_L0_ASPECT)
                }
            }

            if (activeScope != null && inFlightKeys.add(l1Key)) {
                val evictPrefix = buildL1EvictPrefix(page.id, matchViewportAspect = true)
                activeScope.launch {
                    var bmp: Bitmap? = null
                    try {
                        val content = parsePageContent(page.contentJson)
                        val tmpl = PaperTemplate.entries.firstOrNull { it.name == page.paperTemplate } ?: PaperTemplate.PURE_WHITE
                        val rendered = pageRenderer(context, content, tmpl, page.paperGrainEnabled, l1W, l1H)
                        bmp = rendered
                        pendingUploads.addFirst(PendingUpload(l1Key, tier = 1, evictPrefix = evictPrefix, bitmap = rendered))
                        bmp = null
                        onTextureReady()
                    } catch (ce: CancellationException) {
                        bmp?.let { if (!it.isRecycled) it.recycle() }
                        inFlightKeys.remove(l1Key)
                        throw ce
                    } catch (_: Throwable) {
                        bmp?.let { if (!it.isRecycled) it.recycle() }
                        inFlightKeys.remove(l1Key)
                    }
                }
            }
            // If viewport-aspect L1 is still decoding, fall back to crisp cached 4:3 L1 before blurry L0
            val (l1W43, l1H43) = computeL1Dimensions(matchViewportAspect = false)
            val bucket43 = l1AspectBucket(matchViewportAspect = false)
            val key43 = buildL1Key(page, matchViewportAspect = false, aspectBucket = bucket43)
            l1Textures[key43]?.let { return ResolvedPageTexture(it, l1W43.toFloat() / l1H43.toFloat()) }
        }

        l0Textures[l0Key]?.let { return ResolvedPageTexture(it, DEFAULT_L0_ASPECT) }
        val activeScope = activeScopeOrNull() ?: return ResolvedPageTexture(whiteFallbackTex, DEFAULT_L0_ASPECT)
        if (inFlightKeys.add(l0Key)) {
            activeScope.launch {
                try {
                    val content = parsePageContent(page.contentJson)
                    val tmpl = PaperTemplate.entries.firstOrNull { it.name == page.paperTemplate } ?: PaperTemplate.PURE_WHITE
                    val bmp = pageRenderer(context, content, tmpl, page.paperGrainEnabled, DEFAULT_L0_WIDTH, DEFAULT_L0_HEIGHT)
                    pendingUploads.addLast(PendingUpload(l0Key, tier = 0, evictPrefix = "p0_${page.id}_", bitmap = bmp))
                    onTextureReady()
                } catch (ce: CancellationException) {
                    inFlightKeys.remove(l0Key)
                    throw ce
                } catch (_: Throwable) {
                    inFlightKeys.remove(l0Key)
                }
            }
        }

        return ResolvedPageTexture(whiteFallbackTex, DEFAULT_L0_ASPECT)
    }

    /**
     * L2 -> L1/L0 writeback invalidation when returning from the 2D Drawing Canvas or editing page styling.
     * Safe to call from the UI thread: queues cached GPU textures for deletion on the GL thread.
     */
    fun invalidatePage(pageId: String) {
        inFlightKeys.removeAll {
            it.startsWith("p0_${pageId}_") ||
                it.startsWith("p1_43_${pageId}_") ||
                it.startsWith("p1_vp_${pageId}_")
        }
        pendingInvalidatedPageIds.offer(pageId)
    }

    private fun drainInvalidatedPagesOnGlThread() {
        while (true) {
            val pageId = pendingInvalidatedPageIds.poll() ?: break
            evictOlderPageVersions(l0Textures, "p0_${pageId}_", keepKey = null)
            evictOlderPageVersions(l1Textures, "p1_43_${pageId}_", keepKey = null, trackL1Keys = true)
            evictOlderPageVersions(l1Textures, "p1_vp_${pageId}_", keepKey = null, trackL1Keys = true)
        }
    }

    private fun evictOlderPageVersions(
        cache: LinkedHashMap<String, Int>,
        keyPrefix: String,
        keepKey: String?,
        trackL1Keys: Boolean = false
    ) {
        val it = cache.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            if (entry.key.startsWith(keyPrefix) && entry.key != keepKey) {
                enqueueTextureDelete(entry.value)
                if (trackL1Keys) cachedL1Keys.remove(entry.key)
                it.remove()
            }
        }
    }

    private fun evictExcessL0() {
        val it = l0Textures.entries.iterator()
        while (l0Textures.size > maxL0Capacity && it.hasNext()) {
            val oldest = it.next()
            enqueueTextureDelete(oldest.value)
            it.remove()
        }
    }

    private fun evictExcessL1() {
        val it = l1Textures.entries.iterator()
        while (l1Textures.size > effectiveMaxL1Capacity && it.hasNext()) {
            val oldest = it.next()
            enqueueTextureDelete(oldest.value)
            cachedL1Keys.remove(oldest.key)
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
        while (true) {
            val item = pendingUploads.poll() ?: break
            if (!item.bitmap.isRecycled) item.bitmap.recycle()
        }
        inFlightKeys.clear()
        cachedL1Keys.clear()
        pendingInvalidatedPageIds.clear()
        l0Textures.values.forEach { enqueueTextureDelete(it) }
        l0Textures.clear()
        l1Textures.values.forEach { enqueueTextureDelete(it) }
        l1Textures.clear()
        drainPendingTextureDeletesOnGlThread()
        deleteTex(whiteFallbackTex); whiteFallbackTex = 0
        deleteTex(paperEdgeTex); paperEdgeTex = 0
        deleteTex(endpaperTex); endpaperTex = 0
        deleteTex(coverBadgeTex); coverBadgeTex = 0
    }

    /**
     * Cancels active loading jobs without permanently terminating the scope so reattached views can resume loading.
     */
    fun destroy() {
        detach()
    }

    companion object {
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
