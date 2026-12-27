package com.example.engine3d

import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.JournalEntity
import com.example.data.local.PageEntity
import com.example.data.model.PageContent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LodTextureManagerTest {

    private class FakeGlTextureOps : GlTextureOps {
        private var nextTexId = 100
        val uploadedIds = mutableListOf<Int>()
        val deletedIds = mutableListOf<Int>()

        override fun uploadBitmap(bitmap: Bitmap, recycle: Boolean): Int {
            if (recycle && !bitmap.isRecycled) {
                bitmap.recycle()
            }
            val id = nextTexId++
            uploadedIds.add(id)
            return id
        }

        override fun deleteTextures(textureIds: IntArray) {
            textureIds.forEach { deletedIds.add(it) }
        }
    }

    private fun testContext(): Context = ApplicationProvider.getApplicationContext()

    private fun sampleJournal(id: String) = JournalEntity(
        id = id,
        title = "Journal $id",
        coverType = "BUILTIN",
        coverValue = "emerald",
        defaultTemplate = "PURE_WHITE",
        sortOrder = 0,
        createdAt = 1L,
        updatedAt = 1L
    )

    private fun samplePage(id: String, updatedAt: Long = 1L) = PageEntity(
        id = id,
        journalId = "j-1",
        pageIndex = 0,
        title = "Page $id",
        paperTemplate = "PURE_WHITE",
        updatedAt = updatedAt
    )

    private fun tinyBitmap(): Bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)

    @Test
    fun `repeatable detach and reattach resumes texture loading instead of staying on whiteFallbackTex`() {
        val dispatcher = StandardTestDispatcher()
        val fakeGl = FakeGlTextureOps()
        var readyCallbacks = 0

        val manager = LodTextureManager(
            context = testContext(),
            parsePageContent = { PageContent() },
            onTextureReady = { readyCallbacks++ },
            glOps = fakeGl,
            coroutineDispatcher = dispatcher,
            coverRenderer = { _, _ -> tinyBitmap() },
            pageRenderer = { _, _, _, _, _, _ -> tinyBitmap() }
        )

        manager.initSystemTextures()
        val fallbackTex = manager.whiteFallbackTex
        assertTrue(fallbackTex > 0)

        val journal = sampleJournal("j-reattach")
        val page = samplePage("p-reattach", updatedAt = 10L)

        // Schedule load then detach before coroutine executes (simulating view detach during load)
        assertEquals(fallbackTex, manager.getCoverTexture(journal))
        manager.detach()
        assertFalse("Scope should be inactive while detached", manager.isScopeActive)
        dispatcher.scheduler.advanceUntilIdle()
        manager.processPendingUploadsOnGlThread(maxPerFrame = 8)
        assertEquals("Cancelled load while detached should not populate cache", 0, manager.l0CacheSize)

        // Reattach cached view -> scope must be active again and load cover + page textures
        manager.attach()
        assertTrue("Scope should be active after reattach", manager.isScopeActive)

        assertEquals(fallbackTex, manager.getCoverTexture(journal))
        assertEquals(fallbackTex, manager.getPageTexture(page, requestHighRes = false))
        dispatcher.scheduler.advanceUntilIdle()
        manager.processPendingUploadsOnGlThread(maxPerFrame = 8)

        val coverTex = manager.getCoverTexture(journal)
        val pageTex = manager.getPageTexture(page, requestHighRes = false)
        assertNotEquals("Cover texture must recover after reattach", fallbackTex, coverTex)
        assertNotEquals("Page texture must recover after reattach", fallbackTex, pageTex)
        assertTrue("onTextureReady should be invoked for loaded textures", readyCallbacks >= 2)

        // Legacy destroy() also supports subsequent attach() without permanently bricking the scope
        manager.destroy()
        assertFalse(manager.isScopeActive)
        manager.attach()
        assertTrue(manager.isScopeActive)

        val secondJournal = sampleJournal("j-after-destroy")
        manager.getCoverTexture(secondJournal)
        dispatcher.scheduler.advanceUntilIdle()
        manager.processPendingUploadsOnGlThread(maxPerFrame = 4)
        assertNotEquals(fallbackTex, manager.getCoverTexture(secondJournal))
    }

    @Test
    fun `l0Textures enforces bounded LRU capacity and deletes least recently used textures on GL thread`() {
        val dispatcher = StandardTestDispatcher()
        val fakeGl = FakeGlTextureOps()
        val maxL0 = 3

        val manager = LodTextureManager(
            context = testContext(),
            parsePageContent = { PageContent() },
            onTextureReady = {},
            glOps = fakeGl,
            coroutineDispatcher = dispatcher,
            maxL0Capacity = maxL0,
            coverRenderer = { _, _ -> tinyBitmap() },
            pageRenderer = { _, _, _, _, _, _ -> tinyBitmap() }
        )

        manager.initSystemTextures()
        val journals = (0 until 4).map { sampleJournal("j-$it") }

        // Upload first 3 journals (fills L0 capacity)
        for (i in 0 until 3) {
            manager.getCoverTexture(journals[i])
        }
        dispatcher.scheduler.advanceUntilIdle()
        manager.processPendingUploadsOnGlThread(maxPerFrame = 10)
        assertEquals(3, manager.l0CacheSize)

        val tex0 = manager.getCoverTexture(journals[0]) // access j-0 so it becomes MRU
        val tex1 = manager.getCoverTexture(journals[1]) // access j-1
        val tex2 = manager.getCoverTexture(journals[2]) // access j-2
        // Now re-access j-0 and j-2 so j-1 is the least recently used entry
        assertEquals(tex0, manager.getCoverTexture(journals[0]))
        assertEquals(tex2, manager.getCoverTexture(journals[2]))

        // Upload j-3 -> must evict j-1 (LRU) and delete tex1 on GL thread
        manager.getCoverTexture(journals[3])
        dispatcher.scheduler.advanceUntilIdle()
        manager.processPendingUploadsOnGlThread(maxPerFrame = 10)

        assertEquals("L0 cache size must stay bounded at maxL0Capacity", maxL0, manager.l0CacheSize)
        assertTrue("Least recently used texture tex1 ($tex1) must be deleted", fakeGl.deletedIds.contains(tex1))
        assertFalse("Recently used texture tex0 ($tex0) must remain cached", fakeGl.deletedIds.contains(tex0))
        assertFalse("Recently used texture tex2 ($tex2) must remain cached", fakeGl.deletedIds.contains(tex2))
        assertEquals(0, manager.pendingDeleteCount)
    }

    @Test
    fun `invalidatePage deletes old L0 and L1 GPU texture handles on the next GL frame`() {
        val dispatcher = StandardTestDispatcher()
        val fakeGl = FakeGlTextureOps()

        val manager = LodTextureManager(
            context = testContext(),
            parsePageContent = { PageContent() },
            onTextureReady = {},
            glOps = fakeGl,
            coroutineDispatcher = dispatcher,
            coverRenderer = { _, _ -> tinyBitmap() },
            pageRenderer = { _, _, _, _, _, _ -> tinyBitmap() }
        )

        manager.initSystemTextures()
        val pageV1 = samplePage("page-edit", updatedAt = 100L)

        // Load both L0 and L1 for v1
        manager.getPageTexture(pageV1, requestHighRes = true)
        dispatcher.scheduler.advanceUntilIdle()
        manager.processPendingUploadsOnGlThread(maxPerFrame = 4)

        val l0TexV1 = manager.getPageTexture(pageV1, requestHighRes = false)
        val l1TexV1 = manager.getPageTexture(pageV1, requestHighRes = true)
        assertEquals(1, manager.l0CacheSize)
        assertEquals(1, manager.l1CacheSize)
        assertTrue(fakeGl.deletedIds.isEmpty())

        // Invalidate from UI thread: must NOT call glDeleteTextures immediately off GL thread
        manager.invalidatePage("page-edit")
        assertTrue("glDeleteTextures must not be called before GL thread tick", fakeGl.deletedIds.isEmpty())

        // Next GL frame consumes the invalidation and deletion queue
        manager.processPendingUploadsOnGlThread(maxPerFrame = 2)
        assertEquals(0, manager.l0CacheSize)
        assertEquals(0, manager.l1CacheSize)
        assertTrue("Old L0 texture handle must be deleted on next GL frame", fakeGl.deletedIds.contains(l0TexV1))
        assertTrue("Old L1 texture handle must be deleted on next GL frame", fakeGl.deletedIds.contains(l1TexV1))
    }

    @Test
    fun `50 consecutive edits to the same page keep GPU textures bounded and delete all old versions`() {
        val dispatcher = StandardTestDispatcher()
        val fakeGl = FakeGlTextureOps()

        val manager = LodTextureManager(
            context = testContext(),
            parsePageContent = { PageContent() },
            onTextureReady = {},
            glOps = fakeGl,
            coroutineDispatcher = dispatcher,
            maxL0Capacity = 16,
            maxL1Capacity = 8,
            coverRenderer = { _, _ -> tinyBitmap() },
            pageRenderer = { _, _, _, _, _, _ -> tinyBitmap() }
        )

        manager.initSystemTextures()

        for (edit in 1..50) {
            val editedPage = samplePage("page-hot", updatedAt = edit.toLong())
            manager.invalidatePage(editedPage.id)
            manager.getPageTexture(editedPage, requestHighRes = true)
            dispatcher.scheduler.advanceUntilIdle()
            manager.processPendingUploadsOnGlThread(maxPerFrame = 4)
            assertTrue("L0 cache must remain bounded during repeated edits", manager.l0CacheSize <= 1)
            assertTrue("L1 cache must remain bounded during repeated edits", manager.l1CacheSize <= 1)
        }

        // 49 prior L0 handles + 49 prior L1 handles = 98 deleted textures
        assertEquals("All 49 superseded L0 and L1 versions must be deleted", 98, fakeGl.deletedIds.size)

        // Final release cleans up remaining textures and system textures
        manager.releaseOnGlThread()
        assertEquals(0, manager.l0CacheSize)
        assertEquals(0, manager.l1CacheSize)
        assertEquals(0, manager.whiteFallbackTex)
        assertEquals(0, manager.paperEdgeTex)
        assertEquals(0, manager.endpaperTex)
        assertEquals(0, manager.coverBadgeTex)
    }

    @Test
    fun `l1 textures match portrait and landscape viewport aspect ratios and update cache key on orientation change`() {
        val dispatcher = StandardTestDispatcher()
        val fakeGl = FakeGlTextureOps()
        val renderedSizes = mutableListOf<Pair<Int, Int>>()

        val manager = LodTextureManager(
            context = testContext(),
            parsePageContent = { PageContent() },
            onTextureReady = {},
            glOps = fakeGl,
            coroutineDispatcher = dispatcher,
            coverRenderer = { _, _ -> tinyBitmap() },
            pageRenderer = { _, _, _, _, w, h ->
                renderedSizes.add(w to h)
                Bitmap.createBitmap(w.coerceAtMost(32), h.coerceAtMost(32), Bitmap.Config.ARGB_8888)
            }
        )

        manager.initSystemTextures()
        val page = samplePage("p-aspect", updatedAt = 42L)

        // Portrait phone (9:16 = 1080x1920): explicit matchViewportAspect=true L1 rasterizes at 540x960 while L0 stays 360x270
        manager.setViewportAspectRatio(1080, 1920)
        val portraitBucket = manager.l1AspectBucket(matchViewportAspect = true)
        val (pW, pH) = manager.computeL1Dimensions(matchViewportAspect = true)
        assertEquals(540, pW)
        assertEquals(960, pH)

        manager.getPageTexture(page, requestHighRes = true, matchViewportAspect = true)
        dispatcher.scheduler.advanceUntilIdle()
        manager.processPendingUploadsOnGlThread(maxPerFrame = 4)

        val portraitResolved = manager.getPageTextureWithAspect(page, requestHighRes = true, matchViewportAspect = true)
        assertTrue("Portrait L1 size (540x960) should be rasterized", renderedSizes.contains(540 to 960))
        assertTrue("L0 thumbnail should remain lightweight 360x270", renderedSizes.contains(360 to 270))
        assertEquals(540f / 960f, portraitResolved.aspectRatio, 0.01f)

        // Rotate to landscape (16:9 = 1920x1080): L1 aspect bucket changes, new 960x540 L1 is rasterized, old portrait L1 is evicted
        manager.setViewportAspectRatio(1920, 1080)
        val landscapeBucket = manager.l1AspectBucket(matchViewportAspect = true)
        assertNotEquals("Orientation change must change L1 aspect cache key bucket", portraitBucket, landscapeBucket)

        val beforeUpload = manager.getPageTextureWithAspect(page, requestHighRes = true, matchViewportAspect = true)
        assertNotEquals("Stale portrait L1 texture must not be reused in landscape", portraitResolved.texId, beforeUpload.texId)

        dispatcher.scheduler.advanceUntilIdle()
        manager.processPendingUploadsOnGlThread(maxPerFrame = 4)

        val landscapeResolved = manager.getPageTextureWithAspect(page, requestHighRes = true, matchViewportAspect = true)
        assertTrue("Landscape L1 size (960x540) should be rasterized", renderedSizes.contains(960 to 540))
        assertEquals(960f / 540f, landscapeResolved.aspectRatio, 0.01f)
        assertTrue("Old portrait L1 texture should be deleted after landscape replacement", fakeGl.deletedIds.contains(portraitResolved.texId))
    }

    @Test
    fun `default 3D book page textures stay strictly 4 to 3 in portrait and landscape and coexist with viewport zoom textures`() {
        val fakeGl = FakeGlTextureOps()
        val dispatcher = StandardTestDispatcher()
        val renderedSizes = mutableListOf<Pair<Int, Int>>()
        val manager = LodTextureManager(
            context = testContext(),
            parsePageContent = { PageContent() },
            onTextureReady = {},
            glOps = fakeGl,
            coroutineDispatcher = dispatcher,
            coverRenderer = { _, _ -> tinyBitmap() },
            pageRenderer = { _, _, _, _, w, h ->
                renderedSizes.add(w to h)
                Bitmap.createBitmap(w.coerceAtMost(32), h.coerceAtMost(32), Bitmap.Config.ARGB_8888)
            }
        )
        manager.initSystemTextures()
        val page = samplePage("p-43-zero-stretch", updatedAt = 99L)

        // 1. Portrait 9:20 viewport -> default 3D page texture MUST be 4:3 (960x720), ZERO stretch
        manager.setViewportAspectRatio(1080, 2400)
        val (dW, dH) = manager.computeL1Dimensions()
        assertEquals(960, dW)
        assertEquals(720, dH)
        manager.getPageTexture(page, requestHighRes = true)
        dispatcher.scheduler.advanceUntilIdle()
        manager.processPendingUploadsOnGlThread(maxPerFrame = 4)

        val fanTexPortrait = manager.getPageTextureWithAspect(page, requestHighRes = true)
        assertEquals(4f / 3f, fanTexPortrait.aspectRatio, 0.005f)
        assertTrue("Default L1 must rasterize 960x720", renderedSizes.contains(960 to 720))

        // 2. Pre-warm viewport-aspect L1 for Canvas zoom (432x960) -> MUST NOT evict the 4:3 3D book texture!
        manager.prewarmViewportPageTexture(page)
        dispatcher.scheduler.advanceUntilIdle()
        manager.processPendingUploadsOnGlThread(maxPerFrame = 2)

        val zoomTex = manager.getPageTextureWithAspect(page, requestHighRes = true, matchViewportAspect = true)
        assertEquals(432f / 960f, zoomTex.aspectRatio, 0.01f)
        assertNotEquals("4:3 3D book texture and viewport Canvas zoom texture must have distinct GL ids", fanTexPortrait.texId, zoomTex.texId)
        assertFalse("Pre-warming Canvas zoom texture must NOT delete cached 4:3 book texture", fakeGl.deletedIds.contains(fanTexPortrait.texId))

        // 3. Landscape 20:9 viewport -> default 3D book texture STILL reuses cached 4:3 texture without re-rasterizing stretched 960x432
        manager.setViewportAspectRatio(2400, 1080)
        val fanTexLandscape = manager.getPageTextureWithAspect(page, requestHighRes = true)
        assertEquals(fanTexPortrait.texId, fanTexLandscape.texId)
        assertEquals(4f / 3f, fanTexLandscape.aspectRatio, 0.005f)
    }

    @Test
    fun `computeAspectPreservingZoomTarget prevents portrait stretch and uses full UV when aspect matches`() {
        // 1. Portrait 9:20 viewport with matched 9:20 L1 texture -> full screen with full UV (0, 0, 1, 1)
        val matched = Paper3DTextureView.computeAspectPreservingZoomTarget(
            fullVisW = 2.7f,
            fullVisH = 6.0f,
            textureAspect = 9f / 20f
        )
        assertEquals(2.7f, matched.width, 1e-4f)
        assertEquals(6.0f, matched.height, 1e-4f)
        assertEquals(0f, matched.uvRect[0], 1e-4f)
        assertEquals(1f, matched.uvRect[2], 1e-4f)

        // 2. Portrait 9:16 viewport with temporary 4:3 L0 fallback -> center-crops U so rendered pixel aspect stays 1:1
        val fallback = Paper3DTextureView.computeAspectPreservingZoomTarget(
            fullVisW = 3.15f,
            fullVisH = 5.60f,
            textureAspect = 4f / 3f
        )
        val viewportAspect = 3.15f / 5.60f
        val expectedUSpan = viewportAspect / (4f / 3f)
        assertEquals(expectedUSpan, fallback.uvRect[2], 1e-3f)
        assertEquals((1f - expectedUSpan) * 0.5f, fallback.uvRect[0], 1e-3f)
        assertEquals(1f, fallback.uvRect[3], 1e-4f)
    }

    @Test
    fun `canvas exit and entry zoom maintains strict 1 to 1 content aspect every frame and ends on 4 to 3 FULL_UV`() {
        val bookAspect = 4f / 3f
        val bookW = 4.0f
        val bookH = 3.0f

        val viewports = listOf(
            Triple("Portrait 9:20", 2.7f, 6.0f),
            Triple("Landscape 20:9", 6.666f, 3.0f),
            Triple("Tablet 4:3", 4.8f, 3.6f)
        )

        for ((label, fullVisW, fullVisH) in viewports) {
            val vpAspect = fullVisW / fullVisH

            for (step in 0..40) {
                val zoomEase = step / 40f
                val curW = Math3D.lerp(bookW, fullVisW, zoomEase)
                val curH = Math3D.lerp(bookH, fullVisH, zoomEase)
                val panelAspect = curW / curH

                // Both 4:3 texture and viewport-aspect texture must yield exact panelAspect after UV crop
                val uv43 = Paper3DTextureView.computeAspectPreservingUvForPanel(curW, curH, bookAspect)
                val effAspect43 = (uv43[2] / uv43[3]) * bookAspect
                assertEquals(
                    "$label zoomEase=$zoomEase: 4:3 texture effective aspect must match panelAspect ($panelAspect)",
                    panelAspect,
                    effAspect43,
                    0.02f
                )

                val uvVp = Paper3DTextureView.computeAspectPreservingUvForPanel(curW, curH, vpAspect)
                val effAspectVp = (uvVp[2] / uvVp[3]) * vpAspect
                assertEquals(
                    "$label zoomEase=$zoomEase: viewport texture effective aspect must match panelAspect ($panelAspect)",
                    panelAspect,
                    effAspectVp,
                    0.02f
                )
            }

            // Near zoom end returning to Fan/Grid (zoomEase <= 0.35): must strictly use 4:3 texture (blend == 0),
            // and at zoomEase == 0.002 (last frame before steady-state) UV must already be FULL_UV with zero snap!
            assertEquals(0f, Paper3DTextureView.computeZoomTextureBlend(0.002f), 1e-4f)
            assertEquals(0f, Paper3DTextureView.computeZoomTextureBlend(0.35f), 1e-4f)
            val lastFrameW = Math3D.lerp(bookW, fullVisW, 0.002f)
            val lastFrameH = Math3D.lerp(bookH, fullVisH, 0.002f)
            val lastFrameUv = Paper3DTextureView.computeAspectPreservingUvForPanel(lastFrameW, lastFrameH, bookAspect)
            assertEquals("$label last exit frame u0 must be ~0", 0f, lastFrameUv[0], 0.01f)
            assertEquals("$label last exit frame v0 must be ~0", 0f, lastFrameUv[1], 0.01f)
            assertEquals("$label last exit frame uSpan must be ~1", 1f, lastFrameUv[2], 0.02f)
            assertEquals("$label last exit frame vSpan must be ~1", 1f, lastFrameUv[3], 0.02f)

            // Near full-screen Canvas handoff (zoomEase >= 0.85): must strictly use viewport texture (blend == 1)
            assertEquals(1f, Paper3DTextureView.computeZoomTextureBlend(0.85f), 1e-4f)
            assertEquals(1f, Paper3DTextureView.computeZoomTextureBlend(1.0f), 1e-4f)
            val canvasFrameUv = Paper3DTextureView.computeAspectPreservingUvForPanel(fullVisW, fullVisH, vpAspect)
            assertEquals(0f, canvasFrameUv[0], 1e-4f)
            assertEquals(0f, canvasFrameUv[1], 1e-4f)
            assertEquals(1f, canvasFrameUv[2], 1e-4f)
            assertEquals(1f, canvasFrameUv[3], 1e-4f)
        }
    }

    @Test
    fun `4-column landscape viewport 40-frame simulation has zero idle L1 evictions and zero idle onTextureReady callbacks`() {
        val pages = (0 until 16).map { idx -> samplePage("p-grid-$idx", updatedAt = 1L) }

        // Baseline check: fixed maxL1Capacity = 14 with 16 uncapped high-res requests thrashes continuously when idle
        val baselineDispatcher = StandardTestDispatcher()
        val baselineGl = FakeGlTextureOps()
        var baselineReadyCount = 0
        val baselineManager = LodTextureManager(
            context = testContext(),
            parsePageContent = { PageContent() },
            onTextureReady = { baselineReadyCount++ },
            glOps = baselineGl,
            coroutineDispatcher = baselineDispatcher,
            maxL1Capacity = 14,
            coverRenderer = { _, _ -> tinyBitmap() },
            pageRenderer = { _, _, _, _, _, _ -> tinyBitmap() }
        )
        baselineManager.initSystemTextures()
        var baselineEvictionsAfterWarmup = 0
        var baselineReadyAfterWarmup = 0
        for (frame in 1..40) {
            baselineManager.processPendingUploadsOnGlThread(maxPerFrame = 2)
            for (page in pages) {
                baselineManager.getPageTexture(page, requestHighRes = true, matchViewportAspect = false)
            }
            baselineDispatcher.scheduler.advanceUntilIdle()
            if (frame == 20) {
                baselineEvictionsAfterWarmup = baselineManager.l1EvictionCount
                baselineReadyAfterWarmup = baselineReadyCount
            }
        }
        val baselineIdleEvictions = baselineManager.l1EvictionCount - baselineEvictionsAfterWarmup
        val baselineIdleReady = baselineReadyCount - baselineReadyAfterWarmup
        assertTrue("Baseline (cap=14, 16 cards) must exhibit idle L1 thrashing evictions", baselineIdleEvictions > 0)
        assertTrue("Baseline (cap=14, 16 cards) must keep firing onTextureReady while idle", baselineIdleReady > 0)

        // Fixed behavior: dynamic L1 working set + hard cap guard -> zero idle evictions & zero idle callbacks
        val dispatcher = StandardTestDispatcher()
        val fakeGl = FakeGlTextureOps()
        var readyCount = 0
        val manager = LodTextureManager(
            context = testContext(),
            parsePageContent = { PageContent() },
            onTextureReady = { readyCount++ },
            glOps = fakeGl,
            coroutineDispatcher = dispatcher,
            coverRenderer = { _, _ -> tinyBitmap() },
            pageRenderer = { _, _, _, _, _, _ -> tinyBitmap() }
        )
        manager.initSystemTextures()

        val candidates = pages.indices.map { idx ->
            Paper3DTextureView.GridHighResCandidate(
                index = idx,
                isPriority = idx == 0,
                absCenterY = (idx / 4) * 0.1f,
                withinHighResBand = true
            )
        }

        var warmupEvictions = 0
        var warmupReady = 0
        for (frame in 1..40) {
            manager.processPendingUploadsOnGlThread(maxPerFrame = 2)
            val allowedCap = manager.updateL1CapacityForWorkingSet(workingSetSize = pages.size)
            val highResIndices = Paper3DTextureView.selectHighResCardIndices(candidates, allowedCap)
            assertTrue("Single-frame high-res cards must never exceed currentMaxL1Capacity", highResIndices.size <= manager.currentMaxL1Capacity)
            assertEquals("All 16 visible tablet cards fit within dynamic L1 pool", 16, highResIndices.size)

            for (idx in pages.indices) {
                manager.getPageTexture(
                    pages[idx],
                    requestHighRes = idx in highResIndices,
                    matchViewportAspect = false
                )
            }
            dispatcher.scheduler.advanceUntilIdle()
            if (frame == 18) {
                // 16 pages * 2 uploads (L1 + derived L0) / 2 per frame = 16 frames to finish warm-up
                warmupEvictions = manager.l1EvictionCount
                warmupReady = readyCount
            }
        }

        val idleEvictions = manager.l1EvictionCount - warmupEvictions
        val idleReady = readyCount - warmupReady
        assertEquals("Idle frames after warm-up must perform 0 L1 evictions", 0, idleEvictions)
        assertEquals("Idle frames after warm-up must trigger 0 onTextureReady callbacks", 0, idleReady)
        assertEquals("All 16 visible L1 textures must stay resident", 16, manager.l1CacheSize)
        assertEquals("All 16 derived L0 textures must stay resident", 16, manager.l0CacheSize)
    }

    @Test
    fun `16-page cold miss high-res load invokes parsePageContent and pageRenderer only 16 times total`() {
        val dispatcher = StandardTestDispatcher()
        val fakeGl = FakeGlTextureOps()
        var parseCalls = 0
        var renderCalls = 0
        val renderedSizes = mutableListOf<Pair<Int, Int>>()

        val manager = LodTextureManager(
            context = testContext(),
            parsePageContent = {
                parseCalls++
                PageContent()
            },
            onTextureReady = {},
            glOps = fakeGl,
            coroutineDispatcher = dispatcher,
            coverRenderer = { _, _ -> tinyBitmap() },
            pageRenderer = { _, _, _, _, w, h ->
                renderCalls++
                renderedSizes.add(w to h)
                Bitmap.createBitmap(w.coerceAtMost(64), h.coerceAtMost(48), Bitmap.Config.ARGB_8888)
            }
        )
        manager.initSystemTextures()

        val pages = (0 until 16).map { idx -> samplePage("p-cold-$idx", updatedAt = 7L) }
        for (page in pages) {
            // Request high-res twice before upload to ensure no duplicate L0/L1 coroutines spawn
            manager.getPageTexture(page, requestHighRes = true, matchViewportAspect = false)
            manager.getPageTexture(page, requestHighRes = true, matchViewportAspect = false)
        }
        dispatcher.scheduler.advanceUntilIdle()

        // Drain all 32 pending uploads (16 L1 + 16 derived L0)
        for (frame in 1..20) {
            manager.processPendingUploadsOnGlThread(maxPerFrame = 2)
        }

        assertEquals("Single-pass cold miss must parse JSON exactly once per page (16, not 32)", 16, parseCalls)
        assertEquals("Single-pass cold miss must call ExportEngine.renderPageToBitmap once per page (16, not 32)", 16, renderCalls)
        assertTrue("All direct renders must be L1 (960x720)", renderedSizes.all { it == (960 to 720) })
        assertEquals("All 16 L1 textures must be cached", 16, manager.l1CacheSize)
        assertEquals("All 16 derived L0 thumbnails must be cached", 16, manager.l0CacheSize)

        // Verify both L1 and derived L0 resolve to non-fallback textures without any extra parse/render
        for (page in pages) {
            assertNotEquals(manager.whiteFallbackTex, manager.getPageTexture(page, requestHighRes = true))
            assertNotEquals(manager.whiteFallbackTex, manager.getPageTexture(page, requestHighRes = false))
        }
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(16, parseCalls)
        assertEquals(16, renderCalls)
    }

    @Test
    fun `grid high-res selection hard cap never exceeds maxL1Capacity and 50-page journal evicts offscreen L1 textures`() {
        // 1. Hard cap guard on Paper3DTextureView.selectHighResCardIndices
        val candidates30 = (0 until 30).map { idx ->
            Paper3DTextureView.GridHighResCandidate(
                index = idx,
                isPriority = (idx == 0 || idx == 29),
                absCenterY = idx * 0.05f,
                withinHighResBand = true
            )
        }
        val selectedAt14 = Paper3DTextureView.selectHighResCardIndices(candidates30, maxL1Capacity = 14)
        assertEquals(14, selectedAt14.size)
        assertTrue("Priority index 0 must be included", 0 in selectedAt14)
        assertTrue("Priority index 29 must be included", 29 in selectedAt14)

        val selectedAt24 = Paper3DTextureView.selectHighResCardIndices(candidates30, maxL1Capacity = 24)
        assertEquals(24, selectedAt24.size)

        // 2. 50-page journal VRAM cap: dynamic capacity clamps at MAX_L1_CAPACITY_CAP (24) and evicts offscreen L1
        val dispatcher = StandardTestDispatcher()
        val fakeGl = FakeGlTextureOps()
        val manager = LodTextureManager(
            context = testContext(),
            parsePageContent = { PageContent() },
            onTextureReady = {},
            glOps = fakeGl,
            coroutineDispatcher = dispatcher,
            coverRenderer = { _, _ -> tinyBitmap() },
            pageRenderer = { _, _, _, _, _, _ -> tinyBitmap() }
        )
        manager.initSystemTextures()

        val cappedCapacity = manager.updateL1CapacityForWorkingSet(workingSetSize = 50)
        assertEquals(LodTextureManager.MAX_L1_CAPACITY_CAP, cappedCapacity)
        assertEquals(LodTextureManager.MAX_L1_CAPACITY_CAP, manager.currentMaxL1Capacity)

        val pages50 = (0 until 50).map { idx -> samplePage("p-50-$idx", updatedAt = 1L) }
        for (page in pages50) {
            manager.getPageTexture(page, requestHighRes = true, matchViewportAspect = false)
            dispatcher.scheduler.advanceUntilIdle()
            manager.processPendingUploadsOnGlThread(maxPerFrame = 4)
        }

        assertEquals("L1 cache must stay strictly bounded at MAX_L1_CAPACITY_CAP (24)", 24, manager.l1CacheSize)
        assertEquals("Offscreen 26 L1 textures from 50-page journal must be evicted", 26, manager.l1EvictionCount)
        assertEquals("Deleted GL texture count must match evicted L1 count", 26, fakeGl.deletedIds.size)
    }
}
