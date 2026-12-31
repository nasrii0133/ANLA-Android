package com.nasrii0133.anla.gateway

import com.nasrii0133.anla.BuildConfig
import com.nasrii0133.anla.analysis.AnalysisErrorType
import com.nasrii0133.anla.analysis.AnalysisOutcome
import com.nasrii0133.anla.analysis.AnalysisSource
import com.nasrii0133.anla.analysis.GeminiDocumentAnalyzer
import com.nasrii0133.anla.analysis.OfflineRuleBasedAnalyzer
import com.nasrii0133.anla.compare.DocumentComparisonOutcome
import com.nasrii0133.anla.compare.DocumentComparisonService
import com.nasrii0133.anla.createTestPreferencesDataStore
import com.nasrii0133.anla.quota.DataStoreDocumentQuotaRepository
import com.nasrii0133.anla.quota.DocumentFingerprint
import com.nasrii0133.anla.quota.DocumentQuotaManager
import com.nasrii0133.anla.quota.DocumentQuotaState
import com.nasrii0133.anla.rag.DocumentQaService
import com.nasrii0133.anla.rag.RagAnswerOutcome
import com.nasrii0133.anla.subscription.EntitlementLoadState
import com.nasrii0133.anla.subscription.EntitlementQuotaUiStateMapper
import com.nasrii0133.anla.subscription.EntitlementSource
import com.nasrii0133.anla.subscription.PlanTier
import com.nasrii0133.anla.subscription.QuotaDecision
import com.nasrii0133.anla.subscription.QuotaEntitlementCoordinator
import com.nasrii0133.anla.subscription.SubscriptionStatus
import com.nasrii0133.anla.subscription.UserEntitlement
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/**
 * GATE 12 — Production default server gateway, server-authoritative entitlement/quota,
 * local bypass engeli, internal diagnostic UI dışlaması ve sürüm doğrulama testleri.
 */
class Gate12ProductionGatewayAndEntitlementTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun locateRepoRoot(): File {
        var cursor: File? = File(System.getProperty("user.dir") ?: ".")
        repeat(6) {
            val dir = cursor ?: return@repeat
            if (File(dir, "settings.gradle.kts").exists() && File(dir, "app/build.gradle.kts").exists()) {
                return dir
            }
            cursor = dir.parentFile
        }
        throw IllegalStateException("ANLA repository root bulunamadı")
    }

    @Test
    fun buildConfig_enablesProductionServerGatewayDisablesDiagnosticsAndAdvancesVersionPastV5() {
        assertEquals("com.nasrii0133.anla", BuildConfig.APPLICATION_ID)
        assertTrue("GATE 12 production default server gateway açık olmalı", BuildConfig.ENABLE_INTERNAL_SERVER_GATEWAY)
        assertFalse("Normal release/debug derlemede dahili tanı ekranı kapalı olmalı", BuildConfig.ENABLE_INTERNAL_GATEWAY_DIAGNOSTICS)
        assertTrue("versionCode Play Console V13'ten büyük olmalı", BuildConfig.VERSION_CODE > 13)
        assertEquals(14, BuildConfig.VERSION_CODE)
        assertEquals("1.1.3", BuildConfig.VERSION_NAME)
    }

    @Test
    fun gatewayProviderMatrix_enforcesProductionDefaultAndNeverAllowsReleaseEmulator() {
        // 1. Default Release -> PRODUCTION_SERVER (europe-west1, emulator yok)
        val releaseDefault = AnlaGatewayProvider.resolveDefaultEndpointConfig(
            isDebugBuild = false,
            internalServerGatewayEnabled = BuildConfig.ENABLE_INTERNAL_SERVER_GATEWAY
        )
        assertEquals(AiGatewayMode.PRODUCTION_SERVER, releaseDefault.mode)
        assertEquals("europe-west1", releaseDefault.region)
        assertNull(releaseDefault.emulatorHost)
        assertFalse(releaseDefault.isEmulatorConfigured)
        val releaseGw = AnlaGatewayProvider.createDefaultGateway(
            isDebugBuild = false,
            internalServerGatewayEnabled = BuildConfig.ENABLE_INTERNAL_SERVER_GATEWAY
        )
        assertTrue(releaseGw is FirebaseFunctionsSecureAnalysisGateway)

        // 2. Default Debug -> PRODUCTION_SERVER (legacy AI SDK yok)
        val debugDefault = AnlaGatewayProvider.resolveDefaultEndpointConfig(
            isDebugBuild = true,
            internalServerGatewayEnabled = BuildConfig.ENABLE_INTERNAL_SERVER_GATEWAY
        )
        assertEquals(AiGatewayMode.PRODUCTION_SERVER, debugDefault.mode)
        assertEquals("europe-west1", debugDefault.region)

        // 3. Explicit Disabled -> DISABLED + UnconfiguredServerAnalysisGateway (fail-closed)
        val disabledCfg = AnlaGatewayProvider.resolveDefaultEndpointConfig(
            isDebugBuild = false,
            internalServerGatewayEnabled = false
        )
        assertEquals(AiGatewayMode.DISABLED, disabledCfg.mode)
        assertTrue(
            AnlaGatewayProvider.createDefaultGateway(false, false) is UnconfiguredServerAnalysisGateway
        )

        // 4. Release Emulator Attempt -> DISABLED + UnconfiguredServerAnalysisGateway
        val blockedEmulator = AiGatewayModeResolver.resolveSafeConfig(
            requestedMode = AiGatewayMode.EMULATOR,
            isDebugBuild = false,
            productionServerEnabled = true
        )
        assertEquals(AiGatewayMode.DISABLED, blockedEmulator.mode)
        assertNull(blockedEmulator.emulatorHost)
    }

    @Test
    fun internalDiagnosticsUi_isExcludedFromNormalReleaseByDedicatedFlag() = runBlocking {
        // Default runner BuildConfig.ENABLE_INTERNAL_GATEWAY_DIAGNOSTICS == false ile başlar ve 0 ağ çağrısı yapar
        var transportCalls = 0
        val defaultRunner = InternalGatewayDiagnosticsRunner(
            gatewayFactory = {
                FirebaseFunctionsSecureAnalysisGateway(
                    transport = object : CallableTransport {
                        override suspend fun call(
                            functionName: String,
                            payload: Map<String, Any>,
                            timeoutMillis: Long
                        ): Any? {
                            transportCalls += 1
                            return null
                        }
                    }
                )
            }
        )
        val snap = defaultRunner.createInitialSnapshot("uid_user_123456")
        assertFalse(snap.isInternalBuildEnabled)
        assertEquals("INTERNAL_DISABLED", defaultRunner.runQuotaAndAppCheckTest(true).categoryLabel)
        assertEquals("INTERNAL_DISABLED", defaultRunner.runAiDisabledFailClosedTest().categoryLabel)
        assertEquals("INTERNAL_DISABLED", defaultRunner.runPrivilegeSpoofProbeTest().categoryLabel)
        assertEquals("INTERNAL_DISABLED", defaultRunner.runControlledSingleSyntheticAnalysisTest().categoryLabel)
        assertEquals(0, transportCalls)

        // Kaynak düzeyinde UI yönlendirme ve ekran koruma kontrolü
        val root = locateRepoRoot()
        val navHost = File(root, "app/src/main/java/com/nasrii0133/anla/navigation/AnlaNavHost.kt").readText()
        val settings = File(root, "app/src/main/java/com/nasrii0133/anla/ui/screens/settings/SettingsScreen.kt").readText()
        val diagScreen = File(root, "app/src/main/java/com/nasrii0133/anla/ui/screens/settings/InternalGatewayDiagnosticsScreen.kt").readText()

        assertTrue(navHost.contains("BuildConfig.ENABLE_INTERNAL_GATEWAY_DIAGNOSTICS"))
        assertFalse(navHost.contains("BuildConfig.ENABLE_INTERNAL_SERVER_GATEWAY"))
        assertTrue(settings.contains("BuildConfig.ENABLE_INTERNAL_GATEWAY_DIAGNOSTICS"))
        assertFalse(settings.contains("BuildConfig.ENABLE_INTERNAL_SERVER_GATEWAY"))
        assertTrue(diagScreen.contains("BuildConfig.ENABLE_INTERNAL_GATEWAY_DIAGNOSTICS"))
        assertFalse(diagScreen.contains("BuildConfig.ENABLE_INTERNAL_SERVER_GATEWAY"))
    }

    @Test
    fun viewModel_wiresServerAuthoritativeEntitlementAndQuotaSyncingGateway() {
        val root = locateRepoRoot()
        val vm = File(root, "app/src/main/java/com/nasrii0133/anla/viewmodel/AnlaAppViewModel.kt").readText()
        assertTrue(vm.contains("FutureServerEntitlementRepository"))
        assertTrue(vm.contains("QuotaSyncingSecureAnalysisGateway"))
        assertTrue(vm.contains("AnlaGatewayProvider.createDefaultGateway()"))
        assertFalse(vm.contains("LocalFreeEntitlementRepository"))
    }

    @Test
    fun serverAuthoritativeEntitlement_blocksLocalDataClearBypassAndSyncsOnRestart() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            // Yerel DataStore tamamen sıfır (0/5 — uygulama verisi temizlenmiş senaryo)
            val dataStore = createTestPreferencesDataStore(
                File(tempFolder.root, "cleared_local_quota.preferences_pb"),
                scope
            )
            val localQuotaManager = DocumentQuotaManager(DataStoreDocumentQuotaRepository(dataStore))
            assertEquals(0, localQuotaManager.getCurrentState().usedDocuments)

            // Sunucu 5/5 kota dolu bildiriyor (SERVER_VERIFIED)
            val exhaustedServerGateway = FakeSecureAnalysisGateway(userId = "uid_cleared_device", freeLimit = 5)
            for (i in 1..5) {
                exhaustedServerGateway.analyzeDocument(
                    SecureAnalysisRequest(
                        operationId = OperationId.generate("seed"),
                        operationType = GatewayOperationType.DOCUMENT_ANALYSIS,
                        text = "Sunucu önceki cihaz belgesi #$i"
                    )
                )
            }
            assertEquals(5, exhaustedServerGateway.getQuotaStatus().consumedUniqueDocuments)

            val serverRepo = FutureServerEntitlementRepository(
                gatewayProvider = { exhaustedServerGateway },
                localFreeUsedProvider = { localQuotaManager.getCurrentState().usedDocuments }
            )
            val authFlow = MutableStateFlow<String?>("uid_cleared_device")
            val coordinator = QuotaEntitlementCoordinator(
                quotaManager = localQuotaManager,
                entitlementRepository = serverRepo,
                authUserIdFlow = authFlow,
                scope = scope,
                sharingStarted = SharingStarted.Eagerly
            )

            // Uygulama açılışında otomatik sunucu senkronizasyonu 5/5 dolu görmeli (yerel 0/5 bypass edemez!)
            val syncedUi = coordinator.uiState.first { !it.isLoading && it.entitlementSource == EntitlementSource.SERVER_VERIFIED }
            assertEquals(PlanTier.FREE, syncedUi.activePlan)
            assertEquals(5, syncedUi.usedDocuments)
            assertEquals(0, syncedUi.remainingDocuments)
            assertTrue(syncedUi.isQuotaExhausted)

            // Yeni belge ve kamera taraması sunucu kotası nedeniyle reddedilmeli
            val docHash = requireNotNull(DocumentFingerprint.sha256FromText("6. yeni belge bypass denemesi"))
            val decision = coordinator.evaluateDocumentAccess(docHash)
            assertTrue("Yerel veri temizlense bile sunucu 5/5 kotası engellemeli", decision is QuotaDecision.LimitReached)
            assertFalse(coordinator.canStartCameraCapture())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun quotaSyncingGateway_updatesServerEntitlementOnSuccessAndPreservesOnFailureAcrossAllServices() = runBlocking {
        val fakeGateway = FakeSecureAnalysisGateway(userId = "uid_sync_live", freeLimit = 5)
        val serverRepo = FutureServerEntitlementRepository(
            gatewayProvider = { fakeGateway },
            localFreeUsedProvider = { 0 }
        )
        // Saf JVM birim testlerinde org.json.JSONObject Android stub'ına takılmamak için
        // FakeSecureAnalysisGateway'in gerçek kota/kill-switch/dedup mantığını koruyup
        // parser'lara düz Türkçe yanıt iletir.
        val jvmFriendlyDelegate = object : SecureAnalysisGateway {
            override suspend fun analyzeDocument(request: SecureAnalysisRequest): SecureAnalysisResult {
                return when (val res = fakeGateway.analyzeDocument(request)) {
                    is SecureAnalysisResult.Success -> res.copy(
                        structuredJson = when (request.operationType) {
                            GatewayOperationType.DOCUMENT_ANALYSIS ->
                                "Sözleşme bedeli ve ödeme şartları sade Türkçe ile özetlendi."
                            GatewayOperationType.DOCUMENT_RAG ->
                                "Belgeye göre ödeme günü her ayın 15 Mayıs tarihidir."
                            GatewayOperationType.DOCUMENT_COMPARE ->
                                "İki belge arasında başlık ve içerik farkları tespit edildi."
                        }
                    )
                    is SecureAnalysisResult.Failure -> res
                }
            }

            override suspend fun getQuotaStatus(): RemoteQuotaSnapshot = fakeGateway.getQuotaStatus()
        }
        val syncingGateway = QuotaSyncingSecureAnalysisGateway(
            delegate = jvmFriendlyDelegate,
            onQuotaSnapshot = { snapshot -> serverRepo.applyServerQuotaSnapshot(snapshot) }
        )

        // 1. Başarılı belge analizi -> sunucu 1/5 commit, entitlement anında 1/5 SERVER_VERIFIED olur
        val analyzer = GeminiDocumentAnalyzer(gateway = syncingGateway)
        val okAnalysis = analyzer.analyze("Sözleşme bedeli 20.000 TL'dir.")
        assertTrue(okAnalysis is AnalysisOutcome.Success)

        val stateAfter1 = serverRepo.observeEntitlement("uid_sync_live").first() as EntitlementLoadState.Ready
        assertEquals(EntitlementSource.SERVER_VERIFIED, stateAfter1.entitlement.source)
        assertEquals(1, stateAfter1.entitlement.freeUsedDocuments)

        // 2. Kill switch / hata -> kota düşmez (hâlâ 1/5)
        fakeGateway.aiEnabled = false
        val failedAnalysis = analyzer.analyze("İkinci belge — AI kapalı")
        assertTrue(failedAnalysis is AnalysisOutcome.Failure)
        assertEquals(AnalysisErrorType.CONFIGURATION_ERROR, (failedAnalysis as AnalysisOutcome.Failure).type)
        assertEquals(1, fakeGateway.getQuotaStatus().consumedUniqueDocuments)

        // 3. Başarılı RAG ve Karşılaştırma -> sunucu senkronizasyonu tutarlı çalışır
        fakeGateway.aiEnabled = true
        val qaService = DocumentQaService(gateway = syncingGateway)
        val ragRes = qaService.askQuestion("Bölüm 1: Ödeme günü 15 Mayıs.", "Ödeme günü ne zaman?")
        assertTrue(ragRes is RagAnswerOutcome.Success)

        val cmpService = DocumentComparisonService(gateway = syncingGateway)
        val cmpRes = cmpService.compare("Belge A metni", "Belge B metni")
        assertTrue(cmpRes is DocumentComparisonOutcome.Success)

        val finalState = serverRepo.observeEntitlement("uid_sync_live").first() as EntitlementLoadState.Ready
        assertEquals(EntitlementSource.SERVER_VERIFIED, finalState.entitlement.source)
        assertEquals(fakeGateway.getQuotaStatus().consumedUniqueDocuments, finalState.entitlement.freeUsedDocuments)
    }

    @Test
    fun offlineErrorAfterServerSync_preservesHighWaterMarkAndNeverGrantsPaidTier() = runBlocking {
        var shouldFail = false
        val flakeyGateway = object : SecureAnalysisGateway {
            override suspend fun analyzeDocument(request: SecureAnalysisRequest): SecureAnalysisResult {
                throw IOException("offline")
            }

            override suspend fun getQuotaStatus(): RemoteQuotaSnapshot {
                if (shouldFail) throw IOException("offline")
                return RemoteQuotaSnapshot(
                    userId = "uid_flakey",
                    plan = PlanTier.FREE,
                    freeUniqueDocumentLimit = 5,
                    consumedUniqueDocuments = 4,
                    remainingUniqueDocuments = 1,
                    aiEnabled = false,
                    entitlement = RemoteEntitlementSnapshot(
                        userId = "uid_flakey",
                        plan = PlanTier.FREE,
                        status = SubscriptionStatus.NONE,
                        source = EntitlementSource.SERVER_VERIFIED
                    )
                )
            }
        }

        val repo = FutureServerEntitlementRepository(
            gatewayProvider = { flakeyGateway },
            localFreeUsedProvider = { 0 }
        )

        val onlineState = repo.refreshEntitlement("uid_flakey") as EntitlementLoadState.Ready
        assertEquals(4, onlineState.entitlement.freeUsedDocuments)
        assertEquals(EntitlementSource.SERVER_VERIFIED, onlineState.entitlement.source)

        shouldFail = true
        val offlineState = repo.refreshEntitlement("uid_flakey") as EntitlementLoadState.Error
        assertEquals(PlanTier.FREE, offlineState.cachedEntitlement?.plan)
        assertEquals(EntitlementSource.CACHED_DISPLAY_ONLY, offlineState.cachedEntitlement?.source)
        assertEquals(4, offlineState.cachedEntitlement?.freeUsedDocuments)

        // UI mapper yerel 0/5 olsa bile cached 4/5'i düşürmez
        val mapped = EntitlementQuotaUiStateMapper.map(
            entitlementLoadState = offlineState,
            quotaState = DocumentQuotaState(isLoaded = true)
        )
        assertEquals(PlanTier.FREE, mapped.activePlan)
        assertEquals(4, mapped.usedDocuments)
        assertEquals(1, mapped.remainingDocuments)
        assertEquals(EntitlementSource.CACHED_DISPLAY_ONLY, mapped.entitlementSource)
    }

    @Test
    fun offlineRuleBasedAnalyzer_remainsAvailableWithoutAuthOrNetwork() = runBlocking {
        val offline = OfflineRuleBasedAnalyzer()
        val outcome = offline.analyze(
            "Bu kira sözleşmesi 01.01.2027 tarihinde yürürlüğe girer. " +
                "Aylık kira bedeli her ayın beşinci günü banka hesabına yatırılır."
        )
        assertTrue(outcome is AnalysisOutcome.Success)
        outcome as AnalysisOutcome.Success
        assertEquals(AnalysisSource.OFFLINE_RULE_BASED, outcome.result.source)
        assertTrue(outcome.result.summary.contains("kira"))
    }

    @Test
    fun appCheckSourceSets_isolateDebugProviderAndKeepPlayIntegrityInRelease() {
        val root = locateRepoRoot()
        val releaseInstaller = File(root, "app/src/release/java/com/nasrii0133/anla/security/AppCheckProviderInstaller.kt").readText()
        val debugInstaller = File(root, "app/src/debug/java/com/nasrii0133/anla/security/AppCheckProviderInstaller.kt").readText()

        assertTrue(releaseInstaller.contains("PlayIntegrityAppCheckProviderFactory"))
        assertFalse(releaseInstaller.contains("DebugAppCheckProviderFactory"))
        assertTrue(releaseInstaller.contains("IS_DEBUG_PROVIDER: Boolean = false"))

        assertTrue(debugInstaller.contains("DebugAppCheckProviderFactory"))
        assertFalse(debugInstaller.contains("PlayIntegrityAppCheckProviderFactory"))
    }
}
