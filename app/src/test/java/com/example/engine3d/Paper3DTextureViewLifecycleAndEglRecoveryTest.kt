package com.example.engine3d

import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.os.Handler
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.JournalEntity
import com.example.data.model.PageContent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.Collections
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Paper3DTextureViewLifecycleAndEglRecoveryTest {

    private val viewsToCleanup = mutableListOf<Paper3DTextureView>()

    @After
    fun tearDown() {
        viewsToCleanup.forEach { view ->
            runCatching { view.destroyRenderThread() }
        }
        viewsToCleanup.clear()
    }

    private class FakeSceneGlBackend : Paper3DTextureView.SceneGlBackend {
        val events = CopyOnWriteArrayList<String>()
        val threadIds = Collections.synchronizedSet(LinkedHashSet<Long>())
        val initSurfaceHashes = CopyOnWriteArrayList<Int>()
        val initCount = AtomicInteger(0)
        val releaseCount = AtomicInteger(0)
        val renderCount = AtomicInteger(0)
        val viewportCount = AtomicInteger(0)

        @Volatile var initEglResult: Boolean = true
        @Volatile var initSceneResult: Boolean = true
        @Volatile var swapResultsQueue: ArrayDeque<Boolean> = ArrayDeque()
        @Volatile var defaultSwapResult: Boolean = true
        @Volatile var eglErrorCode: Int = EGL14.EGL_SUCCESS
        @Volatile var onInitEglBarrier: (() -> Unit)? = null
        @Volatile var onReleaseBarrier: (() -> Unit)? = null
        @Volatile var onRenderScene: ((Long) -> Boolean)? = null

        private fun record(event: String) {
            threadIds.add(Thread.currentThread().id)
            events.add(event)
        }

        override fun initEgl(surface: SurfaceTexture): Boolean {
            onInitEglBarrier?.invoke()
            record("initEgl:${System.identityHashCode(surface)}")
            initSurfaceHashes.add(System.identityHashCode(surface))
            initCount.incrementAndGet()
            return initEglResult
        }

        override fun setViewport(width: Int, height: Int) {
            record("viewport:${width}x${height}")
            viewportCount.incrementAndGet()
        }

        override fun initSceneResources(): Boolean {
            record("initScene")
            return initSceneResult
        }

        override fun renderScene(nowNanos: Long): Boolean {
            record("render")
            renderCount.incrementAndGet()
            return onRenderScene?.invoke(nowNanos) ?: false
        }

        override fun swapBuffers(): Boolean {
            val result = synchronized(this) {
                if (swapResultsQueue.isNotEmpty()) swapResultsQueue.removeFirst() else defaultSwapResult
            }
            record("swap:$result")
            return result
        }

        override fun getEglError(): Int {
            record("getError:0x${Integer.toHexString(eglErrorCode)}")
            return eglErrorCode
        }

        override fun releaseGlResources() {
            onReleaseBarrier?.invoke()
            record("release")
            releaseCount.incrementAndGet()
        }
    }

    private fun createView(
        onRenderErrorChanged: (String?) -> Unit = {}
    ): Pair<Paper3DTextureView, FakeSceneGlBackend> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val controller = Unified3DSceneController(
            onHudSnapshotChanged = {},
            onJournalOpened = {},
            onReturnedToShelf = {},
            onCanvasAligned = { _, _ -> },
            onHapticTick = {},
            onRequestFrame = {}
        )
        val view = Paper3DTextureView(
            context = context,
            controller = controller,
            parsePageContent = { PageContent() },
            onRenderErrorChanged = onRenderErrorChanged
        )
        val backend = FakeSceneGlBackend()
        view.sceneGlBackend = backend
        viewsToCleanup.add(view)
        return view to backend
    }

    private fun drainGlQueue(view: Paper3DTextureView) {
        val thread = view.renderThreadForTest ?: return
        val latch = CountDownLatch(1)
        val posted = Handler(thread.looper).post { latch.countDown() }
        if (posted) {
            assertTrue("Timed out draining GL HandlerThread queue", latch.await(5, TimeUnit.SECONDS))
        }
    }

    @Test
    fun `rapid surface destroy and recreate reuses single GL thread in FIFO order and skips stale generations`() {
        val (view, backend) = createView()
        val firstSurface = SurfaceTexture(1)
        val blockFirstInit = CountDownLatch(1)
        val enteredFirstInit = CountDownLatch(1)

        // Hold the GL thread on the first init so subsequent rapid destroy/recreate calls queue up behind it.
        backend.onInitEglBarrier = {
            if (enteredFirstInit.count > 0) {
                enteredFirstInit.countDown()
                blockFirstInit.await(5, TimeUnit.SECONDS)
            }
        }

        view.onSurfaceTextureAvailable(firstSurface, 1080, 1920)
        assertTrue("First init should start on GL thread", enteredFirstInit.await(5, TimeUnit.SECONDS))
        val initialThread = view.renderThreadForTest
        assertNotNull("Persistent GL thread must be created", initialThread)

        val staleSurfaces = mutableListOf<SurfaceTexture>()
        // Rapidly churn through intermediate surfaces while GL thread is busy
        repeat(8) { idx ->
            val oldSurface = if (idx == 0) firstSurface else staleSurfaces.last()
            assertFalse(view.onSurfaceTextureDestroyed(oldSurface))
            assertSame("onSurfaceTextureDestroyed must NOT replace or clear persistent GL thread", initialThread, view.renderThreadForTest)

            val nextSurface = SurfaceTexture(idx + 2)
            staleSurfaces.add(nextSurface)
            view.onSurfaceTextureAvailable(nextSurface, 1080 + idx, 1920 + idx)
            view.onSurfaceTextureSizeChanged(nextSurface, 1080 + idx, 1920 + idx)
            assertSame("onSurfaceTextureAvailable must reuse the same persistent GL thread", initialThread, view.renderThreadForTest)
        }

        // Release the barrier and drain all queued tasks
        blockFirstInit.countDown()
        drainGlQueue(view)

        val finalSurface = staleSurfaces.last()
        assertEquals("All GL callbacks must run on a single HandlerThread", 1, backend.threadIds.size)
        assertEquals(initialThread!!.id, backend.threadIds.single())

        // Only the first surface (already started before churn) and the final active surface should initialize.
        // All 7 intermediate stale surfaces must be 100% skipped by surfaceGeneration token!
        assertEquals(
            "Intermediate stale surface initializations must be skipped",
            listOf(System.identityHashCode(firstSurface), System.identityHashCode(finalSurface)),
            backend.initSurfaceHashes.toList()
        )
        assertTrue("Final active surface must be ready after FIFO drain", view.isSurfaceReadyForTest)
        assertNull("No render error should be reported during rapid surface churn", view.renderErrorMessage)

        // Verify final surface init happened strictly after all prior releases
        val finalInitIdx = backend.events.indexOfLast { it == "initEgl:${System.identityHashCode(finalSurface)}" }
        val lastReleaseIdx = backend.events.indexOfLast { it == "release" }
        assertTrue("Final init ($finalInitIdx) must execute strictly after previous releases ($lastReleaseIdx)", finalInitIdx > lastReleaseIdx)
    }

    @Test
    fun `stale generation frame task is skipped on GL thread`() {
        val (view, backend) = createView()
        val surface = SurfaceTexture(10)

        view.onSurfaceTextureAvailable(surface, 1080, 1920)
        drainGlQueue(view)
        val rendersAfterInit = backend.renderCount.get()
        assertEquals(1, rendersAfterInit)

        // Post a frame with an outdated generation token
        val staleGen = view.surfaceGenerationForTest - 1
        view.postFrameOnGlThreadForTest(generationOverride = staleGen)
        drainGlQueue(view)

        assertEquals("Stale generation frame must be skipped", rendersAfterInit, backend.renderCount.get())

        // Post a frame with the current generation token
        view.postFrameOnGlThreadForTest()
        drainGlQueue(view)
        assertEquals("Current generation frame must render", rendersAfterInit + 1, backend.renderCount.get())
    }

    @Test
    fun `eglSwapBuffers EGL_CONTEXT_LOST triggers cleanup and automatic recovery then resets retry counter`() {
        val errorHistory = CopyOnWriteArrayList<String?>()
        val (view, backend) = createView { errorHistory.add(it) }
        val surface = SurfaceTexture(20)

        // Initial frame succeeds
        view.onSurfaceTextureAvailable(surface, 1080, 1920)
        drainGlQueue(view)
        assertTrue(view.isSurfaceReadyForTest)
        assertEquals(1, backend.initCount.get())
        assertEquals(0, backend.releaseCount.get())

        // Next frame fails swap with EGL_CONTEXT_LOST, recovery frame succeeds
        backend.eglErrorCode = EGL14.EGL_CONTEXT_LOST
        synchronized(backend) {
            backend.swapResultsQueue.addLast(false)
            backend.swapResultsQueue.addLast(true)
        }
        view.postFrameOnGlThreadForTest()
        drainGlQueue(view)

        assertTrue("View should automatically recover to ready state", view.isSurfaceReadyForTest)
        assertEquals("Recovery should release old resources once", 1, backend.releaseCount.get())
        assertEquals("Recovery should re-initialize EGL once", 2, backend.initCount.get())
        assertEquals("Retry counter must reset to 0 after successful frame swap", 0, view.consecutiveEglRecoveryAttemptsForTest)
        assertNull("Recovered scene must have no render error", view.renderErrorMessage)
        assertEquals("All recovery operations must stay on the single GL thread", 1, backend.threadIds.size)
    }

    @Test
    fun `eglSwapBuffers EGL_BAD_SURFACE and EGL_BAD_CONTEXT are recoverable`() {
        assertTrue(Paper3DTextureView.isRecoverableEglError(EGL14.EGL_CONTEXT_LOST))
        assertTrue(Paper3DTextureView.isRecoverableEglError(EGL14.EGL_BAD_SURFACE))
        assertTrue(Paper3DTextureView.isRecoverableEglError(EGL14.EGL_BAD_CONTEXT))
        assertFalse(Paper3DTextureView.isRecoverableEglError(EGL14.EGL_BAD_ALLOC))

        val (view, backend) = createView()
        val surface = SurfaceTexture(21)
        view.onSurfaceTextureAvailable(surface, 1080, 1920)
        drainGlQueue(view)

        backend.eglErrorCode = EGL14.EGL_BAD_SURFACE
        synchronized(backend) {
            backend.swapResultsQueue.addLast(false)
            backend.swapResultsQueue.addLast(true)
        }
        view.postFrameOnGlThreadForTest()
        drainGlQueue(view)

        assertTrue(view.isSurfaceReadyForTest)
        assertEquals(2, backend.initCount.get())
        assertEquals(1, backend.releaseCount.get())
        assertNull(view.renderErrorMessage)
    }

    @Test
    fun `repeated EGL_CONTEXT_LOST beyond retry limit triggers renderErrorMessage and retryInitialization recovers`() {
        val reportedErrors = CopyOnWriteArrayList<String?>()
        val (view, backend) = createView { reportedErrors.add(it) }
        val surface = SurfaceTexture(30)

        view.onSurfaceTextureAvailable(surface, 1080, 1920)
        drainGlQueue(view)
        val initialThread = view.renderThreadForTest
        assertTrue(view.isSurfaceReadyForTest)

        // All subsequent swaps fail with EGL_CONTEXT_LOST -> should auto-retry MAX_AUTO_RECOVERY_ATTEMPTS (2) times then fail
        backend.eglErrorCode = EGL14.EGL_CONTEXT_LOST
        backend.defaultSwapResult = false

        view.postFrameOnGlThreadForTest()
        drainGlQueue(view)

        assertFalse("Surface must not be ready after exhausting auto-recovery retries", view.isSurfaceReadyForTest)
        assertEquals(
            "Expected initial init + MAX_AUTO_RECOVERY_ATTEMPTS retries",
            1 + Paper3DTextureView.MAX_AUTO_RECOVERY_ATTEMPTS,
            backend.initCount.get()
        )
        assertEquals(Paper3DTextureView.EGL_RECOVERY_EXHAUSTED_ERROR_MESSAGE, view.renderErrorMessage)
        assertEquals(Paper3DTextureView.EGL_RECOVERY_EXHAUSTED_ERROR_MESSAGE, reportedErrors.lastOrNull())

        // User taps Retry on RenderErrorRecoveryOverlay -> retryInitialization resets counter and rebuilds on same GL thread
        backend.defaultSwapResult = true
        view.retryInitialization()
        drainGlQueue(view)

        assertTrue("retryInitialization must restore surface ready state", view.isSurfaceReadyForTest)
        assertNull("retryInitialization must clear renderErrorMessage upon success", view.renderErrorMessage)
        assertEquals(0, view.consecutiveEglRecoveryAttemptsForTest)
        assertSame("retryInitialization must reuse the same persistent GL thread", initialThread, view.renderThreadForTest)
        assertEquals(1, backend.threadIds.size)
    }

    @Test
    fun `non-recoverable EGL swap error reports render error immediately without auto-retry`() {
        val reportedErrors = CopyOnWriteArrayList<String?>()
        val (view, backend) = createView { reportedErrors.add(it) }
        val surface = SurfaceTexture(40)

        view.onSurfaceTextureAvailable(surface, 1080, 1920)
        drainGlQueue(view)
        assertEquals(1, backend.initCount.get())

        backend.eglErrorCode = EGL14.EGL_BAD_ALLOC
        backend.defaultSwapResult = false
        view.postFrameOnGlThreadForTest()
        drainGlQueue(view)

        assertFalse(view.isSurfaceReadyForTest)
        assertEquals("Non-recoverable EGL error must not auto-retry init", 1, backend.initCount.get())
        assertEquals("Non-recoverable EGL error must still clean up resources", 1, backend.releaseCount.get())
        assertEquals(Paper3DTextureView.EGL_SWAP_ERROR_MESSAGE, view.renderErrorMessage)
        assertEquals(Paper3DTextureView.EGL_SWAP_ERROR_MESSAGE, reportedErrors.lastOrNull())
    }

    @Test
    fun `destroyRenderThread exits persistent GL thread safely at queue tail without blocking caller`() {
        val (view, backend) = createView()
        val surface = SurfaceTexture(50)

        view.onSurfaceTextureAvailable(surface, 1080, 1920)
        drainGlQueue(view)
        val thread = view.renderThreadForTest
        assertNotNull(thread)
        assertTrue(thread!!.isAlive)

        // Destroy surface first (thread stays alive), then destroyRenderThread (thread quits safely at queue tail)
        assertFalse(view.onSurfaceTextureDestroyed(surface))
        assertSame(thread, view.renderThreadForTest)
        assertTrue(thread.isAlive)

        view.destroyRenderThread()
        assertNull("renderThread reference must be cleared upon explicit destroy", view.renderThreadForTest)

        // Wait for the background GL thread to finish draining and exit cleanly
        thread.join(5_000)
        assertFalse("GL HandlerThread must exit cleanly after destroyRenderThread", thread.isAlive)
        assertTrue("GL resources must have been released before thread exit", backend.releaseCount.get() >= 1)
    }

    @Test
    fun `dead mesh fields and drawBookBoxPart are removed from Paper3DTextureView`() {
        val fieldNames = Paper3DTextureView::class.java.declaredFields.map { it.name }.toSet()
        val methodNames = Paper3DTextureView::class.java.declaredMethods.map { it.name }.toSet()

        assertFalse("leftPivotQuad must be removed", "leftPivotQuad" in fieldNames)
        assertFalse("boxMesh must be removed", "boxMesh" in fieldNames)
        assertFalse("drawBookBoxPart must be removed", "drawBookBoxPart" in methodNames)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `idle physics render loop continues scheduling frames until pendingUploads drains then stops`() {
        val (view, backend) = createView()
        val dispatcher = StandardTestDispatcher()
        val createdBitmaps = mutableListOf<Bitmap>()
        val fakeGlOps = object : GlTextureOps {
            private var nextId = 500
            override fun uploadBitmap(bitmap: Bitmap, recycle: Boolean): Int {
                if (recycle && !bitmap.isRecycled) bitmap.recycle()
                return nextId++
            }

            override fun deleteTextures(textureIds: IntArray) = Unit
        }
        val testLodManager = LodTextureManager(
            context = ApplicationProvider.getApplicationContext(),
            parsePageContent = { PageContent() },
            onTextureReady = { view.requestRender() },
            glOps = fakeGlOps,
            coroutineDispatcher = dispatcher,
            coverRenderer = { _, _ ->
                Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).also { createdBitmaps.add(it) }
            },
            pageRenderer = { _, _, _, _, _, _ ->
                Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
            }
        )
        testLodManager.initSystemTextures()
        view.lodTextures = testLodManager

        // Settle physics so controller.stepPhysicsAndCaptureSnapshot returns needsMoreFrames == false
        view.controller.setViewport(1080, 1920)
        repeat(60) {
            val (active, _) = view.controller.stepPhysicsAndCaptureSnapshot(1f / 60f)
            if (!active) return@repeat
        }
        val (physicsActiveBefore, _) = view.controller.stepPhysicsAndCaptureSnapshot(1f / 60f)
        assertFalse("Physics must be completely settled before texture drain test", physicsActiveBefore)

        backend.onRenderScene = { nowNanos ->
            view.drawSceneFrameOnGlThreadForTest(nowNanos)
        }

        val surface = SurfaceTexture(60)
        view.onSurfaceTextureAvailable(surface, 1080, 1920)
        drainGlQueue(view)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        drainGlQueue(view)
        val baselineRenders = backend.renderCount.get()

        // Enqueue 5 covers (> maxPerFrame = 2); onTextureReady coalesces into a single requestRender()
        val journals = (0 until 5).map { idx ->
            JournalEntity(
                id = "j-idle-$idx",
                title = "Idle $idx",
                coverType = "BUILTIN",
                coverValue = "emerald",
                defaultTemplate = "PURE_WHITE",
                sortOrder = idx,
                createdAt = 1L,
                updatedAt = 1L
            )
        }
        journals.forEach { testLodManager.getCoverTexture(it) }
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals("All 5 cover bitmaps should be waiting in pendingUploads", 5, testLodManager.pendingUploadCount)

        // Pump main looper (Choreographer) + GL queue until drained (max 10 iterations)
        var pumps = 0
        while (pumps < 10) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            drainGlQueue(view)
            pumps++
            if (!testLodManager.hasPendingUploads()) {
                // One extra pump to verify no stray frame is scheduled after drain
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                drainGlQueue(view)
                break
            }
        }

        assertFalse("pendingUploads must be completely drained while physics is idle", testLodManager.hasPendingUploads())
        assertEquals(0, testLodManager.pendingUploadCount)
        assertEquals(0, testLodManager.inFlightKeyCount)
        assertTrue("All queued cover bitmaps must be recycled", createdBitmaps.all { it.isRecycled })
        journals.forEach { j ->
            assertNotEquals(testLodManager.whiteFallbackTex, testLodManager.getCoverTexture(j))
        }

        val framesUsedToDrain = backend.renderCount.get() - baselineRenders
        assertEquals("5 pending uploads at maxPerFrame=2 must drain in exactly 3 frames", 3, framesUsedToDrain)

        // Verify render loop stays completely idle after draining
        val settledRenderCount = backend.renderCount.get()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        drainGlQueue(view)
        assertEquals("Render loop must stop scheduling frames once pendingUploads is empty", settledRenderCount, backend.renderCount.get())
    }
}
