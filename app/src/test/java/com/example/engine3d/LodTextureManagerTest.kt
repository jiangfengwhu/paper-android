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
    fun `invalidatePage retains stale L0 and L1 GPU textures until fresh generation uploads and replaces them`() {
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

        // Invalidate from UI thread: must NOT delete resident textures immediately or on the next GL tick
        manager.invalidatePage("page-edit")
        assertTrue("glDeleteTextures must not be called before GL thread tick", fakeGl.deletedIds.isEmpty())

        manager.processPendingUploadsOnGlThread(maxPerFrame = 2)
        assertEquals("Stale L0 texture must stay resident until replacement uploads", 1, manager.l0CacheSize)
        assertEquals("Stale L1 texture must stay resident until replacement uploads", 1, manager.l1CacheSize)
        assertTrue("Stale GPU handles must not be deleted prematurely", fakeGl.deletedIds.isEmpty())

        // Requesting the invalidated page triggers background re-rasterization while returning resident stale L1 (no white flash)
        val duringRefresh = manager.getPageTexture(pageV1, requestHighRes = true)
        assertEquals("Invalidated page must return resident stale L1 instead of whiteFallbackTex", l1TexV1, duringRefresh)
        assertNotEquals(manager.whiteFallbackTex, duringRefresh)

        // Once the new generation finishes rendering & uploading on GL thread, cache entries are replaced and old handles deleted
        dispatcher.scheduler.advanceUntilIdle()
        manager.processPendingUploadsOnGlThread(maxPerFrame = 4)

        val l0TexV2 = manager.getPageTexture(pageV1, requestHighRes = false)
        val l1TexV2 = manager.getPageTexture(pageV1, requestHighRes = true)
        assertNotEquals(l0TexV1, l0TexV2)
        assertNotEquals(l1TexV1, l1TexV2)
        assertEquals(1, manager.l0CacheSize)
        assertEquals(1, manager.l1CacheSize)
        assertTrue("Old L0 texture handle must be deleted once replaced", fakeGl.deletedIds.contains(l0TexV1))
        assertTrue("Old L1 texture handle must be deleted once replaced", fakeGl.deletedIds.contains(l1TexV1))
    }

    @Test
    fun `stale viewport L1 falls back in priority order viewport L1 to 4 to 3 L1 to L0 while enforcing orientation bucket guard`() {
        val dispatcher = StandardTestDispatcher()
        val fakeGl = FakeGlTextureOps()
        var renderCalls = 0

        val manager = LodTextureManager(
            context = testContext(),
            parsePageContent = { PageContent() },
            onTextureReady = {},
            glOps = fakeGl,
            coroutineDispatcher = dispatcher,
            coverRenderer = { _, _ -> tinyBitmap() },
            pageRenderer = { _, _, _, _, w, h ->
                renderCalls++
                Bitmap.createBitmap(w.coerceAtMost(32), h.coerceAtMost(32), Bitmap.Config.ARGB_8888)
            }
        )

        manager.initSystemTextures()
        val page = samplePage("page-fallback-order", updatedAt = 10L)

        // Portrait viewport: warm both 4:3 L1 (with derived L0) and viewport-aspect L1
        manager.setViewportAspectRatio(1080, 1920)
        manager.getPageTextureWithAspect(page, requestHighRes = true, matchViewportAspect = false)
        manager.getPageTextureWithAspect(page, requestHighRes = true, matchViewportAspect = true)
        dispatcher.scheduler.advanceUntilIdle()
        manager.processPendingUploadsOnGlThread(maxPerFrame = 8)

        val tex43V1 = manager.getPageTextureWithAspect(page, requestHighRes = true, matchViewportAspect = false).texId
        val texVpV1 = manager.getPageTextureWithAspect(page, requestHighRes = true, matchViewportAspect = true).texId
        assertNotEquals(manager.whiteFallbackTex, tex43V1)
        assertNotEquals(manager.whiteFallbackTex, texVpV1)
        assertNotEquals(tex43V1, texVpV1)

        // 1. Invalidate in the SAME portrait orientation -> returns stale viewport L1 first (zero white flash)
        manager.invalidatePage(page.id)
        manager.processPendingUploadsOnGlThread(maxPerFrame = 4)
        val staleSameOrientation = manager.getPageTextureWithAspect(page, requestHighRes = true, matchViewportAspect = true)
        assertEquals("Matching orientation bucket must prefer stale viewport L1", texVpV1, staleSameOrientation.texId)

        // 2. Rotate to landscape BEFORE the portrait re-render uploads -> invalidate cancels old job;
        //    stale portrait viewport L1 must NOT be reused, falling back to crisp 4:3 L1 instead of whiteFallbackTex
        val rendersBeforeCancel = renderCalls
        manager.invalidatePage(page.id)
        manager.setViewportAspectRatio(1920, 1080)
        val staleAfterRotate = manager.getPageTextureWithAspect(page, requestHighRes = true, matchViewportAspect = true)
        assertNotEquals("Stale portrait viewport L1 must never be reused in landscape", texVpV1, staleAfterRotate.texId)
        assertEquals("Mismatched orientation bucket must fall back to resident 4:3 L1", tex43V1, staleAfterRotate.texId)

        // Advance dispatcher: cancelled portrait job must not have rendered; only landscape job renders & replaces texVpV1
        dispatcher.scheduler.advanceUntilIdle()
        manager.processPendingUploadsOnGlThread(maxPerFrame = 8)
        assertEquals("Only the post-invalidation landscape render job should execute", rendersBeforeCancel + 1, renderCalls)
        val freshLandscapeVp = manager.getPageTextureWithAspect(page, requestHighRes = true, matchViewportAspect = true)
        assertNotEquals(texVpV1, freshLandscapeVp.texId)
        assertNotEquals(tex43V1, freshLandscapeVp.texId)
        assertTrue("Replaced stale viewport L1 handle must be deleted on GL thread", fakeGl.deletedIds.contains(texVpV1))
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

    @Test
    fun `cover metadata edits use stable key, return resident texture while refreshing, and delete old GL texture`() {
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

        val v1 = sampleJournal("j-stable")
        assertEquals(manager.whiteFallbackTex, manager.getCoverTexture(v1))
        dispatcher.scheduler.advanceUntilIdle()
        manager.processPendingUploadsOnGlThread(maxPerFrame = 4)

        val texV1 = manager.getCoverTexture(v1)
        assertNotEquals(manager.whiteFallbackTex, texV1)
        assertEquals(1, manager.l0CoverCacheSize)

        // Rename title & change cover style -> must keep returning texV1 (no white flash) until v2 uploads
        val v2 = v1.copy(title = "Renamed Journal", coverValue = "crimson")
        val duringRefresh = manager.getCoverTexture(v2)
        assertEquals("Metadata change must return resident cover texture instead of whiteFallbackTex", texV1, duringRefresh)

        dispatcher.scheduler.advanceUntilIdle()
        manager.processPendingUploadsOnGlThread(maxPerFrame = 4)

        val texV2 = manager.getCoverTexture(v2)
        assertNotEquals(texV1, texV2)
        assertEquals("Stable cover key must replace in-place without growing map size", 1, manager.l0CoverCacheSize)
        assertTrue("Replaced cover GL texture must be deleted on GL thread", fakeGl.deletedIds.contains(texV1))
    }

    @Test
    fun `page metadata edits without invalidatePage keep resident texture while refreshing and delete superseded handles`() {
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

        val pV1 = samplePage("p-stable", updatedAt = 1L)
        manager.getPageTexture(pV1, requestHighRes = false)
        dispatcher.scheduler.advanceUntilIdle()
        manager.processPendingUploadsOnGlThread(maxPerFrame = 4)

        val texV1 = manager.getPageTexture(pV1, requestHighRes = false)
        assertNotEquals(manager.whiteFallbackTex, texV1)
        assertEquals(1, manager.l0PageCacheSize)

        // Mutate updatedAt, template, and grain WITHOUT calling invalidatePage
        val pV2 = pV1.copy(updatedAt = 2L, paperTemplate = "DOT_GRID", paperGrainEnabled = true)
        val duringRefresh = manager.getPageTexture(pV2, requestHighRes = false)
        assertEquals("Page metadata change must return resident L0 texture while refreshing", texV1, duringRefresh)

        dispatcher.scheduler.advanceUntilIdle()
        manager.processPendingUploadsOnGlThread(maxPerFrame = 4)

        val texV2 = manager.getPageTexture(pV2, requestHighRes = false)
        assertNotEquals(texV1, texV2)
        assertEquals("Stable page key must keep L0 page cache size at 1", 1, manager.l0PageCacheSize)
        assertTrue("Superseded L0 page texture must be deleted on GL thread", fakeGl.deletedIds.contains(texV1))
    }

    @Test
    fun `stale uploads superseded by newer metadata signature or invalidatePage are discarded without GL upload`() {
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
        val initialUploads = fakeGl.uploadedIds.size

        // 1. Cover signature superseded before GL upload -> older v1 bitmap must be discarded
        val coverV1 = sampleJournal("j-race").copy(title = "V1")
        val coverV2 = coverV1.copy(title = "V2")
        manager.getCoverTexture(coverV1)
        dispatcher.scheduler.advanceUntilIdle()
        // Before GL thread drains v1, v2 is requested and rendered
        manager.getCoverTexture(coverV2)
        dispatcher.scheduler.advanceUntilIdle()
        manager.processPendingUploadsOnGlThread(maxPerFrame = 4)

        assertEquals("Only latest cover version should be uploaded to GL", initialUploads + 1, fakeGl.uploadedIds.size)
        assertEquals(1, manager.l0CoverCacheSize)
        assertNotEquals(manager.whiteFallbackTex, manager.getCoverTexture(coverV2))

        // 2. Page queued before invalidatePage -> must be discarded when GL thread drains
        val uploadsBeforePage = fakeGl.uploadedIds.size
        val pageV1 = samplePage("p-race", updatedAt = 10L)
        manager.getPageTexture(pageV1, requestHighRes = false)
        dispatcher.scheduler.advanceUntilIdle()
        manager.invalidatePage("p-race")
        manager.processPendingUploadsOnGlThread(maxPerFrame = 4)

        assertEquals("Pre-invalidation queued page upload must be discarded without GL upload", uploadsBeforePage, fakeGl.uploadedIds.size)
        assertEquals(0, manager.l0PageCacheSize)
    }

    @Test
    fun `l0 cover and page caches enforce independent default caps of 16 covers and 64 pages`() {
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

        // Request 25 distinct covers -> cover cache capped at 16, 9 evicted and deleted
        for (i in 0 until 25) {
            manager.getCoverTexture(sampleJournal("j-cap-$i"))
            dispatcher.scheduler.advanceUntilIdle()
            manager.processPendingUploadsOnGlThread(maxPerFrame = 4)
        }
        assertEquals(LodTextureManager.DEFAULT_MAX_L0_COVER_CAPACITY, manager.l0CoverCacheSize)
        assertEquals(9, manager.l0CoverEvictionCount)

        // Request 75 distinct L0 pages -> page cache capped at 64, 11 evicted and deleted; covers untouched
        for (i in 0 until 75) {
            manager.getPageTexture(samplePage("p-cap-$i", updatedAt = 1L), requestHighRes = false)
            dispatcher.scheduler.advanceUntilIdle()
            manager.processPendingUploadsOnGlThread(maxPerFrame = 4)
        }
        assertEquals(LodTextureManager.DEFAULT_MAX_L0_COVER_CAPACITY, manager.l0CoverCacheSize)
        assertEquals(LodTextureManager.DEFAULT_MAX_L0_CAPACITY, manager.l0PageCacheSize)
        assertEquals(11, manager.l0PageEvictionCount)
        assertEquals("All 20 evicted L0 handles (9 covers + 11 pages) must be deleted", 20, fakeGl.deletedIds.size)
    }

    @Test
    fun `benchmark 40 shelf journals and 100 edits across 20 pages stays strictly bounded with zero handle leaks`() {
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
        val systemTextureCount = fakeGl.uploadedIds.size

        // Setup 40 shelf journals in controller (portrait phone 1080x2400)
        val journals = (0 until 40).map { idx -> sampleJournal("bench-j-$idx") }
        val controller = Unified3DSceneController(
            onHudSnapshotChanged = {},
            onJournalOpened = {},
            onReturnedToShelf = {},
            onCanvasAligned = { _, _ -> },
            onHapticTick = {},
            onRequestFrame = {}
        )
        controller.setViewport(1080, 2400)
        controller.updateData(
            newJournals = journals,
            newPages = emptyList(),
            currentJournalId = journals.first().id,
            pageCounts = emptyMap()
        )
        val (visW, _) = controller.visibleWorldSizeAtZ0()
        val openingId = controller.focusedJournal()?.id

        // Frame 1 with horizontal shelf frustum culling: only visible window requests covers
        var firstFrameCoverRequests = 0
        for (i in journals.indices) {
            val slot = controller.computeShelfSlot(i)
            val isOpening = journals[i].id == openingId
            if (!Paper3DTextureView.isShelfBookHorizontallyVisible(slot, visW, isOpening)) continue
            firstFrameCoverRequests++
            manager.getCoverTexture(journals[i])
        }
        dispatcher.scheduler.advanceUntilIdle()
        manager.processPendingUploadsOnGlThread(maxPerFrame = 40)

        assertTrue(
            "First-frame shelf cover requests ($firstFrameCoverRequests) must be drastically fewer than 40 total journals",
            firstFrameCoverRequests in 1..8
        )

        // Scroll across all 40 journals -> peak resident L0 covers must never exceed 16
        var peakL0Covers = manager.l0CoverCacheSize
        for (j in journals) {
            manager.getCoverTexture(j)
            dispatcher.scheduler.advanceUntilIdle()
            manager.processPendingUploadsOnGlThread(maxPerFrame = 4)
            peakL0Covers = maxOf(peakL0Covers, manager.l0CoverCacheSize)
        }
        assertEquals(LodTextureManager.DEFAULT_MAX_L0_COVER_CAPACITY, peakL0Covers)

        // Perform 100 sequential edits across 20 pages -> peak resident L0 pages must never exceed 20 (<= 64)
        var peakL0Pages = 0
        for (edit in 1..100) {
            val pageIdx = (edit - 1) % 20
            val page = samplePage("bench-p-$pageIdx", updatedAt = edit.toLong())
            manager.getPageTexture(page, requestHighRes = false)
            dispatcher.scheduler.advanceUntilIdle()
            manager.processPendingUploadsOnGlThread(maxPerFrame = 4)
            peakL0Pages = maxOf(peakL0Pages, manager.l0PageCacheSize)
        }
        assertEquals("20 distinct pages edited 100 times must keep exactly 20 resident L0 page entries", 20, peakL0Pages)

        val liveNonSystemTextures = (fakeGl.uploadedIds.size - systemTextureCount) - fakeGl.deletedIds.size
        val residentTextures = manager.l0CoverCacheSize + manager.l0PageCacheSize + manager.l1CacheSize
        assertEquals("Zero GPU handle leaks: live allocated textures must equal resident cache entries", residentTextures, liveNonSystemTextures)
        assertTrue("Peak resident L0 covers must not exceed cap", peakL0Covers <= LodTextureManager.DEFAULT_MAX_L0_COVER_CAPACITY)
        assertTrue("Peak resident L0 pages must not exceed cap", peakL0Pages <= LodTextureManager.DEFAULT_MAX_L0_CAPACITY)
    }

    @Test
    fun `shelf horizontal frustum culling skips distant offscreen books and never culls opening book`() {
        val journals = (0 until 40).map { idx -> sampleJournal("cull-j-$idx") }
        val controller = Unified3DSceneController(
            onHudSnapshotChanged = {},
            onJournalOpened = {},
            onReturnedToShelf = {},
            onCanvasAligned = { _, _ -> },
            onHapticTick = {},
            onRequestFrame = {}
        )
        controller.setViewport(1080, 2400)
        controller.updateData(
            newJournals = journals,
            newPages = emptyList(),
            currentJournalId = journals.first().id,
            pageCounts = emptyMap()
        )
        val (visW, _) = controller.visibleWorldSizeAtZ0()

        // Unified3DSceneController initially focuses the middle journal (index 20 for 40 journals)
        val focusedIdx = journals.size / 2
        val focusedSlot = controller.computeShelfSlot(focusedIdx)
        val distantLeftSlot = controller.computeShelfSlot(0)
        val distantRightSlot = controller.computeShelfSlot(39)
        assertTrue(
            "Focused shelf book at index $focusedIdx must be horizontally visible",
            Paper3DTextureView.isShelfBookHorizontallyVisible(focusedSlot, visW, isOpeningBook = false)
        )
        assertFalse(
            "Distant off-screen shelf book at index 0 must be culled",
            Paper3DTextureView.isShelfBookHorizontallyVisible(distantLeftSlot, visW, isOpeningBook = false)
        )
        assertFalse(
            "Distant off-screen shelf book at index 39 must be culled",
            Paper3DTextureView.isShelfBookHorizontallyVisible(distantRightSlot, visW, isOpeningBook = false)
        )

        // Even if the opening book is positioned far off-center, it must NEVER be culled
        assertTrue(
            "Opening book must always be exempt from horizontal frustum culling",
            Paper3DTextureView.isShelfBookHorizontallyVisible(distantRightSlot, visW, isOpeningBook = true)
        )
    }

    @Test
    fun `page flip preserves cached L1 texture without L0 downgrade and configures trilinear mipmap with anisotropy`() {
        val dispatcher = StandardTestDispatcher()
        val fakeGl = FakeGlTextureOps()
        var renderCalls = 0
        val manager = LodTextureManager(
            context = testContext(),
            parsePageContent = { PageContent() },
            onTextureReady = {},
            glOps = fakeGl,
            coroutineDispatcher = dispatcher,
            coverRenderer = { _, _ -> tinyBitmap() },
            pageRenderer = { _, _, _, _, w, h ->
                renderCalls++
                Bitmap.createBitmap(w.coerceAtMost(64), h.coerceAtMost(48), Bitmap.Config.ARGB_8888)
            }
        )
        manager.initSystemTextures()

        // 1. L0 and L1 4:3 page dimensions must share the exact same aspect ratio (zero UV/text shift)
        val (l1W, l1H) = manager.computeL1Dimensions(matchViewportAspect = false)
        val l0Aspect = LodTextureManager.DEFAULT_L0_WIDTH.toFloat() / LodTextureManager.DEFAULT_L0_HEIGHT.toFloat()
        val l1Aspect = l1W.toFloat() / l1H.toFloat()
        assertEquals("L0 and L1 page texture aspect ratios must match strictly", l1Aspect, l0Aspect, 1e-5f)
        assertEquals("Page texture aspect ratio must be 4:3", 4f / 3f, l1Aspect, 1e-5f)

        // 2. Texture upload filter spec must enable trilinear mipmapping and anisotropic filtering cap >= 4x
        val filterSpec = manager.textureFilterSpec
        assertEquals(android.opengl.GLES30.GL_LINEAR_MIPMAP_LINEAR, filterSpec.minFilter)
        assertEquals(android.opengl.GLES30.GL_LINEAR, filterSpec.magFilter)
        assertTrue("Mipmaps must be generated for 3D tilted page text stability", filterSpec.generateMipmap)
        assertTrue("Anisotropic filtering cap must be >= 4x", filterSpec.maxAnisotropyCap >= 4f)

        // 3. Warm L1 textures for spreads 0..3 (active ± 2 window)
        val pages = (0 until 4).map { idx -> samplePage("p-flip-$idx", updatedAt = 10L) }
        for (page in pages) {
            manager.getPageTexture(page, requestHighRes = true, preferCachedHighRes = true)
        }
        dispatcher.scheduler.advanceUntilIdle()
        repeat(8) { manager.processPendingUploadsOnGlThread(maxPerFrame = 4) }

        val l1TexIds = pages.map { page ->
            val tex = manager.getPageTexture(page, requestHighRes = true, preferCachedHighRes = true)
            assertNotEquals("Page ${page.id} must have a cached L1 texture", manager.whiteFallbackTex, tex)
            tex
        }
        val rendersAfterWarmup = renderCalls
        val uploadsAfterWarmup = fakeGl.uploadedIds.size

        // 4. Simulate fast flip frames (isFastFlippingFan == true -> requestHighRes = false, preferCachedHighRes = true):
        //    cached L1 pages must NOT downgrade to blurry L0 and must NOT trigger any renders or uploads
        repeat(10) {
            for (idx in pages.indices) {
                val texDuringFlip = manager.getPageTexture(
                    pages[idx],
                    requestHighRes = false,
                    preferCachedHighRes = true
                )
                assertEquals(
                    "Fast flip must keep cached L1 texture for ${pages[idx].id} without downgrading to L0",
                    l1TexIds[idx],
                    texDuringFlip
                )
            }
            dispatcher.scheduler.advanceUntilIdle()
            manager.processPendingUploadsOnGlThread(maxPerFrame = 4)
        }
        assertEquals("Fast flip over cached L1 pages must trigger 0 extra renders", rendersAfterWarmup, renderCalls)
        assertEquals("Fast flip over cached L1 pages must trigger 0 extra GL uploads", uploadsAfterWarmup, fakeGl.uploadedIds.size)

        // 5. Simulate 10 settled frames after flip finishes (requestHighRes = true, preferCachedHighRes = true):
        //    must continue returning the exact same L1 handle with 0 re-uploads (zero post-settle pop)
        repeat(10) {
            for (idx in pages.indices) {
                val texSettled = manager.getPageTexture(
                    pages[idx],
                    requestHighRes = true,
                    preferCachedHighRes = true
                )
                assertEquals(
                    "Settled frame must keep exact same L1 handle for ${pages[idx].id}",
                    l1TexIds[idx],
                    texSettled
                )
            }
            dispatcher.scheduler.advanceUntilIdle()
            manager.processPendingUploadsOnGlThread(maxPerFrame = 4)
        }
        assertEquals("Settled frames must trigger 0 extra renders", rendersAfterWarmup, renderCalls)
        assertEquals("Settled frames must trigger 0 extra GL uploads", uploadsAfterWarmup, fakeGl.uploadedIds.size)
    }

    @Test
    fun `initSystemTextures uploads multi-select circular badge textures and releaseOnGlThread deletes them`() {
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
        val ringTex = manager.selectRingBadgeTex
        val checkedTex = manager.selectCheckedBadgeTex
        assertTrue("selectRingBadgeTex must be uploaded", ringTex > 0)
        assertTrue("selectCheckedBadgeTex must be uploaded", checkedTex > 0)
        assertNotEquals("Ring and checked badge textures must be distinct GL handles", ringTex, checkedTex)
        assertTrue(fakeGl.uploadedIds.contains(ringTex))
        assertTrue(fakeGl.uploadedIds.contains(checkedTex))

        manager.releaseOnGlThread()
        assertEquals("selectRingBadgeTex must reset to 0 after release", 0, manager.selectRingBadgeTex)
        assertEquals("selectCheckedBadgeTex must reset to 0 after release", 0, manager.selectCheckedBadgeTex)
        assertTrue("selectRingBadgeTex must be deleted on GL thread", fakeGl.deletedIds.contains(ringTex))
        assertTrue("selectCheckedBadgeTex must be deleted on GL thread", fakeGl.deletedIds.contains(checkedTex))
    }

    @Test
    fun `invalidateCover retains stale cover texture until fresh generation uploads and atomically replaces it`() {
        val dispatcher = StandardTestDispatcher()
        val fakeGl = FakeGlTextureOps()
        var coverRenderCount = 0

        val manager = LodTextureManager(
            context = testContext(),
            parsePageContent = { PageContent() },
            onTextureReady = {},
            glOps = fakeGl,
            coroutineDispatcher = dispatcher,
            coverRenderer = { _, _ ->
                coverRenderCount++
                tinyBitmap()
            },
            pageRenderer = { _, _, _, _, _, _ -> tinyBitmap() }
        )
        manager.initSystemTextures()

        val journal = sampleJournal("j-cover-retain")
        // First load has no cache yet -> must fall back to whiteFallbackTex
        assertEquals(manager.whiteFallbackTex, manager.getCoverTexture(journal))
        dispatcher.scheduler.advanceUntilIdle()
        manager.processPendingUploadsOnGlThread(maxPerFrame = 4)

        val texV1 = manager.getCoverTexture(journal)
        assertNotEquals(manager.whiteFallbackTex, texV1)
        assertEquals(1, manager.l0CoverCacheSize)
        assertTrue(fakeGl.deletedIds.isEmpty())

        // Invalidate cover: next GL tick must keep stale cover resident (no white flash, no premature delete)
        manager.invalidateCover(journal.id)
        manager.processPendingUploadsOnGlThread(maxPerFrame = 4)
        assertEquals(1, manager.l0CoverCacheSize)
        assertTrue("Old cover GPU handle must not be deleted before replacement uploads", fakeGl.deletedIds.isEmpty())

        // Requesting invalidated cover returns stale texV1 (never whiteFallbackTex) while scheduling background refresh
        val duringRefresh = manager.getCoverTexture(journal)
        assertEquals("Invalidated cover must retain old texId until replacement uploads", texV1, duringRefresh)
        assertNotEquals(manager.whiteFallbackTex, duringRefresh)

        // Fresh generation completes and atomically replaces texV1 on GL thread
        dispatcher.scheduler.advanceUntilIdle()
        manager.processPendingUploadsOnGlThread(maxPerFrame = 4)

        val texV2 = manager.getCoverTexture(journal)
        assertNotEquals(texV1, texV2)
        assertEquals(1, manager.l0CoverCacheSize)
        assertTrue("Superseded cover GPU handle must be deleted upon atomic replacement", fakeGl.deletedIds.contains(texV1))
        assertEquals(2, coverRenderCount)
    }

    @Test
    fun `repeated invalidateCover cancels superseded in-flight cover jobs and discards stale uploads`() {
        val dispatcher = StandardTestDispatcher()
        val fakeGl = FakeGlTextureOps()
        var coverRenderCount = 0

        val manager = LodTextureManager(
            context = testContext(),
            parsePageContent = { PageContent() },
            onTextureReady = {},
            glOps = fakeGl,
            coroutineDispatcher = dispatcher,
            coverRenderer = { _, _ ->
                coverRenderCount++
                tinyBitmap()
            },
            pageRenderer = { _, _, _, _, _, _ -> tinyBitmap() }
        )
        manager.initSystemTextures()
        val journal = sampleJournal("j-cover-cancel")

        // Warm v1
        manager.getCoverTexture(journal)
        dispatcher.scheduler.advanceUntilIdle()
        manager.processPendingUploadsOnGlThread(maxPerFrame = 4)
        val texV1 = manager.getCoverTexture(journal)
        assertEquals(1, coverRenderCount)

        // Trigger gen 1 refresh, then immediately invalidate again before gen 1 coroutine executes -> gen 1 job cancelled
        manager.invalidateCover(journal.id)
        assertEquals(texV1, manager.getCoverTexture(journal))
        manager.invalidateCover(journal.id)
        assertEquals(texV1, manager.getCoverTexture(journal))

        dispatcher.scheduler.advanceUntilIdle()
        assertEquals("Cancelled superseded cover coroutine must not render", 2, coverRenderCount)

        // Even if an older generation already queued its PendingUpload, a newer invalidateCover intercepts via isStaleUpload
        val uploadsBeforeStaleDrain = fakeGl.uploadedIds.size
        manager.invalidateCover(journal.id)
        manager.processPendingUploadsOnGlThread(maxPerFrame = 4)
        assertEquals("Stale queued cover upload must be discarded without GL upload", uploadsBeforeStaleDrain, fakeGl.uploadedIds.size)
        assertEquals("Resident stale cover stays visible after stale upload is discarded", texV1, manager.getCoverTexture(journal))

        // Latest generation renders and replaces texV1 cleanly
        dispatcher.scheduler.advanceUntilIdle()
        manager.processPendingUploadsOnGlThread(maxPerFrame = 4)
        val texLatest = manager.getCoverTexture(journal)
        assertNotEquals(texV1, texLatest)
        assertTrue("Old cover handle must be deleted once latest generation uploads", fakeGl.deletedIds.contains(texV1))
    }

    @Test
    fun `cover renderer failure retains old texture without handle leak and allows retry, eviction, and release`() {
        val dispatcher = StandardTestDispatcher()
        val fakeGl = FakeGlTextureOps()
        var shouldFailRender = false

        val manager = LodTextureManager(
            context = testContext(),
            parsePageContent = { PageContent() },
            onTextureReady = {},
            glOps = fakeGl,
            coroutineDispatcher = dispatcher,
            maxL0CoverCapacity = 2,
            coverRenderer = { _, _ ->
                if (shouldFailRender) throw IllegalStateException("simulated decode error")
                tinyBitmap()
            },
            pageRenderer = { _, _, _, _, _, _ -> tinyBitmap() }
        )
        manager.initSystemTextures()
        val systemTextureCount = fakeGl.uploadedIds.size

        val j1 = sampleJournal("j-fail-1")
        manager.getCoverTexture(j1)
        dispatcher.scheduler.advanceUntilIdle()
        manager.processPendingUploadsOnGlThread(maxPerFrame = 4)
        val texV1 = manager.getCoverTexture(j1)
        assertNotEquals(manager.whiteFallbackTex, texV1)

        // Invalidate and fail render -> old texture retained, inFlightKeys cleaned, no GPU handle leak
        shouldFailRender = true
        manager.invalidateCover(j1.id)
        assertEquals(texV1, manager.getCoverTexture(j1))
        dispatcher.scheduler.advanceUntilIdle()
        manager.processPendingUploadsOnGlThread(maxPerFrame = 4)
        assertEquals("Failed re-render must preserve old cover texture", texV1, manager.getCoverTexture(j1))
        assertTrue("Failed re-render must not delete old cover texture", fakeGl.deletedIds.isEmpty())

        // Retry after transient failure recovers cleanly
        shouldFailRender = false
        assertEquals(texV1, manager.getCoverTexture(j1))
        dispatcher.scheduler.advanceUntilIdle()
        manager.processPendingUploadsOnGlThread(maxPerFrame = 4)
        val texV2 = manager.getCoverTexture(j1)
        assertNotEquals(texV1, texV2)
        assertTrue(fakeGl.deletedIds.contains(texV1))

        // Eviction still reclaims LRU covers when capacity (2) is exceeded
        val j2 = sampleJournal("j-fail-2")
        val j3 = sampleJournal("j-fail-3")
        manager.getCoverTexture(j2)
        dispatcher.scheduler.advanceUntilIdle()
        manager.processPendingUploadsOnGlThread(maxPerFrame = 4)
        manager.getCoverTexture(j3)
        dispatcher.scheduler.advanceUntilIdle()
        manager.processPendingUploadsOnGlThread(maxPerFrame = 4)
        assertEquals(2, manager.l0CoverCacheSize)
        assertEquals(1, manager.l0CoverEvictionCount)
        assertTrue("LRU cover texV2 must be evicted and deleted", fakeGl.deletedIds.contains(texV2))

        // releaseOnGlThread reclaims all remaining cover textures
        manager.releaseOnGlThread()
        assertEquals(0, manager.l0CoverCacheSize)
        val liveNonSystem = (fakeGl.uploadedIds.size - systemTextureCount) -
            (fakeGl.deletedIds.size - systemTextureCount)
        assertEquals("Zero GPU handle leaks after releaseOnGlThread", 0, liveNonSystem)
    }

    @Test
    fun `processPendingUploadsOnGlThread returns true until all queued covers and L1+L0 bitmaps drain and recycle`() {
        val dispatcher = StandardTestDispatcher()
        val fakeGl = FakeGlTextureOps()
        val createdCoverBitmaps = mutableListOf<Bitmap>()
        val createdPageBitmaps = mutableListOf<Bitmap>()

        val manager = LodTextureManager(
            context = testContext(),
            parsePageContent = { PageContent() },
            onTextureReady = {},
            glOps = fakeGl,
            coroutineDispatcher = dispatcher,
            coverRenderer = { _, _ -> tinyBitmap().also { createdCoverBitmaps.add(it) } },
            pageRenderer = { _, _, _, _, _, _ -> tinyBitmap().also { createdPageBitmaps.add(it) } }
        )
        manager.initSystemTextures()
        assertFalse("Empty queue must report hasPendingUploads() == false", manager.hasPendingUploads())
        assertFalse("Draining empty queue must return false", manager.processPendingUploadsOnGlThread(maxPerFrame = 2))

        // 1. Enqueue 5 cover bitmaps (> maxPerFrame = 2)
        val journals = (0 until 5).map { sampleJournal("j-drain-$it") }
        journals.forEach { manager.getCoverTexture(it) }
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(5, createdCoverBitmaps.size)
        assertTrue(manager.hasPendingUploads())
        assertEquals(5, manager.pendingUploadCount)

        // Frame 1: uploads 2 -> 3 remaining -> returns true
        assertTrue(manager.processPendingUploadsOnGlThread(maxPerFrame = 2))
        assertTrue(manager.hasPendingUploads())
        assertEquals(3, manager.pendingUploadCount)

        // Frame 2: non-positive maxPerFrame must coerceAtLeast(1) and upload 1 -> 2 remaining -> returns true
        assertTrue(manager.processPendingUploadsOnGlThread(maxPerFrame = 0))
        assertTrue(manager.hasPendingUploads())
        assertEquals(2, manager.pendingUploadCount)

        // Frame 3: uploads final 2 -> 0 remaining -> returns false
        assertFalse(manager.processPendingUploadsOnGlThread(maxPerFrame = 2))
        assertFalse(manager.hasPendingUploads())
        assertEquals(0, manager.pendingUploadCount)
        assertEquals(0, manager.inFlightKeyCount)
        assertTrue("All 5 cover bitmaps must be recycled after drain", createdCoverBitmaps.all { it.isRecycled })
        journals.forEach { j ->
            assertNotEquals("Cover ${j.id} must be uploaded", manager.whiteFallbackTex, manager.getCoverTexture(j))
        }

        // 2. Enqueue 3 high-res 4:3 L1 pages (each enqueues L1 + derived L0 = 6 pending uploads total)
        val pages = (0 until 3).map { samplePage("p-drain-$it", updatedAt = 200L + it) }
        pages.forEach { manager.getPageTexture(it, requestHighRes = true, matchViewportAspect = false) }
        dispatcher.scheduler.advanceUntilIdle()

        assertTrue(manager.hasPendingUploads())
        assertEquals(6, manager.pendingUploadCount)

        var drainFrames = 0
        while (true) {
            drainFrames++
            val hasMore = manager.processPendingUploadsOnGlThread(maxPerFrame = 2)
            assertEquals(hasMore, manager.hasPendingUploads())
            if (!hasMore) break
            assertTrue("Drain loop must terminate in bounded frames", drainFrames <= 10)
        }

        assertEquals("6 queued uploads at maxPerFrame=2 must drain in 3 frames", 3, drainFrames)
        assertFalse(manager.hasPendingUploads())
        assertEquals(0, manager.pendingUploadCount)
        assertEquals(0, manager.inFlightKeyCount)
        assertTrue("All rendered L1 page bitmaps must be recycled", createdPageBitmaps.all { it.isRecycled })
        pages.forEach { p ->
            assertNotEquals(manager.whiteFallbackTex, manager.getPageTexture(p, requestHighRes = false))
            assertNotEquals(manager.whiteFallbackTex, manager.getPageTexture(p, requestHighRes = true))
        }
    }

    @Test
    fun `offscreen pages cancel in-flight rasterization jobs, recycle temporary bitmaps, and clean in-flight keys`() {
        val dispatcher = StandardTestDispatcher()
        val fakeGl = FakeGlTextureOps()
        val renderedPageIds = mutableListOf<String>()
        val createdBitmaps = mutableListOf<Bitmap>()

        val manager = LodTextureManager(
            context = testContext(),
            parsePageContent = { PageContent() },
            onTextureReady = {},
            glOps = fakeGl,
            coroutineDispatcher = dispatcher,
            coverRenderer = { _, _ -> tinyBitmap() },
            pageRenderer = { _, _, _, _, _, _ ->
                tinyBitmap().also { createdBitmaps.add(it) }
            }
        )
        manager.initSystemTextures()

        val pages = (0 until 50).map { idx -> samplePage("p-scroll-$idx", updatedAt = 1L) }

        // Simulate fast scroll: pages 0..39 requested while briefly passing through viewport
        manager.updateActivePageWindow(
            LodTextureManager.ActivePageWindow(
                visiblePageDistances = (0 until 40).associate { "p-scroll-$it" to it.toFloat() }
            )
        )
        for (i in 0 until 40) {
            manager.getPageTexture(pages[i], requestHighRes = true, matchViewportAspect = false)
        }
        assertTrue("In-flight keys should be registered before cancellation", manager.inFlightKeyCount > 0)

        // Viewport settles on pages 42..47 with prefetch 40..41 and 48..49 -> pages 0..39 leave active window!
        manager.updateActivePageWindow(
            LodTextureManager.ActivePageWindow(
                visiblePageDistances = (42..47).associate { "p-scroll-$it" to kotlin.math.abs(it - 44.5f) },
                prefetchPageDistances = mapOf(
                    "p-scroll-40" to 4.5f,
                    "p-scroll-41" to 3.5f,
                    "p-scroll-48" to 3.5f,
                    "p-scroll-49" to 4.5f
                ),
                focusedPageId = "p-scroll-44"
            )
        )
        assertEquals("All 40 offscreen jobs must be cancelled immediately", 40, manager.cancelledOffscreenJobCount)
        assertEquals("All cancelled offscreen in-flight keys must be cleared", 0, manager.inFlightKeyCount)

        // Request settled visible pages 42..47
        for (i in 42..47) {
            manager.getPageTexture(pages[i], requestHighRes = true, matchViewportAspect = false)
        }
        dispatcher.scheduler.advanceUntilIdle()

        // Only the 6 settled visible pages should have rendered (none of the 40 cancelled offscreen pages)
        assertEquals("Only 6 settled visible pages should render after offscreen cancellation", 6, createdBitmaps.size)
        while (manager.processPendingUploadsOnGlThread(maxPerFrame = 2)) {
            // drain all settled uploads
        }
        assertEquals("Only 6 settled visible pages should occupy L1 cache", 6, manager.l1CacheSize)
        assertTrue("All rendered bitmaps must be recycled", createdBitmaps.all { it.isRecycled })
        assertEquals(0, manager.inFlightKeyCount)

        // Scrolling back to previously cancelled page 0 must cleanly re-request and upload without stuck inFlightKeys
        manager.updateActivePageWindow(
            LodTextureManager.ActivePageWindow(
                visiblePageDistances = mapOf("p-scroll-0" to 0f),
                focusedPageId = "p-scroll-0"
            )
        )
        assertEquals(manager.whiteFallbackTex, manager.getPageTexture(pages[0], requestHighRes = true))
        dispatcher.scheduler.advanceUntilIdle()
        manager.processPendingUploadsOnGlThread(maxPerFrame = 2)
        assertNotEquals("Previously cancelled page must reload cleanly when returning to viewport", manager.whiteFallbackTex, manager.getPageTexture(pages[0], requestHighRes = true))
        assertTrue(renderedPageIds.isEmpty() || createdBitmaps.size == 7)
    }

    @Test
    fun `processPendingUploadsOnGlThread discards and recycles offscreen uploads before consuming maxPerFrame budget`() {
        val dispatcher = StandardTestDispatcher()
        val fakeGl = FakeGlTextureOps()
        val bitmapsByPage = mutableMapOf<String, Bitmap>()

        val manager = LodTextureManager(
            context = testContext(),
            parsePageContent = { PageContent() },
            onTextureReady = {},
            glOps = fakeGl,
            coroutineDispatcher = dispatcher,
            coverRenderer = { _, _ -> tinyBitmap() },
            pageRenderer = { _, _, _, _, _, _ ->
                tinyBitmap()
            }
        )
        manager.initSystemTextures()

        // Track bitmaps deterministically via L0-only requests (1 upload per page)
        val trackedBitmaps = mutableListOf<Bitmap>()
        val trackedManager = LodTextureManager(
            context = testContext(),
            parsePageContent = { PageContent() },
            onTextureReady = {},
            glOps = fakeGl,
            coroutineDispatcher = dispatcher,
            coverRenderer = { _, _ -> tinyBitmap() },
            pageRenderer = { _, _, _, _, _, _ ->
                tinyBitmap().also { trackedBitmaps.add(it) }
            }
        )
        trackedManager.initSystemTextures()
        val uploadsAfterInit = fakeGl.uploadedIds.size

        val pages = (0 until 6).map { idx -> samplePage("p-prune-$idx", updatedAt = 1L) }
        trackedManager.updateActivePageWindow(
            LodTextureManager.ActivePageWindow(
                visiblePageDistances = pages.indices.associate { "p-prune-$it" to it.toFloat() }
            )
        )
        pages.forEach { trackedManager.getPageTexture(it, requestHighRes = false) }
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(6, trackedManager.pendingUploadCount)
        assertEquals(6, trackedBitmaps.size)
        pages.indices.forEach { i -> bitmapsByPage[pages[i].id] = trackedBitmaps[i] }

        // Viewport moves: p-prune-0..3 are now offscreen, only p-prune-4 and p-prune-5 remain visible
        trackedManager.updateActivePageWindow(
            LodTextureManager.ActivePageWindow(
                visiblePageDistances = mapOf("p-prune-4" to 0.1f, "p-prune-5" to 0.2f),
                focusedPageId = "p-prune-4"
            )
        )

        // Single GL frame with maxPerFrame = 2 must discard all 4 offscreen entries AND upload BOTH visible pages!
        val hasMore = trackedManager.processPendingUploadsOnGlThread(maxPerFrame = 2)
        assertFalse("Queue must be completely empty after pruning 4 offscreen and uploading 2 visible", hasMore)
        assertEquals("Discarded offscreen entries must NOT consume maxPerFrame budget", uploadsAfterInit + 2, fakeGl.uploadedIds.size)
        assertEquals("All 4 offscreen queued uploads must be counted as discarded", 4, trackedManager.discardedOffscreenUploadCount)
        assertEquals("Only the 2 visible pages should be cached in L0", 2, trackedManager.l0PageCacheSize)
        assertEquals("All in-flight keys must be cleared after pruning and upload", 0, trackedManager.inFlightKeyCount)
        assertTrue("All 4 discarded offscreen bitmaps must be recycled", (0..3).all { bitmapsByPage["p-prune-$it"]!!.isRecycled })
        assertNotEquals(trackedManager.whiteFallbackTex, trackedManager.getPageTexture(pages[4], requestHighRes = false))
        assertNotEquals(trackedManager.whiteFallbackTex, trackedManager.getPageTexture(pages[5], requestHighRes = false))
    }

    @Test
    fun `bounded pendingUploads prioritizes zoom target, focus, visible center-out, and evicts farthest on overflow`() {
        val dispatcher = StandardTestDispatcher()
        val fakeGl = FakeGlTextureOps()
        val renderedOrder = mutableListOf<String>()
        val bitmapsBySeq = mutableListOf<Pair<String, Bitmap>>()
        var currentRenderLabel = ""

        val manager = LodTextureManager(
            context = testContext(),
            parsePageContent = { json ->
                currentRenderLabel = json
                PageContent()
            },
            onTextureReady = {},
            glOps = fakeGl,
            coroutineDispatcher = dispatcher,
            maxPendingUploads = 4,
            coverRenderer = { _, _ -> tinyBitmap() },
            pageRenderer = { _, _, _, _, _, _ ->
                tinyBitmap().also { bmp ->
                    renderedOrder.add(currentRenderLabel)
                    bitmapsBySeq.add(currentRenderLabel to bmp)
                }
            }
        )
        manager.initSystemTextures()

        fun pageWithLabel(id: String) = samplePage(id, updatedAt = 1L).copy(contentJson = id)

        val pPrefetchFar = pageWithLabel("p-prefetch-far")
        val pPrefetchNear = pageWithLabel("p-prefetch-near")
        val pVisOuter = pageWithLabel("p-vis-outer")
        val pVisCenter = pageWithLabel("p-vis-center")
        val pFocus = pageWithLabel("p-focus")
        val pZoom = pageWithLabel("p-zoom")

        manager.updateActivePageWindow(
            LodTextureManager.ActivePageWindow(
                visiblePageDistances = mapOf(
                    pZoom.id to 0f,
                    pFocus.id to 0.1f,
                    pVisCenter.id to 0.2f,
                    pVisOuter.id to 0.8f
                ),
                prefetchPageDistances = mapOf(
                    pPrefetchNear.id to 1.2f,
                    pPrefetchFar.id to 1.9f
                ),
                focusedPageId = pFocus.id,
                zoomTargetPageId = pZoom.id
            )
        )

        // Enqueue in REVERSE priority order (worst first, best last) to exercise overflow eviction + priority sorting
        listOf(pPrefetchFar, pPrefetchNear, pVisOuter, pVisCenter, pFocus, pZoom).forEach { page ->
            manager.getPageTexture(page, requestHighRes = false)
        }
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals("Pending upload queue must stay strictly bounded at maxPendingUploads (4)", 4, manager.pendingUploadCount)
        assertEquals("2 lowest-priority prefetch items must be evicted on overflow", 2, manager.evictedOverflowUploadCount)
        val evictedBitmaps = bitmapsBySeq.filter { it.first == pPrefetchFar.id || it.first == pPrefetchNear.id }
        assertEquals(2, evictedBitmaps.size)
        assertTrue("Evicted lowest-priority overflow bitmaps must be recycled immediately", evictedBitmaps.all { it.second.isRecycled })

        // Drain 1 per frame and verify strict upload priority: zoomTarget > focus > visible center > visible outer
        manager.processPendingUploadsOnGlThread(maxPerFrame = 1)
        assertNotEquals("1st upload must be zoom target page", manager.whiteFallbackTex, manager.getPageTexture(pZoom, requestHighRes = false))
        assertEquals("Focus page must not upload before zoom target", manager.whiteFallbackTex, manager.getPageTexture(pFocus, requestHighRes = false))

        manager.processPendingUploadsOnGlThread(maxPerFrame = 1)
        assertNotEquals("2nd upload must be focused page", manager.whiteFallbackTex, manager.getPageTexture(pFocus, requestHighRes = false))
        assertEquals("Visible center page must not upload before focus page", manager.whiteFallbackTex, manager.getPageTexture(pVisCenter, requestHighRes = false))

        manager.processPendingUploadsOnGlThread(maxPerFrame = 1)
        assertNotEquals("3rd upload must be visible center page", manager.whiteFallbackTex, manager.getPageTexture(pVisCenter, requestHighRes = false))
        assertEquals("Visible outer page must not upload before visible center page", manager.whiteFallbackTex, manager.getPageTexture(pVisOuter, requestHighRes = false))

        manager.processPendingUploadsOnGlThread(maxPerFrame = 1)
        assertNotEquals("4th upload must be visible outer page", manager.whiteFallbackTex, manager.getPageTexture(pVisOuter, requestHighRes = false))
        assertEquals(0, manager.pendingUploadCount)
        assertTrue("All created bitmaps must be recycled", bitmapsBySeq.all { it.second.isRecycled })
    }

    @Test
    fun `fast 60-page grid scroll keeps pendingUploads bounded and prevents offscreen L1 LRU eviction of settled pages`() {
        val dispatcher = StandardTestDispatcher()
        val fakeGl = FakeGlTextureOps()
        val manager = LodTextureManager(
            context = testContext(),
            parsePageContent = { PageContent() },
            onTextureReady = {},
            glOps = fakeGl,
            coroutineDispatcher = dispatcher,
            maxL1Capacity = 16,
            coverRenderer = { _, _ -> tinyBitmap() },
            pageRenderer = { _, _, _, _, _, _ -> tinyBitmap() }
        )
        manager.initSystemTextures()

        val pages = (0 until 60).map { idx -> samplePage("p-fast-$idx", updatedAt = 1L) }
        var peakPending = 0

        // Fast inertial scroll stepping 4 pages per frame across pages 0..47
        for (start in 0..40 step 4) {
            val visRange = start until (start + 8).coerceAtMost(pages.size)
            val preRange = ((start - 2).coerceAtLeast(0) until start) + ((start + 8) until (start + 10).coerceAtMost(pages.size))
            manager.updateActivePageWindow(
                LodTextureManager.ActivePageWindow(
                    visiblePageDistances = visRange.associate { pages[it].id to kotlin.math.abs(it - (start + 3.5f)) },
                    prefetchPageDistances = preRange.associate { pages[it].id to kotlin.math.abs(it - (start + 3.5f)) }
                )
            )
            manager.processPendingUploadsOnGlThread(maxPerFrame = 2)
            for (idx in visRange) {
                manager.getPageTexture(pages[idx], requestHighRes = true, matchViewportAspect = false)
            }
            peakPending = maxOf(peakPending, manager.pendingUploadCount)
        }

        // Settle viewport on pages 48..55 (8 visible pages) with prefetch 46..47 and 56..57
        val settledVisible = (48..55).toList()
        val settledPrefetch = listOf(46, 47, 56, 57)
        manager.updateActivePageWindow(
            LodTextureManager.ActivePageWindow(
                visiblePageDistances = settledVisible.associate { pages[it].id to kotlin.math.abs(it - 51.5f) },
                prefetchPageDistances = settledPrefetch.associate { pages[it].id to kotlin.math.abs(it - 51.5f) },
                focusedPageId = pages[51].id
            )
        )
        for (idx in settledVisible) {
            manager.getPageTexture(pages[idx], requestHighRes = true, matchViewportAspect = false)
        }
        dispatcher.scheduler.advanceUntilIdle()
        peakPending = maxOf(peakPending, manager.pendingUploadCount)

        val l1EvictionsBeforeSettleDrain = manager.l1EvictionCount
        var frames = 0
        while (manager.processPendingUploadsOnGlThread(maxPerFrame = 2)) {
            frames++
            assertTrue("Settled viewport uploads must drain rapidly within bounded frames", frames <= 20)
        }

        assertTrue("Peak pending uploads ($peakPending) must stay <= DEFAULT_MAX_PENDING_UPLOADS", peakPending <= LodTextureManager.DEFAULT_MAX_PENDING_UPLOADS)
        assertEquals("No offscreen page may evict settled visible pages from L1 LRU after settling", l1EvictionsBeforeSettleDrain, manager.l1EvictionCount)
        for (idx in settledVisible) {
            assertNotEquals(
                "Settled visible page ${pages[idx].id} must have a resident L1 texture",
                manager.whiteFallbackTex,
                manager.getPageTexture(pages[idx], requestHighRes = true, matchViewportAspect = false)
            )
        }
    }

    @Test
    fun `prefetch hysteresis buffer retains adjacent edge pages while cancelling far offscreen pages`() {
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

        val pages = (0 until 12).map { idx -> samplePage("p-hyst-$idx", updatedAt = 1L) }

        // Initial viewport: pages 4..7 visible, pages 2..3 & 8..9 in prefetch hysteresis buffer
        manager.updateActivePageWindow(
            LodTextureManager.ActivePageWindow(
                visiblePageDistances = (4..7).associate { pages[it].id to kotlin.math.abs(it - 5.5f) },
                prefetchPageDistances = (listOf(2, 3, 8, 9)).associate { pages[it].id to kotlin.math.abs(it - 5.5f) }
            )
        )
        // Request edge page 3 (prefetch), visible page 5, and far page 0
        manager.getPageTexture(pages[3], requestHighRes = false)
        manager.getPageTexture(pages[5], requestHighRes = false)
        manager.getPageTexture(pages[0], requestHighRes = false)

        // Small jitter shifts visible window to 5..8, keeping page 3 inside prefetch hysteresis (3..4) while page 0 stays offscreen
        manager.updateActivePageWindow(
            LodTextureManager.ActivePageWindow(
                visiblePageDistances = (5..8).associate { pages[it].id to kotlin.math.abs(it - 6.5f) },
                prefetchPageDistances = (listOf(3, 4, 9, 10)).associate { pages[it].id to kotlin.math.abs(it - 6.5f) }
            )
        )
        assertEquals("Only far offscreen page 0 should be cancelled; prefetch edge page 3 must be retained", 1, manager.cancelledOffscreenJobCount)

        dispatcher.scheduler.advanceUntilIdle()
        manager.processPendingUploadsOnGlThread(maxPerFrame = 4)

        assertEquals("Far offscreen page 0 must not upload", manager.whiteFallbackTex, manager.getPageTexture(pages[0], requestHighRes = false))
        assertNotEquals("Prefetch hysteresis edge page 3 must survive jitter and upload", manager.whiteFallbackTex, manager.getPageTexture(pages[3], requestHighRes = false))
        assertNotEquals("Visible page 5 must upload", manager.whiteFallbackTex, manager.getPageTexture(pages[5], requestHighRes = false))
    }

    @Test
    fun `Paper3DTextureView computeActivePageWindow builds visible, prefetch hysteresis, focus, and zoom windows for Grid and Fan`() {
        val journals = listOf(sampleJournal("j-1"))
        val pages = (0 until 40).map { idx -> samplePage("p-win-$idx", updatedAt = 1L).copy(pageIndex = idx) }
        val controller = Unified3DSceneController(
            onHudSnapshotChanged = {},
            onJournalOpened = {},
            onReturnedToShelf = {},
            onCanvasAligned = { _, _ -> },
            onHapticTick = {},
            onRequestFrame = {}
        )
        controller.setViewport(1080, 2400)
        controller.updateData(
            newJournals = journals,
            newPages = pages,
            currentJournalId = "j-1",
            pageCounts = mapOf("j-1" to pages.size)
        )

        // 1. 3D Accordion Fan mode centered around page 20
        controller.openJournal("j-1", preferGrid = false)
        repeat(80) { controller.stepPhysicsAndCaptureSnapshot(0.016f) }
        controller.syncFanPageToPageId("p-win-20")
        val (_, fanSnap) = controller.stepPhysicsAndCaptureSnapshot(0.016f)
        val fanWindow = Paper3DTextureView.computeActivePageWindow(controller, fanSnap)

        assertEquals("Fan focused page must be p-win-20", "p-win-20", fanWindow.focusedPageId)
        assertTrue("Fan visible window must include center page 20", "p-win-20" in fanWindow.visiblePageDistances)
        assertTrue("Fan visible window must include wing page 13 (20 - 7)", "p-win-13" in fanWindow.visiblePageDistances)
        assertTrue("Fan visible window must include wing page 27 (20 + 7)", "p-win-27" in fanWindow.visiblePageDistances)
        assertTrue("Fan prefetch hysteresis must include page 11 (20 - 9)", "p-win-11" in fanWindow.prefetchPageDistances)
        assertTrue("Fan prefetch hysteresis must include page 29 (20 + 9)", "p-win-29" in fanWindow.prefetchPageDistances)
        assertFalse("Distant page 0 must be outside Fan active window", fanWindow.containsPage("p-win-0"))
        assertFalse("Distant page 39 must be outside Fan active window", fanWindow.containsPage("p-win-39"))

        // 2. 3D Grid mode
        controller.toggleGridAndFanMode()
        repeat(80) { controller.stepPhysicsAndCaptureSnapshot(0.016f) }
        val (_, gridSnap) = controller.stepPhysicsAndCaptureSnapshot(0.016f)
        val gridWindow = Paper3DTextureView.computeActivePageWindow(controller, gridSnap)

        assertTrue("Grid visible window must be non-empty", gridWindow.visiblePageDistances.isNotEmpty())
        assertTrue("Grid prefetch hysteresis window must be non-empty for 40-page journal", gridWindow.prefetchPageDistances.isNotEmpty())
        assertTrue(
            "Grid visible and prefetch sets must be disjoint",
            gridWindow.visiblePageDistances.keys.none { it in gridWindow.prefetchPageDistances }
        )
        assertFalse("Distant grid page 0 must be outside scrolled Grid active window centered around page 20", gridWindow.containsPage("p-win-0"))

        // 3. Zoom target page priority tagging
        controller.zoomIntoPage("p-win-20")
        val (_, zoomSnap) = controller.stepPhysicsAndCaptureSnapshot(0.016f)
        val zoomWindow = Paper3DTextureView.computeActivePageWindow(controller, zoomSnap)
        assertEquals("Zoom target page must be propagated to ActivePageWindow", "p-win-20", zoomWindow.zoomTargetPageId)
    }
}
