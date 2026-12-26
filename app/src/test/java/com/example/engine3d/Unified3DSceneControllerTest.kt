package com.example.engine3d

import com.example.data.local.JournalEntity
import com.example.data.local.PageEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Unified3DSceneControllerTest {

    private fun sampleJournals(count: Int = 3): List<JournalEntity> =
        (0 until count).map { idx ->
            JournalEntity(
                id = "j-$idx",
                title = "Journal $idx",
                coverType = "BUILTIN",
                coverValue = "emerald",
                defaultTemplate = "BLANK",
                sortOrder = idx,
                createdAt = 1_000L + idx,
                updatedAt = 2_000L + idx
            )
        }

    private fun samplePages(journalId: String, count: Int = 4): List<PageEntity> =
        (0 until count).map { idx ->
            PageEntity(
                id = "$journalId-p-$idx",
                journalId = journalId,
                pageIndex = idx,
                title = "Page ${idx + 1}",
                paperTemplate = "BLANK",
                updatedAt = 3_000L + idx
            )
        }

    private fun settlePhysics(controller: Unified3DSceneController, maxSteps: Int = 240) {
        repeat(maxSteps) {
            controller.stepPhysics(1f / 60f)
        }
        controller.updateRaycastObbTables()
    }

    private fun createController(
        onOpened: (String) -> Unit = {},
        onReturned: () -> Unit = {},
        onCanvasAligned: (String, String) -> Unit = { _, _ -> },
        onHaptic: () -> Unit = {}
    ): Unified3DSceneController {
        val controller = Unified3DSceneController(
            onHudSnapshotChanged = {},
            onJournalOpened = onOpened,
            onReturnedToShelf = onReturned,
            onCanvasAligned = onCanvasAligned,
            onHapticTick = onHaptic,
            onRequestFrame = {}
        )
        controller.setViewport(1080, 1920)
        val journals = sampleJournals(3)
        val pages = samplePages("j-0", 4)
        controller.updateData(
            newJournals = journals,
            newPages = pages,
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 4, "j-1" to 2, "j-2" to 1)
        )
        settlePhysics(controller, 60)
        return controller
    }

    @Test
    fun `focused shelf book stands poised upright and elevated above neighbors`() {
        val controller = createController()
        controller.scrollToJournalIndex(1)
        settlePhysics(controller)

        val leftSlot = controller.computeShelfSlot(0)
        val centerSlot = controller.computeShelfSlot(1)
        val rightSlot = controller.computeShelfSlot(2)

        assertTrue("Center book should be fully focused", centerSlot.focusAmount > 0.99f)
        assertEquals("Focused book should stand upright (0 pitch)", 0f, centerSlot.pitchXDeg, 0.05f)
        assertEquals("Focused book should face straight ahead (0 yaw)", 0f, centerSlot.yawYDeg, 0.05f)
        assertTrue("Focused book scale should exceed neighbors", centerSlot.scale > leftSlot.scale + 0.15f)
        assertTrue("Focused book should lift forward in Z", centerSlot.z > rightSlot.z + 0.30f)
        assertTrue("Left neighbor should angle gently inward", leftSlot.yawYDeg > 0f)
        assertTrue("Right neighbor should angle gently inward", rightSlot.yawYDeg < 0f)
    }

    @Test
    fun `openJournal toggleGridAndFanMode and backToShelf transition cleanly`() {
        var openedId: String? = null
        var returnedCount = 0
        val controller = createController(
            onOpened = { openedId = it },
            onReturned = { returnedCount++ }
        )

        assertEquals(SceneMode.SHELF, controller.mode)

        controller.openJournal("j-0", preferGrid = true)
        settlePhysics(controller)
        assertEquals("j-0", openedId)
        assertEquals(SceneMode.GRID, controller.mode)
        assertEquals(1f, controller.bookOpenSpring.value, 0.01f)
        assertEquals(1f, controller.gridFanSpring.value, 0.01f)

        controller.toggleGridAndFanMode()
        settlePhysics(controller)
        assertEquals(SceneMode.FAN_SPREAD, controller.mode)
        assertEquals(0f, controller.gridFanSpring.value, 0.01f)

        controller.toggleGridAndFanMode()
        settlePhysics(controller)
        assertEquals(SceneMode.GRID, controller.mode)
        assertEquals(1f, controller.gridFanSpring.value, 0.01f)

        controller.backToShelf()
        settlePhysics(controller)
        assertEquals(SceneMode.SHELF, controller.mode)
        assertEquals(0f, controller.bookOpenSpring.value, 0.01f)
        assertEquals(1, returnedCount)
    }

    @Test
    fun `concertina wing taps flip pages and center tap enters canvas`() {
        var alignedPageId: String? = null
        var haptics = 0
        val controller = createController(
            onCanvasAligned = { _, pageId -> alignedPageId = pageId },
            onHaptic = { haptics++ }
        )

        controller.openJournal("j-0", preferGrid = false)
        settlePhysics(controller)
        assertEquals(SceneMode.FAN_SPREAD, controller.mode)
        assertEquals(0f, controller.fanPageSpring.target, 0.01f)

        // Tap far right fanned wing -> flips to page 1 without entering Canvas
        controller.onSingleTap(screenX = 1080f * 0.90f, screenY = 1920f * 0.50f)
        settlePhysics(controller)
        assertEquals(SceneMode.FAN_SPREAD, controller.mode)
        assertEquals(1f, controller.fanPageSpring.target, 0.01f)
        assertTrue("Wing tap should emit haptic tick", haptics > 0)

        // Tap far left fanned wing -> flips back to page 0
        controller.onSingleTap(screenX = 1080f * 0.10f, screenY = 1920f * 0.50f)
        settlePhysics(controller)
        assertEquals(SceneMode.FAN_SPREAD, controller.mode)
        assertEquals(0f, controller.fanPageSpring.target, 0.01f)

        // Tap center spread -> zooms into Canvas and aligns to page 0
        controller.onSingleTap(screenX = 1080f * 0.50f, screenY = 1920f * 0.50f)
        settlePhysics(controller)
        assertEquals(SceneMode.CANVAS_HANDOFF, controller.mode)
        assertEquals("j-0-p-0", alignedPageId)
    }

    @Test
    fun `accordionFlipCurve is monotonic and bounded between 0 and 1`() {
        assertEquals(0f, Math3D.accordionFlipCurve(0f), 1e-4f)
        assertEquals(1f, Math3D.accordionFlipCurve(1f), 1e-4f)
        var prev = -1f
        for (i in 0..50) {
            val t = i / 50f
            val v = Math3D.accordionFlipCurve(t)
            assertTrue("Value at t=$t should be in [0,1]", v in 0f..1f)
            assertTrue("Curve should be monotonically non-decreasing at t=$t", v >= prev - 1e-5f)
            prev = v
        }
        assertFalse("Midpoint should have non-trivial easing", abs(Math3D.accordionFlipCurve(0.5f) - 0.5f) < 0.01f)
    }

    @Test
    fun `scrollToFanPage clamps out of bounds indices`() {
        val controller = createController()
        controller.openJournal("j-0", preferGrid = false)
        settlePhysics(controller)

        controller.scrollToFanPage(99)
        assertEquals(3f, controller.fanPageSpring.target, 0.001f)

        controller.scrollToFanPage(-5)
        assertEquals(0f, controller.fanPageSpring.target, 0.001f)
    }

    @Test
    fun `pinch out on shelf opens journal directly into fan spread and pinch in collapses to grid then shelf`() {
        val controller = createController()
        assertEquals(SceneMode.SHELF, controller.mode)

        // Pinch out on Shelf -> opens focused journal directly into Z-Fold FAN_SPREAD
        controller.onPinchBegin(540f, 960f)
        repeat(6) { controller.onPinchScale(1.12f) }
        controller.onPinchEnd()
        settlePhysics(controller)
        assertEquals(SceneMode.FAN_SPREAD, controller.mode)
        assertEquals(0f, controller.gridFanSpring.value, 0.01f)

        // Pinch in on Concertina -> collapses into Grid
        controller.onPinchBegin(540f, 960f)
        repeat(6) { controller.onPinchScale(0.88f) }
        controller.onPinchEnd()
        settlePhysics(controller)
        assertEquals(SceneMode.GRID, controller.mode)
        assertEquals(1f, controller.gridFanSpring.value, 0.01f)

        // Pinch in on Grid -> collapses back to Shelf
        controller.onPinchBegin(540f, 960f)
        repeat(6) { controller.onPinchScale(0.88f) }
        controller.onPinchEnd()
        settlePhysics(controller)
        assertEquals(SceneMode.SHELF, controller.mode)
    }

    @Test
    fun `tapping focused shelf cover opens directly into dual-page fan spread without grid flicker`() {
        var openedId: String? = null
        val controller = createController(onOpened = { openedId = it })
        controller.scrollToJournalIndex(1)
        settlePhysics(controller)
        assertEquals(SceneMode.SHELF, controller.mode)

        // Tap center of focused shelf book cover
        controller.onSingleTap(screenX = 1080f * 0.50f, screenY = 1920f * 0.50f)
        assertEquals("j-1", openedId)
        assertEquals("Tapping cover must enter FAN_SPREAD immediately", SceneMode.FAN_SPREAD, controller.mode)
        assertEquals("gridFanSpring must remain 0f (no Grid jump)", 0f, controller.gridFanSpring.value, 1e-4f)

        // Step through the entire book-open transition and assert zero intermediate GRID flicker
        val dt = 1f / 60f
        repeat(80) {
            controller.stepPhysics(dt)
            assertEquals("Mode must stay FAN_SPREAD throughout open animation", SceneMode.FAN_SPREAD, controller.mode)
            assertEquals("gridFanSpring must stay locked at 0f throughout open animation", 0f, controller.gridFanSpring.value, 1e-4f)
        }
        assertEquals(1f, controller.bookOpenSpring.value, 1e-3f)

        // Top-left Grid toggle still switches cleanly to GRID, and backToShelf returns to SHELF
        controller.toggleGridAndFanMode()
        settlePhysics(controller)
        assertEquals(SceneMode.GRID, controller.mode)
        assertEquals(1f, controller.gridFanSpring.value, 0.01f)

        controller.backToShelf()
        settlePhysics(controller)
        assertEquals(SceneMode.SHELF, controller.mode)
        assertEquals(0f, controller.bookOpenSpring.value, 0.01f)
    }

    @Test
    fun `z-fold concertina chain maintains exact hinge connectivity and continuous fold kinematics`() {
        val controller = createController()
        val pages8 = samplePages("j-0", 8)
        controller.updateData(
            newJournals = sampleJournals(3),
            newPages = pages8,
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 8)
        )
        controller.setViewport(2400, 1080)
        controller.openJournal("j-0")
        settlePhysics(controller)
        assertEquals(SceneMode.FAN_SPREAD, controller.mode)

        val testPositions = listOf(0f, 0.25f, 0.5f, 0.75f, 1.0f, 1.5f, 3.0f, 6.4f, 7.0f)
        for (pos in testPositions) {
            val layout = controller.computeZFoldChainLayout(pos)
            assertEquals("Should emit 2 panels per spread", pages8.size * 2, layout.panels.size)

            for (i in pages8.indices) {
                val left = layout.panels[i * 2]
                val right = layout.panels[i * 2 + 1]
                assertFalse("Even panel must be left half", left.isRightHalf)
                assertTrue("Odd panel must be right half", right.isRightHalf)

                // 1. Internal valley hinge continuity inside spread i
                assertEquals("Valley X must match at pos=$pos spread=$i", left.valleyX, right.valleyX, 1e-4f)
                assertEquals("Valley Z must match at pos=$pos spread=$i", left.valleyZ, right.valleyZ, 1e-4f)

                // 2. Exact rigid panel width preservation (leafW)
                val lenL = kotlin.math.hypot((left.valleyX - left.mountainX).toDouble(), (left.valleyZ - left.mountainZ).toDouble()).toFloat()
                val lenR = kotlin.math.hypot((right.mountainX - right.valleyX).toDouble(), (right.mountainZ - right.valleyZ).toDouble()).toFloat()
                assertEquals("Left panel length must equal leafW at pos=$pos spread=$i", layout.leafW, lenL, 1e-3f)
                assertEquals("Right panel length must equal leafW at pos=$pos spread=$i", layout.leafW, lenR, 1e-3f)

                // 3. No 180-degree single-leaf flip anywhere in the strip
                assertTrue("Panel angle must remain bounded without 180° flip", abs(left.angleDeg) <= 105f && abs(right.angleDeg) <= 105f)

                // 4. Outer mountain hinge continuity between spread i and spread i+1
                if (i + 1 < pages8.size) {
                    val nextLeft = layout.panels[(i + 1) * 2]
                    assertEquals("Mountain hinge X between $i and ${i + 1} must be identical at pos=$pos", right.mountainX, nextLeft.mountainX, 1e-4f)
                    assertEquals("Mountain hinge Z between $i and ${i + 1} must be identical at pos=$pos", right.mountainZ, nextLeft.mountainZ, 1e-4f)
                }
            }
        }

        // Verify monotonic folding of outgoing spread 0 and unfolding of incoming spread 1 across [0..1]
        var prevFold0 = -1f
        var prevFold1 = 2f
        for (step in 0..20) {
            val pos = step / 20f
            val layout = controller.computeZFoldChainLayout(pos)
            val fold0 = layout.panels[0].foldFactor
            val fold1 = layout.panels[2].foldFactor
            assertTrue("Spread 0 foldFactor must increase monotonically at pos=$pos", fold0 >= prevFold0 - 1e-5f)
            assertTrue("Spread 1 foldFactor must decrease monotonically at pos=$pos", fold1 <= prevFold1 + 1e-5f)
            prevFold0 = fold0
            prevFold1 = fold1
        }
        assertEquals("Spread 0 fully folded at pos=1", 1f, prevFold0, 1e-4f)
        assertEquals("Spread 1 fully unfolded at pos=1", 0f, prevFold1, 1e-4f)

        // At midpoint (pos = 0.5), the shared mountain hinge between spread 0 and spread 1 protrudes forward in +Z
        val midLayout = controller.computeZFoldChainLayout(0.5f)
        val spread0Right = midLayout.panels[1]
        val spread1Left = midLayout.panels[2]
        assertTrue(
            "Mid-transition mountain ridge (${spread0Right.mountainZ}) must protrude forward of spread 0 valley (${spread0Right.valleyZ})",
            spread0Right.mountainZ > spread0Right.valleyZ + midLayout.leafW * 0.40f
        )
        assertTrue(
            "Mid-transition mountain ridge (${spread1Left.mountainZ}) must protrude forward of spread 1 valley (${spread1Left.valleyZ})",
            spread1Left.mountainZ > spread1Left.valleyZ + midLayout.leafW * 0.40f
        )
    }

    @Test
    fun `grid max scroll provides generous bottom clearance above floating dock`() {
        val controller = createController()
        val journals = sampleJournals(3)
        val manyPages = samplePages("j-0", 14)
        controller.updateData(
            newJournals = journals,
            newPages = manyPages,
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 14)
        )
        controller.setSafeAreaRatios(topRatio = 0.16f, bottomRatio = 0.15f)
        controller.openJournal("j-0", preferGrid = true)
        settlePhysics(controller)

        val maxScroll = controller.computeMaxGridScroll()
        assertTrue("14-page portrait grid must be scrollable", maxScroll > 0f)

        controller.gridScrollSpring.snapTo(maxScroll)
        val lastCard = controller.computeGridCardSlot(manyPages.lastIndex)
        val (_, visH) = controller.visibleWorldSizeAtZ0()
        val dockTopY = visH * (-0.5f + controller.safeBottomRatio)
        val lastCardBottomY = lastCard.cy - lastCard.h * 0.5f

        assertTrue(
            "Bottom edge of final grid row ($lastCardBottomY) should clear floating dock ($dockTopY)",
            lastCardBottomY > dockTopY
        )
    }

    @Test
    fun `concertina flipbook centers silhouette across first middle and last spreads`() {
        val controller = createController()
        val journals = sampleJournals(3)
        val pages14 = samplePages("j-0", 14)
        controller.updateData(
            newJournals = journals,
            newPages = pages14,
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 14)
        )
        controller.openJournal("j-0", preferGrid = false)
        settlePhysics(controller)

        val firstCenterX = controller.computeFanSpreadCenterX(0f)
        val midCenterX = controller.computeFanSpreadCenterX(6.5f)
        val lastCenterX = controller.computeFanSpreadCenterX(13f)

        assertTrue("First spread (right wings only) should shift slightly left to center silhouette", firstCenterX < -0.05f)
        assertEquals("Symmetric middle spread should center at 0", 0f, midCenterX, 0.005f)
        assertTrue("Last spread (left wings only) should shift slightly right to center silhouette", lastCenterX > 0.05f)
        assertEquals("First and last spread shifts should be symmetric", -firstCenterX, lastCenterX, 0.005f)

        // Monotonic non-decreasing shift as fanPos progresses from 0 to lastIndex
        var prevX = firstCenterX
        for (p in 1..13) {
            val curX = controller.computeFanSpreadCenterX(p.toFloat())
            assertTrue("Center X should increase monotonically at page $p", curX >= prevX - 1e-4f)
            prevX = curX
        }
    }

    @Test
    fun `book open and close animations follow 650-850ms weighted curve without mode flicker`() {
        val controller = createController()
        assertEquals(SceneMode.SHELF, controller.mode)

        // Verify bookOpenCurve is smooth, monotonic, and bounded in [0, 1]
        assertEquals(0f, Math3D.bookOpenCurve(0f), 1e-4f)
        assertEquals(1f, Math3D.bookOpenCurve(1f), 1e-4f)
        var prevCurve = -1f
        for (i in 0..40) {
            val v = Math3D.bookOpenCurve(i / 40f)
            assertTrue("bookOpenCurve should be in [0, 1]", v in 0f..1f)
            assertTrue("bookOpenCurve should be monotonic", v >= prevCurve - 1e-5f)
            prevCurve = v
        }

        // Verify open duration lies within [650ms, 850ms] and does not snap early or flicker mode
        assertTrue(
            "Book open duration should be in 650ms..850ms",
            Unified3DSceneController.BOOK_OPEN_DURATION_SEC in 0.65f..0.85f
        )
        assertTrue(
            "Book close duration should be in 650ms..850ms",
            Unified3DSceneController.BOOK_CLOSE_DURATION_SEC in 0.65f..0.85f
        )

        controller.openJournal("j-0", preferGrid = true)
        var prevOpen = controller.bookOpenSpring.value
        var elapsedSec = 0f
        var settledAtSec = -1f
        val dt = 1f / 60f
        repeat(80) {
            val moving = controller.stepPhysics(dt)
            elapsedSec += dt
            val cur = controller.bookOpenSpring.value
            assertTrue("openProgress must increase monotonically while opening", cur >= prevOpen - 1e-5f)
            assertEquals("Mode must remain GRID throughout open transition (no intermediate spread mode flicker)", SceneMode.GRID, controller.mode)
            assertEquals("gridFanSpring must stay locked at 1f when opening directly to Grid", 1f, controller.gridFanSpring.value, 1e-4f)
            prevOpen = cur
            if (!moving && settledAtSec < 0f && cur >= 0.999f) {
                settledAtSec = elapsedSec
            }
        }
        assertTrue("Book open should still be smoothly animating at 200ms", settledAtSec >= 0.65f)
        assertTrue("Book open should settle within 900ms (actual=$settledAtSec)", settledAtSec <= 0.90f)
        assertEquals(1f, controller.bookOpenSpring.value, 1e-4f)

        // Verify symmetric unhurried close back to Shelf
        controller.backToShelf()
        var prevClose = controller.bookOpenSpring.value
        var closeElapsed = 0f
        var closeSettledAt = -1f
        repeat(80) {
            val moving = controller.stepPhysics(dt)
            closeElapsed += dt
            val cur = controller.bookOpenSpring.value
            assertTrue("openProgress must decrease monotonically while closing", cur <= prevClose + 1e-5f)
            assertEquals("Mode must remain SHELF throughout close transition", SceneMode.SHELF, controller.mode)
            prevClose = cur
            if (!moving && closeSettledAt < 0f && cur <= 0.001f) {
                closeSettledAt = closeElapsed
            }
        }
        assertTrue("Book close should take at least 650ms (actual=$closeSettledAt)", closeSettledAt >= 0.65f)
        assertTrue("Book close should settle within 860ms (actual=$closeSettledAt)", closeSettledAt <= 0.86f)
        assertEquals(0f, controller.bookOpenSpring.value, 1e-4f)
    }

    @Test
    fun `landscape concertina fills safe viewport boldly and keeps raycast hit testing aligned`() {
        var alignedPageId: String? = null
        val controller = createController(
            onCanvasAligned = { _, pageId -> alignedPageId = pageId }
        )
        val pages10 = samplePages("j-0", 10)
        controller.updateData(
            newJournals = sampleJournals(3),
            newPages = pages10,
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 10)
        )

        // Landscape viewport (e.g. 2400x1080) with compact landscape accordion HUD ratios
        controller.setViewport(2400, 1080)
        controller.setSafeAreaRatios(topRatio = 0.12f, bottomRatio = 0.15f)
        controller.openJournal("j-0", preferGrid = false)
        settlePhysics(controller)

        val (visW, visH) = controller.visibleWorldSizeAtZ0()
        val fm = controller.computeFanSpreadMetrics()
        val topSafeY = visH * (0.5f - controller.safeTopRatio)
        val bottomSafeY = visH * (-0.5f + controller.safeBottomRatio)
        val safeH = topSafeY - bottomSafeY

        // Spread should fill the landscape safe height boldly without colliding with top or bottom HUDs
        assertTrue("Landscape spread height (${fm.spreadH}) should fill >= 85% of safeH ($safeH)", fm.spreadH >= safeH * 0.85f)
        assertTrue("Top edge of spread must stay below topSafeY", fm.centerY + fm.spreadH * 0.5f <= topSafeY + 1e-3f)
        assertTrue("Bottom edge of spread must stay above bottomSafeY", fm.centerY - fm.spreadH * 0.5f >= bottomSafeY - 1e-3f)

        // Wider concertina wing step in landscape vs portrait
        val landscapeWingRatio = controller.computeFanWingStepX(fm.leafW) / fm.leafW
        assertTrue("Landscape wing step ratio ($landscapeWingRatio) should exceed 0.125", landscapeWingRatio >= 0.125f)

        // Tap right wing in landscape -> flips to page 1
        controller.onSingleTap(screenX = 2400f * 0.78f, screenY = 1080f * 0.50f)
        settlePhysics(controller)
        assertEquals(SceneMode.FAN_SPREAD, controller.mode)
        assertEquals(1f, controller.fanPageSpring.target, 0.01f)

        // Tap left wing in landscape (at page 1, silhouette shifts slightly left so left wing sits around 0.14*W) -> flips back to page 0
        controller.onSingleTap(screenX = 2400f * 0.14f, screenY = 1080f * 0.50f)
        settlePhysics(controller)
        assertEquals(SceneMode.FAN_SPREAD, controller.mode)
        assertEquals(0f, controller.fanPageSpring.target, 0.01f)

        // Tap center spread in landscape -> enters Canvas for page 0
        controller.onSingleTap(screenX = 2400f * 0.50f, screenY = 1080f * 0.50f)
        settlePhysics(controller)
        assertEquals(SceneMode.CANVAS_HANDOFF, controller.mode)
        assertEquals("j-0-p-0", alignedPageId)
    }

    @Test
    fun `grid to book and shelf transitions enforce strict non-overlapping Z layers`() {
        val controller = createController()
        controller.setViewport(2400, 1080)

        // Mid-transition Grid <-> Concertina (gfEase = 0.5f): every deltaFromFocus in -4..+4 must have a strictly distinct Z plane
        val gfZValues = (-4..4).map { delta ->
            val fanZ = if (delta == 0) -0.002f else (-0.082f - (abs(delta) - 1) * 0.072f)
            delta to controller.computeGridFanLayerZ(deltaFromFocus = delta, fanTargetZ = fanZ, gridZ = 0f, gfEase = 0.5f)
        }
        val focusZ = gfZValues.first { it.first == 0 }.second
        for ((delta, z) in gfZValues) {
            if (delta != 0) {
                assertTrue("Focused card Z ($focusZ) must fly strictly above wing delta=$delta Z ($z)", focusZ > z + 0.02f)
            }
        }
        // Symmetric opposite wings (+k vs -k) must NOT share the same Z plane at mid-transition
        for (k in 1..4) {
            val posZ = gfZValues.first { it.first == k }.second
            val negZ = gfZValues.first { it.first == -k }.second
            assertTrue("Opposite wings +$k ($posZ) and -$k ($negZ) must have distinct Z layers", abs(posZ - negZ) > 0.01f)
        }

        // Mid-transition Shelf -> Grid Card Dealing (dealPosT = 0.5f): Z must be strictly decreasing with card index
        val dealZValues = (0 until 10).map { idx ->
            controller.computeDealLayerZ(index = idx, bookOriginZ = 0.45f, targetZ = 0f, dealPosT = 0.5f)
        }
        for (i in 0 until dealZValues.lastIndex) {
            assertTrue(
                "Card $i Z (${dealZValues[i]}) must stay strictly above card ${i + 1} Z (${dealZValues[i + 1]})",
                dealZValues[i] > dealZValues[i + 1] + 0.01f
            )
        }
    }
}
