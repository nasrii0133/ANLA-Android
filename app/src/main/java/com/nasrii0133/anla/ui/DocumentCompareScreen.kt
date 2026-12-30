package com.nasrii0133.anla.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.CompareArrows
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nasrii0133.anla.compare.CompareDocumentSlot
import com.nasrii0133.anla.compare.DocumentComparisonResult
import com.nasrii0133.anla.quota.DocumentQuotaState
import com.nasrii0133.anla.subscription.EntitlementQuotaUiState
import com.nasrii0133.anla.ui.components.AnlaBadgeTone
import com.nasrii0133.anla.ui.components.AnlaErrorState
import com.nasrii0133.anla.ui.components.AnlaPrimaryButton
import com.nasrii0133.anla.ui.components.AnlaSecondaryButton
import com.nasrii0133.anla.ui.components.AnlaSpacing
import com.nasrii0133.anla.ui.components.AnlaStatusBadge
import com.nasrii0133.anla.ui.components.AnlaSurfaceCard
import com.nasrii0133.anla.ui.components.AnlaTopBar
import com.nasrii0133.anla.ui.theme.AnlaRadius
import com.nasrii0133.anla.ui.theme.AnlaThemeTokens

@Composable
fun DocumentCompareScreen(
    doc1: CompareDocumentSlot,
    doc2: CompareDocumentSlot,
    quotaState: DocumentQuotaState,
    quotaNotice: String?,
    cameraNotice: String?,
    isComparing: Boolean,
    comparisonError: String?,
    comparisonResult: DocumentComparisonResult?,
    isExportingPdf: Boolean,
    snackbarHostState: SnackbarHostState,
    onScanDoc1: () -> Unit,
    onPickDoc1: () -> Unit,
    onPickFileDoc1: () -> Unit,
    onScanDoc2: () -> Unit,
    onPickDoc2: () -> Unit,
    onPickFileDoc2: () -> Unit,
    onCompare: () -> Unit,
    onSavePdf: (DocumentComparisonResult) -> Unit,
    onCopyAll: (DocumentComparisonResult) -> Unit,
    onOpenPremium: () -> Unit,
    onBack: () -> Unit,
    entitlementState: EntitlementQuotaUiState = EntitlementQuotaUiState.fromLegacyQuotaState(quotaState),
    onRetryQuota: (() -> Unit)? = null
) {
    val colorScheme = MaterialTheme.colorScheme
    val canCompare = doc1.text.isNotBlank() &&
        doc2.text.isNotBlank() &&
        !doc1.isProcessingOcr &&
        !doc2.isProcessingOcr &&
        !isComparing

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = colorScheme.background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            AnlaTopBar(
                title = "İki Belgeyi Karşılaştır",
                subtitle = "Farklılıkları, tarihleri ve ücret değişikliklerini gör",
                onBack = onBack
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = AnlaSpacing.Lg, vertical = AnlaSpacing.Md),
            verticalArrangement = Arrangement.spacedBy(AnlaSpacing.Md)
        ) {
            CompareSlotCard(
                slotLabel = "Belge 1",
                slot = doc1,
                onScan = onScanDoc1,
                onPickGallery = onPickDoc1,
                onPickFile = onPickFileDoc1
            )

            CompareSlotCard(
                slotLabel = "Belge 2",
                slot = doc2,
                onScan = onScanDoc2,
                onPickGallery = onPickDoc2,
                onPickFile = onPickFileDoc2
            )

            val maxDocs = entitlementState.totalDocuments.coerceAtLeast(1)
            val remainingDocs = entitlementState.remainingDocuments.coerceIn(0, maxDocs)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(AnlaRadius.Md),
                color = colorScheme.primaryContainer
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = when {
                            entitlementState.isLoading -> "Tarama hakkın: Yükleniyor…"
                            !entitlementState.hasVerifiedQuota -> "Kota sunucudan doğrulanamadı"
                            else -> "Tarama hakkın: $remainingDocs / $maxDocs belge"
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = colorScheme.onPrimaryContainer,
                        modifier = Modifier.weight(1f)
                    )
                    if (!entitlementState.hasVerifiedQuota && onRetryQuota != null) {
                        TextButton(
                            onClick = onRetryQuota,
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text(
                                text = "Tekrar Dene",
                                style = MaterialTheme.typography.labelLarge,
                                color = colorScheme.primary
                            )
                        }
                    } else {
                        TextButton(
                            onClick = onOpenPremium,
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text(
                                text = "Planlar",
                                style = MaterialTheme.typography.labelLarge,
                                color = colorScheme.primary
                            )
                        }
                    }
                }
            }

            if (!quotaNotice.isNullOrBlank()) {
                AnlaErrorState(
                    title = "Ücretsiz Belge Kotası Doldu",
                    message = quotaNotice,
                    actionLabel = "Premium Planı İncele",
                    onAction = onOpenPremium
                )
            }

            if (!cameraNotice.isNullOrBlank()) {
                AnlaSurfaceCard {
                    Text(
                        text = "Kamera Bilgilendirmesi",
                        style = MaterialTheme.typography.titleSmall,
                        color = colorScheme.onBackground
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = cameraNotice,
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurface
                    )
                }
            }

            if (doc1.text.isBlank() || doc2.text.isBlank()) {
                Text(
                    text = "Karşılaştırmayı başlatmak için her iki belgeyi de tarayın veya galeriden/dosyalardan seçin.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colorScheme.onSurfaceVariant
                )
            }

            AnlaPrimaryButton(
                text = "Belgeleri Karşılaştır",
                loadingText = "Belgeler karşılaştırılıyor…",
                isLoading = isComparing,
                enabled = canCompare,
                onClick = onCompare,
                leadingIcon = Icons.AutoMirrored.Outlined.CompareArrows,
                pill = true
            )

            if (!comparisonError.isNullOrBlank()) {
                AnlaErrorState(
                    title = "Karşılaştırma Tamamlanamadı",
                    message = comparisonError
                )
            }

            comparisonResult?.let { result ->
                AnlaSurfaceCard {
                    Column(verticalArrangement = Arrangement.spacedBy(AnlaSpacing.Md)) {
                        Text(
                            text = "Karşılaştırma Sonucu",
                            style = MaterialTheme.typography.titleLarge,
                            color = colorScheme.onBackground,
                            modifier = Modifier.semantics { heading() }
                        )

                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "Genel Karşılaştırma Özeti",
                                style = MaterialTheme.typography.titleSmall,
                                color = colorScheme.primary
                            )
                            Text(
                                text = result.generalSummary,
                                style = MaterialTheme.typography.bodyMedium,
                                color = colorScheme.onSurface
                            )
                        }

                        ComparisonListSection(title = "Ortak Noktalar", items = result.commonPoints)
                        ComparisonListSection(title = "Farklılıklar", items = result.differences)
                        ComparisonListSection(title = "Değişen Tarihler", items = result.changedDates)
                        ComparisonListSection(title = "Değişen Ücretler ve Tutarlar", items = result.changedAmounts)
                        ComparisonListSection(title = "Farklı Yükümlülükler", items = result.differentObligations)
                        ComparisonListSection(title = "Kullanıcı Açısından Dikkat Edilmesi Gereken Noktalar", items = result.attentionPoints)

                        if (!result.notice.isNullOrBlank()) {
                            Text(
                                text = result.notice,
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onSurfaceVariant
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Sm)
                        ) {
                            AnlaSecondaryButton(
                                text = if (isExportingPdf) "Hazırlanıyor…" else "PDF Olarak Kaydet",
                                onClick = { onSavePdf(result) },
                                enabled = !isExportingPdf,
                                leadingIcon = Icons.Outlined.PictureAsPdf,
                                modifier = Modifier.weight(1f)
                            )

                            AnlaSecondaryButton(
                                text = "Tamamını Kopyala",
                                onClick = { onCopyAll(result) },
                                leadingIcon = Icons.Outlined.ContentCopy,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(AnlaSpacing.Md))
        }
    }
}

@Composable
private fun CompareSlotCard(
    slotLabel: String,
    slot: CompareDocumentSlot,
    onScan: () -> Unit,
    onPickGallery: () -> Unit,
    onPickFile: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val ext = AnlaThemeTokens.colors

    AnlaSurfaceCard(
        borderColor = if (slot.text.isNotBlank()) colorScheme.primary.copy(alpha = 0.6f) else ext.subtleBorder,
        contentPadding = PaddingValues(AnlaSpacing.Md)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (slot.name.isNotBlank()) "$slotLabel • ${slot.name}" else slotLabel,
                style = MaterialTheme.typography.titleSmall,
                color = colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(AnlaSpacing.Sm))
            AnlaStatusBadge(
                text = when {
                    slot.isProcessingOcr -> "Okunuyor…"
                    slot.text.isNotBlank() -> "Hazır (${slot.text.length} krk)"
                    else -> "Seçilmedi"
                },
                tone = when {
                    slot.isProcessingOcr -> AnlaBadgeTone.WARNING
                    slot.text.isNotBlank() -> AnlaBadgeTone.SUCCESS
                    else -> AnlaBadgeTone.NEUTRAL
                }
            )
        }

        if (slot.status.isNotBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = slot.status,
                style = MaterialTheme.typography.bodySmall,
                color = if (slot.text.isBlank() && !slot.isProcessingOcr) colorScheme.error else colorScheme.primary
            )
        }

        if (slot.text.isNotBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = slot.text.replace('\n', ' ').take(140) +
                    if (slot.text.length > 140) "..." else "",
                style = MaterialTheme.typography.bodySmall,
                color = colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.height(AnlaSpacing.Md))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Sm)
        ) {
            Button(
                onClick = onScan,
                enabled = !slot.isProcessingOcr,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp),
                shape = RoundedCornerShape(AnlaRadius.Sm),
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colorScheme.secondary,
                    contentColor = colorScheme.onSecondary
                )
            ) {
                Text(
                    text = "Kamera",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
            }

            OutlinedButton(
                onClick = onPickGallery,
                enabled = !slot.isProcessingOcr,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp),
                shape = RoundedCornerShape(AnlaRadius.Sm),
                border = BorderStroke(1.dp, ext.subtleBorder),
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = colorScheme.surface,
                    contentColor = colorScheme.onBackground
                )
            ) {
                Text(
                    text = "Galeri",
                    style = MaterialTheme.typography.labelMedium,
                    textAlign = TextAlign.Center
                )
            }

            OutlinedButton(
                onClick = onPickFile,
                enabled = !slot.isProcessingOcr,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp),
                shape = RoundedCornerShape(AnlaRadius.Sm),
                border = BorderStroke(1.dp, ext.subtleBorder),
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = colorScheme.surface,
                    contentColor = colorScheme.onBackground
                )
            ) {
                Text(
                    text = "Dosyalar",
                    style = MaterialTheme.typography.labelMedium,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
private fun ComparisonListSection(
    title: String,
    items: List<String>
) {
    val colorScheme = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = colorScheme.primary
        )
        if (items.isEmpty()) {
            Text(
                text = "Belgelerde bu başlıkta tespit edilen bir kayıt bulunmadı.",
                style = MaterialTheme.typography.bodySmall,
                color = colorScheme.onSurfaceVariant
            )
        } else {
            items.forEach { item ->
                Text(
                    text = "• $item",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colorScheme.onSurface
                )
            }
        }
    }
}
