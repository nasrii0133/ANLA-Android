package com.nasrii0133.anla.ui.screens.home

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.CompareArrows
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import com.nasrii0133.anla.ui.components.AnlaActionCard
import com.nasrii0133.anla.ui.components.AnlaCorners
import com.nasrii0133.anla.ui.components.AnlaEmptyState
import com.nasrii0133.anla.ui.components.AnlaErrorState
import com.nasrii0133.anla.ui.components.AnlaQuotaCard
import com.nasrii0133.anla.ui.components.AnlaSpacing
import com.nasrii0133.anla.ui.screens.documents.DocumentHistoryCard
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
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    val greetingName = currentUser?.displayName?.trim()?.takeIf { it.isNotEmpty() }
    val greetingText = if (greetingName != null) {
        "${stringResource(R.string.home_greeting)}, $greetingName"
    } else {
        stringResource(R.string.home_greeting)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .statusBarsPadding()
            .padding(horizontal = AnlaSpacing.Lg, vertical = AnlaSpacing.Md),
        verticalArrangement = Arrangement.spacedBy(AnlaSpacing.Lg)
    ) {
        // 1. Üst başlık: ANLA marka, selamlama ve Ayarlar kısayolu
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = greetingText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = stringResource(R.string.app_name),
                    fontSize = 30.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = colorScheme.onBackground,
                    letterSpacing = 3.sp,
                    modifier = Modifier.semantics { heading() }
                )
            }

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

        // 2. Ana tanıtım kartı
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(AnlaCorners.Lg),
            color = colorScheme.secondaryContainer,
            border = BorderStroke(1.dp, colorScheme.primary.copy(alpha = 0.2f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(AnlaSpacing.Lg),
                verticalArrangement = Arrangement.spacedBy(AnlaSpacing.Sm)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Sm)
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(AnlaCorners.Sm))
                            .background(colorScheme.primary),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.AutoAwesome,
                            contentDescription = null,
                            tint = colorScheme.onPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Text(
                        text = stringResource(R.string.app_tagline),
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = colorScheme.onSecondaryContainer
                    )
                }

                Text(
                    text = stringResource(R.string.app_subtitle),
                    fontSize = 14.sp,
                    color = colorScheme.onSecondaryContainer.copy(alpha = 0.88f),
                    lineHeight = 20.sp
                )
            }
        }

        // Aktif oturumda okunmuş bir belge varsa hızlı erişim kartı
        if (analysisState.hasActiveDocument) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(AnlaCorners.Md),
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
                            .clip(RoundedCornerShape(AnlaCorners.Sm))
                            .background(colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Description,
                            contentDescription = null,
                            tint = colorScheme.primary
                        )
                    }
                    Spacer(modifier = Modifier.width(AnlaSpacing.Md))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = analysisState.documentDisplayName,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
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
                            fontSize = 12.sp,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                    Button(
                        onClick = onOpenAnalysisResult,
                        modifier = Modifier.heightIn(min = 48.dp),
                        shape = RoundedCornerShape(AnlaCorners.Sm),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colorScheme.primary,
                            contentColor = colorScheme.onPrimary
                        )
                    ) {
                        Text(
                            text = "Aç",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        // 3. Gerçek ücretsiz kota kartı
        AnlaQuotaCard(
            quotaState = quotaState,
            entitlementState = entitlementState,
            onRetryQuota = onRetryQuota,
            onInspectPremium = onOpenPremium
        )

        // Kota veya kamera bildirimi varsa göster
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
                border = BorderStroke(1.dp, colorScheme.outline.copy(alpha = 0.4f))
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
                                color = colorScheme.tertiary,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        TextButton(
                            onClick = onPickFromFiles,
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.action_pick_file),
                                color = colorScheme.tertiary,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }

        // 4. Hızlı İşlemler
        Column(verticalArrangement = Arrangement.spacedBy(AnlaSpacing.Md)) {
            Text(
                text = stringResource(R.string.home_quick_actions_title),
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                color = colorScheme.onBackground,
                modifier = Modifier.semantics { heading() }
            )

            AnlaActionCard(
                title = stringResource(R.string.action_scan_camera),
                subtitle = stringResource(R.string.scan_camera_desc),
                icon = Icons.Outlined.CameraAlt,
                onClick = onScanWithCamera,
                accentContainerColor = colorScheme.primaryContainer,
                accentContentColor = colorScheme.primary
            )

            AnlaActionCard(
                title = stringResource(R.string.action_pick_gallery),
                subtitle = stringResource(R.string.scan_gallery_desc),
                icon = Icons.Outlined.PhotoLibrary,
                onClick = onPickFromGallery,
                accentContainerColor = colorScheme.secondaryContainer,
                accentContentColor = colorScheme.onSecondaryContainer
            )

            AnlaActionCard(
                title = stringResource(R.string.action_pick_file),
                subtitle = stringResource(R.string.scan_file_desc),
                icon = Icons.Outlined.FolderOpen,
                onClick = onPickFromFiles,
                accentContainerColor = colorScheme.primaryContainer,
                accentContentColor = colorScheme.primary
            )

            AnlaActionCard(
                title = stringResource(R.string.action_compare_documents),
                subtitle = "İki belgedeki ortak noktaları, değişen tarih ve ücretleri karşılaştırın",
                icon = Icons.AutoMirrored.Outlined.CompareArrows,
                onClick = onOpenComparison,
                accentContainerColor = colorScheme.secondaryContainer,
                accentContentColor = colorScheme.onSecondaryContainer
            )
        }

        // 5. Son Belgeler (kalıcı Room geçmişinden en güncel 3 belge)
        Column(verticalArrangement = Arrangement.spacedBy(AnlaSpacing.Sm)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.home_recent_docs_title),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = colorScheme.onBackground,
                    modifier = Modifier.semantics { heading() }
                )

                if (recentHistoryItems.isNotEmpty()) {
                    TextButton(
                        onClick = onOpenAllDocuments,
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.home_recent_docs_see_all),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.tertiary
                        )
                    }
                }
            }

            if (recentHistoryItems.isEmpty()) {
                AnlaEmptyState(
                    title = stringResource(R.string.home_recent_docs_empty_title),
                    description = stringResource(R.string.home_recent_docs_empty_desc)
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

        // 6. ANLA bilgilendirme kartı
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(AnlaCorners.Md),
            colors = CardDefaults.cardColors(containerColor = colorScheme.surface),
            border = BorderStroke(1.dp, colorScheme.outline.copy(alpha = 0.2f))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(AnlaSpacing.Lg),
                horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Md),
                verticalAlignment = Alignment.Top
            ) {
                Icon(
                    imageVector = Icons.Outlined.Info,
                    contentDescription = null,
                    tint = colorScheme.tertiary,
                    modifier = Modifier.size(22.dp)
                )
                Column(verticalArrangement = Arrangement.spacedBy(AnlaSpacing.Xs)) {
                    Text(
                        text = stringResource(R.string.home_info_title),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = colorScheme.onBackground
                    )
                    Text(
                        text = stringResource(R.string.home_info_desc),
                        fontSize = 12.sp,
                        color = colorScheme.onSurfaceVariant,
                        lineHeight = 18.sp
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(AnlaSpacing.Sm))
    }
}
