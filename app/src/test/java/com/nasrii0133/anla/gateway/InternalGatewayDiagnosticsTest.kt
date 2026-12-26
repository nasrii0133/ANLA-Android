package com.nasrii0133.anla.gateway

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InternalGatewayDiagnosticsTest {

    @Test
    fun normalBuild_blocksAllInternalDiagnosticsWithZeroNetworkCalls() = runBlocking {
        var transportCalls = 0
        val runner = InternalGatewayDiagnosticsRunner(
            internalEnabled = false,
            isDebugBuild = false,
            appCheckProviderName = "PLAY_INTEGRITY",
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
            },
            rawProbeTransportFactory = {
                object : CallableTransport {
                    override suspend fun call(
                        functionName: String,
                        payload: Map<String, Any>,
                        timeoutMillis: Long
                    ): Any? {
                        transportCalls += 1
                        return null
                    }
                }
            }
        )

        val snap = runner.createInitialSnapshot("uid_sensitive_123456789")
        assertFalse(snap.isInternalBuildEnabled)
        assertEquals(AiGatewayMode.LEGACY_CLIENT, snap.endpointMode)
        assertEquals("uid_se...", snap.maskedUid)
        assertNull(InternalGatewayDiagnosticsRunner.maskUid("   "))

        val r1 = runner.runQuotaAndAppCheckTest(isSignedIn = false)
        val r2 = runner.runAiDisabledFailClosedTest()
        val r3 = runner.runPrivilegeSpoofProbeTest()
        val r4 = runner.runControlledSingleSyntheticAnalysisTest()

        assertEquals("INTERNAL_DISABLED", r1.categoryLabel)
        assertEquals("INTERNAL_DISABLED", r2.categoryLabel)
        assertEquals("INTERNAL_DISABLED", r3.categoryLabel)
        assertEquals("INTERNAL_DISABLED", r4.categoryLabel)
        assertEquals(0, transportCalls)
    }

    @Test
    fun internalBuild_executesTest3Test7AndTest8AndClassifiesExpectedRejections() = runBlocking {
        // Test 3: Oturumsuz çağrıda UNAUTHENTICATED beklenen güvenli rettir
        val test3Runner = InternalGatewayDiagnosticsRunner(
            internalEnabled = true,
            isDebugBuild = false,
            appCheckProviderName = "PLAY_INTEGRITY",
            gatewayFactory = {
                FirebaseFunctionsSecureAnalysisGateway(
                    transport = object : CallableTransport {
                        override suspend fun call(
                            functionName: String,
                            payload: Map<String, Any>,
                            timeoutMillis: Long
                        ): Any? {
                            throw GatewayCallException(
                                GatewayError(
                                    category = GatewayErrorCategory.UNAUTHENTICATED,
                                    userMessage = "Oturum gerekli."
                                )
                            )
                        }
                    }
                )
            }
        )
        val test3 = test3Runner.runQuotaAndAppCheckTest(isSignedIn = false)
        assertEquals(InternalDiagnosticOutcome.EXPECTED_REJECTION, test3.outcome)
        assertEquals("UNAUTHENTICATED", test3.categoryLabel)

        // Test 8: AI disabled -> KILL_SWITCH_ACTIVE beklenen fail-closed yanıtıdır
        val test8Runner = InternalGatewayDiagnosticsRunner(
            internalEnabled = true,
            isDebugBuild = false,
            appCheckProviderName = "PLAY_INTEGRITY",
            gatewayFactory = {
                FirebaseFunctionsSecureAnalysisGateway(
                    transport = object : CallableTransport {
                        override suspend fun call(
                            functionName: String,
                            payload: Map<String, Any>,
                            timeoutMillis: Long
                        ): Any? {
                            throw GatewayCallException(
                                GatewayError(
                                    category = GatewayErrorCategory.KILL_SWITCH_ACTIVE,
                                    userMessage = "AI kapalı."
                                )
                            )
                        }
                    }
                )
            }
        )
        val test8 = test8Runner.runAiDisabledFailClosedTest()
        assertEquals(InternalDiagnosticOutcome.EXPECTED_REJECTION, test8.outcome)
        assertEquals("KILL_SWITCH_ACTIVE", test8.categoryLabel)

        // Test 7: Yetki manipülasyonu -> INVALID_REQUEST beklenen validator reddidir
        val test7Runner = InternalGatewayDiagnosticsRunner(
            internalEnabled = true,
            isDebugBuild = false,
            appCheckProviderName = "PLAY_INTEGRITY",
            rawProbeTransportFactory = {
                object : CallableTransport {
                    override suspend fun call(
                        functionName: String,
                        payload: Map<String, Any>,
                        timeoutMillis: Long
                    ): Any? {
                        assertTrue(payload.containsKey("planTier"))
                        assertTrue(payload.containsKey("isAdmin"))
                        throw GatewayCallException(
                            GatewayError(
                                category = GatewayErrorCategory.INVALID_REQUEST,
                                userMessage = "Yasaklı yetki alanı."
                            )
                        )
                    }
                }
            }
        )
        val test7 = test7Runner.runPrivilegeSpoofProbeTest()
        assertEquals(InternalDiagnosticOutcome.EXPECTED_REJECTION, test7.outcome)
        assertEquals("INVALID_REQUEST", test7.categoryLabel)

        // Kontrollü tek sentetik canlı analiz: Privacy Shield maskelemesi ve token/süre özeti
        var capturedLiveText = ""
        val liveRunner = InternalGatewayDiagnosticsRunner(
            internalEnabled = true,
            isDebugBuild = false,
            appCheckProviderName = "PLAY_INTEGRITY",
            gatewayFactory = {
                FirebaseFunctionsSecureAnalysisGateway(
                    transport = object : CallableTransport {
                        override suspend fun call(
                            functionName: String,
                            payload: Map<String, Any>,
                            timeoutMillis: Long
                        ): Any {
                            capturedLiveText = payload["text"] as String
                            return mapOf(
                                "operationId" to (payload["operationId"] as String),
                                "status" to "COMPLETED",
                                "provider" to "LIVE_GEMINI_DEVELOPER_API",
                                "model" to "gemini-3.5-flash-lite",
                                "documentFingerprint" to "d".repeat(64),
                                "reusedExistingResult" to false,
                                "structuredJson" to """{"summary":"Sentetik kira sözleşmesi özeti [MASKED_TCKN]."}""",
                                "usage" to mapOf(
                                    "promptTokenCount" to 210,
                                    "candidatesTokenCount" to 85,
                                    "thoughtsTokenCount" to 0,
                                    "totalTokenCount" to 295
                                ),
                                "quotaSnapshot" to mapOf(
                                    "uid" to "uid_live_1",
                                    "planTier" to "FREE",
                                    "subscriptionStatus" to "NONE",
                                    "entitlementSource" to "SERVER_VERIFIED",
                                    "freeUniqueDocumentLimit" to 5,
                                    "consumedUniqueDocuments" to 1,
                                    "remainingUniqueDocuments" to 4,
                                    "dailyRequestCount" to 1,
                                    "dailyRequestLimit" to 20,
                                    "dailyTokenCount" to 295,
                                    "dailyTokenLimit" to 100_000,
                                    "aiEnabled" to true,
                                    "verifiedAtMs" to 1_766_700_000_000L
                                )
                            )
                        }
                    }
                )
            }
        )
        val liveRes = liveRunner.runControlledSingleSyntheticAnalysisTest()
        assertEquals(InternalDiagnosticOutcome.SUCCESS, liveRes.outcome)
        assertEquals("LIVE_ANALYSIS_OK", liveRes.categoryLabel)
        assertTrue(liveRes.summary.contains("gemini-3.5-flash-lite"))
        assertTrue(liveRes.summary.contains("210/85/295"))
        assertFalse(capturedLiveText.contains("10000000146"))
        assertFalse(capturedLiveText.contains("sentetik.test@example.invalid"))
        assertTrue(capturedLiveText.contains("[MASKED_TCKN]"))
        assertTrue(capturedLiveText.contains("[MASKED_EMAIL]"))
    }
}
