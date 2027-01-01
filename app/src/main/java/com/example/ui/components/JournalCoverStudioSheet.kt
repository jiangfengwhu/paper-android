package com.example.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.LruCache
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items as lazyItems
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.local.JournalEntity
import com.example.data.local.PageEntity
import com.example.data.model.CoverCatalog
import com.example.data.model.CoverSpineColorCatalog
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.engine.ExportEngine
import com.example.engine3d.CoverBitmapFactory
import com.example.ui.theme.InkCharcoal
import com.example.ui.theme.InkMuted
import com.example.ui.theme.StudioCardSurface
import com.example.ui.theme.StudioTrayBorder
import com.example.ui.theme.TerracottaPrimary
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.io.File
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

private val coverStudioPageContentAdapter by lazy {
    Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()
        .adapter(PageContent::class.java)
}

private const val PAGE_PICKER_THUMBNAIL_CACHE_SIZE = 24
private const val PAGE_PICKER_THUMBNAIL_WIDTH = 160
private const val PAGE_PICKER_THUMBNAIL_HEIGHT = 220

private val coverStudioPageThumbnailCache = LruCache<String, Bitmap>(PAGE_PICKER_THUMBNAIL_CACHE_SIZE)

private fun pagePickerThumbnailCacheKey(page: PageEntity): String = "${page.id}_${page.updatedAt}"

private fun paperFallbackBackgroundColor(templateName: String): Color {
    return when (PaperTemplate.fromNameOrDefault(templateName)) {
        PaperTemplate.CREAM_JOURNAL -> Color(0xFFFAF5EA)
        else -> Color(0xFFFCFBFA)
    }
}

private suspend fun defaultRenderCoverStudioPageThumbnail(
    context: Context,
    page: PageEntity
): Bitmap? {
    val cacheKey = pagePickerThumbnailCacheKey(page)
    coverStudioPageThumbnailCache.get(cacheKey)?.let { cached ->
        if (!cached.isRecycled) return cached
    }
    return withContext(Dispatchers.Default) {
        runCatching {
            val content = runCatching {
                coverStudioPageContentAdapter.fromJson(page.contentJson)
            }.getOrNull() ?: PageContent()
            val template = PaperTemplate.fromNameOrDefault(page.paperTemplate)
            val rendered = ExportEngine.renderPageToBitmap(
                context = context,
                content = content,
                template = template,
                grainEnabled = page.paperGrainEnabled,
                transparentBackground = false,
                width = PAGE_PICKER_THUMBNAIL_WIDTH,
                height = PAGE_PICKER_THUMBNAIL_HEIGHT
            )
            coverStudioPageThumbnailCache.put(cacheKey, rendered)
            rendered
        }.getOrNull()
    }
}

private enum class PageThumbnailLoadState {
    LOADING,
    READY,
    FAILED
}

@Composable
private fun CoverStudioPagePickerCard(
    page: PageEntity,
    isSelectingAsCover: Boolean,
    onClick: () -> Unit,
    pageThumbnailRenderer: suspend (Context, PageEntity) -> Bitmap?
) {
    val context = LocalContext.current
    val cacheKey = remember(page.id, page.updatedAt) { pagePickerThumbnailCacheKey(page) }
    var thumbnailBitmap by remember(cacheKey) { mutableStateOf<Bitmap?>(null) }
    var loadState by remember(cacheKey) { mutableStateOf(PageThumbnailLoadState.LOADING) }

    LaunchedEffect(cacheKey, pageThumbnailRenderer) {
        loadState = PageThumbnailLoadState.LOADING
        val bmp = try {
            pageThumbnailRenderer(context, page)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        }
        if (bmp != null && !bmp.isRecycled) {
            thumbnailBitmap = bmp
            loadState = PageThumbnailLoadState.READY
        } else {
            thumbnailBitmap = null
            loadState = PageThumbnailLoadState.FAILED
        }
    }

    val paperBg = remember(page.paperTemplate) { paperFallbackBackgroundColor(page.paperTemplate) }

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = paperBg,
        border = BorderStroke(1.dp, StudioTrayBorder),
        modifier = Modifier
            .width(80.dp)
            .height(104.dp)
            .testTag("cover_studio_page_item_${page.id}")
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            val readyBmp = thumbnailBitmap
            when {
                loadState == PageThumbnailLoadState.READY && readyBmp != null && !readyBmp.isRecycled -> {
                    Image(
                        bitmap = readyBmp.asImageBitmap(),
                        contentDescription = page.title.ifBlank { stringResource(R.string.common_page_number, page.pageIndex + 1) },
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("cover_studio_page_thumb_${page.id}")
                    )
                }
                loadState == PageThumbnailLoadState.LOADING -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(paperBg)
                            .testTag("cover_studio_page_loading_${page.id}"),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            color = TerracottaPrimary.copy(alpha = 0.7f),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                else -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(paperBg)
                            .padding(horizontal = 6.dp, vertical = 8.dp)
                            .testTag("cover_studio_page_fallback_${page.id}"),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = page.title.ifBlank { stringResource(R.string.common_page_fallback_title, page.pageIndex + 1) },
                            style = MaterialTheme.typography.labelSmall,
                            color = InkCharcoal,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // Compact bottom page number badge
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.46f))
                    .padding(horizontal = 5.dp, vertical = 2.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(R.string.common_page_number, page.pageIndex + 1),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (isSelectingAsCover) {
                CircularProgressIndicator(
                    strokeWidth = 2.dp,
                    color = TerracottaPrimary,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(5.dp)
                        .size(14.dp)
                )
            }
        }
    }
}

internal fun applyCoverCropGesture(
    currentScale: Float,
    currentOffsetX: Float,
    currentOffsetY: Float,
    pan: Offset,
    zoom: Float,
    centroid: Offset,
    cardWidth: Float,
    cardHeight: Float,
    srcWidth: Float,
    srcHeight: Float
): CoverBitmapFactory.ClampedCoverCrop {
    val safeCardW = cardWidth.coerceAtLeast(1f)
    val safeCardH = cardHeight.coerceAtLeast(1f)
    val spineW = safeCardW * CoverBitmapFactory.SPINE_WIDTH_RATIO
    val panelW = (safeCardW - spineW).coerceAtLeast(1f)
    val panelH = safeCardH
    val oldScale = CoverBitmapFactory.sanitizeCropScale(currentScale)
    val targetScale = CoverBitmapFactory.sanitizeCropScale(oldScale * zoom)
    val scaleRatio = targetScale / oldScale
    val relX = (centroid.x - spineW) - panelW * 0.5f
    val relY = centroid.y - panelH * 0.5f
    val oldPanPxX = CoverBitmapFactory.sanitizeCropOffset(currentOffsetX) * panelW
    val oldPanPxY = CoverBitmapFactory.sanitizeCropOffset(currentOffsetY) * panelH
    val newPanPxX = oldPanPxX * scaleRatio + relX * (1f - scaleRatio) + pan.x
    val newPanPxY = oldPanPxY * scaleRatio + relY * (1f - scaleRatio) + pan.y
    return CoverBitmapFactory.clampCoverCrop(
        srcWidth = srcWidth,
        srcHeight = srcHeight,
        panelWidth = panelW,
        panelHeight = panelH,
        scale = targetScale,
        offsetX = newPanPxX / panelW,
        offsetY = newPanPxY / panelH
    )
}

internal data class CoverLiveCropTransform(
    val scale: Float,
    val translationX: Float,
    val translationY: Float,
    val clampedOffsetX: Float,
    val clampedOffsetY: Float
)

internal fun computeCoverLiveCropTransform(
    srcWidth: Float,
    srcHeight: Float,
    panelWidth: Float,
    panelHeight: Float,
    cropScale: Float,
    cropOffsetX: Float,
    cropOffsetY: Float
): CoverLiveCropTransform {
    val safePanelW = panelWidth.coerceAtLeast(1f)
    val safePanelH = panelHeight.coerceAtLeast(1f)
    val clamped = CoverBitmapFactory.clampCoverCrop(
        srcWidth = srcWidth,
        srcHeight = srcHeight,
        panelWidth = safePanelW,
        panelHeight = safePanelH,
        scale = cropScale,
        offsetX = cropOffsetX,
        offsetY = cropOffsetY
    )
    return CoverLiveCropTransform(
        scale = clamped.scale,
        translationX = clamped.offsetX * safePanelW,
        translationY = clamped.offsetY * safePanelH,
        clampedOffsetX = clamped.offsetX,
        clampedOffsetY = clamped.offsetY
    )
}

private data class CoverPreviewRenderRequest(
    val coverType: String,
    val coverValue: String,
    val title: String,
    val coverCropScale: Float,
    val coverCropOffsetX: Float,
    val coverCropOffsetY: Float,
    val coverShowTitle: Boolean,
    val coverSpineColorArgb: Long?
)

private suspend fun PointerInputScope.detectCoverCropTransformGestures(
    onGestureStart: () -> Unit,
    onGesture: (centroid: Offset, pan: Offset, zoom: Float) -> Unit,
    onGestureEnd: () -> Unit
) {
    awaitEachGesture {
        var zoom = 1f
        var pan = Offset.Zero
        var pastTouchSlop = false
        val touchSlop = viewConfiguration.touchSlop

        awaitFirstDown(requireUnconsumed = false)
        var gestureStarted = false
        try {
            do {
                val event = awaitPointerEvent()
                val canceled = event.changes.any { it.isConsumed }
                if (!canceled) {
                    val zoomChange = event.calculateZoom()
                    val panChange = event.calculatePan()

                    if (!pastTouchSlop) {
                        zoom *= zoomChange
                        pan += panChange

                        val centroidSize = event.calculateCentroidSize(useCurrent = false)
                        val zoomMotion = abs(1f - zoom) * centroidSize
                        val panMotion = pan.getDistance()

                        if (zoomMotion > touchSlop || panMotion > touchSlop) {
                            pastTouchSlop = true
                            gestureStarted = true
                            onGestureStart()
                        }
                    }

                    if (pastTouchSlop) {
                        val centroid = event.calculateCentroid(useCurrent = false)
                        if (zoomChange != 1f || panChange != Offset.Zero) {
                            onGesture(centroid, panChange, zoomChange)
                        }
                        event.changes.forEach {
                            if (it.positionChanged()) {
                                it.consume()
                            }
                        }
                    }
                }
            } while (!canceled && event.changes.any { it.pressed })
        } finally {
            if (gestureStarted) {
                onGestureEnd()
            }
        }
    }
}

@Composable
private fun CustomCoverGpuLivePreview(
    sourceBitmap: Bitmap,
    spineColor: Color,
    cropScale: Float,
    cropOffsetX: Float,
    cropOffsetY: Float,
    contentDescription: String
) {
    var panelSize by remember { mutableStateOf(IntSize.Zero) }
    val imageBitmap = remember(sourceBitmap) { sourceBitmap.asImageBitmap() }
    val spineSheenBrush = remember {
        Brush.horizontalGradient(
            0.00f to Color(0f, 0f, 0f, CoverBitmapFactory.SPINE_SHEEN_LEFT_SHADOW_ALPHA / 255f),
            0.22f to Color(1f, 1f, 1f, CoverBitmapFactory.SPINE_SHEEN_HIGHLIGHT_ALPHA / 255f),
            0.74f to Color.Transparent,
            1.00f to Color(0f, 0f, 0f, CoverBitmapFactory.SPINE_SHEEN_HINGE_SHADOW_ALPHA / 255f)
        )
    }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .testTag("cover_studio_preview_live_crop")
    ) {
        Box(
            modifier = Modifier
                .weight(CoverBitmapFactory.SPINE_WIDTH_RATIO)
                .fillMaxHeight()
                .background(spineColor)
                .background(spineSheenBrush)
                .testTag("cover_studio_preview_spine")
        )
        Box(
            modifier = Modifier
                .weight(1f - CoverBitmapFactory.SPINE_WIDTH_RATIO)
                .fillMaxHeight()
                .clipToBounds()
                .onSizeChanged { panelSize = it }
                .drawWithContent {
                    drawContent()
                    val cardWidth = size.width / (1f - CoverBitmapFactory.SPINE_WIDTH_RATIO)
                    val widthScale = cardWidth / COVER_STUDIO_PREVIEW_WIDTH.toFloat()
                    val darkStroke = (cardWidth * 0.0042f).coerceAtLeast(1.8f * widthScale)
                    val lightStroke = (cardWidth * 0.0035f).coerceAtLeast(1.5f * widthScale)
                    val darkX = 1.0f * widthScale
                    val lightX = 3.2f * widthScale
                    drawLine(
                        color = Color(0f, 0f, 0f, 56f / 255f),
                        start = Offset(darkX, 0f),
                        end = Offset(darkX, size.height),
                        strokeWidth = darkStroke
                    )
                    drawLine(
                        color = Color(1f, 1f, 1f, 72f / 255f),
                        start = Offset(lightX, 0f),
                        end = Offset(lightX, size.height),
                        strokeWidth = lightStroke
                    )
                }
        ) {
            val panelW = panelSize.width.takeIf { it > 0 }?.toFloat()
                ?: (COVER_STUDIO_PREVIEW_WIDTH * (1f - CoverBitmapFactory.SPINE_WIDTH_RATIO))
            val panelH = panelSize.height.takeIf { it > 0 }?.toFloat()
                ?: COVER_STUDIO_PREVIEW_HEIGHT.toFloat()
            val transform = computeCoverLiveCropTransform(
                srcWidth = sourceBitmap.width.toFloat(),
                srcHeight = sourceBitmap.height.toFloat(),
                panelWidth = panelW,
                panelHeight = panelH,
                cropScale = cropScale,
                cropOffsetX = cropOffsetX,
                cropOffsetY = cropOffsetY
            )
            Image(
                bitmap = imageBitmap,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = transform.scale
                        scaleY = transform.scale
                        translationX = transform.translationX
                        translationY = transform.translationY
                    }
            )
        }
    }
}

private const val COVER_STUDIO_PREVIEW_WIDTH = 256
private const val COVER_STUDIO_PREVIEW_HEIGHT = 350
private const val COVER_STUDIO_PREVIEW_ASPECT =
    COVER_STUDIO_PREVIEW_WIDTH.toFloat() / COVER_STUDIO_PREVIEW_HEIGHT.toFloat()
private const val COVER_STUDIO_TITLE_DEBOUNCE_MS = 120L
private const val COVER_STUDIO_CROP_SETTLE_DEBOUNCE_MS = 120L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun JournalCoverStudioSheet(
    initialTitle: String,
    initialCoverType: String,
    initialCoverValue: String,
    initialTemplate: PaperTemplate,
    isEditing: Boolean,
    onDismiss: () -> Unit,
    onImportCustomCover: (Uri, (String) -> Unit) -> Unit,
    onConfirm: (String, String, String, PaperTemplate) -> Unit,
    initialCoverCropScale: Float = CoverBitmapFactory.DEFAULT_COVER_CROP_SCALE,
    initialCoverCropOffsetX: Float = CoverBitmapFactory.DEFAULT_COVER_CROP_OFFSET,
    initialCoverCropOffsetY: Float = CoverBitmapFactory.DEFAULT_COVER_CROP_OFFSET,
    initialCoverShowTitle: Boolean = false,
    initialCoverSpineColorArgb: Long? = null,
    onImportCameraCover: ((Uri, (String) -> Unit, () -> Unit) -> Unit)? = null,
    onShowMessage: (String) -> Unit = {},
    onConfirmWithMeta: ((
        title: String,
        coverType: String,
        coverValue: String,
        template: PaperTemplate,
        coverCropScale: Float,
        coverCropOffsetX: Float,
        coverCropOffsetY: Float,
        coverShowTitle: Boolean
    ) -> Unit)? = null,
    onConfirmWithFullMeta: ((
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
    journalPages: List<PageEntity> = emptyList(),
    onSelectPageAsCover: ((PageEntity, (String?) -> Unit) -> Unit)? = null,
    pageThumbnailRenderer: suspend (Context, PageEntity) -> Bitmap? = { ctx, page ->
        defaultRenderCoverStudioPageThumbnail(ctx, page)
    },
    coverPreviewRenderer: suspend (Context, JournalEntity) -> Bitmap = { ctx, journal ->
        withContext(Dispatchers.IO) {
            CoverBitmapFactory.renderJournalCover(
                context = ctx,
                journal = journal,
                width = COVER_STUDIO_PREVIEW_WIDTH,
                height = COVER_STUDIO_PREVIEW_HEIGHT
            )
        }
    }
) {
    val context = LocalContext.current
    var title by rememberSaveable(initialTitle) { mutableStateOf(initialTitle) }
    var coverType by rememberSaveable(initialCoverType) { mutableStateOf(initialCoverType) }
    var coverValue by rememberSaveable(initialCoverValue) { mutableStateOf(initialCoverValue) }
    var templateName by rememberSaveable(initialTemplate.name) { mutableStateOf(initialTemplate.name) }
    val template = remember(templateName) { PaperTemplate.fromNameOrDefault(templateName) }
    var coverCropScale by rememberSaveable(initialCoverCropScale) {
        mutableFloatStateOf(CoverBitmapFactory.sanitizeCropScale(initialCoverCropScale))
    }
    var coverCropOffsetX by rememberSaveable(initialCoverCropOffsetX) {
        mutableFloatStateOf(CoverBitmapFactory.sanitizeCropOffset(initialCoverCropOffsetX))
    }
    var coverCropOffsetY by rememberSaveable(initialCoverCropOffsetY) {
        mutableFloatStateOf(CoverBitmapFactory.sanitizeCropOffset(initialCoverCropOffsetY))
    }
    var coverShowTitle by rememberSaveable(initialCoverShowTitle) {
        mutableStateOf(initialCoverShowTitle)
    }
    var coverSpineColorArgb by rememberSaveable(initialCoverSpineColorArgb) {
        mutableStateOf(initialCoverSpineColorArgb)
    }
    var inlineFeedbackMessage by remember { mutableStateOf<String?>(null) }
    var renderingPageCoverId by remember { mutableStateOf<String?>(null) }
    var selectionRequestId by remember { mutableStateOf(0L) }
    var resolvedSpineColor by remember {
        mutableStateOf(Color(CoverBitmapFactory.FALLBACK_CUSTOM_SPINE_COLOR))
    }
    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var lastRenderedRequest by remember { mutableStateOf<CoverPreviewRenderRequest?>(null) }
    var customSourceSize by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var customSourceBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var isCropGestureActive by remember { mutableStateOf(false) }
    var previewCardSize by remember { mutableStateOf(IntSize.Zero) }
    val latestCustomSourceSize by rememberUpdatedState(customSourceSize)
    val latestPreviewCardSize by rememberUpdatedState(previewCardSize)

    LaunchedEffect(inlineFeedbackMessage) {
        if (inlineFeedbackMessage != null) {
            delay(3200L)
            inlineFeedbackMessage = null
        }
    }

    LaunchedEffect(coverType, coverValue) {
        isCropGestureActive = false
        if (coverType == "CUSTOM_PHOTO" && coverValue.isNotBlank()) {
            val file = File(coverValue)
            val metadata = withContext(Dispatchers.IO) {
                val spineArgb = CoverBitmapFactory.resolveSpineColorForCover(coverType, coverValue)
                val orientedSize = CoverBitmapFactory.readOrientedImageSize(file)
                val previewPanelW =
                    (COVER_STUDIO_PREVIEW_WIDTH * (1f - CoverBitmapFactory.SPINE_WIDTH_RATIO) * 2f)
                        .toInt()
                        .coerceAtLeast(1)
                val previewPanelH = COVER_STUDIO_PREVIEW_HEIGHT * 2
                val decodedSource = CoverBitmapFactory.decodeCachedCustomCoverPhoto(
                    file = file,
                    reqWidth = previewPanelW,
                    reqHeight = previewPanelH
                )
                Triple(spineArgb, orientedSize, decodedSource)
            }
            resolvedSpineColor = Color(metadata.first)
            customSourceSize = metadata.second
            customSourceBitmap = metadata.third
        } else {
            val spineArgb = withContext(Dispatchers.IO) {
                CoverBitmapFactory.resolveSpineColorForCover(coverType, coverValue)
            }
            resolvedSpineColor = Color(spineArgb)
            customSourceSize = null
            customSourceBitmap = null
        }
    }

    // Re-clamp persisted/initial crop whenever custom source dimensions finish loading
    LaunchedEffect(coverType, coverValue, customSourceSize) {
        val size = customSourceSize
        if (coverType == "CUSTOM_PHOTO" && size != null) {
            val panelW = COVER_STUDIO_PREVIEW_WIDTH * (1f - CoverBitmapFactory.SPINE_WIDTH_RATIO)
            val panelH = COVER_STUDIO_PREVIEW_HEIGHT.toFloat()
            val clamped = CoverBitmapFactory.clampCoverCrop(
                srcWidth = size.first.toFloat(),
                srcHeight = size.second.toFloat(),
                panelWidth = panelW,
                panelHeight = panelH,
                scale = coverCropScale,
                offsetX = coverCropOffsetX,
                offsetY = coverCropOffsetY
            )
            coverCropScale = clamped.scale
            coverCropOffsetX = clamped.offsetX
            coverCropOffsetY = clamped.offsetY
        }
    }

    // Render WYSIWYG 3D-consistent cover preview bitmap asynchronously.
    // High-frequency crop state updates during active drag/pinch gestures are rendered via GPU
    // graphicsLayer and suppressed here until the gesture finishes and settles, coalescing into a
    // single full coverPreviewRenderer synthesis without per-frame cancellation or allocation.
    // Do NOT synchronously recycle bitmaps already bound to Compose state (previewBitmap):
    // RenderThread draws ImageBitmap asynchronously, and Android 8+ NativeAllocationRegistry
    // safely reclaims pixel memory via GC once RenderThread releases its reference.
    LaunchedEffect(coverPreviewRenderer) {
        snapshotFlow {
            if (isCropGestureActive) {
                null
            } else {
                CoverPreviewRenderRequest(
                    coverType = coverType,
                    coverValue = coverValue,
                    title = title,
                    coverCropScale = coverCropScale,
                    coverCropOffsetX = coverCropOffsetX,
                    coverCropOffsetY = coverCropOffsetY,
                    coverShowTitle = coverShowTitle,
                    coverSpineColorArgb = coverSpineColorArgb
                )
            }
        }
            .distinctUntilChanged()
            .collectLatest { request ->
                if (request == null) return@collectLatest
                val previous = lastRenderedRequest
                val isTitleOnlyChange = previous != null &&
                    previewBitmap != null &&
                    previous.coverType == request.coverType &&
                    previous.coverValue == request.coverValue &&
                    previous.coverCropScale == request.coverCropScale &&
                    previous.coverCropOffsetX == request.coverCropOffsetX &&
                    previous.coverCropOffsetY == request.coverCropOffsetY &&
                    previous.coverShowTitle == request.coverShowTitle &&
                    previous.coverSpineColorArgb == request.coverSpineColorArgb &&
                    previous.title != request.title
                val isCropOnlyChange = previous != null &&
                    previewBitmap != null &&
                    request.coverType == "CUSTOM_PHOTO" &&
                    previous.coverType == request.coverType &&
                    previous.coverValue == request.coverValue &&
                    previous.coverShowTitle == request.coverShowTitle &&
                    previous.coverSpineColorArgb == request.coverSpineColorArgb &&
                    (previous.coverCropScale != request.coverCropScale ||
                        previous.coverCropOffsetX != request.coverCropOffsetX ||
                        previous.coverCropOffsetY != request.coverCropOffsetY)

                if (isTitleOnlyChange) {
                    delay(COVER_STUDIO_TITLE_DEBOUNCE_MS)
                } else if (isCropOnlyChange) {
                    delay(COVER_STUDIO_CROP_SETTLE_DEBOUNCE_MS)
                }

                val previewJournal = JournalEntity(
                    id = "cover_studio_preview",
                    title = request.title.ifBlank { context.getString(R.string.common_untitled_journal) },
                    coverType = request.coverType,
                    coverValue = request.coverValue,
                    defaultTemplate = template.name,
                    sortOrder = 0,
                    createdAt = 0L,
                    updatedAt = 0L,
                    coverCropScale = request.coverCropScale,
                    coverCropOffsetX = request.coverCropOffsetX,
                    coverCropOffsetY = request.coverCropOffsetY,
                    coverShowTitle = request.coverShowTitle,
                    coverSpineColorArgb = request.coverSpineColorArgb
                )
                val rendered = coverPreviewRenderer(context, previewJournal)
                if (isActive) {
                    lastRenderedRequest = request
                    previewBitmap = rendered
                } else if (!rendered.isRecycled) {
                    rendered.recycle()
                }
            }
    }

    val applyImportedCustomCover: (Long, String) -> Unit = { requestId, savedPath ->
        if (requestId == selectionRequestId && savedPath.isNotBlank()) {
            val isNewPath = coverType != "CUSTOM_PHOTO" || coverValue != savedPath
            coverType = "CUSTOM_PHOTO"
            coverValue = savedPath
            if (isNewPath) {
                coverCropScale = CoverBitmapFactory.DEFAULT_COVER_CROP_SCALE
                coverCropOffsetX = CoverBitmapFactory.DEFAULT_COVER_CROP_OFFSET
                coverCropOffsetY = CoverBitmapFactory.DEFAULT_COVER_CROP_OFFSET
            }
        }
    }

    val photoCaptureController = rememberSafePhotoCaptureController(
        onGalleryPicked = { _, uri ->
            val requestId = ++selectionRequestId
            onImportCustomCover(uri) { savedPath ->
                applyImportedCustomCover(requestId, savedPath)
            }
        },
        onCameraCaptured = { _, uri, cleanupTempFile ->
            val requestId = ++selectionRequestId
            if (onImportCameraCover != null) {
                onImportCameraCover(
                    uri,
                    { savedPath -> applyImportedCustomCover(requestId, savedPath) },
                    cleanupTempFile
                )
            } else {
                onImportCustomCover(uri) { savedPath ->
                    cleanupTempFile()
                    applyImportedCustomCover(requestId, savedPath)
                }
            }
        },
        onShowMessage = { message ->
            inlineFeedbackMessage = message
            onShowMessage(message)
        }
    )

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = StudioCardSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
        ) {
            Text(
                text = stringResource(
                    if (isEditing) R.string.cover_studio_title_edit else R.string.common_new_physical_journal
                ),
                style = MaterialTheme.typography.headlineMedium,
                color = InkCharcoal
            )
            Spacer(modifier = Modifier.height(12.dp))

            // Live 2D Cover Preview Card (synced with 3D cover + coordinated/custom cloth spine)
            val isCustomCover = coverType == "CUSTOM_PHOTO"
            val builtInCover = remember(coverValue) { CoverCatalog.findById(coverValue) }
            val supportsCoverTitleToggle = !isCustomCover && builtInCover.supportsCoverTitleToggle
            val effectiveSpineColor = remember(coverSpineColorArgb, resolvedSpineColor) {
                coverSpineColorArgb?.let { Color(it) } ?: resolvedSpineColor
            }
            val isCropAdjusted = isCustomCover && (
                abs(coverCropScale - CoverBitmapFactory.DEFAULT_COVER_CROP_SCALE) > 0.001f ||
                    abs(coverCropOffsetX) > 0.001f ||
                    abs(coverCropOffsetY) > 0.001f
                )
            val customCoverFile = remember(coverType, coverValue) {
                if (coverType == "CUSTOM_PHOTO" && coverValue.isNotBlank()) {
                    File(coverValue).takeIf { it.exists() && it.length() > 0L }
                } else {
                    null
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                val previewGestureModifier = if (isCustomCover) {
                    Modifier.pointerInput(coverType, coverValue) {
                        detectCoverCropTransformGestures(
                            onGestureStart = { isCropGestureActive = true },
                            onGesture = { centroid, pan, zoom ->
                                val currentCardSize = latestPreviewCardSize
                                val currentSrcSize = latestCustomSourceSize
                                val cardW = currentCardSize.width.takeIf { it > 0 }?.toFloat()
                                    ?: COVER_STUDIO_PREVIEW_WIDTH.toFloat()
                                val cardH = currentCardSize.height.takeIf { it > 0 }?.toFloat()
                                    ?: COVER_STUDIO_PREVIEW_HEIGHT.toFloat()
                                val srcW = currentSrcSize?.first?.toFloat()
                                    ?: (cardW * (1f - CoverBitmapFactory.SPINE_WIDTH_RATIO))
                                val srcH = currentSrcSize?.second?.toFloat() ?: cardH
                                val updated = applyCoverCropGesture(
                                    currentScale = coverCropScale,
                                    currentOffsetX = coverCropOffsetX,
                                    currentOffsetY = coverCropOffsetY,
                                    pan = pan,
                                    zoom = zoom,
                                    centroid = centroid,
                                    cardWidth = cardW,
                                    cardHeight = cardH,
                                    srcWidth = srcW,
                                    srcHeight = srcH
                                )
                                coverCropScale = updated.scale
                                coverCropOffsetX = updated.offsetX
                                coverCropOffsetY = updated.offsetY
                            },
                            onGestureEnd = { isCropGestureActive = false }
                        )
                    }
                } else {
                    Modifier
                }

                Surface(
                    shape = RoundedCornerShape(
                        topStart = 4.dp,
                        bottomStart = 4.dp,
                        topEnd = 12.dp,
                        bottomEnd = 12.dp
                    ),
                    shadowElevation = 8.dp,
                    border = BorderStroke(
                        width = if (isCustomCover) 1.5.dp else 1.dp,
                        color = if (isCustomCover) TerracottaPrimary.copy(alpha = 0.55f) else StudioTrayBorder
                    ),
                    modifier = Modifier
                        .width(104.dp)
                        .aspectRatio(COVER_STUDIO_PREVIEW_ASPECT)
                        .onSizeChanged { previewCardSize = it }
                        .then(previewGestureModifier)
                        .testTag("cover_studio_preview_card")
                ) {
                    val activePreviewBmp = previewBitmap
                    val liveSourceBmp = customSourceBitmap
                    val syncedRequest = lastRenderedRequest
                    val isPreviewBitmapSyncedWithCurrentCrop = activePreviewBmp != null &&
                        !activePreviewBmp.isRecycled &&
                        syncedRequest != null &&
                        syncedRequest.coverType == coverType &&
                        syncedRequest.coverValue == coverValue &&
                        syncedRequest.coverSpineColorArgb == coverSpineColorArgb &&
                        abs(syncedRequest.coverCropScale - coverCropScale) < 1e-4f &&
                        abs(syncedRequest.coverCropOffsetX - coverCropOffsetX) < 1e-4f &&
                        abs(syncedRequest.coverCropOffsetY - coverCropOffsetY) < 1e-4f
                    val showGpuLivePreview = isCustomCover &&
                        liveSourceBmp != null &&
                        !liveSourceBmp.isRecycled &&
                        (isCropGestureActive || !isPreviewBitmapSyncedWithCurrentCrop)

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                if (isCustomCover) Color(0xFF3E3B39) else builtInCover.primaryColor
                            )
                    ) {
                        if (showGpuLivePreview && liveSourceBmp != null) {
                            CustomCoverGpuLivePreview(
                                sourceBitmap = liveSourceBmp,
                                spineColor = effectiveSpineColor,
                                cropScale = coverCropScale,
                                cropOffsetX = coverCropOffsetX,
                                cropOffsetY = coverCropOffsetY,
                                contentDescription = stringResource(R.string.cd_cover_custom_preview)
                            )
                        } else if (activePreviewBmp != null && !activePreviewBmp.isRecycled) {
                            Image(
                                bitmap = activePreviewBmp.asImageBitmap(),
                                contentDescription = if (isCustomCover) {
                                    stringResource(R.string.cd_cover_custom_preview)
                                } else {
                                    builtInCover.title
                                },
                                contentScale = ContentScale.FillBounds,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("cover_studio_preview_bitmap")
                            )
                            // Preserve spine semantics overlay aligned with CoverBitmapFactory spine width (~9.5%)
                            Box(
                                modifier = Modifier
                                    .align(Alignment.CenterStart)
                                    .width(10.dp)
                                    .fillMaxHeight()
                                    .testTag("cover_studio_preview_spine")
                            )
                        } else {
                            // Lightweight instant placeholder before first async render completes
                            Row(modifier = Modifier.fillMaxSize()) {
                                Box(
                                    modifier = Modifier
                                        .width(10.dp)
                                        .fillMaxHeight()
                                        .background(effectiveSpineColor)
                                        .testTag("cover_studio_preview_spine")
                                )
                                Box(
                                    modifier = Modifier
                                        .width(1.dp)
                                        .fillMaxHeight()
                                        .background(Color.Black.copy(alpha = 0.22f))
                                )
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .background(
                                            if (isCustomCover) Color(0xFF3E3B39) else builtInCover.primaryColor
                                        )
                                ) {
                                    when {
                                        isCustomCover && customCoverFile != null -> {
                                            AsyncImage(
                                                model = customCoverFile,
                                                contentDescription = stringResource(R.string.cd_cover_custom_preview),
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        }
                                        !isCustomCover && builtInCover.drawableRes != null -> {
                                            AsyncImage(
                                                model = builtInCover.drawableRes,
                                                contentDescription = builtInCover.title,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = title.ifBlank { stringResource(R.string.common_untitled_journal) },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = InkCharcoal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (isCustomCover) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = TerracottaPrimary.copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, TerracottaPrimary.copy(alpha = 0.5f)),
                                modifier = Modifier.testTag("cover_studio_custom_selected_badge")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = null,
                                        tint = TerracottaPrimary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = stringResource(R.string.cover_studio_custom_selected),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = TerracottaPrimary
                                    )
                                }
                            }
                            if (isCropAdjusted) {
                                TextButton(
                                    onClick = {
                                        coverCropScale = CoverBitmapFactory.DEFAULT_COVER_CROP_SCALE
                                        coverCropOffsetX = CoverBitmapFactory.DEFAULT_COVER_CROP_OFFSET
                                        coverCropOffsetY = CoverBitmapFactory.DEFAULT_COVER_CROP_OFFSET
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                    modifier = Modifier
                                        .height(28.dp)
                                        .testTag("cover_studio_reset_crop_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Refresh,
                                        contentDescription = null,
                                        tint = TerracottaPrimary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text(
                                        text = stringResource(R.string.cover_studio_reset_crop),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = TerracottaPrimary
                                    )
                                }
                            }
                        }
                        Text(
                            text = stringResource(R.string.cover_studio_crop_hint),
                            style = MaterialTheme.typography.labelSmall,
                            color = InkMuted,
                            modifier = Modifier.testTag("cover_studio_crop_hint")
                        )
                    } else {
                        Text(
                            text = stringResource(R.string.cover_studio_builtin_label, builtInCover.title),
                            style = MaterialTheme.typography.bodySmall,
                            color = InkMuted
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(12.dp)
                                .clip(CircleShape)
                                .background(resolvedSpineColor)
                                .border(0.75.dp, StudioTrayBorder, CircleShape)
                        )
                        Text(
                            text = stringResource(R.string.cover_studio_spine_auto_color, template.label),
                            style = MaterialTheme.typography.labelSmall,
                            color = InkMuted
                        )
                    }
                }
            }

            if (inlineFeedbackMessage != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = TerracottaPrimary.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, TerracottaPrimary.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("cover_studio_inline_message")
                ) {
                    Text(
                        text = inlineFeedbackMessage.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = InkCharcoal,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }

            if (supportsCoverTitleToggle) {
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color.White,
                    border = BorderStroke(1.dp, StudioTrayBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("cover_studio_show_title_row")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.cover_studio_show_title_label),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Medium,
                                color = InkCharcoal
                            )
                            Text(
                                text = stringResource(R.string.cover_studio_show_title_subtitle),
                                style = MaterialTheme.typography.labelSmall,
                                color = InkMuted
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Switch(
                            checked = coverShowTitle,
                            onCheckedChange = { coverShowTitle = it },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = TerracottaPrimary
                            ),
                            modifier = Modifier.testTag("cover_studio_show_title_switch")
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Spine Color Selector: Auto + 7 Curated Bookbinding Cloth Swatches
            CoverSpineColorSelectorSection(
                selectedSpineColorArgb = coverSpineColorArgb,
                autoSpineColor = resolvedSpineColor,
                onSelectSpineColor = { coverSpineColorArgb = it }
            )

            Spacer(modifier = Modifier.height(12.dp))

            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text(stringResource(R.string.cover_studio_journal_name_label)) },
                placeholder = { Text(stringResource(R.string.cover_studio_journal_name_placeholder)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("journal_title_input")
            )

            Spacer(modifier = Modifier.height(14.dp))

            // Default Paper Template Selector (all 6 templates)
            Text(
                stringResource(R.string.cover_studio_default_template),
                style = MaterialTheme.typography.titleSmall,
                color = InkCharcoal
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PaperTemplate.entries.forEach { tmpl ->
                    val selected = template == tmpl
                    Surface(
                        onClick = { templateName = tmpl.name },
                        shape = RoundedCornerShape(10.dp),
                        color = if (selected) TerracottaPrimary.copy(alpha = 0.12f) else Color.White,
                        border = BorderStroke(
                            width = if (selected) 2.dp else 1.dp,
                            color = if (selected) TerracottaPrimary else StudioTrayBorder
                        ),
                        modifier = Modifier.testTag("cover_studio_template_${tmpl.name}")
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = tmpl.label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) TerracottaPrimary else InkCharcoal
                            )
                            Text(
                                text = tmpl.description,
                                style = MaterialTheme.typography.labelSmall,
                                color = InkMuted
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    stringResource(R.string.cover_studio_curated_covers),
                    style = MaterialTheme.typography.titleSmall,
                    color = InkCharcoal
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { photoCaptureController.launchGallery() },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        border = BorderStroke(1.dp, StudioTrayBorder),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .height(34.dp)
                            .testTag("cover_studio_pick_album_button")
                    ) {
                        Icon(
                            Icons.Outlined.Image,
                            contentDescription = null,
                            tint = InkCharcoal,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.cover_studio_custom_from_album),
                            style = MaterialTheme.typography.labelMedium,
                            color = InkCharcoal,
                            maxLines = 1
                        )
                    }
                    OutlinedButton(
                        onClick = { photoCaptureController.launchCamera() },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        border = BorderStroke(1.dp, StudioTrayBorder),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .height(34.dp)
                            .testTag("cover_studio_take_photo_button")
                    ) {
                        Icon(
                            Icons.Outlined.PhotoCamera,
                            contentDescription = null,
                            tint = InkCharcoal,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.cover_studio_custom_from_camera),
                            style = MaterialTheme.typography.labelMedium,
                            color = InkCharcoal,
                            maxLines = 1
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))

            LazyVerticalGrid(
                columns = GridCells.Fixed(4),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(210.dp)
                    .testTag("cover_studio_builtin_grid")
            ) {
                items(CoverCatalog.builtInCovers, key = { it.id }) { cover ->
                    val selected = coverType == "BUILTIN" && coverValue == cover.id
                    Box(
                        modifier = Modifier
                            .height(86.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(cover.primaryColor)
                            .border(
                                width = if (selected) 2.5.dp else 1.dp,
                                color = if (selected) TerracottaPrimary else StudioTrayBorder,
                                shape = RoundedCornerShape(10.dp)
                            )
                            .clickable {
                                selectionRequestId++
                                coverType = "BUILTIN"
                                coverValue = cover.id
                            }
                            .testTag("cover_studio_builtin_${cover.id}")
                    ) {
                        if (cover.drawableRes != null) {
                            AsyncImage(
                                model = cover.drawableRes,
                                contentDescription = cover.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            var clothThumb by remember(cover.id) { mutableStateOf<Bitmap?>(null) }
                            LaunchedEffect(cover.id) {
                                clothThumb = withContext(Dispatchers.Default) {
                                    CoverBitmapFactory.renderBuiltInCoverThumbnail(
                                        context = context,
                                        builtIn = cover,
                                        width = 144,
                                        height = 196,
                                        includeTitle = false
                                    )
                                }
                            }
                            val readyClothThumb = clothThumb
                            if (readyClothThumb != null && !readyClothThumb.isRecycled) {
                                Image(
                                    bitmap = readyClothThumb.asImageBitmap(),
                                    contentDescription = cover.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .testTag("cover_studio_builtin_cloth_thumb_${cover.id}")
                                )
                            } else {
                                // Instant fallback strip while procedural cloth thumbnail renders
                                Box(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .width(8.dp)
                                        .background(cover.spineColor)
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .background(Color.Black.copy(alpha = 0.45f))
                                .padding(vertical = 3.dp, horizontal = 4.dp)
                        ) {
                            Text(
                                text = cover.title,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            // Pick any existing page of this journal as cover when editing
            if (isEditing && journalPages.isNotEmpty() && onSelectPageAsCover != null) {
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    stringResource(R.string.cover_studio_pick_from_pages),
                    style = MaterialTheme.typography.titleSmall,
                    color = InkCharcoal
                )
                Spacer(modifier = Modifier.height(8.dp))
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("cover_studio_page_picker_row"),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    lazyItems(
                        items = journalPages,
                        key = { "${it.id}_${it.updatedAt}" }
                    ) { page ->
                        val isRendering = renderingPageCoverId == page.id
                        CoverStudioPagePickerCard(
                            page = page,
                            isSelectingAsCover = isRendering,
                            onClick = {
                                if (renderingPageCoverId == null) {
                                    val requestId = ++selectionRequestId
                                    renderingPageCoverId = page.id
                                    onSelectPageAsCover(page) { savedPath ->
                                        if (renderingPageCoverId == page.id) {
                                            renderingPageCoverId = null
                                        }
                                        if (requestId == selectionRequestId && !savedPath.isNullOrBlank()) {
                                            applyImportedCustomCover(requestId, savedPath)
                                        }
                                    }
                                }
                            },
                            pageThumbnailRenderer = pageThumbnailRenderer
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Button(
                onClick = {
                    val resolvedTitle = title.ifBlank { context.getString(R.string.common_untitled_journal) }
                    when {
                        onConfirmWithFullMeta != null -> {
                            onConfirmWithFullMeta(
                                resolvedTitle,
                                coverType,
                                coverValue,
                                template,
                                coverCropScale,
                                coverCropOffsetX,
                                coverCropOffsetY,
                                coverShowTitle,
                                coverSpineColorArgb
                            )
                        }
                        onConfirmWithMeta != null -> {
                            onConfirmWithMeta(
                                resolvedTitle,
                                coverType,
                                coverValue,
                                template,
                                coverCropScale,
                                coverCropOffsetX,
                                coverCropOffsetY,
                                coverShowTitle
                            )
                        }
                        else -> {
                            onConfirm(
                                resolvedTitle,
                                coverType,
                                coverValue,
                                template
                            )
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("journal_confirm_button"),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = InkCharcoal)
            ) {
                Text(
                    stringResource(
                        if (isEditing) R.string.cover_studio_confirm_edit else R.string.cover_studio_confirm_create
                    ),
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun CoverSpineColorSelectorSection(
    selectedSpineColorArgb: Long?,
    autoSpineColor: Color,
    onSelectSpineColor: (Long?) -> Unit
) {
    val spineSwatchContentDesc = stringResource(R.string.cd_cover_studio_spine_color_swatch)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("cover_studio_spine_color_section")
    ) {
        Text(
            text = stringResource(R.string.cover_studio_spine_color_title),
            style = MaterialTheme.typography.titleSmall,
            color = InkCharcoal
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val isAutoSelected = selectedSpineColorArgb == null
            Surface(
                onClick = { onSelectSpineColor(null) },
                shape = RoundedCornerShape(999.dp),
                color = if (isAutoSelected) TerracottaPrimary.copy(alpha = 0.12f) else Color.White,
                border = BorderStroke(
                    width = if (isAutoSelected) 2.dp else 1.dp,
                    color = if (isAutoSelected) TerracottaPrimary else StudioTrayBorder
                ),
                modifier = Modifier.testTag("cover_studio_spine_auto")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(14.dp)
                            .clip(CircleShape)
                            .background(autoSpineColor)
                            .border(0.75.dp, Color.Black.copy(alpha = 0.18f), CircleShape)
                    )
                    Text(
                        text = stringResource(R.string.cover_studio_spine_color_auto),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (isAutoSelected) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (isAutoSelected) TerracottaPrimary else InkCharcoal
                    )
                }
            }

            CoverSpineColorCatalog.curatedSpineColorsArgb.forEachIndexed { index, argb ->
                val isSelected = selectedSpineColorArgb == argb
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(Color(argb))
                        .border(
                            width = if (isSelected) 2.5.dp else 1.dp,
                            color = if (isSelected) TerracottaPrimary else Color.Black.copy(alpha = 0.18f),
                            shape = CircleShape
                        )
                        .clickable { onSelectSpineColor(argb) }
                        .semantics { contentDescription = spineSwatchContentDesc }
                        .testTag("cover_studio_spine_color_$index")
                ) {
                    if (isSelected) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

