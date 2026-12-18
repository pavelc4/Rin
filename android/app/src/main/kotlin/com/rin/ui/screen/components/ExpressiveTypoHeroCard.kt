package com.rin.ui.components

import android.animation.ValueAnimator
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.style.TextGeometricTransform
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.rin.ui.theme.RinSans
import com.rin.ui.theme.monetCardColor

private const val PHRASE_GAP = "   "
private const val HERO_MARQUEE_SPEED_DP_PER_SECOND = 28f
private const val MAX_FRAME_STEP_NANOS = 50_000_000L

private val HeroStageTopShape =
    RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)

internal fun marqueeRowStart(
    travelPx: Double,
    unitWidthPx: Float,
    movesRight: Boolean,
): Float =
    if (movesRight) {
        (travelPx % unitWidthPx).toFloat() - unitWidthPx
    } else {
        -((travelPx + unitWidthPx / 2f) % unitWidthPx).toFloat()
    }

/**
 * Expressive hero card with two opposing horizontal kinetic typography bands.
 * Frame updates are read only inside `onDrawBehind`, so there is no per-frame recomposition.
 */
@Composable
fun ExpressiveTypoHeroCard(
    topKineticText: String = "RIN TERMINAL | RIN TERMINAL | RIN TERMINAL",
    bottomKineticText: String = "RIN TERMINAL | RIN TERMINAL | RIN TERMINAL",
    modifier: Modifier = Modifier,
    stageContainerColor: Color = MaterialTheme.colorScheme.primaryContainer,
    stageContentColor: Color = MaterialTheme.colorScheme.onPrimaryContainer,
    cardContainerColor: Color = monetCardColor(tintRatio = 0.30f),
    marqueeFontSize: TextUnit = 44.sp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = cardContainerColor,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            KineticTypeStage(
                topText = topKineticText,
                bottomText = bottomKineticText,
                containerColor = stageContainerColor,
                contentColor = stageContentColor,
                fontSize = marqueeFontSize,
            )
            HorizontalDivider(
                thickness = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                content = content,
            )
        }
    }
}

@OptIn(ExperimentalTextApi::class)
@Composable
private fun KineticTypeStage(
    topText: String,
    bottomText: String,
    containerColor: Color,
    contentColor: Color,
    fontSize: TextUnit = 44.sp,
) {
    val inPreview = LocalInspectionMode.current
    val animatorsEnabled = remember { !inPreview && ValueAnimator.areAnimatorsEnabled() }
    var elapsedNanos by remember { mutableLongStateOf(0L) }

    LaunchedEffect(animatorsEnabled) {
        if (!animatorsEnabled) return@LaunchedEffect
        var lastNanos = withFrameNanos { it }
        while (true) {
            withFrameNanos { now ->
                elapsedNanos += (now - lastNanos).coerceIn(0L, MAX_FRAME_STEP_NANOS)
                lastNanos = now
            }
        }
    }

    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    val baseStyle = remember(fontSize) {
        TextStyle(
            fontFamily = RinSans,
            fontSize = fontSize,
            letterSpacing = (-0.045).em,
            lineHeight = 0.96.em,
            platformStyle = PlatformTextStyle(includeFontPadding = false),
        )
    }

    val rightSlanted = remember { TextGeometricTransform(scaleX = 0.86f, skewX = -0.20f) }
    val leftSlanted = remember { TextGeometricTransform(scaleX = 0.86f, skewX = 0.20f) }

    val topAnnotated = remember(topText, contentColor, rightSlanted) {
        buildMarqueeAnnotated(
            raw = topText,
            styles = listOf(
                SpanStyle(
                    color = contentColor,
                    fontFamily = RinSans,
                    fontWeight = FontWeight.Black,
                    textGeometricTransform = rightSlanted,
                ),
                SpanStyle(
                    color = contentColor.copy(alpha = 0.88f),
                    fontFamily = RinSans,
                    fontStyle = FontStyle.Italic,
                    fontWeight = FontWeight.Bold,
                ),
                SpanStyle(
                    color = contentColor.copy(alpha = 0.74f),
                    fontFamily = RinSans,
                    fontWeight = FontWeight.Bold,
                    textGeometricTransform = rightSlanted,
                ),
            ),
        )
    }
    val bottomAnnotated = remember(bottomText, contentColor, leftSlanted) {
        buildMarqueeAnnotated(
            raw = bottomText,
            styles = listOf(
                SpanStyle(
                    color = contentColor.copy(alpha = 0.88f),
                    fontFamily = RinSans,
                    fontStyle = FontStyle.Italic,
                    fontWeight = FontWeight.Bold,
                    textGeometricTransform = leftSlanted,
                ),
                SpanStyle(
                    color = contentColor,
                    fontFamily = RinSans,
                    fontWeight = FontWeight.Black,
                    textGeometricTransform = leftSlanted,
                ),
                SpanStyle(
                    color = contentColor.copy(alpha = 0.74f),
                    fontFamily = RinSans,
                    fontWeight = FontWeight.Bold,
                    textGeometricTransform = leftSlanted,
                ),
            ),
        )
    }

    val topLayout = remember(topAnnotated, baseStyle, density) {
        textMeasurer.measure(text = topAnnotated, style = baseStyle, softWrap = false, maxLines = 1)
    }
    val bottomLayout = remember(bottomAnnotated, baseStyle, density) {
        textMeasurer.measure(text = bottomAnnotated, style = baseStyle, softWrap = false, maxLines = 1)
    }

    val gapPx = with(density) { 3.dp.toPx() }
    val verticalPaddingPx = with(density) { 12.dp.toPx() }
    val minHeightDp = 92.dp
    val stageHeight = with(density) {
        ((topLayout.size.height + bottomLayout.size.height + gapPx).coerceAtLeast(1f) + verticalPaddingPx * 2)
            .toDp()
            .coerceAtLeast(minHeightDp)
    }

    Surface(
        shape = HeroStageTopShape,
        color = containerColor,
        contentColor = contentColor,
        modifier = Modifier
            .fillMaxWidth()
            .height(stageHeight)
            .clearAndSetSemantics { },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawWithCache {
                    val topUnit = topLayout.size.width.toFloat().coerceAtLeast(1f)
                    val bottomUnit = bottomLayout.size.width.toFloat().coerceAtLeast(1f)
                    val speedPx = HERO_MARQUEE_SPEED_DP_PER_SECOND.dp.toPx()
                    val blockHeight = topLayout.size.height + gapPx + bottomLayout.size.height
                    val topY = (size.height - blockHeight) / 2f
                    val bottomY = topY + topLayout.size.height + gapPx

                    onDrawBehind {
                        val travel = elapsedNanos / 1_000_000_000.0 * speedPx
                        clipRect {
                            var x = marqueeRowStart(travel, topUnit, movesRight = true)
                            while (x < size.width) {
                                drawText(topLayout, topLeft = Offset(x, topY))
                                x += topUnit
                            }
                            x = marqueeRowStart(travel, bottomUnit, movesRight = false)
                            while (x < size.width) {
                                drawText(bottomLayout, topLeft = Offset(x, bottomY))
                                x += bottomUnit
                            }
                        }
                    }
                },
        )
    }
}

private fun buildMarqueeAnnotated(
    raw: String,
    styles: List<SpanStyle>,
): AnnotatedString =
    buildAnnotatedString {
        val primary = styles.firstOrNull() ?: SpanStyle()
        val segments = raw.split('|').map { it.trim() }.filter { it.isNotEmpty() }
        if (segments.isEmpty()) {
            withStyle(primary) { append("RIN TERMINAL") }
            append(PHRASE_GAP)
            return@buildAnnotatedString
        }
        segments.forEachIndexed { index, segment ->
            withStyle(styles[index % styles.size]) { append(segment) }
            append(PHRASE_GAP)
        }
    }
