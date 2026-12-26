package com.example.ui.canvas

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.example.data.model.PaletteCatalog
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

private val MixerDarkSurface = Color(0xFF232328)
private val MixerDarkBorder = Color(0xFF3E3E46)
private val MixerAccentBlue = Color(0xFF2F80ED)

/**
 * Paper's signature Physical Color Mixing Bowl (物理调色碗):
 * Pick two base pigments and swirl your finger in circles inside the tactile mixing wheel
 * to blend custom organic intermediate pigments in real time!
 */
@Composable
fun ColorMixerDialog(
    initialColorArgb: Long,
    onDismiss: () -> Unit,
    onApplyColor: (Long) -> Unit,
    onSaveFavorite: (Long) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    var targetColorA by remember { mutableStateOf(Color(initialColorArgb)) }
    var targetColorB by remember { mutableStateOf(Color(0xFFE6A74FL)) }
    val colorA by animateColorAsState(
        targetValue = targetColorA,
        animationSpec = tween(durationMillis = 220),
        label = "mixerColorA"
    )
    val colorB by animateColorAsState(
        targetValue = targetColorB,
        animationSpec = tween(durationMillis = 220),
        label = "mixerColorB"
    )
    var activeSlot by remember { mutableIntStateOf(1) } // 0 = A, 1 = B
    var mixRatio by remember { mutableFloatStateOf(0.5f) } // 0 = pure A, 1 = pure B
    var swirlAngleDeg by remember { mutableFloatStateOf(0f) }

    var appeared by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { appeared = true }
    val dialogScale by animateFloatAsState(
        targetValue = if (appeared) 1f else 0.93f,
        animationSpec = spring(dampingRatio = 0.76f, stiffness = Spring.StiffnessMediumLow),
        label = "mixerDialogScale"
    )
    val dialogAlpha by animateFloatAsState(
        targetValue = if (appeared) 1f else 0f,
        animationSpec = tween(durationMillis = 180),
        label = "mixerDialogAlpha"
    )

    val mixedColor = remember(colorA, colorB, mixRatio) {
        // Subtractive-inspired artistic pigment blend (slightly richer midtone than raw linear RGB)
        val linear = lerp(colorA, colorB, mixRatio)
        val midWeight = 1f - abs(mixRatio - 0.5f) * 2f
        Color(
            red = (linear.red * (1f - 0.06f * midWeight)).coerceIn(0f, 1f),
            green = (linear.green * (1f - 0.04f * midWeight)).coerceIn(0f, 1f),
            blue = (linear.blue * (1f - 0.05f * midWeight)).coerceIn(0f, 1f),
            alpha = 1f
        )
    }

    val mixedArgb = (mixedColor.toArgb().toLong() and 0xFFFFFFFFL)
    val hexLabel = String.format("#%06X", (mixedArgb and 0xFFFFFFL))
    val mixedLuma = 0.299f * mixedColor.red + 0.587f * mixedColor.green + 0.114f * mixedColor.blue
    val applyTextColor = if (mixedLuma > 0.60f) Color(0xFF1A1A1E) else Color.White

    val baseChoices = remember {
        PaletteCatalog.curatedGroups.flatMap { it.colors }.distinct()
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MixerDarkSurface,
            border = BorderStroke(1.dp, MixerDarkBorder),
            shadowElevation = 24.dp,
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    scaleX = dialogScale
                    scaleY = dialogScale
                    alpha = dialogAlpha
                }
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            text = "物理调色碗",
                            style = MaterialTheme.typography.headlineMedium,
                            color = Color.White
                        )
                        Text(
                            text = "手指在圆盘内打圈揉搓，融合专属过渡色",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.62f)
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "关闭",
                            tint = Color.White.copy(alpha = 0.78f)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Two pigment wells selector (Pigment A + Pigment B)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    PigmentSlotChip(
                        label = "底色 A",
                        color = colorA,
                        selected = activeSlot == 0,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            activeSlot = 0
                        }
                    )
                    Text("+", style = MaterialTheme.typography.titleLarge, color = Color.White.copy(alpha = 0.45f))
                    PigmentSlotChip(
                        label = "混入色 B",
                        color = colorB,
                        selected = activeSlot == 1,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            activeSlot = 1
                        }
                    )
                }

                Spacer(modifier = Modifier.height(18.dp))

                // Tactile Studio Mixing Wheel with radial rim ticks & circular finger swirl gesture
                Box(
                    modifier = Modifier
                        .size(226.dp)
                        .shadow(16.dp, CircleShape, ambientColor = Color(0x88000000))
                        .clip(CircleShape)
                        .background(
                            Brush.radialGradient(
                                colors = listOf(Color(0xFF33333A), Color(0xFF1A1A1E))
                            )
                        )
                        .border(1.2.dp, Color.White.copy(alpha = 0.14f), CircleShape)
                        .testTag("color_mixer_bowl")
                        .pointerInput(Unit) {
                            var prevAngle: Float? = null
                            var tickAccum = 0f
                            detectDragGestures(
                                onDragEnd = { prevAngle = null },
                                onDragCancel = { prevAngle = null }
                            ) { change, _ ->
                                val cx = size.width * 0.5f
                                val cy = size.height * 0.5f
                                val angle = atan2(
                                    (change.position.y - cy).toDouble(),
                                    (change.position.x - cx).toDouble()
                                ).toFloat()
                                val last = prevAngle
                                if (last != null) {
                                    var delta = angle - last
                                    if (delta > PI) delta -= (2.0 * PI).toFloat()
                                    if (delta < -PI) delta += (2.0 * PI).toFloat()
                                    swirlAngleDeg += Math.toDegrees(delta.toDouble()).toFloat()
                                    // Swirl clockwise blends toward B, counter-clockwise toward A
                                    mixRatio = (mixRatio + delta * 0.14f).coerceIn(0f, 1f)
                                    tickAccum += abs(delta)
                                    if (tickAccum > 0.55f) {
                                        tickAccum = 0f
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                }
                                prevAngle = angle
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    // Outer radial studio wheel ticks & live mixRatio indicator dot
                    Canvas(modifier = Modifier.size(222.dp)) {
                        val r = size.minDimension * 0.5f
                        val center = Offset(size.width * 0.5f, size.height * 0.5f)
                        for (i in 0 until 24) {
                            val a = (i / 24.0) * 2.0 * PI
                            val isMajor = i % 6 == 0
                            val inner = r - if (isMajor) 10f else 6f
                            val outer = r - 2.5f
                            drawLine(
                                color = Color.White.copy(alpha = if (isMajor) 0.40f else 0.16f),
                                start = Offset(center.x + (cos(a) * inner).toFloat(), center.y + (sin(a) * inner).toFloat()),
                                end = Offset(center.x + (cos(a) * outer).toFloat(), center.y + (sin(a) * outer).toFloat()),
                                strokeWidth = if (isMajor) 1.8f else 1.1f,
                                cap = StrokeCap.Round
                            )
                        }
                        val indicatorRad = Math.toRadians((mixRatio * 360f - 90f).toDouble())
                        val dotR = r - 6f
                        drawCircle(
                            color = Color.White,
                            radius = 3.8f,
                            center = Offset(
                                center.x + (cos(indicatorRad) * dotR).toFloat(),
                                center.y + (sin(indicatorRad) * dotR).toFloat()
                            )
                        )
                    }

                    // Inner beveled porcelain mixing basin
                    Box(
                        modifier = Modifier
                            .size(196.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFF6F1E9))
                            .border(
                                width = 3.dp,
                                brush = Brush.linearGradient(
                                    colors = listOf(Color.White.copy(alpha = 0.85f), Color(0xFF9EA0AA))
                                ),
                                shape = CircleShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        val agslShader = remember {
                            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                                android.graphics.RuntimeShader(AGSL_PIGMENT_SWIRL_SHADER)
                            } else null
                        }
                        Canvas(modifier = Modifier.size(190.dp)) {
                            val r = size.minDimension * 0.5f
                            val center = Offset(size.width * 0.5f, size.height * 0.5f)

                            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU && agslShader != null) {
                                agslShader.setFloatUniform("uResolution", size.width, size.height)
                                agslShader.setFloatUniform("uColorA", colorA.red, colorA.green, colorA.blue)
                                agslShader.setFloatUniform("uColorB", colorB.red, colorB.green, colorB.blue)
                                agslShader.setFloatUniform("uMixed", mixedColor.red, mixedColor.green, mixedColor.blue)
                                agslShader.setFloatUniform("uSwirlRad", Math.toRadians(swirlAngleDeg.toDouble()).toFloat())
                                agslShader.setFloatUniform("uMixRatio", mixRatio)
                                drawCircle(
                                    brush = androidx.compose.ui.graphics.ShaderBrush(agslShader),
                                    radius = r,
                                    center = center
                                )
                            } else {
                                // Porcelain inner bowl gradient shadow
                                drawCircle(
                                    brush = Brush.radialGradient(
                                        colors = listOf(Color(0xFFFAF7F0), Color(0xFFE7DFD3)),
                                        center = center,
                                        radius = r
                                    ),
                                    radius = r,
                                    center = center
                                )

                                // Swirling paint ribbons representing Color A and Color B merging into mixedColor
                                val rad = Math.toRadians(swirlAngleDeg.toDouble())
                                val offsetA = Offset(
                                    center.x + (cos(rad) * r * 0.24f).toFloat(),
                                    center.y + (sin(rad) * r * 0.24f).toFloat()
                                )
                                val offsetB = Offset(
                                    center.x - (cos(rad) * r * 0.24f).toFloat(),
                                    center.y - (sin(rad) * r * 0.24f).toFloat()
                                )

                                drawCircle(
                                    brush = Brush.radialGradient(
                                        colors = listOf(colorA.copy(alpha = 0.85f), colorA.copy(alpha = 0.0f)),
                                        center = offsetA,
                                        radius = r * 0.68f
                                    ),
                                    radius = r * 0.68f,
                                    center = offsetA
                                )
                                drawCircle(
                                    brush = Brush.radialGradient(
                                        colors = listOf(colorB.copy(alpha = 0.85f), colorB.copy(alpha = 0.0f)),
                                        center = offsetB,
                                        radius = r * 0.68f
                                    ),
                                    radius = r * 0.68f,
                                    center = offsetB
                                )

                                // Core blended pigment pool
                                drawCircle(
                                    color = mixedColor,
                                    radius = r * 0.56f,
                                    center = center
                                )
                            }

                            // Subtle swirling glossy highlight arc
                            drawArc(
                                color = Color.White.copy(alpha = 0.44f),
                                startAngle = swirlAngleDeg - 40f,
                                sweepAngle = 85f,
                                useCenter = false,
                                topLeft = Offset(center.x - r * 0.44f, center.y - r * 0.44f),
                                size = androidx.compose.ui.geometry.Size(r * 0.88f, r * 0.88f),
                                style = Stroke(width = 6.5f, cap = StrokeCap.Round)
                            )
                        }

                        // Compact hex & mix readout pill tucked cleanly at the lower edge of the basin
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color(0xCC1B1B20),
                            border = BorderStroke(0.6.dp, Color.White.copy(alpha = 0.20f)),
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 14.dp)
                        ) {
                            Text(
                                text = "$hexLabel · ${(mixRatio * 100).toInt()}%",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Quick base pigment picker strip for active slot
                val activeSlotArgb = if (activeSlot == 0) {
                    targetColorA.toArgb().toLong() and 0xFFFFFFFFL
                } else {
                    targetColorB.toArgb().toLong() and 0xFFFFFFFFL
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    baseChoices.forEach { argb ->
                        val c = Color(argb)
                        val isSlotColor = argb == activeSlotArgb
                        Box(
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .size(32.dp)
                                .clip(CircleShape)
                                .then(
                                    if (isSlotColor) {
                                        Modifier
                                            .border(2.dp, Color.White, CircleShape)
                                            .padding(3.dp)
                                    } else {
                                        Modifier.padding(1.5.dp)
                                    }
                                )
                                .clip(CircleShape)
                                .background(c)
                                .border(0.9.dp, Color.White.copy(alpha = 0.22f), CircleShape)
                                .clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    if (activeSlot == 0) targetColorA = c else targetColorB = c
                                }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSaveFavorite(mixedArgb)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("mixer_save_favorite_button"),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)
                    ) {
                        Icon(Icons.Rounded.BookmarkAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("收藏色卡")
                    }
                    Button(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onApplyColor(mixedArgb)
                            onDismiss()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("mixer_apply_button"),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = mixedColor,
                            contentColor = applyTextColor
                        )
                    ) {
                        Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("画笔取色", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun PigmentSlotChip(
    label: String,
    color: Color,
    selected: Boolean,
    onClick: () -> Unit
) {
    val chipScale by animateFloatAsState(
        targetValue = if (selected) 1.04f else 1.0f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
        label = "pigmentChipScale"
    )
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = if (selected) Color(0xFF34343D) else Color(0xFF2B2B31),
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) MixerAccentBlue else Color.White.copy(alpha = 0.14f)
        ),
        modifier = Modifier.graphicsLayer {
            scaleX = chipScale
            scaleY = chipScale
        }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(color)
                    .border(1.2.dp, Color.White.copy(alpha = 0.85f), CircleShape)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) Color.White else Color.White.copy(alpha = 0.72f)
            )
        }
    }
}

private const val AGSL_PIGMENT_SWIRL_SHADER = """
    uniform float2 uResolution;
    uniform float3 uColorA;
    uniform float3 uColorB;
    uniform float3 uMixed;
    uniform float uSwirlRad;
    uniform float uMixRatio;

    half4 main(float2 fragCoord) {
        float2 uv = (fragCoord - 0.5 * uResolution) / (0.5 * min(uResolution.x, uResolution.y));
        float dist = length(uv);

        // Porcelain rim base
        float3 porcelain = mix(float3(0.98, 0.968, 0.94), float3(0.905, 0.875, 0.825), clamp(dist, 0.0, 1.0));

        // Spiral fluid vortex distortion driven by user finger swirl angle
        float twist = uSwirlRad + (1.0 - clamp(dist, 0.0, 1.0)) * 3.8;
        float c = cos(twist);
        float s = sin(twist);
        float2 rot = float2(uv.x * c - uv.y * s, uv.x * s + uv.y * c);

        float ribbon = 0.5 + 0.5 * sin(rot.x * 4.5 + sin(rot.y * 3.5) * 1.4);
        float3 swirled = mix(uColorA, uColorB, clamp(mix(ribbon, uMixRatio, 0.45), 0.0, 1.0));

        // Core blended puddle smoothly merges swirling ribbons into exact mixed pigment
        float coreMask = 1.0 - smoothstep(0.28, 0.72, dist);
        float3 pigment = mix(swirled, uMixed, coreMask * 0.78);

        // Soft watercolor edge against porcelain ceramic wall
        float puddleAlpha = 1.0 - smoothstep(0.76, 0.94, dist);
        float3 col = mix(porcelain, pigment, puddleAlpha);

        // Subtle wet specular sheen
        float sheen = smoothstep(0.55, 0.98, dot(normalize(float3(uv, 0.85)), normalize(float3(-0.35, -0.45, 0.82))));
        col += float3(0.11) * sheen * puddleAlpha;

        return half4(half3(col), 1.0);
    }
"""

