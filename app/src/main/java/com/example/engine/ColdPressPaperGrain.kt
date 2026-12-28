package com.example.engine

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Shader
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * Unified procedural cold-press cotton paper heightfield & tileable grain asset provider.
 *
 * Generates a single deterministic, seamless [TILE_SIZE]x[TILE_SIZE] heightfield (`[0, 1]`)
 * and derives synchronized textures for:
 * - [PaperRenderer] paper surface highlights/shadows (ARGB_8888)
 * - [StrokeRenderer] pencil graphite tooth catching on paper ridges (ALPHA_8)
 * - [StrokeRenderer] watercolor pigment granulation settling in paper valleys (ALPHA_8)
 *
 * All consumers apply [computeGrainScale] in canvas world coordinates so paper relief,
 * graphite tooth, and watercolor granulation stay locked across zoom levels and exports.
 */
object ColdPressPaperGrain {

    const val TILE_SIZE = 192
    private const val HEIGHTFIELD_SEED = 5319

    @Volatile
    private var cachedHeightField: FloatArray? = null

    @Volatile
    private var cachedPaperSurfaceBitmap: Bitmap? = null

    @Volatile
    private var cachedGraphiteToothBitmap: Bitmap? = null

    @Volatile
    private var cachedWatercolorGranulationBitmap: Bitmap? = null

    /**
     * Canonical canvas world scale derived from logical canvas width (`width / 1000f`),
     * shared 1:1 between [PaperRenderer] and [StrokeRenderer].
     */
    fun computeCanvasScale(width: Float): Float {
        return if (width.isFinite() && width > 0f) {
            (width / 1000f).coerceAtLeast(0.001f)
        } else {
            1f
        }
    }

    /**
     * Resolution-independent cold-press grain scale factor shared by paper, pencil, and watercolor.
     */
    fun computeGrainScale(canvasScale: Float): Float {
        val safeScale = if (canvasScale.isFinite()) canvasScale.coerceAtLeast(0.001f) else 1f
        return max(0.68f, safeScale * 0.88f)
    }

    internal fun getHeightField(): FloatArray {
        return cachedHeightField ?: synchronized(this) {
            cachedHeightField ?: buildHeightField().also { cachedHeightField = it }
        }
    }

    private fun buildHeightField(): FloatArray {
        val size = TILE_SIZE
        val field = FloatArray(size * size)
        val rng = Random(HEIGHTFIELD_SEED)
        val twoPi = (2.0 * PI).toFloat()
        for (y in 0 until size) {
            val ny = y.toFloat() / size
            val row = y * size
            for (x in 0 until size) {
                val nx = x.toFloat() / size
                // Seamless integer-frequency woven cotton paper tooth + secondary felt fiber + micro-grain
                val weaveA = sin((nx * 18f + ny * 6f) * twoPi) * 0.5f + 0.5f
                val weaveB = cos((nx * 12f - ny * 24f) * twoPi) * 0.5f + 0.5f
                val macroTooth = weaveA * 0.52f + weaveB * 0.48f
                val fiber = sin((nx * 9f - ny * 9f) * twoPi + cos((nx * 6f + ny * 15f) * twoPi)) * 0.5f + 0.5f
                val microNoise = rng.nextFloat()
                field[row + x] = (macroTooth * 0.36f + fiber * 0.16f + microNoise * 0.48f).coerceIn(0f, 1f)
            }
        }
        return field
    }

    /**
     * Returns the cached ARGB_8888 paper surface relief bitmap derived from the shared heightfield.
     * Peaks (`h > 0.5`) receive warm paper highlights; valleys (`h < 0.5`) receive warm cotton shadows.
     */
    fun getPaperSurfaceBitmap(): Bitmap {
        return cachedPaperSurfaceBitmap ?: synchronized(this) {
            cachedPaperSurfaceBitmap ?: run {
                val heightField = getHeightField()
                val size = TILE_SIZE
                val pixels = IntArray(size * size)
                for (i in pixels.indices) {
                    val centered = (heightField[i] - 0.5f) * 2f
                    val alpha = (abs(centered) * 24f).toInt().coerceIn(0, 22)
                    val tone = if (centered >= 0f) 255 else 92
                    pixels[i] = Color.argb(
                        alpha,
                        tone,
                        (tone * 0.96f).toInt(),
                        (tone * 0.90f).toInt()
                    )
                }
                Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).apply {
                    setPixels(pixels, 0, size, 0, 0, size, size)
                }.also { cachedPaperSurfaceBitmap = it }
            }
        }
    }

    /**
     * Returns the cached ALPHA_8 graphite paper-tooth bitmap derived from the shared heightfield.
     * High tooth ridges catch dense graphite while deep valleys skip cleanly.
     */
    fun getGraphiteToothBitmap(): Bitmap {
        return cachedGraphiteToothBitmap ?: synchronized(this) {
            cachedGraphiteToothBitmap ?: run {
                val heightField = getHeightField()
                val size = TILE_SIZE
                val pixels = ByteArray(size * size)
                for (i in pixels.indices) {
                    val ridge = heightField[i]
                    val alpha = when {
                        ridge > 0.42f -> (((ridge - 0.42f) / 0.58f).pow(1.12f) * 255f).toInt().coerceIn(0, 255)
                        ridge > 0.28f -> ((ridge - 0.28f) / 0.14f * 34f).toInt().coerceIn(0, 34)
                        else -> 0
                    }
                    pixels[i] = alpha.toByte()
                }
                Bitmap.createBitmap(size, size, Bitmap.Config.ALPHA_8).apply {
                    copyPixelsFromBuffer(ByteBuffer.wrap(pixels))
                }.also { cachedGraphiteToothBitmap = it }
            }
        }
    }

    /**
     * Returns the cached ALPHA_8 watercolor granulation bitmap derived from the inverted shared heightfield.
     * Pigment settles naturally into cold-press paper valleys (`1 - h`) while peaks stay luminous.
     */
    fun getWatercolorGranulationBitmap(): Bitmap {
        return cachedWatercolorGranulationBitmap ?: synchronized(this) {
            cachedWatercolorGranulationBitmap ?: run {
                val heightField = getHeightField()
                val size = TILE_SIZE
                val pixels = ByteArray(size * size)
                for (i in pixels.indices) {
                    val valley = 1f - heightField[i]
                    val alpha = when {
                        valley > 0.44f -> (((valley - 0.44f) / 0.56f).pow(1.08f) * 255f).toInt().coerceIn(0, 255)
                        valley > 0.30f -> ((valley - 0.30f) / 0.14f * 38f).toInt().coerceIn(0, 38)
                        else -> 0
                    }
                    pixels[i] = alpha.toByte()
                }
                Bitmap.createBitmap(size, size, Bitmap.Config.ALPHA_8).apply {
                    copyPixelsFromBuffer(ByteBuffer.wrap(pixels))
                }.also { cachedWatercolorGranulationBitmap = it }
            }
        }
    }

    /**
     * Creates a thread-safe, world-coordinate-scaled [BitmapShader] for paper surface grain.
     */
    fun createPaperSurfaceShader(canvasScale: Float): BitmapShader {
        val shader = BitmapShader(getPaperSurfaceBitmap(), Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        val grainScale = computeGrainScale(canvasScale)
        shader.setLocalMatrix(Matrix().apply { setScale(grainScale, grainScale) })
        return shader
    }

    /**
     * Creates a thread-safe, world-coordinate-scaled [BitmapShader] for pencil graphite tooth.
     */
    fun createGraphiteToothShader(canvasScale: Float): BitmapShader {
        val shader = BitmapShader(getGraphiteToothBitmap(), Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        val grainScale = computeGrainScale(canvasScale)
        shader.setLocalMatrix(Matrix().apply { setScale(grainScale, grainScale) })
        return shader
    }

    /**
     * Creates a thread-safe, world-coordinate-scaled [BitmapShader] for watercolor valley granulation.
     */
    fun createWatercolorGranulationShader(canvasScale: Float): BitmapShader {
        val shader = BitmapShader(getWatercolorGranulationBitmap(), Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        val grainScale = computeGrainScale(canvasScale)
        shader.setLocalMatrix(Matrix().apply { setScale(grainScale, grainScale) })
        return shader
    }

    fun warmUpPaperSurface() {
        getPaperSurfaceBitmap()
    }

    fun warmUpBrushGrain() {
        getGraphiteToothBitmap()
        getWatercolorGranulationBitmap()
    }

    internal fun isPaperSurfaceWarmedUpForTest(): Boolean = cachedPaperSurfaceBitmap != null

    internal fun isGraphiteToothWarmedUpForTest(): Boolean = cachedGraphiteToothBitmap != null

    internal fun isBrushGrainWarmedUpForTest(): Boolean =
        cachedGraphiteToothBitmap != null && cachedWatercolorGranulationBitmap != null

    internal fun resetPaperSurfaceCacheForTest() {
        synchronized(this) {
            cachedPaperSurfaceBitmap = null
        }
    }

    internal fun resetBrushGrainCacheForTest() {
        synchronized(this) {
            cachedGraphiteToothBitmap = null
            cachedWatercolorGranulationBitmap = null
        }
    }
}
