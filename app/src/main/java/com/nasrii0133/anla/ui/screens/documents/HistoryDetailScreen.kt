package com.nasrii0133.anla.ui.screens.documents

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.OfflinePin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nasrii0133.anla.R
import com.nasrii0133.anla.history.DocumentHistoryItem
import com.nasrii0133.anla.quota.DocumentFeatureRightsSnapshot
import com.nasrii0133.anla.tts.TtsUiState
import com.nasrii0133.anla.ui.components.AnlaDestructiveButton
import com.nasrii0133.anla.ui.components.AnlaEmptyState
import com.nasrii0133.anla.ui.components.AnlaHelpBottomSheet
import com.nasrii0133.anla.ui.components.AnlaHelpIconButton
import com.nasrii0133.anla.ui.components.AnlaHelpItem
import com.nasrii0133.anla.ui.components.AnlaLoadingState
import com.nasrii0133.anla.ui.components.AnlaSpacing
import com.nasrii0133.anla.ui.components.AnlaSurfaceCard
import com.nasrii0133.anla.ui.components.AnlaTopBar
import com.nasrii0133.anla.ui.components.DocumentFeatureRightsCard
import com.nasrii0133.anla.ui.screens.analysis.AiAnalysisResultCard
import com.nasrii0133.anla.ui.screens.analysis.QuickSummaryResultCard
import com.nasrii0133.anla.ui.theme.AnlaRadius
import com.nasrii0133.anla.ui.theme.AnlaThemeTokens

@Composable
fun HistoryDetailScreen(
    item: DocumentHistoryItem?,
    isLoading: Boolean,
    isExportingPdf: Boolean,
    isDeleting: Boolean,
    ttsState: TtsUiState,
    snackbarHostState: SnackbarHostState,
    onBack: () -> Unit,
    onDeleteItem: (DocumentHistoryItem) -> Unit,
    onExportPdf: (filePrefix: String, title: String, content: String) -> Unit,
    onCopyText: (label: String, text: String, successMessage: String, emptyMessage: String) -> Unit,
    onSpeakTts: (targetId: String, text: String) -> Unit,
    onPauseTts: () -> Unit,
    onResumeTts: () -> Unit,
    onStopTts: () -> Unit,
    featureRightsSnapshot: DocumentFeatureRightsSnapshot = DocumentFeatureRightsSnapshot(),
    aiMaintenanceActive: Boolean = false
) {
    val colorScheme = MaterialTheme.colorScheme
    val ext = AnlaThemeTokens.colors
    var showDeleteDialog by remember { mutableStateOf(false) }
    var showHistoryHelp by rememberSaveable { mutableStateOf(false) }

    if (showHistoryHelp) {
        AnlaHelpBottomSheet(
            title = stringResource(R.string.history_detail_privacy_title),
            items = listOf(
                AnlaHelpItem(
                    title = "Cihazda Çevrimdışı",
                    body = stringResource(R.string.history_detail_privacy_desc)
                ),
                AnlaHelpItem(
                    title = "Tekrar Soru Sorma veya Yeniden Tarama",
                    body = "Orijinal belgeyi Tara ekranından yeniden seçtiğinde yeni tarama hakkı düşmez."
                )
            ),
            onDismiss = { showHistoryHelp = false }
        )
    }

    if (showDeleteDialog && item != null) {
        AlertDialog(
            onDismissRequest = { if (!isDeleting) showDeleteDialog = false },
            title = {
                Text(
                    text = stringResource(R.string.documents_delete_dialog_title),
                    style = MaterialTheme.typography.titleMedium
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.documents_delete_dialog_message, item.displayName),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !isDeleting,
                    onClick = {
                        showDeleteDialog = false
                        onDeleteItem(item)
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = colorScheme.error)
                ) {
                    Text(
                        text = stringResource(R.string.documents_delete_confirm),
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !isDeleting,
                    onClick = { showDeleteDialog = false }
                ) {
                    Text(text = stringResource(R.string.auth_cancel))
                }
            }
        )
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .testTag("history_detail_screen"),
        containerColor = colorScheme.background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            AnlaTopBar(
                title = stringResource(R.string.history_detail_title),
                subtitle = item?.displayName ?: stringResource(R.string.documents_title),
                onBack = onBack,
                trailingContent = {
                    AnlaHelpIconButton(
                        onClick = { showHistoryHelp = true },
                        contentDescriptionText = "Gizlilik bilgisi"
                    )
                }
            )
        }
    ) { innerPadding ->
        when {
            isLoading -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .padding(AnlaSpacing.Lg)
                ) {
                    AnlaLoadingState(message = stringResource(R.string.documents_loading))
                }
            }

            item == null -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .padding(AnlaSpacing.Lg)
                ) {
                    AnlaEmptyState(
                        title = stringResource(R.string.history_detail_not_found_title),
                        description = stringResource(R.string.history_detail_not_found_desc),
                        actionLabel = stringResource(R.string.history_detail_back_to_list),
                        onAction = onBack
                    )
                }
            }

            else -> {
                val formattedDate = remember(item.updatedAt) {
                    formatHistoryTimestamp(item.updatedAt)
                }
                val aiResult = remember(item) {
                    if (item.isAiAnalysis) item.toDocumentAnalysisResult() else null
                }

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .navigationBarsPadding()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = AnlaSpacing.Lg, vertical = AnlaSpacing.Md),
                    verticalArrangement = Arrangement.spacedBy(AnlaSpacing.Md)
                ) {
                    // Belge üst bilgi kartı
                    AnlaSurfaceCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(46.dp)
                                    .clip(RoundedCornerShape(AnlaRadius.Sm))
                                    .background(colorScheme.primaryContainer),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = documentTypeIcon(item.documentType),
                                    contentDescription = null,
                                    tint = colorScheme.onPrimaryContainer
                                )
                            }
                            Spacer(modifier = Modifier.width(AnlaSpacing.Md))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.displayName,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = colorScheme.onBackground
                                )
                                Text(
                                    text = item.formattedTypeSummary,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = stringResource(R.string.history_detail_analyzed_at, formattedDate),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(AnlaSpacing.Md))

                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(AnlaRadius.Sm),
                            color = ext.successContainer
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.OfflinePin,
                                    contentDescription = null,
                                    tint = ext.onSuccessContainer,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = stringResource(R.string.history_detail_offline_badge),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    color = ext.onSuccessContainer
                                )
                            }
                        }
                    }

                    // Belge başına bağımsız özellik hakları
                    DocumentFeatureRightsCard(
                        snapshot = featureRightsSnapshot,
                        documentType = item.documentType,
                        extractionMethod = item.extractionMethod,
                        aiMaintenanceActive = aiMaintenanceActive,
                        hasSavedQuickSummary = item.quickSummary.isNotBlank() || (!item.isAiAnalysis && item.summary.isNotBlank()),
                        hasSavedAiAnalysis = item.isAiAnalysis
                    )

                    // Kayıtlı AI analiz kartı
                    if (aiResult != null) {
                        AiAnalysisResultCard(
                            result = aiResult,
                            documentDisplayName = item.displayName,
                            formattedTypeSummary = item.formattedTypeSummary,
                            analysisDateLabel = formattedDate,
                            isExportingPdf = isExportingPdf,
                            ttsState = ttsState,
                            onExportPdf = onExportPdf,
                            onCopyText = onCopyText,
                            onSpeakTts = onSpeakTts,
                            onPauseTts = onPauseTts,
                            onResumeTts = onResumeTts,
                            onStopTts = onStopTts
                        )
                    }

                    // Kayıtlı hızlı özet
                    val quickSummaryToShow = item.quickSummary.ifBlank {
                        if (!item.isAiAnalysis) item.summary else ""
                    }
                    if (quickSummaryToShow.isNotBlank()) {
                        QuickSummaryResultCard(
                            summaryText = quickSummaryToShow,
                            isExportingPdf = isExportingPdf,
                            ttsState = ttsState,
                            onExportPdf = onExportPdf,
                            onCopyText = onCopyText,
                            onSpeakTts = onSpeakTts,
                            onPauseTts = onPauseTts,
                            onResumeTts = onResumeTts,
                            onStopTts = onStopTts
                        )
                    }

                    // Tek belge silme butonu
                    AnlaDestructiveButton(
                        text = stringResource(R.string.history_detail_delete_cta),
                        onClick = { showDeleteDialog = true },
                        enabled = !isDeleting,
                        isLoading = isDeleting,
                        leadingIcon = Icons.Outlined.DeleteOutline,
                        modifier = Modifier.testTag("history_detail_delete_button")
                    )

                    Spacer(modifier = Modifier.height(AnlaSpacing.Lg))
                }
            }
        }
    }
}
