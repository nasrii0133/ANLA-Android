package com.nasrii0133.anla.gateway

import com.nasrii0133.anla.BuildConfig
import com.nasrii0133.anla.subscription.EntitlementLoadState
import com.nasrii0133.anla.subscription.EntitlementSource
import com.nasrii0133.anla.subscription.PlanTier
import com.nasrii0133.anla.subscription.SubscriptionStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException

class FirebaseFunctionsSecureAnalysisGatewayTest {

    private data class CapturedCall(
        val functionName: String,
        val payload: Map<String, Any>,
        val timeoutMillis: Long
    )

    private class FakeCallableTransport(
        private val handler: suspend (CapturedCall) -> Any?
    ) : CallableTransport {
        val calls = mutableListOf<CapturedCall>()

        override suspend fun call(
            functionName: String,
            payload: Map<String, Any>,
            timeoutMillis: Long
        ): Any? {
            val captured = CapturedCall(functionName, payload, timeoutMillis)
            calls.add(captured)
            return handler(captured)
        }
    }

    private fun sampleQuotaMap(
        uid: String = "uid_server_1",
        planTier: String = "FREE",
        subscriptionStatus: String = "NONE",
        entitlementSource: String = "SERVER_VERIFIED",
        consumed: Int = 2,
        remaining: Int = 3,
        dailyRequests: Int = 4,
        dailyTokens: Int = 12_000,
        aiEnabled: Boolean = true
    ): Map<String, Any> = mapOf(
        "uid" to uid,
        "planTier" to planTier,
        "subscriptionStatus" to subscriptionStatus,
        "entitlementSource" to entitlementSource,
        "freeUniqueDocumentLimit" to 5,
        "consumedUniqueDocuments" to consumed,
        "remainingUniqueDocuments" to remaining,
        "dailyRequestCount" to dailyRequests,
        "dailyRequestLimit" to 20,
        "dailyTokenCount" to dailyTokens,
        "dailyTokenLimit" to 100_000,
        "aiEnabled" to aiEnabled,
        "verifiedAtMs" to 1_766_700_000_000L
    )

    @Test
    fun requestMapper_serializesContractFieldsAndNeverIncludesPrivilegeKeys() {
        val request = SecureAnalysisRequest(
            operationId = OperationId("anla_test_op_0001"),
            operationType = GatewayOperationType.DOCUMENT_RAG,
            text = "Kira sözleşmesi metni.",
            question = "Ödeme günü nedir?",
            clientDocumentHash = "a".repeat(64),
            locale = "tr-TR",
            documentGroupId = "b".repeat(64),
            chunkIndex = 1,
            totalChunks = 3,
            isFinalSynthesis = false
        )

        val payload = GatewayCallableMapper.toCallableRequestMap(request)
        assertEquals("anla_test_op_0001", payload["operationId"])
        assertEquals("DOCUMENT_RAG", payload["operationType"])
        assertEquals("Kira sözleşmesi metni.", payload["text"])
        assertEquals("Ödeme günü nedir?", payload["question"])
        assertEquals("a".repeat(64), payload["clientDocumentHash"])
        assertEquals("tr-TR", payload["locale"])
        assertEquals("b".repeat(64), payload["documentGroupId"])
        assertEquals(1, payload["chunkIndex"])
        assertEquals(3, payload["totalChunks"])
        assertEquals(false, payload["isFinalSynthesis"])
        assertFalse(payload.containsKey("secondaryText"))

        val forbiddenKeys = listOf(
            "planTier", "tier", "isPremium", "premium", "entitlement",
            "quotaOverride", "freeUniqueDocumentLimit", "role", "isAdmin", "uid", "userId"
        )
        for (key in forbiddenKeys) {
            assertFalse("Yasaklı alan gönderilmemeli: $key", payload.containsKey(key))
        }
    }

    @Test
    fun quotaParser_neverGrantsPaidPlanWithoutServerVerifiedSource() {
        val unverifiedPro = GatewayCallableMapper.parseQuotaSnapshot(
            sampleQuotaMap(
                planTier = "PRO",
                subscriptionStatus = "ACTIVE",
                entitlementSource = "LOCAL_FREE"
            )
        )
        assertNotNull(unverifiedPro)
        assertEquals(PlanTier.FREE, unverifiedPro!!.plan)
        assertEquals(SubscriptionStatus.NONE, unverifiedPro.entitlement.status)
        assertEquals(EntitlementSource.LOCAL_FREE, unverifiedPro.entitlement.source)

        val verifiedPlus = GatewayCallableMapper.parseQuotaSnapshot(
            sampleQuotaMap(
                planTier = "PLUS",
                subscriptionStatus = "ACTIVE",
                entitlementSource = "SERVER_VERIFIED"
            )
        )
        assertNotNull(verifiedPlus)
        assertEquals(PlanTier.PLUS, verifiedPlus!!.plan)
        assertEquals(SubscriptionStatus.ACTIVE, verifiedPlus.entitlement.status)
        assertTrue(verifiedPlus.entitlement.isAuthoritative)
    }

    @Test
    fun quotaParser_derivesKillSwitchExhaustedAndDailyLimitsAccurately() {
        val killSwitch = GatewayCallableMapper.parseQuotaSnapshot(
            sampleQuotaMap(aiEnabled = false)
        )!!
        assertEquals(ServerQuotaStatus.KILL_SWITCH_ACTIVE, killSwitch.quotaStatus)
        assertEquals(CostLimitStatus.KILL_SWITCH_ACTIVE, killSwitch.costLimitStatus)

        val exhausted = GatewayCallableMapper.parseQuotaSnapshot(
            sampleQuotaMap(consumed = 5, remaining = 0)
        )!!
        assertEquals(ServerQuotaStatus.EXHAUSTED, exhausted.quotaStatus)
        assertEquals(0, exhausted.safeRemainingDocuments)

        val rateLimited = GatewayCallableMapper.parseQuotaSnapshot(
            sampleQuotaMap(dailyRequests = 20)
        )!!
        assertEquals(ServerQuotaStatus.RATE_LIMITED, rateLimited.quotaStatus)
        assertEquals(CostLimitStatus.DAILY_REQUEST_LIMIT_REACHED, rateLimited.costLimitStatus)

        assertNull(GatewayCallableMapper.parseQuotaSnapshot(null))
        assertNull(GatewayCallableMapper.parseQuotaSnapshot(mapOf("uid" to "   ")))
    }

    @Test
    fun gateway_getQuotaStatusCallsEuropeWest1CallableAndParsesSnapshot() = runBlocking {
        val transport = FakeCallableTransport { sampleQuotaMap() }
        val gateway = FirebaseFunctionsSecureAnalysisGateway(transport = transport)

        assertEquals("europe-west1", gateway.endpointConfig.region)
        assertEquals(GatewayEndpointConfig.DEFAULT_CALLABLE_TIMEOUT_MS, gateway.endpointConfig.callableTimeoutMillis)

        val result = gateway.fetchQuotaStatusResult()
        assertTrue(result is GatewayQuotaResult.Success)
        val snapshot = (result as GatewayQuotaResult.Success).snapshot
        assertEquals("uid_server_1", snapshot.userId)
        assertEquals(2, snapshot.consumedUniqueDocuments)
        assertEquals(3, snapshot.safeRemainingDocuments)
        assertEquals(1, transport.calls.size)
        assertEquals(GatewayCallableMapper.CALLABLE_GET_QUOTA_STATUS, transport.calls.single().functionName)
        assertEquals(GatewayEndpointConfig.DEFAULT_CALLABLE_TIMEOUT_MS, transport.calls.single().timeoutMillis)
    }

    @Test
    fun gateway_analyzeDocumentParsesCompletedServerPayload() = runBlocking {
        val opId = OperationId("anla_live_parse_0001")
        val transport = FakeCallableTransport {
            mapOf(
                "operationId" to opId.value,
                "status" to "COMPLETED",
                "provider" to "SERVER_GATEWAY",
                "model" to "gemini-2.5-flash-lite",
                "documentFingerprint" to "c".repeat(64),
                "reusedExistingResult" to false,
                "structuredJson" to """{"summary":"Sade Türkçe özet."}""",
                "usage" to mapOf(
                    "promptTokenCount" to 600,
                    "candidatesTokenCount" to 180,
                    "thoughtsTokenCount" to 0,
                    "totalTokenCount" to 780
                ),
                "quotaSnapshot" to sampleQuotaMap(consumed = 3, remaining = 2)
            )
        }
        val gateway = FirebaseFunctionsSecureAnalysisGateway(transport = transport)

        val outcome = gateway.analyzeDocument(
            SecureAnalysisRequest(
                operationId = opId,
                operationType = GatewayOperationType.DOCUMENT_ANALYSIS,
                text = "Örnek sözleşme metni."
            )
        )
        assertTrue(outcome is SecureAnalysisResult.Success)
        outcome as SecureAnalysisResult.Success
        assertEquals(opId, outcome.operationId)
        assertEquals("c".repeat(64), outcome.documentFingerprint)
        assertEquals(780, outcome.usage.totalTokens)
        assertEquals(3, outcome.quotaSnapshot.consumedUniqueDocuments)
        assertEquals(2, outcome.quotaSnapshot.safeRemainingDocuments)
        assertEquals(GatewayCallableMapper.CALLABLE_ANALYZE_DOCUMENT, transport.calls.single().functionName)
    }

    @Test
    fun gateway_rejectsBlankAndIncompleteInputsBeforeCallingTransport() = runBlocking {
        val transport = FakeCallableTransport { error("Transport çağrılmamalıydı") }
        val gateway = FirebaseFunctionsSecureAnalysisGateway(transport = transport)

        val blank = gateway.analyzeDocument(
            SecureAnalysisRequest(
                operationId = OperationId.generate(),
                operationType = GatewayOperationType.DOCUMENT_ANALYSIS,
                text = "   "
            )
        )
        assertTrue(blank is SecureAnalysisResult.Failure)
        assertEquals(GatewayErrorCategory.INVALID_REQUEST, (blank as SecureAnalysisResult.Failure).error.category)

        val ragNoQuestion = gateway.analyzeDocument(
            SecureAnalysisRequest(
                operationId = OperationId.generate(),
                operationType = GatewayOperationType.DOCUMENT_RAG,
                text = "Belge metni",
                question = "  "
            )
        )
        assertTrue(ragNoQuestion is SecureAnalysisResult.Failure)
        assertEquals(GatewayErrorCategory.INVALID_REQUEST, (ragNoQuestion as SecureAnalysisResult.Failure).error.category)

        val compareNoSecond = gateway.analyzeDocument(
            SecureAnalysisRequest(
                operationId = OperationId.generate(),
                operationType = GatewayOperationType.DOCUMENT_COMPARE,
                text = "Belge 1",
                secondaryText = null
            )
        )
        assertTrue(compareNoSecond is SecureAnalysisResult.Failure)
        assertEquals(GatewayErrorCategory.INVALID_REQUEST, (compareNoSecond as SecureAnalysisResult.Failure).error.category)
        assertEquals(0, transport.calls.size)
    }

    @Test
    fun gateway_failsClosedOnMalformedServerResponses() = runBlocking {
        val malformedPayloads = listOf<Any?>(
            null,
            "not-a-map",
            mapOf("status" to "FAILED"),
            mapOf("status" to "COMPLETED", "structuredJson" to "", "documentFingerprint" to "fp", "quotaSnapshot" to sampleQuotaMap()),
            mapOf("status" to "COMPLETED", "structuredJson" to "{}", "documentFingerprint" to "fp")
        )
        for (raw in malformedPayloads) {
            val gateway = FirebaseFunctionsSecureAnalysisGateway(
                transport = FakeCallableTransport { raw }
            )
            val res = gateway.analyzeDocument(
                SecureAnalysisRequest(
                    operationId = OperationId.generate(),
                    operationType = GatewayOperationType.DOCUMENT_ANALYSIS,
                    text = "Geçerli metin"
                )
            )
            assertTrue(res is SecureAnalysisResult.Failure)
            assertEquals(
                GatewayErrorCategory.PROVIDER_UNAVAILABLE,
                (res as SecureAnalysisResult.Failure).error.category
            )
        }
    }

    @Test
    fun errorMapper_mapsAllServerGatewayCodesAndSanitizesUnsafeMessages() {
        val killSwitch = FirebaseFunctionsErrorMapper.mapStructuredError(
            functionsCodeName = "FAILED_PRECONDITION",
            rawMessage = "Yapay zekâ analizi şu anda geçici olarak bakım modunda duraklatılmıştır.",
            details = mapOf("gatewayCode" to "KILL_SWITCH_ACTIVE", "retryable" to false)
        )
        assertEquals(GatewayErrorCategory.KILL_SWITCH_ACTIVE, killSwitch.category)
        assertFalse(killSwitch.retryable)
        assertTrue(killSwitch.userMessage.contains("bakım"))

        val quota = FirebaseFunctionsErrorMapper.mapStructuredError(
            functionsCodeName = "RESOURCE_EXHAUSTED",
            rawMessage = "Ücretsiz plandaki 5 benzersiz belge hakkınız doldu.",
            details = mapOf("gatewayCode" to "QUOTA_EXHAUSTED", "retryable" to false)
        )
        assertEquals(GatewayErrorCategory.QUOTA_EXHAUSTED, quota.category)

        val rateLimit = FirebaseFunctionsErrorMapper.mapStructuredError(
            functionsCodeName = "RESOURCE_EXHAUSTED",
            rawMessage = "Çok hızlı istek gönderdiniz.",
            details = mapOf("gatewayCode" to "RATE_LIMITED", "retryable" to true, "retryAfterSeconds" to 60)
        )
        assertEquals(GatewayErrorCategory.RATE_LIMITED, rateLimit.category)
        assertEquals(60, rateLimit.retryAfterSeconds)

        val appCheck = FirebaseFunctionsErrorMapper.mapStructuredError(
            functionsCodeName = "PERMISSION_DENIED",
            rawMessage = "Exception at /workspace/node_modules/firebase-admin/token.js",
            details = mapOf("gatewayCode" to "APP_CHECK_FAILED", "retryable" to false)
        )
        assertEquals(GatewayErrorCategory.APP_CHECK_FAILED, appCheck.category)
        assertFalse(appCheck.userMessage.contains("/workspace"))
        assertFalse(appCheck.userMessage.contains("Exception"))

        val unauthFramework = FirebaseFunctionsErrorMapper.mapStructuredError(
            functionsCodeName = "UNAUTHENTICATED",
            rawMessage = "Unauthenticated",
            details = null
        )
        assertEquals(GatewayErrorCategory.UNAUTHENTICATED, unauthFramework.category)

        val timeoutCode = FirebaseFunctionsErrorMapper.mapStructuredError(
            functionsCodeName = "DEADLINE_EXCEEDED",
            rawMessage = "DEADLINE_EXCEEDED",
            details = null
        )
        assertEquals(GatewayErrorCategory.TIMEOUT, timeoutCode.category)
        assertTrue(timeoutCode.isAmbiguousTimeout)
        assertFalse(timeoutCode.retryable)
    }

    @Test
    fun errorMapper_mapsNetworkSslTimeoutAndPropagatesCancellation() = runBlocking {
        assertEquals(
            GatewayErrorCategory.NETWORK_OFFLINE,
            FirebaseFunctionsErrorMapper.map(UnknownHostException("no dns")).category
        )
        assertEquals(
            GatewayErrorCategory.NETWORK_OFFLINE,
            FirebaseFunctionsErrorMapper.map(IOException("offline")).category
        )
        assertEquals(
            GatewayErrorCategory.NETWORK_OFFLINE,
            FirebaseFunctionsErrorMapper.map(SSLHandshakeException("cert")).category
        )
        val socketTimeout = FirebaseFunctionsErrorMapper.map(SocketTimeoutException("read timed out"))
        assertEquals(GatewayErrorCategory.TIMEOUT, socketTimeout.category)
        assertTrue(socketTimeout.isAmbiguousTimeout)
        assertFalse(socketTimeout.retryable)

        val gateway = FirebaseFunctionsSecureAnalysisGateway(
            transport = FakeCallableTransport { throw IOException("no network") }
        )
        val offlineRes = gateway.analyzeDocument(
            SecureAnalysisRequest(
                operationId = OperationId.generate(),
                operationType = GatewayOperationType.DOCUMENT_ANALYSIS,
                text = "Çevrimdışı test"
            )
        )
        assertTrue(offlineRes is SecureAnalysisResult.Failure)
        assertEquals(
            GatewayErrorCategory.NETWORK_OFFLINE,
            (offlineRes as SecureAnalysisResult.Failure).error.category
        )

        var cancelled = false
        try {
            kotlinx.coroutines.coroutineScope {
                cancel("user cancelled")
                gateway.fetchQuotaStatusResult()
            }
        } catch (_: CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
    }

    @Test
    fun gatewayProvider_enablesProductionDefaultAndFailsClosedWhenExplicitlyDisabled() {
        // GATE 12: Varsayılan production derlemesinde sunucu gateway açık, dahili tanı ekranı kapalı olmalı
        assertTrue(BuildConfig.ENABLE_INTERNAL_SERVER_GATEWAY)
        assertFalse(BuildConfig.ENABLE_INTERNAL_GATEWAY_DIAGNOSTICS)

        val disabledConfig = AnlaGatewayProvider.resolveDefaultEndpointConfig(
            isDebugBuild = false,
            internalServerGatewayEnabled = false
        )
        assertEquals(AiGatewayMode.DISABLED, disabledConfig.mode)
        assertTrue(
            AnlaGatewayProvider.createDefaultGateway(
                isDebugBuild = false,
                internalServerGatewayEnabled = false
            ) is UnconfiguredServerAnalysisGateway
        )

        val defaultProdConfig = AnlaGatewayProvider.resolveDefaultEndpointConfig(
            isDebugBuild = false,
            internalServerGatewayEnabled = true
        )
        assertEquals(AiGatewayMode.PRODUCTION_SERVER, defaultProdConfig.mode)
        assertEquals("europe-west1", defaultProdConfig.region)
        assertNull(defaultProdConfig.emulatorHost)

        val prodGateway = AnlaGatewayProvider.createDefaultGateway(
            isDebugBuild = false,
            internalServerGatewayEnabled = true
        )
        assertTrue(prodGateway is FirebaseFunctionsSecureAnalysisGateway)
        prodGateway as FirebaseFunctionsSecureAnalysisGateway
        assertEquals("europe-west1", prodGateway.endpointConfig.region)
        assertFalse(prodGateway.endpointConfig.isEmulatorConfigured)

        // Release derlemesinde EMULATOR config'i verilse bile asla emülatör gateway oluşturulmaz
        val blockedReleaseEmulator = AnlaGatewayProvider.createForConfig(
            config = GatewayEndpointConfig(
                mode = AiGatewayMode.EMULATOR,
                emulatorHost = "10.0.2.2",
                emulatorPort = 5001
            ),
            isDebugBuild = false
        )
        assertTrue(blockedReleaseEmulator is UnconfiguredServerAnalysisGateway)
    }

    @Test
    fun futureServerEntitlementRepository_integratesWithFirebaseFunctionsGateway() = runBlocking {
        val onlineGateway = FirebaseFunctionsSecureAnalysisGateway(
            transport = FakeCallableTransport { sampleQuotaMap(uid = "uid_int_1", consumed = 4, remaining = 1) }
        )
        val offlineGateway = FirebaseFunctionsSecureAnalysisGateway(
            transport = FakeCallableTransport { throw UnknownHostException("offline") }
        )

        val repoOnline = FutureServerEntitlementRepository(
            gatewayProvider = { onlineGateway },
            localFreeUsedProvider = { 1 }
        )
        val ready = repoOnline.refreshEntitlement("uid_int_1")
        assertTrue(ready is EntitlementLoadState.Ready)
        ready as EntitlementLoadState.Ready
        assertEquals(EntitlementSource.SERVER_VERIFIED, ready.entitlement.source)
        assertEquals(4, ready.entitlement.freeUsedDocuments)

        val repoOffline = FutureServerEntitlementRepository(
            gatewayProvider = { offlineGateway },
            localFreeUsedProvider = { 2 }
        )
        val err = repoOffline.refreshEntitlement("uid_int_2")
        assertTrue(err is EntitlementLoadState.Error)
        err as EntitlementLoadState.Error
        assertEquals(PlanTier.FREE, err.cachedEntitlement?.plan)
        assertEquals(EntitlementSource.CACHED_DISPLAY_ONLY, err.cachedEntitlement?.source)
        assertEquals(2, err.cachedEntitlement?.freeUsedDocuments)
    }
}
