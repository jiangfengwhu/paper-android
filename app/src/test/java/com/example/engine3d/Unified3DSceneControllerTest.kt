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
    fun `moving-spine concertina fan keeps active spread shallow V and wings facing camera with stepped overlap`() {
        val controller = createController()
        controller.setViewport(2400, 1080)

        for (pageCount in listOf(1, 2, 3, 8, 14)) {
            val testPages = samplePages("j-0", pageCount)
            controller.updateData(
                newJournals = sampleJournals(3),
                newPages = testPages,
                currentJournalId = "j-0",
                pageCounts = mapOf("j-0" to pageCount)
            )
            controller.openJournal("j-0")
            settlePhysics(controller)
            assertEquals(SceneMode.FAN_SPREAD, controller.mode)

            val focusIndices = listOf(0, pageCount / 2, pageCount - 1).distinct()
            for (focusIdx in focusIndices) {
                val layout = controller.computeSteppedFanLayout(focusIdx.toFloat())
                assertEquals("Should emit N spreads for N=$pageCount", pageCount, layout.spreads.size)
                assertTrue(
                    "Active spread interior V-angle (${layout.activeInteriorAngleDeg}°) must be in 160°..168°",
                    layout.activeInteriorAngleDeg in 160f..168f
                )

                val activeSpread = layout.spreads[focusIdx]
                val activeLeft = activeSpread.leftPanel
                val activeRight = activeSpread.rightPanel
                // Active spread is always symmetric regardless of whether we are on page 0, middle, or last page
                assertEquals(
                    "Active left panel should sit at +halfV",
                    Unified3DSceneController.FAN_ACTIVE_HALF_V_DEG,
                    activeLeft.elevationDeg,
                    0.05f
                )
                assertEquals(
                    "Active right panel should sit at +halfV",
                    Unified3DSceneController.FAN_ACTIVE_HALF_V_DEG,
                    activeRight.elevationDeg,
                    0.05f
                )
                assertEquals("Active spread spine sits at fanCenterX at rest", layout.fanCenterX, activeSpread.spineX, 1e-4f)
                assertEquals("Active left panel has unit scale", 1f, activeLeft.scale, 1e-4f)
                assertEquals("Active right panel has unit scale", 1f, activeRight.scale, 1e-4f)

                // Verify rigid scaled panel length for all visible panels
                for (spread in layout.spreads) {
                    for (panel in listOf(spread.leftPanel, spread.rightPanel)) {
                        if (!panel.visible) continue
                        val len = kotlin.math.hypot(
                            (panel.tipX - panel.hingeX).toDouble(),
                            (panel.tipZ - panel.hingeZ).toDouble()
                        ).toFloat()
                        assertEquals(
                            "Spread ${spread.spreadIndex} panel length must equal leafW * scale",
                            layout.leafW * panel.scale,
                            len,
                            1e-3f
                        )
                    }
                }

                // Verify right wing spreads (if present): gentle outward yaw, strictly receding Z, stepped tipX
                var prevRightTipX = activeRight.tipX
                var prevRightZ = activeSpread.spineZ
                var prevRightScale = activeRight.scale
                for (i in (focusIdx + 1)..minOf(pageCount - 1, focusIdx + 6)) {
                    val wingSpread = layout.spreads[i]
                    val wing = wingSpread.rightPanel
                    assertEquals("Right wing side should be +1", 1, wing.wingSide)
                    assertTrue(
                        "Right wing $i outward yaw (${wing.outwardYawDeg}°) must stay within 4°..16°",
                        wing.outwardYawDeg in 4f..16f
                    )
                    assertTrue("Right wing $i must recede strictly in -Z", wingSpread.spineZ < prevRightZ - 0.05f)
                    assertTrue("Right wing $i scale must taper gently", wing.scale < prevRightScale)
                    val exposedRatio = (wing.tipX - prevRightTipX) / layout.leafW
                    assertTrue(
                        "Right wing $i exposed strip ratio ($exposedRatio) must be clearly visible (~8%..20%)",
                        exposedRatio in 0.08f..0.20f
                    )
                    prevRightTipX = wing.tipX
                    prevRightZ = wingSpread.spineZ
                    prevRightScale = wing.scale
                }

                // Verify left wing spreads (if present): mirror-symmetric gentle outward yaw, strictly receding Z, stepped tipX
                var prevLeftTipX = activeLeft.tipX
                var prevLeftZ = activeSpread.spineZ
                var prevLeftScale = activeLeft.scale
                for (i in (focusIdx - 1) downTo maxOf(0, focusIdx - 6)) {
                    val wingSpread = layout.spreads[i]
                    val wing = wingSpread.leftPanel
                    assertEquals("Left wing side should be -1", -1, wing.wingSide)
                    assertTrue(
                        "Left wing $i outward yaw (${wing.outwardYawDeg}°) must stay within 4°..16°",
                        wing.outwardYawDeg in 4f..16f
                    )
                    assertTrue("Left wing $i must recede strictly in -Z", wingSpread.spineZ < prevLeftZ - 0.05f)
                    assertTrue("Left wing $i scale must taper gently", wing.scale < prevLeftScale)
                    val exposedRatio = (prevLeftTipX - wing.tipX) / layout.leafW
                    assertTrue(
                        "Left wing $i exposed strip ratio ($exposedRatio) must be clearly visible (~8%..20%)",
                        exposedRatio in 0.08f..0.20f
                    )
                    prevLeftTipX = wing.tipX
                    prevLeftZ = wingSpread.spineZ
                    prevLeftScale = wing.scale
                }
            }
        }
    }

    @Test
    fun `moving-spine accordion page turn translates valley spines symmetrically and preserves watertight 2-bar ridge`() {
        val controller = createController()
        val pages10 = samplePages("j-0", 10)
        controller.updateData(
            newJournals = sampleJournals(3),
            newPages = pages10,
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 10)
        )
        controller.setViewport(2400, 1080)
        controller.openJournal("j-0")
        settlePhysics(controller)

        // Forward turn from spread 3 -> spread 4
        var prevRightTurnElev = -1f
        var prevMountainRelX = Float.POSITIVE_INFINITY
        var prevRightWingRelX = Float.POSITIVE_INFINITY
        var prevLeftWingRelX = Float.POSITIVE_INFINITY
        val steps = 20
        for (step in 0..steps) {
            val frac = if (step == steps) 0.999f else step.toFloat() / steps
            val pos = 3f + frac
            val layout = controller.computeSteppedFanLayout(pos)
            val baseSpread = layout.spreads[3]
            val nextSpread = layout.spreads[4]
            val turnRight = baseSpread.rightPanel
            val turnLeft = nextSpread.leftPanel
            val farRightWing = layout.spreads[6]
            val farLeftWing = layout.spreads[1]

            // Exact watertight 2-bar linkage: R[baseIdx] and L[nextIdx] always meet at mountainRidge (Mx, Mz)
            assertEquals("R[base] tipX must equal mountainRidgeX at pos=$pos", layout.mountainRidgeX, turnRight.tipX, 1e-4f)
            assertEquals("R[base] tipZ must equal mountainRidgeZ at pos=$pos", layout.mountainRidgeZ, turnRight.tipZ, 1e-4f)
            assertEquals("L[next] tipX must equal mountainRidgeX at pos=$pos", layout.mountainRidgeX, turnLeft.tipX, 1e-4f)
            assertEquals("L[next] tipZ must equal mountainRidgeZ at pos=$pos", layout.mountainRidgeZ, turnLeft.tipZ, 1e-4f)

            // Rigid bar length == leafW on both turning panels
            val lenR = kotlin.math.hypot((turnRight.tipX - turnRight.hingeX).toDouble(), (turnRight.tipZ - turnRight.hingeZ).toDouble()).toFloat()
            val lenL = kotlin.math.hypot((turnLeft.tipX - turnLeft.hingeX).toDouble(), (turnLeft.tipZ - turnLeft.hingeZ).toDouble()).toFloat()
            assertEquals("R[base] must maintain exact rigid length leafW", layout.leafW, lenR, 1e-3f)
            assertEquals("L[next] must maintain exact rigid length leafW", layout.leafW, lenL, 1e-3f)

            // Moving valley spines: during mid-turn, base spine shifts strictly left of fanCenterX and next spine stays right
            if (frac in 0.1f..0.9f) {
                assertTrue(
                    "Outgoing valley spine must move LEFT of fanCenterX (baseSpineX=${baseSpread.spineX}, center=${layout.fanCenterX})",
                    baseSpread.spineX < layout.fanCenterX - layout.leafW * 0.02f
                )
                assertTrue(
                    "Incoming valley spine must approach from RIGHT of fanCenterX (nextSpineX=${nextSpread.spineX}, center=${layout.fanCenterX})",
                    nextSpread.spineX > layout.fanCenterX + layout.leafW * 0.02f
                )
            }

            // Mountain ridge sweeps monotonically from right to left across the turn
            val mountainRelX = layout.mountainRidgeX - layout.fanCenterX
            assertTrue("Mountain ridge must sweep monotonically leftward at pos=$pos", mountainRelX <= prevMountainRelX + 1e-4f)
            assertTrue("R[base] elevation must increase monotonically at pos=$pos", turnRight.elevationDeg >= prevRightTurnElev - 1e-3f)

            // Wing stacks glide smoothly leftward
            assertTrue("Right wing must glide inward", farRightWing.spineX - layout.fanCenterX <= prevRightWingRelX + 1e-4f)
            assertTrue("Left wing must glide outward", farLeftWing.spineX - layout.fanCenterX <= prevLeftWingRelX + 1e-4f)

            prevRightTurnElev = turnRight.elevationDeg
            prevMountainRelX = mountainRelX
            prevRightWingRelX = farRightWing.spineX - layout.fanCenterX
            prevLeftWingRelX = farLeftWing.spineX - layout.fanCenterX
        }

        // At exact midpoint (pos = 3.5): mountain ridge sits dead-center, spines sit symmetrically apart,
        // and BOTH turning faces have identical elevation (< 90°) so both are simultaneously visible!
        val midLayout = controller.computeSteppedFanLayout(3.5f)
        val midBase = midLayout.spreads[3]
        val midNext = midLayout.spreads[4]
        assertEquals("Mountain ridge must sit dead-center at midpoint", midLayout.fanCenterX, midLayout.mountainRidgeX, 1e-4f)
        assertTrue(
            "Mountain ridge must protrude strongly toward +Z at midpoint",
            midLayout.mountainRidgeZ > midBase.spineZ + midLayout.leafW * 0.95f
        )
        val baseRelX = midBase.spineX - midLayout.fanCenterX
        val nextRelX = midNext.spineX - midLayout.fanCenterX
        assertEquals("Outgoing and incoming spines must be symmetric around fanCenterX at midpoint", -baseRelX, nextRelX, 1e-4f)
        assertTrue("Spines must be separated by at least 0.20*leafW at midpoint", nextRelX - baseRelX >= midLayout.leafW * 0.20f)
        assertEquals("Midpoint spine depths must match", midBase.spineZ, midNext.spineZ, 1e-4f)
        assertEquals("Both turning panels must share identical elevation at midpoint", midBase.rightPanel.elevationDeg, midNext.leftPanel.elevationDeg, 0.05f)
        assertTrue(
            "Midpoint turning panels must be < 88° so both faces remain camera-visible (actual=${midBase.rightPanel.elevationDeg}°)",
            midBase.rightPanel.elevationDeg in 74f..86f
        )

        // Forward / reverse symmetry: pos = 3.25 and pos = 3.75 are exact mirror images
        val q1 = controller.computeSteppedFanLayout(3.25f)
        val q3 = controller.computeSteppedFanLayout(3.75f)
        assertEquals("Quarter-turn R[base](0.25) must mirror L[next](0.75)", q1.spreads[3].rightPanel.elevationDeg, q3.spreads[4].leftPanel.elevationDeg, 0.05f)
        assertEquals("Quarter-turn L[next](0.25) must mirror R[base](0.75)", q1.spreads[4].leftPanel.elevationDeg, q3.spreads[3].rightPanel.elevationDeg, 0.05f)
        assertEquals(
            "Quarter-turn mountain ridge X must mirror across fanCenterX",
            -(q1.mountainRidgeX - q1.fanCenterX),
            q3.mountainRidgeX - q3.fanCenterX,
            1e-3f
        )
        assertEquals("Quarter-turn mountain ridge Z must match", q1.mountainRidgeZ, q3.mountainRidgeZ, 1e-3f)

        // Integer-boundary continuity: crossing pos = 2.999 -> 3.000 -> 3.001 must have zero jumps
        val before = controller.computeSteppedFanLayout(2.999f)
        val exact = controller.computeSteppedFanLayout(3.000f)
        val after = controller.computeSteppedFanLayout(3.001f)
        for (i in 0 until 10) {
            assertEquals("Spread $i spineX continuous before->exact", before.spreads[i].spineX, exact.spreads[i].spineX, 0.015f)
            assertEquals("Spread $i spineX continuous exact->after", exact.spreads[i].spineX, after.spreads[i].spineX, 0.015f)
            assertEquals("Spread $i spineZ continuous before->exact", before.spreads[i].spineZ, exact.spreads[i].spineZ, 0.015f)
            assertEquals("Spread $i spineZ continuous exact->after", exact.spreads[i].spineZ, after.spreads[i].spineZ, 0.015f)
        }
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

        // Verify unhurried open/close durations (no abrupt flash) and no mode flicker
        assertTrue(
            "Book open duration should be unhurried in 850ms..1150ms",
            Unified3DSceneController.BOOK_OPEN_DURATION_SEC in 0.85f..1.15f
        )
        assertTrue(
            "Book close duration should be coordinated in 750ms..1000ms",
            Unified3DSceneController.BOOK_CLOSE_DURATION_SEC in 0.75f..1.00f
        )

        controller.openJournal("j-0", preferGrid = true)
        var prevOpen = controller.bookOpenSpring.value
        var elapsedSec = 0f
        var settledAtSec = -1f
        val dt = 1f / 60f
        repeat(90) {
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
        assertTrue("Book open should be unhurried (>= 850ms, actual=$settledAtSec)", settledAtSec >= 0.85f)
        assertTrue("Book open should settle within 1150ms (actual=$settledAtSec)", settledAtSec <= 1.15f)
        assertEquals(1f, controller.bookOpenSpring.value, 1e-4f)

        // Verify symmetric unhurried close back to Shelf
        controller.backToShelf()
        var prevClose = controller.bookOpenSpring.value
        var closeElapsed = 0f
        var closeSettledAt = -1f
        repeat(90) {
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

    @Test
    fun `page turn shifts turned and unturned wings synchronously with strictly monotonic unobstructed tipX edges`() {
        val controller = createController()
        val pages12 = samplePages("j-0", 12)
        controller.updateData(
            newJournals = sampleJournals(3),
            newPages = pages12,
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 12)
        )
        controller.openJournal("j-0", preferGrid = false)
        settlePhysics(controller)

        val fracs = listOf(0.0f, 0.15f, 0.30f, 0.50f, 0.70f, 0.85f, 1.0f)
        val viewports = listOf(
            Triple("Landscape", 2400, 1080),
            Triple("Portrait", 1080, 1920)
        )

        for ((label, vw, vh) in viewports) {
            controller.setViewport(vw, vh)
            val minExposedRatio = if (vw > vh) 0.12f else 0.10f
            val minProjExposedRatio = if (vw > vh) 0.055f else 0.075f
            val camZ = controller.baseCameraZ

            // Turn from spread 5 -> spread 6 (ample visible wings on both left and right sides)
            val baseSpreadIdx = 5
            val prevLeftRelTipX = HashMap<Int, Float>()
            val prevRightRelTipX = HashMap<Int, Float>()

            for (frac in fracs) {
                val pos = baseSpreadIdx.toFloat() + frac
                val layout = controller.computeSteppedFanLayout(pos)
                val leafW = layout.leafW
                val centerX = layout.fanCenterX

                // 1. All visible left wings (spread 0..baseSpreadIdx) must have strictly increasing tipX
                //    AND strictly increasing perspective-projected screen X with a clear exposed strip.
                val leftStart = maxOf(0, baseSpreadIdx - 5)
                var prevLeftTip = Float.NEGATIVE_INFINITY
                var prevLeftProjTip = Float.NEGATIVE_INFINITY
                for (i in leftStart..baseSpreadIdx) {
                    val panel = layout.spreads[i].leftPanel
                    assertTrue("$label frac=$frac: L[$i] must be visible", panel.visible)
                    val projTipX = panel.tipX * (camZ / (camZ - panel.tipZ))
                    if (prevLeftTip.isFinite()) {
                        val gapRatio = (panel.tipX - prevLeftTip) / leafW
                        assertTrue(
                            "$label frac=$frac: L[$i].tipX (${panel.tipX}) must stay strictly right of L[${i - 1}].tipX ($prevLeftTip) with clear exposed strip (gapRatio=$gapRatio)",
                            gapRatio >= minExposedRatio
                        )
                        val projGapRatio = (projTipX - prevLeftProjTip) / leafW
                        assertTrue(
                            "$label frac=$frac: L[$i] projected screen X ($projTipX) must stay strictly right of L[${i - 1}] ($prevLeftProjTip) with clear visible edge (projGapRatio=$projGapRatio)",
                            projGapRatio >= minProjExposedRatio
                        )
                    }
                    prevLeftTip = panel.tipX
                    prevLeftProjTip = projTipX

                    // Each left page's relative edge (tipX - fanCenterX) must glide monotonically leftward without overshoot/rebound
                    val relTip = panel.tipX - centerX
                    val prevRel = prevLeftRelTipX[i]
                    if (prevRel != null) {
                        assertTrue(
                            "$label frac=$frac: L[$i] must shift monotonically leftward (prev=$prevRel, cur=$relTip)",
                            relTip <= prevRel + 1e-4f
                        )
                    }
                    prevLeftRelTipX[i] = relTip
                }

                // Incoming turning left panel L[baseSpreadIdx + 1] (when visible) must stay strictly right of L[baseSpreadIdx]
                val incomingLeft = layout.spreads[baseSpreadIdx + 1].leftPanel
                if (incomingLeft.visible) {
                    val incomingGapRatio = (incomingLeft.tipX - prevLeftTip) / leafW
                    assertTrue(
                        "$label frac=$frac: incoming L[${baseSpreadIdx + 1}] must stay strictly right of outgoing L[$baseSpreadIdx] (gapRatio=$incomingGapRatio)",
                        incomingGapRatio >= minExposedRatio
                    )
                }

                // 2. All visible right wings (from outermost right wing inward to baseSpreadIdx + 1)
                //    must have strictly decreasing tipX AND strictly decreasing perspective-projected screen X.
                val rightEnd = minOf(pages12.lastIndex, baseSpreadIdx + 6)
                var prevOuterRightTip = Float.POSITIVE_INFINITY
                var prevOuterRightProjTip = Float.POSITIVE_INFINITY
                for (i in rightEnd downTo (baseSpreadIdx + 1)) {
                    val panel = layout.spreads[i].rightPanel
                    assertTrue("$label frac=$frac: R[$i] must be visible", panel.visible)
                    val projTipX = panel.tipX * (camZ / (camZ - panel.tipZ))
                    if (prevOuterRightTip.isFinite()) {
                        val gapRatio = (prevOuterRightTip - panel.tipX) / leafW
                        assertTrue(
                            "$label frac=$frac: R[$i].tipX (${panel.tipX}) must stay strictly left of outer R[${i + 1}].tipX ($prevOuterRightTip) with clear exposed strip (gapRatio=$gapRatio)",
                            gapRatio >= minExposedRatio
                        )
                        val projGapRatio = (prevOuterRightProjTip - projTipX) / leafW
                        assertTrue(
                            "$label frac=$frac: R[$i] projected screen X ($projTipX) must stay strictly left of outer R[${i + 1}] ($prevOuterRightProjTip) with clear visible edge (projGapRatio=$projGapRatio)",
                            projGapRatio >= minProjExposedRatio
                        )
                    }
                    prevOuterRightTip = panel.tipX
                    prevOuterRightProjTip = projTipX

                    // Each right page's relative edge (tipX - fanCenterX) must glide monotonically leftward
                    val relTip = panel.tipX - centerX
                    val prevRel = prevRightRelTipX[i]
                    if (prevRel != null) {
                        assertTrue(
                            "$label frac=$frac: R[$i] must shift monotonically leftward (prev=$prevRel, cur=$relTip)",
                            relTip <= prevRel + 1e-4f
                        )
                    }
                    prevRightRelTipX[i] = relTip
                }

                // Outgoing turning right panel R[baseSpreadIdx] (when visible) must stay strictly left of R[baseSpreadIdx + 1]
                val outgoingRight = layout.spreads[baseSpreadIdx].rightPanel
                if (outgoingRight.visible) {
                    val outgoingGapRatio = (prevOuterRightTip - outgoingRight.tipX) / leafW
                    assertTrue(
                        "$label frac=$frac: outgoing R[$baseSpreadIdx] must stay strictly left of R[${baseSpreadIdx + 1}] (gapRatio=$outgoingGapRatio)",
                        outgoingGapRatio >= minExposedRatio
                    )
                }
            }
        }
    }

    @Test
    fun `page 3 and subsequent spreads preserve balanced non-squeezed d1 vs d2 screen edge spacing`() {
        val controller = createController()
        val pages14 = samplePages("j-0", 14)
        controller.updateData(
            newJournals = sampleJournals(3),
            newPages = pages14,
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 14)
        )
        controller.openJournal("j-0", preferGrid = false)
        settlePhysics(controller)

        val viewports = listOf(
            Triple("4:3 Tablet", 2880, 2160),
            Triple("Landscape Phone", 2400, 1080),
            Triple("Portrait Phone", 1080, 1920)
        )

        for ((label, vw, vh) in viewports) {
            controller.setViewport(vw, vh)
            val camZ = controller.baseCameraZ
            for (pageIdx in listOf(2, 3, 4, 5)) {
                val layout = controller.computeSteppedFanLayout(pageIdx.toFloat())
                val leafW = layout.leafW
                fun projX(panel: Unified3DSceneController.AccordionPanelPose): Float =
                    panel.tipX * (camZ / (camZ - panel.tipZ))

                val p0L = projX(layout.spreads[pageIdx].leftPanel)
                val p1L = projX(layout.spreads[pageIdx - 1].leftPanel)
                val p2L = projX(layout.spreads[pageIdx - 2].leftPanel)
                val d1GapL = (p0L - p1L) / leafW
                val d2GapL = (p1L - p2L) / leafW
                assertTrue(
                    "$label page ${pageIdx + 1}: left d1/d2 screen ratio (${d1GapL / d2GapL}) must not be severely squeezed (expected >= 0.78)",
                    d1GapL >= d2GapL * 0.78f
                )

                val p0R = projX(layout.spreads[pageIdx].rightPanel)
                val p1R = projX(layout.spreads[pageIdx + 1].rightPanel)
                val p2R = projX(layout.spreads[pageIdx + 2].rightPanel)
                val d1GapR = (p1R - p0R) / leafW
                val d2GapR = (p2R - p1R) / leafW
                assertTrue(
                    "$label page ${pageIdx + 1}: right d1/d2 screen ratio (${d1GapR / d2GapR}) must stay generous (expected >= 0.85)",
                    d1GapR >= d2GapR * 0.85f
                )
            }
        }
    }

    @Test
    fun `cover-to-fan direct accordion unfold converges continuously to exact steady-state fan spread`() {
        val controller = createController()
        val pages8 = samplePages("j-0", 8)
        controller.updateData(
            newJournals = sampleJournals(3),
            newPages = pages8,
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 8)
        )
        controller.setViewport(2400, 1080)
        controller.openJournal("j-0", preferGrid = false)
        settlePhysics(controller)

        // Verify monotonic unfold progression from openP = BOOK_OPEN_UNFOLD_START -> 1.0
        var prevUnfold = -1f
        for (step in 0..20) {
            val openP = Unified3DSceneController.BOOK_OPEN_UNFOLD_START +
                (1f - Unified3DSceneController.BOOK_OPEN_UNFOLD_START) * (step / 20f)
            val unfold = controller.computeBookOpenUnfoldProgress(openP)
            assertTrue("unfoldProgress must increase monotonically", unfold >= prevUnfold - 1e-5f)
            prevUnfold = unfold
        }
        assertEquals(0f, controller.computeBookOpenUnfoldProgress(Unified3DSceneController.BOOK_OPEN_UNFOLD_START), 1e-4f)
        assertEquals(1f, controller.computeBookOpenUnfoldProgress(1f), 1e-4f)

        // At unfold == 1.0, layout must be bit-for-bit identical to default steady-state FAN_SPREAD
        val endUnfoldLayout = controller.computeSteppedFanLayout(0f, unfoldProgress = 1f)
        val steadyLayout = controller.computeSteppedFanLayout(0f)
        assertEquals(steadyLayout.fanCenterX, endUnfoldLayout.fanCenterX, 1e-5f)
        assertEquals(steadyLayout.spreads.size, endUnfoldLayout.spreads.size)
        for (i in steadyLayout.spreads.indices) {
            assertEquals("Spread $i spineX must match steady state", steadyLayout.spreads[i].spineX, endUnfoldLayout.spreads[i].spineX, 1e-5f)
            assertEquals("Spread $i spineZ must match steady state", steadyLayout.spreads[i].spineZ, endUnfoldLayout.spreads[i].spineZ, 1e-5f)
            assertEquals("Spread $i right elev must match steady state", steadyLayout.spreads[i].rightPanel.elevationDeg, endUnfoldLayout.spreads[i].rightPanel.elevationDeg, 1e-4f)
            assertEquals("Spread $i left elev must match steady state", steadyLayout.spreads[i].leftPanel.elevationDeg, endUnfoldLayout.spreads[i].leftPanel.elevationDeg, 1e-4f)
        }
    }

    @Test
    fun `returnFromCanvas syncs activeJournalId fanPageSpring and skips openJournal after direct shelf entry`() {
        val controller = createController()
        val pagesJ1 = samplePages("j-1", 5)

        // Start on Shelf (simulating direct entry into Canvas for journal j-1 page 2 via onOpenPageDirect)
        assertEquals(SceneMode.SHELF, controller.mode)

        // User flips to page 3 (index 2) inside CanvasScreen, then taps close
        controller.returnFromCanvas(journalId = "j-1", pageId = "j-1-p-2")

        // MainActivity's LaunchedEffect(tier) must skip openJournal so canvasZoomSpring is NOT snapped to 0f!
        assertTrue(
            "shouldSkipOpenJournalForPages must be true after returnFromCanvas",
            controller.shouldSkipOpenJournalForPages("j-1")
        )
        assertEquals("j-1", controller.activeJournalId)
        assertEquals(SceneMode.FAN_SPREAD, controller.mode)
        assertEquals(1f, controller.bookOpenSpring.value, 1e-4f)
        assertEquals("canvasZoomSpring must start at 1f for smooth zoom-out", 1f, controller.canvasZoomSpring.value, 1e-4f)
        assertEquals("canvasZoomSpring target must be 0f", 0f, controller.canvasZoomSpring.target, 1e-4f)

        // When j-1's pages arrive via updateData, pendingReturnPageId snaps fanPageSpring directly to page 3 (index 2)
        controller.updateData(
            newJournals = sampleJournals(3),
            newPages = pagesJ1,
            currentJournalId = "j-1",
            pageCounts = mapOf("j-0" to 4, "j-1" to 5, "j-2" to 1)
        )
        assertEquals("fanPageSpring must align to page 3 (index 2)", 2f, controller.fanPageSpring.value, 1e-4f)

        // Flipping pages inside Canvas via syncFanPageToPageId immediately updates fanPageSpring
        controller.syncFanPageToPageId("j-1-p-4")
        assertEquals("fanPageSpring must sync to page 5 (index 4)", 4f, controller.fanPageSpring.value, 1e-4f)

        // Stepping physics smoothly animates canvasZoomSpring from 1f -> 0f
        controller.stepPhysics(1f / 60f)
        assertTrue("canvasZoomSpring should animate smoothly downward", controller.canvasZoomSpring.value < 1f && controller.canvasZoomSpring.value > 0f)
        settlePhysics(controller)
        assertEquals(0f, controller.canvasZoomSpring.value, 1e-3f)
    }

    @Test
    fun `fan spread geometry strictly matches 4 to 3 texture aspect across portrait and landscape`() {
        val controller = createController()

        // Landscape 20:9 phone
        controller.setViewport(2400, 1080)
        val landscapeMetrics = controller.computeFanSpreadMetrics()
        assertEquals("Landscape Fan Spread aspect must match 4:3 texture 1:1", 4f / 3f, landscapeMetrics.spreadW / landscapeMetrics.spreadH, 1e-3f)

        // Portrait 9:20 phone
        controller.setViewport(1080, 2400)
        val portraitMetrics = controller.computeFanSpreadMetrics()
        assertEquals("Portrait Fan Spread aspect must match 4:3 texture 1:1", 4f / 3f, portraitMetrics.spreadW / portraitMetrics.spreadH, 1e-3f)

        // Tablet 4:3
        controller.setViewport(2048, 1536)
        val tabletMetrics = controller.computeFanSpreadMetrics()
        assertEquals("Tablet Fan Spread aspect must match 4:3 texture 1:1", 4f / 3f, tabletMetrics.spreadW / tabletMetrics.spreadH, 1e-3f)
    }

    @Test
    fun `book open unfold starts from graceful open V-angle with tucked non-intersecting wings`() {
        val controller = createController()
        controller.updateData(
            newJournals = sampleJournals(3),
            newPages = samplePages("j-0", 6),
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 6, "j-1" to 2, "j-2" to 1)
        )
        controller.setViewport(2400, 1080)
        controller.openJournal("j-0", preferGrid = false)

        // Unfold starts cleanly at BOOK_OPEN_UNFOLD_START (0.50) after hardcover swings open
        assertEquals(0f, controller.computeBookOpenUnfoldProgress(Unified3DSceneController.BOOK_OPEN_UNFOLD_START), 1e-4f)
        assertEquals(1f, controller.computeBookOpenUnfoldProgress(1f), 1e-4f)

        // At unfold = 0, active spread starts at gentle V-angle (~26°), NOT crushed 86° edge-on!
        val startLayout = controller.computeSteppedFanLayout(fanPos = 0f, unfoldProgress = 0f)
        val activeLeftElev = startLayout.spreads[0].leftPanel.elevationDeg
        val activeRightElev = startLayout.spreads[0].rightPanel.elevationDeg
        assertTrue("Active spread must start from graceful V-angle <= 32° (actual=$activeLeftElev)", activeLeftElev in 18f..32f)
        assertEquals(activeLeftElev, activeRightElev, 1e-3f)

        // Wings at unfold = 0 must sit strictly behind spread 0 in -Z so they never clip through the active spread
        val activeSpineZ = startLayout.spreads[0].spineZ
        for (i in 1 until startLayout.spreads.size) {
            assertTrue(
                "Wing spread $i spineZ (${startLayout.spreads[i].spineZ}) must tuck behind spread 0 ($activeSpineZ)",
                startLayout.spreads[i].spineZ < activeSpineZ - 0.02f
            )
        }
    }

    @Test
    fun `fan drag start has zero jump and C1 velocity-preserving flip is strictly monotonic with zero overshoot`() {
        val controller = createController()
        controller.updateData(
            newJournals = sampleJournals(3),
            newPages = samplePages("j-0", 6),
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 6, "j-1" to 2, "j-2" to 1)
        )
        controller.setViewport(2400, 1080)
        controller.openJournal("j-0", preferGrid = false)
        settlePhysics(controller)
        assertEquals(0f, controller.fanPageSpring.value, 1e-4f)

        // Start dragging at x = 1400 -> first move at x = 1400 must produce ZERO jump
        controller.onDragStart(1400f, 540f)
        controller.onDragMove(1400f, 540f, 0f, 0f)
        val (_, snap0) = controller.stepPhysicsAndCaptureSnapshot(1f / 60f)
        assertEquals("Drag start must have zero initial jump", 0f, snap0.fanPage, 1e-4f)

        // Drag leftward smoothly toward page 1 and verify strictly monotonic VSYNC-paced progress
        var prevFan = snap0.fanPage
        for (step in 1..10) {
            val curX = 1400f - step * 32f
            controller.onDragMove(curX, 540f, -32f, 0f)
            val (_, snap) = controller.stepPhysicsAndCaptureSnapshot(1f / 60f)
            assertTrue("VSYNC-paced fan drag must advance monotonically without jitter", snap.fanPage >= prevFan - 1e-5f)
            prevFan = snap.fanPage
        }
        assertTrue("Fan drag should advance meaningfully past 0.25", prevFan > 0.25f)

        // Release with leftward flick velocity -> C1 Hermite handoff must finish monotonically to page 1 with ZERO overshoot
        controller.onDragEnd(velXPxPerSec = -2200f, velYPxPerSec = 0f)
        var prevFlip = controller.fanPageSpring.value
        repeat(60) {
            val (_, snap) = controller.stepPhysicsAndCaptureSnapshot(1f / 60f)
            assertTrue("Flip handoff must be strictly monotonic (prev=$prevFlip, cur=${snap.fanPage})", snap.fanPage >= prevFlip - 1e-5f)
            assertTrue("Flip handoff must never overshoot target page 1 (cur=${snap.fanPage})", snap.fanPage <= 1.0001f)
            prevFlip = snap.fanPage
        }
        assertEquals(1f, controller.fanPageSpring.value, 1e-4f)
    }

    @Test
    fun `shelf and pages safe area ratios are independent and never cause mid-open layout jump`() {
        val controller = createController()
        controller.setViewport(2400, 1080)

        controller.setShelfSafeAreaRatios(topRatio = 0.20f, bottomRatio = 0.24f)
        controller.setPagesSafeAreaRatios(topRatio = 0.11f, bottomRatio = 0.14f)

        val shelfBefore = controller.computeShelfSlot(0)
        val fanBefore = controller.computeFanSpreadMetrics()

        // Updating Shelf safe area must NOT jump Fan Spread metrics
        controller.setShelfSafeAreaRatios(topRatio = 0.26f, bottomRatio = 0.28f)
        val fanAfterShelfChange = controller.computeFanSpreadMetrics()
        assertEquals(fanBefore.spreadW, fanAfterShelfChange.spreadW, 1e-5f)
        assertEquals(fanBefore.spreadH, fanAfterShelfChange.spreadH, 1e-5f)
        assertEquals(fanBefore.centerY, fanAfterShelfChange.centerY, 1e-5f)

        // Updating Pages safe area must NOT jump Shelf book metrics
        controller.setShelfSafeAreaRatios(topRatio = 0.20f, bottomRatio = 0.24f)
        controller.setPagesSafeAreaRatios(topRatio = 0.18f, bottomRatio = 0.20f)
        val shelfAfterPagesChange = controller.computeShelfSlot(0)
        assertEquals(shelfBefore.width, shelfAfterPagesChange.width, 1e-5f)
        assertEquals(shelfBefore.height, shelfAfterPagesChange.height, 1e-5f)
        assertEquals(shelfBefore.bottomY, shelfAfterPagesChange.bottomY, 1e-5f)
    }

    @Test
    fun `cancelling pinch during mid-flip in fan spread settles fanPageSpring smoothly to nearest integer page`() {
        val controller = createController()
        controller.openJournal("j-0", preferGrid = false)
        settlePhysics(controller)
        assertEquals(SceneMode.FAN_SPREAD, controller.mode)

        // Case 1: User drags halfway from page 0 toward page 1 (past 0.5 -> nearest is 1),
        // then starts a 2-finger pinch that does not exceed threshold and cancels.
        controller.onDragStart(700f, 960f)
        controller.onDragMove(curScreenX = 360f, curScreenY = 960f, dxPx = -340f, dyPx = 0f)
        repeat(6) { controller.stepPhysics(1f / 60f) }
        val midPos = controller.fanPageSpring.value
        assertTrue("Should be mid-flip between pages (actual=$midPos)", midPos > 0.15f && midPos < 2.85f)
        val expectedNearest = kotlin.math.round(midPos).coerceIn(0f, 3f)

        controller.onPinchBegin(540f, 960f)
        controller.onPinchScale(0.95f) // Below 0.38 grid threshold
        controller.onPinchEnd()

        assertEquals("Mode should remain FAN_SPREAD after cancelled pinch", SceneMode.FAN_SPREAD, controller.mode)
        assertEquals(
            "fanPageSpring target should settle to nearest integer page",
            expectedNearest,
            controller.fanPageSpring.target,
            1e-4f
        )

        settlePhysics(controller)
        assertEquals(
            "fanPageSpring value should converge cleanly to nearest integer page",
            expectedNearest,
            controller.fanPageSpring.value,
            1e-3f
        )

        // Case 2: Interrupting an in-progress ballistic accordion flip with a cancelled pinch also settles to integer page
        controller.scrollToFanPage(3)
        repeat(8) { controller.stepPhysics(1f / 60f) }
        val midBallistic = controller.fanPageSpring.value
        val expectedBallisticNearest = kotlin.math.round(midBallistic).coerceIn(0f, 3f)

        controller.onPinchBegin(540f, 960f)
        controller.onPinchScale(1.05f) // Below 0.34 canvas zoom threshold
        controller.onPinchEnd()
        settlePhysics(controller)

        assertEquals(SceneMode.FAN_SPREAD, controller.mode)
        assertEquals(
            "fanPageSpring must settle to nearest integer after interrupting ballistic flip",
            expectedBallisticNearest,
            controller.fanPageSpring.value,
            1e-3f
        )
    }

    @Test
    fun `grid drag applies bounded overscroll damping at top and bottom edges and rebounds on release`() {
        val controller = createController()
        val manyPages = samplePages("j-0", 14)
        controller.updateData(
            newJournals = sampleJournals(3),
            newPages = manyPages,
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 14)
        )
        controller.openJournal("j-0", preferGrid = true)
        settlePhysics(controller)

        val (_, visH) = controller.visibleWorldSizeAtZ0()
        val maxScroll = controller.computeMaxGridScroll()
        val maxOverscroll = (visH * Unified3DSceneController.GRID_OVERSCROLL_LIMIT_RATIO).coerceAtLeast(0.25f)
        assertTrue("14-page grid must have positive maxScroll", maxScroll > 0f)

        // Drag aggressively past top edge (dyPx > 0 pulls scroll negative)
        controller.onDragStart(540f, 400f)
        repeat(20) {
            controller.onDragMove(540f, 1600f, dxPx = 0f, dyPx = 400f)
        }
        val topOverscrolled = controller.gridScrollSpring.value
        assertTrue("Top drag should allow subtle negative overscroll (actual=$topOverscrolled)", topOverscrolled < 0f)
        assertTrue(
            "Top overscroll ($topOverscrolled) must stay bounded within -maxOverscroll (${-maxOverscroll})",
            topOverscrolled >= -maxOverscroll - 1e-4f
        )

        // Release -> elastically rebounds back to 0f
        controller.onDragEnd(0f, 0f)
        settlePhysics(controller)
        assertEquals("Top overscroll must rebound to 0f", 0f, controller.gridScrollSpring.value, 1e-3f)

        // Drag aggressively past bottom edge (dyPx < 0 pushes scroll past maxScroll)
        controller.gridScrollSpring.snapTo(maxScroll)
        controller.onDragStart(540f, 1600f)
        repeat(20) {
            controller.onDragMove(540f, 200f, dxPx = 0f, dyPx = -400f)
        }
        val bottomOverscrolled = controller.gridScrollSpring.value
        assertTrue(
            "Bottom drag should allow subtle positive overscroll past maxScroll=$maxScroll (actual=$bottomOverscrolled)",
            bottomOverscrolled > maxScroll
        )
        assertTrue(
            "Bottom overscroll ($bottomOverscrolled) must stay bounded within maxScroll+maxOverscroll (${maxScroll + maxOverscroll})",
            bottomOverscrolled <= maxScroll + maxOverscroll + 1e-4f
        )

        // Release -> elastically rebounds back to maxScroll
        controller.onDragEnd(0f, 0f)
        settlePhysics(controller)
        assertEquals("Bottom overscroll must rebound to maxScroll", maxScroll, controller.gridScrollSpring.value, 1e-3f)
    }

    @Test
    fun `grid max scroll adapts dynamically to safe area ratios in portrait and landscape without clipping last row`() {
        val controller = createController()
        val manyPages = samplePages("j-0", 16)
        controller.updateData(
            newJournals = sampleJournals(3),
            newPages = manyPages,
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 16)
        )
        controller.openJournal("j-0", preferGrid = true)
        settlePhysics(controller)

        val configs = listOf(
            Triple(1080, 1920, 0.14f to 0.14f),
            Triple(1080, 1920, 0.20f to 0.24f),
            Triple(2400, 1080, 0.12f to 0.18f),
            Triple(2400, 1080, 0.16f to 0.26f)
        )
        for ((vw, vh, ratios) in configs) {
            controller.setViewport(vw, vh)
            controller.setSafeAreaRatios(topRatio = ratios.first, bottomRatio = ratios.second)
            val maxScroll = controller.computeMaxGridScroll()
            assertTrue("16-page grid (${vw}x${vh}) must be scrollable", maxScroll > 0f)

            controller.gridScrollSpring.snapTo(maxScroll)
            val lastCard = controller.computeGridCardSlot(manyPages.lastIndex)
            val (_, visH) = controller.visibleWorldSizeAtZ0()
            val dockTopY = visH * (-0.5f + controller.safeBottomRatio)
            val lastCardBottomY = lastCard.cy - lastCard.h * 0.5f
            assertTrue(
                "Last row bottom ($lastCardBottomY) must sit above dock ($dockTopY) for ${vw}x${vh} ratios=$ratios",
                lastCardBottomY > dockTopY
            )
        }

        // Empty journal pages should yield 0 max scroll
        controller.updateData(
            newJournals = sampleJournals(3),
            newPages = emptyList(),
            currentJournalId = "j-0"
        )
        assertEquals(0f, controller.computeMaxGridScroll(), 1e-4f)
    }

    @Test
    fun `direct book-open handoff keeps shelf opaque with depth clear and zero left-panel jump near openP 1`() {
        val controller = createController()
        controller.updateData(
            newJournals = sampleJournals(3),
            newPages = samplePages("j-0", 8),
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 8)
        )
        controller.setViewport(1080, 2400)

        // Before handoff start: only shelf book draws, no depth clear
        val pre = Paper3DTextureView.computeDirectOpenHandoffState(0.40f)
        assertTrue(pre.drawShelfBooks)
        assertFalse(pre.drawFanBook)
        assertFalse(pre.clearDepthBeforeFan)
        assertEquals(0f, pre.fanAlpha, 1e-4f)

        // During overlap window [BOOK_OPEN_UNFOLD_START, BOOK_OPEN_HANDOFF_END):
        // shelf stays opaque underneath, depth is cleared before Fan draws on top, and Fan shadow/wings stay hidden
        val midOpenP = (Unified3DSceneController.BOOK_OPEN_UNFOLD_START + Unified3DSceneController.BOOK_OPEN_HANDOFF_END) * 0.5f
        val mid = Paper3DTextureView.computeDirectOpenHandoffState(midOpenP)
        assertTrue(mid.drawShelfBooks)
        assertTrue(mid.drawFanBook)
        assertTrue("Depth must be cleared between opaque shelf and fading Fan to prevent left-half occlusion", mid.clearDepthBeforeFan)
        assertFalse("Fan shadow must not draw on top of shelf during cross-dissolve", mid.drawFanShadow)
        assertTrue("fanAlpha should cross-dissolve smoothly in (0, 1)", mid.fanAlpha in 0.1f..0.9f)

        // After BOOK_OPEN_HANDOFF_END through 1.0: shelf is gone, Fan is 100% opaque, wings & shadow emerge cleanly
        val post = Paper3DTextureView.computeDirectOpenHandoffState(0.75f)
        assertFalse(post.drawShelfBooks)
        assertTrue(post.drawFanBook)
        assertFalse(post.clearDepthBeforeFan)
        assertEquals(1f, post.fanAlpha, 1e-4f)
        assertEquals(1f, post.wingAlpha, 1e-4f)
        assertTrue(post.drawFanShadow)

        // Near openP -> 1.0: left active panel must stay 100% continuous into steady-state FAN_SPREAD
        val nearEnd = controller.computeSteppedFanLayout(
            fanPos = 0f,
            unfoldProgress = controller.computeBookOpenUnfoldProgress(0.995f)
        )
        val settled = controller.computeSteppedFanLayout(
            fanPos = 0f,
            unfoldProgress = controller.computeBookOpenUnfoldProgress(1.0f)
        )
        val nearLeft = nearEnd.spreads[0].leftPanel
        val settledLeft = settled.spreads[0].leftPanel
        assertTrue(nearLeft.visible && settledLeft.visible)
        assertEquals("Left panel hingeX must be continuous at openP -> 1", settledLeft.hingeX, nearLeft.hingeX, 0.01f)
        assertEquals("Left panel tipX must be continuous at openP -> 1", settledLeft.tipX, nearLeft.tipX, 0.01f)
        assertEquals("Left panel elevation must be continuous at openP -> 1", settledLeft.elevationDeg, nearLeft.elevationDeg, 0.25f)
    }

    @Test
    fun `grid to fan morph preserves identical world-space circular corner radii and smooth inner-edge rounding`() {
        val spreadH = 3.0f
        val spreadW = spreadH * (4f / 3f)
        val leafW = spreadW * 0.5f

        // 1. RoundedThickCardMesh half-card world corner radii must be strictly circular and equal UNIFIED_CARD_CORNER_RADIUS_Y * spreadH
        val thickCardWorldRx = Paper3DTextureView.FAN_HALF_CARD_CORNER_RADIUS_X * leafW
        val thickCardWorldRy = Paper3DTextureView.UNIFIED_CARD_CORNER_RADIUS_Y * spreadH
        assertEquals("Half-card mesh corners must be circular in world space", thickCardWorldRy, thickCardWorldRx, 1e-4f)

        // 2. Across gfEase = 0.25f (active spread handoff) and gfEase -> 0f (wing handoff to drawSteppedFanBook),
        //    morphing SDF world corner radii must match RoundedThickCardMesh with zero jump
        val activeAbove = Paper3DTextureView.computeMorphCornerMetrics(0.26f, 1.0f, spreadW, spreadH)
        val activeBelow = Paper3DTextureView.computeMorphCornerMetrics(0.24f, 1.0f, spreadW, spreadH)
        assertEquals(thickCardWorldRx, activeAbove.worldRadiusX, 1e-4f)
        assertEquals(thickCardWorldRy, activeAbove.worldRadiusY, 1e-4f)
        assertEquals(activeAbove.worldRadiusX, activeBelow.worldRadiusX, 1e-5f)
        assertEquals(activeAbove.worldRadiusY, activeBelow.worldRadiusY, 1e-5f)

        val wingAtHandoff = Paper3DTextureView.computeMorphCornerMetrics(0.008f, 2.0f, leafW, spreadH)
        assertEquals(thickCardWorldRx, wingAtHandoff.worldRadiusX, 1e-4f)
        assertEquals(thickCardWorldRy, wingAtHandoff.worldRadiusY, 1e-4f)
        assertEquals("Left wing inner edge must reach straight spine (2.0) smoothly at handoff", 2.0f, wingAtHandoff.leftRoundFactor, 1e-3f)

        // 3. Inner edge rounding factor for wings must vary continuously across gfEase in [0, 1] (no step jump at 0.25)
        var prevLeft = 2.0f
        var prevRight = 0.0f
        for (step in 0..40) {
            val gf = step / 40f
            val leftM = Paper3DTextureView.computeMorphCornerMetrics(gf, 2.0f, leafW, spreadH)
            val rightM = Paper3DTextureView.computeMorphCornerMetrics(gf, 0.0f, leafW, spreadH)
            assertTrue("Left wing leftRoundFactor must decrease smoothly from 2 -> 1", leftM.leftRoundFactor <= prevLeft + 1e-5f)
            assertTrue("Left wing step delta must stay smooth (no jump)", abs(leftM.leftRoundFactor - prevLeft) < 0.12f)
            assertTrue("Right wing leftRoundFactor must increase smoothly from 0 -> 1", rightM.leftRoundFactor >= prevRight - 1e-5f)
            assertTrue("Right wing step delta must stay smooth (no jump)", abs(rightM.leftRoundFactor - prevRight) < 0.12f)
            prevLeft = leftM.leftRoundFactor
            prevRight = rightM.leftRoundFactor
        }
        assertEquals(1.0f, prevLeft, 1e-4f)
        assertEquals(1.0f, prevRight, 1e-4f)
    }

    @Test
    fun `shelf unfocused books recline on desk and focused book stands upright smoothly during scroll`() {
        val controller = createController()
        controller.scrollToJournalIndex(1)
        settlePhysics(controller)

        val left = controller.computeShelfSlot(0)
        val center = controller.computeShelfSlot(1)
        val right = controller.computeShelfSlot(2)

        // Unfocused books must visibly recline backward (pitchXDeg <= -28°), while focused book stands upright (0°)
        assertTrue(
            "Left unfocused book should recline back on desk (actual=${left.pitchXDeg}°)",
            left.pitchXDeg <= -28f
        )
        assertTrue(
            "Right unfocused book should recline back on desk (actual=${right.pitchXDeg}°)",
            right.pitchXDeg <= -28f
        )
        assertEquals("Focused book must stand upright at 0° pitch", 0f, center.pitchXDeg, 0.05f)
        assertEquals("Focused book must face forward at 0° yaw", 0f, center.yawYDeg, 0.05f)

        // Unfocused books' projected bottom edges must rest along the same desk baseline,
        // while the focused standing book lifts slightly off the desk (+0.04f)
        fun projectedBottomY(slot: Unified3DSceneController.ShelfBookSlot): Float {
            val h = slot.height * slot.scale
            val rootY = slot.bottomY + h * 0.5f
            val cosP = kotlin.math.cos(Math.toRadians(slot.pitchXDeg.toDouble())).toFloat()
            return rootY - h * 0.5f * cosP
        }
        val leftBot = projectedBottomY(left)
        val rightBot = projectedBottomY(right)
        val centerBot = projectedBottomY(center)
        assertEquals("Unfocused left and right books must share the exact desk baseline", leftBot, rightBot, 1e-4f)
        assertTrue("Focused standing book should lift subtly above the desk baseline", centerBot > leftBot + 0.02f)

        // Scrolling smoothly from book 1 -> book 2 transitions book 1 from standing -> reclining
        // and book 2 from reclining -> standing monotonically
        var prevPitch1 = center.pitchXDeg
        var prevPitch2 = right.pitchXDeg
        for (step in 1..20) {
            val scrollVal = 1f + step / 20f
            controller.shelfScroll.snapTo(scrollVal)
            val s1 = controller.computeShelfSlot(1)
            val s2 = controller.computeShelfSlot(2)
            assertTrue("Book 1 should recline monotonically while leaving focus", s1.pitchXDeg <= prevPitch1 + 1e-4f)
            assertTrue("Book 2 should stand up monotonically while entering focus", s2.pitchXDeg >= prevPitch2 - 1e-4f)
            prevPitch1 = s1.pitchXDeg
            prevPitch2 = s2.pitchXDeg
        }
        assertEquals(Unified3DSceneController.SHELF_UNFOCUSED_PITCH_X_DEG, prevPitch1, 0.05f)
        assertEquals(Unified3DSceneController.SHELF_FOCUSED_PITCH_X_DEG, prevPitch2, 0.05f)
    }

    @Test
    fun `velocity-driven fan inertia maps low speed to single page and high speed to capped multi-page cascade with haptics`() {
        // Pure velocity mapping checks
        assertEquals(
            "Sub-threshold velocity snaps to nearest integer page",
            2,
            Unified3DSceneController.computeFanInertiaTargetPage(currentPos = 2.3f, pageVel = 0.2f, pageCount = 14)
        )
        assertEquals(
            "Moderate flick advances by 1 page",
            3,
            Unified3DSceneController.computeFanInertiaTargetPage(currentPos = 2.3f, pageVel = 2.0f, pageCount = 14)
        )
        val fastTarget = Unified3DSceneController.computeFanInertiaTargetPage(currentPos = 2.3f, pageVel = 7.0f, pageCount = 14)
        assertTrue("High-speed fling must advance multiple pages (actual=$fastTarget)", fastTarget >= 5)
        val extremeTarget = Unified3DSceneController.computeFanInertiaTargetPage(currentPos = 2.1f, pageVel = 40.0f, pageCount = 20)
        assertEquals(
            "Extreme fling must respect FAN_MAX_MULTI_PAGE_SPAN cap",
            2 + Unified3DSceneController.FAN_MAX_MULTI_PAGE_SPAN,
            extremeTarget
        )
        assertEquals(
            "Multi-page fling must clamp to legal upper page bound",
            13,
            Unified3DSceneController.computeFanInertiaTargetPage(currentPos = 11.2f, pageVel = 18.0f, pageCount = 14)
        )
        assertEquals(
            "Reverse multi-page fling must clamp to legal lower page bound",
            0,
            Unified3DSceneController.computeFanInertiaTargetPage(currentPos = 1.8f, pageVel = -18.0f, pageCount = 14)
        )

        // End-to-end controller multi-page inertia fling with per-page haptic ticks
        var haptics = 0
        val controller = createController(onHaptic = { haptics++ })
        val pages14 = samplePages("j-0", 14)
        controller.updateData(
            newJournals = sampleJournals(3),
            newPages = pages14,
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 14)
        )
        controller.setViewport(1080, 1920)
        controller.openJournal("j-0", preferGrid = false)
        settlePhysics(controller)
        haptics = 0

        controller.onDragStart(760f, 960f)
        controller.onDragMove(620f, 960f, -140f, 0f)
        controller.stepPhysics(1f / 60f)
        // High-speed leftward fling in portrait (~7+ pages/sec)
        controller.onDragEnd(velXPxPerSec = -4600f, velYPxPerSec = 0f)

        val targetPage = controller.fanPageSpring.target.toInt()
        assertTrue("High-speed fling should target >= 3 pages ahead (actual=$targetPage)", targetPage >= 3)
        assertTrue("Target page must stay within legal bounds", targetPage in 0..13)

        var prevPage = controller.fanPageSpring.value
        repeat(120) {
            val (_, snap) = controller.stepPhysicsAndCaptureSnapshot(1f / 60f)
            assertTrue("Multi-page cascade must progress monotonically (prev=$prevPage, cur=${snap.fanPage})", snap.fanPage >= prevPage - 1e-4f)
            assertTrue("Multi-page cascade must not overshoot target $targetPage (cur=${snap.fanPage})", snap.fanPage <= targetPage + 1e-3f)
            prevPage = snap.fanPage
        }
        assertEquals("Multi-page cascade must settle accurately on integer page", targetPage.toFloat(), controller.fanPageSpring.value, 1e-3f)
        assertTrue("Multi-page cascade must emit haptic ticks for crossed pages (ticks=$haptics, target=$targetPage)", haptics >= targetPage)
    }

    @Test
    fun `touching screen mid-fling brakes multi-page inertia immediately without jumping or coasting`() {
        val controller = createController()
        val pages14 = samplePages("j-0", 14)
        controller.updateData(
            newJournals = sampleJournals(3),
            newPages = pages14,
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 14)
        )
        controller.setViewport(1080, 1920)
        controller.openJournal("j-0", preferGrid = false)
        settlePhysics(controller)

        // Start a fast multi-page fling from page 0 -> page 4+
        controller.onDragStart(800f, 960f)
        controller.onDragMove(680f, 960f, -120f, 0f)
        controller.stepPhysics(1f / 60f)
        controller.onDragEnd(velXPxPerSec = -5200f, velYPxPerSec = 0f)
        assertTrue("Should target multiple pages ahead", controller.fanPageSpring.target >= 3f)

        // Advance a few frames until mid-flight
        repeat(12) { controller.stepPhysics(1f / 60f) }
        val midFlightPos = controller.fanPageSpring.value
        assertTrue("Should be mid-flight before reaching target", midFlightPos > 0.4f && midFlightPos < controller.fanPageSpring.target - 0.5f)

        // Press finger down -> immediate brake!
        val interrupted = controller.interruptActiveFanFlip()
        assertTrue("interruptActiveFanFlip must report true when stopping active fling", interrupted)
        assertEquals("Velocity must be zeroed immediately", 0f, controller.fanPageSpring.velocity, 1e-4f)

        // Stepping physics while held must NOT coast further
        repeat(10) { controller.stepPhysics(1f / 60f) }
        assertEquals("Page must not coast after touch-down brake", midFlightPos, controller.fanPageSpring.value, 1e-4f)

        // Settling without drag snaps cleanly to nearest integer page
        val expectedNearest = kotlin.math.round(midFlightPos).coerceIn(0f, 13f)
        controller.settleFanPageToNearest()
        settlePhysics(controller)
        assertEquals("Must settle cleanly to nearest integer page after brake", expectedNearest, controller.fanPageSpring.value, 1e-3f)
    }

    @Test
    fun `first page right-pull applies elastic damping exposes HUD progress and triggers close-to-shelf past threshold`() {
        var returnedCount = 0
        var latestHud = SceneHudSnapshot()
        val controller = Unified3DSceneController(
            onHudSnapshotChanged = { latestHud = it },
            onJournalOpened = {},
            onReturnedToShelf = { returnedCount++ },
            onCanvasAligned = { _, _ -> },
            onHapticTick = {},
            onRequestFrame = {}
        )
        controller.setViewport(1080, 1920)
        controller.updateData(
            newJournals = sampleJournals(3),
            newPages = samplePages("j-0", 6),
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 6)
        )
        controller.openJournal("j-0", preferGrid = false)
        settlePhysics(controller)

        // 1. Small right-pull below threshold -> bounded negative overscroll, HUD reports CLOSE_TO_SHELF, rebounds to 0 on release
        controller.onDragStart(200f, 960f)
        controller.onDragMove(340f, 960f, 140f, 0f)
        repeat(6) { controller.stepPhysics(1f / 60f) }
        assertTrue("First-page right-pull should allow negative damped overscroll", controller.fanPageSpring.value < -0.01f)
        assertTrue(
            "Overscroll must remain bounded within -FAN_BOUNDARY_MAX_OVERSCROLL",
            controller.fanPageSpring.value >= -Unified3DSceneController.FAN_BOUNDARY_MAX_OVERSCROLL - 1e-4f
        )
        assertEquals(FanBoundaryAction.CLOSE_TO_SHELF, latestHud.fanBoundaryAction)
        assertTrue("HUD pull progress should be in (0, 1)", latestHud.fanBoundaryPullProgress in 0.05f..0.99f)
        assertFalse("Threshold should not be reached on small pull", latestHud.fanBoundaryThresholdReached)

        controller.onDragEnd(0f, 0f)
        settlePhysics(controller)
        assertEquals("Sub-threshold pull must remain in FAN_SPREAD", SceneMode.FAN_SPREAD, controller.mode)
        assertEquals("Sub-threshold pull must rebound to page 0", 0f, controller.fanPageSpring.value, 1e-3f)
        assertEquals(0, returnedCount)

        // 2. Deep right-pull past threshold -> HUD reports reached, release triggers backToShelf()
        controller.onDragStart(100f, 960f)
        controller.onDragMove(980f, 960f, 880f, 0f)
        repeat(6) { controller.stepPhysics(1f / 60f) }
        assertEquals(FanBoundaryAction.CLOSE_TO_SHELF, latestHud.fanBoundaryAction)
        assertTrue("Deep right-pull must reach close threshold", latestHud.fanBoundaryThresholdReached)
        assertEquals(1f, latestHud.fanBoundaryPullProgress, 1e-3f)

        controller.onDragEnd(0f, 0f)
        assertEquals("Releasing past threshold on page 0 must transition to SHELF", SceneMode.SHELF, controller.mode)
        assertEquals("onReturnedToShelf must fire once", 1, returnedCount)
        assertEquals("HUD boundary action must clear after release", FanBoundaryAction.NONE, latestHud.fanBoundaryAction)
    }

    @Test
    fun `last page left-pull applies elastic damping rebounds below threshold and creates new page past threshold`() {
        var latestHud = SceneHudSnapshot()
        var createRequestCount = 0
        var lastCreateJournalId: String? = null
        var lastCreateInsertAfter: Int? = null
        val controller = Unified3DSceneController(
            onHudSnapshotChanged = { latestHud = it },
            onJournalOpened = {},
            onReturnedToShelf = {},
            onCanvasAligned = { _, _ -> },
            onHapticTick = {},
            onRequestFrame = {},
            onRequestCreateNewPage = { jId, insertAfter ->
                createRequestCount++
                lastCreateJournalId = jId
                lastCreateInsertAfter = insertAfter
            }
        )
        controller.setViewport(1080, 1920)
        val initialPages = samplePages("j-0", 4)
        controller.updateData(
            newJournals = sampleJournals(3),
            newPages = initialPages,
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 4)
        )
        controller.openJournal("j-0", preferGrid = false)
        settlePhysics(controller)
        controller.scrollToFanPage(3)
        settlePhysics(controller)
        assertEquals(3f, controller.fanPageSpring.value, 1e-3f)

        // 1. Small left-pull below threshold -> bounded positive overscroll, rebounds to page 3
        controller.onDragStart(880f, 960f)
        controller.onDragMove(740f, 960f, -140f, 0f)
        repeat(6) { controller.stepPhysics(1f / 60f) }
        assertTrue("Last-page left-pull should allow positive damped overscroll", controller.fanPageSpring.value > 3.01f)
        assertTrue(
            "Overscroll must stay bounded within maxPage + FAN_BOUNDARY_MAX_OVERSCROLL",
            controller.fanPageSpring.value <= 3f + Unified3DSceneController.FAN_BOUNDARY_MAX_OVERSCROLL + 1e-4f
        )
        assertEquals(FanBoundaryAction.CREATE_NEW_PAGE, latestHud.fanBoundaryAction)
        assertFalse(latestHud.fanBoundaryThresholdReached)

        controller.onDragEnd(0f, 0f)
        settlePhysics(controller)
        assertEquals("Sub-threshold pull must rebound to last page", 3f, controller.fanPageSpring.value, 1e-3f)
        assertEquals(0, createRequestCount)

        // 2. Deep left-pull past threshold -> triggers create callback and auto-flips when new page arrives
        controller.onDragStart(980f, 960f)
        controller.onDragMove(100f, 960f, -880f, 0f)
        repeat(6) { controller.stepPhysics(1f / 60f) }
        assertEquals(FanBoundaryAction.CREATE_NEW_PAGE, latestHud.fanBoundaryAction)
        assertTrue("Deep left-pull must reach create-page threshold", latestHud.fanBoundaryThresholdReached)

        controller.onDragEnd(0f, 0f)
        assertEquals(1, createRequestCount)
        assertEquals("j-0", lastCreateJournalId)
        assertEquals(3, lastCreateInsertAfter)

        // Simulate ViewModel persisting the new 5th page and notifying controller
        val updatedPages = samplePages("j-0", 5)
        controller.onNewPageCreatedForFan(updatedPages.last().id)
        controller.updateData(
            newJournals = sampleJournals(3),
            newPages = updatedPages,
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 5)
        )
        settlePhysics(controller)
        assertEquals("Accordion must smoothly flip to the newly created 5th page (index 4)", 4f, controller.fanPageSpring.value, 1e-3f)
    }

    @Test
    fun `first middle and last pages share identical geometry in fan spread with zero protruding hardcover boards`() {
        assertFalse(
            "Fan spread must never draw protruding outer hardcover boards",
            Paper3DTextureView.shouldDrawFanHardcoverBoards()
        )

        val controller = createController()
        val pages10 = samplePages("j-0", 10)
        controller.updateData(
            newJournals = sampleJournals(3),
            newPages = pages10,
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 10)
        )

        for ((vw, vh) in listOf(1080 to 1920, 2400 to 1080)) {
            controller.setViewport(vw, vh)
            controller.openJournal("j-0", preferGrid = false)
            settlePhysics(controller)

            val firstLayout = controller.computeSteppedFanLayout(0f, unfoldProgress = 1f)
            val middleLayout = controller.computeSteppedFanLayout(4f, unfoldProgress = 1f)
            val lastLayout = controller.computeSteppedFanLayout(9f, unfoldProgress = 1f)

            assertEquals("leafW must match between first and middle page", firstLayout.leafW, middleLayout.leafW, 1e-4f)
            assertEquals("leafW must match between middle and last page", middleLayout.leafW, lastLayout.leafW, 1e-4f)
            assertEquals("leafH must match between first and middle page", firstLayout.leafH, middleLayout.leafH, 1e-4f)
            assertEquals("leafH must match between middle and last page", middleLayout.leafH, lastLayout.leafH, 1e-4f)

            val firstSpread = firstLayout.spreads[0]
            val middleSpread = middleLayout.spreads[4]
            val lastSpread = lastLayout.spreads[9]

            assertEquals("First page left scale must equal 1f", 1f, firstSpread.leftPanel.scale, 1e-4f)
            assertEquals("Middle page left scale must equal 1f", 1f, middleSpread.leftPanel.scale, 1e-4f)
            assertEquals("Last page left scale must equal 1f", 1f, lastSpread.leftPanel.scale, 1e-4f)
            assertEquals("First page right scale must equal 1f", 1f, firstSpread.rightPanel.scale, 1e-4f)
            assertEquals("Middle page right scale must equal 1f", 1f, middleSpread.rightPanel.scale, 1e-4f)
            assertEquals("Last page right scale must equal 1f", 1f, lastSpread.rightPanel.scale, 1e-4f)

            fun panelSpan(p: Unified3DSceneController.AccordionPanelPose): Float =
                kotlin.math.hypot(p.tipX - p.hingeX, p.tipZ - p.hingeZ)

            val expectedSpan = middleLayout.leafW
            assertEquals("First page left panel width must match leafW", expectedSpan, panelSpan(firstSpread.leftPanel), 1e-3f)
            assertEquals("First page right panel width must match leafW", expectedSpan, panelSpan(firstSpread.rightPanel), 1e-3f)
            assertEquals("Middle page left panel width must match leafW", expectedSpan, panelSpan(middleSpread.leftPanel), 1e-3f)
            assertEquals("Middle page right panel width must match leafW", expectedSpan, panelSpan(middleSpread.rightPanel), 1e-3f)
            assertEquals("Last page left panel width must match leafW", expectedSpan, panelSpan(lastSpread.leftPanel), 1e-3f)
            assertEquals("Last page right panel width must match leafW", expectedSpan, panelSpan(lastSpread.rightPanel), 1e-3f)
        }
    }

    @Test
    fun `renderSnapshot fan flip stepping is monotonic and jitter-free across flick inertia and touch brake`() {
        val controller = createController()
        controller.setViewport(1080, 1920)
        controller.updateData(
            newJournals = sampleJournals(3),
            newPages = samplePages("j-0", 12),
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 12)
        )
        controller.openJournal("j-0", preferGrid = false)
        settlePhysics(controller)
        controller.scrollToFanPage(2)
        settlePhysics(controller)

        // 1. Single flick forward: snapshot fanPage must advance monotonically without oscillation
        controller.onDragStart(760f, 960f)
        controller.onDragMove(620f, 960f, -140f, 0f)
        val (_, preReleaseSnap) = controller.stepPhysicsAndCaptureSnapshot(1f / 60f)
        controller.onDragEnd(-1100f, 0f)

        var prevPos = preReleaseSnap.fanPage
        repeat(90) { step ->
            val (_, snap) = controller.stepPhysicsAndCaptureSnapshot(1f / 60f)
            assertTrue(
                "Single flick must advance monotonically at step $step: prev=$prevPos curr=${snap.fanPage}",
                snap.fanPage >= prevPos - 1e-4f
            )
            assertTrue(
                "Single flick must not overshoot target page 3 at step $step: curr=${snap.fanPage}",
                snap.fanPage <= 3.005f
            )
            prevPos = snap.fanPage
        }
        assertEquals(3f, prevPos, 1e-2f)

        // 2. High-speed multi-page inertia fling + mid-flight touch-down brake
        controller.onDragStart(860f, 960f)
        controller.onDragMove(520f, 960f, -340f, 0f)
        val (_, preFlingSnap) = controller.stepPhysicsAndCaptureSnapshot(1f / 60f)
        controller.onDragEnd(-5200f, 0f)

        var lastInertiaPos = preFlingSnap.fanPage
        repeat(10) { step ->
            val (_, snap) = controller.stepPhysicsAndCaptureSnapshot(1f / 60f)
            assertTrue(
                "Multi-page fling must be monotonic at step $step: prev=$lastInertiaPos curr=${snap.fanPage}",
                snap.fanPage >= lastInertiaPos - 1e-4f
            )
            lastInertiaPos = snap.fanPage
        }
        val beforeBrake = lastInertiaPos
        controller.onDragStart(540f, 960f)
        val (_, afterBrakeSnap) = controller.stepPhysicsAndCaptureSnapshot(1f / 60f)
        assertEquals("Touch-down brake must halt inertia without jumping", beforeBrake, afterBrakeSnap.fanPage, 1e-2f)
    }

    @Test
    fun `fan spread metrics stay strictly invariant during flipping boundary pulls and HUD changes`() {
        val hudHistory = mutableListOf<SceneHudSnapshot>()
        val controller = Unified3DSceneController(
            onHudSnapshotChanged = { hudHistory.add(it) },
            onJournalOpened = {},
            onReturnedToShelf = {},
            onCanvasAligned = { _, _ -> },
            onHapticTick = {},
            onRequestFrame = {}
        )
        controller.setViewport(1080, 1920)
        controller.setShelfSafeAreaRatios(topRatio = 0.08f, bottomRatio = 0.14f)
        controller.setPagesSafeAreaRatios(topRatio = 0.09f, bottomRatio = 0.11f)
        controller.updateData(
            newJournals = sampleJournals(3),
            newPages = samplePages("j-0", 6),
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 6)
        )
        controller.openJournal("j-0", preferGrid = false)
        settlePhysics(controller)

        val baseline = controller.computeFanSpreadMetrics()

        // Flip through pages and perform boundary pull at page 0; metrics must never shift
        controller.onDragStart(200f, 960f)
        controller.onDragMove(520f, 960f, 320f, 0f)
        repeat(6) { controller.stepPhysics(1f / 60f) }
        val duringBoundaryPull = controller.computeFanSpreadMetrics()
        assertEquals(baseline.leafW, duringBoundaryPull.leafW, 1e-5f)
        assertEquals(baseline.spreadH, duringBoundaryPull.spreadH, 1e-5f)
        assertEquals(baseline.spreadW, duringBoundaryPull.spreadW, 1e-5f)
        controller.onDragEnd(0f, 0f)
        settlePhysics(controller)

        controller.scrollToFanPage(4)
        repeat(20) {
            controller.stepPhysics(1f / 60f)
            val midFlip = controller.computeFanSpreadMetrics()
            assertEquals(baseline.leafW, midFlip.leafW, 1e-5f)
            assertEquals(baseline.spreadH, midFlip.spreadH, 1e-5f)
            assertEquals(baseline.spreadW, midFlip.spreadW, 1e-5f)
        }
        assertTrue("HUD snapshots should have been emitted during interactions", hudHistory.isNotEmpty())
    }

    @Test
    fun `canvas entry and exit maintain 1 to 1 aspect-preserving UV and zero crease in edit mode`() {
        // 1. Zero crease during any Canvas zoom or CANVAS_HANDOFF state
        assertEquals(
            0f,
            Paper3DTextureView.computeCanvasTransitionGutterStrength(SceneMode.FAN_SPREAD, zoomP = 0.01f, baseGutter = 0.72f),
            1e-6f
        )
        assertEquals(
            0f,
            Paper3DTextureView.computeCanvasTransitionGutterStrength(SceneMode.FAN_SPREAD, zoomP = 0.5f, baseGutter = 0.72f),
            1e-6f
        )
        assertEquals(
            0f,
            Paper3DTextureView.computeCanvasTransitionGutterStrength(SceneMode.CANVAS_HANDOFF, zoomP = 0f, baseGutter = 0.72f),
            1e-6f
        )
        assertEquals(
            0.72f,
            Paper3DTextureView.computeCanvasTransitionGutterStrength(SceneMode.FAN_SPREAD, zoomP = 0f, baseGutter = 0.72f),
            1e-6f
        )

        // 2. Aspect-preserving UV per frame across portrait and landscape viewports, settling on 4:3 FULL_UV
        val pageAspect = 4f / 3f
        for ((targetW, targetH) in listOf(0.5625f to 1f, 2.222f to 1f)) {
            for (step in 0..10) {
                val t = step / 10f
                val panelW = pageAspect + (targetW - pageAspect) * t
                val panelH = 1f + (targetH - 1f) * t
                val uv = Paper3DTextureView.computeAspectPreservingUvForPanel(panelW, panelH, pageAspect)
                val sampledAspect = (uv[2] * pageAspect) / uv[3]
                val panelAspect = panelW / panelH
                assertEquals(
                    "Sampled texture aspect must match panel aspect 1:1 at zoom t=$t",
                    panelAspect,
                    sampledAspect,
                    0.02f
                )
            }
            val settledUv = Paper3DTextureView.computeAspectPreservingUvForPanel(pageAspect, 1f, pageAspect)
            assertEquals(0f, settledUv[0], 1e-5f)
            assertEquals(0f, settledUv[1], 1e-5f)
            assertEquals(1f, settledUv[2], 1e-5f)
            assertEquals(1f, settledUv[3], 1e-5f)
        }
    }

    @Test
    fun `fan flip tail frames converge smoothly without last-frame snap jump and hold bit-identical settled pose`() {
        val controller = createController()
        controller.setViewport(1080, 1920)
        controller.updateData(
            newJournals = sampleJournals(3),
            newPages = samplePages("j-0", 10),
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 10)
        )
        controller.openJournal("j-0", preferGrid = false)
        settlePhysics(controller)
        controller.scrollToFanPage(2)
        settlePhysics(controller)

        // 1. Single-page flick from page 2 -> page 3
        controller.onDragStart(780f, 960f)
        controller.onDragMove(640f, 960f, -140f, 0f)
        controller.stepPhysicsAndCaptureSnapshot(1f / 60f)
        controller.onDragEnd(velXPxPerSec = -1100f, velYPxPerSec = 0f)

        val flickHistory = mutableListOf<Float>()
        repeat(90) {
            val (_, snap) = controller.stepPhysicsAndCaptureSnapshot(1f / 60f)
            flickHistory.add(snap.fanPage)
        }
        assertEquals("Flick must settle accurately on page 3", 3f, flickHistory.last(), 1e-4f)

        // Find first frame that settles to target and verify the final 5 converging frames decay without any snap jump
        val settleIdx = flickHistory.indexOfFirst { abs(it - 3f) <= 1e-4f }
        assertTrue("Flick must converge within 90 frames (settleIdx=$settleIdx)", settleIdx in 5..80)
        val lastStepDelta = abs(flickHistory[settleIdx] - flickHistory[settleIdx - 1])
        val prevStepDelta = abs(flickHistory[settleIdx - 1] - flickHistory[settleIdx - 2])
        assertTrue(
            "Final converging step ($lastStepDelta) must not jump larger than preceding step ($prevStepDelta)",
            lastStepDelta <= prevStepDelta + 1e-3f
        )
        assertTrue(
            "Final converging step ($lastStepDelta) must stay small and smooth",
            lastStepDelta < 0.03f
        )

        // Verify 30 consecutive post-settle frames have bit-identical fanPage and panel coordinates (zero oscillation)
        val settledLayout = controller.computeSteppedFanLayout(controller.fanPageSpring.value)
        val settledActive = settledLayout.spreads[3]
        repeat(30) { frame ->
            val (_, snap) = controller.stepPhysicsAndCaptureSnapshot(1f / 60f)
            assertEquals("Post-settle frame $frame fanPage must stay bit-identical", 3f, snap.fanPage, 0f)
            val layout = controller.computeSteppedFanLayout(snap.fanPage)
            val active = layout.spreads[3]
            assertEquals("Post-settle frame $frame left tipX must stay bit-identical", settledActive.leftPanel.tipX, active.leftPanel.tipX, 0f)
            assertEquals("Post-settle frame $frame right tipX must stay bit-identical", settledActive.rightPanel.tipX, active.rightPanel.tipX, 0f)
            assertEquals("Post-settle frame $frame left elev must stay bit-identical", settledActive.leftPanel.elevationDeg, active.leftPanel.elevationDeg, 0f)
            assertEquals("Post-settle frame $frame right elev must stay bit-identical", settledActive.rightPanel.elevationDeg, active.rightPanel.elevationDeg, 0f)
        }

        // 2. Programmatic scrollToFanPage(5) also converges smoothly with zero post-settle drift
        controller.scrollToFanPage(5)
        val progHistory = mutableListOf<Float>()
        repeat(90) {
            val (_, snap) = controller.stepPhysicsAndCaptureSnapshot(1f / 60f)
            progHistory.add(snap.fanPage)
        }
        assertEquals("Programmatic scroll must settle accurately on page 5", 5f, progHistory.last(), 1e-4f)
        val progSettleIdx = progHistory.indexOfFirst { abs(it - 5f) <= 1e-4f }
        assertTrue("Programmatic scroll must converge within 90 frames", progSettleIdx in 5..80)
        val progLastDelta = abs(progHistory[progSettleIdx] - progHistory[progSettleIdx - 1])
        assertTrue("Programmatic scroll final step ($progLastDelta) must stay smooth", progLastDelta < 0.03f)
        repeat(30) { frame ->
            val (_, snap) = controller.stepPhysicsAndCaptureSnapshot(1f / 60f)
            assertEquals("Post-programmatic-settle frame $frame must stay bit-identical", 5f, snap.fanPage, 0f)
        }
    }

    @Test
    fun `settling handoff from fractional turn to integer spread has zero panel displacement and continuous gutter AO`() {
        val controller = createController()
        val pageCount = 8
        controller.updateData(
            newJournals = sampleJournals(3),
            newPages = samplePages("j-0", pageCount),
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to pageCount)
        )
        controller.openJournal("j-0", preferGrid = false)
        settlePhysics(controller)

        fun assertPanelClose(
            label: String,
            a: Unified3DSceneController.AccordionPanelPose,
            b: Unified3DSceneController.AccordionPanelPose
        ) {
            assertEquals("$label hingeX discontinuity", a.hingeX, b.hingeX, 1e-3f)
            assertEquals("$label hingeZ discontinuity", a.hingeZ, b.hingeZ, 1e-3f)
            assertEquals("$label tipX discontinuity", a.tipX, b.tipX, 1e-3f)
            assertEquals("$label tipZ discontinuity", a.tipZ, b.tipZ, 1e-3f)
            assertEquals("$label elevationDeg discontinuity", a.elevationDeg, b.elevationDeg, 0.05f)
        }

        for ((vpLabel, vw, vh) in listOf(Triple("Portrait", 1080, 1920), Triple("Landscape", 2400, 1080))) {
            controller.setViewport(vw, vh)

            // 1. Mid-journal handoff: frac = 0.0001f -> 0.0f on spread 3
            val midBefore = controller.computeSteppedFanLayout(3.0001f)
            val midSettled = controller.computeSteppedFanLayout(3.0f)
            for (i in 0 until pageCount) {
                if (midSettled.spreads[i].leftPanel.visible) {
                    assertPanelClose("$vpLabel mid spread[$i].left", midSettled.spreads[i].leftPanel, midBefore.spreads[i].leftPanel)
                }
                if (midSettled.spreads[i].rightPanel.visible) {
                    assertPanelClose("$vpLabel mid spread[$i].right", midSettled.spreads[i].rightPanel, midBefore.spreads[i].rightPanel)
                }
            }

            // 2. Last-page handoff (baseIdx != nextIdx -> baseIdx == nextIdx, hasTurnPair: true -> false)
            val lastIdx = pageCount - 1
            val lastBefore = controller.computeSteppedFanLayout(lastIdx.toFloat() - 0.0001f)
            val lastSettled = controller.computeSteppedFanLayout(lastIdx.toFloat())
            for (i in 0 until pageCount) {
                if (lastSettled.spreads[i].leftPanel.visible) {
                    assertPanelClose("$vpLabel last spread[$i].left", lastSettled.spreads[i].leftPanel, lastBefore.spreads[i].leftPanel)
                }
                if (lastSettled.spreads[i].rightPanel.visible) {
                    assertPanelClose("$vpLabel last spread[$i].right", lastSettled.spreads[i].rightPanel, lastBefore.spreads[i].rightPanel)
                }
            }
        }

        // 3. Gutter AO continuity across isTurningPanel: true -> false handoff at resting V-angle
        val restElev = Unified3DSceneController.FAN_ACTIVE_HALF_V_DEG
        val aoTurningAtRest = Paper3DTextureView.computeAccordionPanelGutterAo(
            elevationDeg = restElev,
            stackDepth = 0f,
            isTurningPanel = true
        )
        val aoSettledAtRest = Paper3DTextureView.computeAccordionPanelGutterAo(
            elevationDeg = restElev,
            stackDepth = 0f,
            isTurningPanel = false
        )
        assertEquals(
            "Gutter AO must be strictly continuous across turning -> settled handoff at rest angle",
            aoSettledAtRest,
            aoTurningAtRest,
            1e-4f
        )
        // Turning panel raised to 60° should still get deeper crease AO than resting 8.4°
        val aoTurningRaised = Paper3DTextureView.computeAccordionPanelGutterAo(
            elevationDeg = 60f,
            stackDepth = 0f,
            isTurningPanel = true
        )
        assertTrue(
            "Raised turning panel AO ($aoTurningRaised) must exceed resting AO ($aoTurningAtRest)",
            aoTurningRaised > aoTurningAtRest + 0.05f
        )
    }

    @Test
    fun `shelf long press lifts journal drags across slots displaces neighbors and commits order on release`() {
        var hapticTicks = 0
        var reorderedResult: Pair<String, Int>? = null
        val controller = Unified3DSceneController(
            onHudSnapshotChanged = {},
            onJournalOpened = {},
            onReturnedToShelf = {},
            onCanvasAligned = { _, _ -> },
            onHapticTick = { hapticTicks++ },
            onRequestFrame = {},
            onShelfJournalReordered = { journalId, targetIndex ->
                reorderedResult = journalId to targetIndex
            }
        )
        controller.setViewport(1080, 1920)
        controller.updateData(
            newJournals = sampleJournals(4),
            newPages = samplePages("j-0", 4),
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 4, "j-1" to 3, "j-2" to 2, "j-3" to 5)
        )
        controller.scrollToJournalIndex(1)
        settlePhysics(controller)

        val ticksBefore = hapticTicks
        // Long-press the focused center book (j-1) at screen center
        controller.onLongPress(540f, 960f)
        assertEquals("Long-press on shelf should pick up focused journal j-1", "j-1", controller.draggingJournalId)
        assertTrue("isDraggingShelfBook should be true", controller.isDraggingShelfBook)
        assertTrue("isDraggingReorderItem should be true", controller.isDraggingReorderItem)
        assertEquals("dragLiftSpring.target should be 1f", 1f, controller.dragLiftSpring.target, 1e-4f)
        assertTrue("Long-press should trigger haptic tick", hapticTicks > ticksBefore)

        // updateData during active shelf drag must NOT overwrite in-flight journals order
        controller.updateData(
            newJournals = sampleJournals(4).reversed(),
            newPages = samplePages("j-0", 4),
            currentJournalId = "j-0"
        )
        assertEquals("j-1", controller.journals[1].id)

        // Advance physics so book lifts and drag horizontally to the right slot (index 2)
        repeat(20) { controller.stepPhysics(1f / 60f) }
        val (_, snapWhileDragging) = controller.stepPhysicsAndCaptureSnapshot(1f / 60f)
        assertEquals("j-1", snapWhileDragging.draggingJournalId)
        assertTrue("dragLift should rise toward 1f", snapWhileDragging.dragLift > 0.5f)

        // Drag far right so j-1 crosses over j-2
        controller.onReorderDragMove(960f, 960f)
        val newIndexOfJ1 = controller.journals.indexOfFirst { it.id == "j-1" }
        assertTrue("j-1 should have moved right past index 1 (actual=$newIndexOfJ1)", newIndexOfJ1 >= 2)
        assertTrue(
            "Displaced neighbor j-2 should have a non-zero smooth glide offset",
            abs(controller.getShelfReorderOffsetX("j-2")) > 0.01f
        )

        // Release and verify smooth settle + callback
        controller.onReorderDragEnd()
        assertEquals("draggingJournalId must clear on release", null, controller.draggingJournalId)
        assertFalse("isDraggingReorderItem must be false after release", controller.isDraggingReorderItem)
        assertEquals("dragLiftSpring.target must return to 0f", 0f, controller.dragLiftSpring.target, 1e-4f)
        assertEquals("onShelfJournalReordered must report moved journal and final index", "j-1" to newIndexOfJ1, reorderedResult)

        // Physics settles reorder offsets smoothly back to 0
        settlePhysics(controller, 120)
        assertEquals(0f, controller.getShelfReorderOffsetX("j-1"), 1e-3f)
        assertEquals(0f, controller.getShelfReorderOffsetX("j-2"), 1e-3f)
    }

    @Test
    fun `shelf long press is ignored when only one journal or during book open transition`() {
        val controller = Unified3DSceneController(
            onHudSnapshotChanged = {},
            onJournalOpened = {},
            onReturnedToShelf = {},
            onCanvasAligned = { _, _ -> },
            onHapticTick = {},
            onRequestFrame = {}
        )
        controller.setViewport(1080, 1920)
        controller.updateData(
            newJournals = sampleJournals(1),
            newPages = samplePages("j-0", 3),
            currentJournalId = "j-0"
        )
        settlePhysics(controller)

        // Case 1: Only 1 journal on shelf -> ignore long press
        controller.onLongPress(540f, 960f)
        assertEquals("Single-journal shelf must ignore long press", null, controller.draggingJournalId)
        assertFalse(controller.isDraggingReorderItem)

        // Case 2: Multiple journals, but bookOpenSpring >= 0.08f (opening transition in progress) -> ignore long press
        controller.updateData(
            newJournals = sampleJournals(3),
            newPages = samplePages("j-0", 3),
            currentJournalId = "j-0"
        )
        controller.scrollToJournalIndex(1)
        settlePhysics(controller)
        controller.bookOpenSpring.snapTo(0.15f)
        controller.onLongPress(540f, 960f)
        assertEquals("Book-open transition must ignore shelf long press", null, controller.draggingJournalId)
        assertFalse(controller.isDraggingReorderItem)
    }

    @Test
    fun `pinch begin during shelf drag safely lands journal and commits order`() {
        var reorderedResult: Pair<String, Int>? = null
        val controller = Unified3DSceneController(
            onHudSnapshotChanged = {},
            onJournalOpened = {},
            onReturnedToShelf = {},
            onCanvasAligned = { _, _ -> },
            onHapticTick = {},
            onRequestFrame = {},
            onShelfJournalReordered = { journalId, targetIndex ->
                reorderedResult = journalId to targetIndex
            }
        )
        controller.setViewport(1080, 1920)
        controller.updateData(
            newJournals = sampleJournals(3),
            newPages = samplePages("j-0", 3),
            currentJournalId = "j-0"
        )
        controller.scrollToJournalIndex(1)
        settlePhysics(controller)

        controller.onLongPress(540f, 960f)
        assertEquals("j-1", controller.draggingJournalId)
        controller.onReorderDragMove(960f, 960f)

        // Interrupt with pinch -> must land and commit cleanly
        controller.onPinchBegin(540f, 960f)
        assertEquals("Pinch interruption must clear draggingJournalId", null, controller.draggingJournalId)
        assertFalse("isDraggingReorderItem must be false after pinch interruption", controller.isDraggingReorderItem)
        assertEquals("dragLiftSpring.target must reset to 0f", 0f, controller.dragLiftSpring.target, 1e-4f)
        assertTrue("onShelfJournalReordered must be committed on pinch interruption", reorderedResult != null)
    }

    @Test
    fun `accordion current page counter clamps out-of-bounds indices and handles empty journals`() {
        assertEquals(
            "0 页",
            com.example.ui.formatPagesCounterLabel(
                isMultiSelectMode = false,
                isGridMode = false,
                selectedCount = 0,
                currentPageIndex = 0,
                totalPages = 0
            )
        )
        assertEquals(
            "第 1 / 5 页",
            com.example.ui.formatPagesCounterLabel(
                isMultiSelectMode = false,
                isGridMode = false,
                selectedCount = 0,
                currentPageIndex = -2,
                totalPages = 5
            )
        )
        assertEquals(
            "第 3 / 5 页",
            com.example.ui.formatPagesCounterLabel(
                isMultiSelectMode = false,
                isGridMode = false,
                selectedCount = 0,
                currentPageIndex = 2,
                totalPages = 5
            )
        )
        assertEquals(
            "第 5 / 5 页",
            com.example.ui.formatPagesCounterLabel(
                isMultiSelectMode = false,
                isGridMode = false,
                selectedCount = 0,
                currentPageIndex = 99,
                totalPages = 5
            )
        )
        assertEquals(
            "5 页",
            com.example.ui.formatPagesCounterLabel(
                isMultiSelectMode = false,
                isGridMode = true,
                selectedCount = 0,
                currentPageIndex = 2,
                totalPages = 5
            )
        )
        assertEquals(
            "已选 2/5 页",
            com.example.ui.formatPagesCounterLabel(
                isMultiSelectMode = true,
                isGridMode = true,
                selectedCount = 2,
                currentPageIndex = 2,
                totalPages = 5
            )
        )
    }

    @Test
    fun `shelf pinch out restores remembered page immediately and ignores invalid regions`() {
        var openedId: String? = null
        val controller = createController(onOpened = { openedId = it })
        val pages = samplePages("j-0", 6)
        controller.updateData(
            newJournals = sampleJournals(3),
            newPages = pages,
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 6, "j-1" to 4, "j-2" to 2)
        )
        controller.scrollToJournalIndex(0)
        settlePhysics(controller)

        // Open j-0, flip to page 4, then return to shelf so rememberedPageIndexByJournal["j-0"] == 4
        controller.openJournal("j-0", preferGrid = false)
        settlePhysics(controller)
        controller.scrollToFanPage(4)
        settlePhysics(controller)
        controller.backToShelf()
        settlePhysics(controller)
        assertEquals(4, controller.getRememberedPageIndex("j-0"))
        assertEquals(SceneMode.SHELF, controller.mode)

        // Simulate stale fanPageSpring = 0f before pinching out from shelf
        controller.fanPageSpring.snapTo(0f)
        openedId = null

        // 1. Pinching outside valid shelf region (top corner HUD margin) must NOT expand or open
        controller.onPinchBegin(20f, 20f)
        repeat(5) { controller.onPinchScale(1.15f) }
        assertEquals("Pinch outside valid shelf region must not advance bookOpenSpring", 0f, controller.bookOpenSpring.value, 1e-4f)
        controller.onPinchEnd()
        assertEquals(SceneMode.SHELF, controller.mode)
        assertEquals(null, openedId)

        // 2. Pinching on focused shelf book center restores fanPageSpring to remembered page 4 immediately
        controller.onPinchBegin(540f, 960f)
        assertEquals("onPinchBegin must sync fanPageSpring to remembered page", 4f, controller.fanPageSpring.value, 1e-4f)
        repeat(5) { controller.onPinchScale(1.12f) }
        assertTrue("bookOpenSpring should advance when pinching focused shelf book", controller.bookOpenSpring.value > 0.34f)
        assertEquals("onPinchScale must keep fanPageSpring aligned to remembered page", 4f, controller.fanPageSpring.value, 1e-4f)
        controller.onPinchEnd()
        settlePhysics(controller)
        assertEquals("j-0", openedId)
        assertEquals(SceneMode.FAN_SPREAD, controller.mode)
        assertEquals("Opened fan spread must stay on remembered page 4", 4f, controller.fanPageSpring.value, 0.01f)
    }

    @Test
    fun `bidirectional pinch reversal in grid and fan spread zeros conflicting springs`() {
        val controller = createController()
        controller.openJournal("j-0", preferGrid = true)
        settlePhysics(controller)
        assertEquals(SceneMode.GRID, controller.mode)

        // GRID: pinch out (Stage 1 -> FAN_SPREAD, Stage 2 -> CANVAS_HANDOFF) -> reverse to pinch in -> reverse back to pinch out
        controller.onPinchBegin(540f, 960f)
        controller.onPinchScale(1.30f) // delta = +0.30 -> Stage 1 drives gridFanSpring from 1f toward 0f first
        assertTrue("GRID moderate pinch out must drive gridFanSpring below 1f toward FAN_SPREAD", controller.gridFanSpring.value < 0.7f)
        assertEquals("GRID moderate pinch out must keep canvasZoomSpring at 0f before reaching FAN_SPREAD", 0f, controller.canvasZoomSpring.value, 1e-4f)
        assertEquals("GRID pinch out must keep bookOpenSpring at 1f", 1f, controller.bookOpenSpring.value, 1e-4f)

        controller.onPinchScale(1.60f) // accum = 2.08 -> delta = +1.08 -> past gridFanSpring=0f into Stage 2 canvasZoomSpring
        assertEquals("GRID deep pinch out must reach gridFanSpring 0f", 0f, controller.gridFanSpring.value, 1e-4f)
        assertTrue("GRID deep pinch out must advance canvasZoomSpring", controller.canvasZoomSpring.value > 0.1f)
        assertEquals("GRID deep pinch out must keep bookOpenSpring at 1f", 1f, controller.bookOpenSpring.value, 1e-4f)

        controller.onPinchScale(0.34f) // accum ~= 0.707 -> delta < 0
        assertEquals("GRID pinch in reversal must zero canvasZoomSpring", 0f, controller.canvasZoomSpring.value, 1e-4f)
        assertEquals("GRID pinch in reversal must restore gridFanSpring to 1f", 1f, controller.gridFanSpring.value, 1e-4f)
        assertTrue("GRID pinch in reversal must fold bookOpenSpring below 1f", controller.bookOpenSpring.value < 0.9f)

        controller.onPinchScale(2.90f) // accum ~= 2.05 -> delta > 0 again
        assertEquals("GRID pinch out reversal must restore bookOpenSpring to 1f", 1f, controller.bookOpenSpring.value, 1e-4f)
        assertEquals("GRID deep pinch out reversal must zero gridFanSpring", 0f, controller.gridFanSpring.value, 1e-4f)
        assertTrue("GRID deep pinch out reversal must advance canvasZoomSpring", controller.canvasZoomSpring.value > 0.1f)
        controller.onPinchEnd()

        // Switch to FAN_SPREAD and test pinch out <-> pinch in reversal
        controller.openJournal("j-0", preferGrid = false)
        settlePhysics(controller)
        assertEquals(SceneMode.FAN_SPREAD, controller.mode)

        controller.onPinchBegin(540f, 960f)
        controller.onPinchScale(1.30f) // delta > 0
        assertTrue("FAN_SPREAD pinch out must advance canvasZoomSpring", controller.canvasZoomSpring.value > 0.1f)
        assertEquals("FAN_SPREAD pinch out must keep gridFanSpring at 0f", 0f, controller.gridFanSpring.value, 1e-4f)

        controller.onPinchScale(0.55f) // accum = 0.715 -> delta < 0
        assertEquals("FAN_SPREAD pinch in reversal must zero canvasZoomSpring", 0f, controller.canvasZoomSpring.value, 1e-4f)
        assertTrue("FAN_SPREAD pinch in reversal must advance gridFanSpring", controller.gridFanSpring.value > 0.1f)

        controller.onPinchScale(1.80f) // accum = 1.287 -> delta > 0 again
        assertEquals("FAN_SPREAD pinch out reversal must zero gridFanSpring", 0f, controller.gridFanSpring.value, 1e-4f)
        assertTrue("FAN_SPREAD pinch out reversal must advance canvasZoomSpring", controller.canvasZoomSpring.value > 0.1f)
        controller.onPinchEnd()
    }

    @Test
    fun `onPinchEnd runs external callbacks outside synchronized lock`() {
        lateinit var controller: Unified3DSceneController
        var openCallbackRanOffLock = false
        var backCallbackRanOffLock = false

        fun verifyControllerLockIsFree(): Boolean {
            var acquired = false
            val worker = Thread {
                controller.getRememberedPageIndex("j-0")
                acquired = true
            }
            worker.start()
            worker.join(1000L)
            return acquired
        }

        controller = Unified3DSceneController(
            onHudSnapshotChanged = {},
            onJournalOpened = { openCallbackRanOffLock = verifyControllerLockIsFree() },
            onReturnedToShelf = { backCallbackRanOffLock = verifyControllerLockIsFree() },
            onCanvasAligned = { _, _ -> },
            onHapticTick = {},
            onRequestFrame = {}
        )
        controller.setViewport(1080, 1920)
        controller.updateData(
            newJournals = sampleJournals(3),
            newPages = samplePages("j-0", 4),
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 4, "j-1" to 2, "j-2" to 1)
        )
        settlePhysics(controller, 60)

        // SHELF -> pinch out -> onJournalOpened must run outside synchronized(lock)
        controller.onPinchBegin(540f, 960f)
        repeat(6) { controller.onPinchScale(1.12f) }
        controller.onPinchEnd()
        assertTrue("onJournalOpened must be invoked outside synchronized(lock)", openCallbackRanOffLock)

        // GRID -> pinch in -> onReturnedToShelf must run outside synchronized(lock)
        controller.openJournal("j-0", preferGrid = true)
        settlePhysics(controller)
        controller.onPinchBegin(540f, 960f)
        repeat(6) { controller.onPinchScale(0.88f) }
        controller.onPinchEnd()
        assertTrue("onReturnedToShelf must be invoked outside synchronized(lock)", backCallbackRanOffLock)
    }

    @Test
    fun `shelf and grid drag release keeps settlingDragId until dragLiftSpring settles and allows immediate re-drag`() {
        val controller = createController()
        // 1. Shelf book drag release -> settlingDragJournalId stays active while dragLift decays smoothly
        controller.shelfScroll.snapTo(1f)
        controller.stepPhysics(0.016f)
        controller.onLongPress(540f, 960f)
        assertEquals("j-1", controller.draggingJournalId)
        repeat(20) { controller.stepPhysics(0.016f) }
        assertTrue("dragLiftSpring should lift near 1f while dragging", controller.dragLiftSpring.value > 0.7f)

        controller.onReorderDragEnd()
        assertEquals("draggingJournalId must clear immediately on release", null, controller.draggingJournalId)
        assertEquals("settlingDragJournalId must hold released journal while landing", "j-1", controller.settlingDragJournalId)
        assertEquals(0f, controller.dragLiftSpring.target, 1e-4f)

        // First few frames after release: settlingDragJournalId remains in RenderSnapshot while dragLift decreases monotonically
        val (_, snap1) = controller.stepPhysicsAndCaptureSnapshot(0.016f)
        val (_, snap2) = controller.stepPhysicsAndCaptureSnapshot(0.016f)
        assertEquals(null, snap1.draggingJournalId)
        assertEquals("j-1", snap1.settlingDragJournalId)
        assertTrue("dragLift must remain elevated right after release", snap1.dragLift > 0.3f)
        assertTrue("dragLift must decay smoothly frame over frame", snap2.dragLift < snap1.dragLift)

        // Immediate new long press during settling must not be blocked and must clear settling state
        controller.onLongPress(540f, 960f)
        assertEquals("Immediate re-drag during settle must trigger cleanly", "j-1", controller.draggingJournalId)
        assertEquals("Starting new drag must clear settlingDragJournalId", null, controller.settlingDragJournalId)
        repeat(20) { controller.stepPhysics(0.016f) }
        controller.onReorderDragEnd()
        assertEquals("j-1", controller.settlingDragJournalId)

        // After settling completes (< 0.01f), settlingDragJournalId clears automatically
        settlePhysics(controller, 90)
        assertEquals("settlingDragJournalId must clear once dragLift < 0.01f", null, controller.settlingDragJournalId)
        assertTrue(controller.dragLiftSpring.value < Unified3DSceneController.DRAG_SETTLE_CLEAR_THRESHOLD)

        // 2. Grid page card drag release -> settlingDragPageId behaves identically
        controller.openJournal("j-0", preferGrid = true)
        settlePhysics(controller, 90)
        assertEquals(SceneMode.GRID, controller.mode)

        // Pick a visible grid card by projecting slot 0 to screen space via a grid long press on center-left
        val slot0 = controller.computeGridCardSlot(0)
        val clip = FloatArray(4)
        android.opengl.Matrix.multiplyMV(clip, 0, controller.viewProjMatrix, 0, floatArrayOf(slot0.cx, slot0.cy, slot0.cz, 1f), 0)
        val sx = (clip[0] / clip[3] * 0.5f + 0.5f) * 1080f
        val sy = (0.5f - clip[1] / clip[3] * 0.5f) * 1920f

        controller.onLongPress(sx, sy)
        val pickedPageId = controller.draggingPageId
        assertTrue("Grid long press should pick up a page card", pickedPageId != null)
        repeat(20) { controller.stepPhysics(0.016f) }
        assertTrue(controller.dragLiftSpring.value > 0.7f)

        controller.onReorderDragEnd()
        assertEquals("draggingPageId must clear immediately on release", null, controller.draggingPageId)
        assertEquals("settlingDragPageId must retain dropped page while settling", pickedPageId, controller.settlingDragPageId)

        val (_, pageSnap1) = controller.stepPhysicsAndCaptureSnapshot(0.016f)
        assertEquals(pickedPageId, pageSnap1.settlingDragPageId)
        assertTrue(pageSnap1.dragLift > 0.3f)

        settlePhysics(controller, 90)
        assertEquals("settlingDragPageId must clear once dragLift < 0.01f", null, controller.settlingDragPageId)
    }

    @Test
    fun `applyShelfOverscrollDamping is strictly monotonic with progressive resistance and smooth rebound`() {
        val maxIdx = 4f
        val maxOver = Unified3DSceneController.SHELF_MAX_OVERSCROLL

        // 1. Lower bound overscroll: equal negative pulls yield strictly decreasing increments (growing resistance)
        var pos = 0f
        val lowerSteps = mutableListOf<Float>()
        repeat(8) {
            val next = Unified3DSceneController.applyShelfOverscrollDamping(pos, -0.25f, maxIdx, maxOver)
            assertTrue("Overscroll must move strictly further left ($next < $pos)", next < pos)
            assertTrue("Overscroll must remain strictly within -maxOver ($next > ${-maxOver})", next > -maxOver)
            lowerSteps += (pos - next)
            pos = next
        }
        for (i in 1 until lowerSteps.size) {
            assertTrue(
                "Progressive resistance must shrink marginal displacement: step[$i]=${lowerSteps[i]} < step[${i - 1}]=${lowerSteps[i - 1]}",
                lowerSteps[i] < lowerSteps[i - 1]
            )
        }

        // 2. Upper bound overscroll: equal positive pulls yield strictly decreasing increments
        pos = maxIdx
        val upperSteps = mutableListOf<Float>()
        repeat(8) {
            val next = Unified3DSceneController.applyShelfOverscrollDamping(pos, 0.25f, maxIdx, maxOver)
            assertTrue("Overscroll must move strictly further right ($next > $pos)", next > pos)
            assertTrue("Overscroll must remain strictly within maxIdx + maxOver", next < maxIdx + maxOver)
            upperSteps += (next - pos)
            pos = next
        }
        for (i in 1 until upperSteps.size) {
            assertTrue(
                "Progressive resistance must shrink upper marginal displacement",
                upperSteps[i] < upperSteps[i - 1]
            )
        }

        // 3. Frame-rate independence: two 0.3f pulls equal one 0.6f pull
        val twoStep = Unified3DSceneController.applyShelfOverscrollDamping(
            Unified3DSceneController.applyShelfOverscrollDamping(0f, -0.3f, maxIdx, maxOver),
            -0.3f,
            maxIdx,
            maxOver
        )
        val oneStep = Unified3DSceneController.applyShelfOverscrollDamping(0f, -0.6f, maxIdx, maxOver)
        assertEquals("Progressive damping should be frame-rate independent", oneStep, twoStep, 1e-5f)

        // 4. End-to-end shelf drag past first/last book rebounds smoothly to 0 and maxIdx on release
        val controller = createController()
        controller.shelfScroll.snapTo(0f)
        controller.onDragStart(540f, 960f)
        repeat(6) { controller.onDragMove(540f + it * 90f, 960f, dxPx = 90f, dyPx = 0f) }
        assertTrue("Pulling right past book 0 should produce negative rubber-band overscroll", controller.shelfScroll.value < -0.05f)
        assertTrue("Overscroll must never exceed -SHELF_MAX_OVERSCROLL", controller.shelfScroll.value > -maxOver)
        controller.onDragEnd(velXPxPerSec = 0f, velYPxPerSec = 0f)
        assertEquals("Release past first book must target book 0", 0f, controller.shelfScroll.target, 1e-4f)
        settlePhysics(controller, 90)
        assertEquals(0f, controller.shelfScroll.value, 0.01f)
    }

    @Test
    fun `shelf pinch on side visible book switches focus and opens that journal`() {
        var openedId: String? = null
        val controller = createController(onOpened = { openedId = it })
        // Focus book 1 so book 0 (left) and book 2 (right) are visible on shelf
        controller.shelfScroll.snapTo(1f)
        settlePhysics(controller, 20)
        assertEquals(SceneMode.SHELF, controller.mode)

        // Find screen X of right-side book (index 2) by projecting its shelf slot center
        val sideSlot = controller.computeShelfSlot(2)
        val screenPt = projectWorldPointToScreen(
            controller = controller,
            wx = sideSlot.centerX,
            wy = sideSlot.bottomY + sideSlot.height * sideSlot.scale * 0.5f,
            wz = sideSlot.z
        )

        controller.onPinchBegin(screenPt.first, screenPt.second)
        assertEquals("Pinching side book must target its shelf index", 2f, controller.shelfScroll.target, 1e-4f)
        repeat(5) { controller.onPinchScale(1.12f) }
        assertTrue("bookOpenSpring must advance for pinched side book", controller.bookOpenSpring.value > 0.34f)
        assertEquals(
            "Side book whose pages are not yet loaded must not advance canvasZoomSpring",
            0f,
            controller.canvasZoomSpring.value,
            1e-4f
        )
        controller.onPinchEnd()
        settlePhysics(controller)
        assertEquals("j-2", openedId)
        assertEquals(SceneMode.FAN_SPREAD, controller.mode)
    }

    @Test
    fun `shelf deep pinch chains bookOpenSpring into canvasZoomSpring with clean reversal and off-lock commit`() {
        lateinit var controller: Unified3DSceneController
        var openedId: String? = null
        var openCallbackRanOffLock = false
        var alignedPair: Pair<String, String>? = null

        fun verifyLockIsFree(): Boolean {
            var acquired = false
            val t = Thread {
                controller.getRememberedPageIndex("j-0")
                acquired = true
            }
            t.start()
            t.join(1000L)
            return acquired
        }

        controller = Unified3DSceneController(
            onHudSnapshotChanged = {},
            onJournalOpened = { jId ->
                openedId = jId
                openCallbackRanOffLock = verifyLockIsFree()
            },
            onReturnedToShelf = {},
            onCanvasAligned = { jId, pId -> alignedPair = jId to pId },
            onHapticTick = {},
            onRequestFrame = {}
        )
        controller.setViewport(1080, 1920)
        val journals = sampleJournals(3)
        val pages = samplePages("j-0", 4)
        controller.updateData(
            newJournals = journals,
            newPages = pages,
            currentJournalId = "j-0",
            pageCounts = mapOf("j-0" to 4, "j-1" to 2, "j-2" to 2)
        )
        controller.seedRememberedPageIndices(mapOf("j-0" to 2))
        controller.shelfScroll.snapTo(0f)
        settlePhysics(controller, 30)

        // Start pinch on focused book 0 -> Stage 1 drives bookOpenSpring -> Stage 2 chains canvasZoomSpring
        controller.onPinchBegin(540f, 960f)
        controller.onPinchScale(1.50f) // delta = 0.50 -> rawOpen = 0.55 <= 1f
        assertEquals(0.55f, controller.bookOpenSpring.value, 0.01f)
        assertEquals(0f, controller.canvasZoomSpring.value, 1e-4f)

        controller.onPinchScale(1.80f) // accum = 2.70 -> delta = 1.70 -> bookOpen=1f, canvasZoom > 0.34f
        assertEquals(1f, controller.bookOpenSpring.value, 1e-4f)
        assertTrue("Deep shelf pinch must chain into canvasZoomSpring", controller.canvasZoomSpring.value > 0.5f)
        assertEquals("j-0-p-2", controller.zoomingPageId)

        // Reversal back into Stage 1 zeroes canvasZoomSpring first, then recedes bookOpenSpring
        controller.onPinchScale(0.55f) // accum = 1.485 -> delta = 0.485 -> rawOpen = 0.5335
        assertEquals("Reversing into Stage 1 must zero canvasZoomSpring", 0f, controller.canvasZoomSpring.value, 1e-4f)
        assertEquals(null, controller.zoomingPageId)
        assertTrue("Reversing into Stage 1 must recede bookOpenSpring", controller.bookOpenSpring.value < 0.7f)

        // Expand deeply again and release -> commits straight to CANVAS_HANDOFF and invokes onJournalOpened off-lock
        controller.onPinchScale(1.85f) // accum = 2.747 -> canvasZoom > 0.5f
        assertTrue(controller.canvasZoomSpring.value > 0.34f)
        controller.onPinchEnd()
        assertEquals("j-0", openedId)
        assertTrue("onJournalOpened must be invoked outside synchronized(lock)", openCallbackRanOffLock)
        assertEquals(SceneMode.CANVAS_HANDOFF, controller.mode)

        settlePhysics(controller, 120)
        assertEquals("j-0" to "j-0-p-2", alignedPair)
    }

    @Test
    fun `openJournalAndZoomToPage handles same-journal, cross-journal, and missing page gracefully`() {
        var openedId: String? = null
        var alignedPair: Pair<String, String>? = null
        val controller = createController(
            onOpened = { openedId = it },
            onCanvasAligned = { jId, pId -> alignedPair = jId to pId }
        )

        // 1. Same-journal GRID -> zooms directly into target page and fires onCanvasAligned
        controller.openJournal("j-0", preferGrid = true)
        settlePhysics(controller)
        assertEquals(SceneMode.GRID, controller.mode)

        controller.openJournalAndZoomToPage("j-0", "j-0-p-3")
        assertEquals(SceneMode.CANVAS_HANDOFF, controller.mode)
        assertEquals("j-0-p-3", controller.zoomingPageId)
        settlePhysics(controller, 120)
        assertEquals("j-0" to "j-0-p-3", alignedPair)

        // 2. Cross-journal from SHELF -> opens target journal, waits for updateData, chains 3D zoom -> onCanvasAligned
        alignedPair = null
        openedId = null
        controller.backToShelf()
        settlePhysics(controller, 120)
        assertEquals(SceneMode.SHELF, controller.mode)

        controller.openJournalAndZoomToPage("j-1", "j-1-p-2")
        assertEquals("j-1", openedId)
        assertEquals(SceneMode.FAN_SPREAD, controller.mode)
        org.junit.Assert.assertNull("Must not fire onCanvasAligned before target journal pages arrive", alignedPair)

        // Simulate Room delivering j-1's pages mid-open
        controller.updateData(
            newJournals = sampleJournals(3),
            newPages = samplePages("j-1", 4),
            currentJournalId = "j-1",
            pageCounts = mapOf("j-0" to 5, "j-1" to 4, "j-2" to 2)
        )
        settlePhysics(controller, 180)
        assertEquals("j-1" to "j-1-p-2", alignedPair)

        // 3. Missing target page -> clears pending zoom and stays cleanly in target journal FAN_SPREAD
        alignedPair = null
        controller.backToShelf()
        settlePhysics(controller, 120)
        controller.openJournalAndZoomToPage("j-2", "non_existent_page")
        controller.updateData(
            newJournals = sampleJournals(3),
            newPages = samplePages("j-2", 2),
            currentJournalId = "j-2",
            pageCounts = mapOf("j-0" to 5, "j-1" to 4, "j-2" to 2)
        )
        settlePhysics(controller, 150)
        org.junit.Assert.assertNull("Missing page must not trigger onCanvasAligned", alignedPair)
        assertEquals(SceneMode.FAN_SPREAD, controller.mode)
        assertEquals("j-2", controller.activeJournalId)
    }

    @Test
    fun `returnFromCanvas invokes onCanvasZoomOutSettled only after canvasZoomSpring converges to zero`() {
        var settledCount = 0
        val controller = Unified3DSceneController(
            onHudSnapshotChanged = {},
            onJournalOpened = {},
            onReturnedToShelf = {},
            onCanvasAligned = { _, _ -> },
            onHapticTick = {},
            onRequestFrame = {},
            onCanvasZoomOutSettled = { settledCount++ }
        )
        controller.setViewport(1080, 1920)
        val journals = sampleJournals(2)
        val pages = samplePages("j-0", 3)
        controller.updateData(journals, pages, currentJournalId = "j-0", pageCounts = mapOf("j-0" to 3))
        controller.openJournal("j-0", preferGrid = true)
        settlePhysics(controller, 60)

        controller.returnFromCanvas("j-0", "j-0-p-2")
        assertEquals(0, settledCount)
        assertEquals("j-0-p-2", controller.zoomingPageId)

        // Mid-animation: still zooming out, callback must NOT have fired yet
        repeat(4) { controller.stepPhysics(1f / 60f) }
        assertTrue(controller.canvasZoomSpring.value > 0.1f)
        assertEquals(0, settledCount)

        // After convergence to 0f: callback fires exactly once and zoomingPageId is cleared
        settlePhysics(controller, 120)
        assertEquals(0f, controller.canvasZoomSpring.value, 1e-4f)
        org.junit.Assert.assertNull(controller.zoomingPageId)
        assertEquals(1, settledCount)

        // Additional physics steps must NOT re-fire callback
        settlePhysics(controller, 30)
        assertEquals(1, settledCount)
    }

    @Test
    fun `updateData resets zoomingPageId pendingReturnPageId and canvasZoomSpring when target page is deleted`() {
        var settledCount = 0
        val controller = Unified3DSceneController(
            onHudSnapshotChanged = {},
            onJournalOpened = {},
            onReturnedToShelf = {},
            onCanvasAligned = { _, _ -> },
            onHapticTick = {},
            onRequestFrame = {},
            onCanvasZoomOutSettled = { settledCount++ }
        )
        controller.setViewport(1080, 1920)
        val journals = sampleJournals(2)
        val initialPages = samplePages("j-0", 3)
        controller.updateData(journals, initialPages, currentJournalId = "j-0", pageCounts = mapOf("j-0" to 3))
        controller.openJournal("j-0", preferGrid = true)
        settlePhysics(controller, 60)

        // Case 1: Active zoomingPageId deleted from non-empty list mid-zoom-out
        controller.returnFromCanvas("j-0", "j-0-p-2")
        assertEquals(1f, controller.canvasZoomSpring.value, 1e-4f)
        assertEquals("j-0-p-2", controller.zoomingPageId)

        val remainingPages = initialPages.dropLast(1)
        controller.updateData(journals, remainingPages, currentJournalId = "j-0", pageCounts = mapOf("j-0" to 2))

        org.junit.Assert.assertNull("Deleted zoomingPageId must be cleared", controller.zoomingPageId)
        assertEquals("canvasZoomSpring must reset to 0f when zooming target disappears", 0f, controller.canvasZoomSpring.value, 1e-4f)
        assertEquals(0f, controller.canvasZoomSpring.target, 1e-4f)
        assertEquals(1, settledCount)

        // Case 2: pendingReturnPageId (target not present when returnFromCanvas was called) absent from incoming list
        controller.returnFromCanvas("j-0", "j-0-deleted-draft")
        assertEquals(1f, controller.canvasZoomSpring.value, 1e-4f)
        controller.updateData(journals, remainingPages, currentJournalId = "j-0", pageCounts = mapOf("j-0" to 2))

        org.junit.Assert.assertNull("Missing pendingReturnPageId must clear zoomingPageId", controller.zoomingPageId)
        assertEquals(0f, controller.canvasZoomSpring.value, 1e-4f)
        assertEquals(2, settledCount)

        // Case 3: Deleting the only remaining page in a journal -> empty list transitions cleanly without OOB
        val singlePage = samplePages("j-1", 1)
        controller.updateData(journals, singlePage, currentJournalId = "j-1", pageCounts = mapOf("j-1" to 1))
        controller.openJournal("j-1", preferGrid = false)
        settlePhysics(controller, 60)
        controller.returnFromCanvas("j-1", singlePage.first().id)

        controller.updateData(journals, emptyList(), currentJournalId = "j-1", pageCounts = mapOf("j-1" to 0))
        org.junit.Assert.assertNull(controller.zoomingPageId)
        assertEquals(0f, controller.canvasZoomSpring.value, 1e-4f)
        assertEquals(0f, controller.fanPageSpring.value, 1e-4f)
        assertEquals(3, settledCount)
        // Stepping physics on empty page list must not throw
        settlePhysics(controller, 30)
    }

    @Test
    fun `paper3DTextureView missing zoom target guards prevent grid black flash and fan wrong page swap`() {
        val pages = samplePages("j-0", 2)

        // Grid mode: valid zoom target dims non-target cards; missing zoom target keeps alpha at 1f
        assertTrue(Paper3DTextureView.hasActiveZoomTargetInPages(pages, "j-0-p-1", 0.85f))
        assertEquals(
            0f,
            Paper3DTextureView.computeMorphNonTargetZoomAlphaScale(hasValidZoomTarget = true, canvasZoom = 0.85f),
            1e-4f
        )

        assertFalse(Paper3DTextureView.hasActiveZoomTargetInPages(pages, "j-0-deleted-draft", 0.85f))
        assertFalse(Paper3DTextureView.hasActiveZoomTargetInPages(pages, null, 0.85f))
        assertEquals(
            "When zoom target is missing, non-target grid cards must NOT be dimmed to 0f",
            1f,
            Paper3DTextureView.computeMorphNonTargetZoomAlphaScale(hasValidZoomTarget = false, canvasZoom = 0.85f),
            1e-4f
        )

        // Fan Spread mode: returns activeIdx only when matching zoomingPageId, and -1 when target was deleted
        assertEquals(
            1,
            Paper3DTextureView.resolveSteppedFanZoomTargetIndex(pages, activeIdx = 1, zoomingPageId = "j-0-p-1", canvasZoom = 0.75f)
        )
        assertEquals(
            "Deleted draft must resolve to -1 instead of falling back to pages[activeIdx]",
            -1,
            Paper3DTextureView.resolveSteppedFanZoomTargetIndex(pages, activeIdx = 1, zoomingPageId = "j-0-deleted-draft", canvasZoom = 0.75f)
        )
        assertEquals(
            -1,
            Paper3DTextureView.resolveSteppedFanZoomTargetIndex(pages, activeIdx = 1, zoomingPageId = null, canvasZoom = 0.75f)
        )
    }

    private fun projectWorldPointToScreen(
        controller: Unified3DSceneController,
        wx: Float,
        wy: Float,
        wz: Float
    ): Pair<Float, Float> {
        val v = floatArrayOf(wx, wy, wz, 1f)
        val out = FloatArray(4)
        android.opengl.Matrix.multiplyMV(out, 0, controller.viewProjMatrix, 0, v, 0)
        val ndcX = out[0] / out[3]
        val ndcY = out[1] / out[3]
        val sx = (ndcX + 1f) * 0.5f * controller.viewportW
        val sy = (1f - ndcY) * 0.5f * controller.viewportH
        return sx to sy
    }
}
