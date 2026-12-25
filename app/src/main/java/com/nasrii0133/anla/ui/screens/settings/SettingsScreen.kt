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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
    onSelectThemeMode: (AppThemeMode) -> Unit,
    onOpenPrivacyPolicy: () -> Unit,
    onBack: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = colorScheme.background,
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
            onClick = null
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
