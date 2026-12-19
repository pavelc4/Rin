package com.rin

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.rin.data.RinLog
import com.rin.data.RinPrefs
import com.rin.permission.StoragePermissionHelper
import com.rin.service.TerminalSessionService
import com.rin.terminal.SessionManager
import com.rin.terminal.StarshipConfig
import com.rin.ui.screen.SetupScreen
import com.rin.ui.screen.TerminalScreen
import com.rin.ui.theme.RinTheme
import com.rin.ui.theme.rinColorScheme
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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
                RinLog.i("Rin", "Symlinked librpkg_cli.so to rpkg")
            } catch (e: Exception) {
                RinLog.e("Rin", "Failed to symlink rpkg: ${e.message}")
            }
        } else {
            RinLog.w("Rin", "Native library librpkg_cli.so not found in $nativeDir")
        }

        // Cleanup old rpkg-real symlink from previous wrapper-based setup
        val rpkgReal = File(binDir, "rpkg-real")
        if (rpkgReal.exists()) {
            rpkgReal.delete()
            RinLog.i("Rin", "Cleaned up old rpkg-real symlink")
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
        RinLog.i("Rin", "Installed rin-perm-storage script")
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
            export STARSHIP_CONFIG="${'$'}HOME/.config/starship.toml"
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

        val aliases = """
            if command -v eza >/dev/null 2>&1; then
                alias ls='eza --icons --group-directories-first'
                alias l='eza -lh --icons --group-directories-first'
                alias ll='eza -lah --icons --group-directories-first'
                alias lt='eza --tree --level=2 --icons'
            fi
        """.trimIndent()

        val permGuard = """
            if [ ! -f "$prefix/.storage_permission" ]; then
                rin-perm-storage
            fi
        """.trimIndent()

        val configVersion = "# rin-config-v3"

        // App-managed rc files: rewrite if missing or generated by an older
        // version, so user edits made after that version survive later launches.
        fun writeConfig(file: File, body: String) {
            if (file.exists() && file.readText().contains(configVersion)) return
            file.parentFile?.mkdirs()
            file.writeText("$configVersion\n$body\n")
        }

        fun posixBody(starshipInit: String?): String = """
            $env

            $aliases

            $prompt

            ${
                if (starshipInit != null) """
            if command -v starship >/dev/null 2>&1; then
                eval "${'$'}(starship init $starshipInit)"
            else
                PS1='${'$'}(_rin_prompt)'
            fi
                """.trimIndent()
                else "PS1='${'$'}(_rin_prompt)'"
            }

            $permGuard
        """.trimIndent()

        writeConfig(File(homeDir, ".mkshrc"), posixBody(null))
        writeConfig(File(homeDir, ".bashrc"), posixBody("bash"))
        writeConfig(File(homeDir, ".zshrc"), posixBody("zsh"))

        writeConfig(File(homeDir, ".config/fish/config.fish"), """
            set -gx PATH $prefix/usr/bin ${'$'}PATH
            set -gx LD_LIBRARY_PATH $prefix/usr/lib ${'$'}LD_LIBRARY_PATH
            set -gx PREFIX $prefix
            set -gx TMPDIR $prefix/tmp
            set -gx STARSHIP_CONFIG ${'$'}HOME/.config/starship.toml

            function fish_greeting
            end

            if command -q eza
                alias ls 'eza --icons --group-directories-first'
                alias l 'eza -lh --icons --group-directories-first'
                alias ll 'eza -lah --icons --group-directories-first'
                alias lt 'eza --tree --level=2 --icons'
            end

            if not test -f $prefix/.storage_permission
                rin-perm-storage
            end

            if command -q starship
                starship init fish | source
            else
                function fish_prompt
                    set -l pwd (prompt_pwd)
                    if test (id -u) -eq 0
                        printf '\033[31mroot\033[0m@rin-%s:\033[34m%s\033[0m# ' ${'$'}USER ${'$'}pwd
                    else
                        printf 'rin@%s:\033[34m%s\033[0m${'$'} ' ${'$'}USER ${'$'}pwd
                    end
                end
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

    private fun syncStoragePermissionMarker() {
        if (StoragePermissionHelper.hasSystemStoragePermission(this)) {
            StoragePermissionHelper.setStoragePermissionGranted(this, true)
            File(filesDir, ".storage_permission").writeText("granted")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        RinLog.init(this)
        RinLog.i("App", "Rin started")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        installPrebuiltBinaries()
        syncStoragePermissionMarker()
        val homeDir = filesDir.resolve("home").also { it.mkdirs() }
        installShellConfigs(homeDir, RinPrefs.username(this) ?: "user")
        val darkTheme = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES
        StarshipConfig.write(homeDir, rinColorScheme(this, darkTheme), RinPrefs.username(this) ?: "user")
        startTerminalService()

        setContent {
            var username by remember { mutableStateOf(RinPrefs.username(this)) }

            RinTheme {
                val scheme = MaterialTheme.colorScheme
                LaunchedEffect(scheme, username) {
                    withContext(Dispatchers.IO) {
                        StarshipConfig.write(homeDir, scheme, username ?: "user")
                    }
                }
                if (username == null) {
                    SetupScreen(
                        onComplete = { name ->
                            RinLog.i("Setup", "Username set: $name")
                            username = name
                        },
                        onRequestStorage = { callback ->
                            RinPermStorage.requestStoragePermission(this@MainActivity) { granted ->
                                if (granted) syncStoragePermissionMarker()
                                callback(granted)
                            }
                        },
                        onCheckStorage = {
                            val granted = StoragePermissionHelper.hasSystemStoragePermission(this@MainActivity)
                            if (granted) syncStoragePermissionMarker()
                            granted
                        }
                    )
                } else {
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
        syncStoragePermissionMarker()
        val triggerFile = File(filesDir, ".rin_request_perm")
        if (triggerFile.exists()) {
            if (StoragePermissionHelper.hasSystemStoragePermission(this)) {
                StoragePermissionHelper.setStoragePermissionGranted(this, true)
                val permFile = File(filesDir, ".storage_permission")
                permFile.writeText("granted")
                triggerFile.delete()
                RinLog.i("Rin", "Storage permission detected on resume, marker written")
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
