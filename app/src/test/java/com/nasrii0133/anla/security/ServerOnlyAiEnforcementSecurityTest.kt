package com.nasrii0133.anla.security

import com.nasrii0133.anla.analysis.AnalysisErrorType
import com.nasrii0133.anla.analysis.AnalysisOutcome
import com.nasrii0133.anla.analysis.GeminiDocumentAnalyzer
import com.nasrii0133.anla.compare.DocumentComparisonOutcome
import com.nasrii0133.anla.compare.DocumentComparisonService
import com.nasrii0133.anla.gateway.AiGatewayMode
import com.nasrii0133.anla.gateway.AiGatewayModeResolver
import com.nasrii0133.anla.gateway.AnlaGatewayProvider
import com.nasrii0133.anla.gateway.FirebaseFunctionsSecureAnalysisGateway
import com.nasrii0133.anla.gateway.GatewayCallableMapper
import com.nasrii0133.anla.gateway.GatewayEndpointConfig
import com.nasrii0133.anla.gateway.GatewayError
import com.nasrii0133.anla.gateway.GatewayErrorCategory
import com.nasrii0133.anla.gateway.GatewayOperationType
import com.nasrii0133.anla.gateway.OperationId
import com.nasrii0133.anla.gateway.RemoteQuotaSnapshot
import com.nasrii0133.anla.gateway.SecureAnalysisGateway
import com.nasrii0133.anla.gateway.SecureAnalysisRequest
import com.nasrii0133.anla.gateway.SecureAnalysisResult
import com.nasrii0133.anla.gateway.UnconfiguredServerAnalysisGateway
import com.nasrii0133.anla.rag.DocumentQaService
import com.nasrii0133.anla.rag.RagAnswerOutcome
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * GATE 11 kalıcı mimari güvenlik ve server-only AI zorlama regresyon testleri.
 *
 * Hem kaynak kod / Gradle bağımlılık grafiklerini hem de çalışma zamanı fail-closed
 * davranışını birlikte doğrular.
 */
class ServerOnlyAiEnforcementSecurityTest {

    private fun locateRepoRoot(): File {
        var cursor: File? = File(System.getProperty("user.dir") ?: ".")
        repeat(6) {
            val dir = cursor ?: return@repeat
            if (File(dir, "settings.gradle.kts").exists() && File(dir, "app/build.gradle.kts").exists()) {
                return dir
            }
            cursor = dir.parentFile
        }
        throw IllegalStateException("ANLA repository root bulunamadı (user.dir=${System.getProperty("user.dir")})")
    }

    private fun collectAndroidProductionSourceFiles(repoRoot: File): List<File> {
        val dirs = listOf(
            File(repoRoot, "app/src/main/java"),
            File(repoRoot, "app/src/debug/java"),
            File(repoRoot, "app/src/release/java")
        )
        return dirs
            .filter { it.exists() }
            .flatMap { dir ->
                dir.walkTopDown()
                    .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
                    .toList()
            }
    }

    @Test
    fun androidProductionSources_containZeroLegacyAiSdksDirectEndpointsOrSecrets() {
        val repoRoot = locateRepoRoot()
        val files = collectAndroidProductionSourceFiles(repoRoot)
        assertTrue("Android kaynak dosyaları taranmalı", files.size >= 40)

        val forbiddenPatterns = listOf(
            "FIREBASE_AI_IMPORT" to Regex("""com\.google\.firebase\.ai\b"""),
            "FIREBASE_VERTEXAI_IMPORT" to Regex("""com\.google\.firebase\.vertexai\b"""),
            "GOOGLE_AI_CLIENT_SDK" to Regex("""com\.google\.ai\.client\.generativeai\b"""),
            "FIREBASE_AI_CALL" to Regex("""Firebase\.ai\s*\("""),
            "GENERATIVE_MODEL_TYPE" to Regex("""\bGenerativeModel\b"""),
            "VERTEX_AI_TYPE" to Regex("""\bVertexAI\b"""),
            "LEGACY_GENERATOR_CLASS" to Regex("""\bFirebaseAiTextGenerator\b"""),
            "LEGACY_ERROR_MAPPER_CLASS" to Regex("""\bFirebaseAiErrorMapper\b"""),
            "LEGACY_CLIENT_MODE" to Regex("""\bLEGACY_CLIENT\b"""),
            "PROD_FAKE_GATEWAY" to Regex("""\bFakeSecureAnalysisGateway\b"""),
            "DIRECT_GEMINI_ENDPOINT" to Regex("""generativelanguage\.googleapis\.com""", RegexOption.IGNORE_CASE),
            "DIRECT_FIREBASE_AI_ENDPOINT" to Regex("""firebaseai\.googleapis\.com""", RegexOption.IGNORE_CASE),
            "DIRECT_VERTEX_ENDPOINT" to Regex("""aiplatform\.googleapis\.com""", RegexOption.IGNORE_CASE),
            "GEMINI_API_KEY_LITERAL" to Regex("""\bGEMINI_API_KEY\b"""),
            "GOOGLE_API_KEY_SECRET" to Regex("""AIzaSy[0-9A-Za-z_-]{20,}"""),
            "LEGACY_GEMINI_KEY_PREFIX" to Regex("""AQ\.Ab8RN6"""),
            "PRIVATE_KEY_BLOCK" to Regex("""BEGIN (RSA |EC )?PRIVATE KEY"""),
            "DIRECT_HTTP_CLIENT" to Regex("""\b(HttpURLConnection|OkHttpClient|Retrofit)\b""")
        )

        val violations = mutableListOf<String>()
        for (file in files) {
            val relPath = file.relativeTo(repoRoot).path.replace('\\', '/')
            val content = file.readText(Charsets.UTF_8)
            for ((ruleName, regex) in forbiddenPatterns) {
                if (regex.containsMatchIn(content)) {
                    violations.add("$ruleName -> $relPath")
                }
            }
        }

        assertTrue(
            "Android üretim kaynaklarında yasaklı legacy AI / secret / doğrudan HTTP erişimi bulundu:\n" +
                violations.joinToString("\n"),
            violations.isEmpty()
        )
    }

    @Test
    fun gradleConfiguration_excludesLegacyClientAiDependenciesAndPreservesServerGatewayStack() {
        val repoRoot = locateRepoRoot()
        val appGradle = File(repoRoot, "app/build.gradle.kts").readText(Charsets.UTF_8)
        val versionCatalog = File(repoRoot, "gradle/libs.versions.toml").readText(Charsets.UTF_8)

        val forbiddenDepPatterns = listOf(
            Regex("""firebase\.ai\b"""),
            Regex("""firebase-ai\b"""),
            Regex("""firebase-vertexai\b"""),
            Regex("""firebase\.vertexai\b"""),
            Regex("""generativeai\b""")
        )

        for (pattern in forbiddenDepPatterns) {
            assertFalse(
                "app/build.gradle.kts legacy AI bağımlılığı içermemeli: $pattern",
                pattern.containsMatchIn(appGradle)
            )
            assertFalse(
                "gradle/libs.versions.toml legacy AI bağımlılığı içermemeli: $pattern",
                pattern.containsMatchIn(versionCatalog)
            )
        }

        // Zorunlu güvenli sunucu gateway bileşenleri korunmalı
        assertTrue(appGradle.contains("implementation(libs.firebase.auth)"))
        assertTrue(appGradle.contains("implementation(libs.firebase.functions)"))
        assertTrue(appGradle.contains("implementation(libs.firebase.appcheck)"))
        assertTrue(appGradle.contains("releaseImplementation(libs.firebase.appcheck.playintegrity)"))
    }

    @Test
    fun viewModel_wiresAllAiServicesThroughAnlaGatewayProviderOnly() {
        val repoRoot = locateRepoRoot()
        val vmSource = File(
            repoRoot,
            "app/src/main/java/com/nasrii0133/anla/viewmodel/AnlaAppViewModel.kt"
        ).readText(Charsets.UTF_8)

        assertTrue(vmSource.contains("AnlaGatewayProvider.createDefaultGateway()"))
        assertTrue(vmSource.contains("GeminiDocumentAnalyzer(gateway = secureAnalysisGateway)"))
        assertTrue(vmSource.contains("DocumentQaService(gateway = secureAnalysisGateway)"))
        assertTrue(vmSource.contains("DocumentComparisonService(gateway = secureAnalysisGateway)"))
        assertFalse(vmSource.contains("FirebaseAiTextGenerator"))
        assertFalse(vmSource.contains("FakeSecureAnalysisGateway"))
    }

    @Test
    fun gatewayModesAndProvider_enforceServerOnlyAndFailClosedWithoutLegacyFallback() = runBlocking {
        // AiGatewayMode enum'unda LEGACY_CLIENT bulunmamalı
        assertEquals(
            setOf(AiGatewayMode.DISABLED, AiGatewayMode.EMULATOR, AiGatewayMode.PRODUCTION_SERVER),
            AiGatewayMode.entries.toSet()
        )

        // Varsayılan (normal) hem debug hem release derlemelerde gateway fail-closed DISABLED olmalı
        for (debugFlag in listOf(false, true)) {
            val cfg = AnlaGatewayProvider.resolveDefaultEndpointConfig(
                isDebugBuild = debugFlag,
                internalServerGatewayEnabled = false
            )
            assertEquals(AiGatewayMode.DISABLED, cfg.mode)
            assertNull(cfg.emulatorHost)
            val gw = AnlaGatewayProvider.createDefaultGateway(
                isDebugBuild = debugFlag,
                internalServerGatewayEnabled = false
            )
            assertTrue(gw is UnconfiguredServerAnalysisGateway)
        }

        // Release derlemesinde EMULATOR isteği kesinlikle DISABLED + UnconfiguredServerAnalysisGateway olur
        val releaseEmulatorCfg = AiGatewayModeResolver.resolveSafeConfig(
            requestedMode = AiGatewayMode.EMULATOR,
            isDebugBuild = false,
            productionServerEnabled = true
        )
        assertEquals(AiGatewayMode.DISABLED, releaseEmulatorCfg.mode)
        assertTrue(
            AnlaGatewayProvider.createForConfig(
                GatewayEndpointConfig(
                    mode = AiGatewayMode.EMULATOR,
                    emulatorHost = "10.0.2.2",
                    emulatorPort = 5001
                ),
                isDebugBuild = false
            ) is UnconfiguredServerAnalysisGateway
        )

        // Production server etkinleştirildiğinde yalnızca europe-west1 FirebaseFunctionsSecureAnalysisGateway döner
        val prodGw = AnlaGatewayProvider.createDefaultGateway(
            isDebugBuild = false,
            internalServerGatewayEnabled = true
        )
        assertTrue(prodGw is FirebaseFunctionsSecureAnalysisGateway)
        prodGw as FirebaseFunctionsSecureAnalysisGateway
        assertEquals("europe-west1", prodGw.endpointConfig.region)
        assertFalse(prodGw.endpointConfig.isEmulatorConfigured)
        assertNull(prodGw.endpointConfig.emulatorHost)
    }

    @Test
    fun allThreeAiServices_failClosedWhenGatewayIsDisabledOrRejectedWithoutFallback() = runBlocking {
        val disabledGateway = UnconfiguredServerAnalysisGateway()

        val analysisRes = GeminiDocumentAnalyzer(gateway = disabledGateway)
            .analyze("Örnek sözleşme metni.")
        assertTrue(analysisRes is AnalysisOutcome.Failure)
        assertEquals(AnalysisErrorType.CONFIGURATION_ERROR, (analysisRes as AnalysisOutcome.Failure).type)

        val ragRes = DocumentQaService(gateway = disabledGateway)
            .askQuestion("Bölüm 1: Kira bedeli 10.000 TL.", "Kira ne kadar?")
        assertTrue(ragRes is RagAnswerOutcome.Failure)
        assertEquals(AnalysisErrorType.CONFIGURATION_ERROR, (ragRes as RagAnswerOutcome.Failure).type)

        val cmpRes = DocumentComparisonService(gateway = disabledGateway)
            .compare("Belge 1 metni", "Belge 2 metni")
        assertTrue(cmpRes is DocumentComparisonOutcome.Failure)
        assertEquals(AnalysisErrorType.CONFIGURATION_ERROR, (cmpRes as DocumentComparisonOutcome.Failure).type)

        // Tüm kritik gateway hata kategorilerinde (Auth, App Check, Kill Switch, Network, Provider) fail-closed
        val criticalErrors = listOf(
            GatewayErrorCategory.UNAUTHENTICATED to AnalysisErrorType.APP_CHECK_FAILED,
            GatewayErrorCategory.APP_CHECK_FAILED to AnalysisErrorType.APP_CHECK_FAILED,
            GatewayErrorCategory.KILL_SWITCH_ACTIVE to AnalysisErrorType.CONFIGURATION_ERROR,
            GatewayErrorCategory.NETWORK_OFFLINE to AnalysisErrorType.NO_INTERNET,
            GatewayErrorCategory.PROVIDER_UNAVAILABLE to AnalysisErrorType.SERVER_ERROR
        )
        for ((gatewayCategory, expectedAnalysisError) in criticalErrors) {
            val failingGw = object : SecureAnalysisGateway {
                override suspend fun analyzeDocument(request: SecureAnalysisRequest): SecureAnalysisResult =
                    SecureAnalysisResult.Failure(
                        operationId = request.operationId,
                        error = GatewayError(gatewayCategory, "Sunucu reddi: $gatewayCategory")
                    )

                override suspend fun getQuotaStatus(): RemoteQuotaSnapshot =
                    RemoteQuotaSnapshot(userId = null, aiEnabled = false)
            }

            val a = GeminiDocumentAnalyzer(gateway = failingGw).analyze("Test belgesi")
            assertTrue(a is AnalysisOutcome.Failure)
            assertEquals(expectedAnalysisError, (a as AnalysisOutcome.Failure).type)

            val r = DocumentQaService(gateway = failingGw).askQuestion("Test belgesi", "Soru?")
            assertTrue(r is RagAnswerOutcome.Failure)
            assertEquals(expectedAnalysisError, (r as RagAnswerOutcome.Failure).type)

            val c = DocumentComparisonService(gateway = failingGw).compare("Belge 1", "Belge 2")
            assertTrue(c is DocumentComparisonOutcome.Failure)
            assertEquals(expectedAnalysisError, (c as DocumentComparisonOutcome.Failure).type)
        }
    }

    @Test
    fun callableRequestPayload_neverAllowsClientAuthorityOrQuotaManipulation() {
        val request = SecureAnalysisRequest(
            operationId = OperationId.generate("sec"),
            operationType = GatewayOperationType.DOCUMENT_ANALYSIS,
            text = "Sözleşme metni",
            clientDocumentHash = "a".repeat(64)
        )
        val map = GatewayCallableMapper.toCallableRequestMap(request)
        val forbiddenAuthorityKeys = setOf(
            "uid", "userId", "planTier", "tier", "isPremium", "premium",
            "entitlement", "quotaOverride", "freeUniqueDocumentLimit",
            "role", "isAdmin", "testAccount", "isTestUser", "isTestAccount",
            "internalTest", "internalTestOnly", "allowedTestUids", "bypassKillSwitch"
        )
        for (key in forbiddenAuthorityKeys) {
            assertFalse("İstemci yetki/kota manipülasyon alanı gönderemez: $key", map.containsKey(key))
        }
    }
}
