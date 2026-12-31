package com.example.engine3d

import android.opengl.Matrix
import com.example.data.local.JournalEntity
import com.example.data.local.PageEntity
import com.example.data.model.PaperTemplate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Engine3DReorderAnalyticSlotAndCacheTest {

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

    private fun createController(
        onHapticTick: () -> Unit = {}
    ): Unified3DSceneController =
        Unified3DSceneController(
            onHudSnapshotChanged = {},
            onJournalOpened = {},
            onReturnedToShelf = {},
            onCanvasAligned = { _, _ -> },
            onHapticTick = onHapticTick,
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

    private fun screenPointOfGridSlot(controller: Unified3DSceneController, index: Int): Pair<Float, Float> {
        val slot = controller.computeGridCardSlot(index)
        return projectWorldToScreen(controller, slot.cx, slot.cy, slot.cz)
    }

    private fun screenPointOfShelfSlot(controller: Unified3DSceneController, index: Int): Pair<Float, Float> {
        val slot = controller.computeShelfSlot(index)
        val centerY = slot.bottomY + slot.height * slot.scale * 0.5f
        return projectWorldToScreen(controller, slot.centerX, centerY, slot.z)
    }

    private fun bruteForceClosestGridSlot(
        controller: Unified3DSceneController,
        worldX: Float,
        worldY: Float,
        pageCount: Int
    ): Int {
        var closestIdx = 0
        var bestDistSq = Float.POSITIVE_INFINITY
        for (i in 0 until pageCount) {
            val s = controller.computeGridCardSlot(i)
            val dx = worldX - s.cx
            val dy = worldY - s.cy
            val distSq = dx * dx + dy * dy
            if (distSq < bestDistSq) {
                bestDistSq = distSq
                closestIdx = i
            }
        }
        return closestIdx
    }

    private fun bruteForceClosestShelfSlot(
        controller: Unified3DSceneController,
        worldX: Float,
        journalCount: Int
    ): Int {
        var closestIdx = 0
        var bestDist = Float.POSITIVE_INFINITY
        for (i in 0 until journalCount) {
            val s = controller.computeShelfSlot(i)
            val dist = abs(worldX - s.centerX)
            if (dist < bestDist) {
                bestDist = dist
                closestIdx = i
            }
        }
        return closestIdx
    }

    @Test
    fun analyticGridClosestSlotMatchesBruteForceAcrossColumnsPartialLastRowsAndScrolls() {
        val controller = createController()
        // 2-col portrait, 3-col square-ish, 4-col landscape
        val viewports = listOf(
            Triple(1080, 1920, 2),
            Triple(1080, 1080, 3),
            Triple(1920, 1080, 4)
        )
        val pageCounts = listOf(1, 2, 3, 5, 7, 13, 199, 200)
        val rng = Random(20260401)

        for ((w, h, expectedCols) in viewports) {
            controller.setViewport(w, h)
            assertEquals("Viewport ${w}x${h} column count", expectedCols, controller.computeGridColumns())
            val (visW, visH) = controller.visibleWorldSizeAtZ0()

            for (pageCount in pageCounts) {
                controller.updateData(
                    newJournals = sampleJournals(2),
                    newPages = samplePages("j-0", pageCount),
                    currentJournalId = "j-0",
                    pageCounts = mapOf("j-0" to pageCount, "j-1" to 2)
                )
                val maxScroll = controller.computeMaxGridScroll()
                val scrollSamples = listOf(0f, maxScroll * 0.37f, maxScroll)

                for (scroll in scrollSamples) {
                    controller.gridScrollSpring.snapTo(scroll)

                    val testPoints = mutableListOf<Pair<Float, Float>>()
                    // 1. Exact slot centers + midpoints + partial last-row missing column spots
                    val lastIdx = pageCount - 1
                    val lastSlot = controller.computeGridCardSlot(lastIdx)
                    val firstSlot = controller.computeGridCardSlot(0)
                    testPoints.add(firstSlot.cx to firstSlot.cy)
                    testPoints.add(lastSlot.cx to lastSlot.cy)
                    // Far outside all four corners
                    testPoints.add((-visW * 2f) to (visH * 2f))
                    testPoints.add((visW * 2f) to (-visH * 20f))
                    if (pageCount >= 2) {
                        val s1 = controller.computeGridCardSlot(1)
                        // Exact midpoint between slot 0 and slot 1 (tests strict-< tie-breaking)
                        testPoints.add(((firstSlot.cx + s1.cx) * 0.5f) to ((firstSlot.cy + s1.cy) * 0.5f))
                    }
                    if (pageCount > expectedCols) {
                        // Directly under the empty column(s) of a partial last row
                        val prevRowLastColSlot = controller.computeGridCardSlot(expectedCols - 1)
                        testPoints.add(prevRowLastColSlot.cx to lastSlot.cy)
                        testPoints.add(prevRowLastColSlot.cx to (lastSlot.cy - lastSlot.h * 0.8f))
                        testPoints.add(((lastSlot.cx + prevRowLastColSlot.cx) * 0.5f) to lastSlot.cy)
                    }
                    // 2. Random world coordinates spanning top, middle, and bottom of grid
                    val minY = lastSlot.cy - lastSlot.h * 1.5f
                    val maxY = firstSlot.cy + firstSlot.h * 1.5f
                    repeat(40) {
                        val wx = (rng.nextFloat() * 2f - 1f) * visW * 0.85f
                        val wy = minY + rng.nextFloat() * (maxY - minY)
                        testPoints.add(wx to wy)
                    }

                    for ((wx, wy) in testPoints) {
                        val expected = bruteForceClosestGridSlot(controller, wx, wy, pageCount)
                        controller.resetDebugPerfCounters()
                        val actual = controller.findClosestGridSlotIndexAnalytic(
                            worldX = wx,
                            worldY = wy,
                            pageCount = pageCount,
                            gridScroll = scroll
                        )
                        assertEquals(
                            "Analytic grid slot must not call computeGridCardSlot",
                            0,
                            controller.debugGridCardSlotComputeCount
                        )
                        assertEquals(
                            "Mismatch at ${w}x${h} cols=$expectedCols pageCount=$pageCount scroll=$scroll point=($wx,$wy)",
                            expected,
                            actual
                        )
                    }
                }
            }
        }
    }

    @Test
    fun analyticShelfClosestSlotMatchesBruteForceAcrossJournalCountsAndScrolls() {
        val controller = createController()
        val viewports = listOf(1080 to 1920, 1920 to 1080)
        val journalCounts = listOf(2, 5, 20, 60)
        val rng = Random(20260402)

        for ((w, h) in viewports) {
            controller.setViewport(w, h)
            val (_, _, spacing) = controller.computeShelfMetrics()

            for (count in journalCounts) {
                controller.updateData(
                    newJournals = sampleJournals(count),
                    newPages = emptyList(),
                    currentJournalId = "j-0"
                )
                val scrollSamples = listOf(0f, 0.5f, (count - 1) * 0.33f, (count - 1).toFloat())

                for (scroll in scrollSamples) {
                    controller.shelfScroll.snapTo(scroll)
                    val testXs = mutableListOf(
                        -spacing * (count + 5),
                        spacing * (count + 5),
                        (0 - scroll) * spacing,
                        (count - 1 - scroll) * spacing,
                        // Exact midpoint between 0 and 1 (strict-< tie-breaking)
                        (0.5f - scroll) * spacing
                    )
                    repeat(50) {
                        val idxPos = -2f + rng.nextFloat() * (count + 4)
                        testXs.add((idxPos - scroll) * spacing)
                    }

                    for (wx in testXs) {
                        val expected = bruteForceClosestShelfSlot(controller, wx, count)
                        controller.resetDebugPerfCounters()
                        val actual = controller.findClosestShelfSlotIndexAnalytic(
                            worldX = wx,
                            journalCount = count,
                            shelfScrollValue = scroll
                        )
                        assertEquals(
                            "Analytic shelf slot must not call computeShelfSlot",
                            0,
                            controller.debugShelfSlotComputeCount
                        )
                        assertEquals(
                            "Shelf mismatch at ${w}x${h} count=$count scroll=$scroll wx=$wx",
                            expected,
                            actual
                        )
                    }
                }
            }
        }
    }

    @Test
    fun nonCrossingGridMovesOn200Pages15SelectedStackTriggerZeroSlotComputes() {
        val controller = createController()
        controller.setViewport(1080, 1920)
        val pageCount = 200
        controller.updateData(
            newJournals = sampleJournals(2),
            newPages = samplePages("j-0", pageCount),
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to pageCount, "j-1" to 4)
        )
        controller.openJournal("j-0", preferGrid = true)
        settlePhysics(controller)
        assertEquals(SceneMode.GRID, controller.mode)

        // Select 15 non-contiguous pages (indices 0, 2, 4, ..., 28) via multi-select
        controller.setMultiSelectEnabled(true)
        val selectedIndices = (0 until 15).map { it * 2 }
        for (idx in selectedIndices) {
            controller.gridScrollSpring.snapTo(controller.computeMaxGridScroll().coerceAtMost(0f))
            val slot = controller.computeGridCardSlot(idx)
            // Scroll so the card is visible before tapping
            val scrollNeeded = (-slot.cy + controller.gridScrollSpring.value).coerceIn(0f, controller.computeMaxGridScroll())
            controller.gridScrollSpring.snapTo(scrollNeeded)
            val (sx, sy) = screenPointOfGridSlot(controller, idx)
            controller.onSingleTap(sx, sy)
        }
        assertEquals(15, controller.selectedPageIds.size)

        // Scroll back to top and long-press selected card 0 to gather the 15-page stack
        controller.gridScrollSpring.snapTo(0f)
        val (p0x, p0y) = screenPointOfGridSlot(controller, 0)
        controller.onLongPress(p0x, p0y)
        assertEquals("j-0-p-0", controller.draggingPageId)
        assertEquals(15, controller.draggingPageIds.size)

        // First move over slot 0 collapses the non-contiguous 15-page stack at insertIdx = 0
        controller.onReorderDragMove(p0x, p0y)
        assertEquals(selectedIndices.map { "j-0-p-$it" }, controller.pages.take(15).map { it.id })

        // Now perform 1,000 sub-slot jitter moves staying within slot 0 -> must early-exit with 0 computeGridCardSlot calls
        controller.resetDebugPerfCounters()
        repeat(1_000) { step ->
            val jitterX = p0x + ((step % 5) - 2) * 2f
            val jitterY = p0y + ((step % 3) - 1) * 2f
            controller.onReorderDragMove(jitterX, jitterY)
        }
        assertEquals(
            "1,000 non-crossing moves on 200-page 15-stack must trigger 0 computeGridCardSlot calls",
            0,
            controller.debugGridCardSlotComputeCount
        )

        controller.onReorderDragCancel()
        assertNull(controller.draggingPageId)
    }

    @Test
    fun nonCrossingSinglePageAndShelfMovesTriggerZeroSlotComputes() {
        val controller = createController()
        controller.setViewport(1080, 1920)
        val journalCount = 60
        controller.updateData(
            newJournals = sampleJournals(journalCount),
            newPages = samplePages("j-0", 200),
            currentJournalId = "j-0",
            pageCounts = (0 until journalCount).associate { "j-$it" to 20 }
        )
        controller.shelfScroll.snapTo(10f)
        settlePhysics(controller)
        assertEquals(SceneMode.SHELF, controller.mode)

        // 1. Shelf drag: 1,000 non-crossing moves must call computeShelfSlot 0 times
        val (j10x, j10y) = screenPointOfShelfSlot(controller, 10)
        controller.onLongPress(j10x, j10y)
        assertEquals("j-10", controller.draggingJournalId)

        controller.resetDebugPerfCounters()
        repeat(1_000) { step ->
            val jitterX = j10x + ((step % 5) - 2) * 1.5f
            controller.onReorderDragMove(jitterX, j10y)
        }
        assertEquals(
            "1,000 non-crossing shelf moves must trigger 0 computeShelfSlot calls",
            0,
            controller.debugShelfSlotComputeCount
        )
        controller.onReorderDragEnd()
        assertNull(controller.draggingJournalId)

        // 2. Single-page grid drag: 1,000 non-crossing moves (including first move) must call computeGridCardSlot 0 times
        controller.openJournal("j-0", preferGrid = true)
        settlePhysics(controller)
        val (p1x, p1y) = screenPointOfGridSlot(controller, 1)
        controller.onLongPress(p1x, p1y)
        assertEquals("j-0-p-1", controller.draggingPageId)

        controller.resetDebugPerfCounters()
        repeat(1_000) { step ->
            val jitterX = p1x + ((step % 5) - 2) * 1.5f
            val jitterY = p1y + ((step % 3) - 1) * 1.5f
            controller.onReorderDragMove(jitterX, jitterY)
        }
        assertEquals(
            "1,000 non-crossing single-page grid moves must trigger 0 computeGridCardSlot calls",
            0,
            controller.debugGridCardSlotComputeCount
        )
        controller.onReorderDragEnd()
    }

    @Test
    fun gridSwapUpdatesOnlyAffectedCardsWithExactOffsetsAndZeroSlotAllocations() {
        var haptics = 0
        val controller = createController(onHapticTick = { haptics++ })
        controller.setViewport(1080, 1920)
        val pageCount = 12
        controller.updateData(
            newJournals = sampleJournals(2),
            newPages = samplePages("j-0", pageCount),
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to pageCount, "j-1" to 2)
        )
        controller.openJournal("j-0", preferGrid = true)
        settlePhysics(controller)

        // Record reference slot centers before drag
        val refSlots = (0 until pageCount).map { controller.computeGridCardSlot(it) }

        // Long-press page 1 and drag forward to slot 4 -> displaced cards are p-2 (2->1), p-3 (3->2), p-4 (4->3)
        val (p1x, p1y) = screenPointOfGridSlot(controller, 1)
        val (p4x, p4y) = screenPointOfGridSlot(controller, 4)
        controller.onLongPress(p1x, p1y)
        assertEquals("j-0-p-1", controller.draggingPageId)

        val hapticsBefore = haptics
        controller.resetDebugPerfCounters()
        controller.onReorderDragMove(p4x, p4y)

        assertEquals(
            "Cross-slot grid swap must use scalar geometry with 0 computeGridCardSlot calls",
            0,
            controller.debugGridCardSlotComputeCount
        )
        assertEquals("Single cross-slot swap must trigger exactly 1 haptic tick", hapticsBefore + 1, haptics)
        assertEquals(
            listOf("j-0-p-0", "j-0-p-2", "j-0-p-3", "j-0-p-4", "j-0-p-1", "j-0-p-5"),
            controller.pages.take(6).map { it.id }
        )

        val (_, snap) = controller.stepPhysicsAndCaptureSnapshot(0f)
        // Displaced cards: oldIdx -> newIdx
        val expectedDisplaced = listOf(
            Triple("j-0-p-2", 2, 1),
            Triple("j-0-p-3", 3, 2),
            Triple("j-0-p-4", 4, 3)
        )
        for ((id, oldIdx, newIdx) in expectedDisplaced) {
            val expectedOx = refSlots[oldIdx].cx - refSlots[newIdx].cx
            val expectedOy = refSlots[oldIdx].cy - refSlots[newIdx].cy
            assertEquals("Offset X for $id", expectedOx, snap.gridReorderOffsetX[id] ?: 0f, 1e-4f)
            assertEquals("Offset Y for $id", expectedOy, snap.gridReorderOffsetY[id] ?: 0f, 1e-4f)
        }

        // Non-displaced cards (p-0, p-5..p-11) and dragged card (p-1) must NOT be written into offset maps
        val untouchedIds = listOf("j-0-p-0", "j-0-p-1") + (5 until pageCount).map { "j-0-p-$it" }
        for (id in untouchedIds) {
            assertFalse("Untouched card $id must not be written to gridReorderOffsetX", id in snap.gridReorderOffsetX)
            assertFalse("Untouched card $id must not be written to gridReorderOffsetY", id in snap.gridReorderOffsetY)
        }

        // Now drag backward from slot 4 to slot 2 -> displaced cards are p-3 (2->3), p-4 (3->4)
        val prevOxP3 = snap.gridReorderOffsetX["j-0-p-3"] ?: 0f
        val prevOyP3 = snap.gridReorderOffsetY["j-0-p-3"] ?: 0f
        val prevOxP2 = snap.gridReorderOffsetX["j-0-p-2"] ?: 0f
        val prevOyP2 = snap.gridReorderOffsetY["j-0-p-2"] ?: 0f
        val (p2x, p2y) = screenPointOfGridSlot(controller, 2)
        controller.resetDebugPerfCounters()
        controller.onReorderDragMove(p2x, p2y)
        assertEquals(0, controller.debugGridCardSlotComputeCount)

        val (_, snapBack) = controller.stepPhysicsAndCaptureSnapshot(0f)
        // p-3 moved 2 -> 3, accumulating onto its previous offset
        assertEquals(
            (refSlots[2].cx + prevOxP3) - refSlots[3].cx,
            snapBack.gridReorderOffsetX["j-0-p-3"] ?: 0f,
            1e-4f
        )
        assertEquals(
            (refSlots[2].cy + prevOyP3) - refSlots[3].cy,
            snapBack.gridReorderOffsetY["j-0-p-3"] ?: 0f,
            1e-4f
        )
        // p-2 stayed at index 1 so its existing offset is untouched
        assertEquals(prevOxP2, snapBack.gridReorderOffsetX["j-0-p-2"] ?: 0f, 1e-4f)
        assertEquals(prevOyP2, snapBack.gridReorderOffsetY["j-0-p-2"] ?: 0f, 1e-4f)
        // p-5 still untouched
        assertFalse("j-0-p-5" in snapBack.gridReorderOffsetX)

        controller.onReorderDragEnd()
    }

    @Test
    fun shelfSwapUpdatesOnlyAffectedJournalsWithExactOffsetsAndZeroSlotAllocations() {
        var haptics = 0
        val controller = createController(onHapticTick = { haptics++ })
        controller.setViewport(1080, 1920)
        val count = 8
        controller.updateData(
            newJournals = sampleJournals(count),
            newPages = emptyList(),
            currentJournalId = "j-2"
        )
        controller.shelfScroll.snapTo(2.25f)
        settlePhysics(controller)
        controller.shelfScroll.snapTo(2.25f)

        val refSlots = (0 until count).map { controller.computeShelfSlot(it) }
        val (j1x, j1y) = screenPointOfShelfSlot(controller, 1)
        val (j3x, j3y) = screenPointOfShelfSlot(controller, 3)

        controller.onLongPress(j1x, j1y)
        assertEquals("j-1", controller.draggingJournalId)

        val hapticsBefore = haptics
        controller.resetDebugPerfCounters()
        controller.onReorderDragMove(j3x, j3y)

        assertTrue(
            "Cross-slot shelf swap must not scan journals with computeShelfSlot (only <= 1 for focused HUD badge, got ${controller.debugShelfSlotComputeCount})",
            controller.debugShelfSlotComputeCount <= 1
        )
        assertEquals(hapticsBefore + 1, haptics)
        assertEquals(
            listOf("j-0", "j-2", "j-3", "j-1", "j-4", "j-5", "j-6", "j-7"),
            controller.journals.map { it.id }
        )

        // Displaced journals: j-2 (2->1) and j-3 (3->2)
        assertEquals(refSlots[2].centerX - refSlots[1].centerX, controller.getShelfReorderOffsetX("j-2"), 1e-4f)
        assertEquals(refSlots[3].centerX - refSlots[2].centerX, controller.getShelfReorderOffsetX("j-3"), 1e-4f)

        // Non-displaced journals must remain 0f
        for (id in listOf("j-0", "j-1", "j-4", "j-5", "j-6", "j-7")) {
            assertEquals("Untouched journal $id must have 0 offset", 0f, controller.getShelfReorderOffsetX(id), 1e-6f)
        }

        // Drag backward to slot 0 -> j-0 (0->1), j-2 (1->2), j-3 (2->3) displace
        val prevJ2 = controller.getShelfReorderOffsetX("j-2")
        val (j0x, j0y) = screenPointOfShelfSlot(controller, 0)
        controller.resetDebugPerfCounters()
        controller.onReorderDragMove(j0x, j0y)
        assertTrue(
            "Backward shelf swap must call computeShelfSlot <= 1 (HUD badge only), got ${controller.debugShelfSlotComputeCount}",
            controller.debugShelfSlotComputeCount <= 1
        )
        assertEquals("j-1", controller.journals.first().id)
        assertEquals(refSlots[0].centerX - refSlots[1].centerX, controller.getShelfReorderOffsetX("j-0"), 1e-4f)
        assertEquals((refSlots[1].centerX + prevJ2) - refSlots[2].centerX, controller.getShelfReorderOffsetX("j-2"), 1e-4f)
        assertEquals(0f, controller.getShelfReorderOffsetX("j-4"), 1e-6f)

        controller.onReorderDragEnd()
    }

    @Test
    fun dragSessionCacheResetsCleanlyAcrossCancelCrossJournalAndExternalUpdate() {
        val controller = createController()
        controller.setViewport(1080, 1920)
        controller.updateData(
            newJournals = sampleJournals(3),
            newPages = samplePages("j-0", 8),
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 8, "j-1" to 3, "j-2" to 3)
        )
        controller.openJournal("j-0", preferGrid = true)
        settlePhysics(controller)

        // 1. Start drag, swap, then cancel -> order restored and cache cleared
        val (p0x, p0y) = screenPointOfGridSlot(controller, 0)
        val (p3x, p3y) = screenPointOfGridSlot(controller, 3)
        controller.onLongPress(p0x, p0y)
        controller.onReorderDragMove(p3x, p3y)
        assertEquals("j-0-p-0", controller.pages[3].id)
        controller.onReorderDragCancel()
        assertEquals("j-0-p-0", controller.pages[0].id)

        // 2. External updateData changes page list, then start a new drag -> must use fresh pages & indices
        val refreshedPages = samplePages("j-0", 6).reversed()
        controller.updateData(
            newJournals = sampleJournals(3),
            newPages = refreshedPages,
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 6, "j-1" to 3, "j-2" to 3)
        )
        val (newP0x, newP0y) = screenPointOfGridSlot(controller, 0)
        val (newP2x, newP2y) = screenPointOfGridSlot(controller, 2)
        controller.onLongPress(newP0x, newP0y)
        assertEquals("j-0-p-5", controller.draggingPageId)
        controller.onReorderDragMove(newP2x, newP2y)
        assertEquals(
            listOf("j-0-p-4", "j-0-p-3", "j-0-p-5", "j-0-p-2", "j-0-p-1", "j-0-p-0"),
            controller.pages.map { it.id }
        )

        // 3. Enter cross-journal shelf drag via top hotzone, then cancel back to grid
        controller.onReorderDragMove(540f, 40f)
        repeat(45) {
            controller.stepPhysicsAndCaptureSnapshot(1f / 60f)
            if (controller.isCrossJournalShelfDrag) return@repeat
        }
        assertTrue("Must enter cross-journal shelf drag", controller.isCrossJournalShelfDrag)
        controller.onReorderDragCancel()
        assertFalse(controller.isCrossJournalShelfDrag)
        assertNull(controller.draggingPageId)
        // Initial order before that drag was refreshedPages (starting with j-0-p-5)
        assertEquals("j-0-p-5", controller.pages.first().id)

        // 4. Settle back into GRID and start one more drag to confirm no stale cache remains
        settlePhysics(controller)
        assertEquals(SceneMode.GRID, controller.mode)
        controller.onLongPress(newP0x, newP0y)
        assertNotNull(controller.draggingPageId)
        controller.onReorderDragMove(newP2x, newP2y)
        assertEquals("j-0-p-5", controller.pages[2].id)
        controller.onReorderDragEnd()
    }

    @Test
    fun shelfReorderCancelRestoresInitialOrderAndScrollWithoutPersisting() {
        val persistedReorders = mutableListOf<Pair<String, Int>>()
        var latestHud = SceneHudSnapshot()
        val controller = Unified3DSceneController(
            onHudSnapshotChanged = { latestHud = it },
            onJournalOpened = {},
            onReturnedToShelf = {},
            onCanvasAligned = { _, _ -> },
            onHapticTick = {},
            onRequestFrame = {},
            onShelfJournalReordered = { journalId, targetIdx ->
                persistedReorders.add(journalId to targetIdx)
            }
        )
        controller.setViewport(1080, 1920)
        val initialJournals = sampleJournals(6)
        val initialIds = initialJournals.map { it.id }
        controller.updateData(
            newJournals = initialJournals,
            newPages = emptyList(),
            currentJournalId = "j-2"
        )
        controller.shelfScroll.snapTo(2f)
        settlePhysics(controller)
        assertEquals(SceneMode.SHELF, controller.mode)
        assertEquals(2f, controller.shelfScroll.target, 1e-4f)

        // Long-press j-1 and drag to slot 3 (also advance physics so dragLiftSpring > settle threshold)
        val (j1x, j1y) = screenPointOfShelfSlot(controller, 1)
        val (j3x, j3y) = screenPointOfShelfSlot(controller, 3)
        controller.onLongPress(j1x, j1y)
        assertEquals("j-1", controller.draggingJournalId)
        repeat(10) { controller.stepPhysicsAndCaptureSnapshot(1f / 60f) }
        controller.onReorderDragMove(j3x, j3y)
        assertEquals(
            listOf("j-0", "j-2", "j-3", "j-1", "j-4", "j-5"),
            controller.journals.map { it.id }
        )
        assertTrue(abs(controller.getShelfReorderOffsetX("j-2")) > 1e-4f)

        // Simulate edge auto-scroll shifting shelfScroll during the drag before cancellation
        controller.shelfScroll.snapTo(3.4f)

        // Cancel drag (e.g. MotionEvent.ACTION_CANCEL) -> must restore order & scroll target and skip DB persistence
        controller.onReorderDragCancel()
        assertNull(controller.draggingJournalId)
        assertNull(controller.settlingDragJournalId)
        assertEquals(initialIds, controller.journals.map { it.id })
        assertEquals(2f, controller.shelfScroll.target, 1e-4f)
        assertTrue("Cancelled shelf reorder must not persist to database", persistedReorders.isEmpty())
        for (id in initialIds) {
            assertEquals("Cancelled shelf reorder must clear offset for $id", 0f, controller.getShelfReorderOffsetX(id), 1e-6f)
        }
        settlePhysics(controller)
        assertEquals(2f, controller.shelfScroll.value, 1e-2f)
        assertEquals("j-2", latestHud.focusedJournalId)

        // Subsequent normal drag must commit cleanly with no stale snapshot interference
        val (j1xAfter, j1yAfter) = screenPointOfShelfSlot(controller, 1)
        val (j3xAfter, j3yAfter) = screenPointOfShelfSlot(controller, 3)
        controller.onLongPress(j1xAfter, j1yAfter)
        controller.onReorderDragMove(j3xAfter, j3yAfter)
        controller.onReorderDragEnd()
        assertNull(controller.draggingJournalId)
        assertEquals(listOf("j-1" to 3), persistedReorders)
        assertEquals(
            listOf("j-0", "j-2", "j-3", "j-1", "j-4", "j-5"),
            controller.journals.map { it.id }
        )
        assertEquals(3f, controller.shelfScroll.target, 1e-4f)
    }

    @Test
    fun shelfReorderRollbackGuardSkipsRestoreWhenJournalSetChangedConcurrently() {
        val controller = createController()
        val initial = sampleJournals(4) // j-0, j-1, j-2, j-3

        // 1. Same ID set reordered (with refreshed metadata) -> restores initial order with latest entities
        val reorderedRefreshed = listOf(
            initial[2].copy(title = "更新后的手账 2"),
            initial[0],
            initial[3],
            initial[1]
        )
        val restored = controller.resolveRestoredShelfJournalOrderLocked(reorderedRefreshed, initial)
        assertEquals(listOf("j-0", "j-1", "j-2", "j-3"), restored.map { it.id })
        assertEquals("更新后的手账 2", restored[2].title)

        // 2. Concurrent deletion (j-3 removed) -> must NOT resurrect deleted journal
        val afterDeletion = listOf(initial[2], initial[0], initial[1])
        val keptAfterDeletion = controller.resolveRestoredShelfJournalOrderLocked(afterDeletion, initial)
        assertEquals(listOf("j-2", "j-0", "j-1"), keptAfterDeletion.map { it.id })

        // 3. Concurrent addition (j-4 added) -> must NOT drop newly added journal
        val extraJournal = initial[0].copy(id = "j-4", title = "手账 4", sortOrder = 4)
        val afterAddition = listOf(initial[2], initial[0], initial[1], initial[3], extraJournal)
        val keptAfterAddition = controller.resolveRestoredShelfJournalOrderLocked(afterAddition, initial)
        assertEquals(afterAddition.map { it.id }, keptAfterAddition.map { it.id })

        // 4. Same size but replaced ID (j-3 deleted, j-4 added) -> must NOT resurrect j-3
        val afterReplacement = listOf(initial[2], initial[0], initial[1], extraJournal)
        val keptAfterReplacement = controller.resolveRestoredShelfJournalOrderLocked(afterReplacement, initial)
        assertEquals(afterReplacement.map { it.id }, keptAfterReplacement.map { it.id })
    }
}
