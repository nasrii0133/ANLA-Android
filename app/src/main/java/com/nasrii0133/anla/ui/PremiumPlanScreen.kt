package com.nasrii0133.anla.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.CompareArrows
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nasrii0133.anla.R
import com.nasrii0133.anla.billing.BillingPurchaseFlowState
import com.nasrii0133.anla.billing.BillingUiState
import com.nasrii0133.anla.billing.PremiumPlanDisplayState
import com.nasrii0133.anla.billing.resolvePremiumPlanDisplayState
import com.nasrii0133.anla.quota.DocumentQuotaState
import com.nasrii0133.anla.subscription.EntitlementQuotaUiState
import com.nasrii0133.anla.subscription.PlanTier
import com.nasrii0133.anla.subscription.SubscriptionCatalog
import com.nasrii0133.anla.subscription.SubscriptionStatus
import com.nasrii0133.anla.ui.components.AnlaBadgeTone
import com.nasrii0133.anla.ui.components.AnlaHelpBottomSheet
import com.nasrii0133.anla.ui.components.AnlaHelpIconButton
import com.nasrii0133.anla.ui.components.AnlaHelpItem
import com.nasrii0133.anla.ui.components.AnlaHeroDocumentIllustration
import com.nasrii0133.anla.ui.components.AnlaPrimaryButton
import com.nasrii0133.anla.ui.components.AnlaSecondaryButton
import com.nasrii0133.anla.ui.components.AnlaSelectionCard
import com.nasrii0133.anla.ui.components.AnlaSpacing
import com.nasrii0133.anla.ui.components.AnlaStatusBadge
import com.nasrii0133.anla.ui.components.AnlaSurfaceCard
import com.nasrii0133.anla.ui.theme.AnlaRadius
import com.nasrii0133.anla.ui.theme.AnlaThemeTokens

/**
 * ANLA Premium — Modernize edilmiş Google Play Billing üyelik ekranı.
 *
 * - Referans tasarım dilinden uyarlanmış zümrüt hero başlık, karşılaştırmalı seçilebilir
 *   ANLA Plus (`anla_plus` — 39,99 TL/ay) ve ANLA Pro (`anla_pro` — 79,99 TL/ay) kartları,
 *   2x2 özellik ızgarası, net birincil CTA ve görünür "Ücretsiz devam et" seçeneği.
 * - Tüm BillingClient 8.0.0, ProductDetails canlı fiyat, sunucu doğrulaması, geri yükleme
 *   ve Google Play abonelik yönetimi sözleşmelerini eksiksiz korur.
 */
@Composable
fun PremiumPlanScreen(
    quotaState: DocumentQuotaState,
    onBack: () -> Unit,
    entitlementState: EntitlementQuotaUiState = EntitlementQuotaUiState.fromLegacyQuotaState(quotaState),
    billingState: BillingUiState = BillingUiState(),
    isSignedIn: Boolean = !entitlementState.isGuest,
    isAuthLoading: Boolean = false,
    pendingPurchaseTier: PlanTier? = null,
    onLoadCatalog: () -> Unit = {},
    onPurchasePlan: (PlanTier) -> Unit = {},
    onSignInWithGoogleForPurchase: (PlanTier) -> Unit = {},
    onSignInWithEmailForPurchase: (PlanTier) -> Unit = {},
    onConsumePendingPurchase: (PlanTier) -> Unit = {},
    onRestorePurchases: () -> Unit = {},
    onManageSubscriptions: () -> Unit = {},
    onOpenSignIn: () -> Unit = {},
    onClearBillingFeedback: () -> Unit = {}
) {
    val colorScheme = MaterialTheme.colorScheme
    val ext = AnlaThemeTokens.colors
    var showLoginRequiredDialog by rememberSaveable { mutableStateOf(false) }
    var showPremiumHelp by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        onLoadCatalog()
    }

    val defaultSelectedTier = pendingPurchaseTier ?: if (entitlementState.activePlan == PlanTier.PLUS) {
        PlanTier.PRO
    } else {
        PlanTier.PLUS
    }
    var selectedTierName by rememberSaveable(entitlementState.activePlan) {
        mutableStateOf(defaultSelectedTier.name)
    }
    LaunchedEffect(pendingPurchaseTier) {
        if (pendingPurchaseTier != null) {
            selectedTierName = pendingPurchaseTier.name
        }
    }
    val selectedTier = if (selectedTierName == PlanTier.PRO.name) PlanTier.PRO else PlanTier.PLUS

    // Giriş sonrası bekleyen satın alma planını otomatik koruyup devam ettir
    LaunchedEffect(isSignedIn, pendingPurchaseTier, billingState.isLoadingProducts, billingState.isBusy) {
        val target = pendingPurchaseTier
        if (isSignedIn && target != null && !billingState.isLoadingProducts && !billingState.isBusy) {
            selectedTierName = target.name
            if (billingState.isLiveStorePrice(target)) {
                onConsumePendingPurchase(target)
            }
        }
    }

    if (showLoginRequiredDialog) {
        AlertDialog(
            onDismissRequest = { if (!isAuthLoading) showLoginRequiredDialog = false },
            title = {
                Text(
                    text = "Giriş yapmanız gerekiyor",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Aboneliğinizi hesabınıza bağlamak için Google ile giriş yapın.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colorScheme.onSurface
                    )
                    TextButton(
                        onClick = {
                            showLoginRequiredDialog = false
                            onSignInWithEmailForPurchase(selectedTier)
                        },
                        enabled = !isAuthLoading
                    ) {
                        Text("E-posta ile giriş yap", color = colorScheme.primary)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showLoginRequiredDialog = false
                        onSignInWithGoogleForPurchase(selectedTier)
                    },
                    enabled = !isAuthLoading,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colorScheme.primary,
                        contentColor = colorScheme.onPrimary
                    )
                ) {
                    Text("Google ile giriş yap")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showLoginRequiredDialog = false },
                    enabled = !isAuthLoading
                ) {
                    Text("Şimdi değil")
                }
            }
        )
    }

    if (showPremiumHelp) {
        AnlaHelpBottomSheet(
            title = "ANLA Planları",
            items = listOf(
                AnlaHelpItem(
                    title = "Ücretsiz",
                    body = "Toplam 5 benzersiz belge, tek belgede en fazla 5 sayfa. Cihaz içi OCR, Hızlı Özet ve PDF."
                ),
                AnlaHelpItem(
                    title = "ANLA Plus (39,99 TL/ay)",
                    body = "Ayda 100 benzersiz belge, tek belgede en fazla 30 sayfa, AI analizi, soru-cevap ve karşılaştırma."
                ),
                AnlaHelpItem(
                    title = "ANLA Pro (79,99 TL/ay)",
                    body = "Sınırsız belge (adil kullanım koşulları geçerli), tek belgede 100 sayfaya kadar eksiksiz uzun belge AI analizi."
                ),
                AnlaHelpItem(
                    title = "İptal ve Yönetim",
                    body = "Abonelikler Google Play üzerinden yönetilir ve istediğin zaman iptal edilebilir."
                )
            ),
            onDismiss = { showPremiumHelp = false }
        )
    }

    val displayState = resolvePremiumPlanDisplayState(
        entitlementState = entitlementState,
        billingState = billingState
    )
    val detectedPlayTier = billingState.detectedPlayTier
    val isReconcilingPlayPurchase =
        displayState == PremiumPlanDisplayState.VERIFICATION_PENDING ||
            displayState == PremiumPlanDisplayState.VERIFICATION_FAILED ||
            displayState == PremiumPlanDisplayState.PURCHASE_PENDING ||
            displayState == PremiumPlanDisplayState.ACCOUNT_MISMATCH

    val isProPlan = displayState == PremiumPlanDisplayState.PRO_ACTIVE
    val maxDocs = entitlementState.totalDocuments.coerceAtLeast(1)
    val usedCount = entitlementState.usedDocuments.coerceIn(0, maxDocs)
    val remainingCount = entitlementState.remainingDocuments.coerceIn(0, maxDocs)
    val progress = if (isProPlan) 1f else entitlementState.progressFraction
    val activePlanLabel = when (displayState) {
        PremiumPlanDisplayState.FREE,
        PremiumPlanDisplayState.SUBSCRIPTION_EXPIRED,
        PremiumPlanDisplayState.BILLING_UNAVAILABLE -> "Ücretsiz"
        PremiumPlanDisplayState.PLUS_ACTIVE -> "ANLA Plus"
        PremiumPlanDisplayState.PRO_ACTIVE -> "ANLA Pro"
        PremiumPlanDisplayState.PURCHASE_PENDING -> "Ödeme Bekleniyor"
        PremiumPlanDisplayState.VERIFICATION_PENDING -> "Doğrulanıyor"
        PremiumPlanDisplayState.VERIFICATION_FAILED ->
            if (detectedPlayTier != null) "Doğrulama Bekleniyor" else "Ücretsiz"
        PremiumPlanDisplayState.ACCOUNT_MISMATCH -> "Hesap Uyuşmazlığı"
    }
    val statusBadge = when (displayState) {
        PremiumPlanDisplayState.VERIFICATION_PENDING ->
            if (detectedPlayTier != null) {
                "Google Play (${if (detectedPlayTier == PlanTier.PRO) "ANLA Pro" else "ANLA Plus"}) doğrulanıyor"
            } else {
                "Google Play aboneliği doğrulanıyor"
            }
        PremiumPlanDisplayState.VERIFICATION_FAILED ->
            if (detectedPlayTier != null) {
                "Mevcut Google Play aboneliği (${if (detectedPlayTier == PlanTier.PRO) "ANLA Pro" else "ANLA Plus"}) bulundu"
            } else {
                subscriptionStatusLabel(entitlementState.subscriptionStatus)
            }
        PremiumPlanDisplayState.PURCHASE_PENDING -> "Google Play ödeme onayı bekleniyor"
        PremiumPlanDisplayState.ACCOUNT_MISMATCH -> "Farklı ANLA hesabına bağlı olabilir"
        else -> subscriptionStatusLabel(entitlementState.subscriptionStatus)
    }

    val plusRawPrice = billingState.priceLabelFor(PlanTier.PLUS).removeSuffix("/ay").trim()
    val proRawPrice = billingState.priceLabelFor(PlanTier.PRO).removeSuffix("/ay").trim()
    val plusIsLive = billingState.isLiveStorePrice(PlanTier.PLUS)
    val proIsLive = billingState.isLiveStorePrice(PlanTier.PRO)

    val selectedIsCurrent = entitlementState.activePlan == selectedTier
    val selectedIsLive = if (selectedTier == PlanTier.PRO) proIsLive else plusIsLive
    val primaryActionEnabled = !selectedIsCurrent && !billingState.isBusy && !isAuthLoading && (!isSignedIn || selectedIsLive)
    val primaryCtaLabel = when {
        selectedIsCurrent -> "Mevcut Planınız"
        !isSignedIn && selectedTier == PlanTier.PLUS -> "Plus'a geç"
        !isSignedIn && selectedTier == PlanTier.PRO -> "Pro'ya geç"
        !selectedIsLive -> "Henüz Aktif Değil"
        selectedTier == PlanTier.PRO &&
            (entitlementState.activePlan == PlanTier.PLUS || detectedPlayTier == PlanTier.PLUS) -> "Pro'ya Yükselt"
        selectedTier == PlanTier.PRO -> "Pro'ya geç"
        entitlementState.activePlan == PlanTier.PRO || detectedPlayTier == PlanTier.PRO -> "Plus'a Geç"
        else -> "Plus'a geç"
    }

    val scrollState = rememberScrollState()
    val showCollapsedTopBarTitle = scrollState.value > 140

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .imePadding(),
        containerColor = colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            // Sabitlenen zümrüt üst çubuk: kaydırma sırasında içeriğin Android durum çubuğuyla
            // (saat, pil, bildirim simgeleri) çakışmasını kesin olarak önler.
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = ext.heroBackground
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .heightIn(min = 56.dp)
                        .padding(horizontal = AnlaSpacing.Sm, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .semantics { contentDescription = "Önceki ekrana geri dön" }
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.action_back),
                            tint = ext.onHeroBackground
                        )
                    }
                    if (showCollapsedTopBarTitle) {
                        Spacer(modifier = Modifier.width(AnlaSpacing.Xs))
                        Text(
                            text = stringResource(R.string.premium_hero_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = ext.onHeroBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    } else {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                    AnlaHelpIconButton(
                        onClick = { showPremiumHelp = true },
                        tint = ext.onHeroBackground,
                        contentDescriptionText = "Plan bilgileri"
                    )
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(scrollState)
        ) {
            // 1. Zümrüt Hero Başlık (Sabit üst çubukla kesintisiz bütünleşik)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ext.heroBackground)
                    .padding(start = AnlaSpacing.Lg, end = AnlaSpacing.Lg, top = AnlaSpacing.Sm, bottom = AnlaSpacing.Xl)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.premium_hero_title),
                            style = MaterialTheme.typography.displaySmall,
                            color = ext.onHeroBackground,
                            modifier = Modifier.semantics { heading() }
                        )
                        Text(
                            text = stringResource(R.string.premium_hero_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = ext.heroMuted,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(modifier = Modifier.width(AnlaSpacing.Md))

                    AnlaHeroDocumentIllustration(
                        modifier = Modifier.size(104.dp)
                    )
                }
            }

            // 2. Ana İçerik Alanı
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = AnlaSpacing.Lg, vertical = AnlaSpacing.Lg),
                verticalArrangement = Arrangement.spacedBy(AnlaSpacing.Md)
            ) {
                // Kompakt Mevcut Plan & Kota Göstergesi
                AnlaSurfaceCard(
                    contentPadding = PaddingValues(horizontal = AnlaSpacing.Lg, vertical = 14.dp),
                    containerColor = colorScheme.surface
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Mevcut Plan: $activePlanLabel",
                                style = MaterialTheme.typography.titleSmall,
                                color = colorScheme.onBackground
                            )
                            if (statusBadge != null) {
                                Text(
                                    text = "Durum: $statusBadge",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(AnlaSpacing.Sm))
                        AnlaStatusBadge(
                            text = when {
                                displayState == PremiumPlanDisplayState.VERIFICATION_PENDING -> "Doğrulanıyor…"
                                displayState == PremiumPlanDisplayState.PURCHASE_PENDING -> "Beklemede"
                                displayState == PremiumPlanDisplayState.ACCOUNT_MISMATCH -> "Farklı Hesap"
                                displayState == PremiumPlanDisplayState.VERIFICATION_FAILED && detectedPlayTier != null -> "Doğrulanamadı"
                                entitlementState.isLoading -> "Yükleniyor…"
                                !entitlementState.hasVerifiedQuota -> "Doğrulanamadı"
                                isProPlan -> "Sınırsız"
                                else -> "$usedCount / $maxDocs belge"
                            },
                            tone = when {
                                displayState == PremiumPlanDisplayState.VERIFICATION_PENDING -> AnlaBadgeTone.BRAND
                                displayState == PremiumPlanDisplayState.PURCHASE_PENDING -> AnlaBadgeTone.WARNING
                                displayState == PremiumPlanDisplayState.VERIFICATION_FAILED && detectedPlayTier != null -> AnlaBadgeTone.WARNING
                                displayState == PremiumPlanDisplayState.ACCOUNT_MISMATCH -> AnlaBadgeTone.ERROR
                                !entitlementState.hasVerifiedQuota -> AnlaBadgeTone.ERROR
                                isProPlan -> AnlaBadgeTone.PRO
                                else -> AnlaBadgeTone.BRAND
                            }
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    if (entitlementState.isLoading || displayState == PremiumPlanDisplayState.VERIFICATION_PENDING) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(AnlaRadius.Pill)),
                            color = colorScheme.primary,
                            trackColor = colorScheme.surfaceVariant,
                            strokeCap = StrokeCap.Round
                        )
                    } else {
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(AnlaRadius.Pill)),
                            color = if (!isProPlan && entitlementState.isQuotaExhausted && !isReconcilingPlayPurchase) {
                                colorScheme.error
                            } else {
                                colorScheme.primary
                            },
                            trackColor = colorScheme.surfaceVariant,
                            strokeCap = StrokeCap.Round,
                            drawStopIndicator = {}
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = when {
                            displayState == PremiumPlanDisplayState.VERIFICATION_PENDING && detectedPlayTier != null ->
                                "Mevcut Google Play aboneliğiniz bulundu. Plan bilgileriniz güncelleniyor."
                            displayState == PremiumPlanDisplayState.VERIFICATION_PENDING ->
                                "Google Play aboneliğiniz doğrulanıyor."
                            displayState == PremiumPlanDisplayState.PURCHASE_PENDING ->
                                "Ödemeniz Google Play tarafından onay bekliyor. Onaylandığında planınız otomatik güncellenecektir."
                            displayState == PremiumPlanDisplayState.ACCOUNT_MISMATCH ->
                                "Bu abonelik farklı bir ANLA hesabıyla ilişkilendirilmiş olabilir."
                            displayState == PremiumPlanDisplayState.VERIFICATION_FAILED && detectedPlayTier != null ->
                                "Mevcut Google Play aboneliğiniz algılandı ancak şu anda doğrulanamadı. Lütfen 'Satın Alımları Geri Yükle' ile tekrar deneyin."
                            entitlementState.isLoading -> "Kullanım hakkınız kontrol ediliyor…"
                            !entitlementState.hasVerifiedQuota -> "Kota sunucudan doğrulanamadı."
                            isProPlan -> "Sayısal belge sınırı yok • Teknik adil kullanım koşulları geçerlidir."
                            else -> "Kullanılan: $usedCount / $maxDocs • Kalan tarama hakkın: $remainingCount / $maxDocs"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant
                    )
                }

                // Aktif Satın Alma / Doğrulama Geri Bildirimi
                BillingFlowStatusBanner(
                    purchaseFlowState = billingState.purchaseFlowState,
                    lastRestoreMessage = billingState.lastRestoreMessage,
                    isBusy = billingState.isBusy,
                    onRestorePurchases = onRestorePurchases,
                    onDismiss = onClearBillingFeedback
                )

                // Katalog Yükleniyor / Mağaza Durumu
                if (billingState.isLoadingProducts) {
                    AnlaSurfaceCard(contentPadding = PaddingValues(AnlaSpacing.Md)) {
                        Row(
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
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onSurface
                            )
                        }
                    }
                } else if (!billingState.productsUnavailableReason.isNullOrBlank()) {
                    AnlaSurfaceCard(
                        contentPadding = PaddingValues(AnlaSpacing.Md),
                        containerColor = colorScheme.secondaryContainer,
                        borderColor = colorScheme.primary.copy(alpha = 0.2f)
                    ) {
                        Text(
                            text = billingState.productsUnavailableReason,
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSecondaryContainer
                        )
                    }
                }

                // 3. Seçilebilir Karşılaştırmalı Plan Kartları (Plus & Pro — belirgin kademe ayrımı)
                SelectablePlanRowCard(
                    title = "ANLA Plus",
                    subtitle = "Ayda ${SubscriptionCatalog.PLUS_MONTHLY_DOCUMENT_LIMIT} benzersiz belge • ${SubscriptionCatalog.PLUS_MAX_PAGES_PER_DOCUMENT} sayfa/belge",
                    highlightNote = "30 sayfaya kadar belge tarama, bölüm bazlı özet ve karşılaştırma",
                    priceText = plusRawPrice,
                    periodLabel = if (plusIsLive) {
                        stringResource(R.string.premium_period_monthly)
                    } else {
                        "${stringResource(R.string.premium_period_monthly)} • planlanan"
                    },
                    selected = selectedTier == PlanTier.PLUS,
                    isProTier = false,
                    badgeText = when {
                        entitlementState.activePlan == PlanTier.PLUS -> "Mevcut Planınız"
                        detectedPlayTier == PlanTier.PLUS -> "Google Play'de Mevcut • Doğrulanıyor"
                        else -> "Dengeli Seçim"
                    },
                    onSelect = { selectedTierName = PlanTier.PLUS.name }
                )

                SelectablePlanRowCard(
                    title = "ANLA Pro",
                    subtitle = "Sınırsız belge* • ${SubscriptionCatalog.PRO_MAX_PAGES_PER_DOCUMENT} sayfa/belge",
                    highlightNote = "100 sayfaya kadar eksiksiz uzun belge analizi ve yoğun kullanım",
                    priceText = proRawPrice,
                    periodLabel = if (proIsLive) {
                        stringResource(R.string.premium_period_monthly)
                    } else {
                        "${stringResource(R.string.premium_period_monthly)} • planlanan"
                    },
                    selected = selectedTier == PlanTier.PRO,
                    isProTier = true,
                    badgeText = when {
                        entitlementState.activePlan == PlanTier.PRO -> "Mevcut Planınız"
                        detectedPlayTier == PlanTier.PRO -> "Google Play'de Mevcut • Doğrulanıyor"
                        else -> "En Kapsamlı • Yoğun Kullanım"
                    },
                    onSelect = { selectedTierName = PlanTier.PRO.name }
                )

                Spacer(modifier = Modifier.height(AnlaSpacing.Xs))

                // 4. "İki planda da var" 2x2 Özellik Izgarası
                Text(
                    text = stringResource(R.string.premium_included_heading),
                    style = MaterialTheme.typography.titleMedium,
                    color = colorScheme.onBackground,
                    modifier = Modifier.semantics { heading() }
                )

                Column(verticalArrangement = Arrangement.spacedBy(AnlaSpacing.Md)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Md)
                    ) {
                        IncludedFeatureCell(
                            icon = Icons.Outlined.AutoAwesome,
                            label = stringResource(R.string.premium_feature_ai),
                            modifier = Modifier.weight(1f)
                        )
                        IncludedFeatureCell(
                            icon = Icons.Outlined.Forum,
                            label = stringResource(R.string.premium_feature_qa),
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Md)
                    ) {
                        IncludedFeatureCell(
                            icon = Icons.AutoMirrored.Outlined.CompareArrows,
                            label = stringResource(R.string.premium_feature_compare),
                            modifier = Modifier.weight(1f)
                        )
                        IncludedFeatureCell(
                            icon = Icons.Outlined.History,
                            label = stringResource(R.string.premium_feature_history),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(AnlaSpacing.Sm))

                // Aktif ücretli plandan geçişte net zamanlama açıklaması
                val planSwitchNote = when {
                    entitlementState.activePlan == PlanTier.PLUS && selectedTier == PlanTier.PRO ->
                        "Pro'ya yükseltme anında aktif olur; mevcut Plus dönemindeki kalan süren Google Play tarafından otomatik mahsup edilir."
                    entitlementState.activePlan == PlanTier.PRO && selectedTier == PlanTier.PLUS ->
                        "Plus'a geçiş mevcut Pro fatura döneminin sonunda otomatik uygulanır; dönem sonuna kadar Pro hakların korunur."
                    else -> null
                }
                if (planSwitchNote != null) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(AnlaRadius.Md),
                        color = colorScheme.secondaryContainer
                    ) {
                        Text(
                            text = planSwitchNote,
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(AnlaSpacing.Md)
                        )
                    }
                }

                // 5. Güçlü Birincil Pill CTA + "Ücretsiz devam et"
                AnlaPrimaryButton(
                    text = primaryCtaLabel,
                    onClick = {
                        if (!isSignedIn) {
                            showLoginRequiredDialog = true
                        } else {
                            onPurchasePlan(selectedTier)
                        }
                    },
                    enabled = primaryActionEnabled,
                    isLoading = isAuthLoading ||
                        billingState.purchaseFlowState is BillingPurchaseFlowState.Launching ||
                        billingState.purchaseFlowState is BillingPurchaseFlowState.VerifyingWithServer,
                    loadingText = if (isAuthLoading) "Giriş yapılıyor…" else "İşleniyor…",
                    pill = true
                )

                TextButton(
                    onClick = onBack,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                ) {
                    Text(
                        text = stringResource(R.string.premium_continue_free),
                        style = MaterialTheme.typography.labelLarge,
                        color = colorScheme.primary
                    )
                }

                Text(
                    text = stringResource(R.string.premium_auto_renew_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )

                // 6. Kompakt Ücretsiz Plan Özeti & Google Play Yönetim İşlemleri
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = AnlaSpacing.Xs),
                    color = ext.subtleBorder
                )

                AnlaSurfaceCard(
                    contentPadding = PaddingValues(AnlaSpacing.Lg),
                    containerColor = colorScheme.surface
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Ücretsiz Plan",
                            style = MaterialTheme.typography.titleSmall,
                            color = colorScheme.onBackground
                        )
                        AnlaStatusBadge(
                            text = if (entitlementState.activePlan == PlanTier.FREE) "Aktif" else "0 TL",
                            tone = if (entitlementState.activePlan == PlanTier.FREE) AnlaBadgeTone.SUCCESS else AnlaBadgeTone.NEUTRAL
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "${quotaState.maxFreeDocuments} belge • en fazla ${SubscriptionCatalog.FREE_MAX_PAGES_PER_DOCUMENT} sayfa/belge • cihaz içi OCR, Hızlı Özet ve PDF.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant
                    )
                }

                AnlaSecondaryButton(
                    text = "Satın Alımları Geri Yükle",
                    onClick = onRestorePurchases,
                    enabled = !billingState.isBusy,
                    isLoading = billingState.isRestoringPurchases,
                    leadingIcon = Icons.Outlined.Restore
                )

                AnlaSecondaryButton(
                    text = "Google Play Aboneliğini Yönet / İptal Et",
                    onClick = onManageSubscriptions,
                    leadingIcon = Icons.Outlined.Settings
                )

                Spacer(modifier = Modifier.height(AnlaSpacing.Xl))
            }
        }
    }
}

@Composable
private fun SelectablePlanRowCard(
    title: String,
    subtitle: String,
    highlightNote: String,
    priceText: String,
    periodLabel: String,
    selected: Boolean,
    isProTier: Boolean,
    badgeText: String?,
    onSelect: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val ext = AnlaThemeTokens.colors
    val primaryTextColor = if (selected && isProTier) ext.onProContainer else colorScheme.onBackground
    val secondaryTextColor = if (selected && isProTier) {
        ext.onProContainer.copy(alpha = 0.82f)
    } else {
        colorScheme.onSurfaceVariant
    }

    AnlaSelectionCard(
        selected = selected,
        onClick = onSelect,
        badgeText = badgeText,
        isProTier = isProTier
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = primaryTextColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = primaryTextColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = highlightNote,
                    style = MaterialTheme.typography.bodySmall,
                    color = secondaryTextColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.width(AnlaSpacing.Md))

            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = priceText,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.ExtraBold,
                    color = primaryTextColor,
                    maxLines = 1
                )
                Text(
                    text = periodLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = secondaryTextColor,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun IncludedFeatureCell(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(AnlaRadius.Sm))
                .background(colorScheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colorScheme.onPrimaryContainer,
                modifier = Modifier.size(18.dp)
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = colorScheme.onBackground,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun BillingFlowStatusBanner(
    purchaseFlowState: BillingPurchaseFlowState,
    lastRestoreMessage: String?,
    isBusy: Boolean,
    onRestorePurchases: () -> Unit,
    onDismiss: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val ext = AnlaThemeTokens.colors
    when (purchaseFlowState) {
        BillingPurchaseFlowState.Idle -> {
            if (!lastRestoreMessage.isNullOrBlank()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(AnlaRadius.Md),
                    color = colorScheme.secondaryContainer
                ) {
                    Text(
                        text = lastRestoreMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(AnlaSpacing.Md)
                    )
                }
            }
        }

        is BillingPurchaseFlowState.Launching,
        is BillingPurchaseFlowState.VerifyingWithServer -> {
            val label = if (purchaseFlowState is BillingPurchaseFlowState.VerifyingWithServer) {
                "Google Play aboneliğiniz doğrulanıyor."
            } else {
                "Google Play ödeme ekranı başlatılıyor…"
            }
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(AnlaRadius.Md),
                color = colorScheme.primaryContainer
            ) {
                Row(
                    modifier = Modifier.padding(AnlaSpacing.Md),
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
                        style = MaterialTheme.typography.labelLarge,
                        color = colorScheme.onPrimaryContainer
                    )
                }
            }
        }

        is BillingPurchaseFlowState.PendingPayment -> {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(AnlaRadius.Md),
                color = ext.warningContainer
            ) {
                Column(modifier = Modifier.padding(AnlaSpacing.Md)) {
                    Text(
                        text = "Ödeme Onayı Bekleniyor",
                        style = MaterialTheme.typography.titleSmall,
                        color = ext.onWarningContainer
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = purchaseFlowState.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = ext.onWarningContainer
                    )
                }
            }
        }

        is BillingPurchaseFlowState.Verified -> {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(AnlaRadius.Md),
                color = ext.successContainer
            ) {
                Row(
                    modifier = Modifier.padding(AnlaSpacing.Md),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = purchaseFlowState.message,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = ext.onSuccessContainer,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onDismiss) {
                        Text("Kapat", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }

        is BillingPurchaseFlowState.Cancelled -> {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(AnlaRadius.Md),
                color = colorScheme.surface,
                border = BorderStroke(1.dp, ext.subtleBorder)
            ) {
                Row(
                    modifier = Modifier.padding(AnlaSpacing.Md),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = purchaseFlowState.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onDismiss) {
                        Text("Tamam", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }

        is BillingPurchaseFlowState.Error -> {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(AnlaRadius.Md),
                color = colorScheme.errorContainer
            ) {
                Column(modifier = Modifier.padding(AnlaSpacing.Md)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = purchaseFlowState.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onErrorContainer,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onDismiss) {
                            Text(
                                text = "Kapat",
                                style = MaterialTheme.typography.labelMedium,
                                color = colorScheme.error
                            )
                        }
                    }
                    if (purchaseFlowState.offerRestoreAction || purchaseFlowState.retryable) {
                        Spacer(modifier = Modifier.height(4.dp))
                        TextButton(
                            onClick = onRestorePurchases,
                            enabled = !isBusy,
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text(
                                text = "Satın Alımları Geri Yükle / Tekrar Kontrol Et",
                                style = MaterialTheme.typography.labelLarge,
                                color = colorScheme.error
                            )
                        }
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
