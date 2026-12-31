package com.nasrii0133.anla.ui

import androidx.compose.ui.graphics.Color
import com.nasrii0133.anla.subscription.SubscriptionCatalog
import com.nasrii0133.anla.ui.theme.AnlaDarkColorScheme
import com.nasrii0133.anla.ui.theme.AnlaDarkExtendedColors
import com.nasrii0133.anla.ui.theme.AnlaLightColorScheme
import com.nasrii0133.anla.ui.theme.AnlaLightExtendedColors
import com.nasrii0133.anla.ui.theme.AnlaShapes
import com.nasrii0133.anla.ui.theme.Typography
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * ANLA Premium UI/UX Modernization — Tasarım sistemi, WCAG 2.1 AA genişletilmiş kontrast,
 * TR/EN çeviri eşliği ve mimari bütünlük birim testleri.
 */
class DesignSystemAndModernizationUnitTest {

    private fun locateRepoRoot(): File {
        var cursor: File? = File(System.getProperty("user.dir") ?: ".")
        repeat(6) {
            val dir = cursor ?: return@repeat
            if (File(dir, "settings.gradle.kts").exists() && File(dir, "app/build.gradle.kts").exists()) {
                return dir
            }
            cursor = dir.parentFile
        }
        throw IllegalStateException("ANLA repository root bulunamadı")
    }

    private fun relativeLuminance(color: Color): Double {
        fun channel(c: Float): Double {
            val v = c.toDouble()
            return if (v <= 0.03928) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(color.red) + 0.7152 * channel(color.green) + 0.0722 * channel(color.blue)
    }

    private fun contrastRatio(fg: Color, bg: Color): Double {
        val l1 = relativeLuminance(fg)
        val l2 = relativeLuminance(bg)
        return (max(l1, l2) + 0.05) / (min(l1, l2) + 0.05)
    }

    @Test
    fun extendedSemanticColors_meetWcagAaNormalTextContrastInLightAndDark() {
        val pairs = listOf(
            "Light heroOnBg/heroBg" to (AnlaLightExtendedColors.onHeroBackground to AnlaLightExtendedColors.heroBackground),
            "Light heroMuted/heroBg" to (AnlaLightExtendedColors.heroMuted to AnlaLightExtendedColors.heroBackground),
            "Light onGold/gold" to (AnlaLightExtendedColors.onGoldAccent to AnlaLightExtendedColors.goldAccent),
            "Light success/surface" to (AnlaLightExtendedColors.success to AnlaLightColorScheme.surface),
            "Light onSuccessContainer/successContainer" to (AnlaLightExtendedColors.onSuccessContainer to AnlaLightExtendedColors.successContainer),
            "Light warning/surface" to (AnlaLightExtendedColors.warning to AnlaLightColorScheme.surface),
            "Light onWarningContainer/warningContainer" to (AnlaLightExtendedColors.onWarningContainer to AnlaLightExtendedColors.warningContainer),
            "Light proAccent/surface" to (AnlaLightExtendedColors.proAccent to AnlaLightColorScheme.surface),
            "Light onProContainer/proContainer" to (AnlaLightExtendedColors.onProContainer to AnlaLightExtendedColors.proContainer),
            "Light onBackground/selectedCard" to (AnlaLightColorScheme.onBackground to AnlaLightExtendedColors.selectedCardContainer),
            "Light primary/selectedCard" to (AnlaLightColorScheme.primary to AnlaLightExtendedColors.selectedCardContainer),

            "Dark heroOnBg/heroBg" to (AnlaDarkExtendedColors.onHeroBackground to AnlaDarkExtendedColors.heroBackground),
            "Dark heroMuted/heroBg" to (AnlaDarkExtendedColors.heroMuted to AnlaDarkExtendedColors.heroBackground),
            "Dark onGold/gold" to (AnlaDarkExtendedColors.onGoldAccent to AnlaDarkExtendedColors.goldAccent),
            "Dark success/surface" to (AnlaDarkExtendedColors.success to AnlaDarkColorScheme.surface),
            "Dark onSuccessContainer/successContainer" to (AnlaDarkExtendedColors.onSuccessContainer to AnlaDarkExtendedColors.successContainer),
            "Dark warning/surface" to (AnlaDarkExtendedColors.warning to AnlaDarkColorScheme.surface),
            "Dark onWarningContainer/warningContainer" to (AnlaDarkExtendedColors.onWarningContainer to AnlaDarkExtendedColors.warningContainer),
            "Dark proAccent/surface" to (AnlaDarkExtendedColors.proAccent to AnlaDarkColorScheme.surface),
            "Dark onProContainer/proContainer" to (AnlaDarkExtendedColors.onProContainer to AnlaDarkExtendedColors.proContainer),
            "Dark onBackground/selectedCard" to (AnlaDarkColorScheme.onBackground to AnlaDarkExtendedColors.selectedCardContainer),
            "Dark primary/selectedCard" to (AnlaDarkColorScheme.primary to AnlaDarkExtendedColors.selectedCardContainer)
        )

        pairs.forEach { (label, pair) ->
            val ratio = contrastRatio(pair.first, pair.second)
            assertTrue(
                "$label WCAG AA 4.5:1 hedefini karşılamıyor (gerçek: ${"%.2f".format(ratio)}:1)",
                ratio >= 4.5
            )
        }
    }

    @Test
    fun typographyAndShapes_defineCompleteNonDefaultHierarchy() {
        assertTrue(Typography.displaySmall.fontSize > Typography.headlineLarge.fontSize)
        assertTrue(Typography.headlineLarge.fontSize > Typography.headlineMedium.fontSize)
        assertTrue(Typography.headlineMedium.fontSize > Typography.titleLarge.fontSize)
        assertTrue(Typography.titleLarge.fontSize > Typography.bodyLarge.fontSize)
        assertTrue(Typography.bodyLarge.fontSize > Typography.bodySmall.fontSize)
        assertNotEquals(AnlaShapes.small, AnlaShapes.large)
    }

    @Test
    fun turkishStringResources_areValidCompleteAndPreserveExistingLanguageScope() {
        val root = locateRepoRoot()
        val trFile = File(root, "app/src/main/res/values/strings.xml")
        assertTrue("values/strings.xml mevcut olmalı", trFile.exists())

        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(trFile)
        val nodes = doc.getElementsByTagName("string")
        val keys = linkedMapOf<String, String>()
        for (i in 0 until nodes.length) {
            val node = nodes.item(i)
            val key = node.attributes.getNamedItem("name").nodeValue
            val value = node.textContent.trim()
            keys[key] = value
        }

        assertTrue("En az 140 yerelleştirilmiş string kaynağı bulunmalı", keys.size >= 140)
        assertTrue("Boş metin kaynağı olmamalı", keys.values.none { it.isEmpty() })
        assertTrue("Yeni Premium hero başlığı tanımlı olmalı", keys.containsKey("premium_hero_title"))
        assertTrue("Ücretsiz devam et kaynağı tanımlı olmalı", keys.containsKey("premium_continue_free"))
        assertTrue(
            "Mevcut dil kapsamı dışında kısmi values-en karışık dil üretmemeli",
            !File(root, "app/src/main/res/values-en/strings.xml").exists()
        )
    }

    @Test
    fun modernizedScreens_useUnifiedTopBarInsteadOfHardcodedTopPaddingAndPreserveBillingCatalog() {
        val root = locateRepoRoot()
        val chatScreen = File(root, "app/src/main/java/com/nasrii0133/anla/ui/DocumentChatScreen.kt").readText()
        val compareScreen = File(root, "app/src/main/java/com/nasrii0133/anla/ui/DocumentCompareScreen.kt").readText()

        assertTrue("DocumentChatScreen AnlaTopBar kullanmalı", chatScreen.contains("AnlaTopBar("))
        assertFalse("DocumentChatScreen hardcoded top=36.dp kullanmamalı", chatScreen.contains("top = 36.dp"))
        assertTrue("DocumentCompareScreen AnlaTopBar kullanmalı", compareScreen.contains("AnlaTopBar("))
        assertFalse("DocumentCompareScreen hardcoded top=36.dp kullanmamalı", compareScreen.contains("top = 36.dp"))

        // Resmi Billing politikası ve ürün kimlikleri değiştirilmemeli
        assertEquals("anla_plus", SubscriptionCatalog.PRODUCT_ID_PLUS)
        assertEquals("anla_pro", SubscriptionCatalog.PRODUCT_ID_PRO)
        assertEquals(5, SubscriptionCatalog.FREE_DOCUMENT_LIMIT)
        assertEquals(100, SubscriptionCatalog.PLUS_MONTHLY_DOCUMENT_LIMIT)
        assertEquals("39,99 TL/ay", SubscriptionCatalog.PLANNED_PLUS_PRICE_LABEL_TRY)
        assertEquals("79,99 TL/ay", SubscriptionCatalog.PLANNED_PRO_PRICE_LABEL_TRY)
    }

    @Test
    fun officialBrandLogoAndAdaptiveLauncherAssets_areCompleteWithNoLegacyRemnants() {
        val root = locateRepoRoot()
        val res = File(root, "app/src/main/res")

        // Eski vektör launcher foreground dosyası kaldırılmış olmalı (yeni yoğunluk bazlı PNG foreground ile çakışmasın)
        assertFalse(
            "Eski drawable/ic_launcher_foreground.xml kaldırılmış olmalı",
            File(res, "drawable/ic_launcher_foreground.xml").exists()
        )

        // Tüm 5 yoğunlukta adaptive foreground PNG ve legacy mipmap simgeleri mevcut olmalı
        val densities = listOf("mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi")
        densities.forEach { d ->
            assertTrue("drawable-$d/ic_launcher_foreground.png mevcut olmalı", File(res, "drawable-$d/ic_launcher_foreground.png").length() > 1000L)
            assertTrue("mipmap-$d/ic_launcher.png mevcut olmalı", File(res, "mipmap-$d/ic_launcher.png").length() > 500L)
            assertTrue("mipmap-$d/ic_launcher_round.png mevcut olmalı", File(res, "mipmap-$d/ic_launcher_round.png").length() > 500L)
        }

        // Uygulama içi resmi marka logosu yüksek kaliteli PNG olarak mevcut olmalı
        assertTrue("drawable-nodpi/anla_brand_logo.png mevcut olmalı", File(res, "drawable-nodpi/anla_brand_logo.png").length() > 5000L)

        // Background XML resmi zümrüt yeşili (#024D3D) kullanmalı ve eski lacivert/turkuaz kalıntısı içermemeli
        val bgXml = File(res, "drawable/ic_launcher_background.xml").readText()
        assertTrue("Background resmi zümrüt #FF024D3D içermeli", bgXml.contains("#FF024D3D"))
        assertFalse("Eski lacivert #172B4D kalıntısı olmamalı", bgXml.contains("#FF172B4D", ignoreCase = true))
        assertFalse("Eski turkuaz #16A6A1 kalıntısı olmamalı", bgXml.contains("16A6A1", ignoreCase = true))

        // Adaptive icon XML'leri background, foreground ve Android 13+ monochrome katmanlarını referanslamalı
        listOf("mipmap-anydpi-v26/ic_launcher.xml", "mipmap-anydpi-v26/ic_launcher_round.xml").forEach { rel ->
            val xml = File(res, rel).readText()
            assertTrue("$rel background içermeli", xml.contains("@drawable/ic_launcher_background"))
            assertTrue("$rel foreground içermeli", xml.contains("@drawable/ic_launcher_foreground"))
            assertTrue("$rel monochrome içermeli", xml.contains("@drawable/ic_launcher_monochrome"))
        }

        // Monochrome vektör beyaz silüet ve evenOdd dolgu tipi kullanmalı
        val monoXml = File(res, "drawable/ic_launcher_monochrome.xml").readText()
        assertTrue("Monochrome #FFFFFFFF kullanmalı", monoXml.contains("#FFFFFFFF"))
        assertTrue("Monochrome evenOdd kullanmalı", monoXml.contains("evenOdd"))

        // Android 12+ native splash screen teması resmi zümrüt zemin ve foreground logosunu kullanmalı
        val splashTheme = File(res, "values-v31/themes.xml").readText()
        assertTrue("Splash background anla_brand_emerald olmalı", splashTheme.contains("@color/anla_brand_emerald"))
        assertTrue("Splash icon ic_launcher_foreground olmalı", splashTheme.contains("@drawable/ic_launcher_foreground"))
        assertTrue("MIUI/HyperOS Force Dark koruması korunmalı", splashTheme.contains("android:forceDarkAllowed\">false"))
    }

    @Test
    fun officialGoogleSignInLogoAndPremiumSystemBarInsets_areProperlyConfigured() {
        val root = locateRepoRoot()
        val googleLogo = File(root, "app/src/main/res/drawable/ic_google_g_logo.xml")
        assertTrue("res/drawable/ic_google_g_logo.xml mevcut olmalı", googleLogo.exists())
        val logoXml = googleLogo.readText()
        assertTrue("Google Blue #4285F4 içermeli", logoXml.contains("#4285F4", ignoreCase = true))
        assertTrue("Google Green #34A853 içermeli", logoXml.contains("#34A853", ignoreCase = true))
        assertTrue("Google Yellow #FBBC05 içermeli", logoXml.contains("#FBBC05", ignoreCase = true))
        assertTrue("Google Red #EA4335 içermeli", logoXml.contains("#EA4335", ignoreCase = true))

        val authScreens = File(root, "app/src/main/java/com/nasrii0133/anla/ui/AuthScreens.kt").readText()
        assertTrue("AuthScreens resmi ic_google_g_logo kullanmalı", authScreens.contains("R.drawable.ic_google_g_logo"))
        assertFalse("AuthScreens Google butonunda kalkan ikonu (VerifiedUser) kullanmamalı", authScreens.contains("VerifiedUser"))

        val profileScreen = File(root, "app/src/main/java/com/nasrii0133/anla/ui/screens/profile/ProfileScreen.kt").readText()
        assertTrue("ProfileScreen ortak AuthGoogleButton kullanmalı", profileScreen.contains("AuthGoogleButton("))

        val premiumScreen = File(root, "app/src/main/java/com/nasrii0133/anla/ui/PremiumPlanScreen.kt").readText()
        assertTrue("PremiumPlanScreen Scaffold ile sistem çubuğu çakışmasını önlemeli", premiumScreen.contains("Scaffold("))
        assertTrue("PremiumPlanScreen WindowInsets.safeDrawing kullanmalı", premiumScreen.contains("WindowInsets.safeDrawing"))
        assertTrue("PremiumPlanScreen resolvePremiumPlanDisplayState kullanmalı", premiumScreen.contains("resolvePremiumPlanDisplayState("))
    }
}
