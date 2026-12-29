package com.example.engine3d

import android.opengl.Matrix
import com.example.data.local.JournalEntity
import com.example.data.local.PageEntity
import com.example.data.model.PaperTemplate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Engine3DLayoutRaycastSnapshotOptimizationTest {

    private fun sampleJournals(count: Int): List<JournalEntity> =
        (0 until count).map { idx ->
            JournalEntity(
                id = "j-$idx",
                title = "手账 $idx",
                coverType = "BUILTIN",
                coverValue = "terracotta_linen",
                defaultTemplate = PaperTemplate.PURE_WHITE.name,
                sortOrder = idx,
                createdAt = 1_000L + idx,
                updatedAt = 2_000L + idx
            )
        }

    private fun samplePages(journalId: String, count: Int): List<PageEntity> =
        (0 until count).map { idx ->
            PageEntity(
                id = "$journalId-p-$idx",
                journalId = journalId,
                pageIndex = idx,
                title = "第 ${idx + 1} 页",
                paperTemplate = PaperTemplate.PURE_WHITE.name,
                updatedAt = 3_000L + idx
            )
        }

    private fun createController(): Unified3DSceneController =
        Unified3DSceneController(
            onHudSnapshotChanged = {},
            onJournalOpened = {},
            onReturnedToShelf = {},
            onCanvasAligned = { _, _ -> },
            onHapticTick = {},
            onRequestFrame = {}
        )

    private fun settlePhysics(controller: Unified3DSceneController, maxSteps: Int = 220) {
        repeat(maxSteps) {
            val (active, _) = controller.stepPhysicsAndCaptureSnapshot(1f / 60f)
            if (!active) return
        }
    }

    private fun projectWorldToScreen(
        controller: Unified3DSceneController,
        wx: Float,
        wy: Float,
        wz: Float
    ): Pair<Float, Float> {
        val clip = FloatArray(4)
        Matrix.multiplyMV(clip, 0, controller.viewProjMatrix, 0, floatArrayOf(wx, wy, wz, 1f), 0)
        val sx = (clip[0] / clip[3] * 0.5f + 0.5f) * controller.viewportW
        val sy = (0.5f - clip[1] / clip[3] * 0.5f) * controller.viewportH
        return sx to sy
    }

    private fun assertPanelEquals(
        expected: Unified3DSceneController.AccordionPanelPose,
        actual: Unified3DSceneController.AccordionPanelPose,
        tol: Float = 1e-4f
    ) {
        assertEquals(expected.spreadIndex, actual.spreadIndex)
        assertEquals(expected.isRightPanel, actual.isRightPanel)
        assertEquals(expected.elevationDeg, actual.elevationDeg, tol)
        assertEquals(expected.rotYDeg, actual.rotYDeg, tol)
        assertEquals(expected.outwardYawDeg, actual.outwardYawDeg, tol)
        assertEquals(expected.hingeX, actual.hingeX, tol)
        assertEquals(expected.hingeZ, actual.hingeZ, tol)
        assertEquals(expected.tipX, actual.tipX, tol)
        assertEquals(expected.tipZ, actual.tipZ, tol)
        assertEquals(expected.centerX, actual.centerX, tol)
        assertEquals(expected.centerZ, actual.centerZ, tol)
        assertEquals(expected.scale, actual.scale, tol)
        assertEquals(expected.stackDepth, actual.stackDepth, tol)
        assertEquals(expected.wingSide, actual.wingSide)
        assertEquals(expected.isTurningPanel, actual.isTurningPanel)
        assertEquals(expected.visible, actual.visible)
        assertEquals(expected.drawSideRim, actual.drawSideRim)
    }

    @Test
    fun windowedFanLayoutMatchesFullLayoutWithin1e4On200Pages() {
        val controller = createController()
        controller.setViewport(1080, 1920)
        val pageCount = 200
        controller.updateData(
            newJournals = sampleJournals(2),
            newPages = samplePages("j-0", pageCount),
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to pageCount, "j-1" to 4)
        )

        val testCases = listOf(
            0f to 1f,          // First page at rest
            0.35f to 1f,       // Early turn transition
            100f to 1f,        // Middle page at rest
            100.5f to 1f,      // Middle mid-turn peak
            198.75f to 1f,     // Near last page transition
            199f to 1f,        // Last page at rest
            100f to 0.5f,      // Mid-unfold transition
            -0.25f to 1f,      // Left boundary overscroll
            199.25f to 1f      // Right boundary overscroll
        )

        val tol = 1e-4f
        for ((fanPos, unfold) in testCases) {
            val full = controller.computeSteppedFanLayout(
                fanPos = fanPos,
                unfoldProgress = unfold,
                pageCount = pageCount
            )
            val windowed = controller.computeVisibleSteppedFanLayout(
                fanPos = fanPos,
                unfoldProgress = unfold,
                pageCount = pageCount
            )

            assertEquals("Full computeSteppedFanLayout must keep returning all N spreads", pageCount, full.spreads.size)
            assertTrue(
                "Windowed layout must emit at most 18 spreads (got ${windowed.spreads.size} at fanPos=$fanPos)",
                windowed.spreads.size <= 18
            )
            assertEquals("deskZ mismatch at fanPos=$fanPos unfold=$unfold", full.deskZ, windowed.deskZ, tol)
            assertEquals("bookMinX mismatch at fanPos=$fanPos unfold=$unfold", full.bookMinX, windowed.bookMinX, tol)
            assertEquals("bookMaxX mismatch at fanPos=$fanPos unfold=$unfold", full.bookMaxX, windowed.bookMaxX, tol)
            assertEquals("activeSpreadMinX mismatch", full.activeSpreadMinX, windowed.activeSpreadMinX, tol)
            assertEquals("activeSpreadMaxX mismatch", full.activeSpreadMaxX, windowed.activeSpreadMaxX, tol)
            assertEquals("fanCenterX mismatch", full.fanCenterX, windowed.fanCenterX, tol)
            assertEquals("mountainRidgeX mismatch", full.mountainRidgeX, windowed.mountainRidgeX, tol)
            assertEquals("mountainRidgeZ mismatch", full.mountainRidgeZ, windowed.mountainRidgeZ, tol)
            assertEquals(full.baseIdx, windowed.baseIdx)
            assertEquals(full.nextIdx, windowed.nextIdx)
            assertEquals(full.frac, windowed.frac, tol)

            val expectedStart = (full.baseIdx - 8).coerceAtLeast(0)
            val expectedEnd = (full.nextIdx + 8).coerceAtMost(pageCount - 1)
            assertEquals(expectedStart, windowed.windowStartIdx)
            assertEquals(expectedEnd, windowed.windowEndIdx)

            for (idx in expectedStart..expectedEnd) {
                val fullSpread = full.spreads[idx]
                val winSpread = windowed.spreadAt(idx)
                assertNotNull("Expected spread $idx inside windowed layout", winSpread)
                assertEquals(fullSpread.spineX, winSpread!!.spineX, tol)
                assertEquals(fullSpread.spineZ, winSpread.spineZ, tol)
                assertEquals(fullSpread.stackDepth, winSpread.stackDepth, tol)
                assertEquals(fullSpread.wingSide, winSpread.wingSide)
                assertPanelEquals(fullSpread.leftPanel, winSpread.leftPanel, tol)
                assertPanelEquals(fullSpread.rightPanel, winSpread.rightPanel, tol)
            }
        }
    }

    @Test
    fun settledGridSkipsFanLayoutComputesOnlyVisibleRowsAndUsesSnapshotReorderOffsets() {
        val controller = createController()
        val pageCount = 200
        val pages = samplePages("j-0", pageCount)
        controller.updateData(
            newJournals = sampleJournals(2),
            newPages = pages,
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to pageCount, "j-1" to 4)
        )
        controller.openJournal("j-0", preferGrid = true)
        settlePhysics(controller)
        assertEquals(SceneMode.GRID, controller.mode)

        for ((w, h) in listOf(1080 to 1920, 1920 to 1080)) {
            controller.setViewport(w, h)
            val (_, visH) = controller.visibleWorldSizeAtZ0()
            val maxScroll = controller.computeMaxGridScroll()

            for (scrollRatio in listOf(0f, 0.5f, 1f)) {
                controller.gridScrollSpring.snapTo(maxScroll * scrollRatio)
                val (_, snap) = controller.stepPhysicsAndCaptureSnapshot(1f / 60f)

                assertTrue(Paper3DTextureView.isSettledGridRenderMode(snap.openP, snap.gridFan))
                // Idle snapshot must reuse singleton emptyMap() with zero HashMap allocation
                assertSame(emptyMap<String, Float>(), snap.gridReorderOffsetX)
                assertSame(emptyMap<String, Float>(), snap.gridReorderOffsetY)

                controller.resetDebugPerfCounters()
                val fanLayout = Paper3DTextureView.resolveMorphFanLayout(controller, snap)
                assertNull("Settled grid must skip fan layout computation", fanLayout)
                assertEquals("Fan layout compute count must be 0 in settled grid", 0, controller.debugFanLayoutComputeCount)

                // Include an offscreen zoom target and dragged card to verify they are never dropped
                val offscreenZoomId = if (scrollRatio < 0.5f) pages.last().id else pages.first().id
                val offscreenDragId = if (scrollRatio < 0.5f) pages[pageCount - 2].id else pages[1].id
                val dragRankMap = mapOf(offscreenDragId to 0)

                val visited = mutableSetOf<Int>()
                Paper3DTextureView.forEachMorphCandidateIndex(
                    controller = controller,
                    snap = snap,
                    isSettledGrid = true,
                    dragStackRankById = dragRankMap,
                    zoomId = offscreenZoomId
                ) { idx ->
                    visited.add(idx)
                    val slot = controller.computeGridCardSlot(idx)
                    // Simulate drawUnifiedMorphingPages reading offsets directly from snapshot
                    val ox = snap.gridReorderOffsetX[pages[idx].id] ?: 0f
                    val oy = snap.gridReorderOffsetY[pages[idx].id] ?: 0f
                    assertEquals(0f, ox, 1e-6f)
                    assertEquals(0f, oy, 1e-6f)
                    assertTrue(slot.w > 0f && slot.h > 0f)
                }

                assertEquals(
                    "Settled grid render pass must trigger 0 getGridReorderOffset lock acquisitions",
                    0,
                    controller.debugGridReorderOffsetLockCount
                )
                assertTrue(
                    "Settled grid must compute far fewer slots than 200 (computed ${controller.debugGridCardSlotComputeCount})",
                    controller.debugGridCardSlotComputeCount < 48
                )
                assertTrue("Offscreen zoom target must be included", pages.indexOfFirst { it.id == offscreenZoomId } in visited)
                assertTrue("Offscreen drag card must be included", pages.indexOfFirst { it.id == offscreenDragId } in visited)

                // Exhaustively verify every card that passes the frustum cull band was visited
                for (i in pages.indices) {
                    val slot = controller.computeGridCardSlot(i)
                    if (abs(slot.cy) <= visH * 0.85f) {
                        assertTrue(
                            "Visible card $i (cy=${slot.cy}, limit=${visH * 0.85f}) at scrollRatio=$scrollRatio (${w}x${h}) must be visited",
                            i in visited
                        )
                    }
                }
            }
        }
    }

    @Test
    fun renderSnapshotCarriesGridReorderOffsetsDuringActiveDragWithoutPerCardLock() {
        val controller = createController()
        controller.setViewport(1080, 1920)
        controller.updateData(
            newJournals = sampleJournals(2),
            newPages = samplePages("j-0", 12),
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 12, "j-1" to 3)
        )
        controller.openJournal("j-0", preferGrid = true)
        settlePhysics(controller)
        assertEquals(SceneMode.GRID, controller.mode)

        val slot3 = controller.computeGridCardSlot(3)
        val (p3x, p3y) = projectWorldToScreen(controller, slot3.cx, slot3.cy, slot3.cz)
        controller.onLongPress(p3x, p3y)
        assertEquals("j-0-p-3", controller.draggingPageId)

        val slot0 = controller.computeGridCardSlot(0)
        val (p0x, p0y) = projectWorldToScreen(controller, slot0.cx, slot0.cy, slot0.cz)
        controller.onReorderDragMove(p0x, p0y)

        controller.resetDebugPerfCounters()
        val (_, snap) = controller.stepPhysicsAndCaptureSnapshot(1f / 60f)
        assertEquals(0, controller.debugGridReorderOffsetLockCount)
        assertTrue(
            "Active reorder snapshot must carry non-empty offset maps",
            snap.gridReorderOffsetX.isNotEmpty() || snap.gridReorderOffsetY.isNotEmpty()
        )
        val snapOx = snap.gridReorderOffsetX["j-0-p-0"] ?: 0f
        val snapOy = snap.gridReorderOffsetY["j-0-p-0"] ?: 0f
        assertTrue("Displaced card j-0-p-0 must have non-zero offset in RenderSnapshot", abs(snapOx) + abs(snapOy) > 0.01f)

        // Verify snapshot offset matches getGridReorderOffset
        val (lockOx, lockOy) = controller.getGridReorderOffset("j-0-p-0")
        assertEquals(lockOx, snapOx, 1e-4f)
        assertEquals(lockOy, snapOy, 1e-4f)
    }

    @Test
    fun crossJournalShelfHoverOnlyUpdatesShelfObbsWithoutGridOrFanWork() {
        val controller = createController()
        controller.setViewport(1080, 1920)
        val pageCount = 200
        controller.updateData(
            newJournals = sampleJournals(3),
            newPages = samplePages("j-0", pageCount),
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to pageCount, "j-1" to 4, "j-2" to 4)
        )
        controller.openJournal("j-0", preferGrid = true)
        settlePhysics(controller)
        assertEquals(SceneMode.GRID, controller.mode)

        // Long-press card 0 and dwell in the top cross-journal hotzone to enter shelf drag
        val slot0 = controller.computeGridCardSlot(0)
        val (p0x, p0y) = projectWorldToScreen(controller, slot0.cx, slot0.cy, slot0.cz)
        controller.onLongPress(p0x, p0y)
        assertEquals("j-0-p-0", controller.draggingPageId)

        controller.onReorderDragMove(540f, 40f)
        repeat(45) {
            controller.stepPhysicsAndCaptureSnapshot(1f / 60f)
            if (controller.isCrossJournalShelfDrag) return@repeat
        }
        assertTrue("Must enter cross-journal shelf drag", controller.isCrossJournalShelfDrag)
        assertEquals(SceneMode.SHELF, controller.mode)

        // Simulate 20 high-frequency ACTION_MOVE events over the shelf
        controller.resetDebugPerfCounters()
        repeat(20) { step ->
            val x = 220f + step * 32f
            controller.onReorderDragMove(x, 960f)
        }

        assertEquals("Each cross-journal hover move must update shelf OBBs once", 20, controller.debugShelfObbUpdateCount)
        assertEquals("Cross-journal hover must NOT rebuild grid OBBs", 0, controller.debugGridObbUpdateCount)
        assertEquals("Cross-journal hover must NOT rebuild fan OBB", 0, controller.debugFanObbUpdateCount)
        assertEquals("Cross-journal hover must NOT compute fan layout", 0, controller.debugFanLayoutComputeCount)
    }

    @Test
    fun touchHandlersUpdateOnlyActiveModeObbsAndReuseFanLayoutOnWingTap() {
        val controller = createController()
        controller.setViewport(1080, 1920)
        val pageCount = 200
        controller.updateData(
            newJournals = sampleJournals(3),
            newPages = samplePages("j-0", pageCount),
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to pageCount, "j-1" to 4, "j-2" to 4)
        )
        settlePhysics(controller)
        assertEquals(SceneMode.SHELF, controller.mode)

        // 1. SHELF mode tap & pinch
        controller.resetDebugPerfCounters()
        controller.onSingleTap(10f, 10f)
        assertEquals(1, controller.debugShelfObbUpdateCount)
        assertEquals(0, controller.debugGridObbUpdateCount)
        assertEquals(0, controller.debugFanObbUpdateCount)
        assertEquals(0, controller.debugFanLayoutComputeCount)

        controller.resetDebugPerfCounters()
        controller.onPinchBegin(540f, 960f)
        controller.onPinchEnd()
        assertEquals(1, controller.debugShelfObbUpdateCount)
        assertEquals(0, controller.debugGridObbUpdateCount)
        assertEquals(0, controller.debugFanObbUpdateCount)

        // 2. GRID mode tap, long-press, pinch -> only visible-row grid OBBs built
        controller.openJournal("j-0", preferGrid = true)
        settlePhysics(controller)
        assertEquals(SceneMode.GRID, controller.mode)

        controller.resetDebugPerfCounters()
        controller.onSingleTap(10f, 10f)
        assertEquals(0, controller.debugShelfObbUpdateCount)
        assertEquals(1, controller.debugGridObbUpdateCount)
        assertEquals(0, controller.debugFanObbUpdateCount)
        assertEquals(0, controller.debugFanLayoutComputeCount)
        assertTrue(
            "GRID raycast OBBs must only include visible rows (< 40 for 200 pages, got ${controller.debugGridObbCount()})",
            controller.debugGridObbCount() in 1..40
        )

        controller.resetDebugPerfCounters()
        controller.onPinchBegin(540f, 960f)
        controller.onPinchEnd()
        assertEquals(0, controller.debugShelfObbUpdateCount)
        assertEquals(1, controller.debugGridObbUpdateCount)
        assertEquals(0, controller.debugFanObbUpdateCount)
        assertEquals(0, controller.debugFanLayoutComputeCount)

        // 3. FAN_SPREAD mode wing tap -> updates only fan OBB and reuses single windowed fan layout
        controller.toggleGridAndFanMode()
        settlePhysics(controller)
        assertEquals(SceneMode.FAN_SPREAD, controller.mode)

        val startIdx = controller.fanPageSpring.value.toInt()
        val layout = controller.computeVisibleSteppedFanLayout(controller.fanPageSpring.value, pageCount = pageCount)
        val rightWingWorldX = (layout.activeSpreadMaxX + layout.bookMaxX) * 0.5f + layout.leafW * 0.15f
        val (wingSx, wingSy) = projectWorldToScreen(controller, rightWingWorldX, layout.centerY, 0f)

        controller.resetDebugPerfCounters()
        controller.onSingleTap(wingSx, wingSy)
        assertEquals(0, controller.debugShelfObbUpdateCount)
        assertEquals(0, controller.debugGridObbUpdateCount)
        assertEquals(1, controller.debugFanObbUpdateCount)
        assertEquals(
            "FAN_SPREAD wing tap must reuse the single windowed fan layout from updateFanRaycastObbLocked",
            1,
            controller.debugFanLayoutComputeCount
        )
        assertEquals("Wing tap must flip to next spread", (startIdx + 1).toFloat(), controller.fanPageSpring.target, 1e-4f)
    }
}
