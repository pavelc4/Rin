package com.rin.ui.screen

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.rin.data.RinPrefs
import com.rin.ui.theme.ExpTitleTypography
import com.rin.ui.theme.RinSans
import com.rin.ui.theme.monetCardColor
import com.rin.ui.theme.monetTonalButtonColors
import kotlin.math.roundToInt

enum class SetupStep { Welcome, Username, Storage, Done }

@Composable
fun SetupScreen(
    onComplete: (String) -> Unit,
    onRequestStorage: ((Boolean) -> Unit) -> Unit = {},
    onCheckStorage: () -> Boolean = { false },
) {
    var currentStep by remember { mutableStateOf(SetupStep.Welcome) }
    var username by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var isRequestingStorage by remember { mutableStateOf(false) }
    val context = LocalContext.current

    BackHandler(enabled = currentStep != SetupStep.Welcome) {
        currentStep = when (currentStep) {
            SetupStep.Done -> SetupStep.Storage
            SetupStep.Storage -> SetupStep.Username
            SetupStep.Username -> SetupStep.Welcome
            SetupStep.Welcome -> SetupStep.Welcome
        }
        error = null
    }

    fun submitUsername() {
        if (username.length >= 3) {
            RinPrefs.saveUsername(context, username)
            error = null
            currentStep = SetupStep.Storage
        } else {
            error = "At least 3 characters"
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, currentStep) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME &&
                currentStep == SetupStep.Storage &&
                onCheckStorage()
            ) {
                isRequestingStorage = false
                error = null
                currentStep = SetupStep.Done
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val steps = SetupStep.entries
    val pageIndex = steps.indexOf(currentStep)
    val isNextEnabled = currentStep != SetupStep.Username || username.length >= 3

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            SetupBottomBar(
                currentPage = pageIndex,
                pageCount = steps.size,
                isNextButtonEnabled = isNextEnabled,
                onNextClicked = {
                    when (currentStep) {
                        SetupStep.Welcome -> currentStep = SetupStep.Username
                        SetupStep.Username -> submitUsername()
                        SetupStep.Storage -> Unit
                        SetupStep.Done -> onComplete(username)
                    }
                },
                onFinishClicked = { onComplete(username) },
            )
        },
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            AnimatedContent(
                targetState = currentStep,
                transitionSpec = {
                    if (targetState.ordinal > initialState.ordinal) {
                        (slideInHorizontally { it } + fadeIn(tween(400)))
                            .togetherWith(slideOutHorizontally { -it } + fadeOut(tween(400)))
                    } else {
                        (slideInHorizontally { -it } + fadeIn(tween(400)))
                            .togetherWith(slideOutHorizontally { it } + fadeOut(tween(400)))
                    }
                },
                label = "SetupStepTransition",
            ) { step ->
                when (step) {
                    SetupStep.Welcome -> WelcomeContent()
                    SetupStep.Username -> UsernameContent(
                        username = username,
                        error = error,
                        onUsernameChange = {
                            username = it.lowercase().filter { c -> c.isLetterOrDigit() || c == '_' }
                            error = null
                        },
                        onDone = ::submitUsername,
                    )

                    SetupStep.Storage -> StorageContent(
                        isRequesting = isRequestingStorage,
                        error = error,
                        onGrant = {
                            isRequestingStorage = true
                            error = null
                            onRequestStorage { granted ->
                                isRequestingStorage = false
                                if (granted) {
                                    currentStep = SetupStep.Done
                                } else {
                                    error = "Permission not granted yet. Try again."
                                }
                            }
                        },
                    )

                    SetupStep.Done -> DoneContent(username = username)
                }
            }
        }
    }
}

@Composable
private fun SetupHeader(title: String, subtitle: String) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.padding(top = 8.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.displayMedium.copy(
                fontFamily = RinSans,
                fontWeight = FontWeight.Bold,
                fontSize = 34.sp,
                lineHeight = 1.12.em,
            ),
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun WelcomeContent() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        SetupHeader(
            title = "Rin Terminal",
            subtitle = "A fast, native terminal with its own package manager.",
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(250.dp),
            contentAlignment = Alignment.Center,
        ) {
            RinIconCollage(
                icons = listOf(
                    Icons.Rounded.Terminal,
                    Icons.Rounded.Bolt,
                    Icons.Rounded.Folder,
                    Icons.Rounded.Palette,
                    Icons.Rounded.Shield,
                ),
                height = 240.dp,
            )
        }

        Spacer(modifier = Modifier.height(12.dp))
    }
}

@Composable
private fun UsernameContent(
    username: String,
    error: String?,
    onUsernameChange: (String) -> Unit,
    onDone: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        SetupHeader(
            title = "Pick your name",
            subtitle = "It shows up in your prompt and shell environment.",
        )

        Spacer(modifier = Modifier.height(24.dp))

        Surface(
            shape = RoundedCornerShape(28.dp),
            color = monetCardColor(tintRatio = 0.25f),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "PROMPT PREVIEW",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "rin@${username.ifEmpty { "you" }}:~$ _",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(18.dp))

        OutlinedTextField(
            value = username,
            onValueChange = onUsernameChange,
            label = { Text("Username") },
            placeholder = { Text("your_name") },
            singleLine = true,
            isError = error != null,
            supportingText = error?.let { { Text(it, color = MaterialTheme.colorScheme.error) } },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onDone() }),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = MaterialTheme.colorScheme.primary,
                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            ),
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun StorageContent(
    isRequesting: Boolean,
    error: String?,
    onGrant: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        SetupHeader(
            title = "Storage access",
            subtitle = "Rin needs storage access to manage files, install packages, and run builds.",
        )

        Spacer(modifier = Modifier.height(24.dp))

        Surface(
            shape = RoundedCornerShape(28.dp),
            color = monetCardColor(tintRatio = 0.18f),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                StorageInfoRow(
                    icon = Icons.Rounded.Folder,
                    title = "File manager access",
                    subtitle = "Read and write files in shared storage",
                )
                StorageInfoRow(
                    icon = Icons.Rounded.Shield,
                    title = "Package manager support",
                    subtitle = "Required by rpkg and external commands",
                )
            }
        }

        Spacer(modifier = Modifier.height(22.dp))

        Button(
            onClick = onGrant,
            enabled = !isRequesting,
            shape = RoundedCornerShape(28.dp),
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 14.dp),
            colors = monetTonalButtonColors(),
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp),
        ) {
            if (isRequesting) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = "Waiting for permission",
                    fontFamily = RinSans,
                    fontWeight = FontWeight.Bold,
                )
            } else {
                Text(
                    text = "Grant storage access",
                    fontFamily = RinSans,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        if (error != null) {
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = error,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun StorageInfoRow(icon: ImageVector, title: String, subtitle: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.size(46.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun DoneContent(username: String) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        SetupHeader(
            title = "You're all set",
            subtitle = "Rin Terminal is ready. Let's open a shell.",
        )

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier.size(width = 280.dp, height = 230.dp),
                contentAlignment = Alignment.BottomCenter,
            ) {
                val pedestalColor = MaterialTheme.colorScheme.surfaceContainerHigh
                Canvas(
                    modifier = Modifier
                        .width(280.dp)
                        .height(56.dp)
                        .align(Alignment.BottomCenter)
                ) {
                    drawOval(
                        color = pedestalColor,
                        topLeft = Offset(0f, 0f),
                        size = Size(size.width, size.height),
                    )
                }
                Surface(
                    shape = RoundedCornerShape(44.dp),
                    color = monetCardColor(tintRatio = 0.40f),
                    tonalElevation = 4.dp,
                    shadowElevation = 6.dp,
                    modifier = Modifier
                        .padding(bottom = 24.dp)
                        .size(164.dp)
                        .graphicsLayer { rotationZ = -8f },
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Terminal,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(84.dp),
                        )
                    }
                }
            }
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp),
        ) {
            Text(
                text = "Welcome, $username",
                style = MaterialTheme.typography.titleMedium.copy(
                    fontFamily = RinSans,
                    fontWeight = FontWeight.Bold,
                ),
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "You can change your shell any time from the session sheet.",
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SetupBottomBar(
    currentPage: Int,
    pageCount: Int,
    onNextClicked: () -> Unit,
    onFinishClicked: () -> Unit,
    isNextButtonEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val morphSpec = tween<Float>(600, easing = FastOutSlowInEasing)
    val rotationSpec = tween<Float>(900, easing = FastOutSlowInEasing)
    val targetShape = when (currentPage % 3) {
        0 -> listOf(50f, 50f, 50f, 50f)
        1 -> listOf(26f, 26f, 26f, 26f)
        else -> listOf(18f, 50f, 18f, 50f)
    }
    val topStart by animateFloatAsState(targetShape[0], morphSpec, label = "TopStart")
    val topEnd by animateFloatAsState(targetShape[1], morphSpec, label = "TopEnd")
    val bottomStart by animateFloatAsState(targetShape[2], morphSpec, label = "BottomStart")
    val bottomEnd by animateFloatAsState(targetShape[3], morphSpec, label = "BottomEnd")
    val rotation by animateFloatAsState(currentPage * 360f, rotationSpec, label = "Rotation")

    var errorTrigger by remember { mutableIntStateOf(0) }
    var shakeX by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(errorTrigger) {
        if (errorTrigger > 0) {
            repeat(2) {
                shakeX = -10f
                kotlinx.coroutines.delay(40)
                shakeX = 10f
                kotlinx.coroutines.delay(40)
            }
            shakeX = 0f
            kotlinx.coroutines.delay(1000)
            errorTrigger = 0
        }
    }

    val isLastPage = currentPage == pageCount - 1
    val isPrimaryEnabled = isNextButtonEnabled
    val isErrorActive = errorTrigger > 0
    val density = LocalDensity.current

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(topStart = 36.dp, topEnd = 36.dp),
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 22.dp, vertical = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AnimatedContent(
                targetState = currentPage,
                modifier = Modifier.weight(1f),
                transitionSpec = {
                    if (targetState > initialState) {
                        (slideInVertically { it } + fadeIn()).togetherWith(slideOutVertically { -it } + fadeOut())
                    } else {
                        (slideInVertically { -it } + fadeIn()).togetherWith(slideOutVertically { it } + fadeOut())
                    }
                },
                label = "StepTextAnimation",
            ) { page ->
                if (page == 0) {
                    Text(
                        text = "Let's go",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                } else {
                    Text(
                        text = "Step $page of ${pageCount - 1}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            val containerColor = when {
                isErrorActive -> MaterialTheme.colorScheme.errorContainer
                !isPrimaryEnabled -> MaterialTheme.colorScheme.surfaceContainerHighest
                else -> MaterialTheme.colorScheme.primaryContainer
            }
            val contentColor = when {
                isErrorActive -> MaterialTheme.colorScheme.onErrorContainer
                !isPrimaryEnabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f)
                else -> MaterialTheme.colorScheme.onPrimaryContainer
            }
            val dynamicShape = RoundedCornerShape(
                topStartPercent = topStart.roundToInt(),
                topEndPercent = topEnd.roundToInt(),
                bottomStartPercent = bottomStart.roundToInt(),
                bottomEndPercent = bottomEnd.roundToInt(),
            )

            Surface(
                onClick = {
                    if (isPrimaryEnabled) {
                        if (isLastPage) onFinishClicked() else onNextClicked()
                    } else {
                        errorTrigger++
                    }
                },
                shape = dynamicShape,
                color = containerColor,
                contentColor = contentColor,
                modifier = Modifier
                    .offset { IntOffset(with(density) { shakeX.dp.roundToPx() }, 0) }
                    .size(width = 84.dp, height = 56.dp)
                    .rotate(rotation),
            ) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    AnimatedContent(
                        modifier = Modifier.rotate(-rotation),
                        targetState = when {
                            isErrorActive -> 2
                            !isLastPage -> 0
                            else -> 1
                        },
                        transitionSpec = {
                            (scaleIn(spring(dampingRatio = Spring.DampingRatioMediumBouncy)) + fadeIn())
                                .togetherWith(scaleOut() + fadeOut())
                        },
                        label = "AnimatedFabIcon",
                    ) { iconState ->
                        when (iconState) {
                            2 -> Icon(Icons.Rounded.Close, contentDescription = "Not ready", modifier = Modifier.size(26.dp))
                            0 -> Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = "Next", modifier = Modifier.size(26.dp))
                            else -> Icon(Icons.Rounded.Check, contentDescription = "Finish", modifier = Modifier.size(26.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RinIconCollage(icons: List<ImageVector>, height: Dp = 190.dp) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
    ) {
        val minDim = minOf(180.dp, maxHeight)
        val primary = MaterialTheme.colorScheme.primary
        val secondary = MaterialTheme.colorScheme.secondary
        val tertiary = MaterialTheme.colorScheme.tertiary
        val onSurface = MaterialTheme.colorScheme.onSurfaceVariant

        val placements = listOf(
            CollagePlacement(minDim * 0.72f, secondary, Alignment.Center, -12f, RoundedCornerShape(24.dp), 0.dp, 0.dp),
            CollagePlacement(minDim * 0.42f, onSurface, Alignment.TopStart, 16f, CircleShape, 18.dp, 6.dp),
            CollagePlacement(minDim * 0.44f, primary, Alignment.BottomEnd, 8f, CircleShape, (-18).dp, (-6).dp),
            CollagePlacement(minDim * 0.48f, tertiary, Alignment.TopEnd, -18f, RoundedCornerShape(20.dp), (-22).dp, 8.dp),
            CollagePlacement(minDim * 0.38f, secondary, Alignment.BottomStart, 12f, RoundedCornerShape(18.dp), 24.dp, (-8).dp),
        )

        icons.take(5).forEachIndexed { index, icon ->
            val cfg = placements[index]
            if (index == 0) {
                Box(
                    modifier = Modifier
                        .size(cfg.size)
                        .align(cfg.align)
                        .offset(cfg.offsetX, cfg.offsetY)
                        .graphicsLayer { rotationZ = cfg.rotation }
                        .padding(14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = cfg.color,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            } else {
                Surface(
                    modifier = Modifier
                        .size(cfg.size)
                        .align(cfg.align)
                        .offset(cfg.offsetX, cfg.offsetY)
                        .graphicsLayer { rotationZ = cfg.rotation },
                    shape = cfg.shape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    tonalElevation = 4.dp,
                    shadowElevation = 2.dp,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(14.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = cfg.color,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
    }
}

private data class CollagePlacement(
    val size: Dp,
    val color: androidx.compose.ui.graphics.Color,
    val align: Alignment,
    val rotation: Float,
    val shape: Shape,
    val offsetX: Dp,
    val offsetY: Dp,
)
