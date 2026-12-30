package com.nasrii0133.anla.auth

import com.nasrii0133.anla.gateway.CallableTransport
import com.nasrii0133.anla.gateway.DeleteAccountGatewayResult
import com.nasrii0133.anla.gateway.FirebaseFunctionsErrorMapper
import com.nasrii0133.anla.gateway.FirebaseFunctionsSecureAnalysisGateway
import com.nasrii0133.anla.gateway.FutureServerEntitlementRepository
import com.nasrii0133.anla.gateway.GatewayCallException
import com.nasrii0133.anla.gateway.GatewayCallableMapper
import com.nasrii0133.anla.gateway.GatewayEndpointConfig
import com.nasrii0133.anla.gateway.GatewayError
import com.nasrii0133.anla.gateway.GatewayErrorCategory
import com.nasrii0133.anla.gateway.QuotaSyncingSecureAnalysisGateway
import com.nasrii0133.anla.gateway.RemoteEntitlementSnapshot
import com.nasrii0133.anla.gateway.RemoteQuotaSnapshot
import com.nasrii0133.anla.gateway.SecureAnalysisGateway
import com.nasrii0133.anla.gateway.SecureAnalysisRequest
import com.nasrii0133.anla.gateway.SecureAnalysisResult
import com.nasrii0133.anla.subscription.EntitlementLoadState
import com.nasrii0133.anla.subscription.EntitlementQuotaUiStateMapper
import com.nasrii0133.anla.subscription.EntitlementSource
import com.nasrii0133.anla.subscription.PlanTier
import com.nasrii0133.anla.subscription.SubscriptionStatus
import com.nasrii0133.anla.quota.DocumentQuotaState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ANLA Hesap Silme & Ücretsiz Kota Suistimal Koruması — Android İstemci Birim Testleri.
 */
class AccountDeletionAndQuotaSecurityUnitTest {

    @Test
    fun deleteAccountCallable_successResponse_mapsPersonalDataAndSubscriptionFlags() = runBlocking {
        var calledFunction: String? = null
        val transport = object : CallableTransport {
            override suspend fun call(
                functionName: String,
                payload: Map<String, Any>,
                timeoutMillis: Long
            ): Any {
                calledFunction = functionName
                assertTrue("deleteAccountGateway gövdesinde yetki/UID spoofing alanı olmamalı", payload.isEmpty())
                return mapOf(
                    "status" to "DELETED",
                    "deletedPersonalData" to true,
                    "quotaHistoryPreservedForAntiAbuse" to true,
                    "hadActiveGooglePlaySubscription" to true,
                    "deletedAtMs" to 1_770_000_000_000L
                )
            }
        }

        val gateway = FirebaseFunctionsSecureAnalysisGateway(
            endpointConfig = GatewayEndpointConfig(),
            transport = transport
        )
        val result = gateway.deleteAccount()

        assertEquals(GatewayCallableMapper.CALLABLE_DELETE_ACCOUNT, calledFunction)
        assertTrue(result is DeleteAccountGatewayResult.Success)
        val ok = result as DeleteAccountGatewayResult.Success
        assertTrue(ok.deletedPersonalData)
        assertTrue(ok.quotaHistoryPreservedForAntiAbuse)
        assertTrue(ok.hadActiveGooglePlaySubscription)
        assertEquals(1_770_000_000_000L, ok.deletedAtMillis)
    }

    @Test
    fun deleteAccountCallable_requiresRecentLogin_mapsToReauthResult() = runBlocking {
        val transport = object : CallableTransport {
            override suspend fun call(
                functionName: String,
                payload: Map<String, Any>,
                timeoutMillis: Long
            ): Any {
                throw GatewayCallException(
                    GatewayError(
                        category = GatewayErrorCategory.REQUIRES_RECENT_LOGIN,
                        userMessage = "Güvenliğiniz için kimliğinizi yeniden doğrulayın."
                    )
                )
            }
        }

        val gateway = FirebaseFunctionsSecureAnalysisGateway(
            endpointConfig = GatewayEndpointConfig(),
            transport = transport
        )
        val result = gateway.deleteAccount()
        assertTrue(result is DeleteAccountGatewayResult.RequiresRecentLogin)
        assertEquals(
            "Güvenliğiniz için kimliğinizi yeniden doğrulayın.",
            (result as DeleteAccountGatewayResult.RequiresRecentLogin).message
        )
    }

    @Test
    fun errorMapper_mapsAccountDeletedAndEmailVerificationRequiredSafely() {
        val deletedErr = FirebaseFunctionsErrorMapper.mapStructuredError(
            functionsCodeName = "UNAUTHENTICATED",
            rawMessage = "Bu hesap silindiği için işlem gerçekleştirilemez.",
            details = mapOf("gatewayCode" to "ACCOUNT_DELETED", "retryable" to false)
        )
        assertEquals(GatewayErrorCategory.ACCOUNT_DELETED, deletedErr.category)
        assertFalse(deletedErr.retryable)

        val verifyErr = FirebaseFunctionsErrorMapper.mapStructuredError(
            functionsCodeName = "FAILED_PRECONDITION",
            rawMessage = "Ücretsiz tarama hakkınızı kullanmak için önce e-posta adresinizi doğrulamanız gerekir.",
            details = mapOf("gatewayCode" to "EMAIL_VERIFICATION_REQUIRED", "retryable" to false)
        )
        assertEquals(GatewayErrorCategory.EMAIL_VERIFICATION_REQUIRED, verifyErr.category)
        assertFalse(verifyErr.retryable)

        val recentErr = FirebaseFunctionsErrorMapper.mapStructuredError(
            functionsCodeName = "FAILED_PRECONDITION",
            rawMessage = "Yeniden doğrulama gerekli.",
            details = mapOf("gatewayCode" to "REQUIRES_RECENT_LOGIN", "retryable" to false)
        )
        assertEquals(GatewayErrorCategory.REQUIRES_RECENT_LOGIN, recentErr.category)
    }

    @Test
    fun recreatedAccount_neverShowsFakeFiveOfFive_andShowsServerVerifiedRemainingQuota() = runBlocking {
        // Senaryo: Eski UID 2 tarama yaptı ve silindi; yeni UID (uid_recreated_2) yeniden kayıt oldu.
        // Sunucu kalıcı kota defterinden 2 harcanmış / 3 kalan döndürüyor.
        val fakeGateway = object : SecureAnalysisGateway {
            override suspend fun analyzeDocument(request: SecureAnalysisRequest): SecureAnalysisResult {
                error("Not used")
            }

            override suspend fun getQuotaStatus(): RemoteQuotaSnapshot = RemoteQuotaSnapshot(
                userId = "uid_recreated_2",
                plan = PlanTier.FREE,
                freeUniqueDocumentLimit = 5,
                consumedUniqueDocuments = 2,
                remainingUniqueDocuments = 3,
                verifiedAtMillis = 1_770_000_100_000L,
                entitlement = RemoteEntitlementSnapshot(
                    userId = "uid_recreated_2",
                    plan = PlanTier.FREE,
                    status = SubscriptionStatus.NONE,
                    source = EntitlementSource.SERVER_VERIFIED,
                    verifiedAtMillis = 1_770_000_100_000L
                )
            )
        }

        val repo = FutureServerEntitlementRepository(
            gatewayProvider = { fakeGateway },
            localFreeUsedProvider = { 0 }
        )

        // Eski hesap önbelleği temizlendikten sonra yeni hesap sunucudan gerçek 3/5 kotayı almalı
        repo.clearCachedEntitlementForUserSwitch("uid_deleted_1")
        val state = repo.refreshEntitlement("uid_recreated_2")
        assertTrue(state is EntitlementLoadState.Ready)

        val uiState = EntitlementQuotaUiStateMapper.map(
            entitlementLoadState = state,
            quotaState = DocumentQuotaState(maxFreeDocuments = 5, processedDocumentHashes = emptySet(), isLoaded = true)
        )
        assertEquals(2, uiState.usedDocuments)
        assertEquals(3, uiState.remainingDocuments)
        assertFalse(uiState.isQuotaExhausted)
        assertEquals(EntitlementSource.SERVER_VERIFIED, uiState.entitlementSource)
    }

    @Test
    fun unverifiedEmailAccount_doesNotDisplayFakeFiveOfFive() = runBlocking {
        val unverifiedGateway = object : SecureAnalysisGateway {
            override suspend fun analyzeDocument(request: SecureAnalysisRequest): SecureAnalysisResult {
                error("Not used")
            }

            override suspend fun getQuotaStatus(): RemoteQuotaSnapshot = RemoteQuotaSnapshot(
                userId = "uid_unverified_1",
                plan = PlanTier.FREE,
                freeUniqueDocumentLimit = 5,
                consumedUniqueDocuments = 0,
                remainingUniqueDocuments = 0,
                emailVerificationRequired = true,
                verifiedAtMillis = 1_770_000_200_000L,
                entitlement = RemoteEntitlementSnapshot(
                    userId = "uid_unverified_1",
                    plan = PlanTier.FREE,
                    status = SubscriptionStatus.NONE,
                    source = EntitlementSource.SERVER_VERIFIED,
                    verifiedAtMillis = 1_770_000_200_000L
                )
            )
        }

        val repo = FutureServerEntitlementRepository(
            gatewayProvider = { unverifiedGateway },
            localFreeUsedProvider = { 0 }
        )
        val state = repo.refreshEntitlement("uid_unverified_1")
        assertTrue(state is EntitlementLoadState.Error)

        val uiState = EntitlementQuotaUiStateMapper.map(
            entitlementLoadState = state,
            quotaState = DocumentQuotaState(maxFreeDocuments = 5, processedDocumentHashes = emptySet(), isLoaded = true)
        )
        assertFalse("Doğrulanmamış e-posta sahte 5/5 doğrulanmış kota göstermemeli", uiState.hasVerifiedQuota)
        assertEquals(0, uiState.remainingDocuments)
    }

    @Test
    fun quotaSyncingDecorator_forwardsDeleteAccountToDelegate() = runBlocking {
        var delegated = false
        val delegate = object : SecureAnalysisGateway {
            override suspend fun analyzeDocument(request: SecureAnalysisRequest): SecureAnalysisResult {
                error("Not used")
            }

            override suspend fun getQuotaStatus(): RemoteQuotaSnapshot {
                error("Not used")
            }

            override suspend fun deleteAccount(): DeleteAccountGatewayResult {
                delegated = true
                return DeleteAccountGatewayResult.Success(
                    deletedPersonalData = true,
                    quotaHistoryPreservedForAntiAbuse = true,
                    hadActiveGooglePlaySubscription = false,
                    deletedAtMillis = 1_770_000_300_000L
                )
            }
        }
        val wrapped = QuotaSyncingSecureAnalysisGateway(delegate) {}
        val res = wrapped.deleteAccount()
        assertTrue(delegated)
        assertTrue(res is DeleteAccountGatewayResult.Success)
    }
}
