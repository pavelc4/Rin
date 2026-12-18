package com.rin.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.LocalCafe
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.rin.data.update.GITHUB_SPONSORS_URL
import com.rin.data.update.KOFI_SUPPORT_URL
import com.rin.data.update.RIN_REPO_URL
import com.rin.ui.theme.ExpTitleTypography
import com.rin.ui.theme.RinSans
import com.rin.ui.theme.RinSheet
import com.rin.ui.theme.itemShapeFor
import com.rin.ui.theme.monetTonalButtonColors
import com.rin.ui.theme.openUrl

private enum class SupportSheetPage { PROMPT, DONATE }

@Composable
fun SupportSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var page by remember { mutableStateOf(SupportSheetPage.PROMPT) }

    RinSheet(onDismissRequest = onDismiss) {
        AnimatedContent(
            targetState = page,
            transitionSpec = { fadeIn().togetherWith(fadeOut()) },
            label = "SupportSheetPageTransition",
        ) { current ->
            when (current) {
                SupportSheetPage.PROMPT -> SupportPromptPage(
                    onDonateClick = { page = SupportSheetPage.DONATE },
                    onStarClick = {
                        openUrl(context, RIN_REPO_URL)
                        onDismiss()
                    },
                    onSnooze = onDismiss,
                )
                SupportSheetPage.DONATE -> SupportDonatePage(
                    onOpenUrl = { url ->
                        openUrl(context, url)
                        onDismiss()
                    },
                    onBack = { page = SupportSheetPage.PROMPT },
                )
            }
        }
    }
}

@Composable
private fun SupportPromptPage(
    onDonateClick: () -> Unit,
    onStarClick: () -> Unit,
    onSnooze: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)
            .padding(top = 8.dp, bottom = 20.dp),
    ) {
        ExpressiveTypoHeroCard(
            topKineticText = "RIN TERMINAL | RIN TERMINAL | RIN TERMINAL",
            bottomKineticText = "RIN TERMINAL | RIN TERMINAL | RIN TERMINAL",
            stageContainerColor = MaterialTheme.colorScheme.primaryContainer,
            stageContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ) {
            Text(
                text = "Support Dev",
                style = ExpTitleTypography.displayMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = "Rin is free and open source. Star the repo or buy a coffee if it helps your terminal.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Spacer(modifier = Modifier.height(24.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(
                onClick = onDonateClick,
                shape = CircleShape,
                contentPadding = PaddingValues(horizontal = 12.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Favorite,
                    contentDescription = null,
                    modifier = Modifier.width(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Donate",
                    fontFamily = RinSans,
                    fontWeight = FontWeight.Bold,
                )
            }
            FilledTonalButton(
                onClick = onStarClick,
                shape = RoundedCornerShape(24.dp),
                colors = monetTonalButtonColors(),
                contentPadding = PaddingValues(horizontal = 12.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Star,
                    contentDescription = null,
                    modifier = Modifier.width(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Star GitHub",
                    fontFamily = RinSans,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        FilledTonalButton(
            onClick = onSnooze,
            shape = RoundedCornerShape(24.dp),
            colors = monetTonalButtonColors(),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
        ) {
            Text(
                text = "Maybe later",
                fontFamily = RinSans,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun SupportDonatePage(
    onOpenUrl: (String) -> Unit,
    onBack: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)
            .padding(top = 8.dp, bottom = 24.dp),
    ) {
        ExpressiveTypoHeroCard(
            topKineticText = "RIN TERMINAL | RIN TERMINAL | RIN TERMINAL",
            bottomKineticText = "RIN TERMINAL | RIN TERMINAL | RIN TERMINAL",
            stageContainerColor = lerp(
                MaterialTheme.colorScheme.primaryContainer,
                MaterialTheme.colorScheme.secondaryContainer,
                0.30f,
            ),
            stageContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ) {
            Text(
                text = "Thank You!",
                style = ExpTitleTypography.displayMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = "Choose a platform to support ongoing updates and development.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Spacer(modifier = Modifier.height(18.dp))

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            RinActionRow(
                title = "Support on Ko-fi",
                subtitle = "Buy a coffee to support ongoing development",
                icon = Icons.Rounded.LocalCafe,
                shape = itemShapeFor(0, 2),
                onClick = { onOpenUrl(KOFI_SUPPORT_URL) },
            )
            RinActionRow(
                title = "GitHub Sponsors",
                subtitle = "Sponsor Rin directly on GitHub",
                icon = Icons.Rounded.Favorite,
                shape = itemShapeFor(1, 2),
                badgeShape = RoundedCornerShape(14.dp),
                badgeColor = lerp(
                    MaterialTheme.colorScheme.primaryContainer,
                    MaterialTheme.colorScheme.secondaryContainer,
                    0.40f,
                ),
                onClick = { onOpenUrl(GITHUB_SPONSORS_URL) },
            )
        }

        Spacer(modifier = Modifier.height(20.dp))

        FilledTonalButton(
            onClick = onBack,
            shape = RoundedCornerShape(24.dp),
            colors = monetTonalButtonColors(),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
        ) {
            Text(
                text = "Back",
                fontFamily = RinSans,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}
