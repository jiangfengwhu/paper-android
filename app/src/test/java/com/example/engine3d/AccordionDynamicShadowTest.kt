package com.example.engine3d

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AccordionDynamicShadowTest {

    @Test
    fun computeAccordionWingContactShadow_scalesWithDepthSpacingAndAngleAndZeroesOnTurnOrZoom() {
        // Active spread (depth 0), turning panels, and Canvas handoff zoom must stay strictly 0
        assertEquals(
            0f,
            Paper3DTextureView.computeAccordionWingContactShadow(
                stackDepth = 0f,
                elevationDeg = 12f,
                adjacentSpacingNorm = 0.2f,
                unfoldProgress = 1f,
                isTurningPanel = false,
                zoomP = 0f
            ),
            1e-6f
        )
        assertEquals(
            0f,
            Paper3DTextureView.computeAccordionWingContactShadow(
                stackDepth = 2.0f,
                elevationDeg = 36f,
                adjacentSpacingNorm = 0.2f,
                unfoldProgress = 1f,
                isTurningPanel = true,
                zoomP = 0f
            ),
            1e-6f
        )
        assertEquals(
            0f,
            Paper3DTextureView.computeAccordionWingContactShadow(
                stackDepth = 2.0f,
                elevationDeg = 36f,
                adjacentSpacingNorm = 0.2f,
                unfoldProgress = 1f,
                isTurningPanel = false,
                zoomP = 0.25f
            ),
            1e-6f
        )

        // Tighter spacing produces stronger inter-card contact shadow than wide spacing
        val tightShadow = Paper3DTextureView.computeAccordionWingContactShadow(
            stackDepth = 2.0f,
            elevationDeg = 24f,
            adjacentSpacingNorm = 0.10f,
            unfoldProgress = 1f
        )
        val wideShadow = Paper3DTextureView.computeAccordionWingContactShadow(
            stackDepth = 2.0f,
            elevationDeg = 24f,
            adjacentSpacingNorm = 0.90f,
            unfoldProgress = 1f
        )
        assertTrue("Tighter spacing ($tightShadow) should cast deeper contact shadow than wide ($wideShadow)", tightShadow > wideShadow)

        // Steeper fold angle deepens wing contact shadow
        val flatAngleShadow = Paper3DTextureView.computeAccordionWingContactShadow(
            stackDepth = 2.0f,
            elevationDeg = 8f,
            adjacentSpacingNorm = 0.5f,
            unfoldProgress = 1f
        )
        val steepAngleShadow = Paper3DTextureView.computeAccordionWingContactShadow(
            stackDepth = 2.0f,
            elevationDeg = 48f,
            adjacentSpacingNorm = 0.5f,
            unfoldProgress = 1f
        )
        assertTrue("Steeper fold ($steepAngleShadow) should exceed shallow fold ($flatAngleShadow)", steepAngleShadow > flatAngleShadow)

        // All values stay strictly bounded in [0, 1.15]
        for (depth in listOf(0f, 0.5f, 1f, 3f, 6f)) {
            for (angle in listOf(0f, 15f, 45f, 85f)) {
                val shadow = Paper3DTextureView.computeAccordionWingContactShadow(
                    stackDepth = depth,
                    elevationDeg = angle,
                    adjacentSpacingNorm = 0f,
                    unfoldProgress = 0.2f
                )
                assertTrue("Shadow $shadow must be finite", shadow.isFinite())
                assertTrue("Shadow $shadow must be in [0, 1.15]", shadow in 0f..1.15f)
            }
        }
    }

    @Test
    fun computeAccordionCastShadowParams_respondsToTurnArcAndVanishesAtRestOrCanvasZoom() {
        val atRest = Paper3DTextureView.computeAccordionCastShadowParams(
            activeInteriorAngleDeg = 163f,
            frac = 0f,
            unfoldProgress = 1f,
            mountainRidgeLift = 0.1f,
            zoomP = 0f
        )
        val midTurn = Paper3DTextureView.computeAccordionCastShadowParams(
            activeInteriorAngleDeg = 112f,
            frac = 0.5f,
            unfoldProgress = 1f,
            mountainRidgeLift = 0.85f,
            zoomP = 0f
        )
        val inCanvasZoom = Paper3DTextureView.computeAccordionCastShadowParams(
            activeInteriorAngleDeg = 112f,
            frac = 0.5f,
            unfoldProgress = 1f,
            mountainRidgeLift = 0.85f,
            zoomP = 0.85f
        )

        assertEquals("At settled rest, turning-ridge cast shadow should vanish cleanly", 0f, atRest.ridgeCastShadowAlpha, 1e-5f)
        assertTrue("Mid-turn ridge shadow (${midTurn.ridgeCastShadowAlpha}) should be visibly positive", midTurn.ridgeCastShadowAlpha in 0.10f..0.34f)
        assertTrue("Mid-turn desk shadow (${midTurn.deskShadowAlpha}) should deepen over rest (${atRest.deskShadowAlpha})", midTurn.deskShadowAlpha > atRest.deskShadowAlpha)
        assertTrue("Higher ridge lift should soften cast shadow", midTurn.ridgeCastShadowSoftness > atRest.ridgeCastShadowSoftness)
        assertEquals("Desk shadow must vanish during Canvas zoom", 0f, inCanvasZoom.deskShadowAlpha, 1e-5f)
        assertEquals("Ridge cast shadow must vanish during Canvas zoom", 0f, inCanvasZoom.ridgeCastShadowAlpha, 1e-5f)
    }

    @Test
    fun computeBookOpenGutterShadow_peaksAtPartialCoverAngleAndStaysBounded() {
        val closed = Paper3DTextureView.computeBookOpenGutterShadow(0f, isInnerFrontCover = false)
        val partialOpen = Paper3DTextureView.computeBookOpenGutterShadow(Math.toRadians(45.0).toFloat(), isInnerFrontCover = false)
        val flatOpen = Paper3DTextureView.computeBookOpenGutterShadow(Math.toRadians(170.0).toFloat(), isInnerFrontCover = false)

        assertEquals(0f, closed, 1e-5f)
        assertTrue("Partial cover angle ($partialOpen) should cast deeper gutter shadow than flat open ($flatOpen)", partialOpen > flatOpen)
        assertTrue("Flat open shadow ($flatOpen) should stay subtle and positive", flatOpen in 0.14f..0.22f)
        assertTrue("All gutter shadows stay <= 0.42", partialOpen <= 0.42f)
    }

    @Test
    fun computeAccordionPanelGutterAo_preservesC0ContinuityAndCanvasZeroInvariant() {
        val restElev = Unified3DSceneController.FAN_ACTIVE_HALF_V_DEG
        val turningRest = Paper3DTextureView.computeAccordionPanelGutterAo(restElev, 0f, isTurningPanel = true)
        val settledRest = Paper3DTextureView.computeAccordionPanelGutterAo(restElev, 0f, isTurningPanel = false)
        assertEquals(settledRest, turningRest, 1e-4f)
        assertEquals(
            0f,
            Paper3DTextureView.computeCanvasTransitionGutterStrength(SceneMode.CANVAS_HANDOFF, 0f, turningRest),
            1e-6f
        )
        assertEquals(
            0f,
            Paper3DTextureView.computeCanvasTransitionGutterStrength(SceneMode.FAN_SPREAD, 0.05f, turningRest),
            1e-6f
        )
    }
}
