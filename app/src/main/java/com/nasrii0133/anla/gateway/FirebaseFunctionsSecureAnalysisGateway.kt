package com.nasrii0133.anla.gateway

import com.google.firebase.FirebaseApp
import com.google.firebase.functions.FirebaseFunctions
import com.nasrii0133.anla.privacy.PrivacyShieldSanitizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/**
 * Cloud Functions callable çağrı soyutlaması (JVM birim testleri ve gerçek Firebase SDK ayrımı).
 */
interface CallableTransport {
    suspend fun call(
        functionName: String,
        payload: Map<String, Any>,
        timeoutMillis: Long
    ): Any?
}

/**
 * Gerçek Firebase Functions Android SDK taşıyıcısı.
 *
 * - Bölgeyi açıkça `config.region` (`europe-west1`) olarak bağlar.
 * - Firebase Auth ID token ve Firebase App Check (Release'de Play Integrity, Debug'da Debug)
 *   tokenları Firebase SDK tarafından otomatik eklenir; manuel token okuma/loglama yapılmaz.
 * - Emulator yönlendirmesi YALNIZCA `isDebugBuild == true` VE `config.isEmulatorConfigured == true`
 *   olduğunda aktiftir; Release derlemelerinde kesinlikle kapalıdır.
 */
class FirebaseFunctionsCallableTransport(
    private val config: GatewayEndpointConfig,
    private val isDebugBuild: Boolean,
    private val appCheckPreflight: AppCheckTokenPreflight? =
        if (isDebugBuild && config.isEmulatorConfigured) null else FirebaseAppCheckTokenPreflight()
) : CallableTransport {

    private val functionsInstance: FirebaseFunctions by lazy {
        val app = FirebaseApp.getInstance()
        val instance = FirebaseFunctions.getInstance(app, config.region)
        if (isDebugBuild && config.isEmulatorConfigured) {
            val host = requireNotNull(config.emulatorHost)
            val port = requireNotNull(config.emulatorPort)
            instance.useEmulator(host, port)
        }
        instance
    }

    override suspend fun call(
        functionName: String,
        payload: Map<String, Any>,
        timeoutMillis: Long
    ): Any? = withContext(Dispatchers.IO) {
        if (!(isDebugBuild && config.isEmulatorConfigured)) {
            appCheckPreflight?.verifyReady(forceRefresh = false)
        }
        val callable = functionsInstance.getHttpsCallable(functionName)
        callable.setTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
        val result = callable.call(payload).await()
        result.getData()
    }
}

/**
 * ANLA gerçek Cloud Functions v2 (`europe-west1`) istemci gateway uygulaması.
 *
 * - `getQuotaStatusGateway` ve `analyzeDocumentGateway` callable uç noktalarına bağlanır.
 * - Belirsiz zaman aşımı veya sert limit hatalarında otomatik tekrar yapmaz.
 * - İstemci tarafında sunucu kotasını veya premium yetkisini taklit etmez.
 */
class FirebaseFunctionsSecureAnalysisGateway(
    val endpointConfig: GatewayEndpointConfig = GatewayEndpointConfig(
        mode = AiGatewayMode.PRODUCTION_SERVER,
        region = GatewayEndpointConfig.DEFAULT_REGION,
        callableTimeoutMillis = GatewayEndpointConfig.DEFAULT_CALLABLE_TIMEOUT_MS
    ),
    private val transport: CallableTransport
) : SecureAnalysisGateway {

    constructor(
        endpointConfig: GatewayEndpointConfig,
        isDebugBuild: Boolean
    ) : this(
        endpointConfig = endpointConfig,
        transport = FirebaseFunctionsCallableTransport(
            config = endpointConfig,
            isDebugBuild = isDebugBuild
        )
    )

    override suspend fun getQuotaStatus(): RemoteQuotaSnapshot {
        return when (val result = fetchQuotaStatusResult()) {
            is GatewayQuotaResult.Success -> result.snapshot
            is GatewayQuotaResult.Failure -> throw GatewayCallException(result.error)
        }
    }

    suspend fun fetchQuotaStatusResult(): GatewayQuotaResult {
        coroutineContext.ensureActive()
        return try {
            val raw = transport.call(
                functionName = GatewayCallableMapper.CALLABLE_GET_QUOTA_STATUS,
                payload = emptyMap(),
                timeoutMillis = endpointConfig.callableTimeoutMillis
            )
            val parsed = GatewayCallableMapper.parseQuotaSnapshot(raw)
            if (parsed != null) {
                GatewayQuotaResult.Success(parsed)
            } else {
                GatewayQuotaResult.Failure(
                    GatewayError(
                        category = GatewayErrorCategory.PROVIDER_UNAVAILABLE,
                        userMessage = "Sunucu kota yanıtı doğrulanamadı.",
                        retryable = false
                    )
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            GatewayQuotaResult.Failure(FirebaseFunctionsErrorMapper.map(t))
        }
    }

    override suspend fun analyzeDocument(request: SecureAnalysisRequest): SecureAnalysisResult {
        coroutineContext.ensureActive()

        if (request.text.isBlank()) {
            return SecureAnalysisResult.Failure(
                operationId = request.operationId,
                error = GatewayError(
                    category = GatewayErrorCategory.INVALID_REQUEST,
                    userMessage = "Analiz edilecek metin boş olamaz.",
                    retryable = false
                )
            )
        }

        if (request.operationType == GatewayOperationType.DOCUMENT_COMPARE &&
            request.secondaryText.isNullOrBlank()
        ) {
            return SecureAnalysisResult.Failure(
                operationId = request.operationId,
                error = GatewayError(
                    category = GatewayErrorCategory.INVALID_REQUEST,
                    userMessage = "Karşılaştırma işlemi için ikinci belge metni gereklidir.",
                    retryable = false
                )
            )
        }

        if (request.operationType == GatewayOperationType.DOCUMENT_RAG &&
            request.question.isNullOrBlank()
        ) {
            return SecureAnalysisResult.Failure(
                operationId = request.operationId,
                error = GatewayError(
                    category = GatewayErrorCategory.INVALID_REQUEST,
                    userMessage = "Belge içi soru-cevap işlemi için soru metni gereklidir.",
                    retryable = false
                )
            )
        }

        val sanitizedRequest = request.copy(
            text = PrivacyShieldSanitizer.sanitize(request.text).sanitizedText,
            secondaryText = request.secondaryText?.let { PrivacyShieldSanitizer.sanitize(it).sanitizedText },
            question = request.question?.let { PrivacyShieldSanitizer.sanitize(it).sanitizedText }
        )

        val payload = GatewayCallableMapper.toCallableRequestMap(sanitizedRequest)
        return try {
            val raw = transport.call(
                functionName = GatewayCallableMapper.CALLABLE_ANALYZE_DOCUMENT,
                payload = payload,
                timeoutMillis = endpointConfig.callableTimeoutMillis
            )
            GatewayCallableMapper.parseAnalysisResult(
                expectedOperationId = request.operationId,
                raw = raw
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            SecureAnalysisResult.Failure(
                operationId = request.operationId,
                error = FirebaseFunctionsErrorMapper.map(t)
            )
        }
    }

    override suspend fun registerDocumentScan(
        request: RegisterDocumentScanRequest
    ): RegisterDocumentScanResult {
        coroutineContext.ensureActive()
        val payload = GatewayCallableMapper.toRegisterDocumentScanMap(request)
        return try {
            val raw = transport.call(
                functionName = GatewayCallableMapper.CALLABLE_REGISTER_DOCUMENT_SCAN,
                payload = payload,
                timeoutMillis = endpointConfig.callableTimeoutMillis
            )
            GatewayCallableMapper.parseRegisterDocumentScanResult(
                expectedOperationId = request.operationId,
                raw = raw
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            val mapped = FirebaseFunctionsErrorMapper.map(t)
            if (mapped.category == GatewayErrorCategory.QUOTA_EXHAUSTED) {
                RegisterDocumentScanResult.QuotaExhausted(
                    operationId = request.operationId,
                    error = mapped
                )
            } else {
                RegisterDocumentScanResult.Failure(
                    operationId = request.operationId,
                    error = mapped
                )
            }
        }
    }

    override suspend fun consumeDocumentFeature(
        request: ConsumeDocumentFeatureRequest
    ): ConsumeDocumentFeatureResult {
        coroutineContext.ensureActive()
        val payload = GatewayCallableMapper.toConsumeDocumentFeatureMap(request)
        return try {
            val raw = transport.call(
                functionName = GatewayCallableMapper.CALLABLE_CONSUME_DOCUMENT_FEATURE,
                payload = payload,
                timeoutMillis = endpointConfig.callableTimeoutMillis
            )
            GatewayCallableMapper.parseConsumeDocumentFeatureResult(
                expectedOperationId = request.operationId,
                expectedFeature = request.feature,
                raw = raw
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            ConsumeDocumentFeatureResult.Failure(
                operationId = request.operationId,
                error = FirebaseFunctionsErrorMapper.map(t)
            )
        }
    }

    override suspend fun verifyGooglePlayPurchase(
        request: VerifyGooglePlayPurchaseRequest
    ): VerifyGooglePlayPurchaseResult {
        coroutineContext.ensureActive()
        if (request.purchaseToken.isBlank() || request.productId.isBlank() || request.packageName.isBlank()) {
            return VerifyGooglePlayPurchaseResult.Failure(
                operationId = request.operationId,
                error = GatewayError(
                    category = GatewayErrorCategory.INVALID_REQUEST,
                    userMessage = "Satın alma doğrulama bilgileri eksik.",
                    retryable = false
                )
            )
        }
        val payload = GatewayCallableMapper.toVerifyGooglePlayPurchaseMap(request)
        return try {
            val raw = transport.call(
                functionName = GatewayCallableMapper.CALLABLE_VERIFY_GOOGLE_PLAY_PURCHASE,
                payload = payload,
                timeoutMillis = endpointConfig.callableTimeoutMillis
            )
            GatewayCallableMapper.parseVerifyGooglePlayPurchaseResult(
                expectedOperationId = request.operationId,
                raw = raw
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            VerifyGooglePlayPurchaseResult.Failure(
                operationId = request.operationId,
                error = FirebaseFunctionsErrorMapper.map(t)
            )
        }
    }

    override suspend fun deleteAccount(): DeleteAccountGatewayResult {
        coroutineContext.ensureActive()
        return try {
            val raw = transport.call(
                functionName = GatewayCallableMapper.CALLABLE_DELETE_ACCOUNT,
                payload = emptyMap(),
                timeoutMillis = endpointConfig.callableTimeoutMillis
            )
            GatewayCallableMapper.parseDeleteAccountResult(raw)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            val mapped = FirebaseFunctionsErrorMapper.map(t)
            if (mapped.category == GatewayErrorCategory.REQUIRES_RECENT_LOGIN) {
                DeleteAccountGatewayResult.RequiresRecentLogin(mapped.userMessage)
            } else {
                DeleteAccountGatewayResult.Failure(mapped)
            }
        }
    }
}
