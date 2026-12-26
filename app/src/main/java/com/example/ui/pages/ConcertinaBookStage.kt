package com.example.ui.pages

import android.graphics.Bitmap
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.example.data.local.PageEntity
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.engine.ExportEngine
import com.example.engine.PaperRenderer
import com.example.ui.theme.InkMuted
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.absoluteValue
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 1:1 Chinese Concertina / Leporello (经折装) Connected 3D Accordion Book Engine.
 *
 * Physics model:
 * - Every spread `i` is split into TWO physically hinged half-leaves: LeftLeaf (0..50%) and RightLeaf (50%..100%).
 * - Inside spread `i`, LeftLeaf (+θ_i) and RightLeaf (-θ_i) meet at a recessed Central Valley Fold (V-crease),
 *   producing the exact subtle V-shaped top & bottom dip visible in every frame of the reference video.
 * - Between adjacent spreads `i` and `i + 1`, RightLeaf_i's outer right edge and LeftLeaf_{i+1}'s outer left edge
 *   are mathematically chained edge-to-edge via cumulative cosine projection (x_{k+1} = x_k + 2 * leafW * cos(θ_k)),
 *   forming a continuous W/M zigzag paper ribbon that NEVER detaches during drag or fling!
 * - `openProgress` (0f..1f) smoothly folds/unfolds the entire concertina deck in lockstep with the 550ms 3D cover flip.
 */
@Composable
fun ConcertinaBookStage(
    pages: List<PageEntity>,
    fanPos: Animatable<Float, AnimationVector1D>,
    openProgress: Float,
    parsePageContent: (String) -> PageContent,
    bitmapCache: MutableMap<String, Bitmap>,
    onOpenPage: (String) -> Unit,
    onCreateFirstPage: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val view = LocalView.current

    BoxWithConstraints(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        val density = LocalDensity.current
        val maxW = maxWidth
        val maxH = maxHeight
        val spreadAspect = 1.38f

        val isLandscapeOrWide = maxW >= 600.dp
        val maxCardWByWidth = if (isLandscapeOrWide) {
            (maxW * 0.56f).coerceIn(320.dp, 580.dp)
        } else {
            (maxW * 0.74f).coerceIn(256.dp, 370.dp)
        }
        val maxCardWByHeight = (maxH * 0.86f) * spreadAspect
        val spreadWidth = minOf(maxCardWByWidth, maxCardWByHeight)
        val spreadHeight = spreadWidth / spreadAspect
        val leafWidth = spreadWidth / 2f

        val leafWidthPx = with(density) { leafWidth.toPx() }
        val dragSensitivityPx = (leafWidthPx * 1.05f).coerceAtLeast(160f)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .testTag("pages_fan_stack")
                .pointerInput(pages.size, dragSensitivityPx, openProgress > 0.85f) {
                    if (pages.isEmpty() || openProgress < 0.85f) return@pointerInput
                    val velocityTracker = VelocityTracker()
                    detectHorizontalDragGestures(
                        onDragStart = {
                            velocityTracker.resetTracking()
                            scope.launch { fanPos.stop() }
                        },
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            velocityTracker.addPosition(change.uptimeMillis, change.position)
                            val maxIdx = (pages.size - 1).coerceAtLeast(0).toFloat()
                            val deltaPages = -dragAmount / dragSensitivityPx
                            val proposed = fanPos.value + deltaPages
                            val clamped = when {
                                proposed < 0f -> proposed.coerceAtLeast(-0.26f)
                                proposed > maxIdx -> proposed.coerceAtMost(maxIdx + 0.26f)
                                else -> proposed
                            }
                            scope.launch { fanPos.snapTo(clamped) }
                        },
                        onDragEnd = {
                            val vx = velocityTracker.calculateVelocity().x
                            val maxIdx = (pages.size - 1).coerceAtLeast(0)
                            val projected = when {
                                vx < -420f -> (fanPos.value + 0.52f).roundToInt()
                                vx > 420f -> (fanPos.value - 0.52f).roundToInt()
                                else -> fanPos.value.roundToInt()
                            }.coerceIn(0, maxIdx).toFloat()

                            scope.launch {
                                fanPos.animateTo(
                                    targetValue = projected,
                                    animationSpec = spring(
                                        dampingRatio = 0.82f,
                                        stiffness = Spring.StiffnessMediumLow
                                    )
                                )
                            }
                        },
                        onDragCancel = {
                            val maxIdx = (pages.size - 1).coerceAtLeast(0)
                            val snapTarget = fanPos.value.roundToInt().coerceIn(0, maxIdx).toFloat()
                            scope.launch {
                                fanPos.animateTo(
                                    targetValue = snapTarget,
                                    animationSpec = spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMediumLow)
                                )
                            }
                        }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            if (pages.isEmpty()) {
                Surface(
                    onClick = onCreateFirstPage,
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0xFFFAF6EE),
                    modifier = Modifier
                        .width(spreadWidth)
                        .height(spreadHeight)
                        .graphicsLayer {
                            alpha = openProgress
                            scaleX = lerp(0.82f, 1f, openProgress)
                            scaleY = lerp(0.82f, 1f, openProgress)
                        }
                ) {
                    Column(
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = "新建画页", tint = InkMuted, modifier = Modifier.size(34.dp))
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("点击新建第一页", color = InkMuted)
                    }
                }
            } else {
                val p = fanPos.value
                val n = pages.size
                val centerIdx = p.roundToInt().coerceIn(0, n - 1)
                val minVisible = (centerIdx - 6).coerceAtLeast(0)
                val maxVisible = (centerIdx + 6).coerceAtMost(n - 1)

                // Smooth opening curve: pleats stay tucked tightly as cover begins lifting, then accordion-fan out smoothly
                val unfold = ((openProgress - 0.12f) / 0.88f).coerceIn(0f, 1f)
                val smoothUnfold = unfold * unfold * (3f - 2f * unfold)

                // 1. Compute fold angle θ_i (degrees) and subtle outer scale for each visible spread
                val visibleRange = minVisible..maxVisible
                val thetaMap = HashMap<Int, Float>(16)
                val scaleMap = HashMap<Int, Float>(16)
                val projLeafWMap = HashMap<Int, Float>(16)

                // Rest angle on stacked pleats slightly tighter on narrow phones so all 6 rainbow edges fit cleanly
                val stackedAngle = if (isLandscapeOrWide) 82.0f else 84.5f
                val openValleyAngle = 7.2f // Signature subtle V-crease in the middle of the open spread!

                for (i in visibleRange) {
                    val absD = abs(i - p)
                    val targetTheta = when {
                        absD <= 1f -> {
                            // Smooth cubic S-curve transition from flat V-spread (7.2°) to folded pleat (82°+)
                            val s = absD * absD * (3f - 2f * absD)
                            lerp(openValleyAngle, stackedAngle, s)
                        }
                        else -> {
                            // Outer accordion pleats pack slightly tighter into a graceful fan
                            (stackedAngle + ((absD - 1f).coerceAtMost(5f) * 0.72f)).coerceAtMost(87.2f)
                        }
                    }

                    // During book-opening animation (openProgress < 1f), non-active pages fold tighter behind page 0
                    val effectiveTheta = if (i == centerIdx) {
                        lerp(18f, targetTheta, smoothUnfold)
                    } else {
                        lerp(88.8f, targetTheta, smoothUnfold)
                    }

                    // Keep active flipping neighbors (absD <= 1.0) at identical height (1.0f) so their shared
                    // mountain hinge edge matches pixel-perfectly; gently taper deeper stacked pleats (absD > 1.0)
                    val stackDepth = (absD - 0.95f).coerceAtLeast(0f)
                    val scale = 0.972f.pow(stackDepth.coerceAtMost(5.5f))

                    thetaMap[i] = effectiveTheta
                    scaleMap[i] = scale
                    val rad = effectiveTheta * (PI / 180.0)
                    // Subtract tiny 0.8px seam overlap so subpixel antialiasing never shows a crack between connected leaves
                    projLeafWMap[i] = (leafWidthPx * scale * cos(rad).toFloat() - 0.6f).coerceAtLeast(4f)
                }

                // 2. Cumulative horizontal chain projection — guarantees EVERY adjacent spread is glued edge-to-edge!
                val leftEdgeX = HashMap<Int, Float>(16)
                val spreadCenterX = HashMap<Int, Float>(16)
                var cursorX = 0f
                for (i in visibleRange) {
                    val pw = projLeafWMap[i] ?: leafWidthPx
                    leftEdgeX[i] = cursorX
                    spreadCenterX[i] = cursorX + pw
                    cursorX += pw * 2f
                }

                // 3. Anchor camera smoothly on continuous float position `p`
                val i0 = floor(p).toInt().coerceIn(minVisible, maxVisible)
                val i1 = (i0 + 1).coerceIn(minVisible, maxVisible)
                val frac = (p - i0).coerceIn(0f, 1f)
                val anchorX = lerp(
                    spreadCenterX[i0] ?: 0f,
                    spreadCenterX[i1] ?: 0f,
                    frac
                )

                // Overall gentle zoom-in as the book opens from bookshelf scale into full spread scale
                val stageScale = lerp(0.84f, 1.0f, smoothUnfold)

                // 4. Paint outermost concertina pleats first, active centered spread last on top
                val renderOrder = visibleRange.sortedByDescending { idx -> abs(idx - p) }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = stageScale
                            scaleY = stageScale
                        },
                    contentAlignment = Alignment.Center
                ) {
                    renderOrder.forEach { idx ->
                        val page = pages[idx]
                        val absD = (idx - p).absoluteValue
                        val theta = thetaMap[idx] ?: openValleyAngle
                        val scale = scaleMap[idx] ?: 1f
                        val projHalfW = projLeafWMap[idx] ?: leafWidthPx
                        val xStart = (leftEdgeX[idx] ?: 0f) - anchorX
                        val leftLeafCenterX = xStart + projHalfW * 0.5f
                        val rightLeafCenterX = xStart + projHalfW * 1.5f

                        val spreadAlpha = (1f - (absD - 5.2f).coerceAtLeast(0f) * 0.5f).coerceIn(0f, 1f)
                        val sinTheta = sin(theta * (PI / 180.0)).toFloat().coerceIn(0f, 1f)

                        // During cover opening, hide left half of spread 0 until the front cover swings past 90°
                        val leftHalfReveal = if (idx == centerIdx && openProgress < 0.99f) {
                            ((openProgress - 0.42f) / 0.22f).coerceIn(0f, 1f)
                        } else if (idx < centerIdx && openProgress < 0.99f) {
                            ((openProgress - 0.48f) / 0.35f).coerceIn(0f, 1f)
                        } else {
                            1f
                        }
                        val rightHalfReveal = if (idx == centerIdx && openProgress < 0.99f) {
                            ((openProgress - 0.05f) / 0.20f).coerceIn(0f, 1f)
                        } else if (idx > centerIdx && openProgress < 0.99f) {
                            ((openProgress - 0.16f) / 0.45f).coerceIn(0f, 1f)
                        } else {
                            1f
                        }

                        // Preload/observe spread bitmap once per spread and slice into Left & Right connected leaves
                        val (baseColor, bmp) = rememberSpreadBitmap(
                            page = page,
                            parsePageContent = parsePageContent,
                            highRes = absD < 1.5f,
                            bitmapCache = bitmapCache
                        )

                        val onLeafTap = {
                            if (absD < 0.35f) {
                                onOpenPage(page.id)
                            } else {
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                scope.launch {
                                    fanPos.animateTo(
                                        targetValue = idx.toFloat(),
                                        animationSpec = spring(
                                            dampingRatio = 0.82f,
                                            stiffness = Spring.StiffnessMediumLow
                                        )
                                    )
                                }
                            }
                        }

                        val leafCameraDist = 20f * density.density

                        // LEFT LEAF (L_i): rotationY = +theta -> right spine edge recedes (-Z), left mountain edge comes forward (+Z)
                        if (leftHalfReveal > 0.01f && spreadAlpha > 0.01f) {
                            val leftShape = RoundedCornerShape(
                                topStart = 14.dp,
                                bottomStart = 14.dp,
                                topEnd = 0.dp,
                                bottomEnd = 0.dp
                            )
                            Box(
                                modifier = Modifier
                                    .width(leafWidth)
                                    .height(spreadHeight)
                                    .graphicsLayer {
                                        this.translationX = leftLeafCenterX
                                        this.scaleX = scale
                                        this.scaleY = scale
                                        this.rotationY = theta
                                        this.transformOrigin = TransformOrigin.Center
                                        this.cameraDistance = leafCameraDist
                                        this.alpha = spreadAlpha * leftHalfReveal
                                    }
                                    .shadow(
                                        elevation = if (absD < 0.6f) 18.dp else 7.dp,
                                        shape = leftShape,
                                        ambientColor = Color(0x550A0D18),
                                        spotColor = Color(0x700A0D18)
                                    )
                                    .clip(leftShape)
                                    .background(baseColor)
                                    .clickable { onLeafTap() }
                                    .testTag("page_card_${page.id}")
                            ) {
                                HalfSpreadLeafContent(
                                    bitmap = bmp,
                                    isLeftHalf = true,
                                    sinFoldAngle = sinTheta,
                                    isFocused = absD < 0.5f,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }

                        // RIGHT LEAF (R_i): rotationY = -theta -> left spine edge recedes (-Z), right mountain edge comes forward (+Z)
                        if (rightHalfReveal > 0.01f && spreadAlpha > 0.01f) {
                            val rightShape = RoundedCornerShape(
                                topStart = 0.dp,
                                bottomStart = 0.dp,
                                topEnd = 14.dp,
                                bottomEnd = 14.dp
                            )
                            Box(
                                modifier = Modifier
                                    .width(leafWidth)
                                    .height(spreadHeight)
                                    .graphicsLayer {
                                        this.translationX = rightLeafCenterX
                                        this.scaleX = scale
                                        this.scaleY = scale
                                        this.rotationY = -theta
                                        this.transformOrigin = TransformOrigin.Center
                                        this.cameraDistance = leafCameraDist
                                        this.alpha = spreadAlpha * rightHalfReveal
                                    }
                                    .shadow(
                                        elevation = if (absD < 0.6f) 18.dp else 7.dp,
                                        shape = rightShape,
                                        ambientColor = Color(0x550A0D18),
                                        spotColor = Color(0x700A0D18)
                                    )
                                    .clip(rightShape)
                                    .background(baseColor)
                                    .clickable { onLeafTap() }
                            ) {
                                HalfSpreadLeafContent(
                                    bitmap = bmp,
                                    isLeftHalf = false,
                                    sinFoldAngle = sinTheta,
                                    isFocused = absD < 0.5f,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Renders either the left 50% or right 50% slice of a spread bitmap with real-time 3D Lambertian
 * valley/mountain fold lighting so the Chinese concertina pleats look physically sculpted.
 */
@Composable
private fun HalfSpreadLeafContent(
    bitmap: Bitmap?,
    isLeftHalf: Boolean,
    sinFoldAngle: Float,
    isFocused: Boolean,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height

        if (bitmap != null && !bitmap.isRecycled) {
            val imgBmp = bitmap.asImageBitmap()
            val halfSrcW = bitmap.width / 2
            val srcOffset = if (isLeftHalf) IntOffset(0, 0) else IntOffset(halfSrcW, 0)
            val srcW = if (isLeftHalf) halfSrcW else (bitmap.width - halfSrcW)
            drawImage(
                image = imgBmp,
                srcOffset = srcOffset,
                srcSize = IntSize(srcW.coerceAtLeast(1), bitmap.height),
                dstOffset = IntOffset.Zero,
                dstSize = IntSize(w.roundToInt().coerceAtLeast(1), h.roundToInt().coerceAtLeast(1))
            )
        }

        // Physical Lambertian 3D fold shading:
        // Left leaf faces slightly away from upper-right key light as it folds, right leaf catches soft highlight
        val baseShade = if (isLeftHalf) {
            0.03f + 0.34f * sinFoldAngle
        } else {
            0.01f + 0.22f * sinFoldAngle
        }
        if (baseShade > 0.015f) {
            drawRect(color = Color(0xFF101322).copy(alpha = baseShade.coerceAtMost(0.46f)))
        }

        // Central Valley Spine Crease Shadow (on right edge of LeftLeaf, left edge of RightLeaf)
        val creaseW = w * 0.14f
        if (isLeftHalf) {
            drawRect(
                brush = Brush.horizontalGradient(
                    0.0f to Color.Transparent,
                    0.65f to Color.Black.copy(alpha = 0.08f + 0.10f * sinFoldAngle),
                    1.0f to Color.Black.copy(alpha = 0.22f + 0.14f * sinFoldAngle),
                    startX = w - creaseW,
                    endX = w
                ),
                topLeft = Offset(w - creaseW, 0f),
                size = Size(creaseW, h)
            )
            // Subtle crisp highlight along the outer mountain fold ridge (left edge)
            drawLine(
                color = Color.White.copy(alpha = if (isFocused) 0.28f else 0.42f),
                start = Offset(1.0f, 0f),
                end = Offset(1.0f, h),
                strokeWidth = 1.6f
            )
        } else {
            drawRect(
                brush = Brush.horizontalGradient(
                    0.0f to Color.Black.copy(alpha = 0.19f + 0.12f * sinFoldAngle),
                    0.35f to Color.Black.copy(alpha = 0.06f + 0.08f * sinFoldAngle),
                    1.0f to Color.Transparent,
                    startX = 0f,
                    endX = creaseW
                ),
                topLeft = Offset(0f, 0f),
                size = Size(creaseW, h)
            )
            // Subtle crisp highlight along the outer mountain fold ridge (right edge)
            drawLine(
                color = Color.White.copy(alpha = if (isFocused) 0.28f else 0.42f),
                start = Offset(w - 1.0f, 0f),
                end = Offset(w - 1.0f, h),
                strokeWidth = 1.6f
            )
        }
    }
}

@Composable
internal fun rememberSpreadBitmap(
    page: PageEntity,
    parsePageContent: (String) -> PageContent,
    highRes: Boolean,
    bitmapCache: MutableMap<String, Bitmap>
): Pair<Color, Bitmap?> {
    val context = LocalContext.current
    val content = remember(page.id, page.updatedAt, page.contentJson) {
        parsePageContent(page.contentJson)
    }
    val tmpl = remember(page.paperTemplate) {
        PaperTemplate.entries.firstOrNull { it.name == page.paperTemplate } ?: PaperTemplate.PURE_WHITE
    }
    val baseColor = remember(content.pageBackgroundArgb, tmpl) {
        Color(PaperRenderer.getPaperBaseColor(tmpl, content.pageBackgroundArgb))
    }

    val cacheKey = "${page.id}_${page.updatedAt}_${page.paperTemplate}_${page.paperGrainEnabled}_${if (highRes) "hi" else "lo"}"
    var thumbBitmap by remember(cacheKey) { mutableStateOf(bitmapCache[cacheKey]) }

    LaunchedEffect(cacheKey) {
        val cached = bitmapCache[cacheKey]
        if (cached != null && !cached.isRecycled) {
            thumbBitmap = cached
            return@LaunchedEffect
        }
        val w = if (highRes) 760 else 440
        val h = if (highRes) 550 else 320
        val rendered = withContext(Dispatchers.Default) {
            ExportEngine.renderPageToBitmap(
                context = context,
                content = content,
                template = tmpl,
                grainEnabled = page.paperGrainEnabled,
                transparentBackground = false,
                width = w,
                height = h,
                isSpreadGutter = false // 3D Concertina engine draws live dynamic valley crease shadow!
            )
        }
        if (bitmapCache.size > 26) {
            val oldestKey = bitmapCache.keys.firstOrNull()
            if (oldestKey != null) bitmapCache.remove(oldestKey)
        }
        bitmapCache[cacheKey] = rendered
        thumbBitmap = rendered
    }

    return baseColor to thumbBitmap
}
