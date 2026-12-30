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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nasrii0133.anla.billing.BillingPurchaseFlowState
import com.nasrii0133.anla.billing.BillingUiState
import com.nasrii0133.anla.quota.DocumentQuotaState
import com.nasrii0133.anla.subscription.EntitlementQuotaUiState
import com.nasrii0133.anla.subscription.PlanTier
import com.nasrii0133.anla.subscription.SubscriptionCatalog
import com.nasrii0133.anla.subscription.SubscriptionStatus

/**
 * FAZ 6 — Google Play Billing entegrasyon ekranı.
 *
 * - Google Play `ProductDetails` fiyatları mevcut olduğunda doğrudan mağaza fiyatlarını gösterir;
 *   mağaza ürünleri henüz etkin değilse planlanan referans fiyatları açıkça etiketler.
 * - Satın alma yetkisi asla istemci callback'iyle verilmez; sunucu doğrulaması zorunludur.
 * - Genişletilmiş üyelik UX/fatura geçmişi/karşılaştırma tasarımı FAZ 7 kapsamındadır.
 */
@Composable
fun PremiumPlanScreen(
    quotaState: DocumentQuotaState,
    onBack: () -> Unit,
    entitlementState: EntitlementQuotaUiState = EntitlementQuotaUiState.fromLegacyQuotaState(quotaState),
    billingState: BillingUiState = BillingUiState(),
    isSignedIn: Boolean = !entitlementState.isGuest,
    onLoadCatalog: () -> Unit = {},
    onPurchasePlan: (PlanTier) -> Unit = {},
    onRestorePurchases: () -> Unit = {},
    onManageSubscriptions: () -> Unit = {},
    onOpenSignIn: () -> Unit = {},
    onClearBillingFeedback: () -> Unit = {}
) {
    val colorScheme = MaterialTheme.colorScheme

    LaunchedEffect(Unit) {
        onLoadCatalog()
    }

    val isProPlan = entitlementState.activePlan == PlanTier.PRO
    val maxDocs = entitlementState.totalDocuments.coerceAtLeast(1)
    val usedCount = entitlementState.usedDocuments.coerceIn(0, maxDocs)
    val remainingCount = entitlementState.remainingDocuments.coerceIn(0, maxDocs)
    val progress = if (isProPlan) 1f else entitlementState.progressFraction
    val activePlanLabel = when (entitlementState.activePlan) {
        PlanTier.FREE -> "Ücretsiz"
        PlanTier.PLUS -> "ANLA Plus"
        PlanTier.PRO -> "ANLA Pro"
    }
    val statusBadge = subscriptionStatusLabel(entitlementState.subscriptionStatus)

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
                        .statusBarsPadding()
                        .padding(top = 8.dp, bottom = 10.dp, start = 12.dp, end = 16.dp),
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
                            text = "Google Play abonelik ve sunucu doğrulamalı haklar",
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
            // 1. Mevcut Plan & Kota Kartı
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
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Mevcut Plan: $activePlanLabel",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                color = colorScheme.onPrimaryContainer
                            )
                            if (statusBadge != null) {
                                Text(
                                    text = "Durum: $statusBadge",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                                )
                            }
                        }
                        Text(
                            text = when {
                                entitlementState.isLoading -> "Yükleniyor…"
                                !entitlementState.hasVerifiedQuota -> "Doğrulanamadı"
                                isProPlan -> "Sınırsız"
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
                            color = if (!isProPlan && entitlementState.isQuotaExhausted) colorScheme.error else colorScheme.primary,
                            trackColor = colorScheme.surface.copy(alpha = 0.65f)
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Text(
                        text = when {
                            entitlementState.isLoading ->
                                "Üyelik ve kullanım hakkınız doğrulanıyor…"

                            entitlementState.errorMessage != null ->
                                entitlementState.errorMessage

                            isProPlan ->
                                "ANLA Pro aboneliğiniz aktif. Sayısal belge kotası olmadan teknik adil kullanım sınırları içinde analiz yapabilirsiniz."

                            entitlementState.activePlan == PlanTier.PLUS ->
                                "ANLA Plus aylık kalan benzersiz belge hakkınız: $remainingCount / $maxDocs."

                            entitlementState.isQuotaExhausted ->
                                "Ücretsiz $maxDocs farklı belge tarama hakkınız doldu. Daha önce taradığınız belgelerin kullanılmamış özelliklerini ve kayıtlı geçmişinizi kullanmaya devam edebilirsiniz."

                            else ->
                                "Kalan ücretsiz belge tarama hakkınız: $remainingCount / $maxDocs. Aynı belgeyi tekrar işlediğinizde ek hak düşmez."
                        },
                        fontSize = 13.sp,
                        color = colorScheme.onPrimaryContainer,
                        lineHeight = 19.sp
                    )
                }
            }

            // 2. Aktif Satın Alma / Doğrulama Geri Bildirimi
            BillingFlowStatusBanner(
                purchaseFlowState = billingState.purchaseFlowState,
                lastRestoreMessage = billingState.lastRestoreMessage,
                onDismiss = onClearBillingFeedback
            )

            // 3. Katalog Yükleniyor / Mağaza Durumu Bildirimi
            if (billingState.isLoadingProducts) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = colorScheme.surface,
                    border = BorderStroke(1.dp, colorScheme.outline.copy(alpha = 0.35f))
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = colorScheme.primary
                        )
                        Text(
                            text = "Google Play abonelik seçenekleri yükleniyor…",
                            fontSize = 13.sp,
                            color = colorScheme.onSurface
                        )
                    }
                }
            } else if (!billingState.productsUnavailableReason.isNullOrBlank()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = colorScheme.surface,
                    border = BorderStroke(1.dp, colorScheme.outline.copy(alpha = 0.35f))
                ) {
                    Text(
                        text = billingState.productsUnavailableReason,
                        fontSize = 12.sp,
                        color = colorScheme.onSurfaceVariant,
                        lineHeight = 18.sp,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            // 4. Ücretsiz Plan Kartı
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = colorScheme.surface),
                border = BorderStroke(1.dp, colorScheme.outline.copy(alpha = 0.4f))
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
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
                            text = if (entitlementState.activePlan == PlanTier.FREE) "Aktif" else "0 TL",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.tertiary
                        )
                    }
                    PlanBullet("Toplam ${quotaState.maxFreeDocuments} benzersiz belge tarama hakkı")
                    PlanBullet("Her belge için bağımsız OCR, Hızlı Özet, PDF, AI Analiz, Soru-Cevap ve Karşılaştırma hakları")
                    PlanBullet("Aynı belge tekrarında veya hata/iptal durumunda hak düşmez")
                }
            }

            // 5. ANLA Plus Kartı (anla_plus)
            SubscriptionTierCard(
                title = "ANLA Plus",
                productId = SubscriptionCatalog.PRODUCT_ID_PLUS,
                priceLabel = billingState.priceLabelFor(PlanTier.PLUS),
                isLiveStorePrice = billingState.isLiveStorePrice(PlanTier.PLUS),
                isCurrentPlan = entitlementState.activePlan == PlanTier.PLUS,
                isSignedIn = isSignedIn,
                isBusy = billingState.isBusy,
                highlighted = false,
                bullets = listOf(
                    "Aylık ${SubscriptionCatalog.PLUS_MONTHLY_DOCUMENT_LIMIT} benzersiz belge tarama ve analiz hakkı",
                    "Google Play Faturalandırma + sunucu doğrulamalı hak koruması",
                    "Google veya e-posta hesabınızla cihazlar arası senkronizasyon"
                ),
                ctaLabel = when {
                    entitlementState.activePlan == PlanTier.PLUS -> "Mevcut Aktif Planınız"
                    !isSignedIn -> "Giriş Yap ve Plus Seç"
                    !billingState.isLiveStorePrice(PlanTier.PLUS) -> "Google Play'de Henüz Aktif Değil"
                    entitlementState.activePlan == PlanTier.PRO -> "Plus Planına Geç"
                    else -> "ANLA Plus'a Abone Ol"
                },
                onAction = {
                    if (!isSignedIn) onOpenSignIn() else onPurchasePlan(PlanTier.PLUS)
                }
            )

            // 6. ANLA Pro Kartı (anla_pro)
            SubscriptionTierCard(
                title = "ANLA Pro",
                productId = SubscriptionCatalog.PRODUCT_ID_PRO,
                priceLabel = billingState.priceLabelFor(PlanTier.PRO),
                isLiveStorePrice = billingState.isLiveStorePrice(PlanTier.PRO),
                isCurrentPlan = entitlementState.activePlan == PlanTier.PRO,
                isSignedIn = isSignedIn,
                isBusy = billingState.isBusy,
                highlighted = true,
                bullets = listOf(
                    "Sayısal belge sınırı olmadan yoğun analiz (teknik adil kullanım kurallarına tabi)",
                    "AI analiz, Belgeye Soru Sor (RAG), Karşılaştırma ve PDF dışa aktarma",
                    "Sunucu doğrulamalı abonelik ve Google Play üzerinden dilediğiniz zaman iptal"
                ),
                ctaLabel = when {
                    entitlementState.activePlan == PlanTier.PRO -> "Mevcut Aktif Planınız"
                    !isSignedIn -> "Giriş Yap ve Pro Seç"
                    !billingState.isLiveStorePrice(PlanTier.PRO) -> "Google Play'de Henüz Aktif Değil"
                    entitlementState.activePlan == PlanTier.PLUS -> "ANLA Pro'ya Yükselt"
                    else -> "ANLA Pro'ya Abone Ol"
                },
                onAction = {
                    if (!isSignedIn) onOpenSignIn() else onPurchasePlan(PlanTier.PRO)
                }
            )

            // 7. Geri Yükleme ve Abonelik Yönetimi
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = colorScheme.surface),
                border = BorderStroke(1.dp, colorScheme.outline.copy(alpha = 0.35f))
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Abonelik İşlemleri",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = colorScheme.onBackground
                    )

                    OutlinedButton(
                        onClick = onRestorePurchases,
                        enabled = !billingState.isBusy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        if (billingState.isRestoringPurchases) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        Text(
                            text = "Satın Alımları Geri Yükle",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    OutlinedButton(
                        onClick = onManageSubscriptions,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(
                            text = "Google Play Aboneliğini Yönet / İptal Et",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            Text(
                text = "Abonelik bilgilendirmesi: Ödemeler Google Play hesabınız üzerinden tahsil edilir ve dönem bitiminden önce Google Play abonelik ayarlarından iptal edilmedikçe otomatik yenilenir. Tüm abonelik yetkileri sunucu üzerinden doğrulanır; ham belge içeriğiniz depolanmaz.",
                fontSize = 12.sp,
                color = colorScheme.onSurfaceVariant,
                lineHeight = 18.sp
            )

            Spacer(modifier = Modifier.height(10.dp))
        }
    }
}

@Composable
private fun SubscriptionTierCard(
    title: String,
    productId: String,
    priceLabel: String,
    isLiveStorePrice: Boolean,
    isCurrentPlan: Boolean,
    isSignedIn: Boolean,
    isBusy: Boolean,
    highlighted: Boolean,
    bullets: List<String>,
    ctaLabel: String,
    onAction: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val actionEnabled = !isCurrentPlan && !isBusy && (!isSignedIn || isLiveStorePrice)

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = colorScheme.surface),
        border = BorderStroke(
            width = if (highlighted) 1.5.dp else 1.dp,
            color = if (highlighted) colorScheme.primary else colorScheme.outline.copy(alpha = 0.45f)
        )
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
                    text = title,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = colorScheme.onBackground
                )
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (isCurrentPlan || isLiveStorePrice) {
                        colorScheme.primaryContainer
                    } else {
                        colorScheme.secondaryContainer
                    }
                ) {
                    Text(
                        text = when {
                            isCurrentPlan -> "Aktif"
                            isLiveStorePrice -> priceLabel
                            else -> "$priceLabel • Planlanan"
                        },
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isCurrentPlan || isLiveStorePrice) {
                            colorScheme.onPrimaryContainer
                        } else {
                            colorScheme.onSecondaryContainer
                        },
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            Text(
                text = if (isLiveStorePrice) {
                    "Google Play fiyatı: $priceLabel"
                } else {
                    "Hedef referans fiyat: $priceLabel (Google Play ürün kimliği: $productId)"
                },
                fontSize = 12.sp,
                color = colorScheme.onSurfaceVariant
            )

            bullets.forEach { PlanBullet(it) }

            Spacer(modifier = Modifier.height(4.dp))

            Button(
                onClick = onAction,
                enabled = actionEnabled,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (highlighted) colorScheme.primary else colorScheme.secondary,
                    contentColor = if (highlighted) colorScheme.onPrimary else colorScheme.onSecondary
                )
            ) {
                Text(
                    text = ctaLabel,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun BillingFlowStatusBanner(
    purchaseFlowState: BillingPurchaseFlowState,
    lastRestoreMessage: String?,
    onDismiss: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    when (purchaseFlowState) {
        BillingPurchaseFlowState.Idle -> {
            if (!lastRestoreMessage.isNullOrBlank()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = colorScheme.secondaryContainer
                ) {
                    Text(
                        text = lastRestoreMessage,
                        fontSize = 13.sp,
                        color = colorScheme.onSecondaryContainer,
                        lineHeight = 18.sp,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
        }

        is BillingPurchaseFlowState.Launching,
        is BillingPurchaseFlowState.VerifyingWithServer -> {
            val label = if (purchaseFlowState is BillingPurchaseFlowState.VerifyingWithServer) {
                "Satın alma sunucu üzerinden doğrulanıyor…"
            } else {
                "Google Play ödeme ekranı başlatılıyor…"
            }
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = colorScheme.primaryContainer
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = colorScheme.primary
                    )
                    Text(
                        text = label,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colorScheme.onPrimaryContainer
                    )
                }
            }
        }

        is BillingPurchaseFlowState.PendingPayment -> {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = colorScheme.secondaryContainer
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = "Ödeme Onayı Bekleniyor",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = colorScheme.onSecondaryContainer
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = purchaseFlowState.message,
                        fontSize = 12.sp,
                        color = colorScheme.onSecondaryContainer,
                        lineHeight = 18.sp
                    )
                }
            }
        }

        is BillingPurchaseFlowState.Verified -> {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = colorScheme.primaryContainer
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = purchaseFlowState.message,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colorScheme.onPrimaryContainer,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onDismiss) {
                        Text("Kapat", fontSize = 12.sp)
                    }
                }
            }
        }

        is BillingPurchaseFlowState.Cancelled -> {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = colorScheme.surface,
                border = BorderStroke(1.dp, colorScheme.outline.copy(alpha = 0.4f))
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = purchaseFlowState.message,
                        fontSize = 13.sp,
                        color = colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onDismiss) {
                        Text("Tamam", fontSize = 12.sp)
                    }
                }
            }
        }

        is BillingPurchaseFlowState.Error -> {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = colorScheme.errorContainer
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = purchaseFlowState.message,
                        fontSize = 13.sp,
                        color = colorScheme.onErrorContainer,
                        lineHeight = 18.sp,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onDismiss) {
                        Text("Kapat", fontSize = 12.sp, color = colorScheme.error)
                    }
                }
            }
        }
    }
}

private fun subscriptionStatusLabel(status: SubscriptionStatus): String? = when (status) {
    SubscriptionStatus.NONE -> null
    SubscriptionStatus.ACTIVE -> "Aktif"
    SubscriptionStatus.GRACE_PERIOD -> "Ödeme Yeniden Deneme Süresi"
    SubscriptionStatus.ON_HOLD -> "Ödeme Beklemede (Askıda)"
    SubscriptionStatus.PAUSED -> "Duraklatıldı"
    SubscriptionStatus.CANCELLED -> "İptal Edildi (Dönem Sonuna Kadar Aktif)"
    SubscriptionStatus.EXPIRED -> "Süresi Doldu"
    SubscriptionStatus.REVOKED -> "İptal / İade Edildi"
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
