package com.nasrii0133.anla.ui.screens.documents

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nasrii0133.anla.R
import com.nasrii0133.anla.document.DocumentType
import com.nasrii0133.anla.history.DocumentHistoryItem
import com.nasrii0133.anla.history.HistoryDocumentFilter
import com.nasrii0133.anla.history.HistoryUiState
import com.nasrii0133.anla.ui.components.AnlaCorners
import com.nasrii0133.anla.ui.components.AnlaEmptyState
import com.nasrii0133.anla.ui.components.AnlaErrorState
import com.nasrii0133.anla.ui.components.AnlaLoadingState
import com.nasrii0133.anla.ui.components.AnlaSpacing
import com.nasrii0133.anla.viewmodel.AnalysisUiState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DocumentsScreen(
    historyState: HistoryUiState,
    analysisState: AnalysisUiState,
    onSearchQueryChange: (String) -> Unit,
    onSelectFilter: (HistoryDocumentFilter) -> Unit,
    onClearFilters: () -> Unit,
    onOpenHistoryItem: (Long) -> Unit,
    onRequestDeleteItem: (DocumentHistoryItem) -> Unit,
    onDismissDeleteDialog: () -> Unit,
    onConfirmDeleteItem: () -> Unit,
    onRequestClearAll: () -> Unit,
    onDismissClearAllDialog: () -> Unit,
    onConfirmClearAll: () -> Unit,
    onRetryLoad: () -> Unit,
    onNavigateToScan: () -> Unit,
    onOpenActiveAnalysis: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme

    // Tek belge silme onay penceresi
    historyState.pendingDeleteItem?.let { pending ->
        AlertDialog(
            onDismissRequest = { if (!historyState.isDeleting) onDismissDeleteDialog() },
            title = {
                Text(
                    text = stringResource(R.string.documents_delete_dialog_title),
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.documents_delete_dialog_message, pending.displayName),
                    lineHeight = 20.sp
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !historyState.isDeleting,
                    onClick = onConfirmDeleteItem,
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
                    enabled = !historyState.isDeleting,
                    onClick = onDismissDeleteDialog
                ) {
                    Text(text = stringResource(R.string.auth_cancel))
                }
            }
        )
    }

    // Tüm geçmişi temizleme onay penceresi
    if (historyState.showClearAllDialog) {
        AlertDialog(
            onDismissRequest = { if (!historyState.isDeleting) onDismissClearAllDialog() },
            title = {
                Text(
                    text = stringResource(R.string.documents_clear_all_dialog_title),
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.documents_clear_all_dialog_message),
                    lineHeight = 20.sp
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !historyState.isDeleting,
                    onClick = onConfirmClearAll,
                    colors = ButtonDefaults.textButtonColors(contentColor = colorScheme.error)
                ) {
                    Text(
                        text = stringResource(R.string.documents_clear_all_confirm),
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !historyState.isDeleting,
                    onClick = onDismissClearAllDialog
                ) {
                    Text(text = stringResource(R.string.auth_cancel))
                }
            }
        )
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .testTag("documents_screen_list"),
        contentPadding = PaddingValues(horizontal = AnlaSpacing.Lg, vertical = AnlaSpacing.Md),
        verticalArrangement = Arrangement.spacedBy(AnlaSpacing.Md)
    ) {
        // 1. Üst başlık + tümünü temizle kısayolu
        item(key = "header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(AnlaSpacing.Xs)
                ) {
                    Text(
                        text = stringResource(R.string.documents_title),
                        fontSize = 26.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = colorScheme.onBackground,
                        modifier = Modifier.semantics { heading() }
                    )
                    Text(
                        text = if (historyState.totalCountForOwner > 0) {
                            stringResource(R.string.documents_count_subtitle, historyState.totalCountForOwner)
                        } else {
                            stringResource(R.string.documents_subtitle)
                        },
                        fontSize = 13.sp,
                        color = colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = if (historyState.isGuestScope) {
                            stringResource(R.string.documents_guest_scope_note)
                        } else {
                            stringResource(R.string.documents_account_scope_note)
                        },
                        fontSize = 11.sp,
                        color = colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
                    )
                }

                if (historyState.totalCountForOwner > 0) {
                    TextButton(
                        onClick = onRequestClearAll,
                        enabled = !historyState.isDeleting,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("documents_clear_all_button"),
                        colors = ButtonDefaults.textButtonColors(contentColor = colorScheme.error)
                    ) {
                        Text(
                            text = stringResource(R.string.documents_clear_all_action),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        // 2. Aktif oturumda henüz açık olan belgeye hızlı dönüş
        if (analysisState.recognizedText.isNotBlank()) {
            item(key = "active_session_card") {
                DocumentSessionCard(
                    title = analysisState.documentDisplayName,
                    badgeLabel = stringResource(R.string.documents_active_session_label),
                    typeLabel = analysisState.formattedTypeSummary,
                    note = stringResource(R.string.documents_active_session_note),
                    onOpen = onOpenActiveAnalysis
                )
            }
        }

        // 3. Arama ve belge türü filtreleri (kayıt varken veya aktif filtre/sorgu varken göster)
        if (historyState.totalCountForOwner > 0 || historyState.hasActiveFilterOrQuery) {
            item(key = "search_bar") {
                OutlinedTextField(
                    value = historyState.searchQuery,
                    onValueChange = onSearchQueryChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("documents_search_field"),
                    singleLine = true,
                    shape = RoundedCornerShape(AnlaCorners.Md),
                    placeholder = {
                        Text(
                            text = stringResource(R.string.documents_search_placeholder),
                            fontSize = 14.sp
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.Search,
                            contentDescription = null,
                            tint = colorScheme.onSurfaceVariant
                        )
                    },
                    trailingIcon = {
                        if (historyState.searchQuery.isNotEmpty()) {
                            IconButton(
                                onClick = { onSearchQueryChange("") },
                                modifier = Modifier.testTag("documents_search_clear_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = stringResource(R.string.documents_search_clear),
                                    tint = colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                )
            }

            item(key = "filter_chips") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Sm)
                ) {
                    HistoryDocumentFilter.entries.forEach { filter ->
                        val selected = historyState.selectedFilter == filter
                        FilterChip(
                            selected = selected,
                            onClick = { onSelectFilter(filter) },
                            modifier = Modifier.testTag("documents_filter_${filter.name.lowercase()}"),
                            label = {
                                Text(
                                    text = filterLabel(filter),
                                    fontSize = 13.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = colorScheme.primaryContainer,
                                selectedLabelColor = colorScheme.onPrimaryContainer
                            )
                        )
                    }
                }
            }
        }

        // 4. İçerik durumu: Yükleniyor / Hata / Boş geçmiş / Arama sonucu yok / Liste
        when {
            historyState.isLoading -> {
                item(key = "loading_state") {
                    AnlaLoadingState(message = stringResource(R.string.documents_loading))
                }
            }

            historyState.errorMessage != null -> {
                item(key = "error_state") {
                    AnlaErrorState(
                        title = stringResource(R.string.documents_error_title),
                        message = historyState.errorMessage,
                        actionLabel = stringResource(R.string.auth_refresh_status_cta),
                        onAction = onRetryLoad
                    )
                }
            }

            historyState.isEmptyHistory -> {
                item(key = "empty_history_state") {
                    AnlaEmptyState(
                        title = stringResource(R.string.documents_empty_title),
                        description = stringResource(R.string.documents_empty_desc),
                        actionLabel = stringResource(R.string.action_scan_document_cta),
                        onAction = onNavigateToScan
                    )
                }
            }

            historyState.isNoSearchResults -> {
                item(key = "no_results_state") {
                    AnlaEmptyState(
                        title = stringResource(R.string.documents_no_results_title),
                        description = stringResource(R.string.documents_no_results_desc),
                        actionLabel = stringResource(R.string.documents_clear_filters),
                        onAction = onClearFilters
                    )
                }
            }

            else -> {
                items(
                    items = historyState.items,
                    key = { it.id }
                ) { item ->
                    DocumentHistoryCard(
                        item = item,
                        onOpen = { onOpenHistoryItem(item.id) },
                        onDelete = { onRequestDeleteItem(item) }
                    )
                }
            }
        }

        item(key = "bottom_spacer") {
            Spacer(modifier = Modifier.height(AnlaSpacing.Sm))
        }
    }
}

@Composable
fun DocumentHistoryCard(
    item: DocumentHistoryItem,
    onOpen: () -> Unit,
    onDelete: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    val formattedDate = remember(item.updatedAt) {
        formatHistoryTimestamp(item.updatedAt)
    }
    val deleteDesc = stringResource(R.string.documents_delete_action)

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("history_card_${item.id}")
            .clickable(onClick = onOpen),
        shape = RoundedCornerShape(AnlaCorners.Md),
        colors = CardDefaults.cardColors(containerColor = colorScheme.surface),
        border = BorderStroke(1.dp, colorScheme.outline.copy(alpha = 0.25f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AnlaSpacing.Md),
            verticalArrangement = Arrangement.spacedBy(AnlaSpacing.Sm)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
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

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = item.displayName,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${item.formattedTypeSummary} • $formattedDate",
                        fontSize = 12.sp,
                        color = colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (onDelete != null) {
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("history_delete_${item.id}")
                            .semantics { contentDescription = "$deleteDesc: ${item.displayName}" }
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = deleteDesc,
                            tint = colorScheme.error
                        )
                    }
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Xs),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (item.isAiAnalysis) {
                        colorScheme.secondaryContainer
                    } else {
                        colorScheme.primaryContainer
                    }
                ) {
                    Text(
                        text = if (item.isAiAnalysis) {
                            stringResource(R.string.documents_badge_ai)
                        } else {
                            stringResource(R.string.documents_badge_quick)
                        },
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (item.isAiAnalysis) {
                            colorScheme.onSecondaryContainer
                        } else {
                            colorScheme.onPrimaryContainer
                        },
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }

                if (item.documentTopic.isNotBlank()) {
                    Text(
                        text = item.documentTopic,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = colorScheme.tertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (item.previewText.isNotBlank()) {
                Text(
                    text = item.previewText,
                    fontSize = 13.sp,
                    color = colorScheme.onSurface,
                    lineHeight = 19.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun DocumentSessionCard(
    title: String,
    badgeLabel: String,
    typeLabel: String,
    note: String,
    onOpen: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(AnlaCorners.Md),
        colors = CardDefaults.cardColors(containerColor = colorScheme.surface),
        border = BorderStroke(1.dp, colorScheme.primary.copy(alpha = 0.4f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AnlaSpacing.Lg),
            verticalArrangement = Arrangement.spacedBy(AnlaSpacing.Sm)
        ) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = colorScheme.secondaryContainer
            ) {
                Text(
                    text = badgeLabel,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(AnlaCorners.Sm))
                        .background(colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Description,
                        contentDescription = null,
                        tint = colorScheme.primary
                    )
                }

                Spacer(modifier = Modifier.width(AnlaSpacing.Md))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = typeLabel,
                        fontSize = 12.sp,
                        color = colorScheme.onSurfaceVariant
                    )
                }
            }

            Text(
                text = note,
                fontSize = 12.sp,
                color = colorScheme.onSurfaceVariant,
                lineHeight = 17.sp
            )

            Button(
                onClick = onOpen,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                shape = RoundedCornerShape(AnlaCorners.Sm),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colorScheme.primary,
                    contentColor = colorScheme.onPrimary
                )
            ) {
                Text(
                    text = stringResource(R.string.action_view_analysis),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun filterLabel(filter: HistoryDocumentFilter): String {
    return when (filter) {
        HistoryDocumentFilter.ALL -> stringResource(R.string.documents_filter_all)
        HistoryDocumentFilter.PDF -> stringResource(R.string.documents_filter_pdf)
        HistoryDocumentFilter.WORD -> stringResource(R.string.documents_filter_word)
        HistoryDocumentFilter.TXT -> stringResource(R.string.documents_filter_txt)
        HistoryDocumentFilter.IMAGE -> stringResource(R.string.documents_filter_image)
    }
}

fun documentTypeIcon(type: DocumentType): ImageVector {
    return when (type) {
        DocumentType.PDF -> Icons.Outlined.PictureAsPdf
        DocumentType.DOCX -> Icons.Outlined.Description
        DocumentType.TXT -> Icons.AutoMirrored.Outlined.Article
        DocumentType.IMAGE_JPEG,
        DocumentType.IMAGE_PNG,
        DocumentType.IMAGE_OTHER -> Icons.Outlined.Image
        DocumentType.UNSUPPORTED -> Icons.Outlined.Description
    }
}

fun formatHistoryTimestamp(epochMillis: Long): String {
    val formatter = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.forLanguageTag("tr-TR"))
    return formatter.format(Date(epochMillis))
}
