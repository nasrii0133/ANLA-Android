package com.nasrii0133.anla.ui.screens.scan

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nasrii0133.anla.R
import com.nasrii0133.anla.quota.DocumentQuotaState
import com.nasrii0133.anla.subscription.EntitlementQuotaUiState
import com.nasrii0133.anla.ui.components.AnlaActionCard
import com.nasrii0133.anla.ui.components.AnlaCorners
import com.nasrii0133.anla.ui.components.AnlaErrorState
import com.nasrii0133.anla.ui.components.AnlaLoadingState
import com.nasrii0133.anla.ui.components.AnlaQuotaCard
import com.nasrii0133.anla.ui.components.AnlaSpacing
import com.nasrii0133.anla.viewmodel.AnalysisUiState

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
    onRetryQuota: (() -> Unit)? = null
) {
    val colorScheme = MaterialTheme.colorScheme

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
                fontSize = 26.sp,
                fontWeight = FontWeight.ExtraBold,
                color = colorScheme.onBackground,
                modifier = Modifier.semantics { heading() }
            )
            Text(
                text = stringResource(R.string.scan_subtitle),
                fontSize = 14.sp,
                color = colorScheme.onSurfaceVariant,
                lineHeight = 20.sp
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
                message = analysisState.processingProgress.ifBlank { "Belge içeriği okunuyor..." }
            )
        }

        analysisState.quotaNotice?.let { notice ->
            AnlaErrorState(
                title = "Ücretsiz Belge Kotası Doldu",
                message = notice,
                actionLabel = "Premium Planı İncele",
                onAction = onOpenPremium
            )
        }

        analysisState.cameraNotice?.let { notice ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(AnlaCorners.Md),
                colors = CardDefaults.cardColors(containerColor = colorScheme.surface),
                border = BorderStroke(1.dp, colorScheme.outline.copy(alpha = 0.45f))
            ) {
                Column(modifier = Modifier.padding(AnlaSpacing.Lg)) {
                    Text(
                        text = "Kamera Bilgilendirmesi",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = colorScheme.onBackground
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = notice,
                        fontSize = 13.sp,
                        color = colorScheme.onSurface,
                        lineHeight = 19.sp
                    )
                    Spacer(modifier = Modifier.height(AnlaSpacing.Sm))
                    Row(horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Sm)) {
                        TextButton(
                            onClick = onPickFromGallery,
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.action_pick_gallery),
                                fontWeight = FontWeight.Bold,
                                color = colorScheme.tertiary
                            )
                        }
                        TextButton(
                            onClick = onPickFromFiles,
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.action_pick_file),
                                fontWeight = FontWeight.Bold,
                                color = colorScheme.tertiary
                            )
                        }
                    }
                }
            }
        }

        if (analysisState.status.isNotBlank() && !analysisState.isProcessingOcr && analysisState.recognizedText.isBlank()) {
            AnlaErrorState(
                title = "Belge İşleme Durumu",
                message = analysisState.status
            )
        }

        // Üç ana belge alma yöntemi
        Column(verticalArrangement = Arrangement.spacedBy(AnlaSpacing.Md)) {
            AnlaActionCard(
                title = stringResource(R.string.action_scan_camera),
                subtitle = stringResource(R.string.scan_camera_desc),
                icon = Icons.Outlined.CameraAlt,
                onClick = onScanWithCamera,
                enabled = !analysisState.isProcessingOcr,
                accentContainerColor = colorScheme.primaryContainer,
                accentContentColor = colorScheme.primary
            )

            AnlaActionCard(
                title = stringResource(R.string.scan_gallery_title),
                subtitle = stringResource(R.string.scan_gallery_desc),
                icon = Icons.Outlined.PhotoLibrary,
                onClick = onPickFromGallery,
                enabled = !analysisState.isProcessingOcr,
                accentContainerColor = colorScheme.secondaryContainer,
                accentContentColor = colorScheme.onSecondaryContainer
            )

            AnlaActionCard(
                title = stringResource(R.string.scan_file_title),
                subtitle = stringResource(R.string.scan_file_desc),
                icon = Icons.Outlined.FolderOpen,
                onClick = onPickFromFiles,
                enabled = !analysisState.isProcessingOcr,
                accentContainerColor = colorScheme.primaryContainer,
                accentContentColor = colorScheme.primary
            )
        }

        if (analysisState.recognizedText.isNotBlank()) {
            Button(
                onClick = onOpenAnalysisResult,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp),
                shape = RoundedCornerShape(AnlaCorners.Md),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colorScheme.primary,
                    contentColor = colorScheme.onPrimary
                )
            ) {
                Text(
                    text = stringResource(R.string.action_view_analysis),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        // Dosya formatı bilgilendirme kartı (dürüst kapsam beyanı)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(AnlaCorners.Md),
            color = colorScheme.surface,
            border = BorderStroke(1.dp, colorScheme.outline.copy(alpha = 0.25f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(AnlaSpacing.Lg),
                verticalArrangement = Arrangement.spacedBy(AnlaSpacing.Sm)
            ) {
                Text(
                    text = stringResource(R.string.scan_formats_title),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = colorScheme.onBackground,
                    modifier = Modifier.semantics { heading() }
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Sm),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(
                        imageVector = Icons.Outlined.CheckCircle,
                        contentDescription = null,
                        tint = colorScheme.primary
                    )
                    Text(
                        text = stringResource(R.string.scan_formats_supported),
                        fontSize = 13.sp,
                        color = colorScheme.onSurface,
                        lineHeight = 19.sp
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Sm),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Schedule,
                        contentDescription = null,
                        tint = colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = stringResource(R.string.scan_formats_upcoming),
                        fontSize = 13.sp,
                        color = colorScheme.onSurfaceVariant,
                        lineHeight = 19.sp
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(AnlaSpacing.Sm))
    }
}
