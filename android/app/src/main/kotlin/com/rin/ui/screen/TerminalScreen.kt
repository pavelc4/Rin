package com.rin.ui.screen

import android.app.Activity
import android.os.FileObserver
import android.view.View
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.rin.RinLib
import com.rin.RinPermStorage
import com.rin.permission.StoragePermissionHelper
import com.rin.terminal.SessionManager
import com.rin.ui.components.ExtraKeysBar
import com.rin.ui.components.SessionDialog
import com.rin.ui.components.TerminalSurface
import java.io.File

@Composable
fun TerminalScreen(
    sessionManager: SessionManager,
    modifier: Modifier = Modifier
) {
    var ctrlPressed by remember { mutableStateOf(false) }
    var keyRepeating by remember { mutableStateOf(false) }
    var terminalView by remember { mutableStateOf<View?>(null) }
    var showSessionDialog by remember { mutableStateOf(false) }

    val context = LocalContext.current
    var shellPref by remember {
        mutableStateOf(
            context.getSharedPreferences("rin_prefs", android.content.Context.MODE_PRIVATE)
                .getString("default_shell", "fish") ?: "fish"
        )
    }
    val activeSession = sessionManager.activeSession
    val engineHandle = activeSession?.engineHandle ?: 0L

    // FileObserver
    DisposableEffect(context) {
        val triggerFile = File(context.filesDir, ".rin_request_perm")
        val permFile = File(context.filesDir, ".storage_permission")
        triggerFile.delete()

        val observer = object : FileObserver(
            context.filesDir.absolutePath,
            CREATE or MODIFY or MOVED_TO
        ) {
            override fun onEvent(event: Int, path: String?) {
                if (path == ".rin_request_perm" && triggerFile.exists()) {
                    val activity = context as? Activity ?: return

                    if (RinPermStorage.checkAndUpdatePermissionStatus(activity)) {
                        permFile.writeText("granted")
                        triggerFile.delete()
                        return
                    }

                    RinPermStorage.requestStoragePermission(activity) { granted ->
                        if (granted) {
                            StoragePermissionHelper.setStoragePermissionGranted(context, true)
                            permFile.writeText("granted")
                        }
                    }
                }
            }
        }
        observer.startWatching()

        onDispose {
            observer.stopWatching()
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .systemBarsPadding()
            .imePadding()
    ) {
        TerminalSurface(
            engineHandle = engineHandle,
            ctrlPressed = ctrlPressed,
            cursorBlinkEnabled = !keyRepeating,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            onInput = { data ->
                if (engineHandle != 0L) {
                    RinLib.write(engineHandle, data)
                }
            },
            onViewReady = { view -> terminalView = view },
            onClose = {
                sessionManager.removeSession(sessionManager.activeIndex)
            }
        )

        ExtraKeysBar(
            onKeyPress = { code ->
                if (engineHandle != 0L) {
                    // Extra-key arrows must follow DECCKM like a real keyboard.
                    val payload = if (RinLib.hasApplicationCursorKeys(engineHandle) &&
                        code.length == 3 && code[0] == '\u001b' && code[1] == '[' &&
                        code[2] in "ABCDHF"
                    ) {
                        "\u001bO" + code[2]
                    } else {
                        code
                    }
                    RinLib.write(engineHandle, payload.toByteArray())
                    terminalView?.invalidate()
                }
            },
            onCtrlToggle = { active ->
                ctrlPressed = active
            },
            onPaste = {
                val clipboardManager = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                val clip = clipboardManager.primaryClip
                if (clip != null && clip.itemCount > 0) {
                    val text = clip.getItemAt(0).text?.toString()
                    if (text != null && engineHandle != 0L) {
                        val payload = if (RinLib.isBracketedPaste(engineHandle)) {
                            "\u001b[200~$text\u001b[201~"
                        } else {
                            text
                        }
                        RinLib.write(engineHandle, payload.toByteArray())
                        terminalView?.invalidate()
                    }
                }
            },
            onRepeatStateChange = { repeating ->
                keyRepeating = repeating
            },
            sessionName = activeSession?.name ?: "No Session",
            onSessionButtonClick = { showSessionDialog = true },
            modifier = Modifier.fillMaxWidth()
        )
    }

    if (showSessionDialog) {
        SessionDialog(
            sessions = sessionManager.sessions,
            activeIndex = sessionManager.activeIndex,
            onDismiss = { showSessionDialog = false },
            onSwitchSession = { index ->
                sessionManager.switchSession(index)
            },
            onCreateSession = {
                sessionManager.createSession()
            },
            onCreateRootSession = {
                sessionManager.createSession(asRoot = true)
            },
            onRemoveSession = { index ->
                sessionManager.removeSession(index)
            },
            onRenameSession = { index, newName ->
                sessionManager.renameSession(index, newName)
            },
            shell = shellPref,
            onSelectShell = { name ->
                shellPref = name
                context.getSharedPreferences("rin_prefs", android.content.Context.MODE_PRIVATE)
                    .edit().putString("default_shell", name).apply()
            }
        )
    }
}
