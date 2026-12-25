package com.nasrii0133.anla.analysis

import android.util.Log
import com.nasrii0133.anla.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class GeminiDocumentAnalyzer(
    private val model: String = DEFAULT_MODEL,
    private val apiKeyProvider: () -> String = { BuildConfig.GEMINI_API_KEY },
    private val responseParser: GeminiResponseParser = GeminiResponseParser(),
    private val httpClient: OkHttpClient = defaultHttpClient()
) : DocumentAnalyzer {

    override val source: AnalysisSource = AnalysisSource.GEMINI_AI

    override suspend fun analyze(text: String): AnalysisOutcome {
        val cleanedInput = text.trim()
        if (cleanedInput.isBlank()) {
            logWarn("Analysis skipped: reason=EMPTY_TEXT")
            return AnalysisOutcome.Failure(
                type = AnalysisErrorType.EMPTY_TEXT,
                message = "Analiz edilecek okunabilir bir metin bulunamadı."
            )
        }

        if (cleanedInput.length > LongDocumentTextSplitter.MAX_TOTAL_ANALYSIS_CHARS) {
            logWarn("Analysis skipped: reason=TEXT_LIMIT_EXCEEDED length=${cleanedInput.length}")
            return AnalysisOutcome.Failure(
                type = AnalysisErrorType.UNKNOWN,
                message = "Belge metni tek seferde yapay zekâ analizi sınırını (${LongDocumentTextSplitter.MAX_TOTAL_ANALYSIS_CHARS} karakter) aşıyor. " +
                    "Metin sessizce kırpılmadı; hızlı özet, belge içi soru-cevap (RAG) ve PDF dışa aktarma özelliklerini kullanabilirsiniz."
            )
        }

        val apiKey = apiKeyProvider().trim()
        if (apiKey.isBlank()) {
            logWarn("Analysis skipped: reason=MISSING_API_KEY")
            return AnalysisOutcome.Failure(
                type = AnalysisErrorType.MISSING_API_KEY,
                message = "Gemini API anahtarı yapılandırılmamış."
            )
        }

        if (cleanedInput.length <= LongDocumentTextSplitter.SINGLE_REQUEST_MAX_CHARS) {
            return analyzeSinglePrompt(
                promptText = "Aşağıdaki belge metnini analiz et ve yalnızca istenen JSON şemasına uygun yanıt üret:\n\n$cleanedInput",
                apiKey = apiKey
            )
        }

        // Uzun belge stratejisi: paragraf sınırlarında böl, sırayla analiz et ve bütüncül birleştir
        val chunks = LongDocumentTextSplitter.splitForAnalysis(cleanedInput)
        if (chunks.size > LongDocumentTextSplitter.MAX_CHUNKS) {
            return AnalysisOutcome.Failure(
                type = AnalysisErrorType.UNKNOWN,
                message = "Belge ${chunks.size} bölüme ayrılıyor ve en fazla ${LongDocumentTextSplitter.MAX_CHUNKS} bölüm analiz edilebiliyor. " +
                    "Belgenin sonraki sayfaları sessizce atlanmadı; hızlı özet ve belgeye soru sor (RAG) özelliklerini kullanabilirsiniz."
            )
        }

        val partialResults = mutableListOf<DocumentAnalysisResult>()
        for ((index, chunk) in chunks.withIndex()) {
            val partPrompt = "Bu metin uzun bir belgenin ${index + 1}/${chunks.size}. bölümüdür. " +
                "Yalnızca bu bölümde yer alan bilgilere göre istenen JSON şemasında analiz üret:\n\n$chunk"
            when (val partOutcome = analyzeSinglePrompt(partPrompt, apiKey)) {
                is AnalysisOutcome.Success -> partialResults.add(partOutcome.result)
                is AnalysisOutcome.Failure -> return partOutcome
            }
        }

        val synthesisInput = buildString {
            appendLine("Aşağıda uzun bir belgenin ${partialResults.size} bölümüne ait ara analiz sonuçları sırasıyla verilmiştir.")
            appendLine("Tüm bölümleri tutarlı ve tekrar etmeyen tek bir bütünleşik Türkçe belge analizinde birleştir. Verilmeyen bilgi ekleme.")
            appendLine()
            partialResults.forEachIndexed { idx, part ->
                appendLine("=== BÖLÜM ${idx + 1} ===")
                if (part.documentType.isNotBlank()) appendLine("Konu: ${part.documentType}")
                if (part.detectedLanguage.isNotBlank()) appendLine("Dil: ${part.detectedLanguage}")
                if (part.summary.isNotBlank()) appendLine("Özet: ${part.summary}")
                if (part.keyPoints.isNotEmpty()) {
                    appendLine("Önemli Noktalar:")
                    part.keyPoints.forEach { appendLine("- $it") }
                }
                if (part.difficultTerms.isNotEmpty()) {
                    appendLine("Terimler:")
                    part.difficultTerms.forEach { appendLine("- ${it.term}: ${it.explanation}") }
                }
                appendLine()
            }
        }

        return when (val finalOutcome = analyzeSinglePrompt(synthesisInput, apiKey)) {
            is AnalysisOutcome.Success -> {
                val mergedNotice = "Uzun belge (${chunks.size} bölüm) parçalara ayrılarak bütüncül analiz edildi."
                val combinedNotice = listOfNotNull(
                    finalOutcome.result.notice?.takeIf { it.isNotBlank() },
                    mergedNotice
                ).joinToString(" ")
                AnalysisOutcome.Success(finalOutcome.result.copy(notice = combinedNotice))
            }

            is AnalysisOutcome.Failure -> finalOutcome
        }
    }

    private suspend fun analyzeSinglePrompt(
        promptText: String,
        apiKey: String
    ): AnalysisOutcome {
        return withContext(Dispatchers.IO) {
            val endpoint = "$BASE_URL/$model:generateContent"
            val maxAttempts = RETRY_DELAYS_MS.size + 1
            val requestBodyJson = buildRequestJson(promptText).toString()

            for (attempt in 1..maxAttempts) {
                ensureActive()
                val startTimeMs = System.currentTimeMillis()
                logDebug(
                    "Attempt $attempt/$maxAttempts started: model=$model endpoint=$endpoint " +
                        "textLength=${promptText.length}"
                )

                var retryDelayMs: Long? = null

                try {
                    val request = Request.Builder()
                        .url(endpoint)
                        .addHeader("Content-Type", "application/json")
                        .addHeader("x-goog-api-key", apiKey)
                        .post(requestBodyJson.toRequestBody(JSON_MEDIA_TYPE))
                        .build()

                    val call = httpClient.newCall(request)
                    val rawResponse = executeCancellable(call)
                    ensureActive()

                    val elapsedMs = System.currentTimeMillis() - startTimeMs
                    if (rawResponse.bodyReadError != null) {
                        logError(
                            "Attempt $attempt/$maxAttempts body read failed: " +
                                "httpCode=${rawResponse.code} elapsedMs=$elapsedMs " +
                                "exception=${rawResponse.bodyReadError.javaClass.simpleName}"
                        )
                    }

                    logDebug(
                        "Attempt $attempt/$maxAttempts received: model=$model " +
                            "httpCode=${rawResponse.code} elapsedMs=$elapsedMs"
                    )

                    val responseBody = rawResponse.body
                    val outcome: AnalysisOutcome? = when (rawResponse.code) {
                        in 200..299 -> {
                            val parsed = responseParser.parse(responseBody)
                            when (parsed) {
                                is AnalysisOutcome.Success -> logDebug(
                                    "Attempt $attempt/$maxAttempts parse succeeded: " +
                                        "httpCode=${rawResponse.code} " +
                                        "keyPoints=${parsed.result.keyPoints.size} " +
                                        "difficultTerms=${parsed.result.difficultTerms.size}"
                                )
                                is AnalysisOutcome.Failure -> logWarn(
                                    "Attempt $attempt/$maxAttempts parse failed: " +
                                        "httpCode=${rawResponse.code} errorType=${parsed.type}"
                                )
                            }
                            parsed
                        }
                        429, 503 -> {
                            val details = extractSafeErrorDetails(responseBody, apiKey)
                            logWarn(
                                "Attempt $attempt/$maxAttempts retryable HTTP error: " +
                                    "model=$model httpCode=${rawResponse.code} $details"
                            )
                            if (attempt < maxAttempts) {
                                retryDelayMs = RETRY_DELAYS_MS[attempt - 1]
                                null
                            } else if (rawResponse.code == 429) {
                                AnalysisOutcome.Failure(
                                    type = AnalysisErrorType.RATE_LIMITED,
                                    message = "API kullanım sınırına ulaşıldı (HTTP 429). " +
                                        "$maxAttempts deneme yapıldı, lütfen biraz bekleyip tekrar deneyin."
                                )
                            } else {
                                AnalysisOutcome.Failure(
                                    type = AnalysisErrorType.SERVER_ERROR,
                                    message = "Yapay zekâ servisi yoğunluk nedeniyle şu anda yanıt veremiyor (HTTP 503). " +
                                        "$maxAttempts deneme yapıldı, lütfen biraz sonra tekrar deneyin."
                                )
                            }
                        }
                        400 -> {
                            logError(
                                "Attempt $attempt/$maxAttempts HTTP bad request (no retry): " +
                                    "model=$model httpCode=400 " +
                                    extractSafeErrorDetails(responseBody, apiKey)
                            )
                            AnalysisOutcome.Failure(
                                type = AnalysisErrorType.UNKNOWN,
                                message = "İstek sunucu tarafından kabul edilmedi (HTTP 400)."
                            )
                        }
                        401, 403 -> {
                            logError(
                                "Attempt $attempt/$maxAttempts HTTP auth error (no retry): " +
                                    "model=$model httpCode=${rawResponse.code} " +
                                    extractSafeErrorDetails(responseBody, apiKey)
                            )
                            AnalysisOutcome.Failure(
                                type = AnalysisErrorType.MISSING_API_KEY,
                                message = "API anahtarı geçersiz veya yetkisiz (HTTP ${rawResponse.code}). Lütfen yapılandırmayı kontrol edin."
                            )
                        }
                        408, 504 -> {
                            logWarn(
                                "Attempt $attempt/$maxAttempts HTTP timeout (no retry): " +
                                    "model=$model httpCode=${rawResponse.code} " +
                                    extractSafeErrorDetails(responseBody, apiKey)
                            )
                            AnalysisOutcome.Failure(
                                type = AnalysisErrorType.TIMEOUT,
                                message = "Sunucu yanıt süresi doldu (HTTP ${rawResponse.code}). Lütfen tekrar deneyin."
                            )
                        }
                        in 500..599 -> {
                            logError(
                                "Attempt $attempt/$maxAttempts HTTP server error (no retry): " +
                                    "model=$model httpCode=${rawResponse.code} " +
                                    extractSafeErrorDetails(responseBody, apiKey)
                            )
                            AnalysisOutcome.Failure(
                                type = AnalysisErrorType.SERVER_ERROR,
                                message = "Yapay zekâ servisi şu anda geçici olarak yanıt veremiyor (HTTP ${rawResponse.code}). Lütfen daha sonra tekrar deneyin."
                            )
                        }
                        else -> {
                            logError(
                                "Attempt $attempt/$maxAttempts HTTP unexpected error (no retry): " +
                                    "model=$model httpCode=${rawResponse.code} " +
                                    extractSafeErrorDetails(responseBody, apiKey)
                            )
                            AnalysisOutcome.Failure(
                                type = AnalysisErrorType.UNKNOWN,
                                message = "Yapay zekâ isteği başarısız oldu (HTTP ${rawResponse.code})."
                            )
                        }
                    }

                    if (outcome != null) {
                        return@withContext outcome
                    }
                } catch (e: CancellationException) {
                    logDebug(
                        "Attempt $attempt/$maxAttempts cancelled: model=$model " +
                            "elapsedMs=${System.currentTimeMillis() - startTimeMs}"
                    )
                    throw e
                } catch (e: SocketTimeoutException) {
                    logException("TIMEOUT", attempt, maxAttempts, e, startTimeMs, apiKey)
                    return@withContext AnalysisOutcome.Failure(
                        type = AnalysisErrorType.TIMEOUT,
                        message = "Bağlantı zaman aşımına uğradı. Lütfen tekrar deneyin.",
                        cause = e
                    )
                } catch (e: InterruptedIOException) {
                    logException("TIMEOUT", attempt, maxAttempts, e, startTimeMs, apiKey)
                    return@withContext AnalysisOutcome.Failure(
                        type = AnalysisErrorType.TIMEOUT,
                        message = "İstek zaman aşımına uğradı. Lütfen tekrar deneyin.",
                        cause = e
                    )
                } catch (e: UnknownHostException) {
                    logException("NO_INTERNET", attempt, maxAttempts, e, startTimeMs, apiKey)
                    return@withContext AnalysisOutcome.Failure(
                        type = AnalysisErrorType.NO_INTERNET,
                        message = "İnternet bağlantısı bulunamadı. Bağlantınızı kontrol edip tekrar deneyin.",
                        cause = e
                    )
                } catch (e: ConnectException) {
                    logException("NO_INTERNET", attempt, maxAttempts, e, startTimeMs, apiKey)
                    return@withContext AnalysisOutcome.Failure(
                        type = AnalysisErrorType.NO_INTERNET,
                        message = "Sunucuya bağlanılamadı. İnternet bağlantınızı kontrol edin.",
                        cause = e
                    )
                } catch (e: NoRouteToHostException) {
                    logException("NO_INTERNET", attempt, maxAttempts, e, startTimeMs, apiKey)
                    return@withContext AnalysisOutcome.Failure(
                        type = AnalysisErrorType.NO_INTERNET,
                        message = "Ağ bağlantısına ulaşılamıyor. İnternet bağlantınızı kontrol edin.",
                        cause = e
                    )
                } catch (e: SSLHandshakeException) {
                    logException("SSL_ERROR", attempt, maxAttempts, e, startTimeMs, apiKey)
                    return@withContext AnalysisOutcome.Failure(
                        type = AnalysisErrorType.SSL_ERROR,
                        message = "Güvenli bağlantı (SSL) kurulamadı. Cihaz tarih/saat ayarını ve ağ bağlantınızı kontrol edin.",
                        cause = e
                    )
                } catch (e: SSLException) {
                    logException("SSL_ERROR", attempt, maxAttempts, e, startTimeMs, apiKey)
                    return@withContext AnalysisOutcome.Failure(
                        type = AnalysisErrorType.SSL_ERROR,
                        message = "Güvenli bağlantı sırasında bir sertifika veya şifreleme hatası oluştu. Lütfen tekrar deneyin.",
                        cause = e
                    )
                } catch (e: IOException) {
                    logException("IO_ERROR", attempt, maxAttempts, e, startTimeMs, apiKey)
                    return@withContext AnalysisOutcome.Failure(
                        type = AnalysisErrorType.NO_INTERNET,
                        message = "Ağ bağlantısı sırasında bir sorun oluştu. Lütfen tekrar deneyin.",
                        cause = e
                    )
                } catch (e: Exception) {
                    logException("UNKNOWN", attempt, maxAttempts, e, startTimeMs, apiKey)
                    return@withContext AnalysisOutcome.Failure(
                        type = AnalysisErrorType.UNKNOWN,
                        message = "Belge analiz edilirken beklenmeyen bir hata oluştu.",
                        cause = e
                    )
                }

                val waitMs = retryDelayMs
                if (waitMs != null) {
                    ensureActive()
                    logWarn(
                        "Attempt $attempt/$maxAttempts retry scheduled: model=$model " +
                            "nextAttempt=${attempt + 1}/$maxAttempts waitMs=$waitMs"
                    )
                    try {
                        delay(waitMs)
                    } catch (e: CancellationException) {
                        logDebug(
                            "Retry wait cancelled before attempt ${attempt + 1}/$maxAttempts: model=$model"
                        )
                        throw e
                    }
                }
            }

            AnalysisOutcome.Failure(
                type = AnalysisErrorType.SERVER_ERROR,
                message = "Yapay zekâ servisi şu anda yanıt veremiyor. Lütfen daha sonra tekrar deneyin."
            )
        }
    }

    private data class RawHttpResponse(
        val code: Int,
        val body: String,
        val bodyReadError: IOException? = null
    )

    private suspend fun executeCancellable(call: Call): RawHttpResponse =
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation {
                call.cancel()
            }
            call.enqueue(object : Callback {
                override fun onResponse(call: Call, response: Response) {
                    try {
                        response.use { res ->
                            var bodyReadError: IOException? = null
                            val bodyText = try {
                                res.body?.string().orEmpty()
                            } catch (e: IOException) {
                                if (call.isCanceled() || !continuation.isActive) {
                                    return
                                }
                                if (res.code in 200..299) {
                                    if (continuation.isActive) {
                                        continuation.resumeWithException(e)
                                    }
                                    return
                                }
                                bodyReadError = e
                                ""
                            }

                            if (continuation.isActive) {
                                continuation.resume(
                                    RawHttpResponse(
                                        code = res.code,
                                        body = bodyText,
                                        bodyReadError = bodyReadError
                                    )
                                )
                            }
                        }
                    } catch (e: Exception) {
                        if (continuation.isActive) {
                            continuation.resumeWithException(e)
                        }
                    }
                }

                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) {
                        continuation.resumeWithException(e)
                    }
                }
            })
        }

    private fun buildRequestJson(promptText: String): JSONObject {
        val systemInstruction = JSONObject().put(
            "parts",
            JSONArray().put(
                JSONObject().put("text", SYSTEM_PROMPT)
            )
        )

        val userContent = JSONObject()
            .put("role", "user")
            .put(
                "parts",
                JSONArray().put(
                    JSONObject().put("text", promptText)
                )
            )

        val generationConfig = JSONObject()
            .put("responseMimeType", "application/json")
            .put("responseSchema", buildResponseSchema())

        return JSONObject()
            .put("systemInstruction", systemInstruction)
            .put("contents", JSONArray().put(userContent))
            .put("generationConfig", generationConfig)
    }

    private fun buildResponseSchema(): JSONObject {
        val difficultTermProperties = JSONObject()
            .put("term", JSONObject().put("type", "STRING"))
            .put("explanation", JSONObject().put("type", "STRING"))

        val difficultTermSchema = JSONObject()
            .put("type", "OBJECT")
            .put("properties", difficultTermProperties)
            .put("required", JSONArray().put("term").put("explanation"))

        val properties = JSONObject()
            .put("documentType", JSONObject().put("type", "STRING"))
            .put("detectedLanguage", JSONObject().put("type", "STRING"))
            .put("summary", JSONObject().put("type", "STRING"))
            .put(
                "keyPoints",
                JSONObject()
                    .put("type", "ARRAY")
                    .put("items", JSONObject().put("type", "STRING"))
            )
            .put(
                "difficultTerms",
                JSONObject()
                    .put("type", "ARRAY")
                    .put("items", difficultTermSchema)
            )

        return JSONObject()
            .put("type", "OBJECT")
            .put("properties", properties)
            .put(
                "required",
                JSONArray()
                    .put("documentType")
                    .put("detectedLanguage")
                    .put("summary")
                    .put("keyPoints")
                    .put("difficultTerms")
            )
    }

    private fun logException(
        category: String,
        attempt: Int,
        maxAttempts: Int,
        e: Exception,
        startTimeMs: Long,
        apiKey: String
    ) {
        val elapsedMs = System.currentTimeMillis() - startTimeMs
        val safeMessage = sanitizeLogText(e.message.orEmpty(), apiKey, maxLength = 160)
        logError(
            "Attempt $attempt/$maxAttempts failed: category=$category model=$model " +
                "elapsedMs=$elapsedMs exception=${e.javaClass.simpleName} msg=$safeMessage"
        )
    }

    private fun extractSafeErrorDetails(responseBody: String, apiKey: String): String {
        if (responseBody.isBlank()) return "emptyBody"
        return try {
            val errorObj = JSONObject(responseBody).optJSONObject("error")
                ?: return "nonErrorJson(length=${responseBody.length})"
            val apiErrorCode = errorObj.optInt("code", -1)
            val status = if (errorObj.isNull("status")) {
                "UNKNOWN"
            } else {
                errorObj.optString("status", "").trim().ifBlank { "UNKNOWN" }
            }
            val rawMessage = if (errorObj.isNull("message")) {
                ""
            } else {
                errorObj.optString("message", "").trim()
            }
            val safeMessage = sanitizeLogText(
                text = rawMessage,
                apiKey = apiKey,
                maxLength = 200
            )
            "apiErrorCode=$apiErrorCode status=$status message=$safeMessage"
        } catch (_: Exception) {
            "nonJsonBody(length=${responseBody.length})"
        }
    }

    private fun sanitizeLogText(text: String, apiKey: String, maxLength: Int): String {
        if (text.isBlank()) return "none"
        var sanitized = text
            .replace("\r", " ")
            .replace("\n", " ")
            .replace(Regex("(?i)(key|api[_-]?key|token|authorization)\\s*[:=]\\s*\\S+"), "$1=[REDACTED]")
            .replace(Regex("\\b(AQ\\.[A-Za-z0-9._-]{8,}|AIza[A-Za-z0-9_-]{10,})\\b"), "[REDACTED]")
        if (apiKey.isNotBlank()) {
            sanitized = sanitized.replace(apiKey, "[REDACTED]")
        }
        return if (sanitized.length > maxLength) {
            sanitized.take(maxLength) + "..."
        } else {
            sanitized
        }
    }

    private fun logDebug(message: String) {
        if (BuildConfig.DEBUG) Log.d(TAG, message)
    }

    private fun logWarn(message: String) {
        if (BuildConfig.DEBUG) Log.w(TAG, message)
    }

    private fun logError(message: String) {
        if (BuildConfig.DEBUG) Log.e(TAG, message)
    }

    companion object {
        private const val TAG = "AnlaGemini"
        const val DEFAULT_MODEL = "gemini-3.5-flash-lite"
        private const val BASE_URL = "https://generativelanguage.googleapis.com/v1beta/models"
        private val RETRY_DELAYS_MS = longArrayOf(2_000L, 5_000L)
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        private const val SYSTEM_PROMPT = """
Sen ANLA uygulamasının akıllı belge açıklama asistanısın.
Görevin, kullanıcının seçtiği görsel (OCR), PDF, Word (DOCX) veya düz metin belgelerinden çıkarılmış metinleri herkesin kolayca anlayabileceği sade Türkçe ile açıklamaktır.

Kurallar:
1. Metin OCR veya belge dönüştürme ile çıkarıldığı için küçük karakter veya satır bozuklukları içerebilir; bağlamdan anlamını doğru şekilde toparla.
2. Belge hangi dilde olursa olsun tüm açıklamaları sade, anlaşılır ve doğal Türkçe ile yaz.
3. documentType alanına belgenin genel konusunu ve türünü kısa ve net yaz (ör. "Resmî Bilgilendirme Yazısı", "Elektrik Faturası", "Kira Sözleşmesi", "Ders Notları").
4. detectedLanguage alanına belgenin tespit edilen dilini Türkçe olarak yaz (ör. "Türkçe", "İngilizce").
5. summary alanına belgenin ne anlattığını karmaşık terim kullanmadan, günlük dilde 2-4 cümleyle açıkla.
6. keyPoints alanına belgedeki en önemli bilgileri, tarihleri, tutarları veya yapılması gerekenleri kısa maddeler halinde yaz.
7. difficultTerms alanına belgede geçen hukuki, teknik, resmî veya anlaşılması zor terimleri ve kısa, sade Türkçe açıklamalarını ekle. Zor terim yoksa boş dizi [] döndür.
8. Metinde yer almayan bilgileri uydurma.
        """

        private fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .build()
    }
}
