package ua.alert.wear.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.EdgeButtonSize
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.onehandedgesture.OneHandedGestureAction
import androidx.wear.compose.material3.onehandedgesture.OneHandedGestureClickIndicator
import androidx.wear.compose.material3.onehandedgesture.OneHandedGestureClickIndicatorState
import androidx.wear.compose.material3.onehandedgesture.oneHandedGesture
import androidx.wear.compose.material3.onehandedgesture.rememberOneHandedGestureConfiguration
import kotlinx.coroutines.launch
import ua.alert.shared.DangerLevel
import ua.alert.wear.ui.theme.WearSemanticPalette
import kotlin.math.abs

fun wearDangerLevelTitle(dangerLevel: DangerLevel): String = when (dangerLevel) {
    DangerLevel.RED -> "Червоний рівень"
    DangerLevel.YELLOW -> "Жовтий рівень"
    DangerLevel.GREEN -> "Тривоги немає"
}

/**
 * Native Wear OS M3 Expressive EdgeButton pinned to the bottom curve of the screen,
 * wired to the one-handed primary gesture (e.g., Double Pinch) to stop vibration and dismiss.
 */
@Composable
fun WearDismissEdgeButton(
    palette: WearSemanticPalette,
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
            onGestureLabel = "Скинути",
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
                text = "Скинути",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
        }
    }
}

/**
 * Allows dismissing the full-screen alert by swiping either left or right anywhere on screen
 * or by using the Wear OS one-handed dismiss gesture (wrist turn).
 */
@Composable
fun SwipeLeftOrRightToDismiss(
    onDismiss: () -> Unit,
    content: @Composable () -> Unit
) {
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
                onGestureLabel = "Скинути",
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
