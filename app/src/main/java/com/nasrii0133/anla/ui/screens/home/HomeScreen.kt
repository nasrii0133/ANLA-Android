package com.nasrii0133.anla.ui.screens.home

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.CompareArrows
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.WorkspacePremium
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nasrii0133.anla.R
import com.nasrii0133.anla.auth.AuthUser
import com.nasrii0133.anla.history.DocumentHistoryItem
import com.nasrii0133.anla.quota.DocumentQuotaState
import com.nasrii0133.anla.subscription.EntitlementQuotaUiState
import com.nasrii0133.anla.subscription.PlanTier
import com.nasrii0133.anla.ui.components.AnlaBadgeTone
import com.nasrii0133.anla.ui.components.AnlaBrandLogoMark
import com.nasrii0133.anla.ui.components.AnlaCompactFeatureTile
import com.nasrii0133.anla.ui.components.AnlaEmptyState
import com.nasrii0133.anla.ui.components.AnlaErrorState
import com.nasrii0133.anla.ui.components.AnlaHelpBottomSheet
import com.nasrii0133.anla.ui.components.AnlaHelpIconButton
import com.nasrii0133.anla.ui.components.AnlaHelpItem
import com.nasrii0133.anla.ui.components.AnlaHeroDocumentIllustration
import com.nasrii0133.anla.ui.components.AnlaPermissionRationaleCard
import com.nasrii0133.anla.ui.components.AnlaQuotaCard
import com.nasrii0133.anla.ui.components.AnlaSectionHeader
import com.nasrii0133.anla.ui.components.AnlaSpacing
import com.nasrii0133.anla.ui.components.AnlaStatusBadge
import com.nasrii0133.anla.ui.screens.documents.DocumentHistoryCard
import com.nasrii0133.anla.ui.theme.AnlaRadius
import com.nasrii0133.anla.ui.theme.AnlaThemeTokens
import com.nasrii0133.anla.viewmodel.AnalysisUiState

@Composable
fun HomeScreen(
    currentUser: AuthUser?,
    quotaState: DocumentQuotaState,
    analysisState: AnalysisUiState,
    entitlementState: EntitlementQuotaUiState = EntitlementQuotaUiState.fromLegacyQuotaState(quotaState),
    recentHistoryItems: List<DocumentHistoryItem> = emptyList(),
    onRetryQuota: (() -> Unit)? = null,
    onScanWithCamera: () -> Unit,
    onPickFromGallery: () -> Unit,
    onPickFromFiles: () -> Unit,
    onOpenComparison: () -> Unit,
    onOpenAnalysisResult: () -> Unit,
    onOpenHistoryItem: (Long) -> Unit = {},
    onOpenAllDocuments: () -> Unit = {},
    onOpenPremium: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSignIn: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    val ext = AnlaThemeTokens.colors
    var showHomeHelp by rememberSaveable { mutableStateOf(false) }

    if (showHomeHelp) {
        AnlaHelpBottomSheet(
            title = "ANLA Nasıl Çalışır?",
            items = listOf(
                AnlaHelpItem(
                    title = "Cihaz İçi Okuma",
                    body = "Fotoğraf, PDF, Word (DOCX) ve TXT belgelerinin metni doğrudan cihazında çıkarılır."
                ),
                AnlaHelpItem(
                    title = "Hızlı Özet ve AI Analiz",
                    body = "Hızlı özet çevrimdışı çalışır. AI analizi seçersen yalnızca gerekli metin güvenli sunucuya gönderilir."
                ),
                AnlaHelpItem(
                    title = "Ücretsiz ve Ücretli Planlar",
                    body = "Ücretsiz planda 5 belge (5 sayfa/belge), Plus'ta 100 belge/ay (30 sayfa), Pro'da sınırsız belge (100 sayfa) sunulur."
                )
            ),
            onDismiss = { showHomeHelp = false }
        )
    }
    val greetingName = currentUser?.displayName?.trim()?.takeIf { it.isNotEmpty() }
    val greetingText = if (greetingName != null) {
        "${stringResource(R.string.home_greeting)}, $greetingName"
    } else {
        stringResource(R.string.home_greeting)
    }
    val planBadgeLabel = when (entitlementState.activePlan) {
        PlanTier.FREE -> "Ücretsiz"
        PlanTier.PLUS -> "ANLA Plus"
        PlanTier.PRO -> "ANLA Pro"
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .statusBarsPadding()
            .padding(horizontal = AnlaSpacing.Lg, vertical = AnlaSpacing.Md),
        verticalArrangement = Arrangement.spacedBy(AnlaSpacing.Lg)
    ) {
        // 1. Üst Başlık: Resmi ANLA Marka Logosu, Kullanıcı Selamlaması ve Ayarlar
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Md)
            ) {
                AnlaBrandLogoMark(
                    size = 40.dp,
                    contentDescription = null
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = greetingText,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Sm)
                    ) {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.headlineLarge,
                            letterSpacing = 2.sp,
                            color = colorScheme.onBackground,
                            modifier = Modifier.semantics { heading() }
                        )
                        AnlaStatusBadge(
                            text = planBadgeLabel,
                            tone = when (entitlementState.activePlan) {
                                PlanTier.PRO -> AnlaBadgeTone.PRO
                                PlanTier.PLUS -> AnlaBadgeTone.BRAND
                                PlanTier.FREE -> AnlaBadgeTone.NEUTRAL
                            }
                        )
                    }
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Xs),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = CircleShape,
                    color = colorScheme.surface,
                    border = BorderStroke(1.dp, ext.subtleBorder)
                ) {
                    AnlaHelpIconButton(
                        onClick = { showHomeHelp = true },
                        tint = colorScheme.onBackground,
                        contentDescriptionText = "ANLA nasıl çalışır"
                    )
                }

                Surface(
                    shape = CircleShape,
                    color = colorScheme.surface,
                    border = BorderStroke(1.dp, ext.subtleBorder)
                ) {
                    IconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier
                            .size(48.dp)
                            .semantics { contentDescription = "Uygulama ayarlarını aç" }
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Settings,
                            contentDescription = stringResource(R.string.action_settings),
                            tint = colorScheme.onBackground
                        )
                    }
                }
            }
        }

        // 2. Zümrüt Ana Tarama Hero Kartı (Birincil Kamera + Dosya aksiyonu)
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize(animationSpec = tween(durationMillis = 200)),
            shape = RoundedCornerShape(AnlaRadius.Xl),
            color = ext.heroBackground,
            border = BorderStroke(1.dp, ext.heroHalo)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(AnlaSpacing.Lg),
                verticalArrangement = Arrangement.spacedBy(AnlaSpacing.Md)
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
                        Surface(
                            shape = RoundedCornerShape(AnlaRadius.Pill),
                            color = ext.heroHalo
                        ) {
                            Text(
                                text = stringResource(R.string.home_hero_ocr_badge),
                                style = MaterialTheme.typography.labelSmall,
                                color = ext.heroMuted,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = stringResource(R.string.app_tagline),
                            style = MaterialTheme.typography.headlineSmall,
                            color = ext.onHeroBackground
                        )
                        Text(
                            text = stringResource(R.string.app_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = ext.heroMuted
                        )
                    }
                    Spacer(modifier = Modifier.width(AnlaSpacing.Sm))
                    AnlaHeroDocumentIllustration(modifier = Modifier.size(86.dp))
                }

                val useStackedHeroButtons = LocalDensity.current.fontScale >= 1.25f
                if (useStackedHeroButtons) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(AnlaSpacing.Sm)
                    ) {
                        Button(
                            onClick = onScanWithCamera,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp),
                            shape = RoundedCornerShape(AnlaRadius.Pill),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ext.onHeroBackground,
                                contentColor = ext.heroBackground
                            )
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.CameraAlt,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.action_scan_camera),
                                style = MaterialTheme.typography.labelLarge
                            )
                        }

                        Surface(
                            onClick = onPickFromFiles,
                            shape = RoundedCornerShape(AnlaRadius.Pill),
                            color = ext.heroHalo,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.FolderOpen,
                                    contentDescription = null,
                                    tint = ext.onHeroBackground,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = stringResource(R.string.action_pick_file),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = ext.onHeroBackground
                                )
                            }
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Sm)
                    ) {
                        Button(
                            onClick = onScanWithCamera,
                            modifier = Modifier
                                .weight(1.25f)
                                .heightIn(min = 48.dp),
                            shape = RoundedCornerShape(AnlaRadius.Pill),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ext.onHeroBackground,
                                contentColor = ext.heroBackground
                            )
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.CameraAlt,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.action_scan_camera),
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Surface(
                            onClick = onPickFromFiles,
                            shape = RoundedCornerShape(AnlaRadius.Pill),
                            color = ext.heroHalo,
                            modifier = Modifier
                                .weight(0.95f)
                                .heightIn(min = 48.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.FolderOpen,
                                    contentDescription = null,
                                    tint = ext.onHeroBackground,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.action_pick_file),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = ext.onHeroBackground,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }

        // Aktif oturumda okunmuş bir belge varsa hızlı dönüş kartı
        if (analysisState.hasActiveDocument) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(AnlaRadius.Lg),
                colors = CardDefaults.cardColors(containerColor = colorScheme.surface),
                border = BorderStroke(1.5.dp, colorScheme.primary.copy(alpha = 0.55f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(AnlaSpacing.Md),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(AnlaRadius.Sm))
                            .background(colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Description,
                            contentDescription = null,
                            tint = colorScheme.onPrimaryContainer
                        )
                    }
                    Spacer(modifier = Modifier.width(AnlaSpacing.Md))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = analysisState.documentDisplayName,
                            style = MaterialTheme.typography.titleSmall,
                            color = colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (analysisState.isProcessingOcr) {
                                "Belge inceleniyor..."
                            } else {
                                "Aktif oturum belgesi analize hazır"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                    Button(
                        onClick = onOpenAnalysisResult,
                        modifier = Modifier.heightIn(min = 48.dp),
                        shape = RoundedCornerShape(AnlaRadius.Pill),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colorScheme.primary,
                            contentColor = colorScheme.onPrimary
                        )
                    ) {
                        Text(
                            text = "Aç",
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }
        }

        // 3. Reaktif Kota Göstergesi (giriş zorunluluğu olmadan 5 ücretsiz tarama)
        AnlaQuotaCard(
            quotaState = quotaState,
            entitlementState = entitlementState,
            onRetryQuota = onRetryQuota,
            onInspectPremium = onOpenPremium
        )

        // Kota veya hesap girişi bildirimi
        analysisState.quotaNotice?.let { notice ->
            val isGuestPrompt = currentUser == null && onOpenSignIn != null && !entitlementState.isQuotaExhausted
            AnlaErrorState(
                title = if (isGuestPrompt) "Hesap Girişi Gerekli" else "Ücretsiz Belge Kotası Doldu",
                message = notice,
                actionLabel = if (isGuestPrompt) stringResource(R.string.guest_scan_banner_cta) else "Premium Planı İncele",
                onAction = if (isGuestPrompt) onOpenSignIn else onOpenPremium
            )
        }

        analysisState.cameraNotice?.let { notice ->
            AnlaPermissionRationaleCard(
                title = "Kamera Bilgilendirmesi",
                message = notice,
                primaryLabel = stringResource(R.string.action_pick_gallery),
                onPrimary = onPickFromGallery,
                secondaryLabel = stringResource(R.string.action_pick_file),
                onSecondary = onPickFromFiles
            )
        }

        // 4. Hızlı İşlemler — Modern 2 Sütunlu Izgara
        Column(verticalArrangement = Arrangement.spacedBy(AnlaSpacing.Md)) {
            AnlaSectionHeader(title = stringResource(R.string.home_quick_actions_title))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Md)
            ) {
                AnlaCompactFeatureTile(
                    title = stringResource(R.string.action_pick_gallery),
                    subtitle = "Kayıtlı fotoğraf yükle",
                    icon = Icons.Outlined.PhotoLibrary,
                    onClick = onPickFromGallery,
                    modifier = Modifier.weight(1f),
                    accentContainer = colorScheme.primaryContainer,
                    accentContent = colorScheme.onPrimaryContainer
                )
                AnlaCompactFeatureTile(
                    title = stringResource(R.string.action_compare_documents),
                    subtitle = "Fark ve tarihleri gör",
                    icon = Icons.AutoMirrored.Outlined.CompareArrows,
                    onClick = onOpenComparison,
                    modifier = Modifier.weight(1f),
                    accentContainer = colorScheme.secondaryContainer,
                    accentContent = colorScheme.onSecondaryContainer
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Md)
            ) {
                if (analysisState.hasActiveDocument) {
                    AnlaCompactFeatureTile(
                        title = "Hızlı Özet",
                        subtitle = "Aktif belgeni özetle",
                        icon = Icons.Outlined.Bolt,
                        onClick = onOpenAnalysisResult,
                        modifier = Modifier.weight(1f),
                        accentContainer = colorScheme.secondaryContainer,
                        accentContent = colorScheme.onSecondaryContainer
                    )
                } else {
                    AnlaCompactFeatureTile(
                        title = stringResource(R.string.documents_title),
                        subtitle = "Kayıtlı özet ve geçmiş",
                        icon = Icons.Outlined.History,
                        onClick = onOpenAllDocuments,
                        modifier = Modifier.weight(1f),
                        accentContainer = colorScheme.secondaryContainer,
                        accentContent = colorScheme.onSecondaryContainer
                    )
                }
                AnlaCompactFeatureTile(
                    title = "ANLA Premium",
                    subtitle = "Planları incele",
                    icon = Icons.Outlined.WorkspacePremium,
                    onClick = onOpenPremium,
                    modifier = Modifier.weight(1f),
                    accentContainer = ext.proContainer,
                    accentContent = ext.onProContainer
                )
            }
        }

        // 5. Son Belgeler (kalıcı Room geçmişinden en güncel 3 belge)
        Column(verticalArrangement = Arrangement.spacedBy(AnlaSpacing.Sm)) {
            AnlaSectionHeader(
                title = stringResource(R.string.home_recent_docs_title),
                actionLabel = if (recentHistoryItems.isNotEmpty()) {
                    stringResource(R.string.home_recent_docs_see_all)
                } else {
                    null
                },
                onAction = if (recentHistoryItems.isNotEmpty()) onOpenAllDocuments else null
            )

            if (recentHistoryItems.isEmpty()) {
                AnlaEmptyState(
                    title = stringResource(R.string.home_recent_docs_empty_title),
                    description = stringResource(R.string.home_recent_docs_empty_desc),
                    actionLabel = stringResource(R.string.action_scan_document_cta),
                    onAction = onScanWithCamera
                )
            } else {
                recentHistoryItems.forEach { item ->
                    DocumentHistoryCard(
                        item = item,
                        onOpen = { onOpenHistoryItem(item.id) }
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(AnlaSpacing.Sm))
    }
}
