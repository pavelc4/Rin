package com.rin.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rin.RootHelper
import com.rin.terminal.TerminalSession
import com.rin.ui.theme.RinSectionLabel
import com.rin.ui.theme.RinSans
import com.rin.ui.theme.RinSheet
import com.rin.ui.theme.itemShapeFor
import com.rin.ui.theme.monetCardColor
import com.rin.ui.theme.monetTonalButtonColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val shells = listOf("fish", "zsh", "bash", "mksh")

@Composable
fun SessionDialog(
    sessions: List<TerminalSession>,
    activeIndex: Int,
    onDismiss: () -> Unit,
    onSwitchSession: (Int) -> Unit,
    onCreateSession: () -> Unit,
    onCreateRootSession: () -> Unit,
    onRemoveSession: (Int) -> Unit,
    onRenameSession: (Int, String) -> Unit,
    shell: String = "fish",
    onSelectShell: (String) -> Unit = {},
) {
    var editingIndex by remember { mutableStateOf(-1) }
    var editingText by remember { mutableStateOf("") }
    var shellMenuExpanded by remember { mutableStateOf(false) }
    var rootError by remember { mutableStateOf<String?>(null) }
    var isCheckingRoot by remember { mutableStateOf(false) }
    val editFocusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(editingIndex) {
        if (editingIndex >= 0) {
            editFocusRequester.requestFocus()
            keyboard?.show()
        }
    }

    fun finishEdit(save: Boolean) {
        if (save && editingIndex >= 0 && editingText.isNotBlank()) {
            onRenameSession(editingIndex, editingText.trim())
        }
        editingIndex = -1
        editingText = ""
        keyboard?.hide()
    }

    RinSheet(
        onDismissRequest = {
            if (editingIndex >= 0) finishEdit(true) else onDismiss()
        },
    ) {
        val tapInteraction = remember { MutableInteractionSource() }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .clickable(
                    interactionSource = tapInteraction,
                    indication = null,
                ) {
                    if (editingIndex >= 0) finishEdit(true)
                }
                .padding(horizontal = 22.dp)
                .padding(top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Sessions",
                    style = MaterialTheme.typography.headlineSmall,
                    fontFamily = RinSans,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "${sessions.size} running · hold to rename · swipe right to remove",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                sessions.forEachIndexed { index, session ->
                    val shape = itemShapeFor(index, sessions.size)
                    val isEditing = index == editingIndex
                    if (isEditing) {
                        key(session.engineHandle, session.name) {
                        SessionRow(
                            session = session,
                            isActive = index == activeIndex,
                            shape = shape,
                            editing = true,
                            editText = editingText,
                            onEditTextChange = { editingText = it },
                            onSaveEdit = { finishEdit(true) },
                            onCancelEdit = { finishEdit(false) },
                            editFocusRequester = editFocusRequester,
                            onClick = {},
                            onLongClick = {},
                            onDelete = {},
                        )
                        }
                    } else {
                        key(session.engineHandle, session.name) {
                            SwipeToRemoveBox(
                                onRemove = { onRemoveSession(index) },
                                shape = shape,
                                enabled = editingIndex < 0,
                            ) {
                                SessionRow(
                                    session = session,
                                    isActive = index == activeIndex,
                                    shape = shape,
                                    editing = false,
                                    editText = "",
                                    onEditTextChange = {},
                                    onSaveEdit = {},
                                    onCancelEdit = {},
                                    editFocusRequester = editFocusRequester,
                                    onClick = {
                                        if (editingIndex >= 0) {
                                            finishEdit(true)
                                        } else {
                                            onSwitchSession(index)
                                            onDismiss()
                                        }
                                    },
                                    onLongClick = {
                                        if (editingIndex >= 0) finishEdit(true)
                                        editingIndex = index
                                        editingText = session.name
                                    },
                                    onDelete = { onRemoveSession(index) },
                                )
                            }
                        }
                    }
                }
            }

            RinSectionLabel("DEFAULT SHELL", modifier = Modifier.padding(top = 2.dp))
            val arrowRotation by animateFloatAsState(
                targetValue = if (shellMenuExpanded) 180f else 0f,
                label = "ShellArrowRotation",
            )
            Surface(
                onClick = { shellMenuExpanded = !shellMenuExpanded },
                shape = RoundedCornerShape(22.dp),
                color = monetCardColor(tintRatio = 0.16f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.size(40.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Terminal,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Shell for new sessions",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = shell,
                            style = MaterialTheme.typography.titleMedium,
                            fontFamily = RinSans,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    Icon(
                        imageVector = Icons.Rounded.ArrowDropDown,
                        contentDescription = if (shellMenuExpanded) "Collapse shell list" else "Expand shell list",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.rotate(arrowRotation),
                    )
                }
            }

            AnimatedVisibility(visible = shellMenuExpanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 3.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    shells.forEachIndexed { index, name ->
                        val selected = name == shell
                        Surface(
                            onClick = {
                                onSelectShell(name)
                                shellMenuExpanded = false
                            },
                            shape = itemShapeFor(index, shells.size, outerCorner = 22.dp, innerCorner = 6.dp),
                            color = if (selected) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                monetCardColor(tintRatio = 0.16f)
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = name,
                                    fontFamily = RinSans,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = {
                        rootError = null
                        onCreateSession()
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f).height(48.dp),
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 12.dp),
                ) {
                    Text("New Session", fontFamily = RinSans, fontWeight = FontWeight.Bold, maxLines = 1)
                }
                FilledTonalButton(
                    onClick = {
                        if (isCheckingRoot) return@FilledTonalButton
                        rootError = null
                        isCheckingRoot = true
                        scope.launch {
                            val granted = withContext(Dispatchers.IO) { RootHelper.isRootAvailable() }
                            isCheckingRoot = false
                            if (granted) {
                                onCreateRootSession()
                                onDismiss()
                            } else {
                                rootError = "Root not granted"
                            }
                        }
                    },
                    enabled = !isCheckingRoot,
                    modifier = Modifier.weight(1f).height(48.dp),
                    shape = RoundedCornerShape(24.dp),
                    colors = monetTonalButtonColors(),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                ) {
                    Icon(Icons.Rounded.Terminal, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isCheckingRoot) "Checking…" else "Root",
                        fontFamily = RinSans,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
            }

            rootError?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = RinSans,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SessionRow(
    session: TerminalSession,
    isActive: Boolean,
    shape: RoundedCornerShape,
    editing: Boolean,
    editText: String,
    onEditTextChange: (String) -> Unit,
    onSaveEdit: () -> Unit,
    onCancelEdit: () -> Unit,
    editFocusRequester: FocusRequester,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onDelete: () -> Unit,
) {
    val container = if (isActive) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        monetCardColor(tintRatio = 0.16f)
    }
    val content = if (isActive) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Surface(
        shape = shape,
        color = container,
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = { if (!editing) onClick() },
                onLongClick = { if (!editing) onLongClick() },
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (isActive) {
                    MaterialTheme.colorScheme.primary
                } else {
                    lerp(
                        MaterialTheme.colorScheme.primaryContainer,
                        MaterialTheme.colorScheme.surfaceContainerHigh,
                        0.2f,
                    )
                },
                modifier = Modifier.size(42.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Terminal,
                        contentDescription = null,
                        tint = if (isActive) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        },
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            if (editing) {
                BasicTextField(
                    value = editText,
                    onValueChange = onEditTextChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.titleMedium.copy(
                        fontFamily = RinSans,
                        fontWeight = FontWeight.Bold,
                        color = content,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { onSaveEdit() }),
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(editFocusRequester),
                    decorationBox = { innerTextField ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (editText.isEmpty()) {
                                Text(
                                    text = "Session name",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontFamily = RinSans,
                                    fontWeight = FontWeight.Bold,
                                    color = content.copy(alpha = 0.45f),
                                )
                            }
                            innerTextField()
                        }
                    },
                )
                Spacer(modifier = Modifier.width(8.dp))
            } else {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    Text(
                        text = session.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontFamily = RinSans,
                        fontWeight = FontWeight.Bold,
                        color = content,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = when {
                            isActive -> "Active session"
                            session.isRoot -> "Root shell · tap to switch"
                            else -> "Tap to switch"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = content.copy(alpha = 0.72f),
                        maxLines = 1,
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
            }
        }
    }
}
