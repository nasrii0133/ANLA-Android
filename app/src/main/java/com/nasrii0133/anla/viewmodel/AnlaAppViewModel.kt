package com.nasrii0133.anla.viewmodel

import android.app.Application
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.nasrii0133.anla.analysis.AnalysisOutcome
import com.nasrii0133.anla.analysis.DocumentAnalysisResult
import com.nasrii0133.anla.analysis.GeminiDocumentAnalyzer
import com.nasrii0133.anla.analysis.OfflineRuleBasedAnalyzer
import com.nasrii0133.anla.gateway.AnlaGatewayProvider
import com.nasrii0133.anla.gateway.ConsumeDocumentFeatureRequest
import com.nasrii0133.anla.gateway.DeleteAccountGatewayResult
import com.nasrii0133.anla.gateway.FutureServerEntitlementRepository
import com.nasrii0133.anla.gateway.OperationId
import com.nasrii0133.anla.gateway.QuotaSyncingSecureAnalysisGateway
import com.nasrii0133.anla.gateway.SecureAnalysisGateway
import com.nasrii0133.anla.auth.AuthActionResult
import com.nasrii0133.anla.auth.AuthDeleteResult
import com.nasrii0133.anla.auth.AuthState
import com.nasrii0133.anla.auth.AuthUser
import com.nasrii0133.anla.auth.AuthUserActionResult
import com.nasrii0133.anla.auth.FirebaseAuthRepository
import com.nasrii0133.anla.auth.GoogleAuthPipeline
import com.nasrii0133.anla.auth.GoogleAuthPipelineOutcome
import com.nasrii0133.anla.auth.GoogleSignInCredentialResult
import com.nasrii0133.anla.auth.GoogleSignInHelper
import com.nasrii0133.anla.auth.GoogleSignInHelper.findActivityOrNull
import com.nasrii0133.anla.billing.BillingUiState
import com.nasrii0133.anla.billing.GooglePlayBillingClientGateway
import com.nasrii0133.anla.billing.SubscriptionPurchaseCoordinator
import com.nasrii0133.anla.subscription.PlanTier
import com.nasrii0133.anla.compare.CompareDocumentSlot
import com.nasrii0133.anla.compare.DocumentComparisonOutcome
import com.nasrii0133.anla.compare.DocumentComparisonResult
import com.nasrii0133.anla.compare.DocumentComparisonService
import com.nasrii0133.anla.document.DocumentErrorReason
import com.nasrii0133.anla.document.DocumentProcessingResult
import com.nasrii0133.anla.document.DocumentProcessorRegistry
import com.nasrii0133.anla.document.DocumentSource
import com.nasrii0133.anla.document.DocumentType
import com.nasrii0133.anla.document.DocumentValidationResult
import com.nasrii0133.anla.document.DocumentValidator
import com.nasrii0133.anla.document.ExtractionMethod
import com.nasrii0133.anla.document.SelectedDocument
import com.nasrii0133.anla.export.ClipboardHelper
import com.nasrii0133.anla.export.DocumentPdfExporter
import com.nasrii0133.anla.export.PdfExportResult
import com.nasrii0133.anla.history.DocumentHistoryItem
import com.nasrii0133.anla.history.DocumentHistoryRepository
import com.nasrii0133.anla.history.HistoryAnalysisStatus
import com.nasrii0133.anla.history.HistoryDeleteResult
import com.nasrii0133.anla.history.HistoryDocumentFilter
import com.nasrii0133.anla.history.HistoryOwnerScope
import com.nasrii0133.anla.history.HistorySaveInput
import com.nasrii0133.anla.history.HistorySaveResult
import com.nasrii0133.anla.history.HistoryUiState
import com.nasrii0133.anla.history.RoomDocumentHistoryRepository
import com.nasrii0133.anla.media.ImageFileValidator
import com.nasrii0133.anla.media.ImageValidationResult
import com.nasrii0133.anla.quota.DocumentFeatureRightsSnapshot
import com.nasrii0133.anla.quota.DocumentFeatureType
import com.nasrii0133.anla.quota.DocumentFingerprint
import com.nasrii0133.anla.quota.DocumentIdentityResolver
import com.nasrii0133.anla.quota.DocumentQuotaManager
import com.nasrii0133.anla.quota.DocumentQuotaState
import com.nasrii0133.anla.quota.DocumentRightsRepository
import com.nasrii0133.anla.quota.FeatureConsumeOutcome
import com.nasrii0133.anla.quota.QuotaCommitResult
import com.nasrii0133.anla.quota.SavedDocumentQaRecord
import com.nasrii0133.anla.subscription.EntitlementQuotaUiState
import com.nasrii0133.anla.subscription.EntitlementRepository
import com.nasrii0133.anla.subscription.ProcessingCompletionOutcome
import com.nasrii0133.anla.subscription.QuotaDecision
import com.nasrii0133.anla.subscription.QuotaEntitlementCoordinator
import com.nasrii0133.anla.subscription.QuotaPolicyEvaluator
import com.nasrii0133.anla.rag.DocumentChatMessage
import com.nasrii0133.anla.rag.DocumentChunker
import com.nasrii0133.anla.rag.DocumentQaService
import com.nasrii0133.anla.rag.RagAnswerOutcome
import com.nasrii0133.anla.settings.AppThemeMode
import com.nasrii0133.anla.settings.PickerDisclosureState
import com.nasrii0133.anla.settings.ThemePreferenceRepository
import com.nasrii0133.anla.telemetry.AnlaTelemetry
import com.nasrii0133.anla.telemetry.AnlaTelemetryEvent
import com.nasrii0133.anla.tts.TtsUiState
import com.nasrii0133.anla.tts.TurkishTtsController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

enum class CaptureTarget {
    PRIMARY,
    COMPARE_DOC_1,
    COMPARE_DOC_2
}

data class PendingPdfExport(
    val title: String,
    val content: String,
    val documentId: String? = null,
    val trackFeatureConsumption: Boolean = false
)

data class AnalysisUiState(
    val documentDisplayName: String = "Yüklenen Belge",
    val documentHash: String? = null,
    val documentMimeType: String? = null,
    val documentSource: DocumentSource? = null,
    val documentType: DocumentType? = null,
    val extractionMethod: ExtractionMethod? = null,
    val pageCount: Int? = null,
    val fileSizeBytes: Long? = null,
    val processingWarnings: List<String> = emptyList(),
    val processingProgress: String = "",
    val aiProgress: String = "",
    val recognizedText: String = "",
    val chunkCount: Int = 0,
    val summaryText: String = "",
    val status: String = "",
    val isProcessingOcr: Boolean = false,
    val isAnalyzingAi: Boolean = false,
    val aiResult: DocumentAnalysisResult? = null,
    val aiError: String? = null,
    val cameraNotice: String? = null,
    val quotaNotice: String? = null,
    val pageLimitExceededMessage: String? = null,
    val pageLimitActualPages: Int? = null,
    val pageLimitAllowedPages: Int? = null,
    val showFifthScanPaywallCard: Boolean = false,
    val isExportingPdf: Boolean = false
) {
    val hasActiveDocument: Boolean
        get() = recognizedText.isNotBlank() || isProcessingOcr

    val formattedTypeSummary: String
        get() {
            val base = documentType?.turkishLabel ?: "Belge"
            val pages = pageCount
            return if (pages != null && pages > 0 && documentType == DocumentType.PDF) {
                "$base • $pages sayfa"
            } else {
                base
            }
        }
}

data class ChatUiState(
    val messages: List<DocumentChatMessage> = emptyList(),
    val isAnswering: Boolean = false
)

data class ComparisonUiState(
    val doc1: CompareDocumentSlot = CompareDocumentSlot(),
    val doc2: CompareDocumentSlot = CompareDocumentSlot(),
    val result: DocumentComparisonResult? = null,
    val error: String? = null,
    val isComparing: Boolean = false
)

data class AuthUiState(
    val isLoading: Boolean = false,
    val isDeletingAccount: Boolean = false,
    val requiresReauthForDelete: Boolean = false,
    val errorMessage: String? = null,
    val infoMessage: String? = null,
    val forgotPasswordPrefillEmail: String = ""
)

sealed interface AnlaUiEvent {
    data class ShowFeedback(val message: String) : AnlaUiEvent
    data object NavigateToAnalysis : AnlaUiEvent
    data object NavigateToPremium : AnlaUiEvent
    data class NavigateToPremiumAfterAuth(val selectedTier: PlanTier) : AnlaUiEvent
    data object NavigateToAnalysisAfterAuth : AnlaUiEvent
    data object NavigateBackFromHistoryDetail : AnlaUiEvent
    data object NavigateAfterAuthSuccess : AnlaUiEvent
    data object NavigateToEmailVerification : AnlaUiEvent
    data object NavigateAfterSignOut : AnlaUiEvent
    data object NavigateAfterAccountDeleted : AnlaUiEvent
}

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class AnlaAppViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext: Context = application.applicationContext

    private val offlineAnalyzer = OfflineRuleBasedAnalyzer()
    private val processorRegistry = DocumentProcessorRegistry()
    private val quotaManager = DocumentQuotaManager.create(appContext)
    private val documentRightsRepository = DocumentRightsRepository.create(appContext)
    private val rawServerGateway: SecureAnalysisGateway = AnlaGatewayProvider.createDefaultGateway()
    private val serverEntitlementRepository = FutureServerEntitlementRepository(
        gatewayProvider = { rawServerGateway },
        localFreeUsedProvider = { quotaManager.getCurrentState().usedDocuments },
        onServerSnapshotSynced = { uid, snapshot ->
            documentRightsRepository.syncFromServerSnapshot(
                ownerScope = HistoryOwnerScope.fromUid(uid),
                knownFingerprints = snapshot.knownDocumentFingerprints,
                serverFeatureRights = snapshot.documentFeatureRights
            )
        }
    )
    private val secureAnalysisGateway: SecureAnalysisGateway = QuotaSyncingSecureAnalysisGateway(
        delegate = rawServerGateway,
        onQuotaSnapshot = { snapshot ->
            serverEntitlementRepository.applyServerQuotaSnapshot(snapshot)
        }
    )
    private val geminiAnalyzer = GeminiDocumentAnalyzer(gateway = secureAnalysisGateway)
    private val documentQaService = DocumentQaService(gateway = secureAnalysisGateway)
    private val comparisonService = DocumentComparisonService(gateway = secureAnalysisGateway)
    private val entitlementRepository: EntitlementRepository = serverEntitlementRepository
    private val quotaPolicyEvaluator = QuotaPolicyEvaluator()
    private val historyRepository: DocumentHistoryRepository = RoomDocumentHistoryRepository.create(appContext)
    private val authRepository = FirebaseAuthRepository.create()
    private val themeRepository = ThemePreferenceRepository.create(appContext)
    private val ttsController = TurkishTtsController(appContext)

    val themeMode: StateFlow<AppThemeMode> = themeRepository.themeModeFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = AppThemeMode.SYSTEM
        )

    val pickerDisclosureState: StateFlow<PickerDisclosureState> = themeRepository.pickerDisclosureFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = PickerDisclosureState()
        )

    val ttsState: StateFlow<TtsUiState> = ttsController.uiState

    private val refreshedAuthUser = MutableStateFlow<AuthUser?>(null)

    val authState: StateFlow<AuthState> = authRepository.authState
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = authRepository.getCurrentUser()
                ?.let { AuthState.Authenticated(it) }
                ?: AuthState.SignedOut
        )

    val currentAuthUser: StateFlow<AuthUser?> = combine(authState, refreshedAuthUser) { state, overrideUser ->
        val observed = (state as? AuthState.Authenticated)?.user
        when {
            observed == null -> null
            overrideUser?.uid == observed.uid -> overrideUser
            else -> observed
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = authRepository.getCurrentUser()
    )

    private val quotaEntitlementCoordinator = QuotaEntitlementCoordinator(
        quotaManager = quotaManager,
        entitlementRepository = entitlementRepository,
        authUserIdFlow = currentAuthUser.map { it?.uid },
        scope = viewModelScope,
        policyEvaluator = quotaPolicyEvaluator,
        documentRightsRepository = documentRightsRepository,
        documentScanRegistrar = { request -> secureAnalysisGateway.registerDocumentScan(request) },
        requireAuthenticatedAccountForRealScans = false
    )

    private val billingClientGateway = GooglePlayBillingClientGateway(appContext)
    private val subscriptionPurchaseCoordinator = SubscriptionPurchaseCoordinator(
        billingGateway = billingClientGateway,
        verifyPurchaseOnServer = { request -> secureAnalysisGateway.verifyGooglePlayPurchase(request) },
        refreshEntitlementFromServer = { quotaEntitlementCoordinator.refresh() },
        currentEntitlementProvider = { entitlementRepository.getCurrentEntitlement(currentAuthUser.value?.uid) },
        authUserIdFlow = currentAuthUser.map { it?.uid },
        packageName = appContext.packageName,
        scope = viewModelScope,
        policyEvaluator = quotaPolicyEvaluator
    )

    val billingUiState: StateFlow<BillingUiState> = subscriptionPurchaseCoordinator.uiState

    val quotaState: StateFlow<DocumentQuotaState> = quotaEntitlementCoordinator.quotaState

    val entitlementQuotaState: StateFlow<EntitlementQuotaUiState> = quotaEntitlementCoordinator.uiState

    val aiMaintenanceActive: StateFlow<Boolean> = currentAuthUser
        .map { it?.uid }
        .distinctUntilChanged()
        .flatMapLatest { uid ->
            if (uid.isNullOrBlank()) {
                kotlinx.coroutines.flow.flowOf(false)
            } else {
                serverEntitlementRepository.observeRemoteQuotaSnapshot(uid).map { snapshot ->
                    snapshot?.let { !it.aiEnabled } ?: false
                }
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = false
        )

    val activeOwnerScope: StateFlow<String> = currentAuthUser
        .map { HistoryOwnerScope.fromUid(it?.uid) }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = HistoryOwnerScope.fromUid(authRepository.getCurrentUser()?.uid)
        )

    private val historySearchQuery = MutableStateFlow("")
    private val historySelectedFilter = MutableStateFlow(HistoryDocumentFilter.ALL)
    private val historyRetryTrigger = MutableStateFlow(0)
    private val historyPendingDelete = MutableStateFlow<DocumentHistoryItem?>(null)
    private val historyShowClearAllDialog = MutableStateFlow(false)
    private val historyIsDeleting = MutableStateFlow(false)

    private val debouncedSearchQuery: Flow<String> = historySearchQuery
        .debounce { query -> if (query.isBlank()) 0L else 180L }
        .distinctUntilChanged()

    private data class HistoryQueryResult(
        val ownerScope: String,
        val items: List<DocumentHistoryItem> = emptyList(),
        val totalCount: Int = 0,
        val isLoading: Boolean = false,
        val errorMessage: String? = null
    )

    private val historyQueryState: StateFlow<HistoryQueryResult> = combine(
        activeOwnerScope,
        debouncedSearchQuery,
        historySelectedFilter,
        historyRetryTrigger
    ) { scope, query, filter, _ ->
        Triple(scope, query, filter)
    }.flatMapLatest { (scope, query, filter) ->
        combine(
            historyRepository.observeHistory(scope, query, filter),
            historyRepository.observeTotalCount(scope)
        ) { items, totalCount ->
            HistoryQueryResult(
                ownerScope = scope,
                items = items,
                totalCount = totalCount,
                isLoading = false,
                errorMessage = null
            )
        }.catch {
            emit(
                HistoryQueryResult(
                    ownerScope = scope,
                    items = emptyList(),
                    totalCount = 0,
                    isLoading = false,
                    errorMessage = "Yerel belge geçmişi okunurken bir hata oluştu."
                )
            )
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = HistoryQueryResult(
            ownerScope = HistoryOwnerScope.fromUid(authRepository.getCurrentUser()?.uid),
            isLoading = true
        )
    )

    private val historyDialogControls: Flow<Triple<DocumentHistoryItem?, Boolean, Boolean>> = combine(
        historyPendingDelete,
        historyShowClearAllDialog,
        historyIsDeleting
    ) { pendingDelete, showClearAll, isDeleting ->
        Triple(pendingDelete, showClearAll, isDeleting)
    }

    val historyState: StateFlow<HistoryUiState> = combine(
        historyQueryState,
        historySearchQuery,
        historySelectedFilter,
        historyDialogControls
    ) { queryResult, rawQuery, filter, dialogs ->
        HistoryUiState(
            isLoading = queryResult.isLoading,
            ownerScope = queryResult.ownerScope,
            items = queryResult.items,
            totalCountForOwner = queryResult.totalCount,
            searchQuery = rawQuery,
            selectedFilter = filter,
            errorMessage = queryResult.errorMessage,
            pendingDeleteItem = dialogs.first,
            showClearAllDialog = dialogs.second,
            isDeleting = dialogs.third
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = HistoryUiState(
            isLoading = true,
            ownerScope = HistoryOwnerScope.fromUid(authRepository.getCurrentUser()?.uid)
        )
    )

    val recentHistoryItems: StateFlow<List<DocumentHistoryItem>> = activeOwnerScope
        .flatMapLatest { scope ->
            historyRepository.observeHistory(scope)
                .map { items -> items.take(3) }
                .catch { emit(emptyList()) }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = emptyList()
        )

    private var lastSavedAiRequestId: Long = -1L

    private val _analysisState = MutableStateFlow(AnalysisUiState())
    val analysisState: StateFlow<AnalysisUiState> = _analysisState.asStateFlow()

    val activeDocumentFeatureRights: StateFlow<DocumentFeatureRightsSnapshot> = combine(
        activeOwnerScope,
        _analysisState.map { it.documentHash }.distinctUntilChanged()
    ) { scope, docHash ->
        scope to docHash
    }.flatMapLatest { (scope, docHash) ->
        documentRightsRepository.observeDocumentRights(scope, docHash)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = DocumentFeatureRightsSnapshot()
    )

    private val _chatState = MutableStateFlow(ChatUiState())
    val chatState: StateFlow<ChatUiState> = _chatState.asStateFlow()

    private val _comparisonState = MutableStateFlow(ComparisonUiState())
    val comparisonState: StateFlow<ComparisonUiState> = _comparisonState.asStateFlow()

    private val _authUiState = MutableStateFlow(AuthUiState())
    val authUiState: StateFlow<AuthUiState> = _authUiState.asStateFlow()

    private val _pendingPurchaseTier = MutableStateFlow<PlanTier?>(null)
    val pendingPurchaseTier: StateFlow<PlanTier?> = _pendingPurchaseTier.asStateFlow()

    private val _returnToAnalysisAfterAuth = MutableStateFlow(false)
    val returnToAnalysisAfterAuth: StateFlow<Boolean> = _returnToAnalysisAfterAuth.asStateFlow()

    // Tek seferlik navigasyon ve geri bildirim olayları için tamponlu Channel:
    // Activity yeniden oluşturma / Compose recomposition sırasında toplayıcı geçici olarak
    // ayrıldığında dahi NavigateAfterAuthSuccess gibi kritik olayların kaybolmasını önler.
    private val _events = Channel<AnlaUiEvent>(capacity = Channel.BUFFERED)
    val events: Flow<AnlaUiEvent> = _events.receiveAsFlow()

    var pendingPdfExport: PendingPdfExport? = null
        private set

    private var activeOcrRequestId: Long = 0L
    private var primaryOcrJob: Job? = null
    private var activeAiRequestId: Long = 0L
    private var aiJob: Job? = null
    private var activeChatSessionId: Long = 0L
    private var chatJob: Job? = null
    private var nextChatMessageId: Long = 1L

    private var activeCompareDoc1OcrId: Long = 0L
    private var activeCompareDoc2OcrId: Long = 0L
    private var compareDoc1Job: Job? = null
    private var compareDoc2Job: Job? = null
    private var activeCompareRequestId: Long = 0L
    private var compareJob: Job? = null

    init {
        AnlaTelemetry.record(
            event = AnlaTelemetryEvent.APP_OPENED,
            params = mapOf("isSignedIn" to (authRepository.getCurrentUser() != null))
        )
        cleanupStaleTempCacheFiles()
    }

    private fun cleanupStaleTempCacheFiles() {
        viewModelScope.launch(Dispatchers.IO) {
            val cutoffMs = System.currentTimeMillis() - 60L * 60L * 1000L
            listOf("pdf_input", "camera").forEach { subDirName ->
                try {
                    val dir = File(appContext.cacheDir, subDirName)
                    if (dir.exists() && dir.isDirectory) {
                        dir.listFiles()?.forEach { file ->
                            if (file.isFile && file.lastModified() < cutoffMs) {
                                file.delete()
                            }
                        }
                    }
                } catch (_: Exception) {
                    // Önbellek temizliği başarısız olursa açılışı etkileme.
                }
            }
        }
    }

    fun setThemeMode(mode: AppThemeMode) {
        viewModelScope.launch {
            themeRepository.setThemeMode(mode)
        }
    }

    fun markPhotoPickerInfoSeen() {
        viewModelScope.launch {
            themeRepository.markPhotoPickerInfoSeen()
        }
    }

    fun markFilePickerInfoSeen() {
        viewModelScope.launch {
            themeRepository.markFilePickerInfoSeen()
        }
    }

    fun dismissFifthScanPaywallCard() {
        _analysisState.update { it.copy(showFifthScanPaywallCard = false) }
    }

    fun setPendingPurchaseTier(tier: PlanTier?) {
        _pendingPurchaseTier.value = tier
    }

    fun clearPendingPurchaseTier() {
        _pendingPurchaseTier.value = null
    }

    fun setReturnToAnalysisAfterAuth(enabled: Boolean) {
        _returnToAnalysisAfterAuth.value = enabled
        if (enabled) {
            AnlaTelemetry.record(
                event = AnlaTelemetryEvent.GUEST_LOGIN_REQUESTED,
                params = mapOf("source" to "analysis_ai_error")
            )
        }
    }

    /**
     * Misafir -> Giriş -> Aynı Belgeye Dönüş bayrağını tek seferlik tüketir.
     * - OS process death sonrasında bellekte belge kalmadıysa güvenli biçimde false döner (boş ekrana atlamaz).
     * - Eski misafir AI hata mesajını temizler ancak kullanıcı onayı olmadan ASLA otomatik Gemini çağrısı başlatmaz.
     */
    fun consumeReturnToAnalysisAfterAuth(): Boolean {
        val requested = _returnToAnalysisAfterAuth.value
        _returnToAnalysisAfterAuth.value = false
        if (!requested) return false
        _analysisState.update { it.copy(aiError = null) }
        return _analysisState.value.recognizedText.isNotBlank()
    }

    fun signInWithGoogleForPurchase(activityContext: Context, targetTier: PlanTier) {
        _pendingPurchaseTier.value = targetTier
        signInWithGoogle(activityContext)
    }

    fun emitFeedback(message: String) {
        _events.trySend(AnlaUiEvent.ShowFeedback(message))
    }

    fun setCameraNotice(message: String?) {
        _analysisState.update { it.copy(cameraNotice = message) }
    }

    fun clearQuotaNotice() {
        quotaEntitlementCoordinator.clearDecisionMessage()
        _analysisState.update { it.copy(quotaNotice = null) }
    }

    fun refreshEntitlementAndQuota() {
        quotaEntitlementCoordinator.refresh()
    }

    fun loadSubscriptionCatalog() {
        AnlaTelemetry.record(
            event = AnlaTelemetryEvent.SUBSCRIPTION_SCREEN_OPENED,
            params = mapOf(
                "isSignedIn" to (currentAuthUser.value != null),
                "planTier" to entitlementQuotaState.value.activePlan.name
            )
        )
        viewModelScope.launch {
            subscriptionPurchaseCoordinator.loadSubscriptionCatalog()
            if (currentAuthUser.value != null) {
                subscriptionPurchaseCoordinator.syncPurchasesIfStale()
            }
        }
    }

    fun purchaseSubscription(activityContext: Context, targetTier: PlanTier) {
        val activity = activityContext.findActivityOrNull()
        if (activity == null) {
            emitFeedback("Google Play satın alma ekranı için geçerli uygulama penceresi bulunamadı.")
            return
        }
        AnlaTelemetry.record(
            event = AnlaTelemetryEvent.PURCHASE_STARTED,
            params = mapOf("productId" to (targetTier.googlePlayProductId ?: targetTier.name))
        )
        viewModelScope.launch {
            subscriptionPurchaseCoordinator.startSubscriptionPurchase(activity, targetTier)
        }
    }

    fun restoreSubscriptions(userInitiated: Boolean = true) {
        viewModelScope.launch {
            subscriptionPurchaseCoordinator.restorePurchases(userInitiated = userInitiated)
        }
    }

    fun clearBillingFeedback() {
        subscriptionPurchaseCoordinator.clearPurchaseFeedback()
    }

    fun getSubscriptionManagementUrl(): String {
        val activeProductId = billingUiState.value.activePlayProductId
            ?: entitlementQuotaState.value.activePlan.googlePlayProductId
        return subscriptionPurchaseCoordinator.buildManageSubscriptionUrl(activeProductId)
    }

    fun onActivityResumed() {
        if (currentAuthUser.value != null) {
            quotaEntitlementCoordinator.refreshIfStale()
            subscriptionPurchaseCoordinator.syncPurchasesIfStale()
        }
    }

    suspend fun canStartCameraCapture(): Boolean {
        val allowed = quotaEntitlementCoordinator.canStartCameraCapture()
        if (!allowed) {
            val latestQuota = quotaManager.getCurrentState()
            val message = quotaEntitlementCoordinator.uiState.value.lastDecisionMessage
                ?: "Ücretsiz ${latestQuota.maxFreeDocuments} belge hakkınız doldu. Planları inceleyebilirsiniz."
            _analysisState.update { it.copy(quotaNotice = message) }
            if (entitlementQuotaState.value.isQuotaExhausted) {
                _events.trySend(AnlaUiEvent.NavigateToPremium)
            }
            return false
        }
        _analysisState.update { it.copy(quotaNotice = null) }
        return true
    }

    fun preparePdfExport(
        title: String,
        content: String,
        documentId: String? = _analysisState.value.documentHash,
        trackFeatureConsumption: Boolean = true
    ): Boolean {
        if (_analysisState.value.isExportingPdf) return false
        if (content.isBlank()) {
            emitFeedback("Kaydedilecek metin bulunamadı.")
            return false
        }
        val cleanDocId = documentId?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        if (trackFeatureConsumption && cleanDocId != null) {
            val currentRight = activeDocumentFeatureRights.value
                .takeIf { it.documentId == cleanDocId }
                ?.rightFor(DocumentFeatureType.PDF_EXPORT)
            if (currentRight?.isUsed == true) {
                emitFeedback("Bu belge için PDF'e dönüştürme hakkı (1/1) daha önce kullanıldı.")
                return false
            }
        }
        pendingPdfExport = PendingPdfExport(
            title = title,
            content = content,
            documentId = cleanDocId,
            trackFeatureConsumption = trackFeatureConsumption
        )
        return true
    }

    fun clearPendingPdfExport() {
        pendingPdfExport = null
    }

    fun completePdfExport(uri: Uri?) {
        val exportRequest = pendingPdfExport
        pendingPdfExport = null

        if (uri == null) {
            emitFeedback("PDF kaydetme iptal edildi; hakkın korunuyor.")
            return
        }
        if (exportRequest == null || exportRequest.content.isBlank()) {
            emitFeedback("Kaydedilecek metin bulunamadı.")
            return
        }

        _analysisState.update { it.copy(isExportingPdf = true) }
        viewModelScope.launch {
            try {
                when (
                    val result = DocumentPdfExporter.exportToUri(
                        context = appContext,
                        uri = uri,
                        title = exportRequest.title,
                        content = exportRequest.content
                    )
                ) {
                    is PdfExportResult.Success -> {
                        val docId = exportRequest.documentId
                        if (exportRequest.trackFeatureConsumption && !docId.isNullOrBlank()) {
                            val scope = activeOwnerScope.value
                            val consumed = documentRightsRepository.tryConsumeFeature(
                                ownerScope = scope,
                                canonicalDocumentId = docId,
                                feature = DocumentFeatureType.PDF_EXPORT
                            )
                            if (consumed is FeatureConsumeOutcome.Consumed && currentAuthUser.value != null) {
                                syncLocalFeatureConsumptionToServer(docId, DocumentFeatureType.PDF_EXPORT)
                            }
                        }
                        val pageLabel = if (result.pageCount == 1) "1 sayfa" else "${result.pageCount} sayfa"
                        emitFeedback("PDF başarıyla kaydedildi ($pageLabel).")
                    }

                    is PdfExportResult.Error -> {
                        emitFeedback("${result.message} Hakkın korunuyor.")
                    }
                }
            } finally {
                _analysisState.update { it.copy(isExportingPdf = false) }
            }
        }
    }

    fun copyToClipboard(label: String, text: String, successMessage: String, emptyMessage: String) {
        val copied = ClipboardHelper.copyText(
            context = appContext,
            label = label,
            text = text
        )
        emitFeedback(if (copied) successMessage else emptyMessage)
    }

    fun speakText(targetId: String, text: String) {
        ttsController.speak(targetId, text)
    }

    fun pauseTts() {
        ttsController.pause()
    }

    fun resumeTts() {
        ttsController.resume()
    }

    fun stopTts() {
        ttsController.stop()
    }

    fun onActivityStopped() {
        ttsController.pause()
    }

    fun processDocumentUri(
        uri: Uri,
        source: DocumentSource,
        sourceLabel: String? = null,
        onFinished: (() -> Unit)? = null
    ) {
        val ocrRequestId = activeOcrRequestId + 1
        activeOcrRequestId = ocrRequestId
        primaryOcrJob?.cancel()

        primaryOcrJob = viewModelScope.launch {
            val scanStartMs = System.currentTimeMillis()
            AnlaTelemetry.record(
                event = AnlaTelemetryEvent.DOCUMENT_SCAN_STARTED,
                params = mapOf(
                    "source" to source.name,
                    "isSignedIn" to (currentAuthUser.value != null)
                )
            )
            try {
                val displayName = sourceLabel ?: resolveDocumentDisplayName(appContext, uri)
                val mimeType = resolveMimeType(appContext, uri)

                val validation = DocumentValidator.validateDocumentUri(
                    context = appContext,
                    uri = uri,
                    displayName = displayName,
                    reportedMimeType = mimeType
                )
                val validDoc = when (validation) {
                    is DocumentValidationResult.Invalid -> {
                        if (activeOcrRequestId == ocrRequestId) {
                            _analysisState.update {
                                it.copy(
                                    status = validation.message,
                                    cameraNotice = null,
                                    isProcessingOcr = false,
                                    processingProgress = ""
                                )
                            }
                            emitFeedback(validation.message)
                        }
                        onFinished?.invoke()
                        return@launch
                    }

                    is DocumentValidationResult.Valid -> validation
                }

                val docType = validDoc.resolvedType
                if (docType.isImage) {
                    when (val imgCheck = ImageFileValidator.validateImageUri(appContext, uri)) {
                        is ImageValidationResult.Invalid -> {
                            if (activeOcrRequestId == ocrRequestId) {
                                _analysisState.update {
                                    it.copy(
                                        status = imgCheck.message,
                                        isProcessingOcr = false,
                                        processingProgress = ""
                                    )
                                }
                                emitFeedback(imgCheck.message)
                            }
                            onFinished?.invoke()
                            return@launch
                        }

                        is ImageValidationResult.Valid -> Unit
                    }
                }

                if (activeOcrRequestId != ocrRequestId) {
                    onFinished?.invoke()
                    return@launch
                }

                val fileHash = DocumentFingerprint.sha256FromUri(appContext, uri)
                if (activeOcrRequestId != ocrRequestId) {
                    onFinished?.invoke()
                    return@launch
                }

                if (fileHash == null) {
                    val err = "Belge açılamadı veya dosya içeriği boş. Hakkın korunuyor."
                    _analysisState.update { it.copy(status = err, isProcessingOcr = false) }
                    emitFeedback(err)
                    onFinished?.invoke()
                    return@launch
                }

                // Ön kontrol: Üyelik / hesap geçerliliği kontrolü (0/5 durumunda aynı belge metin
                // parmak iziyle tanınabilmesi için çıkarım sonrası kesin karar verilir).
                when (val preDecision = quotaEntitlementCoordinator.evaluateDocumentAccess(fileHash, fileHash = fileHash)) {
                    is QuotaDecision.InvalidRequest -> {
                        _analysisState.update { it.copy(status = preDecision.reason) }
                        onFinished?.invoke()
                        return@launch
                    }

                    is QuotaDecision.AccountRequired -> {
                        val msg = QuotaEntitlementCoordinator.GUEST_SIGN_IN_REQUIRED_MESSAGE
                        _analysisState.update { it.copy(quotaNotice = msg) }
                        emitFeedback(msg)
                        onFinished?.invoke()
                        return@launch
                    }

                    is QuotaDecision.EntitlementExpired -> {
                        _analysisState.update { it.copy(quotaNotice = "Üyelik süreniz dolduğu için ücretsiz plan sınırları geçerlidir.") }
                        onFinished?.invoke()
                        return@launch
                    }

                    is QuotaDecision.RateLimited -> {
                        _analysisState.update { it.copy(quotaNotice = preDecision.reason) }
                        onFinished?.invoke()
                        return@launch
                    }

                    is QuotaDecision.LimitReached,
                    is QuotaDecision.TemporarilyUnavailable,
                    is QuotaDecision.Allowed,
                    is QuotaDecision.AlreadyCounted -> {
                        _analysisState.update { it.copy(quotaNotice = null) }
                    }
                }

                if (activeOcrRequestId != ocrRequestId) {
                    onFinished?.invoke()
                    return@launch
                }

                // Önceki AI, sohbet ve TTS işlemlerini temizle
                activeAiRequestId += 1
                aiJob?.cancel()
                aiJob = null
                activeChatSessionId += 1
                chatJob?.cancel()
                chatJob = null
                _chatState.value = ChatUiState()
                ttsController.stop()

                val initialProgress = "Belge okunuyor…"

                _analysisState.update {
                    it.copy(
                        documentDisplayName = displayName,
                        documentHash = fileHash,
                        documentMimeType = mimeType,
                        documentSource = source,
                        documentType = docType,
                        extractionMethod = null,
                        pageCount = null,
                        fileSizeBytes = validDoc.fileSizeBytes,
                        processingWarnings = emptyList(),
                        processingProgress = initialProgress,
                        aiProgress = "",
                        recognizedText = "",
                        chunkCount = 0,
                        summaryText = "",
                        status = initialProgress,
                        isProcessingOcr = true,
                        isAnalyzingAi = false,
                        aiResult = null,
                        aiError = null,
                        cameraNotice = null,
                        quotaNotice = null,
                        pageLimitExceededMessage = null,
                        pageLimitActualPages = null,
                        pageLimitAllowedPages = null,
                        showFifthScanPaywallCard = false
                    )
                }
                _events.trySend(AnlaUiEvent.NavigateToAnalysis)

                val selectedDocument = SelectedDocument(
                    uri = uri,
                    displayName = displayName,
                    mimeType = mimeType,
                    type = docType,
                    source = source,
                    fileSizeBytes = validDoc.fileSizeBytes
                )

                val planMaxPages = entitlementQuotaState.value.maxPagesPerDocument
                val result = processorRegistry.process(
                    context = appContext,
                    document = selectedDocument,
                    maxPageLimit = planMaxPages,
                    onProgress = { progressText ->
                        if (activeOcrRequestId == ocrRequestId) {
                            _analysisState.update {
                                it.copy(processingProgress = progressText, status = progressText)
                            }
                        }
                    }
                )
                onFinished?.invoke()

                if (activeOcrRequestId != ocrRequestId) {
                    quotaEntitlementCoordinator.registerDocumentScan(
                        canonicalDocumentId = fileHash,
                        fileHash = fileHash,
                        extractionFeature = DocumentIdentityResolver.extractionFeatureFor(docType, null),
                        outcome = ProcessingCompletionOutcome.CANCELLED,
                        skipReason = "Daha yeni bir belge seçildiği için kota düşülmedi."
                    )
                    return@launch
                }

                when (result) {
                    is DocumentProcessingResult.Failure -> {
                        AnlaTelemetry.record(
                            event = AnlaTelemetryEvent.DOCUMENT_SCAN_FAILED,
                            params = mapOf(
                                "documentType" to docType.name,
                                "reason" to result.reason.name,
                                "durationMs" to (System.currentTimeMillis() - scanStartMs).coerceAtLeast(0L)
                            )
                        )
                        quotaEntitlementCoordinator.registerDocumentScan(
                            canonicalDocumentId = fileHash,
                            fileHash = fileHash,
                            extractionFeature = DocumentIdentityResolver.extractionFeatureFor(docType, null),
                            outcome = ProcessingCompletionOutcome.FAILED,
                            skipReason = "Belge işleme başarısız olduğu için kota düşülmedi (${result.reason})."
                        )
                        val isPageLimitFailure = result.reason == DocumentErrorReason.PAGE_LIMIT_EXCEEDED
                        _analysisState.update {
                            it.copy(
                                isProcessingOcr = false,
                                processingProgress = "",
                                recognizedText = "",
                                chunkCount = 0,
                                pageCount = result.actualPageCount,
                                pageLimitExceededMessage = if (isPageLimitFailure) result.message else null,
                                pageLimitActualPages = if (isPageLimitFailure) result.actualPageCount else null,
                                pageLimitAllowedPages = if (isPageLimitFailure) result.allowedPageLimit else null,
                                status = result.message
                            )
                        }
                    }

                    is DocumentProcessingResult.Extracted -> {
                        val computedChunkCount = kotlinx.coroutines.withContext(Dispatchers.Default) {
                            if (result.text.isBlank()) 0 else DocumentChunker.chunkDocument(result.text).size
                        }
                        val identity = DocumentIdentityResolver.resolveIdentity(
                            fileHash = fileHash,
                            extractedText = result.text
                        )
                        val canonicalDocId = identity?.canonicalDocumentId ?: fileHash
                        val extractionFeature = DocumentIdentityResolver.extractionFeatureFor(
                            documentType = docType,
                            extractionMethod = result.extractionMethod
                        )
                        val maxDocs = entitlementQuotaState.value.totalDocuments.coerceAtLeast(1)

                        when (
                            val commitResult = quotaEntitlementCoordinator.registerDocumentScan(
                                canonicalDocumentId = canonicalDocId,
                                fileHash = fileHash,
                                extractionFeature = extractionFeature,
                                outcome = ProcessingCompletionOutcome.SUCCEEDED,
                                pageCount = result.pageCount
                            )
                        ) {
                            is QuotaCommitResult.Consumed -> {
                                AnlaTelemetry.record(
                                    event = AnlaTelemetryEvent.DOCUMENT_SCAN_COMPLETED,
                                    params = mapOf(
                                        "source" to source.name,
                                        "documentType" to docType.name,
                                        "extractionMethod" to result.extractionMethod.name,
                                        "pageCount" to (result.pageCount ?: 1),
                                        "chunkCount" to computedChunkCount,
                                        "durationMs" to (System.currentTimeMillis() - scanStartMs).coerceAtLeast(0L)
                                    )
                                )
                                val reachedFreeLimitOnThisScan =
                                    entitlementQuotaState.value.activePlan == PlanTier.FREE &&
                                        commitResult.remainingDocuments == 0
                                _analysisState.update {
                                    it.copy(
                                        documentHash = commitResult.documentHash,
                                        isProcessingOcr = false,
                                        processingProgress = "",
                                        recognizedText = result.text,
                                        chunkCount = computedChunkCount,
                                        extractionMethod = result.extractionMethod,
                                        pageCount = result.pageCount,
                                        processingWarnings = result.warnings,
                                        showFifthScanPaywallCard = reachedFreeLimitOnThisScan,
                                        status = if (reachedFreeLimitOnThisScan) {
                                            "Tamamlandı • Son ücretsiz tarama hakkınız kullanıldı."
                                        } else {
                                            "Tamamlandı • Kalan hak: ${commitResult.remainingDocuments}/$maxDocs"
                                        }
                                    )
                                }
                            }

                            is QuotaCommitResult.AlreadyCounted -> {
                                val resolvedDocId = commitResult.documentHash
                                val scope = activeOwnerScope.value
                                val savedHistory = historyRepository.findByHash(scope, resolvedDocId)
                                val savedQa = documentRightsRepository.getSavedQaResult(scope, resolvedDocId)
                                if (savedQa != null) {
                                    _chatState.value = ChatUiState(
                                        messages = DocumentRightsRepository.toChatMessages(savedQa),
                                        isAnswering = false
                                    )
                                    nextChatMessageId = 3L
                                }
                                _analysisState.update {
                                    it.copy(
                                        documentHash = resolvedDocId,
                                        isProcessingOcr = false,
                                        processingProgress = "",
                                        recognizedText = result.text,
                                        chunkCount = computedChunkCount,
                                        extractionMethod = result.extractionMethod,
                                        pageCount = result.pageCount,
                                        processingWarnings = result.warnings,
                                        summaryText = savedHistory?.quickSummary?.ifBlank {
                                            if (savedHistory.isAiAnalysis) "" else savedHistory.summary
                                        }.orEmpty(),
                                        aiResult = savedHistory?.takeIf { h -> h.isAiAnalysis }?.toDocumentAnalysisResult(),
                                        status = "Aynı belge daha önce tarandı; yeni tarama hakkı kullanılmadı."
                                    )
                                }
                            }

                            is QuotaCommitResult.LimitReached -> {
                                AnlaTelemetry.record(
                                    event = AnlaTelemetryEvent.QUOTA_EXHAUSTED,
                                    params = mapOf(
                                        "planTier" to entitlementQuotaState.value.activePlan.name,
                                        "source" to source.name
                                    )
                                )
                                _analysisState.update {
                                    it.copy(
                                        isProcessingOcr = false,
                                        processingProgress = "",
                                        recognizedText = "",
                                        chunkCount = 0,
                                        status = "",
                                        quotaNotice = "Tarama hakkın kalmadı (${commitResult.maxDocuments}/${commitResult.maxDocuments}). " +
                                            "Mevcut belgelerinin kullanılmamış özelliklerini kullanmaya devam edebilirsin."
                                    )
                                }
                            }

                            is QuotaCommitResult.NotConsumed -> {
                                _analysisState.update {
                                    it.copy(
                                        documentHash = canonicalDocId,
                                        isProcessingOcr = false,
                                        processingProgress = "",
                                        recognizedText = result.text,
                                        chunkCount = computedChunkCount,
                                        extractionMethod = result.extractionMethod,
                                        pageCount = result.pageCount,
                                        processingWarnings = result.warnings,
                                        status = commitResult.reason.ifBlank { "Belge içeriği başarıyla çıkarıldı." }
                                    )
                                }
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                quotaManager.skipOnFailureOrCancel("Belge işleme iptal edildiği için kota düşülmedi.")
                if (activeOcrRequestId == ocrRequestId) {
                    _analysisState.update {
                        it.copy(isProcessingOcr = false, processingProgress = "")
                    }
                }
                onFinished?.invoke()
                throw e
            } catch (e: Exception) {
                quotaManager.skipOnFailureOrCancel("Belge açılamadığı için kota düşülmedi.")
                if (activeOcrRequestId == ocrRequestId) {
                    _analysisState.update {
                        it.copy(
                            isProcessingOcr = false,
                            processingProgress = "",
                            status = "Belge açılamadı: ${e.localizedMessage ?: "Bilinmeyen hata"}"
                        )
                    }
                }
                onFinished?.invoke()
            }
        }
    }

    fun generateQuickSummary() {
        val snapshot = _analysisState.value
        val text = snapshot.recognizedText
        if (text.isBlank()) return
        val docId = snapshot.documentHash
        val scope = activeOwnerScope.value

        viewModelScope.launch {
            if (!docId.isNullOrBlank()) {
                val rights = documentRightsRepository.getDocumentRights(scope, docId)
                if (rights.rightFor(DocumentFeatureType.QUICK_SUMMARY).isUsed) {
                    val savedQuick = snapshot.summaryText.ifBlank {
                        historyRepository.findByHash(scope, docId)?.let { item ->
                            item.quickSummary.ifBlank { if (!item.isAiAnalysis) item.summary else "" }
                        }.orEmpty()
                    }
                    if (savedQuick.isNotBlank()) {
                        _analysisState.update { it.copy(summaryText = savedQuick) }
                        emitFeedback("Özellik daha önce kullanıldı; kayıtlı sonuç açılıyor.")
                        return@launch
                    }
                    emitFeedback("Bu belge için hızlı özet hakkı (1/1) daha önce kullanıldı.")
                    return@launch
                }
            }

            val quick = offlineAnalyzer.createQuickSummary(text)
            if (quick.isBlank() || quick == "Özet oluşturulamadı.") {
                _analysisState.update { it.copy(summaryText = quick) }
                emitFeedback("Hızlı özet oluşturulamadı; hakkın korunuyor.")
                return@launch
            }

            if (!docId.isNullOrBlank()) {
                val consumeOutcome = documentRightsRepository.tryConsumeFeature(
                    ownerScope = scope,
                    canonicalDocumentId = docId,
                    feature = DocumentFeatureType.QUICK_SUMMARY
                )
                if (consumeOutcome is FeatureConsumeOutcome.Consumed && currentAuthUser.value != null) {
                    syncLocalFeatureConsumptionToServer(docId, DocumentFeatureType.QUICK_SUMMARY)
                }
            }

            _analysisState.update { it.copy(summaryText = quick) }
            persistQuickSummaryToHistory(snapshot, quick)
        }
    }

    fun runGeminiAnalysis() {
        val current = _analysisState.value
        if (current.isAnalyzingAi || current.recognizedText.isBlank()) return
        if (currentAuthUser.value == null) {
            _analysisState.update {
                it.copy(
                    aiResult = null,
                    aiError = "Yapay zekâ ile analiz için ANLA hesabınızla giriş yapmanız gerekir. Hızlı özet özelliği giriş yapmadan da kullanılabilir."
                )
            }
            return
        }

        val docId = current.documentHash
        val scope = activeOwnerScope.value
        val requestId = activeAiRequestId + 1
        activeAiRequestId = requestId
        val textSnapshot = current.recognizedText
        val activePlan = entitlementQuotaState.value.activePlan
        val pageCountSnapshot = current.pageCount

        val aiStartMs = System.currentTimeMillis()
        AnlaTelemetry.record(
            event = AnlaTelemetryEvent.AI_ANALYSIS_STARTED,
            params = mapOf(
                "operationType" to "DOCUMENT_ANALYSIS",
                "planTier" to activePlan.name,
                "pageCount" to (pageCountSnapshot ?: 1)
            )
        )
        _analysisState.update {
            it.copy(
                isAnalyzingAi = true,
                aiProgress = "AI analiz ediyor…",
                aiError = null
            )
        }
        aiJob = viewModelScope.launch {
            try {
                if (!docId.isNullOrBlank()) {
                    val existingSaved = current.aiResult
                        ?: historyRepository.findByHash(scope, docId)
                            ?.takeIf { it.isAiAnalysis }
                            ?.toDocumentAnalysisResult()
                    val right = documentRightsRepository.getDocumentRights(scope, docId)
                        .rightFor(DocumentFeatureType.AI_ANALYSIS)

                    if (existingSaved != null && right.isUsed) {
                        if (activeAiRequestId == requestId) {
                            _analysisState.update { it.copy(aiResult = existingSaved, aiError = null) }
                            emitFeedback("Özellik daha önce kullanıldı; kayıtlı sonuç açılıyor.")
                        }
                        return@launch
                    }
                    if (right.isUsed) {
                        if (activeAiRequestId == requestId) {
                            _analysisState.update {
                                it.copy(
                                    aiError = "Bu belge için yapay zekâ analizi hakkı (1/1) daha önce kullanıldı."
                                )
                            }
                        }
                        return@launch
                    }
                }

                when (
                    val outcome = geminiAnalyzer.analyze(
                        text = textSnapshot,
                        activePlan = activePlan,
                        pageCount = pageCountSnapshot,
                        onProgress = { progressMsg ->
                            if (activeAiRequestId == requestId) {
                                _analysisState.update { it.copy(aiProgress = progressMsg) }
                            }
                        }
                    )
                ) {
                    is AnalysisOutcome.Success -> {
                        if (activeAiRequestId == requestId) {
                            AnlaTelemetry.record(
                                event = AnlaTelemetryEvent.AI_ANALYSIS_COMPLETED,
                                params = mapOf(
                                    "operationType" to "DOCUMENT_ANALYSIS",
                                    "planTier" to activePlan.name,
                                    "durationMs" to (System.currentTimeMillis() - aiStartMs).coerceAtLeast(0L)
                                )
                            )
                            if (!docId.isNullOrBlank()) {
                                documentRightsRepository.markFeatureUsed(
                                    ownerScope = scope,
                                    canonicalDocumentId = docId,
                                    feature = DocumentFeatureType.AI_ANALYSIS
                                )
                            }
                            _analysisState.update {
                                it.copy(aiResult = outcome.result, aiError = null)
                            }
                            if (lastSavedAiRequestId != requestId) {
                                lastSavedAiRequestId = requestId
                                persistAiAnalysisToHistory(_analysisState.value, outcome.result)
                            }
                        }
                    }

                    is AnalysisOutcome.Failure -> {
                        if (activeAiRequestId == requestId) {
                            AnlaTelemetry.record(
                                event = AnlaTelemetryEvent.AI_ANALYSIS_FAILED,
                                params = mapOf(
                                    "operationType" to "DOCUMENT_ANALYSIS",
                                    "planTier" to activePlan.name,
                                    "errorType" to outcome.type.name,
                                    "durationMs" to (System.currentTimeMillis() - aiStartMs).coerceAtLeast(0L)
                                )
                            )
                            val friendlyError = if (
                                outcome.type == com.nasrii0133.anla.analysis.AnalysisErrorType.CONFIGURATION_ERROR ||
                                outcome.message.contains("bakım", ignoreCase = true) ||
                                outcome.message.contains("kapalı", ignoreCase = true) ||
                                outcome.message.contains("duraklat", ignoreCase = true)
                            ) {
                                "AI geçici olarak bakımda; hakkın korunuyor."
                            } else {
                                "${outcome.message} Hakkın korunuyor."
                            }
                            _analysisState.update {
                                it.copy(aiResult = null, aiError = friendlyError)
                            }
                        }
                    }
                }
            } finally {
                if (activeAiRequestId == requestId) {
                    _analysisState.update { it.copy(isAnalyzingAi = false, aiProgress = "") }
                    aiJob = null
                }
            }
        }
    }

    private fun syncLocalFeatureConsumptionToServer(
        canonicalDocumentId: String,
        feature: DocumentFeatureType
    ) {
        viewModelScope.launch {
            try {
                secureAnalysisGateway.consumeDocumentFeature(
                    ConsumeDocumentFeatureRequest(
                        operationId = OperationId.generate("feat"),
                        documentFingerprint = canonicalDocumentId,
                        feature = feature
                    )
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Çevrimdışıysa yerel kullanım korunur; bir sonraki oturumda sunucuyla eşitlenir.
            }
        }
    }

    fun observeHistoryDetail(historyId: Long): Flow<DocumentHistoryItem?> {
        return activeOwnerScope.flatMapLatest { scope ->
            historyRepository.observeItem(scope, historyId).catch { emit(null) }
        }
    }

    fun observeDocumentFeatureRights(documentHash: String?): Flow<DocumentFeatureRightsSnapshot> {
        return activeOwnerScope.flatMapLatest { scope ->
            documentRightsRepository.observeDocumentRights(scope, documentHash)
        }
    }

    fun updateHistorySearchQuery(query: String) {
        historySearchQuery.value = query
    }

    fun selectHistoryFilter(filter: HistoryDocumentFilter) {
        historySelectedFilter.value = filter
    }

    fun clearHistoryFilters() {
        historySearchQuery.value = ""
        historySelectedFilter.value = HistoryDocumentFilter.ALL
    }

    fun retryLoadHistory() {
        historyRetryTrigger.value += 1
    }

    fun requestDeleteHistoryItem(item: DocumentHistoryItem) {
        if (historyIsDeleting.value) return
        historyPendingDelete.value = item
    }

    fun dismissDeleteHistoryDialog() {
        if (historyIsDeleting.value) return
        historyPendingDelete.value = null
    }

    fun confirmDeleteHistoryItem() {
        val target = historyPendingDelete.value ?: return
        deleteHistoryItem(target, navigateBack = false)
    }

    fun deleteHistoryItemFromDetail(item: DocumentHistoryItem) {
        deleteHistoryItem(item, navigateBack = true)
    }

    private fun deleteHistoryItem(target: DocumentHistoryItem, navigateBack: Boolean) {
        if (historyIsDeleting.value) return
        historyIsDeleting.value = true
        val scope = activeOwnerScope.value
        viewModelScope.launch {
            try {
                when (val result = historyRepository.deleteItem(scope, target.id)) {
                    is HistoryDeleteResult.Success -> {
                        historyPendingDelete.value = null
                        if (navigateBack) {
                            stopTts()
                            _events.trySend(AnlaUiEvent.NavigateBackFromHistoryDetail)
                        }
                        emitFeedback("Belge geçmişten silindi.")
                    }

                    is HistoryDeleteResult.Error -> {
                        emitFeedback(result.message)
                    }
                }
            } finally {
                historyIsDeleting.value = false
            }
        }
    }

    fun requestClearAllHistory() {
        if (historyIsDeleting.value) return
        historyShowClearAllDialog.value = true
    }

    fun dismissClearAllHistoryDialog() {
        if (historyIsDeleting.value) return
        historyShowClearAllDialog.value = false
    }

    fun confirmClearAllHistory() {
        if (historyIsDeleting.value) return
        historyIsDeleting.value = true
        val scope = activeOwnerScope.value
        viewModelScope.launch {
            try {
                when (val result = historyRepository.clearAllForOwner(scope)) {
                    is HistoryDeleteResult.Success -> {
                        historyShowClearAllDialog.value = false
                        historySearchQuery.value = ""
                        historySelectedFilter.value = HistoryDocumentFilter.ALL
                        emitFeedback("Belge geçmişi temizlendi.")
                    }

                    is HistoryDeleteResult.Error -> {
                        emitFeedback(result.message)
                    }
                }
            } finally {
                historyIsDeleting.value = false
            }
        }
    }

    private fun persistAiAnalysisToHistory(
        snapshot: AnalysisUiState,
        result: DocumentAnalysisResult
    ) {
        val hash = snapshot.documentHash ?: return
        val docType = snapshot.documentType ?: return
        val scope = activeOwnerScope.value
        val input = HistorySaveInput(
            ownerScope = scope,
            documentHash = hash,
            displayName = snapshot.documentDisplayName,
            mimeType = snapshot.documentMimeType,
            documentType = docType,
            extractionMethod = snapshot.extractionMethod,
            pageCount = snapshot.pageCount,
            analysisSource = result.source,
            analysisStatus = HistoryAnalysisStatus.COMPLETED_AI,
            documentTopic = result.documentType,
            detectedLanguage = result.detectedLanguage,
            summary = result.summary,
            quickSummary = snapshot.summaryText,
            keyPoints = result.keyPoints,
            difficultTerms = result.difficultTerms,
            criticalDetails = result.criticalDetails,
            analysisNotice = result.notice
        )
        viewModelScope.launch {
            when (val saveResult = historyRepository.saveAnalysis(input)) {
                is HistorySaveResult.Error -> emitFeedback(saveResult.message)
                is HistorySaveResult.Saved,
                is HistorySaveResult.Skipped -> Unit
            }
        }
    }

    private fun persistQuickSummaryToHistory(
        snapshot: AnalysisUiState,
        quickSummary: String
    ) {
        val hash = snapshot.documentHash ?: return
        val docType = snapshot.documentType ?: return
        if (quickSummary.isBlank()) return
        val scope = activeOwnerScope.value
        val input = HistorySaveInput(
            ownerScope = scope,
            documentHash = hash,
            displayName = snapshot.documentDisplayName,
            mimeType = snapshot.documentMimeType,
            documentType = docType,
            extractionMethod = snapshot.extractionMethod,
            pageCount = snapshot.pageCount,
            analysisSource = com.nasrii0133.anla.analysis.AnalysisSource.OFFLINE_RULE_BASED,
            analysisStatus = HistoryAnalysisStatus.COMPLETED_QUICK_SUMMARY,
            summary = quickSummary,
            quickSummary = quickSummary
        )
        viewModelScope.launch {
            when (val saveResult = historyRepository.saveAnalysis(input)) {
                is HistorySaveResult.Error -> emitFeedback(saveResult.message)
                is HistorySaveResult.Saved,
                is HistorySaveResult.Skipped -> Unit
            }
        }
    }

    fun askDocumentQuestion(question: String, appendUserMessage: Boolean = true) {
        val trimmedQuestion = question.trim()
        val currentDocText = _analysisState.value.recognizedText
        if (trimmedQuestion.isBlank() || currentDocText.isBlank() || _chatState.value.isAnswering) return
        if (currentAuthUser.value == null) {
            val botMsgId = nextChatMessageId++
            _chatState.update {
                it.copy(
                    messages = it.messages + DocumentChatMessage(
                        id = botMsgId,
                        isUser = false,
                        text = "Belgeye soru sorma (AI) özelliği için ANLA hesabınızla giriş yapmanız gerekir.",
                        isError = true,
                        retryQuestion = trimmedQuestion
                    )
                )
            }
            return
        }

        val docId = _analysisState.value.documentHash
        val scope = activeOwnerScope.value
        val sessionId = activeChatSessionId
        val historySnapshot = _chatState.value.messages

        if (appendUserMessage) {
            val userMsgId = nextChatMessageId++
            _chatState.update {
                it.copy(
                    messages = it.messages + DocumentChatMessage(
                        id = userMsgId,
                        isUser = true,
                        text = trimmedQuestion
                    )
                )
            }
        }

        _chatState.update { it.copy(isAnswering = true) }
        chatJob = viewModelScope.launch {
            try {
                if (!docId.isNullOrBlank()) {
                    val savedQa = documentRightsRepository.getSavedQaResult(scope, docId)
                    val qaRight = documentRightsRepository.getDocumentRights(scope, docId)
                        .rightFor(DocumentFeatureType.DOCUMENT_QA)
                    if (savedQa != null && savedQa.question.equals(trimmedQuestion, ignoreCase = true)) {
                        val botMsgId = nextChatMessageId++
                        _chatState.update {
                            it.copy(
                                messages = it.messages + DocumentChatMessage(
                                    id = botMsgId,
                                    isUser = false,
                                    text = savedQa.answerText,
                                    citedSections = savedQa.citedSections,
                                    foundInDocument = savedQa.foundInDocument,
                                    generalInfoNote = savedQa.generalInfoNote
                                )
                            )
                        }
                        emitFeedback("Özellik daha önce kullanıldı; kayıtlı sonuç açılıyor.")
                        return@launch
                    }
                    if (qaRight.isUsed) {
                        val botMsgId = nextChatMessageId++
                        _chatState.update {
                            it.copy(
                                messages = it.messages + DocumentChatMessage(
                                    id = botMsgId,
                                    isUser = false,
                                    text = "Bu belge için soru sorma hakkı (1/1) daha önce kullanıldı. Kayıtlı yanıtı görüntüleyebilirsiniz.",
                                    isError = true
                                )
                            )
                        }
                        return@launch
                    }
                }

                val outcome = documentQaService.askQuestion(
                    documentText = currentDocText,
                    question = trimmedQuestion,
                    recentHistory = historySnapshot,
                    canonicalDocumentId = docId
                )
                if (activeChatSessionId != sessionId) return@launch

                val botMsgId = nextChatMessageId++
                val botMessage = when (outcome) {
                    is RagAnswerOutcome.Success -> {
                        if (!docId.isNullOrBlank()) {
                            documentRightsRepository.saveQaResult(
                                ownerScope = scope,
                                canonicalDocumentId = docId,
                                record = SavedDocumentQaRecord(
                                    question = trimmedQuestion,
                                    answerText = outcome.answer.answerText,
                                    citedSections = outcome.answer.citedSections,
                                    foundInDocument = outcome.answer.foundInDocument,
                                    generalInfoNote = outcome.answer.generalInfoNote
                                )
                            )
                        }
                        DocumentChatMessage(
                            id = botMsgId,
                            isUser = false,
                            text = outcome.answer.answerText,
                            citedSections = outcome.answer.citedSections,
                            foundInDocument = outcome.answer.foundInDocument,
                            generalInfoNote = outcome.answer.generalInfoNote
                        )
                    }

                    is RagAnswerOutcome.Failure -> {
                        val msg = if (
                            outcome.type == com.nasrii0133.anla.analysis.AnalysisErrorType.CONFIGURATION_ERROR ||
                            outcome.message.contains("bakım", ignoreCase = true) ||
                            outcome.message.contains("kapalı", ignoreCase = true) ||
                            outcome.message.contains("duraklat", ignoreCase = true)
                        ) {
                            "AI geçici olarak bakımda; hakkın korunuyor."
                        } else {
                            "${outcome.message} Hakkın korunuyor."
                        }
                        DocumentChatMessage(
                            id = botMsgId,
                            isUser = false,
                            text = msg,
                            isError = true,
                            retryQuestion = trimmedQuestion
                        )
                    }
                }
                _chatState.update { it.copy(messages = it.messages + botMessage) }
            } finally {
                if (activeChatSessionId == sessionId) {
                    _chatState.update { it.copy(isAnswering = false) }
                    chatJob = null
                }
            }
        }
    }

    fun prepareComparisonWithCurrentDocument() {
        ttsController.stop()
        setCameraNotice(null)
        val current = _analysisState.value
        val comp = _comparisonState.value
        if (current.recognizedText.isNotBlank() && comp.doc1.text.isBlank()) {
            _comparisonState.update {
                it.copy(
                    doc1 = CompareDocumentSlot(
                        name = current.documentDisplayName,
                        text = current.recognizedText,
                        documentId = current.documentHash,
                        status = "Aktif belge Belge 1 olarak aktarıldı (ek tarama hakkı kullanılmaz).",
                        isProcessingOcr = false
                    )
                )
            }
        }
    }

    private fun clearComparisonOutput() {
        activeCompareRequestId += 1
        compareJob?.cancel()
        compareJob = null
        _comparisonState.update {
            it.copy(isComparing = false, result = null, error = null)
        }
    }

    fun processCompareDocumentUri(
        slotIndex: Int,
        uri: Uri,
        source: DocumentSource,
        sourceLabel: String? = null,
        onFinished: (() -> Unit)? = null
    ) {
        val requestId = if (slotIndex == 1) {
            activeCompareDoc1OcrId += 1
            compareDoc1Job?.cancel()
            activeCompareDoc1OcrId
        } else {
            activeCompareDoc2OcrId += 1
            compareDoc2Job?.cancel()
            activeCompareDoc2OcrId
        }

        fun isCurrentRequest(): Boolean =
            (slotIndex == 1 && activeCompareDoc1OcrId == requestId) ||
                (slotIndex == 2 && activeCompareDoc2OcrId == requestId)

        fun updateSlotIfCurrent(updated: CompareDocumentSlot) {
            if (!isCurrentRequest()) return
            _comparisonState.update {
                if (slotIndex == 1) it.copy(doc1 = updated) else it.copy(doc2 = updated)
            }
        }

        val job = viewModelScope.launch {
            val scanStartMs = System.currentTimeMillis()
            AnlaTelemetry.record(
                event = AnlaTelemetryEvent.DOCUMENT_SCAN_STARTED,
                params = mapOf(
                    "source" to source.name,
                    "isSignedIn" to (currentAuthUser.value != null)
                )
            )
            try {
                val displayName = sourceLabel ?: resolveDocumentDisplayName(appContext, uri)
                val mimeType = resolveMimeType(appContext, uri)

                val validation = DocumentValidator.validateDocumentUri(
                    context = appContext,
                    uri = uri,
                    displayName = displayName,
                    reportedMimeType = mimeType
                )
                val validDoc = when (validation) {
                    is DocumentValidationResult.Invalid -> {
                        updateSlotIfCurrent(
                            CompareDocumentSlot(
                                name = displayName,
                                text = "",
                                status = validation.message,
                                isProcessingOcr = false
                            )
                        )
                        onFinished?.invoke()
                        return@launch
                    }

                    is DocumentValidationResult.Valid -> validation
                }

                val docType = validDoc.resolvedType
                if (docType.isImage) {
                    when (val imgCheck = ImageFileValidator.validateImageUri(appContext, uri)) {
                        is ImageValidationResult.Invalid -> {
                            updateSlotIfCurrent(
                                CompareDocumentSlot(
                                    name = displayName,
                                    text = "",
                                    status = imgCheck.message,
                                    isProcessingOcr = false
                                )
                            )
                            onFinished?.invoke()
                            return@launch
                        }

                        is ImageValidationResult.Valid -> Unit
                    }
                }

                if (!isCurrentRequest()) {
                    onFinished?.invoke()
                    return@launch
                }

                val fileHash = DocumentFingerprint.sha256FromUri(appContext, uri)
                if (!isCurrentRequest()) {
                    onFinished?.invoke()
                    return@launch
                }

                if (fileHash == null) {
                    updateSlotIfCurrent(
                        CompareDocumentSlot(
                            name = displayName,
                            text = "",
                            status = "Belge açılamadı veya dosya boş. Hakkın korunuyor.",
                            isProcessingOcr = false
                        )
                    )
                    onFinished?.invoke()
                    return@launch
                }

                when (val quotaDecision = quotaEntitlementCoordinator.evaluateDocumentAccess(fileHash, fileHash = fileHash)) {
                    is QuotaDecision.InvalidRequest -> {
                        updateSlotIfCurrent(
                            CompareDocumentSlot(
                                name = displayName,
                                text = "",
                                status = quotaDecision.reason,
                                isProcessingOcr = false
                            )
                        )
                        onFinished?.invoke()
                        return@launch
                    }

                    is QuotaDecision.AccountRequired -> {
                        val msg = QuotaEntitlementCoordinator.GUEST_SIGN_IN_REQUIRED_MESSAGE
                        _analysisState.update { it.copy(quotaNotice = msg) }
                        emitFeedback(msg)
                        onFinished?.invoke()
                        return@launch
                    }

                    is QuotaDecision.EntitlementExpired -> {
                        _analysisState.update { it.copy(quotaNotice = "Üyelik süreniz dolduğu için ücretsiz plan sınırları geçerlidir.") }
                        onFinished?.invoke()
                        return@launch
                    }

                    is QuotaDecision.RateLimited -> {
                        _analysisState.update { it.copy(quotaNotice = quotaDecision.reason) }
                        onFinished?.invoke()
                        return@launch
                    }

                    is QuotaDecision.LimitReached,
                    is QuotaDecision.TemporarilyUnavailable,
                    is QuotaDecision.Allowed,
                    is QuotaDecision.AlreadyCounted -> {
                        _analysisState.update { it.copy(quotaNotice = null) }
                    }
                }

                if (!isCurrentRequest()) {
                    onFinished?.invoke()
                    return@launch
                }

                clearComparisonOutput()
                setCameraNotice(null)
                updateSlotIfCurrent(
                    CompareDocumentSlot(
                        name = displayName,
                        text = "",
                        status = "Belge inceleniyor (${docType.turkishLabel})...",
                        isProcessingOcr = true
                    )
                )

                val selectedDoc = SelectedDocument(
                    uri = uri,
                    displayName = displayName,
                    mimeType = mimeType,
                    type = docType,
                    source = source,
                    fileSizeBytes = validDoc.fileSizeBytes
                )
                val comparePlanMaxPages = entitlementQuotaState.value.maxPagesPerDocument
                val result = processorRegistry.process(
                    context = appContext,
                    document = selectedDoc,
                    maxPageLimit = comparePlanMaxPages,
                    onProgress = { progressText ->
                        updateSlotIfCurrent(
                            CompareDocumentSlot(
                                name = displayName,
                                text = "",
                                status = progressText,
                                isProcessingOcr = true
                            )
                        )
                    }
                )
                onFinished?.invoke()

                if (!isCurrentRequest()) {
                    quotaEntitlementCoordinator.registerDocumentScan(
                        canonicalDocumentId = fileHash,
                        fileHash = fileHash,
                        extractionFeature = DocumentIdentityResolver.extractionFeatureFor(docType, null),
                        outcome = ProcessingCompletionOutcome.CANCELLED,
                        skipReason = "Daha yeni belge seçildiği için kota düşülmedi."
                    )
                    return@launch
                }

                when (result) {
                    is DocumentProcessingResult.Failure -> {
                        AnlaTelemetry.record(
                            event = AnlaTelemetryEvent.DOCUMENT_SCAN_FAILED,
                            params = mapOf(
                                "documentType" to docType.name,
                                "reason" to result.reason.name,
                                "durationMs" to (System.currentTimeMillis() - scanStartMs).coerceAtLeast(0L)
                            )
                        )
                        quotaEntitlementCoordinator.registerDocumentScan(
                            canonicalDocumentId = fileHash,
                            fileHash = fileHash,
                            extractionFeature = DocumentIdentityResolver.extractionFeatureFor(docType, null),
                            outcome = ProcessingCompletionOutcome.FAILED,
                            skipReason = "Karşılaştırma belge işleme başarısız olduğu için kota düşülmedi."
                        )
                        updateSlotIfCurrent(
                            CompareDocumentSlot(
                                name = displayName,
                                text = "",
                                status = result.message,
                                isProcessingOcr = false
                            )
                        )
                    }

                    is DocumentProcessingResult.Extracted -> {
                        val identity = DocumentIdentityResolver.resolveIdentity(
                            fileHash = fileHash,
                            extractedText = result.text
                        )
                        val canonicalDocId = identity?.canonicalDocumentId ?: fileHash
                        val extractionFeature = DocumentIdentityResolver.extractionFeatureFor(
                            documentType = docType,
                            extractionMethod = result.extractionMethod
                        )
                        val maxDocs = entitlementQuotaState.value.totalDocuments.coerceAtLeast(1)
                        when (
                            val commitResult = quotaEntitlementCoordinator.registerDocumentScan(
                                canonicalDocumentId = canonicalDocId,
                                fileHash = fileHash,
                                extractionFeature = extractionFeature,
                                outcome = ProcessingCompletionOutcome.SUCCEEDED,
                                pageCount = result.pageCount
                            )
                        ) {
                            is QuotaCommitResult.Consumed -> {
                                AnlaTelemetry.record(
                                    event = AnlaTelemetryEvent.DOCUMENT_SCAN_COMPLETED,
                                    params = mapOf(
                                        "source" to source.name,
                                        "documentType" to docType.name,
                                        "extractionMethod" to result.extractionMethod.name,
                                        "pageCount" to (result.pageCount ?: 1),
                                        "durationMs" to (System.currentTimeMillis() - scanStartMs).coerceAtLeast(0L)
                                    )
                                )
                                updateSlotIfCurrent(
                                    CompareDocumentSlot(
                                        name = displayName,
                                        text = result.text,
                                        documentId = commitResult.documentHash,
                                        status = "Yeni belge tarandı (Tarama hakkın: ${commitResult.remainingDocuments}/$maxDocs).",
                                        isProcessingOcr = false
                                    )
                                )
                            }

                            is QuotaCommitResult.AlreadyCounted -> {
                                updateSlotIfCurrent(
                                    CompareDocumentSlot(
                                        name = displayName,
                                        text = result.text,
                                        documentId = commitResult.documentHash,
                                        status = "Aynı belge daha önce tarandı; yeni tarama hakkı kullanılmadı.",
                                        isProcessingOcr = false
                                    )
                                )
                            }

                            is QuotaCommitResult.LimitReached -> {
                                AnlaTelemetry.record(
                                    event = AnlaTelemetryEvent.QUOTA_EXHAUSTED,
                                    params = mapOf(
                                        "planTier" to entitlementQuotaState.value.activePlan.name,
                                        "source" to source.name
                                    )
                                )
                                updateSlotIfCurrent(
                                    CompareDocumentSlot(
                                        name = displayName,
                                        text = "",
                                        status = "Tarama hakkın kalmadı; mevcut belgelerini seçerek devam edebilirsin.",
                                        isProcessingOcr = false
                                    )
                                )
                                _analysisState.update {
                                    it.copy(
                                        quotaNotice = "Tarama hakkın kalmadı (${commitResult.maxDocuments}/${commitResult.maxDocuments}). " +
                                            "Mevcut belgelerinin kullanılmamış özelliklerini kullanmaya devam edebilirsin."
                                    )
                                }
                            }

                            is QuotaCommitResult.NotConsumed -> {
                                updateSlotIfCurrent(
                                    CompareDocumentSlot(
                                        name = displayName,
                                        text = result.text,
                                        documentId = canonicalDocId,
                                        status = commitResult.reason.ifBlank { "Metin başarıyla çıkarıldı." },
                                        isProcessingOcr = false
                                    )
                                )
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                quotaManager.skipOnFailureOrCancel("Karşılaştırma belgesi işleme iptal edildi.")
                onFinished?.invoke()
                throw e
            } catch (e: Exception) {
                quotaManager.skipOnFailureOrCancel("Belge açılamadığı için kota düşülmedi.")
                updateSlotIfCurrent(
                    CompareDocumentSlot(
                        name = sourceLabel ?: "Belge",
                        text = "",
                        status = "Belge açılamadı: ${e.localizedMessage ?: "Bilinmeyen hata"}",
                        isProcessingOcr = false
                    )
                )
                onFinished?.invoke()
            }
        }

        if (slotIndex == 1) {
            compareDoc1Job = job
        } else {
            compareDoc2Job = job
        }
    }

    fun runDocumentComparison() {
        val current = _comparisonState.value
        if (current.isComparing || current.doc1.isProcessingOcr || current.doc2.isProcessingOcr) return
        if (current.doc1.text.isBlank() || current.doc2.text.isBlank()) {
            _comparisonState.update {
                it.copy(error = "Karşılaştırma için her iki belgenin de seçilip okunmuş olması gerekir.")
            }
            return
        }
        if (currentAuthUser.value == null) {
            _comparisonState.update {
                it.copy(error = "İki belgeyi yapay zekâ ile karşılaştırmak için ANLA hesabınızla giriş yapmanız gerekir.")
            }
            return
        }

        val requestId = activeCompareRequestId + 1
        activeCompareRequestId = requestId
        _comparisonState.update { it.copy(isComparing = true, error = null) }

        val doc1Text = current.doc1.text
        val doc2Text = current.doc2.text
        val doc1Name = current.doc1.name.ifBlank { "Belge 1" }
        val doc2Name = current.doc2.name.ifBlank { "Belge 2" }
        val doc1Id = current.doc1.documentId ?: DocumentIdentityResolver.canonicalTextSha256(doc1Text)
        val doc2Id = current.doc2.documentId ?: DocumentIdentityResolver.canonicalTextSha256(doc2Text)
        val scope = activeOwnerScope.value

        compareJob = viewModelScope.launch {
            try {
                if (!doc1Id.isNullOrBlank() && !doc2Id.isNullOrBlank()) {
                    // A-B / B-A sıradan bağımsız kayıtlı karşılaştırma sonucunu kontrol et (0 tüketim, 0 AI çağrısı)
                    val cached = documentRightsRepository.getSavedComparisonResult(scope, doc1Id, doc2Id)
                    if (cached != null) {
                        if (activeCompareRequestId == requestId) {
                            _comparisonState.update { it.copy(result = cached, error = null) }
                            emitFeedback("Özellik daha önce kullanıldı; kayıtlı sonuç açılıyor.")
                        }
                        return@launch
                    }

                    val right1 = documentRightsRepository.getDocumentRights(scope, doc1Id)
                        .rightFor(DocumentFeatureType.DOCUMENT_COMPARE)
                    val right2 = documentRightsRepository.getDocumentRights(scope, doc2Id)
                        .rightFor(DocumentFeatureType.DOCUMENT_COMPARE)
                    if (right1.isUsed || right2.isUsed) {
                        if (activeCompareRequestId == requestId) {
                            _comparisonState.update {
                                it.copy(
                                    result = null,
                                    error = "Seçilen belgelerden en az biri için karşılaştırma özelliği hakkı (1/1) daha önce kullanıldı."
                                )
                            }
                        }
                        return@launch
                    }
                }

                val outcome = comparisonService.compare(
                    document1Text = doc1Text,
                    document2Text = doc2Text,
                    document1Name = doc1Name,
                    document2Name = doc2Name,
                    document1Id = doc1Id,
                    document2Id = doc2Id
                )
                if (activeCompareRequestId != requestId) return@launch
                when (outcome) {
                    is DocumentComparisonOutcome.Success -> {
                        if (!doc1Id.isNullOrBlank() && !doc2Id.isNullOrBlank()) {
                            documentRightsRepository.saveComparisonResult(
                                ownerScope = scope,
                                docIdA = doc1Id,
                                docIdB = doc2Id,
                                result = outcome.result
                            )
                        }
                        _comparisonState.update { it.copy(result = outcome.result, error = null) }
                    }

                    is DocumentComparisonOutcome.Failure -> {
                        val msg = if (
                            outcome.type == com.nasrii0133.anla.analysis.AnalysisErrorType.CONFIGURATION_ERROR ||
                            outcome.message.contains("bakım", ignoreCase = true) ||
                            outcome.message.contains("kapalı", ignoreCase = true) ||
                            outcome.message.contains("duraklat", ignoreCase = true)
                        ) {
                            "AI geçici olarak bakımda; hakkın korunuyor."
                        } else {
                            "${outcome.message} Hakkın korunuyor."
                        }
                        _comparisonState.update { it.copy(result = null, error = msg) }
                    }
                }
            } finally {
                if (activeCompareRequestId == requestId) {
                    _comparisonState.update { it.copy(isComparing = false) }
                    compareJob = null
                }
            }
        }
    }

    // --- Firebase Authentication akışları (mevcut AuthRepository ve AuthScreens korunur) ---

    fun clearAuthMessages() {
        _authUiState.update {
            it.copy(
                errorMessage = null,
                infoMessage = null,
                requiresReauthForDelete = false
            )
        }
    }

    fun dismissReauthForDelete() {
        _authUiState.update {
            it.copy(
                requiresReauthForDelete = false,
                errorMessage = null
            )
        }
    }

    fun setForgotPasswordPrefillEmail(email: String) {
        _authUiState.update {
            it.copy(errorMessage = null, infoMessage = null, forgotPasswordPrefillEmail = email)
        }
    }

    fun signInWithGoogle(activityContext: Context) {
        if (_authUiState.value.isLoading) return
        _authUiState.update { it.copy(isLoading = true, errorMessage = null, infoMessage = null) }
        viewModelScope.launch {
            try {
                val pipeline = GoogleAuthPipeline(
                    requestCredential = { GoogleSignInHelper.requestGoogleIdToken(activityContext) },
                    signInWithIdToken = { idToken -> authRepository.signInWithGoogleIdToken(idToken) },
                    initializeAccount = { user ->
                        entitlementRepository.refreshEntitlement(user.uid)
                    }
                )
                when (val outcome = pipeline.execute()) {
                    is GoogleAuthPipelineOutcome.Authenticated -> {
                        refreshedAuthUser.value = outcome.user
                        _authUiState.update {
                            it.copy(
                                errorMessage = null,
                                infoMessage = outcome.accountInitWarning
                            )
                        }
                        val queuedTier = _pendingPurchaseTier.value
                        if (queuedTier != null) {
                            _returnToAnalysisAfterAuth.value = false
                            _events.send(AnlaUiEvent.NavigateToPremiumAfterAuth(queuedTier))
                        } else if (consumeReturnToAnalysisAfterAuth()) {
                            _events.send(AnlaUiEvent.NavigateToAnalysisAfterAuth)
                        } else {
                            _events.send(AnlaUiEvent.NavigateAfterAuthSuccess)
                        }
                        emitFeedback(
                            outcome.accountInitWarning ?: "Google hesabıyla giriş yapıldı."
                        )
                    }

                    is GoogleAuthPipelineOutcome.Cancelled -> {
                        // İptal bir sistem hatası değildir; ancak kullanıcıya sessiz kalmadan net bilgi verilir.
                        _authUiState.update {
                            it.copy(
                                errorMessage = null,
                                infoMessage = outcome.infoMessage
                            )
                        }
                    }

                    is GoogleAuthPipelineOutcome.Failed -> {
                        _authUiState.update {
                            it.copy(
                                errorMessage = outcome.errorMessage,
                                infoMessage = null
                            )
                        }
                    }
                }
            } finally {
                _authUiState.update { it.copy(isLoading = false) }
            }
        }
    }

    fun signInWithEmail(email: String, password: String) {
        if (_authUiState.value.isLoading) return
        _authUiState.update { it.copy(isLoading = true, errorMessage = null, infoMessage = null) }
        viewModelScope.launch {
            try {
                when (val result = authRepository.signInWithEmail(email, password)) {
                    is AuthUserActionResult.Success -> {
                        refreshedAuthUser.value = result.user
                        _authUiState.update { it.copy(errorMessage = null, infoMessage = null) }
                        val queuedTier = _pendingPurchaseTier.value
                        if (queuedTier != null) {
                            _returnToAnalysisAfterAuth.value = false
                            _events.send(AnlaUiEvent.NavigateToPremiumAfterAuth(queuedTier))
                        } else if (consumeReturnToAnalysisAfterAuth()) {
                            _events.send(AnlaUiEvent.NavigateToAnalysisAfterAuth)
                        } else {
                            _events.send(AnlaUiEvent.NavigateAfterAuthSuccess)
                        }
                        emitFeedback("Giriş yapıldı.")
                    }

                    is AuthUserActionResult.Failure -> {
                        _authUiState.update { it.copy(errorMessage = result.message) }
                    }
                }
            } finally {
                _authUiState.update { it.copy(isLoading = false) }
            }
        }
    }

    fun signUpWithEmail(email: String, password: String, displayName: String) {
        if (_authUiState.value.isLoading) return
        _authUiState.update { it.copy(isLoading = true, errorMessage = null, infoMessage = null) }
        viewModelScope.launch {
            try {
                when (val result = authRepository.signUpWithEmail(email, password, displayName)) {
                    is AuthUserActionResult.Success -> {
                        refreshedAuthUser.value = result.user
                        val info = if (result.verificationEmailSent) {
                            "Doğrulama e-postası gönderildi. Gelen kutunuzu ve spam klasörünüzü kontrol edin."
                        } else {
                            "Hesabınız oluşturuldu ancak doğrulama e-postası gönderilemedi. Aşağıdaki butondan tekrar gönderebilirsiniz."
                        }
                        _authUiState.update { it.copy(errorMessage = null, infoMessage = info) }
                        _events.send(AnlaUiEvent.NavigateToEmailVerification)
                    }

                    is AuthUserActionResult.Failure -> {
                        _authUiState.update { it.copy(errorMessage = result.message) }
                    }
                }
            } finally {
                _authUiState.update { it.copy(isLoading = false) }
            }
        }
    }

    fun refreshEmailVerification() {
        if (_authUiState.value.isLoading) return
        _authUiState.update { it.copy(isLoading = true, errorMessage = null, infoMessage = null) }
        viewModelScope.launch {
            try {
                when (val result = authRepository.reloadCurrentUser()) {
                    is AuthUserActionResult.Success -> {
                        refreshedAuthUser.value = result.user
                        val msg = if (result.user.isEmailVerified) {
                            "E-posta adresiniz başarıyla doğrulandı."
                        } else {
                            "E-posta henüz doğrulanmamış görünüyor. Bağlantıya tıkladıktan sonra tekrar yenileyin."
                        }
                        _authUiState.update { it.copy(infoMessage = msg) }
                    }

                    is AuthUserActionResult.Failure -> {
                        _authUiState.update { it.copy(errorMessage = result.message) }
                    }
                }
            } finally {
                _authUiState.update { it.copy(isLoading = false) }
            }
        }
    }

    fun resendEmailVerification() {
        if (_authUiState.value.isLoading) return
        _authUiState.update { it.copy(isLoading = true, errorMessage = null, infoMessage = null) }
        viewModelScope.launch {
            try {
                when (val result = authRepository.sendEmailVerification()) {
                    AuthActionResult.Success -> {
                        _authUiState.update {
                            it.copy(
                                infoMessage = "Doğrulama e-postası tekrar gönderildi. Gelen kutunuzu ve spam klasörünüzü kontrol edin."
                            )
                        }
                    }

                    is AuthActionResult.Failure -> {
                        _authUiState.update { it.copy(errorMessage = result.message) }
                    }
                }
            } finally {
                _authUiState.update { it.copy(isLoading = false) }
            }
        }
    }

    fun sendPasswordResetEmail(email: String) {
        if (_authUiState.value.isLoading) return
        _authUiState.update { it.copy(isLoading = true, errorMessage = null, infoMessage = null) }
        viewModelScope.launch {
            try {
                when (val result = authRepository.sendPasswordResetEmail(email)) {
                    AuthActionResult.Success -> {
                        _authUiState.update {
                            it.copy(
                                infoMessage = "Eğer bu e-posta adresiyle kayıtlı bir hesabın varsa, şifre sıfırlama bağlantısını gelen kutunda kontrol edebilirsin."
                            )
                        }
                    }

                    is AuthActionResult.Failure -> {
                        _authUiState.update { it.copy(errorMessage = result.message) }
                    }
                }
            } finally {
                _authUiState.update { it.copy(isLoading = false) }
            }
        }
    }

    fun signOut() {
        if (_authUiState.value.isLoading || _authUiState.value.isDeletingAccount) return
        _authUiState.update {
            it.copy(
                isLoading = true,
                errorMessage = null,
                infoMessage = null,
                requiresReauthForDelete = false
            )
        }
        viewModelScope.launch {
            try {
                when (val result = authRepository.signOut()) {
                    AuthActionResult.Success -> {
                        GoogleSignInHelper.clearCredentialStateSafely(appContext)
                        refreshedAuthUser.value = null
                        _events.send(AnlaUiEvent.NavigateAfterSignOut)
                        emitFeedback("Oturum kapatıldı. Misafir olarak devam edebilirsiniz.")
                    }

                    is AuthActionResult.Failure -> {
                        _authUiState.update { it.copy(errorMessage = result.message) }
                    }
                }
            } finally {
                _authUiState.update { it.copy(isLoading = false) }
            }
        }
    }

    fun deleteAccount() {
        if (_authUiState.value.isLoading || _authUiState.value.isDeletingAccount) return
        val uidToDelete = currentAuthUser.value?.uid ?: authRepository.getCurrentUser()?.uid
        _authUiState.update {
            it.copy(
                isDeletingAccount = true,
                errorMessage = null,
                infoMessage = null
            )
        }
        viewModelScope.launch {
            try {
                executeServerBackedAccountDeletion(uidToDelete)
            } finally {
                _authUiState.update { it.copy(isDeletingAccount = false) }
            }
        }
    }

    fun reauthenticateWithEmailAndDeleteAccount(password: String) {
        if (_authUiState.value.isLoading || _authUiState.value.isDeletingAccount) return
        val uidToDelete = currentAuthUser.value?.uid ?: authRepository.getCurrentUser()?.uid
        _authUiState.update {
            it.copy(
                isDeletingAccount = true,
                errorMessage = null,
                infoMessage = null
            )
        }
        viewModelScope.launch {
            try {
                when (val reauth = authRepository.reauthenticateWithEmail(password)) {
                    AuthActionResult.Success -> {
                        executeServerBackedAccountDeletion(uidToDelete)
                    }

                    is AuthActionResult.Failure -> {
                        _authUiState.update {
                            it.copy(
                                requiresReauthForDelete = true,
                                errorMessage = reauth.message
                            )
                        }
                    }
                }
            } finally {
                _authUiState.update { it.copy(isDeletingAccount = false) }
            }
        }
    }

    fun reauthenticateWithGoogleAndDeleteAccount(activityContext: Context) {
        if (_authUiState.value.isLoading || _authUiState.value.isDeletingAccount) return
        val uidToDelete = currentAuthUser.value?.uid ?: authRepository.getCurrentUser()?.uid
        _authUiState.update {
            it.copy(
                isDeletingAccount = true,
                errorMessage = null,
                infoMessage = null
            )
        }
        viewModelScope.launch {
            try {
                when (val cred = GoogleSignInHelper.requestGoogleIdToken(activityContext)) {
                    is GoogleSignInCredentialResult.Success -> {
                        when (val reauth = authRepository.reauthenticateWithGoogleIdToken(cred.idToken)) {
                            AuthActionResult.Success -> {
                                executeServerBackedAccountDeletion(uidToDelete)
                            }

                            is AuthActionResult.Failure -> {
                                _authUiState.update {
                                    it.copy(
                                        requiresReauthForDelete = true,
                                        errorMessage = reauth.message
                                    )
                                }
                            }
                        }
                    }

                    is GoogleSignInCredentialResult.Cancelled -> {
                        _authUiState.update {
                            it.copy(
                                requiresReauthForDelete = true,
                                infoMessage = cred.userMessage
                            )
                        }
                    }

                    is GoogleSignInCredentialResult.Failure -> {
                        _authUiState.update {
                            it.copy(
                                requiresReauthForDelete = true,
                                errorMessage = cred.message
                            )
                        }
                    }
                }
            } finally {
                _authUiState.update { it.copy(isDeletingAccount = false) }
            }
        }
    }

    /**
     * Güvenli, sunucu yetkili hesap silme akışı:
     * 1. Devam eden yerel tarama/AI/karşılaştırma işlerini iptal ederek yarış durumunu önler.
     * 2. Sunucudaki `deleteAccountGateway` çağrısıyla kişisel verileri + Auth hesabını siler ve
     *    gizlilik korumalı kota kimlik defterini mühürler (yerel silmeye geri düşmez).
     * 3. Yalnızca sunucu onayı sonrası yerel geçmiş, önbellek ve oturum durumunu temizler.
     */
    private suspend fun executeServerBackedAccountDeletion(deletedUid: String?) {
        primaryOcrJob?.cancel()
        aiJob?.cancel()
        chatJob?.cancel()
        compareDoc1Job?.cancel()
        compareDoc2Job?.cancel()
        compareJob?.cancel()

        when (val gatewayResult = secureAnalysisGateway.deleteAccount()) {
            is DeleteAccountGatewayResult.Success -> {
                if (!deletedUid.isNullOrBlank()) {
                    val deletedScope = HistoryOwnerScope.fromUid(deletedUid)
                    historyRepository.clearAllForOwner(deletedScope)
                    documentRightsRepository.clearOwnerData(deletedScope)
                    entitlementRepository.clearCachedEntitlementForUserSwitch(deletedUid)
                }
                // V12 A7: Cihaz içi geçici belge/kamera/PDF önbellekleri ve bellek içi belge durumları temizlenir
                kotlinx.coroutines.withContext(Dispatchers.IO) {
                    com.nasrii0133.anla.security.LocalAccountCleanupHelper.purgeTemporaryDocumentCaches(
                        appContext.cacheDir
                    )
                }
                ttsController.stop()
                pendingPdfExport = null
                _analysisState.value = AnalysisUiState()
                _chatState.value = ChatUiState()
                _comparisonState.value = ComparisonUiState()
                try {
                    authRepository.signOut()
                } catch (_: Exception) {
                    // Sunucu Auth silmesini tamamladığı için yerel oturum temizliği hatası akışı bozmaz.
                }
                GoogleSignInHelper.clearCredentialStateSafely(appContext)
                refreshedAuthUser.value = null

                val completionMsg = if (gatewayResult.hadActiveGooglePlaySubscription) {
                    "Hesabınız ve belgeleriniz silindi. Google Play aboneliğiniz otomatik iptal edilmez; Google Play üzerinden yönetebilirsiniz."
                } else {
                    "Hesabınız ve belgeleriniz silindi. Ücretsiz kullanım hakları hesabı yeniden oluşturarak sıfırlanmaz."
                }
                _authUiState.update {
                    it.copy(
                        requiresReauthForDelete = false,
                        errorMessage = null,
                        infoMessage = completionMsg
                    )
                }
                _events.send(AnlaUiEvent.NavigateAfterAccountDeleted)
                emitFeedback(completionMsg)
            }

            is DeleteAccountGatewayResult.RequiresRecentLogin -> {
                _authUiState.update {
                    it.copy(
                        requiresReauthForDelete = true,
                        errorMessage = gatewayResult.message
                    )
                }
            }

            is DeleteAccountGatewayResult.Failure -> {
                _authUiState.update {
                    it.copy(
                        requiresReauthForDelete = false,
                        errorMessage = gatewayResult.error.userMessage.ifBlank {
                            "Hesap silme işlemi şu anda tamamlanamadı. Lütfen internet bağlantınızı kontrol edip tekrar deneyin."
                        }
                    )
                }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        primaryOcrJob?.cancel()
        aiJob?.cancel()
        chatJob?.cancel()
        compareDoc1Job?.cancel()
        compareDoc2Job?.cancel()
        compareJob?.cancel()
        subscriptionPurchaseCoordinator.close()
        ttsController.release()
    }

    private fun resolveMimeType(context: Context, uri: Uri): String? {
        return try {
            context.contentResolver.getType(uri)?.trim()?.lowercase()
        } catch (_: Exception) {
            null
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
}
