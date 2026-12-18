package com.rin.terminal

import android.content.Context
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import com.rin.RinLib
import com.rin.data.RinPrefs
import com.rin.RootHelper
import com.rin.permission.StoragePermissionHelper


class SessionManager(
    private val context: Context,
    private val homeDir: String,
    private val username: String
) {
    val sessions = mutableStateListOf<TerminalSession>()
    val activeIndexState = mutableIntStateOf(0)

    val activeIndex: Int get() = activeIndexState.intValue

    val activeSession: TerminalSession?
        get() = sessions.getOrNull(activeIndexState.intValue)

    private val prefix: String get() = context.filesDir.absolutePath

    private fun resolveShell(): String {
        val name = RinPrefs.defaultShell(context)
        if (name !in setOf("fish", "zsh", "bash", "mksh")) return "/system/bin/sh"

        val candidate = java.io.File(context.filesDir, "usr/bin/$name")
        return if (candidate.canExecute()) candidate.absolutePath else "/system/bin/sh"
    }

    fun createSession(asRoot: Boolean = false): TerminalSession {
        val rootAvailable = asRoot && RootHelper.isRootAvailable()
        val hasPermission = if (StoragePermissionHelper.isStoragePermissionGranted(context)) 1 else 0
        val shellPath = resolveShell()

        val handle = if (rootAvailable) {
            val suPath = RootHelper.getSuPath() ?: "su"
            RinLib.createRootEngine(
                80, 24, 14.0f,
                homeDir,
                username,
                hasPermission,
                suPath,
                prefix,
                shellPath
            )
        } else {
            RinLib.createEngine(
                80, 24, 14.0f,
                homeDir,
                username,
                hasPermission,
                prefix,
                shellPath
            )
        }

        val namePrefix = if (rootAvailable) "Root" else "Session"
        var n = 1
        while (sessions.any { it.name == "$namePrefix $n" }) n++
        val session = TerminalSession(
            name = "$namePrefix $n",
            engineHandle = handle,
            isRoot = rootAvailable
        )
        sessions.add(session)
        activeIndexState.intValue = sessions.size - 1
        return session
    }

    fun switchSession(index: Int) {
        if (index in sessions.indices) {
            activeIndexState.intValue = index
        }
    }

    fun removeSession(index: Int) {
        if (index !in sessions.indices) return
        val session = sessions[index]

        if (session.engineHandle != 0L) {
            RinLib.destroyEngine(session.engineHandle)
        }
        sessions.removeAt(index)

        if (sessions.isEmpty()) {
            createSession()
        } else {
            activeIndexState.intValue = activeIndexState.intValue.coerceIn(0, sessions.size - 1)
        }
    }

    fun renameSession(index: Int, newName: String) {
        if (index in sessions.indices) {
            sessions[index] = sessions[index].copy(name = newName)
        }
    }

    fun destroyAll() {
        sessions.forEach { session ->
            if (session.engineHandle != 0L) {
                RinLib.destroyEngine(session.engineHandle)
            }
        }
        sessions.clear()
    }

    val sessionCount: Int get() = sessions.size
}
