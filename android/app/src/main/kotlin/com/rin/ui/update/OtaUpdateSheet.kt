package com.rin.ui.update

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rin.data.update.OtaState
import com.rin.data.update.OtaUpdateManager
import com.rin.data.update.formatBytes
import com.rin.ui.components.ExpressiveTypoHeroCard
import com.rin.ui.theme.ExpTitleTypography
import com.rin.ui.theme.RinSectionLabel
import com.rin.ui.theme.RinSheet
import com.rin.ui.theme.RinSans
import com.rin.ui.theme.monetCardColor
import com.rin.ui.theme.monetTonalButtonColors
import com.rin.ui.theme.openUrl
import kotlinx.coroutines.launch

@Composable
fun OtaUpdateSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val manager = remember { OtaUpdateManager(context) }
    val installed = remember { manager.installedVersion() }
    var state by remember { mutableStateOf<OtaState>(OtaState.Checking) }
    var checkKey by remember { mutableStateOf(0) }

    LaunchedEffect(checkKey) {
        state = OtaState.Checking
        state = manager.checkForUpdates()
    }

    fun startInstall(release: com.rin.data.update.RinRelease) {
        val asset = release.apk ?: return
        scope.launch {
            state = OtaState.Downloading(0f, 0L, asset.sizeBytes)
            val result = manager.downloadApk(asset, release.sha256) { fraction, downloaded, total ->
                state = OtaState.Downloading(fraction, downloaded, total)
            }
            state = result.fold(
                onSuccess = { file ->
                    if (manager.installApk(file)) {
                        OtaState.InstallerOpened
                    } else {
                        OtaState.DownloadFailed("Unable to launch Android package installer.")
                    }
                },
                onFailure = { err ->
                    OtaState.DownloadFailed(err.message ?: "Download failed")
                },
            )
        }
    }

    RinSheet(
        onDismissRequest = {
            if (state !is OtaState.Downloading) onDismiss()
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 22.dp)
                .padding(top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            ExpressiveTypoHeroCard(
                topKineticText = "RIN TERMINAL | RIN TERMINAL | RIN TERMINAL",
                bottomKineticText = "RIN TERMINAL | RIN TERMINAL | RIN TERMINAL",
            ) {
                Text(
                    text = "Updates",
                    style = ExpTitleTypography.displayMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "Installed v$installed",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            AnimatedContent(
                targetState = state,
                contentKey = { it::class },
                transitionSpec = { fadeIn().togetherWith(fadeOut()) },
                label = "OtaStateTransition",
            ) { current ->
                when (current) {
                    OtaState.Checking -> CheckingCard()
                    is OtaState.UpToDate -> UpToDateCard(current.installedVersion)
                    is OtaState.CheckFailed -> ErrorCard(
                        title = "Check failed",
                        message = current.message,
                        primary = "Retry" to { checkKey++ },
                    )
                    is OtaState.DownloadFailed -> ErrorCard(
                        title = "Update interrupted",
                        message = current.message,
                        primary = "Retry check" to { checkKey++ },
                    )
                    is OtaState.Available -> AvailableCard(
                        release = current.release,
                        onInstall = { startInstall(current.release) },
                        onOpenGitHub = { openUrl(context, current.release.htmlUrl) },
                    )
                    is OtaState.Downloading -> DownloadingCard(current)
                    OtaState.InstallerOpened -> InstallerOpenedCard()
                }
            }

            if (state !is OtaState.Downloading) {
                FilledTonalButton(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(24.dp),
                    colors = monetTonalButtonColors(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                ) {
                    Text("Done", fontFamily = RinSans, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun CheckingCard() {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = monetCardColor(tintRatio = 0.16f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 3.dp)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Checking for updates",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "Looking at GitHub Releases (pavelc4/Rin)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun UpToDateCard(installedVersion: String) {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = monetCardColor(tintRatio = 0.18f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "LATEST",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = "You're up to date",
                style = ExpTitleTypography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = "Rin v$installedVersion is the latest release.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ErrorCard(title: String, message: String, primary: Pair<String, () -> Unit>) {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.ErrorOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.size(24.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }
            FilledTonalButton(
                onClick = primary.second,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.height(44.dp),
            ) {
                Text(primary.first, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun AvailableCard(
    release: com.rin.data.update.RinRelease,
    onInstall: () -> Unit,
    onOpenGitHub: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = monetCardColor(tintRatio = 0.20f),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "UPDATE AVAILABLE",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = "v${release.version}",
                    style = ExpTitleTypography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                val apk = release.apk
                val meta = buildList {
                    if (apk != null && apk.sizeBytes > 0L) add(formatBytes(apk.sizeBytes))
                    if (apk != null) add(apk.name)
                }.joinToString(" · ")
                if (meta.isNotEmpty()) {
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        RinSectionLabel("RELEASE NOTES")
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .heightIn(max = 220.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
            ) {
                Text(
                    text = release.notes.ifBlank { "No release notes provided." },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (release.apk != null) {
            Button(
                onClick = onInstall,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
            ) {
                Text("Download & install", fontFamily = RinSans, fontWeight = FontWeight.Bold)
            }
        }
        FilledTonalButton(
            onClick = onOpenGitHub,
            shape = RoundedCornerShape(24.dp),
            colors = monetTonalButtonColors(),
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp),
        ) {
            Text("View on GitHub", fontFamily = RinSans, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun DownloadingCard(state: OtaState.Downloading) {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = monetCardColor(tintRatio = 0.18f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "DOWNLOADING",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
            )
            LinearProgressIndicator(
                progress = { state.progress },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "${(state.progress * 100).toInt()}%",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = if (state.total > 0L) {
                        "${formatBytes(state.downloaded)} / ${formatBytes(state.total)}"
                    } else {
                        formatBytes(state.downloaded)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun InstallerOpenedCard() {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = monetCardColor(tintRatio = 0.18f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.CheckCircle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(44.dp),
            )
            Text(
                text = "Package installer opened",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            Text(
                text = "Follow the system prompt to finish installing Rin.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}
