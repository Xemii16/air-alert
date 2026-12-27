package ua.alert.wear.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.EdgeButtonSize
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TimeText
import androidx.wear.compose.material3.onehandedgesture.OneHandedGestureAction
import androidx.wear.compose.material3.onehandedgesture.OneHandedGestureClickIndicator
import androidx.wear.compose.material3.onehandedgesture.OneHandedGestureClickIndicatorState
import androidx.wear.compose.material3.onehandedgesture.oneHandedGesture
import androidx.wear.compose.material3.onehandedgesture.rememberOneHandedGestureConfiguration
import kotlin.math.abs
import kotlinx.coroutines.launch
import ua.alert.wear.R
import ua.alert.wear.ui.theme.AirAlertWearTheme
import ua.alert.wear.ui.theme.WearEmblemShape
import ua.alert.wear.ui.theme.WearExpressivePolygonBadge
import ua.alert.wear.ui.theme.WearIcons
import ua.alert.wear.ui.theme.WearPalettes
import ua.alert.wear.ui.theme.WearSemanticPalette

/**
 * Native Wear OS M3 Expressive EdgeButton pinned to the bottom curve of the screen,
 * wired to the one-handed primary gesture (e.g., Double Pinch).
 */
@Composable
fun WearActionEdgeButton(
    palette: WearSemanticPalette,
    label: String,
    onClick: () -> Unit,
    isLargeWatch: Boolean,
    gestureId: String = "dismiss_alert",
    modifier: Modifier = Modifier
) {
    val coroutineScope = rememberCoroutineScope()
    val interactionSource = remember { MutableInteractionSource() }
    val indicatorState = remember { OneHandedGestureClickIndicatorState() }
    val gestureConfig = rememberOneHandedGestureConfiguration(
        action = OneHandedGestureAction.Primary,
        gestureId = gestureId
    )

    EdgeButton(
        onClick = onClick,
        buttonSize = if (isLargeWatch) EdgeButtonSize.Medium else EdgeButtonSize.Small,
        colors = ButtonDefaults.buttonColors(
            containerColor = palette.buttonContainer,
            contentColor = palette.buttonContent
        ),
        interactionSource = interactionSource,
        modifier = modifier.oneHandedGesture(
            gestureConfiguration = gestureConfig,
            interactionSource = interactionSource,
            onGestureLabel = label,
            onGestureAvailable = {
                coroutineScope.launch {
                    indicatorState.showIndicator()
                }
            },
            onGesture = onClick
        )
    ) {
        OneHandedGestureClickIndicator(
            gestureConfiguration = gestureConfig,
            state = indicatorState
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
        }
    }
}

@Composable
fun WearDismissEdgeButton(
    palette: WearSemanticPalette,
    onClick: () -> Unit,
    isLargeWatch: Boolean,
    gestureId: String = "dismiss_alert",
    modifier: Modifier = Modifier
) {
    WearActionEdgeButton(
        palette = palette,
        label = stringResource(R.string.wear_action_close),
        onClick = onClick,
        isLargeWatch = isLargeWatch,
        gestureId = gestureId,
        modifier = modifier
    )
}

/**
 * Wear OS v2 Screen 08: Test Vibration
 */
@Composable
fun WearTestVibrationScreen(
    onStop: () -> Unit
) {
    val palette = WearPalettes.TestVibration
    val isLargeWatch = LocalConfiguration.current.screenWidthDp >= 225

    AirAlertWearTheme {
        AppScaffold(timeText = { TimeText() }) {
            ScreenScaffold { contentPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.radialGradient(
                                colors = listOf(palette.centerGlow, Color.Black),
                                radius = 420f
                            )
                        )
                ) {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(
                                    top = contentPadding.calculateTopPadding() + 4.dp,
                                    bottom = 4.dp,
                                    start = if (isLargeWatch) 18.dp else 14.dp,
                                    end = if (isLargeWatch) 18.dp else 14.dp
                                ),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            WearExpressivePolygonBadge(
                                shape = WearEmblemShape.CLOVER_4,
                                color = palette.badgeColor,
                                modifier = Modifier.size(if (isLargeWatch) 60.dp else 50.dp)
                            ) {
                                Icon(
                                    imageVector = WearIcons.Vibration,
                                    contentDescription = null,
                                    tint = palette.onBadge,
                                    modifier = Modifier.size(if (isLargeWatch) 26.dp else 22.dp)
                                )
                            }

                            Spacer(modifier = Modifier.height(6.dp))

                            Text(
                                text = stringResource(R.string.wear_test_vibration_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium,
                                color = palette.titleColor,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )

                            Spacer(modifier = Modifier.height(2.dp))

                            Text(
                                text = stringResource(R.string.wear_test_vibration_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        WearActionEdgeButton(
                            palette = palette,
                            label = stringResource(R.string.wear_action_stop),
                            onClick = onStop,
                            isLargeWatch = isLargeWatch,
                            gestureId = "stop_test_vibration"
                        )
                    }
                }
            }
        }
    }
}

/**
 * Allows dismissing the full-screen alert by swiping left/right or using wrist turn gesture.
 */
@Composable
fun SwipeLeftOrRightToDismiss(
    onDismiss: () -> Unit,
    content: @Composable () -> Unit
) {
    val closeLabel = stringResource(R.string.wear_action_close)
    val density = LocalDensity.current
    val commitThresholdPx = remember(density) { with(density) { 56.dp.toPx() } }
    val instantDismissPx = remember(density) { with(density) { 108.dp.toPx() } }
    val fadeRangePx = remember(density) { with(density) { 180.dp.toPx() } }
    val offsetX = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    var dismissed by remember { mutableStateOf(false) }
    val dismissGestureConfig = rememberOneHandedGestureConfiguration(
        action = OneHandedGestureAction.Dismiss,
        gestureId = "dismiss_alert_wrist_turn"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .oneHandedGesture(
                gestureConfiguration = dismissGestureConfig,
                onGestureLabel = closeLabel,
                onGesture = {
                    if (!dismissed) {
                        dismissed = true
                        onDismiss()
                    }
                }
            )
            .pointerInput(onDismiss) {
                detectHorizontalDragGestures(
                    onHorizontalDrag = { change, dragAmount ->
                        if (dismissed) return@detectHorizontalDragGestures
                        change.consume()
                        val updatedOffset = offsetX.value + dragAmount
                        if (abs(updatedOffset) >= instantDismissPx) {
                            dismissed = true
                            onDismiss()
                        } else {
                            scope.launch {
                                offsetX.snapTo(updatedOffset)
                            }
                        }
                    },
                    onDragEnd = {
                        if (dismissed) return@detectHorizontalDragGestures
                        if (abs(offsetX.value) >= commitThresholdPx) {
                            dismissed = true
                            onDismiss()
                        } else {
                            scope.launch {
                                offsetX.animateTo(0f, animationSpec = spring())
                            }
                        }
                    },
                    onDragCancel = {
                        if (dismissed) return@detectHorizontalDragGestures
                        scope.launch {
                            offsetX.animateTo(0f, animationSpec = spring())
                        }
                    }
                )
            }
            .graphicsLayer {
                translationX = offsetX.value
                alpha = (1f - (abs(offsetX.value) / fadeRangePx) * 0.5f).coerceIn(0.4f, 1f)
            }
    ) {
        content()
    }
}
