package com.nasrii0133.anla.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

// =============================================================================
// ANLA Premium Design System — Light Theme Palette
// Tüm metin/yüzey çiftleri WCAG 2.1 AA (>= 4.5:1) kontrast doğrulamalıdır.
// =============================================================================
val AnlaTealLight = Color(0xFF0E6254)
val AnlaOnTealLight = Color(0xFFFFFFFF)
val AnlaNavyLight = Color(0xFF16323A)
val AnlaOnNavyLight = Color(0xFFFFFFFF)
val AnlaMintContainerLight = Color(0xFFE2F2EE)
val AnlaOnMintContainerLight = Color(0xFF0B3A32)
val AnlaLavenderContainerLight = Color(0xFFEAF1F3)
val AnlaOnLavenderContainerLight = Color(0xFF142E36)
val AnlaBackgroundLight = Color(0xFFF6F9F8)
val AnlaSurfaceLight = Color(0xFFFFFFFF)
val AnlaSurfaceVariantLight = Color(0xFFEBF2F0)
val AnlaTextPrimaryLight = Color(0xFF11211E)
val AnlaTextBodyLight = Color(0xFF1E302D)
val AnlaTextSecondaryLight = Color(0xFF4A5E5A)
val AnlaOutlineLight = Color(0xFF3A524E)
val AnlaOutlineVariantLight = Color(0xFFD5E2DF)
val AnlaErrorLight = Color(0xFFB3261E)
val AnlaOnErrorLight = Color(0xFFFFFFFF)
val AnlaErrorContainerLight = Color(0xFFFDECEC)
val AnlaOnErrorContainerLight = Color(0xFF5F1A17)

// Extended semantic tokens — Light
val AnlaHeroBackgroundLight = Color(0xFF0E5D50)
val AnlaHeroHaloLight = Color(0xFF166D5E)
val AnlaHeroOnBackgroundLight = Color(0xFFFFFFFF)
val AnlaHeroMutedLight = Color(0xFFD6EEE9)
val AnlaGoldAccentLight = Color(0xFFF4C542)
val AnlaOnGoldAccentLight = Color(0xFF1B2523)
val AnlaSuccessLight = Color(0xFF0F6A4A)
val AnlaSuccessContainerLight = Color(0xFFE3F5ED)
val AnlaOnSuccessContainerLight = Color(0xFF0A3E2C)
val AnlaWarningLight = Color(0xFF8A5600)
val AnlaWarningContainerLight = Color(0xFFFEF4DF)
val AnlaOnWarningContainerLight = Color(0xFF4E3000)
val AnlaProAccentLight = Color(0xFF163B5C)
val AnlaProContainerLight = Color(0xFFE8F0F8)
val AnlaOnProContainerLight = Color(0xFF102B45)
val AnlaSelectedCardLight = Color(0xFFEFF8F5)
val AnlaCardBorderLight = Color(0xFFDCE7E4)
val AnlaDocumentPaperLight = Color(0xFFFFFFFF)
val AnlaDocumentInkLight = Color(0xFF1C2E42)
val AnlaDocumentLineLight = Color(0xFFDCE5E3)
val AnlaSkeletonLight = Color(0xFFE3ECEA)

// =============================================================================
// ANLA Premium Design System — Dark Theme Palette
// Gerçek koyu zümrüt-arduaz yüzeyler, WCAG 2.1 AA/AAA kontrast uyumlu.
// =============================================================================
val AnlaTealDark = Color(0xFF4ED4BC)
val AnlaOnTealDark = Color(0xFF052620)
val AnlaTealAccentDark = Color(0xFF5CE0C8)
val AnlaNavyButtonDark = Color(0xFF2B5B6E)
val AnlaOnNavyButtonDark = Color(0xFFFFFFFF)
val AnlaMintContainerDark = Color(0xFF133A33)
val AnlaOnMintContainerDark = Color(0xFFD9F5EF)
val AnlaLavenderContainerDark = Color(0xFF182D36)
val AnlaOnLavenderContainerDark = Color(0xFFD9EBF2)
val AnlaBackgroundDark = Color(0xFF0B1312)
val AnlaSurfaceDark = Color(0xFF121E1C)
val AnlaSurfaceVariantDark = Color(0xFF1A2A27)
val AnlaTextPrimaryDark = Color(0xFFEEF5F3)
val AnlaTextBodyDark = Color(0xFFD8E7E4)
val AnlaTextSecondaryDark = Color(0xFF9EB5B0)
val AnlaOutlineDark = Color(0xFF5E7E78)
val AnlaOutlineVariantDark = Color(0xFF243A36)
val AnlaErrorDark = Color(0xFFFFB4AB)
val AnlaOnErrorDark = Color(0xFF690005)
val AnlaErrorContainerDark = Color(0xFF3E191B)
val AnlaOnErrorContainerDark = Color(0xFFFFDAD6)

// Extended semantic tokens — Dark
val AnlaHeroBackgroundDark = Color(0xFF0C463D)
val AnlaHeroHaloDark = Color(0xFF13584D)
val AnlaHeroOnBackgroundDark = Color(0xFFFFFFFF)
val AnlaHeroMutedDark = Color(0xFFCBEAE3)
val AnlaGoldAccentDark = Color(0xFFF4C542)
val AnlaOnGoldAccentDark = Color(0xFF16201E)
val AnlaSuccessDark = Color(0xFF57D6A6)
val AnlaSuccessContainerDark = Color(0xFF12382B)
val AnlaOnSuccessContainerDark = Color(0xFFD3F7E9)
val AnlaWarningDark = Color(0xFFF5C451)
val AnlaWarningContainerDark = Color(0xFF382B10)
val AnlaOnWarningContainerDark = Color(0xFFFCE9BD)
val AnlaProAccentDark = Color(0xFF85B8E8)
val AnlaProContainerDark = Color(0xFF182B3E)
val AnlaOnProContainerDark = Color(0xFFDAEBF9)
val AnlaSelectedCardDark = Color(0xFF13322C)
val AnlaCardBorderDark = Color(0xFF223632)
val AnlaDocumentPaperDark = Color(0xFFF2F7F6)
val AnlaDocumentInkDark = Color(0xFF1C2E42)
val AnlaDocumentLineDark = Color(0xFFCDDCD8)
val AnlaSkeletonDark = Color(0xFF1E302D)

@Immutable
data class AnlaExtendedColors(
    val heroBackground: Color,
    val heroHalo: Color,
    val onHeroBackground: Color,
    val heroMuted: Color,
    val goldAccent: Color,
    val onGoldAccent: Color,
    val success: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
    val proAccent: Color,
    val proContainer: Color,
    val onProContainer: Color,
    val selectedCardContainer: Color,
    val subtleBorder: Color,
    val documentPaper: Color,
    val documentInk: Color,
    val documentLine: Color,
    val skeleton: Color
)

internal val AnlaLightExtendedColors = AnlaExtendedColors(
    heroBackground = AnlaHeroBackgroundLight,
    heroHalo = AnlaHeroHaloLight,
    onHeroBackground = AnlaHeroOnBackgroundLight,
    heroMuted = AnlaHeroMutedLight,
    goldAccent = AnlaGoldAccentLight,
    onGoldAccent = AnlaOnGoldAccentLight,
    success = AnlaSuccessLight,
    successContainer = AnlaSuccessContainerLight,
    onSuccessContainer = AnlaOnSuccessContainerLight,
    warning = AnlaWarningLight,
    warningContainer = AnlaWarningContainerLight,
    onWarningContainer = AnlaOnWarningContainerLight,
    proAccent = AnlaProAccentLight,
    proContainer = AnlaProContainerLight,
    onProContainer = AnlaOnProContainerLight,
    selectedCardContainer = AnlaSelectedCardLight,
    subtleBorder = AnlaCardBorderLight,
    documentPaper = AnlaDocumentPaperLight,
    documentInk = AnlaDocumentInkLight,
    documentLine = AnlaDocumentLineLight,
    skeleton = AnlaSkeletonLight
)

internal val AnlaDarkExtendedColors = AnlaExtendedColors(
    heroBackground = AnlaHeroBackgroundDark,
    heroHalo = AnlaHeroHaloDark,
    onHeroBackground = AnlaHeroOnBackgroundDark,
    heroMuted = AnlaHeroMutedDark,
    goldAccent = AnlaGoldAccentDark,
    onGoldAccent = AnlaOnGoldAccentDark,
    success = AnlaSuccessDark,
    successContainer = AnlaSuccessContainerDark,
    onSuccessContainer = AnlaOnSuccessContainerDark,
    warning = AnlaWarningDark,
    warningContainer = AnlaWarningContainerDark,
    onWarningContainer = AnlaOnWarningContainerDark,
    proAccent = AnlaProAccentDark,
    proContainer = AnlaProContainerDark,
    onProContainer = AnlaOnProContainerDark,
    selectedCardContainer = AnlaSelectedCardDark,
    subtleBorder = AnlaCardBorderDark,
    documentPaper = AnlaDocumentPaperDark,
    documentInk = AnlaDocumentInkDark,
    documentLine = AnlaDocumentLineDark,
    skeleton = AnlaSkeletonDark
)
