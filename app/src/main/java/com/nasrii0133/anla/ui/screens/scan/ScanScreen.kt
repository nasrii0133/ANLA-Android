package com.nasrii0133.anla.ui.screens.scan

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.nasrii0133.anla.R
import com.nasrii0133.anla.quota.DocumentQuotaState
import com.nasrii0133.anla.subscription.EntitlementQuotaUiState
import com.nasrii0133.anla.ui.components.AnlaActionCard
import com.nasrii0133.anla.ui.components.AnlaBadgeTone
import com.nasrii0133.anla.ui.components.AnlaErrorState
import com.nasrii0133.anla.ui.components.AnlaGuestSignInBanner
import com.nasrii0133.anla.ui.components.AnlaLoadingState
import com.nasrii0133.anla.ui.components.AnlaPermissionRationaleCard
import com.nasrii0133.anla.ui.components.AnlaPrimaryButton
import com.nasrii0133.anla.ui.components.AnlaQuotaCard
import com.nasrii0133.anla.ui.components.AnlaSpacing
import com.nasrii0133.anla.ui.components.AnlaStatusBadge
import com.nasrii0133.anla.ui.components.AnlaSurfaceCard
import com.nasrii0133.anla.ui.theme.AnlaRadius
import com.nasrii0133.anla.ui.theme.AnlaThemeTokens
import com.nasrii0133.anla.viewmodel.AnalysisUiState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ScanScreen(
    quotaState: DocumentQuotaState,
    analysisState: AnalysisUiState,
    onScanWithCamera: () -> Unit,
    onPickFromGallery: () -> Unit,
    onPickFromFiles: () -> Unit,
    onOpenAnalysisResult: () -> Unit,
    onOpenPremium: () -> Unit,
    modifier: Modifier = Modifier,
    entitlementState: EntitlementQuotaUiState = EntitlementQuotaUiState.fromLegacyQuotaState(quotaState),
    onRetryQuota: (() -> Unit)? = null,
    onOpenSignIn: (() -> Unit)? = null
) {
    val colorScheme = MaterialTheme.colorScheme
    val ext = AnlaThemeTokens.colors

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .statusBarsPadding()
            .padding(horizontal = AnlaSpacing.Lg, vertical = AnlaSpacing.Md),
        verticalArrangement = Arrangement.spacedBy(AnlaSpacing.Lg)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(AnlaSpacing.Xs)) {
            Text(
                text = stringResource(R.string.scan_title),
                style = MaterialTheme.typography.headlineMedium,
                color = colorScheme.onBackground,
                modifier = Modifier.semantics { heading() }
            )
            Text(
                text = stringResource(R.string.scan_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = colorScheme.onSurfaceVariant
            )
        }

        if (entitlementState.isGuest && onOpenSignIn != null) {
            AnlaGuestSignInBanner(
                title = stringResource(R.string.guest_scan_banner_title),
                description = stringResource(R.string.guest_scan_banner_desc),
                ctaLabel = stringResource(R.string.guest_scan_banner_cta),
                onSignIn = onOpenSignIn
            )
        }

        AnlaQuotaCard(
            quotaState = quotaState,
            entitlementState = entitlementState,
            onRetryQuota = onRetryQuota,
            onInspectPremium = onOpenPremium
        )

        if (analysisState.isProcessingOcr) {
            AnlaLoadingState(
                message = analysisState.processingProgress.ifBlank { "Belge içeriği okunuyor…" },
                subtitle = "Metin çıkarma ve OCR işlemi cihazınızda güvenle sürdürülüyor."
            )
        }

        analysisState.quotaNotice?.let { notice ->
            val isGuestPrompt = entitlementState.isGuest && onOpenSignIn != null && !entitlementState.isQuotaExhausted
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

        analysisState.pageLimitExceededMessage?.let { limitMessage ->
            val canUpgrade = entitlementState.activePlan != com.nasrii0133.anla.subscription.PlanTier.PRO
            AnlaErrorState(
                title = "Belge Sayfa Sınırı Aşıldı",
                message = limitMessage,
                actionLabel = if (canUpgrade) "Planları İncele" else null,
                onAction = if (canUpgrade) onOpenPremium else null
            )
        }

        if (analysisState.status.isNotBlank() &&
            !analysisState.isProcessingOcr &&
            analysisState.recognizedText.isBlank() &&
            analysisState.pageLimitExceededMessage == null
        ) {
            AnlaErrorState(
                title = "Belge İşleme Durumu",
                message = analysisState.status
            )
        }

        // Birincil Kamera Tarama Kartı (tek elle kolay erişim ve güçlü görsel hiyerarşi)
        Surface(
            modifier = Modifier.fillMaxWidth(),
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
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Md)
                ) {
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .clip(RoundedCornerShape(AnlaRadius.Md))
                            .background(ext.heroHalo),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.CameraAlt,
                            contentDescription = null,
                            tint = ext.onHeroBackground,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.action_scan_camera),
                            style = MaterialTheme.typography.titleLarge,
                            color = ext.onHeroBackground
                        )
                        Text(
                            text = stringResource(R.string.scan_camera_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = ext.heroMuted
                        )
                    }
                }

                Button(
                    onClick = onScanWithCamera,
                    enabled = !analysisState.isProcessingOcr,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 50.dp),
                    shape = RoundedCornerShape(AnlaRadius.Pill),
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ext.onHeroBackground,
                        contentColor = ext.heroBackground,
                        disabledContainerColor = ext.onHeroBackground.copy(alpha = 0.5f),
                        disabledContentColor = ext.heroBackground
                    )
                ) {
                    Icon(
                        imageVector = Icons.Outlined.CameraAlt,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.action_scan_document_cta),
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }

        // İkincil belge kaynakları
        Column(verticalArrangement = Arrangement.spacedBy(AnlaSpacing.Md)) {
            AnlaActionCard(
                title = stringResource(R.string.scan_gallery_title),
                subtitle = stringResource(R.string.scan_gallery_desc),
                icon = Icons.Outlined.PhotoLibrary,
                onClick = onPickFromGallery,
                enabled = !analysisState.isProcessingOcr,
                accentContainerColor = colorScheme.primaryContainer,
                accentContentColor = colorScheme.onPrimaryContainer
            )

            AnlaActionCard(
                title = stringResource(R.string.scan_file_title),
                subtitle = stringResource(R.string.scan_file_desc),
                icon = Icons.Outlined.FolderOpen,
                onClick = onPickFromFiles,
                enabled = !analysisState.isProcessingOcr,
                accentContainerColor = colorScheme.secondaryContainer,
                accentContentColor = colorScheme.onSecondaryContainer
            )
        }

        if (analysisState.recognizedText.isNotBlank()) {
            AnlaPrimaryButton(
                text = stringResource(R.string.action_view_analysis),
                onClick = onOpenAnalysisResult,
                pill = true
            )
        }

        // Desteklenen belge biçimleri (dürüst kapsam beyanı + çoklu dil rozetleri)
        AnlaSurfaceCard {
            Text(
                text = stringResource(R.string.scan_formats_title),
                style = MaterialTheme.typography.titleSmall,
                color = colorScheme.onBackground,
                modifier = Modifier.semantics { heading() }
            )
            Spacer(modifier = Modifier.height(AnlaSpacing.Sm))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(
                    "JPG / PNG",
                    "PDF",
                    "DOCX",
                    "TXT",
                    "TR • EN • 日本語",
                    "Tek belge: en fazla ${entitlementState.maxPagesPerDocument} sayfa"
                ).forEach { label ->
                    AnlaStatusBadge(
                        text = label,
                        tone = AnlaBadgeTone.BRAND
                    )
                }
            }

            Spacer(modifier = Modifier.height(AnlaSpacing.Md))

            Row(
                horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Sm),
                verticalAlignment = Alignment.Top
            ) {
                Icon(
                    imageVector = Icons.Outlined.CheckCircle,
                    contentDescription = null,
                    tint = ext.success,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = stringResource(R.string.scan_formats_supported),
                    style = MaterialTheme.typography.bodySmall,
                    color = colorScheme.onSurface
                )
            }

            Spacer(modifier = Modifier.height(AnlaSpacing.Sm))

            Row(
                horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Sm),
                verticalAlignment = Alignment.Top
            ) {
                Icon(
                    imageVector = Icons.Outlined.Schedule,
                    contentDescription = null,
                    tint = colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = stringResource(R.string.scan_formats_upcoming),
                    style = MaterialTheme.typography.bodySmall,
                    color = colorScheme.onSurfaceVariant
                )
            }
        }

        Spacer(modifier = Modifier.height(AnlaSpacing.Sm))
    }
}
