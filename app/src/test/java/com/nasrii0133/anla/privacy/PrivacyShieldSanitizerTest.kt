package com.nasrii0133.anla.privacy

import com.nasrii0133.anla.analysis.AnalysisOutcome
import com.nasrii0133.anla.analysis.GeminiDocumentAnalyzer
import com.nasrii0133.anla.compare.DocumentComparisonOutcome
import com.nasrii0133.anla.compare.DocumentComparisonService
import com.nasrii0133.anla.gateway.CallableTransport
import com.nasrii0133.anla.gateway.FirebaseFunctionsSecureAnalysisGateway
import com.nasrii0133.anla.gateway.GatewayOperationType
import com.nasrii0133.anla.gateway.OperationId
import com.nasrii0133.anla.gateway.RemoteQuotaSnapshot
import com.nasrii0133.anla.gateway.SecureAnalysisGateway
import com.nasrii0133.anla.gateway.SecureAnalysisRequest
import com.nasrii0133.anla.gateway.SecureAnalysisResult
import com.nasrii0133.anla.rag.DocumentQaService
import com.nasrii0133.anla.rag.RagAnswerOutcome
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivacyShieldSanitizerTest {

    // Sentetik, checksum geçerli TCKN (gerçek kişiye ait değildir): 10000000146
    private val syntheticValidTckn = "10000000146"
    // Sentetik, Luhn geçerli test kart numarası (standart Stripe/ISO test örneği)
    private val syntheticLuhnCard = "4111 1111 1111 1111"
    // Sentetik TR IBAN
    private val syntheticTrIban = "TR33 0006 1005 1978 6457 8413 26"
    // Sentetik DE IBAN (MOD-97 geçerli standart örnek)
    private val syntheticDeIban = "DE89 3704 0044 0532 0130 00"
    // Sentetik anahtar biçimleri (gerçek anahtar değildir)
    private val syntheticGoogleKey = "AIza" + "0123456789abcdefghij0123456789abcde"
    private val syntheticJwt = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJ0ZXN0MTIzNDUifQ.c2lnbmF0dXJlMTIzNDU"

    @Test
    fun sanitizer_masksAllTenSensitiveCategoriesDeterministically() {
        val raw = """
            T.C. Kimlik No: $syntheticValidTckn
            Telefon: +90 555 123 45 67 ve 0212 333 44 55
            E-posta: test.kullanici@ornek.invalid
            IBAN: $syntheticTrIban ve $syntheticDeIban
            Kart: $syntheticLuhnCard
            Adres: Ataturk Mahallesi Cumhuriyet Caddesi No: 14 Daire: 5
            Pasaport No: U12345678
            Vergi Kimlik No: 1234567890
            Epikriz ve tanı kodu: ICD-10 J06.9, kan grubu 0 Rh+
            Anahtarlar: $syntheticGoogleKey Bearer $syntheticJwt password=SuperSecret123
        """.trimIndent()

        val result = PrivacyShieldSanitizer.sanitize(raw)

        assertTrue(result.wasRedacted)
        assertTrue(result.redactionCount >= 12)
        assertTrue(result.containsHealthSensitivity)

        assertFalse(result.sanitizedText.contains(syntheticValidTckn))
        assertFalse(result.sanitizedText.contains("555 123 45 67"))
        assertFalse(result.sanitizedText.contains("0212 333 44 55"))
        assertFalse(result.sanitizedText.contains("test.kullanici@ornek.invalid"))
        assertFalse(result.sanitizedText.contains("TR33"))
        assertFalse(result.sanitizedText.contains("DE89"))
        assertFalse(result.sanitizedText.contains("4111"))
        assertFalse(result.sanitizedText.contains("Cumhuriyet Caddesi"))
        assertFalse(result.sanitizedText.contains("U12345678"))
        assertFalse(result.sanitizedText.contains("1234567890"))
        assertFalse(result.sanitizedText.contains(syntheticGoogleKey))
        assertFalse(result.sanitizedText.contains("SuperSecret123"))

        assertTrue(result.sanitizedText.contains("[MASKED_TCKN]"))
        assertTrue(result.sanitizedText.contains("[MASKED_PHONE]"))
        assertTrue(result.sanitizedText.contains("[MASKED_EMAIL]"))
        assertTrue(result.sanitizedText.contains("[MASKED_IBAN]"))
        assertTrue(result.sanitizedText.contains("[MASKED_CARD]"))
        assertTrue(result.sanitizedText.contains("[MASKED_ADDRESS]"))
        assertTrue(result.sanitizedText.contains("[MASKED_PASSPORT_OR_ID]"))
        assertTrue(result.sanitizedText.contains("[MASKED_TAX_ID]"))
        assertTrue(result.sanitizedText.contains("[MASKED_SECRET]"))

        val notice = result.buildUserNotice()
        assertNotNull(notice)
        assertTrue(notice!!.contains("Gizlilik Kalkanı"))
        assertTrue(notice.contains("sağlık verisi"))
        // Bildirim hiçbir zaman ham PII sızdırmamalı
        assertFalse(notice.contains(syntheticValidTckn))
        assertFalse(notice.contains("test.kullanici@ornek.invalid"))

        // Determinizm: aynı giriş her zaman birebir aynı sonucu üretir
        assertEquals(result, PrivacyShieldSanitizer.sanitize(raw))
    }

    @Test
    fun sanitizer_avoidsFalsePositivesOnNormalContractDatesAmountsAndNonChecksumNumbers() {
        val cleanContract = """
            Kira Sözleşmesi — Madde 4
            Aylık kira bedeli 18.500 TL'dir. Ödeme tarihi her ayın 15.05.2026 günüdür.
            Fatura takip numarası: 12345678900 (geçersiz TCKN checksum).
            Kargo barkod numarası: 1234 5678 9012 3456 (geçersiz Luhn).
            Sözleşme süresi 12 ay olup taraflarca yazılı fesih bildirimi 30 gün önceden yapılır.
        """.trimIndent()

        val result = PrivacyShieldSanitizer.sanitize(cleanContract)

        assertFalse("Normal sözleşme metninde yanlış pozitif maskeleme olmamalı", result.wasRedacted)
        assertEquals(0, result.redactionCount)
        assertFalse(result.containsHealthSensitivity)
        assertEquals(cleanContract, result.sanitizedText)
        assertNull(result.buildUserNotice())
    }

    @Test
    fun outboundPipelines_maskPiiBeforeReachingServerGatewayAndCallableTransport() = runBlocking {
        val capturedPayloadsText = mutableListOf<String>()
        val fakeGateway = object : SecureAnalysisGateway {
            override suspend fun analyzeDocument(request: SecureAnalysisRequest): SecureAnalysisResult {
                capturedPayloadsText.add(
                    listOfNotNull(request.text, request.secondaryText, request.question).joinToString("\n")
                )
                val plainText = when (request.operationType) {
                    GatewayOperationType.DOCUMENT_RAG -> "Ödeme bilgileri gizlilik kalkanı ile maskelenmiştir."
                    GatewayOperationType.DOCUMENT_COMPARE -> "İki belge arasında ödeme hesabı ve koşullarda farklar bulunmaktadır."
                    GatewayOperationType.DOCUMENT_ANALYSIS -> "Belge özeti güvenli biçimde oluşturuldu."
                }
                return SecureAnalysisResult.Success(
                    operationId = request.operationId,
                    structuredJson = plainText,
                    documentFingerprint = "a".repeat(64),
                    provider = "TEST_GATEWAY",
                    model = "gemini-3.5-flash-lite",
                    quotaSnapshot = RemoteQuotaSnapshot(userId = "uid_pii_test")
                )
            }

            override suspend fun getQuotaStatus(): RemoteQuotaSnapshot =
                RemoteQuotaSnapshot(userId = "uid_pii_test")
        }

        val sensitiveDoc = "Kiracı TCKN $syntheticValidTckn, e-posta kiraci@ornek.invalid, IBAN $syntheticTrIban."

        // 1. GeminiDocumentAnalyzer
        val analysisOutcome = GeminiDocumentAnalyzer(gateway = fakeGateway).analyze(sensitiveDoc)
        assertTrue(analysisOutcome is AnalysisOutcome.Success)
        assertTrue((analysisOutcome as AnalysisOutcome.Success).result.notice.orEmpty().contains("Gizlilik Kalkanı"))

        // 2. DocumentQaService (RAG)
        val ragOutcome = DocumentQaService(gateway = fakeGateway)
            .askQuestion(sensitiveDoc, "kiraci@ornek.invalid adresine ödeme ne zaman?")
        assertTrue(ragOutcome is RagAnswerOutcome.Success)

        // 3. DocumentComparisonService
        val cmpOutcome = DocumentComparisonService(gateway = fakeGateway)
            .compare(sensitiveDoc, "Yeni sözleşme IBAN: $syntheticDeIban")
        assertTrue(cmpOutcome is DocumentComparisonOutcome.Success)
        assertTrue((cmpOutcome as DocumentComparisonOutcome.Success).result.notice.orEmpty().contains("Gizlilik Kalkanı"))

        assertEquals(3, capturedPayloadsText.size)
        for (prompt in capturedPayloadsText) {
            assertFalse("Ham TCKN AI'ya gitmemeli", prompt.contains(syntheticValidTckn))
            assertFalse("Ham e-posta AI'ya gitmemeli", prompt.contains("kiraci@ornek.invalid"))
            assertFalse("Ham TR IBAN AI'ya gitmemeli", prompt.contains("TR33"))
            assertFalse("Ham DE IBAN AI'ya gitmemeli", prompt.contains("DE89"))
        }

        // 4. FirebaseFunctionsSecureAnalysisGateway (savunma katmanı)
        val capturedPayloads = mutableListOf<Map<String, Any>>()
        val gateway = FirebaseFunctionsSecureAnalysisGateway(
            transport = object : CallableTransport {
                override suspend fun call(
                    functionName: String,
                    payload: Map<String, Any>,
                    timeoutMillis: Long
                ): Any? {
                    capturedPayloads.add(payload)
                    return null
                }
            }
        )
        gateway.analyzeDocument(
            SecureAnalysisRequest(
                operationId = OperationId.generate("g8pii"),
                operationType = GatewayOperationType.DOCUMENT_ANALYSIS,
                text = sensitiveDoc
            )
        )
        val sentText = capturedPayloads.single()["text"] as String
        assertFalse(sentText.contains(syntheticValidTckn))
        assertFalse(sentText.contains("kiraci@ornek.invalid"))
        assertTrue(sentText.contains("[MASKED_TCKN]"))
        assertTrue(sentText.contains("[MASKED_EMAIL]"))
        assertTrue(sentText.contains("[MASKED_IBAN]"))
    }
}
