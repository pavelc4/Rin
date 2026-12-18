package com.rin.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Gavel
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rin.data.AboutRepository
import com.rin.data.Contributor
import com.rin.data.OwnerInfo
import com.rin.data.update.RIN_REPO_URL
import com.rin.ui.components.AvatarImage
import com.rin.ui.components.RinActionRow
import com.rin.ui.components.RinStackedScreen
import com.rin.ui.components.SectionHeader
import com.rin.ui.theme.RinSans
import com.rin.ui.theme.itemShapeFor
import com.rin.ui.theme.monetCardColor
import com.rin.ui.theme.openUrl
import kotlinx.coroutines.async

private const val LICENSE_URL = "https://github.com/pavelc4/Rin/blob/main/LICENSE"
private const val DOCS_URL = "https://github.com/pavelc4/Rin#readme"
private val StackPillShape = RoundedCornerShape(10.dp)
private val AboutCardShape = RoundedCornerShape(24.dp)

@Composable
fun AboutProjectScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var owner by remember { mutableStateOf(AboutRepository.defaultOwner) }
    var org by remember { mutableStateOf(AboutRepository.defaultOrg) }
    var contributors by remember { mutableStateOf<List<Contributor>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var isLoadingContributors by remember { mutableStateOf(true) }
    var isExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val ownerJob = async { AboutRepository.fetchOwner() }
        val orgJob = async { AboutRepository.fetchOrg() }
        val contributorsJob = async { AboutRepository.fetchContributors() }
        owner = ownerJob.await()
        isLoading = false
        org = orgJob.await()
        contributors = AboutRepository.filterContributors(contributorsJob.await())
        isLoadingContributors = false
    }

    RinStackedScreen(
        title = "About Project",
        subtitle = "Story, license, docs, and maintainer.",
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
            item(key = "story") {
                ProjectStoryCard()
            }

            item(key = "project_header") {
                SectionHeader(
                    title = "Project & Docs",
                    subtitle = "License, documentation, and source repository.",
                )
            }
            item(key = "project_group") {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    RinActionRow(
                        title = "MIT License",
                        subtitle = "Free & Open Source Software",
                        icon = Icons.Rounded.Gavel,
                        shape = itemShapeFor(0, 3),
                        onClick = { openUrl(context, LICENSE_URL) },
                    )
                    RinActionRow(
                        title = "Documentation",
                        subtitle = "Terminal and package manager guide",
                        icon = Icons.AutoMirrored.Rounded.MenuBook,
                        shape = itemShapeFor(1, 3),
                        badgeShape = CircleShape,
                        badgeColor = lerp(
                            MaterialTheme.colorScheme.primaryContainer,
                            MaterialTheme.colorScheme.secondaryContainer,
                            0.35f,
                        ),
                        onClick = { openUrl(context, DOCS_URL) },
                    )
                    RinActionRow(
                        title = "GitHub Repository",
                        subtitle = "Inspect source code, issues, and release history",
                        icon = Icons.Rounded.Code,
                        shape = itemShapeFor(2, 3),
                        onClick = { openUrl(context, RIN_REPO_URL) },
                    )
                }
            }

            item(key = "maintainer_header") {
                SectionHeader(
                    title = "Maintainer",
                    subtitle = "The people and community behind Rin.",
                )
            }
            item(key = "maintainer_card") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MaintainerCard(
                        owner = owner,
                        isLoading = isLoading,
                        badge = "MAINTAINER",
                        onClick = { openUrl(context, owner.htmlUrl) },
                    )
                    MaintainerCard(
                        owner = org,
                        isLoading = isLoading,
                        badge = "ORG",
                        onClick = { openUrl(context, org.htmlUrl) },
                    )
                }
            }

            item(key = "contributors_header") {
                SectionHeader(
                    title = "Contributors",
                    subtitle = "Collaborators and contributors to the project.",
                )
            }
            item(key = "contributors_block") {
                ContributorsBlock(
                    contributors = contributors,
                    isLoading = isLoadingContributors,
                    isExpanded = isExpanded,
                    onToggleExpand = { isExpanded = !isExpanded },
                    onContributorClick = { openUrl(context, it) },
                )
            }
        }
    }
}

@Composable
private fun ContributorsBlock(
    contributors: List<Contributor>,
    isLoading: Boolean,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
    onContributorClick: (String) -> Unit,
) {
    when {
        isLoading -> {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = monetCardColor(tintRatio = 0.16f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 20.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = "Fetching contributors…",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = RinSans,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        contributors.isEmpty() -> {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = monetCardColor(tintRatio = 0.16f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "No other contributors found yet.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
        else -> {
            val visible = if (isExpanded) contributors else contributors.take(3)
            val showToggle = contributors.size > 3
            val totalCount = visible.size + (if (showToggle) 1 else 0)
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                visible.forEachIndexed { index, contributor ->
                    ContributorCard(
                        contributor = contributor,
                        shape = itemShapeFor(index, totalCount),
                        onClick = { onContributorClick(contributor.htmlUrl) },
                    )
                }
                if (showToggle) {
                    Surface(
                        onClick = onToggleExpand,
                        shape = itemShapeFor(visible.size, totalCount),
                        color = monetCardColor(tintRatio = 0.22f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = if (isExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (isExpanded) "Show Less" else "View All (${contributors.size}) Contributors",
                                style = MaterialTheme.typography.labelLarge,
                                fontFamily = RinSans,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ContributorCard(
    contributor: Contributor,
    shape: RoundedCornerShape,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = shape,
        color = monetCardColor(tintRatio = 0.16f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            AvatarImage(
                url = contributor.avatarUrl,
                fallbackInitial = contributor.login.take(1).uppercase(),
                modifier = Modifier.size(44.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "@${contributor.login}",
                    style = MaterialTheme.typography.titleMedium,
                    fontFamily = RinSans,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = contributor.role,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
            ) {
                Text(
                    text = "${contributor.contributions} contrib.",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = RinSans,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun ProjectStoryCard() {
    val chipColor = lerp(
        MaterialTheme.colorScheme.primaryContainer,
        MaterialTheme.colorScheme.surfaceContainerHigh,
        0.22f,
    )
    Surface(
        shape = AboutCardShape,
        color = monetCardColor(tintRatio = 0.22f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "Rin Terminal",
                style = MaterialTheme.typography.titleLarge,
                fontFamily = RinSans,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = "An Android terminal emulator with a Rust VT core, a thin JNI bridge, and rpkg: a package manager that installs Termux .deb packages into an app-private prefix without root.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (tag in listOf("Rust core", "Kotlin UI", "Compose", "rpkg")) {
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
        }
    }
}

@Composable
private fun MaintainerCard(
    owner: OwnerInfo,
    isLoading: Boolean,
    badge: String,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = AboutCardShape,
        color = monetCardColor(tintRatio = 0.22f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            AvatarImage(
                url = owner.avatarUrl,
                fallbackInitial = owner.login.take(1).uppercase(),
                modifier = Modifier.size(48.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = if (isLoading) "Loading..." else owner.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontFamily = RinSans,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = owner.bio,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
            ) {
                Text(
                    text = badge,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = RinSans,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }
    }
}
