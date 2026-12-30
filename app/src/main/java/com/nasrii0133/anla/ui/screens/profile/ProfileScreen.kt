package com.nasrii0133.anla.ui.screens.profile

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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PrivacyTip
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.WorkspacePremium
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nasrii0133.anla.BuildConfig
import com.nasrii0133.anla.R
import com.nasrii0133.anla.auth.AuthUser
import com.nasrii0133.anla.quota.DocumentQuotaState
import com.nasrii0133.anla.subscription.EntitlementQuotaUiState
import com.nasrii0133.anla.subscription.PlanTier
import com.nasrii0133.anla.ui.components.AnlaBadgeTone
import com.nasrii0133.anla.ui.components.AnlaBrandLogoMark
import com.nasrii0133.anla.ui.components.AnlaDestructiveButton
import com.nasrii0133.anla.ui.components.AnlaErrorState
import com.nasrii0133.anla.ui.components.AnlaPrimaryButton
import com.nasrii0133.anla.ui.components.AnlaQuotaCard
import com.nasrii0133.anla.ui.components.AnlaSecondaryButton
import com.nasrii0133.anla.ui.components.AnlaSectionHeader
import com.nasrii0133.anla.ui.components.AnlaSpacing
import com.nasrii0133.anla.ui.components.AnlaStatusBadge
import com.nasrii0133.anla.ui.components.AnlaSurfaceCard
import com.nasrii0133.anla.ui.theme.AnlaRadius
import com.nasrii0133.anla.ui.theme.AnlaThemeTokens
import com.nasrii0133.anla.viewmodel.AuthUiState

@Composable
fun ProfileScreen(
    currentUser: AuthUser?,
    quotaState: DocumentQuotaState,
    authUiState: AuthUiState,
    onOpenLogin: () -> Unit,
    onOpenRegister: () -> Unit,
    onGoogleSignIn: () -> Unit,
    onOpenEmailVerification: () -> Unit,
    onRefreshVerification: () -> Unit,
    onSignOut: () -> Unit,
    onDeleteAccount: () -> Unit,
    onReauthenticateEmailAndDelete: (password: String) -> Unit,
    onReauthenticateGoogleAndDelete: () -> Unit,
    onDismissReauthDialog: () -> Unit,
    onOpenPremium: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenPrivacyPolicy: () -> Unit,
    modifier: Modifier = Modifier,
    entitlementState: EntitlementQuotaUiState = EntitlementQuotaUiState.fromLegacyQuotaState(quotaState),
    onRetryQuota: (() -> Unit)? = null
) {
    val colorScheme = MaterialTheme.colorScheme
    val ext = AnlaThemeTokens.colors
    var showDeleteConfirmDialog by rememberSaveable { mutableStateOf(false) }

    if (showDeleteConfirmDialog && currentUser != null) {
        DeleteAccountConfirmDialog(
            isDeleting = authUiState.isDeletingAccount,
            hasActivePaidSubscription = entitlementState.activePlan.isPaidTier,
            onDismiss = {
                if (!authUiState.isDeletingAccount) {
                    showDeleteConfirmDialog = false
                }
            },
            onConfirmDelete = {
                showDeleteConfirmDialog = false
                onDeleteAccount()
            }
        )
    }

    if (authUiState.requiresReauthForDelete && currentUser != null) {
        ReauthenticateForDeleteDialog(
            user = currentUser,
            isDeleting = authUiState.isDeletingAccount,
            errorMessage = authUiState.errorMessage,
            onDismiss = {
                if (!authUiState.isDeletingAccount) {
                    onDismissReauthDialog()
                }
            },
            onConfirmPassword = onReauthenticateEmailAndDelete,
            onConfirmGoogle = onReauthenticateGoogleAndDelete
        )
    }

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
                text = stringResource(R.string.profile_title),
                style = MaterialTheme.typography.headlineMedium,
                color = colorScheme.onBackground,
                modifier = Modifier.semantics { heading() }
            )
            Text(
                text = stringResource(R.string.profile_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = colorScheme.onSurfaceVariant
            )
        }

        // 1. Hesap Kartı (Misafir veya Giriş Yapılmış Kullanıcı)
        AnlaSectionHeader(title = stringResource(R.string.profile_section_account))
        if (currentUser == null) {
            GuestAccountCard(
                isLoading = authUiState.isLoading,
                onOpenLogin = onOpenLogin,
                onOpenRegister = onOpenRegister,
                onGoogleSignIn = onGoogleSignIn
            )
        } else {
            AuthenticatedAccountCard(
                user = currentUser,
                activePlan = entitlementState.activePlan,
                isLoading = authUiState.isLoading,
                isDeleting = authUiState.isDeletingAccount,
                onOpenEmailVerification = onOpenEmailVerification,
                onRefreshVerification = onRefreshVerification,
                onSignOut = onSignOut,
                onRequestDeleteAccount = { showDeleteConfirmDialog = true }
            )
        }

        if (!authUiState.errorMessage.isNullOrBlank() && !authUiState.requiresReauthForDelete) {
            AnlaErrorState(
                title = "Hesap İşlemi Tamamlanamadı",
                message = authUiState.errorMessage
            )
        }

        if (!authUiState.infoMessage.isNullOrBlank()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(AnlaRadius.Md),
                color = colorScheme.primaryContainer
            ) {
                Text(
                    text = authUiState.infoMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(AnlaSpacing.Md)
                )
            }
        }

        // 2. Plan & Kullanım Hakkı Merkezi
        AnlaSectionHeader(title = stringResource(R.string.profile_section_quota))
        AnlaQuotaCard(
            quotaState = quotaState,
            entitlementState = entitlementState,
            onRetryQuota = onRetryQuota,
            onInspectPremium = onOpenPremium
        )

        // 3. ANLA Premium Üyelik Kartı (Ücretsiz kullanıcıda üye izlenimi vermez; aktif Plus/Pro'da gerçek planı gösterir)
        AnlaSectionHeader(title = stringResource(R.string.profile_section_premium))
        val isPaidActive = entitlementState.activePlan == PlanTier.PLUS || entitlementState.activePlan == PlanTier.PRO
        if (isPaidActive) {
            Surface(
                onClick = onOpenPremium,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(AnlaRadius.Lg),
                color = ext.heroBackground
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(AnlaSpacing.Lg),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(AnlaRadius.Sm))
                            .background(ext.goldAccent),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.WorkspacePremium,
                            contentDescription = null,
                            tint = ext.onGoldAccent,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(AnlaSpacing.Md))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (entitlementState.activePlan == PlanTier.PRO) {
                                "ANLA Pro • Aktif"
                            } else {
                                "ANLA Plus • Aktif"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            color = ext.onHeroBackground
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = if (entitlementState.activePlan == PlanTier.PRO) {
                                "Sınırsız belge (adil kullanım kuralları geçerlidir)."
                            } else {
                                "Aylık 100 benzersiz belge tarama hakkınız aktif."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = ext.heroMuted
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.profile_premium_manage_cta),
                            style = MaterialTheme.typography.labelLarge,
                            color = ext.goldAccent
                        )
                    }
                    Spacer(modifier = Modifier.width(AnlaSpacing.Sm))
                    Icon(
                        imageVector = Icons.Outlined.ChevronRight,
                        contentDescription = null,
                        tint = ext.onHeroBackground
                    )
                }
            }
        } else {
            AnlaSurfaceCard(
                onClick = onOpenPremium,
                borderColor = colorScheme.primary.copy(alpha = 0.35f)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Md)
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(AnlaRadius.Sm))
                            .background(colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.WorkspacePremium,
                            contentDescription = null,
                            tint = colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "ANLA Premium",
                            style = MaterialTheme.typography.titleMedium,
                            color = colorScheme.onBackground
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = stringResource(R.string.profile_premium_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                }
                Spacer(modifier = Modifier.height(AnlaSpacing.Md))
                AnlaSecondaryButton(
                    text = stringResource(R.string.profile_premium_cta),
                    onClick = onOpenPremium,
                    highlighted = true
                )
            }
        }

        // 4. Uygulama Ayarları & Gizlilik Politikası
        AnlaSectionHeader(title = stringResource(R.string.profile_section_settings))
        Column(verticalArrangement = Arrangement.spacedBy(AnlaSpacing.Sm)) {
            ProfileMenuCard(
                title = stringResource(R.string.profile_section_settings),
                subtitle = "Açık, koyu veya sistem teması tercihini seçin",
                icon = Icons.Outlined.Settings,
                onClick = onOpenSettings
            )

            ProfileMenuCard(
                title = stringResource(R.string.profile_section_privacy),
                subtitle = stringResource(R.string.profile_privacy_desc),
                icon = Icons.Outlined.PrivacyTip,
                onClick = onOpenPrivacyPolicy
            )
        }

        // 5. Uygulama Hakkında
        AnlaSectionHeader(title = stringResource(R.string.profile_section_about))
        AnlaSurfaceCard {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Md)
            ) {
                AnlaBrandLogoMark(
                    size = 42.dp,
                    contentDescription = null
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "ANLA • Sürüm ${BuildConfig.VERSION_NAME}",
                        style = MaterialTheme.typography.titleSmall,
                        color = colorScheme.onBackground
                    )
                    Text(
                        text = "Karmaşık belgeleri OCR ve yapay zekâ desteğiyle sadeleştiren Android uygulaması.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(AnlaSpacing.Sm))
    }
}

@Composable
private fun GuestAccountCard(
    isLoading: Boolean,
    onOpenLogin: () -> Unit,
    onOpenRegister: () -> Unit,
    onGoogleSignIn: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    AnlaSurfaceCard {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Md)
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Outlined.Person,
                    contentDescription = null,
                    tint = colorScheme.onPrimaryContainer
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.profile_guest_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = colorScheme.onBackground
                )
                Text(
                    text = stringResource(R.string.profile_guest_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = colorScheme.onSurfaceVariant
                )
            }
        }

        Spacer(modifier = Modifier.height(AnlaSpacing.Sm))

        Text(
            text = stringResource(R.string.profile_guest_desc),
            style = MaterialTheme.typography.bodySmall,
            color = colorScheme.onSurfaceVariant
        )

        Spacer(modifier = Modifier.height(AnlaSpacing.Md))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Sm)
        ) {
            AnlaPrimaryButton(
                text = stringResource(R.string.auth_sign_in_cta),
                onClick = onOpenLogin,
                enabled = !isLoading,
                modifier = Modifier
                    .weight(1f)
                    .semantics { contentDescription = "Giriş ekranını aç" }
            )

            AnlaSecondaryButton(
                text = stringResource(R.string.auth_register_cta),
                onClick = onOpenRegister,
                enabled = !isLoading,
                modifier = Modifier
                    .weight(1f)
                    .semantics { contentDescription = "Hesap oluşturma ekranını aç" }
            )
        }

        Spacer(modifier = Modifier.height(AnlaSpacing.Sm))

        AnlaSecondaryButton(
            text = stringResource(R.string.auth_google_continue),
            onClick = onGoogleSignIn,
            enabled = !isLoading,
            isLoading = isLoading,
            modifier = Modifier.semantics { contentDescription = "Google hesabı ile devam et" }
        )
    }
}

@Composable
private fun AuthenticatedAccountCard(
    user: AuthUser,
    activePlan: PlanTier,
    isLoading: Boolean,
    isDeleting: Boolean,
    onOpenEmailVerification: () -> Unit,
    onRefreshVerification: () -> Unit,
    onSignOut: () -> Unit,
    onRequestDeleteAccount: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val ext = AnlaThemeTokens.colors
    val busy = isLoading || isDeleting

    AnlaSurfaceCard(borderColor = colorScheme.primary.copy(alpha = 0.35f)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Md)
        ) {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = user.avatarInitial.toString(),
                    style = MaterialTheme.typography.titleLarge,
                    color = colorScheme.onPrimaryContainer
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = user.resolvedDisplayName,
                    style = MaterialTheme.typography.titleMedium,
                    color = colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = user.email.orEmpty().ifBlank {
                        stringResource(R.string.auth_email_not_provided)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = user.providerSummaryLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            AnlaStatusBadge(
                text = if (user.isEmailVerified) {
                    stringResource(R.string.auth_verified_badge)
                } else {
                    stringResource(R.string.auth_unverified_badge)
                },
                tone = if (user.isEmailVerified) AnlaBadgeTone.SUCCESS else AnlaBadgeTone.ERROR
            )
        }

        Spacer(modifier = Modifier.height(AnlaSpacing.Md))

        Text(
            text = when (activePlan) {
                PlanTier.PLUS -> "Mevcut Üyelik: ANLA Plus • Aylık 100 benzersiz belge kotası sunucu doğrulamalıdır."
                PlanTier.PRO -> "Mevcut Üyelik: ANLA Pro • Sınırsız belge (teknik adil kullanım politikasına tabi)."
                PlanTier.FREE -> stringResource(R.string.auth_free_plan_note)
            },
            style = MaterialTheme.typography.bodySmall,
            color = colorScheme.onSurfaceVariant
        )

        if (!user.isEmailVerified) {
            Spacer(modifier = Modifier.height(AnlaSpacing.Md))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Sm)
            ) {
                AnlaSecondaryButton(
                    text = stringResource(R.string.auth_verify_email_cta),
                    onClick = onOpenEmailVerification,
                    enabled = !busy,
                    highlighted = true,
                    modifier = Modifier.weight(1f)
                )
                AnlaSecondaryButton(
                    text = stringResource(R.string.auth_refresh_status_cta),
                    onClick = onRefreshVerification,
                    enabled = !busy,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        Spacer(modifier = Modifier.height(AnlaSpacing.Md))

        AnlaSecondaryButton(
            text = if (isLoading) {
                stringResource(R.string.auth_logging_out)
            } else {
                stringResource(R.string.auth_logout)
            },
            onClick = onSignOut,
            enabled = !busy,
            isLoading = isLoading,
            leadingIcon = Icons.AutoMirrored.Outlined.Logout,
            modifier = Modifier.semantics { contentDescription = "Oturumu kapat" }
        )

        // Tehlikeli işlem diğer aksiyonlardan görsel ayraç ile net ayrılır
        HorizontalDivider(
            modifier = Modifier.padding(vertical = AnlaSpacing.Md),
            color = ext.subtleBorder
        )

        AnlaDestructiveButton(
            text = if (isDeleting) {
                stringResource(R.string.auth_deleting_account)
            } else {
                stringResource(R.string.auth_delete_account)
            },
            onClick = onRequestDeleteAccount,
            enabled = !busy,
            isLoading = isDeleting,
            leadingIcon = Icons.Outlined.DeleteOutline,
            modifier = Modifier.semantics { contentDescription = "Firebase hesabını kalıcı olarak sil" }
        )
    }
}

@Composable
private fun DeleteAccountConfirmDialog(
    isDeleting: Boolean,
    hasActivePaidSubscription: Boolean = false,
    onDismiss: () -> Unit,
    onConfirmDelete: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val baseMessage = stringResource(R.string.auth_delete_dialog_message)
    val subscriptionNote = stringResource(R.string.auth_delete_dialog_active_subscription_note)
    val dialogMessage = if (hasActivePaidSubscription) {
        "$baseMessage\n\n$subscriptionNote"
    } else {
        baseMessage
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource(R.string.auth_delete_dialog_title),
                style = MaterialTheme.typography.titleMedium,
                color = colorScheme.onSurface
            )
        },
        text = {
            Text(
                text = dialogMessage,
                style = MaterialTheme.typography.bodyMedium,
                color = colorScheme.onSurfaceVariant
            )
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isDeleting
            ) {
                Text(
                    text = stringResource(R.string.auth_cancel),
                    fontWeight = FontWeight.SemiBold,
                    color = colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirmDelete,
                enabled = !isDeleting,
                colors = ButtonDefaults.buttonColors(
                    containerColor = colorScheme.error,
                    contentColor = colorScheme.onError
                )
            ) {
                Text(
                    text = stringResource(R.string.auth_delete_confirm),
                    fontWeight = FontWeight.Bold
                )
            }
        }
    )
}

@Composable
private fun ReauthenticateForDeleteDialog(
    user: AuthUser,
    isDeleting: Boolean,
    errorMessage: String?,
    onDismiss: () -> Unit,
    onConfirmPassword: (String) -> Unit,
    onConfirmGoogle: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    var password by rememberSaveable { mutableStateOf("") }
    var passwordVisible by rememberSaveable { mutableStateOf(false) }
    val showPasswordOption = user.hasEmailPasswordProvider || !user.hasGoogleProvider

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource(R.string.auth_reauth_title),
                style = MaterialTheme.typography.titleMedium,
                color = colorScheme.onSurface
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = stringResource(R.string.auth_reauth_message),
                    style = MaterialTheme.typography.bodySmall,
                    color = colorScheme.onSurfaceVariant
                )

                if (showPasswordOption) {
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text(stringResource(R.string.auth_password_label)) },
                        singleLine = true,
                        enabled = !isDeleting,
                        visualTransformation = if (passwordVisible) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        trailingIcon = {
                            TextButton(
                                onClick = { passwordVisible = !passwordVisible },
                                enabled = !isDeleting
                            ) {
                                Text(
                                    text = if (passwordVisible) {
                                        stringResource(R.string.auth_hide_password)
                                    } else {
                                        stringResource(R.string.auth_show_password)
                                    },
                                    fontSize = 12.sp
                                )
                            }
                        },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                if (user.hasGoogleProvider) {
                    OutlinedButton(
                        onClick = onConfirmGoogle,
                        enabled = !isDeleting,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.auth_reauth_google_confirm),
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }

                if (!errorMessage.isNullOrBlank()) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.error
                    )
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isDeleting
            ) {
                Text(
                    text = stringResource(R.string.auth_cancel),
                    fontWeight = FontWeight.SemiBold
                )
            }
        },
        confirmButton = {
            if (showPasswordOption) {
                Button(
                    onClick = onConfirmPassword.let { cb -> { cb(password) } },
                    enabled = !isDeleting && password.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colorScheme.error,
                        contentColor = colorScheme.onError
                    )
                ) {
                    Text(
                        text = stringResource(R.string.auth_reauth_password_confirm),
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    )
}

@Composable
private fun ProfileMenuCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    onClick: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val ext = AnlaThemeTokens.colors
    Card(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 68.dp),
        shape = RoundedCornerShape(AnlaRadius.Lg),
        colors = CardDefaults.cardColors(containerColor = colorScheme.surface),
        border = BorderStroke(1.dp, ext.subtleBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AnlaSpacing.Lg, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(AnlaRadius.Sm))
                    .background(colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(modifier = Modifier.width(AnlaSpacing.Md))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = colorScheme.onBackground
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colorScheme.onSurfaceVariant
                )
            }
            Icon(
                imageVector = Icons.Outlined.ChevronRight,
                contentDescription = null,
                tint = colorScheme.onSurfaceVariant
            )
        }
    }
}
