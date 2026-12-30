package com.nasrii0133.anla.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nasrii0133.anla.BuildConfig
import com.nasrii0133.anla.R
import com.nasrii0133.anla.settings.AppThemeMode
import com.nasrii0133.anla.ui.components.AnlaBrandLogoMark
import com.nasrii0133.anla.ui.components.AnlaDestructiveButton
import com.nasrii0133.anla.ui.components.AnlaSecondaryButton
import com.nasrii0133.anla.ui.components.AnlaSelectionCard
import com.nasrii0133.anla.ui.components.AnlaSpacing
import com.nasrii0133.anla.ui.components.AnlaSurfaceCard
import com.nasrii0133.anla.ui.components.AnlaTopBar

@Composable
fun SettingsScreen(
    themeMode: AppThemeMode,
    historyCount: Int = 0,
    isClearingHistory: Boolean = false,
    snackbarHostState: SnackbarHostState? = null,
    onSelectThemeMode: (AppThemeMode) -> Unit,
    onClearAllHistory: () -> Unit = {},
    onOpenPrivacyPolicy: () -> Unit,
    onOpenInternalGatewayDiagnostics: (() -> Unit)? = null,
    onBack: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    var showClearDialog by remember { mutableStateOf(false) }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { if (!isClearingHistory) showClearDialog = false },
            title = {
                Text(
                    text = stringResource(R.string.documents_clear_all_dialog_title),
                    style = MaterialTheme.typography.titleMedium
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.documents_clear_all_dialog_message),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !isClearingHistory,
                    onClick = {
                        showClearDialog = false
                        onClearAllHistory()
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = colorScheme.error)
                ) {
                    Text(
                        text = stringResource(R.string.documents_clear_all_confirm),
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !isClearingHistory,
                    onClick = { showClearDialog = false }
                ) {
                    Text(text = stringResource(R.string.auth_cancel))
                }
            }
        )
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = colorScheme.background,
        snackbarHost = {
            if (snackbarHostState != null) {
                SnackbarHost(hostState = snackbarHostState)
            }
        },
        topBar = {
            AnlaTopBar(
                title = stringResource(R.string.settings_title),
                subtitle = stringResource(R.string.settings_subtitle),
                onBack = onBack
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = AnlaSpacing.Lg, vertical = AnlaSpacing.Md),
            verticalArrangement = Arrangement.spacedBy(AnlaSpacing.Lg)
        ) {
            // 1. Görünüm Teması — Modern seçilebilir kartlar
            Column(verticalArrangement = Arrangement.spacedBy(AnlaSpacing.Sm)) {
                Text(
                    text = stringResource(R.string.settings_theme_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = colorScheme.onBackground,
                    modifier = Modifier.semantics { heading() }
                )
                Text(
                    text = "Tema tercihiniz cihazınızda saklanır ve uygulamayı yeniden açtığınızda korunur.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colorScheme.onSurfaceVariant
                )

                ThemeSelectionCard(
                    label = stringResource(R.string.settings_theme_system),
                    description = "Cihazın açık/koyu tema ayarına otomatik uyar",
                    selected = themeMode == AppThemeMode.SYSTEM,
                    onSelect = { onSelectThemeMode(AppThemeMode.SYSTEM) }
                )

                ThemeSelectionCard(
                    label = stringResource(R.string.settings_theme_light),
                    description = "Her zaman açık tema görünümü",
                    selected = themeMode == AppThemeMode.LIGHT,
                    onSelect = { onSelectThemeMode(AppThemeMode.LIGHT) }
                )

                ThemeSelectionCard(
                    label = stringResource(R.string.settings_theme_dark),
                    description = "Her zaman koyu tema görünümü",
                    selected = themeMode == AppThemeMode.DARK,
                    onSelect = { onSelectThemeMode(AppThemeMode.DARK) }
                )
            }

            // 2. Yerel Belge Geçmişi
            AnlaSurfaceCard {
                Text(
                    text = stringResource(R.string.settings_history_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = colorScheme.onBackground,
                    modifier = Modifier.semantics { heading() }
                )
                Spacer(modifier = Modifier.height(AnlaSpacing.Xs))
                Text(
                    text = stringResource(R.string.settings_history_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(AnlaSpacing.Sm))
                Text(
                    text = stringResource(R.string.settings_history_count, historyCount),
                    style = MaterialTheme.typography.labelLarge,
                    color = colorScheme.onBackground
                )
                Spacer(modifier = Modifier.height(AnlaSpacing.Md))
                if (historyCount > 0) {
                    AnlaDestructiveButton(
                        text = stringResource(R.string.settings_history_clear_cta),
                        onClick = { showClearDialog = true },
                        enabled = !isClearingHistory,
                        isLoading = isClearingHistory,
                        leadingIcon = Icons.Outlined.DeleteOutline
                    )
                } else {
                    Text(
                        text = stringResource(R.string.settings_history_empty_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant
                    )
                }
            }

            // 3. Gizlilik Politikası
            AnlaSurfaceCard {
                Text(
                    text = stringResource(R.string.profile_section_privacy),
                    style = MaterialTheme.typography.titleMedium,
                    color = colorScheme.onBackground,
                    modifier = Modifier.semantics { heading() }
                )
                Spacer(modifier = Modifier.height(AnlaSpacing.Xs))
                Text(
                    text = "ANLA gizlilik politikası resmî GitHub Pages bağlantısı üzerinden güvenli tarayıcıda açılır.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(AnlaSpacing.Md))
                AnlaSecondaryButton(
                    text = "Gizlilik Politikasını Aç",
                    onClick = onOpenPrivacyPolicy,
                    highlighted = true,
                    leadingIcon = Icons.Outlined.OpenInNew
                )
            }

            // 4. Dahili Gateway Tanı (YALNIZCA internal/debug derlemesinde görünür — release'te kapalı)
            if (BuildConfig.ENABLE_INTERNAL_GATEWAY_DIAGNOSTICS && onOpenInternalGatewayDiagnostics != null) {
                AnlaSurfaceCard {
                    Text(
                        text = "Dahili Sunucu Doğrulama (Internal Test)",
                        style = MaterialTheme.typography.titleSmall,
                        color = colorScheme.onBackground
                    )
                    Spacer(modifier = Modifier.height(AnlaSpacing.Xs))
                    Text(
                        text = "Yalnızca dahili test derlemesinde görünür. Play Integrity, Auth ve Cloud Functions güvenlik kontrollerini sentetik testlerle doğrular.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(AnlaSpacing.Md))
                    AnlaSecondaryButton(
                        text = "Gateway Doğrulama Ekranını Aç",
                        onClick = onOpenInternalGatewayDiagnostics,
                        leadingIcon = Icons.Outlined.Shield
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Sm),
                modifier = Modifier.padding(horizontal = 4.dp)
            ) {
                AnlaBrandLogoMark(size = 24.dp)
                Text(
                    text = "ANLA • v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})",
                    style = MaterialTheme.typography.bodySmall,
                    color = colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun ThemeSelectionCard(
    label: String,
    description: String,
    selected: Boolean,
    onSelect: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    AnlaSelectionCard(
        selected = selected,
        onClick = onSelect
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            color = colorScheme.onBackground
        )
        Text(
            text = description,
            style = MaterialTheme.typography.bodySmall,
            color = colorScheme.onSurfaceVariant
        )
    }
}
