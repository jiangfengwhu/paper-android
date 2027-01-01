package com.example

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.HapticFeedbackConstants
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.local.BackupRestoreSummary
import com.example.data.local.JournalEntity
import com.example.data.local.PageEntity
import com.example.data.local.PreferencesRepository
import com.example.data.local.RestoreConflictStrategy
import com.example.data.model.PaperTemplate
import com.example.engine.ExportEngine
import com.example.engine.PaperRenderer
import com.example.engine3d.Paper3DTextureView
import com.example.engine3d.SceneHudSnapshot
import com.example.engine3d.SceneMode
import com.example.engine3d.Unified3DSceneController
import com.example.ui.AppTier
import com.example.ui.ExportAction
import com.example.ui.ExportProgressState
import com.example.ui.ExportResultEvent
import com.example.ui.InkPaperViewModel
import com.example.ui.LocalHudRecompositionTracker
import com.example.ui.PagesHudOverlay
import com.example.ui.ScrollableHudDialog
import com.example.ui.SpaceHudOverlay
import com.example.ui.hudHorizontalSafePadding
import com.example.ui.canvas.resolveHighContrastNoteInkColor
import com.example.ui.SyncOperationState
import com.example.ui.SyncOperationType
import com.example.ui.canvas.CanvasScreen
import com.example.ui.components.SettingsSyncFeedback
import com.example.ui.components.SettingsSyncFeedbackType
import com.example.ui.theme.InkCharcoal
import com.example.ui.theme.InkIvory
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkPaperTheme
import com.example.ui.theme.InkWarmSilver
import com.example.ui.theme.PaperPagesBackdropBot
import com.example.ui.theme.StudioTrayBorder
import com.example.ui.theme.TerracottaPrimary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

internal fun formatSafStreamError(throwable: Throwable): String {
    val ctx = InkPaperApplication.requireAppContext()
    return when (throwable) {
        is SecurityException -> ctx.getString(R.string.backup_saf_error_permission_denied)
        is IOException -> throwable.message?.takeIf { it.isNotBlank() } ?: ctx.getString(R.string.backup_saf_error_io)
        else -> throwable.message?.takeIf { it.isNotBlank() } ?: ctx.getString(R.string.backup_saf_error_unknown)
    }
}

internal fun openBackupExportStreamOrNotify(
    openStream: () -> OutputStream?,
    onStreamReady: (OutputStream) -> Unit,
    onError: (String) -> Unit
) {
    val ctx = InkPaperApplication.requireAppContext()
    runCatching(openStream)
        .onSuccess { out ->
            if (out != null) {
                onStreamReady(out)
            } else {
                onError(ctx.getString(R.string.backup_export_create_failed))
            }
        }
        .onFailure { err ->
            onError(ctx.getString(R.string.backup_export_open_failed, formatSafStreamError(err)))
        }
}

internal fun openBackupImportStreamOrNotify(
    openStream: () -> InputStream?,
    onStreamReady: (InputStream) -> Unit,
    onError: (String) -> Unit
) {
    val ctx = InkPaperApplication.requireAppContext()
    runCatching(openStream)
        .onSuccess { input ->
            if (input != null) {
                onStreamReady(input)
            } else {
                onError(ctx.getString(R.string.backup_import_read_failed))
            }
        }
        .onFailure { err ->
            onError(ctx.getString(R.string.backup_import_open_failed, formatSafStreamError(err)))
        }
}

internal fun openExportSaveAsStreamOrNotify(
    openStream: () -> OutputStream?,
    onStreamReady: (OutputStream) -> Unit,
    onError: (String) -> Unit
) {
    val ctx = InkPaperApplication.requireAppContext()
    runCatching(openStream)
        .onSuccess { out ->
            if (out != null) {
                onStreamReady(out)
            } else {
                onError(ctx.getString(R.string.backup_save_local_create_failed))
            }
        }
        .onFailure { err ->
            onError(ctx.getString(R.string.backup_save_local_open_failed, formatSafStreamError(err)))
        }
}

internal fun saveExportImageToGallery(
    context: Context,
    event: ExportResultEvent,
    sdkInt: Int = Build.VERSION.SDK_INT
): Result<Uri> = runCatching {
    if (sdkInt < Build.VERSION_CODES.Q) {
        throw UnsupportedOperationException("MediaStore scoped gallery write requires Android 10+")
    }
    if (!event.file.exists()) {
        throw IOException("Exported file does not exist")
    }
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, event.file.name)
        put(MediaStore.Images.Media.MIME_TYPE, event.mimeType)
        put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/InkPaper")
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }
    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        ?: throw IOException("Failed to create MediaStore image entry")
    try {
        val output = resolver.openOutputStream(uri)
            ?: throw IOException("Failed to open MediaStore output stream")
        output.use { out ->
            event.file.inputStream().use { input ->
                input.copyTo(out)
            }
            out.flush()
        }
        val publishValues = ContentValues().apply {
            put(MediaStore.Images.Media.IS_PENDING, 0)
        }
        resolver.update(uri, publishValues, null, null)
        uri
    } catch (t: Throwable) {
        runCatching { resolver.delete(uri, null, null) }
        throw t
    }
}

internal fun copyExportImageToClipboard(
    context: Context,
    event: ExportResultEvent
): Result<Uri> = runCatching {
    if (!event.file.exists()) {
        throw IOException("Exported file does not exist")
    }
    val uri = FileProvider.getUriForFile(
        context,
        "${context.packageName}.fileprovider",
        event.file
    )
    ExportEngine.protectClipboardExportFile(event.file)
    val clipboard = context.getSystemService(ClipboardManager::class.java)
        ?: (context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)
        ?: throw IllegalStateException("ClipboardManager service unavailable")
    val clip = ClipData.newUri(context.contentResolver, event.label, uri)
    clipboard.setPrimaryClip(clip)
    uri
}

internal data class MainCanvasCustomPaletteBindings(
    val onAddColorToCustomPalettePage: (Int, Long) -> Unit,
    val onReplaceCustomPaletteColor: (Int, Int, Long) -> Unit,
    val onRemoveCustomPaletteColor: (Int, Int) -> Unit,
    val onCreateCustomPalettePage: () -> Unit,
    val onDeleteCustomPalettePage: (Int) -> Unit,
    val onMoveCustomPaletteSlotAcrossPages: (Int, Int, Int, Int) -> Boolean
)

internal fun createMainCanvasCustomPaletteBindings(
    viewModel: InkPaperViewModel
): MainCanvasCustomPaletteBindings = MainCanvasCustomPaletteBindings(
    onAddColorToCustomPalettePage = { customPageIdx, argb ->
        viewModel.addColorToCustomPalettePage(customPageIdx, argb)
    },
    onReplaceCustomPaletteColor = { customPageIdx, slotIdx, argb ->
        viewModel.replaceCustomPaletteColor(customPageIdx, slotIdx, argb)
    },
    onRemoveCustomPaletteColor = { customPageIdx, slotIdx ->
        viewModel.removeCustomPaletteColor(customPageIdx, slotIdx)
    },
    onCreateCustomPalettePage = { viewModel.createCustomPalettePage() },
    onDeleteCustomPalettePage = { customPageIdx ->
        viewModel.deleteCustomPalettePage(customPageIdx)
    },
    onMoveCustomPaletteSlotAcrossPages = { fromPage, fromSlot, toPage, toSlot ->
        viewModel.moveCustomPaletteSlotAcrossPages(fromPage, fromSlot, toPage, toSlot)
    }
)

internal fun resolveFocusedShelfJournalId(
    snapshot: SceneHudSnapshot,
    activeJournalId: String?
): String? {
    return if (snapshot.mode == SceneMode.SHELF && !snapshot.isCrossJournalShelfDrag) {
        snapshot.focusedJournalId
    } else {
        activeJournalId ?: snapshot.focusedJournalId
    }
}

internal fun shouldRequestSceneFrameOnDataUpdate(
    tier: AppTier,
    isLiveCanvasPinchExitActive: Boolean
): Boolean = tier !is AppTier.Canvas || isLiveCanvasPinchExitActive

internal fun dispatchCrossJournalPagesDropped(
    viewModel: InkPaperViewModel,
    sourceJournalId: String,
    pageIds: List<String>,
    targetJournalId: String,
    invalidateCover: (String) -> Unit = {},
    requestRender: () -> Unit = {}
) {
    if (pageIds.size == 1) {
        viewModel.movePageToJournal(pageIds.first(), targetJournalId)
    } else {
        viewModel.movePagesToJournalByIds(pageIds, targetJournalId)
    }
    if (sourceJournalId.isNotBlank()) {
        invalidateCover(sourceJournalId)
    }
    if (targetJournalId.isNotBlank()) {
        invalidateCover(targetJournalId)
    }
    requestRender()
}

internal fun dispatchBackupRestoreTextureInvalidation(
    event: com.example.ui.BackupRestoreTextureInvalidationEvent,
    fallbackJournalIds: Collection<String> = emptyList(),
    fallbackPageIds: Collection<String> = emptyList(),
    invalidateCover: (String) -> Unit,
    invalidatePage: (String) -> Unit,
    requestRender: () -> Unit
) {
    val journalIds = if (event.affectedJournalIds.isNotEmpty()) {
        event.affectedJournalIds
    } else {
        fallbackJournalIds
    }
    val pageIds = if (event.affectedPageIds.isNotEmpty()) {
        event.affectedPageIds
    } else {
        fallbackPageIds
    }
    journalIds.forEach { journalId ->
        if (journalId.isNotBlank()) {
            invalidateCover(journalId)
        }
    }
    pageIds.forEach { pageId ->
        if (pageId.isNotBlank()) {
            invalidatePage(pageId)
        }
    }
    requestRender()
}

internal class MainCanvasLivePinchExitCoordinator(
    private val invalidatePageTexture: (String) -> Unit,
    private val resume3DRendering: () -> Unit,
    private val pause3DRendering: () -> Unit,
    private val sceneController: Unified3DSceneController,
    private val onSkipExitFadeChanged: (Boolean) -> Unit,
    private val onBackToPages: () -> Unit,
    private val flushPendingPageSave: () -> Unit = {},
    private val onLivePinchExitActiveChanged: (Boolean) -> Unit = {}
) {
    private var activeSession = false

    fun onStart(journalId: String, pageId: String) {
        activeSession = true
        onLivePinchExitActiveChanged(true)
        flushPendingPageSave()
        invalidatePageTexture(pageId)
        sceneController.beginLiveCanvasPinchExit(journalId, pageId)
        resume3DRendering()
    }

    fun onUpdate(scale: Float) {
        if (!activeSession) return
        val progress = com.example.ui.canvas.CanvasZoomMath.mapPinchScaleToCanvasZoomProgress(scale)
        sceneController.updateLiveCanvasPinchExit(progress)
    }

    fun onEnd(committed: Boolean, releaseZoomVelocity: Float) {
        if (!activeSession && !committed) return
        activeSession = false
        onLivePinchExitActiveChanged(false)
        if (committed) {
            onSkipExitFadeChanged(true)
            sceneController.finishLiveCanvasPinchExit(
                committed = true,
                releaseZoomVelocity = releaseZoomVelocity
            )
            onBackToPages()
        } else {
            sceneController.finishLiveCanvasPinchExit(committed = false)
            pause3DRendering()
        }
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            InkPaperTheme {
                InkPaperAppRoot()
            }
        }
    }
}

@Stable
internal class SceneHudStateHolder(
    initial: SceneHudSnapshot = SceneHudSnapshot()
) {
    var snapshot by mutableStateOf(initial)
}

@Composable
internal fun StatusBarInsetsEffect(
    useDarkStatusIcons: Boolean,
    onApplyInsets: ((Boolean) -> Unit)? = null
) {
    val view = LocalView.current
    LaunchedEffect(useDarkStatusIcons) {
        if (onApplyInsets != null) {
            onApplyInsets(useDarkStatusIcons)
        } else {
            val window = (view.context as? Activity)?.window ?: return@LaunchedEffect
            val insetsController = WindowCompat.getInsetsController(window, view)
            insetsController.isAppearanceLightStatusBars = useDarkStatusIcons
            insetsController.isAppearanceLightNavigationBars = useDarkStatusIcons
        }
    }
}

@Composable
internal fun SceneHudVisibilityHost(
    tier: AppTier,
    hudState: SceneHudStateHolder,
    hasTargetJournal: Boolean,
    onApplyStatusBarInsets: ((Boolean) -> Unit)? = null,
    spaceHudContent: @Composable (hudProvider: () -> SceneHudSnapshot) -> Unit,
    pagesHudContent: @Composable (hudProvider: () -> SceneHudSnapshot) -> Unit
) {
    LocalHudRecompositionTracker.current?.invoke("SceneHudVisibilityHost")

    val useDarkStatusIcons = tier is AppTier.Canvas
    StatusBarInsetsEffect(
        useDarkStatusIcons = useDarkStatusIcons,
        onApplyInsets = onApplyStatusBarInsets
    )

    val showSpaceHud by remember(hudState) {
        derivedStateOf { hudState.snapshot.openProgress < 0.85f }
    }
    val showPagesHud by remember(hudState) {
        derivedStateOf { hudState.snapshot.openProgress > 0.15f }
    }
    val hudProvider = remember(hudState) { { hudState.snapshot } }

    if (tier !is AppTier.Canvas) {
        if (showSpaceHud) {
            spaceHudContent(hudProvider)
        }
        if (showPagesHud && hasTargetJournal) {
            pagesHudContent(hudProvider)
        }
    }
}

/**
 * 3-Layer Unified True-3D Architecture:
 * - Layer 1: Full-screen OpenGL ES 3.0+ Unified 3D Scene (Paper3DTextureView) hosting Shelf,
 *            5-node procedural Hardbound Books, 24x2 Dynamic Curling Pages, and 3D Plane Grid
 *            in ONE continuous world coordinate space.
 * - Layer 2: Seamless 2D Low-Latency Drawing Canvas (CanvasScreen / DrawingSurfaceView) activated
 *            on exact 1:1 pixel alignment (d = H_w / (2*tan(fov/2))), pausing 3D rendering while drawing.
 * - Layer 3: Transparent Compose Floating HUD Overlays (SpaceHudOverlay & PagesHudOverlay) with
 *            zero center-viewport touch interception.
 */
@Composable
private fun InkPaperAppRoot(
    viewModel: InkPaperViewModel = viewModel()
) {
    LocalHudRecompositionTracker.current?.invoke("InkPaperAppRoot")
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    val tier by viewModel.tier.collectAsStateWithLifecycle()
    val journals by viewModel.activeJournals.collectAsStateWithLifecycle()
    val journalPageCounts by viewModel.journalPageCounts.collectAsStateWithLifecycle()
    val targetJournalId by viewModel.targetJournalId.collectAsStateWithLifecycle()
    val targetJournalPages by viewModel.targetJournalPages.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    val hudState = remember { SceneHudStateHolder() }
    var shelfCoverMenuToken by remember { mutableStateOf(0) }
    var renderErrorMessage by remember { mutableStateOf<String?>(null) }
    var skipCanvasExitFade by remember { mutableStateOf(false) }
    var isLiveCanvasPinchExitActive by remember { mutableStateOf(false) }
    val isSyncBusy by remember(viewModel) {
        viewModel.syncOperationState.map { it != null }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = false)
    var settingsSyncFeedback by remember { mutableStateOf<SettingsSyncFeedback?>(null) }
    var settingsSyncFeedbackSeq by remember { mutableLongStateOf(0L) }
    var awaitingSettingsSyncFeedback by remember { mutableStateOf(false) }
    var lastObservedSyncType by remember { mutableStateOf<SyncOperationType?>(null) }

    LaunchedEffect(viewModel) {
        viewModel.syncOperationState
            .map { it?.type }
            .distinctUntilChanged()
            .collect { activeType ->
                if (activeType != null) {
                    lastObservedSyncType = activeType
                    awaitingSettingsSyncFeedback = true
                    settingsSyncFeedback = null
                }
            }
    }

    // Single Unified 3D Scene Controller + TextureView EGL Host
    var paper3DViewRef by remember { mutableStateOf<Paper3DTextureView?>(null) }

    val sceneController = remember {
        lateinit var controller: Unified3DSceneController
        var lastReportedShelfJournalId: String? = null
        controller = Unified3DSceneController(
            onHudSnapshotChanged = { snap ->
                mainHandler.post {
                    if (hudState.snapshot != snap) {
                        hudState.snapshot = snap
                    }
                    val nextJournalId = resolveFocusedShelfJournalId(snap, controller.activeJournalId)
                    if (nextJournalId != lastReportedShelfJournalId) {
                        lastReportedShelfJournalId = nextJournalId
                        viewModel.setFocusedShelfJournalId(nextJournalId)
                    }
                }
            },
            onJournalOpened = { journalId ->
                mainHandler.post {
                    shelfCoverMenuToken = 0
                    viewModel.openJournalPages(journalId)
                }
            },
            onReturnedToShelf = {
                mainHandler.post { viewModel.backToSpace() }
            },
            onCanvasAligned = { journalId, pageId ->
                mainHandler.post {
                    shelfCoverMenuToken = 0
                    paper3DViewRef?.pauseRendering()
                    viewModel.openPageCanvas(journalId, pageId)
                }
            },
            onCanvasZoomOutSettled = {
                mainHandler.post {
                    viewModel.flushDeferredQuickNoteDraftCleanup()
                }
            },
            onFocusedCoverBadgeTapped = { _ ->
                mainHandler.post {
                    if (viewModel.tier.value is AppTier.Space && hudState.snapshot.openProgress < 0.15f) {
                        shelfCoverMenuToken++
                    }
                }
            },
            onGridPageReordered = { journalId, pageId, targetIndex ->
                mainHandler.post { viewModel.movePageToIndex(journalId, pageId, targetIndex) }
            },
            onGridPagesOrderCommitted = { journalId, orderedPageIds ->
                mainHandler.post { viewModel.reorderPages(journalId, orderedPageIds) }
            },
            onShelfJournalReordered = { journalId, targetIndex ->
                mainHandler.post { viewModel.moveJournalToIndex(journalId, targetIndex) }
            },
            onRequestCreateNewPage = { journalId, insertAfterIndex ->
                mainHandler.post {
                    viewModel.createNewPage(
                        journalId = journalId,
                        openImmediately = false,
                        insertAfterIndex = insertAfterIndex,
                        onCreated = { createdPage ->
                            controller.onNewPageCreatedForFan(createdPage.id)
                        }
                    )
                }
            },
            onJournalLastPageChanged = { journalId, pageIndex ->
                mainHandler.post {
                    viewModel.rememberJournalLastPage(journalId, pageIndex)
                }
            },
            onCrossJournalPagesDropped = { sourceJournalId, pageIds, targetJournalId ->
                mainHandler.post {
                    dispatchCrossJournalPagesDropped(
                        viewModel = viewModel,
                        sourceJournalId = sourceJournalId,
                        pageIds = pageIds,
                        targetJournalId = targetJournalId,
                        invalidateCover = { journalId -> paper3DViewRef?.lodTextures?.invalidateCover(journalId) },
                        requestRender = { paper3DViewRef?.requestRender() }
                    )
                }
            },
            onHapticTick = {
                mainHandler.post {
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                }
            },
            onRequestFrame = {
                paper3DViewRef?.requestRender()
            }
        )
        controller
    }

    val paper3DView = remember(context) {
        Paper3DTextureView(
            context = context,
            controller = sceneController,
            parsePageContent = { json -> viewModel.repository.parsePageContent(json) },
            onRenderErrorChanged = { err ->
                mainHandler.post { renderErrorMessage = err }
            }
        ).also { paper3DViewRef = it }
    }

    // Zero-latency page feed: observe ONLY the active OR currently focused shelf journal's pages
    // via indexed journalId query so two-finger pinch-open from Shelf has pages ready on frame 0
    // without loading or filtering unrelated journals.
    val shelfTargetJournalId by remember(sceneController, hudState) {
        derivedStateOf {
            resolveFocusedShelfJournalId(hudState.snapshot, sceneController.activeJournalId)
        }
    }
    LaunchedEffect(shelfTargetJournalId) {
        viewModel.setFocusedShelfJournalId(shelfTargetJournalId)
    }

    val currentTargetJournalId = targetJournalId
        ?: (tier as? AppTier.Pages)?.journalId
        ?: (tier as? AppTier.Canvas)?.journalId
        ?: shelfTargetJournalId

    val currentTargetPages = remember(targetJournalPages, currentTargetJournalId) {
        if (currentTargetJournalId != null && targetJournalPages.firstOrNull()?.journalId == currentTargetJournalId) {
            targetJournalPages
        } else {
            emptyList()
        }
    }

    LaunchedEffect(viewModel, sceneController) {
        viewModel.settings
            .map { it.journalLastPageIndices }
            .distinctUntilChanged()
            .collect { indices ->
                sceneController.seedRememberedPageIndices(indices)
            }
    }

    LaunchedEffect(
        tier,
        isLiveCanvasPinchExitActive,
        journals,
        currentTargetPages,
        currentTargetJournalId,
        journalPageCounts
    ) {
        sceneController.updateData(
            newJournals = journals,
            newPages = currentTargetPages,
            currentJournalId = currentTargetJournalId,
            pageCounts = journalPageCounts,
            requestFrame = shouldRequestSceneFrameOnDataUpdate(tier, isLiveCanvasPinchExitActive)
        )
    }

    // Keep 3D state machine synchronized if ViewModel tier changes programmatically
    // (e.g. creating a new journal, jumping directly from Global Search, cold-start resume, or exiting Canvas)
    LaunchedEffect(tier) {
        when (val t = tier) {
            is AppTier.Canvas -> {
                shelfCoverMenuToken = 0
                skipCanvasExitFade = false
                isLiveCanvasPinchExitActive = false
                paper3DView.pauseRendering()
                sceneController.syncToCanvasSession(t.journalId, t.pageId)
            }
            is AppTier.Pages -> {
                shelfCoverMenuToken = 0
                paper3DView.resumeRendering()
                if (!sceneController.shouldSkipOpenJournalForPages(t.journalId)) {
                    sceneController.openJournal(t.journalId, preferGrid = false)
                }
            }
            is AppTier.Space -> {
                paper3DView.resumeRendering()
                if (sceneController.mode != SceneMode.SHELF) {
                    sceneController.backToShelf()
                }
            }
        }
    }

    // Suspend EGL render loop cleanly in background and flush pending canvas edits
    DisposableEffect(lifecycleOwner, paper3DView, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    viewModel.flushPendingPageSave()
                    viewModel.flushDeferredQuickNoteDraftCleanup()
                    paper3DView.pauseRendering()
                }
                Lifecycle.Event.ON_STOP -> {
                    viewModel.flushPendingPageSave()
                    viewModel.flushDeferredQuickNoteDraftCleanup()
                }
                Lifecycle.Event.ON_RESUME -> {
                    if (viewModel.tier.value !is AppTier.Canvas) {
                        paper3DView.resumeRendering()
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // Status bar / navigation bar icon tinting is handled via LaunchedEffect(useDarkStatusIcons)
    // inside SceneHudVisibilityHost so per-frame HUD updates never re-run WindowCompat side effects.

    val backupExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        if (uri != null) {
            openBackupExportStreamOrNotify(
                openStream = { context.contentResolver.openOutputStream(uri) },
                onStreamReady = { out ->
                    lastObservedSyncType = SyncOperationType.BACKUP_EXPORT
                    awaitingSettingsSyncFeedback = true
                    settingsSyncFeedback = null
                    viewModel.exportInkPaperBackup(out)
                },
                onError = { message ->
                    settingsSyncFeedback = SettingsSyncFeedback(
                        type = SettingsSyncFeedbackType.ERROR,
                        message = message,
                        id = ++settingsSyncFeedbackSeq
                    )
                    viewModel.showUserMessage(message)
                }
            )
        }
    }

    val backupImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            openBackupImportStreamOrNotify(
                openStream = { context.contentResolver.openInputStream(uri) },
                onStreamReady = { input ->
                    lastObservedSyncType = SyncOperationType.BACKUP_IMPORT
                    awaitingSettingsSyncFeedback = true
                    settingsSyncFeedback = null
                    viewModel.importInkPaperBackup(input)
                },
                onError = { message ->
                    settingsSyncFeedback = SettingsSyncFeedback(
                        type = SettingsSyncFeedbackType.ERROR,
                        message = message,
                        id = ++settingsSyncFeedbackSeq
                    )
                    viewModel.showUserMessage(message)
                }
            )
        }
    }

    var lastHandledRestoreInvalidationVersion by remember { mutableStateOf(0L) }
    LaunchedEffect(viewModel, paper3DView) {
        viewModel.backupRestoreTextureInvalidation.collect { event ->
            if (event != null && event.version > lastHandledRestoreInvalidationVersion) {
                lastHandledRestoreInvalidationVersion = event.version
                dispatchBackupRestoreTextureInvalidation(
                    event = event,
                    fallbackJournalIds = viewModel.activeJournals.value.map { it.id },
                    fallbackPageIds = viewModel.targetJournalPages.value.map { it.id },
                    invalidateCover = { journalId -> paper3DView.lodTextures.invalidateCover(journalId) },
                    invalidatePage = { pageId -> paper3DView.lodTextures.invalidatePage(pageId) },
                    requestRender = { paper3DView.requestRender() }
                )
            }
        }
    }

    LaunchedEffect(Unit) {
        viewModel.snackbarEvent.collect { event ->
            val syncInProgress = viewModel.syncOperationState.value != null
            if ((awaitingSettingsSyncFeedback || syncInProgress) && event.actionLabel == null) {
                val feedbackType = classifySettingsSyncFeedbackType(
                    context = context,
                    message = event.message,
                    operationType = viewModel.syncOperationState.value?.type ?: lastObservedSyncType
                )
                settingsSyncFeedback = SettingsSyncFeedback(
                    type = feedbackType,
                    message = event.message,
                    id = ++settingsSyncFeedbackSeq
                )
                if (!syncInProgress &&
                    viewModel.pendingRestore.value == null &&
                    viewModel.pendingWebDavOverwrite.value == null
                ) {
                    awaitingSettingsSyncFeedback = false
                }
            }
            val result = snackbarHostState.showSnackbar(
                message = event.message,
                actionLabel = event.actionLabel,
                withDismissAction = event.actionLabel != null,
                duration = if (event.actionLabel != null) SnackbarDuration.Long else SnackbarDuration.Short
            )
            if (result == SnackbarResult.ActionPerformed) {
                event.onAction?.invoke()
            }
        }
    }

    var pendingSaveAsExport by remember { mutableStateOf<ExportResultEvent?>(null) }
    val exportSaveAsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { uri ->
        val target = pendingSaveAsExport
        pendingSaveAsExport = null
        if (uri != null && target != null) {
            openExportSaveAsStreamOrNotify(
                openStream = { context.contentResolver.openOutputStream(uri) },
                onStreamReady = { out -> viewModel.saveExportFileToStream(target, out) },
                onError = { message -> viewModel.showUserMessage(message) }
            )
        }
    }
    val launchExportSaveAs = remember(exportSaveAsLauncher, viewModel, context) {
        { event: ExportResultEvent ->
            pendingSaveAsExport = event
            runCatching {
                exportSaveAsLauncher.launch(event.file.name)
            }.onFailure {
                pendingSaveAsExport = null
                viewModel.showUserMessage(context.getString(R.string.export_save_fallback_launch_failed))
            }
            Unit
        }
    }

    LaunchedEffect(Unit) {
        viewModel.exportEvent.collect { event ->
            when (event.action) {
                ExportAction.SHARE -> {
                    runCatching {
                        val uri = FileProvider.getUriForFile(
                            context,
                            "${context.packageName}.fileprovider",
                            event.file
                        )
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = event.mimeType
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(
                            Intent.createChooser(
                                shareIntent,
                                context.getString(R.string.export_share_chooser_title, event.label)
                            )
                        )
                    }.onFailure {
                        viewModel.onExportShareFailed(event)
                    }
                }
                ExportAction.SAVE_TO_GALLERY -> {
                    val galleryResult = withContext(Dispatchers.IO) {
                        saveExportImageToGallery(context, event)
                    }
                    galleryResult.onSuccess {
                        viewModel.showUserMessage(context.getString(R.string.export_saved_to_gallery))
                    }.onFailure {
                        launchExportSaveAs(event)
                    }
                }
                ExportAction.COPY_TO_CLIPBOARD -> {
                    copyExportImageToClipboard(context, event)
                        .onSuccess {
                            viewModel.showUserMessage(context.getString(R.string.export_copied_to_clipboard))
                        }
                        .onFailure {
                            viewModel.showUserMessage(context.getString(R.string.export_copy_failed))
                        }
                }
            }
        }
    }

    val activeJournal = remember(journals, currentTargetJournalId) {
        journals.firstOrNull { it.id == currentTargetJournalId }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // =========================================================================
        // LAYER 1: UNIFIED OPENGL ES 3.0+ 3D SCENE (TextureView, Always Mounted)
        // =========================================================================
        AndroidView(
            factory = { paper3DView },
            modifier = Modifier.fillMaxSize()
        )

        // =========================================================================
        // LAYER 3: TRANSPARENT FLOATING COMPOSE HUD OVERLAYS (Zero Center Blocking)
        // =========================================================================
        SceneHudVisibilityHost(
            tier = tier,
            hudState = hudState,
            hasTargetJournal = currentTargetJournalId != null,
            spaceHudContent = { hudProvider ->
                SpaceHudHost(
                    viewModel = viewModel,
                    hudProvider = hudProvider,
                    coverMenuRequestToken = shelfCoverMenuToken,
                    onCoverMenuRequestConsumed = { consumedToken ->
                        if (shelfCoverMenuToken == consumedToken) {
                            shelfCoverMenuToken = 0
                        }
                    },
                    journals = journals,
                    journalPageCounts = journalPageCounts,
                    sceneController = sceneController,
                    paper3DView = paper3DView,
                    onTriggerBackupExport = {
                        backupExportLauncher.launch("InkPaper_Backup_${System.currentTimeMillis() / 1000}.inkpaper")
                    },
                    onTriggerBackupImport = {
                        backupImportLauncher.launch(arrayOf("*/*"))
                    },
                    isSyncBusy = isSyncBusy,
                    syncFeedback = settingsSyncFeedback,
                    onDismissSyncFeedback = { settingsSyncFeedback = null },
                    onSyncActionStarted = { opType ->
                        lastObservedSyncType = opType
                        awaitingSettingsSyncFeedback = true
                        settingsSyncFeedback = null
                    }
                )
            },
            pagesHudContent = { hudProvider ->
                val resolvedTargetJournalId = currentTargetJournalId ?: return@SceneHudVisibilityHost
                PagesHudHost(
                    viewModel = viewModel,
                    hudProvider = hudProvider,
                    targetJournalId = resolvedTargetJournalId,
                    journal = activeJournal,
                    pages = currentTargetPages,
                    allJournals = journals,
                    sceneController = sceneController,
                    paper3DView = paper3DView,
                    onTriggerBackupExport = {
                        backupExportLauncher.launch("InkPaper_Backup_${System.currentTimeMillis() / 1000}.inkpaper")
                    },
                    onTriggerBackupImport = {
                        backupImportLauncher.launch(arrayOf("*/*"))
                    },
                    isSyncBusy = isSyncBusy,
                    syncFeedback = settingsSyncFeedback,
                    onDismissSyncFeedback = { settingsSyncFeedback = null },
                    onSyncActionStarted = { opType ->
                        lastObservedSyncType = opType
                        awaitingSettingsSyncFeedback = true
                        settingsSyncFeedback = null
                    }
                )
            }
        )

        // =========================================================================
        // LAYER 2: 2D LOW-LATENCY DRAWING CANVAS (Pixel-Aligned 3D <-> 2D Handoff)
        // =========================================================================
        AnimatedVisibility(
            visible = tier is AppTier.Canvas,
            enter = fadeIn(tween(110)),
            exit = if (skipCanvasExitFade) ExitTransition.None else fadeOut(tween(110)),
            modifier = Modifier.fillMaxSize()
        ) {
            val canvasTier = tier as? AppTier.Canvas
            if (canvasTier != null) {
                CanvasLayerHost(
                    viewModel = viewModel,
                    canvasTier = canvasTier,
                    fallbackTargetPages = currentTargetPages,
                    paper3DView = paper3DView,
                    sceneController = sceneController,
                    onSkipExitFadeChanged = { skip -> skipCanvasExitFade = skip },
                    onLivePinchExitActiveChanged = { active -> isLiveCanvasPinchExitActive = active }
                )
            }
        }

        // GPU / EGL / Shader initialization failure recovery overlay
        val activeRenderError = renderErrorMessage
        if (activeRenderError != null && tier !is AppTier.Canvas) {
            RenderErrorRecoveryOverlay(
                errorMessage = activeRenderError,
                onRetry = { paper3DView.retryInitialization() },
                onExit = { (context as? Activity)?.finish() },
                modifier = Modifier.fillMaxSize()
            )
        }

        GlobalOverlayHost(
            viewModel = viewModel,
            onLaunchSaveAs = launchExportSaveAs
        )

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .hudHorizontalSafePadding()
                .padding(bottom = 12.dp)
        )
    }
}

@Composable
internal fun SpaceHudHost(
    viewModel: InkPaperViewModel,
    hudProvider: () -> SceneHudSnapshot,
    coverMenuRequestToken: Int,
    onCoverMenuRequestConsumed: (Int) -> Unit,
    journals: List<JournalEntity>,
    journalPageCounts: Map<String, Int>,
    sceneController: Unified3DSceneController,
    paper3DView: Paper3DTextureView,
    onTriggerBackupExport: () -> Unit,
    onTriggerBackupImport: () -> Unit,
    isSyncBusy: Boolean = false,
    syncFeedback: SettingsSyncFeedback? = null,
    onDismissSyncFeedback: () -> Unit = {},
    onSyncActionStarted: (SyncOperationType) -> Unit = {}
) {
    LocalHudRecompositionTracker.current?.invoke("SpaceHudHost")
    val trashedJournals by viewModel.trashedJournals.collectAsStateWithLifecycle()
    val searchResults by viewModel.searchResults.collectAsStateWithLifecycle()
    val searchTotalCount by viewModel.searchTotalCount.collectAsStateWithLifecycle()
    val isSearching by viewModel.isSearching.collectAsStateWithLifecycle()
    val resolvedSearchQuery by viewModel.resolvedSearchQuery.collectAsStateWithLifecycle()
    val isSearchLoadingMore by viewModel.isSearchLoadingMore.collectAsStateWithLifecycle()
    val searchError by viewModel.searchError.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    var editingJournalPages by remember { mutableStateOf<List<PageEntity>>(emptyList()) }
    val editingJournalPagesCoordinator = remember { EditingJournalPagesRequestCoordinator() }

    SpaceHudOverlay(
        hudProvider = hudProvider,
        coverMenuRequestToken = coverMenuRequestToken,
        onCoverMenuRequestConsumed = onCoverMenuRequestConsumed,
        journals = journals,
        trashedJournals = trashedJournals,
        journalPageCounts = journalPageCounts,
        searchResults = searchResults,
        searchTotalCount = searchTotalCount,
        isSearching = isSearching,
        resolvedSearchQuery = resolvedSearchQuery,
        isSearchLoadingMore = isSearchLoadingMore,
        searchError = searchError,
        onSearchQueryChanged = { viewModel.updateSearchQuery(it) },
        onLoadMoreSearchResults = { viewModel.loadMoreSearchResults() },
        onRetrySearch = { viewModel.retrySearch() },
        settings = settings,
        onSelectJournalFromSearch = { jId ->
            sceneController.openJournal(jId, preferGrid = false)
        },
        onOpenFocusedJournalGrid = { jId ->
            sceneController.openJournal(jId, preferGrid = true)
        },
        onOpenPageDirect = { jId, pId ->
            paper3DView.resumeRendering()
            sceneController.openJournalAndZoomToPage(jId, pId)
        },
        onCreateJournal = { t, ct, cv, tmpl ->
            viewModel.createJournal(t, ct, cv, tmpl)
        },
        onCreateJournalWithMeta = { t, ct, cv, tmpl, scale, offX, offY, showTitle ->
            viewModel.createJournal(
                title = t,
                coverType = ct,
                coverValue = cv,
                template = tmpl,
                coverCropScale = scale,
                coverCropOffsetX = offX,
                coverCropOffsetY = offY,
                coverShowTitle = showTitle
            )
        },
        onCreateJournalWithFullMeta = { t, ct, cv, tmpl, scale, offX, offY, showTitle, spineColorArgb ->
            viewModel.createJournal(
                title = t,
                coverType = ct,
                coverValue = cv,
                template = tmpl,
                coverCropScale = scale,
                coverCropOffsetX = offX,
                coverCropOffsetY = offY,
                coverShowTitle = showTitle,
                coverSpineColorArgb = spineColorArgb
            )
        },
        onCreatePageWithPhotoInJournal = { jId, uri ->
            viewModel.createPageWithPhoto(jId, uri, openImmediately = true)
        },
        onCreatePageWithCameraPhotoInJournal = { jId, uri, onFinished ->
            viewModel.createPageWithPhoto(jId, uri, openImmediately = true, onImportFinished = onFinished)
        },
        onShowUserMessage = { message -> viewModel.showUserMessage(message) },
        onQuickCreateTextPageInJournal = { jId ->
            viewModel.createQuickNotePage(jId)
        },
        onCreatePageWithNoteInJournal = { jId, text, style ->
            val targetTemplate = PaperTemplate.entries.firstOrNull {
                it.name == journals.firstOrNull { j -> j.id == jId }?.defaultTemplate
            } ?: PaperTemplate.PURE_WHITE
            val defaultNoteColor = resolveHighContrastNoteInkColor(
                PaperRenderer.getPaperBaseColor(targetTemplate)
            )
            viewModel.createPageWithNote(
                journalId = jId,
                text = text,
                fontStyle = style,
                colorArgb = defaultNoteColor,
                fontSizeSp = 24f,
                backgroundTintArgb = 0x00000000L,
                openImmediately = true
            )
        },
        onUpdateJournal = { j, t, ct, cv ->
            viewModel.updateJournal(j, t, ct, cv)
            paper3DView.lodTextures.invalidateCover(j.id)
            paper3DView.requestRender()
        },
        onUpdateJournalWithTemplate = { j, t, ct, cv, tmpl ->
            viewModel.updateJournal(j, t, ct, cv, tmpl)
            paper3DView.lodTextures.invalidateCover(j.id)
            paper3DView.requestRender()
        },
        onUpdateJournalWithMeta = { j, t, ct, cv, tmpl, scale, offX, offY, showTitle ->
            viewModel.updateJournal(
                journal = j,
                newTitle = t,
                newCoverType = ct,
                newCoverValue = cv,
                newTemplate = tmpl,
                newCoverCropScale = scale,
                newCoverCropOffsetX = offX,
                newCoverCropOffsetY = offY,
                newCoverShowTitle = showTitle
            )
            paper3DView.lodTextures.invalidateCover(j.id)
            paper3DView.requestRender()
        },
        onUpdateJournalWithFullMeta = { j, t, ct, cv, tmpl, scale, offX, offY, showTitle, spineColorArgb ->
            viewModel.updateJournal(
                journal = j,
                newTitle = t,
                newCoverType = ct,
                newCoverValue = cv,
                newTemplate = tmpl,
                newCoverCropScale = scale,
                newCoverCropOffsetX = offX,
                newCoverCropOffsetY = offY,
                newCoverShowTitle = showTitle,
                newCoverSpineColorArgb = spineColorArgb
            )
            paper3DView.lodTextures.invalidateCover(j.id)
            paper3DView.requestRender()
        },
        onRenameJournal = { j, newTitle ->
            viewModel.renameJournal(j, newTitle)
            paper3DView.lodTextures.invalidateCover(j.id)
            paper3DView.requestRender()
        },
        editingJournalPages = editingJournalPages,
        onRequestJournalPages = { jId ->
            editingJournalPagesCoordinator.request(
                journalId = jId,
                clearPages = { editingJournalPages = emptyList() },
                loader = { targetId, onLoaded ->
                    viewModel.loadPagesForJournalOnce(targetId, onLoaded)
                },
                applyPages = { loaded -> editingJournalPages = loaded }
            )
        },
        onRenderPageAsCover = { page, onSaved ->
            viewModel.renderPageAsCover(page, onSaved)
        },
        onDuplicateJournal = { j -> viewModel.duplicateJournal(j) },
        onExportJournalPdf = { j, spread -> viewModel.exportJournalPdf(j, spread) },
        onMoveJournalOrder = { id, delta -> viewModel.moveJournalOrder(id, delta) },
        onTrashJournal = { j -> viewModel.moveJournalToTrash(j) },
        onRestoreJournal = { j -> viewModel.restoreJournalFromTrash(j) },
        onPermanentDeleteJournal = { j -> viewModel.permanentlyDeleteJournal(j) },
        onImportCustomCover = { uri, cb -> viewModel.importCustomCoverPhoto(uri, cb) },
        onImportCameraCover = { uri, cb, cleanup ->
            viewModel.importCustomCoverPhoto(uri, cb, onImportFinished = cleanup)
        },
        onReportSafeAreaRatios = { topR, botR ->
            sceneController.setShelfSafeAreaRatios(topR, botR)
        },
        onTogglePalmRejection = { viewModel.setPalmRejection(it) },
        onToggleRewind = { viewModel.setRewindGesture(it) },
        onToggleSmartShape = { viewModel.setSmartShape(it) },
        onToggleBarrelEraser = { viewModel.setStylusBarrelEraser(it) },
        onSelectStylusPreset = { viewModel.setStylusPreset(it) },
        onTriggerBackupExport = onTriggerBackupExport,
        onTriggerBackupImport = onTriggerBackupImport,
        onUploadWebDav = { u, usr, pw ->
            onSyncActionStarted(SyncOperationType.WEBDAV_UPLOAD)
            viewModel.syncUploadWebDav(u, usr, pw)
        },
        onDownloadWebDav = { u, usr, pw ->
            onSyncActionStarted(SyncOperationType.WEBDAV_DOWNLOAD)
            viewModel.syncDownloadWebDav(u, usr, pw)
        },
        onTestWebDav = { u, usr, pw ->
            onSyncActionStarted(SyncOperationType.WEBDAV_TEST)
            viewModel.testWebDavConnection(u, usr, pw)
        },
        isSyncBusy = isSyncBusy,
        syncFeedback = syncFeedback,
        onDismissSyncFeedback = onDismissSyncFeedback
    )
}

@Composable
internal fun PagesHudHost(
    viewModel: InkPaperViewModel,
    hudProvider: () -> SceneHudSnapshot,
    targetJournalId: String,
    journal: JournalEntity?,
    pages: List<PageEntity>,
    allJournals: List<JournalEntity>,
    sceneController: Unified3DSceneController,
    paper3DView: Paper3DTextureView,
    onTriggerBackupExport: () -> Unit,
    onTriggerBackupImport: () -> Unit,
    isSyncBusy: Boolean = false,
    syncFeedback: SettingsSyncFeedback? = null,
    onDismissSyncFeedback: () -> Unit = {},
    onSyncActionStarted: (SyncOperationType) -> Unit = {}
) {
    LocalHudRecompositionTracker.current?.invoke("PagesHudHost")
    val searchResults by viewModel.searchResults.collectAsStateWithLifecycle()
    val searchTotalCount by viewModel.searchTotalCount.collectAsStateWithLifecycle()
    val isSearching by viewModel.isSearching.collectAsStateWithLifecycle()
    val resolvedSearchQuery by viewModel.resolvedSearchQuery.collectAsStateWithLifecycle()
    val isSearchLoadingMore by viewModel.isSearchLoadingMore.collectAsStateWithLifecycle()
    val searchError by viewModel.searchError.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()

    PagesHudOverlay(
        hudProvider = hudProvider,
        journal = journal,
        pages = pages,
        allJournals = allJournals,
        searchResults = searchResults,
        searchTotalCount = searchTotalCount,
        isSearching = isSearching,
        resolvedSearchQuery = resolvedSearchQuery,
        isSearchLoadingMore = isSearchLoadingMore,
        searchError = searchError,
        onSearchQueryChanged = { viewModel.updateSearchQuery(it) },
        onLoadMoreSearchResults = { viewModel.loadMoreSearchResults() },
        onRetrySearch = { viewModel.retrySearch() },
        settings = settings,
        parsePageContent = viewModel.repository::parsePageContentAsync,
        onBackToShelf = { sceneController.backToShelf() },
        onRenameJournal = { j, newTitle ->
            viewModel.renameJournal(j, newTitle)
            paper3DView.lodTextures.invalidateCover(j.id)
            paper3DView.requestRender()
        },
        onToggleGridAndFan = { sceneController.toggleGridAndFanMode() },
        onSetMultiSelect = { sceneController.setMultiSelectEnabled(it) },
        onScrollToFanPage = { idx -> sceneController.scrollToFanPage(idx) },
        onOpenJournal = { jId -> sceneController.openJournal(jId, preferGrid = false) },
        onOpenPageDirect = { jId, pId ->
            paper3DView.resumeRendering()
            sceneController.openJournalAndZoomToPage(jId, pId)
        },
        onCreatePageAfter = { insertIdx, onCreated ->
            viewModel.createNewPage(
                journalId = targetJournalId,
                openImmediately = false,
                insertAfterIndex = insertIdx,
                onCreated = onCreated
            )
        },
        onCreatePageWithPhoto = { uri ->
            viewModel.createPageWithPhoto(targetJournalId, uri, openImmediately = true)
        },
        onCreatePageWithCameraPhoto = { uri, onFinished ->
            viewModel.createPageWithPhoto(targetJournalId, uri, openImmediately = true, onImportFinished = onFinished)
        },
        onShowUserMessage = { message -> viewModel.showUserMessage(message) },
        onQuickCreateTextPage = {
            viewModel.createQuickNotePage(targetJournalId)
        },
        onCreatePageWithNote = { text, style ->
            val targetTemplate = PaperTemplate.entries.firstOrNull {
                it.name == journal?.defaultTemplate
            } ?: PaperTemplate.PURE_WHITE
            val defaultNoteColor = resolveHighContrastNoteInkColor(
                PaperRenderer.getPaperBaseColor(targetTemplate)
            )
            viewModel.createPageWithNote(
                journalId = targetJournalId,
                text = text,
                fontStyle = style,
                colorArgb = defaultNoteColor,
                fontSizeSp = 24f,
                backgroundTintArgb = 0x00000000L,
                openImmediately = true
            )
        },
        onDuplicatePage = { pg -> viewModel.duplicatePage(pg) },
        onDuplicatePageWithCallback = { pg, onCreated ->
            viewModel.duplicatePage(pg, onCreated = onCreated)
        },
        onFocusPageWhenAvailable = { pageId ->
            sceneController.requestFocusPageWhenAvailable(pageId)
        },
        onSetPageAsJournalCover = { j, pg ->
            viewModel.setPageAsJournalCover(j, pg) {
                paper3DView.lodTextures.invalidateCover(j.id)
                paper3DView.requestRender()
            }
        },
        onDuplicatePages = { list -> viewModel.duplicatePages(list) },
        onDeletePage = { pg -> viewModel.deletePage(pg) },
        onDeletePages = { list -> viewModel.deletePages(list) },
        onReorderPage = { pid, delta -> viewModel.reorderPage(targetJournalId, pid, delta) },
        onMovePageToJournal = { pg, dest ->
            viewModel.movePageToJournal(pg.id, dest.id)
            paper3DView.lodTextures.invalidateCover(pg.journalId)
            paper3DView.lodTextures.invalidateCover(dest.id)
            paper3DView.requestRender()
        },
        onMovePagesToJournal = { list, dest ->
            viewModel.movePagesToJournal(list, dest)
            list.map { it.journalId }.distinct().forEach { srcId ->
                paper3DView.lodTextures.invalidateCover(srcId)
            }
            paper3DView.lodTextures.invalidateCover(dest.id)
            paper3DView.requestRender()
        },
        onApplyTemplate = { pageId, tmpl, whole ->
            viewModel.applyPaperTemplate(pageId, tmpl, whole)
            paper3DView.lodTextures.invalidatePage(pageId)
        },
        onToggleGrain = { pageId, enabled ->
            viewModel.togglePageGrain(pageId, enabled)
            paper3DView.lodTextures.invalidatePage(pageId)
        },
        onSetPageTint = { pageId, tint ->
            viewModel.setPageBackgroundTint(pageId, tint)
            paper3DView.lodTextures.invalidatePage(pageId)
        },
        onExportPageImage = { pg, asPng, trans -> viewModel.exportPageEntity(pg, asPng, trans) },
        onExportPageImageWithAction = { pg, asPng, trans, action ->
            viewModel.exportPageEntity(pg, asPng, trans, action)
        },
        onExportPdf = { j, spread -> viewModel.exportJournalPdf(j, spread) },
        onReportSafeAreaRatios = { topR, botR ->
            sceneController.setPagesSafeAreaRatios(topR, botR)
        },
        onTogglePalmRejection = { viewModel.setPalmRejection(it) },
        onToggleRewind = { viewModel.setRewindGesture(it) },
        onToggleSmartShape = { viewModel.setSmartShape(it) },
        onToggleBarrelEraser = { viewModel.setStylusBarrelEraser(it) },
        onSelectStylusPreset = { viewModel.setStylusPreset(it) },
        onTriggerBackupExport = onTriggerBackupExport,
        onTriggerBackupImport = onTriggerBackupImport,
        onUploadWebDav = { u, usr, pw ->
            onSyncActionStarted(SyncOperationType.WEBDAV_UPLOAD)
            viewModel.syncUploadWebDav(u, usr, pw)
        },
        onDownloadWebDav = { u, usr, pw ->
            onSyncActionStarted(SyncOperationType.WEBDAV_DOWNLOAD)
            viewModel.syncDownloadWebDav(u, usr, pw)
        },
        onTestWebDav = { u, usr, pw ->
            onSyncActionStarted(SyncOperationType.WEBDAV_TEST)
            viewModel.testWebDavConnection(u, usr, pw)
        },
        isSyncBusy = isSyncBusy,
        syncFeedback = syncFeedback,
        onDismissSyncFeedback = onDismissSyncFeedback
    )
}

@Composable
internal fun CanvasLayerHost(
    viewModel: InkPaperViewModel,
    canvasTier: AppTier.Canvas,
    fallbackTargetPages: List<PageEntity>,
    paper3DView: Paper3DTextureView,
    sceneController: Unified3DSceneController,
    onSkipExitFadeChanged: (Boolean) -> Unit,
    onLivePinchExitActiveChanged: (Boolean) -> Unit
) {
    LocalHudRecompositionTracker.current?.invoke("CanvasLayerHost")
    val activePageMetadata by viewModel.activePageMetadata.collectAsStateWithLifecycle()
    val canvasPageOrder by viewModel.canvasPageOrder.collectAsStateWithLifecycle()
    val liveContent by viewModel.livePageContent.collectAsStateWithLifecycle()
    val isPageLoading by viewModel.isPageLoading.collectAsStateWithLifecycle()
    val toolState by viewModel.toolState.collectAsStateWithLifecycle()
    val lassoClipboardStrokes by viewModel.lassoClipboardStrokes.collectAsStateWithLifecycle()
    val lassoClipboardPhotos by viewModel.lassoClipboardPhotos.collectAsStateWithLifecycle()
    val lassoClipboardNotes by viewModel.lassoClipboardNotes.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val canUndo by viewModel.canUndo.collectAsStateWithLifecycle()
    val canRedo by viewModel.canRedo.collectAsStateWithLifecycle()

    val resolvedPageIds = remember(canvasPageOrder, fallbackTargetPages, canvasTier.journalId) {
        if (canvasPageOrder.journalId == canvasTier.journalId && canvasPageOrder.pageIds.isNotEmpty()) {
            canvasPageOrder.pageIds
        } else {
            fallbackTargetPages.map { it.id }
        }
    }
    val currentIdx = remember(resolvedPageIds, canvasTier.pageId) {
        resolvedPageIds.indexOf(canvasTier.pageId).coerceAtLeast(0)
    }
    val total = resolvedPageIds.size.coerceAtLeast(1)
    val pageIndexLabel = remember(currentIdx, total) {
        "${currentIdx + 1} / $total"
    }
    val customPaletteBindings = remember(viewModel) {
        createMainCanvasCustomPaletteBindings(viewModel)
    }
    val exitCanvasToPagesWithDeferredCleanup: () -> Unit = remember(viewModel) {
        { viewModel.backToPages(deferEmptyQuickNoteCleanup = true) }
    }
    val livePinchExitCoordinator = remember(paper3DView, sceneController, viewModel) {
        MainCanvasLivePinchExitCoordinator(
            invalidatePageTexture = { pageId -> paper3DView.lodTextures.invalidatePage(pageId) },
            resume3DRendering = { paper3DView.resumeRendering() },
            pause3DRendering = { paper3DView.pauseRendering() },
            sceneController = sceneController,
            onSkipExitFadeChanged = onSkipExitFadeChanged,
            onBackToPages = exitCanvasToPagesWithDeferredCleanup,
            flushPendingPageSave = { viewModel.flushPendingPageSave() },
            onLivePinchExitActiveChanged = onLivePinchExitActiveChanged
        )
    }

    CanvasScreen(
        pageMetadata = activePageMetadata,
        pageIndexLabel = pageIndexLabel,
        content = liveContent,
        toolState = toolState,
        settings = settings,
        canUndo = canUndo,
        canRedo = canRedo,
        isPageLoading = isPageLoading,
        autoOpenNewNote = canvasTier.autoOpenNewNote,
        onConsumeAutoOpenNewNote = { viewModel.consumeAutoOpenNewNote() },
        autoEditPhotoId = canvasTier.autoEditPhotoId,
        onConsumeAutoEditPhotoId = { viewModel.consumeAutoEditPhotoId() },
        onBackToPages = {
            // Explicit close button / system back: retain smooth 110ms fade-out + 1f -> 0f zoom-out
            onSkipExitFadeChanged(false)
            onLivePinchExitActiveChanged(false)
            // Flush 350ms debounced save queue immediately before invalidating 3D LOD textures
            viewModel.flushPendingPageSave()
            // Writeback invalidation: re-bake updated strokes/notes/photos into 3D LOD GPU texture
            paper3DView.lodTextures.invalidatePage(canvasTier.pageId)
            sceneController.returnFromCanvas(canvasTier.journalId, canvasTier.pageId)
            paper3DView.resumeRendering()
            exitCanvasToPagesWithDeferredCleanup()
        },
        onPinchExitStart = {
            livePinchExitCoordinator.onStart(canvasTier.journalId, canvasTier.pageId)
        },
        onPinchExitUpdate = { sc, _, _ ->
            livePinchExitCoordinator.onUpdate(sc)
        },
        onPinchExitEnd = { committed, _, releaseZoomVelocity ->
            livePinchExitCoordinator.onEnd(committed, releaseZoomVelocity)
        },
        onCanvasAspectRatioChanged = { ratio ->
            viewModel.updateActiveCanvasAspectRatio(ratio)
        },
        onFlipPage = { delta ->
            paper3DView.lodTextures.invalidatePage(canvasTier.pageId)
            val targetIdx = currentIdx + delta
            resolvedPageIds.getOrNull(targetIdx)?.let { targetPageId ->
                sceneController.syncFanPageToPageId(targetPageId)
            }
            viewModel.navigateToAdjacentPage(delta)
        },
        onStrokeCompleted = { stroke -> viewModel.addStroke(stroke) },
        onSmartShapeStrokeCompleted = { rawStroke, snappedStroke ->
            viewModel.addStroke(stroke = snappedStroke, preSnapRawStroke = rawStroke)
        },
        onUndo = { viewModel.undo() },
        onRedo = { viewModel.redo() },
        onClearCanvas = { viewModel.clearPageStrokes() },
        onSelectTool = { viewModel.selectTool(it) },
        onToggleEraserSoftness = { viewModel.toggleEraserSoftness() },
        onSelectColor = { viewModel.selectColor(it) },
        onSelectPaletteIndex = { viewModel.selectPaletteGroup(it) },
        onSetTrayExpanded = { viewModel.setTrayExpanded(it) },
        onToggleSpreadMode = { viewModel.toggleSpreadMode() },
        onSetDrawingActive = { viewModel.setDrawingActive(it) },
        onSetColorMixerVisible = { viewModel.setColorMixerVisible(it) },
        onSaveFavoriteColor = { viewModel.addFavoriteColor(it) },
        onAddColorToCustomPalettePage = customPaletteBindings.onAddColorToCustomPalettePage,
        onReplaceCustomPaletteColor = customPaletteBindings.onReplaceCustomPaletteColor,
        onRemoveCustomPaletteColor = customPaletteBindings.onRemoveCustomPaletteColor,
        onCreateCustomPalettePage = customPaletteBindings.onCreateCustomPalettePage,
        onDeleteCustomPalettePage = customPaletteBindings.onDeleteCustomPalettePage,
        onMoveCustomPaletteSlotAcrossPages = customPaletteBindings.onMoveCustomPaletteSlotAcrossPages,
        onSmartShapeBanner = { viewModel.showSmartShapeFeedback(it) },
        onRewindDelta = { viewModel.updateRewindIndicator(it) },
        onLassoSelectionChanged = { viewModel.setLassoSelection(it) },
        onLassoPolygonCommitted = { polygon, wF, hF, noteTopSafeOffsetsNormY ->
            viewModel.selectStrokesByLassoPolygon(polygon, wF, hF, noteTopSafeOffsetsNormY)
        },
        onTapStampLassoAt = { nx, ny, sc, rot, px, py, aspectRatio ->
            viewModel.stampSelectedStrokesAt(nx, ny, sc, rot, px, py, aspectRatio)
        },
        onLassoTransformCommitted = { ids, dx, dy, sc, rot, px, py, aspectRatio ->
            viewModel.transformSelectedStrokes(ids, dx, dy, sc, rot, px, py, aspectRatio)
        },
        onDuplicateLasso = { viewModel.stampSelectedStrokes() },
        onDeleteLasso = { viewModel.deleteSelectedStrokes() },
        lassoClipboardCount = lassoClipboardStrokes.size + lassoClipboardPhotos.size + lassoClipboardNotes.size,
        onCutLassoToClipboard = { viewModel.cutSelectedStrokesToClipboard() },
        onCopyLassoToClipboard = { viewModel.copySelectedStrokesToClipboard() },
        onPasteLassoFromClipboard = { viewModel.pasteLassoClipboardStrokes() },
        onTogglePalmRejection = { viewModel.setPalmRejection(it) },
        onApplyTemplate = { tmpl, wholeJournal ->
            viewModel.applyPaperTemplate(canvasTier.pageId, tmpl, wholeJournal)
            paper3DView.lodTextures.invalidatePage(canvasTier.pageId)
        },
        onToggleGrain = { enabled ->
            viewModel.togglePageGrain(canvasTier.pageId, enabled)
            paper3DView.lodTextures.invalidatePage(canvasTier.pageId)
        },
        onTogglePaperGrain = { enabled, wholeJournal ->
            viewModel.togglePageGrain(canvasTier.pageId, enabled, wholeJournal)
            paper3DView.lodTextures.invalidatePage(canvasTier.pageId)
        },
        onSetPageBackgroundTint = { tint ->
            viewModel.setPageBackgroundTint(canvasTier.pageId, tint)
            paper3DView.lodTextures.invalidatePage(canvasTier.pageId)
        },
        onSetPageBackgroundTintWithScope = { tint, wholeJournal ->
            viewModel.setPageBackgroundTint(canvasTier.pageId, tint, wholeJournal)
            paper3DView.lodTextures.invalidatePage(canvasTier.pageId)
        },
        onAddCollagePhoto = { uri -> viewModel.addCollagePhoto(uri) },
        onUpdateCollagePhoto = { item -> viewModel.updateCollagePhoto(item) },
        onDeleteCollagePhoto = { id -> viewModel.deleteCollagePhoto(id) },
        onBringCollagePhotoToFront = { id -> viewModel.bringPhotoToFront(id) },
        onSendCollagePhotoToBack = { id -> viewModel.sendPhotoToBack(id) },
        onAddCameraPhoto = { uri, onFinished ->
            viewModel.addCollagePhoto(uri, onImportFinished = onFinished)
        },
        onShowUserMessage = { message -> viewModel.showUserMessage(message) },
        onSaveTextNote = { id, text, style, color, sizeSp, bg ->
            viewModel.addOrUpdateTextNote(id, text, style, color, sizeSp, bg)
        },
        onSaveTextNoteWithStyle = { id, text, style, color, sizeSp, bg, blockStyle ->
            viewModel.addOrUpdateTextNote(id, text, style, color, sizeSp, bg, blockStyle)
        },
        onToggleChecklistItem = { noteId, lineIndex ->
            viewModel.toggleChecklistNoteItem(noteId, lineIndex)
        },
        onMoveTextNote = { id, nx, ny -> viewModel.moveTextNote(id, nx, ny) },
        onDeleteTextNote = { id -> viewModel.deleteTextNote(id) },
        onExportImage = { asPng, transparent ->
            viewModel.exportCurrentPage(asPng, transparent)
        },
        onExportImageWithAction = { asPng, transparent, action ->
            viewModel.exportCurrentPage(asPng, transparent, action)
        }
    )
}

@Composable
internal fun GlobalOverlayHost(
    viewModel: InkPaperViewModel,
    onLaunchSaveAs: ((ExportResultEvent) -> Unit)? = null
) {
    LocalHudRecompositionTracker.current?.invoke("GlobalOverlayHost")
    val context = LocalContext.current
    val exportProgress by viewModel.exportProgress.collectAsStateWithLifecycle()
    val syncOperationState by viewModel.syncOperationState.collectAsStateWithLifecycle()
    val shareFailureExport by viewModel.shareFailureExport.collectAsStateWithLifecycle()
    val pendingRestore by viewModel.pendingRestore.collectAsStateWithLifecycle()
    val pendingWebDavOverwrite by viewModel.pendingWebDavOverwrite.collectAsStateWithLifecycle()
    var pendingSaveAsExport by remember { mutableStateOf<ExportResultEvent?>(null) }

    val exportSaveAsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { uri ->
        val target = pendingSaveAsExport
        pendingSaveAsExport = null
        if (uri != null && target != null) {
            openExportSaveAsStreamOrNotify(
                openStream = { context.contentResolver.openOutputStream(uri) },
                onStreamReady = { out -> viewModel.saveExportFileToStream(target, out) },
                onError = { message -> viewModel.showUserMessage(message) }
            )
        }
    }

    // Touch-blocking staged export/sync progress overlay with cancel action
    val activeExport = exportProgress
    if (activeExport != null) {
        ExportProgressOverlay(
            state = activeExport,
            onCancel = { viewModel.cancelActiveExport() },
            modifier = Modifier.fillMaxSize()
        )
    }

    val activeSync = syncOperationState
    if (activeSync != null && activeExport == null) {
        SyncProgressOverlay(
            state = activeSync,
            onCancel = { viewModel.cancelActiveSyncOperation() },
            modifier = Modifier.fillMaxSize()
        )
    }

    // System share failure recovery dialog: Save to local via SAF or retry sharing
    val failedShare = shareFailureExport
    if (failedShare != null) {
        ExportShareFallbackDialog(
            event = failedShare,
            onSaveToLocal = {
                if (onLaunchSaveAs != null) {
                    onLaunchSaveAs(failedShare)
                } else {
                    pendingSaveAsExport = failedShare
                    exportSaveAsLauncher.launch(failedShare.file.name)
                }
            },
            onRetryShare = { viewModel.retryShareFailedExport() },
            onDismiss = { viewModel.dismissShareFailure() }
        )
    }

    // Pre-restore confirmation dialog with conflict summary and merge strategy
    val restorePending = pendingRestore
    if (restorePending != null) {
        RestoreConfirmationDialog(
            sourceLabel = restorePending.staged.sourceLabel,
            summary = restorePending.staged.summary,
            onConfirm = { strategy -> viewModel.confirmPendingRestore(strategy) },
            onDismiss = { viewModel.cancelPendingRestore() }
        )
    }

    // WebDAV remote overwrite protection dialog
    val overwritePending = pendingWebDavOverwrite
    if (overwritePending != null) {
        WebDavOverwriteDialog(
            targetUrl = overwritePending.targetUrl,
            onConfirm = { viewModel.confirmWebDavOverwrite() },
            onDismiss = { viewModel.cancelWebDavOverwrite() }
        )
    }
}

@Composable
internal fun RenderErrorRecoveryOverlay(
    errorMessage: String,
    onRetry: () -> Unit,
    onExit: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    BackHandler {
        onExit()
    }
    Box(
        modifier = modifier
            .background(PaperPagesBackdropBot.copy(alpha = 0.88f))
            .clickable(
                indication = null,
                interactionSource = remember { MutableInteractionSource() },
                onClick = {}
            )
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = InkCharcoal.copy(alpha = 0.94f),
            shadowElevation = 12.dp,
            modifier = Modifier
                .safeDrawingPadding()
                .widthIn(max = 360.dp)
                .testTag("render_error_recovery_card")
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.WarningAmber,
                    contentDescription = null,
                    tint = TerracottaPrimary,
                    modifier = Modifier.size(40.dp)
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = stringResource(R.string.render_error_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = InkIvory,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = errorMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = InkWarmSilver,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(18.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = onExit,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, InkWarmSilver.copy(alpha = 0.45f)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = InkIvory
                        ),
                        modifier = Modifier.testTag("render_error_exit_button")
                    ) {
                        Text(text = stringResource(R.string.render_error_exit_app), fontWeight = FontWeight.Medium)
                    }
                    Button(
                        onClick = onRetry,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = TerracottaPrimary,
                            contentColor = Color.White
                        ),
                        modifier = Modifier.testTag("render_error_retry_button")
                    ) {
                        Text(text = stringResource(R.string.common_retry), fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}

@Composable
internal fun ExportProgressOverlay(
    state: ExportProgressState,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler {
        if (state.cancellable) {
            onCancel()
        }
    }
    Box(
        modifier = modifier.testTag("export_progress_overlay"),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.45f))
                .clickable(
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() },
                    onClick = {}
                )
                .testTag("export_progress_scrim")
        )
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = InkCharcoal.copy(alpha = 0.94f),
            shadowElevation = 12.dp,
            modifier = Modifier.widthIn(min = 240.dp, max = 320.dp)
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                CircularProgressIndicator(
                    color = TerracottaPrimary,
                    modifier = Modifier.size(36.dp)
                )
                Text(
                    text = state.stageMessage,
                    style = MaterialTheme.typography.titleSmall,
                    color = InkIvory,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.testTag("export_progress_message")
                )
                if (state.totalPages > 0) {
                    val fraction = (state.currentPage.toFloat() / state.totalPages.toFloat()).coerceIn(0f, 1f)
                    LinearProgressIndicator(
                        progress = { fraction },
                        color = TerracottaPrimary,
                        trackColor = InkWarmSilver.copy(alpha = 0.25f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("export_progress_bar")
                    )
                }
                if (state.cancellable) {
                    OutlinedButton(
                        onClick = onCancel,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, InkWarmSilver.copy(alpha = 0.45f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = InkIvory),
                        modifier = Modifier.testTag("export_cancel_button")
                    ) {
                        Text(stringResource(R.string.common_cancel))
                    }
                }
            }
        }
    }
}

@Composable
internal fun ExportShareFallbackDialog(
    event: ExportResultEvent,
    onSaveToLocal: () -> Unit,
    onRetryShare: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("export_share_fallback_dialog"),
        icon = {
            Icon(
                imageVector = Icons.Rounded.WarningAmber,
                contentDescription = null,
                tint = TerracottaPrimary
            )
        },
        title = {
            Text(
                text = stringResource(R.string.export_share_fallback_title),
                style = MaterialTheme.typography.titleLarge,
                color = InkCharcoal
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.export_share_fallback_message, event.label, event.file.name),
                    style = MaterialTheme.typography.bodyMedium,
                    color = InkCharcoal
                )
                if (event.failedPhotos > 0) {
                    Text(
                        text = stringResource(R.string.export_share_fallback_failed_photos, event.failedPhotos),
                        style = MaterialTheme.typography.bodySmall,
                        color = InkMuted
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onSaveToLocal,
                colors = ButtonDefaults.buttonColors(
                    containerColor = TerracottaPrimary,
                    contentColor = Color.White
                ),
                modifier = Modifier.testTag("export_save_local_button")
            ) {
                Text(stringResource(R.string.export_save_to_local))
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    onClick = onRetryShare,
                    modifier = Modifier.testTag("export_retry_share_button")
                ) {
                    Text(stringResource(R.string.export_retry_share), color = TerracottaPrimary)
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("export_fallback_dismiss_button")
                ) {
                    Text(stringResource(R.string.cd_close), color = InkCharcoal)
                }
            }
        }
    )
}

internal fun classifySettingsSyncFeedbackType(
    context: Context,
    message: String,
    operationType: SyncOperationType?
): SettingsSyncFeedbackType {
    val cancelPrefix = context.getString(R.string.camera_capture_cancelled).take(3)
    if (message.startsWith(cancelPrefix)) {
        return SettingsSyncFeedbackType.CANCELLED
    }
    val failedToken = context.getString(R.string.search_failed_message).substring(2, 4)
    val decryptFailedMessage = context.getString(R.string.settings_webdav_decrypt_failed)
    if (message == InkPaperViewModel.BUSY_SYNC_OR_EXPORT_MESSAGE ||
        message == decryptFailedMessage ||
        message.contains(PreferencesRepository.KEYSTORE_PASSWORD_SAVE_ERROR) ||
        message.contains(failedToken)
    ) {
        return SettingsSyncFeedbackType.ERROR
    }
    val donePrefix = context.getString(R.string.export_saved_to_gallery).take(1)
    val encryptedSaveToken = context.getString(R.string.settings_webdav_test_and_save).substring(5, 9)
    val restoreToken = context.getString(R.string.backup_restore_confirm_action).takeLast(2)
    val isSuccess = when {
        message.startsWith(donePrefix) && message.contains(".inkpaper") -> true
        message.startsWith(donePrefix) && message.contains("WebDAV") -> true
        message.contains("WebDAV") && message.contains(encryptedSaveToken) -> true
        operationType == SyncOperationType.BACKUP_IMPORT && message.contains(restoreToken) -> true
        else -> false
    }
    return if (isSuccess) SettingsSyncFeedbackType.SUCCESS else SettingsSyncFeedbackType.ERROR
}

internal fun formatTransferBytes(bytes: Long): String {
    val safeBytes = bytes.coerceAtLeast(0L)
    return when {
        safeBytes < 1024L -> "$safeBytes B"
        safeBytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", safeBytes / 1024.0)
        else -> String.format(Locale.US, "%.2f MB", safeBytes / (1024.0 * 1024.0))
    }
}

@Composable
internal fun SyncProgressOverlay(
    state: SyncOperationState,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler {
        if (state.cancellable) {
            onCancel()
        }
    }
    Dialog(
        onDismissRequest = {
            if (state.cancellable) {
                onCancel()
            }
        },
        properties = DialogProperties(
            dismissOnBackPress = state.cancellable,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false
        )
    ) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .testTag("sync_progress_overlay"),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.42f))
                    .clickable(
                        indication = null,
                        interactionSource = remember { MutableInteractionSource() },
                        onClick = {}
                    )
            )
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = InkCharcoal.copy(alpha = 0.94f),
                shadowElevation = 12.dp,
                modifier = Modifier.widthIn(min = 240.dp, max = 320.dp)
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    val hasDeterminateProgress = state.totalBytes > 0L
                    val fraction = if (hasDeterminateProgress) {
                        (state.bytesTransferred.toFloat() / state.totalBytes.toFloat()).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    val percent = (fraction * 100f).roundToInt().coerceIn(0, 100)

                    if (!hasDeterminateProgress) {
                        CircularProgressIndicator(
                            color = TerracottaPrimary,
                            modifier = Modifier.size(36.dp)
                        )
                    }
                    Text(
                        text = state.stageMessage,
                        style = MaterialTheme.typography.titleSmall,
                        color = InkIvory,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.testTag("sync_progress_stage")
                    )
                    if (hasDeterminateProgress) {
                        LinearProgressIndicator(
                            progress = { fraction },
                            color = TerracottaPrimary,
                            trackColor = InkWarmSilver.copy(alpha = 0.25f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("sync_progress_bar")
                        )
                        Text(
                            text = "$percent% · ${formatTransferBytes(state.bytesTransferred)} / ${formatTransferBytes(state.totalBytes)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = InkWarmSilver,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.testTag("sync_progress_detail")
                        )
                    } else if (state.bytesTransferred > 0L) {
                        Text(
                            text = stringResource(R.string.sync_progress_transferred, formatTransferBytes(state.bytesTransferred)),
                            style = MaterialTheme.typography.labelMedium,
                            color = InkWarmSilver,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.testTag("sync_progress_detail")
                        )
                    }
                    if (state.cancellable) {
                        OutlinedButton(
                            onClick = onCancel,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, InkWarmSilver.copy(alpha = 0.45f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = InkIvory),
                            modifier = Modifier.testTag("sync_progress_cancel_button")
                        ) {
                            Text(stringResource(R.string.common_cancel))
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun RestoreConfirmationDialog(
    sourceLabel: String,
    summary: BackupRestoreSummary,
    onConfirm: (RestoreConflictStrategy) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedStrategy by remember { mutableStateOf(RestoreConflictStrategy.KEEP_NEWER) }

    ScrollableHudDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("restore_confirmation_dialog"),
        title = {
            Text(
                text = stringResource(R.string.backup_restore_confirm_title, sourceLabel),
                style = MaterialTheme.typography.titleLarge,
                color = InkCharcoal
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(selectedStrategy) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = TerracottaPrimary,
                    contentColor = Color.White
                )
            ) {
                Text(stringResource(R.string.backup_restore_confirm_action))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel), color = InkCharcoal)
            }
        },
        contentSpacing = 10.dp
    ) {
        Text(
            text = stringResource(
                R.string.backup_restore_summary,
                summary.journalCount,
                summary.pageCount,
                summary.totalConflictCount,
                summary.conflictJournalCount,
                summary.conflictPageCount
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = InkCharcoal
        )
        if (summary.localNewerJournalCount + summary.localNewerPageCount > 0) {
            Text(
                text = stringResource(
                    R.string.backup_restore_local_newer_hint,
                    summary.localNewerJournalCount,
                    summary.localNewerPageCount
                ),
                style = MaterialTheme.typography.bodySmall,
                color = InkMuted
            )
        }
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = stringResource(R.string.backup_restore_conflict_strategy),
            style = MaterialTheme.typography.titleSmall,
            color = InkCharcoal
        )
        RestoreStrategyOption(
            title = stringResource(R.string.backup_restore_strategy_keep_newer_title),
            subtitle = stringResource(R.string.backup_restore_strategy_keep_newer_subtitle),
            selected = selectedStrategy == RestoreConflictStrategy.KEEP_NEWER,
            onClick = { selectedStrategy = RestoreConflictStrategy.KEEP_NEWER }
        )
        RestoreStrategyOption(
            title = stringResource(R.string.backup_restore_strategy_overwrite_title),
            subtitle = stringResource(R.string.backup_restore_strategy_overwrite_subtitle),
            selected = selectedStrategy == RestoreConflictStrategy.OVERWRITE_ALL,
            onClick = { selectedStrategy = RestoreConflictStrategy.OVERWRITE_ALL }
        )
    }
}

@Composable
private fun RestoreStrategyOption(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) TerracottaPrimary.copy(alpha = 0.10f) else Color.Transparent,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) TerracottaPrimary else StudioTrayBorder
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = onClick
            )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RadioButton(
                selected = selected,
                onClick = null,
                colors = RadioButtonDefaults.colors(selectedColor = TerracottaPrimary)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = InkCharcoal
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = InkMuted
                )
            }
        }
    }
}

@Composable
internal fun WebDavOverwriteDialog(
    targetUrl: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Rounded.WarningAmber,
                contentDescription = null,
                tint = TerracottaPrimary
            )
        },
        title = {
            Text(
                text = stringResource(R.string.backup_webdav_overwrite_title),
                style = MaterialTheme.typography.titleLarge,
                color = InkCharcoal
            )
        },
        text = {
            Text(
                text = stringResource(R.string.backup_webdav_overwrite_message, targetUrl),
                style = MaterialTheme.typography.bodyMedium,
                color = InkCharcoal
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = TerracottaPrimary,
                    contentColor = Color.White
                )
            ) {
                Text(stringResource(R.string.backup_webdav_overwrite_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel), color = InkCharcoal)
            }
        }
    )
}

internal class EditingJournalPagesRequestCoordinator {
    private var editingJournalPagesRequestId: Long = 0L

    fun request(
        journalId: String,
        clearPages: () -> Unit,
        loader: (String, (List<PageEntity>) -> Unit) -> Unit,
        applyPages: (List<PageEntity>) -> Unit
    ) {
        val requestId = ++editingJournalPagesRequestId
        clearPages()
        loader(journalId) { loaded ->
            if (requestId == editingJournalPagesRequestId) {
                applyPages(loaded)
            }
        }
    }
}

