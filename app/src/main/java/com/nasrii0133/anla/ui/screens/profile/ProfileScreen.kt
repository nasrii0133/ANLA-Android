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
import androidx.compose.material3.CircularProgressIndicator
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
import com.nasrii0133.anla.ui.components.AnlaCorners
import com.nasrii0133.anla.ui.components.AnlaErrorState
import com.nasrii0133.anla.ui.components.AnlaQuotaCard
import com.nasrii0133.anla.ui.components.AnlaSpacing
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
    var showDeleteConfirmDialog by rememberSaveable { mutableStateOf(false) }

    if (showDeleteConfirmDialog && currentUser != null) {
        DeleteAccountConfirmDialog(
            isDeleting = authUiState.isDeletingAccount,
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
                fontSize = 26.sp,
                fontWeight = FontWeight.ExtraBold,
                color = colorScheme.onBackground,
                modifier = Modifier.semantics { heading() }
            )
            Text(
                text = stringResource(R.string.profile_subtitle),
                fontSize = 14.sp,
                color = colorScheme.onSurfaceVariant
            )
        }

        // 1. Hesap Bölümü (Misafir veya Giriş Yapılmış Kullanıcı)
        SectionTitle(text = stringResource(R.string.profile_section_account))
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
                shape = RoundedCornerShape(AnlaCorners.Md),
                color = colorScheme.primaryContainer
            ) {
                Text(
                    text = authUiState.infoMessage,
                    fontSize = 13.sp,
                    color = colorScheme.onPrimaryContainer,
                    lineHeight = 19.sp,
                    modifier = Modifier.padding(AnlaSpacing.Md)
                )
            }
        }

        // 2. Ücretsiz Kullanım Hakkı
        SectionTitle(text = stringResource(R.string.profile_section_quota))
        AnlaQuotaCard(
            quotaState = quotaState,
            entitlementState = entitlementState,
            onRetryQuota = onRetryQuota,
            onInspectPremium = onOpenPremium
        )

        // 3. Premium (Planlanan)
        SectionTitle(text = stringResource(R.string.profile_section_premium))
        ProfileMenuCard(
            title = "ANLA Premium (Planlanan)",
            subtitle = stringResource(R.string.profile_premium_desc),
            icon = Icons.Outlined.WorkspacePremium,
            onClick = onOpenPremium
        )

        // 4. Uygulama Ayarları & 5. Gizlilik Politikası
        SectionTitle(text = stringResource(R.string.profile_section_settings))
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

        // 6. Uygulama Hakkında
        SectionTitle(text = stringResource(R.string.profile_section_about))
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(AnlaCorners.Md),
            colors = CardDefaults.cardColors(containerColor = colorScheme.surface),
            border = BorderStroke(1.dp, colorScheme.outline.copy(alpha = 0.25f))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(AnlaSpacing.Lg),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Md)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Info,
                    contentDescription = null,
                    tint = colorScheme.tertiary
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "ANLA • Sürüm ${BuildConfig.VERSION_NAME}",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = colorScheme.onBackground
                    )
                    Text(
                        text = "Karmaşık belgeleri OCR ve yapay zekâ desteğiyle sadeleştiren Android uygulaması.",
                        fontSize = 12.sp,
                        color = colorScheme.onSurfaceVariant,
                        lineHeight = 17.sp
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(AnlaSpacing.Sm))
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        fontSize = 15.sp,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onBackground,
        modifier = Modifier.semantics { heading() }
    )
}

@Composable
private fun GuestAccountCard(
    isLoading: Boolean,
    onOpenLogin: () -> Unit,
    onOpenRegister: () -> Unit,
    onGoogleSignIn: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(AnlaCorners.Md),
        colors = CardDefaults.cardColors(containerColor = colorScheme.surface),
        border = BorderStroke(1.dp, colorScheme.outline.copy(alpha = 0.3f))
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
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(colorScheme.secondaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Person,
                        contentDescription = null,
                        tint = colorScheme.onSecondaryContainer
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.profile_guest_title),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = colorScheme.onBackground
                    )
                    Text(
                        text = stringResource(R.string.profile_guest_subtitle),
                        fontSize = 12.sp,
                        color = colorScheme.onSurfaceVariant
                    )
                }
            }

            Text(
                text = stringResource(R.string.profile_guest_desc),
                fontSize = 13.sp,
                color = colorScheme.onSurfaceVariant,
                lineHeight = 19.sp
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Sm)
            ) {
                Button(
                    onClick = onOpenLogin,
                    enabled = !isLoading,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .semantics { contentDescription = "Giriş ekranını aç" },
                    shape = RoundedCornerShape(AnlaCorners.Sm),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colorScheme.primary,
                        contentColor = colorScheme.onPrimary
                    )
                ) {
                    Text(
                        text = stringResource(R.string.auth_sign_in_cta),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                OutlinedButton(
                    onClick = onOpenRegister,
                    enabled = !isLoading,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .semantics { contentDescription = "Hesap oluşturma ekranını aç" },
                    shape = RoundedCornerShape(AnlaCorners.Sm),
                    border = BorderStroke(1.dp, colorScheme.outline)
                ) {
                    Text(
                        text = stringResource(R.string.auth_register_cta),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colorScheme.onBackground
                    )
                }
            }

            OutlinedButton(
                onClick = onGoogleSignIn,
                enabled = !isLoading,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .semantics { contentDescription = "Google hesabı ile devam et" },
                shape = RoundedCornerShape(AnlaCorners.Sm),
                border = BorderStroke(1.dp, colorScheme.outline)
            ) {
                if (isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        color = colorScheme.primary,
                        strokeWidth = 2.dp
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Text(
                    text = stringResource(R.string.auth_google_continue),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colorScheme.onBackground
                )
            }
        }
    }
}

@Composable
private fun AuthenticatedAccountCard(
    user: AuthUser,
    isLoading: Boolean,
    isDeleting: Boolean,
    onOpenEmailVerification: () -> Unit,
    onRefreshVerification: () -> Unit,
    onSignOut: () -> Unit,
    onRequestDeleteAccount: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val busy = isLoading || isDeleting

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(AnlaCorners.Md),
        colors = CardDefaults.cardColors(containerColor = colorScheme.surface),
        border = BorderStroke(1.dp, colorScheme.primary.copy(alpha = 0.4f))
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
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = user.avatarInitial.toString(),
                        fontSize = 20.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = colorScheme.onPrimaryContainer
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = user.resolvedDisplayName,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = user.email.orEmpty().ifBlank {
                            stringResource(R.string.auth_email_not_provided)
                        },
                        fontSize = 13.sp,
                        color = colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = user.providerSummaryLabel,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = colorScheme.tertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (user.isEmailVerified) {
                        colorScheme.primaryContainer
                    } else {
                        colorScheme.errorContainer
                    }
                ) {
                    Text(
                        text = if (user.isEmailVerified) {
                            stringResource(R.string.auth_verified_badge)
                        } else {
                            stringResource(R.string.auth_unverified_badge)
                        },
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (user.isEmailVerified) {
                            colorScheme.onPrimaryContainer
                        } else {
                            colorScheme.error
                        },
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            Text(
                text = stringResource(R.string.auth_free_plan_note),
                fontSize = 12.sp,
                color = colorScheme.onSurfaceVariant,
                lineHeight = 17.sp
            )

            if (!user.isEmailVerified) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Sm)
                ) {
                    OutlinedButton(
                        onClick = onOpenEmailVerification,
                        enabled = !busy,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp),
                        shape = RoundedCornerShape(AnlaCorners.Sm),
                        border = BorderStroke(1.dp, colorScheme.primary),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.auth_verify_email_cta),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.primary
                        )
                    }
                    OutlinedButton(
                        onClick = onRefreshVerification,
                        enabled = !busy,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp),
                        shape = RoundedCornerShape(AnlaCorners.Sm),
                        border = BorderStroke(1.dp, colorScheme.outline),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.auth_refresh_status_cta),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colorScheme.onBackground
                        )
                    }
                }
            }

            OutlinedButton(
                onClick = onSignOut,
                enabled = !busy,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .semantics { contentDescription = "Oturumu kapat" },
                shape = RoundedCornerShape(AnlaCorners.Sm),
                border = BorderStroke(1.dp, colorScheme.outline),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = colorScheme.onBackground)
            ) {
                if (isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = colorScheme.primary,
                        strokeWidth = 2.dp
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Text(
                    text = if (isLoading) {
                        stringResource(R.string.auth_logging_out)
                    } else {
                        stringResource(R.string.auth_logout)
                    },
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = colorScheme.onBackground
                )
            }

            OutlinedButton(
                onClick = onRequestDeleteAccount,
                enabled = !busy,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .semantics { contentDescription = "Firebase hesabını kalıcı olarak sil" },
                shape = RoundedCornerShape(AnlaCorners.Sm),
                border = BorderStroke(1.dp, colorScheme.error),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = colorScheme.error)
            ) {
                if (isDeleting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = colorScheme.error,
                        strokeWidth = 2.dp
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                } else {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = colorScheme.error
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                }
                Text(
                    text = if (isDeleting) {
                        stringResource(R.string.auth_deleting_account)
                    } else {
                        stringResource(R.string.auth_delete_account)
                    },
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = colorScheme.error
                )
            }
        }
    }
}

@Composable
private fun DeleteAccountConfirmDialog(
    isDeleting: Boolean,
    onDismiss: () -> Unit,
    onConfirmDelete: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource(R.string.auth_delete_dialog_title),
                fontWeight = FontWeight.Bold,
                color = colorScheme.onSurface
            )
        },
        text = {
            Text(
                text = stringResource(R.string.auth_delete_dialog_message),
                fontSize = 14.sp,
                lineHeight = 20.sp,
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
                fontWeight = FontWeight.Bold,
                color = colorScheme.onSurface
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = stringResource(R.string.auth_reauth_message),
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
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
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                if (!errorMessage.isNullOrBlank()) {
                    Text(
                        text = errorMessage,
                        fontSize = 12.sp,
                        color = colorScheme.error,
                        lineHeight = 17.sp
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
                    onClick = { onConfirmPassword(password) },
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
    Card(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp),
        shape = RoundedCornerShape(AnlaCorners.Md),
        colors = CardDefaults.cardColors(containerColor = colorScheme.surface),
        border = BorderStroke(1.dp, colorScheme.outline.copy(alpha = 0.25f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AnlaSpacing.Lg),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colorScheme.primary,
                modifier = Modifier.size(24.dp)
            )
            Spacer(modifier = Modifier.width(AnlaSpacing.Md))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = colorScheme.onBackground
                )
                Text(
                    text = subtitle,
                    fontSize = 12.sp,
                    color = colorScheme.onSurfaceVariant,
                    lineHeight = 17.sp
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
