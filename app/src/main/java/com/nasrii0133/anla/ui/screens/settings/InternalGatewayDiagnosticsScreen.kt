package com.nasrii0133.anla.ui.screens.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nasrii0133.anla.BuildConfig
import com.nasrii0133.anla.gateway.InternalDiagnosticOutcome
import com.nasrii0133.anla.gateway.InternalGatewayDiagnosticsRunner
import com.nasrii0133.anla.security.AppSigningCertFingerprintReader
import com.nasrii0133.anla.ui.components.AnlaCorners
import com.nasrii0133.anla.ui.components.AnlaSpacing
import com.nasrii0133.anla.ui.components.AnlaTopBar
import kotlinx.coroutines.launch

/**
 * Yalnızca kontrollü dahili tanı derlemelerinde (`BuildConfig.ENABLE_INTERNAL_GATEWAY_DIAGNOSTICS == true`)
 * erişilebilen sunucu güvenlik ve Release Play Integrity doğrulama ekranı.
 * Normal son kullanıcı ve Closed Testing release derlemelerinde kesinlikle erişilemez.
 */
@Composable
fun InternalGatewayDiagnosticsScreen(
    currentUid: String?,
    onBack: () -> Unit
) {
    if (!BuildConfig.ENABLE_INTERNAL_GATEWAY_DIAGNOSTICS) {
        return
    }

    val colorScheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val runner = remember { InternalGatewayDiagnosticsRunner() }
    val signingCertSha256 = remember(context) {
        AppSigningCertFingerprintReader.readPrimarySha256(context)
    }
    var snapshot by remember(currentUid, signingCertSha256) {
        mutableStateOf(
            runner.createInitialSnapshot(
                currentUid = currentUid,
                signingCertSha256 = signingCertSha256
            )
        )
    }

    fun executeCheck(block: suspend () -> com.nasrii0133.anla.gateway.InternalDiagnosticRecord) {
        if (snapshot.isRunning) return
        scope.launch {
            snapshot = snapshot.copy(isRunning = true)
            val record = block()
            snapshot = snapshot.copy(
                isRunning = false,
                lastRecord = record,
                history = (listOf(record) + snapshot.history).take(6)
            )
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = colorScheme.background,
        topBar = {
            AnlaTopBar(
                title = "Dahili Gateway Doğrulama",
                subtitle = "Internal Test • Play Integrity & Güvenlik",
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
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(AnlaCorners.Md),
                colors = CardDefaults.cardColors(containerColor = colorScheme.surface),
                border = BorderStroke(1.dp, colorScheme.outline.copy(alpha = 0.25f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(AnlaSpacing.Lg),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Çalışma Ortamı Özeti",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = colorScheme.onBackground
                    )
                    Text(
                        text = "Gateway Modu: ${snapshot.endpointMode.name} (${snapshot.region})",
                        fontSize = 13.sp,
                        color = colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "App Check Sağlayıcısı: ${snapshot.appCheckInstallStatus}",
                        fontSize = 13.sp,
                        color = colorScheme.onSurfaceVariant
                    )
                    if (!snapshot.signingCertSha256.isNullOrBlank()) {
                        Text(
                            text = "Yüklü APK İmza SHA-256:\n${snapshot.signingCertSha256}",
                            fontSize = 11.sp,
                            color = colorScheme.onSurfaceVariant,
                            lineHeight = 16.sp
                        )
                    }
                    Text(
                        text = if (snapshot.isSignedIn) {
                            "Firebase Auth: Oturum Açık (UID: ${snapshot.maskedUid})"
                        } else {
                            "Firebase Auth: Oturum Yok (Misafir)"
                        },
                        fontSize = 13.sp,
                        color = colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Gizlilik: Token, e-posta ve gerçek belge içeriği bu ekranda gösterilmez.",
                        fontSize = 12.sp,
                        color = colorScheme.onSurfaceVariant
                    )
                }
            }

            if (snapshot.isRunning) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            Button(
                onClick = {
                    executeCheck { runner.runQuotaAndAppCheckTest(snapshot.isSignedIn) }
                },
                enabled = !snapshot.isRunning,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                shape = RoundedCornerShape(AnlaCorners.Sm)
            ) {
                Text(
                    text = "1. Kota & App Check Kontrolü (getQuotaStatusGateway)",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            OutlinedButton(
                onClick = {
                    executeCheck { runner.runAiDisabledFailClosedTest() }
                },
                enabled = !snapshot.isRunning,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                shape = RoundedCornerShape(AnlaCorners.Sm)
            ) {
                Text(
                    text = "2. AI Kapalı / Fail-Closed Kontrolü (Test 8)",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            OutlinedButton(
                onClick = {
                    executeCheck { runner.runPrivilegeSpoofProbeTest() }
                },
                enabled = !snapshot.isRunning,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                shape = RoundedCornerShape(AnlaCorners.Sm)
            ) {
                Text(
                    text = "3. Yetki Manipülasyonu Sunucu Reddi (Test 7)",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            OutlinedButton(
                onClick = {
                    executeCheck { runner.runControlledSingleSyntheticAnalysisTest() }
                },
                enabled = !snapshot.isRunning,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                shape = RoundedCornerShape(AnlaCorners.Sm)
            ) {
                Text(
                    text = "4. Kontrollü Tek Sentetik Canlı Analiz (1 İstek)",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            snapshot.history.forEach { rec ->
                val statusLabel = when (rec.outcome) {
                    InternalDiagnosticOutcome.SUCCESS -> "BAŞARILI"
                    InternalDiagnosticOutcome.EXPECTED_REJECTION -> "BEKLENEN GÜVENLİ RET"
                    InternalDiagnosticOutcome.FAILURE -> "BAŞARISIZ / ENGEL"
                }
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(AnlaCorners.Md),
                    colors = CardDefaults.cardColors(containerColor = colorScheme.surface),
                    border = BorderStroke(1.dp, colorScheme.outline.copy(alpha = 0.25f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(AnlaSpacing.Md),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "${rec.kind.title} • $statusLabel",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.onBackground
                        )
                        Text(
                            text = "Kod: ${rec.categoryLabel}",
                            fontSize = 12.sp,
                            color = colorScheme.primary
                        )
                        Text(
                            text = rec.summary,
                            fontSize = 12.sp,
                            color = colorScheme.onSurfaceVariant,
                            lineHeight = 18.sp
                        )
                    }
                }
            }
        }
    }
}
