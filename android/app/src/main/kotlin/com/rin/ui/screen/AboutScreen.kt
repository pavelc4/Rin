package com.rin.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.SystemUpdateAlt
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rin.data.update.OtaUpdateManager
import com.rin.ui.components.ExpressiveTypoHeroCard
import com.rin.ui.components.RinActionRow
import com.rin.ui.components.RinStackedScreen
import com.rin.ui.components.SectionHeader
import com.rin.ui.theme.RinSans
import com.rin.ui.theme.itemShapeFor

private val StackPillShape = androidx.compose.foundation.shape.RoundedCornerShape(10.dp)

@Composable
fun AboutScreen(
    onBack: () -> Unit,
    onOpenUpdate: () -> Unit,
    onOpenProject: () -> Unit,
    onShowHelp: () -> Unit,
    onOpenLogs: () -> Unit,
    onOpenSupport: () -> Unit,
) {
    val context = LocalContext.current
    val version = remember(context) { OtaUpdateManager(context).installedVersion() }

    RinStackedScreen(
        title = "About Rin",
        subtitle = "Version, project info, contributors, and support.",
        onBack = onBack,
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
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item(key = "hero") {
                AboutHeroCard(
                    installedVersion = version,
                    onCheckUpdates = onOpenUpdate,
                )
            }

            item(key = "explore_header") {
                SectionHeader(
                    title = "Explore",
                    subtitle = "Project details, contributors, and command reference.",
                )
            }
            item(key = "explore_group") {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    RinActionRow(
                        title = "About Project",
                        subtitle = "Story, license, docs, contributors, and maintainer",
                        icon = Icons.Rounded.Info,
                        shape = itemShapeFor(0, 3),
                        onClick = onOpenProject,
                    )
                    RinActionRow(
                        title = "Commands & shortcuts",
                        subtitle = "rpkg and basic shell command reference",
                        icon = Icons.AutoMirrored.Rounded.HelpOutline,
                        shape = itemShapeFor(1, 3),
                        onClick = onShowHelp,
                    )
                    RinActionRow(
                        title = "App Logs",
                        subtitle = "Recent app-scoped log entries",
                        icon = Icons.Rounded.BugReport,
                        shape = itemShapeFor(2, 3),
                        onClick = onOpenLogs,
                    )
                }
            }

            item(key = "support_header") {
                SectionHeader(
                    title = "Support",
                    subtitle = "Help fuel ongoing development and updates.",
                )
            }
            item(key = "support_row") {
                RinActionRow(
                    title = "Support Development",
                    subtitle = "Donate, sponsor, or star the repository",
                    icon = Icons.Rounded.Favorite,
                    shape = itemShapeFor(0, 1),
                    onClick = onOpenSupport,
                )
            }
        }
    }
}

@Composable
private fun AboutHeroCard(
    installedVersion: String,
    onCheckUpdates: () -> Unit,
) {
    val chipColor = lerp(
        MaterialTheme.colorScheme.primaryContainer,
        MaterialTheme.colorScheme.surfaceContainerHigh,
        0.22f,
    )
    ExpressiveTypoHeroCard(
        topKineticText = "RIN TERMINAL | RIN TERMINAL | RIN TERMINAL",
        bottomKineticText = "RIN TERMINAL | RIN TERMINAL | RIN TERMINAL",
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Rin Terminal",
                style = MaterialTheme.typography.headlineMedium,
                fontFamily = RinSans,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
            ) {
                Text(
                    text = "v$installedVersion",
                    style = MaterialTheme.typography.labelLarge,
                    fontFamily = RinSans,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }
        }

        Text(
            text = "Fast native Android terminal emulator with a Rust VT core and the rpkg package manager.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (tag in listOf("Rust", "Kotlin", "Compose", "JNI")) {
                Surface(shape = StackPillShape, color = chipColor) {
                    Text(
                        text = tag,
                        style = MaterialTheme.typography.labelMedium,
                        fontFamily = RinSans,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(2.dp))

        Button(
            onClick = onCheckUpdates,
            shape = CircleShape,
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.SystemUpdateAlt,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "Check for Updates",
                style = MaterialTheme.typography.labelLarge,
                fontFamily = RinSans,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
            )
        }
    }
}
