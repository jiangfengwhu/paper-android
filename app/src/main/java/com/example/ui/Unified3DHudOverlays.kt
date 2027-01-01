package com.example.ui

import androidx.compose.ui.res.stringResource
import com.example.InkPaperApplication
import com.example.R
import com.example.ui.canvas.SinglePageExportControls

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.LibraryBooks
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.RestoreFromTrash
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import com.example.data.local.JournalEntity
import com.example.data.local.PageEntity
import com.example.data.local.PageSearchResult
import com.example.data.local.StudioSettings
import com.example.data.model.CoverCatalog
import com.example.data.model.NoteFontStyle
import com.example.data.model.PageContent
import com.example.data.model.PageTintCatalog
import com.example.data.model.PaperTemplate
import com.example.data.model.StylusPreset
import com.example.engine.PaperRenderer
import com.example.engine3d.FanBoundaryAction
import com.example.engine3d.SceneHudSnapshot
import com.example.engine3d.SceneMode
import com.example.ui.components.DockCircleButton
import com.example.ui.components.FrostedTopCircle
import com.example.ui.components.GlobalSearchDialog
import com.example.ui.components.JournalCoverStudioSheet
import com.example.ui.components.PageActionDropdown
import com.example.ui.components.SettingsSyncFeedback
import com.example.ui.components.StudioSettingsSheet
import com.example.ui.components.WhiteActionCircleButton
import com.example.ui.theme.InkCharcoal
import com.example.ui.theme.InkMuted
import com.example.ui.theme.PaperDockIconCharcoal
import com.example.ui.theme.PlusJakartaSansFont
import com.example.ui.theme.StudioCardSurface
import com.example.ui.theme.StudioTrayBorder
import com.example.ui.theme.TerracottaPrimary

internal val LocalHudRecompositionTracker = staticCompositionLocalOf<((String) -> Unit)?> { null }

private fun computeSpaceChromeAlpha(hud: SceneHudSnapshot): Float =
    (1f - hud.openProgress * 2.2f).coerceIn(0f, 1f)

private const val EDITING_JOURNAL_LOAD_GRACE_MS = 2_500L

internal const val MAX_INLINE_JOURNAL_TITLE_LENGTH = 60

internal fun sanitizeInlineJournalTitle(raw: String): String? =
    raw.trim().take(MAX_INLINE_JOURNAL_TITLE_LENGTH).trimEnd().takeIf { it.isNotEmpty() }

@Stable
private class InlineJournalTitleController {
    var editingJournalId by mutableStateOf<String?>(null)
    var draft by mutableStateOf("")

    val isEditing: Boolean
        get() = editingJournalId != null

    fun isEditingJournal(journalId: String?): Boolean =
        journalId != null && editingJournalId == journalId

    fun start(target: JournalEntity) {
        editingJournalId = target.id
        draft = target.title.take(MAX_INLINE_JOURNAL_TITLE_LENGTH)
    }

    fun cancel(
        focusManager: FocusManager,
        keyboardController: SoftwareKeyboardController?
    ) {
        editingJournalId = null
        draft = ""
        focusManager.clearFocus()
        keyboardController?.hide()
    }

    fun commit(
        target: JournalEntity?,
        focusManager: FocusManager,
        keyboardController: SoftwareKeyboardController?,
        onCommit: (JournalEntity, String) -> Unit
    ) {
        val resolvedTarget = target?.takeIf { it.id == editingJournalId }
        val sanitized = sanitizeInlineJournalTitle(draft)
        if (resolvedTarget != null && sanitized != null && sanitized != resolvedTarget.title) {
            onCommit(resolvedTarget, sanitized)
        }
        cancel(focusManager, keyboardController)
    }
}

@Composable
private fun InlineJournalTitleEditor(
    value: String,
    onValueChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    compact: Boolean,
    modifier: Modifier = Modifier
) {
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    val canSubmit = sanitizeInlineJournalTitle(value) != null

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
        keyboardController?.show()
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = Color(0xCC1E1C1A),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.28f)),
        modifier = modifier.testTag("inline_title_editor_container")
    ) {
        Row(
            modifier = Modifier.padding(
                start = if (compact) 10.dp else 12.dp,
                end = 4.dp,
                top = if (compact) 3.dp else 5.dp,
                bottom = if (compact) 3.dp else 5.dp
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart
            ) {
                if (value.isEmpty()) {
                    Text(
                        text = stringResource(R.string.inline_title_placeholder),
                        fontFamily = PlusJakartaSansFont,
                        fontWeight = FontWeight.Medium,
                        fontSize = if (compact) 14.sp else 16.sp,
                        color = Color.White.copy(alpha = 0.45f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = { incoming ->
                        val singleLine = incoming.replace("\n", "").replace("\r", "")
                        onValueChange(singleLine.take(MAX_INLINE_JOURNAL_TITLE_LENGTH))
                    },
                    singleLine = true,
                    textStyle = TextStyle(
                        fontFamily = PlusJakartaSansFont,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = if (compact) 14.sp else 16.sp,
                        color = Color.White
                    ),
                    cursorBrush = SolidColor(Color.White),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            if (canSubmit) {
                                onConfirm()
                            }
                        }
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                        .testTag("inline_title_input")
                )
            }

            IconButton(
                onClick = onConfirm,
                enabled = canSubmit,
                modifier = Modifier
                    .size(if (compact) 28.dp else 32.dp)
                    .testTag("inline_title_confirm_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = stringResource(R.string.cd_inline_title_confirm),
                    tint = if (canSubmit) Color.White else Color.White.copy(alpha = 0.35f),
                    modifier = Modifier.size(if (compact) 16.dp else 18.dp)
                )
            }

            IconButton(
                onClick = onCancel,
                modifier = Modifier
                    .size(if (compact) 28.dp else 32.dp)
                    .testTag("inline_title_cancel_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.cd_inline_title_cancel),
                    tint = Color.White.copy(alpha = 0.82f),
                    modifier = Modifier.size(if (compact) 16.dp else 18.dp)
                )
            }
        }
    }
}

internal data class EditingJournalCoverSnapshot(
    val id: String,
    val title: String,
    val coverType: String,
    val coverValue: String,
    val defaultTemplate: String,
    val coverCropScale: Float,
    val coverCropOffsetX: Float,
    val coverCropOffsetY: Float,
    val coverShowTitle: Boolean,
    val coverSpineColorArgb: Long? = null
) {
    companion object {
        fun fromJournal(journal: JournalEntity): EditingJournalCoverSnapshot =
            EditingJournalCoverSnapshot(
                id = journal.id,
                title = journal.title,
                coverType = journal.coverType,
                coverValue = journal.coverValue,
                defaultTemplate = journal.defaultTemplate,
                coverCropScale = journal.coverCropScale,
                coverCropOffsetX = journal.coverCropOffsetX,
                coverCropOffsetY = journal.coverCropOffsetY,
                coverShowTitle = journal.coverShowTitle,
                coverSpineColorArgb = journal.coverSpineColorArgb
            )

        val Saver: Saver<EditingJournalCoverSnapshot?, Any> = listSaver(
            save = { snapshot ->
                if (snapshot == null) {
                    emptyList()
                } else {
                    listOf(
                        snapshot.id,
                        snapshot.title,
                        snapshot.coverType,
                        snapshot.coverValue,
                        snapshot.defaultTemplate,
                        snapshot.coverCropScale,
                        snapshot.coverCropOffsetX,
                        snapshot.coverCropOffsetY,
                        snapshot.coverShowTitle,
                        snapshot.coverSpineColorArgb
                    )
                }
            },
            restore = { saved ->
                if (saved.size < 9) {
                    null
                } else {
                    val id = saved[0] as? String
                    val title = saved[1] as? String
                    val coverType = saved[2] as? String
                    val coverValue = saved[3] as? String
                    val defaultTemplate = saved[4] as? String
                    val coverCropScale = (saved[5] as? Number)?.toFloat()
                    val coverCropOffsetX = (saved[6] as? Number)?.toFloat()
                    val coverCropOffsetY = (saved[7] as? Number)?.toFloat()
                    val coverShowTitle = saved[8] as? Boolean
                    val coverSpineColorArgb = (saved.getOrNull(9) as? Number)?.toLong()
                    if (
                        id.isNullOrBlank() ||
                        title == null ||
                        coverType == null ||
                        coverValue == null ||
                        defaultTemplate == null ||
                        coverCropScale == null ||
                        coverCropOffsetX == null ||
                        coverCropOffsetY == null ||
                        coverShowTitle == null
                    ) {
                        null
                    } else {
                        EditingJournalCoverSnapshot(
                            id = id,
                            title = title,
                            coverType = coverType,
                            coverValue = coverValue,
                            defaultTemplate = defaultTemplate,
                            coverCropScale = coverCropScale,
                            coverCropOffsetX = coverCropOffsetX,
                            coverCropOffsetY = coverCropOffsetY,
                            coverShowTitle = coverShowTitle,
                            coverSpineColorArgb = coverSpineColorArgb
                        )
                    }
                }
            }
        )
    }
}

private fun computePagesChromeAlpha(hud: SceneHudSnapshot): Float {
    val openFade = ((hud.openProgress - 0.42f) / 0.52f).coerceIn(0f, 1f)
    val zoomFade = (1f - hud.canvasZoomProgress * 2.2f).coerceIn(0f, 1f)
    return (openFade * zoomFade).coerceIn(0f, 1f)
}

/**
 * Layer 3 Transparent Compose HUD for Bookshelf (Space).
 * Leaves the entire center viewport completely untouched so every tap, drag, and 2-finger pinch
 * goes directly into the Layer 1 OpenGL ES 3D Scene (Paper3DTextureView)!
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpaceHudOverlay(
    hud: SceneHudSnapshot,
    coverMenuRequestToken: Int = 0,
    onCoverMenuRequestConsumed: (Int) -> Unit = {},
    journals: List<JournalEntity>,
    trashedJournals: List<JournalEntity>,
    journalPageCounts: Map<String, Int>,
    settings: StudioSettings,
    searchResults: List<PageSearchResult> = emptyList(),
    searchTotalCount: Int = searchResults.size,
    isSearching: Boolean = false,
    resolvedSearchQuery: String? = null,
    isSearchLoadingMore: Boolean = false,
    searchError: Boolean = false,
    onSearchQueryChanged: (String) -> Unit = {},
    onLoadMoreSearchResults: () -> Unit = {},
    onRetrySearch: () -> Unit = {},
    onSelectJournalFromSearch: (String) -> Unit,
    onOpenFocusedJournalGrid: (String) -> Unit,
    onOpenPageDirect: (journalId: String, pageId: String) -> Unit,
    onCreateJournal: (title: String, coverType: String, coverValue: String, template: PaperTemplate) -> Unit,
    onCreatePageWithPhotoInJournal: (journalId: String, uri: Uri) -> Unit,
    onCreatePageWithNoteInJournal: (journalId: String, text: String, style: NoteFontStyle) -> Unit,
    onUpdateJournal: (JournalEntity, String, String, String) -> Unit,
    onDuplicateJournal: (JournalEntity) -> Unit,
    onExportJournalPdf: (JournalEntity, twoPageSpread: Boolean) -> Unit,
    onMoveJournalOrder: (String, Int) -> Unit,
    onTrashJournal: (JournalEntity) -> Unit,
    onRestoreJournal: (JournalEntity) -> Unit,
    onPermanentDeleteJournal: (JournalEntity) -> Unit,
    onImportCustomCover: (Uri, (String) -> Unit) -> Unit,
    onReportSafeAreaRatios: (topRatio: Float, bottomRatio: Float) -> Unit,
    onTogglePalmRejection: (Boolean) -> Unit,
    onToggleRewind: (Boolean) -> Unit,
    onToggleSmartShape: (Boolean) -> Unit,
    onToggleBarrelEraser: (Boolean) -> Unit,
    onSelectStylusPreset: (StylusPreset) -> Unit,
    onTriggerBackupExport: () -> Unit,
    onTriggerBackupImport: () -> Unit,
    onUploadWebDav: (String, String, String) -> Unit,
    onDownloadWebDav: (String, String, String) -> Unit,
    onTestWebDav: (String, String, String) -> Unit = { _, _, _ -> },
    onUpdateJournalWithTemplate: ((JournalEntity, String, String, String, PaperTemplate) -> Unit)? = null,
    editingJournalPages: List<PageEntity> = emptyList(),
    onRequestJournalPages: (String) -> Unit = {},
    onRenderPageAsCover: ((PageEntity, (String?) -> Unit) -> Unit)? = null,
    onQuickCreateTextPageInJournal: ((journalId: String) -> Unit)? = null,
    onCreatePageWithCameraPhotoInJournal: ((journalId: String, uri: Uri, onImportFinished: () -> Unit) -> Unit)? = null,
    onShowUserMessage: ((String) -> Unit)? = null,
    onImportCameraCover: ((Uri, (String) -> Unit, () -> Unit) -> Unit)? = null,
    onCreateJournalWithMeta: ((
        title: String,
        coverType: String,
        coverValue: String,
        template: PaperTemplate,
        coverCropScale: Float,
        coverCropOffsetX: Float,
        coverCropOffsetY: Float,
        coverShowTitle: Boolean
    ) -> Unit)? = null,
    onUpdateJournalWithMeta: ((
        journal: JournalEntity,
        title: String,
        coverType: String,
        coverValue: String,
        template: PaperTemplate,
        coverCropScale: Float,
        coverCropOffsetX: Float,
        coverCropOffsetY: Float,
        coverShowTitle: Boolean
    ) -> Unit)? = null,
    onCreateJournalWithFullMeta: ((
        title: String,
        coverType: String,
        coverValue: String,
        template: PaperTemplate,
        coverCropScale: Float,
        coverCropOffsetX: Float,
        coverCropOffsetY: Float,
        coverShowTitle: Boolean,
        coverSpineColorArgb: Long?
    ) -> Unit)? = null,
    onUpdateJournalWithFullMeta: ((
        journal: JournalEntity,
        title: String,
        coverType: String,
        coverValue: String,
        template: PaperTemplate,
        coverCropScale: Float,
        coverCropOffsetX: Float,
        coverCropOffsetY: Float,
        coverShowTitle: Boolean,
        coverSpineColorArgb: Long?
    ) -> Unit)? = null,
    onRenameJournal: ((JournalEntity, String) -> Unit)? = null,
    isSyncBusy: Boolean = false,
    syncFeedback: SettingsSyncFeedback? = null,
    onDismissSyncFeedback: () -> Unit = {}
) {
    val latestHud = rememberUpdatedState(hud)
    SpaceHudOverlay(
        hudProvider = remember(latestHud) { { latestHud.value } },
        coverMenuRequestToken = coverMenuRequestToken,
        onCoverMenuRequestConsumed = onCoverMenuRequestConsumed,
        journals = journals,
        trashedJournals = trashedJournals,
        journalPageCounts = journalPageCounts,
        settings = settings,
        searchResults = searchResults,
        searchTotalCount = searchTotalCount,
        isSearching = isSearching,
        resolvedSearchQuery = resolvedSearchQuery,
        isSearchLoadingMore = isSearchLoadingMore,
        searchError = searchError,
        onSearchQueryChanged = onSearchQueryChanged,
        onLoadMoreSearchResults = onLoadMoreSearchResults,
        onRetrySearch = onRetrySearch,
        onSelectJournalFromSearch = onSelectJournalFromSearch,
        onOpenFocusedJournalGrid = onOpenFocusedJournalGrid,
        onOpenPageDirect = onOpenPageDirect,
        onCreateJournal = onCreateJournal,
        onCreatePageWithPhotoInJournal = onCreatePageWithPhotoInJournal,
        onCreatePageWithNoteInJournal = onCreatePageWithNoteInJournal,
        onUpdateJournal = onUpdateJournal,
        onDuplicateJournal = onDuplicateJournal,
        onExportJournalPdf = onExportJournalPdf,
        onMoveJournalOrder = onMoveJournalOrder,
        onTrashJournal = onTrashJournal,
        onRestoreJournal = onRestoreJournal,
        onPermanentDeleteJournal = onPermanentDeleteJournal,
        onImportCustomCover = onImportCustomCover,
        onReportSafeAreaRatios = onReportSafeAreaRatios,
        onTogglePalmRejection = onTogglePalmRejection,
        onToggleRewind = onToggleRewind,
        onToggleSmartShape = onToggleSmartShape,
        onToggleBarrelEraser = onToggleBarrelEraser,
        onSelectStylusPreset = onSelectStylusPreset,
        onTriggerBackupExport = onTriggerBackupExport,
        onTriggerBackupImport = onTriggerBackupImport,
        onUploadWebDav = onUploadWebDav,
        onDownloadWebDav = onDownloadWebDav,
        onTestWebDav = onTestWebDav,
        onUpdateJournalWithTemplate = onUpdateJournalWithTemplate,
        editingJournalPages = editingJournalPages,
        onRequestJournalPages = onRequestJournalPages,
        onRenderPageAsCover = onRenderPageAsCover,
        onQuickCreateTextPageInJournal = onQuickCreateTextPageInJournal,
        onCreatePageWithCameraPhotoInJournal = onCreatePageWithCameraPhotoInJournal,
        onShowUserMessage = onShowUserMessage,
        onImportCameraCover = onImportCameraCover,
        onCreateJournalWithMeta = onCreateJournalWithMeta,
        onUpdateJournalWithMeta = onUpdateJournalWithMeta,
        onCreateJournalWithFullMeta = onCreateJournalWithFullMeta,
        onUpdateJournalWithFullMeta = onUpdateJournalWithFullMeta,
        onRenameJournal = onRenameJournal,
        isSyncBusy = isSyncBusy,
        syncFeedback = syncFeedback,
        onDismissSyncFeedback = onDismissSyncFeedback
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpaceHudOverlay(
    hudProvider: () -> SceneHudSnapshot,
    coverMenuRequestToken: Int = 0,
    onCoverMenuRequestConsumed: (Int) -> Unit = {},
    journals: List<JournalEntity>,
    trashedJournals: List<JournalEntity>,
    journalPageCounts: Map<String, Int>,
    settings: StudioSettings,
    searchResults: List<PageSearchResult> = emptyList(),
    searchTotalCount: Int = searchResults.size,
    isSearching: Boolean = false,
    resolvedSearchQuery: String? = null,
    isSearchLoadingMore: Boolean = false,
    searchError: Boolean = false,
    onSearchQueryChanged: (String) -> Unit = {},
    onLoadMoreSearchResults: () -> Unit = {},
    onRetrySearch: () -> Unit = {},
    onSelectJournalFromSearch: (String) -> Unit,
    onOpenFocusedJournalGrid: (String) -> Unit,
    onOpenPageDirect: (journalId: String, pageId: String) -> Unit,
    onCreateJournal: (title: String, coverType: String, coverValue: String, template: PaperTemplate) -> Unit,
    onCreatePageWithPhotoInJournal: (journalId: String, uri: Uri) -> Unit,
    onCreatePageWithNoteInJournal: (journalId: String, text: String, style: NoteFontStyle) -> Unit,
    onUpdateJournal: (JournalEntity, String, String, String) -> Unit,
    onDuplicateJournal: (JournalEntity) -> Unit,
    onExportJournalPdf: (JournalEntity, twoPageSpread: Boolean) -> Unit,
    onMoveJournalOrder: (String, Int) -> Unit,
    onTrashJournal: (JournalEntity) -> Unit,
    onRestoreJournal: (JournalEntity) -> Unit,
    onPermanentDeleteJournal: (JournalEntity) -> Unit,
    onImportCustomCover: (Uri, (String) -> Unit) -> Unit,
    onReportSafeAreaRatios: (topRatio: Float, bottomRatio: Float) -> Unit,
    onTogglePalmRejection: (Boolean) -> Unit,
    onToggleRewind: (Boolean) -> Unit,
    onToggleSmartShape: (Boolean) -> Unit,
    onToggleBarrelEraser: (Boolean) -> Unit,
    onSelectStylusPreset: (StylusPreset) -> Unit,
    onTriggerBackupExport: () -> Unit,
    onTriggerBackupImport: () -> Unit,
    onUploadWebDav: (String, String, String) -> Unit,
    onDownloadWebDav: (String, String, String) -> Unit,
    onTestWebDav: (String, String, String) -> Unit = { _, _, _ -> },
    onUpdateJournalWithTemplate: ((JournalEntity, String, String, String, PaperTemplate) -> Unit)? = null,
    editingJournalPages: List<PageEntity> = emptyList(),
    onRequestJournalPages: (String) -> Unit = {},
    onRenderPageAsCover: ((PageEntity, (String?) -> Unit) -> Unit)? = null,
    onQuickCreateTextPageInJournal: ((journalId: String) -> Unit)? = null,
    onCreatePageWithCameraPhotoInJournal: ((journalId: String, uri: Uri, onImportFinished: () -> Unit) -> Unit)? = null,
    onShowUserMessage: ((String) -> Unit)? = null,
    onImportCameraCover: ((Uri, (String) -> Unit, () -> Unit) -> Unit)? = null,
    onCreateJournalWithMeta: ((
        title: String,
        coverType: String,
        coverValue: String,
        template: PaperTemplate,
        coverCropScale: Float,
        coverCropOffsetX: Float,
        coverCropOffsetY: Float,
        coverShowTitle: Boolean
    ) -> Unit)? = null,
    onUpdateJournalWithMeta: ((
        journal: JournalEntity,
        title: String,
        coverType: String,
        coverValue: String,
        template: PaperTemplate,
        coverCropScale: Float,
        coverCropOffsetX: Float,
        coverCropOffsetY: Float,
        coverShowTitle: Boolean
    ) -> Unit)? = null,
    onCreateJournalWithFullMeta: ((
        title: String,
        coverType: String,
        coverValue: String,
        template: PaperTemplate,
        coverCropScale: Float,
        coverCropOffsetX: Float,
        coverCropOffsetY: Float,
        coverShowTitle: Boolean,
        coverSpineColorArgb: Long?
    ) -> Unit)? = null,
    onUpdateJournalWithFullMeta: ((
        journal: JournalEntity,
        title: String,
        coverType: String,
        coverValue: String,
        template: PaperTemplate,
        coverCropScale: Float,
        coverCropOffsetX: Float,
        coverCropOffsetY: Float,
        coverShowTitle: Boolean,
        coverSpineColorArgb: Long?
    ) -> Unit)? = null,
    onRenameJournal: ((JournalEntity, String) -> Unit)? = null,
    isSyncBusy: Boolean = false,
    syncFeedback: SettingsSyncFeedback? = null,
    onDismissSyncFeedback: () -> Unit = {}
) {
    LocalHudRecompositionTracker.current?.invoke("SpaceHudOverlay")

    val context = androidx.compose.ui.platform.LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var showCreateSheet by rememberSaveable { mutableStateOf(false) }
    var editingJournalId by rememberSaveable { mutableStateOf<String?>(null) }
    var editingJournalSnapshot by rememberSaveable(stateSaver = EditingJournalCoverSnapshot.Saver) {
        mutableStateOf<EditingJournalCoverSnapshot?>(null)
    }
    val titleEditController = remember { InlineJournalTitleController() }
    var confirmingTrashJournal by remember { mutableStateOf<JournalEntity?>(null) }
    var confirmingPermanentDeleteJournal by remember { mutableStateOf<JournalEntity?>(null) }
    var exportingJournal by remember { mutableStateOf<JournalEntity?>(null) }
    var showTrashSheet by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showSearchDialog by remember { mutableStateOf(false) }
    var showJournalMenu by remember { mutableStateOf(false) }
    var showTopUtilityMenu by remember { mutableStateOf(false) }

    fun openCreateCoverStudio() {
        editingJournalId = null
        editingJournalSnapshot = null
        showCreateSheet = true
    }

    fun openEditCoverStudio(journal: JournalEntity) {
        showCreateSheet = false
        editingJournalId = journal.id
        editingJournalSnapshot = EditingJournalCoverSnapshot.fromJournal(journal)
    }

    fun clearCoverStudioState() {
        showCreateSheet = false
        editingJournalId = null
        editingJournalSnapshot = null
    }

    val liveEditingJournal = remember(editingJournalId, journals) {
        editingJournalId?.let { targetId -> journals.firstOrNull { it.id == targetId } }
    }
    val hasJournalsSignal = journals.isNotEmpty() || trashedJournals.isNotEmpty() || journalPageCounts.isNotEmpty()
    var hasObservedJournalsLoaded by remember { mutableStateOf(hasJournalsSignal) }
    if (!hasObservedJournalsLoaded && hasJournalsSignal) {
        hasObservedJournalsLoaded = true
    }
    val activeEditingSnapshot = remember(editingJournalId, editingJournalSnapshot, liveEditingJournal) {
        val targetId = editingJournalId ?: return@remember null
        editingJournalSnapshot?.takeIf { it.id == targetId }
            ?: liveEditingJournal?.let(EditingJournalCoverSnapshot::fromJournal)
    }
    val latestLiveEditingJournal by rememberUpdatedState(liveEditingJournal)
    val latestHasObservedJournalsLoaded by rememberUpdatedState(hasObservedJournalsLoaded)

    val focusedJournalIndex by remember(hudProvider, journals.size) {
        derivedStateOf {
            hudProvider().focusedJournalIndex.coerceIn(0, (journals.size - 1).coerceAtLeast(0))
        }
    }
    val focusedJournal = journals.getOrNull(focusedJournalIndex)
    val focusedPageCount = focusedJournal?.let { journalPageCounts[it.id] ?: 0 } ?: 0

    BackHandler(enabled = titleEditController.isEditing) {
        titleEditController.cancel(focusManager, keyboardController)
    }

    LaunchedEffect(focusedJournal?.id) {
        if (titleEditController.isEditing && !titleEditController.isEditingJournal(focusedJournal?.id)) {
            titleEditController.cancel(focusManager, keyboardController)
        }
    }

    val latestOnCoverMenuRequestConsumed by rememberUpdatedState(onCoverMenuRequestConsumed)

    LaunchedEffect(coverMenuRequestToken) {
        if (coverMenuRequestToken > 0) {
            val snap = hudProvider()
            val canShowOnShelf = snap.mode == SceneMode.SHELF && computeSpaceChromeAlpha(snap) > 0.08f
            if (canShowOnShelf && focusedJournal != null) {
                if (titleEditController.isEditing) titleEditController.cancel(focusManager, keyboardController)
                showTopUtilityMenu = false
                showJournalMenu = true
            }
            latestOnCoverMenuRequestConsumed(coverMenuRequestToken)
        }
    }

    LaunchedEffect(hudProvider) {
        snapshotFlow {
            val snap = hudProvider()
            snap.mode == SceneMode.SHELF && computeSpaceChromeAlpha(snap) > 0.08f
        }
            .distinctUntilChanged()
            .collect { isInteractive ->
                if (!isInteractive) {
                    if (titleEditController.isEditing) titleEditController.cancel(focusManager, keyboardController)
                    if (showJournalMenu) showJournalMenu = false
                    if (showTopUtilityMenu) showTopUtilityMenu = false
                }
            }
    }

    var showSpacePhotoMenu by remember { mutableStateOf(false) }
    LaunchedEffect(hudProvider) {
        snapshotFlow {
            val snap = hudProvider()
            snap.mode == SceneMode.SHELF && computeSpaceChromeAlpha(snap) > 0.08f
        }
            .distinctUntilChanged()
            .collect { isInteractive ->
                if (!isInteractive && showSpacePhotoMenu) {
                    showSpacePhotoMenu = false
                }
            }
    }

    fun notifySpaceUser(message: String) {
        if (onShowUserMessage != null) {
            onShowUserMessage(message)
        } else {
            runCatching { Toast.makeText(context, message, Toast.LENGTH_SHORT).show() }
        }
    }

    LaunchedEffect(editingJournalId, liveEditingJournal, hasObservedJournalsLoaded) {
        val targetId = editingJournalId ?: return@LaunchedEffect
        if (liveEditingJournal != null) return@LaunchedEffect
        if (!hasObservedJournalsLoaded) {
            delay(EDITING_JOURNAL_LOAD_GRACE_MS)
        }
        if (editingJournalId == targetId && latestLiveEditingJournal == null) {
            clearCoverStudioState()
            com.example.ui.components.cleanupCameraTempFilesNow(context)
            notifySpaceUser(context.getString(R.string.cover_studio_editing_journal_missing))
        }
    }

    val shelfPhotoCaptureController = com.example.ui.components.rememberSafePhotoCaptureController(
        onGalleryPicked = { targetJournalId, uri ->
            val resolvedJournalId = targetJournalId ?: focusedJournal?.id
            if (resolvedJournalId != null) {
                onCreatePageWithPhotoInJournal(resolvedJournalId, uri)
            }
        },
        onCameraCaptured = { targetJournalId, captureUri, cleanupTempFile ->
            val resolvedJournalId = targetJournalId ?: focusedJournal?.id
            if (resolvedJournalId != null) {
                if (onCreatePageWithCameraPhotoInJournal != null) {
                    onCreatePageWithCameraPhotoInJournal(resolvedJournalId, captureUri, cleanupTempFile)
                } else {
                    onCreatePageWithPhotoInJournal(resolvedJournalId, captureUri)
                }
            } else {
                cleanupTempFile()
            }
        },
        onShowMessage = { message -> notifySpaceUser(message) }
    )

    val statusTopDp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottomDp = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val density = LocalDensity.current

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isCompactLandscape = maxWidth > maxHeight || maxHeight < 520.dp
        val viewportH = maxHeight.value.coerceAtLeast(320f)
        val headerClearanceDp = if (isCompactLandscape) 62f else if (journals.size > 1) 124f else 112f
        val dockClearanceDp = if (isCompactLandscape) 78f else 92f
        val safeTopRatio = ((statusTopDp.value + headerClearanceDp) / viewportH).coerceIn(0.08f, 0.28f)
        val safeBottomRatio = ((navBottomDp.value + dockClearanceDp) / viewportH).coerceIn(0.12f, 0.28f)

        LaunchedEffect(safeTopRatio, safeBottomRatio) {
            onReportSafeAreaRatios(safeTopRatio, safeBottomRatio)
        }

        // TOP MINIMAL PAPER HEADER (Symmetric left spacer in landscape, Centered Journal Title + ✓ N 页 subtitle, Translucent Utility Circles top-right)
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .hudHorizontalSafePadding()
                .graphicsLayer {
                    val chromeAlpha = computeSpaceChromeAlpha(hudProvider())
                    alpha = chromeAlpha
                    translationY = (1f - chromeAlpha) * -18f
                },
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier
                    .widthIn(max = 1120.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = if (isCompactLandscape) 4.dp else 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // Symmetric transparent spacer matching the single right-hand IconButton (48dp)
                // in landscape single-row mode so the centered journal title & page count stay strictly centered.
                Spacer(modifier = Modifier.width(if (isCompactLandscape) 48.dp else 1.dp))

                // In landscape, place Title + ✓ N 页 right in the center of the single top row!
                if (isCompactLandscape && focusedJournal != null) {
                    if (titleEditController.isEditingJournal(focusedJournal.id)) {
                        InlineJournalTitleEditor(
                            value = titleEditController.draft,
                            onValueChange = { titleEditController.draft = it },
                            onConfirm = {
                                titleEditController.commit(focusedJournal, focusManager, keyboardController) { target, title ->
                                    if (onRenameJournal != null) {
                                        onRenameJournal(target, title)
                                    } else {
                                        onUpdateJournal(target, title, target.coverType, target.coverValue)
                                    }
                                }
                            },
                            onCancel = { titleEditController.cancel(focusManager, keyboardController) },
                            compact = true,
                            modifier = Modifier
                                .weight(1f)
                                .widthIn(max = 360.dp)
                                .padding(horizontal = 10.dp)
                        )
                    } else {
                        val editTitleCd = stringResource(R.string.cd_edit_journal_title)
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Text(
                                text = focusedJournal.title,
                                fontFamily = PlusJakartaSansFont,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 16.sp,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(1f, fill = false)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(onClickLabel = editTitleCd) {
                                        showJournalMenu = false
                                        showTopUtilityMenu = false
                                        titleEditController.start(focusedJournal)
                                    }
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                    .testTag("space_header_title")
                            )
                            Text(
                                text = "  ·  ",
                                fontFamily = PlusJakartaSansFont,
                                fontSize = 13.sp,
                                color = Color.White.copy(alpha = 0.52f)
                            )
                            Icon(
                                imageVector = Icons.Outlined.CheckCircle,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.86f),
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.size(4.dp))
                            Text(
                                text = stringResource(R.string.common_page_count, focusedPageCount),
                                fontFamily = PlusJakartaSansFont,
                                fontWeight = FontWeight.Medium,
                                fontSize = 13.sp,
                                color = Color.White.copy(alpha = 0.88f),
                                style = TextStyle(fontFeatureSettings = "tnum"),
                                maxLines = 1
                            )
                            if (journals.size > 1) {
                                Spacer(modifier = Modifier.width(10.dp))
                                ShelfPositionIndicator(
                                    focusedIndex = focusedJournalIndex,
                                    totalCount = journals.size,
                                    compact = true
                                )
                            }
                        }
                    }
                }

                Box {
                    IconButton(
                        onClick = {
                            if (titleEditController.isEditing) titleEditController.cancel(focusManager, keyboardController)
                            showJournalMenu = false
                            showTopUtilityMenu = true
                        },
                        modifier = Modifier.testTag("space_settings_button")
                    ) {
                        BadgedBox(
                            badge = {
                                if (trashedJournals.isNotEmpty()) {
                                    Badge(
                                        containerColor = TerracottaPrimary,
                                        modifier = Modifier.testTag("space_menu_trash_badge")
                                    ) {
                                        Text("${trashedJournals.size}", color = Color.White)
                                    }
                                }
                            }
                        ) {
                            FrostedTopCircle(icon = Icons.Rounded.Menu, contentDescription = stringResource(R.string.cd_shelf_menu))
                        }
                    }

                    DropdownMenu(
                        expanded = showTopUtilityMenu,
                        onDismissRequest = { showTopUtilityMenu = false },
                        modifier = Modifier.testTag("space_top_utility_menu")
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.common_search_journals_and_pages)) },
                            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                            onClick = {
                                showTopUtilityMenu = false
                                showSearchDialog = true
                            },
                            modifier = Modifier.testTag("space_search_button")
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    if (trashedJournals.isNotEmpty()) {
                                        stringResource(R.string.shelf_recycle_bin_count, trashedJournals.size)
                                    } else {
                                        stringResource(R.string.action_recycle_bin)
                                    }
                                )
                            },
                            leadingIcon = { Icon(Icons.Outlined.DeleteSweep, contentDescription = null) },
                            onClick = {
                                showTopUtilityMenu = false
                                showTrashSheet = true
                            },
                            modifier = Modifier.testTag("space_trash_button")
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.common_studio_settings)) },
                            leadingIcon = { Icon(Icons.Outlined.Settings, contentDescription = null) },
                            onClick = {
                                showTopUtilityMenu = false
                                showSettingsSheet = true
                            },
                            modifier = Modifier.testTag("space_settings_menu_item")
                        )
                    }
                }
            }

            // Portrait: Clean centered Journal Title + subtle ✓ N 页 subtitle right below top bar
            if (!isCompactLandscape && focusedJournal != null) {
                if (titleEditController.isEditingJournal(focusedJournal.id)) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(top = 2.dp, bottom = 2.dp, start = 24.dp, end = 24.dp)
                    ) {
                        InlineJournalTitleEditor(
                            value = titleEditController.draft,
                            onValueChange = { titleEditController.draft = it },
                            onConfirm = {
                                titleEditController.commit(focusedJournal, focusManager, keyboardController) { target, title ->
                                    if (onRenameJournal != null) {
                                        onRenameJournal(target, title)
                                    } else {
                                        onUpdateJournal(target, title, target.coverType, target.coverValue)
                                    }
                                }
                            },
                            onCancel = { titleEditController.cancel(focusManager, keyboardController) },
                            compact = false,
                            modifier = Modifier.widthIn(min = 200.dp, max = 320.dp)
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.CheckCircle,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.82f),
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = stringResource(R.string.common_page_count, focusedPageCount),
                                fontFamily = PlusJakartaSansFont,
                                fontWeight = FontWeight.Medium,
                                fontSize = 13.sp,
                                color = Color.White.copy(alpha = 0.84f),
                                style = TextStyle(fontFeatureSettings = "tnum")
                            )
                        }
                    }
                } else {
                    val editTitleCd = stringResource(R.string.cd_edit_journal_title)
                    AnimatedContent(
                        targetState = Triple(focusedJournal.id, focusedJournal.title, focusedPageCount),
                        transitionSpec = {
                            (fadeIn(tween(170)) togetherWith fadeOut(tween(120)))
                                .using(SizeTransform(clip = false))
                        },
                        label = "space3dTitle"
                    ) { (_, targetTitle, targetPageCount) ->
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(top = 2.dp, bottom = 2.dp, start = 24.dp, end = 24.dp)
                        ) {
                            Text(
                                text = targetTitle,
                                fontFamily = PlusJakartaSansFont,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 20.sp,
                                letterSpacing = 0.25.sp,
                                color = Color.White.copy(alpha = 0.97f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(onClickLabel = editTitleCd) {
                                        showJournalMenu = false
                                        showTopUtilityMenu = false
                                        titleEditController.start(focusedJournal)
                                    }
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                                    .testTag("space_header_title")
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.CheckCircle,
                                    contentDescription = null,
                                    tint = Color.White.copy(alpha = 0.82f),
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = stringResource(R.string.common_page_count, targetPageCount),
                                    fontFamily = PlusJakartaSansFont,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 13.sp,
                                    color = Color.White.copy(alpha = 0.84f),
                                    style = TextStyle(fontFeatureSettings = "tnum")
                                )
                            }
                        }
                    }
                }
                if (journals.size > 1) {
                    Spacer(modifier = Modifier.height(6.dp))
                    ShelfPositionIndicator(
                        focusedIndex = focusedJournalIndex,
                        totalCount = journals.size,
                        compact = false
                    )
                }
            }
        }

        // ZERO-JITTER 3D COVER BADGE MENU ANCHOR:
        // The dark-translucent circular sliders badge is rendered directly inside OpenGL ES on the
        // FrontCover matrix (0-frame lag, 0px jitter) and hit-tested via 3D OBB raycast.
        // Compose mounts only a tiny invisible menu anchor here while the DropdownMenu is expanded.
        if (showJournalMenu && focusedJournal != null) {
            SpaceCoverBadgeMenuAnchor(
                hudProvider = hudProvider,
                focusedJournal = focusedJournal,
                focusedIndex = focusedJournalIndex,
                journalsCount = journals.size,
                maxWidthPx = with(density) { maxWidth.toPx() },
                maxHeightPx = with(density) { maxHeight.toPx() },
                onDismiss = { showJournalMenu = false },
                onEdit = { openEditCoverStudio(focusedJournal) },
                onExport = { exportingJournal = focusedJournal },
                onDuplicate = { onDuplicateJournal(focusedJournal) },
                onMoveOrder = { delta -> onMoveJournalOrder(focusedJournal.id, delta) },
                onTrash = { confirmingTrashJournal = focusedJournal }
            )
        }

        // CROSS-JOURNAL DRAG-AND-DROP TARGET FEEDBACK & STACK COUNT BADGE OVER SHELF
        SpaceCrossJournalDropOverlay(
            hudProvider = hudProvider,
            journals = journals,
            isCompactLandscape = isCompactLandscape,
            maxWidthPx = with(density) { maxWidth.toPx() },
            maxHeightPx = with(density) { maxHeight.toPx() },
            modifier = Modifier.fillMaxSize()
        )

        // EMPTY SHELF GUIDANCE PILL
        if (focusedJournal == null) {
            SpaceEmptyShelfHintPill(
                hudProvider = hudProvider,
                modifier = Modifier.align(Alignment.Center)
            )
        }

        // BOTTOM FLOATING DOCK: 4 UNIFORM PURE-WHITE CIRCULAR BUTTONS [4-dot Grid] [Image] [T] [+]
        val hasFocusedJournal = focusedJournal != null
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .hudHorizontalSafePadding()
                .padding(bottom = if (isCompactLandscape) 12.dp else 20.dp, top = 6.dp)
                .graphicsLayer {
                    val chromeAlpha = computeSpaceChromeAlpha(hudProvider())
                    alpha = chromeAlpha
                    translationY = (1f - chromeAlpha) * 26f
                    val s = 0.94f + 0.06f * chromeAlpha
                    scaleX = s
                    scaleY = s
                },
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FourDotGridCircleButton(
                contentDescription = stringResource(R.string.cd_shelf_open_grid),
                testTag = "space_grid_open_button",
                enabled = hasFocusedJournal,
                onClick = {
                    if (focusedJournal != null) {
                        showJournalMenu = false
                        showTopUtilityMenu = false
                        onOpenFocusedJournalGrid(focusedJournal.id)
                    }
                }
            )

            Box {
                WhiteActionCircleButton(
                    icon = Icons.Outlined.Image,
                    contentDescription = stringResource(R.string.cd_import_photo_new_page),
                    testTag = "space_import_photo_button",
                    enabled = hasFocusedJournal,
                    onClick = {
                        if (focusedJournal != null) {
                            showJournalMenu = false
                            showTopUtilityMenu = false
                            showSpacePhotoMenu = true
                        }
                    }
                )
                PhotoSourceQuickDropdownMenu(
                    expanded = showSpacePhotoMenu && focusedJournal != null,
                    menuTestTag = "space_photo_source_menu",
                    cameraTestTag = "space_photo_source_camera",
                    galleryTestTag = "space_photo_source_gallery",
                    onDismiss = { showSpacePhotoMenu = false },
                    onTakePhoto = {
                        val targetId = focusedJournal?.id
                        showSpacePhotoMenu = false
                        if (targetId != null) {
                            shelfPhotoCaptureController.launchCamera(targetJournalId = targetId)
                        }
                    },
                    onPickFromGallery = {
                        val targetId = focusedJournal?.id
                        showSpacePhotoMenu = false
                        if (targetId != null) {
                            shelfPhotoCaptureController.launchGallery(targetJournalId = targetId)
                        }
                    }
                )
            }

            SerifTextCircleButton(
                contentDescription = stringResource(R.string.cd_new_text_note_page),
                testTag = "space_new_note_button",
                enabled = hasFocusedJournal,
                onClick = {
                    if (focusedJournal != null) {
                        onQuickCreateTextPageInJournal?.invoke(focusedJournal.id)
                    }
                }
            )

            WhiteActionCircleButton(
                icon = Icons.Rounded.Add,
                contentDescription = stringResource(R.string.common_new_physical_journal),
                testTag = "space_new_journal_fab",
                enabled = true,
                onClick = { openCreateCoverStudio() }
            )
        }
    }

    // MODALS & DIALOGS
    if (showSearchDialog) {
        GlobalSearchDialog(
            journals = journals,
            searchResults = searchResults,
            searchTotalCount = searchTotalCount,
            isSearching = isSearching,
            resolvedSearchQuery = resolvedSearchQuery,
            isSearchLoadingMore = isSearchLoadingMore,
            searchError = searchError,
            onSearchQueryChanged = onSearchQueryChanged,
            onLoadMoreSearchResults = onLoadMoreSearchResults,
            onRetrySearch = onRetrySearch,
            onDismiss = { showSearchDialog = false },
            onSelectJournal = { jId ->
                showSearchDialog = false
                showJournalMenu = false
                showTopUtilityMenu = false
                onSelectJournalFromSearch(jId)
            },
            onSelectPage = { jId, pId ->
                showSearchDialog = false
                showJournalMenu = false
                showTopUtilityMenu = false
                onOpenPageDirect(jId, pId)
            }
        )
    }

    if (showCreateSheet) {
        JournalCoverStudioSheet(
            initialTitle = "",
            initialCoverType = "BUILTIN",
            initialCoverValue = CoverCatalog.builtInCovers.first().id,
            initialTemplate = PaperTemplate.PURE_WHITE,
            isEditing = false,
            onDismiss = { clearCoverStudioState() },
            onImportCustomCover = onImportCustomCover,
            onImportCameraCover = onImportCameraCover,
            onShowMessage = { msg -> onShowUserMessage?.invoke(msg) },
            onConfirm = { title, cType, cVal, tmpl ->
                clearCoverStudioState()
                onCreateJournal(title, cType, cVal, tmpl)
            },
            onConfirmWithMeta = if (onCreateJournalWithMeta != null) {
                { title, cType, cVal, tmpl, scale, offX, offY, showTitle ->
                    clearCoverStudioState()
                    onCreateJournalWithMeta(title, cType, cVal, tmpl, scale, offX, offY, showTitle)
                }
            } else {
                null
            },
            onConfirmWithFullMeta = if (onCreateJournalWithFullMeta != null) {
                { title, cType, cVal, tmpl, scale, offX, offY, showTitle, spineColorArgb ->
                    clearCoverStudioState()
                    onCreateJournalWithFullMeta(title, cType, cVal, tmpl, scale, offX, offY, showTitle, spineColorArgb)
                }
            } else {
                null
            }
        )
    } else if (activeEditingSnapshot != null) {
        key(activeEditingSnapshot.id) {
            LaunchedEffect(activeEditingSnapshot.id) {
                onRequestJournalPages(activeEditingSnapshot.id)
            }
            val initialTemplate = remember(activeEditingSnapshot.id, activeEditingSnapshot.defaultTemplate) {
                PaperTemplate.entries.firstOrNull { it.name == activeEditingSnapshot.defaultTemplate }
                    ?: PaperTemplate.PURE_WHITE
            }
            JournalCoverStudioSheet(
                initialTitle = activeEditingSnapshot.title,
                initialCoverType = activeEditingSnapshot.coverType,
                initialCoverValue = activeEditingSnapshot.coverValue,
                initialTemplate = initialTemplate,
                isEditing = true,
                initialCoverCropScale = activeEditingSnapshot.coverCropScale,
                initialCoverCropOffsetX = activeEditingSnapshot.coverCropOffsetX,
                initialCoverCropOffsetY = activeEditingSnapshot.coverCropOffsetY,
                initialCoverShowTitle = activeEditingSnapshot.coverShowTitle,
                initialCoverSpineColorArgb = activeEditingSnapshot.coverSpineColorArgb,
                onDismiss = { clearCoverStudioState() },
                onImportCustomCover = onImportCustomCover,
                onImportCameraCover = onImportCameraCover,
                onShowMessage = { msg -> onShowUserMessage?.invoke(msg) },
                onConfirm = { title, cType, cVal, tmpl ->
                    val resolvedTarget = latestLiveEditingJournal
                    if (resolvedTarget != null) {
                        if (onUpdateJournalWithTemplate != null) {
                            onUpdateJournalWithTemplate(resolvedTarget, title, cType, cVal, tmpl)
                        } else {
                            onUpdateJournal(resolvedTarget, title, cType, cVal)
                        }
                        clearCoverStudioState()
                    } else if (latestHasObservedJournalsLoaded) {
                        clearCoverStudioState()
                        com.example.ui.components.cleanupCameraTempFilesNow(context)
                        notifySpaceUser(context.getString(R.string.cover_studio_editing_journal_missing))
                    }
                },
                onConfirmWithMeta = if (onUpdateJournalWithMeta != null) {
                    { title, cType, cVal, tmpl, scale, offX, offY, showTitle ->
                        val resolvedTarget = latestLiveEditingJournal
                        if (resolvedTarget != null) {
                            onUpdateJournalWithMeta(
                                resolvedTarget,
                                title,
                                cType,
                                cVal,
                                tmpl,
                                scale,
                                offX,
                                offY,
                                showTitle
                            )
                            clearCoverStudioState()
                        } else if (latestHasObservedJournalsLoaded) {
                            clearCoverStudioState()
                            com.example.ui.components.cleanupCameraTempFilesNow(context)
                            notifySpaceUser(context.getString(R.string.cover_studio_editing_journal_missing))
                        }
                    }
                } else {
                    null
                },
                onConfirmWithFullMeta = if (onUpdateJournalWithFullMeta != null) {
                    { title, cType, cVal, tmpl, scale, offX, offY, showTitle, spineColorArgb ->
                        val resolvedTarget = latestLiveEditingJournal
                        if (resolvedTarget != null) {
                            onUpdateJournalWithFullMeta(
                                resolvedTarget,
                                title,
                                cType,
                                cVal,
                                tmpl,
                                scale,
                                offX,
                                offY,
                                showTitle,
                                spineColorArgb
                            )
                            clearCoverStudioState()
                        } else if (latestHasObservedJournalsLoaded) {
                            clearCoverStudioState()
                            com.example.ui.components.cleanupCameraTempFilesNow(context)
                            notifySpaceUser(context.getString(R.string.cover_studio_editing_journal_missing))
                        }
                    }
                } else {
                    null
                },
                journalPages = editingJournalPages,
                onSelectPageAsCover = onRenderPageAsCover
            )
        }
    }

    exportingJournal?.let { target ->
        ScrollableHudBottomSheet(
            onDismissRequest = { exportingJournal = null },
            header = {
                Text(stringResource(R.string.shelf_export_pdf_title), style = MaterialTheme.typography.headlineMedium, color = InkCharcoal)
            }
        ) {
            Text(stringResource(R.string.shelf_export_pdf_journal, target.title), style = MaterialTheme.typography.bodyMedium, color = InkMuted)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = {
                        exportingJournal = null
                        onExportJournalPdf(target, false)
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = InkCharcoal)
                ) { Text(stringResource(R.string.export_pdf_single_page)) }
                OutlinedButton(
                    onClick = {
                        exportingJournal = null
                        onExportJournalPdf(target, true)
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp)
                ) { Text(stringResource(R.string.export_pdf_spread_binding)) }
            }
        }
    }

    confirmingTrashJournal?.let { target ->
        ScrollableHudDialog(
            onDismissRequest = { confirmingTrashJournal = null },
            modifier = Modifier.testTag("confirm_trash_journal_dialog"),
            title = { Text(stringResource(R.string.shelf_move_to_trash)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onTrashJournal(target)
                        confirmingTrashJournal = null
                    }
                ) { Text(stringResource(R.string.shelf_move_to_trash), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmingTrashJournal = null }) { Text(stringResource(R.string.common_cancel)) }
            }
        ) {
            Text(stringResource(R.string.shelf_move_to_trash_message, target.title))
        }
    }

    if (showTrashSheet) {
        ScrollableHudListBottomSheet(
            onDismissRequest = { showTrashSheet = false },
            header = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Rounded.RestoreFromTrash, contentDescription = null, tint = TerracottaPrimary)
                        Text(stringResource(R.string.shelf_trash_sheet_title), style = MaterialTheme.typography.headlineMedium, color = InkCharcoal)
                    }
                    Text(
                        text = stringResource(R.string.shelf_trash_sheet_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = InkMuted
                    )
                }
            },
            listTestTag = "trash_journal_list"
        ) {
            if (trashedJournals.isEmpty()) {
                item(key = "trash_empty") {
                    Text(
                        text = stringResource(R.string.shelf_trash_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = InkMuted,
                        modifier = Modifier.padding(vertical = 16.dp)
                    )
                }
            } else {
                items(trashedJournals, key = { it.id }) { trashed ->
                    val retentionLabel = remember(trashed.id, trashed.deletedAt) {
                        formatTrashRetentionRemaining(trashed.deletedAt)
                    }
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color.White,
                        border = BorderStroke(1.dp, StudioTrayBorder)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = trashed.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = InkCharcoal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = retentionLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = InkMuted,
                                    modifier = Modifier.testTag("trash_retention_${trashed.id}")
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                IconButton(
                                    onClick = { onRestoreJournal(trashed) },
                                    modifier = Modifier.testTag("trash_restore_${trashed.id}")
                                ) {
                                    Icon(Icons.Outlined.Restore, contentDescription = stringResource(R.string.cd_shelf_restore_journal), tint = TerracottaPrimary)
                                }
                                IconButton(
                                    onClick = { confirmingPermanentDeleteJournal = trashed },
                                    modifier = Modifier.testTag("trash_permanent_delete_${trashed.id}")
                                ) {
                                    Icon(Icons.Rounded.DeleteOutline, contentDescription = stringResource(R.string.shelf_permanent_delete), tint = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    confirmingPermanentDeleteJournal?.let { target ->
        ScrollableHudDialog(
            onDismissRequest = { confirmingPermanentDeleteJournal = null },
            modifier = Modifier.testTag("confirm_permanent_delete_dialog"),
            title = { Text(stringResource(R.string.shelf_permanent_delete_title)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onPermanentDeleteJournal(target)
                        confirmingPermanentDeleteJournal = null
                    },
                    modifier = Modifier.testTag("confirm_permanent_delete_button")
                ) { Text(stringResource(R.string.shelf_permanent_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(
                    onClick = { confirmingPermanentDeleteJournal = null },
                    modifier = Modifier.testTag("cancel_permanent_delete_button")
                ) { Text(stringResource(R.string.common_cancel)) }
            }
        ) {
            Text(stringResource(R.string.shelf_permanent_delete_message, target.title))
        }
    }

    if (showSettingsSheet) {
        StudioSettingsSheet(
            settings = settings,
            onDismiss = { showSettingsSheet = false },
            onTogglePalmRejection = onTogglePalmRejection,
            onToggleRewind = onToggleRewind,
            onToggleSmartShape = onToggleSmartShape,
            onToggleBarrelEraser = onToggleBarrelEraser,
            onSelectStylusPreset = onSelectStylusPreset,
            onTriggerBackupExport = onTriggerBackupExport,
            onTriggerBackupImport = onTriggerBackupImport,
            onUploadWebDav = onUploadWebDav,
            onDownloadWebDav = onDownloadWebDav,
            onTestWebDav = onTestWebDav,
            isSyncBusy = isSyncBusy,
            syncFeedback = syncFeedback,
            onDismissSyncFeedback = onDismissSyncFeedback
        )
    }
}

@Composable
private fun SpaceCoverBadgeMenuAnchor(
    hudProvider: () -> SceneHudSnapshot,
    focusedJournal: JournalEntity,
    focusedIndex: Int,
    journalsCount: Int,
    maxWidthPx: Float,
    maxHeightPx: Float,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
    onExport: () -> Unit,
    onDuplicate: () -> Unit,
    onMoveOrder: (Int) -> Unit,
    onTrash: () -> Unit
) {
    val isChromeVisible by remember(hudProvider) {
        derivedStateOf { computeSpaceChromeAlpha(hudProvider()) > 0.08f }
    }
    if (!isChromeVisible) return

    Box(
        modifier = Modifier
            .offset {
                val snap = hudProvider()
                val anchorNormX = snap.focusedCoverBadgeNormX.coerceIn(0.15f, 0.88f)
                val anchorNormY = snap.focusedCoverBadgeNormY.coerceIn(0.12f, 0.82f)
                IntOffset((anchorNormX * maxWidthPx).roundToInt(), (anchorNormY * maxHeightPx).roundToInt())
            }
            .size(1.dp)
    ) {
        DropdownMenu(
            expanded = true,
            onDismissRequest = onDismiss,
            modifier = Modifier.testTag("space_cover_badge_menu")
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.shelf_menu_edit_cover)) },
                leadingIcon = { Icon(Icons.Outlined.Edit, null) },
                onClick = {
                    onDismiss()
                    onEdit()
                }
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.shelf_export_pdf_title)) },
                leadingIcon = { Icon(Icons.Outlined.IosShare, null) },
                onClick = {
                    onDismiss()
                    onExport()
                }
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.shelf_menu_duplicate_journal)) },
                leadingIcon = { Icon(Icons.Outlined.ContentCopy, null) },
                onClick = {
                    onDismiss()
                    onDuplicate()
                }
            )
            if (focusedIndex > 0) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.shelf_menu_move_left)) },
                    leadingIcon = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, null) },
                    onClick = {
                        onDismiss()
                        onMoveOrder(-1)
                    }
                )
            }
            if (focusedIndex < journalsCount - 1) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.shelf_menu_move_right)) },
                    leadingIcon = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null) },
                    onClick = {
                        onDismiss()
                        onMoveOrder(1)
                    }
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.shelf_move_to_trash), color = MaterialTheme.colorScheme.error) },
                leadingIcon = {
                    Icon(Icons.Rounded.DeleteOutline, null, tint = MaterialTheme.colorScheme.error)
                },
                onClick = {
                    onDismiss()
                    onTrash()
                }
            )
        }
    }
}

@Composable
private fun SpaceEmptyShelfHintPill(
    hudProvider: () -> SceneHudSnapshot,
    modifier: Modifier = Modifier
) {
    val isVisible by remember(hudProvider) {
        derivedStateOf { computeSpaceChromeAlpha(hudProvider()) > 0.1f }
    }
    if (!isVisible) return

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = Color(0xD81D2335),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)),
        shadowElevation = 8.dp,
        modifier = modifier
            .padding(horizontal = 28.dp)
            .graphicsLayer { alpha = computeSpaceChromeAlpha(hudProvider()) }
            .testTag("space_empty_hint")
    ) {
        Text(
            text = stringResource(R.string.shelf_empty_hint),
            fontFamily = PlusJakartaSansFont,
            fontWeight = FontWeight.Medium,
            fontSize = 14.sp,
            color = Color.White.copy(alpha = 0.92f),
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp)
        )
    }
}

@Composable
private fun PagesEmptyJournalHintCard(
    hudProvider: () -> SceneHudSnapshot,
    onCreateFirstPage: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isVisible by remember(hudProvider) {
        derivedStateOf {
            val hud = hudProvider()
            (hud.mode == SceneMode.FAN_SPREAD || hud.mode == SceneMode.GRID) &&
                computePagesChromeAlpha(hud) > 0.1f
        }
    }
    if (!isVisible) return

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = Color(0xD81D2335),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)),
        shadowElevation = 8.dp,
        modifier = modifier
            .padding(horizontal = 28.dp)
            .graphicsLayer { alpha = computePagesChromeAlpha(hudProvider()) }
            .testTag("pages_empty_hint_card")
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 22.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.pages_empty_title),
                fontFamily = PlusJakartaSansFont,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
                color = Color.White.copy(alpha = 0.94f)
            )
            Text(
                text = stringResource(R.string.pages_empty_subtitle),
                fontFamily = PlusJakartaSansFont,
                fontWeight = FontWeight.Normal,
                fontSize = 13.sp,
                color = Color.White.copy(alpha = 0.72f)
            )
            Surface(
                onClick = onCreateFirstPage,
                shape = RoundedCornerShape(999.dp),
                color = Color.White,
                shadowElevation = 4.dp,
                modifier = Modifier.testTag("pages_empty_create_first_page_button")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                        tint = Color(0xFF1A1E2B),
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = stringResource(R.string.pages_empty_create_first),
                        fontFamily = PlusJakartaSansFont,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        color = Color(0xFF1A1E2B)
                    )
                }
            }
        }
    }
}

/**
 * Layer 3 Transparent Compose HUD for Open Pages (3D Plane Grid <-> 3D Fan Spread).
 * Completely transparent in the center viewport so all 3D card raycasts, scrolling, 24x2 curling
 * leaf drags, and 2-finger pinches pass seamlessly to Paper3DTextureView!
 */
internal fun formatPagesCounterLabel(
    isMultiSelectMode: Boolean,
    isGridMode: Boolean,
    selectedCount: Int,
    currentPageIndex: Int,
    totalPages: Int
): String {
    val context = InkPaperApplication.requireAppContext()
    val safeTotal = totalPages.coerceAtLeast(0)
    return when {
        isMultiSelectMode -> context.getString(R.string.pages_counter_selected, selectedCount.coerceAtLeast(0), safeTotal)
        !isGridMode && safeTotal > 0 -> {
            val currentPage = (currentPageIndex + 1).coerceIn(1, safeTotal)
            context.getString(R.string.pages_counter_current, currentPage, safeTotal)
        }
        else -> context.getString(R.string.common_page_count, safeTotal)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PagesHudOverlay(
    hud: SceneHudSnapshot,
    journal: JournalEntity?,
    pages: List<PageEntity>,
    allJournals: List<JournalEntity>,
    settings: StudioSettings,
    searchResults: List<PageSearchResult> = emptyList(),
    searchTotalCount: Int = searchResults.size,
    isSearching: Boolean = false,
    resolvedSearchQuery: String? = null,
    isSearchLoadingMore: Boolean = false,
    searchError: Boolean = false,
    onSearchQueryChanged: (String) -> Unit = {},
    onLoadMoreSearchResults: () -> Unit = {},
    onRetrySearch: () -> Unit = {},
    parsePageContent: suspend (String) -> PageContent,
    onBackToShelf: () -> Unit,
    onToggleGridAndFan: () -> Unit,
    onSetMultiSelect: (Boolean) -> Unit,
    onScrollToFanPage: (Int) -> Unit,
    onOpenJournal: (String) -> Unit,
    onOpenPageDirect: (journalId: String, pageId: String) -> Unit,
    onCreatePageAfter: (insertAfterIndex: Int?, onCreated: (PageEntity) -> Unit) -> Unit,
    onCreatePageWithPhoto: (Uri) -> Unit,
    onCreatePageWithNote: (text: String, style: NoteFontStyle) -> Unit,
    onDuplicatePage: (PageEntity) -> Unit,
    onDuplicatePages: (List<PageEntity>) -> Unit,
    onDeletePage: (PageEntity) -> Unit,
    onDeletePages: (List<PageEntity>) -> Unit,
    onReorderPage: (String, Int) -> Unit,
    onMovePageToJournal: (PageEntity, JournalEntity) -> Unit,
    onMovePagesToJournal: (List<PageEntity>, JournalEntity) -> Unit,
    onApplyTemplate: (String, PaperTemplate, Boolean) -> Unit,
    onToggleGrain: (String, Boolean) -> Unit,
    onSetPageTint: (String, Long?) -> Unit,
    onExportPageImage: (PageEntity, Boolean, Boolean) -> Unit,
    onExportPdf: (JournalEntity, Boolean) -> Unit,
    onReportSafeAreaRatios: (topRatio: Float, bottomRatio: Float) -> Unit,
    onTogglePalmRejection: (Boolean) -> Unit,
    onToggleRewind: (Boolean) -> Unit,
    onToggleSmartShape: (Boolean) -> Unit,
    onToggleBarrelEraser: (Boolean) -> Unit,
    onSelectStylusPreset: (StylusPreset) -> Unit,
    onTriggerBackupExport: () -> Unit,
    onTriggerBackupImport: () -> Unit,
    onUploadWebDav: (String, String, String) -> Unit,
    onDownloadWebDav: (String, String, String) -> Unit,
    onTestWebDav: (String, String, String) -> Unit = { _, _, _ -> },
    onDuplicatePageWithCallback: ((PageEntity, (PageEntity) -> Unit) -> Unit)? = null,
    onFocusPageWhenAvailable: (String) -> Unit = {},
    onSetPageAsJournalCover: ((JournalEntity, PageEntity) -> Unit)? = null,
    onQuickCreateTextPage: (() -> Unit)? = null,
    onCreatePageWithCameraPhoto: ((uri: Uri, onImportFinished: () -> Unit) -> Unit)? = null,
    onShowUserMessage: ((String) -> Unit)? = null,
    onExportPageImageWithAction: ((PageEntity, Boolean, Boolean, ExportAction) -> Unit)? = null,
    onRenameJournal: ((JournalEntity, String) -> Unit)? = null,
    isSyncBusy: Boolean = false,
    syncFeedback: SettingsSyncFeedback? = null,
    onDismissSyncFeedback: () -> Unit = {}
) {
    val latestHud = rememberUpdatedState(hud)
    PagesHudOverlay(
        hudProvider = remember(latestHud) { { latestHud.value } },
        journal = journal,
        pages = pages,
        allJournals = allJournals,
        settings = settings,
        searchResults = searchResults,
        searchTotalCount = searchTotalCount,
        isSearching = isSearching,
        resolvedSearchQuery = resolvedSearchQuery,
        isSearchLoadingMore = isSearchLoadingMore,
        searchError = searchError,
        onSearchQueryChanged = onSearchQueryChanged,
        onLoadMoreSearchResults = onLoadMoreSearchResults,
        onRetrySearch = onRetrySearch,
        parsePageContent = parsePageContent,
        onBackToShelf = onBackToShelf,
        onToggleGridAndFan = onToggleGridAndFan,
        onSetMultiSelect = onSetMultiSelect,
        onScrollToFanPage = onScrollToFanPage,
        onOpenJournal = onOpenJournal,
        onOpenPageDirect = onOpenPageDirect,
        onCreatePageAfter = onCreatePageAfter,
        onCreatePageWithPhoto = onCreatePageWithPhoto,
        onCreatePageWithNote = onCreatePageWithNote,
        onDuplicatePage = onDuplicatePage,
        onDuplicatePages = onDuplicatePages,
        onDeletePage = onDeletePage,
        onDeletePages = onDeletePages,
        onReorderPage = onReorderPage,
        onMovePageToJournal = onMovePageToJournal,
        onMovePagesToJournal = onMovePagesToJournal,
        onApplyTemplate = onApplyTemplate,
        onToggleGrain = onToggleGrain,
        onSetPageTint = onSetPageTint,
        onExportPageImage = onExportPageImage,
        onExportPdf = onExportPdf,
        onReportSafeAreaRatios = onReportSafeAreaRatios,
        onTogglePalmRejection = onTogglePalmRejection,
        onToggleRewind = onToggleRewind,
        onToggleSmartShape = onToggleSmartShape,
        onToggleBarrelEraser = onToggleBarrelEraser,
        onSelectStylusPreset = onSelectStylusPreset,
        onTriggerBackupExport = onTriggerBackupExport,
        onTriggerBackupImport = onTriggerBackupImport,
        onUploadWebDav = onUploadWebDav,
        onDownloadWebDav = onDownloadWebDav,
        onTestWebDav = onTestWebDav,
        onDuplicatePageWithCallback = onDuplicatePageWithCallback,
        onFocusPageWhenAvailable = onFocusPageWhenAvailable,
        onSetPageAsJournalCover = onSetPageAsJournalCover,
        onQuickCreateTextPage = onQuickCreateTextPage,
        onCreatePageWithCameraPhoto = onCreatePageWithCameraPhoto,
        onShowUserMessage = onShowUserMessage,
        onExportPageImageWithAction = onExportPageImageWithAction,
        onRenameJournal = onRenameJournal,
        isSyncBusy = isSyncBusy,
        syncFeedback = syncFeedback,
        onDismissSyncFeedback = onDismissSyncFeedback
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PagesHudOverlay(
    hudProvider: () -> SceneHudSnapshot,
    journal: JournalEntity?,
    pages: List<PageEntity>,
    allJournals: List<JournalEntity>,
    settings: StudioSettings,
    searchResults: List<PageSearchResult> = emptyList(),
    searchTotalCount: Int = searchResults.size,
    isSearching: Boolean = false,
    resolvedSearchQuery: String? = null,
    isSearchLoadingMore: Boolean = false,
    searchError: Boolean = false,
    onSearchQueryChanged: (String) -> Unit = {},
    onLoadMoreSearchResults: () -> Unit = {},
    onRetrySearch: () -> Unit = {},
    parsePageContent: suspend (String) -> PageContent,
    onBackToShelf: () -> Unit,
    onToggleGridAndFan: () -> Unit,
    onSetMultiSelect: (Boolean) -> Unit,
    onScrollToFanPage: (Int) -> Unit,
    onOpenJournal: (String) -> Unit,
    onOpenPageDirect: (journalId: String, pageId: String) -> Unit,
    onCreatePageAfter: (insertAfterIndex: Int?, onCreated: (PageEntity) -> Unit) -> Unit,
    onCreatePageWithPhoto: (Uri) -> Unit,
    onCreatePageWithNote: (text: String, style: NoteFontStyle) -> Unit,
    onDuplicatePage: (PageEntity) -> Unit,
    onDuplicatePages: (List<PageEntity>) -> Unit,
    onDeletePage: (PageEntity) -> Unit,
    onDeletePages: (List<PageEntity>) -> Unit,
    onReorderPage: (String, Int) -> Unit,
    onMovePageToJournal: (PageEntity, JournalEntity) -> Unit,
    onMovePagesToJournal: (List<PageEntity>, JournalEntity) -> Unit,
    onApplyTemplate: (String, PaperTemplate, Boolean) -> Unit,
    onToggleGrain: (String, Boolean) -> Unit,
    onSetPageTint: (String, Long?) -> Unit,
    onExportPageImage: (PageEntity, Boolean, Boolean) -> Unit,
    onExportPdf: (JournalEntity, Boolean) -> Unit,
    onReportSafeAreaRatios: (topRatio: Float, bottomRatio: Float) -> Unit,
    onTogglePalmRejection: (Boolean) -> Unit,
    onToggleRewind: (Boolean) -> Unit,
    onToggleSmartShape: (Boolean) -> Unit,
    onToggleBarrelEraser: (Boolean) -> Unit,
    onSelectStylusPreset: (StylusPreset) -> Unit,
    onTriggerBackupExport: () -> Unit,
    onTriggerBackupImport: () -> Unit,
    onUploadWebDav: (String, String, String) -> Unit,
    onDownloadWebDav: (String, String, String) -> Unit,
    onTestWebDav: (String, String, String) -> Unit = { _, _, _ -> },
    onDuplicatePageWithCallback: ((PageEntity, (PageEntity) -> Unit) -> Unit)? = null,
    onFocusPageWhenAvailable: (String) -> Unit = {},
    onSetPageAsJournalCover: ((JournalEntity, PageEntity) -> Unit)? = null,
    onQuickCreateTextPage: (() -> Unit)? = null,
    onCreatePageWithCameraPhoto: ((uri: Uri, onImportFinished: () -> Unit) -> Unit)? = null,
    onShowUserMessage: ((String) -> Unit)? = null,
    onExportPageImageWithAction: ((PageEntity, Boolean, Boolean, ExportAction) -> Unit)? = null,
    onRenameJournal: ((JournalEntity, String) -> Unit)? = null,
    isSyncBusy: Boolean = false,
    syncFeedback: SettingsSyncFeedback? = null,
    onDismissSyncFeedback: () -> Unit = {}
) {
    LocalHudRecompositionTracker.current?.invoke("PagesHudOverlay")

    val context = androidx.compose.ui.platform.LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    val isGridMode by remember(hudProvider) {
        derivedStateOf { hudProvider().gridFanBlend >= 0.5f }
    }
    val isMultiSelectMode by remember(hudProvider) {
        derivedStateOf { hudProvider().isMultiSelectMode }
    }
    val selectedPageIds by remember(hudProvider) {
        derivedStateOf { hudProvider().selectedPageIds }
    }
    val currentPageIndex by remember(hudProvider) {
        derivedStateOf { hudProvider().currentPageIndex }
    }
    val currentIdx = currentPageIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
    val focusedPage = pages.getOrNull(currentIdx)
    val selectedPagesList = remember(pages, selectedPageIds) {
        pages.filter { it.id in selectedPageIds }
    }

    var showExportSheet by remember { mutableStateOf(false) }
    var styleEditingPageId by remember { mutableStateOf<String?>(null) }
    var movingPages by remember { mutableStateOf<List<PageEntity>>(emptyList()) }
    var pendingBatchDeletePages by remember { mutableStateOf<List<PageEntity>>(emptyList()) }
    var showPageMenu by remember { mutableStateOf(false) }
    var showGridPhotoMenu by remember { mutableStateOf(false) }
    var showSearchDialog by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    val titleEditController = remember { InlineJournalTitleController() }

    LaunchedEffect(journal?.id, isGridMode) {
        if (titleEditController.isEditing) {
            titleEditController.cancel(focusManager, keyboardController)
        }
    }

    LaunchedEffect(hudProvider) {
        snapshotFlow { computePagesChromeAlpha(hudProvider()) > 0.08f }
            .distinctUntilChanged()
            .collect { isInteractive ->
                if (!isInteractive && titleEditController.isEditing) {
                    titleEditController.cancel(focusManager, keyboardController)
                }
            }
    }

    fun notifyGridUser(message: String) {
        if (onShowUserMessage != null) {
            onShowUserMessage(message)
        } else {
            runCatching { Toast.makeText(context, message, Toast.LENGTH_SHORT).show() }
        }
    }

    val gridPhotoCaptureController = com.example.ui.components.rememberSafePhotoCaptureController(
        onGalleryPicked = { _, uri -> onCreatePageWithPhoto(uri) },
        onCameraCaptured = { _, captureUri, cleanupTempFile ->
            if (onCreatePageWithCameraPhoto != null) {
                onCreatePageWithCameraPhoto(captureUri, cleanupTempFile)
            } else {
                onCreatePageWithPhoto(captureUri)
            }
        },
        onShowMessage = { message -> notifyGridUser(message) }
    )

    BackHandler {
        if (titleEditController.isEditing) {
            titleEditController.cancel(focusManager, keyboardController)
        } else if (isMultiSelectMode) {
            onSetMultiSelect(false)
        } else {
            onBackToShelf()
        }
    }

    val statusTopDp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottomDp = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val density = LocalDensity.current

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        // Collapse top title & page count into ONE single inline bar in Landscape OR Accordion mode!
        // In Landscape Accordion mode, keep vertical HUD margins compact so the concertina fills the viewport boldly without overlapping buttons.
        val isLandscape = maxWidth > maxHeight
        val isCompactHeader = isLandscape || maxHeight < 540.dp || !isGridMode
        val viewportH = maxHeight.value.coerceAtLeast(320f)
        val headerHeightDp = when {
            isLandscape && !isGridMode -> 48f
            isCompactHeader -> 58f
            else -> 118f
        }
        val showFanPageScrubber = shouldShowFanPageScrubber(
            isGridMode = isGridMode,
            isMultiSelectMode = isMultiSelectMode,
            pageCount = pages.size
        )
        val safeTopRatio = ((statusTopDp.value + headerHeightDp) / viewportH).coerceIn(0.08f, 0.28f)
        val safeBottomRatio = computePagesSafeBottomRatio(
            navBottomDp = navBottomDp.value,
            viewportHeightDp = viewportH,
            isLandscape = isLandscape,
            isCompactHeader = isCompactHeader,
            isGridMode = isGridMode,
            isMultiSelectMode = isMultiSelectMode,
            pageCount = pages.size
        )

        LaunchedEffect(safeTopRatio, safeBottomRatio) {
            onReportSafeAreaRatios(safeTopRatio, safeBottomRatio)
        }

        val pageCounterLabel = formatPagesCounterLabel(
            isMultiSelectMode = isMultiSelectMode,
            isGridMode = isGridMode,
            selectedCount = selectedPageIds.size,
            currentPageIndex = currentPageIndex,
            totalPages = pages.size
        )

        // TOP CHROME: SINGLE COMPACT LINE IN LANDSCAPE; CENTERED 2-LINE HEADER IN PORTRAIT ACCORDION; CLEAN STACKED HEADER IN PORTRAIT GRID
        val isPortraitAccordion = !isLandscape && !isGridMode && maxWidth < 600.dp
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .hudHorizontalSafePadding()
                .graphicsLayer {
                    val chromeAlpha = computePagesChromeAlpha(hudProvider())
                    alpha = chromeAlpha
                    translationY = (1f - chromeAlpha) * -18f
                },
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier
                    .widthIn(max = 1120.dp)
                    .fillMaxWidth()
                    .padding(
                        horizontal = if (isPortraitAccordion) 4.dp else 12.dp,
                        vertical = if (isCompactHeader) 4.dp else 8.dp
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(if (isPortraitAccordion) 0.dp else 2.dp)
                ) {
                    IconButton(
                        onClick = {
                            if (titleEditController.isEditing) titleEditController.cancel(focusManager, keyboardController)
                            onBackToShelf()
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("pages_back_to_space_button")
                    ) {
                        FrostedTopCircle(
                            icon = Icons.AutoMirrored.Outlined.LibraryBooks,
                            contentDescription = stringResource(R.string.action_back_to_space)
                        )
                    }
                    IconButton(
                        onClick = {
                            if (titleEditController.isEditing) titleEditController.cancel(focusManager, keyboardController)
                            onToggleGridAndFan()
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("pages_toggle_spread_button")
                    ) {
                        FrostedTopCircle(
                            icon = if (isGridMode) Icons.Outlined.AutoStories else Icons.Outlined.GridView,
                            contentDescription = stringResource(if (isGridMode) R.string.cd_pages_switch_to_fan else R.string.cd_pages_switch_to_grid),
                            active = !isGridMode
                        )
                    }
                }

                // Centered header in Landscape or Accordion mode:
                // - Portrait Accordion: 2-line compact Column (Title on top, ✓ page counter below) so title gets full center width (~200dp+) without colliding with counter or expanding bar height beyond 48dp.
                // - Landscape / Wide Accordion: sleek single-line Title · ✓ page counter.
                val isEditingCurrentJournalTitle = titleEditController.isEditingJournal(journal?.id)
                val editPagesTitleCd = stringResource(R.string.cd_edit_journal_title)
                if (isCompactHeader) {
                    if (isPortraitAccordion) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            if (isEditingCurrentJournalTitle) {
                                InlineJournalTitleEditor(
                                    value = titleEditController.draft,
                                    onValueChange = { titleEditController.draft = it },
                                    onConfirm = {
                                        titleEditController.commit(journal, focusManager, keyboardController) { target, title ->
                                            onRenameJournal?.invoke(target, title)
                                        }
                                    },
                                    onCancel = { titleEditController.cancel(focusManager, keyboardController) },
                                    compact = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            } else {
                                Text(
                                    text = journal?.title ?: stringResource(R.string.common_journal_default),
                                    fontFamily = PlusJakartaSansFont,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 15.sp,
                                    lineHeight = 19.sp,
                                    letterSpacing = 0.15.sp,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .then(
                                            if (journal != null) {
                                                Modifier.clickable(onClickLabel = editPagesTitleCd) {
                                                    titleEditController.start(journal)
                                                }
                                            } else {
                                                Modifier
                                            }
                                        )
                                        .padding(horizontal = 4.dp, vertical = 1.dp)
                                        .testTag("pages_header_title")
                                )
                            }
                            Spacer(modifier = Modifier.height(1.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.CheckCircle,
                                    contentDescription = null,
                                    tint = Color.White.copy(alpha = 0.84f),
                                    modifier = Modifier.size(12.dp)
                                )
                                Spacer(modifier = Modifier.width(3.dp))
                                Text(
                                    text = pageCounterLabel,
                                    fontFamily = PlusJakartaSansFont,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 12.sp,
                                    lineHeight = 15.sp,
                                    color = Color.White.copy(alpha = 0.86f),
                                    style = TextStyle(fontFeatureSettings = "tnum"),
                                    maxLines = 1
                                )
                            }
                        }
                    } else if (isEditingCurrentJournalTitle) {
                        InlineJournalTitleEditor(
                            value = titleEditController.draft,
                            onValueChange = { titleEditController.draft = it },
                            onConfirm = {
                                titleEditController.commit(journal, focusManager, keyboardController) { target, title ->
                                    onRenameJournal?.invoke(target, title)
                                }
                            },
                            onCancel = { titleEditController.cancel(focusManager, keyboardController) },
                            compact = true,
                            modifier = Modifier
                                .weight(1f)
                                .widthIn(max = 360.dp)
                                .padding(horizontal = 10.dp)
                        )
                    } else {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Text(
                                text = journal?.title ?: stringResource(R.string.common_journal_default),
                                fontFamily = PlusJakartaSansFont,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 16.sp,
                                letterSpacing = 0.2.sp,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(1f, fill = false)
                                    .clip(RoundedCornerShape(8.dp))
                                    .then(
                                        if (journal != null) {
                                            Modifier.clickable(onClickLabel = editPagesTitleCd) {
                                                titleEditController.start(journal)
                                            }
                                        } else {
                                            Modifier
                                        }
                                    )
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                    .testTag("pages_header_title")
                            )
                            Text(
                                text = "  ·  ",
                                fontFamily = PlusJakartaSansFont,
                                fontSize = 13.sp,
                                color = Color.White.copy(alpha = 0.52f)
                            )
                            Icon(
                                imageVector = Icons.Outlined.CheckCircle,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.86f),
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.size(4.dp))
                            Text(
                                text = pageCounterLabel,
                                fontFamily = PlusJakartaSansFont,
                                fontWeight = FontWeight.Medium,
                                fontSize = 13.sp,
                                color = Color.White.copy(alpha = 0.88f),
                                style = TextStyle(fontFeatureSettings = "tnum"),
                                maxLines = 1
                            )
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(if (isPortraitAccordion) 0.dp else 2.dp)
                ) {
                    IconButton(
                        onClick = {
                            if (titleEditController.isEditing) titleEditController.cancel(focusManager, keyboardController)
                            showSearchDialog = true
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("pages_search_button")
                    ) {
                        FrostedTopCircle(icon = Icons.Rounded.Search, contentDescription = stringResource(R.string.common_search_journals_and_pages))
                    }
                    IconButton(
                        onClick = {
                            if (titleEditController.isEditing) titleEditController.cancel(focusManager, keyboardController)
                            showSettingsSheet = true
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("pages_settings_button")
                    ) {
                        FrostedTopCircle(icon = Icons.Outlined.Settings, contentDescription = stringResource(R.string.cd_pages_settings))
                    }
                }
            }

            if (!isCompactHeader) {
                val isEditingCurrentJournalTitle = titleEditController.isEditingJournal(journal?.id)
                val editPagesTitleCd = stringResource(R.string.cd_edit_journal_title)
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(top = 2.dp, bottom = 4.dp, start = 24.dp, end = 24.dp)
                ) {
                    if (isEditingCurrentJournalTitle) {
                        InlineJournalTitleEditor(
                            value = titleEditController.draft,
                            onValueChange = { titleEditController.draft = it },
                            onConfirm = {
                                titleEditController.commit(journal, focusManager, keyboardController) { target, title ->
                                    onRenameJournal?.invoke(target, title)
                                }
                            },
                            onCancel = { titleEditController.cancel(focusManager, keyboardController) },
                            compact = false,
                            modifier = Modifier.widthIn(min = 200.dp, max = 320.dp)
                        )
                    } else {
                        Text(
                            text = journal?.title ?: stringResource(R.string.common_journal_default),
                            fontFamily = PlusJakartaSansFont,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 21.sp,
                            letterSpacing = 0.3.sp,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .then(
                                    if (journal != null) {
                                        Modifier.clickable(onClickLabel = editPagesTitleCd) {
                                            titleEditController.start(journal)
                                        }
                                    } else {
                                        Modifier
                                    }
                                )
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                                .testTag("pages_header_title")
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.CheckCircle,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.82f),
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = pageCounterLabel,
                            fontFamily = PlusJakartaSansFont,
                            fontWeight = FontWeight.Medium,
                            fontSize = 13.sp,
                            color = Color.White.copy(alpha = 0.84f),
                            style = TextStyle(fontFeatureSettings = "tnum")
                        )
                    }
                }
            }
        }

        // BOUNDARY OVERSCROLL HINT PILL IN ACCORDION MODE (First-page right-pull to close, Last-page left-pull to add page)
        PagesFanBoundaryHintPill(
            isGridMode = isGridMode,
            isCompactHeader = isCompactHeader,
            hudProvider = hudProvider,
            modifier = Modifier.align(Alignment.TopCenter)
        )

        // DRAG STACK COUNT BADGE & TOP CROSS-JOURNAL HOTZONE FEEDBACK
        PagesDragStackFeedbackOverlay(
            isCompactHeader = isCompactHeader,
            hudProvider = hudProvider,
            maxWidthPx = with(density) { maxWidth.toPx() },
            maxHeightPx = with(density) { maxHeight.toPx() },
            modifier = Modifier.fillMaxSize()
        )

        // EMPTY JOURNAL GUIDANCE CARD (Centered in viewport when pages.isEmpty() in FAN_SPREAD or GRID)
        if (pages.isEmpty()) {
            PagesEmptyJournalHintCard(
                hudProvider = hudProvider,
                onCreateFirstPage = {
                    onCreatePageAfter(null) { created ->
                        onFocusPageWhenAvailable(created.id)
                    }
                },
                modifier = Modifier.align(Alignment.Center)
            )
        }

        // SOFT NATURAL BOTTOM GRADIENT SCRIM IN GRID MODE:
        // Blends seamlessly with the deep twilight-navy backdrop (#272F46) beneath the 4 white floating Dock buttons
        // so scrolled page cards never clash awkwardly behind the circular buttons (touch pass-through).
        PagesGridBottomScrim(
            isGridMode = isGridMode,
            isMultiSelectMode = isMultiSelectMode,
            isCompactHeader = isCompactHeader,
            navBottomDp = navBottomDp,
            hudProvider = hudProvider,
            modifier = Modifier.align(Alignment.BottomCenter)
        )

        // BOTTOM FLOATING ACTION DOCK (1:1 DISTINCT BETWEEN GRID AND ACCORDION READING MODE!)
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .hudHorizontalSafePadding()
                .padding(bottom = if (isCompactHeader) 12.dp else 20.dp, top = 4.dp)
                .graphicsLayer {
                    val chromeAlpha = computePagesChromeAlpha(hudProvider())
                    alpha = chromeAlpha
                    translationY = (1f - chromeAlpha) * 26f
                    val s = 0.94f + 0.06f * chromeAlpha
                    scaleX = s
                    scaleY = s
                },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            AnimatedVisibility(
                visible = isGridMode && isMultiSelectMode,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = Color(0xEC222531),
                    border = BorderStroke(0.8.dp, Color.White.copy(alpha = 0.16f)),
                    shadowElevation = 10.dp
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        if (selectedPagesList.size == 1) {
                            IconButton(onClick = { styleEditingPageId = selectedPagesList.first().id }) {
                                Icon(Icons.Outlined.Palette, contentDescription = stringResource(R.string.cd_pages_paper_style), tint = Color.White, modifier = Modifier.size(19.dp))
                            }
                        }
                        IconButton(
                            enabled = selectedPagesList.isNotEmpty(),
                            onClick = {
                                onDuplicatePages(selectedPagesList)
                                onSetMultiSelect(false)
                            }
                        ) {
                            Icon(
                                Icons.Outlined.ContentCopy,
                                contentDescription = stringResource(R.string.cd_pages_duplicate_selected),
                                tint = Color.White.copy(alpha = if (selectedPagesList.isNotEmpty()) 0.94f else 0.35f),
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        if (allJournals.size > 1) {
                            IconButton(
                                enabled = selectedPagesList.isNotEmpty(),
                                onClick = { movingPages = selectedPagesList }
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Rounded.DriveFileMove,
                                    contentDescription = stringResource(R.string.common_move_to_other_journal),
                                    tint = Color.White.copy(alpha = if (selectedPagesList.isNotEmpty()) 0.94f else 0.35f),
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }
                        IconButton(
                            enabled = selectedPagesList.isNotEmpty(),
                            onClick = {
                                if (selectedPagesList.size >= 2) {
                                    pendingBatchDeletePages = selectedPagesList
                                } else {
                                    onDeletePages(selectedPagesList)
                                    onSetMultiSelect(false)
                                }
                            },
                            modifier = Modifier.testTag("pages_batch_delete_button")
                        ) {
                            Icon(
                                Icons.Rounded.DeleteOutline,
                                contentDescription = stringResource(R.string.cd_pages_delete_selected),
                                tint = if (selectedPagesList.isNotEmpty()) Color(0xFFFF8C82) else Color.White.copy(alpha = 0.35f),
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        IconButton(onClick = { onSetMultiSelect(false) }) {
                            Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.cd_pages_exit_multiselect), tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(19.dp))
                        }
                    }
                }
            }

            if (showFanPageScrubber) {
                PagesFanScrubber(
                    hudProvider = hudProvider,
                    currentPageIndex = currentIdx,
                    totalPages = pages.size,
                    isLandscape = isLandscape,
                    onScrollToFanPage = onScrollToFanPage
                )
            }

            AnimatedContent(
                targetState = isGridMode,
                transitionSpec = {
                    (fadeIn(tween(180)) + scaleIn(initialScale = 0.92f, animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMedium))) togetherWith
                        (fadeOut(tween(130)) + scaleOut(targetScale = 0.92f, animationSpec = tween(130)))
                },
                label = "pagesDockMode"
            ) { gridMode ->
                if (gridMode) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        WhiteActionCircleButton(
                            icon = if (isMultiSelectMode) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                            contentDescription = stringResource(if (isMultiSelectMode) R.string.cd_pages_finish_multiselect else R.string.cd_pages_enter_multiselect),
                            testTag = "grid_multiselect_button",
                            onClick = { onSetMultiSelect(!isMultiSelectMode) }
                        )
                        Box {
                            WhiteActionCircleButton(
                                icon = Icons.Outlined.Image,
                                contentDescription = stringResource(R.string.cd_import_photo_new_page),
                                testTag = "grid_import_photo_button",
                                onClick = { showGridPhotoMenu = true }
                            )
                            PhotoSourceQuickDropdownMenu(
                                expanded = showGridPhotoMenu,
                                menuTestTag = "grid_photo_source_menu",
                                cameraTestTag = "grid_photo_source_camera",
                                galleryTestTag = "grid_photo_source_gallery",
                                onDismiss = { showGridPhotoMenu = false },
                                onTakePhoto = {
                                    showGridPhotoMenu = false
                                    gridPhotoCaptureController.launchCamera(targetJournalId = journal?.id)
                                },
                                onPickFromGallery = {
                                    showGridPhotoMenu = false
                                    gridPhotoCaptureController.launchGallery(targetJournalId = journal?.id)
                                }
                            )
                        }
                        SerifTextCircleButton(
                            contentDescription = stringResource(R.string.cd_new_text_note_page),
                            testTag = "grid_new_note_button",
                            onClick = { onQuickCreateTextPage?.invoke() }
                        )
                        WhiteActionCircleButton(
                            icon = Icons.Rounded.Add,
                            contentDescription = stringResource(R.string.action_new_page),
                            testTag = "pages_new_page_fab",
                            onClick = {
                                onCreatePageAfter(null) { created ->
                                    onFocusPageWhenAvailable(created.id)
                                }
                            }
                        )
                    }
                } else {
                    val hasFocusedPage = focusedPage != null
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box {
                            WhiteActionCircleButton(
                                icon = Icons.Rounded.MoreHoriz,
                                contentDescription = stringResource(R.string.cd_more_options),
                                testTag = "pages_more_button",
                                enabled = hasFocusedPage,
                                onClick = { if (focusedPage != null) showPageMenu = true }
                            )
                            if (focusedPage != null) {
                                PageActionDropdown(
                                    expanded = showPageMenu,
                                    index = currentIdx,
                                    totalCount = pages.size,
                                    canMoveToOtherJournal = allJournals.size > 1,
                                    onDismiss = { showPageMenu = false },
                                    onEditPaper = { styleEditingPageId = focusedPage.id },
                                    onDuplicate = {
                                        if (onDuplicatePageWithCallback != null) {
                                            onDuplicatePageWithCallback(focusedPage) { created ->
                                                onFocusPageWhenAvailable(created.id)
                                            }
                                        } else {
                                            onDuplicatePage(focusedPage)
                                        }
                                    },
                                    onMoveOrder = { delta ->
                                        val target = (currentIdx + delta).coerceIn(0, pages.lastIndex)
                                        onReorderPage(focusedPage.id, delta)
                                        onScrollToFanPage(target)
                                    },
                                    onRequestCrossJournalMove = { movingPages = listOf(focusedPage) },
                                    onDelete = { onDeletePage(focusedPage) },
                                    onSetAsJournalCover = if (journal != null && onSetPageAsJournalCover != null) {
                                        { onSetPageAsJournalCover(journal, focusedPage) }
                                    } else {
                                        null
                                    }
                                )
                            }
                        }

                        WhiteActionCircleButton(
                            icon = Icons.Outlined.IosShare,
                            contentDescription = stringResource(R.string.cd_pages_export),
                            testTag = "pages_export_pdf_button",
                            onClick = { showExportSheet = true }
                        )

                        if (allJournals.size > 1) {
                            WhiteActionCircleButton(
                                icon = Icons.AutoMirrored.Rounded.DriveFileMove,
                                contentDescription = stringResource(R.string.common_move_to_other_journal),
                                testTag = "pages_move_to_journal_button",
                                enabled = hasFocusedPage,
                                onClick = {
                                    if (focusedPage != null) {
                                        movingPages = listOf(focusedPage)
                                    }
                                }
                            )
                        }

                        WhiteActionCircleButton(
                            icon = Icons.Outlined.ContentCopy,
                            contentDescription = stringResource(R.string.cd_pages_duplicate_current),
                            testTag = "pages_duplicate_button",
                            enabled = hasFocusedPage,
                            onClick = {
                                if (focusedPage != null) {
                                    if (onDuplicatePageWithCallback != null) {
                                        onDuplicatePageWithCallback(focusedPage) { created ->
                                            onFocusPageWhenAvailable(created.id)
                                        }
                                    } else {
                                        onDuplicatePage(focusedPage)
                                    }
                                }
                            }
                        )

                        WhiteActionCircleButton(
                            icon = Icons.Rounded.Add,
                            contentDescription = stringResource(R.string.cd_pages_new_blank),
                            testTag = "pages_new_page_fab",
                            onClick = {
                                onCreatePageAfter(currentIdx) { created ->
                                    onFocusPageWhenAvailable(created.id)
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    if (pendingBatchDeletePages.isNotEmpty()) {
        BatchDeletePagesConfirmDialog(
            count = pendingBatchDeletePages.size,
            onConfirm = {
                val pagesToDelete = pendingBatchDeletePages
                pendingBatchDeletePages = emptyList()
                onDeletePages(pagesToDelete)
                onSetMultiSelect(false)
            },
            onDismiss = { pendingBatchDeletePages = emptyList() }
        )
    }

    if (showSearchDialog) {
        GlobalSearchDialog(
            journals = allJournals,
            searchResults = searchResults,
            searchTotalCount = searchTotalCount,
            isSearching = isSearching,
            resolvedSearchQuery = resolvedSearchQuery,
            isSearchLoadingMore = isSearchLoadingMore,
            searchError = searchError,
            onSearchQueryChanged = onSearchQueryChanged,
            onLoadMoreSearchResults = onLoadMoreSearchResults,
            onRetrySearch = onRetrySearch,
            onDismiss = { showSearchDialog = false },
            onSelectJournal = { jId ->
                showSearchDialog = false
                onOpenJournal(jId)
            },
            onSelectPage = { jId, pId ->
                showSearchDialog = false
                onOpenPageDirect(jId, pId)
            }
        )
    }

    if (showSettingsSheet) {
        StudioSettingsSheet(
            settings = settings,
            onDismiss = { showSettingsSheet = false },
            onTogglePalmRejection = onTogglePalmRejection,
            onToggleRewind = onToggleRewind,
            onToggleSmartShape = onToggleSmartShape,
            onToggleBarrelEraser = onToggleBarrelEraser,
            onSelectStylusPreset = onSelectStylusPreset,
            onTriggerBackupExport = onTriggerBackupExport,
            onTriggerBackupImport = onTriggerBackupImport,
            onUploadWebDav = onUploadWebDav,
            onDownloadWebDav = onDownloadWebDav,
            onTestWebDav = onTestWebDav,
            isSyncBusy = isSyncBusy,
            syncFeedback = syncFeedback,
            onDismissSyncFeedback = onDismissSyncFeedback
        )
    }

    val styleEditingPage = styleEditingPageId?.let { id -> pages.firstOrNull { it.id == id } }
    LaunchedEffect(styleEditingPageId, styleEditingPage) {
        if (styleEditingPageId != null && styleEditingPage == null) {
            styleEditingPageId = null
        }
    }

    styleEditingPage?.let { editing ->
        val content by produceState<PageContent?>(
            initialValue = null,
            key1 = editing.id,
            key2 = editing.contentJson
        ) {
            value = parsePageContent(editing.contentJson)
        }
        val currentTemplate = PaperTemplate.entries.firstOrNull { it.name == editing.paperTemplate }
            ?: PaperTemplate.PURE_WHITE
        var applyWholeJournal by remember(editing.id) { mutableStateOf(false) }
        val currentTintArgb = content?.pageBackgroundArgb
        val isCustomTintSelected = currentTintArgb != null &&
            PageTintCatalog.swatches.none { it.first == currentTintArgb }
        var showCustomTintEditor by remember(editing.id) { mutableStateOf(false) }
        var customHue by remember(editing.id) { mutableFloatStateOf(36f) }
        var customSat by remember(editing.id) { mutableFloatStateOf(0.45f) }
        var customLight by remember(editing.id) { mutableFloatStateOf(0.88f) }
        LaunchedEffect(editing.id, currentTintArgb) {
            val seed = currentTintArgb ?: PaperRenderer.getPaperBaseColor(currentTemplate).toLong().and(0xFFFFFFFFL)
            val hsl = PaperRenderer.argbToHsl(seed)
            customHue = hsl[0]
            customSat = hsl[1].coerceIn(0.18f, 0.90f)
            customLight = hsl[2].coerceIn(0.12f, 0.98f)
        }
        val previewCustomArgb = PaperRenderer.hslToOpaqueArgb(customHue, customSat, customLight)

        ScrollableHudBottomSheet(
            onDismissRequest = { styleEditingPageId = null },
            header = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.common_paper_style_title),
                        style = MaterialTheme.typography.headlineMedium,
                        color = InkCharcoal,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = { styleEditingPageId = null },
                        modifier = Modifier.testTag("paper_style_done_button")
                    ) {
                        Text(
                            text = stringResource(R.string.common_done),
                            style = MaterialTheme.typography.labelLarge,
                            color = TerracottaPrimary
                        )
                    }
                }
            },
            contentSpacing = 14.dp
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                PageTintCatalog.swatches.forEach { (tintArgb, label) ->
                    val parsedContent = content
                    val selected = parsedContent != null && parsedContent.pageBackgroundArgb == tintArgb
                    val previewColorInt = tintArgb?.toInt() ?: PaperRenderer.getPaperBaseColor(currentTemplate)
                    val previewColor = Color(previewColorInt)
                    val swatchDescription = if (selected) label else stringResource(R.string.cd_pages_tint_swatch, label)
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(previewColor)
                                .border(
                                    width = if (selected) 2.5.dp else 1.dp,
                                    color = if (selected) TerracottaPrimary else StudioTrayBorder,
                                    shape = CircleShape
                                )
                                .semantics {
                                    contentDescription = swatchDescription
                                    this.selected = selected
                                    role = Role.Button
                                }
                                .clickable {
                                    onSetPageTint(editing.id, tintArgb)
                                }
                                .testTag("paper_style_tint_${tintArgb?.toString(16) ?: "default"}"),
                            contentAlignment = Alignment.Center
                        ) {
                            if (selected) {
                                Icon(
                                    Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = if (PaperRenderer.isDarkColor(previewColorInt)) Color.White else InkCharcoal,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(label, style = MaterialTheme.typography.labelSmall, color = InkMuted)
                    }
                }

                // Custom arbitrary ARGB paper color swatch entry
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    val customColorInt = (currentTintArgb ?: previewCustomArgb).toInt()
                    val customBgLabel = stringResource(R.string.common_custom_bg_color)
                    Box(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(
                                if (isCustomTintSelected || showCustomTintEditor) {
                                    Color(previewCustomArgb)
                                } else {
                                    Color.White
                                }
                            )
                            .border(
                                width = if (isCustomTintSelected || showCustomTintEditor) 2.5.dp else 1.2.dp,
                                color = if (isCustomTintSelected || showCustomTintEditor) TerracottaPrimary else StudioTrayBorder,
                                shape = CircleShape
                            )
                            .semantics {
                                contentDescription = customBgLabel
                                this.selected = isCustomTintSelected
                                role = Role.Button
                            }
                            .clickable { showCustomTintEditor = !showCustomTintEditor }
                            .testTag("paper_style_custom_tint_toggle"),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isCustomTintSelected && !showCustomTintEditor) Icons.Rounded.Check else Icons.Outlined.Palette,
                            contentDescription = null,
                            tint = if ((isCustomTintSelected || showCustomTintEditor) && PaperRenderer.isDarkColor(customColorInt)) {
                                Color.White
                            } else {
                                InkCharcoal
                            },
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(customBgLabel, style = MaterialTheme.typography.labelSmall, color = InkMuted)
                }
            }

            AnimatedVisibility(visible = showCustomTintEditor) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = Color.White,
                    border = BorderStroke(1.dp, StudioTrayBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(24.dp)
                                        .clip(CircleShape)
                                        .background(Color(previewCustomArgb))
                                        .border(1.dp, StudioTrayBorder, CircleShape)
                                )
                                Text(
                                    text = stringResource(
                                        R.string.pages_custom_paper_color_hex,
                                        (previewCustomArgb and 0xFFFFFFL).toString(16).uppercase().padStart(6, '0')
                                    ),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = InkCharcoal
                                )
                            }
                            Button(
                                onClick = {
                                    onSetPageTint(editing.id, previewCustomArgb)
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = InkCharcoal),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.testTag("paper_style_apply_custom_tint_button")
                            ) {
                                Text(stringResource(R.string.common_apply_bg_color))
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(stringResource(R.string.common_hue), style = MaterialTheme.typography.labelMedium, color = InkMuted)
                            Slider(
                                value = customHue,
                                onValueChange = { customHue = it },
                                valueRange = 0f..360f,
                                colors = SliderDefaults.colors(
                                    thumbColor = Color(previewCustomArgb),
                                    activeTrackColor = TerracottaPrimary
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("paper_style_custom_hue_slider")
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(stringResource(R.string.common_saturation), style = MaterialTheme.typography.labelMedium, color = InkMuted)
                            Slider(
                                value = customSat,
                                onValueChange = { customSat = it },
                                valueRange = 0f..1f,
                                colors = SliderDefaults.colors(
                                    thumbColor = Color(previewCustomArgb),
                                    activeTrackColor = TerracottaPrimary
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("paper_style_custom_sat_slider")
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(stringResource(R.string.common_lightness), style = MaterialTheme.typography.labelMedium, color = InkMuted)
                            Slider(
                                value = customLight,
                                onValueChange = { customLight = it },
                                valueRange = 0.12f..0.98f,
                                colors = SliderDefaults.colors(
                                    thumbColor = Color(previewCustomArgb),
                                    activeTrackColor = TerracottaPrimary
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("paper_style_custom_light_slider")
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(stringResource(R.string.pages_paper_grain_title), style = MaterialTheme.typography.titleSmall, color = InkCharcoal)
                Switch(
                    checked = editing.paperGrainEnabled,
                    onCheckedChange = { onToggleGrain(editing.id, it) },
                    modifier = Modifier.testTag("paper_style_grain_switch")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(stringResource(R.string.pages_apply_template_whole_journal), style = MaterialTheme.typography.titleSmall, color = InkCharcoal)
                Switch(
                    checked = applyWholeJournal,
                    onCheckedChange = { applyWholeJournal = it },
                    modifier = Modifier.testTag("paper_style_whole_journal_switch")
                )
            }

            PaperTemplate.entries.chunked(2).forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    rowItems.forEach { tmpl ->
                        val selected = tmpl == currentTemplate
                        Surface(
                            onClick = {
                                onApplyTemplate(editing.id, tmpl, applyWholeJournal)
                            },
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) TerracottaPrimary.copy(alpha = 0.12f) else Color.White,
                            border = BorderStroke(
                                width = if (selected) 2.dp else 1.dp,
                                color = if (selected) TerracottaPrimary else StudioTrayBorder
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("paper_style_template_${tmpl.name}")
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(tmpl.label, style = MaterialTheme.typography.titleSmall, color = InkCharcoal)
                                Text(tmpl.description, style = MaterialTheme.typography.labelSmall, color = InkMuted)
                            }
                        }
                    }
                }
            }
        }
    }

    if (movingPages.isNotEmpty()) {
        val destinations = allJournals.filter { it.id != journal?.id }
        ScrollableHudListDialog(
            onDismissRequest = { movingPages = emptyList() },
            title = {
                Text(
                    if (movingPages.size == 1) {
                        stringResource(R.string.pages_move_single_title)
                    } else {
                        stringResource(R.string.pages_move_multi_title, movingPages.size)
                    }
                )
            },
            header = {
                Text(stringResource(R.string.pages_move_select_destination), style = MaterialTheme.typography.bodyMedium, color = InkMuted)
            },
            listTestTag = "move_pages_destination_list",
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { movingPages = emptyList() }) { Text(stringResource(R.string.common_cancel)) }
            }
        ) {
            items(destinations, key = { it.id }) { dest ->
                Surface(
                    onClick = {
                        if (movingPages.size == 1) {
                            onMovePageToJournal(movingPages.first(), dest)
                        } else {
                            onMovePagesToJournal(movingPages, dest)
                        }
                        movingPages = emptyList()
                        onSetMultiSelect(false)
                    },
                    shape = RoundedCornerShape(12.dp),
                    color = Color.White,
                    border = BorderStroke(1.dp, StudioTrayBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("move_destination_${dest.id}")
                ) {
                    Text(
                        text = dest.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = InkCharcoal,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }
        }
    }

    if (showExportSheet && journal != null) {
        ScrollableHudBottomSheet(
            onDismissRequest = { showExportSheet = false },
            header = {
                Text(stringResource(R.string.export_sheet_title), style = MaterialTheme.typography.headlineMedium, color = InkCharcoal)
            }
        ) {
            Text(stringResource(R.string.export_sheet_journal_summary, journal.title, pages.size), style = MaterialTheme.typography.bodyMedium, color = InkMuted)

            if (focusedPage != null) {
                val focusedPageContent by produceState<PageContent?>(
                    initialValue = null,
                    key1 = focusedPage.id,
                    key2 = focusedPage.contentJson
                ) {
                    value = parsePageContent(focusedPage.contentJson)
                }
                Text(stringResource(R.string.export_sheet_current_page_image, focusedPage.title), style = MaterialTheme.typography.titleSmall, color = InkCharcoal)
                SinglePageExportControls(
                    canvasAspectRatio = focusedPageContent?.canvasAspectRatio,
                    pngButtonLabelRes = R.string.export_png_short,
                    jpgButtonLabelRes = R.string.export_jpg_short,
                    onExportImage = { asPng, transparentBg, action ->
                        showExportSheet = false
                        if (onExportPageImageWithAction != null) {
                            onExportPageImageWithAction(focusedPage, asPng, transparentBg, action)
                        } else {
                            onExportPageImage(focusedPage, asPng, transparentBg)
                        }
                    }
                )
            }

            Text(stringResource(R.string.export_sheet_full_pdf), style = MaterialTheme.typography.titleSmall, color = InkCharcoal)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = {
                        showExportSheet = false
                        onExportPdf(journal, false)
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = InkCharcoal)
                ) { Text(stringResource(R.string.export_pdf_single_page)) }
                OutlinedButton(
                    onClick = {
                        showExportSheet = false
                        onExportPdf(journal, true)
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp)
                ) { Text(stringResource(R.string.export_pdf_spread_binding)) }
            }
        }
    }
}

@Composable
private fun PagesDragStackFeedbackOverlay(
    isCompactHeader: Boolean,
    hudProvider: () -> SceneHudSnapshot,
    maxWidthPx: Float,
    maxHeightPx: Float,
    modifier: Modifier = Modifier
) {
    val showHotzonePill by remember(hudProvider) {
        derivedStateOf {
            val hud = hudProvider()
            hud.draggingPageCount > 0 &&
                hud.topCrossJournalHotzoneEligible &&
                !hud.isCrossJournalShelfDrag &&
                computePagesChromeAlpha(hud) > 0.1f
        }
    }
    val showStackBadge by remember(hudProvider) {
        derivedStateOf {
            val hud = hudProvider()
            hud.draggingPageCount >= 2 && !hud.isCrossJournalShelfDrag
        }
    }

    Box(modifier = modifier) {
        AnimatedVisibility(
            visible = showHotzonePill,
            enter = fadeIn(tween(120)) + scaleIn(initialScale = 0.94f, animationSpec = tween(140)),
            exit = fadeOut(tween(110)) + scaleOut(targetScale = 0.94f, animationSpec = tween(110)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .hudHorizontalSafePadding()
                .padding(top = if (isCompactHeader) 58.dp else 104.dp)
                .testTag("pages_cross_journal_hotzone_pill")
        ) {
            val isHover by remember(hudProvider) {
                derivedStateOf { hudProvider().topCrossJournalHotzoneHover }
            }
            val progress by remember(hudProvider) {
                derivedStateOf { hudProvider().topCrossJournalHotzoneProgress }
            }
            val dragCount by remember(hudProvider) {
                derivedStateOf { hudProvider().draggingPageCount.coerceAtLeast(1) }
            }
            val label = when {
                isHover && progress >= 0.7f -> stringResource(R.string.pages_drag_hotzone_returning)
                isHover -> stringResource(R.string.pages_drag_hotzone_hold, dragCount)
                else -> stringResource(R.string.pages_drag_hotzone_hint)
            }
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = if (isHover) Color(0xF2252C40) else Color(0xD81D2335),
                border = BorderStroke(
                    width = if (isHover) 1.5.dp else 1.dp,
                    color = if (isHover) TerracottaPrimary.copy(alpha = 0.88f) else Color.White.copy(alpha = 0.22f)
                ),
                shadowElevation = 8.dp
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.DriveFileMove,
                        contentDescription = null,
                        tint = if (isHover) TerracottaPrimary else Color.White.copy(alpha = 0.86f),
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = label,
                        fontFamily = PlusJakartaSansFont,
                        fontWeight = if (isHover) FontWeight.SemiBold else FontWeight.Medium,
                        fontSize = 13.sp,
                        color = Color.White.copy(alpha = if (isHover) 0.98f else 0.88f)
                    )
                }
            }
        }

        if (showStackBadge) {
            val count by remember(hudProvider) {
                derivedStateOf { hudProvider().draggingPageCount }
            }
            DragStackCountPill(
                count = count,
                hudProvider = hudProvider,
                maxWidthPx = maxWidthPx,
                maxHeightPx = maxHeightPx,
                testTag = "drag_stack_count_badge"
            )
        }
    }
}

@Composable
private fun SpaceCrossJournalDropOverlay(
    hudProvider: () -> SceneHudSnapshot,
    journals: List<JournalEntity>,
    isCompactLandscape: Boolean,
    maxWidthPx: Float,
    maxHeightPx: Float,
    modifier: Modifier = Modifier
) {
    val isCrossJournalDrag by remember(hudProvider) {
        derivedStateOf {
            val hud = hudProvider()
            hud.isCrossJournalShelfDrag && hud.draggingPageCount > 0
        }
    }
    val showStackBadge by remember(hudProvider) {
        derivedStateOf {
            val hud = hudProvider()
            hud.isCrossJournalShelfDrag && hud.draggingPageCount >= 2
        }
    }

    Box(modifier = modifier) {
        AnimatedVisibility(
            visible = isCrossJournalDrag,
            enter = fadeIn(tween(120)) + scaleIn(initialScale = 0.94f, animationSpec = tween(140)),
            exit = fadeOut(tween(110)) + scaleOut(targetScale = 0.94f, animationSpec = tween(110)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .hudHorizontalSafePadding()
                .padding(top = if (isCompactLandscape) 56.dp else 108.dp)
                .testTag("space_cross_journal_drop_banner")
        ) {
            val dragCount by remember(hudProvider) {
                derivedStateOf { hudProvider().draggingPageCount.coerceAtLeast(1) }
            }
            val hoveredId by remember(hudProvider) {
                derivedStateOf { hudProvider().crossJournalHoveredJournalId }
            }
            val sourceId by remember(hudProvider) {
                derivedStateOf { hudProvider().crossJournalSourceJournalId }
            }
            val hoveredJournal = journals.firstOrNull { it.id == hoveredId }
            val isValidDestination = hoveredJournal != null && hoveredJournal.id != sourceId
            val isReturningToSource = hoveredJournal != null && hoveredJournal.id == sourceId
            val label = when {
                isValidDestination -> stringResource(R.string.shelf_drop_into_journal, dragCount, hoveredJournal.title)
                isReturningToSource -> stringResource(R.string.shelf_drop_return_source, hoveredJournal.title)
                else -> stringResource(R.string.shelf_drop_hint, dragCount)
            }
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = if (isValidDestination) Color(0xF5252C40) else Color(0xDC1D2335),
                border = BorderStroke(
                    width = if (isValidDestination) 1.6.dp else 1.dp,
                    color = if (isValidDestination) TerracottaPrimary else Color.White.copy(alpha = 0.24f)
                ),
                shadowElevation = 10.dp
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.DriveFileMove,
                        contentDescription = null,
                        tint = if (isValidDestination) TerracottaPrimary else Color.White.copy(alpha = 0.86f),
                        modifier = Modifier.size(17.dp)
                    )
                    Text(
                        text = label,
                        fontFamily = PlusJakartaSansFont,
                        fontWeight = if (isValidDestination) FontWeight.SemiBold else FontWeight.Medium,
                        fontSize = 13.5.sp,
                        color = Color.White.copy(alpha = if (isValidDestination) 0.98f else 0.88f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        if (showStackBadge) {
            val count by remember(hudProvider) {
                derivedStateOf { hudProvider().draggingPageCount }
            }
            DragStackCountPill(
                count = count,
                hudProvider = hudProvider,
                maxWidthPx = maxWidthPx,
                maxHeightPx = maxHeightPx,
                testTag = "space_drag_stack_count_badge"
            )
        }
    }
}

@Composable
private fun DragStackCountPill(
    count: Int,
    hudProvider: () -> SceneHudSnapshot,
    maxWidthPx: Float,
    maxHeightPx: Float,
    testTag: String
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = TerracottaPrimary,
        border = BorderStroke(1.2.dp, Color.White.copy(alpha = 0.88f)),
        shadowElevation = 8.dp,
        modifier = Modifier
            .offset {
                val hud = hudProvider()
                val xPx = (hud.dragCardNormX * maxWidthPx + 22f).roundToInt()
                    .coerceIn(12, (maxWidthPx - 92f).roundToInt().coerceAtLeast(12))
                val yPx = (hud.dragCardNormY * maxHeightPx - 58f).roundToInt()
                    .coerceIn(12, (maxHeightPx - 48f).roundToInt().coerceAtLeast(12))
                IntOffset(xPx, yPx)
            }
            .testTag(testTag)
    ) {
        Text(
            text = stringResource(R.string.common_page_count, count),
            fontFamily = PlusJakartaSansFont,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp,
            color = Color.White,
            style = TextStyle(fontFeatureSettings = "tnum"),
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun PagesFanBoundaryHintPill(
    isGridMode: Boolean,
    isCompactHeader: Boolean,
    hudProvider: () -> SceneHudSnapshot,
    modifier: Modifier = Modifier
) {
    val showBoundaryHint by remember(hudProvider, isGridMode) {
        derivedStateOf {
            if (isGridMode) {
                false
            } else {
                val hud = hudProvider()
                hud.fanBoundaryAction != FanBoundaryAction.NONE &&
                    hud.fanBoundaryPullProgress > 0.04f &&
                    computePagesChromeAlpha(hud) > 0.1f
            }
        }
    }
    AnimatedVisibility(
        visible = showBoundaryHint,
        enter = fadeIn(tween(120)) + scaleIn(initialScale = 0.94f, animationSpec = tween(140)),
        exit = fadeOut(tween(110)) + scaleOut(targetScale = 0.94f, animationSpec = tween(110)),
        modifier = modifier
            .statusBarsPadding()
            .hudHorizontalSafePadding()
            .padding(top = if (isCompactHeader) 58.dp else 104.dp)
            .testTag("fan_boundary_hint_pill")
    ) {
        val boundaryAction by remember(hudProvider) {
            derivedStateOf { hudProvider().fanBoundaryAction }
        }
        val reached by remember(hudProvider) {
            derivedStateOf { hudProvider().fanBoundaryThresholdReached }
        }
        val isCloseAction = boundaryAction == FanBoundaryAction.CLOSE_TO_SHELF
        val label = when {
            isCloseAction && reached -> stringResource(R.string.pages_boundary_release_close)
            isCloseAction -> stringResource(R.string.pages_boundary_pull_close)
            reached -> stringResource(R.string.pages_boundary_release_new_page)
            else -> stringResource(R.string.pages_boundary_pull_new_page)
        }
        val accentColor = if (reached) TerracottaPrimary else Color.White.copy(alpha = 0.86f)
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = if (reached) Color(0xF0252C40) else Color(0xD81D2335),
            border = BorderStroke(
                width = 1.dp,
                color = if (reached) TerracottaPrimary.copy(alpha = 0.78f) else Color.White.copy(alpha = 0.18f)
            ),
            shadowElevation = 8.dp
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Icon(
                    imageVector = if (isCloseAction) Icons.AutoMirrored.Outlined.LibraryBooks else Icons.Rounded.Add,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = label,
                    fontFamily = PlusJakartaSansFont,
                    fontWeight = if (reached) FontWeight.SemiBold else FontWeight.Medium,
                    fontSize = 13.sp,
                    color = Color.White.copy(alpha = if (reached) 0.98f else 0.88f)
                )
            }
        }
    }
}

@Composable
private fun PagesGridBottomScrim(
    isGridMode: Boolean,
    isMultiSelectMode: Boolean,
    isCompactHeader: Boolean,
    navBottomDp: Dp,
    hudProvider: () -> SceneHudSnapshot,
    modifier: Modifier = Modifier
) {
    val gridScrimAlphaState = animateFloatAsState(
        targetValue = if (isGridMode) 1f else 0f,
        animationSpec = tween(220),
        label = "gridBottomScrimAlpha"
    )
    val shouldMountScrim by remember(hudProvider, gridScrimAlphaState) {
        derivedStateOf {
            (computePagesChromeAlpha(hudProvider()) * gridScrimAlphaState.value) > 0.01f
        }
    }
    if (shouldMountScrim) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(
                    navBottomDp + (
                        if (isMultiSelectMode) 172.dp
                        else if (isCompactHeader) 108.dp
                        else 136.dp
                        )
                )
                .graphicsLayer {
                    alpha = (computePagesChromeAlpha(hudProvider()) * gridScrimAlphaState.value).coerceIn(0f, 1f)
                }
                .background(
                    brush = Brush.verticalGradient(
                        0.0f to Color.Transparent,
                        0.32f to Color(0x52272F46),
                        0.68f to Color(0xC8272F46),
                        1.0f to Color(0xF0272F46)
                    )
                )
                .testTag("grid_bottom_gradient_scrim")
        )
    }
}

private const val TRASH_RETENTION_DAYS = 30
private const val MILLIS_PER_DAY = 24L * 60L * 60L * 1000L

/**
 * Formats the remaining retention countdown for a trashed journal consistent with
 * [com.example.data.local.InkPaperRepository.ensureSeededAndPurgeTrash]'s 30-day purge window.
 */
internal fun formatTrashRetentionRemaining(
    deletedAt: Long?,
    nowMillis: Long = System.currentTimeMillis()
): String {
    val context = InkPaperApplication.requireAppContext()
    if (deletedAt == null) return context.getString(R.string.shelf_trash_retention_default)
    val elapsedMs = (nowMillis - deletedAt).coerceAtLeast(0L)
    val retentionWindowMs = TRASH_RETENTION_DAYS * MILLIS_PER_DAY
    val remainingMs = (retentionWindowMs - elapsedMs).coerceAtLeast(0L)
    val remainingDays = if (remainingMs == 0L) {
        0
    } else {
        ((remainingMs + MILLIS_PER_DAY - 1L) / MILLIS_PER_DAY).toInt().coerceIn(1, TRASH_RETENTION_DAYS)
    }
    return context.getString(R.string.shelf_trash_retention_remaining, remainingDays)
}

@Composable
internal fun Modifier.hudHorizontalSafePadding(): Modifier = this.windowInsetsPadding(
    WindowInsets.displayCutout
        .union(WindowInsets.navigationBars)
        .only(WindowInsetsSides.Horizontal)
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ScrollableHudBottomSheet(
    onDismissRequest: () -> Unit,
    header: @Composable () -> Unit,
    contentSpacing: androidx.compose.ui.unit.Dp = 12.dp,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        containerColor = StudioCardSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .hudHorizontalSafePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(contentSpacing)
        ) {
            header()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(contentSpacing),
                content = content
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ScrollableHudListBottomSheet(
    onDismissRequest: () -> Unit,
    header: @Composable () -> Unit,
    listTestTag: String? = null,
    itemSpacing: androidx.compose.ui.unit.Dp = 10.dp,
    listContent: LazyListScope.() -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val maxListHeight = (LocalConfiguration.current.screenHeightDp * 0.56f).dp.coerceAtLeast(160.dp)
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        containerColor = StudioCardSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .hudHorizontalSafePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            header()
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxListHeight)
                    .then(if (listTestTag != null) Modifier.testTag(listTestTag) else Modifier),
                verticalArrangement = Arrangement.spacedBy(itemSpacing),
                content = listContent
            )
        }
    }
}

@Composable
internal fun ScrollableHudDialog(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    title: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
    contentSpacing: androidx.compose.ui.unit.Dp = 12.dp,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit
) {
    val maxBodyHeight = (LocalConfiguration.current.screenHeightDp * 0.50f).dp.coerceAtLeast(140.dp)
    AlertDialog(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        containerColor = StudioCardSurface,
        title = title,
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxBodyHeight)
                    .imePadding()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(contentSpacing),
                content = content
            )
        },
        confirmButton = confirmButton,
        dismissButton = dismissButton
    )
}

@Composable
internal fun ScrollableHudListDialog(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    title: @Composable () -> Unit,
    header: (@Composable () -> Unit)? = null,
    listTestTag: String? = null,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
    listContent: LazyListScope.() -> Unit
) {
    val maxListHeight = (LocalConfiguration.current.screenHeightDp * 0.44f).dp.coerceAtLeast(140.dp)
    AlertDialog(
        onDismissRequest = onDismissRequest,
        modifier = modifier.imePadding(),
        containerColor = StudioCardSurface,
        title = title,
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                header?.invoke()
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = maxListHeight)
                        .then(if (listTestTag != null) Modifier.testTag(listTestTag) else Modifier),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    content = listContent
                )
            }
        },
        confirmButton = confirmButton,
        dismissButton = dismissButton
    )
}

/**
 * Bottom-Left Action Button: Pure-white circle with 4 crisp charcoal dots in a 2x2 grid (uniform 46dp visual, >=48dp touch).
 */
@Composable
private fun FourDotGridCircleButton(
    contentDescription: String,
    testTag: String,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    DockCircleButton(
        contentDescription = contentDescription,
        testTag = testTag,
        enabled = enabled,
        onClick = onClick
    ) {
        val dotColor = PaperDockIconCharcoal.copy(alpha = if (enabled) 1f else 0.55f)
        Canvas(modifier = Modifier.size(18.dp)) {
            val r = size.minDimension * 0.16f
            val c1 = size.minDimension * 0.28f
            val c2 = size.minDimension * 0.72f
            drawCircle(dotColor, r, Offset(c1, c1))
            drawCircle(dotColor, r, Offset(c2, c1))
            drawCircle(dotColor, r, Offset(c1, c2))
            drawCircle(dotColor, r, Offset(c2, c2))
        }
    }
}

/**
 * Bottom-3rd Action Button: Pure-white circle with classic serif "T" glyph (uniform 46dp visual, >=48dp touch).
 */
@Composable
private fun SerifTextCircleButton(
    contentDescription: String,
    testTag: String,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    DockCircleButton(
        contentDescription = contentDescription,
        testTag = testTag,
        enabled = enabled,
        onClick = onClick
    ) {
        Text(
            text = "T",
            fontFamily = FontFamily.Serif,
            fontWeight = FontWeight.Medium,
            fontSize = 21.sp,
            color = PaperDockIconCharcoal.copy(alpha = if (enabled) 1f else 0.55f)
        )
    }
}

@Composable
private fun PhotoSourceQuickDropdownMenu(
    expanded: Boolean,
    menuTestTag: String,
    cameraTestTag: String,
    galleryTestTag: String,
    onDismiss: () -> Unit,
    onTakePhoto: () -> Unit,
    onPickFromGallery: () -> Unit
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        containerColor = StudioCardSurface,
        modifier = Modifier.testTag(menuTestTag)
    ) {
        DropdownMenuItem(
            text = {
                Text(
                    text = stringResource(R.string.pages_photo_capture_new_page),
                    style = MaterialTheme.typography.bodyMedium,
                    color = InkCharcoal
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Rounded.PhotoCamera,
                    contentDescription = stringResource(R.string.pages_photo_capture_new_page),
                    tint = TerracottaPrimary,
                    modifier = Modifier.size(18.dp)
                )
            },
            onClick = onTakePhoto,
            modifier = Modifier.testTag(cameraTestTag)
        )
        DropdownMenuItem(
            text = {
                Text(
                    text = stringResource(R.string.common_select_from_album),
                    style = MaterialTheme.typography.bodyMedium,
                    color = InkCharcoal
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Rounded.PhotoLibrary,
                    contentDescription = stringResource(R.string.common_select_from_album),
                    tint = InkCharcoal,
                    modifier = Modifier.size(18.dp)
                )
            },
            onClick = onPickFromGallery,
            modifier = Modifier.testTag(galleryTestTag)
        )
    }
}

@Composable
fun BatchDeletePagesConfirmDialog(
    count: Int,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    ScrollableHudDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("confirm_batch_delete_pages_dialog"),
        title = { Text(stringResource(R.string.pages_batch_delete_title, count)) },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = Modifier.testTag("confirm_batch_delete_pages_button")
            ) { Text(stringResource(R.string.common_delete), color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("cancel_batch_delete_pages_button")
            ) { Text(stringResource(R.string.common_cancel)) }
        }
    ) {
        Text(stringResource(R.string.pages_batch_delete_message, count))
    }
}

internal const val FAN_PAGE_SCRUBBER_MIN_PAGES = 5
internal const val SHELF_DOTS_WINDOW_THRESHOLD = 9
internal const val SHELF_DOTS_WINDOW_SIZE = 7
private const val FAN_SCRUBBER_THROTTLE_MS = 16L
private const val FAN_SCRUBBER_MIN_ACTIVE_ALPHA = 0.08f

internal fun shouldShowFanPageScrubber(
    isGridMode: Boolean,
    isMultiSelectMode: Boolean,
    pageCount: Int
): Boolean = !isGridMode && !isMultiSelectMode && pageCount >= FAN_PAGE_SCRUBBER_MIN_PAGES

internal fun computeScrubberPageIndex(
    xPx: Float,
    trackWidthPx: Float,
    horizontalInsetPx: Float,
    pageCount: Int
): Int {
    if (pageCount <= 1) return 0
    val safeInset = horizontalInsetPx.coerceAtLeast(0f)
    val usableWidth = trackWidthPx - safeInset * 2f
    if (usableWidth <= 1f) {
        return if (xPx <= trackWidthPx * 0.5f) 0 else pageCount - 1
    }
    val fraction = ((xPx - safeInset) / usableWidth).coerceIn(0f, 1f)
    return (fraction * (pageCount - 1)).roundToInt().coerceIn(0, pageCount - 1)
}

internal fun computeScrubberFraction(
    pageIndex: Int,
    pageCount: Int
): Float {
    if (pageCount <= 1) return 0f
    return (pageIndex.coerceIn(0, pageCount - 1).toFloat() / (pageCount - 1).toFloat()).coerceIn(0f, 1f)
}

internal fun computePagesSafeBottomRatio(
    navBottomDp: Float,
    viewportHeightDp: Float,
    isLandscape: Boolean,
    isCompactHeader: Boolean,
    isGridMode: Boolean,
    isMultiSelectMode: Boolean,
    pageCount: Int
): Float {
    val safeViewportH = viewportHeightDp.coerceAtLeast(320f)
    val showScrubber = shouldShowFanPageScrubber(
        isGridMode = isGridMode,
        isMultiSelectMode = isMultiSelectMode,
        pageCount = pageCount
    )
    val baseDockHeightDp = when {
        isMultiSelectMode && isGridMode -> 144f
        isLandscape && !isGridMode -> 62f
        isCompactHeader -> 78f
        else -> 104f
    }
    val scrubberClearanceDp = when {
        !showScrubber -> 0f
        isLandscape -> 40f
        else -> 44f
    }
    val maxRatio = if (showScrubber) 0.30f else 0.28f
    return ((navBottomDp + baseDockHeightDp + scrubberClearanceDp) / safeViewportH)
        .coerceIn(0.10f, maxRatio)
}

internal data class ShelfDotSpec(
    val journalIndex: Int,
    val isFocused: Boolean,
    val scale: Float
)

internal data class ShelfIndicatorWindow(
    val dots: List<ShelfDotSpec>,
    val showCompactCounter: Boolean,
    val currentNumber: Int,
    val totalCount: Int
)

internal fun computeShelfIndicatorWindow(
    focusedIndex: Int,
    totalCount: Int,
    maxUnwindowedCount: Int = SHELF_DOTS_WINDOW_THRESHOLD,
    windowSize: Int = SHELF_DOTS_WINDOW_SIZE
): ShelfIndicatorWindow {
    if (totalCount <= 1) {
        return ShelfIndicatorWindow(
            dots = emptyList(),
            showCompactCounter = false,
            currentNumber = if (totalCount == 1) 1 else 0,
            totalCount = totalCount.coerceAtLeast(0)
        )
    }
    val safeFocused = focusedIndex.coerceIn(0, totalCount - 1)
    if (totalCount <= maxUnwindowedCount) {
        val dots = (0 until totalCount).map { idx ->
            ShelfDotSpec(
                journalIndex = idx,
                isFocused = idx == safeFocused,
                scale = 1f
            )
        }
        return ShelfIndicatorWindow(
            dots = dots,
            showCompactCounter = false,
            currentNumber = safeFocused + 1,
            totalCount = totalCount
        )
    }

    val effectiveWindow = windowSize.coerceIn(3, totalCount)
    val half = effectiveWindow / 2
    val start = (safeFocused - half).coerceIn(0, totalCount - effectiveWindow)
    val endExclusive = start + effectiveWindow
    val hasMoreLeft = start > 0
    val hasMoreRight = endExclusive < totalCount

    val dots = (0 until effectiveWindow).map { slotIdx ->
        val journalIdx = start + slotIdx
        val isFocused = journalIdx == safeFocused
        val scale = when {
            isFocused -> 1f
            slotIdx == 0 && hasMoreLeft -> 0.55f
            slotIdx == 1 && hasMoreLeft -> 0.78f
            slotIdx == effectiveWindow - 1 && hasMoreRight -> 0.55f
            slotIdx == effectiveWindow - 2 && hasMoreRight -> 0.78f
            else -> 1f
        }
        ShelfDotSpec(
            journalIndex = journalIdx,
            isFocused = isFocused,
            scale = scale
        )
    }
    return ShelfIndicatorWindow(
        dots = dots,
        showCompactCounter = true,
        currentNumber = safeFocused + 1,
        totalCount = totalCount
    )
}

private class FanScrubberGestureSession(
    private val widthF: Float,
    private val horizontalInsetPx: Float,
    private val totalPages: Int,
    initialHapticPage: Int,
    private val onFractionChanged: (Float) -> Unit,
    private val onScrubbingPageChanged: (Int) -> Unit,
    private val onHapticTick: () -> Unit,
    private val onScrollToFanPage: (Int) -> Unit
) {
    private var lastDispatchedPage = -1
    private var lastHapticPage = initialHapticPage
    private var lastDispatchUptimeMs = -1L
    private var pendingPage = -1

    fun updateForX(xPx: Float, uptimeMs: Long, forceDispatch: Boolean) {
        val usableWidth = (widthF - horizontalInsetPx * 2f).coerceAtLeast(1f)
        onFractionChanged(((xPx - horizontalInsetPx) / usableWidth).coerceIn(0f, 1f))
        val targetIdx = computeScrubberPageIndex(
            xPx = xPx,
            trackWidthPx = widthF,
            horizontalInsetPx = horizontalInsetPx,
            pageCount = totalPages
        )
        onScrubbingPageChanged(targetIdx)
        if (targetIdx != lastHapticPage) {
            onHapticTick()
            lastHapticPage = targetIdx
        }
        if (targetIdx != lastDispatchedPage) {
            val elapsed = if (lastDispatchUptimeMs < 0L) {
                FAN_SCRUBBER_THROTTLE_MS
            } else {
                uptimeMs - lastDispatchUptimeMs
            }
            if (forceDispatch || elapsed >= FAN_SCRUBBER_THROTTLE_MS) {
                lastDispatchedPage = targetIdx
                lastDispatchUptimeMs = uptimeMs
                pendingPage = -1
                onScrollToFanPage(targetIdx)
            } else {
                pendingPage = targetIdx
            }
        }
    }

    fun flushPending() {
        if (pendingPage >= 0 && pendingPage != lastDispatchedPage) {
            lastDispatchedPage = pendingPage
            onScrollToFanPage(pendingPage)
        }
    }
}

@Composable
private fun PagesFanScrubber(
    hudProvider: () -> SceneHudSnapshot,
    currentPageIndex: Int,
    totalPages: Int,
    isLandscape: Boolean,
    onScrollToFanPage: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    if (totalPages < FAN_PAGE_SCRUBBER_MIN_PAGES) return

    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val latestHudProvider by rememberUpdatedState(hudProvider)
    val latestOnScrollToFanPage by rememberUpdatedState(onScrollToFanPage)

    var isScrubbing by remember { mutableStateOf(false) }
    var scrubbingPageIndex by remember { mutableIntStateOf(currentPageIndex.coerceIn(0, totalPages - 1)) }
    var scrubFraction by remember { mutableFloatStateOf(computeScrubberFraction(currentPageIndex, totalPages)) }
    var trackWidthPx by remember { mutableIntStateOf(0) }
    var bubbleWidthPx by remember { mutableIntStateOf(0) }

    val safeCurrentIdx = currentPageIndex.coerceIn(0, totalPages - 1)
    val activePageIndex = if (isScrubbing) scrubbingPageIndex.coerceIn(0, totalPages - 1) else safeCurrentIdx
    val targetFraction = if (isScrubbing) scrubFraction else computeScrubberFraction(safeCurrentIdx, totalPages)
    val animatedFraction by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = if (isScrubbing) tween(durationMillis = 16) else spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow),
        label = "fanScrubberFraction"
    )
    val thumbScale by animateFloatAsState(
        targetValue = if (isScrubbing) 1.24f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium),
        label = "fanScrubberThumbScale"
    )

    val horizontalInsetPx = with(density) { 14.dp.toPx() }
    val scrubberCd = stringResource(R.string.cd_pages_fan_scrubber, activePageIndex + 1, totalPages)
    val bubbleLabel = stringResource(R.string.pages_counter_current, activePageIndex + 1, totalPages)

    Box(
        modifier = modifier
            .widthIn(max = if (isLandscape) 340.dp else 300.dp)
            .fillMaxWidth(if (isLandscape) 0.56f else 0.78f)
            .height(36.dp)
            .onSizeChanged { trackWidthPx = it.width }
            .semantics { contentDescription = scrubberCd }
            .testTag("pages_fan_scrubber")
            .pointerInput(totalPages) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (computePagesChromeAlpha(latestHudProvider()) <= FAN_SCRUBBER_MIN_ACTIVE_ALPHA) {
                        return@awaitEachGesture
                    }
                    down.consume()

                    val session = FanScrubberGestureSession(
                        widthF = size.width.toFloat(),
                        horizontalInsetPx = horizontalInsetPx,
                        totalPages = totalPages,
                        initialHapticPage = safeCurrentIdx,
                        onFractionChanged = { scrubFraction = it },
                        onScrubbingPageChanged = { scrubbingPageIndex = it },
                        onHapticTick = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) },
                        onScrollToFanPage = { latestOnScrollToFanPage(it) }
                    )

                    isScrubbing = true
                    try {
                        session.updateForX(down.position.x, down.uptimeMillis, forceDispatch = true)
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (computePagesChromeAlpha(latestHudProvider()) <= FAN_SCRUBBER_MIN_ACTIVE_ALPHA) {
                                break
                            }
                            if (!change.pressed) {
                                session.flushPending()
                                break
                            }
                            change.consume()
                            session.updateForX(change.position.x, change.uptimeMillis, forceDispatch = false)
                        }
                    } finally {
                        isScrubbing = false
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
        ) {
            val inset = horizontalInsetPx.coerceAtMost(size.width * 0.25f)
            val usableW = (size.width - inset * 2f).coerceAtLeast(1f)
            val centerY = size.height * 0.5f
            val trackHeight = 4.dp.toPx()
            val trackCorner = CornerRadius(trackHeight * 0.5f, trackHeight * 0.5f)

            // Frosted outer pill rail backdrop
            val railHeight = 14.dp.toPx()
            drawRoundRect(
                color = Color(0x52171B26),
                topLeft = Offset(inset - 8.dp.toPx(), centerY - railHeight * 0.5f),
                size = Size(usableW + 16.dp.toPx(), railHeight),
                cornerRadius = CornerRadius(railHeight * 0.5f, railHeight * 0.5f)
            )

            // Inactive track bar
            drawRoundRect(
                color = Color.White.copy(alpha = 0.26f),
                topLeft = Offset(inset, centerY - trackHeight * 0.5f),
                size = Size(usableW, trackHeight),
                cornerRadius = trackCorner
            )

            // Subtle tick marks (capped density for large notebooks)
            val tickSteps = (totalPages - 1).coerceIn(1, 24)
            for (i in 0..tickSteps) {
                val tx = inset + usableW * (i.toFloat() / tickSteps.toFloat())
                drawCircle(
                    color = Color.White.copy(alpha = 0.28f),
                    radius = 1.dp.toPx(),
                    center = Offset(tx, centerY)
                )
            }

            // Active progress bar
            val thumbX = inset + usableW * animatedFraction.coerceIn(0f, 1f)
            if (thumbX > inset) {
                drawLine(
                    color = Color.White.copy(alpha = 0.90f),
                    start = Offset(inset, centerY),
                    end = Offset(thumbX, centerY),
                    strokeWidth = trackHeight,
                    cap = StrokeCap.Round
                )
            }

            // Tactile thumb
            val thumbRadius = 6.5.dp.toPx() * thumbScale
            drawCircle(
                color = Color(0x38000000),
                radius = thumbRadius + 1.5.dp.toPx(),
                center = Offset(thumbX, centerY + 0.8.dp.toPx())
            )
            drawCircle(
                color = Color.White,
                radius = thumbRadius,
                center = Offset(thumbX, centerY)
            )
        }

        if (isScrubbing) {
            val inset = horizontalInsetPx.coerceAtMost(trackWidthPx * 0.25f)
            val usableW = (trackWidthPx - inset * 2f).coerceAtLeast(1f)
            val thumbCenterX = inset + usableW * animatedFraction.coerceIn(0f, 1f)
            val maxBubbleX = (trackWidthPx - bubbleWidthPx).coerceAtLeast(0)
            val bubbleOffsetX = (thumbCenterX - bubbleWidthPx * 0.5f)
                .roundToInt()
                .coerceIn(0, maxBubbleX)
            val bubbleOffsetY = with(density) { (-38).dp.roundToPx() }

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = Color(0xEE1D2230),
                border = BorderStroke(0.8.dp, Color.White.copy(alpha = 0.22f)),
                shadowElevation = 8.dp,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .onSizeChanged { bubbleWidthPx = it.width }
                    .offset { IntOffset(bubbleOffsetX, bubbleOffsetY) }
                    .testTag("pages_scrubber_bubble")
            ) {
                Text(
                    text = bubbleLabel,
                    fontFamily = PlusJakartaSansFont,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.sp,
                    color = Color.White,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }
    }
}

@Composable
private fun ShelfPositionIndicator(
    focusedIndex: Int,
    totalCount: Int,
    compact: Boolean,
    modifier: Modifier = Modifier
) {
    val window = remember(focusedIndex, totalCount) {
        computeShelfIndicatorWindow(
            focusedIndex = focusedIndex,
            totalCount = totalCount
        )
    }
    if (window.dots.isEmpty()) return

    val indicatorCd = stringResource(
        R.string.cd_shelf_position_indicator,
        window.currentNumber,
        window.totalCount
    )
    val dotHeight = if (compact) 5.dp else 6.dp
    val activeDotWidth = if (compact) 15.dp else 18.dp
    val dotSpacing = if (compact) 4.dp else 5.dp

    Row(
        modifier = modifier
            .semantics(mergeDescendants = true) { contentDescription = indicatorCd }
            .testTag("shelf_position_indicator"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(dotSpacing)
        ) {
            window.dots.forEachIndexed { slotIdx, dot ->
                val targetWidth = if (dot.isFocused) activeDotWidth else dotHeight * dot.scale
                val targetHeight = if (dot.isFocused) dotHeight else dotHeight * dot.scale
                val animatedWidth by animateDpAsState(
                    targetValue = targetWidth,
                    animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow),
                    label = "shelfDotWidth_$slotIdx"
                )
                val animatedHeight by animateDpAsState(
                    targetValue = targetHeight,
                    animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow),
                    label = "shelfDotHeight_$slotIdx"
                )
                val animatedAlpha by animateFloatAsState(
                    targetValue = if (dot.isFocused) 0.96f else (0.38f * dot.scale).coerceIn(0.22f, 0.42f),
                    animationSpec = tween(durationMillis = 160),
                    label = "shelfDotAlpha_$slotIdx"
                )
                Box(
                    modifier = Modifier
                        .width(animatedWidth)
                        .height(animatedHeight)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = animatedAlpha))
                        .testTag(if (dot.isFocused) "shelf_position_dot_focused" else "shelf_position_dot_${dot.journalIndex}")
                )
            }
        }

        if (window.showCompactCounter) {
            Text(
                text = stringResource(
                    R.string.shelf_position_compact_counter,
                    window.currentNumber,
                    window.totalCount
                ),
                fontFamily = PlusJakartaSansFont,
                fontWeight = FontWeight.Medium,
                fontSize = if (compact) 11.sp else 12.sp,
                color = Color.White.copy(alpha = 0.78f),
                style = TextStyle(fontFeatureSettings = "tnum"),
                maxLines = 1,
                modifier = Modifier.testTag("shelf_position_compact_counter")
            )
        }
    }
}

