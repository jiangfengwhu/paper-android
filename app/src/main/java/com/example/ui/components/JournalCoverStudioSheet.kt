package com.example.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.LruCache
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.local.JournalEntity
import com.example.data.local.PageEntity
import com.example.data.model.CoverCatalog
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
                width = 256,
                height = 350
            )
        }
    }
) {
    val context = LocalContext.current
    var title by remember(initialTitle) { mutableStateOf(initialTitle) }
    var coverType by remember(initialCoverType) { mutableStateOf(initialCoverType) }
    var coverValue by remember(initialCoverValue) { mutableStateOf(initialCoverValue) }
    var template by remember(initialTemplate) { mutableStateOf(initialTemplate) }
    var renderingPageCoverId by remember { mutableStateOf<String?>(null) }
    var selectionRequestId by remember { mutableStateOf(0L) }
    var resolvedSpineColor by remember {
        mutableStateOf(Color(CoverBitmapFactory.FALLBACK_CUSTOM_SPINE_COLOR))
    }
    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var lastRenderedCoverKey by remember { mutableStateOf<Pair<String, String>?>(null) }

    LaunchedEffect(coverType, coverValue) {
        val spineArgb = withContext(Dispatchers.IO) {
            CoverBitmapFactory.resolveSpineColorForCover(coverType, coverValue)
        }
        resolvedSpineColor = Color(spineArgb)
    }

    // Render WYSIWYG 3D-consistent cover preview bitmap asynchronously with title-input debounce.
    // Do NOT synchronously recycle bitmaps already bound to Compose state (previewBitmap):
    // RenderThread draws ImageBitmap asynchronously, and Android 8+ NativeAllocationRegistry
    // safely reclaims pixel memory via GC once RenderThread releases its reference.
    LaunchedEffect(coverType, coverValue, title) {
        val currentCoverKey = coverType to coverValue
        if (lastRenderedCoverKey == currentCoverKey && previewBitmap != null) {
            delay(120L)
        }
        val previewJournal = JournalEntity(
            id = "cover_studio_preview",
            title = title.ifBlank { context.getString(R.string.common_untitled_journal) },
            coverType = coverType,
            coverValue = coverValue,
            defaultTemplate = template.name,
            sortOrder = 0,
            createdAt = 0L,
            updatedAt = 0L
        )
        val rendered = coverPreviewRenderer(context, previewJournal)
        if (isActive) {
            lastRenderedCoverKey = currentCoverKey
            previewBitmap = rendered
        } else if (!rendered.isRecycled) {
            rendered.recycle()
        }
    }

    val coverPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            val requestId = ++selectionRequestId
            onImportCustomCover(uri) { savedPath ->
                if (requestId == selectionRequestId && savedPath.isNotBlank()) {
                    coverType = "CUSTOM_PHOTO"
                    coverValue = savedPath
                }
            }
        }
    }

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

            // Live 2D Cover Preview Card (synced with 3D cover + coordinated cloth spine)
            val isCustomCover = coverType == "CUSTOM_PHOTO"
            val builtInCover = remember(coverValue) { CoverCatalog.findById(coverValue) }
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
                Surface(
                    shape = RoundedCornerShape(
                        topStart = 4.dp,
                        bottomStart = 4.dp,
                        topEnd = 12.dp,
                        bottomEnd = 12.dp
                    ),
                    shadowElevation = 8.dp,
                    border = BorderStroke(1.dp, StudioTrayBorder),
                    modifier = Modifier
                        .width(104.dp)
                        .height(142.dp)
                        .testTag("cover_studio_preview_card")
                ) {
                    val activePreviewBmp = previewBitmap
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                if (isCustomCover) Color(0xFF3E3B39) else builtInCover.primaryColor
                            )
                    ) {
                        if (activePreviewBmp != null && !activePreviewBmp.isRecycled) {
                            Image(
                                bitmap = activePreviewBmp.asImageBitmap(),
                                contentDescription = if (isCustomCover) {
                                    stringResource(R.string.cd_cover_custom_preview)
                                } else {
                                    builtInCover.title
                                },
                                contentScale = ContentScale.Crop,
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
                                        .background(resolvedSpineColor)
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
                        onClick = { template = tmpl },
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
                TextButton(
                    onClick = {
                        coverPicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    modifier = Modifier.testTag("cover_studio_pick_album_button")
                ) {
                    Icon(Icons.Outlined.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.cover_studio_custom_from_album))
                }
            }

            LazyVerticalGrid(
                columns = GridCells.Fixed(4),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(210.dp)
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
                                            coverType = "CUSTOM_PHOTO"
                                            coverValue = savedPath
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
                    onConfirm(
                        title.ifBlank { context.getString(R.string.common_untitled_journal) },
                        coverType,
                        coverValue,
                        template
                    )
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
