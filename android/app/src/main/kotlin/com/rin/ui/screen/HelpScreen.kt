package com.rin.ui.screen

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rin.ui.components.RinStackedScreen
import com.rin.ui.theme.RinSectionLabel
import com.rin.ui.theme.itemShapeFor
import com.rin.ui.theme.monetCardColor

data class CommandHelp(
    val command: String,
    val description: String,
    val category: String
)

private val helpCommands = listOf(
    CommandHelp(
        command = "rpkg -Sy",
        description = "Sync package database from repository",
        category = "Package Management"
    ),
    CommandHelp(
        command = "rpkg -S <package>",
        description = "Install a package (e.g., rpkg -S vim)",
        category = "Package Management"
    ),
    CommandHelp(
        command = "rpkg -Syu",
        description = "Sync database and upgrade all packages",
        category = "Package Management"
    ),
    CommandHelp(
        command = "rpkg -Su",
        description = "Upgrade all installed packages",
        category = "Package Management"
    ),
    CommandHelp(
        command = "rpkg -Ss <query>",
        description = "Search for packages (e.g., rpkg -Ss python)",
        category = "Package Management"
    ),
    CommandHelp(
        command = "rpkg -Sf <package>",
        description = "Force reinstall a package",
        category = "Package Management"
    ),
    CommandHelp(
        command = "rpkg -R <package>",
        description = "Remove/uninstall a package",
        category = "Package Management"
    ),
    CommandHelp(
        command = "rpkg -Q",
        description = "List all installed packages",
        category = "Package Management"
    ),
    CommandHelp(
        command = "ls",
        description = "List directory contents",
        category = "Basic Commands"
    ),
    CommandHelp(
        command = "ls -la",
        description = "List all files with details",
        category = "Basic Commands"
    ),
    CommandHelp(
        command = "cd <directory>",
        description = "Change directory (e.g., cd /sdcard)",
        category = "Basic Commands"
    ),
    CommandHelp(
        command = "cd ~",
        description = "Go to home directory",
        category = "Basic Commands"
    ),
    CommandHelp(
        command = "pwd",
        description = "Print current working directory",
        category = "Basic Commands"
    ),
    CommandHelp(
        command = "cat <file>",
        description = "Display file contents",
        category = "Basic Commands"
    ),
    CommandHelp(
        command = "mkdir <directory>",
        description = "Create new directory",
        category = "Basic Commands"
    ),
    CommandHelp(
        command = "rm <file>",
        description = "Remove file",
        category = "Basic Commands"
    ),
    CommandHelp(
        command = "rm -rf <directory>",
        description = "Remove directory recursively",
        category = "Basic Commands"
    ),
    CommandHelp(
        command = "cp <source> <dest>",
        description = "Copy file or directory",
        category = "Basic Commands"
    ),
    CommandHelp(
        command = "mv <source> <dest>",
        description = "Move or rename file",
        category = "Basic Commands"
    ),
    CommandHelp(
        command = "clear",
        description = "Clear terminal screen",
        category = "Basic Commands"
    ),
    CommandHelp(
        command = "echo <text>",
        description = "Print text to terminal",
        category = "Basic Commands"
    ),
    CommandHelp(
        command = "exit",
        description = "Exit current session",
        category = "Terminal Control"
    ),
    CommandHelp(
        command = "help",
        description = "Show this help dialog",
        category = "Terminal Control"
    )
)

@Composable
fun HelpScreen(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val clipboardManager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    RinStackedScreen(
        title = "Help",
        subtitle = "Commands & shortcuts — tap any command to copy.",
        onBack = onDismiss,
    ) {
        val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 16.dp,
                bottom = navBottom + 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            helpCommands.groupBy { it.category }.forEach { (category, commands) ->
                item(key = "header-$category") {
                    Spacer(modifier = Modifier.height(8.dp))
                    RinSectionLabel(category.uppercase())
                    Spacer(modifier = Modifier.height(2.dp))
                }
                itemsIndexed(
                    items = commands,
                    key = { _, cmd -> cmd.command },
                ) { index, cmd ->
                    CommandItem(
                        command = cmd,
                        shapeIndex = index,
                        shapeTotal = commands.size,
                        onCopy = {
                            clipboardManager.setPrimaryClip(ClipData.newPlainText("command", cmd.command))
                            Toast.makeText(context, "Copied: ${cmd.command}", Toast.LENGTH_SHORT).show()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun CommandItem(
    command: CommandHelp,
    shapeIndex: Int,
    shapeTotal: Int,
    onCopy: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onCopy),
        shape = itemShapeFor(shapeIndex, shapeTotal, outerCorner = 22.dp, innerCorner = 6.dp),
        color = monetCardColor(tintRatio = 0.12f),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = command.command,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = command.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                imageVector = Icons.Rounded.ContentCopy,
                contentDescription = "Copy command",
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
