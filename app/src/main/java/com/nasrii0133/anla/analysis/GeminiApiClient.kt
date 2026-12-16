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

sealed interface GeminiRawCallResult {
    data class Success(val responseBody: String) : GeminiRawCallResult
    data class Failure(
        val type: AnalysisErrorType,
        val message: String,
        val cause: Throwable? = null
    ) : GeminiRawCallResult
}

class GeminiApiClient(
    private val model: String = GeminiDocumentAnalyzer.DEFAULT_MODEL,
    private val apiKeyProvider: () -> String = { BuildConfig.GEMINI_API_KEY },
    private val httpClient: OkHttpClient = defaultHttpClient()
) {

    suspend fun generateContent(
        requestBodyJson: String,
        operationName: String
    ): GeminiRawCallResult {
        val apiKey = apiKeyProvider().trim()
        if (apiKey.isBlank()) {
            logWarn("$operationName skipped: reason=MISSING_API_KEY")
            return GeminiRawCallResult.Failure(
                type = AnalysisErrorType.MISSING_API_KEY,
                message = "Gemini API anahtarı yapılandırılmamış."
            )
        }

        return withContext(Dispatchers.IO) {
            val endpoint = "$BASE_URL/$model:generateContent"
            val maxAttempts = RETRY_DELAYS_MS.size + 1

            for (attempt in 1..maxAttempts) {
                ensureActive()
                val startTimeMs = System.currentTimeMillis()
                logDebug(
                    "$operationName attempt $attempt/$maxAttempts started: " +
                        "model=$model payloadLength=${requestBodyJson.length}"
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
                            "$operationName attempt $attempt/$maxAttempts body read failed: " +
                                "httpCode=${rawResponse.code} elapsedMs=$elapsedMs " +
                                "exception=${rawResponse.bodyReadError.javaClass.simpleName}"
                        )
                    }

                    logDebug(
                        "$operationName attempt $attempt/$maxAttempts received: " +
                            "model=$model httpCode=${rawResponse.code} elapsedMs=$elapsedMs"
                    )

                    val responseBody = rawResponse.body
                    val outcome: GeminiRawCallResult? = when (rawResponse.code) {
                        in 200..299 -> GeminiRawCallResult.Success(responseBody)
                        429, 503 -> {
                            val details = extractSafeErrorDetails(responseBody, apiKey)
                            logWarn(
                                "$operationName attempt $attempt/$maxAttempts retryable HTTP error: " +
                                    "httpCode=${rawResponse.code} $details"
                            )
                            if (attempt < maxAttempts) {
                                retryDelayMs = RETRY_DELAYS_MS[attempt - 1]
                                null
                            } else if (rawResponse.code == 429) {
                                GeminiRawCallResult.Failure(
                                    type = AnalysisErrorType.RATE_LIMITED,
                                    message = "API kullanım sınırına ulaşıldı (HTTP 429). " +
                                        "$maxAttempts deneme yapıldı, lütfen biraz bekleyip tekrar deneyin."
                                )
                            } else {
                                GeminiRawCallResult.Failure(
                                    type = AnalysisErrorType.SERVER_ERROR,
                                    message = "Yapay zekâ servisi yoğunluk nedeniyle şu anda yanıt veremiyor (HTTP 503). " +
                                        "$maxAttempts deneme yapıldı, lütfen biraz sonra tekrar deneyin."
                                )
                            }
                        }
                        400 -> {
                            logError(
                                "$operationName attempt $attempt/$maxAttempts HTTP 400: " +
                                    extractSafeErrorDetails(responseBody, apiKey)
                            )
                            GeminiRawCallResult.Failure(
                                type = AnalysisErrorType.UNKNOWN,
                                message = "İstek sunucu tarafından kabul edilmedi (HTTP 400)."
                            )
                        }
                        401, 403 -> {
                            logError(
                                "$operationName attempt $attempt/$maxAttempts HTTP auth error: " +
                                    "httpCode=${rawResponse.code} ${extractSafeErrorDetails(responseBody, apiKey)}"
                            )
                            GeminiRawCallResult.Failure(
                                type = AnalysisErrorType.MISSING_API_KEY,
                                message = "API anahtarı geçersiz veya yetkisiz (HTTP ${rawResponse.code})."
                            )
                        }
                        408, 504 -> {
                            logWarn(
                                "$operationName attempt $attempt/$maxAttempts HTTP timeout: " +
                                    "httpCode=${rawResponse.code}"
                            )
                            GeminiRawCallResult.Failure(
                                type = AnalysisErrorType.TIMEOUT,
                                message = "Sunucu yanıt süresi doldu (HTTP ${rawResponse.code}). Lütfen tekrar deneyin."
                            )
                        }
                        in 500..599 -> {
                            logError(
                                "$operationName attempt $attempt/$maxAttempts HTTP server error: " +
                                    "httpCode=${rawResponse.code} ${extractSafeErrorDetails(responseBody, apiKey)}"
                            )
                            GeminiRawCallResult.Failure(
                                type = AnalysisErrorType.SERVER_ERROR,
                                message = "Yapay zekâ servisi şu anda geçici olarak yanıt veremiyor (HTTP ${rawResponse.code})."
                            )
                        }
                        else -> {
                            logError(
                                "$operationName attempt $attempt/$maxAttempts unexpected HTTP error: " +
                                    "httpCode=${rawResponse.code}"
                            )
                            GeminiRawCallResult.Failure(
                                type = AnalysisErrorType.UNKNOWN,
                                message = "Yapay zekâ isteği başarısız oldu (HTTP ${rawResponse.code})."
                            )
                        }
                    }

                    if (outcome != null) {
                        return@withContext outcome
                    }
                } catch (e: CancellationException) {
                    logDebug("$operationName attempt $attempt/$maxAttempts cancelled")
                    throw e
                } catch (e: SocketTimeoutException) {
                    logException(operationName, "TIMEOUT", attempt, maxAttempts, e, startTimeMs, apiKey)
                    return@withContext GeminiRawCallResult.Failure(
                        type = AnalysisErrorType.TIMEOUT,
                        message = "Bağlantı zaman aşımına uğradı. Lütfen tekrar deneyin.",
                        cause = e
                    )
                } catch (e: InterruptedIOException) {
                    logException(operationName, "TIMEOUT", attempt, maxAttempts, e, startTimeMs, apiKey)
                    return@withContext GeminiRawCallResult.Failure(
                        type = AnalysisErrorType.TIMEOUT,
                        message = "İstek zaman aşımına uğradı. Lütfen tekrar deneyin.",
                        cause = e
                    )
                } catch (e: UnknownHostException) {
                    logException(operationName, "NO_INTERNET", attempt, maxAttempts, e, startTimeMs, apiKey)
                    return@withContext GeminiRawCallResult.Failure(
                        type = AnalysisErrorType.NO_INTERNET,
                        message = "İnternet bağlantısı bulunamadı. Bağlantınızı kontrol edip tekrar deneyin.",
                        cause = e
                    )
                } catch (e: ConnectException) {
                    logException(operationName, "NO_INTERNET", attempt, maxAttempts, e, startTimeMs, apiKey)
                    return@withContext GeminiRawCallResult.Failure(
                        type = AnalysisErrorType.NO_INTERNET,
                        message = "Sunucuya bağlanılamadı. İnternet bağlantınızı kontrol edin.",
                        cause = e
                    )
                } catch (e: NoRouteToHostException) {
                    logException(operationName, "NO_INTERNET", attempt, maxAttempts, e, startTimeMs, apiKey)
                    return@withContext GeminiRawCallResult.Failure(
                        type = AnalysisErrorType.NO_INTERNET,
                        message = "Ağ bağlantısına ulaşılamıyor. İnternet bağlantınızı kontrol edin.",
                        cause = e
                    )
                } catch (e: SSLHandshakeException) {
                    logException(operationName, "SSL_ERROR", attempt, maxAttempts, e, startTimeMs, apiKey)
                    return@withContext GeminiRawCallResult.Failure(
                        type = AnalysisErrorType.SSL_ERROR,
                        message = "Güvenli bağlantı (SSL) kurulamadı. Cihaz tarih/saat ayarını ve ağ bağlantınızı kontrol edin.",
                        cause = e
                    )
                } catch (e: SSLException) {
                    logException(operationName, "SSL_ERROR", attempt, maxAttempts, e, startTimeMs, apiKey)
                    return@withContext GeminiRawCallResult.Failure(
                        type = AnalysisErrorType.SSL_ERROR,
                        message = "Güvenli bağlantı sırasında bir sertifika veya şifreleme hatası oluştu. Lütfen tekrar deneyin.",
                        cause = e
                    )
                } catch (e: IOException) {
                    logException(operationName, "IO_ERROR", attempt, maxAttempts, e, startTimeMs, apiKey)
                    return@withContext GeminiRawCallResult.Failure(
                        type = AnalysisErrorType.NO_INTERNET,
                        message = "Ağ bağlantısı sırasında bir sorun oluştu. Lütfen tekrar deneyin.",
                        cause = e
                    )
                } catch (e: Exception) {
                    logException(operationName, "UNKNOWN", attempt, maxAttempts, e, startTimeMs, apiKey)
                    return@withContext GeminiRawCallResult.Failure(
                        type = AnalysisErrorType.UNKNOWN,
                        message = "Yapay zekâ isteği sırasında beklenmeyen bir hata oluştu.",
                        cause = e
                    )
                }

                val waitMs = retryDelayMs
                if (waitMs != null) {
                    ensureActive()
                    logWarn(
                        "$operationName attempt $attempt/$maxAttempts retry scheduled: " +
                            "nextAttempt=${attempt + 1}/$maxAttempts waitMs=$waitMs"
                    )
                    delay(waitMs)
                }
            }

            GeminiRawCallResult.Failure(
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

    private fun logException(
        operationName: String,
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
            "$operationName attempt $attempt/$maxAttempts failed: category=$category model=$model " +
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
            val safeMessage = sanitizeLogText(rawMessage, apiKey, maxLength = 180)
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
        private const val TAG = "AnlaGeminiClient"
        private const val BASE_URL = "https://generativelanguage.googleapis.com/v1beta/models"
        private val RETRY_DELAYS_MS = longArrayOf(2_000L, 5_000L)
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        private fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .build()
    }
}
