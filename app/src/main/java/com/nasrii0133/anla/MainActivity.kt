
package com.nasrii0133.anla

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.nasrii0133.anla.analysis.AnalysisOutcome
import com.nasrii0133.anla.analysis.DocumentAnalysisResult
import com.nasrii0133.anla.analysis.GeminiDocumentAnalyzer
import com.nasrii0133.anla.analysis.OfflineRuleBasedAnalyzer
import com.nasrii0133.anla.ui.theme.ANLATheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(
                lightScrim = AndroidColor.TRANSPARENT,
                darkScrim = AndroidColor.TRANSPARENT
            ),
            navigationBarStyle = SystemBarStyle.auto(
                lightScrim = AndroidColor.argb(0xE6, 0xF5, 0xF8, 0xFA),
                darkScrim = AndroidColor.argb(0xCC, 0x0E, 0x17, 0x26)
            )
        )
        setContent {
            ANLATheme {
                ANLAHomeScreen()
            }
        }
    }
}

@Composable
fun ANLAHomeScreen() {
    val context = LocalContext.current
    val offlineAnalyzer = remember { OfflineRuleBasedAnalyzer() }
    val geminiAnalyzer = remember { GeminiDocumentAnalyzer() }
    val coroutineScope = rememberCoroutineScope()

    var recognizedText by remember { mutableStateOf("") }
    var summaryText by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var aiResult by remember { mutableStateOf<DocumentAnalysisResult?>(null) }
    var isAnalyzingAi by remember { mutableStateOf(false) }
    var aiError by remember { mutableStateOf<String?>(null) }
    var aiJob by remember { mutableStateOf<Job?>(null) }
    var activeAiRequestId by remember { mutableLongStateOf(0L) }
    var activeOcrRequestId by remember { mutableLongStateOf(0L) }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            val ocrRequestId = activeOcrRequestId + 1
            activeOcrRequestId = ocrRequestId
            activeAiRequestId += 1
            aiJob?.cancel()
            aiJob = null
            isAnalyzingAi = false
            aiResult = null
            aiError = null
            status = "Belge inceleniyor..."
            recognizedText = ""
            summaryText = ""

            try {
                val image = InputImage.fromFilePath(context, uri)
                val recognizer = TextRecognition.getClient(
                    TextRecognizerOptions.DEFAULT_OPTIONS
                )

                recognizer.process(image)
                    .addOnSuccessListener { visionText ->
                        if (activeOcrRequestId == ocrRequestId) {
                            val extractedText = visionText.text
                            if (extractedText.isBlank()) {
                                recognizedText = ""
                                status = "Görselde okunabilir bir yazı bulunamadı."
                            } else {
                                recognizedText = extractedText
                                status = "Belgedeki yazılar başarıyla çıkarıldı."
                            }
                        }

                        recognizer.close()
                    }
                    .addOnFailureListener {
                        if (activeOcrRequestId == ocrRequestId) {
                            status = "Belge okunurken bir hata oluştu."
                        }
                        recognizer.close()
                    }
                    .addOnCanceledListener {
                        recognizer.close()
                    }

            } catch (e: Exception) {
                if (activeOcrRequestId == ocrRequestId) {
                    status = "Görsel açılamadı: ${e.localizedMessage}"
                }
            }
        }
    }

    val colorScheme = MaterialTheme.colorScheme

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = colorScheme.background
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(modifier = Modifier.height(20.dp))

            Text(
                text = "ANLA",
                fontSize = 38.sp,
                fontWeight = FontWeight.ExtraBold,
                color = colorScheme.onBackground,
                letterSpacing = 5.sp
            )

            Text(
                text = "Karmaşık belgeleri kolayca anla.",
                fontSize = 15.sp,
                color = colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(48.dp))

            Box(
                modifier = Modifier
                    .size(125.dp)
                    .background(
                        color = colorScheme.primaryContainer,
                        shape = RoundedCornerShape(32.dp)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "▤",
                    fontSize = 65.sp,
                    color = colorScheme.tertiary
                )
            }

            Spacer(modifier = Modifier.height(35.dp))

            Text(
                text = "Belgelerini bizimle keşfet",
                fontSize = 21.sp,
                fontWeight = FontWeight.Bold,
                color = colorScheme.onBackground
            )

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = "Metinleri tara, sade açıklamalarını gör ve önemli noktaları kolayca öğren.",
                fontSize = 14.sp,
                color = colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                lineHeight = 21.sp
            )

            Spacer(modifier = Modifier.height(35.dp))

            Button(
                onClick = { imagePicker.launch("image/*") },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(58.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colorScheme.primary,
                    contentColor = colorScheme.onPrimary
                )
            ) {
                Text(
                    text = "Belge Tara",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = colorScheme.onPrimary
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            OutlinedButton(
                onClick = { imagePicker.launch("image/*") },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(58.dp),
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.5.dp, colorScheme.outline),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = colorScheme.surface,
                    contentColor = colorScheme.onBackground
                )
            ) {
                Text(
                    text = "Galeriden Seç",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colorScheme.onBackground
                )
            }

            if (status.isNotEmpty()) {
                Spacer(modifier = Modifier.height(25.dp))

                Text(
                    text = status,
                    color = colorScheme.tertiary,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
            }

            if (recognizedText.isNotBlank()) {
                Spacer(modifier = Modifier.height(15.dp))

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = colorScheme.surface
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp)
                    ) {
                        Text(
                            text = "Belgeden Çıkarılan Metin",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.onBackground
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        Text(
                            text = recognizedText,
                            fontSize = 14.sp,
                            color = colorScheme.onSurface,
                            lineHeight = 21.sp
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                Button(
                    onClick = {
                        summaryText = offlineAnalyzer.createQuickSummary(recognizedText)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(55.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colorScheme.secondary,
                        contentColor = colorScheme.onSecondary
                    )
                ) {
                    Text(
                        text = "Hızlı Özet Oluştur",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = colorScheme.onSecondary
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                Button(
                    onClick = {
                        if (isAnalyzingAi || recognizedText.isBlank()) return@Button
                        val requestId = activeAiRequestId + 1
                        activeAiRequestId = requestId
                        isAnalyzingAi = true
                        aiError = null
                        val currentText = recognizedText
                        aiJob = coroutineScope.launch {
                            try {
                                val outcome = geminiAnalyzer.analyze(currentText)
                                if (activeAiRequestId != requestId) return@launch
                                when (outcome) {
                                    is AnalysisOutcome.Success -> {
                                        aiResult = outcome.result
                                        aiError = null
                                    }

                                    is AnalysisOutcome.Failure -> {
                                        aiResult = null
                                        aiError = outcome.message
                                    }
                                }
                            } finally {
                                if (activeAiRequestId == requestId) {
                                    isAnalyzingAi = false
                                    aiJob = null
                                }
                            }
                        }
                    },
                    enabled = !isAnalyzingAi,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(55.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colorScheme.primary,
                        contentColor = colorScheme.onPrimary,
                        disabledContainerColor = colorScheme.primary.copy(alpha = 0.65f),
                        disabledContentColor = colorScheme.onPrimary
                    )
                ) {
                    if (isAnalyzingAi) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            color = colorScheme.onPrimary,
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "AI analiz ediyor...",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.onPrimary
                        )
                    } else {
                        Text(
                            text = "AI ile Analiz Et",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.onPrimary
                        )
                    }
                }
            }

            if (summaryText.isNotEmpty()) {
                Spacer(modifier = Modifier.height(15.dp))

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = colorScheme.primaryContainer
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp)
                    ) {
                        Text(
                            text = "Belgenin Hızlı Özeti",
                            fontSize = 18.sp,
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
                    }
                }
            }

            if (aiError != null) {
                Spacer(modifier = Modifier.height(15.dp))

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = colorScheme.errorContainer
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp)
                    ) {
                        Text(
                            text = "AI Analizi Tamamlanamadı",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.error
                        )

                        Spacer(modifier = Modifier.height(6.dp))

                        Text(
                            text = aiError.orEmpty(),
                            fontSize = 14.sp,
                            color = colorScheme.onErrorContainer,
                            lineHeight = 20.sp
                        )
                    }
                }
            }

            aiResult?.let { result ->
                Spacer(modifier = Modifier.height(15.dp))

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = colorScheme.surface
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp)
                    ) {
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

                        if (!result.notice.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = result.notice,
                                fontSize = 12.sp,
                                color = colorScheme.onSurfaceVariant,
                                lineHeight = 18.sp
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(35.dp))

            Text(
                text = "ANLA • Belgelerini anlamanın kolay yolu",
                fontSize = 12.sp,
                color = colorScheme.onSurfaceVariant
            )
        }
    }
}
