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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.LinkedHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * 3-Tier LOD GPU Texture Pool (Anti-OOM Streaming Manager):
 * - L0 (256x340 covers / 340x256 pages): Resident lightweight textures for Shelf & Grid overview
 * - L1 (960x720 high-res spread): LRU GPU texture pool (max 14 textures) for active Fan ±2 window & visible Grid focus;
 *   automatically calls glDeleteTextures on eviction so VRAM stays strictly bounded even for 50+ page journals.
 * - L2 (Full-res 2D Drawing Canvas): Handled by DrawingSurfaceView; exiting Canvas invalidates the page key
 *   so the latest strokes immediately re-rasterize and upload back to GPU.
 */
class LodTextureManager(
    private val context: Context,
    private val parsePageContent: (String) -> PageContent,
    private val onTextureReady: () -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private data class PendingUpload(
        val key: String,
        val tier: Int, // 0 = L0 / cover, 1 = L1 LRU
        val bitmap: Bitmap
    )

    private val pendingUploads = ConcurrentLinkedQueue<PendingUpload>()
    private val inFlightKeys = ConcurrentHashMap.newKeySet<String>()

    // GL-thread-only maps
    private val l0Textures = HashMap<String, Int>()
    private val l1Textures = object : LinkedHashMap<String, Int>(16, 0.75f, true) {}
    private val maxL1Capacity = 14

    var whiteFallbackTex: Int = 0
        private set
    var paperEdgeTex: Int = 0
        private set
    var endpaperTex: Int = 0
        private set
    var coverBadgeTex: Int = 0
        private set

    fun initSystemTextures() {
        whiteFallbackTex = uploadBitmapToGl(CoverBitmapFactory.createSolidColorBitmap(Color.parseColor("#FAF8F2")), recycle = true)
        paperEdgeTex = uploadBitmapToGl(CoverBitmapFactory.createPaperBlockEdgeBitmap(256), recycle = true)
        endpaperTex = uploadBitmapToGl(CoverBitmapFactory.createEndpaperBitmap(256), recycle = true)
        coverBadgeTex = uploadBitmapToGl(CoverBitmapFactory.createCoverBadgeBitmap(160), recycle = true)
    }

    /**
     * Must be called once per frame on the EGL Render Thread before drawing.
     * Uploads at most 2 pending Bitmaps per frame so 120fps frame pacing never hitches!
     */
    fun processPendingUploadsOnGlThread(maxPerFrame: Int = 2) {
        var uploaded = 0
        while (uploaded < maxPerFrame) {
            val item = pendingUploads.poll() ?: break
            inFlightKeys.remove(item.key)
            if (item.bitmap.isRecycled) continue

            val texId = uploadBitmapToGl(item.bitmap, recycle = true)
            if (texId == 0) continue

            if (item.tier == 0) {
                l0Textures.put(item.key, texId)?.let { old -> deleteTex(old) }
            } else {
                l1Textures.put(item.key, texId)?.let { old -> deleteTex(old) }
                evictExcessL1()
            }
            uploaded++
        }
    }

    fun getCoverTexture(journal: JournalEntity): Int {
        val key = "cover_${journal.id}_${journal.coverType}_${journal.coverValue}_${journal.title}"
        l0Textures[key]?.let { return it }
        if (inFlightKeys.add(key)) {
            scope.launch {
                val bmp = CoverBitmapFactory.renderJournalCover(context, journal, width = 512, height = 700)
                pendingUploads.offer(PendingUpload(key, tier = 0, bitmap = bmp))
                onTextureReady()
            }
        }
        return whiteFallbackTex
    }

    /**
     * Returns best available GPU texture for a page (prefers L1 when highRes requested and cached,
     * falls back instantaneously to L0 while L1 decodes asynchronously off-thread).
     */
    fun getPageTexture(page: PageEntity, requestHighRes: Boolean): Int {
        val l1Key = "p1_${page.id}_${page.updatedAt}_${page.paperTemplate}_${page.paperGrainEnabled}"
        val l0Key = "p0_${page.id}_${page.updatedAt}_${page.paperTemplate}_${page.paperGrainEnabled}"

        if (requestHighRes) {
            l1Textures[l1Key]?.let { return it }
            if (inFlightKeys.add(l1Key)) {
                scope.launch {
                    val content = parsePageContent(page.contentJson)
                    val tmpl = PaperTemplate.entries.firstOrNull { it.name == page.paperTemplate } ?: PaperTemplate.PURE_WHITE
                    val bmp = ExportEngine.renderPageToBitmap(
                        context = context,
                        content = content,
                        template = tmpl,
                        grainEnabled = page.paperGrainEnabled,
                        width = 960,
                        height = 720,
                        isSpreadGutter = false
                    )
                    pendingUploads.offer(PendingUpload(l1Key, tier = 1, bitmap = bmp))
                    onTextureReady()
                }
            }
        }

        l0Textures[l0Key]?.let { return it }
        if (inFlightKeys.add(l0Key)) {
            scope.launch {
                val content = parsePageContent(page.contentJson)
                val tmpl = PaperTemplate.entries.firstOrNull { it.name == page.paperTemplate } ?: PaperTemplate.PURE_WHITE
                val bmp = ExportEngine.renderPageToBitmap(
                    context = context,
                    content = content,
                    template = tmpl,
                    grainEnabled = page.paperGrainEnabled,
                    width = 360,
                    height = 270,
                    isSpreadGutter = false
                )
                pendingUploads.offer(PendingUpload(l0Key, tier = 0, bitmap = bmp))
                onTextureReady()
            }
        }

        return whiteFallbackTex
    }

    /**
     * L2 -> L1/L0 writeback invalidation when returning from the 2D Drawing Canvas.
     */
    fun invalidatePage(pageId: String) {
        // Removing matching entries on GL thread is handled safely via key versioning (updatedAt)
        // plus explicit cleanup queue if needed; removing inFlight ensures immediate fresh rasterization.
        inFlightKeys.removeAll { it.startsWith("p0_${pageId}_") || it.startsWith("p1_${pageId}_") }
    }

    private fun evictExcessL1() {
        val it = l1Textures.entries.iterator()
        while (l1Textures.size > maxL1Capacity && it.hasNext()) {
            val oldest = it.next()
            deleteTex(oldest.value)
            it.remove()
        }
    }

    private fun uploadBitmapToGl(bitmap: Bitmap, recycle: Boolean): Int {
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

    private fun deleteTex(id: Int) {
        if (id != 0) GLES30.glDeleteTextures(1, intArrayOf(id), 0)
    }

    fun releaseOnGlThread() {
        while (true) {
            val item = pendingUploads.poll() ?: break
            if (!item.bitmap.isRecycled) item.bitmap.recycle()
        }
        inFlightKeys.clear()
        l0Textures.values.forEach { deleteTex(it) }
        l0Textures.clear()
        l1Textures.values.forEach { deleteTex(it) }
        l1Textures.clear()
        deleteTex(whiteFallbackTex); whiteFallbackTex = 0
        deleteTex(paperEdgeTex); paperEdgeTex = 0
        deleteTex(endpaperTex); endpaperTex = 0
        deleteTex(coverBadgeTex); coverBadgeTex = 0
    }

    fun destroy() {
        scope.cancel()
    }
}
