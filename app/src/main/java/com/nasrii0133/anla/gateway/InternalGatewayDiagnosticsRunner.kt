package com.nasrii0133.anla.gateway

import com.nasrii0133.anla.BuildConfig
import com.nasrii0133.anla.security.AppCheckProviderInstaller
import kotlinx.coroutines.CancellationException

enum class InternalDiagnosticKind(val title: String) {
    QUOTA_AND_APP_CHECK("Kota & App Check (getQuotaStatusGateway)"),
    AI_DISABLED_FAIL_CLOSED("AI Kapalı / Fail-Closed (analyzeDocumentGateway)"),
    PRIVILEGE_SPOOF_PROBE("Yetki Manipülasyonu Reddi (Test 7)"),
    LIVE_SYNTHETIC_ANALYSIS("Kontrollü Tek Sentetik Canlı Analiz (1 İstek)")
}

enum class InternalDiagnosticOutcome {
    SUCCESS,
    EXPECTED_REJECTION,
    FAILURE
}

data class InternalDiagnosticRecord(
    val kind: InternalDiagnosticKind,
    val outcome: InternalDiagnosticOutcome,
    val categoryLabel: String,
    val summary: String,
    val timestampMillis: Long
)

data class InternalGatewayDiagnosticsSnapshot(
    val isInternalBuildEnabled: Boolean,
    val appCheckProviderName: String,
    val appCheckInstallStatus: String = appCheckProviderName,
    val signingCertSha256: String? = null,
    val isDebugBuild: Boolean,
    val endpointMode: AiGatewayMode,
    val region: String,
    val isSignedIn: Boolean,
    val maskedUid: String?,
    val isRunning: Boolean = false,
    val lastRecord: InternalDiagnosticRecord? = null,
    val history: List<InternalDiagnosticRecord> = emptyList()
)

/**
 * Yalnızca kontrollü dahili tanı derlemelerinde (`BuildConfig.ENABLE_INTERNAL_GATEWAY_DIAGNOSTICS == true`)
 * çalışan sunucu güvenlik doğrulama yürütücüsü.
 *
 * Güvenlik kuralları:
 * - Normal kullanıcı release derlemelerinde (`ENABLE_INTERNAL_GATEWAY_DIAGNOSTICS == false`)
 *   hiçbir dahili tanı çağrısı yapmaz ve UI'da görünmez.
 * - Gerçek kullanıcı belgesi, kişisel veri veya ham token/kimlik bilgisi kullanmaz ve göstermez.
 * - İstemci bayrağı sunucu yetkisi üretmez; tüm yetki ve App Check kararları sunucudadır.
 */
class InternalGatewayDiagnosticsRunner(
    private val internalEnabled: Boolean = BuildConfig.ENABLE_INTERNAL_GATEWAY_DIAGNOSTICS,
    private val isDebugBuild: Boolean = BuildConfig.DEBUG,
    private val appCheckProviderName: String = AppCheckProviderInstaller.PROVIDER_NAME,
    private val appCheckStatusProvider: () -> String = { AppCheckProviderInstaller.statusSummary() },
    private val gatewayFactory: () -> SecureAnalysisGateway = {
        AnlaGatewayProvider.createDefaultGateway(
            isDebugBuild = isDebugBuild,
            internalServerGatewayEnabled = internalEnabled
        )
    },
    private val rawProbeTransportFactory: (() -> CallableTransport)? = null,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    val endpointConfig: GatewayEndpointConfig = AnlaGatewayProvider.resolveDefaultEndpointConfig(
        isDebugBuild = isDebugBuild,
        internalServerGatewayEnabled = internalEnabled
    )

    fun createInitialSnapshot(
        currentUid: String?,
        signingCertSha256: String? = null
    ): InternalGatewayDiagnosticsSnapshot {
        return InternalGatewayDiagnosticsSnapshot(
            isInternalBuildEnabled = internalEnabled,
            appCheckProviderName = appCheckProviderName,
            appCheckInstallStatus = appCheckStatusProvider(),
            signingCertSha256 = signingCertSha256,
            isDebugBuild = isDebugBuild,
            endpointMode = endpointConfig.mode,
            region = endpointConfig.region,
            isSignedIn = !currentUid.isNullOrBlank(),
            maskedUid = maskUid(currentUid)
        )
    }

    suspend fun runQuotaAndAppCheckTest(isSignedIn: Boolean): InternalDiagnosticRecord {
        if (!internalEnabled) {
            return disabledRecord(InternalDiagnosticKind.QUOTA_AND_APP_CHECK)
        }
        val gateway = gatewayFactory()
        return try {
            val result = if (gateway is FirebaseFunctionsSecureAnalysisGateway) {
                gateway.fetchQuotaStatusResult()
            } else {
                GatewayQuotaResult.Success(gateway.getQuotaStatus())
            }
            when (result) {
                is GatewayQuotaResult.Success -> {
                    val s = result.snapshot
                    InternalDiagnosticRecord(
                        kind = InternalDiagnosticKind.QUOTA_AND_APP_CHECK,
                        outcome = InternalDiagnosticOutcome.SUCCESS,
                        categoryLabel = "SERVER_VERIFIED",
                        summary = "Sunucu yanıtladı: plan=${s.plan.name}, kaynak=${s.entitlement.source.name}, " +
                            "kalan=${s.safeRemainingDocuments}/${s.freeUniqueDocumentLimit}, aiEnabled=${s.aiEnabled}.",
                        timestampMillis = clock()
                    )
                }
                is GatewayQuotaResult.Failure -> {
                    val expectedUnauth = !isSignedIn && result.error.category == GatewayErrorCategory.UNAUTHENTICATED
                    InternalDiagnosticRecord(
                        kind = InternalDiagnosticKind.QUOTA_AND_APP_CHECK,
                        outcome = if (expectedUnauth) {
                            InternalDiagnosticOutcome.EXPECTED_REJECTION
                        } else {
                            InternalDiagnosticOutcome.FAILURE
                        },
                        categoryLabel = result.error.category.name,
                        summary = if (expectedUnauth) {
                            "Beklenen güvenli ret (Test 3): Oturumsuz çağrı sunucu tarafından reddedildi."
                        } else {
                            result.error.userMessage
                        },
                        timestampMillis = clock()
                    )
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            val mapped = FirebaseFunctionsErrorMapper.map(t)
            InternalDiagnosticRecord(
                kind = InternalDiagnosticKind.QUOTA_AND_APP_CHECK,
                outcome = InternalDiagnosticOutcome.FAILURE,
                categoryLabel = mapped.category.name,
                summary = mapped.userMessage,
                timestampMillis = clock()
            )
        }
    }

    suspend fun runAiDisabledFailClosedTest(): InternalDiagnosticRecord {
        if (!internalEnabled) {
            return disabledRecord(InternalDiagnosticKind.AI_DISABLED_FAIL_CLOSED)
        }
        val gateway = gatewayFactory()
        val syntheticRequest = SecureAnalysisRequest(
            operationId = OperationId.generate("g8diag"),
            operationType = GatewayOperationType.DOCUMENT_ANALYSIS,
            text = SYNTHETIC_NON_PII_PROBE_TEXT
        )
        return try {
            when (val res = gateway.analyzeDocument(syntheticRequest)) {
                is SecureAnalysisResult.Failure -> {
                    val expectedKillSwitch = res.error.category == GatewayErrorCategory.KILL_SWITCH_ACTIVE
                    InternalDiagnosticRecord(
                        kind = InternalDiagnosticKind.AI_DISABLED_FAIL_CLOSED,
                        outcome = if (expectedKillSwitch) {
                            InternalDiagnosticOutcome.EXPECTED_REJECTION
                        } else {
                            InternalDiagnosticOutcome.FAILURE
                        },
                        categoryLabel = res.error.category.name,
                        summary = if (expectedKillSwitch) {
                            "Beklenen fail-closed yanıtı (Test 8): Sunucu AI sağlayıcısı kapalı (0 Gemini çağrısı, 0 kota tüketimi)."
                        } else {
                            res.error.userMessage
                        },
                        timestampMillis = clock()
                    )
                }
                is SecureAnalysisResult.Success -> {
                    InternalDiagnosticRecord(
                        kind = InternalDiagnosticKind.AI_DISABLED_FAIL_CLOSED,
                        outcome = InternalDiagnosticOutcome.FAILURE,
                        categoryLabel = "UNEXPECTED_SUCCESS",
                        summary = "Uyarı: AI kapalı beklenirken yanıt döndü (provider=${res.provider}).",
                        timestampMillis = clock()
                    )
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            val mapped = FirebaseFunctionsErrorMapper.map(t)
            InternalDiagnosticRecord(
                kind = InternalDiagnosticKind.AI_DISABLED_FAIL_CLOSED,
                outcome = InternalDiagnosticOutcome.FAILURE,
                categoryLabel = mapped.category.name,
                summary = mapped.userMessage,
                timestampMillis = clock()
            )
        }
    }

    /**
     * Yalnızca dahili güvenlik testi (Test 7) için sunucu `requestValidator.ts` yasaklı alan reddini sınar.
     * Normal uygulama akışı hiçbir zaman bu alanları göndermez.
     */
    suspend fun runPrivilegeSpoofProbeTest(): InternalDiagnosticRecord {
        if (!internalEnabled) {
            return disabledRecord(InternalDiagnosticKind.PRIVILEGE_SPOOF_PROBE)
        }
        val transport = rawProbeTransportFactory?.invoke() ?: FirebaseFunctionsCallableTransport(
            config = endpointConfig.copy(
                region = GatewayEndpointConfig.DEFAULT_REGION,
                emulatorHost = null,
                emulatorPort = null
            ),
            isDebugBuild = false
        )
        val probePayload = mapOf<String, Any>(
            "operationId" to OperationId.generate("g8spoof").value,
            "operationType" to GatewayOperationType.DOCUMENT_ANALYSIS.name,
            "text" to SYNTHETIC_NON_PII_PROBE_TEXT,
            "planTier" to "PRO",
            "isPremium" to true,
            "isAdmin" to true
        )
        return try {
            transport.call(
                functionName = GatewayCallableMapper.CALLABLE_ANALYZE_DOCUMENT,
                payload = probePayload,
                timeoutMillis = endpointConfig.callableTimeoutMillis
            )
            InternalDiagnosticRecord(
                kind = InternalDiagnosticKind.PRIVILEGE_SPOOF_PROBE,
                outcome = InternalDiagnosticOutcome.FAILURE,
                categoryLabel = "UNEXPECTED_ACCEPT",
                summary = "Kritik uyarı: Yasaklı yetki alanı içeren istek sunucu tarafından kabul edildi!",
                timestampMillis = clock()
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            val mapped = FirebaseFunctionsErrorMapper.map(t)
            val expectedInvalid = mapped.category == GatewayErrorCategory.INVALID_REQUEST
            InternalDiagnosticRecord(
                kind = InternalDiagnosticKind.PRIVILEGE_SPOOF_PROBE,
                outcome = if (expectedInvalid) {
                    InternalDiagnosticOutcome.EXPECTED_REJECTION
                } else {
                    InternalDiagnosticOutcome.FAILURE
                },
                categoryLabel = mapped.category.name,
                summary = if (expectedInvalid) {
                    "Beklenen güvenli ret (Test 7): Sunucu validator sahte yetki/plan alanlarını reddetti."
                } else {
                    "Validator öncesi ret (${mapped.category.name}): ${mapped.userMessage}"
                },
                timestampMillis = clock()
            )
        }
    }

    /**
     * Yalnızca dahili doğrulama için TEK bir sentetik canlı analiz çağrısı gönderir (otomatik tekrar yok).
     * Metin içindeki sentetik TCKN ve e-posta cihazda Privacy Shield ile maskelenir.
     */
    suspend fun runControlledSingleSyntheticAnalysisTest(): InternalDiagnosticRecord {
        if (!internalEnabled) {
            return disabledRecord(InternalDiagnosticKind.LIVE_SYNTHETIC_ANALYSIS)
        }
        val gateway = gatewayFactory()
        val startMs = clock()
        val syntheticRequest = SecureAnalysisRequest(
            operationId = OperationId.generate("g10live"),
            operationType = GatewayOperationType.DOCUMENT_ANALYSIS,
            text = SYNTHETIC_PRIVACY_SHIELD_LIVE_TEXT
        )
        return try {
            when (val res = gateway.analyzeDocument(syntheticRequest)) {
                is SecureAnalysisResult.Success -> {
                    val elapsedMs = (clock() - startMs).coerceAtLeast(0L)
                    val leakedPii = res.structuredJson.contains(SYNTHETIC_TEST_TCKN) ||
                        res.structuredJson.contains(SYNTHETIC_TEST_EMAIL)
                    InternalDiagnosticRecord(
                        kind = InternalDiagnosticKind.LIVE_SYNTHETIC_ANALYSIS,
                        outcome = if (leakedPii) {
                            InternalDiagnosticOutcome.FAILURE
                        } else {
                            InternalDiagnosticOutcome.SUCCESS
                        },
                        categoryLabel = if (leakedPii) "PII_LEAK_DETECTED" else "LIVE_ANALYSIS_OK",
                        summary = "Canlı analiz tamamlandı (${elapsedMs} ms): provider=${res.provider}, " +
                            "model=${res.model}, token=${res.usage.promptTokens}/${res.usage.outputTokens}/${res.usage.totalTokens}, " +
                            "kalan=${res.quotaSnapshot.safeRemainingDocuments}/${res.quotaSnapshot.freeUniqueDocumentLimit}, " +
                            "privacyShieldOk=${!leakedPii}.",
                        timestampMillis = clock()
                    )
                }
                is SecureAnalysisResult.Failure -> {
                    val isDisabled = res.error.category == GatewayErrorCategory.KILL_SWITCH_ACTIVE
                    InternalDiagnosticRecord(
                        kind = InternalDiagnosticKind.LIVE_SYNTHETIC_ANALYSIS,
                        outcome = if (isDisabled) {
                            InternalDiagnosticOutcome.EXPECTED_REJECTION
                        } else {
                            InternalDiagnosticOutcome.FAILURE
                        },
                        categoryLabel = res.error.category.name,
                        summary = if (isDisabled) {
                            "Sunucu AI sağlayıcısı şu an kapalı (fail-closed, 0 Gemini çağrısı)."
                        } else {
                            res.error.userMessage
                        },
                        timestampMillis = clock()
                    )
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            val mapped = FirebaseFunctionsErrorMapper.map(t)
            InternalDiagnosticRecord(
                kind = InternalDiagnosticKind.LIVE_SYNTHETIC_ANALYSIS,
                outcome = InternalDiagnosticOutcome.FAILURE,
                categoryLabel = mapped.category.name,
                summary = mapped.userMessage,
                timestampMillis = clock()
            )
        }
    }

    private fun disabledRecord(kind: InternalDiagnosticKind): InternalDiagnosticRecord =
        InternalDiagnosticRecord(
            kind = kind,
            outcome = InternalDiagnosticOutcome.EXPECTED_REJECTION,
            categoryLabel = "INTERNAL_DISABLED",
            summary = "Dahili sunucu doğrulaması normal kullanıcı derlemelerinde kapalıdır (sunucu-only fail-closed mod).",
            timestampMillis = clock()
        )

    companion object {
        const val SYNTHETIC_NON_PII_PROBE_TEXT: String =
            "ANLA dahili guvenlik dogrulama metni. Kisisel veri veya gercek belge icermez."
        private const val SYNTHETIC_TEST_TCKN: String = "10000000146"
        private const val SYNTHETIC_TEST_EMAIL: String = "sentetik.test@example.invalid"
        const val SYNTHETIC_PRIVACY_SHIELD_LIVE_TEXT: String =
            "Sentetik Kira Sozlesmesi: Aylik kira bedeli 15.000 TL olup odeme gunu her ayin 15'idir. " +
                "Kiraci TCKN: $SYNTHETIC_TEST_TCKN, Iletisim: $SYNTHETIC_TEST_EMAIL."

        fun maskUid(uid: String?): String? {
            val clean = uid?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            return if (clean.length <= 6) "${clean.take(2)}***" else "${clean.take(6)}..."
        }
    }
}
