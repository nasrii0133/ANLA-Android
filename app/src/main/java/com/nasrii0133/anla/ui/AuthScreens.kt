package com.nasrii0133.anla.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LockReset
import androidx.compose.material.icons.outlined.MarkEmailRead
import androidx.compose.material.icons.outlined.MarkEmailUnread
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nasrii0133.anla.R
import com.nasrii0133.anla.auth.AuthInputValidator
import com.nasrii0133.anla.auth.AuthUser
import com.nasrii0133.anla.ui.components.AnlaBrandLogoMark
import com.nasrii0133.anla.ui.components.AnlaPrimaryButton
import com.nasrii0133.anla.ui.components.AnlaSecondaryButton
import com.nasrii0133.anla.ui.components.AnlaSpacing
import com.nasrii0133.anla.ui.components.AnlaSurfaceCard
import com.nasrii0133.anla.ui.components.AnlaTopBar
import com.nasrii0133.anla.ui.theme.AnlaRadius
import com.nasrii0133.anla.ui.theme.AnlaThemeTokens

@Composable
fun AuthSignInScreen(
    isLoading: Boolean,
    errorMessage: String?,
    infoMessage: String?,
    onGoogleSignIn: () -> Unit,
    onEmailSignIn: (email: String, password: String) -> Unit,
    onNavigateToSignUp: () -> Unit,
    onNavigateToForgotPassword: (prefillEmail: String) -> Unit,
    onContinueAsGuest: () -> Unit,
    onBack: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val focusManager = LocalFocusManager.current
    var email by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var passwordVisible by rememberSaveable { mutableStateOf(false) }
    var localError by rememberSaveable { mutableStateOf<String?>(null) }

    fun submitEmailSignIn() {
        if (isLoading) return
        focusManager.clearFocus()
        val emailErr = AuthInputValidator.validateEmail(email)
        if (emailErr != null) {
            localError = emailErr
            return
        }
        val passErr = AuthInputValidator.validateSignInPassword(password)
        if (passErr != null) {
            localError = passErr
            return
        }
        localError = null
        onEmailSignIn(email.trim(), password)
    }

    AuthScaffold(
        title = stringResource(R.string.auth_login_title),
        subtitle = stringResource(R.string.auth_login_subtitle),
        onBack = onBack
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Sm)
            ) {
                AnlaBrandLogoMark(size = 32.dp)
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 2.sp,
                    color = colorScheme.primary
                )
            }
            Text(
                text = stringResource(R.string.auth_login_heading),
                style = MaterialTheme.typography.headlineMedium,
                color = colorScheme.onBackground,
                modifier = Modifier.semantics { heading() }
            )
            Text(
                text = stringResource(R.string.auth_login_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = colorScheme.onSurfaceVariant
            )
        }

        AuthGoogleButton(
            isLoading = isLoading,
            onClick = {
                focusManager.clearFocus()
                localError = null
                onGoogleSignIn()
            }
        )

        val activeError = localError ?: errorMessage
        if (!activeError.isNullOrBlank()) {
            AuthBannerCard(
                title = "Giriş Tamamlanamadı",
                message = activeError,
                isError = true
            )
        }

        if (!infoMessage.isNullOrBlank()) {
            AuthBannerCard(
                title = "Bilgilendirme",
                message = infoMessage,
                isError = false
            )
        }

        AuthDividerRow(text = stringResource(R.string.auth_or_with_email))

        AnlaSurfaceCard(contentPadding = PaddingValues(AnlaSpacing.Lg)) {
            Column(verticalArrangement = Arrangement.spacedBy(AnlaSpacing.Md)) {
                AuthEmailField(
                    value = email,
                    onValueChange = {
                        email = it
                        localError = null
                    },
                    enabled = !isLoading,
                    imeAction = ImeAction.Next
                )

                AuthPasswordField(
                    value = password,
                    onValueChange = {
                        password = it
                        localError = null
                    },
                    label = stringResource(R.string.auth_password_label),
                    passwordVisible = passwordVisible,
                    onToggleVisibility = { passwordVisible = !passwordVisible },
                    enabled = !isLoading,
                    imeAction = ImeAction.Done,
                    onDone = { submitEmailSignIn() }
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(
                        onClick = {
                            if (!isLoading) {
                                onNavigateToForgotPassword(email.trim())
                            }
                        },
                        enabled = !isLoading,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .semantics { contentDescription = "Şifre sıfırlama ekranını aç" }
                    ) {
                        Text(
                            text = stringResource(R.string.auth_forgot_password),
                            style = MaterialTheme.typography.labelLarge,
                            color = colorScheme.primary
                        )
                    }
                }

                AnlaPrimaryButton(
                    text = stringResource(R.string.auth_sign_in_cta),
                    loadingText = stringResource(R.string.auth_signing_in),
                    isLoading = isLoading,
                    onClick = { submitEmailSignIn() },
                    pill = true
                )
            }
        }

        AnlaSecondaryButton(
            text = stringResource(R.string.auth_no_account_register),
            onClick = { if (!isLoading) onNavigateToSignUp() },
            enabled = !isLoading,
            highlighted = true,
            modifier = Modifier.semantics { contentDescription = "Yeni ANLA hesabı oluştur" }
        )

        TextButton(
            onClick = { if (!isLoading) onContinueAsGuest() },
            enabled = !isLoading,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .semantics { contentDescription = "Giriş yapmadan misafir olarak devam et" }
        ) {
            Text(
                text = stringResource(R.string.auth_continue_guest),
                style = MaterialTheme.typography.labelLarge,
                color = colorScheme.onSurfaceVariant
            )
        }

        Text(
            text = stringResource(R.string.auth_guest_quota_note),
            style = MaterialTheme.typography.bodySmall,
            color = colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
fun AuthSignUpScreen(
    isLoading: Boolean,
    errorMessage: String?,
    onSignUp: (email: String, password: String, displayName: String) -> Unit,
    onGoogleSignIn: () -> Unit,
    onOpenPrivacyPolicy: () -> Unit,
    onNavigateToSignIn: () -> Unit,
    onBack: () -> Unit,
    infoMessage: String? = null
) {
    val colorScheme = MaterialTheme.colorScheme
    val focusManager = LocalFocusManager.current
    var displayName by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var confirmPassword by rememberSaveable { mutableStateOf("") }
    var passwordVisible by rememberSaveable { mutableStateOf(false) }
    var confirmVisible by rememberSaveable { mutableStateOf(false) }
    var localError by rememberSaveable { mutableStateOf<String?>(null) }

    fun submitSignUp() {
        if (isLoading) return
        focusManager.clearFocus()
        val emailErr = AuthInputValidator.validateEmail(email)
        if (emailErr != null) {
            localError = emailErr
            return
        }
        val passErr = AuthInputValidator.validateSignUpPassword(password, confirmPassword)
        if (passErr != null) {
            localError = passErr
            return
        }
        localError = null
        onSignUp(email.trim(), password, displayName.trim())
    }

    AuthScaffold(
        title = stringResource(R.string.auth_register_title),
        subtitle = stringResource(R.string.auth_register_subtitle),
        onBack = onBack
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Sm)
        ) {
            AnlaBrandLogoMark(size = 32.dp)
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                letterSpacing = 2.sp,
                color = colorScheme.primary
            )
        }

        AuthGoogleButton(
            isLoading = isLoading,
            onClick = {
                focusManager.clearFocus()
                localError = null
                onGoogleSignIn()
            }
        )

        val activeError = localError ?: errorMessage
        if (!activeError.isNullOrBlank()) {
            AuthBannerCard(
                title = "Kayıt Tamamlanamadı",
                message = activeError,
                isError = true
            )
        }

        if (!infoMessage.isNullOrBlank()) {
            AuthBannerCard(
                title = "Bilgilendirme",
                message = infoMessage,
                isError = false
            )
        }

        AuthDividerRow(text = stringResource(R.string.auth_or_with_email))

        AnlaSurfaceCard(contentPadding = PaddingValues(AnlaSpacing.Lg)) {
            Column(verticalArrangement = Arrangement.spacedBy(AnlaSpacing.Md)) {
                OutlinedTextField(
                    value = displayName,
                    onValueChange = { displayName = it },
                    label = { Text(stringResource(R.string.auth_display_name_label)) },
                    singleLine = true,
                    enabled = !isLoading,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Text,
                        imeAction = ImeAction.Next
                    ),
                    shape = RoundedCornerShape(AnlaRadius.Sm),
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { contentDescription = "Ad soyad alanı, isteğe bağlı" },
                    colors = authTextFieldColors()
                )

                AuthEmailField(
                    value = email,
                    onValueChange = {
                        email = it
                        localError = null
                    },
                    enabled = !isLoading,
                    imeAction = ImeAction.Next
                )

                AuthPasswordField(
                    value = password,
                    onValueChange = {
                        password = it
                        localError = null
                    },
                    label = stringResource(R.string.auth_password_min_label),
                    passwordVisible = passwordVisible,
                    onToggleVisibility = { passwordVisible = !passwordVisible },
                    enabled = !isLoading,
                    imeAction = ImeAction.Next,
                    onDone = {}
                )

                AuthPasswordField(
                    value = confirmPassword,
                    onValueChange = {
                        confirmPassword = it
                        localError = null
                    },
                    label = stringResource(R.string.auth_confirm_password_label),
                    passwordVisible = confirmVisible,
                    onToggleVisibility = { confirmVisible = !confirmVisible },
                    enabled = !isLoading,
                    imeAction = ImeAction.Done,
                    onDone = { submitSignUp() }
                )

                AnlaPrimaryButton(
                    text = stringResource(R.string.auth_register_cta),
                    loadingText = stringResource(R.string.auth_registering),
                    isLoading = isLoading,
                    onClick = { submitSignUp() },
                    pill = true
                )
            }
        }

        TextButton(
            onClick = { if (!isLoading) onNavigateToSignIn() },
            enabled = !isLoading,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
        ) {
            Text(
                text = stringResource(R.string.auth_have_account_login),
                style = MaterialTheme.typography.labelLarge,
                color = colorScheme.primary
            )
        }

        TextButton(
            onClick = { if (!isLoading) onOpenPrivacyPolicy() },
            enabled = !isLoading,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .semantics { contentDescription = "Gizlilik politikasını tarayıcıda aç" }
        ) {
            Text(
                text = stringResource(R.string.auth_privacy_policy_link),
                style = MaterialTheme.typography.labelMedium,
                color = colorScheme.onSurfaceVariant
            )
        }

        Text(
            text = stringResource(R.string.auth_register_quota_note),
            style = MaterialTheme.typography.bodySmall,
            color = colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
fun AuthEmailVerificationScreen(
    user: AuthUser,
    isLoading: Boolean,
    errorMessage: String?,
    infoMessage: String?,
    onRefreshStatus: () -> Unit,
    onResendVerification: () -> Unit,
    onContinueToApp: () -> Unit,
    onBack: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val ext = AnlaThemeTokens.colors

    AuthScaffold(
        title = stringResource(R.string.auth_email_verification_title),
        subtitle = stringResource(R.string.auth_email_verification_subtitle),
        onBack = onBack
    ) {
        AnlaSurfaceCard(
            containerColor = if (user.isEmailVerified) ext.successContainer else colorScheme.primaryContainer,
            borderColor = colorScheme.primary.copy(alpha = 0.25f)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Md)
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(colorScheme.surface),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (user.isEmailVerified) Icons.Outlined.MarkEmailRead else Icons.Outlined.MarkEmailUnread,
                        contentDescription = null,
                        tint = colorScheme.primary
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (user.isEmailVerified) {
                            "E-posta Adresiniz Doğrulandı"
                        } else {
                            "Doğrulama Bağlantısı Gönderildi"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = if (user.isEmailVerified) ext.onSuccessContainer else colorScheme.onPrimaryContainer
                    )
                    Text(
                        text = user.email.orEmpty().ifBlank { stringResource(R.string.auth_email_not_provided) },
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (user.isEmailVerified) ext.onSuccessContainer else colorScheme.onPrimaryContainer
                    )
                }
            }
            Spacer(modifier = Modifier.height(AnlaSpacing.Sm))
            Text(
                text = if (user.isEmailVerified) {
                    "Hesabınızın e-posta doğrulaması tamamlandı. ANLA'yı kullanmaya devam edebilirsiniz."
                } else {
                    "Gelen kutunuza (ve gerekirse spam klasörüne) gönderilen doğrulama bağlantısına tıklayın, ardından aşağıdan durumu yenileyin."
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (user.isEmailVerified) ext.onSuccessContainer else colorScheme.onPrimaryContainer
            )
        }

        if (!errorMessage.isNullOrBlank()) {
            AuthBannerCard(
                title = "İşlem Tamamlanamadı",
                message = errorMessage,
                isError = true
            )
        }

        if (!infoMessage.isNullOrBlank()) {
            AuthBannerCard(
                title = "Durum Bilgisi",
                message = infoMessage,
                isError = false
            )
        }

        if (!user.isEmailVerified) {
            AnlaPrimaryButton(
                text = stringResource(R.string.auth_refresh_status_cta),
                loadingText = stringResource(R.string.auth_checking_status),
                isLoading = isLoading,
                onClick = onRefreshStatus,
                pill = true
            )

            AnlaSecondaryButton(
                text = stringResource(R.string.auth_resend_verification_cta),
                onClick = { if (!isLoading) onResendVerification() },
                enabled = !isLoading,
                modifier = Modifier.semantics { contentDescription = "Doğrulama e-postasını tekrar gönder" }
            )
        }

        AnlaSecondaryButton(
            text = stringResource(R.string.auth_continue_to_app),
            onClick = { if (!isLoading) onContinueToApp() },
            enabled = !isLoading,
            highlighted = true
        )
    }
}

@Composable
fun AuthForgotPasswordScreen(
    initialEmail: String,
    isLoading: Boolean,
    errorMessage: String?,
    successMessage: String?,
    onSendResetEmail: (email: String) -> Unit,
    onBackToSignIn: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val focusManager = LocalFocusManager.current
    var email by rememberSaveable(initialEmail) { mutableStateOf(initialEmail) }
    var localError by rememberSaveable { mutableStateOf<String?>(null) }

    fun submitReset() {
        if (isLoading) return
        focusManager.clearFocus()
        val emailErr = AuthInputValidator.validateEmail(email)
        if (emailErr != null) {
            localError = emailErr
            return
        }
        localError = null
        onSendResetEmail(email.trim())
    }

    AuthScaffold(
        title = stringResource(R.string.auth_forgot_password_title),
        subtitle = stringResource(R.string.auth_forgot_password_subtitle),
        onBack = onBackToSignIn
    ) {
        AnlaSurfaceCard {
            Row(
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
                        imageVector = Icons.Outlined.LockReset,
                        contentDescription = null,
                        tint = colorScheme.onPrimaryContainer
                    )
                }
                Text(
                    text = stringResource(R.string.auth_forgot_password_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(modifier = Modifier.height(AnlaSpacing.Md))

            AuthEmailField(
                value = email,
                onValueChange = {
                    email = it
                    localError = null
                },
                enabled = !isLoading,
                imeAction = ImeAction.Done,
                onDone = { submitReset() }
            )

            Spacer(modifier = Modifier.height(AnlaSpacing.Md))

            AnlaPrimaryButton(
                text = stringResource(R.string.auth_send_reset_link),
                loadingText = stringResource(R.string.auth_sending),
                isLoading = isLoading,
                onClick = { submitReset() },
                pill = true
            )
        }

        val activeError = localError ?: errorMessage
        if (!activeError.isNullOrBlank()) {
            AuthBannerCard(
                title = "Gönderilemedi",
                message = activeError,
                isError = true
            )
        }

        if (!successMessage.isNullOrBlank()) {
            AuthBannerCard(
                title = "Bilgilendirme",
                message = successMessage,
                isError = false
            )
        }

        TextButton(
            onClick = { if (!isLoading) onBackToSignIn() },
            enabled = !isLoading,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
        ) {
            Text(
                text = stringResource(R.string.auth_back_to_login),
                style = MaterialTheme.typography.labelLarge,
                color = colorScheme.primary
            )
        }
    }
}

@Composable
internal fun AuthGoogleButton(
    isLoading: Boolean,
    onClick: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val ext = AnlaThemeTokens.colors
    OutlinedButton(
        onClick = { if (!isLoading) onClick() },
        enabled = !isLoading,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 54.dp)
            .semantics { contentDescription = "Google hesabı ile devam et" },
        shape = RoundedCornerShape(AnlaRadius.Pill),
        border = BorderStroke(1.2.dp, ext.subtleBorder),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = colorScheme.surface,
            contentColor = colorScheme.onBackground,
            disabledContainerColor = colorScheme.surface.copy(alpha = 0.7f),
            disabledContentColor = colorScheme.onSurfaceVariant
        )
    ) {
        if (isLoading) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                color = colorScheme.primary,
                strokeWidth = 2.dp
            )
            Spacer(modifier = Modifier.width(12.dp))
        } else {
            Image(
                painter = painterResource(id = R.drawable.ic_google_g_logo),
                contentDescription = null,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
        }
        Text(
            text = stringResource(R.string.auth_google_continue),
            style = MaterialTheme.typography.labelLarge,
            color = if (isLoading) colorScheme.onSurfaceVariant else colorScheme.onBackground
        )
    }
}

@Composable
private fun AuthDividerRow(text: String) {
    val colorScheme = MaterialTheme.colorScheme
    val ext = AnlaThemeTokens.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        HorizontalDivider(
            modifier = Modifier.weight(1f),
            color = ext.subtleBorder
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 12.dp)
        )
        HorizontalDivider(
            modifier = Modifier.weight(1f),
            color = ext.subtleBorder
        )
    }
}

@Composable
private fun AuthScaffold(
    title: String,
    subtitle: String,
    onBack: () -> Unit,
    content: @Composable () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .imePadding(),
        containerColor = colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            AnlaTopBar(
                title = title,
                subtitle = subtitle,
                onBack = onBack
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = AnlaSpacing.Lg, vertical = AnlaSpacing.Lg),
            verticalArrangement = Arrangement.spacedBy(AnlaSpacing.Md)
        ) {
            content()
            Spacer(modifier = Modifier.height(AnlaSpacing.Lg))
        }
    }
}

@Composable
private fun AuthEmailField(
    value: String,
    onValueChange: (String) -> Unit,
    enabled: Boolean,
    imeAction: ImeAction,
    onDone: () -> Unit = {}
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(stringResource(R.string.auth_email_label)) },
        placeholder = { Text(stringResource(R.string.auth_email_placeholder)) },
        singleLine = true,
        enabled = enabled,
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Email,
            imeAction = imeAction
        ),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        shape = RoundedCornerShape(AnlaRadius.Sm),
        modifier = Modifier
            .fillMaxWidth()
            .semantics { contentDescription = "E-posta adresi giriş alanı" },
        colors = authTextFieldColors()
    )
}

@Composable
private fun AuthPasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    passwordVisible: Boolean,
    onToggleVisibility: () -> Unit,
    enabled: Boolean,
    imeAction: ImeAction,
    onDone: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val toggleLabel = if (passwordVisible) {
        stringResource(R.string.auth_hide_password)
    } else {
        stringResource(R.string.auth_show_password)
    }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        enabled = enabled,
        visualTransformation = if (passwordVisible) {
            VisualTransformation.None
        } else {
            PasswordVisualTransformation()
        },
        trailingIcon = {
            TextButton(
                onClick = onToggleVisibility,
                enabled = enabled,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .semantics {
                        contentDescription = if (passwordVisible) "Şifreyi gizle" else "Şifreyi göster"
                    }
            ) {
                Text(
                    text = toggleLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = colorScheme.primary
                )
            }
        },
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Password,
            imeAction = imeAction
        ),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        shape = RoundedCornerShape(AnlaRadius.Sm),
        modifier = Modifier
            .fillMaxWidth()
            .semantics { contentDescription = "$label giriş alanı" },
        colors = authTextFieldColors()
    )
}

@Composable
private fun AuthBannerCard(
    title: String,
    message: String,
    isError: Boolean
) {
    val colorScheme = MaterialTheme.colorScheme
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(AnlaRadius.Md),
        colors = CardDefaults.cardColors(
            containerColor = if (isError) colorScheme.errorContainer else colorScheme.primaryContainer
        )
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = if (isError) colorScheme.error else colorScheme.onPrimaryContainer
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = if (isError) colorScheme.onErrorContainer else colorScheme.onPrimaryContainer
            )
        }
    }
}

@Composable
private fun authTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = MaterialTheme.colorScheme.primary,
    unfocusedBorderColor = AnlaThemeTokens.colors.subtleBorder,
    focusedTextColor = MaterialTheme.colorScheme.onSurface,
    unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
    disabledTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
    focusedLabelColor = MaterialTheme.colorScheme.primary,
    unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
    focusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant,
    unfocusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant,
    cursorColor = MaterialTheme.colorScheme.primary,
    focusedContainerColor = MaterialTheme.colorScheme.surface,
    unfocusedContainerColor = MaterialTheme.colorScheme.surface
)
