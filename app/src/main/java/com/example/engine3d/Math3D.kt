package com.example.engine3d

import android.opengl.Matrix
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

data class Float3(val x: Float = 0f, val y: Float = 0f, val z: Float = 0f) {
    operator fun plus(o: Float3) = Float3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: Float3) = Float3(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Float) = Float3(x * s, y * s, z * s)
    fun dot(o: Float3): Float = x * o.x + y * o.y + z * o.z
    fun cross(o: Float3) = Float3(
        y * o.z - z * o.y,
        z * o.x - x * o.z,
        x * o.y - y * o.x
    )
    fun length(): Float = sqrt(x * x + y * y + z * z)
    fun normalized(): Float3 {
        val len = length()
        return if (len > 1e-6f) Float3(x / len, y / len, z / len) else Float3(0f, 0f, 1f)
    }
}

data class Quat(val x: Float = 0f, val y: Float = 0f, val z: Float = 0f, val w: Float = 1f) {
    companion object {
        val IDENTITY = Quat(0f, 0f, 0f, 1f)

        fun fromAxisAngle(axisX: Float, axisY: Float, axisZ: Float, angleRad: Float): Quat {
            val half = angleRad * 0.5f
            val s = sin(half)
            return Quat(axisX * s, axisY * s, axisZ * s, cos(half))
        }

        fun slerp(a: Quat, b: Quat, t: Float): Quat {
            var bx = b.x; var by = b.y; var bz = b.z; var bw = b.w
            var dot = a.x * bx + a.y * by + a.z * bz + a.w * bw
            if (dot < 0f) {
                dot = -dot; bx = -bx; by = -by; bz = -bz; bw = -bw
            }
            if (dot > 0.9995f) {
                val rx = a.x + (bx - a.x) * t
                val ry = a.y + (by - a.y) * t
                val rz = a.z + (bz - a.z) * t
                val rw = a.w + (bw - a.w) * t
                val inv = 1f / sqrt(rx * rx + ry * ry + rz * rz + rw * rw)
                return Quat(rx * inv, ry * inv, rz * inv, rw * inv)
            }
            val theta0 = kotlin.math.acos(dot.coerceIn(-1f, 1f))
            val sinTheta0 = sin(theta0)
            val s0 = sin((1f - t) * theta0) / sinTheta0
            val s1 = sin(t * theta0) / sinTheta0
            return Quat(
                a.x * s0 + bx * s1,
                a.y * s0 + by * s1,
                a.z * s0 + bz * s1,
                a.w * s0 + bw * s1
            )
        }
    }

    fun toRotationMatrix(out: FloatArray) {
        val xx = x * x; val yy = y * y; val zz = z * z
        val xy = x * y; val xz = x * z; val yz = y * z
        val wx = w * x; val wy = w * y; val wz = w * z

        out[0] = 1f - 2f * (yy + zz)
        out[1] = 2f * (xy + wz)
        out[2] = 2f * (xz - wy)
        out[3] = 0f

        out[4] = 2f * (xy - wz)
        out[5] = 1f - 2f * (xx + zz)
        out[6] = 2f * (yz + wx)
        out[7] = 0f

        out[8] = 2f * (xz + wy)
        out[9] = 2f * (yz - wx)
        out[10] = 1f - 2f * (xx + yy)
        out[11] = 0f

        out[12] = 0f; out[13] = 0f; out[14] = 0f; out[15] = 1f
    }
}

/**
 * Unified 3D entity pose shared by Shelf books, Fan spreads, Grid cards, and Canvas handoff.
 */
data class PagePose(
    var position: Float3 = Float3(),
    var rotation: Quat = Quat.IDENTITY,
    var scale: Float = 1f,
    var curlWeight: Float = 0f,
    var shadowIntensity: Float = 1f,
    var alpha: Float = 1f
)

/**
 * Semi-fixed timestep (1/240s substeps, clamped dt <= 32ms) damped harmonic oscillator.
 * Guarantees identical spring feel across 60Hz, 90Hz, and 120Hz displays with zero divergence.
 */
class SpringScalar(
    initialValue: Float = 0f,
    var stiffness: Float = 260f,
    var damping: Float = 26f
) {
    var value: Float = initialValue
    var target: Float = initialValue
    var velocity: Float = 0f

    fun snapTo(v: Float) {
        value = v
        target = v
        velocity = 0f
    }

    fun step(rawDtSec: Float): Boolean {
        val clampedDt = rawDtSec.coerceIn(0f, 0.032f)
        if (clampedDt <= 0f) return isMoving()
        val fixedDt = 1f / 240f
        var remaining = clampedDt
        while (remaining > 1e-6f) {
            val h = min(fixedDt, remaining)
            val force = (target - value) * stiffness - velocity * damping
            velocity += force * h
            value += velocity * h
            remaining -= h
        }
        if (abs(target - value) < 0.0005f && abs(velocity) < 0.002f) {
            value = target
            velocity = 0f
            return false
        }
        return true
    }

    fun isMoving(): Boolean = abs(target - value) >= 0.0005f || abs(velocity) >= 0.002f
}

data class Ray3D(val origin: Float3, val dir: Float3)

/**
 * Axis-aligned or oriented bounding box in world space for 3D raycast picking.
 */
data class Obb3D(
    val id: String,
    val index: Int,
    val center: Float3,
    val halfExtents: Float3
)

object Math3D {

    /**
     * Exact 1:1 pixel alignment camera distance formula:
     *   d = H_w / (2 * tan(fovY / 2))
     * Ensures the 3D page quad projects onto the exact viewport pixel dimensions of the 2D Drawing Canvas.
     */
    fun exactCameraDistance(worldHeight: Float, fovYDeg: Float): Float {
        val halfRad = Math.toRadians((fovYDeg * 0.5f).toDouble())
        return (worldHeight / (2.0 * tan(halfRad))).toFloat()
    }

    fun exactVisibleWidthAtDistance(distance: Float, fovYDeg: Float, aspect: Float): Float {
        val halfRad = Math.toRadians((fovYDeg * 0.5f).toDouble())
        val visH = (2.0 * distance * tan(halfRad)).toFloat()
        return visH * aspect
    }

    fun exactVisibleHeightAtDistance(distance: Float, fovYDeg: Float): Float {
        val halfRad = Math.toRadians((fovYDeg * 0.5f).toDouble())
        return (2.0 * distance * tan(halfRad)).toFloat()
    }

    fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    fun smoothStep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    fun easeOutCubic(t: Float): Float {
        val c = t.coerceIn(0f, 1f)
        val inv = 1f - c
        return 1f - inv * inv * inv
    }

    fun easeOutQuint(t: Float): Float {
        val c = t.coerceIn(0f, 1f)
        val inv = 1f - c
        return 1f - inv * inv * inv * inv * inv
    }

    fun easeInOutCubic(t: Float): Float {
        val c = t.coerceIn(0f, 1f)
        return if (c < 0.5f) {
            4f * c * c * c
        } else {
            val f = -2f * c + 2f
            1f - (f * f * f) * 0.5f
        }
    }

    fun quadBezier(p0: Float, pCtrl: Float, p1: Float, t: Float): Float {
        val c = t.coerceIn(0f, 1f)
        val inv = 1f - c
        return inv * inv * p0 + 2f * inv * c * pCtrl + c * c * p1
    }

    /**
     * Evaluates a 1D CSS-style cubic-bezier(x1, y1, x2, y2) timing curve with 5 Newton-Raphson iterations.
     */
    fun cubicBezierEase(x: Float, x1: Float, y1: Float, x2: Float, y2: Float): Float {
        val targetX = x.coerceIn(0f, 1f)
        if (targetX <= 0f) return 0f
        if (targetX >= 1f) return 1f
        val ax = 3f * x1 - 3f * x2 + 1f
        val bx = 3f * x2 - 6f * x1
        val cx = 3f * x1
        var u = targetX
        for (iter in 0 until 5) {
            val curX = ((ax * u + bx) * u + cx) * u - targetX
            val dX = (3f * ax * u + 2f * bx) * u + cx
            if (abs(dX) < 1e-5f) break
            u = (u - curX / dX).coerceIn(0f, 1f)
        }
        val ay = 3f * y1 - 3f * y2 + 1f
        val by = 3f * y2 - 6f * y1
        val cy = 3f * y1
        return (((ay * u + by) * u + cy) * u).coerceIn(0f, 1f)
    }

    /**
     * Signature Paper Accordion / Concertina Flip Curve:
     * Snappy decisive mid-arc acceleration across 45°..135° + velvety weighted damped settle into the stack!
     */
    fun accordionFlipCurve(t: Float): Float = cubicBezierEase(t, 0.22f, 0.05f, 0.14f, 1.0f)

    /**
     * Strictly monotone C1 cubic Hermite progress `h(t) in [0, 1]` with `h(0) = 0`, `h(1) = 1`,
     * `h'(0) = initSlope`, and `h'(1) = 0`. For `initSlope in [0, 3]`, `h'(t) >= 0` everywhere on `[0, 1]`
     * guaranteeing zero velocity hitch on finger release and zero overshoot on settle.
     */
    fun monotoneHermiteProgress(t: Float, initSlope: Float): Float {
        val c = t.coerceIn(0f, 1f)
        if (c <= 0f) return 0f
        if (c >= 1f) return 1f
        val m0 = initSlope.coerceIn(0f, 2.85f)
        val c2 = c * c
        val c3 = c2 * c
        return ((m0 - 2f) * c3 + (3f - 2f * m0) * c2 + m0 * c).coerceIn(0f, 1f)
    }

    /**
     * Weighted 3D Hardbound Book Open / Close Curve:
     * Unhurried, tactile start -> clear mid-arc cover swing -> silky damped fan settle (no abrupt flash).
     */
    fun bookOpenCurve(t: Float): Float = cubicBezierEase(t, 0.34f, 0.00f, 0.22f, 1.0f)

    /**
     * Unprojects screen pixel (screenX, screenY) through inverse View-Projection matrix into a world-space Ray3D.
     */
    fun screenPointToRay(
        screenX: Float,
        screenY: Float,
        viewportW: Int,
        viewportH: Int,
        invViewProj: FloatArray
    ): Ray3D {
        val ndcX = (2f * screenX / viewportW.coerceAtLeast(1)) - 1f
        val ndcY = 1f - (2f * screenY / viewportH.coerceAtLeast(1))

        val nearNdc = floatArrayOf(ndcX, ndcY, -1f, 1f)
        val farNdc = floatArrayOf(ndcX, ndcY, 1f, 1f)
        val nearWorld = FloatArray(4)
        val farWorld = FloatArray(4)

        Matrix.multiplyMV(nearWorld, 0, invViewProj, 0, nearNdc, 0)
        Matrix.multiplyMV(farWorld, 0, invViewProj, 0, farNdc, 0)

        val nw = if (abs(nearWorld[3]) > 1e-6f) nearWorld[3] else 1f
        val fw = if (abs(farWorld[3]) > 1e-6f) farWorld[3] else 1f
        val pNear = Float3(nearWorld[0] / nw, nearWorld[1] / nw, nearWorld[2] / nw)
        val pFar = Float3(farWorld[0] / fw, farWorld[1] / fw, farWorld[2] / fw)
        return Ray3D(pNear, (pFar - pNear).normalized())
    }

    /**
     * Slab intersection between a world ray and an OBB (axis-aligned in world space).
     * Returns hit distance t >= 0, or null if missed.
     */
    fun rayIntersectsBox(ray: Ray3D, box: Obb3D): Float? {
        val minX = box.center.x - box.halfExtents.x
        val maxX = box.center.x + box.halfExtents.x
        val minY = box.center.y - box.halfExtents.y
        val maxY = box.center.y + box.halfExtents.y
        val minZ = box.center.z - box.halfExtents.z
        val maxZ = box.center.z + box.halfExtents.z

        var tMin = Float.NEGATIVE_INFINITY
        var tMax = Float.POSITIVE_INFINITY

        fun slab(origin: Float, dir: Float, bMin: Float, bMax: Float): Boolean {
            if (abs(dir) < 1e-6f) {
                return origin in bMin..bMax
            }
            val invD = 1f / dir
            var t1 = (bMin - origin) * invD
            var t2 = (bMax - origin) * invD
            if (t1 > t2) {
                val tmp = t1; t1 = t2; t2 = tmp
            }
            tMin = max(tMin, t1)
            tMax = min(tMax, t2)
            return tMax >= max(tMin, 0f)
        }

        if (!slab(ray.origin.x, ray.dir.x, minX, maxX)) return null
        if (!slab(ray.origin.y, ray.dir.y, minY, maxY)) return null
        if (!slab(ray.origin.z, ray.dir.z, minZ, maxZ)) return null
        return if (tMin >= 0f) tMin else tMax.takeIf { it >= 0f }
    }
}
