package com.example.ui.canvas

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class CanvasRulerMathTest {

    @Test
    fun snapAngle_snapsWithinThreeDegreesOfCanonicalAngles() {
        val cases = listOf(
            0f to 0f,
            2.9f to 0f,
            -2.5f to 0f,
            177.2f to 0f,
            180f to 0f,
            182.8f to 0f,
            42.1f to 45f,
            45f to 45f,
            47.9f to 45f,
            87.0f to 90f,
            90f to 90f,
            93.0f to 90f,
            132.5f to 135f,
            135f to 135f,
            137.9f to 135f
        )
        for ((input, expected) in cases) {
            val res = CanvasRulerMath.snapAngle(input)
            assertTrue("Expected $input° to snap", res.snapped)
            assertEquals("Expected $input° to snap to $expected°", expected, res.angleDeg, 0.001f)
            assertEquals(expected, res.snappedTargetDeg ?: -1f, 0.001f)
        }
    }

    @Test
    fun snapAngle_doesNotSnapOutsideThreeDegreeBand() {
        val freeAngles = listOf(3.5f, 22f, 41.5f, 48.5f, 86.5f, 93.5f, 131.5f, 138.5f, 176.5f)
        for (input in freeAngles) {
            val res = CanvasRulerMath.snapAngle(input)
            assertFalse("Expected $input° not to snap", res.snapped)
            assertNull(res.snappedTargetDeg)
            assertEquals(input, res.angleDeg, 0.001f)
        }
    }

    @Test
    fun formatAngleLabel_formatsRoundedDegreesInZeroTo179() {
        assertEquals("0°", CanvasRulerMath.formatAngleLabel(0f))
        assertEquals("0°", CanvasRulerMath.formatAngleLabel(179.8f))
        assertEquals("45°", CanvasRulerMath.formatAngleLabel(45f))
        assertEquals("90°", CanvasRulerMath.formatAngleLabel(90f))
        assertEquals("135°", CanvasRulerMath.formatAngleLabel(135f))
        assertEquals("23°", CanvasRulerMath.formatAngleLabel(23.4f))
    }

    @Test
    fun findNearestLockEdge_detectsWithinThresholdAndRejectsOutside() {
        val state = CanvasRulerState(
            active = true,
            centerX = 500f,
            centerY = 400f,
            angleDeg = 0f,
            halfLengthPx = 300f,
            halfThicknessPx = 40f
        )
        val threshold = 48f // 24dp at 2x density

        // Positive edge is y = 440, Negative edge is y = 360
        assertEquals(
            CanvasRulerMath.RulerEdge.POSITIVE,
            CanvasRulerMath.findNearestLockEdge(520f, 440f + 20f, state, threshold)
        )
        assertEquals(
            CanvasRulerMath.RulerEdge.NEGATIVE,
            CanvasRulerMath.findNearestLockEdge(480f, 360f - 30f, state, threshold)
        )
        // Ruler body interior (midline, near-edge inside, exact edge) must NOT lock to an edge
        assertNull(CanvasRulerMath.findNearestLockEdge(500f, 400f, state, threshold))
        assertNull(CanvasRulerMath.findNearestLockEdge(500f, 432f, state, threshold))
        assertNull(CanvasRulerMath.findNearestLockEdge(500f, 368f, state, threshold))
        assertNull(CanvasRulerMath.findNearestLockEdge(500f, 440f, state, threshold))
        // Immediately outside the long edges locks cleanly without a dead zone
        assertEquals(
            CanvasRulerMath.RulerEdge.POSITIVE,
            CanvasRulerMath.findNearestLockEdge(500f, 441f, state, threshold)
        )
        assertEquals(
            CanvasRulerMath.RulerEdge.NEGATIVE,
            CanvasRulerMath.findNearestLockEdge(500f, 359f, state, threshold)
        )
        // Beyond threshold (440 + 50 = 490 -> dist 50 >= 48) -> null
        assertNull(CanvasRulerMath.findNearestLockEdge(500f, 490f, state, threshold))
        // Beyond longitudinal span -> null
        assertNull(CanvasRulerMath.findNearestLockEdge(900f, 440f, state, threshold))
        // Inactive ruler -> null
        assertNull(CanvasRulerMath.findNearestLockEdge(500f, 442f, state.copy(active = false), threshold))
    }

    @Test
    fun projectPointToEdge_orthogonallyProjectsOnHorizontalVerticalAndDiagonalRuler() {
        // 1. Horizontal ruler (0°)
        val horiz = CanvasRulerState(
            active = true,
            centerX = 500f,
            centerY = 400f,
            angleDeg = 0f,
            halfLengthPx = 350f,
            halfThicknessPx = 30f
        )
        val (hx, hy) = CanvasRulerMath.projectPointToEdge(612f, 445f, horiz, CanvasRulerMath.RulerEdge.POSITIVE)
        assertEquals(612f, hx, 0.01f)
        assertEquals(430f, hy, 0.01f)
        assertEquals(0f, CanvasRulerMath.distanceToLongEdge(hx, hy, horiz, CanvasRulerMath.RulerEdge.POSITIVE), 0.01f)

        // 2. Vertical ruler (90°) -> u = (0, 1), n = (-1, 0), POSITIVE edge at x = 500 - 30 = 470
        val vert = horiz.copy(angleDeg = 90f)
        val (vx, vy) = CanvasRulerMath.projectPointToEdge(455f, 525f, vert, CanvasRulerMath.RulerEdge.POSITIVE)
        assertEquals(470f, vx, 0.01f)
        assertEquals(525f, vy, 0.01f)
        assertEquals(0f, CanvasRulerMath.distanceToLongEdge(vx, vy, vert, CanvasRulerMath.RulerEdge.POSITIVE), 0.01f)

        // 3. Diagonal ruler (45°): verify projected point lies strictly on edge and displacement is orthogonal to tangent
        val diag = horiz.copy(angleDeg = 45f)
        val rawX = 620f
        val rawY = 490f
        val (dx, dy) = CanvasRulerMath.projectPointToEdge(rawX, rawY, diag, CanvasRulerMath.RulerEdge.NEGATIVE)
        assertEquals(0f, CanvasRulerMath.distanceToLongEdge(dx, dy, diag, CanvasRulerMath.RulerEdge.NEGATIVE), 0.01f)
        val ux = cos(Math.toRadians(45.0)).toFloat()
        val uy = sin(Math.toRadians(45.0)).toFloat()
        val dotWithTangent = (dx - rawX) * ux + (dy - rawY) * uy
        assertTrue("Projection vector must be orthogonal to ruler tangent", abs(dotWithTangent) < 0.01f)
    }

    @Test
    fun isPointInsideRulerBody_partitionsInteriorFromExteriorAndInactive() {
        val state = CanvasRulerState(
            active = true,
            centerX = 500f,
            centerY = 400f,
            angleDeg = 0f,
            halfLengthPx = 300f,
            halfThicknessPx = 52f // 26dp at 2x density
        )

        // Midline and interior points (including former 2dp midline band) are inside ruler body
        assertTrue(CanvasRulerMath.isPointInsideRulerBody(500f, 400f, state))
        assertTrue(CanvasRulerMath.isPointInsideRulerBody(500f, 402f, state))
        assertTrue(CanvasRulerMath.isPointInsideRulerBody(500f, 452f, state))
        assertTrue(CanvasRulerMath.isPointInsideRulerBody(800f, 348f, state))

        // Exterior long-edge snap band and beyond short ends are outside ruler body
        assertFalse(CanvasRulerMath.isPointInsideRulerBody(500f, 453f, state))
        assertFalse(CanvasRulerMath.isPointInsideRulerBody(500f, 347f, state))
        assertFalse(CanvasRulerMath.isPointInsideRulerBody(801f, 400f, state))
        assertFalse(CanvasRulerMath.isPointInsideRulerBody(199f, 400f, state))

        // Inactive ruler always returns false
        assertFalse(CanvasRulerMath.isPointInsideRulerBody(500f, 400f, state.copy(active = false)))
    }

    @Test
    fun projectPointToEdge_clampsLongitudinalProjectionToHalfLengthPx() {
        // Horizontal ruler spanning x in [150, 850], POSITIVE edge at y = 430
        val horiz = CanvasRulerState(
            active = true,
            centerX = 500f,
            centerY = 400f,
            angleDeg = 0f,
            halfLengthPx = 350f,
            halfThicknessPx = 30f
        )
        val (rightX, rightY) = CanvasRulerMath.projectPointToEdge(1200f, 455f, horiz, CanvasRulerMath.RulerEdge.POSITIVE)
        assertEquals(850f, rightX, 0.01f)
        assertEquals(430f, rightY, 0.01f)

        val (leftX, leftY) = CanvasRulerMath.projectPointToEdge(-200f, 345f, horiz, CanvasRulerMath.RulerEdge.NEGATIVE)
        assertEquals(150f, leftX, 0.01f)
        assertEquals(370f, leftY, 0.01f)

        // Diagonal 45° ruler: far-off point must stay clamped to [-halfLengthPx, halfLengthPx]
        val diag = horiz.copy(angleDeg = 45f)
        val (diagX, diagY) = CanvasRulerMath.projectPointToEdge(1500f, 1500f, diag, CanvasRulerMath.RulerEdge.POSITIVE)
        val (clampedAlong, clampedAcross) = CanvasRulerMath.toLocalCoords(diagX, diagY, diag)
        assertEquals(350f, clampedAlong, 0.05f)
        assertEquals(30f, clampedAcross, 0.05f)
    }

    @Test
    fun isTwoFingerGestureHittingRuler_arbitratesRulerVsCanvasPinch() {
        val state = CanvasRulerState(
            active = true,
            centerX = 500f,
            centerY = 500f,
            angleDeg = 0f,
            halfLengthPx = 300f,
            halfThicknessPx = 30f
        )
        val padding = 28f

        // Both fingers directly on ruler -> true
        assertTrue(
            CanvasRulerMath.isTwoFingerGestureHittingRuler(420f, 500f, 580f, 500f, state, padding)
        )
        // One finger on ruler, second slightly outside but midpoint on ruler -> true
        assertTrue(
            CanvasRulerMath.isTwoFingerGestureHittingRuler(480f, 500f, 540f, 570f, state, padding)
        )
        // Both fingers far outside (e.g. top-left canvas pinch) -> false
        assertFalse(
            CanvasRulerMath.isTwoFingerGestureHittingRuler(100f, 100f, 220f, 180f, state, padding)
        )
        // Wide canvas pinch straddling the ruler (top and bottom of screen) -> false
        assertFalse(
            CanvasRulerMath.isTwoFingerGestureHittingRuler(500f, 120f, 500f, 880f, state, padding)
        )
        // Inactive ruler -> false
        assertFalse(
            CanvasRulerMath.isTwoFingerGestureHittingRuler(420f, 500f, 580f, 500f, state.copy(active = false), padding)
        )
    }

    @Test
    fun viewportCoordinateMapping_roundTripsDeterministicallyAcrossZoomAndPan() {
        val cases = listOf(
            Triple(1.0f, 0f, 0f),
            Triple(2.5f, -320f, 140f),
            Triple(0.5f, 200f, -80f),
            Triple(5.0f, -1200f, -900f)
        )
        for ((scale, ox, oy) in cases) {
            val worldX = 412.5f
            val worldY = 638.25f
            val (sx, sy) = CanvasRulerMath.canvasToScreenPoint(worldX, worldY, scale, ox, oy)
            assertEquals(worldX * scale + ox, sx, 0.001f)
            assertEquals(worldY * scale + oy, sy, 0.001f)

            val (roundX, roundY) = CanvasRulerMath.screenToCanvasPoint(sx, sy, scale, ox, oy)
            assertEquals(worldX, roundX, 0.01f)
            assertEquals(worldY, roundY, 0.01f)
        }
    }

    @Test
    fun projectStateToScreen_alignsCenterToViewportAndClampsDimensionsAtExtremeZoom() {
        val density = 3.0f
        val world = CanvasRulerMath.createDefaultState(
            viewWidth = 800f,
            viewHeight = 1000f,
            density = density,
            active = true
        )

        // 1. Identity viewport preserves world geometry exactly
        val identity = CanvasRulerMath.projectStateToScreen(
            worldState = world,
            viewScale = 1f,
            offsetX = 0f,
            offsetY = 0f,
            density = density,
            viewWidth = 800f,
            viewHeight = 1000f
        )
        assertEquals(world, identity)

        // 2. Extreme zoom-in (8x) projects center accurately and clamps thickness & halfLength
        val zoomedIn = CanvasRulerMath.projectStateToScreen(
            worldState = world,
            viewScale = 8.0f,
            offsetX = -1200f,
            offsetY = -1500f,
            density = density,
            viewWidth = 800f,
            viewHeight = 1000f
        )
        assertEquals(world.centerX * 8.0f - 1200f, zoomedIn.centerX, 0.01f)
        assertEquals(world.centerY * 8.0f - 1500f, zoomedIn.centerY, 0.01f)
        assertEquals(
            CanvasRulerMath.MAX_RULER_HALF_THICKNESS_DP * density,
            zoomedIn.halfThicknessPx,
            0.01f
        )
        assertEquals(
            1000f * CanvasRulerMath.MAX_RULER_HALF_LENGTH_VIEWPORT_RATIO,
            zoomedIn.halfLengthPx,
            0.01f
        )

        // 3. Extreme zoom-out (0.15x) clamps thickness & halfLength to minimum readable/grabbable bounds
        val zoomedOut = CanvasRulerMath.projectStateToScreen(
            worldState = world,
            viewScale = 0.15f,
            offsetX = 320f,
            offsetY = 410f,
            density = density,
            viewWidth = 800f,
            viewHeight = 1000f
        )
        assertEquals(world.centerX * 0.15f + 320f, zoomedOut.centerX, 0.01f)
        assertEquals(world.centerY * 0.15f + 410f, zoomedOut.centerY, 0.01f)
        assertEquals(
            CanvasRulerMath.MIN_RULER_HALF_THICKNESS_DP * density,
            zoomedOut.halfThicknessPx,
            0.01f
        )
        assertEquals(
            CanvasRulerMath.MIN_RULER_HALF_LENGTH_DP * density,
            zoomedOut.halfLengthPx,
            0.01f
        )
    }

    @Test
    fun projectScreenStateToLoupe_preservesWorldEdgeAlignmentAcrossAnglesAndZoom() {
        val density = 3.0f
        val viewScale = 1.75f
        val offsetX = -210f
        val offsetY = -140f
        val loupeCx = 420f
        val loupeCy = 460f
        val magnification = 2.5f

        for (angleDeg in listOf(0f, 37.5f, 45f, 90f, 135f)) {
            val worldRuler = CanvasRulerState(
                active = true,
                centerX = 360f,
                centerY = 340f,
                angleDeg = angleDeg,
                halfLengthPx = 320f,
                halfThicknessPx = 32f
            )
            val mainScreenRuler = CanvasRulerMath.projectStateToScreen(
                worldState = worldRuler,
                viewScale = viewScale,
                offsetX = offsetX,
                offsetY = offsetY,
                density = density,
                viewWidth = 800f,
                viewHeight = 1000f
            )
            val loupeRuler = CanvasRulerMath.projectScreenStateToLoupe(
                screenState = mainScreenRuler,
                loupeCenterX = loupeCx,
                loupeCenterY = loupeCy,
                magnification = magnification
            )

            assertEquals(mainScreenRuler.angleDeg, loupeRuler.angleDeg, 0.0001f)
            assertEquals(mainScreenRuler.halfLengthPx * magnification, loupeRuler.halfLengthPx, 0.01f)
            assertEquals(mainScreenRuler.halfThicknessPx * magnification, loupeRuler.halfThicknessPx, 0.01f)

            for (edge in listOf(CanvasRulerMath.RulerEdge.NEGATIVE, CanvasRulerMath.RulerEdge.POSITIVE)) {
                val (projLoupeX, projLoupeY) = CanvasRulerMath.projectPointToEdge(
                    x = loupeCx + 24f,
                    y = loupeCy - 18f,
                    state = loupeRuler,
                    edge = edge
                )
                val (worldX, worldY) = CanvasZoomMath.mapLoupeTouchToCanvas(
                    touchX = projLoupeX,
                    touchY = projLoupeY,
                    loupeCx = loupeCx,
                    loupeCy = loupeCy,
                    viewScale = viewScale,
                    offsetX = offsetX,
                    offsetY = offsetY,
                    magnification = magnification
                )
                val (backMainScreenX, backMainScreenY) = CanvasRulerMath.canvasToScreenPoint(
                    canvasX = worldX,
                    canvasY = worldY,
                    viewScale = viewScale,
                    offsetX = offsetX,
                    offsetY = offsetY
                )
                val distToMainEdge = CanvasRulerMath.distanceToLongEdge(
                    x = backMainScreenX,
                    y = backMainScreenY,
                    state = mainScreenRuler,
                    edge = edge
                )
                assertEquals(
                    "Loupe projected $edge edge at angle $angleDeg must map back to exact main-viewport ruler edge",
                    0f,
                    distToMainEdge,
                    0.02f
                )
            }
        }
    }
}
