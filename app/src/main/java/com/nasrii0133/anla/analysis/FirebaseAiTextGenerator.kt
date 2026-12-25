package com.nasrii0133.anla.analysis

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.RequestOptions
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.nasrii0133.anla.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

data class AiGenerationRequest(
    val operationName: String,
    val systemInstruction: String,
    val userPrompt: String,
    val responseSchema: Schema? = null,
    val responseMimeType: String = "application/json",
    val modelName: String = GeminiDocumentAnalyzer.DEFAULT_MODEL
)

sealed interface AiGenerationResult {
    data class Success(
        val text: String,
        val finishReason: String? = null,
        val promptBlockReason: String? = null
    ) : AiGenerationResult

    data class Failure(
        val type: AnalysisErrorType,
        val message: String,
        val cause: Throwable? = null
    ) : AiGenerationResult
}

interface AiTextGenerator {
    suspend fun generate(request: AiGenerationRequest): AiGenerationResult
}

/**
 * Firebase AI Logic (Gemini Developer API - Firebase yönetilen proxy) istemcisi.
 * İstemci tarafında Gemini API anahtarı saklamaz ve eski doğrudan HTTP yoluna geri düşmez.
 */
class FirebaseAiTextGenerator(
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    private val retryDelaysMs: LongArray = DEFAULT_RETRY_DELAYS_MS
) : AiTextGenerator {

    private val modelCache = ConcurrentHashMap<String, GenerativeModel>()

    override suspend fun generate(request: AiGenerationRequest): AiGenerationResult {
        return withContext(Dispatchers.IO) {
            val maxAttempts = retryDelaysMs.size + 1

            for (attempt in 1..maxAttempts) {
                ensureActive()
                val startTimeMs = System.currentTimeMillis()
                logDebug(
                    "${request.operationName} attempt $attempt/$maxAttempts started: " +
                        "model=${request.modelName} promptLength=${request.userPrompt.length}"
                )

                var retryDelayMs: Long = 0L

                try {
                    val model = getOrCreateModel(request)
                    val response = model.generateContent(request.userPrompt)
                    ensureActive()

                    val elapsedMs = System.currentTimeMillis() - startTimeMs
                    val firstCandidate = response.candidates.firstOrNull()
                    val finishReason = firstCandidate?.finishReason?.name
                    val blockReason = response.promptFeedback?.blockReason?.name
                    val text = response.text.orEmpty().trim()

                    logDebug(
                        "${request.operationName} attempt $attempt/$maxAttempts completed: " +
                            "model=${request.modelName} elapsedMs=$elapsedMs " +
                            "finishReason=${finishReason ?: "NONE"} textLength=${text.length}"
                    )

                    return@withContext AiGenerationResult.Success(
                        text = text,
                        finishReason = finishReason,
                        promptBlockReason = blockReason
                    )
                } catch (e: CancellationException) {
                    logDebug("${request.operationName} attempt $attempt/$maxAttempts cancelled")
                    throw e
                } catch (e: Throwable) {
                    val elapsedMs = System.currentTimeMillis() - startTimeMs
                    val mapped = FirebaseAiErrorMapper.map(e)
                    logError(
                        "${request.operationName} attempt $attempt/$maxAttempts failed: " +
                            "category=${mapped.category} model=${request.modelName} " +
                            "elapsedMs=$elapsedMs exception=${e.javaClass.simpleName}"
                    )

                    if (mapped.retryable && attempt < maxAttempts) {
                        retryDelayMs = retryDelaysMs[attempt - 1]
                    } else {
                        return@withContext AiGenerationResult.Failure(
                            type = mapped.type,
                            message = mapped.userMessage,
                            cause = e
                        )
                    }
                }

                val waitMs = retryDelayMs
                ensureActive()
                logWarn(
                    "${request.operationName} attempt $attempt/$maxAttempts retry scheduled: " +
                        "nextAttempt=${attempt + 1}/$maxAttempts waitMs=$waitMs"
                )
                delay(waitMs)
            }

            AiGenerationResult.Failure(
                type = AnalysisErrorType.SERVER_ERROR,
                message = "Yapay zekâ hizmetine şu anda ulaşılamıyor. Lütfen biraz sonra tekrar dene."
            )
        }
    }

    private fun getOrCreateModel(request: AiGenerationRequest): GenerativeModel {
        // FirebaseApp başlatılmamışsa güvenli şekilde IllegalStateException üretir ve mapper tarafından yakalanır.
        FirebaseApp.getInstance()
        val cacheKey = "${request.operationName}|${request.modelName}|${request.responseMimeType}"
        return modelCache.computeIfAbsent(cacheKey) {
            val config = generationConfig {
                responseMimeType = request.responseMimeType
                if (request.responseSchema != null) {
                    responseSchema = request.responseSchema
                }
            }
            val systemContent = content {
                text(request.systemInstruction)
            }
            Firebase.ai(backend = GenerativeBackend.googleAI()).generativeModel(
                modelName = request.modelName,
                generationConfig = config,
                systemInstruction = systemContent,
                requestOptions = RequestOptions(timeoutMs)
            )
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
        private const val TAG = "AnlaFirebaseAI"
        const val DEFAULT_TIMEOUT_MS: Long = 45_000L
        val DEFAULT_RETRY_DELAYS_MS: LongArray = longArrayOf(2_000L, 5_000L)
    }
}
