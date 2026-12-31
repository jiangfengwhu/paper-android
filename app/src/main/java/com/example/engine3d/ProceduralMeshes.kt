package com.example.engine3d

import android.opengl.GLES30
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Procedural 3D Meshes for the unified OpenGL ES 3.0 scene:
 * - FullScreenQuadMesh: backdrop gradient
 * - CardQuadMesh: flat double-sided textured card (Grid cards, shadows, flat leaves)
 * - RoundedThickCardMesh: watertight 3D extruded rounded-corner thick slab mesh for covers & leaves
 */
class FullScreenQuadMesh {
    private var vao = 0
    private var vbo = 0

    fun init() {
        val verts = floatArrayOf(
            -1f, -1f,
             1f, -1f,
            -1f,  1f,
             1f,  1f
        )
        val buf = allocFloatBuffer(verts)
        val vaos = IntArray(1)
        val vbos = IntArray(1)
        GLES30.glGenVertexArrays(1, vaos, 0)
        GLES30.glGenBuffers(1, vbos, 0)
        vao = vaos[0]; vbo = vbos[0]

        GLES30.glBindVertexArray(vao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, verts.size * 4, buf, GLES30.GL_STATIC_DRAW)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 8, 0)
        GLES30.glBindVertexArray(0)
    }

    fun draw() {
        GLES30.glBindVertexArray(vao)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glBindVertexArray(0)
    }

    fun release() {
        if (vao != 0) GLES30.glDeleteVertexArrays(1, intArrayOf(vao), 0)
        if (vbo != 0) GLES30.glDeleteBuffers(1, intArrayOf(vbo), 0)
        vao = 0; vbo = 0
    }
}

/**
 * Flat unit card in XY plane centered at (0, 0, 0) spanning [-0.5, 0.5] x [-0.5, 0.5],
 * or anchored at left spine [0, 1] x [-0.5, 0.5] when `pivotAtLeftEdge = true`.
 */
class CardQuadMesh(private val pivotAtLeftEdge: Boolean = false) {
    private var vao = 0
    private var vbo = 0

    fun init() {
        val x0 = if (pivotAtLeftEdge) 0f else -0.5f
        val x1 = if (pivotAtLeftEdge) 1f else 0.5f
        // Interleaved: pos(3), normal(3), uv(2) -> 8 floats = 32 bytes
        val verts = floatArrayOf(
            x0, -0.5f, 0f,  0f, 0f, 1f,  0f, 1f,
            x1, -0.5f, 0f,  0f, 0f, 1f,  1f, 1f,
            x0,  0.5f, 0f,  0f, 0f, 1f,  0f, 0f,
            x1,  0.5f, 0f,  0f, 0f, 1f,  1f, 0f
        )
        val buf = allocFloatBuffer(verts)
        val vaos = IntArray(1)
        val vbos = IntArray(1)
        GLES30.glGenVertexArrays(1, vaos, 0)
        GLES30.glGenBuffers(1, vbos, 0)
        vao = vaos[0]; vbo = vbos[0]

        GLES30.glBindVertexArray(vao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, verts.size * 4, buf, GLES30.GL_STATIC_DRAW)
        setupInterleavedAttribs()
        GLES30.glBindVertexArray(0)
    }

    fun draw() {
        GLES30.glBindVertexArray(vao)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glBindVertexArray(0)
    }

    fun release() {
        if (vao != 0) GLES30.glDeleteVertexArrays(1, intArrayOf(vao), 0)
        if (vbo != 0) GLES30.glDeleteBuffers(1, intArrayOf(vbo), 0)
        vao = 0; vbo = 0
    }
}

/**
 * Watertight 3D Extruded Rounded-Corner Thick Slab Mesh for BOTH:
 * 1) Hardbound Book Boards & Recessed Thick Paper Block (flush straight spine at x = 0, rounded right corners, zero seam!)
 * 2) Rigid Thick-Cardstock Accordion / Concertina Leaves (front face, un-mirrored back face, and visible 3D white cardstock side rim!)
 *
 * Coordinate convention:
 * - `anchorRightEdge = false` (Right leaf / Book covers / Turning leaf): x in [0, 1], straight spine at x = 0, rounded corners at x = 1.
 * - `anchorRightEdge = true`  (Left leaf / Left accordion wings):        x in [-1, 0], straight spine at x = 0, rounded corners at x = -1.
 * - y in [-0.5, 0.5], z in [-0.5, +0.5].
 *
 * Exposes separate draw calls (`drawFrontFace`, `drawBackFace`, `drawSideRim`, `drawSpineWall`) so front/back artwork,
 * thick white cardstock side rims, and layered paper-block striations each bind their own exact texture & material cleanly!
 */
class RoundedThickCardMesh(
    private val anchorRightEdge: Boolean = false,
    private val cornerRadiusNorm: Float = 0.068f,
    private val cornerSegments: Int = 6,
    private val aspectRatio: Float = 1f,
    private val cornerRadiusYNorm: Float? = null,
    private val spineSegments: Int = DEFAULT_SPINE_SEGMENTS,
    private val spineBulgeNorm: Float = DEFAULT_SPINE_BULGE_NORM
) {
    companion object {
        const val DEFAULT_SPINE_SEGMENTS = 10
        const val DEFAULT_SPINE_BULGE_NORM = 0.5f
    }

    internal data class PerimeterProfile(
        val x: FloatArray,
        val y: FloatArray,
        val nx: FloatArray,
        val ny: FloatArray,
        val rx: Float,
        val ry: Float
    )

    internal data class SpineMeshData(
        val vertices: FloatArray,
        val indices: ShortArray,
        val segments: Int,
        val bulgeNorm: Float,
        val wallVertexCount: Int,
        val topCapVertexOffset: Int,
        val bottomCapVertexOffset: Int,
        val wallIndexCount: Int,
        val topCapIndexCount: Int,
        val bottomCapIndexCount: Int
    )

    private var frontVao = 0; private var frontVbo = 0; private var frontIbo = 0; private var frontIndexCount = 0
    private var backVao = 0; private var backVbo = 0; private var backIbo = 0; private var backIndexCount = 0
    private var rimVao = 0; private var rimVbo = 0; private var rimIbo = 0; private var rimIndexCount = 0
    private var spineVao = 0; private var spineVbo = 0; private var spineIbo = 0; private var spineIndexCount = 0

    internal fun buildPerimeterProfile(): PerimeterProfile {
        // Build CCW 2D perimeter profile in XY plane (starting at spine bottom -> outer bottom -> rounded corners -> outer top -> spine top)
        val safeAspect = aspectRatio.takeIf { it.isFinite() && it > 0f }?.coerceIn(0.25f, 4.0f) ?: 1f
        val rx = cornerRadiusNorm.coerceIn(0.01f, 0.22f)
        val ry = (cornerRadiusYNorm ?: (rx * safeAspect)).coerceIn(0.01f, 0.22f)
        val perimX = ArrayList<Float>(cornerSegments * 2 + 6)
        val perimY = ArrayList<Float>(cornerSegments * 2 + 6)
        val perimNx = ArrayList<Float>(cornerSegments * 2 + 6)
        val perimNy = ArrayList<Float>(cornerSegments * 2 + 6)

        fun addArcPoint(cx: Float, cy: Float, angle: Float) {
            val ca = cos(angle)
            val sa = sin(angle)
            perimX.add(cx + ca * rx)
            perimY.add(cy + sa * ry)
            val rawNx = ca / rx
            val rawNy = sa / ry
            val nLen = sqrt(rawNx * rawNx + rawNy * rawNy).coerceAtLeast(1e-5f)
            perimNx.add(rawNx / nLen)
            perimNy.add(rawNy / nLen)
        }

        if (!anchorRightEdge) {
            // Spans x in [0, 1], straight spine at x = 0, rounded corners at x = 1
            // 0: Spine bottom (0, -0.5)
            perimX.add(0f); perimY.add(-0.5f); perimNx.add(0f); perimNy.add(-1f)
            // Bottom-right rounded corner arc: angle -90° -> 0°
            val brCx = 1f - rx; val brCy = -0.5f + ry
            for (i in 0..cornerSegments) {
                val a = (-PI * 0.5 + (PI * 0.5) * i / cornerSegments).toFloat()
                addArcPoint(brCx, brCy, a)
            }
            // Top-right rounded corner arc: angle 0° -> +90°
            val trCx = 1f - rx; val trCy = 0.5f - ry
            for (i in 0..cornerSegments) {
                val a = ((PI * 0.5) * i / cornerSegments).toFloat()
                addArcPoint(trCx, trCy, a)
            }
            // Spine top (0, +0.5)
            perimX.add(0f); perimY.add(0.5f); perimNx.add(0f); perimNy.add(1f)
        } else {
            // Spans x in [-1, 0], straight spine at x = 0, rounded corners at x = -1
            // Start at spine top (0, +0.5) and go CCW around top-left & bottom-left to spine bottom (0, -0.5)
            perimX.add(0f); perimY.add(0.5f); perimNx.add(0f); perimNy.add(1f)
            // Top-left rounded corner arc: angle +90° -> +180°
            val tlCx = -1f + rx; val tlCy = 0.5f - ry
            for (i in 0..cornerSegments) {
                val a = (PI * 0.5 + (PI * 0.5) * i / cornerSegments).toFloat()
                addArcPoint(tlCx, tlCy, a)
            }
            // Bottom-left rounded corner arc: angle +180° -> +270°
            val blCx = -1f + rx; val blCy = -0.5f + ry
            for (i in 0..cornerSegments) {
                val a = (PI + (PI * 0.5) * i / cornerSegments).toFloat()
                addArcPoint(blCx, blCy, a)
            }
            // Spine bottom (0, -0.5)
            perimX.add(0f); perimY.add(-0.5f); perimNx.add(0f); perimNy.add(-1f)
        }

        return PerimeterProfile(
            x = perimX.toFloatArray(),
            y = perimY.toFloatArray(),
            nx = perimNx.toFloatArray(),
            ny = perimNy.toFloatArray(),
            rx = rx,
            ry = ry
        )
    }

    internal fun buildSpineMeshData(): SpineMeshData {
        val segs = spineSegments.coerceIn(4, 32)
        val bulge = spineBulgeNorm.takeIf { it.isFinite() }?.coerceIn(0.05f, 0.5f) ?: DEFAULT_SPINE_BULGE_NORM
        val outSign = if (!anchorRightEdge) -1f else 1f
        val stationCount = segs + 1

        val arcX = FloatArray(stationCount)
        val arcZ = FloatArray(stationCount)
        val arcNx = FloatArray(stationCount)
        val arcNz = FloatArray(stationCount)
        val arcU = FloatArray(stationCount)

        for (i in 0..segs) {
            val t = i.toFloat() / segs.toFloat()
            val angle = if (!anchorRightEdge) {
                (-PI * 0.5 + PI * t).toFloat()
            } else {
                (PI * 0.5 - PI * t).toFloat()
            }
            // Clamp endpoint cosine cleanly to 0f so z = ±0.5 lands strictly flush on x = 0
            val ca = if (i == 0 || i == segs) 0f else cos(angle).coerceAtLeast(0f)
            val sa = when (i) {
                0 -> if (!anchorRightEdge) -1f else 1f
                segs -> if (!anchorRightEdge) 1f else -1f
                else -> sin(angle)
            }
            arcX[i] = outSign * bulge * ca
            arcZ[i] = 0.5f * sa

            val rawNx = outSign * ca / bulge
            val rawNz = sa / 0.5f
            val nLen = sqrt(rawNx * rawNx + rawNz * rawNz).coerceAtLeast(1e-5f)
            arcNx[i] = rawNx / nLen
            arcNz[i] = rawNz / nLen
            arcU[i] = t
        }

        // Layout:
        // 1) Curved cylindrical spine wall: (segs + 1) * 2 vertices (bottom, top per station)
        // 2) Top closed end cap (y = +0.5, normal (0, +1, 0)): 1 center + (segs + 1) rim vertices
        // 3) Bottom closed end cap (y = -0.5, normal (0, -1, 0)): 1 center + (segs + 1) rim vertices
        val wallVertexCount = stationCount * 2
        val capVertexCount = 1 + stationCount
        val topCapVertexOffset = wallVertexCount
        val bottomCapVertexOffset = wallVertexCount + capVertexCount
        val totalVertices = wallVertexCount + capVertexCount * 2

        val verts = FloatArray(totalVertices * 8)
        var ptr = 0

        // 1. Curved spine wall vertices
        for (i in 0..segs) {
            val px = arcX[i]
            val pz = arcZ[i]
            val nx = arcNx[i]
            val nz = arcNz[i]
            val u = arcU[i]
            // Bottom station vertex (y = -0.5, v = 1)
            verts[ptr++] = px; verts[ptr++] = -0.5f; verts[ptr++] = pz
            verts[ptr++] = nx; verts[ptr++] = 0f; verts[ptr++] = nz
            verts[ptr++] = u; verts[ptr++] = 1f
            // Top station vertex (y = +0.5, v = 0)
            verts[ptr++] = px; verts[ptr++] = 0.5f; verts[ptr++] = pz
            verts[ptr++] = nx; verts[ptr++] = 0f; verts[ptr++] = nz
            verts[ptr++] = u; verts[ptr++] = 0f
        }

        // 2. Top end cap vertices (y = +0.5, normal = (0, +1, 0))
        verts[ptr++] = 0f; verts[ptr++] = 0.5f; verts[ptr++] = 0f
        verts[ptr++] = 0f; verts[ptr++] = 1f; verts[ptr++] = 0f
        verts[ptr++] = 0.5f; verts[ptr++] = 0f
        for (i in 0..segs) {
            verts[ptr++] = arcX[i]; verts[ptr++] = 0.5f; verts[ptr++] = arcZ[i]
            verts[ptr++] = 0f; verts[ptr++] = 1f; verts[ptr++] = 0f
            verts[ptr++] = arcU[i]; verts[ptr++] = 0f
        }

        // 3. Bottom end cap vertices (y = -0.5, normal = (0, -1, 0))
        verts[ptr++] = 0f; verts[ptr++] = -0.5f; verts[ptr++] = 0f
        verts[ptr++] = 0f; verts[ptr++] = -1f; verts[ptr++] = 0f
        verts[ptr++] = 0.5f; verts[ptr++] = 1f
        for (i in 0..segs) {
            verts[ptr++] = arcX[i]; verts[ptr++] = -0.5f; verts[ptr++] = arcZ[i]
            verts[ptr++] = 0f; verts[ptr++] = -1f; verts[ptr++] = 0f
            verts[ptr++] = arcU[i]; verts[ptr++] = 1f
        }

        val wallIndexCount = segs * 6
        val capIndexCount = segs * 3
        val indices = ShortArray(wallIndexCount + capIndexCount * 2)
        var iPtr = 0

        // Wall triangles (outward CCW for both anchorRightEdge = false and true)
        for (i in 0 until segs) {
            val b0 = (i * 2).toShort()
            val t0 = (i * 2 + 1).toShort()
            val b1 = ((i + 1) * 2).toShort()
            val t1 = ((i + 1) * 2 + 1).toShort()
            indices[iPtr++] = b0; indices[iPtr++] = b1; indices[iPtr++] = t1
            indices[iPtr++] = b0; indices[iPtr++] = t1; indices[iPtr++] = t0
        }

        // Top end cap triangle fan (outward +Y CCW)
        val topCenter = topCapVertexOffset.toShort()
        for (i in 0 until segs) {
            val p0 = (topCapVertexOffset + 1 + i).toShort()
            val p1 = (topCapVertexOffset + 1 + i + 1).toShort()
            indices[iPtr++] = topCenter; indices[iPtr++] = p0; indices[iPtr++] = p1
        }

        // Bottom end cap triangle fan (outward -Y CCW)
        val botCenter = bottomCapVertexOffset.toShort()
        for (i in 0 until segs) {
            val p0 = (bottomCapVertexOffset + 1 + i).toShort()
            val p1 = (bottomCapVertexOffset + 1 + i + 1).toShort()
            indices[iPtr++] = botCenter; indices[iPtr++] = p1; indices[iPtr++] = p0
        }

        return SpineMeshData(
            vertices = verts,
            indices = indices,
            segments = segs,
            bulgeNorm = bulge,
            wallVertexCount = wallVertexCount,
            topCapVertexOffset = topCapVertexOffset,
            bottomCapVertexOffset = bottomCapVertexOffset,
            wallIndexCount = wallIndexCount,
            topCapIndexCount = capIndexCount,
            bottomCapIndexCount = capIndexCount
        )
    }

    fun init() {
        val profile = buildPerimeterProfile()
        val perimX = profile.x
        val perimY = profile.y
        val perimNx = profile.nx
        val perimNy = profile.ny

        val n = perimX.size
        val centerX = if (!anchorRightEdge) 0.5f else -0.5f
        val centerY = 0f

        fun toFrontU(px: Float): Float = if (!anchorRightEdge) px else (px + 1f)
        fun toBackU(px: Float): Float = 1f - toFrontU(px)

        // 1. FRONT CAP (z = +0.5, normal = (0, 0, +1), CCW winding)
        val frontVerts = FloatArray((n + 1) * 8)
        var ptr = 0
        // Vertex 0: center
        frontVerts[ptr++] = centerX; frontVerts[ptr++] = centerY; frontVerts[ptr++] = 0.5f
        frontVerts[ptr++] = 0f; frontVerts[ptr++] = 0f; frontVerts[ptr++] = 1f
        frontVerts[ptr++] = toFrontU(centerX); frontVerts[ptr++] = 0.5f
        for (i in 0 until n) {
            val px = perimX[i]; val py = perimY[i]
            frontVerts[ptr++] = px; frontVerts[ptr++] = py; frontVerts[ptr++] = 0.5f
            frontVerts[ptr++] = 0f; frontVerts[ptr++] = 0f; frontVerts[ptr++] = 1f
            frontVerts[ptr++] = toFrontU(px); frontVerts[ptr++] = 0.5f - py
        }
        val frontIndices = ShortArray(n * 3)
        var iPtr = 0
        for (i in 0 until n) {
            val curr = (i + 1).toShort()
            val next = (((i + 1) % n) + 1).toShort()
            frontIndices[iPtr++] = 0
            frontIndices[iPtr++] = curr
            frontIndices[iPtr++] = next
        }
        frontIndexCount = frontIndices.size
        uploadMesh(frontVerts, frontIndices) { vao, vbo, ibo -> frontVao = vao; frontVbo = vbo; frontIbo = ibo }

        // 2. BACK CAP (z = -0.5, normal = (0, 0, -1), outward CCW winding = reversed from front)
        val backVerts = FloatArray((n + 1) * 8)
        ptr = 0
        backVerts[ptr++] = centerX; backVerts[ptr++] = centerY; backVerts[ptr++] = -0.5f
        backVerts[ptr++] = 0f; backVerts[ptr++] = 0f; backVerts[ptr++] = -1f
        backVerts[ptr++] = toBackU(centerX); backVerts[ptr++] = 0.5f
        for (i in 0 until n) {
            val px = perimX[i]; val py = perimY[i]
            backVerts[ptr++] = px; backVerts[ptr++] = py; backVerts[ptr++] = -0.5f
            backVerts[ptr++] = 0f; backVerts[ptr++] = 0f; backVerts[ptr++] = -1f
            backVerts[ptr++] = toBackU(px); backVerts[ptr++] = 0.5f - py
        }
        val backIndices = ShortArray(n * 3)
        iPtr = 0
        for (i in 0 until n) {
            val curr = (i + 1).toShort()
            val next = (((i + 1) % n) + 1).toShort()
            backIndices[iPtr++] = 0
            backIndices[iPtr++] = next
            backIndices[iPtr++] = curr
        }
        backIndexCount = backIndices.size
        uploadMesh(backVerts, backIndices) { vao, vbo, ibo -> backVao = vao; backVbo = vbo; backIbo = ibo }

        // 3. CONTINUOUS 3D EXTRUDED OUTER SIDE RIM (open path 0 -> n-1: bottom + outer edge + rounded corners + top)
        //    UV.x spans [0..1] across Z thickness (so paperEdgeTex vertical stripes align cleanly along book fore-edge!)
        //    UV.y spans [0..1] along perimeter arc length.
        val segs = n - 1
        val rimVerts = FloatArray(n * 2 * 8)
        ptr = 0
        for (i in 0 until n) {
            val px = perimX[i]; val py = perimY[i]
            val nx = perimNx[i]; val ny = perimNy[i]
            val vArc = i.toFloat() / segs.coerceAtLeast(1)
            // Front rim edge (z = +0.5, u = 0)
            rimVerts[ptr++] = px; rimVerts[ptr++] = py; rimVerts[ptr++] = 0.5f
            rimVerts[ptr++] = nx; rimVerts[ptr++] = ny; rimVerts[ptr++] = 0f
            rimVerts[ptr++] = 0f; rimVerts[ptr++] = vArc
            // Back rim edge (z = -0.5, u = 1)
            rimVerts[ptr++] = px; rimVerts[ptr++] = py; rimVerts[ptr++] = -0.5f
            rimVerts[ptr++] = nx; rimVerts[ptr++] = ny; rimVerts[ptr++] = 0f
            rimVerts[ptr++] = 1f; rimVerts[ptr++] = vArc
        }
        val rimIndices = ShortArray(segs * 6)
        iPtr = 0
        for (i in 0 until segs) {
            val f0 = (i * 2).toShort()
            val b0 = (i * 2 + 1).toShort()
            val f1 = ((i + 1) * 2).toShort()
            val b1 = ((i + 1) * 2 + 1).toShort()
            // Outward CCW winding matching perimeter direction
            rimIndices[iPtr++] = f0; rimIndices[iPtr++] = b0; rimIndices[iPtr++] = f1
            rimIndices[iPtr++] = f1; rimIndices[iPtr++] = b0; rimIndices[iPtr++] = b1
        }
        rimIndexCount = rimIndices.size
        uploadMesh(rimVerts, rimIndices) { vao, vbo, ibo -> rimVao = vao; rimVbo = vbo; rimIbo = ibo }

        // 4. PROCEDURAL CURVED SPINE WALL + CLOSED TOP/BOTTOM END CAPS (smooth analytical normals & watertight seam at x = 0)
        val spineData = buildSpineMeshData()
        spineIndexCount = spineData.indices.size
        uploadMesh(spineData.vertices, spineData.indices) { vao, vbo, ibo -> spineVao = vao; spineVbo = vbo; spineIbo = ibo }
    }

    private fun uploadMesh(
        verts: FloatArray,
        indices: ShortArray,
        onCreated: (vao: Int, vbo: Int, ibo: Int) -> Unit
    ) {
        val vaos = IntArray(1)
        val bufs = IntArray(2)
        GLES30.glGenVertexArrays(1, vaos, 0)
        GLES30.glGenBuffers(2, bufs, 0)
        val vao = vaos[0]; val vbo = bufs[0]; val ibo = bufs[1]
        GLES30.glBindVertexArray(vao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, verts.size * 4, allocFloatBuffer(verts), GLES30.GL_STATIC_DRAW)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, ibo)
        GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, indices.size * 2, allocShortBuffer(indices), GLES30.GL_STATIC_DRAW)
        setupInterleavedAttribs()
        GLES30.glBindVertexArray(0)
        onCreated(vao, vbo, ibo)
    }

    fun drawFrontFace() {
        GLES30.glBindVertexArray(frontVao)
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, frontIndexCount, GLES30.GL_UNSIGNED_SHORT, 0)
        GLES30.glBindVertexArray(0)
    }

    fun drawBackFace() {
        GLES30.glBindVertexArray(backVao)
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, backIndexCount, GLES30.GL_UNSIGNED_SHORT, 0)
        GLES30.glBindVertexArray(0)
    }

    fun drawSideRim() {
        GLES30.glBindVertexArray(rimVao)
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, rimIndexCount, GLES30.GL_UNSIGNED_SHORT, 0)
        GLES30.glBindVertexArray(0)
    }

    fun drawSpineWall() {
        GLES30.glBindVertexArray(spineVao)
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, spineIndexCount, GLES30.GL_UNSIGNED_SHORT, 0)
        GLES30.glBindVertexArray(0)
    }

    fun release() {
        fun del(vao: Int, vbo: Int, ibo: Int) {
            if (vao != 0) GLES30.glDeleteVertexArrays(1, intArrayOf(vao), 0)
            if (vbo != 0) GLES30.glDeleteBuffers(1, intArrayOf(vbo), 0)
            if (ibo != 0) GLES30.glDeleteBuffers(1, intArrayOf(ibo), 0)
        }
        del(frontVao, frontVbo, frontIbo); frontVao = 0; frontVbo = 0; frontIbo = 0
        del(backVao, backVbo, backIbo); backVao = 0; backVbo = 0; backIbo = 0
        del(rimVao, rimVbo, rimIbo); rimVao = 0; rimVbo = 0; rimIbo = 0
        del(spineVao, spineVbo, spineIbo); spineVao = 0; spineVbo = 0; spineIbo = 0
    }
}

private fun setupInterleavedAttribs() {
    val strideBytes = 8 * 4
    // layout(location = 0) position vec3
    GLES30.glEnableVertexAttribArray(0)
    GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, strideBytes, 0)
    // layout(location = 1) normal vec3
    GLES30.glEnableVertexAttribArray(1)
    GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, strideBytes, 12)
    // layout(location = 2) uv vec2
    GLES30.glEnableVertexAttribArray(2)
    GLES30.glVertexAttribPointer(2, 2, GLES30.GL_FLOAT, false, strideBytes, 24)
}

private fun allocFloatBuffer(data: FloatArray): FloatBuffer =
    ByteBuffer.allocateDirect(data.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(data)
            position(0)
        }

private fun allocShortBuffer(data: ShortArray): ShortBuffer =
    ByteBuffer.allocateDirect(data.size * 2)
        .order(ByteOrder.nativeOrder())
        .asShortBuffer()
        .apply {
            put(data)
            position(0)
        }
