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
import com.nasrii0133.anla.auth.AuthInputValidator
import com.nasrii0133.anla.auth.AuthUser
import com.nasrii0133.anla.quota.DocumentQuotaState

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
        title = "Giriş Yap",
        subtitle = "ANLA hesabınla devam et veya misafir kal",
        onBack = onBack
    ) {
        OutlinedButton(
            onClick = {
                if (!isLoading) {
                    focusManager.clearFocus()
                    localError = null
                    onGoogleSignIn()
                }
            },
            enabled = !isLoading,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 54.dp)
                .semantics { contentDescription = "Google hesabı ile devam et" },
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.5.dp, colorScheme.outline),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = colorScheme.surface,
                contentColor = colorScheme.onBackground
            )
        ) {
            Text(
                text = "Google ile devam et",
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = colorScheme.onBackground
            )
        }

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
                text = "veya e-posta ile",
                fontSize = 12.sp,
                color = colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp)
            )
            HorizontalDivider(
                modifier = Modifier.weight(1f),
                color = colorScheme.outline.copy(alpha = 0.35f)
            )
        }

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
            label = "Şifre",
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
                    text = "Şifremi unuttum",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colorScheme.tertiary
                )
            }
        }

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

        AuthPrimaryActionButton(
            text = "E-posta ile giriş yap",
            loadingText = "Giriş yapılıyor...",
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
                text = "Hesap oluştur",
                fontSize = 15.sp,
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
                text = "Misafir olarak devam et",
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = colorScheme.onSurfaceVariant
            )
        }

        Text(
            text = "Hesap oluşturmadan da 5 ücretsiz belge işleme hakkınızı kullanmaya devam edebilirsiniz.",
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
    onNavigateToSignIn: () -> Unit,
    onBack: () -> Unit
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
        title = "Hesap Oluştur",
        subtitle = "E-posta ve şifre ile yeni ANLA hesabı aç",
        onBack = onBack
    ) {
        OutlinedTextField(
            value = displayName,
            onValueChange = { displayName = it },
            label = { Text("Ad Soyad (İsteğe bağlı)") },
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
            label = "Şifre (En az 6 karakter)",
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
            label = "Şifre Tekrar",
            passwordVisible = confirmVisible,
            onToggleVisibility = { confirmVisible = !confirmVisible },
            enabled = !isLoading,
            imeAction = ImeAction.Done,
            onDone = { submitSignUp() }
        )

        val activeError = localError ?: errorMessage
        if (!activeError.isNullOrBlank()) {
            AuthBannerCard(
                title = "Kayıt Tamamlanamadı",
                message = activeError,
                isError = true
            )
        }

        AuthPrimaryActionButton(
            text = "Kayıt Ol",
            loadingText = "Hesap oluşturuluyor...",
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
                text = "Zaten hesabın var mı? Giriş yap",
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = colorScheme.tertiary
            )
        }

        Text(
            text = "Kayıt sonrası e-posta adresinizi doğrulamanız için standart bir doğrulama bağlantısı gönderilir. Mevcut ücretsiz belge kotanız sıfırlanmaz.",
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
        title = "E-posta Doğrulama",
        subtitle = "Hesap güvenliği için e-postanı doğrula",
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
                    text = user.email.orEmpty().ifBlank { "E-posta bilgisi bulunamadı" },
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
                text = "Doğrulama Durumunu Yenile",
                loadingText = "Kontrol ediliyor...",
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
                    text = "Doğrulama E-postasını Tekrar Gönder",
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
                text = "Uygulamaya Devam Et",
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
        title = "Şifremi Unuttum",
        subtitle = "Kayıtlı e-postana şifre sıfırlama bağlantısı gönder",
        onBack = onBackToSignIn
    ) {
        Text(
            text = "ANLA hesabınıza kayıtlı e-posta adresini girin. Şifrenizi yenilemeniz için sıfırlama bağlantısı gönderilecektir.",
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
                title = "Bağlantı Gönderildi",
                message = successMessage,
                isError = false
            )
        }

        AuthPrimaryActionButton(
            text = "Şifre Sıfırlama Bağlantısı Gönder",
            loadingText = "Gönderiliyor...",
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
                text = "Giriş ekranına dön",
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = colorScheme.tertiary
            )
        }
    }
}

@Composable
fun AccountProfileScreen(
    user: AuthUser,
    quotaState: DocumentQuotaState,
    isLoading: Boolean,
    errorMessage: String?,
    infoMessage: String?,
    onOpenEmailVerification: () -> Unit,
    onRefreshVerification: () -> Unit,
    onOpenPremium: () -> Unit,
    onSignOut: () -> Unit,
    onBack: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val remainingCount = quotaState.remainingDocuments.coerceAtMost(quotaState.maxFreeDocuments)

    AuthScaffold(
        title = "Hesabım",
        subtitle = "Hesap bilgileri ve ücretsiz belge kotası",
        onBack = onBack
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = colorScheme.surface),
            border = BorderStroke(1.dp, colorScheme.outline.copy(alpha = 0.4f))
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Kullanıcı Bilgileri",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = colorScheme.onBackground,
                    modifier = Modifier.semantics { heading() }
                )

                if (!user.displayName.isNullOrBlank()) {
                    ProfileDetailRow(
                        label = "Kullanıcı Adı",
                        value = user.displayName
                    )
                }

                ProfileDetailRow(
                    label = "E-posta",
                    value = user.email.orEmpty().ifBlank { "Belirtilmedi" }
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "E-posta Doğrulama",
                        fontSize = 13.sp,
                        color = colorScheme.onSurfaceVariant
                    )
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (user.isEmailVerified) {
                            colorScheme.primaryContainer
                        } else {
                            colorScheme.errorContainer
                        }
                    ) {
                        Text(
                            text = if (user.isEmailVerified) "Doğrulandı" else "Doğrulanmadı",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (user.isEmailVerified) {
                                colorScheme.onPrimaryContainer
                            } else {
                                colorScheme.error
                            },
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }

                if (!user.isEmailVerified) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { if (!isLoading) onOpenEmailVerification() },
                            enabled = !isLoading,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 44.dp),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, colorScheme.primary),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = "E-postayı Doğrula",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = colorScheme.primary,
                                textAlign = TextAlign.Center
                            )
                        }

                        OutlinedButton(
                            onClick = { if (!isLoading) onRefreshVerification() },
                            enabled = !isLoading,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 44.dp),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, colorScheme.outline),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = "Durumu Yenile",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colorScheme.onBackground,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = colorScheme.primaryContainer)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Üyelik ve Kullanım Hakkı",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = colorScheme.onPrimaryContainer,
                    modifier = Modifier.semantics { heading() }
                )

                ProfileDetailRow(
                    label = "Mevcut Üyelik",
                    value = "Ücretsiz",
                    labelColor = colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                    valueColor = colorScheme.onPrimaryContainer
                )

                ProfileDetailRow(
                    label = "Kalan Ücretsiz Belge Hakkı",
                    value = "$remainingCount / ${quotaState.maxFreeDocuments} belge",
                    labelColor = colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                    valueColor = colorScheme.onPrimaryContainer
                )

                Text(
                    text = "Belge kotanız cihaz üzerinde güvenle korunur; giriş veya çıkış yapmanız kalan hakkınızı sıfırlamaz.",
                    fontSize = 12.sp,
                    color = colorScheme.onPrimaryContainer.copy(alpha = 0.9f),
                    lineHeight = 18.sp
                )

                TextButton(
                    onClick = { if (!isLoading) onOpenPremium() },
                    enabled = !isLoading,
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                    modifier = Modifier.heightIn(min = 44.dp)
                ) {
                    Text(
                        text = "Planlar ve ANLA Premium'u İncele",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = colorScheme.tertiary
                    )
                }
            }
        }

        if (!errorMessage.isNullOrBlank()) {
            AuthBannerCard(
                title = "Hata",
                message = errorMessage,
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

        OutlinedButton(
            onClick = { if (!isLoading) onSignOut() },
            enabled = !isLoading,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .semantics { contentDescription = "ANLA hesabından çıkış yap" },
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.5.dp, colorScheme.error),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = colorScheme.surface,
                contentColor = colorScheme.error
            )
        ) {
            if (isLoading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    color = colorScheme.error,
                    strokeWidth = 2.dp
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Çıkış yapılıyor...",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = colorScheme.error
                )
            } else {
                Text(
                    text = "Çıkış Yap",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = colorScheme.error
                )
            }
        }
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
                        .padding(top = 36.dp, bottom = 10.dp, start = 12.dp, end = 16.dp),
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
                            text = "← Geri",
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
        label = { Text("E-posta adresi") },
        placeholder = { Text("ornek@eposta.com") },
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
                    text = if (passwordVisible) "Gizle" else "Göster",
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
private fun ProfileDetailRow(
    label: String,
    value: String,
    labelColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurfaceVariant,
    valueColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onBackground
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            fontSize = 12.sp,
            color = labelColor
        )
        Text(
            text = value,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = valueColor
        )
    }
}

@Composable
private fun authTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = MaterialTheme.colorScheme.primary,
    unfocusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.65f),
    focusedTextColor = MaterialTheme.colorScheme.onSurface,
    unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
    focusedLabelColor = MaterialTheme.colorScheme.primary,
    unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant
)
