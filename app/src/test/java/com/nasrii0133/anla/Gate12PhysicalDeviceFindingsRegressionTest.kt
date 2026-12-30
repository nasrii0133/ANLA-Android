package com.nasrii0133.anla

import androidx.compose.ui.graphics.Color
import com.nasrii0133.anla.analysis.AnalysisErrorType
import com.nasrii0133.anla.analysis.AnalysisOutcome
import com.nasrii0133.anla.analysis.GeminiDocumentAnalyzer
import com.nasrii0133.anla.analysis.OfflineRuleBasedAnalyzer
import com.nasrii0133.anla.auth.AuthActionResult
import com.nasrii0133.anla.auth.AuthBackend
import com.nasrii0133.anla.auth.AuthErrorMapper
import com.nasrii0133.anla.auth.AuthUser
import com.nasrii0133.anla.auth.AuthUserActionResult
import com.nasrii0133.anla.auth.FirebaseAuthRepository
import com.nasrii0133.anla.auth.GoogleSignInErrorClassifier
import com.nasrii0133.anla.gateway.FakeSecureAnalysisGateway
import com.nasrii0133.anla.gateway.FutureServerEntitlementRepository
import com.nasrii0133.anla.gateway.GatewayOperationType
import com.nasrii0133.anla.gateway.OperationId
import com.nasrii0133.anla.gateway.QuotaSyncingSecureAnalysisGateway
import com.nasrii0133.anla.gateway.RemoteEntitlementSnapshot
import com.nasrii0133.anla.gateway.RemoteQuotaSnapshot
import com.nasrii0133.anla.gateway.SecureAnalysisGateway
import com.nasrii0133.anla.gateway.SecureAnalysisRequest
import com.nasrii0133.anla.gateway.SecureAnalysisResult
import com.nasrii0133.anla.quota.DataStoreDocumentQuotaRepository
import com.nasrii0133.anla.quota.DocumentFeatureType
import com.nasrii0133.anla.quota.DocumentFingerprint
import com.nasrii0133.anla.quota.DocumentQuotaManager
import com.nasrii0133.anla.quota.DocumentQuotaState
import com.nasrii0133.anla.quota.DocumentRightsRepository
import com.nasrii0133.anla.quota.QuotaCommitResult
import com.nasrii0133.anla.settings.AppThemeMode
import com.nasrii0133.anla.settings.ThemePreferenceRepository
import com.nasrii0133.anla.subscription.EntitlementLoadState
import com.nasrii0133.anla.subscription.EntitlementQuotaUiStateMapper
import com.nasrii0133.anla.subscription.EntitlementSource
import com.nasrii0133.anla.subscription.PlanTier
import com.nasrii0133.anla.subscription.ProcessingCompletionOutcome
import com.nasrii0133.anla.subscription.QuotaDecision
import com.nasrii0133.anla.subscription.QuotaEntitlementCoordinator
import com.nasrii0133.anla.subscription.SubscriptionStatus
import com.nasrii0133.anla.ui.theme.AnlaDarkColorScheme
import com.nasrii0133.anla.ui.theme.AnlaLightColorScheme
import com.nasrii0133.anla.ui.theme.resolveDarkTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * GATE 12 — Fiziksel cihaz bulguları (Google Auth, kota tek kaynağı / senkronizasyonu ve
 * Açık/Koyu tema WCAG kontrast & MIUI Force Dark koruması) için kapsamlı regresyon testleri.
 */
class Gate12PhysicalDeviceFindingsRegressionTest {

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

    // =========================================================================
    // BULGU 1 — Google Auth kök neden, hata sınıflandırma, yeni/mevcut kullanıcı
    // =========================================================================

    @Test
    fun googleSignInErrorClassifier_classifiesOAuthSha1MismatchNetworkAndCancelSafely() {
        val (devMsg, devCode) = GoogleSignInErrorClassifier.classifyRawMessage(
            "com.google.android.gms.common.api.ApiException: 10: DEVELOPER_ERROR",
            includeInternalDiagnostics = false
        )
        assertEquals(GoogleSignInErrorClassifier.CODE_OAUTH_CONFIG, devCode)
        assertTrue(devMsg.contains("Google ile giriş"))
        assertFalse(devMsg.contains("GOOGLE_OAUTH_"))
        assertFalse(devMsg.contains("SHA-1"))

        val (reauthMsg, reauthCode) = GoogleSignInErrorClassifier.classifyRawMessage(
            "[28444] Developer console is not set up correctly / caller is not authorized",
            includeInternalDiagnostics = true
        )
        assertEquals(GoogleSignInErrorClassifier.CODE_OAUTH_CONFIG, reauthCode)
        assertTrue(reauthMsg.contains("GOOGLE_OAUTH_CONFIG_ERROR"))

        val (status16Msg, status16Code) = GoogleSignInErrorClassifier.classifyRawMessage(
            "[16] Account reauth failed."
        )
        assertEquals(GoogleSignInErrorClassifier.CODE_OAUTH_REAUTH_16, status16Code)
        assertFalse(status16Msg.contains("AIza"))

        val (netMsg, netCode) = GoogleSignInErrorClassifier.classifyRawMessage(
            "Unable to resolve host: network timeout"
        )
        assertEquals(GoogleSignInErrorClassifier.CODE_NETWORK, netCode)
        assertTrue(netMsg.contains("İnternet"))

        assertTrue(GoogleSignInErrorClassifier.isCancellationMessage("activity is cancelled by the user."))
        assertFalse(GoogleSignInErrorClassifier.isCancellationMessage("developer error"))
    }

    @Test
    fun googleAuthErrorMapper_doesNotShowEmailPasswordMessageForGoogleInvalidCredential() {
        val fakeError = RuntimeException("unexpected google error")
        val msg = AuthErrorMapper.mapGoogleAuthExceptionToMessage(
            throwable = fakeError,
            fallbackMessage = "Google ile giriş tamamlanamadı."
        )
        assertEquals("Google ile giriş tamamlanamadı.", msg)
        assertFalse(msg.contains("şifre hatalı"))
    }

    @Test
    fun googleAuth_newUserAutoRegistration_andExistingUserSignIn_andSignOutResignIn() = runBlocking {
        val usersByToken = mapOf(
            "token-new-google" to AuthUser(
                uid = "uid-google-new-001",
                email = "yeni.google@example.com",
                isEmailVerified = true,
                displayName = "Yeni Google Kullanıcı",
                providerIds = listOf("google.com")
            ),
            "token-existing-google" to AuthUser(
                uid = "uid-google-existing-002",
                email = "mevcut.google@example.com",
                isEmailVerified = true,
                displayName = "Mevcut Google Kullanıcı",
                providerIds = listOf("google.com")
            )
        )
        val createdUids = mutableSetOf("uid-google-existing-002")
        var currentUser: AuthUser? = null

        val fakeBackend = object : AuthBackend {
            override fun isAvailable(): Boolean = true
            override fun currentUser(): AuthUser? = currentUser
            override fun observeUser(onUserChanged: (AuthUser?) -> Unit): () -> Unit {
                onUserChanged(currentUser)
                return {}
            }
            override suspend fun signInWithEmail(email: String, password: String): AuthUser {
                val u = AuthUser("uid-email-reg", email, true, "Email User", providerIds = listOf("password"))
                currentUser = u
                return u
            }
            override suspend fun signUpWithEmail(email: String, password: String, displayName: String?): Pair<AuthUser, Boolean> {
                val u = AuthUser("uid-email-new", email, false, displayName, providerIds = listOf("password"))
                currentUser = u
                return u to true
            }
            override suspend fun signInWithGoogleIdToken(idToken: String): AuthUser {
                val u = usersByToken[idToken] ?: throw IllegalArgumentException("Invalid token")
                createdUids.add(u.uid) // İlk girişte otomatik kayıt, mevcutsa giriş
                currentUser = u
                return u
            }
            override suspend fun sendEmailVerification() = Unit
            override suspend fun reloadCurrentUser(): AuthUser = requireNotNull(currentUser)
            override suspend fun sendPasswordResetEmail(email: String) = Unit
            override fun signOut() { currentUser = null }
            override suspend fun reauthenticateWithEmail(password: String) = Unit
            override suspend fun reauthenticateWithGoogleIdToken(idToken: String) = Unit
            override suspend fun deleteCurrentAccount() { currentUser = null }
        }

        val repo = FirebaseAuthRepository(fakeBackend)

        // 1. Daha önce ANLA hesabı olmayan Google hesabı -> otomatik kayıt + emailVerified=true
        val newRes = repo.signInWithGoogleIdToken("token-new-google")
        assertTrue(newRes is AuthUserActionResult.Success)
        val newUser = (newRes as AuthUserActionResult.Success).user
        assertEquals("uid-google-new-001", newUser.uid)
        assertTrue(newUser.isEmailVerified)
        assertTrue(newUser.hasGoogleProvider)
        assertTrue("uid-google-new-001" in createdUids)

        // 2. Çıkış ve mevcut Google hesabıyla yeniden giriş
        assertEquals(AuthActionResult.Success, repo.signOut())
        assertNull(repo.getCurrentUser())

        val existingRes = repo.signInWithGoogleIdToken("token-existing-google")
        assertTrue(existingRes is AuthUserActionResult.Success)
        assertEquals("uid-google-existing-002", (existingRes as AuthUserActionResult.Success).user.uid)

        // 3. E-posta kayıt ve doğrulama regresyonu bozulmamalı
        assertEquals(AuthActionResult.Success, repo.signOut())
        val emailSignUp = repo.signUpWithEmail("reg@example.com", "Sifre123", "Test")
        assertTrue(emailSignUp is AuthUserActionResult.Success)
        assertTrue((emailSignUp as AuthUserActionResult.Success).verificationEmailSent)
        assertFalse(emailSignUp.user.isEmailVerified)
    }

    @Test
    fun authScreensNavHostAndGoogleServices_satisfyErrorVisibilityNavigationAndOAuthConfig() {
        val root = locateRepoRoot()
        val authScreens = File(root, "app/src/main/java/com/nasrii0133/anla/ui/AuthScreens.kt").readText()
        val navHost = File(root, "app/src/main/java/com/nasrii0133/anla/navigation/AnlaNavHost.kt").readText()
        val googleServices = File(root, "app/google-services.json").readText()

        // Hata banner'ı hem giriş hem kayıt ekranında e-posta ayırıcısından (AuthDividerRow) önce görünür olmalı
        val signInBlock = authScreens.substringAfter("fun AuthSignInScreen").substringBefore("fun AuthSignUpScreen")
        val signUpBlock = authScreens.substringAfter("fun AuthSignUpScreen").substringBefore("fun AuthEmailVerificationScreen")
        assertTrue(signInBlock.indexOf("AuthBannerCard") in 0 until signInBlock.indexOf("AuthDividerRow"))
        assertTrue(signUpBlock.indexOf("AuthBannerCard") in 0 until signUpBlock.indexOf("AuthDividerRow"))

        // Başarılı giriş sonrasında Ana Sayfa'ya (AnlaRoutes.HOME) yönlendirme ve collectLatest iptal koruması
        val authSuccessBlock = navHost.substringAfter("AnlaUiEvent.NavigateAfterAuthSuccess ->")
            .substringBefore("AnlaUiEvent.NavigateToEmailVerification ->")
        assertTrue(authSuccessBlock.contains("AnlaRoutes.HOME"))
        assertTrue(
            "AnlaNavHost ardışık navigasyon+snackbar olaylarını düşürmemek için collect kullanmalı",
            navHost.contains("viewModel.events.collect {")
        )
        assertFalse(
            "AnlaNavHost events akışında collectLatest kullanmamalı",
            navHost.contains("viewModel.events.collectLatest")
        )

        // google-services.json: Web client (type=3) + debug + upload + Play App Signing Classic Key SHA-1 Android OAuth client mevcut
        assertTrue(googleServices.contains("\"client_type\": 3"))
        assertTrue(googleServices.contains("466400795086-vvgrg2qi5dcbd1pb7qev9gjcgn9ffjcn.apps.googleusercontent.com"))
        assertTrue(googleServices.contains("cd10d724baf5ea7a42c4fc3a3b912738849a8459"))
        assertTrue(googleServices.contains("5535bfcc79fdaf756e6c5598d6589b253174b8bf"))
        assertTrue(googleServices.contains("31410bb22381943c51dcf60c3a76b2a31c49229e"))
        assertTrue(googleServices.contains("466400795086-67oe7pv7shn1mk5mm10a6374p3io3tt7.apps.googleusercontent.com"))
    }

    // =========================================================================
    // BULGU 2 — Tek yetkili kota kaynağı, 5->4->3->5 hatasının giderilmesi,
    //           hesap izolasyonu, offline doğrulanmamış durum, eşzamanlılık
    // =========================================================================

    @Test
    fun signedInUser_documentCentricScanQuota_syncsServerAuthoritativelyWithout5To4To3To5Desync() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val dataStore = createTestPreferencesDataStore(
                File(tempFolder.root, "signed_in_doc_centric.preferences_pb"),
                scope
            )
            val rightsStore = createTestPreferencesDataStore(
                File(tempFolder.root, "signed_in_doc_centric_rights.preferences_pb"),
                scope
            )
            val quotaManager = DocumentQuotaManager(DataStoreDocumentQuotaRepository(dataStore))
            val rightsRepo = DocumentRightsRepository(rightsStore)
            // Sunucu AI kapalı (aiEnabled=false), kullanıcının 5/5 tarama hakkı var
            val serverGateway = FakeSecureAnalysisGateway(
                userId = "uid_v6_tester",
                freeLimit = 5
            ).apply {
                aiEnabled = false
            }
            val serverRepo = FutureServerEntitlementRepository(
                gatewayProvider = { serverGateway },
                localFreeUsedProvider = { quotaManager.getCurrentState().usedDocuments },
                onServerSnapshotSynced = { uid, snap ->
                    rightsRepo.syncFromServerSnapshot("user:$uid", snap.knownDocumentFingerprints, snap.documentFeatureRights)
                }
            )
            val syncingGw = QuotaSyncingSecureAnalysisGateway(
                delegate = serverGateway,
                onQuotaSnapshot = { serverRepo.applyServerQuotaSnapshot(it) }
            )
            val authFlow = MutableStateFlow<String?>("uid_v6_tester")
            val coordinator = QuotaEntitlementCoordinator(
                quotaManager = quotaManager,
                entitlementRepository = serverRepo,
                authUserIdFlow = authFlow,
                scope = scope,
                sharingStarted = SharingStarted.Eagerly,
                documentRightsRepository = rightsRepo,
                documentScanRegistrar = { req -> syncingGw.registerDocumentScan(req) }
            )

            // Başlangıç: SERVER_VERIFIED 5/5
            val initialUi = coordinator.uiState.first {
                !it.isLoading && it.entitlementSource == EntitlementSource.SERVER_VERIFIED
            }
            assertEquals(5, initialUi.remainingDocuments)
            assertEquals(0, initialUi.usedDocuments)
            assertTrue(initialUi.hasVerifiedQuota)

            // 1. Yeni benzersiz Belge 1 taraması: sunucuda 5/5 -> 4/5 düşer (misafir yerel DataStore'a yazılmaz!)
            val doc1Hash = requireNotNull(DocumentFingerprint.sha256FromText("Taranan Belge 1"))
            val scan1 = coordinator.registerDocumentScan(
                canonicalDocumentId = doc1Hash,
                fileHash = doc1Hash,
                extractionFeature = DocumentFeatureType.OCR_EXTRACTION,
                outcome = ProcessingCompletionOutcome.SUCCEEDED
            )
            assertTrue(scan1 is QuotaCommitResult.Consumed)
            assertEquals(4, (scan1 as QuotaCommitResult.Consumed).remainingDocuments)
            assertEquals(0, quotaManager.getCurrentState().usedDocuments)

            // 2. Aynı Belge 1 tekrarı: 4/5 korunur (ek hak düşmez)
            val scan1Repeat = coordinator.registerDocumentScan(
                canonicalDocumentId = doc1Hash,
                fileHash = doc1Hash,
                extractionFeature = DocumentFeatureType.OCR_EXTRACTION,
                outcome = ProcessingCompletionOutcome.SUCCEEDED
            )
            assertTrue(scan1Repeat is QuotaCommitResult.AlreadyCounted)
            assertEquals(4, (scan1Repeat as QuotaCommitResult.AlreadyCounted).remainingDocuments)

            // 3. Yeni Belge 2 karşılaştırma için yüklendiğinde: 4/5 -> 3/5
            val doc2Hash = requireNotNull(DocumentFingerprint.sha256FromText("Karsilastirma Belge 2"))
            val scan2 = coordinator.registerDocumentScan(
                canonicalDocumentId = doc2Hash,
                fileHash = doc2Hash,
                extractionFeature = DocumentFeatureType.PDF_PROCESSING,
                outcome = ProcessingCompletionOutcome.SUCCEEDED
            )
            assertTrue(scan2 is QuotaCommitResult.Consumed)
            assertEquals(3, (scan2 as QuotaCommitResult.Consumed).remainingDocuments)

            // 4. Offline Hızlı Özet ve AI bakım hatası ana tarama kotasını DEĞİŞTİRMEZ (3/5 kalır)
            val offlineResult = OfflineRuleBasedAnalyzer().analyze("Kira sözleşmesi ödeme tarihi 15 Mayıs 2027.")
            assertTrue(offlineResult is AnalysisOutcome.Success)

            val aiOutcome = GeminiDocumentAnalyzer(gateway = syncingGw).analyze("Test belge")
            assertTrue(aiOutcome is AnalysisOutcome.Failure)
            assertEquals(AnalysisErrorType.CONFIGURATION_ERROR, (aiOutcome as AnalysisOutcome.Failure).type)

            // Tüm ekranların (Home/Scan/Compare/Profile) bağlandığı tek StateFlow tutarlı şekilde 3/5 kalır
            val afterAllUi = coordinator.uiState.first { it.usedDocuments == 2 }
            assertEquals(3, afterAllUi.remainingDocuments)
            assertEquals(2, afterAllUi.usedDocuments)
            assertEquals(EntitlementSource.SERVER_VERIFIED, afterAllUi.entitlementSource)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun signedInUser_offlineOnColdStart_neverDisplaysMisleadingFiveOfFive() = runBlocking {
        val offlineGateway = object : SecureAnalysisGateway {
            override suspend fun analyzeDocument(request: SecureAnalysisRequest): SecureAnalysisResult {
                throw IOException("no internet")
            }
            override suspend fun getQuotaStatus(): RemoteQuotaSnapshot {
                throw IOException("no internet")
            }
        }
        val repo = FutureServerEntitlementRepository(
            gatewayProvider = { offlineGateway },
            localFreeUsedProvider = { 0 }
        )

        val errState = repo.refreshEntitlement("uid_offline_cold") as EntitlementLoadState.Error
        assertNotNull(errState.cachedEntitlement)
        assertNull("Sunucuya hiç erişilemediyse verifiedAtMillis null olmalı", errState.cachedEntitlement?.verifiedAtMillis)

        val uiState = EntitlementQuotaUiStateMapper.map(
            entitlementLoadState = errState,
            quotaState = DocumentQuotaState(isLoaded = true)
        )
        assertFalse("Sunucuya erişilemediğinde doğrulanmamış kota 5/5 gibi gösterilmemeli", uiState.hasVerifiedQuota)
        assertEquals(0, uiState.remainingDocuments)
        assertEquals(PlanTier.FREE, uiState.activePlan)
        assertNotNull(uiState.errorMessage)
    }

    @Test
    fun accountIsolation_guestLocalHashesNeverBleedIntoSignedInUser_andUserSwitchClearsCache() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val dataStore = createTestPreferencesDataStore(
                File(tempFolder.root, "account_isolation.preferences_pb"),
                scope
            )
            val quotaManager = DocumentQuotaManager(DataStoreDocumentQuotaRepository(dataStore))
            // Misafir olarak 2 yerel belge işlenmiş olsun
            val g1 = requireNotNull(DocumentFingerprint.sha256FromText("Misafir Belge 1"))
            val g2 = requireNotNull(DocumentFingerprint.sha256FromText("Misafir Belge 2"))
            assertTrue(quotaManager.commitSuccessfulProcessing(g1) is QuotaCommitResult.Consumed)
            assertTrue(quotaManager.commitSuccessfulProcessing(g2) is QuotaCommitResult.Consumed)
            assertEquals(2, quotaManager.getCurrentState().usedDocuments)

            // Sunucuda User A = 0/5 kullanmış, User B = 3/5 kullanmış
            val gwA = FakeSecureAnalysisGateway(userId = "uid-A", freeLimit = 5)
            val gwB = FakeSecureAnalysisGateway(userId = "uid-B", freeLimit = 5)
            repeat(3) { idx ->
                gwB.analyzeDocument(
                    SecureAnalysisRequest(
                        operationId = OperationId.generate("b$idx"),
                        operationType = GatewayOperationType.DOCUMENT_ANALYSIS,
                        text = "User B sunucu belgesi #$idx"
                    )
                )
            }

            val repo = FutureServerEntitlementRepository(
                gatewayProvider = { uid -> if (uid == "uid-B") gwB else gwA },
                localFreeUsedProvider = { quotaManager.getCurrentState().usedDocuments }
            )
            val authFlow = MutableStateFlow<String?>(null)
            val coordinator = QuotaEntitlementCoordinator(
                quotaManager = quotaManager,
                entitlementRepository = repo,
                authUserIdFlow = authFlow,
                scope = scope,
                sharingStarted = SharingStarted.Eagerly
            )

            // Misafir: 3/5 kalan (yerel)
            val guestUi = coordinator.uiState.first { !it.isLoading && it.isGuest }
            assertEquals(3, guestUi.remainingDocuments)

            // User A giriş: sunucu 0/5 -> 5/5 kalan (misafir 2 belgesi sızmamalı!)
            authFlow.value = "uid-A"
            val userAUi = coordinator.uiState.first {
                !it.isLoading && !it.isGuest && it.entitlementSource == EntitlementSource.SERVER_VERIFIED
            }
            assertEquals(0, userAUi.usedDocuments)
            assertEquals(5, userAUi.remainingDocuments)

            // User B giriş: User A önbelleği temizlenip User B'nin sunucu 3/5'i (kalan 2/5) görünmeli
            authFlow.value = "uid-B"
            val userBUi = coordinator.uiState.first {
                !it.isLoading && !it.isGuest && it.usedDocuments == 3
            }
            assertEquals(2, userBUi.remainingDocuments)

            // Çıkış -> tekrar misafir yerel kotasına (3/5) döner
            authFlow.value = null
            val backGuest = coordinator.uiState.first { !it.isLoading && it.isGuest }
            assertEquals(3, backGuest.remainingDocuments)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun concurrentServerAiAndLocalOps_remainRaceSafeAndConsistent() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val dataStore = createTestPreferencesDataStore(
                File(tempFolder.root, "concurrent_signed_in.preferences_pb"),
                scope
            )
            val quotaManager = DocumentQuotaManager(DataStoreDocumentQuotaRepository(dataStore))
            val fakeGateway = FakeSecureAnalysisGateway(userId = "uid_race", freeLimit = 5).apply {
                aiEnabled = true
            }
            val serverRepo = FutureServerEntitlementRepository(
                gatewayProvider = { fakeGateway },
                localFreeUsedProvider = { quotaManager.getCurrentState().usedDocuments }
            )
            val syncingGw = QuotaSyncingSecureAnalysisGateway(
                delegate = fakeGateway,
                onQuotaSnapshot = { serverRepo.applyServerQuotaSnapshot(it) }
            )
            val rightsStore = createTestPreferencesDataStore(
                File(tempFolder.root, "concurrent_signed_in_rights.preferences_pb"),
                scope
            )
            val rightsRepo = DocumentRightsRepository(rightsStore)
            val coordinator = QuotaEntitlementCoordinator(
                quotaManager = quotaManager,
                entitlementRepository = serverRepo,
                authUserIdFlow = MutableStateFlow("uid_race"),
                scope = scope,
                sharingStarted = SharingStarted.Eagerly,
                documentRightsRepository = rightsRepo,
                documentScanRegistrar = { req -> syncingGw.registerDocumentScan(req) }
            )
            coordinator.uiState.first { !it.isLoading && it.entitlementSource == EntitlementSource.SERVER_VERIFIED }

            // Aynı belgeye 8 eşzamanlı tarama + 6 eşzamanlı AI isteği -> toplam 1 benzersiz hak tüketilir
            val sameText = "Aynı sözleşme metni eşzamanlı çift tıklama testi."
            val sameHash = requireNotNull(DocumentFingerprint.sha256FromText(sameText))
            val scanCalls = (1..8).map {
                async(Dispatchers.IO) {
                    coordinator.registerDocumentScan(
                        canonicalDocumentId = sameHash,
                        fileHash = sameHash,
                        extractionFeature = DocumentFeatureType.OCR_EXTRACTION,
                        outcome = ProcessingCompletionOutcome.SUCCEEDED
                    )
                }
            }
            val aiCalls = (1..6).map { idx ->
                async(Dispatchers.IO) {
                    syncingGw.analyzeDocument(
                        SecureAnalysisRequest(
                            operationId = OperationId.generate("dup_$idx"),
                            operationType = GatewayOperationType.DOCUMENT_ANALYSIS,
                            text = sameText
                        )
                    )
                }
            }

            val scanResults = scanCalls.awaitAll()
            aiCalls.awaitAll()

            assertTrue(scanResults.count { it is QuotaCommitResult.Consumed } <= 1)
            assertEquals(0, quotaManager.getCurrentState().usedDocuments)
            assertEquals(1, fakeGateway.getQuotaStatus().consumedUniqueDocuments)
            assertEquals(4, fakeGateway.getQuotaStatus().remainingUniqueDocuments)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun documentCompareScreen_usesUnifiedEntitlementQuotaStateNotRawLocalQuota() {
        val root = locateRepoRoot()
        val compareScreen = File(root, "app/src/main/java/com/nasrii0133/anla/ui/DocumentCompareScreen.kt").readText()
        val navHost = File(root, "app/src/main/java/com/nasrii0133/anla/navigation/AnlaNavHost.kt").readText()

        assertTrue(compareScreen.contains("entitlementState: EntitlementQuotaUiState"))
        assertFalse(
            "DocumentCompareScreen artık ham quotaState.remainingDocuments okumamalı",
            compareScreen.contains("quotaState.remainingDocuments")
        )
        val compareNavBlock = navHost.substringAfter("composable(AnlaRoutes.COMPARISON)").substringBefore("composable(AnlaRoutes.SETTINGS)")
        assertTrue(compareNavBlock.contains("entitlementState = entitlementQuotaState"))
    }

    // =========================================================================
    // BULGU 3 — Açık/Koyu tema WCAG 2.1 kontrast, SYSTEM/LIGHT/DARK ve MIUI
    //           Force Dark koruması + hardcoded renk denetimi
    // =========================================================================

    private fun relativeLuminance(color: Color): Double {
        fun channel(c: Float): Double {
            val v = c.toDouble()
            return if (v <= 0.03928) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(color.red) + 0.7152 * channel(color.green) + 0.0722 * channel(color.blue)
    }

    private fun contrastRatio(fg: Color, bg: Color): Double {
        val l1 = relativeLuminance(fg)
        val l2 = relativeLuminance(bg)
        return (max(l1, l2) + 0.05) / (min(l1, l2) + 0.05)
    }

    @Test
    fun themeColorSchemes_meetWcagAaNormalTextContrastAcrossAllLightAndDarkPairs() {
        val lightPairs = listOf(
            "Light onBackground/background" to (AnlaLightColorScheme.onBackground to AnlaLightColorScheme.background),
            "Light onSurface/surface" to (AnlaLightColorScheme.onSurface to AnlaLightColorScheme.surface),
            "Light onSurfaceVariant/surface" to (AnlaLightColorScheme.onSurfaceVariant to AnlaLightColorScheme.surface),
            "Light onSurfaceVariant/background" to (AnlaLightColorScheme.onSurfaceVariant to AnlaLightColorScheme.background),
            "Light onPrimary/primary" to (AnlaLightColorScheme.onPrimary to AnlaLightColorScheme.primary),
            "Light primary/surface" to (AnlaLightColorScheme.primary to AnlaLightColorScheme.surface),
            "Light primary/background" to (AnlaLightColorScheme.primary to AnlaLightColorScheme.background),
            "Light primary/primaryContainer" to (AnlaLightColorScheme.primary to AnlaLightColorScheme.primaryContainer),
            "Light tertiary/surface" to (AnlaLightColorScheme.tertiary to AnlaLightColorScheme.surface),
            "Light tertiary/background" to (AnlaLightColorScheme.tertiary to AnlaLightColorScheme.background),
            "Light tertiary/primaryContainer" to (AnlaLightColorScheme.tertiary to AnlaLightColorScheme.primaryContainer),
            "Light onPrimaryContainer/primaryContainer" to (AnlaLightColorScheme.onPrimaryContainer to AnlaLightColorScheme.primaryContainer),
            "Light onSecondary/secondary" to (AnlaLightColorScheme.onSecondary to AnlaLightColorScheme.secondary),
            "Light onSecondaryContainer/secondaryContainer" to (AnlaLightColorScheme.onSecondaryContainer to AnlaLightColorScheme.secondaryContainer),
            "Light error/surface" to (AnlaLightColorScheme.error to AnlaLightColorScheme.surface),
            "Light error/errorContainer" to (AnlaLightColorScheme.error to AnlaLightColorScheme.errorContainer),
            "Light onError/error" to (AnlaLightColorScheme.onError to AnlaLightColorScheme.error),
            "Light onErrorContainer/errorContainer" to (AnlaLightColorScheme.onErrorContainer to AnlaLightColorScheme.errorContainer)
        )

        val darkPairs = listOf(
            "Dark onBackground/background" to (AnlaDarkColorScheme.onBackground to AnlaDarkColorScheme.background),
            "Dark onSurface/surface" to (AnlaDarkColorScheme.onSurface to AnlaDarkColorScheme.surface),
            "Dark onSurfaceVariant/surface" to (AnlaDarkColorScheme.onSurfaceVariant to AnlaDarkColorScheme.surface),
            "Dark onSurfaceVariant/background" to (AnlaDarkColorScheme.onSurfaceVariant to AnlaDarkColorScheme.background),
            "Dark onPrimary/primary" to (AnlaDarkColorScheme.onPrimary to AnlaDarkColorScheme.primary),
            "Dark primary/surface" to (AnlaDarkColorScheme.primary to AnlaDarkColorScheme.surface),
            "Dark primary/background" to (AnlaDarkColorScheme.primary to AnlaDarkColorScheme.background),
            "Dark primary/primaryContainer" to (AnlaDarkColorScheme.primary to AnlaDarkColorScheme.primaryContainer),
            "Dark tertiary/surface" to (AnlaDarkColorScheme.tertiary to AnlaDarkColorScheme.surface),
            "Dark tertiary/background" to (AnlaDarkColorScheme.tertiary to AnlaDarkColorScheme.background),
            "Dark tertiary/primaryContainer" to (AnlaDarkColorScheme.tertiary to AnlaDarkColorScheme.primaryContainer),
            "Dark onPrimaryContainer/primaryContainer" to (AnlaDarkColorScheme.onPrimaryContainer to AnlaDarkColorScheme.primaryContainer),
            "Dark onSecondary/secondary" to (AnlaDarkColorScheme.onSecondary to AnlaDarkColorScheme.secondary),
            "Dark onSecondaryContainer/secondaryContainer" to (AnlaDarkColorScheme.onSecondaryContainer to AnlaDarkColorScheme.secondaryContainer),
            "Dark error/surface" to (AnlaDarkColorScheme.error to AnlaDarkColorScheme.surface),
            "Dark error/errorContainer" to (AnlaDarkColorScheme.error to AnlaDarkColorScheme.errorContainer),
            "Dark onError/error" to (AnlaDarkColorScheme.onError to AnlaDarkColorScheme.error),
            "Dark onErrorContainer/errorContainer" to (AnlaDarkColorScheme.onErrorContainer to AnlaDarkColorScheme.errorContainer)
        )

        (lightPairs + darkPairs).forEach { (label, pair) ->
            val ratio = contrastRatio(pair.first, pair.second)
            assertTrue(
                "$label WCAG AA 4.5:1 kontrast hedefini karşılamıyor (gerçek: ${"%.2f".format(ratio)}:1)",
                ratio >= 4.5
            )
        }
    }

    @Test
    fun resolveDarkTheme_handlesMismatchedSystemAndInAppModesDeterministically() {
        // Sistem koyu, uygulama açık (Xiaomi referans senaryosu) -> mutlaka false (Açık Tema)
        assertFalse(resolveDarkTheme(AppThemeMode.LIGHT, systemInDarkTheme = true))
        assertFalse(resolveDarkTheme(AppThemeMode.LIGHT, systemInDarkTheme = false))

        // Sistem açık, uygulama koyu -> mutlaka true (Koyu Tema)
        assertTrue(resolveDarkTheme(AppThemeMode.DARK, systemInDarkTheme = false))
        assertTrue(resolveDarkTheme(AppThemeMode.DARK, systemInDarkTheme = true))

        // Sistem varsayılanı -> sistemle birebir uyumlu
        assertTrue(resolveDarkTheme(AppThemeMode.SYSTEM, systemInDarkTheme = true))
        assertFalse(resolveDarkTheme(AppThemeMode.SYSTEM, systemInDarkTheme = false))
    }

    @Test
    fun themeResourcesMainActivityAndUiFiles_disableForceDarkSyncSystemBarsAndAvoidHardcodedColors() {
        val root = locateRepoRoot()
        val v29Theme = File(root, "app/src/main/res/values-v29/themes.xml")
        assertTrue("values-v29/themes.xml mevcut olmalı", v29Theme.exists())
        val v29Text = v29Theme.readText()
        assertTrue(
            "Xiaomi MIUI/HyperOS Force Dark engeli için forceDarkAllowed=false tanımlı olmalı",
            v29Text.contains("android:forceDarkAllowed") && v29Text.contains("false")
        )

        val mainActivity = File(root, "app/src/main/java/com/nasrii0133/anla/MainActivity.kt").readText()
        assertTrue(mainActivity.contains("DisposableEffect(context, darkTheme)"))
        assertTrue(mainActivity.contains("SystemBarStyle.dark"))
        assertTrue(mainActivity.contains("SystemBarStyle.light"))

        // UI ekranlarında Color.kt dışında hardcoded Color.White / Color.Black / Color(0x...) olmamalı
        val uiRoot = File(root, "app/src/main/java/com/nasrii0133/anla/ui")
        val offendingFiles = uiRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" && it.name != "Color.kt" }
            .filter { file ->
                val text = file.readText()
                text.contains("Color.White") ||
                    text.contains("Color.Black") ||
                    Regex("""Color\(0x[0-9A-Fa-f]{6,8}\)""").containsMatchIn(text)
            }
            .map { it.name }
            .toList()
        assertTrue("Hardcoded renk içeren UI dosyaları: $offendingFiles", offendingFiles.isEmpty())
    }

    @Test
    fun themePreferenceRepository_persistsLightDarkAndSystemAcrossRestart() = runBlocking {
        val storeFile = File(tempFolder.root, "theme_persist.preferences_pb")

        val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val repo1 = ThemePreferenceRepository(createTestPreferencesDataStore(storeFile, scope1))
            assertEquals(AppThemeMode.SYSTEM, repo1.themeModeFlow.first())
            repo1.setThemeMode(AppThemeMode.LIGHT)
            assertEquals(AppThemeMode.LIGHT, repo1.themeModeFlow.first())
            repo1.setThemeMode(AppThemeMode.DARK)
            assertEquals(AppThemeMode.DARK, repo1.themeModeFlow.first())
            repo1.setThemeMode(AppThemeMode.LIGHT)
        } finally {
            scope1.coroutineContext[Job]?.cancelAndJoin()
        }

        val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val repo2 = ThemePreferenceRepository(createTestPreferencesDataStore(storeFile, scope2))
            assertEquals(AppThemeMode.LIGHT, repo2.themeModeFlow.first())
        } finally {
            scope2.cancel()
        }
    }
}
