package ua.alert.wear.ui.theme

import android.graphics.Matrix
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.graphics.shapes.CornerRounding
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.circle
import androidx.graphics.shapes.star
import androidx.graphics.shapes.toPath
import androidx.wear.compose.material3.ColorScheme
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.MotionScheme
import ua.alert.shared.DangerLevel

/**
 * Exact OLED Dark palette matching Figma "Wear OS Semantic" variable collection.
 */
private val WearOledColorScheme = ColorScheme(
    primary = Color(0xFFD0BCFF),
    onPrimary = Color(0xFF381E72),
    primaryContainer = Color(0xFF4F378B),
    onPrimaryContainer = Color(0xFFEADDFF),
    secondary = Color(0xFFCCC2DC),
    onSecondary = Color(0xFF332D41),
    secondaryContainer = Color(0xFF4A4458),
    onSecondaryContainer = Color(0xFFE8DEF8),
    tertiary = Color(0xFFEFB8C8),
    onTertiary = Color(0xFF492532),
    tertiaryContainer = Color(0xFF633B48),
    onTertiaryContainer = Color(0xFFFFD8E4),
    error = Color(0xFFF2B8B5),
    onError = Color(0xFF601410),
    errorContainer = Color(0xFF8C1D18),
    onErrorContainer = Color(0xFFF9DEDC),
    background = Color.Black,
    onBackground = Color(0xFFE6E0E9),
    surfaceContainerLow = Color(0xFF14171D),
    surfaceContainer = Color(0xFF1B1F27),
    surfaceContainerHigh = Color(0xFF252A34),
    onSurface = Color(0xFFE6E0E9),
    onSurfaceVariant = Color(0xFFCAC4D0),
    outline = Color(0xFF938F99),
    outlineVariant = Color(0xFF49454F)
)

enum class WearEmblemShape {
    SOFT_BURST,
    COOKIE_9,
    SUNNY,
    COOKIE_7,
    CLOVER_4,
    CIRCLE
}

data class WearSemanticPalette(
    val centerGlow: Color,
    val badgeColor: Color,
    val onBadge: Color,
    val titleColor: Color,
    val buttonContainer: Color,
    val buttonContent: Color
)

object WearPalettes {
    val Setup = WearSemanticPalette(
        centerGlow = Color(0xFF4F378B).copy(alpha = 0.25f),
        badgeColor = Color(0xFF4F378B),
        onBadge = Color(0xFFEADDFF),
        titleColor = Color(0xFFE6E0E9),
        buttonContainer = Color(0xFFD0BCFF),
        buttonContent = Color(0xFF381E72)
    )

    val BlueStatus = WearSemanticPalette(
        centerGlow = Color(0xFF36558F).copy(alpha = 0.28f),
        badgeColor = Color(0xFF36558F),
        onBadge = Color(0xFFD8E2FF),
        titleColor = Color(0xFFD8E2FF),
        buttonContainer = Color(0xFF36558F),
        buttonContent = Color(0xFFD8E2FF)
    )

    val Red = WearSemanticPalette(
        centerGlow = Color(0xFF601410).copy(alpha = 0.35f),
        badgeColor = Color(0xFFB3261E),
        onBadge = Color(0xFFF9DEDC),
        titleColor = Color(0xFFF9DEDC),
        buttonContainer = Color(0xFFF2B8B5),
        buttonContent = Color(0xFF601410)
    )

    val Yellow = WearSemanticPalette(
        centerGlow = Color(0xFF3F2E00).copy(alpha = 0.35f),
        badgeColor = Color(0xFF6D5000),
        onBadge = Color(0xFFF5E0BB),
        titleColor = Color(0xFFF5E0BB),
        buttonContainer = Color(0xFFE9C16C),
        buttonContent = Color(0xFF3F2E00)
    )

    val Green = WearSemanticPalette(
        centerGlow = Color(0xFF003913).copy(alpha = 0.32f),
        badgeColor = Color(0xFF1D5128),
        onBadge = Color(0xFFB7F1B9),
        titleColor = Color(0xFFB7F1B9),
        buttonContainer = Color(0xFF9CD49F),
        buttonContent = Color(0xFF003913)
    )

    val TestVibration = WearSemanticPalette(
        centerGlow = Color(0xFF4F378B).copy(alpha = 0.28f),
        badgeColor = Color(0xFF4F378B),
        onBadge = Color(0xFFEADDFF),
        titleColor = Color(0xFFE6E0E9),
        buttonContainer = Color(0xFFD0BCFF),
        buttonContent = Color(0xFF381E72)
    )

    val ServerUnavailable = WearSemanticPalette(
        centerGlow = Color(0xFF601410).copy(alpha = 0.22f),
        badgeColor = Color(0xFF601410),
        onBadge = Color(0xFFF9DEDC),
        titleColor = Color(0xFFF9DEDC),
        buttonContainer = Color(0xFF4A4458),
        buttonContent = Color(0xFFE8DEF8)
    )
}

fun wearAlertPaletteFor(dangerLevel: DangerLevel): WearSemanticPalette {
    return when (dangerLevel) {
        DangerLevel.RED -> WearPalettes.Red
        DangerLevel.YELLOW -> WearPalettes.Yellow
        DangerLevel.GREEN -> WearPalettes.Green
    }
}

@Composable
fun rememberWearAlertPalette(dangerLevel: DangerLevel): WearSemanticPalette {
    return remember(dangerLevel) { wearAlertPaletteFor(dangerLevel) }
}

@Composable
fun AirAlertWearTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = WearOledColorScheme,
        motionScheme = MotionScheme.expressive(),
        content = content
    )
}

private fun wearPolygonFor(shape: WearEmblemShape): RoundedPolygon {
    return when (shape) {
        WearEmblemShape.SOFT_BURST -> RoundedPolygon.star(
            numVerticesPerRadius = 10,
            radius = 1f,
            innerRadius = 0.72f,
            rounding = CornerRounding(0.18f),
            innerRounding = CornerRounding(0.18f)
        )
        WearEmblemShape.COOKIE_9 -> RoundedPolygon.star(
            numVerticesPerRadius = 9,
            radius = 1f,
            innerRadius = 0.85f,
            rounding = CornerRounding(0.35f),
            innerRounding = CornerRounding(0.35f)
        )
        WearEmblemShape.SUNNY -> RoundedPolygon.star(
            numVerticesPerRadius = 8,
            radius = 1f,
            innerRadius = 0.80f,
            rounding = CornerRounding(0.28f),
            innerRounding = CornerRounding(0.28f)
        )
        WearEmblemShape.COOKIE_7 -> RoundedPolygon.star(
            numVerticesPerRadius = 7,
            radius = 1f,
            innerRadius = 0.83f,
            rounding = CornerRounding(0.35f),
            innerRounding = CornerRounding(0.35f)
        )
        WearEmblemShape.CLOVER_4 -> RoundedPolygon.star(
            numVerticesPerRadius = 4,
            radius = 1f,
            innerRadius = 0.62f,
            rounding = CornerRounding(0.45f),
            innerRounding = CornerRounding(0.20f)
        )
        WearEmblemShape.CIRCLE -> RoundedPolygon.circle(numVertices = 12)
    }.normalized()
}

@Composable
fun WearExpressivePolygonBadge(
    shape: WearEmblemShape,
    color: Color,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit = {}
) {
    val polygon: RoundedPolygon = remember(shape) { wearPolygonFor(shape) }

    Box(
        modifier = modifier.drawWithCache {
            val androidPath = android.graphics.Path()
            polygon.toPath(androidPath)
            val matrix = Matrix().apply { setScale(size.width, size.height) }
            androidPath.transform(matrix)
            val composePath = androidPath.asComposePath()
            onDrawBehind {
                drawPath(path = composePath, color = color)
            }
        },
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}

/**
 * Smoothly morphs between SoftBurst -> Cookie7 -> Clover4 -> SoftBurst for Wear OS Screen 07.
 */
@Composable
fun WearMorphingRefreshEmblem(
    color: Color,
    modifier: Modifier = Modifier
) {
    val softBurst = remember { wearPolygonFor(WearEmblemShape.SOFT_BURST) }
    val cookie7 = remember { wearPolygonFor(WearEmblemShape.COOKIE_7) }
    val clover4 = remember { wearPolygonFor(WearEmblemShape.CLOVER_4) }

    val morphs = remember(softBurst, cookie7, clover4) {
        listOf(
            Morph(softBurst, cookie7),
            Morph(cookie7, clover4),
            Morph(clover4, softBurst)
        )
    }

    val transition = rememberInfiniteTransition(label = "wear_refresh_morph")
    val phaseState = transition.animateFloat(
        initialValue = 0f,
        targetValue = 3f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wear_morph_phase"
    )
    val rotationState = transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 4800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wear_morph_rotation"
    )
    val scaleState = transition.animateFloat(
        initialValue = 0.95f,
        targetValue = 1.04f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "wear_morph_scale"
    )

    Box(
        modifier = modifier
            .graphicsLayer {
                rotationZ = rotationState.value
                val s = scaleState.value
                scaleX = s
                scaleY = s
            }
            .drawWithCache {
                val androidPath = android.graphics.Path()
                val composePath = androidPath.asComposePath()
                val matrix = Matrix().apply { setScale(size.width, size.height) }
                onDrawBehind {
                    val phase = phaseState.value
                    val index = phase.toInt().coerceIn(0, 2)
                    val rawProgress = (phase - index).coerceIn(0f, 1f)
                    val easedProgress = FastOutSlowInEasing.transform(rawProgress)
                    androidPath.reset()
                    morphs[index].toPath(progress = easedProgress, path = androidPath)
                    androidPath.transform(matrix)
                    drawPath(path = composePath, color = color)
                }
            }
    )
}
