package com.rin

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toArgb
import com.rin.permission.StoragePermissionHelper
import com.rin.service.TerminalSessionService
import com.rin.terminal.SessionManager
import com.rin.ui.screen.SetupScreen
import com.rin.ui.screen.TerminalScreen
import com.rin.ui.screen.getStoredUsername
import com.rin.ui.theme.RinTheme
import java.io.File

class MainActivity : ComponentActivity() {

    private var terminalService: TerminalSessionService? = null
    private var serviceBound = false

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as TerminalSessionService.LocalBinder
            terminalService = binder.service
            serviceBound = true
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            terminalService = null
            serviceBound = false
        }
    }

    private fun getOrCreateSessionManager(
        homeDir: String,
        currentUser: String
    ): SessionManager {
        terminalService?.let { service ->
            service.sessionManager?.let { return it }
        }
        val sm = SessionManager(
            context = this,
            homeDir = homeDir,
            username = currentUser
        )
        terminalService?.sessionManager = sm
        return sm
    }

    private fun installPrebuiltBinaries() {
        val binDir = File(filesDir, "usr/bin").also { it.mkdirs() }
        val rpkgBin = File(binDir, "rpkg")
        val nativeDir = applicationInfo.nativeLibraryDir
        val nativeLib = File(nativeDir, "librpkg_cli.so")

        if (nativeLib.exists()) {
            rpkgBin.delete()
            try {
                android.system.Os.symlink(nativeLib.absolutePath, rpkgBin.absolutePath)
                Log.i("Rin", "Symlinked librpkg_cli.so to rpkg")
            } catch (e: Exception) {
                Log.e("Rin", "Failed to symlink rpkg: ${e.message}")
            }
        } else {
            Log.w("Rin", "Native library librpkg_cli.so not found in $nativeDir")
        }

        // Cleanup old rpkg-real symlink from previous wrapper-based setup
        val rpkgReal = File(binDir, "rpkg-real")
        if (rpkgReal.exists()) {
            rpkgReal.delete()
            Log.i("Rin", "Cleaned up old rpkg-real symlink")
        }

        // Install rin-perm-storage
        val permStorageScript = File(binDir, "rin-perm-storage")
        val prefix = filesDir.absolutePath
        permStorageScript.writeText("""
            #!/system/bin/sh
            PERM_FILE="$prefix/.storage_permission"
            REQUEST_FILE="$prefix/.rin_request_perm"

            if [ -f "${'$'}PERM_FILE" ]; then
                exit 0
            fi

            echo ""
            echo "\033[36m  ____  _       \033[0m"
            echo "\033[36m |  _ \(_)_ __  \033[0m"
            echo "\033[36m | |_) | | '_ \ \033[0m"
            echo "\033[36m |  _ <| | | | |\033[0m"
            echo "\033[36m |_| \_\_|_| |_|\033[0m"
            echo ""
            echo "\033[33mRequesting storage permission...\033[0m"
            echo "\033[90mPlease grant access in the system dialog.\033[0m"
            echo ""

            # Signal Kotlin layer to show permission dialog
            echo "request" > "${'$'}REQUEST_FILE"

            # Poll for result (max 60 seconds)
            COUNTER=0
            while [ ${'$'}COUNTER -lt 120 ]; do
                if [ -f "${'$'}PERM_FILE" ]; then
                    echo "\033[32m✓ Storage permission granted!\033[0m"
                    echo "\033[33mYou can now use rpkg commands.\033[0m"
                    echo ""
                    rm -f "${'$'}REQUEST_FILE"
                    exit 0
                fi
                sleep 0.5
                COUNTER=${'$'}((COUNTER + 1))
            done

            echo "\033[31m✗ Permission request timed out.\033[0m"
            echo "\033[33mPlease try again: rin-perm-storage\033[0m"
            echo ""
            rm -f "${'$'}REQUEST_FILE"
            exit 1
        """.trimIndent() + "\n")
        permStorageScript.setExecutable(true)
        Log.i("Rin", "Installed rin-perm-storage script")
    }

    private fun installShellConfigs(homeDir: File, user: String) {
        val prefix = filesDir.absolutePath
        File(prefix, "tmp").mkdirs()
        File(prefix, "usr/lib").mkdirs()
        File(prefix, "etc").mkdirs()

        val env = """
            export PATH="$prefix/usr/bin:/system/bin:/system/xbin:/system/sbin:${'$'}PATH"
            export LD_LIBRARY_PATH="$prefix/usr/lib:${'$'}{LD_LIBRARY_PATH:-}"
            export PREFIX="$prefix"
            export TMPDIR="$prefix/tmp"
            [ -n "${'$'}USER" ] || USER="$user"
            export USER
        """.trimIndent()

        val prompt = """
            _rin_prompt() {
                local pwd_display="${'$'}PWD"
                if [ "${'$'}PWD" = "${'$'}HOME" ]; then
                    pwd_display="~"
                elif [ "${'$'}{PWD#${'$'}HOME/}" != "${'$'}PWD" ]; then
                    pwd_display="~/${'$'}{PWD#${'$'}HOME/}"
                fi

                if [ "${'$'}(id -u)" = "0" ]; then
                    printf '\033[31mroot\033[0m@rin-%s:\033[34m%s\033[0m# ' "${'$'}USER" "${'$'}pwd_display"
                else
                    printf 'rin@%s:\033[34m%s\033[0m${'$'} ' "${'$'}USER" "${'$'}pwd_display"
                fi
            }
        """.trimIndent()

        val permGuard = """
            if [ ! -f "$prefix/.storage_permission" ]; then
                rin-perm-storage
            fi
        """.trimIndent()

        fun writeIfMissing(file: File, body: String) {
            if (!file.exists()) {
                file.parentFile?.mkdirs()
                file.writeText(body + "\n")
            }
        }

        val posixBody = """
            $env

            $prompt

            PS1='${'$'}(_rin_prompt)'

            $permGuard
        """.trimIndent()

        writeIfMissing(File(homeDir, ".mkshrc"), posixBody)
        writeIfMissing(File(homeDir, ".bashrc"), posixBody)
        writeIfMissing(File(homeDir, ".zshrc"), posixBody)

        writeIfMissing(File(homeDir, ".config/fish/config.fish"), """
            set -gx PATH $prefix/usr/bin ${'$'}PATH
            set -gx LD_LIBRARY_PATH $prefix/usr/lib ${'$'}LD_LIBRARY_PATH
            set -gx PREFIX $prefix
            set -gx TMPDIR $prefix/tmp

            function fish_prompt
                set -l pwd (prompt_pwd)
                if test (id -u) -eq 0
                    printf '\033[31mroot\033[0m@rin-%s:\033[34m%s\033[0m# ' ${'$'}USER ${'$'}pwd
                else
                    printf 'rin@%s:\033[34m%s\033[0m${'$'} ' ${'$'}USER ${'$'}pwd
                end
            end

            function fish_greeting
            end

            if not test -f $prefix/.storage_permission
                rin-perm-storage
            end
        """.trimIndent())
    }

    private fun startTerminalService() {        val intent = Intent(this, TerminalSessionService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
        bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        installPrebuiltBinaries()
        installShellConfigs(
            filesDir.resolve("home").also { it.mkdirs() },
            getStoredUsername(this) ?: "user"
        )
        startTerminalService()

        setContent {
            var username by remember { mutableStateOf(getStoredUsername(this)) }

            RinTheme {
                val surfaceColor = MaterialTheme.colorScheme.surface.toArgb()
                SideEffect {
                    window.statusBarColor = surfaceColor
                    window.navigationBarColor = surfaceColor
                }
                if (username == null) {
                    SetupScreen(
                        onComplete = { name ->
                            username = name
                        },
                        onRequestStorage = { callback ->
                            RinPermStorage.requestStoragePermission(this@MainActivity) { granted ->
                                if (granted) {
                                    val permFile = File(filesDir, ".storage_permission")
                                    permFile.writeText("granted")
                                }
                                callback(granted)
                            }
                        }
                    )
                } else {
                    val homeDir = filesDir.resolve("home").also { it.mkdirs() }
                    val currentUser = username ?: "user"

                    val sessionManager = remember {
                        getOrCreateSessionManager(
                            homeDir = homeDir.absolutePath,
                            currentUser = currentUser
                        )
                    }

                    // Create session only on cold start (not on config change / background return)
                    LaunchedEffect(Unit) {
                        if (sessionManager.sessions.isEmpty()) {
                            sessionManager.createSession()
                        }
                        terminalService?.updateNotification(sessionManager.sessionCount)
                    }

                    TerminalScreen(sessionManager = sessionManager)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val triggerFile = File(filesDir, ".rin_request_perm")
        if (triggerFile.exists()) {
            if (StoragePermissionHelper.hasSystemStoragePermission(this)) {
                StoragePermissionHelper.setStoragePermissionGranted(this, true)
                val permFile = File(filesDir, ".storage_permission")
                permFile.writeText("granted")
                triggerFile.delete()
                Log.i("Rin", "Storage permission detected on resume, marker written")
            }
        }
    }

    override fun onDestroy() {
        if (serviceBound) {
            unbindService(serviceConnection)
            serviceBound = false
        }
        super.onDestroy()
    }
    
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == RinPermStorage.REQUEST_CODE_STORAGE) {
            val granted = grantResults.isNotEmpty() && 
                         grantResults.all { it == android.content.pm.PackageManager.PERMISSION_GRANTED }
            if (granted) {
                StoragePermissionHelper.setStoragePermissionGranted(this, true)
                val permFile = File(filesDir, ".storage_permission")
                permFile.writeText("granted")
            }
        }
    }
}
