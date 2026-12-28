package com.nasrii0133.anla.ui.screens.documents

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.OfflinePin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nasrii0133.anla.R
import com.nasrii0133.anla.history.DocumentHistoryItem
import com.nasrii0133.anla.quota.DocumentFeatureRightsSnapshot
import com.nasrii0133.anla.tts.TtsUiState
import com.nasrii0133.anla.ui.components.AnlaCorners
import com.nasrii0133.anla.ui.components.AnlaEmptyState
import com.nasrii0133.anla.ui.components.AnlaLoadingState
import com.nasrii0133.anla.ui.components.AnlaSpacing
import com.nasrii0133.anla.ui.components.AnlaTopBar
import com.nasrii0133.anla.ui.components.DocumentFeatureRightsCard
import com.nasrii0133.anla.ui.screens.analysis.AiAnalysisResultCard
import com.nasrii0133.anla.ui.screens.analysis.QuickSummaryResultCard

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
    var showDeleteDialog by remember { mutableStateOf(false) }

    if (showDeleteDialog && item != null) {
        AlertDialog(
            onDismissRequest = { if (!isDeleting) showDeleteDialog = false },
            title = {
                Text(
                    text = stringResource(R.string.documents_delete_dialog_title),
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.documents_delete_dialog_message, item.displayName),
                    lineHeight = 20.sp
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
                onBack = onBack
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
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = AnlaSpacing.Lg, vertical = AnlaSpacing.Md),
                    verticalArrangement = Arrangement.spacedBy(AnlaSpacing.Md)
                ) {
                    // Belge üst bilgi kartı
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(AnlaCorners.Md),
                        colors = CardDefaults.cardColors(containerColor = colorScheme.surface),
                        border = BorderStroke(1.dp, colorScheme.outline.copy(alpha = 0.25f))
                    ) {
                        Column(
                            modifier = Modifier.padding(AnlaSpacing.Lg),
                            verticalArrangement = Arrangement.spacedBy(AnlaSpacing.Sm)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(AnlaCorners.Sm))
                                        .background(colorScheme.primaryContainer),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = documentTypeIcon(item.documentType),
                                        contentDescription = null,
                                        tint = colorScheme.primary
                                    )
                                }
                                Spacer(modifier = Modifier.width(AnlaSpacing.Md))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.displayName,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = colorScheme.onBackground
                                    )
                                    Text(
                                        text = item.formattedTypeSummary,
                                        fontSize = 13.sp,
                                        color = colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = stringResource(R.string.history_detail_analyzed_at, formattedDate),
                                        fontSize = 12.sp,
                                        color = colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(AnlaCorners.Sm),
                                color = colorScheme.secondaryContainer
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.OfflinePin,
                                        contentDescription = null,
                                        tint = colorScheme.onSecondaryContainer,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = stringResource(R.string.history_detail_offline_badge),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = colorScheme.onSecondaryContainer,
                                        lineHeight = 17.sp
                                    )
                                }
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

                    // Kayıtlı AI analiz kartı (mevcut AnalysisResultScreen bileşeni yeniden kullanılır)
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

                    // Kayıtlı hızlı özet (varsa)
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

                    // Gizlilik ve orijinal belge gereksinimi bilgilendirmesi
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(AnlaCorners.Md),
                        color = colorScheme.surface,
                        border = BorderStroke(1.dp, colorScheme.outline.copy(alpha = 0.25f))
                    ) {
                        Row(
                            modifier = Modifier.padding(AnlaSpacing.Md),
                            horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Sm),
                            verticalAlignment = Alignment.Top
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Info,
                                contentDescription = null,
                                tint = colorScheme.tertiary,
                                modifier = Modifier.size(20.dp)
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = stringResource(R.string.history_detail_privacy_title),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = colorScheme.onBackground
                                )
                                Text(
                                    text = stringResource(R.string.history_detail_privacy_desc),
                                    fontSize = 12.sp,
                                    color = colorScheme.onSurfaceVariant,
                                    lineHeight = 18.sp
                                )
                            }
                        }
                    }

                    // Tek belge silme butonu
                    OutlinedButton(
                        onClick = { showDeleteDialog = true },
                        enabled = !isDeleting,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("history_detail_delete_button"),
                        shape = RoundedCornerShape(AnlaCorners.Sm),
                        border = BorderStroke(1.dp, colorScheme.error.copy(alpha = 0.7f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = colorScheme.error)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.history_detail_delete_cta),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Spacer(modifier = Modifier.height(AnlaSpacing.Lg))
                }
            }
        }
    }
}
