package com.example.engine3d

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.opengl.GLES30
import android.opengl.Matrix
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.JournalEntity
import com.example.data.local.PageEntity
import com.example.data.model.CoverArtType
import com.example.data.model.CoverCatalog
import com.example.data.model.PaperTemplate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Engine3DVisualCraftTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun mulMat3Vec3(m: FloatArray, x: Float, y: Float, z: Float): FloatArray {
        val rx = m[0] * x + m[3] * y + m[6] * z
        val ry = m[1] * x + m[4] * y + m[7] * z
        val rz = m[2] * x + m[5] * y + m[8] * z
        return floatArrayOf(rx, ry, rz)
    }

    private fun normalize3(v: FloatArray): FloatArray {
        val len = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]).coerceAtLeast(1e-6f)
        return floatArrayOf(v[0] / len, v[1] / len, v[2] / len)
    }

    private fun countDifferingPixels(a: Bitmap, b: Bitmap, xStart: Int = 0, xEnd: Int = a.width): Int {
        var diffs = 0
        for (y in 0 until a.height) {
            for (x in xStart until xEnd) {
                if (a.getPixel(x, y) != b.getPixel(x, y)) diffs++
            }
        }
        return diffs
    }

    // region 1. Aspect-Compensated RoundedThickCardMesh

    @Test
    fun `RoundedThickCardMesh compensates vertical corner radius by aspectRatio to stay circular in world space`() {
        val bookAspect = Paper3DTextureView.BOOK_MESH_ASPECT_RATIO // 0.72f
        val bookMesh = RoundedThickCardMesh(
            anchorRightEdge = false,
            cornerRadiusNorm = 0.062f,
            cornerSegments = 6,
            aspectRatio = bookAspect
        )
        val profile = bookMesh.buildPerimeterProfile()
        assertEquals(0.062f, profile.rx, 1e-6f)
        assertEquals(0.062f * bookAspect, profile.ry, 1e-6f)

        // When scaled by book world dimensions (w = h * 0.72f, h), world-space horizontal & vertical corner radii match 1:1
        val worldH = 1.85f
        val worldW = worldH * bookAspect
        val worldRx = profile.rx * worldW
        val worldRy = profile.ry * worldH
        assertEquals("World corner radii must be strictly circular under 0.72f scaling", worldRx, worldRy, 1e-5f)

        // Every bottom-right corner arc point must lie at exact circular distance worldRx from corner center in world space
        val brCenterWorldX = (1f - profile.rx) * worldW
        val brCenterWorldY = (-0.5f + profile.ry) * worldH
        for (i in 1..(1 + 6)) {
            val wx = profile.x[i] * worldW
            val wy = profile.y[i] * worldH
            val dist = hypot(wx - brCenterWorldX, wy - brCenterWorldY)
            assertEquals("Arc vertex $i must lie on true circle in world space", worldRx, dist, 1e-4f)
        }

        // Spine endpoints stay flush on x = 0 at y = -0.5 and y = +0.5 (watertight with spine wall)
        assertEquals(0f, profile.x.first(), 1e-6f)
        assertEquals(-0.5f, profile.y.first(), 1e-6f)
        assertEquals(0f, profile.x.last(), 1e-6f)
        assertEquals(0.5f, profile.y.last(), 1e-6f)
    }

    @Test
    fun `RoundedThickCardMesh left and right fan card meshes use 0_715 aspect compensation and exact outward normals`() {
        val fanAspect = Paper3DTextureView.FAN_CARD_MESH_ASPECT_RATIO // 0.715f
        val leftMesh = RoundedThickCardMesh(
            anchorRightEdge = true,
            cornerRadiusNorm = Paper3DTextureView.FAN_HALF_CARD_CORNER_RADIUS_X,
            cornerSegments = 6,
            aspectRatio = fanAspect
        )
        val rightMesh = RoundedThickCardMesh(
            anchorRightEdge = false,
            cornerRadiusNorm = Paper3DTextureView.FAN_HALF_CARD_CORNER_RADIUS_X,
            cornerSegments = 6,
            aspectRatio = fanAspect
        )
        val leftProfile = leftMesh.buildPerimeterProfile()
        val rightProfile = rightMesh.buildPerimeterProfile()

        assertEquals(Paper3DTextureView.FAN_HALF_CARD_CORNER_RADIUS_X * fanAspect, leftProfile.ry, 1e-6f)
        assertEquals(Paper3DTextureView.FAN_HALF_CARD_CORNER_RADIUS_X * fanAspect, rightProfile.ry, 1e-6f)
        assertEquals("Left card spine top must be flush at x = 0", 0f, leftProfile.x.first(), 1e-6f)
        assertEquals("Left card spine bottom must be flush at x = 0", 0f, leftProfile.x.last(), 1e-6f)

        // Transform local ellipse normals through inverse-transpose of non-uniform scale (fanAspect, 1.0, 0.014)
        // and verify they recover exact circular outward normals (cos(a), sin(a), 0)
        val model = FloatArray(16)
        val scratchInv = FloatArray(16)
        val normalMat = FloatArray(9)
        Matrix.setIdentityM(model, 0)
        Matrix.scaleM(model, 0, fanAspect, 1.0f, 0.014f)
        assertTrue(Paper3DTextureView.computeNormalMatrix(model, scratchInv, normalMat))

        // Top-right arc on rightMesh starts at index 1 + (6 + 1) = 8, angle 0 -> +90 deg
        val trStart = 1 + (6 + 1)
        for (i in 0..6) {
            val idx = trStart + i
            val angle = (PI * 0.5 * i / 6).toFloat()
            val worldN = normalize3(mulMat3Vec3(normalMat, rightProfile.nx[idx], rightProfile.ny[idx], 0f))
            assertEquals("World normal X at arc step $i", cos(angle), worldN[0], 1e-4f)
            assertEquals("World normal Y at arc step $i", sin(angle), worldN[1], 1e-4f)
            assertEquals("World normal Z at arc step $i", 0f, worldN[2], 1e-4f)
        }
    }

    // endregion

    // region 2. GlShaderPrograms uNormalMatrix & CPU Inverse-Transpose Normal Matrix

    @Test
    fun `GlShaderPrograms STUDIO_VERT declares and binds uNormalMatrix instead of mat3(uModelMatrix)`() {
        assertTrue("STUDIO_VERT must declare uniform mat3 uNormalMatrix", GlShaderPrograms.STUDIO_VERT.contains("uniform mat3 uNormalMatrix;"))
        assertTrue("STUDIO_VERT must transform normals with uNormalMatrix", GlShaderPrograms.STUDIO_VERT.contains("normalize(uNormalMatrix * aNormal)"))
        assertFalse("STUDIO_VERT must no longer use mat3(uModelMatrix) * aNormal", GlShaderPrograms.STUDIO_VERT.contains("mat3(uModelMatrix) * aNormal"))

        val queriedUniforms = mutableListOf<String>()
        val ops = object : GlShaderOps {
            private var nextId = 1
            override fun createShader(type: Int): Int = nextId++
            override fun shaderSource(shader: Int, source: String) = Unit
            override fun compileShader(shader: Int) = Unit
            override fun getShaderCompileStatus(shader: Int): Int = GLES30.GL_TRUE
            override fun getShaderInfoLog(shader: Int): String = ""
            override fun deleteShader(shader: Int) = Unit
            override fun createProgram(): Int = nextId++
            override fun attachShader(program: Int, shader: Int) = Unit
            override fun linkProgram(program: Int) = Unit
            override fun getProgramLinkStatus(program: Int): Int = GLES30.GL_TRUE
            override fun getProgramInfoLog(program: Int): String = ""
            override fun deleteProgram(program: Int) = Unit
            override fun getUniformLocation(program: Int, name: String): Int {
                queriedUniforms.add(name)
                return queriedUniforms.size
            }
        }
        val shaders = GlShaderPrograms(ops)
        assertTrue(shaders.init())
        assertTrue("uNormalMatrix uniform location must be queried during init()", "uNormalMatrix" in queriedUniforms)
        assertTrue("uNormalMatrix handle must be valid", shaders.uNormalMatrix > 0)
    }

    @Test
    fun `computeNormalMatrix handles non-uniform scale with rotation and translation accurately`() {
        val model = FloatArray(16)
        val scratchInv = FloatArray(16)
        val normalMat = FloatArray(9)

        // Realistic book board transform: translate + rotateY(35 deg) + strongly non-uniform scale (1.3, 1.8, 0.022)
        Matrix.setIdentityM(model, 0)
        Matrix.translateM(model, 0, -1.4f, 0.35f, -0.5f)
        Matrix.rotateM(model, 0, 35f, 0f, 1f, 0f)
        Matrix.scaleM(model, 0, 1.3f, 1.8f, 0.022f)

        val ok = Paper3DTextureView.computeNormalMatrix(model, scratchInv, normalMat)
        assertTrue("Invertible model matrix must succeed", ok)
        assertTrue("All normal matrix entries must be finite", normalMat.all { it.isFinite() })

        // Local tangent along diagonal of +X/+Z edge: (0.022, 0, -1.3) in local space? Check orthogonality:
        // For any local normal n and local tangent t with n.t == 0, (N*n) . (M_3x3*t) must equal 0!
        val localNormal = floatArrayOf(0.6f, 0.8f, 0f)
        val localTangent = floatArrayOf(-0.8f, 0.6f, 0f)
        val worldN = normalize3(mulMat3Vec3(normalMat, localNormal[0], localNormal[1], localNormal[2]))
        // Transform localTangent by upper-left 3x3 of model
        val wtX = model[0] * localTangent[0] + model[4] * localTangent[1] + model[8] * localTangent[2]
        val wtY = model[1] * localTangent[0] + model[5] * localTangent[1] + model[9] * localTangent[2]
        val wtZ = model[2] * localTangent[0] + model[6] * localTangent[1] + model[10] * localTangent[2]
        val worldT = normalize3(floatArrayOf(wtX, wtY, wtZ))
        val dot = worldN[0] * worldT[0] + worldN[1] * worldT[1] + worldN[2] * worldT[2]
        assertEquals("Transformed normal must remain strictly orthogonal to transformed tangent", 0f, dot, 1e-4f)
    }

    @Test
    fun `computeNormalMatrix safely falls back to 3x3 identity on singular or NaN modelMatrix`() {
        val scratchInv = FloatArray(16)
        val normalMat = FloatArray(9)

        // 1. Singular matrix (zero Z scale)
        val singular = FloatArray(16)
        Matrix.setIdentityM(singular, 0)
        Matrix.scaleM(singular, 0, 1.2f, 1.6f, 0f)
        assertFalse("Singular matrix must trigger fallback", Paper3DTextureView.computeNormalMatrix(singular, scratchInv, normalMat))
        assertArrayEquals3x3Identity(normalMat)

        // 2. All-zero degenerate matrix
        val zeros = FloatArray(16)
        assertFalse("Zero matrix must trigger fallback", Paper3DTextureView.computeNormalMatrix(zeros, scratchInv, normalMat))
        assertArrayEquals3x3Identity(normalMat)

        // 3. Matrix containing NaN
        val withNaN = FloatArray(16)
        Matrix.setIdentityM(withNaN, 0)
        withNaN[5] = Float.NaN
        assertFalse("NaN matrix must trigger fallback", Paper3DTextureView.computeNormalMatrix(withNaN, scratchInv, normalMat))
        assertArrayEquals3x3Identity(normalMat)
    }

    private fun assertArrayEquals3x3Identity(m: FloatArray) {
        val expected = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
        for (i in 0 until 9) {
            assertTrue("Entry $i must be finite", m[i].isFinite())
            assertEquals("Identity fallback mismatch at index $i", expected[i], m[i], 1e-6f)
        }
    }

    // endregion

    // region 3. Cloth Cover Adaptive Debossed Title

    @Test
    fun `layoutClothTitleLines handles blank, Chinese, English, and long truncated titles within maxWidth`() {
        val charWidth = 16f
        val measure: (String) -> Float = { s -> s.length * charWidth }

        assertTrue("Blank title must produce no lines", CoverBitmapFactory.layoutClothTitleLines("   \t\n ", 200f, measure).isEmpty())

        val shortCn = CoverBitmapFactory.layoutClothTitleLines("旅行手账", 200f, measure)
        assertEquals(listOf("旅行手账"), shortCn)

        // Long Chinese title: 20 chars -> max 8 chars per line (128px) -> 2 lines with ellipsis on line 2
        val longCn = CoverBitmapFactory.layoutClothTitleLines("二零二六年度建筑速写与城市漫游灵感手账记录", 128f, measure)
        assertEquals("Long Chinese title must clamp to 2 lines", 2, longCn.size)
        assertTrue("Second line must end with ellipsis", longCn[1].endsWith("…"))
        assertTrue("Line 1 must fit maxWidth", measure(longCn[0]) <= 128f)
        assertTrue("Line 2 must fit maxWidth", measure(longCn[1]) <= 128f)

        // Long English title: breaks cleanly at word boundary and ellipsizes line 2
        val longEn = CoverBitmapFactory.layoutClothTitleLines("Mediterranean Summer Architecture Sketchbook Notes", 200f, measure)
        assertEquals("Long English title must clamp to 2 lines", 2, longEn.size)
        assertFalse("Line 1 should not end mid-word when spaces exist", longEn[0].endsWith("Summ"))
        assertTrue("Line 2 must end with ellipsis", longEn[1].endsWith("…"))
        assertTrue("Line 1 must fit maxWidth", measure(longEn[0]) <= 200f)
        assertTrue("Line 2 must fit maxWidth", measure(longEn[1]) <= 200f)
    }

    @Test
    fun `shouldUseDarkTitleInk adapts to light vs dark cloth cover luminance`() {
        // Light oat cloth -> dark ink
        assertTrue(
            "Light oat cloth should choose dark ink",
            CoverBitmapFactory.shouldUseDarkTitleInk(Color.parseColor("#E8DFD1"), Color.parseColor("#D7C8B3"))
        )
        // Sunny mustard 2023 diary -> dark ink
        assertTrue(
            "Sunny mustard cloth should choose dark ink",
            CoverBitmapFactory.shouldUseDarkTitleInk(Color.parseColor("#F5BF2B"), Color.parseColor("#EBAD1D"))
        )
        // Deep espresso cloth -> light ink
        assertFalse(
            "Dark espresso cloth should choose light ink",
            CoverBitmapFactory.shouldUseDarkTitleInk(Color.parseColor("#2B241F"), Color.parseColor("#3D332C"))
        )
        // Rich vermilion 2022 tiger -> light ink
        assertFalse(
            "Terracotta red cloth should choose light ink",
            CoverBitmapFactory.shouldUseDarkTitleInk(Color.parseColor("#DF4A2B"), Color.parseColor("#D13F23"))
        )
    }

    @Test
    fun `renderJournalCover stamps title on procedural cloth covers while keeping hinge margin clean and skipping blank or illustration covers`() {
        fun journal(
            coverValue: String,
            title: String,
            coverType: String = "BUILTIN",
            coverShowTitle: Boolean = false
        ) = JournalEntity(
            id = "j-$coverValue",
            title = title,
            coverType = coverType,
            coverValue = coverValue,
            coverShowTitle = coverShowTitle,
            defaultTemplate = PaperTemplate.PURE_WHITE.name,
            sortOrder = 0,
            createdAt = 1000L,
            updatedAt = 1000L
        )

        val width = 256
        val height = 350
        val spineEndPx = (width * 0.095f).toInt()
        val hingeSafeEndPx = spineEndPx + ((width - spineEndPx) * (CoverBitmapFactory.CLOTH_TITLE_LEFT_MARGIN_RATIO * 0.7f)).toInt()

        // 1. Procedural cloth covers (dark espresso & light oat):
        //    default coverShowTitle = false remains blank; explicit coverShowTitle = true renders title inside text region without encroaching on hinge safe margin
        listOf("cloth_espresso", "cloth_oat", "cloth_indigo").forEach { coverId ->
            val blankBmp = CoverBitmapFactory.renderJournalCover(context, journal(coverId, "   ", coverShowTitle = true), width, height)
            val defaultHiddenTitleBmp = CoverBitmapFactory.renderJournalCover(context, journal(coverId, "建筑速写与城市漫游手账笔记"), width, height)
            val titledBmp = CoverBitmapFactory.renderJournalCover(context, journal(coverId, "建筑速写与城市漫游手账笔记", coverShowTitle = true), width, height)
            val defaultHiddenDiffs = countDifferingPixels(blankBmp, defaultHiddenTitleBmp)
            val contentDiffs = countDifferingPixels(blankBmp, titledBmp, xStart = hingeSafeEndPx, xEnd = width)
            val hingeDiffs = countDifferingPixels(blankBmp, titledBmp, xStart = 0, xEnd = hingeSafeEndPx)
            assertEquals("Cloth cover $coverId should remain blank when coverShowTitle defaults to false", 0, defaultHiddenDiffs)
            assertTrue("Cloth cover $coverId must render visible title pixels when coverShowTitle is true", contentDiffs > 50)
            assertEquals("Cloth cover $coverId must not encroach into spine/hinge safe margin", 0, hingeDiffs)
            blankBmp.recycle()
            defaultHiddenTitleBmp.recycle()
            titledBmp.recycle()
        }

        // 2. Illustration cover (drawable) & custom photo cover must NOT draw title overlay even when coverShowTitle is true
        val drawableCoverId = CoverCatalog.builtInCovers.first { it.type == CoverArtType.DRAWABLE }.id
        val illustBlank = CoverBitmapFactory.renderJournalCover(context, journal(drawableCoverId, "", coverShowTitle = true), width, height)
        val illustTitled = CoverBitmapFactory.renderJournalCover(context, journal(drawableCoverId, "不应绘制的标题", coverShowTitle = true), width, height)
        assertEquals("Illustration cover must remain unaffected by journal title", 0, countDifferingPixels(illustBlank, illustTitled))
        illustBlank.recycle()
        illustTitled.recycle()

        val photoFile = File(context.cacheDir, "craft_test_photo.png")
        val photoBmp = Bitmap.createBitmap(64, 88, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(60, 110, 160)) }
        FileOutputStream(photoFile).use { photoBmp.compress(Bitmap.CompressFormat.PNG, 95, it) }
        photoBmp.recycle()
        try {
            val photoBlank = CoverBitmapFactory.renderJournalCover(context, journal(photoFile.absolutePath, "", "CUSTOM_PHOTO", coverShowTitle = true), width, height)
            val photoTitled = CoverBitmapFactory.renderJournalCover(context, journal(photoFile.absolutePath, "照片封面不压印标题", "CUSTOM_PHOTO", coverShowTitle = true), width, height)
            assertEquals("Custom photo cover must remain unaffected by journal title", 0, countDifferingPixels(photoBlank, photoTitled))
            photoBlank.recycle()
            photoTitled.recycle()
        } finally {
            photoFile.delete()
        }
    }

    // endregion

    // region 4. Grid Dealing Origin Aligned with Actual Shelf Slot

    @Test
    fun `computeMorphDealBookOriginX aligns with actual shelf slot centerX for left, center, and right books`() {
        val controller = Unified3DSceneController(
            onHudSnapshotChanged = {},
            onJournalOpened = {},
            onReturnedToShelf = {},
            onCanvasAligned = { _, _ -> },
            onHapticTick = {},
            onRequestFrame = {}
        )
        controller.setViewport(1080, 1920)
        val journals = (0 until 5).map { idx ->
            JournalEntity(
                id = "j-$idx",
                title = "手账 $idx",
                coverType = "BUILTIN",
                coverValue = "cloth_indigo",
                defaultTemplate = PaperTemplate.PURE_WHITE.name,
                sortOrder = idx,
                createdAt = 1000L + idx,
                updatedAt = 2000L + idx
            )
        }
        val pages = (0 until 4).map { idx ->
            PageEntity(
                id = "p-$idx",
                journalId = "j-2",
                pageIndex = idx,
                title = "第 ${idx + 1} 页",
                paperTemplate = PaperTemplate.PURE_WHITE.name,
                updatedAt = 3000L + idx
            )
        }
        controller.updateData(journals, pages, "j-2", journals.associate { it.id to 4 })
        controller.scrollToJournalIndex(2)
        repeat(180) { controller.stepPhysics(1f / 60f) }

        val leftSlot = controller.computeShelfSlot(0)
        val centerSlot = controller.computeShelfSlot(2)
        val rightSlot = controller.computeShelfSlot(4)

        assertTrue("Left book must have negative centerX", leftSlot.centerX < -0.5f)
        assertTrue("Center book must be near X = 0", abs(centerSlot.centerX) < 0.05f)
        assertTrue("Right book must have positive centerX", rightSlot.centerX > 0.5f)

        val leftOriginX = Paper3DTextureView.computeMorphDealBookOriginX(leftSlot)
        val centerOriginX = Paper3DTextureView.computeMorphDealBookOriginX(centerSlot)
        val rightOriginX = Paper3DTextureView.computeMorphDealBookOriginX(rightSlot)

        assertEquals("Left book dealing origin must match leftSlot.centerX (never jump to 0)", leftSlot.centerX, leftOriginX, 1e-6f)
        assertNotEquals("Non-centered left book must not deal from X = 0", 0f, leftOriginX, 0.1f)
        assertEquals("Center book dealing origin must match centerSlot.centerX", centerSlot.centerX, centerOriginX, 1e-6f)
        assertEquals("Right book dealing origin must match rightSlot.centerX (never jump to 0)", rightSlot.centerX, rightOriginX, 1e-6f)
        assertNotEquals("Non-centered right book must not deal from X = 0", 0f, rightOriginX, 0.1f)
    }

    // endregion
}
