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
}
