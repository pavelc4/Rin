package com.rin.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.rin.ui.theme.RinSans
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

// A hold has to be this long inside a swipeable row so sliding never opens rename by accident.
private const val SwipeHoldMillis = 650L
// Past the threshold the row only follows a third of the finger, so it feels like it is straining.
private const val SwipeResistance = 0.35f

/**
 * Horizontal start-to-end swipe action (inspired by Mochy's SwipeActionsBox): the row drags right,
 * the remove pill opens in the gap, arms at a threshold with haptics, and fires on release.
 * The row springs home afterwards and stays independent from list identity.
 */
@Composable
fun SwipeToRemoveBox(
    onRemove: () -> Unit,
    shape: Shape,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    label: String = "Remove",
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val currentOnRemove by rememberUpdatedState(onRemove)

    var rowSize by remember { mutableStateOf(IntSize.Zero) }
    var offset by remember { mutableFloatStateOf(0f) }
    var travel by remember { mutableFloatStateOf(0f) }
    var armed by remember { mutableStateOf(false) }
    var fired by remember { mutableStateOf(false) }
    val settle = remember { arrayOfNulls<Job>(1) }

    val minThreshold = with(density) { 96.dp.toPx() }
    val maxThreshold = with(density) { 144.dp.toPx() }
    val hysteresis = with(density) { 4.dp.toPx() }

    fun threshold(): Float = (rowSize.width * 0.3f).coerceIn(minThreshold, maxThreshold)

    fun resisted(raw: Float): Float {
        if (raw <= 0f) return 0f
        val line = threshold()
        return if (raw <= line) raw else line + (raw - line) * SwipeResistance
    }

    if (!enabled) {
        LaunchedEffect(Unit) {
            offset = 0f
            travel = 0f
            armed = false
        }
    }

    val dragState = rememberDraggableState { delta ->
        travel += delta
        offset = resisted(travel)
        val nowArmed = offset >= threshold() - (if (armed) hysteresis else 0f)
        if (nowArmed != armed) {
            armed = nowArmed
            haptic.performHapticFeedback(
                if (armed) HapticFeedbackType.GestureThresholdActivate else HapticFeedbackType.SegmentTick
            )
        }
    }

    val baseConfiguration = LocalViewConfiguration.current
    val longHold = remember(baseConfiguration) {
        object : ViewConfiguration by baseConfiguration {
            override val longPressTimeoutMillis: Long
                get() = maxOf(baseConfiguration.longPressTimeoutMillis, SwipeHoldMillis)
        }
    }

    val showBackground by remember { derivedStateOf { offset > 0.5f } }

    CompositionLocalProvider(LocalViewConfiguration provides longHold) {
        Box(
            modifier = modifier
                .onSizeChanged { rowSize = it }
                .draggable(
                    state = dragState,
                    orientation = Orientation.Horizontal,
                    enabled = enabled,
                    onDragStarted = {
                        settle[0]?.cancel()
                        fired = false
                        travel = offset
                    },
                    onDragStopped = { velocity ->
                        val shouldFire = armed
                        if (shouldFire) {
                            fired = true
                            haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                        }
                        armed = false
                        if (shouldFire) currentOnRemove()
                        settle[0] = scope.launch {
                            animate(
                                initialValue = offset,
                                targetValue = 0f,
                                initialVelocity = velocity.coerceIn(-3000f, 3000f) * 0.35f,
                                animationSpec = spring(dampingRatio = 0.62f, stiffness = 380f),
                            ) { value, _ ->
                                offset = value
                                travel = value
                            }
                            fired = false
                        }
                    },
                ),
        ) {
            if (showBackground) {
                val active = armed || fired
                Surface(
                    modifier = Modifier.matchParentSize(),
                    shape = shape,
                    color = if (active) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.errorContainer
                    },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(start = 18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Delete,
                            contentDescription = label,
                            tint = if (active) {
                                MaterialTheme.colorScheme.onError
                            } else {
                                MaterialTheme.colorScheme.onErrorContainer
                            },
                            modifier = Modifier.size(20.dp),
                        )
                        AnimatedVisibility(
                            visible = active,
                            enter = expandHorizontally(spring(dampingRatio = 0.8f, stiffness = 700f), expandFrom = Alignment.Start) +
                                fadeIn(),
                            exit = shrinkHorizontally(shrinkTowards = Alignment.Start) + fadeOut(),
                        ) {
                            Text(
                                text = label,
                                fontFamily = RinSans,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onError,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }

            Box(
                modifier = Modifier.graphicsLayer { translationX = offset },
            ) {
                content()
            }
        }
    }
}
