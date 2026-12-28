package com.nasrii0133.anla.ui.screens.analysis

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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nasrii0133.anla.R
import com.nasrii0133.anla.quota.DocumentFeatureRightsSnapshot
import com.nasrii0133.anla.tts.TtsUiState
import com.nasrii0133.anla.tts.TurkishTtsController
import com.nasrii0133.anla.ui.components.AnlaCorners
import com.nasrii0133.anla.ui.components.AnlaEmptyState
import com.nasrii0133.anla.ui.components.AnlaErrorState
import com.nasrii0133.anla.ui.components.AnlaLoadingState
import com.nasrii0133.anla.ui.components.AnlaSpacing
import com.nasrii0133.anla.ui.components.AnlaTopBar
import com.nasrii0133.anla.ui.components.DocumentFeatureRightsCard
import com.nasrii0133.anla.ui.components.TtsControlSection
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
    featureRightsSnapshot: DocumentFeatureRightsSnapshot = DocumentFeatureRightsSnapshot(),
    aiMaintenanceActive: Boolean = false
) {
    val colorScheme = MaterialTheme.colorScheme
    var isOcrTextExpanded by rememberSaveable { mutableStateOf(true) }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = colorScheme.background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            AnlaTopBar(
                title = stringResource(R.string.analysis_title),
                subtitle = "${analysisState.documentDisplayName} • ${analysisState.formattedTypeSummary}",
                onBack = onBack
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = AnlaSpacing.Lg, vertical = AnlaSpacing.Md),
            verticalArrangement = Arrangement.spacedBy(AnlaSpacing.Md)
        ) {
            if (analysisState.isProcessingOcr) {
                AnlaLoadingState(
                    message = analysisState.processingProgress.ifBlank { "Belge içeriği çıkarılıyor..." }
                )
            }

            // Belge türü, sayfa sayısı ve çıkarma yöntemi üst bilgi şeridi
            if (analysisState.documentType != null && !analysisState.isProcessingOcr && analysisState.recognizedText.isNotBlank()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(AnlaCorners.Sm),
                    color = colorScheme.secondaryContainer
                ) {
                    Column(
                        modifier = Modifier.padding(AnlaSpacing.Md),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = analysisState.formattedTypeSummary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.onSecondaryContainer
                        )
                        analysisState.extractionMethod?.let { method ->
                            Text(
                                text = "İşleme yöntemi: ${method.turkishLabel}",
                                fontSize = 12.sp,
                                color = colorScheme.onSecondaryContainer.copy(alpha = 0.85f)
                            )
                        }
                    }
                }
            }

            if (analysisState.processingWarnings.isNotEmpty()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(AnlaCorners.Sm),
                    color = colorScheme.surface,
                    border = BorderStroke(1.dp, colorScheme.outline.copy(alpha = 0.4f))
                ) {
                    Column(
                        modifier = Modifier.padding(AnlaSpacing.Md),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Belge Bilgilendirmesi",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.onBackground
                        )
                        analysisState.processingWarnings.forEach { warning ->
                            Text(
                                text = "• $warning",
                                fontSize = 12.sp,
                                color = colorScheme.onSurfaceVariant,
                                lineHeight = 18.sp
                            )
                        }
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

            if (analysisState.status.isNotBlank() && !analysisState.isProcessingOcr) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(AnlaCorners.Sm),
                    color = colorScheme.primaryContainer
                ) {
                    Text(
                        text = analysisState.status,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colorScheme.onPrimaryContainer,
                        lineHeight = 19.sp,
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
                // 1. Çıkarılan OCR Metni Kartı (genişletilebilir/daraltılabilir)
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(AnlaCorners.Md),
                    colors = CardDefaults.cardColors(containerColor = colorScheme.surface),
                    border = BorderStroke(1.dp, colorScheme.outline.copy(alpha = 0.25f))
                ) {
                    Column(modifier = Modifier.padding(AnlaSpacing.Lg)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Belge İçeriği",
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold,
                                color = colorScheme.onBackground,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = { isOcrTextExpanded = !isOcrTextExpanded },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text(
                                    text = if (isOcrTextExpanded) "Daralt" else "Genişlet",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = colorScheme.tertiary
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(6.dp))

                        Text(
                            text = analysisState.recognizedText,
                            fontSize = 14.sp,
                            color = colorScheme.onSurface,
                            lineHeight = 21.sp,
                            maxLines = if (isOcrTextExpanded) Int.MAX_VALUE else 5,
                            overflow = TextOverflow.Ellipsis
                        )

                        Spacer(modifier = Modifier.height(14.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    onExportPdf(
                                        "anla_belge_metni",
                                        "Belge İçeriği (${analysisState.documentDisplayName})",
                                        analysisState.recognizedText
                                    )
                                },
                                enabled = !analysisState.isExportingPdf,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp),
                                shape = RoundedCornerShape(AnlaCorners.Sm),
                                border = BorderStroke(1.dp, colorScheme.outline),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    text = if (analysisState.isExportingPdf) "Hazırlanıyor..." else "PDF'e Dönüştür",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colorScheme.onBackground,
                                    textAlign = TextAlign.Center
                                )
                            }

                            OutlinedButton(
                                onClick = {
                                    onCopyText(
                                        "ANLA OCR Metni",
                                        analysisState.recognizedText,
                                        "Belge metni panoya kopyalandı.",
                                        "Kopyalanacak metin bulunamadı."
                                    )
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp),
                                shape = RoundedCornerShape(AnlaCorners.Sm),
                                border = BorderStroke(1.dp, colorScheme.outline),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    text = "Metni Kopyala",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colorScheme.onBackground,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                }

                // Belge başına bağımsız özellik hakları (ana tarama kotasından ayrı gösterilir)
                if (!analysisState.documentHash.isNullOrBlank()) {
                    DocumentFeatureRightsCard(
                        snapshot = featureRightsSnapshot,
                        documentType = analysisState.documentType,
                        extractionMethod = analysisState.extractionMethod,
                        aiMaintenanceActive = aiMaintenanceActive,
                        hasSavedQuickSummary = analysisState.summaryText.isNotBlank(),
                        hasSavedAiAnalysis = analysisState.aiResult != null
                    )
                }

                // 2. Analiz & Özet & Soru-Cevap İşlem Butonları
                Button(
                    onClick = onGenerateQuickSummary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp),
                    shape = RoundedCornerShape(AnlaCorners.Md),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colorScheme.secondary,
                        contentColor = colorScheme.onSecondary
                    )
                ) {
                    Text(
                        text = "Hızlı Özet Oluştur",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                Button(
                    onClick = onRunGeminiAnalysis,
                    enabled = !analysisState.isAnalyzingAi,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp),
                    shape = RoundedCornerShape(AnlaCorners.Md),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colorScheme.primary,
                        contentColor = colorScheme.onPrimary,
                        disabledContainerColor = colorScheme.primary.copy(alpha = 0.65f),
                        disabledContentColor = colorScheme.onPrimary
                    )
                ) {
                    if (analysisState.isAnalyzingAi) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            color = colorScheme.onPrimary,
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "AI analiz ediyor...",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                    } else {
                        Text(
                            text = "AI ile Analiz Et",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onOpenDocumentChat,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 50.dp),
                        shape = RoundedCornerShape(AnlaCorners.Md),
                        border = BorderStroke(1.5.dp, colorScheme.primary),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = "Belgeye Soru Sor",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.primary,
                            textAlign = TextAlign.Center
                        )
                    }

                    OutlinedButton(
                        onClick = onTransferToComparison,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 50.dp),
                        shape = RoundedCornerShape(AnlaCorners.Md),
                        border = BorderStroke(1.5.dp, colorScheme.tertiary),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = "Karşılaştır",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.tertiary,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }

            // 3. Hızlı Özet Kartı + PDF + Kopyala + TTS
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

            // 4. Gemini AI Hata Kartı
            if (analysisState.aiError != null) {
                AnlaErrorState(
                    title = "AI Analizi Tamamlanamadı",
                    message = analysisState.aiError
                )
            }

            // 5. Gemini AI Analiz Sonucu Kartı + TTS + PDF + Kopyala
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
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(AnlaCorners.Md),
        colors = CardDefaults.cardColors(containerColor = colorScheme.primaryContainer)
    ) {
        Column(modifier = Modifier.padding(AnlaSpacing.Lg)) {
            Text(
                text = "Belgenin Hızlı Özeti",
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                color = colorScheme.onPrimaryContainer
            )
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = summaryText,
                fontSize = 14.sp,
                color = colorScheme.onPrimaryContainer,
                lineHeight = 21.sp
            )
            Spacer(modifier = Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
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
                    shape = RoundedCornerShape(AnlaCorners.Sm),
                    border = BorderStroke(1.dp, colorScheme.outline),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = colorScheme.surface,
                        contentColor = colorScheme.onBackground
                    ),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = if (isExportingPdf) "Hazırlanıyor..." else "PDF Olarak Kaydet",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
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
                    shape = RoundedCornerShape(AnlaCorners.Sm),
                    border = BorderStroke(1.dp, colorScheme.outline),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = colorScheme.surface,
                        contentColor = colorScheme.onBackground
                    ),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = "Özeti Kopyala",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center
                    )
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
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
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(AnlaCorners.Md),
        colors = CardDefaults.cardColors(containerColor = colorScheme.surface),
        border = BorderStroke(1.dp, colorScheme.outline.copy(alpha = 0.25f))
    ) {
        Column(modifier = Modifier.padding(AnlaSpacing.Lg)) {
            Text(
                text = "Yapay Zekâ Analizi (Gemini)",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = colorScheme.onBackground
            )

            if (result.documentType.isNotBlank()) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "Genel Konu / Belge Türü",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = colorScheme.tertiary
                )
                Spacer(modifier = Modifier.height(4.dp))
                val topicText = if (result.detectedLanguage.isNotBlank()) {
                    "${result.documentType} (${result.detectedLanguage})"
                } else {
                    result.documentType
                }
                Text(
                    text = topicText,
                    fontSize = 14.sp,
                    color = colorScheme.onSurface,
                    lineHeight = 20.sp
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = "Sade Türkçe Açıklama",
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = colorScheme.tertiary
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = result.summary,
                fontSize = 14.sp,
                color = colorScheme.onSurface,
                lineHeight = 21.sp
            )

            Spacer(modifier = Modifier.height(12.dp))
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
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "Önemli Noktalar",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = colorScheme.tertiary
                )
                Spacer(modifier = Modifier.height(4.dp))
                result.keyPoints.forEach { point ->
                    Text(
                        text = "• $point",
                        fontSize = 14.sp,
                        color = colorScheme.onSurface,
                        lineHeight = 20.sp,
                        modifier = Modifier.padding(bottom = 4.dp)
                    )
                }
            }

            if (result.difficultTerms.isNotEmpty()) {
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "Zor Terimler",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = colorScheme.tertiary
                )
                Spacer(modifier = Modifier.height(4.dp))
                result.difficultTerms.forEach { item ->
                    Text(
                        text = "${item.term}: ${item.explanation}",
                        fontSize = 14.sp,
                        color = colorScheme.onSurface,
                        lineHeight = 20.sp,
                        modifier = Modifier.padding(bottom = 6.dp)
                    )
                }
            }

            if (result.criticalDetails.isNotEmpty()) {
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "Kritik Detaylar",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = colorScheme.tertiary
                )
                Spacer(modifier = Modifier.height(4.dp))
                result.criticalDetails.forEach { detail ->
                    Text(
                        text = "• $detail",
                        fontSize = 14.sp,
                        color = colorScheme.onSurface,
                        lineHeight = 20.sp,
                        modifier = Modifier.padding(bottom = 4.dp)
                    )
                }
            }

            if (!result.notice.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = result.notice,
                    fontSize = 12.sp,
                    color = colorScheme.onSurfaceVariant,
                    lineHeight = 18.sp
                )
            }

            val hasExportable = result.hasExportableContent()
            Spacer(modifier = Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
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
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                    shape = RoundedCornerShape(AnlaCorners.Sm),
                    border = BorderStroke(
                        1.dp,
                        if (hasExportable) colorScheme.outline else colorScheme.outline.copy(alpha = 0.35f)
                    ),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = if (isExportingPdf) "Hazırlanıyor..." else "PDF Olarak Kaydet",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colorScheme.onBackground,
                        textAlign = TextAlign.Center
                    )
                }

                OutlinedButton(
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
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                    shape = RoundedCornerShape(AnlaCorners.Sm),
                    border = BorderStroke(
                        1.dp,
                        if (hasExportable) colorScheme.outline else colorScheme.outline.copy(alpha = 0.35f)
                    ),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = "Analizi Kopyala",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colorScheme.onBackground,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}
