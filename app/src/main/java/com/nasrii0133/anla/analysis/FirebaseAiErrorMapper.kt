package com.nasrii0133.anla.analysis

import com.google.firebase.ai.type.APINotConfiguredException
import com.google.firebase.ai.type.ContentBlockedException
import com.google.firebase.ai.type.FinishReason
import com.google.firebase.ai.type.FirebaseAIException
import com.google.firebase.ai.type.InvalidAPIKeyException
import com.google.firebase.ai.type.InvalidLocationException
import com.google.firebase.ai.type.InvalidStateException
import com.google.firebase.ai.type.PermissionMissingException
import com.google.firebase.ai.type.PromptBlockedException
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ResponseStoppedException
import com.google.firebase.ai.type.SerializationException
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ServiceConnectionHandshakeFailedException
import com.google.firebase.ai.type.ServiceDisabledException
import com.google.firebase.ai.type.UnsupportedUserLocationException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException

data class MappedAiError(
    val type: AnalysisErrorType,
    val userMessage: String,
    val category: String,
    val retryable: Boolean = false
)

object FirebaseAiErrorMapper {

    fun map(throwable: Throwable): MappedAiError {
        val rawMsgLower = buildChainMessage(throwable).lowercase()

        return when (throwable) {
            is QuotaExceededException -> MappedAiError(
                type = AnalysisErrorType.RATE_LIMITED,
                userMessage = "Yapay zekâ kullanım sınırına ulaşıldı. Lütfen biraz bekleyip tekrar dene.",
                category = "RATE_LIMITED",
                retryable = true
            )

            is RequestTimeoutException,
            is SocketTimeoutException,
            is InterruptedIOException -> MappedAiError(
                type = AnalysisErrorType.TIMEOUT,
                userMessage = "İstek zaman aşımına uğradı. Lütfen tekrar dene.",
                category = "TIMEOUT",
                retryable = false
            )

            is PromptBlockedException,
            is ContentBlockedException -> MappedAiError(
                type = AnalysisErrorType.SAFETY_BLOCKED,
                userMessage = "Belge içeriği güvenlik politikaları nedeniyle analiz edilemedi.",
                category = "SAFETY_BLOCKED",
                retryable = false
            )

            is ResponseStoppedException -> {
                val finishReason = throwable.response.candidates.firstOrNull()?.finishReason
                when (finishReason) {
                    FinishReason.MAX_TOKENS -> MappedAiError(
                        type = AnalysisErrorType.INVALID_RESPONSE,
                        userMessage = "Yapay zekâ yanıtı uzunluk sınırına ulaştığı için yarım kaldı. Daha kısa bir metinle tekrar dene.",
                        category = "MAX_TOKENS",
                        retryable = false
                    )

                    FinishReason.SAFETY,
                    FinishReason.BLOCKLIST,
                    FinishReason.PROHIBITED_CONTENT,
                    FinishReason.SPII -> MappedAiError(
                        type = AnalysisErrorType.SAFETY_BLOCKED,
                        userMessage = "Belge içeriği güvenlik politikaları nedeniyle analiz edilemedi.",
                        category = "SAFETY_BLOCKED",
                        retryable = false
                    )

                    FinishReason.RECITATION -> MappedAiError(
                        type = AnalysisErrorType.SAFETY_BLOCKED,
                        userMessage = "Belge içeriği alıntı veya telif kısıtlamaları nedeniyle analiz edilemedi.",
                        category = "RECITATION",
                        retryable = false
                    )

                    else -> MappedAiError(
                        type = AnalysisErrorType.INVALID_RESPONSE,
                        userMessage = "Belge içeriği analiz edilemedi. Lütfen tekrar dene.",
                        category = "RESPONSE_STOPPED",
                        retryable = false
                    )
                }
            }

            is ServiceDisabledException,
            is APINotConfiguredException,
            is InvalidAPIKeyException -> MappedAiError(
                type = AnalysisErrorType.CONFIGURATION_ERROR,
                userMessage = "Yapay zekâ hizmeti şu anda yapılandırılmış değil. Lütfen daha sonra tekrar dene.",
                category = "CONFIGURATION_ERROR",
                retryable = false
            )

            is PermissionMissingException,
            is ServiceConnectionHandshakeFailedException -> MappedAiError(
                type = AnalysisErrorType.APP_CHECK_FAILED,
                userMessage = "İstek doğrulanamadı. Lütfen daha sonra tekrar dene.",
                category = "APP_CHECK_OR_AUTH",
                retryable = false
            )

            is InvalidLocationException,
            is UnsupportedUserLocationException -> MappedAiError(
                type = AnalysisErrorType.CONFIGURATION_ERROR,
                userMessage = "Yapay zekâ hizmeti şu anda bulunduğun bölgede desteklenmiyor.",
                category = "UNSUPPORTED_LOCATION",
                retryable = false
            )

            is SerializationException -> MappedAiError(
                type = AnalysisErrorType.INVALID_RESPONSE,
                userMessage = "Yapay zekâ yanıtı işlenemedi. Lütfen tekrar dene.",
                category = "SERIALIZATION",
                retryable = false
            )

            is ServerException -> mapServerOrGenericMessage(rawMsgLower, defaultRetryable = true)

            is InvalidStateException -> MappedAiError(
                type = AnalysisErrorType.CONFIGURATION_ERROR,
                userMessage = "Yapay zekâ istemcisi geçerli bir durumda değil. Uygulamayı yeniden başlatıp tekrar dene.",
                category = "INVALID_STATE",
                retryable = false
            )

            is UnknownHostException,
            is ConnectException,
            is NoRouteToHostException -> MappedAiError(
                type = AnalysisErrorType.NO_INTERNET,
                userMessage = "İnternet bağlantını kontrol edip tekrar dene.",
                category = "NO_INTERNET",
                retryable = false
            )

            is SSLHandshakeException,
            is SSLException -> MappedAiError(
                type = AnalysisErrorType.SSL_ERROR,
                userMessage = "Güvenli bağlantı (SSL) kurulamadı. Cihaz tarih/saat ayarını ve ağ bağlantını kontrol et.",
                category = "SSL_ERROR",
                retryable = false
            )

            is IOException -> MappedAiError(
                type = AnalysisErrorType.NO_INTERNET,
                userMessage = "İnternet bağlantını kontrol edip tekrar dene.",
                category = "IO_ERROR",
                retryable = false
            )

            is FirebaseAIException -> mapServerOrGenericMessage(rawMsgLower, defaultRetryable = false)

            is IllegalStateException -> {
                if (rawMsgLower.contains("firebase") || rawMsgLower.contains("default firebaseapp")) {
                    MappedAiError(
                        type = AnalysisErrorType.CONFIGURATION_ERROR,
                        userMessage = "Firebase yapay zekâ servisi başlatılamadı.",
                        category = "FIREBASE_NOT_INITIALIZED",
                        retryable = false
                    )
                } else {
                    mapServerOrGenericMessage(rawMsgLower, defaultRetryable = false)
                }
            }

            else -> mapServerOrGenericMessage(rawMsgLower, defaultRetryable = false)
        }
    }

    internal fun mapMessageForTesting(lowerMessage: String, isServerError: Boolean = false): MappedAiError {
        return mapServerOrGenericMessage(lowerMessage.lowercase(), defaultRetryable = isServerError)
    }

    private fun mapServerOrGenericMessage(rawMsgLower: String, defaultRetryable: Boolean): MappedAiError {
        return when {
            containsAppCheckSignal(rawMsgLower) -> MappedAiError(
                type = AnalysisErrorType.APP_CHECK_FAILED,
                userMessage = "İstek doğrulanamadı. Lütfen daha sonra tekrar dene.",
                category = "APP_CHECK_FAILED",
                retryable = false
            )

            containsNetworkSignal(rawMsgLower) -> MappedAiError(
                type = AnalysisErrorType.NO_INTERNET,
                userMessage = "İnternet bağlantını kontrol edip tekrar dene.",
                category = "NO_INTERNET",
                retryable = false
            )

            containsTimeoutSignal(rawMsgLower) -> MappedAiError(
                type = AnalysisErrorType.TIMEOUT,
                userMessage = "İstek zaman aşımına uğradı. Lütfen tekrar dene.",
                category = "TIMEOUT",
                retryable = false
            )

            containsRateLimitSignal(rawMsgLower) -> MappedAiError(
                type = AnalysisErrorType.RATE_LIMITED,
                userMessage = "Yapay zekâ kullanım sınırına ulaşıldı. Lütfen biraz bekleyip tekrar dene.",
                category = "RATE_LIMITED",
                retryable = true
            )

            containsServiceDisabledSignal(rawMsgLower) -> MappedAiError(
                type = AnalysisErrorType.CONFIGURATION_ERROR,
                userMessage = "Yapay zekâ hizmeti şu anda etkin değil. Lütfen daha sonra tekrar dene.",
                category = "API_DISABLED",
                retryable = false
            )

            containsModelNotFoundSignal(rawMsgLower) -> MappedAiError(
                type = AnalysisErrorType.CONFIGURATION_ERROR,
                userMessage = "Yapay zekâ modeli şu anda kullanılamıyor.",
                category = "MODEL_NOT_FOUND",
                retryable = false
            )

            containsPayloadTooLargeSignal(rawMsgLower) -> MappedAiError(
                type = AnalysisErrorType.UNKNOWN,
                userMessage = "Gönderilen belge metni izin verilen boyutu aşıyor. Daha kısa bir bölümle tekrar dene.",
                category = "INPUT_TOO_LARGE",
                retryable = false
            )

            containsTransientServerSignal(rawMsgLower) || defaultRetryable -> MappedAiError(
                type = AnalysisErrorType.SERVER_ERROR,
                userMessage = "Yapay zekâ hizmetine şu anda ulaşılamıyor. Lütfen biraz sonra tekrar dene.",
                category = "SERVER_ERROR",
                retryable = true
            )

            else -> MappedAiError(
                type = AnalysisErrorType.UNKNOWN,
                userMessage = "Belge analizi sırasında geçici bir sorun oluştu.",
                category = "UNKNOWN",
                retryable = false
            )
        }
    }

    private fun containsAppCheckSignal(msg: String): Boolean {
        return msg.contains("app check") ||
            msg.contains("appcheck") ||
            msg.contains("attestation") ||
            msg.contains("play integrity") ||
            msg.contains("firebase-app-check") ||
            msg.contains("401") ||
            msg.contains("403") ||
            msg.contains("unauthenticated") ||
            msg.contains("permission_denied") ||
            msg.contains("permission denied")
    }

    private fun containsNetworkSignal(msg: String): Boolean {
        return msg.contains("unable to resolve host") ||
            msg.contains("unknownhost") ||
            msg.contains("no address associated") ||
            msg.contains("network is unreachable") ||
            msg.contains("failed to connect") ||
            msg.contains("connection refused") ||
            msg.contains("offline")
    }

    private fun containsTimeoutSignal(msg: String): Boolean {
        return msg.contains("timeout") || msg.contains("timed out") || msg.contains("deadline_exceeded")
    }

    private fun containsRateLimitSignal(msg: String): Boolean {
        return msg.contains("429") ||
            msg.contains("resource_exhausted") ||
            msg.contains("quota") ||
            msg.contains("rate limit")
    }

    private fun containsServiceDisabledSignal(msg: String): Boolean {
        return msg.contains("service_disabled") ||
            msg.contains("api has not been used") ||
            msg.contains("firebaseai.googleapis.com") ||
            msg.contains("not enabled")
    }

    private fun containsModelNotFoundSignal(msg: String): Boolean {
        return msg.contains("404") ||
            msg.contains("not found for api version") ||
            msg.contains("model is not found")
    }

    private fun containsPayloadTooLargeSignal(msg: String): Boolean {
        return msg.contains("413") ||
            msg.contains("request payload size exceeds") ||
            msg.contains("input token count exceeds")
    }

    private fun containsTransientServerSignal(msg: String): Boolean {
        return msg.contains("503") ||
            msg.contains("500") ||
            msg.contains("502") ||
            msg.contains("504") ||
            msg.contains("unavailable") ||
            msg.contains("overloaded") ||
            msg.contains("internal error")
    }

    private fun buildChainMessage(throwable: Throwable): String {
        val builder = StringBuilder()
        var current: Throwable? = throwable
        var depth = 0
        while (current != null && depth < 5) {
            current.message?.takeIf { it.isNotBlank() }?.let {
                if (builder.isNotEmpty()) builder.append(" | ")
                builder.append(it)
            }
            current = current.cause
            depth++
        }
        return builder.toString()
    }
}
