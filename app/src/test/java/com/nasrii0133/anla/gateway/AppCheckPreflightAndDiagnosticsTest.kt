package com.nasrii0133.anla.gateway

import com.nasrii0133.anla.security.AppSigningCertFingerprintReader
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class AppCheckPreflightAndDiagnosticsTest {

    private class FakeIntegrityServiceException(
        private val code: Int,
        message: String
    ) : Exception(message) {
        @Suppress("unused")
        fun getErrorCode(): Int = code
    }

    @Test
    fun jwtFormatValidator_rejectsDummyAndMalformedTokensAndAcceptsThreeSegmentJwt() {
        // Firebase SDK DefaultAppCheckTokenResult.DUMMY_TOKEN (base64 of {"error":"UNKNOWN_ERROR"})
        assertFalse(
            AppCheckTokenFormatValidator.isStructurallyValidJwt("eyJlcnJvciI6IlVOS05PV05fRVJST1IifQ==")
        )
        assertFalse(AppCheckTokenFormatValidator.isStructurallyValidJwt(null))
        assertFalse(AppCheckTokenFormatValidator.isStructurallyValidJwt(""))
        assertFalse(AppCheckTokenFormatValidator.isStructurallyValidJwt("   "))
        assertFalse(AppCheckTokenFormatValidator.isStructurallyValidJwt("a.b.c"))
        assertFalse(AppCheckTokenFormatValidator.isStructurallyValidJwt("headerOnly.payloadOnly"))
        assertFalse(AppCheckTokenFormatValidator.isStructurallyValidJwt("part1.part2.part3.part4"))
        assertFalse(AppCheckTokenFormatValidator.isStructurallyValidJwt("eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiIxMjM0NTYifQ.sig with space"))

        val validLikeJwt = "eyJhbGciOiJSUzI1NiIsInR5cCI6IkpXVCJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.SflKxwRJSMeKKF2QT4fwpMeJf36POk6yJV_adQssw5c"
        assertTrue(AppCheckTokenFormatValidator.isStructurallyValidJwt(validLikeJwt))
    }

    @Test
    fun errorClassifier_identifiesProviderMissingBackoffHttp403And400WithoutLeakingSecrets() {
        val noProvider = AppCheckErrorClassifier.classify(
            RuntimeException("No AppCheckProvider installed.")
        )
        assertEquals(AppCheckFailureReason.PROVIDER_NOT_INSTALLED, noProvider.reason)
        assertEquals("APP_CHECK_PROVIDER_NOT_INSTALLED", noProvider.diagnosticCode)
        assertEquals(GatewayErrorCategory.APP_CHECK_FAILED, noProvider.gatewayError.category)

        val backoff = AppCheckErrorClassifier.classify(
            RuntimeException("Too many attempts.")
        )
        assertEquals(AppCheckFailureReason.RETRY_BACKOFF_ACTIVE, backoff.reason)
        assertEquals("APP_CHECK_RETRY_BACKOFF_ACTIVE", backoff.diagnosticCode)
        assertEquals(GatewayErrorCategory.APP_CHECK_FAILED, backoff.gatewayError.category)

        val attestation403 = AppCheckErrorClassifier.classify(
            RuntimeException("Error returned from API. code: 403 body: App attestation failed.")
        )
        assertEquals(AppCheckFailureReason.ATTESTATION_REJECTED_403, attestation403.reason)
        assertEquals("APP_CHECK_HTTP_403_ATTESTATION_FAILED", attestation403.diagnosticCode)
        assertEquals(GatewayErrorCategory.APP_CHECK_FAILED, attestation403.gatewayError.category)

        val badReq400 = AppCheckErrorClassifier.classify(
            RuntimeException("Error returned from API. code: 400 body: https://firebaseappcheck.googleapis.com?key=AIzaFakeSecret123456")
        )
        assertEquals(AppCheckFailureReason.API_REQUEST_ERROR_4XX, badReq400.reason)
        assertEquals("APP_CHECK_HTTP_400", badReq400.diagnosticCode)
        assertEquals(GatewayErrorCategory.APP_CHECK_FAILED, badReq400.gatewayError.category)
        assertFalse(badReq400.gatewayError.userMessage.contains("https://"))
        assertFalse(badReq400.gatewayError.userMessage.contains("AIza"))
    }

    @Test
    fun errorClassifier_identifiesPlayIntegrityErrorCodesNetworkAndTimeout() {
        val fromMessage = AppCheckErrorClassifier.classify(
            RuntimeException("Integrity API error (-16): Cloud project number is invalid.")
        )
        assertEquals(AppCheckFailureReason.PLAY_INTEGRITY_ERROR, fromMessage.reason)
        assertEquals("PLAY_INTEGRITY_-16_CLOUD_PROJECT_NUMBER_IS_INVALID", fromMessage.diagnosticCode)
        assertEquals(GatewayErrorCategory.APP_CHECK_FAILED, fromMessage.gatewayError.category)

        val fromException = AppCheckErrorClassifier.classify(
            RuntimeException("wrapped", FakeIntegrityServiceException(-2, "Play Store not found"))
        )
        assertEquals(AppCheckFailureReason.PLAY_INTEGRITY_ERROR, fromException.reason)
        assertEquals("PLAY_INTEGRITY_-2_PLAY_STORE_NOT_FOUND", fromException.diagnosticCode)
        assertEquals(GatewayErrorCategory.APP_CHECK_FAILED, fromException.gatewayError.category)

        val offline = AppCheckErrorClassifier.classify(UnknownHostException("no dns"))
        assertEquals(AppCheckFailureReason.NETWORK_ERROR, offline.reason)
        assertEquals(GatewayErrorCategory.NETWORK_OFFLINE, offline.gatewayError.category)

        val ioErr = AppCheckErrorClassifier.classify(IOException("network reset"))
        assertEquals(GatewayErrorCategory.NETWORK_OFFLINE, ioErr.gatewayError.category)

        val timeout = AppCheckErrorClassifier.classify(SocketTimeoutException("read timed out"))
        assertEquals(AppCheckFailureReason.TIMEOUT, timeout.reason)
        assertEquals(GatewayErrorCategory.TIMEOUT, timeout.gatewayError.category)
        assertTrue(timeout.gatewayError.isAmbiguousTimeout)
        assertFalse(timeout.gatewayError.retryable)
    }

    @Test
    fun gatewayAndDiagnostics_surfaceAppCheckPreflightFailureInsteadOfUnauthenticated() = runBlocking {
        val preflightFailure = AppCheckErrorClassifier.classify(
            RuntimeException("Error returned from API. code: 403 body: App attestation failed.")
        )

        val mapped = FirebaseFunctionsErrorMapper.map(preflightFailure)
        assertEquals(GatewayErrorCategory.APP_CHECK_FAILED, mapped.category)
        assertTrue(mapped.userMessage.contains("APP_CHECK_HTTP_403_ATTESTATION_FAILED"))

        val gateway = FirebaseFunctionsSecureAnalysisGateway(
            transport = object : CallableTransport {
                override suspend fun call(
                    functionName: String,
                    payload: Map<String, Any>,
                    timeoutMillis: Long
                ): Any? {
                    throw preflightFailure
                }
            }
        )
        val runner = InternalGatewayDiagnosticsRunner(
            internalEnabled = true,
            isDebugBuild = false,
            appCheckProviderName = "PLAY_INTEGRITY",
            appCheckStatusProvider = { "PLAY_INTEGRITY (Kurulu)" },
            gatewayFactory = { gateway }
        )

        val snap = runner.createInitialSnapshot(
            currentUid = "s3fqPTF1Y3PjaE2VGkPz6tndDYz2",
            signingCertSha256 = "A1:97:36:E4"
        )
        assertEquals("PLAY_INTEGRITY (Kurulu)", snap.appCheckInstallStatus)
        assertEquals("A1:97:36:E4", snap.signingCertSha256)

        val result = runner.runQuotaAndAppCheckTest(isSignedIn = true)
        assertEquals(InternalDiagnosticOutcome.FAILURE, result.outcome)
        assertEquals("APP_CHECK_FAILED", result.categoryLabel)
        assertTrue(result.summary.contains("APP_CHECK_HTTP_403_ATTESTATION_FAILED"))
    }

    @Test
    fun signingCertFormatter_outputsColonSeparatedUppercaseSha256() {
        val formatted = AppSigningCertFingerprintReader.formatSha256("anla-cert".toByteArray(Charsets.UTF_8))
        assertEquals(95, formatted.length)
        assertTrue(formatted.matches(Regex("^([0-9A-F]{2}:){31}[0-9A-F]{2}$")))
    }
}
