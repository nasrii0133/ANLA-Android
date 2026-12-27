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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nasrii0133.anla.quota.DocumentQuotaState
import com.nasrii0133.anla.subscription.EntitlementQuotaUiState
import com.nasrii0133.anla.subscription.PlanTier
import com.nasrii0133.anla.subscription.SubscriptionCatalog

/**
 * Faz 5.2 minimum entegrasyonu: gerçek [EntitlementQuotaUiState] durumunu gösterir.
 *
 * Planlanan fiyatlar yalnızca [SubscriptionCatalog] referans değerleridir;
 * Faz 5.4'te Google Play Billing ProductDetails'ten dönen gerçek lokalize fiyatlarla değiştirilecektir.
 * Kapsamlı görsel yeniden tasarım Faz 5.3'e bırakılmıştır.
 */
@Composable
fun PremiumPlanScreen(
    quotaState: DocumentQuotaState,
    onBack: () -> Unit,
    entitlementState: EntitlementQuotaUiState = EntitlementQuotaUiState.fromLegacyQuotaState(quotaState)
) {
    val colorScheme = MaterialTheme.colorScheme
    var showComingSoonInfo by remember { mutableStateOf(false) }

    val maxDocs = entitlementState.totalDocuments.coerceAtLeast(1)
    val usedCount = entitlementState.usedDocuments.coerceIn(0, maxDocs)
    val remainingCount = entitlementState.remainingDocuments.coerceIn(0, maxDocs)
    val progress = entitlementState.progressFraction
    val activePlanLabel = when (entitlementState.activePlan) {
        PlanTier.FREE -> "Ücretsiz"
        PlanTier.PLUS -> "Plus"
        PlanTier.PRO -> "Pro"
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = colorScheme.background,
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
                            text = "Planlar ve ANLA Premium",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Ücretsiz kullanım kotası ve planlanan abonelik",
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
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = colorScheme.primaryContainer
                )
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Mevcut Plan: $activePlanLabel",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.onPrimaryContainer
                        )
                        Text(
                            text = when {
                                entitlementState.isLoading -> "Yükleniyor…"
                                !entitlementState.hasVerifiedQuota -> "Doğrulanamadı"
                                else -> "$usedCount / $maxDocs belge"
                            },
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.onPrimaryContainer
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    if (entitlementState.isLoading) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp),
                            color = colorScheme.primary,
                            trackColor = colorScheme.surface.copy(alpha = 0.65f)
                        )
                    } else {
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp),
                            color = if (entitlementState.isQuotaExhausted) colorScheme.error else colorScheme.primary,
                            trackColor = colorScheme.surface.copy(alpha = 0.65f)
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Text(
                        text = when {
                            entitlementState.isLoading ->
                                "Yerel ücretsiz kullanım kotanız yükleniyor…"

                            entitlementState.errorMessage != null ->
                                entitlementState.errorMessage

                            entitlementState.isQuotaExhausted ->
                                "Ücretsiz $maxDocs farklı belge işleme hakkınız doldu. Daha önce işlediğiniz belgeleri ve kayıtlı geçmişinizi açmaya devam edebilirsiniz."

                            else ->
                                "Kalan ücretsiz belge hakkınız: $remainingCount / $maxDocs. Aynı belgeyi tekrar işlediğinizde ek hak düşmez."
                        },
                        fontSize = 13.sp,
                        color = colorScheme.onPrimaryContainer,
                        lineHeight = 19.sp
                    )
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = colorScheme.surface),
                border = BorderStroke(1.dp, colorScheme.outline.copy(alpha = 0.4f))
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Ücretsiz Plan",
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.onBackground
                        )
                        Text(
                            text = "Aktif",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.tertiary
                        )
                    }

                    Text(
                        text = "Toplam ${quotaState.maxFreeDocuments} farklı belge işleme hakkı",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colorScheme.onSurface
                    )

                    PlanBullet("Kamera ve galeriden belge metni çıkarma (OCR)")
                    PlanBullet("Çevrimdışı hızlı özet ve Gemini AI belge analizi")
                    PlanBullet("Belgeye Soru Sor (yerel RAG) ve İki Belge Karşılaştırma")
                    PlanBullet("PDF olarak kaydetme, kopyalama ve Türkçe sesli okuma (TTS)")
                    PlanBullet("Aynı belge tekrar işlendiğinde veya hata/iptal durumunda hak düşmez")
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = colorScheme.surface),
                border = BorderStroke(1.5.dp, colorScheme.primary)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "ANLA Premium",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = colorScheme.onBackground
                        )
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = colorScheme.primaryContainer
                        ) {
                            Text(
                                text = "Yakında",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }

                    Text(
                        text = "Planlanan paketler: Plus (${SubscriptionCatalog.PLANNED_PLUS_PRICE_LABEL_TRY}) • Pro (${SubscriptionCatalog.PLANNED_PRO_PRICE_LABEL_TRY})",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = colorScheme.tertiary
                    )

                    Spacer(modifier = Modifier.height(2.dp))

                    Text(
                        text = "Planlanan üyelik seçenekleri (henüz satın alınabilir değil):",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = colorScheme.onBackground
                    )
                    PlanBullet("ANLA Plus (${SubscriptionCatalog.PLANNED_PLUS_PRICE_LABEL_TRY} — planlanan): Aylık ${SubscriptionCatalog.PLUS_MONTHLY_DOCUMENT_LIMIT} benzersiz belge, Google/e-posta hesabı ile")
                    PlanBullet("ANLA Pro (${SubscriptionCatalog.PLANNED_PRO_PRICE_LABEL_TRY} — planlanan): Sınırsız belge analizi (teknik adil kullanım koşullarına tabi)")
                    PlanBullet("Gemini AI analiz, Belgeye Soru Sor (RAG), İki Belge Karşılaştırma ve yerel belge geçmişi")

                    Spacer(modifier = Modifier.height(2.dp))

                    Text(
                        text = "Sonraki sürümde planlanan abonelik altyapısı:",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = colorScheme.onBackground
                    )
                    PlanBullet("Google Play Faturalandırma ile güvenli aylık abonelik (planlanan)")
                    PlanBullet("Sunucu doğrulamalı abonelik ve cihazlar arası hak koruma (planlanan)")

                    Spacer(modifier = Modifier.height(6.dp))

                    Button(
                        onClick = { showComingSoonInfo = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colorScheme.secondary,
                            contentColor = colorScheme.onSecondary
                        )
                    ) {
                        Text(
                            text = "Plus / Pro Yakında Aktif Olacak",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.onSecondary
                        )
                    }

                    if (showComingSoonInfo) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = colorScheme.background,
                            border = BorderStroke(1.dp, colorScheme.outline.copy(alpha = 0.4f))
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(
                                    text = "Ödeme Sistemi Henüz Aktif Değil",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = colorScheme.onBackground
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "Google Play abonelik ve ödeme doğrulaması bir sonraki sürümde eklenecektir. Şu anda ücret tahsil edilmez ve doğrulanmış abonelik olmadan ücretsiz 5 belge kotası atlanmaz.",
                                    fontSize = 12.sp,
                                    color = colorScheme.onSurfaceVariant,
                                    lineHeight = 18.sp
                                )
                            }
                        }
                    }
                }
            }

            Text(
                text = "Not: Oturum açık hesaplarda yapay zekâ belge kotası sunucu tarafından yalnızca SHA-256 belge özetiyle doğrulanır; misafir oturumunda cihaz içinde saklanır. Ham belge içeriğiniz kota kontrolü için depolanmaz.",
                fontSize = 12.sp,
                color = colorScheme.onSurfaceVariant,
                lineHeight = 18.sp
            )

            Spacer(modifier = Modifier.height(10.dp))
        }
    }
}

@Composable
private fun PlanBullet(text: String) {
    Text(
        text = "• $text",
        fontSize = 13.sp,
        color = MaterialTheme.colorScheme.onSurface,
        lineHeight = 19.sp
    )
}
