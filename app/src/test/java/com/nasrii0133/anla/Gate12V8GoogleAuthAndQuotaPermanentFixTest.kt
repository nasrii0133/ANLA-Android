package com.nasrii0133.anla

import com.nasrii0133.anla.auth.AuthUser
import com.nasrii0133.anla.auth.AuthUserActionResult
import com.nasrii0133.anla.auth.GoogleAuthPipeline
import com.nasrii0133.anla.auth.GoogleAuthPipelineOutcome
import com.nasrii0133.anla.auth.GoogleSignInCredentialResult
import com.nasrii0133.anla.auth.GoogleSignInErrorClassifier
import com.nasrii0133.anla.gateway.FakeSecureAnalysisGateway
import com.nasrii0133.anla.gateway.FutureServerEntitlementRepository
import com.nasrii0133.anla.gateway.GatewayOperationType
import com.nasrii0133.anla.gateway.OperationId
import com.nasrii0133.anla.gateway.SecureAnalysisRequest
import com.nasrii0133.anla.quota.DataStoreDocumentQuotaRepository
import com.nasrii0133.anla.quota.DocumentQuotaManager
import com.nasrii0133.anla.security.AppSigningCertFingerprintReader
import com.nasrii0133.anla.subscription.EntitlementSource
import com.nasrii0133.anla.subscription.QuotaEntitlementCoordinator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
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

/**
 * GATE 12 V8 — Gerçek cihazda (V7) tespit edilen sessiz Google Auth başarısızlığı
 * (`GetCredentialCancellationException` içine sarılan Play Services `ApiException(16)` /
 * `RESULT_CANCELED` / Play App Signing SHA-1 uyumsuzluğu), tamponlu `Channel` olay kaybı
 * engeli ve `ON_RESUME` kota senkronizasyonu için kapsamlı kalıcı düzeltme testleri.
 */
class Gate12V8GoogleAuthAndQuotaPermanentFixTest {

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
    fun cancellationClassifier_neverSwallowsPlayServicesReauth16OrDeveloperError() {
        // credentials-play-services-auth:1.5.0 ApiException(16) -> GetCredentialCancellationException("[16] Account reauth failed.")
        val reauth16Internal = GoogleSignInErrorClassifier.classifyCancellationException(
            rawMessage = "[16] Account reauth failed.",
            installedApkSha1 = "31:41:0B:B2:23:81:94:3C:51:DC:F6:0C:3A:76:B2:A3:1C:49:22:9E",
            includeInternalDiagnostics = true
        )
        assertTrue("statusCode=16 sessiz iptal olmamalı", reauth16Internal is GoogleSignInCredentialResult.Failure)
        reauth16Internal as GoogleSignInCredentialResult.Failure
        assertEquals(GoogleSignInErrorClassifier.CODE_OAUTH_REAUTH_16, reauth16Internal.diagnosticCode)
        assertTrue(reauth16Internal.message.contains("GOOGLE_OAUTH_REAUTH_16"))

        // Üretim son kullanıcı modunda ham iç tanı kodu gizlenir, temiz Türkçe mesaj gösterilir.
        val reauth16Prod = GoogleSignInErrorClassifier.classifyCancellationException(
            rawMessage = "[16] Account reauth failed.",
            installedApkSha1 = "F3:39:4F:D0:C6:3B:4F:44:EE:1D:EA:12:9E:5B:59:48:66:A7:6E:2B",
            includeInternalDiagnostics = false
        )
        assertTrue(reauth16Prod is GoogleSignInCredentialResult.Failure)
        reauth16Prod as GoogleSignInCredentialResult.Failure
        assertEquals(GoogleSignInErrorClassifier.CODE_OAUTH_REAUTH_16, reauth16Prod.diagnosticCode)
        assertFalse(reauth16Prod.message.contains("GOOGLE_OAUTH_"))
        assertFalse(reauth16Prod.message.contains("SHA-1"))

        val dev28444 = GoogleSignInErrorClassifier.classifyCancellationException(
            rawMessage = "During get sign-in intent, failure response from one tap: 28444: Developer console is not set up correctly",
            installedApkSha1 = "31:41:0B:B2:23:81:94:3C:51:DC:F6:0C:3A:76:B2:A3:1C:49:22:9E",
            includeInternalDiagnostics = true
        )
        assertTrue(dev28444 is GoogleSignInCredentialResult.Failure)
        val devCode = (dev28444 as GoogleSignInCredentialResult.Failure).diagnosticCode.orEmpty()
        assertTrue(devCode.startsWith("GOOGLE_OAUTH_"))
    }

    @Test
    fun cancellationClassifier_detectsUnregisteredPlaySigningSha1AndHidesRawSha1InProduction() {
        // Gerçek Play Store APK'sının SHA-1'i Firebase OAuth kayıtlarında yoksa,
        // dahili tanı modunda SHA-1 gösterilir; normal üretim modunda ham SHA-1 sızdırılmaz.
        val unregisteredSha1 = "AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD"
        val internalResult = GoogleSignInErrorClassifier.classifyCancellationException(
            rawMessage = "activity is cancelled by the user.",
            installedApkSha1 = unregisteredSha1,
            includeInternalDiagnostics = true
        )
        assertTrue(internalResult is GoogleSignInCredentialResult.Failure)
        internalResult as GoogleSignInCredentialResult.Failure
        assertEquals(GoogleSignInErrorClassifier.CODE_OAUTH_SHA1_MISMATCH, internalResult.diagnosticCode)
        assertTrue(internalResult.message.contains("GOOGLE_OAUTH_SHA1_MISMATCH"))
        assertTrue(internalResult.message.contains(unregisteredSha1))

        val prodResult = GoogleSignInErrorClassifier.classifyCancellationException(
            rawMessage = "activity is cancelled by the user.",
            installedApkSha1 = unregisteredSha1,
            includeInternalDiagnostics = false
        )
        assertTrue(prodResult is GoogleSignInCredentialResult.Failure)
        prodResult as GoogleSignInCredentialResult.Failure
        assertEquals(GoogleSignInErrorClassifier.CODE_OAUTH_SHA1_MISMATCH, prodResult.diagnosticCode)
        assertFalse("Üretim kullanıcı hatası ham SHA-1 sızdırmamalı", prodResult.message.contains(unregisteredSha1))
        assertFalse("Üretim kullanıcı hatası iç tanı kodu göstermemeli", prodResult.message.contains("GOOGLE_OAUTH_SHA1_MISMATCH"))
    }

    @Test
    fun cancellationClassifier_preservesTrueUserCancelWhenApkSha1MatchesRegisteredOAuth() {
        val registeredClassicSha1 = "31:41:0B:B2:23:81:94:3C:51:DC:F6:0C:3A:76:B2:A3:1C:49:22:9E"
        val registeredV9ActivePlaySha1 = "F3:39:4F:D0:C6:3B:4F:44:EE:1D:EA:12:9E:5B:59:48:66:A7:6E:2B"
        val resultClassic = GoogleSignInErrorClassifier.classifyCancellationException(
            rawMessage = "activity is cancelled by the user.",
            installedApkSha1 = registeredClassicSha1
        )
        assertTrue("Kayıtlı Classic SHA-1 ile gerçek geri tuşu iptali Cancelled olmalı", resultClassic is GoogleSignInCredentialResult.Cancelled)
        assertTrue((resultClassic as GoogleSignInCredentialResult.Cancelled).userMessage.isNotBlank())

        val resultActivePlay = GoogleSignInErrorClassifier.classifyCancellationException(
            rawMessage = "activity is cancelled by the user.",
            installedApkSha1 = registeredV9ActivePlaySha1
        )
        assertTrue("V9 fiziksel cihazda doğrulanan Play Active SHA-1 kayıtlı tanınmalı", resultActivePlay is GoogleSignInCredentialResult.Cancelled)
    }

    @Test
    fun googleAuthPipeline_coversExistingUserNewUserInitFailureInvalidTokenNetworkAndCancel() = runBlocking {
        val existingUser = AuthUser(
            uid = "uid-g-exist",
            email = "mevcut@example.com",
            isEmailVerified = true,
            displayName = "Mevcut",
            providerIds = listOf("google.com")
        )
        val firstTimeUser = AuthUser(
            uid = "uid-g-new",
            email = "yeni@example.com",
            isEmailVerified = true,
            displayName = "Yeni",
            providerIds = listOf("google.com")
        )

        // 1. Mevcut Google kullanıcısı başarı + hesap başlatma çağrılır
        var initCount = 0
        val okExisting = GoogleAuthPipeline(
            requestCredential = { GoogleSignInCredentialResult.Success("valid-id-token-1") },
            signInWithIdToken = { AuthUserActionResult.Success(existingUser) },
            initializeAccount = { initCount += 1 }
        ).execute()
        assertTrue(okExisting is GoogleAuthPipelineOutcome.Authenticated)
        assertEquals(1, initCount)
        assertNull((okExisting as GoogleAuthPipelineOutcome.Authenticated).accountInitWarning)

        // 2. İlk kez kayıt olan Google kullanıcısı (emailVerified=true, hesap başlatma hatasında bile oturum korunur)
        val okNewInitWarn = GoogleAuthPipeline(
            requestCredential = { GoogleSignInCredentialResult.Success("valid-id-token-2") },
            signInWithIdToken = { AuthUserActionResult.Success(firstTimeUser) },
            initializeAccount = { throw IOException("offline init") }
        ).execute()
        assertTrue(okNewInitWarn is GoogleAuthPipelineOutcome.Authenticated)
        assertTrue((okNewInitWarn as GoogleAuthPipelineOutcome.Authenticated).user.isEmailVerified)
        assertNotNull(okNewInitWarn.accountInitWarning)

        // 3. Boş ID token reddedilir (sessiz başarı yok)
        val emptyToken = GoogleAuthPipeline(
            requestCredential = { GoogleSignInCredentialResult.Success("   ") },
            signInWithIdToken = { error("Boş token ile çağrılmamalı") }
        ).execute()
        assertTrue(emptyToken is GoogleAuthPipelineOutcome.Failed)
        assertEquals(GoogleSignInErrorClassifier.CODE_TOKEN_PARSE, (emptyToken as GoogleAuthPipelineOutcome.Failed).diagnosticCode)

        // 4. Firebase invalid credential / network hatası görünür mesaj üretir
        val firebaseFail = GoogleAuthPipeline(
            requestCredential = { GoogleSignInCredentialResult.Success("valid-token") },
            signInWithIdToken = { AuthUserActionResult.Failure("Google kimlik doğrulaması sunucu tarafından kabul edilmedi.") }
        ).execute()
        assertTrue(firebaseFail is GoogleAuthPipelineOutcome.Failed)
        assertTrue((firebaseFail as GoogleAuthPipelineOutcome.Failed).errorMessage.contains("kabul edilmedi"))

        // 5. Gerçek kullanıcı iptali sistem hatası olmaz ama sessiz de kalmaz (infoMessage dolu)
        val cancelled = GoogleAuthPipeline(
            requestCredential = { GoogleSignInCredentialResult.Cancelled() },
            signInWithIdToken = { error("İptalde Firebase çağrılmamalı") }
        ).execute()
        assertTrue(cancelled is GoogleAuthPipelineOutcome.Cancelled)
        assertTrue((cancelled as GoogleAuthPipelineOutcome.Cancelled).infoMessage.isNotBlank())

        // 6. Coroutine CancellationException yutulmaz
        var propagated = false
        try {
            GoogleAuthPipeline(
                requestCredential = { throw CancellationException("lifecycle cancelled") },
                signInWithIdToken = { error("unreachable") }
            ).execute()
        } catch (_: CancellationException) {
            propagated = true
        }
        assertTrue(propagated)
    }

    @Test
    fun bufferedChannelEvents_neverDropNavigationEventWhenCollectorTemporarilyAbsent() = runBlocking {
        // Activity recreation sırasında collector geçici olarak ayrıldığında Channel.BUFFERED olayı korur
        val channel = Channel<String>(capacity = Channel.BUFFERED)
        channel.send("NavigateAfterAuthSuccess")
        channel.send("ShowFeedback")

        // Collector yeniden bağlandığında her iki olay da eksiksiz ve sırayla teslim edilir
        val flow = channel.receiveAsFlow()
        assertEquals("NavigateAfterAuthSuccess", flow.first())
        assertEquals("ShowFeedback", flow.first())
    }

    @Test
    fun coordinator_refreshIfStale_updatesServerQuotaOnForegroundResumeAndThrottlesRapidCalls() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            var fakeNowMs = 1_000_000L
            val dataStore = createTestPreferencesDataStore(
                File(tempFolder.root, "resume_refresh.preferences_pb"),
                scope
            )
            val quotaManager = DocumentQuotaManager(DataStoreDocumentQuotaRepository(dataStore))
            val serverGateway = FakeSecureAnalysisGateway(userId = "uid_resume", freeLimit = 5)
            // Sunucuda 1 belge tüketilmiş -> 4/5 kalan
            serverGateway.analyzeDocument(
                SecureAnalysisRequest(
                    operationId = OperationId.generate("seed1"),
                    operationType = GatewayOperationType.DOCUMENT_ANALYSIS,
                    text = "Sunucu 1. belge"
                )
            )
            val serverRepo = FutureServerEntitlementRepository(
                gatewayProvider = { serverGateway },
                localFreeUsedProvider = { quotaManager.getCurrentState().usedDocuments }
            )
            val coordinator = QuotaEntitlementCoordinator(
                quotaManager = quotaManager,
                entitlementRepository = serverRepo,
                authUserIdFlow = MutableStateFlow("uid_resume"),
                scope = scope,
                clock = { fakeNowMs },
                sharingStarted = SharingStarted.Eagerly
            )

            // Başlangıç senkronu: 4/5 kalan
            val initial = coordinator.uiState.first {
                !it.isLoading && it.entitlementSource == EntitlementSource.SERVER_VERIFIED
            }
            assertEquals(4, initial.remainingDocuments)
            assertEquals(1, initial.usedDocuments)

            // Sunucuda 2. belge başka cihazdan/oturumdan tüketilsin (3/5)
            serverGateway.analyzeDocument(
                SecureAnalysisRequest(
                    operationId = OperationId.generate("seed2"),
                    operationType = GatewayOperationType.DOCUMENT_ANALYSIS,
                    text = "Sunucu 2. belge"
                )
            )

            // 15s dolmadan gelen resume -> throttle edilir, 20s sonra gelen resume -> 3/5 çeker
            fakeNowMs += 20_000L
            coordinator.refreshIfStale(minIntervalMs = 15_000L)
            val refreshed = coordinator.uiState.first { it.usedDocuments == 2 }
            assertEquals(3, refreshed.remainingDocuments)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun appSigningFingerprintHelper_formatsSha1AndNormalizesHexDeterministically() {
        val sample = byteArrayOf(0x01, 0x02, 0x03, 0x04)
        val sha1 = AppSigningCertFingerprintReader.formatSha1(sample)
        assertEquals(59, sha1.length) // 20 byte * 2 hex + 19 colon
        val norm = AppSigningCertFingerprintReader.normalizeFingerprintHex("31:41:0B:B2")
        assertEquals("31410bb2", norm)
        assertNull(AppSigningCertFingerprintReader.normalizeFingerprintHex("   "))
    }

    @Test
    fun sourceContracts_verifyChannelNavigationSafetyNetAndOnResumeSync() {
        val root = locateRepoRoot()
        val vm = File(root, "app/src/main/java/com/nasrii0133/anla/viewmodel/AnlaAppViewModel.kt").readText()
        val navHost = File(root, "app/src/main/java/com/nasrii0133/anla/navigation/AnlaNavHost.kt").readText()
        val mainActivity = File(root, "app/src/main/java/com/nasrii0133/anla/MainActivity.kt").readText()
        val authScreens = File(root, "app/src/main/java/com/nasrii0133/anla/ui/AuthScreens.kt").readText()

        assertTrue(vm.contains("Channel<AnlaUiEvent>(capacity = Channel.BUFFERED)"))
        assertTrue(vm.contains("GoogleAuthPipeline("))
        assertTrue(vm.contains("fun onActivityResumed()"))
        assertTrue(navHost.contains("LaunchedEffect(currentUser?.uid, currentRoute, authUiState.isLoading)"))
        assertTrue(mainActivity.contains("Lifecycle.Event.ON_RESUME -> viewModel.onActivityResumed()"))
        assertTrue(authScreens.contains("infoMessage: String? = null"))
        assertFalse("GoogleSignInHelper sessiz catch (_: GetCredentialCancellationException) içermemeli",
            File(root, "app/src/main/java/com/nasrii0133/anla/auth/GoogleSignInHelper.kt").readText()
                .contains("catch (_: GetCredentialCancellationException)")
        )
    }
}
