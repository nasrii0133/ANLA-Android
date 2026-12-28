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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nasrii0133.anla.compare.CompareDocumentSlot
import com.nasrii0133.anla.compare.DocumentComparisonResult
import com.nasrii0133.anla.quota.DocumentQuotaState
import com.nasrii0133.anla.subscription.EntitlementQuotaUiState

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
            Surface(
                color = colorScheme.surface,
                shadowElevation = 2.dp
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 36.dp, bottom = 10.dp, start = 12.dp, end = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = onBack,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = "← Geri",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.tertiary
                        )
                    }

                    Spacer(modifier = Modifier.width(6.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "İki Belgeyi Karşılaştır",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Farklılıkları, tarihleri ve ücret değişikliklerini gör",
                            fontSize = 12.sp,
                            color = colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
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
                shape = RoundedCornerShape(12.dp),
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
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colorScheme.onPrimaryContainer,
                        modifier = Modifier.weight(1f)
                    )
                    if (!entitlementState.hasVerifiedQuota && onRetryQuota != null) {
                        TextButton(
                            onClick = onRetryQuota,
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = "Tekrar Dene",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = colorScheme.tertiary
                            )
                        }
                    } else {
                        TextButton(
                            onClick = onOpenPremium,
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = "Planlar",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = colorScheme.tertiary
                            )
                        }
                    }
                }
            }

            if (!quotaNotice.isNullOrBlank()) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = colorScheme.errorContainer)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = "Ücretsiz Belge Kotası Doldu",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.error
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = quotaNotice,
                            fontSize = 13.sp,
                            color = colorScheme.onErrorContainer,
                            lineHeight = 19.sp
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        TextButton(
                            onClick = onOpenPremium,
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = "Premium Planı İncele",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = colorScheme.error
                            )
                        }
                    }
                }
            }

            if (!cameraNotice.isNullOrBlank()) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = colorScheme.surface),
                    border = BorderStroke(1.dp, colorScheme.outline.copy(alpha = 0.45f))
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = "Kamera Bilgilendirmesi",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.onBackground
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = cameraNotice,
                            fontSize = 13.sp,
                            color = colorScheme.onSurface,
                            lineHeight = 19.sp
                        )
                    }
                }
            }

            if (doc1.text.isBlank() || doc2.text.isBlank()) {
                Text(
                    text = "Karşılaştırmayı başlatmak için her iki belgeyi de tarayın veya galeriden seçin.",
                    fontSize = 13.sp,
                    color = colorScheme.onSurfaceVariant,
                    lineHeight = 18.sp
                )
            }

            Button(
                onClick = onCompare,
                enabled = canCompare,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(55.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colorScheme.primary,
                    contentColor = colorScheme.onPrimary,
                    disabledContainerColor = colorScheme.primary.copy(alpha = 0.45f),
                    disabledContentColor = colorScheme.onPrimary
                )
            ) {
                if (isComparing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        color = colorScheme.onPrimary,
                        strokeWidth = 2.dp
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = "Belgeler karşılaştırılıyor...",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = colorScheme.onPrimary
                    )
                } else {
                    Text(
                        text = "Belgeleri Karşılaştır",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = colorScheme.onPrimary
                    )
                }
            }

            if (!comparisonError.isNullOrBlank()) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = colorScheme.errorContainer)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "Karşılaştırma Tamamlanamadı",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.error
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = comparisonError,
                            fontSize = 14.sp,
                            color = colorScheme.onErrorContainer,
                            lineHeight = 20.sp
                        )
                    }
                }
            }

            comparisonResult?.let { result ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = colorScheme.surface),
                    border = BorderStroke(1.dp, colorScheme.outline.copy(alpha = 0.35f))
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "Karşılaştırma Sonucu",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.onBackground
                        )

                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "Genel Karşılaştırma Özeti",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = colorScheme.tertiary
                            )
                            Text(
                                text = result.generalSummary,
                                fontSize = 14.sp,
                                color = colorScheme.onSurface,
                                lineHeight = 21.sp
                            )
                        }

                        ComparisonListSection(
                            title = "Ortak Noktalar",
                            items = result.commonPoints
                        )
                        ComparisonListSection(
                            title = "Farklılıklar",
                            items = result.differences
                        )
                        ComparisonListSection(
                            title = "Değişen Tarihler",
                            items = result.changedDates
                        )
                        ComparisonListSection(
                            title = "Değişen Ücretler ve Tutarlar",
                            items = result.changedAmounts
                        )
                        ComparisonListSection(
                            title = "Farklı Yükümlülükler",
                            items = result.differentObligations
                        )
                        ComparisonListSection(
                            title = "Kullanıcı Açısından Dikkat Edilmesi Gereken Noktalar",
                            items = result.attentionPoints
                        )

                        if (!result.notice.isNullOrBlank()) {
                            Text(
                                text = result.notice,
                                fontSize = 12.sp,
                                color = colorScheme.onSurfaceVariant,
                                lineHeight = 18.sp
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = { onSavePdf(result) },
                                enabled = !isExportingPdf,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 44.dp),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, colorScheme.outline),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = colorScheme.surface,
                                    contentColor = colorScheme.onBackground
                                )
                            ) {
                                Text(
                                    text = if (isExportingPdf) "Hazırlanıyor..." else "PDF Olarak Kaydet",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    textAlign = TextAlign.Center
                                )
                            }

                            OutlinedButton(
                                onClick = { onCopyAll(result) },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 44.dp),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, colorScheme.outline),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = colorScheme.surface,
                                    contentColor = colorScheme.onBackground
                                )
                            ) {
                                Text(
                                    text = "Tamamını Kopyala",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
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

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = colorScheme.surface),
        border = BorderStroke(
            width = 1.dp,
            color = if (slot.text.isNotBlank()) colorScheme.primary.copy(alpha = 0.65f)
            else colorScheme.outline.copy(alpha = 0.35f)
        )
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (slot.name.isNotBlank()) "$slotLabel • ${slot.name}" else slotLabel,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                val badgeText = when {
                    slot.isProcessingOcr -> "Okunuyor..."
                    slot.text.isNotBlank() -> "Hazır (${slot.text.length} krk)"
                    else -> "Seçilmedi"
                }
                Text(
                    text = badgeText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (slot.text.isNotBlank()) colorScheme.tertiary else colorScheme.onSurfaceVariant
                )
            }

            if (slot.status.isNotBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = slot.status,
                    fontSize = 12.sp,
                    color = if (slot.text.isBlank() && !slot.isProcessingOcr) colorScheme.error else colorScheme.tertiary
                )
            }

            if (slot.text.isNotBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = slot.text.replace('\n', ' ').take(140) +
                        if (slot.text.length > 140) "..." else "",
                    fontSize = 12.sp,
                    color = colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    lineHeight = 17.sp
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Button(
                    onClick = onScan,
                    enabled = !slot.isProcessingOcr,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 42.dp),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colorScheme.secondary,
                        contentColor = colorScheme.onSecondary
                    )
                ) {
                    Text(
                        text = "Kamera",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )
                }

                OutlinedButton(
                    onClick = onPickGallery,
                    enabled = !slot.isProcessingOcr,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 42.dp),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, colorScheme.outline),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = colorScheme.surface,
                        contentColor = colorScheme.onBackground
                    )
                ) {
                    Text(
                        text = "Galeri",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center
                    )
                }

                OutlinedButton(
                    onClick = onPickFile,
                    enabled = !slot.isProcessingOcr,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 42.dp),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, colorScheme.outline),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = colorScheme.surface,
                        contentColor = colorScheme.onBackground
                    )
                ) {
                    Text(
                        text = "Dosyalar",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center
                    )
                }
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
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = colorScheme.tertiary
        )
        if (items.isEmpty()) {
            Text(
                text = "Belgelerde bu başlıkta tespit edilen bir kayıt bulunmadı.",
                fontSize = 13.sp,
                color = colorScheme.onSurfaceVariant,
                lineHeight = 19.sp
            )
        } else {
            items.forEach { item ->
                Text(
                    text = "• $item",
                    fontSize = 14.sp,
                    color = colorScheme.onSurface,
                    lineHeight = 20.sp
                )
            }
        }
    }
}
