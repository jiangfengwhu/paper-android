package com.example.ui.space

import androidx.compose.ui.res.stringResource
import com.example.R

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.data.model.BuiltInCover
import com.example.data.model.CoverArtType
import com.example.data.model.CoverCatalog
import com.example.ui.theme.PlayfairDisplayFont
import com.example.ui.theme.PlusJakartaSansFont
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * 1:1 Video-Faithful Physical Notebook Cover Card.
 * Features the exact silhouette from the reference video:
 * - Wide bound cloth left spine strip (~10.5% width) with debossed hinge seam
 * - Generous rounded right corners (14dp) and delicate multi-page edge
 * - High-craft 1:1 rendered illustrations for all 5 showcase covers (2025 Apple, 2024 Meadow,
 *   2023 Diary, hello 2022 Tiger, 2021 Minimal) plus watercolor artwork, linen cloths, and custom photos
 * - Focused top-right translucent circular double-arrow badge when centered on the bookshelf
 */
@Composable
fun JournalCoverCard(
    title: String,
    coverType: String,
    coverValue: String,
    showFocusedBadge: Boolean = false,
    modifier: Modifier = Modifier
) {
    val builtIn = CoverCatalog.findById(coverValue)
    val isCustomPhoto = coverType == "CUSTOM_PHOTO" && File(coverValue).exists()
    val bookShape = RoundedCornerShape(
        topStart = 3.dp,
        bottomStart = 3.dp,
        topEnd = 14.dp,
        bottomEnd = 14.dp
    )

    Box(
        modifier = modifier
            .aspectRatio(0.73f)
            .shadow(
                elevation = if (showFocusedBadge) 28.dp else 14.dp,
                shape = bookShape,
                ambientColor = Color(0x5512131E),
                spotColor = Color(0x7810111B)
            )
    ) {
        // Subtle cream stacked paper block peeking along the far right & bottom edge
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = 2.dp, bottom = 1.dp)
                .clip(bookShape)
                .background(Color(0xFFEEECE6))
        )

        // Main hardbound cover panel
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(end = 3.dp, bottom = 1.dp)
                .clip(bookShape)
                .background(builtIn.primaryColor)
        ) {
            Row(modifier = Modifier.fillMaxSize()) {
                // Wide bound cloth left spine strip (1:1 match to reference video books)
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(0.105f)
                        .background(builtIn.spineColor)
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        // Soft cylindrical spine lighting gradient
                        drawRect(
                            brush = Brush.horizontalGradient(
                                0.0f to Color.Black.copy(alpha = 0.22f),
                                0.24f to Color.White.copy(alpha = 0.14f),
                                0.72f to Color.Transparent,
                                0.90f to Color.Black.copy(alpha = 0.16f),
                                1.0f to Color.Black.copy(alpha = 0.28f)
                            )
                        )
                    }
                }

                // Cover front panel artwork
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                ) {
                    when {
                        isCustomPhoto -> {
                            AsyncImage(
                                model = File(coverValue),
                                contentDescription = "自定义笔记本封面：$title",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        builtIn.type == CoverArtType.VIDEO_2025_APPLE -> Video2025AppleCover()
                        builtIn.type == CoverArtType.VIDEO_2024_MEADOW -> Video2024MeadowCover()
                        builtIn.type == CoverArtType.VIDEO_2023_DIARY -> Video2023DiaryCover()
                        builtIn.type == CoverArtType.VIDEO_2022_TIGER -> Video2022TigerCover()
                        builtIn.type == CoverArtType.VIDEO_2021_MINIMAL -> Video2021MinimalCover()
                        builtIn.type == CoverArtType.DRAWABLE && builtIn.drawableRes != null -> {
                            val previewPainter = if (LocalInspectionMode.current) {
                                painterResource(builtIn.drawableRes)
                            } else null
                            AsyncImage(
                                model = builtIn.drawableRes,
                                contentDescription = "${stringResource(R.string.cd_journal_cover)}：$title",
                                placeholder = previewPainter,
                                error = previewPainter,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        else -> ProceduralClothCover(builtIn)
                    }

                    // Crisp debossed hinge highlight right beside the cloth spine
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawLine(
                            color = Color.White.copy(alpha = 0.32f),
                            start = Offset(1.2f, 0f),
                            end = Offset(1.2f, size.height),
                            strokeWidth = 2.0f
                        )
                        // Delicate matte paper lighting sheen
                        drawRect(
                            brush = Brush.linearGradient(
                                0.0f to Color.White.copy(alpha = 0.08f),
                                0.40f to Color.Transparent,
                                1.0f to Color.Black.copy(alpha = 0.09f),
                                start = Offset(0f, 0f),
                                end = Offset(size.width, size.height)
                            )
                        )
                    }

                    // Focused notebook top-right translucent double-arrow circular badge (1:1 video detail)
                    if (showFocusedBadge) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = 10.dp, end = 10.dp)
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(Color(0x6E2A2B32)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SwapHoriz,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.92f),
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 1:1 Recreation of the featured "2025" Red Apple + Stem + Dachshund cover (video 00:02, 00:26–00:27).
 */
@Composable
private fun Video2025AppleCover() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFFF5F1E7))
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height

            // Large crimson red apple curving gently across the bottom 54% of the cover
            val applePath = Path().apply {
                moveTo(0f, h * 0.455f)
                cubicTo(
                    w * 0.22f, h * 0.44f,
                    w * 0.42f, h * 0.50f,
                    w * 0.52f, h * 0.515f
                )
                cubicTo(
                    w * 0.65f, h * 0.50f,
                    w * 0.84f, h * 0.455f,
                    w, h * 0.475f
                )
                lineTo(w, h)
                lineTo(0f, h)
                close()
            }
            drawPath(applePath, color = Color(0xFFC9252E))

            // Subtle warm gradient depth across the apple body
            drawPath(
                applePath,
                brush = Brush.verticalGradient(
                    0.45f to Color(0xFFD6323B).copy(alpha = 0.22f),
                    0.75f to Color.Transparent,
                    1.0f to Color(0xFF91131B).copy(alpha = 0.30f)
                )
            )

            // Tactile chalk/watercolor speckle highlights on the apple cheek (exact video texture)
            val speckles = listOf(
                0.08f to 0.58f, 0.14f to 0.63f, 0.18f to 0.54f, 0.24f to 0.67f,
                0.11f to 0.72f, 0.28f to 0.59f, 0.32f to 0.71f, 0.21f to 0.78f,
                0.38f to 0.64f, 0.16f to 0.82f, 0.45f to 0.68f, 0.58f to 0.61f
            )
            speckles.forEachIndexed { idx, (sx, sy) ->
                drawCircle(
                    color = Color(0xFFF7E5D5).copy(alpha = if (idx % 2 == 0) 0.28f else 0.18f),
                    radius = if (idx % 3 == 0) w * 0.008f else w * 0.005f,
                    center = Offset(w * sx, h * sy)
                )
            }

            // Slightly slanted dark-chocolate apple stem rising from the central dimple
            val stemPath = Path().apply {
                moveTo(w * 0.505f, h * 0.525f)
                quadraticTo(w * 0.485f, h * 0.42f, w * 0.44f, h * 0.34f)
                lineTo(w * 0.505f, h * 0.33f)
                quadraticTo(w * 0.535f, h * 0.42f, w * 0.545f, h * 0.522f)
                close()
            }
            drawPath(stemPath, color = Color(0xFF6B482E))

            // Tiny adorable dachshund/puppy walking along the right shoulder of the apple
            val dogX = w * 0.89f
            val dogY = h * 0.448f
            // Body
            drawOval(
                color = Color(0xFFC59674),
                topLeft = Offset(dogX - w * 0.075f, dogY - h * 0.014f),
                size = Size(w * 0.13f, h * 0.032f)
            )
            // Head
            drawCircle(
                color = Color(0xFFC59674),
                radius = w * 0.036f,
                center = Offset(dogX + w * 0.045f, dogY - h * 0.018f)
            )
            // Floppy dark ear & tiny eye
            drawOval(
                color = Color(0xFF7D5337),
                topLeft = Offset(dogX + w * 0.020f, dogY - h * 0.022f),
                size = Size(w * 0.024f, h * 0.024f)
            )
            drawCircle(
                color = Color(0xFF2B1C14),
                radius = w * 0.006f,
                center = Offset(dogX + w * 0.058f, dogY - h * 0.022f)
            )
            // Tiny legs & tail
            drawLine(
                color = Color(0xFF9C7052),
                start = Offset(dogX - w * 0.05f, dogY + h * 0.012f),
                end = Offset(dogX - w * 0.055f, dogY + h * 0.030f),
                strokeWidth = w * 0.015f,
                cap = StrokeCap.Round
            )
            drawLine(
                color = Color(0xFF9C7052),
                start = Offset(dogX + w * 0.02f, dogY + h * 0.012f),
                end = Offset(dogX + w * 0.025f, dogY + h * 0.030f),
                strokeWidth = w * 0.015f,
                cap = StrokeCap.Round
            )
            drawLine(
                color = Color(0xFF9C7052),
                start = Offset(dogX - w * 0.07f, dogY - h * 0.006f),
                end = Offset(dogX - w * 0.10f, dogY - h * 0.024f),
                strokeWidth = w * 0.012f,
                cap = StrokeCap.Round
            )
        }

        // Bold crisp crimson "2025" typography centered above the apple
        Text(
            text = "2025",
            fontFamily = PlusJakartaSansFont,
            fontWeight = FontWeight.ExtraBold,
            fontSize = 36.sp,
            letterSpacing = 1.sp,
            color = Color(0xFFC9252E),
            textAlign = TextAlign.Center,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 34.dp)
        )
    }
}

/**
 * 1:1 Recreation of the "2024" Cottage + Golden Lion meadow cover (video 00:01, 00:02, 00:26).
 */
@Composable
private fun Video2024MeadowCover() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFFF6F2E6))
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height

            // Soft green tree bush behind cottage
            drawCircle(
                color = Color(0xFF83B189).copy(alpha = 0.72f),
                radius = w * 0.11f,
                center = Offset(w * 0.30f, h * 0.27f)
            )
            drawCircle(
                color = Color(0xFF6B9C73).copy(alpha = 0.78f),
                radius = w * 0.095f,
                center = Offset(w * 0.67f, h * 0.29f)
            )

            // Cottage wall
            val wallLeft = w * 0.34f
            val wallTop = h * 0.28f
            val wallW = w * 0.34f
            val wallH = h * 0.125f
            drawRect(
                color = Color(0xFFE7DFCB),
                topLeft = Offset(wallLeft, wallTop),
                size = Size(wallW, wallH)
            )
            // Forest green pitched roof
            val roof = Path().apply {
                moveTo(wallLeft - w * 0.04f, wallTop + h * 0.01f)
                lineTo(wallLeft + wallW * 0.32f, wallTop - h * 0.075f)
                lineTo(wallLeft + wallW + w * 0.03f, wallTop - h * 0.035f)
                lineTo(wallLeft + wallW + w * 0.04f, wallTop + h * 0.01f)
                close()
            }
            drawPath(roof, color = Color(0xFF3E6C54))
            // Cottage windows & door
            drawRect(
                color = Color(0xFF325945),
                topLeft = Offset(wallLeft + wallW * 0.18f, wallTop + wallH * 0.40f),
                size = Size(wallW * 0.18f, wallH * 0.60f)
            )
            drawRect(
                color = Color(0xFF5D8971),
                topLeft = Offset(wallLeft + wallW * 0.56f, wallTop + wallH * 0.30f),
                size = Size(wallW * 0.24f, wallH * 0.36f)
            )

            // Soft meadow pastel hill under lion
            drawOval(
                color = Color(0xFFDCE6CA).copy(alpha = 0.78f),
                topLeft = Offset(w * 0.10f, h * 0.78f),
                size = Size(w * 0.80f, h * 0.12f)
            )

            // Cute golden-orange sun-maned lion resting at bottom center-right
            val lionX = w * 0.56f
            val lionY = h * 0.68f
            // Body
            drawOval(
                color = Color(0xFFF3CA73),
                topLeft = Offset(lionX - w * 0.24f, lionY + h * 0.03f),
                size = Size(w * 0.44f, h * 0.145f)
            )
            // Scalloped sunlit mane
            val maneR = w * 0.14f
            for (i in 0 until 12) {
                val a = (i / 12.0) * 2.0 * PI
                drawCircle(
                    color = Color(0xFFEA9E42),
                    radius = w * 0.048f,
                    center = Offset(
                        lionX + (cos(a) * maneR).toFloat(),
                        lionY + (sin(a) * maneR).toFloat()
                    )
                )
            }
            // Lion face
            drawCircle(
                color = Color(0xFFF8D88A),
                radius = w * 0.105f,
                center = Offset(lionX, lionY)
            )
            // Eyes & smile
            drawCircle(Color(0xFF3C2D23), radius = w * 0.011f, center = Offset(lionX - w * 0.038f, lionY - h * 0.008f))
            drawCircle(Color(0xFF3C2D23), radius = w * 0.011f, center = Offset(lionX + w * 0.038f, lionY - h * 0.008f))
            drawCircle(Color(0xFFC56B3A), radius = w * 0.015f, center = Offset(lionX, lionY + h * 0.012f))

            // Pink butterfly on the bottom-left
            drawOval(
                color = Color(0xFFEBA098),
                topLeft = Offset(w * 0.16f, h * 0.64f),
                size = Size(w * 0.065f, h * 0.032f)
            )
            drawOval(
                color = Color(0xFFF2BCB5),
                topLeft = Offset(w * 0.21f, h * 0.65f),
                size = Size(w * 0.055f, h * 0.032f)
            )

            // Tiny blue watering can on right
            drawRoundRect(
                color = Color(0xFF6B9FC8),
                topLeft = Offset(w * 0.78f, h * 0.48f),
                size = Size(w * 0.11f, h * 0.065f),
                cornerRadius = CornerRadius(6f, 6f)
            )
        }

        // Bold dark charcoal "2024" centered between cottage and lion
        Text(
            text = "2024",
            fontFamily = PlayfairDisplayFont,
            fontWeight = FontWeight.Bold,
            fontSize = 30.sp,
            letterSpacing = 3.sp,
            color = Color(0xFF262A28),
            modifier = Modifier
                .align(Alignment.Center)
                .padding(bottom = 14.dp)
        )
    }
}

/**
 * 1:1 Recreation of the sage-linen "2023 Diary" cover (video 00:00, 00:01).
 */
@Composable
private fun Video2023DiaryCover() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.linearGradient(
                    colors = listOf(Color(0xFFB7C4BD), Color(0xFFA9B8B0))
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        // Subtle woven linen canvas texture
        Canvas(modifier = Modifier.fillMaxSize()) {
            var y = 0f
            while (y < size.height) {
                drawLine(
                    color = Color.White.copy(alpha = 0.055f),
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = 1f
                )
                y += 7f
            }
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = "2023",
                fontFamily = PlayfairDisplayFont,
                fontWeight = FontWeight.SemiBold,
                fontSize = 34.sp,
                letterSpacing = 2.sp,
                color = Color(0xFF6B8E76)
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "Diary",
                fontFamily = PlayfairDisplayFont,
                fontWeight = FontWeight.Medium,
                fontSize = 21.sp,
                letterSpacing = 1.sp,
                color = Color(0xFFE7EDE9)
            )
        }
    }
}

/**
 * 1:1 Recreation of the dark matte charcoal "hello 2022" white tiger cover (video 00:00, 00:01).
 */
@Composable
private fun Video2022TigerCover() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF3E3834), Color(0xFF312C28))
                )
            )
    ) {
        // Serif "hello / 2022" centered at top
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 24.dp)
        ) {
            Text(
                text = "hello",
                fontFamily = PlayfairDisplayFont,
                fontWeight = FontWeight.Medium,
                fontSize = 28.sp,
                color = Color(0xFFF4F1EB)
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "2022",
                fontFamily = PlayfairDisplayFont,
                fontWeight = FontWeight.SemiBold,
                fontSize = 26.sp,
                letterSpacing = 1.5.sp,
                color = Color(0xFFF4F1EB)
            )
        }

        // Cute white cartoon tiger clinging sideways from bottom-left (1:1 video illustration)
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height

            // Warm brown log/branch across middle-bottom
            drawLine(
                color = Color(0xFF8C5A34),
                start = Offset(0f, h * 0.72f),
                end = Offset(w, h * 0.72f),
                strokeWidth = h * 0.025f
            )

            // White chubby tiger body + legs
            drawRoundRect(
                color = Color(0xFFF7F5F0),
                topLeft = Offset(w * 0.04f, h * 0.56f),
                size = Size(w * 0.66f, h * 0.25f),
                cornerRadius = CornerRadius(w * 0.14f, w * 0.14f)
            )
            // Tiger head on right side
            drawCircle(
                color = Color(0xFFF7F5F0),
                radius = w * 0.19f,
                center = Offset(w * 0.62f, h * 0.69f)
            )
            // Cute round ears
            drawCircle(Color(0xFFF7F5F0), radius = w * 0.055f, center = Offset(w * 0.54f, h * 0.52f))
            drawCircle(Color(0xFFF7F5F0), radius = w * 0.055f, center = Offset(w * 0.74f, h * 0.55f))

            // Bold charcoal tiger stripes & face outline
            val stripePaintColor = Color(0xFF282421)
            val sw = w * 0.024f
            // Body stripes
            listOf(0.18f, 0.28f, 0.38f).forEach { sx ->
                drawLine(
                    color = stripePaintColor,
                    start = Offset(w * sx, h * 0.56f),
                    end = Offset(w * sx, h * 0.64f),
                    strokeWidth = sw,
                    cap = StrokeCap.Round
                )
            }
            // Forehead "王" / tiger stripes
            drawLine(stripePaintColor, Offset(w * 0.58f, h * 0.54f), Offset(w * 0.58f, h * 0.60f), strokeWidth = sw * 0.85f, cap = StrokeCap.Round)
            drawLine(stripePaintColor, Offset(w * 0.64f, h * 0.54f), Offset(w * 0.64f, h * 0.60f), strokeWidth = sw * 0.85f, cap = StrokeCap.Round)
            // Eyes & smile
            drawCircle(stripePaintColor, radius = w * 0.017f, center = Offset(w * 0.56f, h * 0.68f))
            drawCircle(stripePaintColor, radius = w * 0.017f, center = Offset(w * 0.69f, h * 0.69f))
            // Soft pink cheeks
            drawCircle(Color(0xFFE7A2A0).copy(alpha = 0.65f), radius = w * 0.026f, center = Offset(w * 0.52f, h * 0.72f))
            drawCircle(Color(0xFFE7A2A0).copy(alpha = 0.65f), radius = w * 0.026f, center = Offset(w * 0.73f, h * 0.73f))
            // Smiling mouth arc
            drawArc(
                color = stripePaintColor,
                startAngle = 15f,
                sweepAngle = 150f,
                useCenter = false,
                topLeft = Offset(w * 0.58f, h * 0.69f),
                size = Size(w * 0.09f, h * 0.045f),
                style = Stroke(width = sw * 0.7f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
            // Striped tail curling down at bottom-left
            drawArc(
                color = Color(0xFFF7F5F0),
                startAngle = 90f,
                sweepAngle = 160f,
                useCenter = false,
                topLeft = Offset(w * 0.03f, h * 0.76f),
                size = Size(w * 0.24f, h * 0.16f),
                style = Stroke(width = w * 0.075f, cap = StrokeCap.Round)
            )
        }
    }
}

/**
 * 1:1 Recreation of the clean white minimalist "2021" editorial notebook (video 00:00).
 */
@Composable
private fun Video2021MinimalCover() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFFF8F7F3))
            .padding(horizontal = 16.dp, vertical = 22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = "2021",
                fontFamily = PlusJakartaSansFont,
                fontWeight = FontWeight.Bold,
                fontSize = 30.sp,
                letterSpacing = 3.sp,
                color = Color(0xFFB3BAA7)
            )
            Spacer(modifier = Modifier.height(8.dp))
            // Horizontal pill divider with 3 circles (1:1 detail from video 00:00)
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.78f)
                    .height(14.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(Color(0xFFBAC0AF)),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    repeat(3) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(Color.White)
                        )
                    }
                }
            }
        }

        Column(
            horizontalAlignment = Alignment.Start,
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth(0.74f)
                .padding(bottom = 14.dp)
        ) {
            listOf("Practical", "Serious", "Optimistic", "Firm").forEach { word ->
                Text(
                    text = word,
                    fontFamily = PlusJakartaSansFont,
                    fontWeight = FontWeight.Medium,
                    fontSize = 11.sp,
                    color = Color(0xFF9EA593)
                )
            }
        }
    }
}

@Composable
private fun ProceduralClothCover(builtIn: BuiltInCover) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        drawRect(
            Brush.linearGradient(
                colors = listOf(builtIn.primaryColor, builtIn.secondaryColor),
                start = Offset(0f, 0f),
                end = Offset(size.width, size.height)
            )
        )
        drawClothPattern(builtIn)
    }
}

private fun DrawScope.drawClothPattern(builtIn: BuiltInCover) {
    when (builtIn.type) {
        CoverArtType.LINEN_STRIPE -> {
            var y = 0f
            while (y < size.height) {
                drawLine(
                    color = Color.White.copy(alpha = 0.055f),
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = 1f
                )
                y += 9f
            }
        }
        CoverArtType.ARCH_MINIMAL -> {
            drawArc(
                color = builtIn.accentColor.copy(alpha = 0.28f),
                startAngle = 180f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = Offset(size.width * 0.22f, size.height * 0.44f),
                size = Size(size.width * 0.56f, size.width * 0.56f),
                style = Stroke(width = 3f)
            )
            drawCircle(
                color = builtIn.accentColor.copy(alpha = 0.34f),
                radius = size.width * 0.08f,
                center = Offset(size.width * 0.5f, size.height * 0.35f)
            )
        }
        CoverArtType.BOTANICAL_MINIMAL -> {
            drawCircle(
                color = builtIn.accentColor.copy(alpha = 0.14f),
                radius = size.width * 0.36f,
                center = Offset(size.width * 0.80f, size.height * 0.78f)
            )
            drawCircle(
                color = builtIn.accentColor.copy(alpha = 0.09f),
                radius = size.width * 0.22f,
                center = Offset(size.width * 0.28f, size.height * 0.22f)
            )
        }
        else -> Unit
    }
}
