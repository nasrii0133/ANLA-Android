
package com.nasrii0133.anla

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.nasrii0133.anla.analysis.AnalysisOutcome
import com.nasrii0133.anla.analysis.DocumentAnalysisResult
import com.nasrii0133.anla.analysis.GeminiDocumentAnalyzer
import com.nasrii0133.anla.analysis.OfflineRuleBasedAnalyzer
import com.nasrii0133.anla.auth.AuthActionResult
import com.nasrii0133.anla.auth.AuthState
import com.nasrii0133.anla.auth.AuthUser
import com.nasrii0133.anla.auth.AuthUserActionResult
import com.nasrii0133.anla.auth.FirebaseAuthRepository
import com.nasrii0133.anla.auth.GoogleSignInCredentialResult
import com.nasrii0133.anla.auth.GoogleSignInHelper
import com.nasrii0133.anla.compare.CompareDocumentSlot
import com.nasrii0133.anla.compare.DocumentComparisonOutcome
import com.nasrii0133.anla.compare.DocumentComparisonResult
import com.nasrii0133.anla.compare.DocumentComparisonService
import com.nasrii0133.anla.export.ClipboardHelper
import com.nasrii0133.anla.export.DocumentPdfExporter
import com.nasrii0133.anla.export.PdfExportResult
import com.nasrii0133.anla.media.ImageFileValidator
import com.nasrii0133.anla.media.ImageValidationResult
import com.nasrii0133.anla.quota.DocumentFingerprint
import com.nasrii0133.anla.quota.DocumentQuotaManager
import com.nasrii0133.anla.quota.DocumentQuotaState
import com.nasrii0133.anla.quota.QuotaCheckResult
import com.nasrii0133.anla.quota.QuotaCommitResult
import com.nasrii0133.anla.rag.DocumentChatMessage
import com.nasrii0133.anla.rag.DocumentChunker
import com.nasrii0133.anla.rag.DocumentQaService
import com.nasrii0133.anla.rag.RagAnswerOutcome
import com.nasrii0133.anla.tts.TtsPlaybackState
import com.nasrii0133.anla.tts.TtsUiState
import com.nasrii0133.anla.tts.TurkishTtsController
import com.nasrii0133.anla.ui.AccountProfileScreen
import com.nasrii0133.anla.ui.AuthEmailVerificationScreen
import com.nasrii0133.anla.ui.AuthForgotPasswordScreen
import com.nasrii0133.anla.ui.AuthSignInScreen
import com.nasrii0133.anla.ui.AuthSignUpScreen
import com.nasrii0133.anla.ui.DocumentChatScreen
import com.nasrii0133.anla.ui.DocumentCompareScreen
import com.nasrii0133.anla.ui.PremiumPlanScreen
import com.nasrii0133.anla.ui.theme.ANLATheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(
                lightScrim = AndroidColor.TRANSPARENT,
                darkScrim = AndroidColor.TRANSPARENT
            ),
            navigationBarStyle = SystemBarStyle.auto(
                lightScrim = AndroidColor.argb(0xE6, 0xF5, 0xF8, 0xFA),
                darkScrim = AndroidColor.argb(0xCC, 0x0E, 0x17, 0x26)
            )
        )
        setContent {
            ANLATheme {
                ANLAHomeScreen()
            }
        }
    }
}

private enum class AnlaScreen {
    HOME,
    DOCUMENT_CHAT,
    DOCUMENT_COMPARE,
    PREMIUM,
    AUTH_SIGN_IN,
    AUTH_SIGN_UP,
    AUTH_EMAIL_VERIFICATION,
    AUTH_FORGOT_PASSWORD,
    ACCOUNT_PROFILE
}

private enum class CaptureTarget {
    HOME,
    COMPARE_DOC_1,
    COMPARE_DOC_2
}

private data class PendingPdfExport(
    val title: String,
    val content: String
)

@Composable
fun ANLAHomeScreen() {
    val context = LocalContext.current
    val offlineAnalyzer = remember { OfflineRuleBasedAnalyzer() }
    val geminiAnalyzer = remember { GeminiDocumentAnalyzer() }
    val documentQaService = remember { DocumentQaService() }
    val comparisonService = remember { DocumentComparisonService() }
    val quotaManager = remember(context) { DocumentQuotaManager.create(context) }
    val quotaState by quotaManager.quotaStateFlow.collectAsState(initial = DocumentQuotaState())
    val authRepository = remember { FirebaseAuthRepository.create() }
    val authState by authRepository.authState.collectAsState(initial = AuthState.SignedOut)
    val observedAuthUser = (authState as? AuthState.Authenticated)?.user
    var refreshedAuthUser by remember { mutableStateOf<AuthUser?>(null) }
    LaunchedEffect(observedAuthUser?.uid) {
        if (observedAuthUser == null || refreshedAuthUser?.uid != observedAuthUser.uid) {
            refreshedAuthUser = null
        }
    }
    val currentAuthUser = when {
        observedAuthUser == null -> null
        refreshedAuthUser?.uid == observedAuthUser.uid -> refreshedAuthUser
        else -> observedAuthUser
    }
    val ttsController = remember(context) { TurkishTtsController(context) }
    val ttsState by ttsController.uiState.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    DisposableEffect(lifecycleOwner, ttsController) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                ttsController.pause()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            ttsController.release()
        }
    }

    var currentScreen by remember { mutableStateOf(AnlaScreen.HOME) }
    var previousScreenBeforePremium by remember { mutableStateOf(AnlaScreen.HOME) }
    var previousScreenBeforeAuth by remember { mutableStateOf(AnlaScreen.HOME) }
    var authLoading by remember { mutableStateOf(false) }
    var authError by remember { mutableStateOf<String?>(null) }
    var authInfo by remember { mutableStateOf<String?>(null) }
    var forgotPasswordPrefillEmail by rememberSaveable { mutableStateOf("") }
    var activeCaptureTargetName by rememberSaveable { mutableStateOf(CaptureTarget.HOME.name) }
    var recognizedText by remember { mutableStateOf("") }
    var documentDisplayName by remember { mutableStateOf("Yüklenen Belge") }
    var summaryText by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var cameraNotice by remember { mutableStateOf<String?>(null) }
    var quotaNotice by remember { mutableStateOf<String?>(null) }
    var aiResult by remember { mutableStateOf<DocumentAnalysisResult?>(null) }
    var isAnalyzingAi by remember { mutableStateOf(false) }
    var aiError by remember { mutableStateOf<String?>(null) }
    var aiJob by remember { mutableStateOf<Job?>(null) }
    var activeAiRequestId by remember { mutableLongStateOf(0L) }
    var activeOcrRequestId by remember { mutableLongStateOf(0L) }
    var pendingCameraFilePath by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingCameraUriString by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingPdfExport by remember { mutableStateOf<PendingPdfExport?>(null) }
    var isExportingPdf by remember { mutableStateOf(false) }

    var chatMessages by remember { mutableStateOf<List<DocumentChatMessage>>(emptyList()) }
    var isAnsweringQuestion by remember { mutableStateOf(false) }
    var chatJob by remember { mutableStateOf<Job?>(null) }
    var activeChatSessionId by remember { mutableLongStateOf(0L) }
    var nextChatMessageId by remember { mutableLongStateOf(1L) }

    var compareDoc1 by remember { mutableStateOf(CompareDocumentSlot()) }
    var compareDoc2 by remember { mutableStateOf(CompareDocumentSlot()) }
    var activeCompareDoc1OcrId by remember { mutableLongStateOf(0L) }
    var activeCompareDoc2OcrId by remember { mutableLongStateOf(0L) }
    var comparisonResult by remember { mutableStateOf<DocumentComparisonResult?>(null) }
    var comparisonError by remember { mutableStateOf<String?>(null) }
    var isComparing by remember { mutableStateOf(false) }
    var compareJob by remember { mutableStateOf<Job?>(null) }
    var activeCompareRequestId by remember { mutableLongStateOf(0L) }

    fun showFeedback(message: String) {
        coroutineScope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(
                message = message,
                duration = SnackbarDuration.Short
            )
        }
    }

    val pdfCreateLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        val exportRequest = pendingPdfExport
        pendingPdfExport = null

        if (uri == null) {
            showFeedback("PDF kaydetme iptal edildi.")
            return@rememberLauncherForActivityResult
        }

        if (exportRequest == null || exportRequest.content.isBlank()) {
            showFeedback("Kaydedilecek metin bulunamadı.")
            return@rememberLauncherForActivityResult
        }

        isExportingPdf = true
        coroutineScope.launch {
            try {
                when (
                    val result = DocumentPdfExporter.exportToUri(
                        context = context,
                        uri = uri,
                        title = exportRequest.title,
                        content = exportRequest.content
                    )
                ) {
                    is PdfExportResult.Success -> {
                        val pageLabel = if (result.pageCount == 1) "1 sayfa" else "${result.pageCount} sayfa"
                        showFeedback("PDF başarıyla kaydedildi ($pageLabel).")
                    }

                    is PdfExportResult.Error -> {
                        showFeedback(result.message)
                    }
                }
            } finally {
                isExportingPdf = false
            }
        }
    }

    fun startPdfExport(
        filePrefix: String,
        documentTitle: String,
        content: String
    ) {
        if (isExportingPdf) return
        if (content.isBlank()) {
            showFeedback("Kaydedilecek metin bulunamadı.")
            return
        }

        pendingPdfExport = PendingPdfExport(
            title = documentTitle,
            content = content
        )
        try {
            val suggestedName = DocumentPdfExporter.buildSuggestedFileName(filePrefix)
            pdfCreateLauncher.launch(suggestedName)
        } catch (_: ActivityNotFoundException) {
            pendingPdfExport = null
            showFeedback("Cihazda PDF kaydetme ekranı açılamadı.")
        } catch (_: Exception) {
            pendingPdfExport = null
            showFeedback("PDF kaydetme işlemi başlatılamadı.")
        }
    }

    fun openPremiumScreen() {
        ttsController.stop()
        if (currentScreen != AnlaScreen.PREMIUM) {
            previousScreenBeforePremium = currentScreen
        }
        currentScreen = AnlaScreen.PREMIUM
    }

    fun isAuthScreen(screen: AnlaScreen): Boolean {
        return screen == AnlaScreen.AUTH_SIGN_IN ||
            screen == AnlaScreen.AUTH_SIGN_UP ||
            screen == AnlaScreen.AUTH_EMAIL_VERIFICATION ||
            screen == AnlaScreen.AUTH_FORGOT_PASSWORD ||
            screen == AnlaScreen.ACCOUNT_PROFILE
    }

    fun openAccountEntry() {
        ttsController.stop()
        if (!isAuthScreen(currentScreen)) {
            previousScreenBeforeAuth = currentScreen
        }
        authError = null
        authInfo = null
        currentScreen = if (currentAuthUser != null) {
            AnlaScreen.ACCOUNT_PROFILE
        } else {
            AnlaScreen.AUTH_SIGN_IN
        }
    }

    fun closeAuthAndReturn() {
        authError = null
        authInfo = null
        currentScreen = if (isAuthScreen(previousScreenBeforeAuth)) {
            AnlaScreen.HOME
        } else {
            previousScreenBeforeAuth
        }
    }

    fun handleGoogleSignIn() {
        if (authLoading) return
        authLoading = true
        authError = null
        authInfo = null
        coroutineScope.launch {
            try {
                when (val credResult = GoogleSignInHelper.requestGoogleIdToken(context)) {
                    is GoogleSignInCredentialResult.Success -> {
                        when (val authResult = authRepository.signInWithGoogleIdToken(credResult.idToken)) {
                            is AuthUserActionResult.Success -> {
                                refreshedAuthUser = authResult.user
                                closeAuthAndReturn()
                                showFeedback("Google hesabıyla giriş yapıldı.")
                            }

                            is AuthUserActionResult.Failure -> {
                                authError = authResult.message
                            }
                        }
                    }

                    GoogleSignInCredentialResult.Cancelled -> {
                        // Kullanıcı Google seçim ekranını iptal etti; hata göstermeden kal.
                    }

                    is GoogleSignInCredentialResult.Failure -> {
                        authError = credResult.message
                    }
                }
            } finally {
                authLoading = false
            }
        }
    }

    fun handleEmailSignIn(email: String, password: String) {
        if (authLoading) return
        authLoading = true
        authError = null
        authInfo = null
        coroutineScope.launch {
            try {
                when (val result = authRepository.signInWithEmail(email, password)) {
                    is AuthUserActionResult.Success -> {
                        refreshedAuthUser = result.user
                        closeAuthAndReturn()
                        showFeedback("Giriş yapıldı.")
                    }

                    is AuthUserActionResult.Failure -> {
                        authError = result.message
                    }
                }
            } finally {
                authLoading = false
            }
        }
    }

    fun handleEmailSignUp(email: String, password: String, displayName: String) {
        if (authLoading) return
        authLoading = true
        authError = null
        authInfo = null
        coroutineScope.launch {
            try {
                when (val result = authRepository.signUpWithEmail(email, password, displayName)) {
                    is AuthUserActionResult.Success -> {
                        refreshedAuthUser = result.user
                        authError = null
                        authInfo = if (result.verificationEmailSent) {
                            "Doğrulama e-postası gönderildi. Gelen kutunuzu ve spam klasörünüzü kontrol edin."
                        } else {
                            "Hesabınız oluşturuldu ancak doğrulama e-postası gönderilemedi. Aşağıdaki butondan tekrar gönderebilirsiniz."
                        }
                        currentScreen = AnlaScreen.AUTH_EMAIL_VERIFICATION
                    }

                    is AuthUserActionResult.Failure -> {
                        authError = result.message
                    }
                }
            } finally {
                authLoading = false
            }
        }
    }

    fun handleRefreshEmailVerification() {
        if (authLoading) return
        authLoading = true
        authError = null
        authInfo = null
        coroutineScope.launch {
            try {
                when (val result = authRepository.reloadCurrentUser()) {
                    is AuthUserActionResult.Success -> {
                        refreshedAuthUser = result.user
                        authInfo = if (result.user.isEmailVerified) {
                            "E-posta adresiniz başarıyla doğrulandı."
                        } else {
                            "E-posta henüz doğrulanmamış görünüyor. Bağlantıya tıkladıktan sonra tekrar yenileyin."
                        }
                    }

                    is AuthUserActionResult.Failure -> {
                        authError = result.message
                    }
                }
            } finally {
                authLoading = false
            }
        }
    }

    fun handleResendEmailVerification() {
        if (authLoading) return
        authLoading = true
        authError = null
        authInfo = null
        coroutineScope.launch {
            try {
                when (val result = authRepository.sendEmailVerification()) {
                    AuthActionResult.Success -> {
                        authInfo = "Doğrulama e-postası tekrar gönderildi. Gelen kutunuzu ve spam klasörünüzü kontrol edin."
                    }

                    is AuthActionResult.Failure -> {
                        authError = result.message
                    }
                }
            } finally {
                authLoading = false
            }
        }
    }

    fun handlePasswordReset(email: String) {
        if (authLoading) return
        authLoading = true
        authError = null
        authInfo = null
        coroutineScope.launch {
            try {
                when (val result = authRepository.sendPasswordResetEmail(email)) {
                    AuthActionResult.Success -> {
                        authInfo = "Bu e-posta adresi sistemde kayıtlıysa şifre sıfırlama bağlantısı gönderilmiştir. Gelen kutunuzu ve spam klasörünüzü kontrol edin."
                    }

                    is AuthActionResult.Failure -> {
                        authError = result.message
                    }
                }
            } finally {
                authLoading = false
            }
        }
    }

    fun handleSignOut() {
        if (authLoading) return
        authLoading = true
        authError = null
        authInfo = null
        coroutineScope.launch {
            try {
                when (val result = authRepository.signOut()) {
                    AuthActionResult.Success -> {
                        GoogleSignInHelper.clearCredentialStateSafely(context)
                        refreshedAuthUser = null
                        currentScreen = AnlaScreen.HOME
                        showFeedback("Oturum kapatıldı. Misafir olarak devam edebilirsiniz.")
                    }

                    is AuthActionResult.Failure -> {
                        authError = result.message
                    }
                }
            } finally {
                authLoading = false
            }
        }
    }

    fun processDocumentUri(
        uri: Uri,
        sourceLabel: String? = null,
        onFinished: (() -> Unit)? = null
    ) {
        val ocrRequestId = activeOcrRequestId + 1
        activeOcrRequestId = ocrRequestId

        coroutineScope.launch {
            when (val validation = ImageFileValidator.validateImageUri(context, uri)) {
                is ImageValidationResult.Invalid -> {
                    if (activeOcrRequestId == ocrRequestId) {
                        status = validation.message
                    }
                    onFinished?.invoke()
                    return@launch
                }

                is ImageValidationResult.Valid -> Unit
            }

            if (activeOcrRequestId != ocrRequestId) {
                onFinished?.invoke()
                return@launch
            }

            val documentHash = DocumentFingerprint.sha256FromUri(context, uri)
            if (activeOcrRequestId != ocrRequestId) {
                onFinished?.invoke()
                return@launch
            }

            if (documentHash == null) {
                status = "Görsel açılamadı veya dosya içeriği boş."
                onFinished?.invoke()
                return@launch
            }

            when (val quotaCheck = quotaManager.checkBeforeProcessing(documentHash)) {
                is QuotaCheckResult.LimitReached -> {
                    quotaNotice = "Ücretsiz plandaki ${quotaCheck.maxDocuments} farklı belge işleme hakkınız doldu. " +
                        "Daha önce işlediğiniz belgeleri galeriden tekrar açabilir veya planlanan Premium seçeneklerini inceleyebilirsiniz."
                    onFinished?.invoke()
                    return@launch
                }

                is QuotaCheckResult.InvalidDocument -> {
                    status = quotaCheck.reason
                    onFinished?.invoke()
                    return@launch
                }

                is QuotaCheckResult.Allowed -> {
                    quotaNotice = null
                }
            }

            if (activeOcrRequestId != ocrRequestId) {
                onFinished?.invoke()
                return@launch
            }

            activeAiRequestId += 1
            aiJob?.cancel()
            aiJob = null
            activeChatSessionId += 1
            chatJob?.cancel()
            chatJob = null
            chatMessages = emptyList()
            isAnsweringQuestion = false
            currentScreen = AnlaScreen.HOME
            ttsController.stop()
            isAnalyzingAi = false
            aiResult = null
            aiError = null
            cameraNotice = null
            documentDisplayName = sourceLabel ?: resolveDocumentDisplayName(context, uri)
            status = "Belge inceleniyor..."
            recognizedText = ""
            summaryText = ""

            try {
                val image = InputImage.fromFilePath(context, uri)
                val recognizer = TextRecognition.getClient(
                    TextRecognizerOptions.DEFAULT_OPTIONS
                )

                recognizer.process(image)
                    .addOnSuccessListener { visionText ->
                        val extractedText = visionText.text
                        recognizer.close()
                        onFinished?.invoke()

                        if (activeOcrRequestId != ocrRequestId) {
                            quotaManager.skipOnFailureOrCancel("Daha yeni bir belge seçildiği için kota düşülmedi.")
                            return@addOnSuccessListener
                        }

                        if (extractedText.isBlank()) {
                            quotaManager.skipOnFailureOrCancel("Boş OCR çıktısı için kota düşülmedi.")
                            recognizedText = ""
                            status = "Görselde okunabilir bir yazı bulunamadı."
                            return@addOnSuccessListener
                        }

                        coroutineScope.launch {
                            val commitResult = quotaManager.commitSuccessfulProcessing(documentHash)
                            if (activeOcrRequestId != ocrRequestId) return@launch

                            when (commitResult) {
                                is QuotaCommitResult.Consumed -> {
                                    recognizedText = extractedText
                                    status = "Belgedeki yazılar başarıyla çıkarıldı. " +
                                        "(Kalan ücretsiz hak: ${commitResult.remainingDocuments}/${quotaState.maxFreeDocuments})"
                                }

                                is QuotaCommitResult.AlreadyCounted -> {
                                    recognizedText = extractedText
                                    status = "Belgedeki yazılar başarıyla çıkarıldı. " +
                                        "(Daha önce işlenen belge — ek hak düşülmedi.)"
                                }

                                is QuotaCommitResult.LimitReached -> {
                                    recognizedText = ""
                                    status = ""
                                    quotaNotice = "Ücretsiz plandaki ${commitResult.maxDocuments} farklı belge işleme hakkınız doldu. " +
                                        "Daha önce işlediğiniz belgeleri galeriden tekrar açabilir veya planlanan Premium seçeneklerini inceleyebilirsiniz."
                                }

                                is QuotaCommitResult.NotConsumed -> {
                                    recognizedText = extractedText
                                    status = "Belgedeki yazılar başarıyla çıkarıldı."
                                }
                            }
                        }
                    }
                    .addOnFailureListener {
                        quotaManager.skipOnFailureOrCancel("OCR başarısız olduğu için kota düşülmedi.")
                        if (activeOcrRequestId == ocrRequestId) {
                            status = "Belge okunurken bir hata oluştu."
                        }
                        recognizer.close()
                        onFinished?.invoke()
                    }
                    .addOnCanceledListener {
                        quotaManager.skipOnFailureOrCancel("OCR iptal edildiği için kota düşülmedi.")
                        recognizer.close()
                        onFinished?.invoke()
                    }
            } catch (e: Exception) {
                quotaManager.skipOnFailureOrCancel("Görsel açılamadığı için kota düşülmedi.")
                if (activeOcrRequestId == ocrRequestId) {
                    status = "Görsel açılamadı: ${e.localizedMessage}"
                }
                onFinished?.invoke()
            }
        }
    }

    fun clearComparisonOutput() {
        activeCompareRequestId += 1
        compareJob?.cancel()
        compareJob = null
        isComparing = false
        comparisonResult = null
        comparisonError = null
    }

    fun processCompareDocumentUri(
        slotIndex: Int,
        uri: Uri,
        sourceLabel: String? = null,
        onFinished: (() -> Unit)? = null
    ) {
        val requestId = if (slotIndex == 1) {
            val nextId = activeCompareDoc1OcrId + 1
            activeCompareDoc1OcrId = nextId
            nextId
        } else {
            val nextId = activeCompareDoc2OcrId + 1
            activeCompareDoc2OcrId = nextId
            nextId
        }

        fun isCurrentRequest(): Boolean =
            (slotIndex == 1 && activeCompareDoc1OcrId == requestId) ||
                (slotIndex == 2 && activeCompareDoc2OcrId == requestId)

        fun updateSlotIfCurrent(updated: CompareDocumentSlot) {
            if (slotIndex == 1 && activeCompareDoc1OcrId == requestId) {
                compareDoc1 = updated
            } else if (slotIndex == 2 && activeCompareDoc2OcrId == requestId) {
                compareDoc2 = updated
            }
        }

        coroutineScope.launch {
            when (val validation = ImageFileValidator.validateImageUri(context, uri)) {
                is ImageValidationResult.Invalid -> {
                    updateSlotIfCurrent(
                        CompareDocumentSlot(
                            name = sourceLabel ?: resolveDocumentDisplayName(context, uri),
                            text = "",
                            status = validation.message,
                            isProcessingOcr = false
                        )
                    )
                    onFinished?.invoke()
                    return@launch
                }

                is ImageValidationResult.Valid -> Unit
            }

            if (!isCurrentRequest()) {
                onFinished?.invoke()
                return@launch
            }

            val documentHash = DocumentFingerprint.sha256FromUri(context, uri)
            if (!isCurrentRequest()) {
                onFinished?.invoke()
                return@launch
            }

            if (documentHash == null) {
                updateSlotIfCurrent(
                    CompareDocumentSlot(
                        name = sourceLabel ?: resolveDocumentDisplayName(context, uri),
                        text = "",
                        status = "Görsel açılamadı veya dosya boş.",
                        isProcessingOcr = false
                    )
                )
                onFinished?.invoke()
                return@launch
            }

            when (val quotaCheck = quotaManager.checkBeforeProcessing(documentHash)) {
                is QuotaCheckResult.LimitReached -> {
                    quotaNotice = "Ücretsiz plandaki ${quotaCheck.maxDocuments} farklı belge işleme hakkınız doldu. " +
                        "Daha önce işlediğiniz belgeleri galeriden tekrar açabilir veya planlanan Premium seçeneklerini inceleyebilirsiniz."
                    onFinished?.invoke()
                    return@launch
                }

                is QuotaCheckResult.InvalidDocument -> {
                    updateSlotIfCurrent(
                        CompareDocumentSlot(
                            name = sourceLabel ?: resolveDocumentDisplayName(context, uri),
                            text = "",
                            status = quotaCheck.reason,
                            isProcessingOcr = false
                        )
                    )
                    onFinished?.invoke()
                    return@launch
                }

                is QuotaCheckResult.Allowed -> {
                    quotaNotice = null
                }
            }

            if (!isCurrentRequest()) {
                onFinished?.invoke()
                return@launch
            }

            clearComparisonOutput()
            cameraNotice = null
            val displayName = sourceLabel ?: resolveDocumentDisplayName(context, uri)
            updateSlotIfCurrent(
                CompareDocumentSlot(
                    name = displayName,
                    text = "",
                    status = "Belge inceleniyor...",
                    isProcessingOcr = true
                )
            )

            try {
                val image = InputImage.fromFilePath(context, uri)
                val recognizer = TextRecognition.getClient(
                    TextRecognizerOptions.DEFAULT_OPTIONS
                )

                recognizer.process(image)
                    .addOnSuccessListener { visionText ->
                        val extracted = visionText.text
                        recognizer.close()
                        onFinished?.invoke()

                        if (!isCurrentRequest()) {
                            quotaManager.skipOnFailureOrCancel("Daha yeni belge seçildiği için kota düşülmedi.")
                            return@addOnSuccessListener
                        }

                        if (extracted.isBlank()) {
                            quotaManager.skipOnFailureOrCancel("Boş OCR çıktısı için kota düşülmedi.")
                            updateSlotIfCurrent(
                                CompareDocumentSlot(
                                    name = displayName,
                                    text = "",
                                    status = "Görselde okunabilir bir yazı bulunamadı.",
                                    isProcessingOcr = false
                                )
                            )
                            return@addOnSuccessListener
                        }

                        coroutineScope.launch {
                            val commitResult = quotaManager.commitSuccessfulProcessing(documentHash)
                            if (!isCurrentRequest()) return@launch

                            when (commitResult) {
                                is QuotaCommitResult.Consumed -> {
                                    updateSlotIfCurrent(
                                        CompareDocumentSlot(
                                            name = displayName,
                                            text = extracted,
                                            status = "Metin çıkarıldı (Kalan hak: ${commitResult.remainingDocuments}/${quotaState.maxFreeDocuments}).",
                                            isProcessingOcr = false
                                        )
                                    )
                                }

                                is QuotaCommitResult.AlreadyCounted -> {
                                    updateSlotIfCurrent(
                                        CompareDocumentSlot(
                                            name = displayName,
                                            text = extracted,
                                            status = "Metin çıkarıldı (Daha önce işlenen belge — ek hak düşülmedi).",
                                            isProcessingOcr = false
                                        )
                                    )
                                }

                                is QuotaCommitResult.LimitReached -> {
                                    updateSlotIfCurrent(
                                        CompareDocumentSlot(
                                            name = displayName,
                                            text = "",
                                            status = "Ücretsiz belge kotası dolduğu için işlenemedi.",
                                            isProcessingOcr = false
                                        )
                                    )
                                    quotaNotice = "Ücretsiz plandaki ${commitResult.maxDocuments} farklı belge işleme hakkınız doldu. " +
                                        "Daha önce işlediğiniz belgeleri galeriden tekrar açabilir veya planlanan Premium seçeneklerini inceleyebilirsiniz."
                                }

                                is QuotaCommitResult.NotConsumed -> {
                                    updateSlotIfCurrent(
                                        CompareDocumentSlot(
                                            name = displayName,
                                            text = extracted,
                                            status = "Metin başarıyla çıkarıldı.",
                                            isProcessingOcr = false
                                        )
                                    )
                                }
                            }
                        }
                    }
                    .addOnFailureListener {
                        quotaManager.skipOnFailureOrCancel("OCR başarısız olduğu için kota düşülmedi.")
                        updateSlotIfCurrent(
                            CompareDocumentSlot(
                                name = displayName,
                                text = "",
                                status = "Belge okunurken bir hata oluştu.",
                                isProcessingOcr = false
                            )
                        )
                        recognizer.close()
                        onFinished?.invoke()
                    }
                    .addOnCanceledListener {
                        quotaManager.skipOnFailureOrCancel("OCR iptal edildiği için kota düşülmedi.")
                        updateSlotIfCurrent(
                            CompareDocumentSlot(
                                name = displayName,
                                text = "",
                                status = "Belge okuma iptal edildi.",
                                isProcessingOcr = false
                            )
                        )
                        recognizer.close()
                        onFinished?.invoke()
                    }
            } catch (e: Exception) {
                quotaManager.skipOnFailureOrCancel("Görsel açılamadığı için kota düşülmedi.")
                updateSlotIfCurrent(
                    CompareDocumentSlot(
                        name = displayName,
                        text = "",
                        status = "Görsel açılamadı: ${e.localizedMessage}",
                        isProcessingOcr = false
                    )
                )
                onFinished?.invoke()
            }
        }
    }

    fun routeCapturedDocument(
        uri: Uri,
        sourceLabel: String? = null,
        onFinished: (() -> Unit)? = null
    ) {
        val target = try {
            CaptureTarget.valueOf(activeCaptureTargetName)
        } catch (_: Exception) {
            CaptureTarget.HOME
        }
        when (target) {
            CaptureTarget.HOME -> processDocumentUri(uri, sourceLabel, onFinished)
            CaptureTarget.COMPARE_DOC_1 -> processCompareDocumentUri(1, uri, sourceLabel, onFinished)
            CaptureTarget.COMPARE_DOC_2 -> processCompareDocumentUri(2, uri, sourceLabel, onFinished)
        }
    }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            routeCapturedDocument(uri)
        }
    }

    val fileDocumentPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            ImageFileValidator.tryTakePersistableReadPermission(context, uri)
            routeCapturedDocument(uri)
        }
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { isSuccess ->
        val capturedFile = pendingCameraFilePath?.let { File(it) }
        val capturedUri = pendingCameraUriString?.let { Uri.parse(it) }
        pendingCameraFilePath = null
        pendingCameraUriString = null

        if (isSuccess && capturedUri != null && capturedFile != null && capturedFile.exists() && capturedFile.length() > 0L) {
            routeCapturedDocument(
                uri = capturedUri,
                sourceLabel = "Kamerayla Taranan Belge"
            ) {
                capturedFile.delete()
            }
        } else {
            capturedFile?.delete()
            cameraNotice = "Kamera çekimi iptal edildi. Dilerseniz tekrar deneyebilir veya galeriden belge seçebilirsiniz."
        }
    }

    fun launchCameraCapture() {
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) {
            cameraNotice = "Bu cihazda kamera donanımı bulunamadı. Belgenizi galeriden seçerek devam edebilirsiniz."
            return
        }

        pendingCameraFilePath?.let { File(it).delete() }
        pendingCameraFilePath = null
        pendingCameraUriString = null

        val createdCapture = try {
            createTempCameraCapture(context)
        } catch (_: Exception) {
            cameraNotice = "Geçici fotoğraf dosyası hazırlanamadı. Lütfen galeriden belge seçmeyi deneyin."
            return
        }

        val (photoFile, photoUri) = createdCapture
        pendingCameraFilePath = photoFile.absolutePath
        pendingCameraUriString = photoUri.toString()
        cameraNotice = null

        try {
            cameraLauncher.launch(photoUri)
        } catch (_: ActivityNotFoundException) {
            photoFile.delete()
            pendingCameraFilePath = null
            pendingCameraUriString = null
            cameraNotice = "Bu cihazda kullanılabilir bir kamera uygulaması bulunamadı. Galeriden belge seçebilirsiniz."
        } catch (_: Exception) {
            photoFile.delete()
            pendingCameraFilePath = null
            pendingCameraUriString = null
            cameraNotice = "Kamera başlatılamadı. Lütfen tekrar deneyin veya galeriden belge seçin."
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            cameraNotice = null
            launchCameraCapture()
        } else {
            cameraNotice = "Kamera ile belge taramak için kamera izni gereklidir. İzin vermeden de galeriden belge seçebilirsiniz."
        }
    }

    fun startDocumentCameraScan(target: CaptureTarget = CaptureTarget.HOME) {
        activeCaptureTargetName = target.name
        coroutineScope.launch {
            val latestQuota = quotaManager.getCurrentState()
            if (latestQuota.isQuotaExhausted) {
                quotaNotice = "Ücretsiz plandaki ${latestQuota.maxFreeDocuments} farklı belge işleme hakkınız doldu. " +
                    "Yeni kamera taraması yerine daha önce işlediğiniz belgeleri galeriden tekrar açabilir veya planlanan Premium seçeneklerini inceleyebilirsiniz."
                return@launch
            }
            quotaNotice = null

            if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) {
                cameraNotice = "Bu cihazda kamera donanımı bulunamadı. Belgenizi galeriden seçerek devam edebilirsiniz."
                return@launch
            }

            val hasPermission = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED

            if (hasPermission) {
                launchCameraCapture()
            } else {
                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            }
        }
    }

    fun startGalleryPick(target: CaptureTarget = CaptureTarget.HOME) {
        activeCaptureTargetName = target.name
        cameraNotice = null
        try {
            imagePicker.launch("image/*")
        } catch (_: ActivityNotFoundException) {
            showFeedback("Cihazda galeri seçici açılamadı. Dosyalardan Seç seçeneğini deneyebilirsiniz.")
        } catch (_: Exception) {
            showFeedback("Galeri seçici başlatılamadı.")
        }
    }

    fun startFileDocumentPick(target: CaptureTarget = CaptureTarget.HOME) {
        activeCaptureTargetName = target.name
        cameraNotice = null
        try {
            fileDocumentPicker.launch(arrayOf("image/*"))
        } catch (_: ActivityNotFoundException) {
            showFeedback("Cihazda dosya seçici uygulaması bulunamadı.")
        } catch (_: Exception) {
            showFeedback("Dosya seçici başlatılamadı.")
        }
    }

    fun runDocumentComparison() {
        if (isComparing || compareDoc1.isProcessingOcr || compareDoc2.isProcessingOcr) return
        if (compareDoc1.text.isBlank() || compareDoc2.text.isBlank()) {
            comparisonError = "Karşılaştırma için her iki belgenin de seçilip okunmuş olması gerekir."
            return
        }

        val requestId = activeCompareRequestId + 1
        activeCompareRequestId = requestId
        isComparing = true
        comparisonError = null

        val doc1Text = compareDoc1.text
        val doc2Text = compareDoc2.text
        val doc1Name = compareDoc1.name.ifBlank { "Belge 1" }
        val doc2Name = compareDoc2.name.ifBlank { "Belge 2" }

        compareJob = coroutineScope.launch {
            try {
                val outcome = comparisonService.compare(
                    document1Text = doc1Text,
                    document2Text = doc2Text,
                    document1Name = doc1Name,
                    document2Name = doc2Name
                )
                if (activeCompareRequestId != requestId) return@launch
                when (outcome) {
                    is DocumentComparisonOutcome.Success -> {
                        comparisonResult = outcome.result
                        comparisonError = null
                    }

                    is DocumentComparisonOutcome.Failure -> {
                        comparisonResult = null
                        comparisonError = outcome.message
                    }
                }
            } finally {
                if (activeCompareRequestId == requestId) {
                    isComparing = false
                    compareJob = null
                }
            }
        }
    }

    fun askDocumentQuestion(question: String, appendUserMessage: Boolean = true) {
        val trimmedQuestion = question.trim()
        if (trimmedQuestion.isBlank() || recognizedText.isBlank() || isAnsweringQuestion) return

        val sessionId = activeChatSessionId
        val currentDocText = recognizedText
        val historySnapshot = chatMessages

        if (appendUserMessage) {
            val userMsgId = nextChatMessageId++
            chatMessages = chatMessages + DocumentChatMessage(
                id = userMsgId,
                isUser = true,
                text = trimmedQuestion
            )
        }

        isAnsweringQuestion = true
        chatJob = coroutineScope.launch {
            try {
                val outcome = documentQaService.askQuestion(
                    documentText = currentDocText,
                    question = trimmedQuestion,
                    recentHistory = historySnapshot
                )
                if (activeChatSessionId != sessionId) return@launch

                val botMsgId = nextChatMessageId++
                chatMessages = when (outcome) {
                    is RagAnswerOutcome.Success -> {
                        chatMessages + DocumentChatMessage(
                            id = botMsgId,
                            isUser = false,
                            text = outcome.answer.answerText,
                            citedSections = outcome.answer.citedSections,
                            foundInDocument = outcome.answer.foundInDocument,
                            generalInfoNote = outcome.answer.generalInfoNote
                        )
                    }

                    is RagAnswerOutcome.Failure -> {
                        chatMessages + DocumentChatMessage(
                            id = botMsgId,
                            isUser = false,
                            text = outcome.message,
                            isError = true,
                            retryQuestion = trimmedQuestion
                        )
                    }
                }
            } finally {
                if (activeChatSessionId == sessionId) {
                    isAnsweringQuestion = false
                    chatJob = null
                }
            }
        }
    }

    val colorScheme = MaterialTheme.colorScheme

    if (currentScreen == AnlaScreen.DOCUMENT_CHAT && recognizedText.isNotBlank()) {
        BackHandler {
            currentScreen = AnlaScreen.HOME
        }
        val chunkCount = remember(recognizedText) {
            DocumentChunker.chunkDocument(recognizedText).size
        }
        DocumentChatScreen(
            documentName = documentDisplayName,
            chunkCount = chunkCount,
            messages = chatMessages,
            isLoading = isAnsweringQuestion,
            onSendQuestion = { question -> askDocumentQuestion(question, appendUserMessage = true) },
            onRetryQuestion = { question -> askDocumentQuestion(question, appendUserMessage = false) },
            onBack = { currentScreen = AnlaScreen.HOME }
        )
        return
    }

    if (currentScreen == AnlaScreen.PREMIUM) {
        BackHandler {
            currentScreen = previousScreenBeforePremium
        }
        PremiumPlanScreen(
            quotaState = quotaState,
            onBack = { currentScreen = previousScreenBeforePremium }
        )
        return
    }

    if (currentScreen == AnlaScreen.AUTH_SIGN_IN) {
        BackHandler {
            if (!authLoading) closeAuthAndReturn()
        }
        AuthSignInScreen(
            isLoading = authLoading,
            errorMessage = authError,
            infoMessage = authInfo,
            onGoogleSignIn = { handleGoogleSignIn() },
            onEmailSignIn = { email, password -> handleEmailSignIn(email, password) },
            onNavigateToSignUp = {
                authError = null
                authInfo = null
                currentScreen = AnlaScreen.AUTH_SIGN_UP
            },
            onNavigateToForgotPassword = { prefill ->
                authError = null
                authInfo = null
                forgotPasswordPrefillEmail = prefill
                currentScreen = AnlaScreen.AUTH_FORGOT_PASSWORD
            },
            onContinueAsGuest = { closeAuthAndReturn() },
            onBack = { if (!authLoading) closeAuthAndReturn() }
        )
        return
    }

    if (currentScreen == AnlaScreen.AUTH_SIGN_UP) {
        BackHandler {
            if (!authLoading) {
                authError = null
                authInfo = null
                currentScreen = AnlaScreen.AUTH_SIGN_IN
            }
        }
        AuthSignUpScreen(
            isLoading = authLoading,
            errorMessage = authError,
            onSignUp = { email, password, displayName ->
                handleEmailSignUp(email, password, displayName)
            },
            onNavigateToSignIn = {
                authError = null
                authInfo = null
                currentScreen = AnlaScreen.AUTH_SIGN_IN
            },
            onBack = {
                if (!authLoading) {
                    authError = null
                    authInfo = null
                    currentScreen = AnlaScreen.AUTH_SIGN_IN
                }
            }
        )
        return
    }

    if (currentScreen == AnlaScreen.AUTH_FORGOT_PASSWORD) {
        BackHandler {
            if (!authLoading) {
                authError = null
                authInfo = null
                currentScreen = AnlaScreen.AUTH_SIGN_IN
            }
        }
        AuthForgotPasswordScreen(
            initialEmail = forgotPasswordPrefillEmail,
            isLoading = authLoading,
            errorMessage = authError,
            successMessage = authInfo,
            onSendResetEmail = { email -> handlePasswordReset(email) },
            onBackToSignIn = {
                if (!authLoading) {
                    authError = null
                    authInfo = null
                    currentScreen = AnlaScreen.AUTH_SIGN_IN
                }
            }
        )
        return
    }

    if (currentScreen == AnlaScreen.AUTH_EMAIL_VERIFICATION) {
        val activeUser = currentAuthUser
        if (activeUser == null) {
            LaunchedEffect(Unit) {
                currentScreen = AnlaScreen.AUTH_SIGN_IN
            }
        } else {
            BackHandler {
                if (!authLoading) closeAuthAndReturn()
            }
            AuthEmailVerificationScreen(
                user = activeUser,
                isLoading = authLoading,
                errorMessage = authError,
                infoMessage = authInfo,
                onRefreshStatus = { handleRefreshEmailVerification() },
                onResendVerification = { handleResendEmailVerification() },
                onContinueToApp = { closeAuthAndReturn() },
                onBack = { if (!authLoading) closeAuthAndReturn() }
            )
        }
        return
    }

    if (currentScreen == AnlaScreen.ACCOUNT_PROFILE) {
        val activeUser = currentAuthUser
        if (activeUser == null) {
            LaunchedEffect(Unit) {
                currentScreen = AnlaScreen.AUTH_SIGN_IN
            }
        } else {
            BackHandler {
                if (!authLoading) closeAuthAndReturn()
            }
            AccountProfileScreen(
                user = activeUser,
                quotaState = quotaState,
                isLoading = authLoading,
                errorMessage = authError,
                infoMessage = authInfo,
                onOpenEmailVerification = {
                    authError = null
                    authInfo = null
                    currentScreen = AnlaScreen.AUTH_EMAIL_VERIFICATION
                },
                onRefreshVerification = { handleRefreshEmailVerification() },
                onOpenPremium = { openPremiumScreen() },
                onSignOut = { handleSignOut() },
                onBack = { if (!authLoading) closeAuthAndReturn() }
            )
        }
        return
    }

    if (currentScreen == AnlaScreen.DOCUMENT_COMPARE) {
        BackHandler {
            currentScreen = AnlaScreen.HOME
        }
        DocumentCompareScreen(
            doc1 = compareDoc1,
            doc2 = compareDoc2,
            quotaState = quotaState,
            quotaNotice = quotaNotice,
            cameraNotice = cameraNotice,
            isComparing = isComparing,
            comparisonError = comparisonError,
            comparisonResult = comparisonResult,
            isExportingPdf = isExportingPdf,
            snackbarHostState = snackbarHostState,
            onScanDoc1 = { startDocumentCameraScan(CaptureTarget.COMPARE_DOC_1) },
            onPickDoc1 = { startGalleryPick(CaptureTarget.COMPARE_DOC_1) },
            onPickFileDoc1 = { startFileDocumentPick(CaptureTarget.COMPARE_DOC_1) },
            onScanDoc2 = { startDocumentCameraScan(CaptureTarget.COMPARE_DOC_2) },
            onPickDoc2 = { startGalleryPick(CaptureTarget.COMPARE_DOC_2) },
            onPickFileDoc2 = { startFileDocumentPick(CaptureTarget.COMPARE_DOC_2) },
            onCompare = { runDocumentComparison() },
            onSavePdf = { result ->
                val exportText = result.toExportableText(
                    document1Label = compareDoc1.name.ifBlank { "Belge 1" },
                    document2Label = compareDoc2.name.ifBlank { "Belge 2" }
                )
                startPdfExport(
                    filePrefix = "anla_karsilastirma",
                    documentTitle = "İki Belge Karşılaştırma Raporu",
                    content = exportText
                )
            },
            onCopyAll = { result ->
                val exportText = result.toExportableText(
                    document1Label = compareDoc1.name.ifBlank { "Belge 1" },
                    document2Label = compareDoc2.name.ifBlank { "Belge 2" }
                )
                val copied = ClipboardHelper.copyText(
                    context = context,
                    label = "ANLA Karşılaştırma Raporu",
                    text = exportText
                )
                if (copied) {
                    showFeedback("Karşılaştırma sonucu panoya kopyalandı.")
                } else {
                    showFeedback("Kopyalanacak karşılaştırma metni bulunamadı.")
                }
            },
            onOpenPremium = { openPremiumScreen() },
            onBack = { currentScreen = AnlaScreen.HOME }
        )
        return
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = colorScheme.background,
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState)
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = { openAccountEntry() },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .semantics {
                            contentDescription = if (currentAuthUser != null) {
                                "Hesap ve profil bilgilerini aç"
                            } else {
                                "Giriş yap veya hesap oluştur"
                            }
                        },
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (currentAuthUser != null) colorScheme.tertiary else colorScheme.outline
                    ),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = colorScheme.surface,
                        contentColor = colorScheme.onBackground
                    )
                ) {
                    Text(
                        text = if (currentAuthUser != null) "Hesabım" else "Giriş Yap",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (currentAuthUser != null) colorScheme.tertiary else colorScheme.onBackground
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = "ANLA",
                fontSize = 38.sp,
                fontWeight = FontWeight.ExtraBold,
                color = colorScheme.onBackground,
                letterSpacing = 5.sp
            )

            Text(
                text = "Karmaşık belgeleri kolayca anla.",
                fontSize = 15.sp,
                color = colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(48.dp))

            Box(
                modifier = Modifier
                    .size(125.dp)
                    .background(
                        color = colorScheme.primaryContainer,
                        shape = RoundedCornerShape(32.dp)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "▤",
                    fontSize = 65.sp,
                    color = colorScheme.tertiary
                )
            }

            Spacer(modifier = Modifier.height(35.dp))

            Text(
                text = "Belgelerini bizimle keşfet",
                fontSize = 21.sp,
                fontWeight = FontWeight.Bold,
                color = colorScheme.onBackground
            )

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = "Metinleri tara, sade açıklamalarını gör ve önemli noktaları kolayca öğren.",
                fontSize = 14.sp,
                color = colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                lineHeight = 21.sp
            )

            Spacer(modifier = Modifier.height(20.dp))

            val remainingQuotaCount = quotaState.remainingDocuments.coerceAtMost(quotaState.maxFreeDocuments)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = colorScheme.primaryContainer,
                border = BorderStroke(
                    width = 1.dp,
                    color = if (quotaState.isQuotaExhausted) colorScheme.error.copy(alpha = 0.6f)
                    else colorScheme.primary.copy(alpha = 0.25f)
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Ücretsiz Plan • Kalan Hak: $remainingQuotaCount / ${quotaState.maxFreeDocuments} belge",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.onPrimaryContainer
                        )
                        Text(
                            text = if (quotaState.isQuotaExhausted) {
                                "Yeni belge hakkınız doldu; önceki belgeler açılabilir"
                            } else {
                                "Aynı belge tekrar işlendiğinde hak düşmez"
                            },
                            fontSize = 11.sp,
                            color = colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                        )
                    }

                    TextButton(
                        onClick = { openPremiumScreen() },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = "Premium",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.tertiary
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            Button(
                onClick = { startDocumentCameraScan(CaptureTarget.HOME) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(58.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colorScheme.primary,
                    contentColor = colorScheme.onPrimary
                )
            ) {
                Text(
                    text = "Belge Tara",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = colorScheme.onPrimary
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = { startGalleryPick(CaptureTarget.HOME) },
                    modifier = Modifier
                        .weight(1f)
                        .height(56.dp),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.5.dp, colorScheme.outline),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = colorScheme.surface,
                        contentColor = colorScheme.onBackground
                    )
                ) {
                    Text(
                        text = "Galeriden Seç",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colorScheme.onBackground,
                        textAlign = TextAlign.Center
                    )
                }

                OutlinedButton(
                    onClick = { startFileDocumentPick(CaptureTarget.HOME) },
                    modifier = Modifier
                        .weight(1f)
                        .height(56.dp),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.5.dp, colorScheme.outline),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = colorScheme.surface,
                        contentColor = colorScheme.onBackground
                    )
                ) {
                    Text(
                        text = "Dosyalardan Seç",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colorScheme.onBackground,
                        textAlign = TextAlign.Center
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            OutlinedButton(
                onClick = {
                    ttsController.stop()
                    cameraNotice = null
                    if (recognizedText.isNotBlank() && compareDoc1.text.isBlank()) {
                        compareDoc1 = CompareDocumentSlot(
                            name = documentDisplayName,
                            text = recognizedText,
                            status = "Ana ekrandaki belge Belge 1 olarak aktarıldı.",
                            isProcessingOcr = false
                        )
                    }
                    currentScreen = AnlaScreen.DOCUMENT_COMPARE
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp),
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.5.dp, colorScheme.tertiary),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = colorScheme.surface,
                    contentColor = colorScheme.tertiary
                )
            ) {
                Text(
                    text = "İki Belgeyi Karşılaştır",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = colorScheme.tertiary
                )
            }

            quotaNotice?.let { limitMessage ->
                Spacer(modifier = Modifier.height(16.dp))

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = colorScheme.errorContainer
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp)
                    ) {
                        Text(
                            text = "Ücretsiz Belge Kotası Doldu",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.error
                        )

                        Spacer(modifier = Modifier.height(6.dp))

                        Text(
                            text = limitMessage,
                            fontSize = 14.sp,
                            color = colorScheme.onErrorContainer,
                            lineHeight = 20.sp
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        TextButton(
                            onClick = { openPremiumScreen() },
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = "Premium Planı İncele",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = colorScheme.error
                            )
                        }
                    }
                }
            }

            cameraNotice?.let { noticeText ->
                Spacer(modifier = Modifier.height(16.dp))

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = colorScheme.surface
                    ),
                    border = BorderStroke(1.dp, colorScheme.outline.copy(alpha = 0.45f))
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp)
                    ) {
                        Text(
                            text = "Kamera Bilgilendirmesi",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.onBackground
                        )

                        Spacer(modifier = Modifier.height(6.dp))

                        Text(
                            text = noticeText,
                            fontSize = 14.sp,
                            color = colorScheme.onSurface,
                            lineHeight = 20.sp
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            TextButton(
                                onClick = { startGalleryPick(CaptureTarget.HOME) },
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = "Galeriden Seç",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = colorScheme.tertiary
                                )
                            }

                            TextButton(
                                onClick = { startFileDocumentPick(CaptureTarget.HOME) },
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = "Dosyalardan Seç",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = colorScheme.tertiary
                                )
                            }
                        }
                    }
                }
            }

            if (status.isNotEmpty()) {
                Spacer(modifier = Modifier.height(25.dp))

                Text(
                    text = status,
                    color = colorScheme.tertiary,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
            }

            if (recognizedText.isNotBlank()) {
                Spacer(modifier = Modifier.height(15.dp))

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = colorScheme.surface
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp)
                    ) {
                        Text(
                            text = "Belgeden Çıkarılan Metin",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.onBackground
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        Text(
                            text = recognizedText,
                            fontSize = 14.sp,
                            color = colorScheme.onSurface,
                            lineHeight = 21.sp
                        )

                        Spacer(modifier = Modifier.height(14.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    startPdfExport(
                                        filePrefix = "anla_ocr_metni",
                                        documentTitle = "Belgeden Çıkarılan Metin",
                                        content = recognizedText
                                    )
                                },
                                enabled = recognizedText.isNotBlank() && !isExportingPdf,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 44.dp),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, colorScheme.outline),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = colorScheme.surface,
                                    contentColor = colorScheme.onBackground
                                )
                            ) {
                                Text(
                                    text = if (isExportingPdf) "Hazırlanıyor..." else "PDF'e Dönüştür",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    textAlign = TextAlign.Center
                                )
                            }

                            OutlinedButton(
                                onClick = {
                                    val copied = ClipboardHelper.copyText(
                                        context = context,
                                        label = "ANLA OCR Metni",
                                        text = recognizedText
                                    )
                                    if (copied) {
                                        showFeedback("Belge metni panoya kopyalandı.")
                                    } else {
                                        showFeedback("Kopyalanacak metin bulunamadı.")
                                    }
                                },
                                enabled = recognizedText.isNotBlank(),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 44.dp),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, colorScheme.outline),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = colorScheme.surface,
                                    contentColor = colorScheme.onBackground
                                )
                            ) {
                                Text(
                                    text = "Metni Kopyala",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                Button(
                    onClick = {
                        summaryText = offlineAnalyzer.createQuickSummary(recognizedText)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(55.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colorScheme.secondary,
                        contentColor = colorScheme.onSecondary
                    )
                ) {
                    Text(
                        text = "Hızlı Özet Oluştur",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = colorScheme.onSecondary
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                Button(
                    onClick = {
                        if (isAnalyzingAi || recognizedText.isBlank()) return@Button
                        val requestId = activeAiRequestId + 1
                        activeAiRequestId = requestId
                        isAnalyzingAi = true
                        aiError = null
                        val currentText = recognizedText
                        aiJob = coroutineScope.launch {
                            try {
                                val outcome = geminiAnalyzer.analyze(currentText)
                                if (activeAiRequestId != requestId) return@launch
                                when (outcome) {
                                    is AnalysisOutcome.Success -> {
                                        aiResult = outcome.result
                                        aiError = null
                                    }

                                    is AnalysisOutcome.Failure -> {
                                        aiResult = null
                                        aiError = outcome.message
                                    }
                                }
                            } finally {
                                if (activeAiRequestId == requestId) {
                                    isAnalyzingAi = false
                                    aiJob = null
                                }
                            }
                        }
                    },
                    enabled = !isAnalyzingAi,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(55.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colorScheme.primary,
                        contentColor = colorScheme.onPrimary,
                        disabledContainerColor = colorScheme.primary.copy(alpha = 0.65f),
                        disabledContentColor = colorScheme.onPrimary
                    )
                ) {
                    if (isAnalyzingAi) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            color = colorScheme.onPrimary,
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "AI analiz ediyor...",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.onPrimary
                        )
                    } else {
                        Text(
                            text = "AI ile Analiz Et",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.onPrimary
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                OutlinedButton(
                    onClick = {
                        if (recognizedText.isNotBlank()) {
                            ttsController.stop()
                            currentScreen = AnlaScreen.DOCUMENT_CHAT
                        }
                    },
                    enabled = recognizedText.isNotBlank(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(55.dp),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.5.dp, colorScheme.primary),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = colorScheme.surface,
                        contentColor = colorScheme.primary
                    )
                ) {
                    Text(
                        text = "Belgeye Soru Sor",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = colorScheme.primary
                    )
                }
            }

            if (summaryText.isNotEmpty()) {
                Spacer(modifier = Modifier.height(15.dp))

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = colorScheme.primaryContainer
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp)
                    ) {
                        Text(
                            text = "Belgenin Hızlı Özeti",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.onPrimaryContainer
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        Text(
                            text = summaryText,
                            fontSize = 14.sp,
                            color = colorScheme.onPrimaryContainer,
                            lineHeight = 21.sp
                        )

                        Spacer(modifier = Modifier.height(14.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    startPdfExport(
                                        filePrefix = "anla_hizli_ozet",
                                        documentTitle = "Belgenin Hızlı Özeti",
                                        content = summaryText
                                    )
                                },
                                enabled = summaryText.isNotBlank() && !isExportingPdf,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 44.dp),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, colorScheme.outline),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = colorScheme.surface,
                                    contentColor = colorScheme.onBackground
                                )
                            ) {
                                Text(
                                    text = if (isExportingPdf) "Hazırlanıyor..." else "PDF Olarak Kaydet",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    textAlign = TextAlign.Center
                                )
                            }

                            OutlinedButton(
                                onClick = {
                                    val copied = ClipboardHelper.copyText(
                                        context = context,
                                        label = "ANLA Hızlı Özet",
                                        text = summaryText
                                    )
                                    if (copied) {
                                        showFeedback("Hızlı özet panoya kopyalandı.")
                                    } else {
                                        showFeedback("Kopyalanacak özet bulunamadı.")
                                    }
                                },
                                enabled = summaryText.isNotBlank(),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 44.dp),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, colorScheme.outline),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = colorScheme.surface,
                                    contentColor = colorScheme.onBackground
                                )
                            ) {
                                Text(
                                    text = "Özeti Kopyala",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        TtsControlSection(
                            label = "Hızlı Özeti Dinle",
                            targetId = TurkishTtsController.TARGET_QUICK_SUMMARY,
                            textToSpeak = summaryText,
                            ttsState = ttsState,
                            onSpeak = {
                                ttsController.speak(
                                    TurkishTtsController.TARGET_QUICK_SUMMARY,
                                    summaryText
                                )
                            },
                            onPause = { ttsController.pause() },
                            onResume = { ttsController.resume() },
                            onStop = { ttsController.stop() }
                        )
                    }
                }
            }

            if (aiError != null) {
                Spacer(modifier = Modifier.height(15.dp))

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = colorScheme.errorContainer
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp)
                    ) {
                        Text(
                            text = "AI Analizi Tamamlanamadı",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.error
                        )

                        Spacer(modifier = Modifier.height(6.dp))

                        Text(
                            text = aiError.orEmpty(),
                            fontSize = 14.sp,
                            color = colorScheme.onErrorContainer,
                            lineHeight = 20.sp
                        )
                    }
                }
            }

            aiResult?.let { result ->
                Spacer(modifier = Modifier.height(15.dp))

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = colorScheme.surface
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp)
                    ) {
                        Text(
                            text = "Yapay Zekâ Analizi (Gemini)",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.onBackground
                        )

                        if (result.documentType.isNotBlank()) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = "Genel Konu / Belge Türü",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = colorScheme.tertiary
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            val topicText = if (result.detectedLanguage.isNotBlank()) {
                                "${result.documentType} (${result.detectedLanguage})"
                            } else {
                                result.documentType
                            }
                            Text(
                                text = topicText,
                                fontSize = 14.sp,
                                color = colorScheme.onSurface,
                                lineHeight = 20.sp
                            )
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "Sade Türkçe Açıklama",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.tertiary
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = result.summary,
                            fontSize = 14.sp,
                            color = colorScheme.onSurface,
                            lineHeight = 21.sp
                        )

                        Spacer(modifier = Modifier.height(12.dp))

                        TtsControlSection(
                            label = "Sade Açıklamayı Sesli Dinle",
                            targetId = TurkishTtsController.TARGET_AI_SUMMARY,
                            textToSpeak = result.summary,
                            ttsState = ttsState,
                            onSpeak = {
                                ttsController.speak(
                                    TurkishTtsController.TARGET_AI_SUMMARY,
                                    result.summary
                                )
                            },
                            onPause = { ttsController.pause() },
                            onResume = { ttsController.resume() },
                            onStop = { ttsController.stop() }
                        )

                        if (result.keyPoints.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = "Önemli Noktalar",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = colorScheme.tertiary
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            result.keyPoints.forEach { point ->
                                Text(
                                    text = "• $point",
                                    fontSize = 14.sp,
                                    color = colorScheme.onSurface,
                                    lineHeight = 20.sp,
                                    modifier = Modifier.padding(bottom = 4.dp)
                                )
                            }
                        }

                        if (result.difficultTerms.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = "Zor Terimler",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = colorScheme.tertiary
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            result.difficultTerms.forEach { item ->
                                Text(
                                    text = "${item.term}: ${item.explanation}",
                                    fontSize = 14.sp,
                                    color = colorScheme.onSurface,
                                    lineHeight = 20.sp,
                                    modifier = Modifier.padding(bottom = 6.dp)
                                )
                            }
                        }

                        if (!result.notice.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = result.notice,
                                fontSize = 12.sp,
                                color = colorScheme.onSurfaceVariant,
                                lineHeight = 18.sp
                            )
                        }

                        val hasExportableAnalysis = result.hasExportableContent()

                        Spacer(modifier = Modifier.height(14.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    val exportText = result.toExportableText(
                                        documentLabel = documentDisplayName
                                    )
                                    startPdfExport(
                                        filePrefix = "anla_ai_analiz",
                                        documentTitle = "Yapay Zekâ Belge Analizi",
                                        content = exportText
                                    )
                                },
                                enabled = hasExportableAnalysis && !isExportingPdf,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 44.dp),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(
                                    1.dp,
                                    if (hasExportableAnalysis) colorScheme.outline else colorScheme.outline.copy(alpha = 0.35f)
                                ),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = colorScheme.surface,
                                    contentColor = colorScheme.onBackground,
                                    disabledContentColor = colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                                )
                            ) {
                                Text(
                                    text = if (isExportingPdf) "Hazırlanıyor..." else "PDF Olarak Kaydet",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    textAlign = TextAlign.Center
                                )
                            }

                            OutlinedButton(
                                onClick = {
                                    val copyText = result.toExportableText()
                                    val copied = ClipboardHelper.copyText(
                                        context = context,
                                        label = "ANLA AI Analiz Sonucu",
                                        text = copyText
                                    )
                                    if (copied) {
                                        showFeedback("AI analiz sonucu panoya kopyalandı.")
                                    } else {
                                        showFeedback("Kopyalanacak analiz sonucu bulunamadı.")
                                    }
                                },
                                enabled = hasExportableAnalysis,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 44.dp),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(
                                    1.dp,
                                    if (hasExportableAnalysis) colorScheme.outline else colorScheme.outline.copy(alpha = 0.35f)
                                ),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = colorScheme.surface,
                                    contentColor = colorScheme.onBackground,
                                    disabledContentColor = colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                                )
                            ) {
                                Text(
                                    text = "Analizi Kopyala",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(35.dp))

            Text(
                text = "ANLA • Belgelerini anlamanın kolay yolu",
                fontSize = 12.sp,
                color = colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun TtsControlSection(
    label: String,
    targetId: String,
    textToSpeak: String,
    ttsState: TtsUiState,
    onSpeak: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val isThisTarget = ttsState.activeTargetId == targetId
    val isPlayingThis = isThisTarget && ttsState.playbackState == TtsPlaybackState.PLAYING
    val isPausedThis = isThisTarget && ttsState.playbackState == TtsPlaybackState.PAUSED
    val hasContent = textToSpeak.isNotBlank()

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = colorScheme.background,
        border = BorderStroke(1.dp, colorScheme.outline.copy(alpha = 0.35f))
    ) {
        Column(
            modifier = Modifier.padding(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = label,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = colorScheme.onBackground
                )

                val statusBadge = when {
                    isPlayingThis && ttsState.progressPercent > 0 ->
                        "Okunuyor (%${ttsState.progressPercent})"
                    isPlayingThis && ttsState.totalChunks > 1 ->
                        "Okunuyor (${ttsState.currentChunkNumber}/${ttsState.totalChunks})"
                    isPlayingThis -> "Okunuyor"
                    isPausedThis && ttsState.progressPercent > 0 ->
                        "Duraklatıldı (%${ttsState.progressPercent})"
                    isPausedThis && ttsState.totalChunks > 1 ->
                        "Duraklatıldı (${ttsState.currentChunkNumber}/${ttsState.totalChunks})"
                    isPausedThis -> "Duraklatıldı"
                    else -> ""
                }

                if (statusBadge.isNotEmpty()) {
                    Text(
                        text = statusBadge,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colorScheme.tertiary
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (isPausedThis) {
                    Button(
                        onClick = onResume,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 40.dp),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colorScheme.primary,
                            contentColor = colorScheme.onPrimary
                        )
                    ) {
                        Text(
                            text = "Devam Et",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                } else {
                    Button(
                        onClick = onSpeak,
                        enabled = hasContent && !isPlayingThis,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 40.dp),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colorScheme.primary,
                            contentColor = colorScheme.onPrimary,
                            disabledContainerColor = colorScheme.primary.copy(alpha = 0.45f),
                            disabledContentColor = colorScheme.onPrimary
                        )
                    ) {
                        Text(
                            text = "Dinlet",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                OutlinedButton(
                    onClick = onPause,
                    enabled = isPlayingThis,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 40.dp),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(
                        1.dp,
                        if (isPlayingThis) colorScheme.outline else colorScheme.outline.copy(alpha = 0.35f)
                    ),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = colorScheme.surface,
                        contentColor = colorScheme.onBackground,
                        disabledContentColor = colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                    )
                ) {
                    Text(
                        text = "Duraklat",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                OutlinedButton(
                    onClick = onStop,
                    enabled = isPlayingThis || isPausedThis,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 40.dp),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(
                        1.dp,
                        if (isPlayingThis || isPausedThis) colorScheme.outline else colorScheme.outline.copy(alpha = 0.35f)
                    ),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = colorScheme.surface,
                        contentColor = colorScheme.onBackground,
                        disabledContentColor = colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                    )
                ) {
                    Text(
                        text = "Durdur",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            if (!ttsState.errorMessage.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = ttsState.errorMessage,
                    fontSize = 12.sp,
                    color = colorScheme.error,
                    lineHeight = 17.sp
                )
            }
        }
    }
}

private fun resolveDocumentDisplayName(context: Context, uri: Uri): String {
    return try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        cursor.getString(idx)?.trim()?.takeIf { it.isNotEmpty() }
                    } else {
                        null
                    }
                } else {
                    null
                }
            } ?: "Seçilen Belge"
    } catch (_: Exception) {
        "Seçilen Belge"
    }
}

private fun createTempCameraCapture(context: Context): Pair<File, Uri> {
    val cameraDir = File(context.cacheDir, "camera").apply {
        if (!exists()) {
            mkdirs()
        }
    }
    val photoFile = File.createTempFile("anla_scan_", ".jpg", cameraDir)
    val photoUri = FileProvider.getUriForFile(
        context,
        "${context.packageName}.fileprovider",
        photoFile
    )
    return photoFile to photoUri
}
