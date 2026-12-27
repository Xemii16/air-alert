package ua.alert.phone.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Official Material 3 Expressive Baseline Dark Color Scheme from Air Alert Figma (54778:4).
 */
private val AirAlertDarkColorScheme: ColorScheme = darkColorScheme(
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
    background = Color(0xFF141218),
    onBackground = Color(0xFFE6E0E9),
    surface = Color(0xFF141218),
    onSurface = Color(0xFFE6E0E9),
    surfaceVariant = Color(0xFF49454F),
    onSurfaceVariant = Color(0xFFCAC4D0),
    outline = Color(0xFF938F99),
    outlineVariant = Color(0xFF49454F),
    surfaceContainerLowest = Color(0xFF0F0D13),
    surfaceContainerLow = Color(0xFF1D1B20),
    surfaceContainer = Color(0xFF211F26),
    surfaceContainerHigh = Color(0xFF2B2930),
    surfaceContainerHighest = Color(0xFF36343B)
)

/**
 * Official Material 3 Expressive Baseline Light Color Scheme from Air Alert Figma (54778:1).
 */
private val AirAlertLightColorScheme: ColorScheme = lightColorScheme(
    primary = Color(0xFF6750A4),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFEADDFF),
    onPrimaryContainer = Color(0xFF21005D),
    secondary = Color(0xFF625B71),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE8DEF8),
    onSecondaryContainer = Color(0xFF4A4459),
    tertiary = Color(0xFF7D5260),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFD8E4),
    onTertiaryContainer = Color(0xFF31111D),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF8C1D18),
    background = Color(0xFFFEF7FF),
    onBackground = Color(0xFF1D1B20),
    surface = Color(0xFFFEF7FF),
    onSurface = Color(0xFF1D1B20),
    surfaceVariant = Color(0xFFE7E0EC),
    onSurfaceVariant = Color(0xFF49454F),
    outline = Color(0xFF79747E),
    outlineVariant = Color(0xFFCAC4D0),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF7F2FA),
    surfaceContainer = Color(0xFFF3EDF7),
    surfaceContainerHigh = Color(0xFFECE6F0),
    surfaceContainerHighest = Color(0xFFE6E0E9)
)

private val ExpressiveShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

private val ExpressiveTypography = Typography(
    displaySmall = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 32.sp,
        lineHeight = 38.sp,
        letterSpacing = (-0.25).sp
    ),
    headlineLarge = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 32.sp,
        lineHeight = 40.sp,
        letterSpacing = 0.sp
    ),
    headlineMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        letterSpacing = 0.sp
    ),
    headlineSmall = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 24.sp,
        lineHeight = 30.sp
    ),
    titleLarge = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 22.sp,
        lineHeight = 28.sp
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        letterSpacing = 0.1.sp
    ),
    titleSmall = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.1.sp
    ),
    bodyLarge = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodySmall = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    labelLarge = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.1.sp
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.4.sp
    ),
    labelSmall = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.4.sp
    )
)

enum class HomeCanvasVisualState {
    NO_REGION,
    REFRESHING,
    SAFE,
    RED,
    YELLOW
}

@Immutable
data class HomeCanvasPalette(
    val gradientTop: Color,
    val gradientMid: Color,
    val gradientBottom: Color,
    val shapeColor: Color,
    val iconColor: Color,
    val titleColor: Color,
    val bodyColor: Color,
    val chipContainer: Color,
    val chipContent: Color,
    val topBarTitle: Color,
    val topBarSubtitle: Color
)

@Immutable
data class SettingsSemanticColors(
    val redTileBg: Color,
    val redTileFg: Color,
    val yellowTileBg: Color,
    val yellowTileFg: Color,
    val greenTileBg: Color,
    val greenTileFg: Color,
    val statusGreen: Color,
    val redDot: Color,
    val yellowDot: Color
)

@Composable
fun rememberHomeCanvasPalette(
    state: HomeCanvasVisualState,
    isDarkTheme: Boolean = isSystemInDarkTheme()
): HomeCanvasPalette {
    return remember(state, isDarkTheme) {
        when (state) {
            HomeCanvasVisualState.RED -> if (isDarkTheme) {
                HomeCanvasPalette(
                    gradientTop = Color(0xFF601410),
                    gradientMid = Color(0xFF141218),
                    gradientBottom = Color(0xFF141218),
                    shapeColor = Color(0xFFB3261E),
                    iconColor = Color(0xFFF9DEDC),
                    titleColor = Color(0xFFF9DEDC),
                    bodyColor = Color(0xFFF9DEDC),
                    chipContainer = Color(0xFFF9DEDC).copy(alpha = 0.12f),
                    chipContent = Color(0xFFF9DEDC),
                    topBarTitle = Color(0xFFE6E0E9),
                    topBarSubtitle = Color(0xFFCAC4D0).copy(alpha = 0.78f)
                )
            } else {
                HomeCanvasPalette(
                    gradientTop = Color(0xFFFFDAD6),
                    gradientMid = Color(0xFFFFEBE9),
                    gradientBottom = Color(0xFFFEF7FF),
                    shapeColor = Color(0xFFB3261E),
                    iconColor = Color(0xFFFFFFFF),
                    titleColor = Color(0xFF8C1D18),
                    bodyColor = Color(0xFF8C1D18),
                    chipContainer = Color(0xFF8C1D18).copy(alpha = 0.12f),
                    chipContent = Color(0xFF8C1D18),
                    topBarTitle = Color(0xFF1D1B20),
                    topBarSubtitle = Color(0xFF49454F).copy(alpha = 0.82f)
                )
            }

            HomeCanvasVisualState.YELLOW -> if (isDarkTheme) {
                HomeCanvasPalette(
                    gradientTop = Color(0xFF3F2E00),
                    gradientMid = Color(0xFF141218),
                    gradientBottom = Color(0xFF141218),
                    shapeColor = Color(0xFF6D5000),
                    iconColor = Color(0xFFF5E0BB),
                    titleColor = Color(0xFFF5E0BB),
                    bodyColor = Color(0xFFF5E0BB),
                    chipContainer = Color(0xFFF5E0BB).copy(alpha = 0.12f),
                    chipContent = Color(0xFFF5E0BB),
                    topBarTitle = Color(0xFFE6E0E9),
                    topBarSubtitle = Color(0xFFCAC4D0).copy(alpha = 0.78f)
                )
            } else {
                HomeCanvasPalette(
                    gradientTop = Color(0xFFFFE8B3),
                    gradientMid = Color(0xFFFFF3D6),
                    gradientBottom = Color(0xFFFEF7FF),
                    shapeColor = Color(0xFF795A0C),
                    iconColor = Color(0xFFFFFFFF),
                    titleColor = Color(0xFF544522),
                    bodyColor = Color(0xFF544522),
                    chipContainer = Color(0xFF544522).copy(alpha = 0.12f),
                    chipContent = Color(0xFF544522),
                    topBarTitle = Color(0xFF1D1B20),
                    topBarSubtitle = Color(0xFF49454F).copy(alpha = 0.82f)
                )
            }

            HomeCanvasVisualState.SAFE -> if (isDarkTheme) {
                HomeCanvasPalette(
                    gradientTop = Color(0xFF003913),
                    gradientMid = Color(0xFF141218),
                    gradientBottom = Color(0xFF141218),
                    shapeColor = Color(0xFF1D5128),
                    iconColor = Color(0xFFB7F1B9),
                    titleColor = Color(0xFFB7F1B9),
                    bodyColor = Color(0xFFB7F1B9),
                    chipContainer = Color(0xFFB7F1B9).copy(alpha = 0.12f),
                    chipContent = Color(0xFFB7F1B9),
                    topBarTitle = Color(0xFFE6E0E9),
                    topBarSubtitle = Color(0xFFCAC4D0).copy(alpha = 0.78f)
                )
            } else {
                HomeCanvasPalette(
                    gradientTop = Color(0xFFC8F0CB),
                    gradientMid = Color(0xFFE7F8E8),
                    gradientBottom = Color(0xFFFEF7FF),
                    shapeColor = Color(0xFF376A3E),
                    iconColor = Color(0xFFFFFFFF),
                    titleColor = Color(0xFF2D4E30),
                    bodyColor = Color(0xFF2D4E30),
                    chipContainer = Color(0xFF2D4E30).copy(alpha = 0.12f),
                    chipContent = Color(0xFF2D4E30),
                    topBarTitle = Color(0xFF1D1B20),
                    topBarSubtitle = Color(0xFF49454F).copy(alpha = 0.82f)
                )
            }

            HomeCanvasVisualState.NO_REGION,
            HomeCanvasVisualState.REFRESHING -> if (isDarkTheme) {
                HomeCanvasPalette(
                    gradientTop = Color(0xFF1E3A6E),
                    gradientMid = Color(0xFF141218),
                    gradientBottom = Color(0xFF141218),
                    shapeColor = Color(0xFF36558F),
                    iconColor = Color(0xFFD8E2FF),
                    titleColor = Color(0xFFD8E2FF),
                    bodyColor = Color(0xFFB0C6FF),
                    chipContainer = Color(0xFFB0C6FF).copy(alpha = 0.14f),
                    chipContent = Color(0xFFD8E2FF),
                    topBarTitle = Color(0xFFE6E0E9),
                    topBarSubtitle = Color(0xFFCAC4D0).copy(alpha = 0.78f)
                )
            } else {
                HomeCanvasPalette(
                    gradientTop = Color(0xFFD8E2FF),
                    gradientMid = Color(0xFFEBF0FF),
                    gradientBottom = Color(0xFFFEF7FF),
                    shapeColor = Color(0xFF36558F),
                    iconColor = Color(0xFFFFFFFF),
                    titleColor = Color(0xFF001A41),
                    bodyColor = Color(0xFF36558F),
                    chipContainer = Color(0xFF36558F).copy(alpha = 0.12f),
                    chipContent = Color(0xFF001A41),
                    topBarTitle = Color(0xFF1D1B20),
                    topBarSubtitle = Color(0xFF49454F).copy(alpha = 0.82f)
                )
            }
        }
    }
}

@Composable
fun rememberSettingsSemanticColors(
    isDarkTheme: Boolean = isSystemInDarkTheme()
): SettingsSemanticColors {
    return remember(isDarkTheme) {
        if (isDarkTheme) {
            SettingsSemanticColors(
                redTileBg = Color(0xFF601410),
                redTileFg = Color(0xFFF9DEDC),
                yellowTileBg = Color(0xFF3F2E00),
                yellowTileFg = Color(0xFFF5E0BB),
                greenTileBg = Color(0xFF003913),
                greenTileFg = Color(0xFFB7F1B9),
                statusGreen = Color(0xFF9CD49F),
                redDot = Color(0xFFF2B8B5),
                yellowDot = Color(0xFFE9C16C)
            )
        } else {
            SettingsSemanticColors(
                redTileBg = Color(0xFFF9DEDC),
                redTileFg = Color(0xFF8C1D18),
                yellowTileBg = Color(0xFFFFD57D),
                yellowTileFg = Color(0xFF544522),
                greenTileBg = Color(0xFFB7F1B9),
                greenTileFg = Color(0xFF2D4E30),
                statusGreen = Color(0xFF376A3E),
                redDot = Color(0xFFB3261E),
                yellowDot = Color(0xFF795A0C)
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AirAlertExpressiveTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) AirAlertDarkColorScheme else AirAlertLightColorScheme

    MaterialExpressiveTheme(
        colorScheme = colorScheme,
        motionScheme = MotionScheme.expressive(),
        shapes = ExpressiveShapes,
        typography = ExpressiveTypography,
        content = content
    )
}
