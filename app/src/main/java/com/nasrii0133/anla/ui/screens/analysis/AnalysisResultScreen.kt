package com.nasrii0133.anla.ui.screens.analysis

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.CompareArrows
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nasrii0133.anla.R
import com.nasrii0133.anla.quota.DocumentFeatureRightsSnapshot
import com.nasrii0133.anla.tts.TtsUiState
import com.nasrii0133.anla.tts.TurkishTtsController
import com.nasrii0133.anla.ui.components.AnlaBadgeTone
import com.nasrii0133.anla.ui.components.AnlaEmptyState
import com.nasrii0133.anla.ui.components.AnlaErrorState
import com.nasrii0133.anla.ui.components.AnlaHelpBottomSheet
import com.nasrii0133.anla.ui.components.AnlaHelpIconButton
import com.nasrii0133.anla.ui.components.AnlaHelpItem
import com.nasrii0133.anla.ui.components.AnlaLoadingState
import com.nasrii0133.anla.ui.components.AnlaMaintenanceBanner
import com.nasrii0133.anla.ui.components.AnlaPrimaryButton
import com.nasrii0133.anla.ui.components.AnlaSecondaryButton
import com.nasrii0133.anla.ui.components.AnlaSpacing
import com.nasrii0133.anla.ui.components.AnlaStatusBadge
import com.nasrii0133.anla.ui.components.AnlaSurfaceCard
import com.nasrii0133.anla.ui.components.AnlaTopBar
import com.nasrii0133.anla.ui.components.DocumentFeatureRightsCard
import com.nasrii0133.anla.ui.components.TtsControlSection
import com.nasrii0133.anla.ui.theme.AnlaRadius
import com.nasrii0133.anla.ui.theme.AnlaThemeTokens
import com.nasrii0133.anla.viewmodel.AnalysisUiState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AnalysisResultScreen(
    analysisState: AnalysisUiState,
    ttsState: TtsUiState,
    snackbarHostState: SnackbarHostState,
    onBack: () -> Unit,
    onNavigateToScan: () -> Unit,
    onGenerateQuickSummary: () -> Unit,
    onRunGeminiAnalysis: () -> Unit,
    onOpenDocumentChat: () -> Unit,
    onTransferToComparison: () -> Unit,
    onExportPdf: (filePrefix: String, title: String, content: String) -> Unit,
    onCopyText: (label: String, text: String, successMessage: String, emptyMessage: String) -> Unit,
    onSpeakTts: (targetId: String, text: String) -> Unit,
    onPauseTts: () -> Unit,
    onResumeTts: () -> Unit,
    onStopTts: () -> Unit,
    onOpenPremium: () -> Unit,
    onDismissFifthScanPaywall: () -> Unit = {},
    featureRightsSnapshot: DocumentFeatureRightsSnapshot = DocumentFeatureRightsSnapshot(),
    aiMaintenanceActive: Boolean = false,
    isSignedIn: Boolean = true,
    onOpenSignInForAi: (() -> Unit)? = null
) {
    val colorScheme = MaterialTheme.colorScheme
    val ext = AnlaThemeTokens.colors
    var isOcrTextExpanded by rememberSaveable { mutableStateOf(true) }
    var showFeatureRights by rememberSaveable { mutableStateOf(false) }
    var showAnalysisHelp by rememberSaveable { mutableStateOf(false) }

    if (showAnalysisHelp) {
        AnlaHelpBottomSheet(
            title = "Analiz ve Gizlilik",
            items = listOf(
                AnlaHelpItem(
                    title = "Hızlı Özet (Cihaz İçi)",
                    body = "İnternet veya AI beklemeden belgenin ana noktalarını cihazında özetler."
                ),
                AnlaHelpItem(
                    title = "AI Analizi (Sunucu Korumalı)",
                    body = "Yalnızca metin güvenli sunucuya gönderilir; kişisel veriler (TC, IBAN, kart vb.) gönderim öncesi maskelenir."
                ),
                AnlaHelpItem(
                    title = "Belge Hakları",
                    body = "Her belge için Hızlı Özet, AI Analizi, Soru Sor, Karşılaştır ve PDF özellikleri 1 kez geçerlidir."
                )
            ),
            onDismiss = { showAnalysisHelp = false }
        )
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = colorScheme.background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            AnlaTopBar(
                title = stringResource(R.string.analysis_title),
                subtitle = "${analysisState.documentDisplayName} • ${analysisState.formattedTypeSummary}",
                onBack = onBack,
                trailingContent = {
                    AnlaHelpIconButton(
                        onClick = { showAnalysisHelp = true },
                        contentDescriptionText = "Analiz yardımı"
                    )
                }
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
            if (analysisState.isProcessingOcr) {
                AnlaLoadingState(
                    message = analysisState.processingProgress.ifBlank { "Belge okunuyor…" },
                    subtitle = "Metin hazırlanıyor…"
                )
            }

            // Belge meta bilgi özeti
            if (analysisState.documentType != null && !analysisState.isProcessingOcr && analysisState.recognizedText.isNotBlank()) {
                AnlaSurfaceCard(
                    containerColor = colorScheme.secondaryContainer,
                    borderColor = colorScheme.primary.copy(alpha = 0.2f),
                    contentPadding = PaddingValues(AnlaSpacing.Md)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = analysisState.formattedTypeSummary,
                                style = MaterialTheme.typography.titleSmall,
                                color = colorScheme.onSecondaryContainer
                            )
                            analysisState.extractionMethod?.let { method ->
                                Text(
                                    text = "İşleme yöntemi: ${method.turkishLabel}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colorScheme.onSecondaryContainer.copy(alpha = 0.85f)
                                )
                            }
                        }
                        AnlaStatusBadge(
                            text = "${analysisState.recognizedText.length} karakter",
                            tone = AnlaBadgeTone.BRAND
                        )
                    }
                }
            }

            if (analysisState.processingWarnings.isNotEmpty()) {
                AnlaSurfaceCard(contentPadding = PaddingValues(AnlaSpacing.Md)) {
                    Text(
                        text = "Belge Bilgilendirmesi",
                        style = MaterialTheme.typography.titleSmall,
                        color = colorScheme.onBackground
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    analysisState.processingWarnings.forEach { warning ->
                        Text(
                            text = "• $warning",
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            analysisState.quotaNotice?.let { notice ->
                AnlaErrorState(
                    title = "Ücretsiz Belge Kotası Doldu",
                    message = notice,
                    actionLabel = "Premium Planı İncele",
                    onAction = onOpenPremium
                )
            }

            analysisState.pageLimitExceededMessage?.let { limitMsg ->
                val showUpgrade = (analysisState.pageLimitAllowedPages ?: 0) <
                    com.nasrii0133.anla.subscription.SubscriptionCatalog.PRO_MAX_PAGES_PER_DOCUMENT
                AnlaErrorState(
                    title = "Belge Sayfa Sınırı Aşıldı",
                    message = limitMsg,
                    actionLabel = if (showUpgrade) "Planları İncele" else null,
                    onAction = if (showUpgrade) onOpenPremium else null
                )
            }

            if (analysisState.showFifthScanPaywallCard && !analysisState.isProcessingOcr) {
                AnlaSurfaceCard(
                    containerColor = ext.proContainer,
                    borderColor = ext.proAccent.copy(alpha = 0.45f)
                ) {
                    Text(
                        text = "5 ücretsiz tarama hakkın tamamlandı",
                        style = MaterialTheme.typography.titleSmall,
                        color = ext.onProContainer
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Bu belgenin sonucunu inceleyebilir, devam etmek için Plus veya Pro'ya geçebilirsin.",
                        style = MaterialTheme.typography.bodySmall,
                        color = ext.onProContainer.copy(alpha = 0.9f)
                    )
                    Spacer(modifier = Modifier.height(AnlaSpacing.Sm))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Sm)
                    ) {
                        Button(
                            onClick = onOpenPremium,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp),
                            shape = RoundedCornerShape(AnlaRadius.Pill),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colorScheme.primary,
                                contentColor = colorScheme.onPrimary
                            )
                        ) {
                            Text("Planları Gör", style = MaterialTheme.typography.labelLarge)
                        }
                        TextButton(
                            onClick = onDismissFifthScanPaywall,
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text("Kapat", color = ext.onProContainer)
                        }
                    }
                }
            }

            if (analysisState.status.isNotBlank() &&
                !analysisState.isProcessingOcr &&
                analysisState.pageLimitExceededMessage == null
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(AnlaRadius.Md),
                    color = colorScheme.primaryContainer
                ) {
                    Text(
                        text = analysisState.status,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(AnlaSpacing.Md)
                    )
                }
            }

            if (analysisState.recognizedText.isBlank() && !analysisState.isProcessingOcr) {
                AnlaEmptyState(
                    title = stringResource(R.string.analysis_empty_title),
                    description = stringResource(R.string.analysis_empty_desc),
                    actionLabel = stringResource(R.string.action_scan_document_cta),
                    onAction = onNavigateToScan
                )
                return@Column
            }

            if (analysisState.recognizedText.isNotBlank()) {
                // GRUP 1 — Belgeyi Oku (OCR / Çıkarılan İçerik)
                AnlaSurfaceCard(
                    modifier = Modifier.animateContentSize(animationSpec = tween(durationMillis = 200))
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Belgeyi Oku",
                                style = MaterialTheme.typography.labelMedium,
                                color = colorScheme.primary
                            )
                            Text(
                                text = "Belge İçeriği",
                                style = MaterialTheme.typography.titleMedium,
                                color = colorScheme.onBackground,
                                modifier = Modifier.semantics { heading() }
                            )
                        }
                        TextButton(
                            onClick = { isOcrTextExpanded = !isOcrTextExpanded },
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text(
                                text = if (isOcrTextExpanded) "Daralt" else "Genişlet",
                                style = MaterialTheme.typography.labelLarge,
                                color = colorScheme.primary
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    Text(
                        text = analysisState.recognizedText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colorScheme.onSurface,
                        maxLines = if (isOcrTextExpanded) Int.MAX_VALUE else 5,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                // GRUP 2 — Hızlı Özet (Cihaz içi, çevrimdışı)
                AnlaSurfaceCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Hızlı Özet",
                            style = MaterialTheme.typography.titleSmall,
                            color = colorScheme.onBackground,
                            modifier = Modifier
                                .weight(1f)
                                .semantics { heading() }
                        )
                        AnlaStatusBadge(
                            text = "Cihaz İçi • Aktif",
                            tone = AnlaBadgeTone.SUCCESS
                        )
                    }
                    Spacer(modifier = Modifier.height(AnlaSpacing.Md))

                    Button(
                        onClick = onGenerateQuickSummary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp),
                        shape = RoundedCornerShape(AnlaRadius.Pill),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colorScheme.secondary,
                            contentColor = colorScheme.onSecondary
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Bolt,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Hızlı Özet",
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }

                // Hızlı Özet Sonucu Kartı (oluşturulduysa hemen Hızlı Özet grubunun altında görünür)
                if (analysisState.summaryText.isNotEmpty()) {
                    QuickSummaryResultCard(
                        summaryText = analysisState.summaryText,
                        isExportingPdf = analysisState.isExportingPdf,
                        ttsState = ttsState,
                        onExportPdf = onExportPdf,
                        onCopyText = onCopyText,
                        onSpeakTts = onSpeakTts,
                        onPauseTts = onPauseTts,
                        onResumeTts = onResumeTts,
                        onStopTts = onStopTts
                    )
                }

                // GRUP 3 — PDF ve Paylaşım (Cihaz içi)
                AnlaSurfaceCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "PDF ve Paylaşım",
                            style = MaterialTheme.typography.titleSmall,
                            color = colorScheme.onBackground,
                            modifier = Modifier
                                .weight(1f)
                                .semantics { heading() }
                        )
                        AnlaStatusBadge(
                            text = "Cihaz İçi",
                            tone = AnlaBadgeTone.BRAND
                        )
                    }
                    Spacer(modifier = Modifier.height(AnlaSpacing.Md))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Sm)
                    ) {
                        AnlaSecondaryButton(
                            text = if (analysisState.isExportingPdf) "Hazırlanıyor…" else "PDF'e Dönüştür",
                            onClick = {
                                onExportPdf(
                                    "anla_belge_metni",
                                    "Belge İçeriği (${analysisState.documentDisplayName})",
                                    analysisState.recognizedText
                                )
                            },
                            enabled = !analysisState.isExportingPdf,
                            leadingIcon = Icons.Outlined.PictureAsPdf,
                            modifier = Modifier.weight(1f)
                        )

                        AnlaSecondaryButton(
                            text = "Metni Kopyala",
                            onClick = {
                                onCopyText(
                                    "ANLA OCR Metni",
                                    analysisState.recognizedText,
                                    "Belge metni panoya kopyalandı.",
                                    "Kopyalanacak metin bulunamadı."
                                )
                            },
                            leadingIcon = Icons.Outlined.ContentCopy,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // GRUP 4 — Gelişmiş AI İşlemleri (Bakım durumunda dürüstçe ayrıştırılır)
                AnlaSurfaceCard(
                    borderColor = if (aiMaintenanceActive) ext.warning.copy(alpha = 0.4f) else ext.subtleBorder
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Gelişmiş AI İşlemleri",
                            style = MaterialTheme.typography.titleSmall,
                            color = colorScheme.onBackground,
                            modifier = Modifier
                                .weight(1f)
                                .semantics { heading() }
                        )
                        AnlaStatusBadge(
                            text = if (aiMaintenanceActive) "Bakımda" else "Sunucu Korumalı",
                            tone = if (aiMaintenanceActive) AnlaBadgeTone.WARNING else AnlaBadgeTone.PRO
                        )
                    }

                    Spacer(modifier = Modifier.height(AnlaSpacing.Sm))

                    if (aiMaintenanceActive) {
                        AnlaMaintenanceBanner(
                            title = "Yapay Zekâ Özellikleri Geçici Bakımda",
                            message = "AI analizi, belgeye soru sorma ve AI karşılaştırma geçici bakım modundadır (kota tüketmez). Belgeyi Oku, Hızlı Özet, PDF oluşturma, metin kopyalama ve sesli okuma cihazınızda çalışmaya devam eder."
                        )
                        Spacer(modifier = Modifier.height(AnlaSpacing.Md))
                        AnlaSecondaryButton(
                            text = "AI ile Analiz Et (Bakımda)",
                            onClick = onRunGeminiAnalysis,
                            isLoading = analysisState.isAnalyzingAi,
                            leadingIcon = Icons.Outlined.AutoAwesome
                        )
                    } else {
                        AnlaPrimaryButton(
                            text = "AI ile Analiz Et",
                            loadingText = analysisState.aiProgress.ifBlank { "AI analiz ediyor…" },
                            isLoading = analysisState.isAnalyzingAi,
                            onClick = onRunGeminiAnalysis,
                            leadingIcon = Icons.Outlined.AutoAwesome,
                            pill = true
                        )
                    }

                    Spacer(modifier = Modifier.height(AnlaSpacing.Sm))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Sm)
                    ) {
                        AnlaSecondaryButton(
                            text = "Belgeye Soru Sor",
                            onClick = onOpenDocumentChat,
                            leadingIcon = Icons.Outlined.Forum,
                            highlighted = !aiMaintenanceActive,
                            modifier = Modifier.weight(1f)
                        )

                        AnlaSecondaryButton(
                            text = "Karşılaştır",
                            onClick = onTransferToComparison,
                            leadingIcon = Icons.AutoMirrored.Outlined.CompareArrows,
                            highlighted = !aiMaintenanceActive,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // Belge Başına Bağımsız Özellik Hakları (istek üzerine açılır — ekranı sade tutar)
                if (!analysisState.documentHash.isNullOrBlank()) {
                    TextButton(
                        onClick = { showFeatureRights = !showFeatureRights },
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text(
                            text = if (showFeatureRights) "Belge haklarını gizle" else "Belge haklarını gör",
                            style = MaterialTheme.typography.labelLarge,
                            color = colorScheme.primary
                        )
                    }
                    if (showFeatureRights) {
                        DocumentFeatureRightsCard(
                            snapshot = featureRightsSnapshot,
                            documentType = analysisState.documentType,
                            extractionMethod = analysisState.extractionMethod,
                            aiMaintenanceActive = aiMaintenanceActive,
                            hasSavedQuickSummary = analysisState.summaryText.isNotBlank(),
                            hasSavedAiAnalysis = analysisState.aiResult != null
                        )
                    }
                }
            }

            // Gemini AI Hata / Bakım Yanıtı Kartı
            if (analysisState.aiError != null) {
                val isGuestSignInRequired = !isSignedIn && onOpenSignInForAi != null
                val canRetryTransientAiError = !isGuestSignInRequired &&
                    !analysisState.isAnalyzingAi &&
                    !aiMaintenanceActive &&
                    !analysisState.aiError.contains("hakkı (1/1)", ignoreCase = true)
                AnlaErrorState(
                    title = if (isGuestSignInRequired) "AI Analizi İçin Giriş Gerekli" else "AI Analizi Tamamlanamadı",
                    message = analysisState.aiError,
                    actionLabel = when {
                        isGuestSignInRequired -> "Giriş Yap"
                        canRetryTransientAiError -> "Tekrar Dene"
                        else -> null
                    },
                    onAction = when {
                        isGuestSignInRequired -> onOpenSignInForAi
                        canRetryTransientAiError -> onRunGeminiAnalysis
                        else -> null
                    }
                )
            }

            // 7. Gemini AI Analiz Sonucu Kartı
            analysisState.aiResult?.let { result ->
                AiAnalysisResultCard(
                    result = result,
                    documentDisplayName = analysisState.documentDisplayName,
                    formattedTypeSummary = analysisState.formattedTypeSummary,
                    analysisDateLabel = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.forLanguageTag("tr-TR")).format(Date()),
                    isExportingPdf = analysisState.isExportingPdf,
                    ttsState = ttsState,
                    onExportPdf = onExportPdf,
                    onCopyText = onCopyText,
                    onSpeakTts = onSpeakTts,
                    onPauseTts = onPauseTts,
                    onResumeTts = onResumeTts,
                    onStopTts = onStopTts
                )
            }

            Spacer(modifier = Modifier.height(AnlaSpacing.Lg))
        }
    }
}

@Composable
fun QuickSummaryResultCard(
    summaryText: String,
    isExportingPdf: Boolean,
    ttsState: TtsUiState,
    onExportPdf: (filePrefix: String, title: String, content: String) -> Unit,
    onCopyText: (label: String, text: String, successMessage: String, emptyMessage: String) -> Unit,
    onSpeakTts: (targetId: String, text: String) -> Unit,
    onPauseTts: () -> Unit,
    onResumeTts: () -> Unit,
    onStopTts: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    AnlaSurfaceCard(
        containerColor = colorScheme.primaryContainer,
        borderColor = colorScheme.primary.copy(alpha = 0.25f)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Belgenin Hızlı Özeti",
                style = MaterialTheme.typography.titleMedium,
                color = colorScheme.onPrimaryContainer,
                modifier = Modifier
                    .weight(1f)
                    .semantics { heading() }
            )
            AnlaStatusBadge(
                text = "Cihaz İçi",
                tone = AnlaBadgeTone.SUCCESS
            )
        }
        Spacer(modifier = Modifier.height(AnlaSpacing.Sm))
        Text(
            text = summaryText,
            style = MaterialTheme.typography.bodyMedium,
            color = colorScheme.onPrimaryContainer
        )
        Spacer(modifier = Modifier.height(AnlaSpacing.Md))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Sm)
        ) {
            OutlinedButton(
                onClick = {
                    onExportPdf(
                        "anla_hizli_ozet",
                        "Belgenin Hızlı Özeti",
                        summaryText
                    )
                },
                enabled = !isExportingPdf,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp),
                shape = RoundedCornerShape(AnlaRadius.Sm),
                border = BorderStroke(1.dp, colorScheme.outline.copy(alpha = 0.5f)),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = colorScheme.surface,
                    contentColor = colorScheme.onBackground
                ),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
            ) {
                Text(
                    text = if (isExportingPdf) "Hazırlanıyor..." else "PDF Olarak Kaydet",
                    style = MaterialTheme.typography.labelMedium,
                    textAlign = TextAlign.Center
                )
            }

            OutlinedButton(
                onClick = {
                    onCopyText(
                        "ANLA Hızlı Özet",
                        summaryText,
                        "Hızlı özet panoya kopyalandı.",
                        "Kopyalanacak özet bulunamadı."
                    )
                },
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp),
                shape = RoundedCornerShape(AnlaRadius.Sm),
                border = BorderStroke(1.dp, colorScheme.outline.copy(alpha = 0.5f)),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = colorScheme.surface,
                    contentColor = colorScheme.onBackground
                ),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
            ) {
                Text(
                    text = "Özeti Kopyala",
                    style = MaterialTheme.typography.labelMedium,
                    textAlign = TextAlign.Center
                )
            }
        }
        Spacer(modifier = Modifier.height(AnlaSpacing.Md))
        TtsControlSection(
            label = "Hızlı Özeti Dinle",
            targetId = TurkishTtsController.TARGET_QUICK_SUMMARY,
            textToSpeak = summaryText,
            ttsState = ttsState,
            onSpeak = {
                onSpeakTts(TurkishTtsController.TARGET_QUICK_SUMMARY, summaryText)
            },
            onPause = onPauseTts,
            onResume = onResumeTts,
            onStop = onStopTts
        )
    }
}

@Composable
fun AiAnalysisResultCard(
    result: com.nasrii0133.anla.analysis.DocumentAnalysisResult,
    documentDisplayName: String,
    formattedTypeSummary: String,
    analysisDateLabel: String,
    isExportingPdf: Boolean,
    ttsState: TtsUiState,
    onExportPdf: (filePrefix: String, title: String, content: String) -> Unit,
    onCopyText: (label: String, text: String, successMessage: String, emptyMessage: String) -> Unit,
    onSpeakTts: (targetId: String, text: String) -> Unit,
    onPauseTts: () -> Unit,
    onResumeTts: () -> Unit,
    onStopTts: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    AnlaSurfaceCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Yapay Zekâ Analizi (Gemini)",
                style = MaterialTheme.typography.titleLarge,
                color = colorScheme.onBackground,
                modifier = Modifier
                    .weight(1f)
                    .semantics { heading() }
            )
            AnlaStatusBadge(
                text = "AI",
                tone = AnlaBadgeTone.PRO
            )
        }

        if (result.documentType.isNotBlank()) {
            Spacer(modifier = Modifier.height(AnlaSpacing.Md))
            Text(
                text = "Genel Konu / Belge Türü",
                style = MaterialTheme.typography.titleSmall,
                color = colorScheme.primary
            )
            Spacer(modifier = Modifier.height(4.dp))
            val topicText = if (result.detectedLanguage.isNotBlank()) {
                "${result.documentType} (${result.detectedLanguage})"
            } else {
                result.documentType
            }
            Text(
                text = topicText,
                style = MaterialTheme.typography.bodyMedium,
                color = colorScheme.onSurface
            )
        }

        Spacer(modifier = Modifier.height(AnlaSpacing.Md))
        Text(
            text = "Sade Türkçe Açıklama",
            style = MaterialTheme.typography.titleSmall,
            color = colorScheme.primary
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = result.summary,
            style = MaterialTheme.typography.bodyMedium,
            color = colorScheme.onSurface
        )

        Spacer(modifier = Modifier.height(AnlaSpacing.Md))
        TtsControlSection(
            label = "Sade Açıklamayı Sesli Dinle",
            targetId = TurkishTtsController.TARGET_AI_SUMMARY,
            textToSpeak = result.summary,
            ttsState = ttsState,
            onSpeak = {
                onSpeakTts(TurkishTtsController.TARGET_AI_SUMMARY, result.summary)
            },
            onPause = onPauseTts,
            onResume = onResumeTts,
            onStop = onStopTts
        )

        if (result.keyPoints.isNotEmpty()) {
            Spacer(modifier = Modifier.height(AnlaSpacing.Md))
            Text(
                text = "Önemli Noktalar",
                style = MaterialTheme.typography.titleSmall,
                color = colorScheme.primary
            )
            Spacer(modifier = Modifier.height(4.dp))
            result.keyPoints.forEach { point ->
                Text(
                    text = "• $point",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colorScheme.onSurface,
                    modifier = Modifier.padding(bottom = 4.dp)
                )
            }
        }

        if (result.difficultTerms.isNotEmpty()) {
            Spacer(modifier = Modifier.height(AnlaSpacing.Md))
            Text(
                text = "Zor Terimler",
                style = MaterialTheme.typography.titleSmall,
                color = colorScheme.primary
            )
            Spacer(modifier = Modifier.height(4.dp))
            result.difficultTerms.forEach { item ->
                Text(
                    text = "${item.term}: ${item.explanation}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colorScheme.onSurface,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
            }
        }

        if (result.criticalDetails.isNotEmpty()) {
            Spacer(modifier = Modifier.height(AnlaSpacing.Md))
            Text(
                text = "Kritik Detaylar",
                style = MaterialTheme.typography.titleSmall,
                color = colorScheme.primary
            )
            Spacer(modifier = Modifier.height(4.dp))
            result.criticalDetails.forEach { detail ->
                Text(
                    text = "• $detail",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colorScheme.onSurface,
                    modifier = Modifier.padding(bottom = 4.dp)
                )
            }
        }

        if (!result.notice.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(AnlaSpacing.Sm))
            Text(
                text = result.notice,
                style = MaterialTheme.typography.bodySmall,
                color = colorScheme.onSurfaceVariant
            )
        }

        val hasExportable = result.hasExportableContent()
        Spacer(modifier = Modifier.height(AnlaSpacing.Md))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Sm)
        ) {
            AnlaSecondaryButton(
                text = if (isExportingPdf) "Hazırlanıyor…" else "PDF Olarak Kaydet",
                onClick = {
                    val exportText = result.toExportableText(
                        documentLabel = documentDisplayName,
                        documentFormatLabel = formattedTypeSummary,
                        analysisDateLabel = analysisDateLabel
                    )
                    onExportPdf(
                        "anla_ai_analiz",
                        "Yapay Zekâ Belge Analizi",
                        exportText
                    )
                },
                enabled = hasExportable && !isExportingPdf,
                leadingIcon = Icons.Outlined.PictureAsPdf,
                modifier = Modifier.weight(1f)
            )

            AnlaSecondaryButton(
                text = "Analizi Kopyala",
                onClick = {
                    onCopyText(
                        "ANLA AI Analiz Sonucu",
                        result.toExportableText(
                            documentLabel = documentDisplayName,
                            documentFormatLabel = formattedTypeSummary,
                            analysisDateLabel = analysisDateLabel
                        ),
                        "AI analiz sonucu panoya kopyalandı.",
                        "Kopyalanacak analiz sonucu bulunamadı."
                    )
                },
                enabled = hasExportable,
                leadingIcon = Icons.Outlined.ContentCopy,
                modifier = Modifier.weight(1f)
            )
        }
    }
}
