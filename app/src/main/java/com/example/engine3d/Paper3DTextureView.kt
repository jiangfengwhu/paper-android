package com.example.engine3d

import android.content.Context
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES30
import android.opengl.Matrix
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Choreographer
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.TextureView
import android.view.VelocityTracker
import com.example.data.model.PageContent
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * Layer 1 Unified True-3D Interactive Scene Host (TextureView + EGL14 + OpenGL ES 3.0+ + Choreographer).
 * - Uses TextureView so Jetpack Compose frosted HUDs, sheets, and dialogs composite with zero black borders.
 * - Renders the 5-node procedural 3D hardbound books (BackCover, PaperBlockLeft/Right, Spine, FrontCover),
 *   the 24x2 zero-GC dynamic curling page, the 3D Fan Spread, and the 3D Plane Grid in ONE coordinate system.
 * - Suspends its Choreographer render loop immediately upon 1:1 pixel handoff to the 2D Drawing Canvas.
 */
class Paper3DTextureView(
    context: Context,
    val controller: Unified3DSceneController,
    parsePageContent: (String) -> PageContent
) : TextureView(context), TextureView.SurfaceTextureListener {

    private var renderThread: HandlerThread? = null
    private var renderHandler: Handler? = null

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE

    private val shaders = GlShaderPrograms()
    private val backdropMesh = FullScreenQuadMesh()
    private val centeredQuad = CardQuadMesh(pivotAtLeftEdge = false)
    private val leftPivotQuad = CardQuadMesh(pivotAtLeftEdge = true)
    private val boxMesh = BoxMesh()
    private val leftThickCard = RoundedThickCardMesh(anchorRightEdge = true, cornerRadiusNorm = 0.068f, cornerSegments = 6)
    private val rightThickCard = RoundedThickCardMesh(anchorRightEdge = false, cornerRadiusNorm = 0.068f, cornerSegments = 6)
    private val bookBoardMesh = RoundedThickCardMesh(anchorRightEdge = false, cornerRadiusNorm = 0.062f, cornerSegments = 6)
    private val paperBlockMesh = RoundedThickCardMesh(anchorRightEdge = false, cornerRadiusNorm = 0.052f, cornerSegments = 6)
    private val turningLeafMesh = DynamicCurlPageMesh(cols = 28, rows = 12)

    val lodTextures = LodTextureManager(
        context = context.applicationContext,
        parsePageContent = parsePageContent,
        onTextureReady = { requestRender() }
    )

    @Volatile private var isPaused = false
    @Volatile private var isSurfaceReady = false
    @Volatile private var frameScheduled = false
    private var lastFrameNanos = 0L

    // Reusable matrices on GL thread (zero per-frame allocations)
    private val modelMatrix = FloatArray(16)
    private val mvpMatrix = FloatArray(16)
    private val bookRootMatrix = FloatArray(16)
    private val localMatrix = FloatArray(16)

    // Unified touch gesture detectors
    private var velocityTracker: VelocityTracker? = null
    private var downTouchX = 0f
    private var downTouchY = 0f
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var isSingleFingerDragging = false
    private var activePointerId = MotionEvent.INVALID_POINTER_ID

    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            controller.onSingleTap(e.x, e.y)
            return true
        }

        override fun onLongPress(e: MotionEvent) {
            controller.onLongPress(e.x, e.y)
        }
    })

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
            isSingleFingerDragging = false
            controller.onPinchBegin(detector.focusX, detector.focusY)
            return true
        }

        override fun onScale(detector: ScaleGestureDetector): Boolean {
            controller.onPinchScale(detector.scaleFactor)
            return true
        }

        override fun onScaleEnd(detector: ScaleGestureDetector) {
            controller.onPinchEnd()
        }
    })

    private val frameCallback = Choreographer.FrameCallback { frameTimeNanos ->
        frameScheduled = false
        if (isPaused || !isSurfaceReady) return@FrameCallback
        renderHandler?.post {
            renderFrameOnGlThread(frameTimeNanos)
        }
    }

    init {
        isOpaque = true
        surfaceTextureListener = this
    }

    fun requestRender() {
        if (isPaused || !isSurfaceReady) return
        if (!frameScheduled) {
            frameScheduled = true
            post {
                if (!isPaused && isSurfaceReady) {
                    Choreographer.getInstance().postFrameCallback(frameCallback)
                } else {
                    frameScheduled = false
                }
            }
        }
    }

    fun pauseRendering() {
        isPaused = true
        frameScheduled = false
        post { Choreographer.getInstance().removeFrameCallback(frameCallback) }
    }

    fun resumeRendering() {
        isPaused = false
        lastFrameNanos = 0L
        requestRender()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (isPaused || controller.mode == SceneMode.CANVAS_HANDOFF) return false

        scaleDetector.onTouchEvent(event)
        gestureDetector.onTouchEvent(event)

        if (scaleDetector.isInProgress) {
            if (controller.isDraggingGridCard) {
                controller.onReorderDragEnd()
            }
            velocityTracker?.recycle()
            velocityTracker = null
            return true
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain().apply { addMovement(event) }
                activePointerId = event.getPointerId(0)
                downTouchX = event.x
                downTouchY = event.y
                lastTouchX = event.x
                lastTouchY = event.y
                isSingleFingerDragging = false
            }
            MotionEvent.ACTION_MOVE -> {
                val pIdx = event.findPointerIndex(activePointerId)
                if (pIdx >= 0 && event.pointerCount == 1) {
                    val x = event.getX(pIdx)
                    val y = event.getY(pIdx)
                    if (controller.isDraggingGridCard) {
                        controller.onReorderDragMove(x, y)
                        lastTouchX = x
                        lastTouchY = y
                        return true
                    }
                    velocityTracker?.addMovement(event)
                    val dx = x - lastTouchX
                    val dy = y - lastTouchY
                    if (!isSingleFingerDragging && (abs(x - downTouchX) > 6f || abs(y - downTouchY) > 6f)) {
                        isSingleFingerDragging = true
                        controller.onDragStart(downTouchX, downTouchY)
                    }
                    if (isSingleFingerDragging) {
                        controller.onDragMove(x, y, dx, dy)
                    }
                    lastTouchX = x
                    lastTouchY = y
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (controller.isDraggingGridCard) {
                    controller.onReorderDragEnd()
                } else if (isSingleFingerDragging) {
                    velocityTracker?.addMovement(event)
                    velocityTracker?.computeCurrentVelocity(1000)
                    val vx = velocityTracker?.xVelocity ?: 0f
                    val vy = velocityTracker?.yVelocity ?: 0f
                    controller.onDragEnd(vx, vy)
                }
                isSingleFingerDragging = false
                activePointerId = MotionEvent.INVALID_POINTER_ID
                velocityTracker?.recycle()
                velocityTracker = null
            }
        }
        return true
    }

    // region TextureView.SurfaceTextureListener & EGL14 Lifecycle

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        controller.setViewport(width, height)
        val thread = HandlerThread("InkPaper3DRenderThread").apply { start() }
        renderThread = thread
        val handler = Handler(thread.looper)
        renderHandler = handler

        handler.post {
            if (initEgl(surface)) {
                GLES30.glViewport(0, 0, width, height)
                shaders.init()
                backdropMesh.init()
                centeredQuad.init()
                leftPivotQuad.init()
                boxMesh.init()
                leftThickCard.init()
                rightThickCard.init()
                bookBoardMesh.init()
                paperBlockMesh.init()
                turningLeafMesh.init()
                lodTextures.initSystemTextures()
                isSurfaceReady = true
                lastFrameNanos = 0L
                renderFrameOnGlThread(System.nanoTime())
            }
        }
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        controller.setViewport(width, height)
        renderHandler?.post {
            if (isSurfaceReady) {
                GLES30.glViewport(0, 0, width, height)
                renderFrameOnGlThread(System.nanoTime())
            }
        }
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        isSurfaceReady = false
        frameScheduled = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        val handler = renderHandler
        val thread = renderThread
        renderHandler = null
        renderThread = null

        handler?.post {
            lodTextures.releaseOnGlThread()
            shaders.release()
            backdropMesh.release()
            centeredQuad.release()
            leftPivotQuad.release()
            boxMesh.release()
            leftThickCard.release()
            rightThickCard.release()
            bookBoardMesh.release()
            paperBlockMesh.release()
            turningLeafMesh.release()
            releaseEgl()
            thread?.quitSafely()
        }
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        lodTextures.destroy()
    }

    private fun initEgl(surface: SurfaceTexture): Boolean {
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (eglDisplay == EGL14.EGL_NO_DISPLAY) return false
        val version = IntArray(2)
        if (!EGL14.eglInitialize(eglDisplay, version, 0, version, 1)) return false

        val config = chooseEglConfig(msaaSamples = 4) ?: chooseEglConfig(msaaSamples = 0) ?: return false
        val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE)
        eglContext = EGL14.eglCreateContext(eglDisplay, config, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
        if (eglContext == EGL14.EGL_NO_CONTEXT) return false

        val surfAttribs = intArrayOf(EGL14.EGL_NONE)
        eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, config, surface, surfAttribs, 0)
        if (eglSurface == EGL14.EGL_NO_SURFACE) return false

        return EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)
    }

    private fun chooseEglConfig(msaaSamples: Int): EGLConfig? {
        val attribs = if (msaaSamples > 0) {
            intArrayOf(
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_DEPTH_SIZE, 24,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SAMPLE_BUFFERS, 1,
                EGL14.EGL_SAMPLES, msaaSamples,
                EGL14.EGL_NONE
            )
        } else {
            intArrayOf(
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_DEPTH_SIZE, 16,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_NONE
            )
        }
        val configs = arrayOfNulls<EGLConfig>(1)
        val num = IntArray(1)
        if (!EGL14.eglChooseConfig(eglDisplay, attribs, 0, configs, 0, 1, num, 0) || num[0] <= 0) {
            return null
        }
        return configs[0]
    }

    private fun releaseEgl() {
        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglDisplay, eglSurface)
            if (eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(eglDisplay, eglContext)
            EGL14.eglTerminate(eglDisplay)
        }
        eglDisplay = EGL14.EGL_NO_DISPLAY
        eglContext = EGL14.EGL_NO_CONTEXT
        eglSurface = EGL14.EGL_NO_SURFACE
    }

    // endregion

    // region Main Unified 3D Render Pipeline

    private fun renderFrameOnGlThread(nowNanos: Long) {
        if (!isSurfaceReady || isPaused) return

        val dtSec = if (lastFrameNanos == 0L) 0.016f else ((nowNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0f, 0.032f)
        lastFrameNanos = nowNanos

        val needsMoreFrames = controller.stepPhysics(dtSec)
        lodTextures.processPendingUploadsOnGlThread(maxPerFrame = 2)

        GLES30.glClearColor(0.23f, 0.26f, 0.36f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)

        val openP = controller.bookOpenSpring.value.coerceIn(0f, 1f)
        val gridFan = controller.gridFanSpring.value.coerceIn(0f, 1f)

        // 1. Studio Backdrop Gradient (interpolates smoothly Slate-Lavender <-> Twilight Navy)
        drawBackdrop(openP)

        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthFunc(GLES30.GL_LEQUAL)

        // 2. Render 3D Desk-Perspective Hardbound Books:
        //    Stage 1 [0.00..0.32]: Smooth lift & center toward comfortable viewing distance
        //    Stage 2 [0.22..0.62]: Hardcover swings gracefully around spine with soft inner lighting
        //    Shell fades out cleanly behind emerging pages over [0.50..0.68] — ZERO hard cut & ZERO 1-frame flash!
        if (openP < 0.70f) {
            drawShelfBooks(openP)
        }

        // 3. Render Open Pages in Unified 3D Space with ZERO dual-renderer crossfade flash!
        //    - Pure Interactive Origin-Anchored Accordion activates seamlessly at exact 0px alignment (openP >= 0.985 && gridFan <= 0.008)
        //    - Otherwise ONE single set of unified 3D page entities morphs continuously across Book-Dealing [0.44..1.0] <-> Grid <-> Accordion!
        if (openP >= 0.985f && gridFan <= 0.008f) {
            drawFanSpreadWithDynamicCurl(alpha = 1f)
        } else if (openP >= 0.44f) {
            drawUnifiedMorphingPages(openP, gridFan)
        }

        if (!EGL14.eglSwapBuffers(eglDisplay, eglSurface)) {
            Log.w(TAG, "eglSwapBuffers failed")
        }

        if (needsMoreFrames) {
            requestRender()
        }
    }

    private fun drawBackdrop(openP: Float) {
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glUseProgram(shaders.backdropProgram)

        val t = Math3D.smoothStep(0f, 1f, openP)
        // Muted Slate-Lavender (#7D7F97 -> #72738B -> #676880) <-> Deep Twilight Slate-Navy (#38415E -> #303852 -> #272F46)
        GLES30.glUniform3f(
            shaders.uBgTopColor,
            Math3D.lerp(0.490f, 0.220f, t),
            Math3D.lerp(0.498f, 0.255f, t),
            Math3D.lerp(0.592f, 0.369f, t)
        )
        GLES30.glUniform3f(
            shaders.uBgMidColor,
            Math3D.lerp(0.447f, 0.188f, t),
            Math3D.lerp(0.451f, 0.220f, t),
            Math3D.lerp(0.545f, 0.322f, t)
        )
        GLES30.glUniform3f(
            shaders.uBgBotColor,
            Math3D.lerp(0.404f, 0.153f, t),
            Math3D.lerp(0.408f, 0.184f, t),
            Math3D.lerp(0.502f, 0.275f, t)
        )
        backdropMesh.draw()
    }

    /**
     * Renders every notebook on the Shelf as a seamless, flush-spine 3D Hardbound Volume:
     * - Desk perspective pose: unfocused books rest tilted slightly back on the studio desk with subtle lateral
     *   perspective yaw, while the focused book lifts and squares smoothly toward the camera.
     * - Zero-jitter 3D cover badge drawn directly on the focused FrontCover's exact GL modelMatrix!
     * - 3-Stage Book Open:
     *   * Stage 1 [0.00..0.28]: Book lifts & stands upright with a crisp 3/4 showcase rotation revealing its thick white page stack.
     *   * Stage 2 [0.28..0.56]: Front hardcover swings open 0° -> -179.5° revealing live Page 0 (handed off cleanly at 0.56!).
     */
    private fun drawShelfBooks(openP: Float) {
        val journals = controller.journals
        if (journals.isEmpty()) return
        val openingId = controller.activeJournalId ?: controller.focusedJournal()?.id
        val firstPage = controller.pages.firstOrNull()
        val firstPageTex = if (firstPage != null) lodTextures.getPageTexture(firstPage, requestHighRes = true) else lodTextures.endpaperTex

        GLES30.glEnable(GLES30.GL_CULL_FACE)
        GLES30.glCullFace(GLES30.GL_BACK)

        for (i in journals.indices) {
            val journal = journals[i]
            val slot = controller.computeShelfSlot(i)
            val isOpeningBook = journal.id == openingId

            val bookAlpha = if (isOpeningBook) {
                (1f - Math3D.smoothStep(0.50f, 0.68f, openP)).coerceIn(0f, 1f)
            } else {
                (1f - Math3D.smoothStep(0.0f, 0.28f, openP)).coerceIn(0f, 1f)
            }
            if (bookAlpha <= 0.01f) continue

            val coverTex = lodTextures.getCoverTexture(journal)
            // Stage 1 [0.00..0.32]: Book lifts smoothly & centers toward comfortable viewing distance
            val standUpT = if (isOpeningBook) Math3D.easeInOutCubic((openP / 0.32f).coerceIn(0f, 1f)) else 0f
            val liftScaleBoost = if (isOpeningBook) (1f + 0.055f * standUpT) else 1f
            val w = slot.width * slot.scale * liftScaleBoost
            val h = slot.height * slot.scale * liftScaleBoost
            val thickness = slot.depth * slot.scale * liftScaleBoost
            val boardDepth = (thickness * 0.115f).coerceAtLeast(0.022f)
            val paperDepth = (thickness - boardDepth * 2f).coerceAtLeast(0.06f)

            val standArc = sin(standUpT * PI.toFloat())
            val standYawDeg = if (isOpeningBook) (-20f * standArc) else 0f
            val standPitchDeg = if (isOpeningBook) (-5.5f * standArc) else 0f

            // Stage 2 [0.22..0.62]: Front cover swings gracefully 0° -> -174° around spine while spine glides to X = 0
            val coverOpenT = if (isOpeningBook) Math3D.easeInOutCubic(((openP - 0.22f) / 0.40f).coerceIn(0f, 1f)) else 0f
            val openThetaRad = coverOpenT * (PI.toFloat() * 0.967f)
            val sideExitX = if (!isOpeningBook && openP > 0.001f) {
                (if (slot.centerX >= 0f) 1f else -1f) * Math3D.easeInOutCubic((openP / 0.34f).coerceIn(0f, 1f)) * 5.2f
            } else 0f

            val shellRecedeZ = if (isOpeningBook) -0.14f * Math3D.smoothStep(0.50f, 0.68f, openP) else 0f
            val rootX = slot.centerX + sideExitX + (w * 0.5f) * sin(openThetaRad * 0.5f)
            val rootY = slot.bottomY + h * 0.5f + 0.06f * standUpT
            val rootZ = slot.z + 0.32f * standUpT + shellRecedeZ

            val finalPitchX = slot.pitchXDeg * (1f - standUpT) + standPitchDeg
            val finalYawY = slot.yawYDeg * (1f - standUpT) + standYawDeg

            // 1. Layered Soft Studio Cast Shadows underneath BookRoot (richer grounded elevation for focused book)
            GLES30.glDisable(GLES30.GL_CULL_FACE)
            val shadowSoft = 0.25f + 0.10f * slot.focusAmount + 0.04f * standUpT
            val shadowOffsetX = 0.062f + 0.055f * slot.focusAmount + 0.04f * standUpT
            val shadowOffsetY = -0.082f - 0.105f * slot.focusAmount - 0.055f * standUpT
            // Primary broad ambient studio drop shadow
            drawSoftShadow(
                cx = rootX + shadowOffsetX - (w * 0.48f) * coverOpenT,
                cy = rootY + shadowOffsetY,
                cz = rootZ - thickness * 0.65f - 0.17f - 0.07f * slot.focusAmount,
                w = w * (1.04f + 0.96f * coverOpenT),
                h = h * (1.02f + 0.02f * slot.focusAmount),
                alpha = (0.31f + 0.23f * slot.focusAmount) * bookAlpha,
                softness = shadowSoft,
                rotXDeg = finalPitchX * 0.6f,
                rotYDeg = finalYawY * 0.6f
            )
            // Secondary closer grounding shadow directly beneath bottom-right edge (deepens tactile floating depth)
            if (coverOpenT < 0.35f) {
                val closeShadowAlpha = (0.14f + 0.12f * slot.focusAmount) * bookAlpha * (1f - coverOpenT / 0.35f)
                drawSoftShadow(
                    cx = rootX + shadowOffsetX * 0.55f,
                    cy = rootY + shadowOffsetY * 0.58f,
                    cz = rootZ - thickness * 0.56f - 0.08f,
                    w = w * 0.97f,
                    h = h * 0.97f,
                    alpha = closeShadowAlpha,
                    softness = 0.17f + 0.05f * slot.focusAmount,
                    rotXDeg = finalPitchX * 0.75f,
                    rotYDeg = finalYawY * 0.75f
                )
            }
            GLES30.glEnable(GLES30.GL_CULL_FACE)

            // Build unified BookRoot rigid transform (shared by BackCover, PaperBlock, SpineWall, FrontCover, & 3D Badge!)
            Matrix.setIdentityM(bookRootMatrix, 0)
            Matrix.translateM(bookRootMatrix, 0, rootX, rootY, rootZ)
            if (abs(finalYawY) > 0.02f) Matrix.rotateM(bookRootMatrix, 0, finalYawY, 0f, 1f, 0f)
            if (abs(finalPitchX) > 0.02f) Matrix.rotateM(bookRootMatrix, 0, finalPitchX, 1f, 0f, 0f)

            val localSpineX = -w * 0.5f

            // 2. BackCover (solid thick rounded-corner hardbound board at local z = -thickness*0.5 + boardDepth*0.5)
            val backBoardZ = -thickness * 0.5f + boardDepth * 0.5f
            Matrix.setIdentityM(localMatrix, 0)
            Matrix.translateM(localMatrix, 0, localSpineX, 0f, backBoardZ)
            Matrix.scaleM(localMatrix, 0, w, h, boardDepth)
            Matrix.multiplyMM(modelMatrix, 0, bookRootMatrix, 0, localMatrix, 0)
            drawStudioMesh(
                meshDraw = { bookBoardMesh.drawFrontFace() },
                frontTex = lodTextures.endpaperTex,
                backTex = lodTextures.endpaperTex,
                useBackTex = false,
                frontUvRect = FULL_UV,
                backUvRect = FULL_UV,
                materialType = 0,
                gutterStrength = 0f,
                cornerRadius = 0f,
                leftRound = 0f,
                selectedBorder = 0f,
                alpha = bookAlpha
            )
            drawStudioMesh(
                meshDraw = { bookBoardMesh.drawBackFace() },
                frontTex = coverTex,
                backTex = coverTex,
                useBackTex = false,
                frontUvRect = FULL_UV,
                backUvRect = FULL_UV,
                materialType = 1,
                gutterStrength = 0f,
                cornerRadius = 0f,
                leftRound = 0f,
                selectedBorder = 0f,
                alpha = bookAlpha
            )
            drawStudioMesh(
                meshDraw = { bookBoardMesh.drawSideRim() },
                frontTex = lodTextures.whiteFallbackTex,
                backTex = lodTextures.whiteFallbackTex,
                useBackTex = false,
                frontUvRect = FULL_UV,
                backUvRect = FULL_UV,
                materialType = 1,
                gutterStrength = 0f,
                cornerRadius = 0f,
                leftRound = 0f,
                selectedBorder = 0f,
                alpha = bookAlpha,
                tintR = 0.90f, tintG = 0.89f, tintB = 0.87f
            )

            // 3. Recessed Thick Cream PaperBlock (prominent layered cream fore-edge, smooth height match on open)
            val paperBlockWScale = Math3D.lerp(0.978f, 0.988f, coverOpenT)
            val paperBlockHScale = Math3D.lerp(0.976f, 0.992f, coverOpenT)
            Matrix.setIdentityM(localMatrix, 0)
            Matrix.translateM(localMatrix, 0, localSpineX + 0.004f, 0f, 0f)
            Matrix.scaleM(localMatrix, 0, w * paperBlockWScale, h * paperBlockHScale, paperDepth)
            Matrix.multiplyMM(modelMatrix, 0, bookRootMatrix, 0, localMatrix, 0)
            drawStudioMesh(
                meshDraw = { paperBlockMesh.drawSideRim() },
                frontTex = lodTextures.paperEdgeTex,
                backTex = lodTextures.paperEdgeTex,
                useBackTex = false,
                frontUvRect = FULL_UV,
                backUvRect = FULL_UV,
                materialType = 2,
                gutterStrength = 0f,
                cornerRadius = 0f,
                leftRound = 0f,
                selectedBorder = 0f,
                alpha = bookAlpha,
                tintR = 0.995f, tintG = 0.988f, tintB = 0.970f
            )
            // Top surface of PaperBlock reveals Page 0 Right-Half continuously throughout Stage 2 cover opening!
            drawStudioMesh(
                meshDraw = { paperBlockMesh.drawFrontFace() },
                frontTex = if (isOpeningBook && coverOpenT > 0.005f) firstPageTex else lodTextures.whiteFallbackTex,
                backTex = lodTextures.whiteFallbackTex,
                useBackTex = false,
                frontUvRect = if (isOpeningBook && coverOpenT > 0.005f) RIGHT_HALF_UV else FULL_UV,
                backUvRect = FULL_UV,
                materialType = 0,
                gutterStrength = if (isOpeningBook && coverOpenT > 0.005f) 0.45f else 0f,
                cornerRadius = 0f,
                leftRound = 0f,
                selectedBorder = 0f,
                alpha = bookAlpha
            )

            // 4. Flush Flat Cloth Spine Wall (sealed strictly within [-thickness/2, +thickness/2] at local x = localSpineX)
            Matrix.setIdentityM(localMatrix, 0)
            Matrix.translateM(localMatrix, 0, localSpineX, 0f, 0f)
            Matrix.scaleM(localMatrix, 0, 1f, h, thickness)
            Matrix.multiplyMM(modelMatrix, 0, bookRootMatrix, 0, localMatrix, 0)
            drawStudioMesh(
                meshDraw = { bookBoardMesh.drawSpineWall() },
                frontTex = coverTex,
                backTex = coverTex,
                useBackTex = false,
                frontUvRect = floatArrayOf(0.018f, 0f, 0.055f, 1f),
                backUvRect = floatArrayOf(0.018f, 0f, 0.055f, 1f),
                materialType = 1,
                gutterStrength = 0f,
                cornerRadius = 0f,
                leftRound = 0f,
                selectedBorder = 0f,
                alpha = bookAlpha
            )

            // 5. FrontCover (solid thick rounded-corner hardbound board hinging cleanly around localSpineX)
            val coverDeg = -Math.toDegrees(openThetaRad.toDouble()).toFloat()
            val frontBoardZ = thickness * 0.5f - boardDepth * 0.5f
            Matrix.setIdentityM(localMatrix, 0)
            Matrix.translateM(localMatrix, 0, localSpineX, 0f, frontBoardZ)
            if (abs(coverDeg) > 0.01f) {
                Matrix.rotateM(localMatrix, 0, coverDeg, 0f, 1f, 0f)
            }
            Matrix.scaleM(localMatrix, 0, w, h, boardDepth)
            Matrix.multiplyMM(modelMatrix, 0, bookRootMatrix, 0, localMatrix, 0)
            drawStudioMesh(
                meshDraw = { bookBoardMesh.drawFrontFace() },
                frontTex = coverTex,
                backTex = coverTex,
                useBackTex = false,
                frontUvRect = FULL_UV,
                backUvRect = FULL_UV,
                materialType = 1,
                gutterStrength = 0f,
                cornerRadius = 0f,
                leftRound = 0f,
                selectedBorder = 0f,
                alpha = bookAlpha
            )
            drawStudioMesh(
                meshDraw = { bookBoardMesh.drawBackFace() },
                frontTex = if (isOpeningBook && coverOpenT > 0.005f) firstPageTex else lodTextures.endpaperTex,
                backTex = lodTextures.endpaperTex,
                useBackTex = false,
                frontUvRect = if (isOpeningBook && coverOpenT > 0.005f) LEFT_HALF_UV else FULL_UV,
                backUvRect = FULL_UV,
                materialType = 0,
                gutterStrength = 0.28f,
                cornerRadius = 0f,
                leftRound = 2.0f,
                selectedBorder = 0f,
                alpha = bookAlpha
            )
            drawStudioMesh(
                meshDraw = { bookBoardMesh.drawSideRim() },
                frontTex = lodTextures.whiteFallbackTex,
                backTex = lodTextures.whiteFallbackTex,
                useBackTex = false,
                frontUvRect = FULL_UV,
                backUvRect = FULL_UV,
                materialType = 2,
                gutterStrength = 0f,
                cornerRadius = 0f,
                leftRound = 0f,
                selectedBorder = 0f,
                alpha = bookAlpha,
                tintR = 0.975f, tintG = 0.965f, tintB = 0.945f
            )

            // 6. Zero-Jitter 3D Cover Sliders Badge pinned directly to the focused FrontCover transform
            val badgeAlpha = bookAlpha * Math3D.smoothStep(0.48f, 0.92f, slot.focusAmount) * (1f - Math3D.smoothStep(0.0f, 0.10f, openP))
            if (badgeAlpha > 0.02f && lodTextures.coverBadgeTex != 0) {
                val badgeScale = Math3D.lerp(0.78f, 1.0f, Math3D.easeOutCubic(badgeAlpha))
                val badgeSize = w * 0.138f * badgeScale
                Matrix.setIdentityM(localMatrix, 0)
                Matrix.translateM(localMatrix, 0, localSpineX, 0f, frontBoardZ)
                if (abs(coverDeg) > 0.01f) {
                    Matrix.rotateM(localMatrix, 0, coverDeg, 0f, 1f, 0f)
                }
                Matrix.translateM(localMatrix, 0, w * 0.862f, h * 0.392f, boardDepth * 0.5f + 0.004f)
                Matrix.scaleM(localMatrix, 0, badgeSize, badgeSize, 1f)
                Matrix.multiplyMM(modelMatrix, 0, bookRootMatrix, 0, localMatrix, 0)

                GLES30.glDisable(GLES30.GL_CULL_FACE)
                drawStudioMesh(
                    meshDraw = { centeredQuad.draw() },
                    frontTex = lodTextures.coverBadgeTex,
                    backTex = lodTextures.coverBadgeTex,
                    useBackTex = false,
                    frontUvRect = FULL_UV,
                    backUvRect = FULL_UV,
                    materialType = 3,
                    gutterStrength = 0f,
                    cornerRadius = 0f,
                    leftRound = 0f,
                    selectedBorder = 0f,
                    alpha = badgeAlpha
                )
                GLES30.glEnable(GLES30.GL_CULL_FACE)
            }
        }

        GLES30.glDisable(GLES30.GL_CULL_FACE)
    }

    /**
     * Single Unified 3D Page Entity Renderer for BOTH:
     * 1) Stage 2 Book-Open Sequential Card Dealing (openP: 0.42 -> 1.00):
     *    Cards lift one-by-one from the opened book along curved 3D Quadratic Bezier trajectories
     *    with non-linear easeOutCubic deceleration and aerodynamic 3D banking/pitch/roll!
     * 2) Zero-Flash Grid <-> Dual-Page Fan Spread Morph (gridFan: 1.00 <-> 0.00):
     *    - Focused page sweeps smoothly along a 3D Bezier arc to exact center (0, centerY, spreadW, spreadH).
     *    - Adjacent +/- 4 cards orbit along curved lateral fan paths into backward-tilted wings (0px match!).
     * 3) Exact Edge-to-Edge Canvas Entry Zoom (zoomP: 0 -> 1):
     *    - Tapped card smoothly expands directly to visibleWorldSizeAtZ(0.48f) matching CanvasScreen 1:1
     *      with zero overshoot and zero snap-back!
     */
    private fun drawUnifiedMorphingPages(openP: Float, gridFan: Float) {
        val pages = controller.pages
        if (pages.isEmpty()) return

        val fm = controller.computeFanSpreadMetrics()
        val selectedIds = controller.selectedPageIds
        val (_, visH) = controller.visibleWorldSizeAtZ0()
        val (fullVisW, fullVisH) = controller.visibleWorldSizeAtZ(0.48f)
        val zoomId = controller.zoomingPageId
        val dragId = controller.draggingPageId
        val dragLift = controller.dragLiftSpring.value.coerceIn(0f, 1f)
        val zoomP = controller.canvasZoomSpring.value.coerceIn(0f, 1f)
        val zoomEase = Math3D.easeOutCubic(zoomP)
        val focusIdx = controller.fanPageSpring.value.toInt().coerceIn(0, pages.lastIndex)

        val isLandscape = controller.isLandscapeViewport()
        // Smooth opened-book anchor aligned with Stage 2 cover opening — when opening directly into Grid,
        // cards emerge cleanly at single-book width (never flashing a 1-frame 2x-wide static spread!).
        val openingBookIdx = controller.journals.indexOfFirst { it.id == controller.activeJournalId }
            .takeIf { it >= 0 } ?: controller.shelfScroll.value.toInt().coerceIn(0, (controller.journals.size - 1).coerceAtLeast(0))
        val bookSlot = controller.computeShelfSlot(openingBookIdx)
        val bookW = bookSlot.width * bookSlot.scale * 1.055f
        val bookH = bookSlot.height * bookSlot.scale * 1.055f
        val bookOriginX = 0f
        val bookOriginY = bookSlot.bottomY + bookH * 0.5f + 0.06f
        val bookOriginZ = bookSlot.z + 0.32f + bookSlot.depth * bookSlot.scale * 0.48f
        val bookOriginW = Math3D.lerp(bookW * 1.94f, bookW * 1.08f, gridFan)
        val bookOriginH = bookH * 0.96f

        val dealMaster = ((openP - 0.44f) / 0.56f).coerceIn(0f, 1f)
        val fanCenterX = controller.computeFanSpreadCenterX(controller.fanPageSpring.value)
        val wingStepX = controller.computeFanWingStepX(fm.leafW)

        class MorphCardItem(
            val index: Int,
            val page: com.example.data.local.PageEntity,
            val isDragCard: Boolean,
            val isZoomTarget: Boolean,
            val deltaFromFocus: Int,
            val cx: Float,
            val cy: Float,
            val cz: Float,
            val cw: Float,
            val ch: Float,
            val rotXDeg: Float,
            val rotYDeg: Float,
            val rotZDeg: Float,
            val finalAlpha: Float,
            val gfEase: Float,
            val uvRect: FloatArray,
            val cardLeftRound: Float,
            val requestHighRes: Boolean,
            val sortKey: Float
        )

        val items = ArrayList<MorphCardItem>(pages.size)

        for (i in pages.indices) {
            val page = pages[i]
            val gridSlot = controller.computeGridCardSlot(i)
            val isDragCard = page.id == dragId

            // Frustum cull far offscreen grid cards only when settled in pure Grid
            if (!isDragCard && gridFan > 0.98f && openP > 0.98f && abs(gridSlot.cy) > visH * 0.85f && page.id != zoomId) continue

            // --- A. Compute exact Centered Origin-Anchored 6-Layer Accordion target pose for page `i` ---
            val deltaFromFocus = i - focusIdx
            val fanTargetX: Float
            val fanTargetY: Float = fm.centerY
            val fanTargetZ: Float
            val fanTargetW: Float
            val fanTargetH: Float
            val fanTargetRotY: Float
            val fanTargetAlpha: Float
            val fanUvRect: FloatArray
            val fanLeftRound: Float

            when {
                deltaFromFocus == 0 -> {
                    fanTargetX = fanCenterX
                    fanTargetZ = -0.002f
                    fanTargetW = fm.spreadW
                    fanTargetH = fm.spreadH
                    fanTargetRotY = 0f
                    fanTargetAlpha = 1f
                    fanUvRect = FULL_UV
                    fanLeftRound = 1.0f
                }
                deltaFromFocus in -6..-1 -> {
                    val k = -deltaFromFocus
                    val ks = k.toFloat()
                    val wingW = fm.leafW * (1f - ks * 0.018f)
                    val wingH = fm.spreadH * (1f - ks * 0.028f)
                    val wingAngleDeg = -(6.2f + ks * 2.35f)
                    val rad = Math.toRadians(wingAngleDeg.toDouble())
                    val taperedStep = ks - 0.044f * ks * ks
                    val spineX = fanCenterX - taperedStep * wingStepX
                    val spineZ = -0.082f - (ks - 1f) * 0.072f
                    fanTargetX = spineX - wingW * 0.5f * cos(rad).toFloat()
                    fanTargetZ = spineZ - (-wingW * 0.5f) * sin(rad).toFloat()
                    fanTargetW = wingW
                    fanTargetH = wingH
                    fanTargetRotY = wingAngleDeg
                    fanTargetAlpha = 1f
                    fanUvRect = LEFT_HALF_UV
                    fanLeftRound = 2.0f
                }
                deltaFromFocus in 1..6 -> {
                    val k = deltaFromFocus
                    val ks = k.toFloat()
                    val wingW = fm.leafW * (1f - ks * 0.018f)
                    val wingH = fm.spreadH * (1f - ks * 0.028f)
                    val wingAngleDeg = +(6.2f + ks * 2.35f)
                    val rad = Math.toRadians(wingAngleDeg.toDouble())
                    val taperedStep = ks - 0.044f * ks * ks
                    val spineX = fanCenterX + taperedStep * wingStepX
                    val spineZ = -0.082f - (ks - 1f) * 0.072f
                    fanTargetX = spineX + wingW * 0.5f * cos(rad).toFloat()
                    fanTargetZ = spineZ - (+wingW * 0.5f) * sin(rad).toFloat()
                    fanTargetW = wingW
                    fanTargetH = wingH
                    fanTargetRotY = wingAngleDeg
                    fanTargetAlpha = 1f
                    fanUvRect = RIGHT_HALF_UV
                    fanLeftRound = 0.0f
                }
                else -> {
                    fanTargetX = fanCenterX
                    fanTargetZ = -0.58f - (abs(deltaFromFocus).coerceAtMost(8) * 0.025f)
                    fanTargetW = fm.spreadW * 0.62f
                    fanTargetH = fm.spreadH * 0.62f
                    fanTargetRotY = 0f
                    fanTargetAlpha = 0f
                    fanUvRect = FULL_UV
                    fanLeftRound = 1.0f
                }
            }

            // Apply smooth spring glide offsets for cards shifting out of the way during Grid drag-and-drop reorder!
            val (reorderOx, reorderOy) = if (!isDragCard) controller.getGridReorderOffset(page.id) else (0f to 0f)
            val slotCx = gridSlot.cx + reorderOx
            val slotCy = gridSlot.cy + reorderOy

            // --- B. Curved 3D Quadratic Bezier Morph: Grid <-> Accordion Spread (strict unique Z layers, zero diagonal clipping!) ---
            val distAbs = abs(deltaFromFocus).coerceAtMost(6)
            val gfStagger = distAbs * 0.028f
            val rawGf = ((gridFan - gfStagger) / 0.80f).coerceIn(0f, 1f)
            val gfEase = Math3D.easeInOutCubic(rawGf)
            val gfArcEnv = sin(gfEase * PI.toFloat())

            val lateralOvershoot = if (isLandscape) 0.14f else 0.24f
            val gfCtrlX: Float
            val gfCtrlY: Float
            if (deltaFromFocus == 0) {
                gfCtrlX = (fanTargetX + slotCx) * 0.5f
                gfCtrlY = (fanTargetY + slotCy) * 0.5f + (if (isLandscape) 0.09f else 0.14f)
            } else {
                val wingSign = if (deltaFromFocus < 0) -1f else 1f
                gfCtrlX = (fanTargetX + slotCx) * 0.5f + wingSign * lateralOvershoot
                gfCtrlY = (fanTargetY + slotCy) * 0.5f + (if (slotCy >= fanTargetY) 0.10f else -0.09f)
            }

            val targetX = Math3D.quadBezier(fanTargetX, gfCtrlX, slotCx, gfEase)
            val targetY = Math3D.quadBezier(fanTargetY, gfCtrlY, slotCy, gfEase)
            val targetZ = controller.computeGridFanLayerZ(deltaFromFocus, fanTargetZ, gridSlot.cz, gfEase)
            val targetW = Math3D.lerp(fanTargetW, gridSlot.w, gfEase)
            val targetH = Math3D.lerp(fanTargetH, gridSlot.h, gfEase)
            // Flatten accordion wing yaw early before cards cross into 4-column Landscape grid slots
            val rotYFlatten = Math3D.smoothStep(0.0f, 0.55f, gfEase)
            val targetRotY = Math3D.lerp(fanTargetRotY, 0f, rotYFlatten)
            val gfPitchX = gfArcEnv * (if (isLandscape) (if (deltaFromFocus == 0) -2.2f else -1.4f) else (if (deltaFromFocus == 0) -3.4f else -2.2f))
            // Zero diagonal Z-roll in Landscape eliminates oblique crossing/clipping completely
            val gfRollZ = if (isLandscape || deltaFromFocus == 0) 0f else (gfArcEnv * (if (deltaFromFocus < 0) -1.2f else 1.2f))
            val targetAlpha = Math3D.lerp(fanTargetAlpha, 1f, Math3D.smoothStep(0.08f, 0.48f, gridFan))

            // --- C. Curved 3D Quadratic Bezier Card-Dealing from Open Book [0.44..1.00] -> Grid/Book ---
            // Strictly monotonic Z layers + staggered fan-out + restrained banking eliminate diagonal clutter!
            val cardDelay = (i.coerceAtMost(12)) * 0.028f
            val rawDeal = ((dealMaster - cardDelay) / 0.62f).coerceIn(0f, 1f)
            val dealPosT = Math3D.easeOutCubic(rawDeal)
            val dealSizeT = Math3D.easeOutQuint(rawDeal)
            val dealArcEnv = sin(rawDeal * PI.toFloat())

            val dealSideDir = if (targetX >= 0f) 1f else -1f
            val dealLateralArc = if (isLandscape) 0.12f else 0.20f
            val dealCtrlX = Math3D.lerp(bookOriginX, targetX, 0.44f) + dealSideDir * (dealLateralArc + (i % 2) * 0.04f)
            val dealCtrlY = Math3D.lerp(bookOriginY, targetY, 0.58f) + (if (isLandscape) 0.14f else 0.20f)

            var cx = Math3D.quadBezier(bookOriginX, dealCtrlX, targetX, dealPosT)
            var cy = Math3D.quadBezier(bookOriginY, dealCtrlY, targetY, dealPosT)
            var cz = controller.computeDealLayerZ(i, bookOriginZ, targetZ, dealPosT)
            var cw = Math3D.lerp(bookOriginW, targetW, dealSizeT)
            var ch = Math3D.lerp(bookOriginH, targetH, dealSizeT)
            val dealBankYaw = if (isLandscape) 2.4f else 4.2f
            val dealBankPitch = if (isLandscape) -2.2f else -4.0f
            var rotYDeg = Math3D.lerp(0f, targetRotY, dealPosT) + dealArcEnv * (if (targetX >= 0f) -dealBankYaw else dealBankYaw)
            var rotXDeg = gfPitchX + dealArcEnv * dealBankPitch
            var rotZDeg = gfRollZ

            // --- C2. Active 3D Lifted Drag-and-Drop Card in Grid ---
            if (isDragCard) {
                cx = Math3D.lerp(cx, controller.dragCardWorldX, dragLift)
                cy = Math3D.lerp(cy, controller.dragCardWorldY, dragLift)
                cz = Math3D.lerp(cz, 0.36f, dragLift)
                val liftScale = 1f + 0.075f * dragLift
                cw *= liftScale
                ch *= liftScale
                rotYDeg += (controller.dragCardVelX * 2.1f).coerceIn(-14f, 14f) * dragLift
                rotXDeg += (-controller.dragCardVelY * 2.1f).coerceIn(-14f, 14f) * dragLift
            }

            val isZoomTarget = zoomId == page.id && zoomP > 0.001f
            // Smoothly fade Card 0 in over the opening page block before the book shell fades out -> ZERO flash!
            val dealAlpha = if (i == 0) {
                Math3D.smoothStep(0.0f, 0.18f, dealMaster)
            } else {
                Math3D.smoothStep(0.0f, 0.24f, rawDeal)
            }
            var finalAlpha = (targetAlpha * dealAlpha).coerceIn(0f, 1f)

            // --- D. Exact 1:1 Edge-to-Edge Canvas Entry Zoom (ZERO overshoot / ZERO snap-back!) ---
            if (isZoomTarget) {
                cx = Math3D.quadBezier(cx, cx * 0.35f, 0f, zoomEase)
                cy = Math3D.quadBezier(cy, cy * 0.35f + 0.08f, 0f, zoomEase)
                cz = Math3D.quadBezier(cz, cz + 0.24f, 0.48f, zoomEase)
                cw = Math3D.lerp(cw, fullVisW, zoomEase)
                ch = Math3D.lerp(ch, fullVisH, zoomEase)
                rotYDeg *= (1f - zoomEase)
                rotXDeg *= (1f - zoomEase)
                rotZDeg *= (1f - zoomEase)
            } else if (zoomP > 0.001f) {
                cz -= 0.18f * zoomEase
                finalAlpha *= (1f - Math3D.smoothStep(0f, 0.55f, zoomP))
            }

            if (finalAlpha <= 0.01f) continue

            val requestHighRes = isZoomTarget || isDragCard || deltaFromFocus == 0 || (abs(gridSlot.cy) < visH * 0.45f && pages.size <= 24)
            val uvRect = if (gfEase < 0.35f && fanUvRect !== FULL_UV) {
                val uBlend = Math3D.smoothStep(0.0f, 0.35f, gfEase)
                floatArrayOf(
                    Math3D.lerp(fanUvRect[0], 0f, uBlend),
                    0f,
                    Math3D.lerp(fanUvRect[2], 1f, uBlend),
                    1f
                )
            } else FULL_UV
            val cardLeftRound = if (gfEase > 0.25f) 1.0f else fanLeftRound

            // Smooth back-to-front painter's order key (smaller = drawn earlier/behind, larger = drawn later/in front)
            val orderKey = if (openP < 0.96f) {
                cz - i * 0.004f
            } else {
                cz - abs(deltaFromFocus) * 0.006f
            }

            items.add(
                MorphCardItem(
                    index = i,
                    page = page,
                    isDragCard = isDragCard,
                    isZoomTarget = isZoomTarget,
                    deltaFromFocus = deltaFromFocus,
                    cx = cx,
                    cy = cy,
                    cz = cz,
                    cw = cw,
                    ch = ch,
                    rotXDeg = rotXDeg,
                    rotYDeg = rotYDeg,
                    rotZDeg = rotZDeg,
                    finalAlpha = finalAlpha,
                    gfEase = gfEase,
                    uvRect = uvRect,
                    cardLeftRound = cardLeftRound,
                    requestHighRes = requestHighRes,
                    sortKey = orderKey
                )
            )
        }

        // Strict back-to-front painter's sort: dragged card & zoomed card ALWAYS draw last on top!
        items.sortWith { a, b ->
            val aDrag = if (a.isDragCard) 1 else 0
            val bDrag = if (b.isDragCard) 1 else 0
            if (aDrag != bDrag) return@sortWith aDrag - bDrag

            val aZoom = if (a.isZoomTarget) 1 else 0
            val bZoom = if (b.isZoomTarget) 1 else 0
            if (aZoom != bZoom) return@sortWith aZoom - bZoom

            val cmp = a.sortKey.compareTo(b.sortKey)
            if (cmp != 0) cmp else (b.index - a.index)
        }

        // Render flat SDF-antialiased morphing cards in strict painter's order with depth test disabled:
        // guarantees 100% ZERO Z-fighting and ZERO card-through-card clipping during Shelf<->Grid & Grid<->Book transitions!
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        try {
            for (item in items) {
                val tex = lodTextures.getPageTexture(item.page, requestHighRes = item.requestHighRes)

                if (zoomP < 0.85f) {
                    val cardShadowOffsetY = if (item.isDragCard) (-0.05f - 0.11f * dragLift) else -0.045f
                    val cardShadowZ = if (item.isDragCard) (item.cz - 0.22f * dragLift - 0.04f) else (item.cz - 0.04f)
                    val cardShadowSoft = if (item.isDragCard) (0.20f + 0.10f * dragLift) else 0.19f
                    val cardShadowAlpha = (if (item.isDragCard) 0.38f else 0.28f) * item.finalAlpha * (1f - zoomP)
                    drawSoftShadow(
                        cx = item.cx,
                        cy = item.cy + cardShadowOffsetY,
                        cz = cardShadowZ,
                        w = item.cw * 0.98f,
                        h = item.ch * 0.98f,
                        alpha = cardShadowAlpha,
                        softness = cardShadowSoft,
                        rotXDeg = item.rotXDeg * 0.5f,
                        rotYDeg = item.rotYDeg * 0.5f
                    )
                }

                Matrix.setIdentityM(modelMatrix, 0)
                Matrix.translateM(modelMatrix, 0, item.cx, item.cy, item.cz)
                if (abs(item.rotYDeg) > 0.05f) Matrix.rotateM(modelMatrix, 0, item.rotYDeg, 0f, 1f, 0f)
                if (abs(item.rotXDeg) > 0.05f) Matrix.rotateM(modelMatrix, 0, item.rotXDeg, 1f, 0f, 0f)
                if (abs(item.rotZDeg) > 0.05f) Matrix.rotateM(modelMatrix, 0, item.rotZDeg, 0f, 0f, 1f)
                Matrix.scaleM(modelMatrix, 0, item.cw, item.ch, 1f)

                val baseCornerR = Math3D.lerp(0.034f, 0.046f, item.gfEase)
                val cornerR = Math3D.lerp(baseCornerR, 0.0f, if (item.isZoomTarget) zoomEase else 0f)
                val gutterAO = if (item.deltaFromFocus == 0) (1f - item.gfEase) * 0.40f * (1f - zoomEase) else 0f
                drawStudioMesh(
                    meshDraw = { centeredQuad.draw() },
                    frontTex = tex,
                    backTex = tex,
                    useBackTex = false,
                    frontUvRect = item.uvRect,
                    backUvRect = item.uvRect,
                    materialType = 0,
                    gutterStrength = gutterAO,
                    cornerRadius = cornerR,
                    leftRound = item.cardLeftRound,
                    selectedBorder = if (item.page.id in selectedIds && gridFan > 0.5f && zoomP < 0.05f) 1f else 0f,
                    alpha = item.finalAlpha
                )
            }
        } finally {
            GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        }
    }

    /**
     * Renders Paper's Iconic 3D Rigid Thick-Cardstock Accordion / Concertina Spread (1:1 Screenshot 2):
     * - 6–7 thick rounded-corner cardstock leaves fanned symmetrically on BOTH left & right with crisp
     *   visible 3D white cardstock side rims and progressive inter-sheet ambient shading!
     * - Rigid solid 3D extruded thick cardstock turning leaf swinging cleanly around the central crease
     *   (front face, un-mirrored back face, and bold crisp white 3D edge thickness visible at ~90°!)
     * - Synchronized continuous floating-point accordion cascade + snappy mid-arc / silky damped flip curve!
     * - Exact edge-to-edge Canvas entry zoom morphing cleanly to full screen with zero overshoot!
     */
    private fun drawFanSpreadWithDynamicCurl(alpha: Float) {
        val pages = controller.pages
        if (pages.isEmpty() || alpha <= 0.01f) return

        val fm = controller.computeFanSpreadMetrics()
        val fanPos = controller.fanPageSpring.value.coerceIn(0f, (pages.size - 1).coerceAtLeast(0).toFloat())
        val rawBaseIdx = floor(fanPos).toInt().coerceIn(0, pages.lastIndex)
        val rawFrac = (fanPos - rawBaseIdx).coerceIn(0f, 1f)
        val baseIdx = if (rawFrac >= 0.998f && rawBaseIdx + 1 < pages.size) rawBaseIdx + 1 else rawBaseIdx
        val nextIdx = (baseIdx + 1).coerceAtMost(pages.lastIndex)
        val frac = if (baseIdx != rawBaseIdx) 0f else rawFrac
        val zoomP = controller.canvasZoomSpring.value.coerceIn(0f, 1f)
        val zoomEase = Math3D.easeOutCubic(zoomP)
        val bgFade = (1f - Math3D.smoothStep(0f, 0.48f, zoomP)).coerceIn(0f, 1f)
        val (fullVisW, fullVisH) = controller.visibleWorldSizeAtZ(0.48f)

        val leafW = fm.leafW
        val leafH = fm.spreadH
        val cy = fm.centerY
        val fanCenterX = controller.computeFanSpreadCenterX(fanPos)
        val cardDepth = 0.036f
        val wingStepX = controller.computeFanWingStepX(leafW)

        // 1. Unclipped Soft Studio Desk Shadow beneath the entire centered accordion spread
        if (bgFade > 0.01f) {
            drawSoftShadow(
                cx = fanCenterX,
                cy = cy - 0.13f,
                cz = -0.56f,
                w = fm.spreadW * 1.44f,
                h = leafH * 0.98f,
                alpha = 0.38f * alpha * bgFade,
                softness = 0.30f
            )
        }

        // Enable back-face culling so every watertight 3D thick cardstock slab renders crisp outer faces & side rims!
        GLES30.glEnable(GLES30.GL_CULL_FACE)
        GLES30.glCullFace(GLES30.GL_BACK)

        val isTurning = frac > 0.002f && frac < 0.998f && nextIdx != baseIdx && zoomP < 0.02f
        val cascadeT = Math3D.easeInOutCubic(frac)

        // Renders a single solid 3D thick-cardstock leaf at continuous accordion slot distance `s >= 0`
        // (s = 0 -> open spread with subtle V-dihedral at Z ≈ 0; s = 1..6 -> 3D stepped concertina wing stack!)
        fun drawAccordionCardAtSlot(
            pageIdx: Int,
            isRight: Boolean,
            slotDist: Float,
            baseAlpha: Float,
            extraGutterBoost: Float = 0f
        ) {
            if (pageIdx !in pages.indices) return
            val s = slotDist.coerceAtLeast(0f)
            val edgeFade = if (s > 5.8f) (1f - (s - 5.8f) / 1.1f).coerceIn(0f, 1f) else 1f
            val finalA = baseAlpha * edgeFade
            if (finalA <= 0.01f) return

            val tex = lodTextures.getPageTexture(pages[pageIdx], requestHighRes = s < 1.8f)
            val w = leafW * (1f - s * 0.018f)
            val h = leafH * (1f - s * 0.028f)
            val taperedStep = s - 0.044f * s * s
            val spineX = fanCenterX + (if (isRight) (taperedStep * wingStepX) else (-taperedStep * wingStepX))
            val spineZ = if (s <= 1f) {
                Math3D.lerp(-0.002f, -0.082f, Math3D.easeOutCubic(s))
            } else {
                -0.082f - (s - 1f) * 0.072f
            }
            // Subtle open-book V-dihedral (2.6°) at rest -> wide sculpted 3D stepped bellows across wings
            val rotMag = if (s <= 1f) {
                Math3D.lerp(2.6f, 8.55f, Math3D.easeInOutCubic(s))
            } else {
                6.2f + s * 2.35f
            }
            // Right-hand rule: +rotMag tilts right (+X) outer edge BACKWARD into -Z;
            //                  -rotMag tilts left  (-X) outer edge BACKWARD into -Z!
            val rotYDeg = if (isRight) rotMag else -rotMag

            // Progressive subtle ambient shading between adjacent accordion cards for tactile depth!
            val depthShade = (1f - s * 0.036f).coerceIn(0.72f, 1f)
            val wingShadowStrength = Math3D.smoothStep(0.12f, 0.92f, s) * 1.05f

            Matrix.setIdentityM(modelMatrix, 0)
            Matrix.translateM(modelMatrix, 0, spineX, cy, spineZ)
            if (abs(rotYDeg) > 0.02f) {
                Matrix.rotateM(modelMatrix, 0, rotYDeg, 0f, 1f, 0f)
            }
            Matrix.scaleM(modelMatrix, 0, w, h, cardDepth)

            val mesh = if (isRight) rightThickCard else leftThickCard
            val uvRect = if (isRight) RIGHT_HALF_UV else LEFT_HALF_UV
            val edgeMode = if (isRight) 0.0f else 2.0f

            // Front artwork face (rounded geometry perimeter, airtight spine, inter-card wing shadow!)
            drawStudioMesh(
                meshDraw = { mesh.drawFrontFace() },
                frontTex = tex,
                backTex = tex,
                useBackTex = false,
                frontUvRect = uvRect,
                backUvRect = uvRect,
                materialType = 0,
                gutterStrength = (if (s < 0.08f) 0.46f else 0.52f) + extraGutterBoost,
                cornerRadius = 0f,
                leftRound = edgeMode,
                selectedBorder = 0f,
                alpha = finalA,
                tintR = depthShade, tintG = depthShade, tintB = depthShade,
                wingShadow = wingShadowStrength
            )
            // Solid 3D thick white cardstock side rim (crisp bright rounded edges separating every wing card!)
            val rimBright = (0.985f - s * 0.018f).coerceIn(0.84f, 0.99f)
            drawStudioMesh(
                meshDraw = { mesh.drawSideRim() },
                frontTex = lodTextures.whiteFallbackTex,
                backTex = lodTextures.whiteFallbackTex,
                useBackTex = false,
                frontUvRect = FULL_UV,
                backUvRect = FULL_UV,
                materialType = 2,
                gutterStrength = 0f,
                cornerRadius = 0f,
                leftRound = 0f,
                selectedBorder = 0f,
                alpha = finalA,
                tintR = rimBright, tintG = rimBright * 0.995f, tintB = rimBright * 0.978f
            )
        }

        // 2. Continuous 6–7 Layer Accordion Wing Stack (back-to-front on both left & right!)
        if (bgFade > 0.01f) {
            val wingAlpha = alpha * bgFade
            for (k in 7 downTo 1) {
                val leftIdx = baseIdx - k
                if (leftIdx >= 0) {
                    drawAccordionCardAtSlot(
                        pageIdx = leftIdx,
                        isRight = false,
                        slotDist = k.toFloat() + cascadeT,
                        baseAlpha = wingAlpha
                    )
                }

                val rightIdx = baseIdx + 1 + k
                if (rightIdx < pages.size) {
                    drawAccordionCardAtSlot(
                        pageIdx = rightIdx,
                        isRight = true,
                        slotDist = (k + 1).toFloat() - cascadeT,
                        baseAlpha = wingAlpha
                    )
                }
            }
        }

        // 3. Seamless Edge-to-Edge Canvas Entry Zoom (0% overshoot, 0% snap-back)
        if (zoomP > 0.001f) {
            GLES30.glDisable(GLES30.GL_CULL_FACE)
            val activeIdx = if (frac >= 0.5f) nextIdx else baseIdx
            val activeTex = lodTextures.getPageTexture(pages[activeIdx], requestHighRes = true)
            val activeW = Math3D.lerp(fm.spreadW, fullVisW, zoomEase)
            val activeH = Math3D.lerp(leafH, fullVisH, zoomEase)
            val activeCx = Math3D.lerp(fanCenterX, 0f, zoomEase)
            val activeCy = Math3D.lerp(cy, 0f, zoomEase)
            val activeZ = Math3D.lerp(0.036f, 0.48f, zoomEase)
            val cornerR = Math3D.lerp(0.044f, 0f, zoomEase)

            Matrix.setIdentityM(modelMatrix, 0)
            Matrix.translateM(modelMatrix, 0, activeCx, activeCy, activeZ)
            Matrix.scaleM(modelMatrix, 0, activeW, activeH, 1f)
            drawStudioMesh(
                meshDraw = { centeredQuad.draw() },
                frontTex = activeTex,
                backTex = activeTex,
                useBackTex = false,
                frontUvRect = FULL_UV,
                backUvRect = FULL_UV,
                materialType = 0,
                gutterStrength = 0.34f * (1f - zoomEase),
                cornerRadius = cornerR,
                leftRound = 1.0f,
                selectedBorder = 0f,
                alpha = alpha
            )
            return
        }

        if (!isTurning) {
            // Resting Accordion Spread: active left & right thick cards + first right accordion wing (baseIdx + 1)
            if (baseIdx + 1 < pages.size) {
                drawAccordionCardAtSlot(
                    pageIdx = baseIdx + 1,
                    isRight = true,
                    slotDist = 1.0f,
                    baseAlpha = alpha
                )
            }
            drawAccordionCardAtSlot(pageIdx = baseIdx, isRight = false, slotDist = 0f, baseAlpha = alpha)
            drawAccordionCardAtSlot(pageIdx = baseIdx, isRight = true, slotDist = 0f, baseAlpha = alpha)
        } else {
            // Active Accordion Flip:
            // - Left resting leaf (`baseIdx`) yields gently at mid-arc and recedes 0.0 -> 1.0 as turning slab lands
            // - Underlying right leaf (`nextIdx`) emerges cleanly 1.0 -> 0.0 as turning slab lifts off it
            // - Dynamic standing-page crease shadow intensifies on whichever side the turning page leans over
            val midArcSin = sin(frac * PI.toFloat()).coerceIn(0f, 1f)
            val midBreath = 0.08f * midArcSin
            val leftYieldSlot = (Math3D.smoothStep(0.38f, 1.0f, frac) + midBreath).coerceIn(0f, 1f)
            val rightEmergeSlot = (1f - Math3D.smoothStep(0.0f, 0.62f, frac) + midBreath).coerceIn(0f, 1f)
            val leftShadowBoost = midArcSin * (0.28f + 0.48f * frac)
            val rightShadowBoost = midArcSin * (0.28f + 0.48f * (1f - frac))

            drawAccordionCardAtSlot(
                pageIdx = baseIdx,
                isRight = false,
                slotDist = leftYieldSlot,
                baseAlpha = alpha,
                extraGutterBoost = leftShadowBoost
            )
            drawAccordionCardAtSlot(
                pageIdx = nextIdx,
                isRight = true,
                slotDist = rightEmergeSlot,
                baseAlpha = alpha,
                extraGutterBoost = rightShadowBoost
            )

            // Soft directional cast shadow from the standing 3D turning leaf onto the spread near the spine
            if (midArcSin > 0.005f) {
                GLES30.glDisable(GLES30.GL_CULL_FACE)
                val leanDir = cos(frac * PI.toFloat()) // +1 right, 0 vertical, -1 left
                val shadowEnv = midArcSin * midArcSin
                drawSoftShadow(
                    cx = fanCenterX + leanDir * leafW * 0.14f,
                    cy = cy - 0.01f,
                    cz = 0.012f,
                    w = leafW * (0.16f + 0.18f * midArcSin),
                    h = leafH * 0.94f,
                    alpha = 0.28f * shadowEnv * alpha,
                    softness = 0.34f
                )
                GLES30.glEnable(GLES30.GL_CULL_FACE)
            }

            // 4. Supple Thick-Cardstock Accordion Turning Leaf — anchored at (fanCenterX, cy, 0)
            //    Uses gentle elastic S/V-fold flex via DynamicCurlPageMesh(cardstockMode = true) so crossing 90°
            //    shows a continuous sculpted fold & V-crease shading instead of a harsh 90° vertical razor edge!
            val baseTex = lodTextures.getPageTexture(pages[baseIdx], requestHighRes = true)
            val nextTex = lodTextures.getPageTexture(pages[nextIdx], requestHighRes = true)
            val thetaRad = frac * PI.toFloat()
            val turnGutterStrength = 0.48f + 0.42f * midArcSin

            turningLeafMesh.updateAndUpload(
                leafWidth = leafW,
                leafHeight = leafH,
                thetaRad = thetaRad,
                angularVel = controller.fanPageSpring.velocity,
                curlWeight = 1f,
                touchBiasY = controller.touchCurlBiasY.value,
                cardstockMode = true
            )

            Matrix.setIdentityM(modelMatrix, 0)
            Matrix.translateM(modelMatrix, 0, fanCenterX, cy, 0.004f)

            GLES30.glDisable(GLES30.GL_CULL_FACE)
            drawStudioMesh(
                meshDraw = { turningLeafMesh.draw() },
                frontTex = baseTex,
                backTex = nextTex,
                useBackTex = true,
                frontUvRect = RIGHT_HALF_UV,
                backUvRect = LEFT_HALF_UV,
                materialType = 0,
                gutterStrength = turnGutterStrength,
                cornerRadius = 0.044f,
                leftRound = 0.0f,
                selectedBorder = 0f,
                alpha = alpha
            )
            GLES30.glEnable(GLES30.GL_CULL_FACE)
        }

        GLES30.glDisable(GLES30.GL_CULL_FACE)
    }

    private fun drawBookBoxPart(
        x: Float, y: Float, z: Float,
        w: Float, h: Float, d: Float,
        rotYDeg: Float,
        frontTex: Int,
        backTex: Int,
        materialType: Int,
        alpha: Float,
        cornerRadius: Float,
        leftRound: Float,
        tintR: Float = 1f, tintG: Float = 1f, tintB: Float = 1f
    ) {
        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.translateM(modelMatrix, 0, x, y, z)
        if (abs(rotYDeg) > 0.01f) {
            Matrix.rotateM(modelMatrix, 0, rotYDeg, 0f, 1f, 0f)
        }
        Matrix.scaleM(modelMatrix, 0, w, h, d)
        drawStudioMesh(
            meshDraw = { boxMesh.draw() },
            frontTex = frontTex,
            backTex = backTex,
            useBackTex = false,
            frontUvRect = FULL_UV,
            backUvRect = FULL_UV,
            materialType = materialType,
            gutterStrength = 0f,
            cornerRadius = cornerRadius,
            leftRound = leftRound,
            selectedBorder = 0f,
            alpha = alpha,
            tintR = tintR, tintG = tintG, tintB = tintB
        )
    }

    private fun drawStudioMesh(
        meshDraw: () -> Unit,
        frontTex: Int,
        backTex: Int,
        useBackTex: Boolean,
        frontUvRect: FloatArray,
        backUvRect: FloatArray,
        materialType: Int,
        gutterStrength: Float,
        cornerRadius: Float,
        leftRound: Float,
        selectedBorder: Float,
        alpha: Float,
        tintR: Float = 1f,
        tintG: Float = 1f,
        tintB: Float = 1f,
        wingShadow: Float = 0f
    ) {
        Matrix.multiplyMM(mvpMatrix, 0, controller.viewProjMatrix, 0, modelMatrix, 0)

        GLES30.glUseProgram(shaders.studioProgram)
        GLES30.glUniformMatrix4fv(shaders.uMvpMatrix, 1, false, mvpMatrix, 0)
        GLES30.glUniformMatrix4fv(shaders.uModelMatrix, 1, false, modelMatrix, 0)
        GLES30.glUniform1i(shaders.uUseBackTex, if (useBackTex) 1 else 0)
        GLES30.glUniform1f(shaders.uAlpha, alpha)
        GLES30.glUniform1i(shaders.uMaterialType, materialType)
        GLES30.glUniform1f(shaders.uGutterStrength, gutterStrength)
        GLES30.glUniform1f(shaders.uCornerRadius, cornerRadius)
        GLES30.glUniform1f(shaders.uLeftRoundFactor, leftRound)
        GLES30.glUniform1f(shaders.uSelectedBorder, selectedBorder)
        GLES30.glUniform3f(shaders.uTintColor, tintR, tintG, tintB)
        GLES30.glUniform4fv(shaders.uFrontUvRect, 1, frontUvRect, 0)
        GLES30.glUniform4fv(shaders.uBackUvRect, 1, backUvRect, 0)
        GLES30.glUniform1f(shaders.uWingShadow, wingShadow)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, frontTex)
        GLES30.glUniform1i(shaders.uFrontTex, 0)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, backTex)
        GLES30.glUniform1i(shaders.uBackTex, 1)

        meshDraw()
    }

    /**
     * Draws an unclipped analytical Gaussian rounded-rect drop shadow.
     * Automatically expands the quad footprint by `0.5f / coreHalf` matching SHADOW_FRAG's dynamic core inset
     * so the core matches `(w, h)` 1:1 while the soft penumbra ALWAYS reaches 0.000 strictly inside the quad!
     */
    private fun drawSoftShadow(
        cx: Float,
        cy: Float,
        cz: Float,
        w: Float,
        h: Float,
        alpha: Float,
        softness: Float,
        rotXDeg: Float = 0f,
        rotYDeg: Float = 0f
    ) {
        if (alpha <= 0.005f) return
        val clampedSoft = softness.coerceIn(0.04f, 0.42f)
        val coreHalf = (0.492f - clampedSoft).coerceAtLeast(0.05f)
        val padScale = 0.5f / coreHalf

        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.translateM(modelMatrix, 0, cx, cy, cz)
        if (abs(rotYDeg) > 0.02f) Matrix.rotateM(modelMatrix, 0, rotYDeg, 0f, 1f, 0f)
        if (abs(rotXDeg) > 0.02f) Matrix.rotateM(modelMatrix, 0, rotXDeg, 1f, 0f, 0f)
        Matrix.scaleM(modelMatrix, 0, w * padScale, h * padScale, 1f)
        Matrix.multiplyMM(mvpMatrix, 0, controller.viewProjMatrix, 0, modelMatrix, 0)

        GLES30.glDepthMask(false)
        GLES30.glUseProgram(shaders.shadowProgram)
        GLES30.glUniformMatrix4fv(shaders.uShadowMvp, 1, false, mvpMatrix, 0)
        GLES30.glUniform1f(shaders.uShadowAlpha, alpha)
        GLES30.glUniform1f(shaders.uShadowSoftness, clampedSoft)
        GLES30.glUniform1f(shaders.uShadowCorner, 0.055f)
        centeredQuad.draw()
        GLES30.glDepthMask(true)
    }

    // endregion

    companion object {
        private const val TAG = "Paper3DTextureView"
        private val FULL_UV = floatArrayOf(0f, 0f, 1f, 1f)
        private val LEFT_HALF_UV = floatArrayOf(0f, 0f, 0.5f, 1f)
        private val RIGHT_HALF_UV = floatArrayOf(0.5f, 0f, 0.5f, 1f)
    }
}
