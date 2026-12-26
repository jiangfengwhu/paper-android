package com.example.ui.canvas

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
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
import com.example.ui.theme.InkCharcoal
import com.example.ui.theme.InkMuted
import com.example.ui.theme.StudioCardSurface
import com.example.ui.theme.TerracottaPrimary
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Paper's signature Physical Color Mixing Bowl (物理调色碗):
 * Pick two base pigments and swirl your finger in circles inside the ceramic bowl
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
    var colorA by remember { mutableStateOf(Color(initialColorArgb)) }
    var colorB by remember { mutableStateOf(Color(0xFFE6A74FL)) }
    var activeSlot by remember { mutableIntStateOf(1) } // 0 = A, 1 = B
    var mixRatio by remember { mutableFloatStateOf(0.5f) } // 0 = pure A, 1 = pure B
    var swirlAngleDeg by remember { mutableFloatStateOf(0f) }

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

    val baseChoices = remember {
        PaletteCatalog.curatedGroups.flatMap { it.colors }.distinct()
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = StudioCardSurface,
            shadowElevation = 20.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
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
                            color = InkCharcoal
                        )
                        Text(
                            text = "手指在圆盘内打圈揉搓，融合专属过渡色",
                            style = MaterialTheme.typography.bodyMedium,
                            color = InkMuted
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "关闭")
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Two pigment wells selector (Pigment A + Pigment B)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    PigmentSlotChip(
                        label = "底色 A",
                        color = colorA,
                        selected = activeSlot == 0,
                        onClick = { activeSlot = 0 }
                    )
                    Text("+", style = MaterialTheme.typography.titleLarge, color = InkMuted)
                    PigmentSlotChip(
                        label = "混入色 B",
                        color = colorB,
                        selected = activeSlot == 1,
                        onClick = { activeSlot = 1 }
                    )
                }

                Spacer(modifier = Modifier.height(18.dp))

                // Tactile Porcelain Mixing Bowl with circular finger swirl gesture
                Box(
                    modifier = Modifier
                        .size(214.dp)
                        .shadow(12.dp, CircleShape)
                        .clip(CircleShape)
                        .background(Color(0xFFF6F1E9))
                        .border(4.dp, Color.White, CircleShape)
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
                    val agslShader = remember {
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                            android.graphics.RuntimeShader(AGSL_PIGMENT_SWIRL_SHADER)
                        } else null
                    }
                    Canvas(modifier = Modifier.size(196.dp)) {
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
                            color = Color.White.copy(alpha = 0.42f),
                            startAngle = swirlAngleDeg - 40f,
                            sweepAngle = 85f,
                            useCenter = false,
                            topLeft = Offset(center.x - r * 0.44f, center.y - r * 0.44f),
                            size = androidx.compose.ui.geometry.Size(r * 0.88f, r * 0.88f),
                            style = Stroke(width = 7f, cap = StrokeCap.Round)
                        )
                    }

                    // Mix readout pill inside center
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color.Black.copy(alpha = 0.34f)
                    ) {
                        Text(
                            text = "$hexLabel · ${(mixRatio * 100).toInt()}%",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Quick base pigment picker strip for active slot
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    baseChoices.forEach { argb ->
                        val c = Color(argb)
                        Box(
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(c)
                                .border(1.5.dp, Color.White, CircleShape)
                                .clickable {
                                    if (activeSlot == 0) colorA = c else colorB = c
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
                        onClick = { onSaveFavorite(mixedArgb) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("mixer_save_favorite_button"),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Rounded.BookmarkAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("收藏色卡")
                    }
                    Button(
                        onClick = {
                            onApplyColor(mixedArgb)
                            onDismiss()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("mixer_apply_button"),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = TerracottaPrimary)
                    ) {
                        Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("画笔取色")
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
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = if (selected) Color(0xFFEDE5D8) else Color.Transparent,
        border = androidx.compose.foundation.BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) InkCharcoal else Color(0xFFD6CCBE)
        )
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
                    .border(1.dp, Color.White, CircleShape)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = InkCharcoal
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

