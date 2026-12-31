package com.nasrii0133.anla.navigation

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.core.net.toUri
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.nasrii0133.anla.ui.AuthEmailVerificationScreen
import com.nasrii0133.anla.ui.AuthForgotPasswordScreen
import com.nasrii0133.anla.ui.AuthSignInScreen
import com.nasrii0133.anla.ui.AuthSignUpScreen
import com.nasrii0133.anla.ui.DocumentChatScreen
import com.nasrii0133.anla.ui.DocumentCompareScreen
import com.nasrii0133.anla.ui.PremiumPlanScreen
import com.nasrii0133.anla.ui.components.AnlaBottomBar
import com.nasrii0133.anla.ui.screens.analysis.AnalysisResultScreen
import com.nasrii0133.anla.ui.screens.documents.DocumentsScreen
import com.nasrii0133.anla.ui.screens.documents.HistoryDetailScreen
import com.nasrii0133.anla.ui.screens.home.HomeScreen
import com.nasrii0133.anla.ui.screens.profile.ProfileScreen
import com.nasrii0133.anla.ui.screens.scan.ScanScreen
import com.nasrii0133.anla.BuildConfig
import com.nasrii0133.anla.ui.screens.settings.InternalGatewayDiagnosticsScreen
import com.nasrii0133.anla.ui.screens.settings.SettingsScreen
import com.nasrii0133.anla.viewmodel.AnlaAppViewModel
import com.nasrii0133.anla.viewmodel.AnlaUiEvent
import com.nasrii0133.anla.viewmodel.CaptureTarget
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

const val ANLA_PRIVACY_POLICY_URL = "https://nasrii0133.github.io/ANLA-Android/privacy-policy.html"
const val ANLA_ACCOUNT_DELETION_URL = "https://nasrii0133.github.io/ANLA-Android/account-deletion.html"

@Composable
fun AnlaAppNavRoot(
    viewModel: AnlaAppViewModel,
    onStartCameraScan: (CaptureTarget) -> Unit,
    onStartGalleryPick: (CaptureTarget) -> Unit,
    onStartFilePick: (CaptureTarget) -> Unit,
    onStartPdfExport: (filePrefix: String, title: String, content: String) -> Unit
) {
    val context = LocalContext.current
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }

    val quotaState by viewModel.quotaState.collectAsStateWithLifecycle()
    val entitlementQuotaState by viewModel.entitlementQuotaState.collectAsStateWithLifecycle()
    val billingUiState by viewModel.billingUiState.collectAsStateWithLifecycle()
    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
    val currentUser by viewModel.currentAuthUser.collectAsStateWithLifecycle()
    val analysisState by viewModel.analysisState.collectAsStateWithLifecycle()
    val historyState by viewModel.historyState.collectAsStateWithLifecycle()
    val recentHistoryItems by viewModel.recentHistoryItems.collectAsStateWithLifecycle()
    val chatState by viewModel.chatState.collectAsStateWithLifecycle()
    val comparisonState by viewModel.comparisonState.collectAsStateWithLifecycle()
    val authUiState by viewModel.authUiState.collectAsStateWithLifecycle()
    val ttsState by viewModel.ttsState.collectAsStateWithLifecycle()
    val activeDocumentFeatureRights by viewModel.activeDocumentFeatureRights.collectAsStateWithLifecycle()
    val aiMaintenanceActive by viewModel.aiMaintenanceActive.collectAsStateWithLifecycle()
    val pendingPurchaseTier by viewModel.pendingPurchaseTier.collectAsStateWithLifecycle()

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route
    val showBottomBar = AnlaRoutes.shouldShowBottomBar(currentRoute)

    // Güvenlik ağı: Activity yeniden oluşturma veya eşzamanlı durum değişiminde oturum açılmış
    // kullanıcı Google hesabı ile LOGIN veya REGISTER ekranında asla takılı kalmaz.
    LaunchedEffect(currentUser?.uid, currentRoute, authUiState.isLoading) {
        val activeUser = currentUser
        if (activeUser != null &&
            !authUiState.isLoading &&
            (currentRoute == AnlaRoutes.LOGIN || currentRoute == AnlaRoutes.REGISTER) &&
            (activeUser.hasGoogleProvider || activeUser.isEmailVerified)
        ) {
            if (viewModel.pendingPurchaseTier.value != null) {
                viewModel.setReturnToAnalysisAfterAuth(false)
                navController.navigate(AnlaRoutes.PREMIUM) {
                    popUpTo(AnlaRoutes.LOGIN) { inclusive = true }
                    launchSingleTop = true
                }
            } else if (viewModel.consumeReturnToAnalysisAfterAuth()) {
                navController.navigate(AnlaRoutes.ANALYSIS) {
                    popUpTo(AnlaRoutes.LOGIN) { inclusive = true }
                    launchSingleTop = true
                }
            } else {
                navController.navigate(AnlaRoutes.HOME) {
                    popUpTo(navController.graph.findStartDestination().id) {
                        inclusive = false
                        saveState = false
                    }
                    launchSingleTop = true
                    restoreState = false
                }
            }
        }
    }

    LaunchedEffect(viewModel) {
        var activeSnackbarJob: Job? = null
        // collectLatest yerine collect kullan: ardışık NavigateAfterAuthSuccess + ShowFeedback
        // olaylarında Snackbar olayının navigasyon olayını iptal etmesini kesin olarak önler.
        viewModel.events.collect { event ->
            when (event) {
                is AnlaUiEvent.ShowFeedback -> {
                    activeSnackbarJob?.cancel()
                    activeSnackbarJob = launch {
                        snackbarHostState.currentSnackbarData?.dismiss()
                        snackbarHostState.showSnackbar(
                            message = event.message,
                            duration = SnackbarDuration.Short
                        )
                    }
                }

                AnlaUiEvent.NavigateToAnalysis -> {
                    if (navController.currentDestination?.route != AnlaRoutes.ANALYSIS) {
                        navController.navigate(AnlaRoutes.ANALYSIS) {
                            launchSingleTop = true
                        }
                    }
                }

                AnlaUiEvent.NavigateToPremium -> {
                    if (navController.currentDestination?.route != AnlaRoutes.PREMIUM) {
                        navController.navigate(AnlaRoutes.PREMIUM) {
                            launchSingleTop = true
                        }
                    }
                }

                is AnlaUiEvent.NavigateToPremiumAfterAuth -> {
                    if (navController.currentDestination?.route != AnlaRoutes.PREMIUM) {
                        navController.navigate(AnlaRoutes.PREMIUM) {
                            popUpTo(AnlaRoutes.LOGIN) { inclusive = true }
                            launchSingleTop = true
                        }
                    }
                }

                AnlaUiEvent.NavigateToAnalysisAfterAuth -> {
                    if (navController.currentDestination?.route != AnlaRoutes.ANALYSIS) {
                        navController.navigate(AnlaRoutes.ANALYSIS) {
                            popUpTo(AnlaRoutes.LOGIN) { inclusive = true }
                            launchSingleTop = true
                        }
                    }
                }

                AnlaUiEvent.NavigateBackFromHistoryDetail -> {
                    if (navController.currentDestination?.route == AnlaRoutes.HISTORY_DETAIL) {
                        navController.popBackStack()
                    }
                }

                AnlaUiEvent.NavigateAfterAuthSuccess -> {
                    // Giriş/kayıt akışı başarıyla tamamlandığında auth ekranlarını back stack'ten
                    // temizleyip doğrudan Ana Sayfa'ya yönlendirir.
                    navController.navigate(AnlaRoutes.HOME) {
                        popUpTo(navController.graph.findStartDestination().id) {
                            inclusive = false
                            saveState = false
                        }
                        launchSingleTop = true
                        restoreState = false
                    }
                }

                AnlaUiEvent.NavigateToEmailVerification -> {
                    navController.navigate(AnlaRoutes.EMAIL_VERIFICATION) {
                        popUpTo(AnlaRoutes.PROFILE) {
                            inclusive = false
                        }
                        launchSingleTop = true
                    }
                }

                AnlaUiEvent.NavigateAfterSignOut,
                AnlaUiEvent.NavigateAfterAccountDeleted -> {
                    navController.popBackStack(
                        route = AnlaRoutes.PROFILE,
                        inclusive = false
                    ).let { poppedToProfile ->
                        if (!poppedToProfile) {
                            navController.navigateSingleTopTab(AnlaRoutes.PROFILE)
                        }
                    }
                }
            }
        }
    }

    fun openPrivacyPolicyExternal() {
        openExternalPrivacyPolicy(
            context = context,
            onError = { viewModel.emitFeedback(it) }
        )
    }

    fun navigateToSingleTop(route: String) {
        viewModel.stopTts()
        navController.navigate(route) {
            launchSingleTop = true
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = {
            if (showBottomBar) {
                SnackbarHost(hostState = snackbarHostState)
            }
        },
        bottomBar = {
            if (showBottomBar) {
                AnlaBottomBar(
                    currentRoute = currentRoute,
                    onSelectTab = { tab ->
                        if (currentRoute != tab.route) {
                            viewModel.stopTts()
                            navController.navigateSingleTopTab(tab.route)
                        }
                    }
                )
            }
        }
    ) { innerPadding ->
        val tabContentModifier = if (showBottomBar) {
            Modifier.padding(bottom = innerPadding.calculateBottomPadding())
        } else {
            Modifier
        }

        NavHost(
            navController = navController,
            startDestination = AnlaRoutes.HOME,
            modifier = Modifier
                .fillMaxSize()
                .then(tabContentModifier)
        ) {
            composable(AnlaRoutes.HOME) {
                HomeScreen(
                    currentUser = currentUser,
                    quotaState = quotaState,
                    analysisState = analysisState,
                    entitlementState = entitlementQuotaState,
                    recentHistoryItems = recentHistoryItems,
                    onRetryQuota = { viewModel.refreshEntitlementAndQuota() },
                    onScanWithCamera = { onStartCameraScan(CaptureTarget.PRIMARY) },
                    onPickFromGallery = { onStartGalleryPick(CaptureTarget.PRIMARY) },
                    onPickFromFiles = { onStartFilePick(CaptureTarget.PRIMARY) },
                    onOpenComparison = {
                        viewModel.prepareComparisonWithCurrentDocument()
                        navigateToSingleTop(AnlaRoutes.COMPARISON)
                    },
                    onOpenAnalysisResult = { navigateToSingleTop(AnlaRoutes.ANALYSIS) },
                    onOpenHistoryItem = { historyId ->
                        navigateToSingleTop(AnlaRoutes.historyDetail(historyId))
                    },
                    onOpenAllDocuments = {
                        viewModel.stopTts()
                        navController.navigateSingleTopTab(AnlaRoutes.DOCUMENTS)
                    },
                    onOpenPremium = { navigateToSingleTop(AnlaRoutes.PREMIUM) },
                    onOpenSettings = { navigateToSingleTop(AnlaRoutes.SETTINGS) },
                    onOpenSignIn = {
                        viewModel.clearAuthMessages()
                        navigateToSingleTop(AnlaRoutes.LOGIN)
                    }
                )
            }

            composable(AnlaRoutes.SCAN) {
                ScanScreen(
                    quotaState = quotaState,
                    analysisState = analysisState,
                    entitlementState = entitlementQuotaState,
                    onRetryQuota = { viewModel.refreshEntitlementAndQuota() },
                    onScanWithCamera = { onStartCameraScan(CaptureTarget.PRIMARY) },
                    onPickFromGallery = { onStartGalleryPick(CaptureTarget.PRIMARY) },
                    onPickFromFiles = { onStartFilePick(CaptureTarget.PRIMARY) },
                    onOpenAnalysisResult = { navigateToSingleTop(AnlaRoutes.ANALYSIS) },
                    onOpenPremium = { navigateToSingleTop(AnlaRoutes.PREMIUM) },
                    onOpenSignIn = {
                        viewModel.clearAuthMessages()
                        navigateToSingleTop(AnlaRoutes.LOGIN)
                    }
                )
            }

            composable(AnlaRoutes.DOCUMENTS) {
                DocumentsScreen(
                    historyState = historyState,
                    analysisState = analysisState,
                    onSearchQueryChange = { viewModel.updateHistorySearchQuery(it) },
                    onSelectFilter = { viewModel.selectHistoryFilter(it) },
                    onClearFilters = { viewModel.clearHistoryFilters() },
                    onOpenHistoryItem = { historyId ->
                        navigateToSingleTop(AnlaRoutes.historyDetail(historyId))
                    },
                    onRequestDeleteItem = { viewModel.requestDeleteHistoryItem(it) },
                    onDismissDeleteDialog = { viewModel.dismissDeleteHistoryDialog() },
                    onConfirmDeleteItem = { viewModel.confirmDeleteHistoryItem() },
                    onRequestClearAll = { viewModel.requestClearAllHistory() },
                    onDismissClearAllDialog = { viewModel.dismissClearAllHistoryDialog() },
                    onConfirmClearAll = { viewModel.confirmClearAllHistory() },
                    onRetryLoad = { viewModel.retryLoadHistory() },
                    onNavigateToScan = { navController.navigateSingleTopTab(AnlaRoutes.SCAN) },
                    onOpenActiveAnalysis = { navigateToSingleTop(AnlaRoutes.ANALYSIS) }
                )
            }

            composable(
                route = AnlaRoutes.HISTORY_DETAIL,
                arguments = listOf(
                    navArgument(AnlaRoutes.HISTORY_DETAIL_ARG) {
                        type = NavType.LongType
                    }
                )
            ) { backStackEntry ->
                val historyId = backStackEntry.arguments?.getLong(AnlaRoutes.HISTORY_DETAIL_ARG) ?: -1L
                val itemFlow = remember(historyId) { viewModel.observeHistoryDetail(historyId) }
                val detailItem by itemFlow.collectAsStateWithLifecycle(initialValue = null)
                val detailRightsFlow = remember(detailItem?.documentHash) {
                    viewModel.observeDocumentFeatureRights(detailItem?.documentHash)
                }
                val detailFeatureRights by detailRightsFlow.collectAsStateWithLifecycle(
                    initialValue = com.nasrii0133.anla.quota.DocumentFeatureRightsSnapshot()
                )

                HistoryDetailScreen(
                    item = detailItem,
                    isLoading = false,
                    isExportingPdf = analysisState.isExportingPdf,
                    isDeleting = historyState.isDeleting,
                    ttsState = ttsState,
                    snackbarHostState = snackbarHostState,
                    onBack = {
                        viewModel.stopTts()
                        navController.popBackStack()
                    },
                    onDeleteItem = { viewModel.deleteHistoryItemFromDetail(it) },
                    onExportPdf = { prefix, title, content ->
                        onStartPdfExport(prefix, title, content)
                    },
                    onCopyText = { label, text, successMsg, emptyMsg ->
                        viewModel.copyToClipboard(label, text, successMsg, emptyMsg)
                    },
                    onSpeakTts = { targetId, text -> viewModel.speakText(targetId, text) },
                    onPauseTts = { viewModel.pauseTts() },
                    onResumeTts = { viewModel.resumeTts() },
                    onStopTts = { viewModel.stopTts() },
                    featureRightsSnapshot = detailFeatureRights,
                    aiMaintenanceActive = aiMaintenanceActive
                )
            }

            composable(AnlaRoutes.PROFILE) {
                ProfileScreen(
                    currentUser = currentUser,
                    quotaState = quotaState,
                    entitlementState = entitlementQuotaState,
                    onRetryQuota = { viewModel.refreshEntitlementAndQuota() },
                    authUiState = authUiState,
                    onOpenLogin = {
                        viewModel.clearAuthMessages()
                        navigateToSingleTop(AnlaRoutes.LOGIN)
                    },
                    onOpenRegister = {
                        viewModel.clearAuthMessages()
                        navigateToSingleTop(AnlaRoutes.REGISTER)
                    },
                    onGoogleSignIn = { viewModel.signInWithGoogle(context) },
                    onOpenEmailVerification = {
                        viewModel.clearAuthMessages()
                        navigateToSingleTop(AnlaRoutes.EMAIL_VERIFICATION)
                    },
                    onRefreshVerification = { viewModel.refreshEmailVerification() },
                    onSignOut = { viewModel.signOut() },
                    onDeleteAccount = { viewModel.deleteAccount() },
                    onReauthenticateEmailAndDelete = { password ->
                        viewModel.reauthenticateWithEmailAndDeleteAccount(password)
                    },
                    onReauthenticateGoogleAndDelete = {
                        viewModel.reauthenticateWithGoogleAndDeleteAccount(context)
                    },
                    onDismissReauthDialog = { viewModel.dismissReauthForDelete() },
                    onOpenPremium = { navigateToSingleTop(AnlaRoutes.PREMIUM) },
                    onOpenSettings = { navigateToSingleTop(AnlaRoutes.SETTINGS) },
                    onOpenPrivacyPolicy = { openPrivacyPolicyExternal() }
                )
            }

            composable(AnlaRoutes.ANALYSIS) {
                AnalysisResultScreen(
                    analysisState = analysisState,
                    ttsState = ttsState,
                    snackbarHostState = snackbarHostState,
                    onBack = {
                        viewModel.stopTts()
                        navController.popBackStack()
                    },
                    onNavigateToScan = {
                        viewModel.stopTts()
                        navController.navigateSingleTopTab(AnlaRoutes.SCAN)
                    },
                    onGenerateQuickSummary = { viewModel.generateQuickSummary() },
                    onRunGeminiAnalysis = { viewModel.runGeminiAnalysis() },
                    onOpenDocumentChat = {
                        if (analysisState.recognizedText.isNotBlank()) {
                            navigateToSingleTop(AnlaRoutes.DOCUMENT_CHAT)
                        }
                    },
                    onTransferToComparison = {
                        viewModel.prepareComparisonWithCurrentDocument()
                        navigateToSingleTop(AnlaRoutes.COMPARISON)
                    },
                    onExportPdf = { prefix, title, content ->
                        onStartPdfExport(prefix, title, content)
                    },
                    onCopyText = { label, text, successMsg, emptyMsg ->
                        viewModel.copyToClipboard(label, text, successMsg, emptyMsg)
                    },
                    onSpeakTts = { targetId, text -> viewModel.speakText(targetId, text) },
                    onPauseTts = { viewModel.pauseTts() },
                    onResumeTts = { viewModel.resumeTts() },
                    onStopTts = { viewModel.stopTts() },
                    onOpenPremium = { navigateToSingleTop(AnlaRoutes.PREMIUM) },
                    onDismissFifthScanPaywall = { viewModel.dismissFifthScanPaywallCard() },
                    featureRightsSnapshot = activeDocumentFeatureRights,
                    aiMaintenanceActive = aiMaintenanceActive,
                    isSignedIn = currentUser != null,
                    onOpenSignInForAi = {
                        viewModel.setReturnToAnalysisAfterAuth(true)
                        viewModel.clearAuthMessages()
                        navigateToSingleTop(AnlaRoutes.LOGIN)
                    }
                )
            }

            composable(AnlaRoutes.DOCUMENT_CHAT) {
                DocumentChatScreen(
                    documentName = analysisState.documentDisplayName,
                    chunkCount = analysisState.chunkCount,
                    messages = chatState.messages,
                    isLoading = chatState.isAnswering,
                    onSendQuestion = { question ->
                        viewModel.askDocumentQuestion(question, appendUserMessage = true)
                    },
                    onRetryQuestion = { question ->
                        viewModel.askDocumentQuestion(question, appendUserMessage = false)
                    },
                    onBack = { navController.popBackStack() }
                )
            }

            composable(AnlaRoutes.COMPARISON) {
                DocumentCompareScreen(
                    doc1 = comparisonState.doc1,
                    doc2 = comparisonState.doc2,
                    quotaState = quotaState,
                    entitlementState = entitlementQuotaState,
                    onRetryQuota = { viewModel.refreshEntitlementAndQuota() },
                    quotaNotice = analysisState.quotaNotice,
                    cameraNotice = analysisState.cameraNotice,
                    isComparing = comparisonState.isComparing,
                    comparisonError = comparisonState.error,
                    comparisonResult = comparisonState.result,
                    isExportingPdf = analysisState.isExportingPdf,
                    snackbarHostState = snackbarHostState,
                    onScanDoc1 = { onStartCameraScan(CaptureTarget.COMPARE_DOC_1) },
                    onPickDoc1 = { onStartGalleryPick(CaptureTarget.COMPARE_DOC_1) },
                    onPickFileDoc1 = { onStartFilePick(CaptureTarget.COMPARE_DOC_1) },
                    onScanDoc2 = { onStartCameraScan(CaptureTarget.COMPARE_DOC_2) },
                    onPickDoc2 = { onStartGalleryPick(CaptureTarget.COMPARE_DOC_2) },
                    onPickFileDoc2 = { onStartFilePick(CaptureTarget.COMPARE_DOC_2) },
                    onCompare = { viewModel.runDocumentComparison() },
                    onSavePdf = { result ->
                        val exportText = result.toExportableText(
                            document1Label = comparisonState.doc1.name.ifBlank { "Belge 1" },
                            document2Label = comparisonState.doc2.name.ifBlank { "Belge 2" }
                        )
                        onStartPdfExport(
                            "anla_karsilastirma",
                            "İki Belge Karşılaştırma Raporu",
                            exportText
                        )
                    },
                    onCopyAll = { result ->
                        val exportText = result.toExportableText(
                            document1Label = comparisonState.doc1.name.ifBlank { "Belge 1" },
                            document2Label = comparisonState.doc2.name.ifBlank { "Belge 2" }
                        )
                        viewModel.copyToClipboard(
                            label = "ANLA Karşılaştırma Raporu",
                            text = exportText,
                            successMessage = "Karşılaştırma sonucu panoya kopyalandı.",
                            emptyMessage = "Kopyalanacak karşılaştırma metni bulunamadı."
                        )
                    },
                    onOpenPremium = { navigateToSingleTop(AnlaRoutes.PREMIUM) },
                    onBack = { navController.popBackStack() }
                )
            }

            composable(AnlaRoutes.SETTINGS) {
                SettingsScreen(
                    themeMode = themeMode,
                    historyCount = historyState.totalCountForOwner,
                    isClearingHistory = historyState.isDeleting,
                    snackbarHostState = snackbarHostState,
                    onSelectThemeMode = { viewModel.setThemeMode(it) },
                    onClearAllHistory = { viewModel.confirmClearAllHistory() },
                    onOpenPrivacyPolicy = { openPrivacyPolicyExternal() },
                    onOpenInternalGatewayDiagnostics = if (BuildConfig.ENABLE_INTERNAL_GATEWAY_DIAGNOSTICS) {
                        { navigateToSingleTop(AnlaRoutes.INTERNAL_GATEWAY_DIAGNOSTICS) }
                    } else {
                        null
                    },
                    onBack = { navController.popBackStack() }
                )
            }

            if (BuildConfig.ENABLE_INTERNAL_GATEWAY_DIAGNOSTICS) {
                composable(AnlaRoutes.INTERNAL_GATEWAY_DIAGNOSTICS) {
                    InternalGatewayDiagnosticsScreen(
                        currentUid = currentUser?.uid,
                        onBack = { navController.popBackStack() }
                    )
                }
            }

            composable(AnlaRoutes.PREMIUM) {
                PremiumPlanScreen(
                    quotaState = quotaState,
                    entitlementState = entitlementQuotaState,
                    billingState = billingUiState,
                    isSignedIn = currentUser != null,
                    isAuthLoading = authUiState.isLoading,
                    pendingPurchaseTier = pendingPurchaseTier,
                    onLoadCatalog = { viewModel.loadSubscriptionCatalog() },
                    onPurchasePlan = { tier -> viewModel.purchaseSubscription(context, tier) },
                    onSignInWithGoogleForPurchase = { tier ->
                        viewModel.signInWithGoogleForPurchase(context, tier)
                    },
                    onSignInWithEmailForPurchase = { tier ->
                        viewModel.setPendingPurchaseTier(tier)
                        viewModel.clearAuthMessages()
                        navigateToSingleTop(AnlaRoutes.LOGIN)
                    },
                    onConsumePendingPurchase = { tier ->
                        viewModel.clearPendingPurchaseTier()
                        viewModel.purchaseSubscription(context, tier)
                    },
                    onRestorePurchases = { viewModel.restoreSubscriptions(userInitiated = true) },
                    onManageSubscriptions = {
                        openExternalUrl(
                            context = context,
                            url = viewModel.getSubscriptionManagementUrl(),
                            fallbackError = "Google Play abonelik yönetim ekranı açılamadı.",
                            onError = { viewModel.emitFeedback(it) }
                        )
                    },
                    onOpenSignIn = {
                        viewModel.clearAuthMessages()
                        navigateToSingleTop(AnlaRoutes.LOGIN)
                    },
                    onClearBillingFeedback = { viewModel.clearBillingFeedback() },
                    onBack = {
                        viewModel.clearPendingPurchaseTier()
                        navController.popBackStack()
                    }
                )
            }

            composable(AnlaRoutes.LOGIN) {
                AuthSignInScreen(
                    isLoading = authUiState.isLoading,
                    errorMessage = authUiState.errorMessage,
                    infoMessage = authUiState.infoMessage,
                    onGoogleSignIn = { viewModel.signInWithGoogle(context) },
                    onEmailSignIn = { email, password ->
                        viewModel.signInWithEmail(email, password)
                    },
                    onNavigateToSignUp = {
                        viewModel.clearAuthMessages()
                        navController.navigate(AnlaRoutes.REGISTER) {
                            launchSingleTop = true
                        }
                    },
                    onNavigateToForgotPassword = { prefill ->
                        viewModel.setForgotPasswordPrefillEmail(prefill)
                        navController.navigate(AnlaRoutes.FORGOT_PASSWORD) {
                            launchSingleTop = true
                        }
                    },
                    onContinueAsGuest = {
                        viewModel.setReturnToAnalysisAfterAuth(false)
                        viewModel.clearAuthMessages()
                        navController.popBackStack()
                    },
                    onBack = {
                        if (!authUiState.isLoading) {
                            viewModel.setReturnToAnalysisAfterAuth(false)
                            viewModel.clearAuthMessages()
                            navController.popBackStack()
                        }
                    }
                )
            }

            composable(AnlaRoutes.REGISTER) {
                AuthSignUpScreen(
                    isLoading = authUiState.isLoading,
                    errorMessage = authUiState.errorMessage,
                    infoMessage = authUiState.infoMessage,
                    onSignUp = { email, password, displayName ->
                        viewModel.signUpWithEmail(email, password, displayName)
                    },
                    onGoogleSignIn = { viewModel.signInWithGoogle(context) },
                    onOpenPrivacyPolicy = { openPrivacyPolicyExternal() },
                    onNavigateToSignIn = {
                        viewModel.clearAuthMessages()
                        if (!navController.popBackStack(AnlaRoutes.LOGIN, inclusive = false)) {
                            navController.navigate(AnlaRoutes.LOGIN) {
                                launchSingleTop = true
                            }
                        }
                    },
                    onBack = {
                        if (!authUiState.isLoading) {
                            viewModel.clearAuthMessages()
                            navController.popBackStack()
                        }
                    }
                )
            }

            composable(AnlaRoutes.FORGOT_PASSWORD) {
                AuthForgotPasswordScreen(
                    initialEmail = authUiState.forgotPasswordPrefillEmail,
                    isLoading = authUiState.isLoading,
                    errorMessage = authUiState.errorMessage,
                    successMessage = authUiState.infoMessage,
                    onSendResetEmail = { email -> viewModel.sendPasswordResetEmail(email) },
                    onBackToSignIn = {
                        if (!authUiState.isLoading) {
                            viewModel.clearAuthMessages()
                            navController.popBackStack()
                        }
                    }
                )
            }

            composable(AnlaRoutes.EMAIL_VERIFICATION) {
                val activeUser = currentUser
                if (activeUser == null) {
                    LaunchedEffect(Unit) {
                        navController.popBackStack()
                    }
                } else {
                    AuthEmailVerificationScreen(
                        user = activeUser,
                        isLoading = authUiState.isLoading,
                        errorMessage = authUiState.errorMessage,
                        infoMessage = authUiState.infoMessage,
                        onRefreshStatus = { viewModel.refreshEmailVerification() },
                        onResendVerification = { viewModel.resendEmailVerification() },
                        onContinueToApp = {
                            viewModel.clearAuthMessages()
                            if (viewModel.consumeReturnToAnalysisAfterAuth()) {
                                navController.navigate(AnlaRoutes.ANALYSIS) {
                                    popUpTo(AnlaRoutes.EMAIL_VERIFICATION) { inclusive = true }
                                    launchSingleTop = true
                                }
                            } else {
                                navController.popBackStack(
                                    route = AnlaRoutes.PROFILE,
                                    inclusive = false
                                ).let { popped ->
                                    if (!popped) {
                                        navController.navigateSingleTopTab(AnlaRoutes.PROFILE)
                                    }
                                }
                            }
                        },
                        onBack = {
                            if (!authUiState.isLoading) {
                                viewModel.clearAuthMessages()
                                navController.popBackStack()
                            }
                        }
                    )
                }
            }
        }
    }
}

fun NavHostController.navigateSingleTopTab(route: String) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id) {
            saveState = true
        }
        launchSingleTop = true
        restoreState = true
    }
}

private fun openExternalPrivacyPolicy(
    context: Context,
    onError: (String) -> Unit
) {
    openExternalUrl(
        context = context,
        url = ANLA_PRIVACY_POLICY_URL,
        fallbackError = "Gizlilik politikası bağlantısı açılamadı.",
        onError = onError
    )
}

private fun openExternalUrl(
    context: Context,
    url: String,
    fallbackError: String,
    onError: (String) -> Unit
) {
    try {
        val intent = Intent(Intent.ACTION_VIEW, url.toUri())
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        onError("Cihazda bağlantıyı açabilecek bir tarayıcı veya Google Play uygulaması bulunamadı.")
    } catch (_: Exception) {
        onError(fallbackError)
    }
}
