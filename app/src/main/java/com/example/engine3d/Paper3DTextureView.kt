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
    parsePageContent: (String) -> PageContent,
    private val onRenderErrorChanged: ((String?) -> Unit)? = null
) : TextureView(context), TextureView.SurfaceTextureListener {

    private var renderThread: HandlerThread? = null
    private var renderHandler: Handler? = null

    private var eglDisplay: EGLDisplay? = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext? = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface? = EGL14.EGL_NO_SURFACE

    private val shaders = GlShaderPrograms()
    private val backdropMesh = FullScreenQuadMesh()
    private val centeredQuad = CardQuadMesh(pivotAtLeftEdge = false)
    private val leftPivotQuad = CardQuadMesh(pivotAtLeftEdge = true)
    private val boxMesh = BoxMesh()
    private val leftThickCard = RoundedThickCardMesh(anchorRightEdge = true, cornerRadiusNorm = 0.068f, cornerSegments = 6)
    private val rightThickCard = RoundedThickCardMesh(anchorRightEdge = false, cornerRadiusNorm = 0.068f, cornerSegments = 6)
    private val bookBoardMesh = RoundedThickCardMesh(anchorRightEdge = false, cornerRadiusNorm = 0.062f, cornerSegments = 6)
    private val paperBlockMesh = RoundedThickCardMesh(anchorRightEdge = false, cornerRadiusNorm = 0.052f, cornerSegments = 6)

    val lodTextures = LodTextureManager(
        context = context.applicationContext,
        parsePageContent = parsePageContent,
        onTextureReady = { requestRender() }
    )

    @Volatile private var isPaused = false
    @Volatile private var isSurfaceReady = false
    @Volatile private var frameScheduled = false
    @Volatile private var activeSurfaceTexture: SurfaceTexture? = null
    @Volatile private var surfaceWidth = 0
    @Volatile private var surfaceHeight = 0
    @Volatile var renderErrorMessage: String? = null
        private set
    private var lastFrameNanos = 0L

    internal val isSurfaceReadyForTest: Boolean
        get() = isSurfaceReady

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

    private fun ensureRenderThread(): Handler {
        val existingHandler = renderHandler
        val existingThread = renderThread
        if (existingHandler != null && existingThread != null && existingThread.isAlive) {
            return existingHandler
        }
        val thread = HandlerThread("InkPaper3DRenderThread").apply { start() }
        val handler = Handler(thread.looper)
        renderThread = thread
        renderHandler = handler
        return handler
    }

    private fun notifyRenderError(message: String?) {
        renderErrorMessage = message
        onRenderErrorChanged?.invoke(message)
    }

    private fun initializeSceneOnGlThread(surface: SurfaceTexture, width: Int, height: Int) {
        if (isSurfaceReady) return
        if (!initEgl(surface)) {
            Log.e(TAG, "EGL initialization failed for 3D studio scene")
            releaseEgl()
            isSurfaceReady = false
            notifyRenderError(EGL_INIT_ERROR_MESSAGE)
            return
        }
        GLES30.glViewport(0, 0, width, height)
        if (!shaders.init()) {
            Log.e(TAG, "Shader compilation/linking failed for 3D studio scene")
            shaders.release()
            releaseEgl()
            isSurfaceReady = false
            notifyRenderError(SHADER_INIT_ERROR_MESSAGE)
            return
        }
        backdropMesh.init()
        centeredQuad.init()
        leftPivotQuad.init()
        boxMesh.init()
        leftThickCard.init()
        rightThickCard.init()
        bookBoardMesh.init()
        paperBlockMesh.init()
        lodTextures.initSystemTextures()
        isSurfaceReady = true
        lastFrameNanos = 0L
        notifyRenderError(null)
        renderFrameOnGlThread(System.nanoTime())
    }

    fun retryInitialization() {
        if (isSurfaceReady) {
            notifyRenderError(null)
            requestRender()
            return
        }
        val surface = activeSurfaceTexture ?: surfaceTexture
        val w = if (surfaceWidth > 0) surfaceWidth else width
        val h = if (surfaceHeight > 0) surfaceHeight else height
        if (surface == null || w <= 0 || h <= 0) {
            notifyRenderError(SURFACE_UNAVAILABLE_ERROR_MESSAGE)
            return
        }
        notifyRenderError(null)
        controller.setViewport(w, h)
        ensureRenderThread().post {
            initializeSceneOnGlThread(surface, w, h)
        }
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        activeSurfaceTexture = surface
        surfaceWidth = width
        surfaceHeight = height
        controller.setViewport(width, height)
        ensureRenderThread().post {
            initializeSceneOnGlThread(surface, width, height)
        }
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        surfaceWidth = width
        surfaceHeight = height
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
        if (activeSurfaceTexture === surface) {
            activeSurfaceTexture = null
        }
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        val handler = renderHandler
        val thread = renderThread
        renderHandler = null
        renderThread = null

        val posted = handler?.post {
            try {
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
                releaseEgl()
            } finally {
                runCatching { surface.release() }
                thread?.quitSafely()
            }
        } ?: false

        if (!posted) {
            runCatching { surface.release() }
            thread?.quitSafely()
        }
        return false
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        lodTextures.attach()
        if (isSurfaceReady && !isPaused) {
            requestRender()
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        lodTextures.detach()
    }

    private fun initEgl(surface: SurfaceTexture): Boolean {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        eglDisplay = display
        if (display == null || display == EGL14.EGL_NO_DISPLAY) return false
        val version = IntArray(2)
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) return false

        val config = chooseEglConfig(display, msaaSamples = 4) ?: chooseEglConfig(display, msaaSamples = 0) ?: return false
        val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE)
        val context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
        eglContext = context
        if (context == null || context == EGL14.EGL_NO_CONTEXT) return false

        val surfAttribs = intArrayOf(EGL14.EGL_NONE)
        val createdSurface = EGL14.eglCreateWindowSurface(display, config, surface, surfAttribs, 0)
        eglSurface = createdSurface
        if (createdSurface == null || createdSurface == EGL14.EGL_NO_SURFACE) return false

        return EGL14.eglMakeCurrent(display, createdSurface, createdSurface, context)
    }

    private fun chooseEglConfig(display: EGLDisplay, msaaSamples: Int): EGLConfig? {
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
        if (!EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, num, 0) || num[0] <= 0) {
            return null
        }
        return configs[0]
    }

    private fun releaseEgl() {
        val display = eglDisplay
        val surface = eglSurface
        val context = eglContext
        if (display != null && display != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (surface != null && surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
            if (context != null && context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
            EGL14.eglTerminate(display)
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
        //    - Pure Interactive 3D Stepped Concertina Fan activates seamlessly at exact 0px alignment (openP >= 0.985 && gridFan <= 0.008)
        //    - Otherwise ONE single set of unified 3D page entities morphs continuously across Book-Dealing [0.44..1.0] <-> Grid <-> Stepped Fan!
        if (openP >= 0.985f && gridFan <= 0.008f) {
            drawSteppedFanBook(alpha = 1f)
        } else if (openP >= 0.44f) {
            drawUnifiedMorphingPages(openP, gridFan)
        }

        val display = eglDisplay
        val surface = eglSurface
        if (display == null || surface == null || !EGL14.eglSwapBuffers(display, surface)) {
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
        val fanLayout = controller.computeSteppedFanLayout(controller.fanPageSpring.value)
        val fanCenterX = fanLayout.fanCenterX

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

            // --- A. Compute exact 3D Stepped Concertina Fan target pose for spread `i` (1:1 aligned with drawSteppedFanBook!) ---
            val deltaFromFocus = i - focusIdx
            val leftLeaf = fanLayout.leaves.getOrNull(i)
            val rightLeaf = fanLayout.leaves.getOrNull(i + 1)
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
                deltaFromFocus == 0 && leftLeaf != null && rightLeaf != null -> {
                    fanTargetX = (leftLeaf.tipX + rightLeaf.tipX) * 0.5f
                    fanTargetZ = (leftLeaf.centerZ + rightLeaf.centerZ) * 0.5f
                    fanTargetW = (rightLeaf.tipX - leftLeaf.tipX).coerceAtLeast(fm.leafW)
                    fanTargetH = fm.spreadH
                    fanTargetRotY = 0f
                    fanTargetAlpha = 1f
                    fanUvRect = FULL_UV
                    fanLeftRound = 1.0f
                }
                deltaFromFocus in -6..-1 && leftLeaf != null -> {
                    fanTargetX = leftLeaf.centerX
                    fanTargetZ = leftLeaf.centerZ
                    fanTargetW = fm.leafW * leftLeaf.scale
                    fanTargetH = fm.spreadH * leftLeaf.scale
                    fanTargetRotY = 180f - leftLeaf.thetaDeg
                    fanTargetAlpha = 1f
                    fanUvRect = LEFT_HALF_UV
                    fanLeftRound = 2.0f
                }
                deltaFromFocus in 1..6 && rightLeaf != null -> {
                    fanTargetX = rightLeaf.centerX
                    fanTargetZ = rightLeaf.centerZ
                    fanTargetW = fm.leafW * rightLeaf.scale
                    fanTargetH = fm.spreadH * rightLeaf.scale
                    fanTargetRotY = rightLeaf.rotYDeg
                    fanTargetAlpha = 1f
                    fanUvRect = RIGHT_HALF_UV
                    fanLeftRound = 0.0f
                }
                else -> {
                    fanTargetX = fanCenterX
                    fanTargetZ = fanLayout.deskZ - 0.16f - (abs(deltaFromFocus).coerceAtMost(8) * 0.025f)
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
                    val wingShadowFade = if (item.deltaFromFocus == 0) 1f else Math3D.smoothStep(0.08f, 0.45f, item.gfEase)
                    val cardShadowOffsetY = if (item.isDragCard) (-0.05f - 0.11f * dragLift) else -0.045f
                    val cardShadowZ = if (item.isDragCard) (item.cz - 0.22f * dragLift - 0.04f) else (item.cz - 0.04f)
                    val cardShadowSoft = if (item.isDragCard) (0.20f + 0.10f * dragLift) else 0.19f
                    val cardShadowAlpha = (if (item.isDragCard) 0.38f else 0.28f) * item.finalAlpha * (1f - zoomP) * wingShadowFade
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
     * Renders original iOS Paper's True 3D Stepped Concertina Fan Book:
     * - Active spread is centered facing the camera with a natural shallow V-fold (~165° interior angle)
     *   and soft central spine gutter shadow (zero rigid 1px line).
     * - Left & right wings face mostly toward the camera (gentle 5.5°..14° outward yaw), stepping horizontally
     *   (`dx`), receding in depth (`-Z`), and tapering gently in scale so each rounded cardstock leaf exposes
     *   ~10%–14% of its artwork with soft inter-card contact shadows.
     * - Flipping pivots the turning leaf smoothly around the central spine (7.5° -> 90° -> 172.5°), revealing
     *   its back face past 90° while both wing groups glide continuously by 1 step with zero jump or Z-fighting.
     * - Exact edge-to-edge Canvas entry zoom morphing cleanly to full screen with zero overshoot!
     */
    private fun drawSteppedFanBook(alpha: Float) {
        val pages = controller.pages
        if (pages.isEmpty() || alpha <= 0.01f) return

        val fanPos = controller.fanPageSpring.value.coerceIn(0f, (pages.size - 1).coerceAtLeast(0).toFloat())
        val layout = controller.computeSteppedFanLayout(fanPos)
        if (layout.leaves.isEmpty()) return

        val baseIdx = floor(fanPos).toInt().coerceIn(0, pages.lastIndex)
        val nextIdx = (baseIdx + 1).coerceAtMost(pages.lastIndex)
        val frac = (fanPos - baseIdx).coerceIn(0f, 1f)
        val zoomP = controller.canvasZoomSpring.value.coerceIn(0f, 1f)
        val zoomEase = Math3D.easeOutCubic(zoomP)
        val bgFade = (1f - Math3D.smoothStep(0f, 0.48f, zoomP)).coerceIn(0f, 1f)
        val (fullVisW, fullVisH) = controller.visibleWorldSizeAtZ(0.48f)

        val leafW = layout.leafW
        val leafH = layout.leafH
        val cy = layout.centerY
        val cardDepth = 0.016f

        // 1. Soft Studio Desk Shadow grounded beneath the entire stepped fan book silhouette
        if (bgFade > 0.01f) {
            val shadowCenterX = (layout.bookMinX + layout.bookMaxX) * 0.5f
            val shadowW = ((layout.bookMaxX - layout.bookMinX) * 1.04f).coerceAtLeast(leafW * 2.08f)
            drawSoftShadow(
                cx = shadowCenterX,
                cy = cy - 0.11f,
                cz = layout.deskZ - 0.18f,
                w = shadowW,
                h = leafH * 0.99f,
                alpha = 0.36f * alpha * bgFade,
                softness = 0.28f
            )
        }

        // 2. Seamless Edge-to-Edge Canvas Entry Zoom (0% overshoot, 0% snap-back)
        if (zoomP > 0.001f) {
            GLES30.glDisable(GLES30.GL_CULL_FACE)
            val activeIdx = if (frac >= 0.5f) nextIdx else baseIdx
            val activeTex = lodTextures.getPageTexture(pages[activeIdx], requestHighRes = true)
            val activeLeft = layout.leaves[activeIdx]
            val activeRight = layout.leaves[activeIdx + 1]
            val startCx = (activeLeft.tipX + activeRight.tipX) * 0.5f
            val startW = (activeRight.tipX - activeLeft.tipX).coerceAtLeast(leafW * 1.5f)
            val startZ = (activeLeft.centerZ + activeRight.centerZ) * 0.5f

            val activeW = Math3D.lerp(startW, fullVisW, zoomEase)
            val activeH = Math3D.lerp(leafH, fullVisH, zoomEase)
            val activeCx = Math3D.lerp(startCx, 0f, zoomEase)
            val activeCy = Math3D.lerp(cy, 0f, zoomEase)
            val activeZ = Math3D.lerp(startZ, 0.48f, zoomEase)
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

        // Enable back-face culling + depth buffer so every watertight 3D leaf composes cleanly!
        GLES30.glEnable(GLES30.GL_CULL_FACE)
        GLES30.glCullFace(GLES30.GL_BACK)

        fun drawSteppedLeaf(leaf: Unified3DSceneController.SteppedFanLeafPose) {
            val s = leaf.stackDepth
            val edgeFade = if (s > 5.8f) (1f - (s - 5.8f) / 1.0f).coerceIn(0f, 1f) else 1f
            val finalA = alpha * edgeFade
            if (finalA <= 0.01f) return

            val highRes = s < 1.8f || leaf.isTurningLeaf
            val frontPage = pages.getOrNull(leaf.frontSpreadIndex)
            val backPage = pages.getOrNull(leaf.backSpreadIndex)
            val frontTex = if (frontPage != null) lodTextures.getPageTexture(frontPage, requestHighRes = highRes) else lodTextures.whiteFallbackTex
            val backTex = if (backPage != null) lodTextures.getPageTexture(backPage, requestHighRes = highRes) else lodTextures.whiteFallbackTex

            val stackShade = (1f - s * 0.024f).coerceIn(0.82f, 1f)
            // Soft inter-card contact shadow on stepped wing cards so each overlapping rounded edge reads crisply
            val wingShadowStrength = Math3D.smoothStep(0.35f, 1.0f, s) * 0.82f
            // Soft gutter crease shadow on active spread & turning leaf (gentle, never a harsh 1px line)
            val activeGutter = if (leaf.isTurningLeaf) {
                0.38f + 0.16f * sin(Math.toRadians(leaf.thetaDeg.toDouble())).toFloat().coerceIn(0f, 1f)
            } else {
                Math3D.lerp(0.42f, 0.22f, (s / 2.0f).coerceIn(0f, 1f))
            }

            Matrix.setIdentityM(modelMatrix, 0)
            Matrix.translateM(modelMatrix, 0, leaf.hingeX, cy, leaf.hingeZ)
            if (abs(leaf.rotYDeg) > 0.01f) {
                Matrix.rotateM(modelMatrix, 0, leaf.rotYDeg, 0f, 1f, 0f)
            }
            Matrix.scaleM(modelMatrix, 0, leafW * leaf.scale, leafH * leaf.scale, cardDepth)

            if (finalA < 0.99f) GLES30.glDepthMask(false)

            // 1. Front face (visible on right side / < 90°: Spread k-1 Right Page)
            val frontGutter = if (frontPage != null) activeGutter else 0.20f
            val frontTintR = if (frontPage != null) stackShade else stackShade * 0.96f
            val frontTintG = if (frontPage != null) stackShade else stackShade * 0.95f
            val frontTintB = if (frontPage != null) stackShade else stackShade * 0.93f
            drawStudioMesh(
                meshDraw = { rightThickCard.drawFrontFace() },
                frontTex = frontTex,
                backTex = frontTex,
                useBackTex = false,
                frontUvRect = if (frontPage != null) RIGHT_HALF_UV else FULL_UV,
                backUvRect = if (frontPage != null) RIGHT_HALF_UV else FULL_UV,
                materialType = 0,
                gutterStrength = frontGutter,
                cornerRadius = 0f,
                leftRound = 0.0f,
                selectedBorder = 0f,
                alpha = finalA,
                tintR = frontTintR, tintG = frontTintG, tintB = frontTintB,
                wingShadow = wingShadowStrength
            )

            // 2. Back face (visible on left side / > 90°: Spread k Left Page)
            val backGutter = if (backPage != null) activeGutter else 0.20f
            val backTintR = if (backPage != null) stackShade else stackShade * 0.96f
            val backTintG = if (backPage != null) stackShade else stackShade * 0.95f
            val backTintB = if (backPage != null) stackShade else stackShade * 0.93f
            drawStudioMesh(
                meshDraw = { rightThickCard.drawBackFace() },
                frontTex = backTex,
                backTex = backTex,
                useBackTex = false,
                frontUvRect = if (backPage != null) LEFT_HALF_UV else FULL_UV,
                backUvRect = if (backPage != null) LEFT_HALF_UV else FULL_UV,
                materialType = 0,
                gutterStrength = backGutter,
                cornerRadius = 0f,
                leftRound = 2.0f,
                selectedBorder = 0f,
                alpha = finalA,
                tintR = backTintR, tintG = backTintG, tintB = backTintB,
                wingShadow = wingShadowStrength
            )

            // 3. Crisp 3D rounded cardstock outer rim separating every stepped wing card & turning leaf
            val rimBright = (0.99f - s * 0.015f).coerceIn(0.86f, 0.99f)
            drawStudioMesh(
                meshDraw = { rightThickCard.drawSideRim() },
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
                tintR = rimBright, tintG = rimBright * 0.995f, tintB = rimBright * 0.980f
            )

            if (finalA < 0.99f) GLES30.glDepthMask(true)
        }

        // Draw outer stepped wing leaves from back-to-front first, then active/adjacent leaves, then turning leaf last
        val leafCount = layout.leaves.size
        val minVisLeaf = (baseIdx - 7).coerceAtLeast(0)
        val maxVisLeaf = (nextIdx + 8).coerceAtMost(leafCount - 1)

        for (k in minVisLeaf until baseIdx) {
            drawSteppedLeaf(layout.leaves[k])
        }
        for (k in maxVisLeaf downTo (nextIdx + 2).coerceAtMost(leafCount - 1)) {
            if (k > nextIdx + 1) {
                drawSteppedLeaf(layout.leaves[k])
            }
        }
        // Active spread leaves & turning leaf on top
        drawSteppedLeaf(layout.leaves[baseIdx])
        if (nextIdx + 1 < leafCount && nextIdx != baseIdx) {
            drawSteppedLeaf(layout.leaves[nextIdx + 1])
        }
        if (baseIdx + 1 < leafCount) {
            drawSteppedLeaf(layout.leaves[baseIdx + 1])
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
        internal const val EGL_INIT_ERROR_MESSAGE = "无法初始化 3D 图形环境，请点击重试或重启应用。"
        internal const val SHADER_INIT_ERROR_MESSAGE = "3D 着色器加载失败，书架视图暂时不可用，请点击重试。"
        internal const val SURFACE_UNAVAILABLE_ERROR_MESSAGE = "3D 画布尚未准备就绪，请稍后重试。"
        private val FULL_UV = floatArrayOf(0f, 0f, 1f, 1f)
        private val LEFT_HALF_UV = floatArrayOf(0f, 0f, 0.5f, 1f)
        private val RIGHT_HALF_UV = floatArrayOf(0.5f, 0f, 0.5f, 1f)
    }
}
