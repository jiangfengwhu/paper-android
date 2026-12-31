package com.example.engine3d

import android.content.Context
import android.graphics.Color
import android.opengl.Matrix
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.JournalEntity
import com.example.data.model.PaperTemplate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CurvedSpineMeshTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun vertexPos(verts: FloatArray, index: Int): FloatArray =
        floatArrayOf(verts[index * 8], verts[index * 8 + 1], verts[index * 8 + 2])

    private fun vertexNormal(verts: FloatArray, index: Int): FloatArray =
        floatArrayOf(verts[index * 8 + 3], verts[index * 8 + 4], verts[index * 8 + 5])

    private fun vertexUv(verts: FloatArray, index: Int): FloatArray =
        floatArrayOf(verts[index * 8 + 6], verts[index * 8 + 7])

    private fun cross(a: FloatArray, b: FloatArray): FloatArray = floatArrayOf(
        a[1] * b[2] - a[2] * b[1],
        a[2] * b[0] - a[0] * b[2],
        a[0] * b[1] - a[1] * b[0]
    )

    private fun sub(a: FloatArray, b: FloatArray): FloatArray = floatArrayOf(
        a[0] - b[0],
        a[1] - b[1],
        a[2] - b[2]
    )

    private fun dot(a: FloatArray, b: FloatArray): Float =
        a[0] * b[0] + a[1] * b[1] + a[2] * b[2]

    private fun length(v: FloatArray): Float =
        sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])

    private fun mulMat3Vec3(m: FloatArray, x: Float, y: Float, z: Float): FloatArray = floatArrayOf(
        m[0] * x + m[3] * y + m[6] * z,
        m[1] * x + m[4] * y + m[7] * z,
        m[2] * x + m[5] * y + m[8] * z
    )

    @Test
    fun `curved spine mesh builds expected vertex and index counts with valid index bounds`() {
        val mesh = RoundedThickCardMesh(anchorRightEdge = false)
        val data = mesh.buildSpineMeshData()
        val s = RoundedThickCardMesh.DEFAULT_SPINE_SEGMENTS

        assertTrue("Default spine segments should be in 8..12", s in 8..12)
        assertEquals(s, data.segments)

        val expectedWallVerts = (s + 1) * 2
        val expectedCapVerts = 1 + (s + 1)
        val expectedTotalVerts = expectedWallVerts + expectedCapVerts * 2
        assertEquals(expectedWallVerts, data.wallVertexCount)
        assertEquals(expectedTotalVerts * 8, data.vertices.size)

        val expectedWallIndices = s * 6
        val expectedCapIndices = s * 3
        assertEquals(expectedWallIndices, data.wallIndexCount)
        assertEquals(expectedCapIndices, data.topCapIndexCount)
        assertEquals(expectedCapIndices, data.bottomCapIndexCount)
        assertEquals(expectedWallIndices + expectedCapIndices * 2, data.indices.size)
        assertEquals(0, data.indices.size % 3)

        for (rawIdx in data.indices) {
            val idx = rawIdx.toInt()
            assertTrue("Index $idx out of bounds [0, $expectedTotalVerts)", idx in 0 until expectedTotalVerts)
        }
        assertTrue("All vertex attributes must be finite", data.vertices.all { it.isFinite() })
    }

    @Test
    fun `curved spine wall has monotonic Z, smooth outward unit normals, and exact cover tangency`() {
        val mesh = RoundedThickCardMesh(anchorRightEdge = false, spineSegments = 10)
        val data = mesh.buildSpineMeshData()
        val s = data.segments

        var prevZ = Float.NEGATIVE_INFINITY
        var prevNz = Float.NEGATIVE_INFINITY
        for (i in 0..s) {
            val bIdx = i * 2
            val tIdx = i * 2 + 1
            val pb = vertexPos(data.vertices, bIdx)
            val pt = vertexPos(data.vertices, tIdx)
            val nb = vertexNormal(data.vertices, bIdx)
            val nt = vertexNormal(data.vertices, tIdx)
            val ub = vertexUv(data.vertices, bIdx)
            val ut = vertexUv(data.vertices, tIdx)

            assertEquals("Bottom y must be -0.5", -0.5f, pb[1], 1e-6f)
            assertEquals("Top y must be +0.5", 0.5f, pt[1], 1e-6f)
            assertEquals("Bottom and top station X must match", pb[0], pt[0], 1e-6f)
            assertEquals("Bottom and top station Z must match", pb[2], pt[2], 1e-6f)

            // Outward bulge in -X direction for anchorRightEdge = false
            assertTrue("Spine must bulge toward -X (x <= 0)", pb[0] <= 1e-6f)
            assertTrue("Z must increase monotonically along arc", pb[2] > prevZ)
            prevZ = pb[2]

            // Unit outward normal (nx, 0, nz)
            assertEquals("Wall normal Y must be 0", 0f, nb[1], 1e-6f)
            assertEquals("Top and bottom station normals must match", nb[0], nt[0], 1e-6f)
            assertEquals("Top and bottom station normals must match", nb[2], nt[2], 1e-6f)
            assertEquals("Wall normal must be unit length", 1f, length(nb), 1e-5f)
            assertTrue("Normal nx must point outward (<= 0)", nb[0] <= 1e-6f)
            assertTrue("Normal nz must increase monotonically from -1 to +1", nb[2] > prevNz)
            prevNz = nb[2]

            // UVs span [0, 1] across thickness and [0, 1] vertically
            val expectedU = i.toFloat() / s.toFloat()
            assertEquals(expectedU, ub[0], 1e-6f)
            assertEquals(1f, ub[1], 1e-6f)
            assertEquals(expectedU, ut[0], 1e-6f)
            assertEquals(0f, ut[1], 1e-6f)
        }

        // Exact flush endpoints at x = 0, z = ±0.5 with cover-tangent normals (0, 0, ±1)
        val startPos = vertexPos(data.vertices, 0)
        val endPos = vertexPos(data.vertices, s * 2)
        val startNorm = vertexNormal(data.vertices, 0)
        val endNorm = vertexNormal(data.vertices, s * 2)
        val midPos = vertexPos(data.vertices, (s / 2) * 2)
        val midNorm = vertexNormal(data.vertices, (s / 2) * 2)

        assertEquals(0f, startPos[0], 1e-6f)
        assertEquals(-0.5f, startPos[2], 1e-6f)
        assertEquals(0f, startNorm[0], 1e-5f)
        assertEquals(-1f, startNorm[2], 1e-5f)

        assertEquals(0f, endPos[0], 1e-6f)
        assertEquals(0.5f, endPos[2], 1e-6f)
        assertEquals(0f, endNorm[0], 1e-5f)
        assertEquals(1f, endNorm[2], 1e-5f)

        assertEquals(-data.bulgeNorm, midPos[0], 1e-5f)
        assertEquals(0f, midPos[2], 1e-5f)
        assertEquals(-1f, midNorm[0], 1e-5f)
        assertEquals(0f, midNorm[2], 1e-5f)

        // Verify non-uniform world scaling via computeNormalMatrix preserves tangency & exact outward normals
        val model = FloatArray(16)
        val inv = FloatArray(16)
        val normalMat = FloatArray(9)
        val thickness = 0.34f
        val spineParams = Paper3DTextureView.computeSpineTransformParams(
            thickness = thickness,
            boardDepth = thickness * 0.115f,
            coverOpenT = 0f,
            directToFan = false
        )
        Matrix.setIdentityM(model, 0)
        Matrix.scaleM(model, 0, spineParams.scaleX, 2.1f, spineParams.scaleZ)
        assertTrue(Paper3DTextureView.computeNormalMatrix(model, inv, normalMat))

        val worldStartN = mulMat3Vec3(normalMat, startNorm[0], startNorm[1], startNorm[2])
        val worldMidN = mulMat3Vec3(normalMat, midNorm[0], midNorm[1], midNorm[2])
        val worldEndN = mulMat3Vec3(normalMat, endNorm[0], endNorm[1], endNorm[2])
        assertEquals(0f, worldStartN[0] / length(worldStartN), 1e-5f)
        assertEquals(-1f, worldStartN[2] / length(worldStartN), 1e-5f)
        assertEquals(-1f, worldMidN[0] / length(worldMidN), 1e-5f)
        assertEquals(0f, worldMidN[2] / length(worldMidN), 1e-5f)
        assertEquals(0f, worldEndN[0] / length(worldEndN), 1e-5f)
        assertEquals(1f, worldEndN[2] / length(worldEndN), 1e-5f)
    }

    @Test
    fun `top and bottom spine end caps are watertight, outward CCW, and carry exact vertical normals`() {
        listOf(false, true).forEach { anchorRight ->
            val mesh = RoundedThickCardMesh(anchorRightEdge = anchorRight, spineSegments = 10)
            val data = mesh.buildSpineMeshData()
            val s = data.segments

            // Top cap center & rim match wall top vertices strictly
            val topCenter = vertexPos(data.vertices, data.topCapVertexOffset)
            assertEquals(0f, topCenter[0], 1e-6f)
            assertEquals(0.5f, topCenter[1], 1e-6f)
            assertEquals(0f, topCenter[2], 1e-6f)

            val botCenter = vertexPos(data.vertices, data.bottomCapVertexOffset)
            assertEquals(0f, botCenter[0], 1e-6f)
            assertEquals(-0.5f, botCenter[1], 1e-6f)
            assertEquals(0f, botCenter[2], 1e-6f)

            for (i in 0..s) {
                val wallBot = vertexPos(data.vertices, i * 2)
                val wallTop = vertexPos(data.vertices, i * 2 + 1)
                val topRim = vertexPos(data.vertices, data.topCapVertexOffset + 1 + i)
                val botRim = vertexPos(data.vertices, data.bottomCapVertexOffset + 1 + i)
                val topN = vertexNormal(data.vertices, data.topCapVertexOffset + 1 + i)
                val botN = vertexNormal(data.vertices, data.bottomCapVertexOffset + 1 + i)

                assertEquals(wallTop[0], topRim[0], 1e-6f)
                assertEquals(wallTop[1], topRim[1], 1e-6f)
                assertEquals(wallTop[2], topRim[2], 1e-6f)
                assertEquals(wallBot[0], botRim[0], 1e-6f)
                assertEquals(wallBot[1], botRim[1], 1e-6f)
                assertEquals(wallBot[2], botRim[2], 1e-6f)

                assertEquals(0f, topN[0], 1e-6f)
                assertEquals(1f, topN[1], 1e-6f)
                assertEquals(0f, topN[2], 1e-6f)

                assertEquals(0f, botN[0], 1e-6f)
                assertEquals(-1f, botN[1], 1e-6f)
                assertEquals(0f, botN[2], 1e-6f)
            }

            // Verify every triangle in wall, top cap, and bottom cap has outward CCW winding
            for (t in 0 until data.indices.size step 3) {
                val i0 = data.indices[t].toInt()
                val i1 = data.indices[t + 1].toInt()
                val i2 = data.indices[t + 2].toInt()
                val p0 = vertexPos(data.vertices, i0)
                val p1 = vertexPos(data.vertices, i1)
                val p2 = vertexPos(data.vertices, i2)
                val faceN = cross(sub(p1, p0), sub(p2, p0))
                val area2 = length(faceN)
                assertTrue("Triangle at index $t (anchorRight=$anchorRight) must be non-degenerate", area2 > 1e-6f)

                val avgN = floatArrayOf(
                    (vertexNormal(data.vertices, i0)[0] + vertexNormal(data.vertices, i1)[0] + vertexNormal(data.vertices, i2)[0]) / 3f,
                    (vertexNormal(data.vertices, i0)[1] + vertexNormal(data.vertices, i1)[1] + vertexNormal(data.vertices, i2)[1]) / 3f,
                    (vertexNormal(data.vertices, i0)[2] + vertexNormal(data.vertices, i1)[2] + vertexNormal(data.vertices, i2)[2]) / 3f
                )
                assertTrue(
                    "Triangle at index $t (anchorRight=$anchorRight) must be outward CCW",
                    dot(faceN, avgN) > 0f
                )
            }
        }
    }

    @Test
    fun `curved spine mesh is strictly symmetric between anchorRightEdge false and true`() {
        val leftSpineMesh = RoundedThickCardMesh(anchorRightEdge = false, spineSegments = 10)
        val rightSpineMesh = RoundedThickCardMesh(anchorRightEdge = true, spineSegments = 10)
        val left = leftSpineMesh.buildSpineMeshData()
        val right = rightSpineMesh.buildSpineMeshData()

        assertEquals(left.vertices.size, right.vertices.size)
        assertEquals(left.indices.size, right.indices.size)

        val s = left.segments
        for (i in 0..s) {
            val lPos = vertexPos(left.vertices, i * 2)
            val lNorm = vertexNormal(left.vertices, i * 2)
            val lUv = vertexUv(left.vertices, i * 2)

            // Station i on anchorRightEdge=false corresponds to station (s - i) on anchorRightEdge=true
            // with mirrored X and mirrored nx, identical Z and nz!
            val rMirrorIdx = (s - i) * 2
            val rPos = vertexPos(right.vertices, rMirrorIdx)
            val rNorm = vertexNormal(right.vertices, rMirrorIdx)
            val rSameUv = vertexUv(right.vertices, i * 2)

            assertEquals("Mirrored X position at station $i", -lPos[0], rPos[0], 1e-6f)
            assertEquals("Matching Z position at station $i", lPos[2], rPos[2], 1e-6f)
            assertEquals("Mirrored nx normal at station $i", -lNorm[0], rNorm[0], 1e-6f)
            assertEquals("Matching nz normal at station $i", lNorm[2], rNorm[2], 1e-6f)
            assertEquals("Consistent UV.x parameterization at station $i", lUv[0], rSameUv[0], 1e-6f)
        }
    }

    @Test
    fun `computeSpineTransformParams stays tangent when closed and clears rotating front cover while opening`() {
        val thickness = 0.36f
        val boardDepth = (thickness * 0.115f).coerceAtLeast(0.022f)

        // 1. Closed book: exact [-thickness/2, +thickness/2] Z span and proportional outward bulge
        val closed = Paper3DTextureView.computeSpineTransformParams(
            thickness = thickness,
            boardDepth = boardDepth,
            coverOpenT = 0f,
            directToFan = false
        )
        assertEquals(0f, closed.centerZ, 1e-6f)
        assertEquals(thickness, closed.scaleZ, 1e-6f)
        assertEquals(thickness * Paper3DTextureView.SPINE_BULGE_SCALE_RATIO, closed.scaleX, 1e-6f)
        assertEquals(-thickness * 0.5f, closed.centerZ - closed.scaleZ * 0.5f, 1e-6f)
        assertEquals(thickness * 0.5f, closed.centerZ + closed.scaleZ * 0.5f, 1e-6f)

        // 2. Across coverOpenT in [0, 1] for both Grid & directToFan transitions:
        //    - Back anchor always remains sealed at -thickness/2
        //    - Scale remains well-conditioned (non-singular)
        //    - Once cover opens past 90 deg (coverOpenT >= 0.55), spine front Z stays strictly behind the rotated front cover
        listOf(false, true).forEach { directToFan ->
            val maxOpenRad = if (directToFan) {
                PI.toFloat() - Math.toRadians(Unified3DSceneController.BOOK_OPEN_HANDOFF_ELEV_DEG.toDouble()).toFloat()
            } else {
                PI.toFloat() * 0.967f
            }
            for (step in 0..20) {
                val openT = step / 20f
                val p = Paper3DTextureView.computeSpineTransformParams(thickness, boardDepth, openT, directToFan)
                val zBack = p.centerZ - p.scaleZ * 0.5f
                val zFront = p.centerZ + p.scaleZ * 0.5f
                assertEquals("Back anchor must stay sealed at -thickness/2", -thickness * 0.5f, zBack, 1e-5f)
                assertTrue("scaleX must stay strictly positive", p.scaleX >= 0.01f)
                assertTrue("scaleZ must stay strictly positive", p.scaleZ >= 0.02f)

                val openTheta = openT * maxOpenRad
                if (openTheta >= PI.toFloat() * 0.52f) {
                    val frontBoardZ = Math3D.lerp(
                        thickness * 0.5f - boardDepth * 0.5f,
                        0f,
                        if (directToFan) openT else 0f
                    )
                    // Minimum Z of the rotated front cover at x <= localSpineX occurs at lx = 0, lz = +boardDepth/2
                    val minCoverZ = frontBoardZ + (boardDepth * 0.5f) * cos(openTheta)
                    assertTrue(
                        "Spine zFront ($zFront) must stay behind rotated front cover ($minCoverZ) at openT=$openT directToFan=$directToFan",
                        zFront <= minCoverZ + 1e-4f
                    )
                }
            }
        }
    }

    @Test
    fun `CoverBitmapFactory softens static 2D spineSheen highlight while preserving debossed hinge groove`() {
        assertTrue(
            "Static 2D spine highlight alpha should be restrained so 3D normals lead cloth shading",
            CoverBitmapFactory.SPINE_SHEEN_HIGHLIGHT_ALPHA <= 12
        )
        assertTrue(
            "Hinge-side shadow should stay stronger than static highlight to preserve crease definition",
            CoverBitmapFactory.SPINE_SHEEN_HINGE_SHADOW_ALPHA > CoverBitmapFactory.SPINE_SHEEN_HIGHLIGHT_ALPHA
        )

        val journal = JournalEntity(
            id = "j-spine-sheen",
            title = "",
            coverType = "BUILTIN",
            coverValue = "cloth_indigo",
            defaultTemplate = PaperTemplate.PURE_WHITE.name,
            sortOrder = 0,
            createdAt = 1000L,
            updatedAt = 1000L
        )
        val bmp = CoverBitmapFactory.renderJournalCover(context, journal, width = 256, height = 350)
        try {
            val midY = bmp.height / 2
            val spineW = (bmp.width * 0.095f).toInt()
            // Sample across the cloth strip (u in [0.018, 0.073] -> x in [5, 18]) and verify restrained luminance swing
            var minLum = 255f
            var maxLum = 0f
            for (x in (bmp.width * 0.02f).toInt()..(bmp.width * 0.07f).toInt()) {
                val c = bmp.getPixel(x, midY)
                val lum = 0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)
                if (lum < minLum) minLum = lum
                if (lum > maxLum) maxLum = lum
            }
            assertTrue(
                "2D baked luminance swing across sampled spine strip (${maxLum - minLum}) should stay subtle (< 18)",
                (maxLum - minLum) < 18f
            )

            // Verify debossed hinge groove right at panelLeft (x = spineW + 1) is visibly darker than adjacent panel interior
            val hingePixel = bmp.getPixel(spineW + 1, midY)
            val panelPixel = bmp.getPixel(spineW + 12, midY)
            val hingeLum = 0.299f * Color.red(hingePixel) + 0.587f * Color.green(hingePixel) + 0.114f * Color.blue(hingePixel)
            val panelLum = 0.299f * Color.red(panelPixel) + 0.587f * Color.green(panelPixel) + 0.114f * Color.blue(panelPixel)
            assertTrue(
                "Debossed hinge groove ($hingeLum) must remain darker than adjacent cover panel ($panelLum)",
                hingeLum < panelLum - 4f
            )
        } finally {
            bmp.recycle()
        }
    }
}
