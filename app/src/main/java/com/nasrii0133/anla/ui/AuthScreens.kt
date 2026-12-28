package com.nasrii0133.anla.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.platform.LocalFocusManager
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nasrii0133.anla.R
import com.nasrii0133.anla.auth.AuthInputValidator
import com.nasrii0133.anla.auth.AuthUser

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
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = stringResource(R.string.app_name),
                fontSize = 13.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 2.sp,
                color = colorScheme.primary
            )
            Text(
                text = stringResource(R.string.auth_login_heading),
                fontSize = 24.sp,
                fontWeight = FontWeight.ExtraBold,
                color = colorScheme.onBackground,
                modifier = Modifier.semantics { heading() }
            )
            Text(
                text = stringResource(R.string.auth_login_subtitle),
                fontSize = 14.sp,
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
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colorScheme.tertiary
                )
            }
        }

        AuthPrimaryActionButton(
            text = stringResource(R.string.auth_sign_in_cta),
            loadingText = stringResource(R.string.auth_signing_in),
            isLoading = isLoading,
            onClick = { submitEmailSignIn() }
        )

        OutlinedButton(
            onClick = {
                if (!isLoading) onNavigateToSignUp()
            },
            enabled = !isLoading,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .semantics { contentDescription = "Yeni ANLA hesabı oluştur" },
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.5.dp, colorScheme.primary),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = colorScheme.surface,
                contentColor = colorScheme.primary
            )
        ) {
            Text(
                text = stringResource(R.string.auth_no_account_register),
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = colorScheme.primary
            )
        }

        TextButton(
            onClick = {
                if (!isLoading) onContinueAsGuest()
            },
            enabled = !isLoading,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .semantics { contentDescription = "Giriş yapmadan misafir olarak devam et" }
        ) {
            Text(
                text = stringResource(R.string.auth_continue_guest),
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = colorScheme.onSurfaceVariant
            )
        }

        Text(
            text = stringResource(R.string.auth_guest_quota_note),
            fontSize = 12.sp,
            color = colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            lineHeight = 18.sp,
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
            shape = RoundedCornerShape(14.dp),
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

        AuthPrimaryActionButton(
            text = stringResource(R.string.auth_register_cta),
            loadingText = stringResource(R.string.auth_registering),
            isLoading = isLoading,
            onClick = { submitSignUp() }
        )

        TextButton(
            onClick = {
                if (!isLoading) onNavigateToSignIn()
            },
            enabled = !isLoading,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
        ) {
            Text(
                text = stringResource(R.string.auth_have_account_login),
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = colorScheme.tertiary
            )
        }

        TextButton(
            onClick = {
                if (!isLoading) onOpenPrivacyPolicy()
            },
            enabled = !isLoading,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .semantics { contentDescription = "Gizlilik politikasını tarayıcıda aç" }
        ) {
            Text(
                text = stringResource(R.string.auth_privacy_policy_link),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = colorScheme.primary
            )
        }

        Text(
            text = stringResource(R.string.auth_register_quota_note),
            fontSize = 12.sp,
            color = colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            lineHeight = 18.sp,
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

    AuthScaffold(
        title = stringResource(R.string.auth_email_verification_title),
        subtitle = stringResource(R.string.auth_email_verification_subtitle),
        onBack = onBack
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(
                containerColor = colorScheme.primaryContainer
            )
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = if (user.isEmailVerified) {
                        "E-posta Adresiniz Doğrulandı"
                    } else {
                        "Doğrulama Bağlantısı Gönderildi"
                    },
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = colorScheme.onPrimaryContainer
                )
                Text(
                    text = user.email.orEmpty().ifBlank { stringResource(R.string.auth_email_not_provided) },
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colorScheme.onPrimaryContainer
                )
                Text(
                    text = if (user.isEmailVerified) {
                        "Hesabınızın e-posta doğrulaması tamamlandı. ANLA'yı kullanmaya devam edebilirsiniz."
                    } else {
                        "Gelen kutunuza (ve gerekirse spam klasörüne) gönderilen doğrulama bağlantısına tıklayın, ardından aşağıdan durumu yenileyin. Bu bağlantı yalnızca e-posta doğrulaması içindir."
                    },
                    fontSize = 13.sp,
                    color = colorScheme.onPrimaryContainer,
                    lineHeight = 19.sp
                )
            }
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
            AuthPrimaryActionButton(
                text = stringResource(R.string.auth_refresh_status_cta),
                loadingText = stringResource(R.string.auth_checking_status),
                isLoading = isLoading,
                onClick = onRefreshStatus
            )

            OutlinedButton(
                onClick = {
                    if (!isLoading) onResendVerification()
                },
                enabled = !isLoading,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .semantics { contentDescription = "Doğrulama e-postasını tekrar gönder" },
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.5.dp, colorScheme.outline),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = colorScheme.surface,
                    contentColor = colorScheme.onBackground
                )
            ) {
                Text(
                    text = stringResource(R.string.auth_resend_verification_cta),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colorScheme.onBackground,
                    textAlign = TextAlign.Center
                )
            }
        }

        OutlinedButton(
            onClick = {
                if (!isLoading) onContinueToApp()
            },
            enabled = !isLoading,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp),
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.5.dp, colorScheme.primary),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = colorScheme.surface,
                contentColor = colorScheme.primary
            )
        ) {
            Text(
                text = stringResource(R.string.auth_continue_to_app),
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = colorScheme.primary
            )
        }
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
        Text(
            text = stringResource(R.string.auth_forgot_password_desc),
            fontSize = 14.sp,
            color = colorScheme.onSurface,
            lineHeight = 20.sp
        )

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

        AuthPrimaryActionButton(
            text = stringResource(R.string.auth_send_reset_link),
            loadingText = stringResource(R.string.auth_sending),
            isLoading = isLoading,
            onClick = { submitReset() }
        )

        TextButton(
            onClick = {
                if (!isLoading) onBackToSignIn()
            },
            enabled = !isLoading,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
        ) {
            Text(
                text = stringResource(R.string.auth_back_to_login),
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = colorScheme.tertiary
            )
        }
    }
}

@Composable
private fun AuthGoogleButton(
    isLoading: Boolean,
    onClick: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    OutlinedButton(
        onClick = { if (!isLoading) onClick() },
        enabled = !isLoading,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 54.dp)
            .semantics { contentDescription = "Google hesabı ile devam et" },
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.5.dp, colorScheme.outline),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = colorScheme.surface,
            contentColor = colorScheme.onBackground,
            disabledContainerColor = colorScheme.surface.copy(alpha = 0.7f),
            disabledContentColor = colorScheme.onSurfaceVariant
        )
    ) {
        if (isLoading) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                color = colorScheme.primary,
                strokeWidth = 2.dp
            )
            Spacer(modifier = Modifier.width(10.dp))
        }
        Text(
            text = stringResource(R.string.auth_google_continue),
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            color = if (isLoading) colorScheme.onSurfaceVariant else colorScheme.onBackground
        )
    }
}

@Composable
private fun AuthDividerRow(text: String) {
    val colorScheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        HorizontalDivider(
            modifier = Modifier.weight(1f),
            color = colorScheme.outline.copy(alpha = 0.35f)
        )
        Text(
            text = text,
            fontSize = 12.sp,
            color = colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 12.dp)
        )
        HorizontalDivider(
            modifier = Modifier.weight(1f),
            color = colorScheme.outline.copy(alpha = 0.35f)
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
        topBar = {
            Surface(
                color = colorScheme.surface,
                shadowElevation = 2.dp
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(top = 8.dp, bottom = 10.dp, start = 12.dp, end = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = onBack,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .semantics { contentDescription = "Önceki ekrana geri dön" }
                    ) {
                        Text(
                            text = "← ${stringResource(R.string.action_back)}",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.tertiary
                        )
                    }

                    Spacer(modifier = Modifier.width(6.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.semantics { heading() }
                        )
                        Text(
                            text = subtitle,
                            fontSize = 12.sp,
                            color = colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            content()
            Spacer(modifier = Modifier.height(12.dp))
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
        shape = RoundedCornerShape(14.dp),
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
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colorScheme.tertiary
                )
            }
        },
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Password,
            imeAction = imeAction
        ),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .semantics { contentDescription = "$label giriş alanı" },
        colors = authTextFieldColors()
    )
}

@Composable
private fun AuthPrimaryActionButton(
    text: String,
    loadingText: String,
    isLoading: Boolean,
    onClick: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    Button(
        onClick = { if (!isLoading) onClick() },
        enabled = !isLoading,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 54.dp),
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = colorScheme.primary,
            contentColor = colorScheme.onPrimary,
            disabledContainerColor = colorScheme.primary.copy(alpha = 0.65f),
            disabledContentColor = colorScheme.onPrimary
        )
    ) {
        if (isLoading) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                color = colorScheme.onPrimary,
                strokeWidth = 2.dp
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = loadingText,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = colorScheme.onPrimary
            )
        } else {
            Text(
                text = text,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = colorScheme.onPrimary
            )
        }
    }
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
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isError) colorScheme.errorContainer else colorScheme.primaryContainer
        )
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = title,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = if (isError) colorScheme.error else colorScheme.onPrimaryContainer
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = message,
                fontSize = 13.sp,
                color = if (isError) colorScheme.onErrorContainer else colorScheme.onPrimaryContainer,
                lineHeight = 19.sp
            )
        }
    }
}

@Composable
private fun authTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = MaterialTheme.colorScheme.primary,
    unfocusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.75f),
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
