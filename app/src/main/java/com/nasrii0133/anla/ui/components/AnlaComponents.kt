package com.nasrii0133.anla.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.WorkspacePremium
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nasrii0133.anla.R
import com.nasrii0133.anla.document.DocumentType
import com.nasrii0133.anla.document.ExtractionMethod
import com.nasrii0133.anla.navigation.BottomNavigationItem
import com.nasrii0133.anla.quota.DocumentFeatureRightsSnapshot
import com.nasrii0133.anla.quota.DocumentQuotaState
import com.nasrii0133.anla.quota.FeatureRightDisplayStatus
import com.nasrii0133.anla.subscription.EntitlementQuotaUiState
import com.nasrii0133.anla.subscription.PlanTier
import com.nasrii0133.anla.tts.TtsPlaybackState
import com.nasrii0133.anla.tts.TtsUiState
import com.nasrii0133.anla.ui.theme.AnlaIconSize
import com.nasrii0133.anla.ui.theme.AnlaRadius
import com.nasrii0133.anla.ui.theme.AnlaThemeTokens

object AnlaSpacing {
    val Xs = 4.dp
    val Sm = 8.dp
    val Md = 12.dp
    val Lg = 16.dp
    val Xl = 24.dp
    val Xxl = 32.dp
}

object AnlaCorners {
    val Sm = 12.dp
    val Md = 16.dp
    val Lg = 22.dp
}

@Composable
fun AnlaBottomBar(
    currentRoute: String?,
    onSelectTab: (BottomNavigationItem) -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val ext = AnlaThemeTokens.colors
    Column {
        HorizontalDivider(thickness = 1.dp, color = ext.subtleBorder)
        NavigationBar(
            containerColor = colorScheme.surface,
            contentColor = colorScheme.onSurface,
            tonalElevation = 0.dp
        ) {
            BottomNavigationItem.entries.forEach { item ->
                val selected = currentRoute == item.route
                val label = stringResource(item.labelRes)
                NavigationBarItem(
                    selected = selected,
                    onClick = { onSelectTab(item) },
                    icon = {
                        Icon(
                            imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                            contentDescription = label
                        )
                    },
                    label = {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = colorScheme.primary,
                        selectedTextColor = colorScheme.primary,
                        indicatorColor = colorScheme.primaryContainer,
                        unselectedIconColor = colorScheme.onSurfaceVariant,
                        unselectedTextColor = colorScheme.onSurfaceVariant
                    )
                )
            }
        }
    }
}

@Composable
fun AnlaTopBar(
    title: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    trailingContent: (@Composable () -> Unit)? = null
) {
    val colorScheme = MaterialTheme.colorScheme
    val ext = AnlaThemeTokens.colors
    Surface(
        color = colorScheme.surface,
        tonalElevation = 0.dp
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = AnlaSpacing.Md, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (onBack != null) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .size(48.dp)
                            .semantics { contentDescription = "Önceki ekrana geri dön" }
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.action_back),
                            tint = colorScheme.onBackground
                        )
                    }
                    Spacer(modifier = Modifier.width(AnlaSpacing.Xs))
                } else {
                    Spacer(modifier = Modifier.width(AnlaSpacing.Sm))
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge,
                        color = colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { heading() }
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (trailingContent != null) {
                    Spacer(modifier = Modifier.width(AnlaSpacing.Sm))
                    trailingContent()
                }
            }
            HorizontalDivider(thickness = 1.dp, color = ext.subtleBorder)
        }
    }
}

@Composable
fun AnlaActionCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accentContainerColor: Color = MaterialTheme.colorScheme.primaryContainer,
    accentContentColor: Color = MaterialTheme.colorScheme.primary,
    enabled: Boolean = true,
    showChevron: Boolean = true
) {
    val colorScheme = MaterialTheme.colorScheme
    val ext = AnlaThemeTokens.colors
    Card(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp),
        shape = RoundedCornerShape(AnlaRadius.Lg),
        colors = CardDefaults.cardColors(
            containerColor = colorScheme.surface
        ),
        border = BorderStroke(1.dp, ext.subtleBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AnlaSpacing.Lg, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(AnlaRadius.Sm))
                    .background(accentContainerColor),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accentContentColor,
                    modifier = Modifier.size(AnlaIconSize.Lg)
                )
            }

            Spacer(modifier = Modifier.width(AnlaSpacing.Md))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = colorScheme.onBackground,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (showChevron) {
                Spacer(modifier = Modifier.width(AnlaSpacing.Sm))
                Icon(
                    imageVector = Icons.Outlined.ChevronRight,
                    contentDescription = null,
                    tint = colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(AnlaIconSize.Md)
                )
            }
        }
    }
}

@Composable
fun AnlaQuotaCard(
    quotaState: DocumentQuotaState,
    onInspectPremium: () -> Unit,
    modifier: Modifier = Modifier,
    entitlementState: EntitlementQuotaUiState = EntitlementQuotaUiState.fromLegacyQuotaState(quotaState),
    onRetryQuota: (() -> Unit)? = null
) {
    val colorScheme = MaterialTheme.colorScheme
    val ext = AnlaThemeTokens.colors
    val isProPlan = entitlementState.activePlan == PlanTier.PRO
    val isPlusPlan = entitlementState.activePlan == PlanTier.PLUS
    val maxDocs = entitlementState.totalDocuments.coerceAtLeast(1)
    val remaining = entitlementState.remainingDocuments.coerceIn(0, maxDocs)
    val targetProgress = when {
        entitlementState.isLoading -> 0f
        !entitlementState.hasVerifiedQuota -> 0f
        isProPlan -> 1f
        else -> entitlementState.progressFraction.coerceIn(0f, 1f)
    }
    val animatedProgress by animateFloatAsState(
        targetValue = targetProgress,
        animationSpec = tween(durationMillis = 280),
        label = "quotaProgress"
    )
    val isExhausted = !entitlementState.isLoading && !isProPlan && entitlementState.isQuotaExhausted

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(AnlaRadius.Lg),
        color = colorScheme.surface,
        border = BorderStroke(
            width = 1.dp,
            color = when {
                isExhausted || entitlementState.errorMessage != null -> colorScheme.error.copy(alpha = 0.55f)
                isProPlan -> ext.proAccent.copy(alpha = 0.45f)
                else -> ext.subtleBorder
            }
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AnlaSpacing.Lg)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = when {
                            isProPlan -> "ANLA Pro Planı"
                            isPlusPlan -> "ANLA Plus Aylık Hakkı"
                            else -> stringResource(R.string.quota_title)
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = when {
                            entitlementState.isLoading -> stringResource(R.string.quota_loading_title)
                            !entitlementState.hasVerifiedQuota -> stringResource(R.string.quota_unverified_title)
                            isProPlan -> "Sınırsız belge"
                            isPlusPlan -> "$remaining / $maxDocs aylık belge"
                            else -> "$remaining / $maxDocs belge"
                        },
                        style = MaterialTheme.typography.titleLarge,
                        color = colorScheme.onBackground
                    )
                }

                Surface(
                    onClick = onInspectPremium,
                    shape = RoundedCornerShape(AnlaRadius.Pill),
                    color = when {
                        isProPlan -> ext.proContainer
                        isPlusPlan -> colorScheme.primaryContainer
                        else -> colorScheme.surfaceVariant
                    },
                    border = if (!isProPlan && !isPlusPlan) {
                        BorderStroke(1.dp, colorScheme.primary.copy(alpha = 0.35f))
                    } else {
                        null
                    },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (isProPlan || isPlusPlan) {
                            Icon(
                                imageVector = Icons.Outlined.WorkspacePremium,
                                contentDescription = null,
                                tint = if (isProPlan) ext.onProContainer else colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        Text(
                            text = if (isProPlan || isPlusPlan) {
                                "Planı Yönet"
                            } else {
                                stringResource(R.string.action_inspect_premium)
                            },
                            style = MaterialTheme.typography.labelLarge,
                            color = when {
                                isProPlan -> ext.onProContainer
                                isPlusPlan -> colorScheme.onPrimaryContainer
                                else -> colorScheme.primary
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(AnlaSpacing.Md))

            if (entitlementState.isLoading) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(AnlaRadius.Pill)),
                    color = colorScheme.primary,
                    trackColor = colorScheme.surfaceVariant,
                    strokeCap = StrokeCap.Round
                )
            } else {
                LinearProgressIndicator(
                    progress = { animatedProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(AnlaRadius.Pill)),
                    color = when {
                        !entitlementState.hasVerifiedQuota || isExhausted -> colorScheme.error
                        isProPlan -> ext.proAccent
                        else -> colorScheme.primary
                    },
                    trackColor = colorScheme.surfaceVariant,
                    strokeCap = StrokeCap.Round,
                    drawStopIndicator = {}
                )
            }

            Spacer(modifier = Modifier.height(AnlaSpacing.Sm))

            Text(
                text = when {
                    entitlementState.isLoading -> stringResource(R.string.quota_loading_hint)
                    entitlementState.errorMessage != null -> entitlementState.errorMessage
                    isExhausted -> stringResource(R.string.quota_exhausted_hint)
                    else -> stringResource(R.string.quota_same_doc_hint)
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (entitlementState.errorMessage != null) {
                    colorScheme.error
                } else {
                    colorScheme.onSurfaceVariant
                }
            )

            if (entitlementState.errorMessage != null && onRetryQuota != null) {
                Spacer(modifier = Modifier.height(AnlaSpacing.Xs))
                TextButton(
                    onClick = onRetryQuota,
                    modifier = Modifier.heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = stringResource(R.string.quota_retry_action),
                        style = MaterialTheme.typography.labelLarge,
                        color = colorScheme.primary
                    )
                }
            }
        }
    }
}

@Composable
fun AnlaEmptyState(
    title: String,
    description: String,
    modifier: Modifier = Modifier,
    icon: ImageVector = Icons.Outlined.FolderOpen,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    val colorScheme = MaterialTheme.colorScheme
    val ext = AnlaThemeTokens.colors
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(AnlaRadius.Lg),
        colors = CardDefaults.cardColors(containerColor = colorScheme.surface),
        border = BorderStroke(1.dp, ext.subtleBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AnlaSpacing.Xl),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(AnlaRadius.Md))
                    .background(colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(AnlaIconSize.Xl)
                )
            }

            Spacer(modifier = Modifier.height(AnlaSpacing.Md))

            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = colorScheme.onBackground,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(AnlaSpacing.Xs))

            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )

            if (!actionLabel.isNullOrBlank() && onAction != null) {
                Spacer(modifier = Modifier.height(AnlaSpacing.Lg))
                Button(
                    onClick = onAction,
                    modifier = Modifier.heightIn(min = 48.dp),
                    shape = RoundedCornerShape(AnlaRadius.Pill),
                    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colorScheme.primary,
                        contentColor = colorScheme.onPrimary
                    )
                ) {
                    Text(
                        text = actionLabel,
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }
    }
}

@Composable
fun AnlaLoadingState(
    message: String,
    modifier: Modifier = Modifier,
    subtitle: String = "İşlem cihaz üzerinde güvenle yürütülüyor."
) {
    val colorScheme = MaterialTheme.colorScheme
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(AnlaRadius.Lg),
        colors = CardDefaults.cardColors(containerColor = colorScheme.surface),
        border = BorderStroke(1.dp, colorScheme.primary.copy(alpha = 0.35f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AnlaSpacing.Lg),
            verticalArrangement = Arrangement.spacedBy(AnlaSpacing.Md)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Md)
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(24.dp),
                    color = colorScheme.primary,
                    strokeWidth = 2.5.dp
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = message,
                        style = MaterialTheme.typography.titleSmall,
                        color = colorScheme.onBackground
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant
                    )
                }
            }
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(AnlaRadius.Pill)),
                color = colorScheme.primary,
                trackColor = colorScheme.surfaceVariant,
                strokeCap = StrokeCap.Round
            )
        }
    }
}

@Composable
fun AnlaErrorState(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    val colorScheme = MaterialTheme.colorScheme
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(AnlaRadius.Lg),
        colors = CardDefaults.cardColors(containerColor = colorScheme.errorContainer),
        border = BorderStroke(1.dp, colorScheme.error.copy(alpha = 0.25f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AnlaSpacing.Lg)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Outlined.ErrorOutline,
                    contentDescription = null,
                    tint = colorScheme.error,
                    modifier = Modifier.size(AnlaIconSize.Md)
                )
                Spacer(modifier = Modifier.width(AnlaSpacing.Sm))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = colorScheme.error
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = colorScheme.onErrorContainer
            )

            if (!actionLabel.isNullOrBlank() && onAction != null) {
                Spacer(modifier = Modifier.height(AnlaSpacing.Sm))
                TextButton(
                    onClick = onAction,
                    modifier = Modifier.heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = actionLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = colorScheme.error
                    )
                }
            }
        }
    }
}

@Composable
fun TtsControlSection(
    label: String,
    targetId: String,
    textToSpeak: String,
    ttsState: TtsUiState,
    onSpeak: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val ext = AnlaThemeTokens.colors
    val isThisTarget = ttsState.activeTargetId == targetId
    val isPlayingThis = isThisTarget && ttsState.playbackState == TtsPlaybackState.PLAYING
    val isPausedThis = isThisTarget && ttsState.playbackState == TtsPlaybackState.PAUSED
    val hasContent = textToSpeak.isNotBlank()

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(AnlaRadius.Md),
        color = colorScheme.surface,
        border = BorderStroke(1.dp, ext.subtleBorder)
    ) {
        Column(
            modifier = Modifier.padding(AnlaSpacing.Md)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.GraphicEq,
                        contentDescription = null,
                        tint = colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelLarge,
                        color = colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                val statusBadge = when {
                    isPlayingThis && ttsState.progressPercent > 0 ->
                        "Okunuyor (%${ttsState.progressPercent})"
                    isPlayingThis && ttsState.totalChunks > 1 ->
                        "Okunuyor (${ttsState.currentChunkNumber}/${ttsState.totalChunks})"
                    isPlayingThis -> "Okunuyor"
                    isPausedThis && ttsState.progressPercent > 0 ->
                        "Duraklatıldı (%${ttsState.progressPercent})"
                    isPausedThis && ttsState.totalChunks > 1 ->
                        "Duraklatıldı (${ttsState.currentChunkNumber}/${ttsState.totalChunks})"
                    isPausedThis -> "Duraklatıldı"
                    else -> ""
                }

                if (statusBadge.isNotEmpty()) {
                    AnlaStatusBadge(
                        text = statusBadge,
                        tone = if (isPlayingThis) AnlaBadgeTone.BRAND else AnlaBadgeTone.NEUTRAL
                    )
                }
            }

            Spacer(modifier = Modifier.height(AnlaSpacing.Sm))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Sm)
            ) {
                if (isPausedThis) {
                    Button(
                        onClick = onResume,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp),
                        shape = RoundedCornerShape(AnlaRadius.Sm),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colorScheme.primary,
                            contentColor = colorScheme.onPrimary
                        )
                    ) {
                        Text(
                            text = "Devam Et",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                } else {
                    Button(
                        onClick = onSpeak,
                        enabled = hasContent && !isPlayingThis,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp),
                        shape = RoundedCornerShape(AnlaRadius.Sm),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colorScheme.primary,
                            contentColor = colorScheme.onPrimary,
                            disabledContainerColor = colorScheme.primary.copy(alpha = 0.42f),
                            disabledContentColor = colorScheme.onPrimary
                        )
                    ) {
                        Text(
                            text = "Dinlet",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                OutlinedButton(
                    onClick = onPause,
                    enabled = isPlayingThis,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                    shape = RoundedCornerShape(AnlaRadius.Sm),
                    border = BorderStroke(
                        1.dp,
                        if (isPlayingThis) colorScheme.outline else ext.subtleBorder
                    ),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = colorScheme.surface,
                        contentColor = colorScheme.onBackground,
                        disabledContentColor = colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                    )
                ) {
                    Text(
                        text = "Duraklat",
                        style = MaterialTheme.typography.labelMedium
                    )
                }

                OutlinedButton(
                    onClick = onStop,
                    enabled = isPlayingThis || isPausedThis,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                    shape = RoundedCornerShape(AnlaRadius.Sm),
                    border = BorderStroke(
                        1.dp,
                        if (isPlayingThis || isPausedThis) colorScheme.outline else ext.subtleBorder
                    ),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = colorScheme.surface,
                        contentColor = colorScheme.onBackground,
                        disabledContentColor = colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                    )
                ) {
                    Text(
                        text = "Durdur",
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }

            if (!ttsState.errorMessage.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(AnlaSpacing.Sm))
                Text(
                    text = ttsState.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = colorScheme.error
                )
            }
        }
    }
}

@Composable
fun DocumentFeatureRightsCard(
    snapshot: DocumentFeatureRightsSnapshot,
    documentType: DocumentType?,
    extractionMethod: ExtractionMethod?,
    aiMaintenanceActive: Boolean,
    hasSavedQuickSummary: Boolean = false,
    hasSavedAiAnalysis: Boolean = false,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    val ext = AnlaThemeTokens.colors
    val rows = snapshot.relevantRows(documentType, extractionMethod).map { right ->
        val savedOverride = when (right.feature) {
            com.nasrii0133.anla.quota.DocumentFeatureType.QUICK_SUMMARY -> hasSavedQuickSummary || right.hasSavedResult
            com.nasrii0133.anla.quota.DocumentFeatureType.AI_ANALYSIS -> hasSavedAiAnalysis || right.hasSavedResult
            else -> right.hasSavedResult
        }
        right.copy(hasSavedResult = savedOverride)
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(AnlaRadius.Lg),
        colors = CardDefaults.cardColors(containerColor = colorScheme.surface),
        border = BorderStroke(1.dp, ext.subtleBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AnlaSpacing.Lg),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = stringResource(R.string.feature_rights_card_title),
                style = MaterialTheme.typography.titleSmall,
                color = colorScheme.onBackground,
                modifier = Modifier.semantics { heading() }
            )
            Text(
                text = stringResource(R.string.feature_rights_card_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = colorScheme.onSurfaceVariant
            )
            HorizontalDivider(thickness = 1.dp, color = ext.subtleBorder)
            rows.forEach { right ->
                val status = right.displayStatus(aiMaintenanceActive)
                val tone = when (status) {
                    FeatureRightDisplayStatus.AVAILABLE -> AnlaBadgeTone.SUCCESS
                    FeatureRightDisplayStatus.USED_WITH_SAVED_RESULT -> AnlaBadgeTone.BRAND
                    FeatureRightDisplayStatus.USED -> AnlaBadgeTone.NEUTRAL
                    FeatureRightDisplayStatus.MAINTENANCE -> AnlaBadgeTone.WARNING
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = right.feature.turkishLabel,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    AnlaStatusBadge(
                        text = status.turkishLabel,
                        tone = tone
                    )
                }
            }
        }
    }
}

data class AnlaHelpItem(
    val title: String,
    val body: String
)

@Composable
fun AnlaHelpIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.onBackground,
    contentDescriptionText: String = "Yardım ve bilgi"
) {
    IconButton(
        onClick = onClick,
        modifier = modifier
            .size(48.dp)
            .semantics { contentDescription = contentDescriptionText }
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Outlined.HelpOutline,
            contentDescription = contentDescriptionText,
            tint = tint
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AnlaHelpBottomSheet(
    title: String,
    items: List<AnlaHelpItem>,
    onDismiss: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AnlaSpacing.Lg)
                .padding(bottom = AnlaSpacing.Xl),
            verticalArrangement = Arrangement.spacedBy(AnlaSpacing.Md)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = colorScheme.onBackground,
                modifier = Modifier.semantics { heading() }
            )
            HorizontalDivider(color = AnlaThemeTokens.colors.subtleBorder)
            items.forEach { item ->
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = colorScheme.primary
                    )
                    Text(
                        text = item.body,
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(modifier = Modifier.height(AnlaSpacing.Xs))
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.End)
                    .heightIn(min = 48.dp)
            ) {
                Text(
                    text = "Anladım",
                    style = MaterialTheme.typography.labelLarge,
                    color = colorScheme.primary
                )
            }
        }
    }
}
