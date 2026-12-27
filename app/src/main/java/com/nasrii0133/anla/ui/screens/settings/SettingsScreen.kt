package com.nasrii0133.anla.ui.screens.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nasrii0133.anla.BuildConfig
import com.nasrii0133.anla.R
import com.nasrii0133.anla.settings.AppThemeMode
import com.nasrii0133.anla.ui.components.AnlaCorners
import com.nasrii0133.anla.ui.components.AnlaSpacing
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
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.documents_clear_all_dialog_message),
                    lineHeight = 20.sp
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
                .verticalScroll(rememberScrollState())
                .padding(horizontal = AnlaSpacing.Lg, vertical = AnlaSpacing.Md),
            verticalArrangement = Arrangement.spacedBy(AnlaSpacing.Lg)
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
                    verticalArrangement = Arrangement.spacedBy(AnlaSpacing.Xs)
                ) {
                    Text(
                        text = stringResource(R.string.settings_theme_title),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = colorScheme.onBackground,
                        modifier = Modifier.semantics { heading() }
                    )
                    Text(
                        text = "Tema tercihiniz cihazınızda saklanır ve uygulamayı yeniden açtığınızda korunur.",
                        fontSize = 12.sp,
                        color = colorScheme.onSurfaceVariant,
                        lineHeight = 18.sp
                    )

                    Spacer(modifier = Modifier.height(AnlaSpacing.Sm))

                    ThemeOptionRow(
                        label = stringResource(R.string.settings_theme_system),
                        description = "Cihazın açık/koyu tema ayarına otomatik uyar",
                        selected = themeMode == AppThemeMode.SYSTEM,
                        onSelect = { onSelectThemeMode(AppThemeMode.SYSTEM) }
                    )

                    ThemeOptionRow(
                        label = stringResource(R.string.settings_theme_light),
                        description = "Her zaman açık tema görünümü",
                        selected = themeMode == AppThemeMode.LIGHT,
                        onSelect = { onSelectThemeMode(AppThemeMode.LIGHT) }
                    )

                    ThemeOptionRow(
                        label = stringResource(R.string.settings_theme_dark),
                        description = "Her zaman koyu tema görünümü",
                        selected = themeMode == AppThemeMode.DARK,
                        onSelect = { onSelectThemeMode(AppThemeMode.DARK) }
                    )
                }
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
                        .padding(AnlaSpacing.Lg),
                    verticalArrangement = Arrangement.spacedBy(AnlaSpacing.Sm)
                ) {
                    Text(
                        text = stringResource(R.string.settings_history_title),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = colorScheme.onBackground,
                        modifier = Modifier.semantics { heading() }
                    )
                    Text(
                        text = stringResource(R.string.settings_history_desc),
                        fontSize = 13.sp,
                        color = colorScheme.onSurfaceVariant,
                        lineHeight = 19.sp
                    )
                    Text(
                        text = stringResource(R.string.settings_history_count, historyCount),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colorScheme.onBackground
                    )
                    if (historyCount > 0) {
                        OutlinedButton(
                            onClick = { showClearDialog = true },
                            enabled = !isClearingHistory,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp),
                            shape = RoundedCornerShape(AnlaCorners.Sm),
                            border = BorderStroke(1.dp, colorScheme.error.copy(alpha = 0.75f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = colorScheme.error)
                        ) {
                            Text(
                                text = stringResource(R.string.settings_history_clear_cta),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    } else {
                        Text(
                            text = stringResource(R.string.settings_history_empty_note),
                            fontSize = 12.sp,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                }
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
                        .padding(AnlaSpacing.Lg),
                    verticalArrangement = Arrangement.spacedBy(AnlaSpacing.Sm)
                ) {
                    Text(
                        text = stringResource(R.string.profile_section_privacy),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = colorScheme.onBackground,
                        modifier = Modifier.semantics { heading() }
                    )
                    Text(
                        text = "ANLA gizlilik politikası resmî GitHub Pages bağlantısı üzerinden güvenli tarayıcıda açılır.",
                        fontSize = 13.sp,
                        color = colorScheme.onSurfaceVariant,
                        lineHeight = 19.sp
                    )
                    OutlinedButton(
                        onClick = onOpenPrivacyPolicy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                        shape = RoundedCornerShape(AnlaCorners.Sm),
                        border = BorderStroke(1.dp, colorScheme.primary)
                    ) {
                        Text(
                            text = "Gizlilik Politikasını Aç",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.primary
                        )
                    }
                }
            }

            if (BuildConfig.ENABLE_INTERNAL_GATEWAY_DIAGNOSTICS && onOpenInternalGatewayDiagnostics != null) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(AnlaCorners.Md),
                    colors = CardDefaults.cardColors(containerColor = colorScheme.surface),
                    border = BorderStroke(1.dp, colorScheme.outline.copy(alpha = 0.35f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(AnlaSpacing.Lg),
                        verticalArrangement = Arrangement.spacedBy(AnlaSpacing.Sm)
                    ) {
                        Text(
                            text = "Dahili Sunucu Doğrulama (Internal Test)",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.onBackground
                        )
                        Text(
                            text = "Yalnızca dahili test derlemesinde görünür. Play Integrity, Auth ve Cloud Functions güvenlik kontrollerini sentetik testlerle doğrular.",
                            fontSize = 12.sp,
                            color = colorScheme.onSurfaceVariant,
                            lineHeight = 18.sp
                        )
                        OutlinedButton(
                            onClick = onOpenInternalGatewayDiagnostics,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp),
                            shape = RoundedCornerShape(AnlaCorners.Sm)
                        ) {
                            Text(
                                text = "Gateway Doğrulama Ekranını Aç",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            Text(
                text = "ANLA • v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})",
                fontSize = 12.sp,
                color = colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ThemeOptionRow(
    label: String,
    description: String,
    selected: Boolean,
    onSelect: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(role = Role.RadioButton, onClick = onSelect)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(
            selected = selected,
            onClick = null,
            colors = RadioButtonDefaults.colors(
                selectedColor = colorScheme.primary,
                unselectedColor = colorScheme.onSurfaceVariant
            )
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = AnlaSpacing.Sm)
        ) {
            Text(
                text = label,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = colorScheme.onBackground
            )
            Text(
                text = description,
                fontSize = 12.sp,
                color = colorScheme.onSurfaceVariant
            )
        }
    }
}
