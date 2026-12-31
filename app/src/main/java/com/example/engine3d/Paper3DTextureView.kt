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
import android.os.Looper
import android.util.Log
import android.view.Choreographer
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.TextureView
import android.view.VelocityTracker
import android.view.ViewConfiguration
import com.example.data.local.PageEntity
import com.example.data.model.PageContent
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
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

    internal interface SceneGlBackend {
        fun initEgl(surface: SurfaceTexture): Boolean
        fun setViewport(width: Int, height: Int)
        fun initSceneResources(): Boolean
        fun renderScene(nowNanos: Long): Boolean
        fun swapBuffers(): Boolean
        fun getEglError(): Int
        fun releaseGlResources()
    }

    private val renderThreadLock = Any()
    private var renderThread: HandlerThread? = null
    private var renderHandler: Handler? = null

    private var eglDisplay: EGLDisplay? = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext? = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface? = EGL14.EGL_NO_SURFACE

    private val shaders = GlShaderPrograms()
    private val backdropMesh = FullScreenQuadMesh()
    private val centeredQuad = CardQuadMesh(pivotAtLeftEdge = false)
    private val leftThickCard = RoundedThickCardMesh(
        anchorRightEdge = true,
        cornerRadiusNorm = FAN_HALF_CARD_CORNER_RADIUS_X,
        cornerSegments = 6,
        aspectRatio = FAN_CARD_MESH_ASPECT_RATIO
    )
    private val rightThickCard = RoundedThickCardMesh(
        anchorRightEdge = false,
        cornerRadiusNorm = FAN_HALF_CARD_CORNER_RADIUS_X,
        cornerSegments = 6,
        aspectRatio = FAN_CARD_MESH_ASPECT_RATIO
    )
    private val bookBoardMesh = RoundedThickCardMesh(
        anchorRightEdge = false,
        cornerRadiusNorm = 0.062f,
        cornerSegments = 6,
        aspectRatio = BOOK_MESH_ASPECT_RATIO
    )
    private val paperBlockMesh = RoundedThickCardMesh(
        anchorRightEdge = false,
        cornerRadiusNorm = 0.052f,
        cornerSegments = 6,
        aspectRatio = BOOK_MESH_ASPECT_RATIO
    )

    var lodTextures = LodTextureManager(
        context = context.applicationContext,
        parsePageContent = parsePageContent,
        onTextureReady = { requestRender() }
    )
        internal set

    @Volatile private var isPaused = false
    @Volatile private var isSurfaceReady = false
    private val surfaceGeneration = AtomicLong(0L)
    private val frameScheduled = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var activeSurfaceTexture: SurfaceTexture? = null
    @Volatile private var surfaceWidth = 0
    @Volatile private var surfaceHeight = 0
    @Volatile var renderErrorMessage: String? = null
        private set
    private var lastFrameNanos = 0L
    private var consecutiveEglRecoveryAttempts = 0

    internal var sceneGlBackend: SceneGlBackend = DefaultSceneGlBackend()

    internal val isSurfaceReadyForTest: Boolean
        get() = isSurfaceReady

    internal val surfaceGenerationForTest: Long
        get() = surfaceGeneration.get()

    internal val renderThreadForTest: HandlerThread?
        get() = synchronized(renderThreadLock) { renderThread }

    internal val consecutiveEglRecoveryAttemptsForTest: Int
        get() = consecutiveEglRecoveryAttempts

    internal fun postFrameOnGlThreadForTest(
        nowNanos: Long = System.nanoTime(),
        generationOverride: Long? = null
    ) {
        val generation = generationOverride ?: surfaceGeneration.get()
        val handler = synchronized(renderThreadLock) { renderHandler } ?: return
        handler.post {
            renderFrameOnGlThread(nowNanos, generation)
        }
    }

    internal fun drawSceneFrameOnGlThreadForTest(nowNanos: Long = System.nanoTime()): Boolean =
        drawSceneFrameOnGlThread(nowNanos)

    // Reusable matrices on GL thread (zero per-frame allocations)
    private val modelMatrix = FloatArray(16)
    private val invModelMatrix = FloatArray(16)
    private val normalMatrix = FloatArray(9)
    private val mvpMatrix = FloatArray(16)
    private val bookRootMatrix = FloatArray(16)
    private val localMatrix = FloatArray(16)

    // Reusable GL-thread morph buffers (cleared per frame to avoid GC churn during 60/120fps transitions)
    private class MorphCardItem(
        val index: Int,
        val page: com.example.data.local.PageEntity,
        val isDragCard: Boolean,
        val dragStackRank: Int,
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
        val withinHighResBand: Boolean,
        val gridAbsCenterY: Float,
        val resolvedTexId: Int?,
        val overlayTexId: Int?,
        val overlayUvRect: FloatArray?,
        val overlayAlpha: Float,
        val sortKey: Float
    )

    private val reusableMorphItems = ArrayList<MorphCardItem>(48)
    private val reusableHighResCandidates = ArrayList<GridHighResCandidate>(48)
    private val reusableMorphUvRects = ArrayList<FloatArray>(32)

    private fun obtainMorphUvRect(cursor: Int, u0: Float, v0: Float, u1: Float, v1: Float): FloatArray {
        val uv = if (cursor < reusableMorphUvRects.size) {
            reusableMorphUvRects[cursor]
        } else {
            FloatArray(4).also { reusableMorphUvRects.add(it) }
        }
        uv[0] = u0
        uv[1] = v0
        uv[2] = u1
        uv[3] = v1
        return uv
    }

    // Unified touch gesture detectors
    internal val touchSlopPx: Float = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var velocityTracker: VelocityTracker? = null
    private var downTouchX = 0f
    private var downTouchY = 0f
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var isSingleFingerDragging = false
    private var pinchActiveInGesture = false
    private var didInterruptFanInertiaOnDown = false
    private var activePointerId = MotionEvent.INVALID_POINTER_ID

    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onSingleTapUp(e: MotionEvent): Boolean {
            if (isSingleFingerDragging || controller.isDraggingGridCard || scaleDetector.isInProgress || pinchActiveInGesture || didInterruptFanInertiaOnDown) {
                return false
            }
            controller.onSingleTap(e.x, e.y)
            return true
        }

        override fun onLongPress(e: MotionEvent) {
            if (pinchActiveInGesture || scaleDetector.isInProgress) return
            controller.onLongPress(e.x, e.y)
        }
    }).apply {
        setOnDoubleTapListener(null)
    }

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
            if (controller.mode == SceneMode.GRID && controller.isMultiSelectMode) {
                return false
            }
            isSingleFingerDragging = false
            pinchActiveInGesture = true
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
        frameScheduled.set(false)
        if (isPaused || !isSurfaceReady) return@FrameCallback
        val generation = surfaceGeneration.get()
        val handler = synchronized(renderThreadLock) { renderHandler } ?: return@FrameCallback
        handler.post {
            renderFrameOnGlThread(frameTimeNanos, generation)
        }
    }

    init {
        isOpaque = true
        surfaceTextureListener = this
    }

    fun requestRender() {
        if (isPaused || !isSurfaceReady) return
        if (frameScheduled.compareAndSet(false, true)) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                if (!isPaused && isSurfaceReady) {
                    Choreographer.getInstance().postFrameCallback(frameCallback)
                } else {
                    frameScheduled.set(false)
                }
            } else {
                mainHandler.post {
                    if (!isPaused && isSurfaceReady) {
                        Choreographer.getInstance().postFrameCallback(frameCallback)
                    } else {
                        frameScheduled.set(false)
                    }
                }
            }
        }
    }

    fun pauseRendering() {
        isPaused = true
        frameScheduled.set(false)
        mainHandler.post { Choreographer.getInstance().removeFrameCallback(frameCallback) }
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
            pinchActiveInGesture = true
            if (controller.isDraggingReorderItem) {
                controller.onReorderDragEnd()
            }
            if (event.actionMasked == MotionEvent.ACTION_POINTER_UP) {
                handlePointerUp(event)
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
                pinchActiveInGesture = false
                didInterruptFanInertiaOnDown = controller.interruptActiveFanFlip()
            }
            MotionEvent.ACTION_POINTER_UP -> {
                handlePointerUp(event)
            }
            MotionEvent.ACTION_MOVE -> {
                val pIdx = event.findPointerIndex(activePointerId)
                if (pIdx >= 0 && event.pointerCount == 1 && !pinchActiveInGesture && !scaleDetector.isInProgress) {
                    val x = event.getX(pIdx)
                    val y = event.getY(pIdx)
                    if (controller.isDraggingReorderItem) {
                        controller.onReorderDragMove(x, y)
                        lastTouchX = x
                        lastTouchY = y
                        return true
                    }
                    val tracker = velocityTracker ?: VelocityTracker.obtain().also { velocityTracker = it }
                    tracker.addMovement(event)
                    val dx = x - lastTouchX
                    val dy = y - lastTouchY
                    if (!isSingleFingerDragging && hypot(x - downTouchX, y - downTouchY) > touchSlopPx) {
                        isSingleFingerDragging = true
                        controller.onDragStart(x, y)
                    }
                    if (isSingleFingerDragging) {
                        controller.onDragMove(x, y, dx, dy)
                    }
                    lastTouchX = x
                    lastTouchY = y
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val isCancel = event.actionMasked == MotionEvent.ACTION_CANCEL
                if (controller.isDraggingReorderItem) {
                    if (isCancel) {
                        controller.onReorderDragCancel()
                    } else {
                        controller.onReorderDragEnd()
                    }
                } else if (isSingleFingerDragging) {
                    velocityTracker?.addMovement(event)
                    velocityTracker?.computeCurrentVelocity(1000)
                    val vx = velocityTracker?.xVelocity ?: 0f
                    val vy = velocityTracker?.yVelocity ?: 0f
                    controller.onDragEnd(vx, vy)
                } else if (didInterruptFanInertiaOnDown) {
                    controller.settleFanPageToNearest()
                }
                isSingleFingerDragging = false
                pinchActiveInGesture = false
                didInterruptFanInertiaOnDown = false
                activePointerId = MotionEvent.INVALID_POINTER_ID
                velocityTracker?.recycle()
                velocityTracker = null
            }
        }
        return true
    }

    private fun handlePointerUp(event: MotionEvent) {
        val actionIndex = event.actionIndex
        val liftedPointerId = event.getPointerId(actionIndex)
        if (isSingleFingerDragging) {
            controller.onDragEnd(0f, 0f)
            isSingleFingerDragging = false
        }
        val remainingIndex = if (liftedPointerId == activePointerId) {
            if (actionIndex == 0) 1 else 0
        } else {
            val currentActiveIndex = event.findPointerIndex(activePointerId)
            when {
                currentActiveIndex >= 0 && currentActiveIndex != actionIndex -> currentActiveIndex
                actionIndex == 0 -> 1
                else -> 0
            }
        }
        if (remainingIndex in 0 until event.pointerCount && remainingIndex != actionIndex) {
            activePointerId = event.getPointerId(remainingIndex)
            val rx = event.getX(remainingIndex)
            val ry = event.getY(remainingIndex)
            downTouchX = rx
            downTouchY = ry
            lastTouchX = rx
            lastTouchY = ry
        } else {
            activePointerId = MotionEvent.INVALID_POINTER_ID
        }
        velocityTracker?.recycle()
        velocityTracker = null
    }

    // region TextureView.SurfaceTextureListener & EGL14 Lifecycle

    private inner class DefaultSceneGlBackend : SceneGlBackend {
        override fun initEgl(surface: SurfaceTexture): Boolean = this@Paper3DTextureView.initEgl(surface)

        override fun setViewport(width: Int, height: Int) {
            GLES30.glViewport(0, 0, width, height)
        }

        override fun initSceneResources(): Boolean {
            if (!shaders.init()) {
                shaders.release()
                return false
            }
            backdropMesh.init()
            centeredQuad.init()
            leftThickCard.init()
            rightThickCard.init()
            bookBoardMesh.init()
            paperBlockMesh.init()
            lodTextures.initSystemTextures()
            return true
        }

        override fun renderScene(nowNanos: Long): Boolean = drawSceneFrameOnGlThread(nowNanos)

        override fun swapBuffers(): Boolean {
            val display = eglDisplay
            val surface = eglSurface
            return display != null &&
                display != EGL14.EGL_NO_DISPLAY &&
                surface != null &&
                surface != EGL14.EGL_NO_SURFACE &&
                EGL14.eglSwapBuffers(display, surface)
        }

        override fun getEglError(): Int = EGL14.eglGetError()

        override fun releaseGlResources() {
            lodTextures.releaseOnGlThread()
            shaders.release()
            backdropMesh.release()
            centeredQuad.release()
            leftThickCard.release()
            rightThickCard.release()
            bookBoardMesh.release()
            paperBlockMesh.release()
            releaseEgl()
        }
    }

    private fun ensureRenderThread(): Handler = synchronized(renderThreadLock) {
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

    private fun releaseGlResourcesOnGlThread() {
        sceneGlBackend.releaseGlResources()
    }

    private fun notifyRenderError(message: String?) {
        renderErrorMessage = message
        onRenderErrorChanged?.invoke(message)
    }

    private fun initializeSceneOnGlThread(
        surface: SurfaceTexture,
        width: Int,
        height: Int,
        generation: Long
    ) {
        if (generation != surfaceGeneration.get()) return
        if (isSurfaceReady) return
        if (!sceneGlBackend.initEgl(surface)) {
            Log.e(TAG, "EGL initialization failed for 3D studio scene")
            releaseGlResourcesOnGlThread()
            isSurfaceReady = false
            if (generation == surfaceGeneration.get()) {
                notifyRenderError(EGL_INIT_ERROR_MESSAGE)
            }
            return
        }
        sceneGlBackend.setViewport(width, height)
        if (!sceneGlBackend.initSceneResources()) {
            Log.e(TAG, "Shader compilation/linking failed for 3D studio scene")
            releaseGlResourcesOnGlThread()
            isSurfaceReady = false
            if (generation == surfaceGeneration.get()) {
                notifyRenderError(SHADER_INIT_ERROR_MESSAGE)
            }
            return
        }
        if (generation != surfaceGeneration.get()) {
            releaseGlResourcesOnGlThread()
            isSurfaceReady = false
            return
        }
        isSurfaceReady = true
        lastFrameNanos = 0L
        notifyRenderError(null)
        renderFrameOnGlThread(System.nanoTime(), generation)
    }

    fun retryInitialization() {
        if (isSurfaceReady && renderErrorMessage == null) {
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
        activeSurfaceTexture = surface
        surfaceWidth = w
        surfaceHeight = h
        notifyRenderError(null)
        controller.setViewport(w, h)
        lodTextures.setViewportAspectRatio(w, h)
        val generation = surfaceGeneration.get()
        ensureRenderThread().post {
            if (generation != surfaceGeneration.get()) return@post
            consecutiveEglRecoveryAttempts = 0
            releaseGlResourcesOnGlThread()
            isSurfaceReady = false
            initializeSceneOnGlThread(surface, w, h, generation)
        }
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        val generation = surfaceGeneration.incrementAndGet()
        activeSurfaceTexture = surface
        surfaceWidth = width
        surfaceHeight = height
        controller.setViewport(width, height)
        lodTextures.setViewportAspectRatio(width, height)
        ensureRenderThread().post {
            if (generation != surfaceGeneration.get()) return@post
            consecutiveEglRecoveryAttempts = 0
            initializeSceneOnGlThread(surface, width, height, generation)
        }
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        surfaceWidth = width
        surfaceHeight = height
        controller.setViewport(width, height)
        lodTextures.setViewportAspectRatio(width, height)
        val generation = surfaceGeneration.get()
        val handler = synchronized(renderThreadLock) { renderHandler } ?: return
        handler.post {
            if (generation != surfaceGeneration.get() || !isSurfaceReady) return@post
            sceneGlBackend.setViewport(width, height)
            renderFrameOnGlThread(System.nanoTime(), generation)
        }
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        surfaceGeneration.incrementAndGet()
        isSurfaceReady = false
        frameScheduled.set(false)
        if (activeSurfaceTexture === surface) {
            activeSurfaceTexture = null
        }
        removeFrameCallbackSafely()
        val handler = synchronized(renderThreadLock) { renderHandler }

        val posted = handler?.post {
            try {
                releaseGlResourcesOnGlThread()
            } finally {
                runCatching { surface.release() }
            }
        } ?: false

        if (!posted) {
            runCatching { surface.release() }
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
        destroyRenderThread()
    }

    fun destroyRenderThread() {
        surfaceGeneration.incrementAndGet()
        isSurfaceReady = false
        frameScheduled.set(false)
        activeSurfaceTexture = null
        removeFrameCallbackSafely()

        val threadToQuit: HandlerThread?
        val handlerToDrain: Handler?
        synchronized(renderThreadLock) {
            threadToQuit = renderThread
            handlerToDrain = renderHandler
            renderThread = null
            renderHandler = null
        }
        if (threadToQuit == null) return

        val posted = handlerToDrain?.post {
            try {
                releaseGlResourcesOnGlThread()
            } finally {
                threadToQuit.quitSafely()
            }
        } ?: false

        if (!posted) {
            threadToQuit.quitSafely()
        }
    }

    private fun removeFrameCallbackSafely() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            Choreographer.getInstance().removeFrameCallback(frameCallback)
        } else {
            mainHandler.post { Choreographer.getInstance().removeFrameCallback(frameCallback) }
        }
    }

    private fun handleSwapBuffersFailureOnGlThread(eglError: Int, generation: Long) {
        if (generation != surfaceGeneration.get()) return
        Log.w(TAG, "eglSwapBuffers failed with eglError=0x${Integer.toHexString(eglError)}")
        frameScheduled.set(false)
        isSurfaceReady = false
        releaseGlResourcesOnGlThread()

        if (!isRecoverableEglError(eglError)) {
            notifyRenderError(EGL_SWAP_ERROR_MESSAGE)
            return
        }

        val surface = activeSurfaceTexture
        val w = surfaceWidth
        val h = surfaceHeight
        val canAutoRecover =
            generation == surfaceGeneration.get() &&
                surface != null &&
                w > 0 &&
                h > 0 &&
                consecutiveEglRecoveryAttempts < MAX_AUTO_RECOVERY_ATTEMPTS

        if (canAutoRecover) {
            consecutiveEglRecoveryAttempts++
            initializeSceneOnGlThread(surface!!, w, h, generation)
        } else if (generation == surfaceGeneration.get()) {
            notifyRenderError(EGL_RECOVERY_EXHAUSTED_ERROR_MESSAGE)
        }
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

    private fun renderFrameOnGlThread(nowNanos: Long, generation: Long) {
        if (generation != surfaceGeneration.get() || !isSurfaceReady || isPaused) return

        val needsMoreFrames = sceneGlBackend.renderScene(nowNanos)

        if (!sceneGlBackend.swapBuffers()) {
            val eglError = sceneGlBackend.getEglError()
            handleSwapBuffersFailureOnGlThread(eglError, generation)
            return
        }

        consecutiveEglRecoveryAttempts = 0

        if (needsMoreFrames && generation == surfaceGeneration.get()) {
            requestRender()
        }
    }

    private fun drawSceneFrameOnGlThread(nowNanos: Long): Boolean {
        val dtSec = if (lastFrameNanos == 0L) 0.016f else ((nowNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0f, 0.032f)
        lastFrameNanos = nowNanos

        val (needsMoreFrames, snap) = controller.stepPhysicsAndCaptureSnapshot(dtSec)
        lodTextures.updateActivePageWindow(computeActivePageWindow(controller, snap))
        val hasMoreTextureUploads = lodTextures.processPendingUploadsOnGlThread(maxPerFrame = 2)

        // Pre-warm both viewport-aspect and 4:3 L1 textures for the zooming page OR resting focused Fan page
        // so entering/exiting 2D Canvas is instantaneously pixel-aligned without L0->L1 mid-zoom pop or exit stretch!
        val currentPages = snap.pages
        val zoomTargetId = snap.zoomingPageId
        if (zoomTargetId != null) {
            currentPages.firstOrNull { it.id == zoomTargetId }?.let { page ->
                lodTextures.prewarmViewportPageTexture(page)
                lodTextures.getPageTexture(page, requestHighRes = true, matchViewportAspect = false)
            }
        } else if (snap.openP > 0.95f && snap.gridFan < 0.05f && !snap.isDraggingFan && !snap.isFastFlippingFan && currentPages.isNotEmpty()) {
            val focusIdx = snap.fanPage.roundToInt().coerceIn(0, currentPages.lastIndex)
            if (abs(snap.fanPage - focusIdx) < 0.02f) {
                currentPages.getOrNull(focusIdx)?.let { page ->
                    lodTextures.prewarmViewportPageTexture(page)
                }
            }
        }

        GLES30.glClearColor(0.23f, 0.26f, 0.36f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)

        val openP = snap.openP
        val gridFan = snap.gridFan

        // 1. Studio Backdrop Gradient (interpolates smoothly Slate-Lavender <-> Twilight Navy)
        drawBackdrop(openP)

        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthFunc(GLES30.GL_LEQUAL)

        // 2 & 3. Unified Seamless Transitions across Shelf <-> Fan Spread <-> Grid <-> Canvas:
        //    - Path 1 (SHELF <-> FAN_SPREAD, gridFan <= 0.008f):
        //        * Stage 1 [0.00..0.54]: Focused book lifts cleanly, centers, and swings its front hardcover
        //          around the left spine (0° -> 164°) revealing Page 0's left/right spread cleanly!
        //        * Stage 2 [0.50..1.00]: Smooth cross-dissolve into drawSteppedFanBook at matching spine & V-angle,
        //          fanning side wings from behind into steady-state FAN_SPREAD with zero dual-mesh clipping!
        //    - Path 2 (SHELF <-> GRID / GRID <-> FAN_SPREAD, gridFan > 0.008f):
        //        * Unified morphing cards with synchronized convergence and V-fold blend at gridFan -> 0.
        val isDirectFanPath = gridFan <= 0.008f
        if (isDirectFanPath) {
            val handoff = computeDirectOpenHandoffState(openP)
            if (handoff.drawShelfBooks) {
                drawShelfBooks(snap, directToFan = true)
            }
            if (handoff.clearDepthBeforeFan) {
                // Clear book-shell depth buffer before fading drawSteppedFanBook on top so the opaque
                // FrontCover never depth-rejects the left panel or bleeds dark backdrop gray!
                GLES30.glClear(GLES30.GL_DEPTH_BUFFER_BIT)
            }
            if (handoff.drawFanBook) {
                val unfoldT = controller.computeBookOpenUnfoldProgress(openP)
                drawSteppedFanBook(
                    snap = snap,
                    alpha = handoff.fanAlpha,
                    unfoldProgress = unfoldT,
                    wingAlphaScale = handoff.wingAlpha,
                    drawDeskShadow = handoff.drawFanShadow
                )
            }
        } else {
            if (openP < 0.70f) {
                drawShelfBooks(snap, directToFan = false)
            }
            if (openP >= 0.44f) {
                drawUnifiedMorphingPages(snap)
            }
        }

        if (snap.isCrossJournalShelfDrag && snap.dragStackPages.isNotEmpty() && snap.dragLift > 0.01f) {
            drawFloatingCrossJournalStack(snap)
        }

        return needsMoreFrames || hasMoreTextureUploads || lodTextures.hasPendingUploads()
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
    private fun drawShelfBooks(snap: Unified3DSceneController.RenderSnapshot, directToFan: Boolean = false) {
        val openP = snap.openP
        val journals = snap.journals
        if (journals.isEmpty()) return
        val openingId = snap.activeJournalId
            ?: journals.getOrNull(snap.shelfScroll.roundToInt().coerceIn(0, journals.lastIndex))?.id
        val activeDraggingJournalId = snap.draggingJournalId
        val draggingJournalId = activeDraggingJournalId ?: snap.settlingDragJournalId
        val dragLift = snap.dragLift
        val (visW, _) = controller.visibleWorldSizeAtZ0()
        val openingPage = resolveShelfOpeningPage(
            pages = snap.pages,
            openingJournalId = openingId,
            mode = snap.mode,
            fanPage = snap.fanPage,
            rememberedPageIndex = openingId?.let { controller.getRememberedPageIndex(it) }
        )
        val openingPageTex = if (openingPage != null) {
            lodTextures.getPageTexture(openingPage, requestHighRes = true, matchViewportAspect = false)
        } else {
            lodTextures.endpaperTex
        }
        val fanMetrics = if (directToFan) controller.computeFanSpreadMetrics() else null

        GLES30.glEnable(GLES30.GL_CULL_FACE)
        GLES30.glCullFace(GLES30.GL_BACK)

        // Draw dragged shelf book last so it floats cleanly above all neighbor books with zero clipping
        val drawOrderIndices = if (draggingJournalId != null) {
            val draggedIdx = journals.indexOfFirst { it.id == draggingJournalId }
            if (draggedIdx >= 0) {
                buildList(journals.size) {
                    for (idx in journals.indices) {
                        if (idx != draggedIdx) add(idx)
                    }
                    add(draggedIdx)
                }
            } else {
                journals.indices.toList()
            }
        } else {
            journals.indices.toList()
        }

        for (i in drawOrderIndices) {
            val journal = journals[i]
            val slot = controller.computeShelfSlot(i)
            val isOpeningBook = journal.id == openingId
            val isDraggedBook = journal.id == draggingJournalId
            val isCrossJournalDropTarget = snap.isCrossJournalShelfDrag &&
                snap.crossJournalHoveredJournalId == journal.id
            val reorderOx = if (!isDraggedBook) controller.getShelfReorderOffsetX(journal.id) else 0f

            val bookAlpha = if (isOpeningBook) {
                if (directToFan) {
                    // Stay 100% opaque until BOOK_OPEN_HANDOFF_END while drawSteppedFanBook cross-dissolves
                    // cleanly on top after depth clear — zero dark backdrop bleed or left-half gray flash!
                    1f
                } else {
                    (1f - Math3D.smoothStep(0.50f, 0.68f, openP)).coerceIn(0f, 1f)
                }
            } else {
                (1f - Math3D.smoothStep(0.0f, 0.34f, openP)).coerceIn(0f, 1f)
            }
            if (bookAlpha <= 0.01f) continue
            val visibilitySlot = if (abs(reorderOx) > 0.001f) slot.copy(centerX = slot.centerX + reorderOx) else slot
            if (!isDraggedBook && !isShelfBookHorizontallyVisible(visibilitySlot, visW, isOpeningBook)) continue

            val coverTex = lodTextures.getCoverTexture(journal)
            // Stage 1 [0.00..0.36] (directToFan) or [0.00..0.32] (Grid): Book lifts & centers gracefully
            val stage1End = if (directToFan) 0.36f else 0.32f
            val standUpT = if (isOpeningBook) Math3D.easeInOutCubic((openP / stage1End).coerceIn(0f, 1f)) else 0f
            val baseW = slot.width * slot.scale
            val baseH = slot.height * slot.scale
            val dragScaleBoost = when {
                isDraggedBook -> 1f + 0.065f * dragLift
                isCrossJournalDropTarget -> 1f + 0.065f * dragLift
                else -> 1f
            }
            val w: Float
            val h: Float
            if (isOpeningBook && directToFan && fanMetrics != null) {
                // Smoothly match the opening book leaf size to the unfolding concertina leaf size
                w = Math3D.lerp(baseW, fanMetrics.leafW, standUpT)
                h = Math3D.lerp(baseH, fanMetrics.spreadH, standUpT)
            } else {
                val liftScaleBoost = (if (isOpeningBook) (1f + 0.055f * standUpT) else 1f) * dragScaleBoost
                w = baseW * liftScaleBoost
                h = baseH * liftScaleBoost
            }
            val thickness = slot.depth * slot.scale * (if (isOpeningBook) (1f + 0.04f * standUpT) else 1f) * dragScaleBoost
            val boardDepth = (thickness * 0.115f).coerceAtLeast(0.022f)
            val paperDepth = (thickness - boardDepth * 2f).coerceAtLeast(0.06f)

            val standArc = sin(standUpT * PI.toFloat())
            // Gentle tactile 3/4 lift tilt (never spinning -86° edge-on!) while hardcover swings cleanly open
            val standYawDeg = if (isOpeningBook) {
                if (directToFan) -14f * standArc else -20f * standArc
            } else 0f
            val standPitchDeg = if (isOpeningBook) (if (directToFan) -2.4f * standArc else -5.5f * standArc) else 0f

            // Stage 2: Front hardcover swings gracefully open around the left spine
            // (0° -> 180°-BOOK_OPEN_HANDOFF_ELEV_DEG for Fan so it matches unfold=0 1:1, 0° -> 174° for Grid)
            val coverOpenT = if (isOpeningBook) {
                if (directToFan) {
                    val coverSpan = (Unified3DSceneController.BOOK_OPEN_UNFOLD_START - 0.18f).coerceAtLeast(0.10f)
                    Math3D.easeInOutCubic(((openP - 0.18f) / coverSpan).coerceIn(0f, 1f))
                } else {
                    Math3D.easeInOutCubic(((openP - 0.22f) / 0.40f).coerceIn(0f, 1f))
                }
            } else 0f
            val maxOpenAngleRad = if (directToFan) {
                PI.toFloat() - Math.toRadians(Unified3DSceneController.BOOK_OPEN_HANDOFF_ELEV_DEG.toDouble()).toFloat()
            } else {
                PI.toFloat() * 0.967f
            }
            val openThetaRad = coverOpenT * maxOpenAngleRad
            val sideExitX = if (!isOpeningBook && openP > 0.001f) {
                (if (slot.centerX >= 0f) 1f else -1f) * Math3D.easeInOutCubic((openP / 0.36f).coerceIn(0f, 1f)) * 5.2f
            } else 0f

            val shellRecedeZ = if (isOpeningBook && !directToFan) -0.14f * Math3D.smoothStep(0.50f, 0.68f, openP) else 0f
            val baseRootX = if (isOpeningBook && directToFan) {
                // Keep left spine aligned cleanly to x = 0 as the front hardcover opens into the 2-page spread!
                Math3D.lerp(slot.centerX, 0f, standUpT) + (w * 0.5f) * coverOpenT
            } else {
                slot.centerX + reorderOx + sideExitX + (w * 0.5f) * sin(openThetaRad * 0.5f)
            }
            val baseRootY = if (isOpeningBook && directToFan && fanMetrics != null) {
                Math3D.lerp(slot.bottomY + baseH * 0.5f, fanMetrics.centerY, standUpT)
            } else {
                slot.bottomY + h * 0.5f + 0.06f * standUpT
            }
            val baseRootZ = if (isOpeningBook && directToFan) {
                Math3D.lerp(slot.z, 0.0f, standUpT)
            } else {
                slot.z + 0.32f * standUpT + shellRecedeZ
            }

            val rootX = if (isDraggedBook) {
                Math3D.lerp(baseRootX, snap.dragCardWorldX, dragLift)
            } else {
                baseRootX
            }
            val rootY = if (isDraggedBook) {
                val targetDragY = Math3D.lerp(baseRootY, snap.dragCardWorldY, 0.25f) + 0.08f * dragLift
                Math3D.lerp(baseRootY, targetDragY, dragLift)
            } else {
                baseRootY
            }
            val rootZ = when {
                isDraggedBook -> Math3D.lerp(baseRootZ, Unified3DSceneController.SHELF_FOCUSED_Z + 0.34f, dragLift)
                isCrossJournalDropTarget -> baseRootZ + 0.12f * dragLift
                else -> baseRootZ
            }

            val finalPitchX = if (isDraggedBook) {
                slot.pitchXDeg * (1f - dragLift) + (-snap.dragCardVelY * 0.8f).coerceIn(-6f, 6f) * dragLift
            } else {
                slot.pitchXDeg * (1f - standUpT) + standPitchDeg
            }
            val finalYawY = if (isDraggedBook) {
                slot.yawYDeg * (1f - dragLift) + (snap.dragCardVelX * 1.9f).coerceIn(-14f, 14f) * dragLift
            } else {
                slot.yawYDeg * (1f - standUpT) + standYawDeg
            }
            val dragRollZ = if (isDraggedBook) {
                (-snap.dragCardVelX * 0.85f).coerceIn(-7f, 7f) * dragLift
            } else {
                0f
            }

            // 1. Layered Soft Studio Cast Shadows underneath BookRoot:
            //    - Unfocused reclining books rest flat on the desk with a tight, crisp contact shadow.
            //    - Focused standing book lifts upright off the desk, casting a deep, soft elevated drop shadow.
            //    - Dragged shelf book floats higher with a broader, softer studio suspension shadow.
            GLES30.glDisable(GLES30.GL_CULL_FACE)
            val dragShadowLift = if (isDraggedBook) dragLift else 0f
            val shadowSoft = Math3D.lerp(0.14f, 0.34f, slot.focusAmount) + 0.03f * standUpT + 0.10f * dragShadowLift
            val shadowOffsetX = Math3D.lerp(0.032f, 0.118f, slot.focusAmount) + 0.035f * standUpT + 0.04f * dragShadowLift
            val shadowOffsetY = Math3D.lerp(-0.038f, -0.195f, slot.focusAmount) - 0.045f * standUpT - 0.12f * dragShadowLift
            val shadowDepthZ = rootZ - thickness * 0.58f - Math3D.lerp(0.06f, 0.26f, slot.focusAmount) - 0.22f * dragShadowLift
            // Primary broad ambient studio drop shadow
            drawSoftShadow(
                cx = rootX + shadowOffsetX - (w * 0.48f) * coverOpenT,
                cy = rootY + shadowOffsetY,
                cz = shadowDepthZ,
                w = w * (1.02f + 0.98f * coverOpenT + 0.04f * dragShadowLift),
                h = h * (0.94f + 0.09f * slot.focusAmount + 0.03f * dragShadowLift),
                alpha = (Math3D.lerp(0.24f, 0.54f, slot.focusAmount) + 0.10f * dragShadowLift).coerceAtMost(0.62f) * bookAlpha,
                softness = shadowSoft,
                rotXDeg = finalPitchX * 0.72f,
                rotYDeg = finalYawY * 0.65f
            )
            // Secondary closer grounding shadow directly beneath bottom-right edge (anchors reclined desk contact)
            if (coverOpenT < 0.35f && dragShadowLift < 0.65f) {
                val closeShadowAlpha = Math3D.lerp(0.22f, 0.26f, slot.focusAmount) * bookAlpha * (1f - coverOpenT / 0.35f) * (1f - dragShadowLift / 0.65f)
                drawSoftShadow(
                    cx = rootX + shadowOffsetX * 0.48f,
                    cy = rootY + shadowOffsetY * 0.52f,
                    cz = rootZ - thickness * 0.54f - Math3D.lerp(0.03f, 0.09f, slot.focusAmount),
                    w = w * 0.97f,
                    h = h * 0.96f,
                    alpha = closeShadowAlpha,
                    softness = Math3D.lerp(0.10f, 0.21f, slot.focusAmount),
                    rotXDeg = finalPitchX * 0.85f,
                    rotYDeg = finalYawY * 0.75f
                )
            }
            GLES30.glEnable(GLES30.GL_CULL_FACE)
            if (bookAlpha < 0.99f) GLES30.glDepthMask(false)

            // Build unified BookRoot rigid transform (shared by BackCover, PaperBlock, SpineWall, FrontCover, & 3D Badge!)
            Matrix.setIdentityM(bookRootMatrix, 0)
            Matrix.translateM(bookRootMatrix, 0, rootX, rootY, rootZ)
            if (abs(finalYawY) > 0.02f) Matrix.rotateM(bookRootMatrix, 0, finalYawY, 0f, 1f, 0f)
            if (abs(finalPitchX) > 0.02f) Matrix.rotateM(bookRootMatrix, 0, finalPitchX, 1f, 0f, 0f)
            if (abs(dragRollZ) > 0.02f) Matrix.rotateM(bookRootMatrix, 0, dragRollZ, 0f, 0f, 1f)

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
            // Top surface of PaperBlock reveals target/remembered page Right-Half continuously throughout Stage 2 cover opening!
            val bookOpenPaperBlockGutter = if (isOpeningBook && coverOpenT > 0.005f) {
                computeBookOpenGutterShadow(openThetaRad, isInnerFrontCover = false)
            } else {
                0f
            }
            drawStudioMesh(
                meshDraw = { paperBlockMesh.drawFrontFace() },
                frontTex = if (isOpeningBook && coverOpenT > 0.005f) openingPageTex else lodTextures.whiteFallbackTex,
                backTex = lodTextures.whiteFallbackTex,
                useBackTex = false,
                frontUvRect = if (isOpeningBook && coverOpenT > 0.005f) RIGHT_HALF_UV else FULL_UV,
                backUvRect = FULL_UV,
                materialType = 0,
                gutterStrength = bookOpenPaperBlockGutter,
                cornerRadius = 0f,
                leftRound = 0f,
                selectedBorder = 0f,
                alpha = bookAlpha
            )

            // 4. Curved Cloth Spine Wall + Closed End Caps (tangent at z = ±thickness/2, receding cleanly behind opening front cover)
            val spineTransform = computeSpineTransformParams(
                thickness = thickness,
                boardDepth = boardDepth,
                coverOpenT = coverOpenT,
                directToFan = isOpeningBook && directToFan
            )
            Matrix.setIdentityM(localMatrix, 0)
            Matrix.translateM(localMatrix, 0, localSpineX, 0f, spineTransform.centerZ)
            Matrix.scaleM(localMatrix, 0, spineTransform.scaleX, h, spineTransform.scaleZ)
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
            val frontBoardZ = Math3D.lerp(
                thickness * 0.5f - boardDepth * 0.5f,
                0f,
                if (isOpeningBook && directToFan) coverOpenT else 0f
            )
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
            val bookOpenInnerCoverGutter = if (isOpeningBook && coverOpenT > 0.005f) {
                computeBookOpenGutterShadow(openThetaRad, isInnerFrontCover = true)
            } else {
                0.14f
            }
            drawStudioMesh(
                meshDraw = { bookBoardMesh.drawBackFace() },
                frontTex = if (isOpeningBook && coverOpenT > 0.005f) openingPageTex else lodTextures.endpaperTex,
                backTex = lodTextures.endpaperTex,
                useBackTex = false,
                frontUvRect = if (isOpeningBook && coverOpenT > 0.005f) LEFT_HALF_UV else FULL_UV,
                backUvRect = FULL_UV,
                materialType = 0,
                gutterStrength = bookOpenInnerCoverGutter,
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

            // 6. Zero-Jitter 3D Cover Sliders Badge pinned directly to the focused FrontCover transform (hidden while dragging, fades in smoothly on settle)
            val baseBadgeAlpha = bookAlpha * Math3D.smoothStep(0.48f, 0.92f, slot.focusAmount) * (1f - Math3D.smoothStep(0.0f, 0.10f, openP))
            val badgeAlpha = when {
                activeDraggingJournalId != null -> 0f
                isDraggedBook -> baseBadgeAlpha * (1f - dragLift).coerceIn(0f, 1f)
                else -> baseBadgeAlpha
            }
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
            if (bookAlpha < 0.99f) GLES30.glDepthMask(true)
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
    private fun drawUnifiedMorphingPages(snap: Unified3DSceneController.RenderSnapshot) {
        val openP = snap.openP
        val gridFan = snap.gridFan
        val pages = snap.pages
        if (pages.isEmpty()) return

        val fm = controller.computeFanSpreadMetrics()
        val selectedIds = snap.selectedPageIds
        val (visW, visH) = controller.visibleWorldSizeAtZ0()
        val (fullVisW, fullVisH) = controller.visibleWorldSizeAtZ(0.48f)
        val zoomId = snap.zoomingPageId
        val dragId = snap.draggingPageId ?: snap.settlingDragPageId
        val dragStackIds = when {
            snap.draggingPageIds.isNotEmpty() -> snap.draggingPageIds
            snap.settlingDragPageIds.isNotEmpty() -> snap.settlingDragPageIds
            dragId != null -> listOf(dragId)
            else -> emptyList()
        }
        val dragStackRankById = HashMap<String, Int>(dragStackIds.size).apply {
            var nextRank = 1
            if (dragId != null && dragId in dragStackIds) {
                put(dragId, 0)
            }
            for (id in dragStackIds) {
                if (!containsKey(id)) {
                    put(id, nextRank++)
                }
            }
        }
        val dragLift = snap.dragLift
        val zoomP = snap.canvasZoom
        val hasValidZoomTarget = hasActiveZoomTargetInPages(pages, zoomId, zoomP)
        val effectiveZoomP = if (hasValidZoomTarget) zoomP else 0f
        val zoomEase = Math3D.easeOutCubic(effectiveZoomP)
        val focusIdx = snap.fanPage.roundToInt().coerceIn(0, pages.lastIndex)

        val isLandscape = controller.isLandscapeViewport()
        // Smooth opened-book anchor aligned with Stage 2 cover opening — when opening directly into Grid,
        // cards emerge cleanly at single-book width (never flashing a 1-frame 2x-wide static spread!).
        val journals = snap.journals
        val openingBookIdx = journals.indexOfFirst { it.id == snap.activeJournalId }
            .takeIf { it >= 0 } ?: snap.shelfScroll.roundToInt().coerceIn(0, (journals.size - 1).coerceAtLeast(0))
        val bookSlot = controller.computeShelfSlot(openingBookIdx)
        val bookW = bookSlot.width * bookSlot.scale * 1.055f
        val bookH = bookSlot.height * bookSlot.scale * 1.055f
        val bookOriginX = computeMorphDealBookOriginX(bookSlot)
        val bookOriginY = bookSlot.bottomY + bookH * 0.5f + 0.06f
        val bookOriginZ = bookSlot.z + 0.32f + bookSlot.depth * bookSlot.scale * 0.48f
        val bookOriginW = Math3D.lerp(bookW * 1.94f, bookW * 1.08f, gridFan)
        val bookOriginH = bookH * 0.96f

        val dealMaster = ((openP - 0.44f) / 0.56f).coerceIn(0f, 1f)
        val isSettledGrid = isSettledGridRenderMode(openP, gridFan)
        val fanLayout = resolveMorphFanLayout(controller, snap, isSettledGrid)
        val fanCenterX = fanLayout?.fanCenterX ?: 0f

        val items = reusableMorphItems
        items.clear()
        var morphUvRectCursor = 0

        forEachMorphCandidateIndex(
            controller = controller,
            snap = snap,
            isSettledGrid = isSettledGrid,
            dragStackRankById = dragStackRankById,
            zoomId = zoomId
        ) { i ->
            val page = pages[i]
            val gridSlot = controller.computeGridCardSlot(i)
            val dragStackRank = dragStackRankById[page.id] ?: -1
            val isDragCard = dragStackRank >= 0
            val deltaFromFocus = i - focusIdx
            val isFanWindowCard = deltaFromFocus in -6..6
            val isZoomCard = page.id == zoomId

            // Frustum cull far offscreen grid cards in settled Grid or non-fan-window cards during Grid<->Fan transitions
            if (!isDragCard && !isZoomCard) {
                if (isSettledGrid && abs(gridSlot.cy) > visH * 0.85f) return@forEachMorphCandidateIndex
                if (!isSettledGrid && !isFanWindowCard && openP >= 0.98f && abs(gridSlot.cy) > visH * 0.85f) {
                    return@forEachMorphCandidateIndex
                }
            }

            // Apply smooth spring glide offsets captured atomically in RenderSnapshot (zero per-card lock contention!)
            val reorderOx = if (!isDragCard) (snap.gridReorderOffsetX[page.id] ?: 0f) else 0f
            val reorderOy = if (!isDragCard) (snap.gridReorderOffsetY[page.id] ?: 0f) else 0f
            val slotCx = gridSlot.cx + reorderOx
            val slotCy = gridSlot.cy + reorderOy

            // --- A. Compute exact 3D Moving-Spine Accordion Fan target pose for spread `i` (skipped in settled Grid!) ---
            val fanTargetX: Float
            val fanTargetY: Float
            val fanTargetZ: Float
            val fanTargetW: Float
            val fanTargetH: Float
            val fanTargetRotY: Float
            val fanTargetAlpha: Float
            val fanUvRect: FloatArray
            val fanLeftRound: Float

            if (fanLayout == null) {
                fanTargetX = slotCx
                fanTargetY = slotCy
                fanTargetZ = gridSlot.cz
                fanTargetW = gridSlot.w
                fanTargetH = gridSlot.h
                fanTargetRotY = 0f
                fanTargetAlpha = 1f
                fanUvRect = FULL_UV
                fanLeftRound = 1.0f
            } else {
                val spreadPose = fanLayout.spreadAt(i)
                val leftPanel = spreadPose?.leftPanel
                val rightPanel = spreadPose?.rightPanel
                fanTargetY = fm.centerY
                when {
                    deltaFromFocus == 0 && leftPanel != null && rightPanel != null -> {
                        fanTargetX = (leftPanel.tipX + rightPanel.tipX) * 0.5f
                        fanTargetZ = (leftPanel.centerZ + rightPanel.centerZ) * 0.5f
                        fanTargetW = (rightPanel.tipX - leftPanel.tipX).coerceAtLeast(fm.leafW)
                        fanTargetH = fm.spreadH
                        fanTargetRotY = 0f
                        fanTargetAlpha = 1f
                        fanUvRect = FULL_UV
                        fanLeftRound = 1.0f
                    }
                    deltaFromFocus in -6..-1 && leftPanel != null -> {
                        fanTargetX = leftPanel.centerX
                        fanTargetZ = leftPanel.centerZ
                        fanTargetW = fm.leafW * leftPanel.scale
                        fanTargetH = fm.spreadH * leftPanel.scale
                        fanTargetRotY = leftPanel.rotYDeg
                        fanTargetAlpha = 1f
                        fanUvRect = LEFT_HALF_UV
                        fanLeftRound = 2.0f
                    }
                    deltaFromFocus in 1..6 && rightPanel != null -> {
                        fanTargetX = rightPanel.centerX
                        fanTargetZ = rightPanel.centerZ
                        fanTargetW = fm.leafW * rightPanel.scale
                        fanTargetH = fm.spreadH * rightPanel.scale
                        fanTargetRotY = rightPanel.rotYDeg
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
            }

            // --- B. Curved 3D Quadratic Bezier Morph: Grid <-> Accordion Spread (strict unique Z layers, zero diagonal clipping!) ---
            // Power-curve stagger guarantees ALL cards converge smoothly together at gridFan = 0f and gridFan = 1f
            // (eliminating the dead-pause tail where outer wings froze early while waiting for gridFan <= 0.008f!).
            val distAbs = abs(deltaFromFocus).coerceAtMost(6)
            val baseGfEase = Math3D.easeInOutCubic(gridFan)
            val gfEase = Math.pow(baseGfEase.toDouble(), 1.0 + distAbs * 0.075).toFloat()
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

            val dealSideDir = if (targetX >= bookOriginX) 1f else -1f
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

            // --- C2. Active 3D Lifted Drag-and-Drop Card or Multi-Page Physical Stack in Grid ---
            if (isDragCard) {
                val clampedRank = dragStackRank.coerceAtMost(4)
                val stackOffsetX = (if (clampedRank % 2 == 1) 1f else -1f) * clampedRank * 0.028f * dragLift
                val stackOffsetY = -clampedRank * 0.020f * dragLift
                val stackOffsetZ = -clampedRank * 0.018f * dragLift
                val stackRollDeg = if (clampedRank == 0) 0f else (if (clampedRank % 2 == 1) -3.2f else 2.8f) * clampedRank * dragLift
                cx = Math3D.lerp(cx, snap.dragCardWorldX + stackOffsetX, dragLift)
                cy = Math3D.lerp(cy, snap.dragCardWorldY + stackOffsetY, dragLift)
                cz = Math3D.lerp(cz, 0.36f + stackOffsetZ, dragLift)
                val liftScale = (1f + 0.075f * dragLift) * (1f - clampedRank * 0.018f * dragLift)
                cw *= liftScale
                ch *= liftScale
                rotYDeg += (snap.dragCardVelX * 2.1f).coerceIn(-14f, 14f) * dragLift
                rotXDeg += (-snap.dragCardVelY * 2.1f).coerceIn(-14f, 14f) * dragLift
                rotZDeg += stackRollDeg
            }

            val isZoomTarget = hasValidZoomTarget && zoomId == page.id
            // Smoothly fade Card 0 in over the opening page block before the book shell fades out -> ZERO flash!
            val dealAlpha = if (i == 0) {
                Math3D.smoothStep(0.0f, 0.18f, dealMaster)
            } else {
                Math3D.smoothStep(0.0f, 0.24f, rawDeal)
            }
            var finalAlpha = (targetAlpha * dealAlpha).coerceIn(0f, 1f)

            // --- D. Exact 1:1 Edge-to-Edge Canvas Entry/Exit Zoom (per-frame aspect-preserving UV, ZERO end-of-zoom stretch!) ---
            var zoomUvRect: FloatArray? = null
            var zoomResolvedTexId: Int? = null
            var zoomOverlayTexId: Int? = null
            var zoomOverlayUvRect: FloatArray? = null
            var zoomOverlayAlpha = 0f
            if (isZoomTarget) {
                cx = Math3D.quadBezier(cx, cx * 0.35f, 0f, zoomEase)
                cy = Math3D.quadBezier(cy, cy * 0.35f + 0.08f, 0f, zoomEase)
                cz = Math3D.quadBezier(cz, cz + 0.24f, 0.48f, zoomEase)
                cw = Math3D.lerp(cw, fullVisW, zoomEase)
                ch = Math3D.lerp(ch, fullVisH, zoomEase)
                rotYDeg *= (1f - zoomEase)
                rotXDeg *= (1f - zoomEase)
                rotZDeg *= (1f - zoomEase)

                val vpBlend = computeZoomTextureBlend(zoomEase)
                val resolved43 = lodTextures.getPageTextureWithAspect(page, requestHighRes = true, matchViewportAspect = false)
                val resolvedVp = if (vpBlend > 0.01f) {
                    lodTextures.getPageTextureWithAspect(page, requestHighRes = true, matchViewportAspect = true)
                } else null

                if (vpBlend >= 0.99f && resolvedVp != null) {
                    zoomResolvedTexId = resolvedVp.texId
                    zoomUvRect = computeAspectPreservingUvForPanel(cw, ch, resolvedVp.aspectRatio)
                } else {
                    zoomResolvedTexId = resolved43.texId
                    zoomUvRect = computeAspectPreservingUvForPanel(cw, ch, resolved43.aspectRatio)
                    if (vpBlend > 0.01f && resolvedVp != null && resolvedVp.texId != resolved43.texId) {
                        zoomOverlayTexId = resolvedVp.texId
                        zoomOverlayUvRect = computeAspectPreservingUvForPanel(cw, ch, resolvedVp.aspectRatio)
                        zoomOverlayAlpha = vpBlend
                    }
                }
            } else if (hasValidZoomTarget) {
                cz -= 0.18f * zoomEase
                finalAlpha *= computeMorphNonTargetZoomAlphaScale(hasValidZoomTarget = true, canvasZoom = effectiveZoomP)
            }

            if (finalAlpha <= 0.01f) return@forEachMorphCandidateIndex
            if (!isSettledGrid && !isDragCard && !isZoomTarget && !isFanWindowCard &&
                isMorphCardOutsideViewport(cx, cy, cw, ch, visW, visH)
            ) {
                return@forEachMorphCandidateIndex
            }

            val withinHighResBand = abs(gridSlot.cy) < visH * 0.45f
            val uvRect = zoomUvRect ?: if (gfEase < 0.35f && fanUvRect !== FULL_UV) {
                val uBlend = Math3D.smoothStep(0.0f, 0.35f, gfEase)
                obtainMorphUvRect(
                    cursor = morphUvRectCursor++,
                    u0 = Math3D.lerp(fanUvRect[0], 0f, uBlend),
                    v0 = 0f,
                    u1 = Math3D.lerp(fanUvRect[2], 1f, uBlend),
                    v1 = 1f
                )
            } else FULL_UV
            val cardLeftRound = Math3D.lerp(fanLeftRound, 1.0f, Math3D.smoothStep(0.05f, 0.45f, gfEase))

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
                    dragStackRank = dragStackRank,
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
                    withinHighResBand = withinHighResBand,
                    gridAbsCenterY = abs(gridSlot.cy),
                    resolvedTexId = zoomResolvedTexId,
                    overlayTexId = zoomOverlayTexId,
                    overlayUvRect = zoomOverlayUvRect,
                    overlayAlpha = zoomOverlayAlpha,
                    sortKey = orderKey
                )
            )
        }

        // Strict back-to-front painter's sort: dragged stack (trailing layers behind lead card) & zoomed card ALWAYS draw last on top!
        items.sortWith { a, b ->
            val aDrag = if (a.isDragCard) 1 else 0
            val bDrag = if (b.isDragCard) 1 else 0
            if (aDrag != bDrag) return@sortWith aDrag - bDrag
            if (a.isDragCard && b.isDragCard) return@sortWith b.dragStackRank - a.dragStackRank

            val aZoom = if (a.isZoomTarget) 1 else 0
            val bZoom = if (b.isZoomTarget) 1 else 0
            if (aZoom != bZoom) return@sortWith aZoom - bZoom

            val cmp = a.sortKey.compareTo(b.sortKey)
            if (cmp != 0) cmp else (b.index - a.index)
        }

        // Align L1 pool capacity with visible grid working set (capped at MAX_L1_CAPACITY_CAP) and enforce a hard
        // per-frame cap so requestHighRes cards never exceed currentMaxL1Capacity (eliminates idle LRU thrashing).
        val highResCandidates = reusableHighResCandidates
        highResCandidates.clear()
        for (idx in 0 until items.size) {
            val item = items[idx]
            highResCandidates.add(
                GridHighResCandidate(
                    index = item.index,
                    isPriority = item.isZoomTarget || item.isDragCard || item.deltaFromFocus == 0,
                    absCenterY = item.gridAbsCenterY,
                    withinHighResBand = item.withinHighResBand
                )
            )
        }
        val desiredHighResCount = highResCandidates.count { it.isPriority || it.withinHighResBand }
        val allowedHighResCap = lodTextures.updateL1CapacityForWorkingSet(desiredHighResCount)
        val highResCardIndices = selectHighResCardIndices(highResCandidates, allowedHighResCap)

        // Render flat SDF-antialiased morphing cards in strict painter's order with depth test disabled:
        // guarantees 100% ZERO Z-fighting and ZERO card-through-card clipping during Shelf<->Grid & Grid<->Book transitions!
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        try {
            for (item in items) {
                val tex = item.resolvedTexId ?: lodTextures.getPageTexture(
                    item.page,
                    requestHighRes = item.index in highResCardIndices,
                    matchViewportAspect = false
                )

                if (zoomP < 0.85f) {
                    val wingShadowFade = if (item.deltaFromFocus == 0) 1f else Math3D.smoothStep(0.08f, 0.45f, item.gfEase)
                    val cardShadowOffsetY = if (item.isDragCard) (-0.045f - 0.115f * dragLift) else -0.045f
                    val cardShadowZ = if (item.isDragCard) (item.cz - 0.22f * dragLift - 0.04f) else (item.cz - 0.04f)
                    val cardShadowSoft = if (item.isDragCard) (0.19f + 0.11f * dragLift) else 0.19f
                    val cardShadowAlpha = (if (item.isDragCard) Math3D.lerp(0.28f, 0.38f, dragLift) else 0.28f) * item.finalAlpha * (1f - zoomP) * wingShadowFade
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

                val cornerR = Math3D.lerp(UNIFIED_CARD_CORNER_RADIUS_Y, 0.0f, if (item.isZoomTarget) zoomEase else 0f)
                val cornerAspect = (item.cw / item.ch.coerceAtLeast(0.01f)).coerceIn(0.25f, 4.0f)
                val rawGutterAO = if (item.deltaFromFocus == 0) (1f - item.gfEase) * 0.18f else 0f
                val gutterAO = computeCanvasTransitionGutterStrength(snap.mode, zoomP, rawGutterAO)
                val morphWingShadow = if (item.deltaFromFocus != 0 && openP >= 0.96f && item.gfEase < 0.35f) {
                    Math3D.smoothStep(0.35f, 1.0f, abs(item.deltaFromFocus).toFloat()) * 0.80f * (1f - item.gfEase / 0.35f)
                } else 0f

                // Seamless Grid -> Fan endpoint: as gfEase approaches 0, render the active spread as its
                // exact two V-folded halves (leftThickCard + rightThickCard) with matching world-space circular corners!
                if (item.deltaFromFocus == 0 && !item.isZoomTarget && !item.isDragCard && openP >= 0.98f && item.gfEase < 0.25f) {
                    val vBlend = 1f - (item.gfEase / 0.25f).coerceIn(0f, 1f)
                    val vDeg = Unified3DSceneController.FAN_ACTIVE_HALF_V_DEG * vBlend
                    val halfW = item.cw * 0.5f / kotlin.math.cos(Math.toRadians(vDeg.toDouble())).toFloat().coerceAtLeast(0.5f)
                    val spineZ = item.cz - halfW * sin(Math.toRadians(vDeg.toDouble())).toFloat() * 0.5f
                    val cardDepth = 0.014f * vBlend.coerceAtLeast(0.05f)

                    // Left half
                    Matrix.setIdentityM(modelMatrix, 0)
                    Matrix.translateM(modelMatrix, 0, item.cx, item.cy, spineZ)
                    if (abs(vDeg) > 0.01f) Matrix.rotateM(modelMatrix, 0, vDeg, 0f, 1f, 0f)
                    Matrix.scaleM(modelMatrix, 0, halfW, item.ch, cardDepth)
                    drawStudioMesh(
                        meshDraw = { leftThickCard.drawFrontFace() },
                        frontTex = tex, backTex = tex, useBackTex = false,
                        frontUvRect = LEFT_HALF_UV, backUvRect = LEFT_HALF_UV,
                        materialType = 0, gutterStrength = gutterAO,
                        cornerRadius = 0f, leftRound = 2.0f, selectedBorder = 0f, alpha = item.finalAlpha
                    )
                    // Right half
                    Matrix.setIdentityM(modelMatrix, 0)
                    Matrix.translateM(modelMatrix, 0, item.cx, item.cy, spineZ)
                    if (abs(vDeg) > 0.01f) Matrix.rotateM(modelMatrix, 0, -vDeg, 0f, 1f, 0f)
                    Matrix.scaleM(modelMatrix, 0, halfW, item.ch, cardDepth)
                    drawStudioMesh(
                        meshDraw = { rightThickCard.drawFrontFace() },
                        frontTex = tex, backTex = tex, useBackTex = false,
                        frontUvRect = RIGHT_HALF_UV, backUvRect = RIGHT_HALF_UV,
                        materialType = 0, gutterStrength = gutterAO,
                        cornerRadius = 0f, leftRound = 0.0f, selectedBorder = 0f, alpha = item.finalAlpha
                    )
                } else {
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
                        alpha = item.finalAlpha,
                        wingShadow = morphWingShadow,
                        cornerAspect = cornerAspect
                    )
                    val overlayTex = item.overlayTexId
                    val overlayUv = item.overlayUvRect
                    if (overlayTex != null && overlayUv != null && item.overlayAlpha > 0.01f) {
                        drawStudioMesh(
                            meshDraw = { centeredQuad.draw() },
                            frontTex = overlayTex,
                            backTex = overlayTex,
                            useBackTex = false,
                            frontUvRect = overlayUv,
                            backUvRect = overlayUv,
                            materialType = 0,
                            gutterStrength = gutterAO,
                            cornerRadius = cornerR,
                            leftRound = item.cardLeftRound,
                            selectedBorder = 0f,
                            alpha = item.finalAlpha * item.overlayAlpha,
                            wingShadow = morphWingShadow,
                            cornerAspect = cornerAspect
                        )
                    }

                    // 3D Grid Multi-Select Top-Right Circular Badge (unselected ring / selected green checkmark)
                    if (snap.isMultiSelectMode && gridFan > 0.5f && zoomP < 0.05f) {
                        val isSelected = item.page.id in selectedIds
                        val badgeTex = if (isSelected) lodTextures.selectCheckedBadgeTex else lodTextures.selectRingBadgeTex
                        val badgeFade = Math3D.smoothStep(0.50f, 0.85f, gridFan) * (1f - Math3D.smoothStep(0.0f, 0.05f, zoomP))
                        val badgeAlpha = item.finalAlpha * badgeFade
                        if (badgeTex != 0 && badgeAlpha > 0.02f) {
                            val badgeSize = min(item.cw, item.ch) * 0.19f
                            val inset = badgeSize * 0.78f
                            Matrix.setIdentityM(modelMatrix, 0)
                            Matrix.translateM(modelMatrix, 0, item.cx, item.cy, item.cz)
                            if (abs(item.rotYDeg) > 0.05f) Matrix.rotateM(modelMatrix, 0, item.rotYDeg, 0f, 1f, 0f)
                            if (abs(item.rotXDeg) > 0.05f) Matrix.rotateM(modelMatrix, 0, item.rotXDeg, 1f, 0f, 0f)
                            if (abs(item.rotZDeg) > 0.05f) Matrix.rotateM(modelMatrix, 0, item.rotZDeg, 0f, 0f, 1f)
                            Matrix.translateM(modelMatrix, 0, item.cw * 0.5f - inset, item.ch * 0.5f - inset, 0.004f)
                            Matrix.scaleM(modelMatrix, 0, badgeSize, badgeSize, 1f)

                            GLES30.glDisable(GLES30.GL_CULL_FACE)
                            drawStudioMesh(
                                meshDraw = { centeredQuad.draw() },
                                frontTex = badgeTex,
                                backTex = badgeTex,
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
                        }
                    }
                }
            }
        } finally {
            GLES30.glEnable(GLES30.GL_DEPTH_TEST)
            items.clear()
            highResCandidates.clear()
        }
    }

    /**
     * Renders the lifted 3D single page or multi-page physical stack floating smoothly above the 3D Shelf
     * during cross-journal drag-and-drop.
     */
    private fun drawFloatingCrossJournalStack(snap: Unified3DSceneController.RenderSnapshot) {
        val stackPages = snap.dragStackPages
        if (stackPages.isEmpty()) return
        val leadId = snap.draggingPageId ?: stackPages.first().id
        val orderedTopFirst = buildList(stackPages.size) {
            stackPages.firstOrNull { it.id == leadId }?.let { add(it) }
            stackPages.forEach { page ->
                if (page.id != leadId) add(page)
            }
        }
        val visibleLayers = orderedTopFirst.take(5)
        val gridSlot0 = controller.computeGridCardSlot(0)
        val baseW = (gridSlot0.w * 0.78f).coerceIn(0.45f, 1.05f)
        val baseH = (gridSlot0.h * 0.78f).coerceIn(0.36f, 0.90f)
        val dragLift = snap.dragLift.coerceIn(0f, 1f)
        val baseZ = Unified3DSceneController.SHELF_FOCUSED_Z + 0.44f

        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        try {
            // Draw back-to-front so lead card (rank 0) always renders cleanly on top of the stack
            for (rank in visibleLayers.lastIndex downTo 0) {
                val page = visibleLayers[rank]
                val tex = lodTextures.getPageTexture(page, requestHighRes = rank == 0, matchViewportAspect = false)
                val offsetX = (if (rank % 2 == 1) 1f else -1f) * rank * 0.032f
                val offsetY = -rank * 0.022f
                val cz = baseZ - rank * 0.018f
                val scale = (1f - rank * 0.022f) * (0.94f + 0.06f * dragLift)
                val cw = baseW * scale
                val ch = baseH * scale
                val cx = snap.dragCardWorldX + offsetX
                val cy = snap.dragCardWorldY + offsetY
                val rotYDeg = (snap.dragCardVelX * 2.0f).coerceIn(-14f, 14f) * dragLift
                val rotXDeg = (-snap.dragCardVelY * 2.0f).coerceIn(-14f, 14f) * dragLift
                val rotZDeg = if (rank == 0) 0f else (if (rank % 2 == 1) -3.5f else 3.0f) * rank

                if (rank == visibleLayers.lastIndex) {
                    drawSoftShadow(
                        cx = cx,
                        cy = cy - 0.14f,
                        cz = cz - 0.16f,
                        w = cw * 1.04f,
                        h = ch * 1.04f,
                        alpha = 0.38f * dragLift,
                        softness = 0.28f,
                        rotXDeg = rotXDeg * 0.5f,
                        rotYDeg = rotYDeg * 0.5f
                    )
                }

                Matrix.setIdentityM(modelMatrix, 0)
                Matrix.translateM(modelMatrix, 0, cx, cy, cz)
                if (abs(rotYDeg) > 0.05f) Matrix.rotateM(modelMatrix, 0, rotYDeg, 0f, 1f, 0f)
                if (abs(rotXDeg) > 0.05f) Matrix.rotateM(modelMatrix, 0, rotXDeg, 1f, 0f, 0f)
                if (abs(rotZDeg) > 0.05f) Matrix.rotateM(modelMatrix, 0, rotZDeg, 0f, 0f, 1f)
                Matrix.scaleM(modelMatrix, 0, cw, ch, 1f)

                drawStudioMesh(
                    meshDraw = { centeredQuad.draw() },
                    frontTex = tex,
                    backTex = tex,
                    useBackTex = false,
                    frontUvRect = FULL_UV,
                    backUvRect = FULL_UV,
                    materialType = 0,
                    gutterStrength = 0f,
                    cornerRadius = UNIFIED_CARD_CORNER_RADIUS_Y,
                    leftRound = 1.0f,
                    selectedBorder = if (rank == 0 && snap.crossJournalHoveredJournalId != null) 1f else 0f,
                    alpha = dragLift,
                    wingShadow = 0f,
                    cornerAspect = (cw / ch.coerceAtLeast(0.01f)).coerceIn(0.25f, 4.0f)
                )
            }
        } finally {
            GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        }
    }

    /**
     * Renders original iOS Paper's True 3D Moving-Spine Concertina / Z-Fold Accordion Book:
     * - Each spread `i` owns its own moving valley crease `V[i] = (spineX, spineZ)` and rigid
     *   `leftPanel` (`leftThickCard` + `LEFT_HALF_UV`) + `rightPanel` (`rightThickCard` + `RIGHT_HALF_UV`).
     * - During a turn (`baseIdx -> nextIdx`, `frac: 0 -> 1`), `V[baseIdx]` glides left & back while
     *   `V[nextIdx]` glides left & forward, and `R[baseIdx]` + `L[nextIdx]` meet watertight at the
     *   protruding mountain ridge `M` — eliminating the fixed-spine "traditional hardcover book" feel.
     * - Back-face culling + depth buffer cleanly cull folded-back wing panels with zero Z-fighting.
     * - Exact edge-to-edge Canvas entry zoom morphing cleanly to full screen with zero overshoot!
     */
    private fun drawSteppedFanBook(
        snap: Unified3DSceneController.RenderSnapshot,
        alpha: Float,
        unfoldProgress: Float = 1f,
        wingAlphaScale: Float = 1f,
        drawDeskShadow: Boolean = true
    ) {
        val pages = snap.pages
        if (!canRenderSteppedFanPages(pages, snap.activeJournalId) || alpha <= 0.01f) return

        val maxPage = (pages.size - 1).coerceAtLeast(0).toFloat()
        val fanPos = snap.fanPage.coerceIn(
            -Unified3DSceneController.FAN_BOUNDARY_MAX_OVERSCROLL,
            maxPage + Unified3DSceneController.FAN_BOUNDARY_MAX_OVERSCROLL
        )
        val layout = controller.computeVisibleSteppedFanLayout(
            fanPos = fanPos,
            unfoldProgress = unfoldProgress,
            pageCount = pages.size
        )
        if (layout.spreads.isEmpty()) return

        val baseIdx = layout.baseIdx
        val nextIdx = layout.nextIdx
        val frac = layout.frac
        val activeIdx = if (frac >= 0.5f) nextIdx else baseIdx
        val zoomTargetIdx = resolveSteppedFanZoomTargetIndex(
            pages = pages,
            activeIdx = activeIdx,
            zoomingPageId = snap.zoomingPageId,
            canvasZoom = snap.canvasZoom
        )
        val zoomTargetSpread = if (zoomTargetIdx >= 0) layout.spreadAt(zoomTargetIdx) else null
        val zoomTargetPage = if (zoomTargetIdx >= 0) pages.getOrNull(zoomTargetIdx) else null
        val hasValidZoomTarget = zoomTargetSpread != null && zoomTargetPage != null
        val zoomP = if (hasValidZoomTarget) snap.canvasZoom else 0f
        val zoomEase = Math3D.easeOutCubic(zoomP)
        val bgFade = (1f - Math3D.smoothStep(0f, 0.58f, zoomP)).coerceIn(0f, 1f)
        val (fullVisW, fullVisH) = controller.visibleWorldSizeAtZ(0.48f)

        val leafW = layout.leafW
        val leafH = layout.leafH
        val cy = layout.centerY
        val cardDepth = 0.014f

        // 1. Dynamic Soft Studio Desk & Turning-Ridge Cast Contact Shadows beneath the concertina silhouette
        val mountainRidgeLift = ((layout.mountainRidgeZ - layout.deskZ) / leafW.coerceAtLeast(0.01f)).coerceIn(0f, 1.2f)
        val castShadowParams = computeAccordionCastShadowParams(
            activeInteriorAngleDeg = layout.activeInteriorAngleDeg,
            frac = frac,
            unfoldProgress = unfoldProgress,
            mountainRidgeLift = mountainRidgeLift,
            zoomP = zoomP
        )
        if (drawDeskShadow && bgFade > 0.01f) {
            val shadowCenterX = (layout.bookMinX + layout.bookMaxX) * 0.5f
            val shadowW = ((layout.bookMaxX - layout.bookMinX) * 1.04f).coerceAtLeast(leafW * 2.08f)
            drawSoftShadow(
                cx = shadowCenterX + castShadowParams.deskShadowOffsetX,
                cy = cy + castShadowParams.deskShadowOffsetY,
                cz = layout.deskZ - 0.18f,
                w = shadowW,
                h = leafH * 0.99f,
                alpha = castShadowParams.deskShadowAlpha * alpha,
                softness = castShadowParams.deskShadowSoftness
            )
            // Dynamic cast contact shadow projected beneath the rising turning mountain ridge / unfolding fold
            val ridgeAlpha = castShadowParams.ridgeCastShadowAlpha * alpha
            if (ridgeAlpha > 0.008f) {
                drawSoftShadow(
                    cx = layout.mountainRidgeX + castShadowParams.ridgeCastShadowOffsetX,
                    cy = cy - 0.045f,
                    cz = layout.deskZ - 0.11f,
                    w = leafW * castShadowParams.ridgeCastShadowWidthFactor,
                    h = leafH * 0.96f,
                    alpha = ridgeAlpha,
                    softness = castShadowParams.ridgeCastShadowSoftness
                )
            }
        }

        // Enable back-face culling + depth buffer so folded-back panels & protruding mountain ridge compose cleanly
        GLES30.glEnable(GLES30.GL_CULL_FACE)
        GLES30.glCullFace(GLES30.GL_BACK)

        fun drawAccordionPanel(panel: Unified3DSceneController.AccordionPanelPose, panelAlphaScale: Float = 1f) {
            if (!panel.visible || panelAlphaScale <= 0.01f) return
            val s = panel.stackDepth
            val edgeFade = if (s > 5.8f) (1f - (s - 5.8f) / 1.0f).coerceIn(0f, 1f) else 1f
            val finalA = alpha * edgeFade * panelAlphaScale
            if (finalA <= 0.01f) return

            val page = pages.getOrNull(panel.spreadIndex) ?: return
            val highRes = !snap.isFastFlippingFan && (s < 2.5f || panel.isTurningPanel)
            val pageTex = lodTextures.getPageTexture(
                page = page,
                requestHighRes = highRes,
                preferCachedHighRes = true
            )
            val mesh = if (panel.isRightPanel) rightThickCard else leftThickCard
            val uvRect = if (panel.isRightPanel) RIGHT_HALF_UV else LEFT_HALF_UV
            val leftRoundMode = if (panel.isRightPanel) 0.0f else 2.0f

            val stackShade = (1f - s * 0.022f).coerceIn(0.83f, 1f)
            // Compute normalized horizontal spacing to the overlapping front neighbor in the concertina stack
            val frontNeighborIdx = if (panel.wingSide < 0) panel.spreadIndex + 1 else panel.spreadIndex - 1
            val frontNeighborSpread = layout.spreadAt(frontNeighborIdx)
            val frontNeighborPanel = frontNeighborSpread?.let {
                if (panel.isRightPanel) it.rightPanel else it.leftPanel
            }
            val adjacentSpacingNorm = if (frontNeighborPanel != null) {
                (abs(panel.tipX - frontNeighborPanel.tipX) / (leafW * 0.28f).coerceAtLeast(0.01f)).coerceIn(0f, 1f)
            } else {
                0.5f
            }
            // Dynamic inter-card contact shadow driven by stack depth, fold angle, adjacent spacing, and unfold progress
            val wingShadowStrength = computeAccordionWingContactShadow(
                stackDepth = s,
                elevationDeg = panel.elevationDeg,
                adjacentSpacingNorm = adjacentSpacingNorm,
                unfoldProgress = unfoldProgress,
                isTurningPanel = panel.isTurningPanel,
                zoomP = zoomP
            )
            // Subtle, airy valley crease AO along each spread's moving spine, deepening smoothly during a fold
            // with strictly C0/C1 continuity across the turning-panel handoff (zero settling brightness flash)
            val rawGutterAo = computeAccordionPanelGutterAo(
                elevationDeg = panel.elevationDeg,
                stackDepth = s,
                isTurningPanel = panel.isTurningPanel
            )
            val gutterAo = computeCanvasTransitionGutterStrength(snap.mode, zoomP, rawGutterAo)

            Matrix.setIdentityM(modelMatrix, 0)
            Matrix.translateM(modelMatrix, 0, panel.hingeX, cy, panel.hingeZ)
            if (abs(panel.rotYDeg) > 0.01f) {
                Matrix.rotateM(modelMatrix, 0, panel.rotYDeg, 0f, 1f, 0f)
            }
            Matrix.scaleM(modelMatrix, 0, leafW * panel.scale, leafH * panel.scale, cardDepth)

            if (finalA < 0.99f) GLES30.glDepthMask(false)

            // 1. Front page artwork face (back-face culled automatically when folded past 90°!)
            drawStudioMesh(
                meshDraw = { mesh.drawFrontFace() },
                frontTex = pageTex,
                backTex = pageTex,
                useBackTex = false,
                frontUvRect = uvRect,
                backUvRect = uvRect,
                materialType = 0,
                gutterStrength = gutterAo,
                cornerRadius = 0f,
                leftRound = leftRoundMode,
                selectedBorder = 0f,
                alpha = finalA,
                tintR = stackShade, tintG = stackShade, tintB = stackShade,
                wingShadow = wingShadowStrength
            )

            // 2. Crisp 3D rounded cardstock outer rim (drawn once at the shared mountain ridge to avoid Z-fighting)
            if (panel.drawSideRim) {
                val rimBright = (0.99f - s * 0.015f).coerceIn(0.86f, 0.99f)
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
                    tintR = rimBright, tintG = rimBright * 0.995f, tintB = rimBright * 0.980f
                )
            }

            if (finalA < 0.99f) GLES30.glDepthMask(true)
        }

        // Draw outer stepped wing spreads back-to-front first (kept visible with bgFade during Canvas exit zoom
        // so wings glide in smoothly behind the shrinking page — ZERO end-of-zoom pop!).
        val minVis = (baseIdx - 7).coerceAtLeast(layout.windowStartIdx)
        val maxVis = (nextIdx + 7).coerceAtMost(layout.windowEndIdx)

        val effectiveWingFade = bgFade * wingAlphaScale
        if (effectiveWingFade > 0.01f) {
            for (i in minVis until baseIdx) {
                layout.spreadAt(i)?.let { drawAccordionPanel(it.leftPanel, panelAlphaScale = effectiveWingFade) }
            }
            for (i in maxVis downTo (nextIdx + 1)) {
                layout.spreadAt(i)?.let { drawAccordionPanel(it.rightPanel, panelAlphaScale = effectiveWingFade) }
            }
        }

        // 2. Seamless Edge-to-Edge Canvas Entry/Exit Zoom (per-frame aspect-preserving UV + 4:3 <-> viewport blend, ZERO stretch/pop!)
        if (hasValidZoomTarget) {
            val activeSpread = zoomTargetSpread!!
            val activePage = zoomTargetPage!!
            // Draw adjacent half-wing if activeIdx != baseIdx/nextIdx during zoom
            if (effectiveWingFade > 0.01f && nextIdx != baseIdx) {
                if (activeIdx == baseIdx) {
                    layout.spreadAt(nextIdx)?.let { drawAccordionPanel(it.rightPanel, panelAlphaScale = effectiveWingFade) }
                } else {
                    layout.spreadAt(baseIdx)?.let { drawAccordionPanel(it.leftPanel, panelAlphaScale = effectiveWingFade) }
                }
            }
            val targetHalfW = fullVisW * 0.5f
            val targetH = fullVisH

            val hingeX = Math3D.lerp(activeSpread.spineX, 0f, zoomEase)
            val hingeY = Math3D.lerp(cy, 0f, zoomEase)
            val hingeZ = Math3D.lerp(activeSpread.spineZ, 0.48f, zoomEase)
            val curHalfW = Math3D.lerp(leafW, targetHalfW, zoomEase)
            val curH = Math3D.lerp(leafH, targetH, zoomEase)
            val curSpreadW = curHalfW * 2f
            val leftElev = Math3D.lerp(activeSpread.leftPanel.elevationDeg, 0f, zoomEase)
            val rightElev = Math3D.lerp(activeSpread.rightPanel.elevationDeg, 0f, zoomEase)
            val curDepth = cardDepth * (1f - zoomEase).coerceAtLeast(0.05f)
            val gutterAo = computeCanvasTransitionGutterStrength(snap.mode, zoomP, 0.18f)

            val vpBlend = computeZoomTextureBlend(zoomEase)
            val resolved43 = lodTextures.getPageTextureWithAspect(activePage, requestHighRes = true, matchViewportAspect = false)
            val resolvedVp = if (vpBlend > 0.01f) {
                lodTextures.getPageTextureWithAspect(activePage, requestHighRes = true, matchViewportAspect = true)
            } else null

            val baseTex: LodTextureManager.ResolvedPageTexture
            val overlayTex: LodTextureManager.ResolvedPageTexture?
            val overlayAlpha: Float
            if (vpBlend >= 0.99f && resolvedVp != null) {
                baseTex = resolvedVp
                overlayTex = null
                overlayAlpha = 0f
            } else {
                baseTex = resolved43
                if (vpBlend > 0.01f && resolvedVp != null && resolvedVp.texId != resolved43.texId) {
                    overlayTex = resolvedVp
                    overlayAlpha = vpBlend
                } else {
                    overlayTex = null
                    overlayAlpha = 0f
                }
            }

            fun splitSpreadUv(uv: FloatArray): Pair<FloatArray, FloatArray> =
                floatArrayOf(uv[0], uv[1], uv[2] * 0.5f, uv[3]) to
                    floatArrayOf(uv[0] + uv[2] * 0.5f, uv[1], uv[2] * 0.5f, uv[3])

            val (leftBaseUv, rightBaseUv) = splitSpreadUv(
                computeAspectPreservingUvForPanel(curSpreadW, curH, baseTex.aspectRatio)
            )
            val overlayUvs = overlayTex?.let {
                splitSpreadUv(computeAspectPreservingUvForPanel(curSpreadW, curH, it.aspectRatio))
            }

            // Draw active spread left & right halves smoothly flattening from V-fold -> 1:1 full-screen Canvas
            Matrix.setIdentityM(modelMatrix, 0)
            Matrix.translateM(modelMatrix, 0, hingeX, hingeY, hingeZ)
            if (abs(leftElev) > 0.01f) Matrix.rotateM(modelMatrix, 0, leftElev, 0f, 1f, 0f)
            Matrix.scaleM(modelMatrix, 0, curHalfW, curH, curDepth)
            drawStudioMesh(
                meshDraw = { leftThickCard.drawFrontFace() },
                frontTex = baseTex.texId, backTex = baseTex.texId, useBackTex = false,
                frontUvRect = leftBaseUv, backUvRect = leftBaseUv,
                materialType = 0, gutterStrength = gutterAo,
                cornerRadius = 0f, leftRound = 2.0f, selectedBorder = 0f, alpha = alpha
            )
            if (overlayTex != null && overlayUvs != null && overlayAlpha > 0.01f) {
                GLES30.glDepthMask(false)
                drawStudioMesh(
                    meshDraw = { leftThickCard.drawFrontFace() },
                    frontTex = overlayTex.texId, backTex = overlayTex.texId, useBackTex = false,
                    frontUvRect = overlayUvs.first, backUvRect = overlayUvs.first,
                    materialType = 0, gutterStrength = gutterAo,
                    cornerRadius = 0f, leftRound = 2.0f, selectedBorder = 0f, alpha = alpha * overlayAlpha
                )
                GLES30.glDepthMask(true)
            }
            if (bgFade > 0.05f) {
                drawStudioMesh(
                    meshDraw = { leftThickCard.drawSideRim() },
                    frontTex = lodTextures.whiteFallbackTex, backTex = lodTextures.whiteFallbackTex, useBackTex = false,
                    frontUvRect = FULL_UV, backUvRect = FULL_UV,
                    materialType = 2, gutterStrength = 0f,
                    cornerRadius = 0f, leftRound = 0f, selectedBorder = 0f, alpha = alpha * bgFade,
                    tintR = 0.99f, tintG = 0.985f, tintB = 0.97f
                )
            }

            Matrix.setIdentityM(modelMatrix, 0)
            Matrix.translateM(modelMatrix, 0, hingeX, hingeY, hingeZ)
            if (abs(rightElev) > 0.01f) Matrix.rotateM(modelMatrix, 0, -rightElev, 0f, 1f, 0f)
            Matrix.scaleM(modelMatrix, 0, curHalfW, curH, curDepth)
            drawStudioMesh(
                meshDraw = { rightThickCard.drawFrontFace() },
                frontTex = baseTex.texId, backTex = baseTex.texId, useBackTex = false,
                frontUvRect = rightBaseUv, backUvRect = rightBaseUv,
                materialType = 0, gutterStrength = gutterAo,
                cornerRadius = 0f, leftRound = 0.0f, selectedBorder = 0f, alpha = alpha
            )
            if (overlayTex != null && overlayUvs != null && overlayAlpha > 0.01f) {
                GLES30.glDepthMask(false)
                drawStudioMesh(
                    meshDraw = { rightThickCard.drawFrontFace() },
                    frontTex = overlayTex.texId, backTex = overlayTex.texId, useBackTex = false,
                    frontUvRect = overlayUvs.second, backUvRect = overlayUvs.second,
                    materialType = 0, gutterStrength = gutterAo,
                    cornerRadius = 0f, leftRound = 0.0f, selectedBorder = 0f, alpha = alpha * overlayAlpha
                )
                GLES30.glDepthMask(true)
            }
            if (bgFade > 0.05f) {
                drawStudioMesh(
                    meshDraw = { rightThickCard.drawSideRim() },
                    frontTex = lodTextures.whiteFallbackTex, backTex = lodTextures.whiteFallbackTex, useBackTex = false,
                    frontUvRect = FULL_UV, backUvRect = FULL_UV,
                    materialType = 2, gutterStrength = 0f,
                    cornerRadius = 0f, leftRound = 0f, selectedBorder = 0f, alpha = alpha * bgFade,
                    tintR = 0.99f, tintG = 0.985f, tintB = 0.97f
                )
            }

            GLES30.glDisable(GLES30.GL_CULL_FACE)
            return
        }

        // Active pair outer panels (L[baseIdx] and R[nextIdx])
        val baseSpread = layout.spreadAt(baseIdx) ?: run {
            GLES30.glDisable(GLES30.GL_CULL_FACE)
            return
        }
        drawAccordionPanel(baseSpread.leftPanel)
        if (nextIdx != baseIdx) {
            val nextSpread = layout.spreadAt(nextIdx)
            if (nextSpread != null) {
                drawAccordionPanel(nextSpread.rightPanel, panelAlphaScale = if (unfoldProgress < 0.999f) wingAlphaScale else 1f)
                // Turning 2-bar ridge panels (R[baseIdx] and L[nextIdx]) meeting watertight at M
                if (unfoldProgress >= 0.999f) {
                    drawAccordionPanel(baseSpread.rightPanel)
                    drawAccordionPanel(nextSpread.leftPanel)
                } else {
                    drawAccordionPanel(baseSpread.rightPanel)
                }
            } else {
                drawAccordionPanel(baseSpread.rightPanel)
            }
        } else {
            drawAccordionPanel(baseSpread.rightPanel)
        }

        GLES30.glDisable(GLES30.GL_CULL_FACE)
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
        wingShadow: Float = 0f,
        cornerAspect: Float = 1f
    ) {
        Matrix.multiplyMM(mvpMatrix, 0, controller.viewProjMatrix, 0, modelMatrix, 0)
        computeNormalMatrix(modelMatrix, invModelMatrix, normalMatrix)

        GLES30.glUseProgram(shaders.studioProgram)
        GLES30.glUniformMatrix4fv(shaders.uMvpMatrix, 1, false, mvpMatrix, 0)
        GLES30.glUniformMatrix4fv(shaders.uModelMatrix, 1, false, modelMatrix, 0)
        GLES30.glUniformMatrix3fv(shaders.uNormalMatrix, 1, false, normalMatrix, 0)
        GLES30.glUniform1i(shaders.uUseBackTex, if (useBackTex) 1 else 0)
        GLES30.glUniform1f(shaders.uAlpha, alpha)
        GLES30.glUniform1i(shaders.uMaterialType, materialType)
        GLES30.glUniform1f(shaders.uGutterStrength, gutterStrength)
        GLES30.glUniform1f(shaders.uCornerRadius, cornerRadius)
        GLES30.glUniform1f(shaders.uCornerAspect, cornerAspect)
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

    internal data class AspectZoomTarget(
        val width: Float,
        val height: Float,
        val uvRect: FloatArray
    )

    internal data class DirectOpenHandoffState(
        val drawShelfBooks: Boolean,
        val clearDepthBeforeFan: Boolean,
        val drawFanBook: Boolean,
        val fanAlpha: Float,
        val wingAlpha: Float,
        val drawFanShadow: Boolean
    )

    internal data class MorphCornerMetrics(
        val worldRadiusX: Float,
        val worldRadiusY: Float,
        val leftRoundFactor: Float
    )

    internal data class GridHighResCandidate(
        val index: Int,
        val isPriority: Boolean,
        val absCenterY: Float,
        val withinHighResBand: Boolean
    )

    internal data class AccordionCastShadowParams(
        val deskShadowAlpha: Float,
        val deskShadowSoftness: Float,
        val deskShadowOffsetX: Float,
        val deskShadowOffsetY: Float,
        val ridgeCastShadowAlpha: Float,
        val ridgeCastShadowSoftness: Float,
        val ridgeCastShadowWidthFactor: Float,
        val ridgeCastShadowOffsetX: Float
    )

    companion object {
        private const val TAG = "Paper3DTextureView"
        internal const val MAX_AUTO_RECOVERY_ATTEMPTS = 2
        internal const val EGL_INIT_ERROR_MESSAGE = "无法初始化 3D 图形环境，请点击重试或重启应用。"
        internal const val SHADER_INIT_ERROR_MESSAGE = "3D 着色器加载失败，书架视图暂时不可用，请点击重试。"
        internal const val SURFACE_UNAVAILABLE_ERROR_MESSAGE = "3D 画布尚未准备就绪，请稍后重试。"
        internal const val EGL_RECOVERY_EXHAUSTED_ERROR_MESSAGE = "3D 图形上下文已丢失且自动恢复失败，请点击重试。"
        internal const val EGL_SWAP_ERROR_MESSAGE = "3D 画面渲染异常，请点击重试恢复。"

        internal fun isRecoverableEglError(eglError: Int): Boolean =
            eglError == EGL14.EGL_CONTEXT_LOST ||
                eglError == EGL14.EGL_BAD_SURFACE ||
                eglError == EGL14.EGL_BAD_CONTEXT
        internal const val UNIFIED_CARD_CORNER_RADIUS_Y = 0.046f
        internal const val FAN_HALF_CARD_CORNER_RADIUS_X = UNIFIED_CARD_CORNER_RADIUS_Y * 1.5f
        internal const val BOOK_MESH_ASPECT_RATIO = 0.72f
        internal const val FAN_CARD_MESH_ASPECT_RATIO = 0.715f
        private val FULL_UV = floatArrayOf(0f, 0f, 1f, 1f)
        private val LEFT_HALF_UV = floatArrayOf(0f, 0f, 0.5f, 1f)
        private val RIGHT_HALF_UV = floatArrayOf(0.5f, 0f, 0.5f, 1f)

        /**
         * Computes the column-major 3x3 inverse-transpose normal matrix from [modelMatrix] into
         * pre-allocated [outNormalMatrix] using [scratchInvMatrix] (zero heap allocations).
         * Falls back to the 3x3 identity matrix when [modelMatrix] is singular or produces non-finite
         * entries, preventing NaN normals in `STUDIO_VERT`.
         */
        internal fun computeNormalMatrix(
            modelMatrix: FloatArray,
            scratchInvMatrix: FloatArray,
            outNormalMatrix: FloatArray
        ): Boolean {
            var inputsFinite = true
            for (i in 0 until 16) {
                if (!modelMatrix[i].isFinite()) {
                    inputsFinite = false
                    break
                }
            }
            if (inputsFinite && Matrix.invertM(scratchInvMatrix, 0, modelMatrix, 0)) {
                // Transpose of upper-left 3x3 of column-major 4x4 inverse matrix:
                // out[col * 3 + row] = inv[row * 4 + col]
                val n0 = scratchInvMatrix[0]
                val n1 = scratchInvMatrix[4]
                val n2 = scratchInvMatrix[8]
                val n3 = scratchInvMatrix[1]
                val n4 = scratchInvMatrix[5]
                val n5 = scratchInvMatrix[9]
                val n6 = scratchInvMatrix[2]
                val n7 = scratchInvMatrix[6]
                val n8 = scratchInvMatrix[10]
                if (n0.isFinite() && n1.isFinite() && n2.isFinite() &&
                    n3.isFinite() && n4.isFinite() && n5.isFinite() &&
                    n6.isFinite() && n7.isFinite() && n8.isFinite()
                ) {
                    outNormalMatrix[0] = n0
                    outNormalMatrix[1] = n1
                    outNormalMatrix[2] = n2
                    outNormalMatrix[3] = n3
                    outNormalMatrix[4] = n4
                    outNormalMatrix[5] = n5
                    outNormalMatrix[6] = n6
                    outNormalMatrix[7] = n7
                    outNormalMatrix[8] = n8
                    return true
                }
            }
            outNormalMatrix[0] = 1f; outNormalMatrix[1] = 0f; outNormalMatrix[2] = 0f
            outNormalMatrix[3] = 0f; outNormalMatrix[4] = 1f; outNormalMatrix[5] = 0f
            outNormalMatrix[6] = 0f; outNormalMatrix[7] = 0f; outNormalMatrix[8] = 1f
            return false
        }

        /**
         * Derives the horizontal card-dealing origin for the Shelf -> Grid morph directly from the
         * opening book's actual shelf slot center so non-centered books never jump horizontally to X = 0.
         */
        internal fun computeMorphDealBookOriginX(bookSlot: Unified3DSceneController.ShelfBookSlot): Float =
            bookSlot.centerX

        /**
         * Coordinates the Shelf -> Fan Spread book-open handoff so `drawShelfBooks` remains 100% opaque
         * while `drawSteppedFanBook` cross-dissolves cleanly on top after a depth clear (zero left-half
         * gray patch or depth-rejection flash), and wings/shadow emerge smoothly once Fan is opaque.
         */
        internal fun computeDirectOpenHandoffState(openP: Float): DirectOpenHandoffState {
            val p = openP.coerceIn(0f, 1f)
            val start = Unified3DSceneController.BOOK_OPEN_UNFOLD_START
            val end = Unified3DSceneController.BOOK_OPEN_HANDOFF_END
            val drawShelf = p < end
            val drawFan = p >= start
            val fanAlpha = if (drawFan) Math3D.smoothStep(start, end, p) else 0f
            val clearDepth = drawShelf && drawFan
            val wingAlpha = if (p >= end - 0.01f) Math3D.smoothStep(end - 0.01f, end + 0.07f, p) else 0f
            val drawFanShadow = p >= end
            return DirectOpenHandoffState(
                drawShelfBooks = drawShelf,
                clearDepthBeforeFan = clearDepth,
                drawFanBook = drawFan,
                fanAlpha = fanAlpha,
                wingAlpha = wingAlpha,
                drawFanShadow = drawFanShadow
            )
        }

        /**
         * Computes world-space circular corner metrics for a morphing card in Grid <-> Fan Spread so
         * both X and Y corner radii match `leftThickCard` / `rightThickCard` (`0.046 * H`) with zero jump.
         */
        internal fun computeMorphCornerMetrics(
            gfEase: Float,
            fanLeftRound: Float,
            cardW: Float,
            cardH: Float
        ): MorphCornerMetrics {
            val safeH = cardH.coerceAtLeast(0.01f)
            val radiusWorld = UNIFIED_CARD_CORNER_RADIUS_Y * safeH
            val leftRound = Math3D.lerp(fanLeftRound, 1.0f, Math3D.smoothStep(0.05f, 0.45f, gfEase))
            return MorphCornerMetrics(
                worldRadiusX = radiusWorld,
                worldRadiusY = radiusWorld,
                leftRoundFactor = leftRound
            )
        }

        /**
         * Smooth blend factor `[0, 1]` between the 4:3 book texture (`0`) and the viewport-aspect
         * Canvas texture (`1`) during Canvas entry/exit zoom. Stays strictly `0` near `zoomEase = 0`
         * so returning to Fan/Grid ends on the exact 4:3 texture with zero last-frame snap!
         */
        internal fun computeZoomTextureBlend(zoomEase: Float): Float =
            Math3D.smoothStep(0.35f, 0.85f, zoomEase.coerceIn(0f, 1f))

        /**
         * Computes the exact center-cropped UV rect `(u0, v0, uSpan, vSpan)` for ANY current 3D panel
         * `(panelW, panelH)` and bound texture aspect ratio so the sampled content's aspect ratio
         * strictly equals `panelW / panelH` on every single zoom frame (zero horizontal/vertical stretch).
         */
        internal fun computeAspectPreservingUvForPanel(
            panelW: Float,
            panelH: Float,
            textureAspect: Float
        ): FloatArray {
            val panelAspect = (panelW.coerceAtLeast(0.01f) / panelH.coerceAtLeast(0.01f)).coerceIn(0.25f, 4.0f)
            val safeTexAspect = textureAspect.coerceIn(0.25f, 4.0f)
            if (abs(safeTexAspect - panelAspect) <= 0.01f) {
                return FULL_UV
            }
            return if (safeTexAspect > panelAspect) {
                val uSpan = (panelAspect / safeTexAspect).coerceIn(0.1f, 1f)
                val u0 = (1f - uSpan) * 0.5f
                floatArrayOf(u0, 0f, uSpan, 1f)
            } else {
                val vSpan = (safeTexAspect / panelAspect).coerceIn(0.1f, 1f)
                val v0 = (1f - vSpan) * 0.5f
                floatArrayOf(0f, v0, 1f, vSpan)
            }
        }

        /**
         * Computes aspect-preserving zoom target bounds and UV crop at `z = 0.48f` for `(fullVisW, fullVisH)`
         * so portrait/landscape Canvas handoffs never stretch a 4:3 fallback texture vertically or horizontally.
         */
        internal fun computeAspectPreservingZoomTarget(
            fullVisW: Float,
            fullVisH: Float,
            textureAspect: Float
        ): AspectZoomTarget {
            val safeW = fullVisW.coerceAtLeast(0.01f)
            val safeH = fullVisH.coerceAtLeast(0.01f)
            val uv = computeAspectPreservingUvForPanel(safeW, safeH, textureAspect)
            return AspectZoomTarget(safeW, safeH, uv)
        }

        /**
         * Horizontal frustum culling predicate for 3D shelf books:
         * always keeps the currently opening book visible so Stage 1 / Stage 2 book-open transitions
         * never skip the active volume, and culls off-screen non-opening books whose horizontal center
         * exceeds `visibleWorldWidthAtZ0 * 0.5f + bookHalfW * 1.5f`.
         */
        internal fun isShelfBookHorizontallyVisible(
            slot: Unified3DSceneController.ShelfBookSlot,
            visibleWorldWidthAtZ0: Float,
            isOpeningBook: Boolean
        ): Boolean {
            if (isOpeningBook) return true
            val bookHalfW = (slot.width * slot.scale) * 0.5f
            val cullLimitX = visibleWorldWidthAtZ0 * 0.5f + bookHalfW * 1.5f
            return abs(slot.centerX) <= cullLimitX
        }

        /**
         * Selects which visible morphing cards may request L1 high-res textures in a single frame,
         * strictly capped at [maxL1Capacity] so no frame can exceed the L1 LRU pool and cause idle thrashing.
         * Priority cards (zoom target, dragged card, focused card) are always selected first, followed by
         * cards in the high-res vertical band closest to the viewport center.
         */
        internal fun selectHighResCardIndices(
            candidates: List<GridHighResCandidate>,
            maxL1Capacity: Int
        ): Set<Int> {
            val budget = maxL1Capacity.coerceAtLeast(0)
            if (budget == 0 || candidates.isEmpty()) return emptySet()

            val eligible = candidates.filter { it.isPriority || it.withinHighResBand }
            if (eligible.size <= budget) {
                return eligible.mapTo(HashSet(eligible.size)) { it.index }
            }

            val ordered = eligible.sortedWith(
                compareByDescending<GridHighResCandidate> { it.isPriority }
                    .thenBy { it.absCenterY }
                    .thenBy { it.index }
            )
            val selected = HashSet<Int>(budget)
            for (i in 0 until budget) {
                selected.add(ordered[i].index)
            }
            return selected
        }

        /**
         * Outer hardcover boards are intentionally disabled in `FAN_SPREAD` and Fan <-> Grid morphs
         * so first/last pages remain flush with identical geometry to inner pages and book-open tail
         * (`openP -> 1f`) never flashes cover artwork slices.
         */
        internal fun shouldDrawFanHardcoverBoards(): Boolean = false

        /**
         * Returns the effective spine/gutter crease AO strength for 3D page rendering:
         * strictly `0f` whenever entering/exiting the 2D Canvas (`zoomP > 0.001f`) or in
         * [SceneMode.CANVAS_HANDOFF] so edit mode and its transitions remain 100% crease-free.
         */
        internal fun computeCanvasTransitionGutterStrength(
            mode: SceneMode,
            zoomP: Float,
            baseGutter: Float
        ): Float {
            if (mode == SceneMode.CANVAS_HANDOFF || zoomP > 0.001f) return 0f
            return baseGutter.coerceAtLeast(0f)
        }

        /**
         * Computes continuous valley-crease AO for an accordion panel so that `foldBoost` smoothly vanishes
         * at `elevationDeg == FAN_ACTIVE_HALF_V_DEG` (zero step-function shading pop when `isTurningPanel`
         * transitions to false on the settling frame).
         */
        internal fun computeAccordionPanelGutterAo(
            elevationDeg: Float,
            stackDepth: Float,
            isTurningPanel: Boolean
        ): Float {
            val baseAo = Math3D.lerp(0.18f, 0.08f, (stackDepth / 2.0f).coerceIn(0f, 1f))
            if (!isTurningPanel) return baseAo
            val foldBoost = Math3D.smoothStep(
                Unified3DSceneController.FAN_ACTIVE_HALF_V_DEG,
                48f,
                elevationDeg.coerceIn(0f, 90f)
            )
            return baseAo + 0.14f * foldBoost
        }

        /**
         * Computes dynamic inter-card contact shadow intensity (`uWingShadow` in `[0, 1.15]`) for
         * stepped accordion wing panels based on stack depth, fold angle, adjacent leaf spacing,
         * and book-open unfold progress — zero extra textures, strictly `0f` for turning panels
         * and during Canvas handoff zoom.
         */
        internal fun computeAccordionWingContactShadow(
            stackDepth: Float,
            elevationDeg: Float,
            adjacentSpacingNorm: Float,
            unfoldProgress: Float = 1f,
            isTurningPanel: Boolean = false,
            zoomP: Float = 0f
        ): Float {
            if (isTurningPanel || zoomP > 0.001f) return 0f
            val safeDepth = stackDepth.coerceAtLeast(0f)
            val depthGate = Math3D.smoothStep(0.30f, 1.15f, safeDepth)
            if (depthGate <= 0.0001f) return 0f
            val depthRamp = Math3D.lerp(0.70f, 1.0f, (safeDepth / 3.5f).coerceIn(0f, 1f))
            val spacingTightness = 1f - adjacentSpacingNorm.coerceIn(0f, 1f)
            val spacingFactor = Math3D.lerp(0.84f, 1.18f, spacingTightness)
            val angleFactor = Math3D.lerp(
                0.88f,
                1.16f,
                Math3D.smoothStep(8f, 52f, elevationDeg.coerceIn(0f, 90f))
            )
            val unfoldBoost = Math3D.lerp(1.14f, 1.0f, unfoldProgress.coerceIn(0f, 1f))
            return (depthGate * depthRamp * spacingFactor * angleFactor * unfoldBoost * 0.90f)
                .coerceIn(0f, 1.15f)
        }

        /**
         * Computes analytical desk and turning-ridge projected contact shadow parameters in
         * `FAN_SPREAD` and book-open transitions from active interior fold angle, page-turn
         * progress `frac`, unfold progress, and mountain-ridge lift above the desk plane.
         */
        internal fun computeAccordionCastShadowParams(
            activeInteriorAngleDeg: Float,
            frac: Float,
            unfoldProgress: Float,
            mountainRidgeLift: Float,
            zoomP: Float
        ): AccordionCastShadowParams {
            val safeZoom = zoomP.coerceIn(0f, 1f)
            val bgFade = (1f - Math3D.smoothStep(0f, 0.58f, safeZoom)).coerceIn(0f, 1f)
            val safeUnfold = unfoldProgress.coerceIn(0f, 1f)
            val unfoldGate = Math3D.smoothStep(0.06f, 0.48f, safeUnfold)
            val turnArc = sin(frac.coerceIn(0f, 1f) * PI).toFloat().coerceIn(0f, 1f)
            val foldClosure = (1f - Math3D.smoothStep(95f, 175f, activeInteriorAngleDeg.coerceIn(40f, 180f)))
                .coerceIn(0f, 1f)
            val liftNorm = mountainRidgeLift.coerceIn(0f, 1.2f)

            val deskAlpha = ((0.34f + 0.08f * foldClosure + 0.05f * turnArc) * bgFade * unfoldGate)
                .coerceIn(0f, 0.48f)
            val deskSoftness = (0.26f + 0.06f * liftNorm + 0.04f * turnArc).coerceIn(0.18f, 0.42f)
            val deskOffsetX = 0.025f * turnArc + 0.015f * foldClosure
            val deskOffsetY = -0.105f - 0.025f * liftNorm

            val unfoldRidge = (1f - safeUnfold) * Math3D.smoothStep(0.05f, 0.25f, safeUnfold)
            val ridgeIntensity = max(turnArc, unfoldRidge * 0.75f).coerceIn(0f, 1f)
            val ridgeAlpha = (ridgeIntensity * (0.16f + 0.14f * liftNorm.coerceIn(0f, 1f)) * bgFade)
                .coerceIn(0f, 0.34f)
            val ridgeSoftness = (0.18f + 0.14f * liftNorm.coerceIn(0f, 1f)).coerceIn(0.14f, 0.36f)
            val ridgeWidthFactor = (0.42f + 0.28f * ridgeIntensity).coerceIn(0.35f, 0.75f)
            val ridgeOffsetX = (0.04f + 0.05f * liftNorm.coerceIn(0f, 1f)) * ridgeIntensity

            return AccordionCastShadowParams(
                deskShadowAlpha = deskAlpha,
                deskShadowSoftness = deskSoftness,
                deskShadowOffsetX = deskOffsetX,
                deskShadowOffsetY = deskOffsetY,
                ridgeCastShadowAlpha = ridgeAlpha,
                ridgeCastShadowSoftness = ridgeSoftness,
                ridgeCastShadowWidthFactor = ridgeWidthFactor,
                ridgeCastShadowOffsetX = ridgeOffsetX
            )
        }

        /**
         * Computes dynamic spine/gutter contact shadow strength during Stage 2 hardcover book
         * opening/closing as a smooth function of cover hinge angle [openThetaRad].
         */
        internal fun computeBookOpenGutterShadow(
            openThetaRad: Float,
            isInnerFrontCover: Boolean
        ): Float {
            val deg = Math.toDegrees(openThetaRad.toDouble()).toFloat().coerceIn(0f, 180f)
            val openGate = Math3D.smoothStep(2f, 18f, deg)
            val acuteClosure = 1f - Math3D.smoothStep(30f, 155f, deg)
            val base = if (isInnerFrontCover) 0.14f else 0.18f
            val peakBoost = if (isInnerFrontCover) 0.12f else 0.16f
            return (openGate * (base + peakBoost * acuteClosure)).coerceIn(0f, 0.42f)
        }

        /**
         * Resolves the target/remembered page to display on the opening book's inner cover and
         * paper-block top surface during Shelf <-> Fan/Grid open & close transitions so non-first
         * pages never flash Page 0.
         */
        internal fun resolveShelfOpeningPage(
            pages: List<com.example.data.local.PageEntity>,
            openingJournalId: String?,
            mode: SceneMode,
            fanPage: Float,
            rememberedPageIndex: Int?
        ): com.example.data.local.PageEntity? {
            if (pages.isEmpty()) return null
            if (openingJournalId != null && pages.first().journalId != openingJournalId) {
                return null
            }
            val rawIdx = when (mode) {
                SceneMode.FAN_SPREAD, SceneMode.CANVAS_HANDOFF -> fanPage.roundToInt()
                SceneMode.SHELF, SceneMode.GRID -> rememberedPageIndex ?: fanPage.roundToInt()
            }
            return pages[rawIdx.coerceIn(0, pages.lastIndex)]
        }

        /**
         * Journal ownership guard for [drawSteppedFanBook]: prevents rendering stale pages from a
         * previously focused journal while a newly pinched shelf journal's pages are still loading.
         */
        internal fun canRenderSteppedFanPages(
            pages: List<com.example.data.local.PageEntity>,
            activeJournalId: String?
        ): Boolean {
            if (pages.isEmpty()) return false
            if (activeJournalId != null && pages.first().journalId != activeJournalId) {
                return false
            }
            return true
        }

        internal fun isSettledGridRenderMode(openP: Float, gridFan: Float): Boolean =
            gridFan > 0.98f && openP > 0.98f

        internal fun resolveMorphFanLayout(
            controller: Unified3DSceneController,
            snap: Unified3DSceneController.RenderSnapshot,
            isSettledGrid: Boolean = isSettledGridRenderMode(snap.openP, snap.gridFan)
        ): Unified3DSceneController.SteppedFanLayout? {
            if (isSettledGrid || snap.pages.isEmpty()) return null
            return controller.computeVisibleSteppedFanLayout(snap.fanPage, pageCount = snap.pages.size)
        }

        internal fun isMorphCardOutsideViewport(
            cx: Float,
            cy: Float,
            cw: Float,
            ch: Float,
            visW: Float,
            visH: Float
        ): Boolean {
            val halfCullW = visW * 0.65f + cw * 0.5f
            val halfCullH = visH * 0.65f + ch * 0.5f
            return abs(cx) > halfCullW || abs(cy) > halfCullH
        }

        internal inline fun forEachMorphCandidateIndex(
            controller: Unified3DSceneController,
            snap: Unified3DSceneController.RenderSnapshot,
            isSettledGrid: Boolean,
            dragStackRankById: Map<String, Int>,
            zoomId: String?,
            action: (Int) -> Unit
        ) {
            val pages = snap.pages
            if (pages.isEmpty()) return

            val visibleRange = controller.computeVisibleGridIndexRange(
                pageCount = pages.size,
                gridScroll = snap.gridScroll
            )
            if (isSettledGrid) {
                for (i in visibleRange) {
                    action(i)
                }
                if (dragStackRankById.isNotEmpty() || zoomId != null) {
                    for (i in pages.indices) {
                        if (i in visibleRange) continue
                        val id = pages[i].id
                        if (id == zoomId || id in dragStackRankById) {
                            action(i)
                        }
                    }
                }
                return
            }

            val focusIdx = snap.fanPage.roundToInt().coerceIn(0, pages.lastIndex)
            val fanRange = (focusIdx - 6).coerceAtLeast(0)..(focusIdx + 6).coerceAtMost(pages.lastIndex)
            val includeFirstPage = snap.openP < 0.98f

            if (includeFirstPage && 0 !in visibleRange && 0 !in fanRange) {
                action(0)
            }
            for (i in visibleRange) {
                action(i)
            }
            for (i in fanRange) {
                if (i !in visibleRange) {
                    action(i)
                }
            }
            if (dragStackRankById.isNotEmpty() || zoomId != null) {
                for (i in pages.indices) {
                    if (i in visibleRange || i in fanRange || (includeFirstPage && i == 0)) continue
                    val id = pages[i].id
                    if (id == zoomId || id in dragStackRankById) {
                        action(i)
                    }
                }
            }
        }
        internal fun hasActiveZoomTargetInPages(
            pages: List<PageEntity>,
            zoomingPageId: String?,
            canvasZoom: Float
        ): Boolean {
            if (canvasZoom <= 0.001f || zoomingPageId.isNullOrBlank()) return false
            return pages.any { it.id == zoomingPageId }
        }

        internal fun computeMorphNonTargetZoomAlphaScale(
            hasValidZoomTarget: Boolean,
            canvasZoom: Float
        ): Float {
            if (!hasValidZoomTarget || canvasZoom <= 0.001f) return 1f
            return (1f - Math3D.smoothStep(0f, 0.55f, canvasZoom)).coerceIn(0f, 1f)
        }

        internal const val FAN_VISIBLE_WINDOW_RADIUS = 7
        internal const val FAN_PREFETCH_HYSTERESIS_RADIUS = 2
        internal const val GRID_PREFETCH_HYSTERESIS_ROWS = 1

        /**
         * Computes the per-frame active viewport page window (visible pages, prefetch hysteresis buffer,
         * focused page, and zoom target page) for [LodTextureManager] across Shelf, 3D Grid, and 3D Accordion Fan paths.
         */
        internal fun computeActivePageWindow(
            controller: Unified3DSceneController,
            snap: Unified3DSceneController.RenderSnapshot
        ): LodTextureManager.ActivePageWindow {
            val pages = snap.pages
            val visibleDistances = HashMap<String, Float>(32)
            val prefetchDistances = HashMap<String, Float>(16)

            fun recordVisible(pageId: String, dist: Float) {
                val prev = visibleDistances[pageId]
                if (prev == null || dist < prev) {
                    visibleDistances[pageId] = dist
                }
                prefetchDistances.remove(pageId)
            }

            fun recordPrefetch(pageId: String, dist: Float) {
                if (pageId in visibleDistances) return
                val prev = prefetchDistances[pageId]
                if (prev == null || dist < prev) {
                    prefetchDistances[pageId] = dist
                }
            }

            val zoomTargetPageId = snap.zoomingPageId?.takeIf { zoomId ->
                pages.any { it.id == zoomId }
            }
            var focusedPageId: String? = null

            val openP = snap.openP
            val gridFan = snap.gridFan
            val isDirectFanPath = gridFan <= 0.008f

            if (isDirectFanPath) {
                val handoff = computeDirectOpenHandoffState(openP)
                if (handoff.drawFanBook && canRenderSteppedFanPages(pages, snap.activeJournalId)) {
                    val maxPage = (pages.size - 1).coerceAtLeast(0).toFloat()
                    val fanPos = snap.fanPage.coerceIn(
                        -Unified3DSceneController.FAN_BOUNDARY_MAX_OVERSCROLL,
                        maxPage + Unified3DSceneController.FAN_BOUNDARY_MAX_OVERSCROLL
                    )
                    val baseIdx = kotlin.math.floor(fanPos).toInt().coerceIn(0, pages.lastIndex)
                    val nextIdx = kotlin.math.ceil(fanPos).toInt().coerceIn(0, pages.lastIndex)
                    val frac = (fanPos - baseIdx).coerceIn(0f, 1f)
                    val activeIdx = if (frac >= 0.5f) nextIdx else baseIdx
                    focusedPageId = pages[activeIdx].id

                    val minVis = (baseIdx - FAN_VISIBLE_WINDOW_RADIUS).coerceAtLeast(0)
                    val maxVis = (nextIdx + FAN_VISIBLE_WINDOW_RADIUS).coerceAtMost(pages.lastIndex)
                    for (i in minVis..maxVis) {
                        recordVisible(pages[i].id, abs(i.toFloat() - fanPos))
                    }

                    val minPrefetch = (minVis - FAN_PREFETCH_HYSTERESIS_RADIUS).coerceAtLeast(0)
                    val maxPrefetch = (maxVis + FAN_PREFETCH_HYSTERESIS_RADIUS).coerceAtMost(pages.lastIndex)
                    for (i in minPrefetch until minVis) {
                        recordPrefetch(pages[i].id, abs(i.toFloat() - fanPos))
                    }
                    for (i in (maxVis + 1)..maxPrefetch) {
                        recordPrefetch(pages[i].id, abs(i.toFloat() - fanPos))
                    }
                }
                if (handoff.drawShelfBooks && snap.journals.isNotEmpty()) {
                    val openingId = snap.activeJournalId
                        ?: snap.journals.getOrNull(snap.shelfScroll.roundToInt().coerceIn(0, snap.journals.lastIndex))?.id
                    val openingPage = resolveShelfOpeningPage(
                        pages = pages,
                        openingJournalId = openingId,
                        mode = snap.mode,
                        fanPage = snap.fanPage,
                        rememberedPageIndex = openingId?.let { controller.getRememberedPageIndex(it) }
                    )
                    if (openingPage != null) {
                        recordVisible(openingPage.id, 0f)
                        if (focusedPageId == null) {
                            focusedPageId = openingPage.id
                        }
                    }
                }
            } else {
                if (openP < 0.70f && snap.journals.isNotEmpty()) {
                    val openingId = snap.activeJournalId
                        ?: snap.journals.getOrNull(snap.shelfScroll.roundToInt().coerceIn(0, snap.journals.lastIndex))?.id
                    val openingPage = resolveShelfOpeningPage(
                        pages = pages,
                        openingJournalId = openingId,
                        mode = snap.mode,
                        fanPage = snap.fanPage,
                        rememberedPageIndex = openingId?.let { controller.getRememberedPageIndex(it) }
                    )
                    if (openingPage != null) {
                        recordVisible(openingPage.id, 0f)
                    }
                }

                if (openP >= 0.44f && pages.isNotEmpty()) {
                    val isSettledGrid = isSettledGridRenderMode(openP, gridFan)
                    val visibleRange = controller.computeVisibleGridIndexRange(
                        pageCount = pages.size,
                        gridScroll = snap.gridScroll
                    )
                    val focusIdx = snap.fanPage.roundToInt().coerceIn(0, pages.lastIndex)

                    if (!visibleRange.isEmpty()) {
                        for (i in visibleRange) {
                            val dist = abs(controller.computeGridCardSlot(i).cy)
                            recordVisible(pages[i].id, dist)
                        }
                        val prefetchCount = controller.computeGridColumns().coerceAtLeast(1) * GRID_PREFETCH_HYSTERESIS_ROWS
                        val minPrefetch = (visibleRange.first - prefetchCount).coerceAtLeast(0)
                        val maxPrefetch = (visibleRange.last + prefetchCount).coerceAtMost(pages.lastIndex)
                        for (i in minPrefetch until visibleRange.first) {
                            val dist = abs(controller.computeGridCardSlot(i).cy)
                            recordPrefetch(pages[i].id, dist)
                        }
                        for (i in (visibleRange.last + 1)..maxPrefetch) {
                            val dist = abs(controller.computeGridCardSlot(i).cy)
                            recordPrefetch(pages[i].id, dist)
                        }
                    }

                    if (!isSettledGrid) {
                        val fanMin = (focusIdx - 6).coerceAtLeast(0)
                        val fanMax = (focusIdx + 6).coerceAtMost(pages.lastIndex)
                        for (i in fanMin..fanMax) {
                            recordVisible(pages[i].id, abs(i - focusIdx).toFloat())
                        }
                        if (openP < 0.98f) {
                            recordVisible(pages[0].id, 0f)
                        }
                        focusedPageId = pages[focusIdx].id
                    } else if (focusIdx in visibleRange) {
                        focusedPageId = pages[focusIdx].id
                    }

                    val dragId = snap.draggingPageId ?: snap.settlingDragPageId
                    if (dragId != null) recordVisible(dragId, 0f)
                    for (id in snap.draggingPageIds) recordVisible(id, 0f)
                    for (id in snap.settlingDragPageIds) recordVisible(id, 0f)
                }
            }

            if (snap.isCrossJournalShelfDrag && snap.dragStackPages.isNotEmpty() && snap.dragLift > 0.01f) {
                val maxLayers = snap.dragStackPages.size.coerceAtMost(4)
                for (i in 0 until maxLayers) {
                    recordVisible(snap.dragStackPages[i].id, 0f)
                }
            }

            if (zoomTargetPageId != null) {
                recordVisible(zoomTargetPageId, 0f)
            }

            return LodTextureManager.ActivePageWindow(
                visiblePageDistances = visibleDistances,
                prefetchPageDistances = prefetchDistances,
                focusedPageId = focusedPageId,
                zoomTargetPageId = zoomTargetPageId
            )
        }

        internal data class SpineTransformParams(
            val scaleX: Float,
            val scaleZ: Float,
            val centerZ: Float
        )

        internal const val SPINE_BULGE_SCALE_RATIO = 0.38f

        /**
         * Computes the curved spine model scale & Z-center so that:
         * - When closed (`coverOpenT == 0`), the curved spine spans strictly `[-thickness/2, +thickness/2]`
         *   with a subtle outward bulge (`0.5 * scaleX = 0.19 * thickness`) and exact horizontal tangency at both covers.
         * - As the front cover hinges open (`coverOpenT -> 1`), the front spine anchor smoothly recedes behind
         *   the rotating front cover's back plane while keeping the back anchor sealed at `-thickness/2`,
         *   preventing clipping or light leaks across the entire opening arc.
         */
        internal fun computeSpineTransformParams(
            thickness: Float,
            boardDepth: Float,
            coverOpenT: Float,
            directToFan: Boolean
        ): SpineTransformParams {
            val safeThickness = thickness.takeIf { it.isFinite() && it > 0.02f } ?: 0.25f
            val safeBoardDepth = boardDepth.takeIf { it.isFinite() && it > 0f }
                ?.coerceAtMost(safeThickness * 0.45f)
                ?: (safeThickness * 0.115f)
            val safeOpenT = coverOpenT.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f

            val zBack = -safeThickness * 0.5f
            val closedZFront = safeThickness * 0.5f
            val frontBoardZ = Math3D.lerp(
                safeThickness * 0.5f - safeBoardDepth * 0.5f,
                0f,
                if (directToFan) safeOpenT else 0f
            )
            val openEase = Math3D.smoothStep(0.06f, 0.52f, safeOpenT)
            val openTargetZFront = (frontBoardZ - safeBoardDepth * 0.5f).coerceAtLeast(zBack + 0.02f)
            val zFront = Math3D.lerp(closedZFront, openTargetZFront, openEase)

            val scaleZ = (zFront - zBack).coerceAtLeast(0.02f)
            val centerZ = (zBack + zFront) * 0.5f
            val closedScaleX = safeThickness * SPINE_BULGE_SCALE_RATIO
            val scaleX = (closedScaleX * Math3D.lerp(1f, 0.30f, openEase)).coerceAtLeast(0.01f)
            return SpineTransformParams(
                scaleX = scaleX,
                scaleZ = scaleZ,
                centerZ = centerZ
            )
        }

        internal fun resolveSteppedFanZoomTargetIndex(
            pages: List<PageEntity>,
            activeIdx: Int,
            zoomingPageId: String?,
            canvasZoom: Float
        ): Int {
            if (canvasZoom <= 0.001f || zoomingPageId.isNullOrBlank()) return -1
            val activePage = pages.getOrNull(activeIdx)
            if (activePage != null && activePage.id == zoomingPageId) {
                return activeIdx
            }
            return pages.indexOfFirst { it.id == zoomingPageId }
        }
    }
}
