package com.nasrii0133.anla.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BuildCircle
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.WorkspacePremium
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nasrii0133.anla.ui.theme.AnlaIconSize
import com.nasrii0133.anla.ui.theme.AnlaRadius
import com.nasrii0133.anla.ui.theme.AnlaThemeTokens

enum class AnlaBadgeTone {
    BRAND,
    SUCCESS,
    WARNING,
    ERROR,
    PRO,
    NEUTRAL
}

/**
 * Ortak yükseltilmiş kart yüzeyi: tüm ekranlarda tutarlı köşe yarıçapı ve kenarlık.
 */
@Composable
fun AnlaSurfaceCard(
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surface,
    borderColor: Color = AnlaThemeTokens.colors.subtleBorder,
    borderWidth: Dp = 1.dp,
    cornerRadius: Dp = AnlaRadius.Lg,
    contentPadding: PaddingValues = PaddingValues(AnlaSpacing.Lg),
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    content: @Composable ColumnScope.() -> Unit
) {
    if (onClick != null) {
        Card(
            onClick = onClick,
            enabled = enabled,
            modifier = modifier.fillMaxWidth(),
            shape = RoundedCornerShape(cornerRadius),
            colors = CardDefaults.cardColors(containerColor = containerColor),
            border = BorderStroke(borderWidth, borderColor)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(contentPadding),
                content = content
            )
        }
    } else {
        Card(
            modifier = modifier.fillMaxWidth(),
            shape = RoundedCornerShape(cornerRadius),
            colors = CardDefaults.cardColors(containerColor = containerColor),
            border = BorderStroke(borderWidth, borderColor)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(contentPadding),
                content = content
            )
        }
    }
}

/**
 * Bölüm başlığı + isteğe bağlı sağ aksiyon düğmesi (TalkBack heading semantiği ile).
 */
@Composable
fun AnlaSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    val colorScheme = MaterialTheme.colorScheme
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .semantics { heading() }
        )
        if (!actionLabel.isNullOrBlank() && onAction != null) {
            TextButton(
                onClick = onAction,
                modifier = Modifier.heightIn(min = 48.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = colorScheme.primary
                )
            }
        }
    }
}

/**
 * Tutarlı durum rozeti (Aktif, Doğrulandı, Bakımda, Pro, Hızlı Özet vb.).
 */
@Composable
fun AnlaStatusBadge(
    text: String,
    tone: AnlaBadgeTone = AnlaBadgeTone.BRAND,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null
) {
    val colorScheme = MaterialTheme.colorScheme
    val ext = AnlaThemeTokens.colors
    val (bg, fg) = when (tone) {
        AnlaBadgeTone.BRAND -> colorScheme.primaryContainer to colorScheme.onPrimaryContainer
        AnlaBadgeTone.SUCCESS -> ext.successContainer to ext.onSuccessContainer
        AnlaBadgeTone.WARNING -> ext.warningContainer to ext.onWarningContainer
        AnlaBadgeTone.ERROR -> colorScheme.errorContainer to colorScheme.error
        AnlaBadgeTone.PRO -> ext.proContainer to ext.onProContainer
        AnlaBadgeTone.NEUTRAL -> colorScheme.surfaceVariant to colorScheme.onSurfaceVariant
    }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(AnlaRadius.Pill),
        color = bg
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(14.dp)
                )
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Birincil tam genişlik aksiyon butonu (min 52dp, güçlü marka dolgusu).
 */
@Composable
fun AnlaPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isLoading: Boolean = false,
    loadingText: String = text,
    leadingIcon: ImageVector? = null,
    pill: Boolean = false
) {
    val colorScheme = MaterialTheme.colorScheme
    Button(
        onClick = onClick,
        enabled = enabled && !isLoading,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp),
        shape = RoundedCornerShape(if (pill) AnlaRadius.Pill else AnlaRadius.Md),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = colorScheme.primary,
            contentColor = colorScheme.onPrimary,
            disabledContainerColor = colorScheme.primary.copy(alpha = 0.42f),
            disabledContentColor = colorScheme.onPrimary
        )
    ) {
        if (isLoading) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                color = colorScheme.onPrimary,
                strokeWidth = 2.dp
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = loadingText,
                style = MaterialTheme.typography.labelLarge,
                color = colorScheme.onPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        } else {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    modifier = Modifier.size(AnlaIconSize.Sm)
                )
                Spacer(modifier = Modifier.width(8.dp))
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * İkincil çerçeveli buton (min 48dp).
 */
@Composable
fun AnlaSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isLoading: Boolean = false,
    leadingIcon: ImageVector? = null,
    highlighted: Boolean = false
) {
    val colorScheme = MaterialTheme.colorScheme
    val borderColor = if (highlighted) {
        colorScheme.primary
    } else {
        colorScheme.outline.copy(alpha = 0.55f)
    }
    val contentColor = if (highlighted) colorScheme.primary else colorScheme.onBackground

    OutlinedButton(
        onClick = onClick,
        enabled = enabled && !isLoading,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        shape = RoundedCornerShape(AnlaRadius.Md),
        border = BorderStroke(if (highlighted) 1.5.dp else 1.dp, borderColor),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = colorScheme.surface,
            contentColor = contentColor,
            disabledContentColor = colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
        )
    ) {
        if (isLoading) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                color = colorScheme.primary,
                strokeWidth = 2.dp
            )
            Spacer(modifier = Modifier.width(8.dp))
        } else if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                modifier = Modifier.size(AnlaIconSize.Sm)
            )
            Spacer(modifier = Modifier.width(8.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Yıkıcı işlem (Hesap Sil, Geçmişi Temizle) çerçeveli butonu.
 */
@Composable
fun AnlaDestructiveButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isLoading: Boolean = false,
    leadingIcon: ImageVector? = null
) {
    val colorScheme = MaterialTheme.colorScheme
    OutlinedButton(
        onClick = onClick,
        enabled = enabled && !isLoading,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        shape = RoundedCornerShape(AnlaRadius.Md),
        border = BorderStroke(1.dp, colorScheme.error.copy(alpha = 0.75f)),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = colorScheme.surface,
            contentColor = colorScheme.error
        )
    ) {
        if (isLoading) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                color = colorScheme.error,
                strokeWidth = 2.dp
            )
            Spacer(modifier = Modifier.width(8.dp))
        } else if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = colorScheme.error,
                modifier = Modifier.size(AnlaIconSize.Sm)
            )
            Spacer(modifier = Modifier.width(8.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            color = colorScheme.error,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Kompakt 2 sütunlu hızlı aksiyon kartı (Ana Sayfa / Belge ekranları).
 */
@Composable
fun AnlaCompactFeatureTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    accentContainer: Color = MaterialTheme.colorScheme.primaryContainer,
    accentContent: Color = MaterialTheme.colorScheme.onPrimaryContainer
) {
    val colorScheme = MaterialTheme.colorScheme
    val ext = AnlaThemeTokens.colors
    Card(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 112.dp),
        shape = RoundedCornerShape(AnlaRadius.Lg),
        colors = CardDefaults.cardColors(containerColor = colorScheme.surface),
        border = BorderStroke(1.dp, ext.subtleBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AnlaSpacing.Md),
            verticalArrangement = Arrangement.spacedBy(AnlaSpacing.Sm)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(AnlaRadius.Sm))
                    .background(accentContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accentContent,
                    modifier = Modifier.size(AnlaIconSize.Md)
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = colorScheme.onBackground,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Yapay zekâ bakım / geçici devre dışı durumu bilgi şeridi.
 * Kullanıcıya dürüst ve net durum bildirir; sahte AI çıktısı göstermez.
 */
@Composable
fun AnlaMaintenanceBanner(
    title: String,
    message: String,
    modifier: Modifier = Modifier
) {
    val ext = AnlaThemeTokens.colors
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(AnlaRadius.Md),
        color = ext.warningContainer,
        border = BorderStroke(1.dp, ext.warning.copy(alpha = 0.35f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AnlaSpacing.Md),
            horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Md),
            verticalAlignment = Alignment.Top
        ) {
            Icon(
                imageVector = Icons.Outlined.BuildCircle,
                contentDescription = null,
                tint = ext.warning,
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(AnlaIconSize.Md)
            )
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = ext.onWarningContainer
                )
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = ext.onWarningContainer
                )
            }
        }
    }
}

/**
 * Kamera veya dosya izni / bilgilendirme kartı.
 */
@Composable
fun AnlaPermissionRationaleCard(
    title: String,
    message: String,
    primaryLabel: String,
    onPrimary: () -> Unit,
    secondaryLabel: String? = null,
    onSecondary: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    AnlaSurfaceCard(
        modifier = modifier,
        borderColor = colorScheme.primary.copy(alpha = 0.35f)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Sm)
        ) {
            Icon(
                imageVector = Icons.Outlined.CameraAlt,
                contentDescription = null,
                tint = colorScheme.primary,
                modifier = Modifier.size(AnlaIconSize.Md)
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = colorScheme.onBackground
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = colorScheme.onSurface
        )
        Spacer(modifier = Modifier.height(AnlaSpacing.Sm))
        Row(horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Sm)) {
            TextButton(
                onClick = onPrimary,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(
                    text = primaryLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = colorScheme.primary
                )
            }
            if (!secondaryLabel.isNullOrBlank() && onSecondary != null) {
                TextButton(
                    onClick = onSecondary,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(
                        text = secondaryLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = colorScheme.primary
                    )
                }
            }
        }
    }
}

/**
 * Seçilebilir abonelik veya tercih kartı (renk + radyo/onay göstergesi ile çift erişilebilirlik).
 * [isProTier] true olduğunda ANLA Pro için ayırt edici premium vurgu tonu uygular.
 */
@Composable
fun AnlaSelectionCard(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badgeText: String? = null,
    isProTier: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val ext = AnlaThemeTokens.colors
    val targetContainer = when {
        selected && isProTier -> ext.proContainer
        selected -> ext.selectedCardContainer
        else -> colorScheme.surface
    }
    val targetBorder = when {
        selected && isProTier -> ext.proAccent
        selected -> colorScheme.primary
        isProTier -> ext.proAccent.copy(alpha = 0.35f)
        else -> ext.subtleBorder
    }
    val indicatorColor = if (isProTier) ext.proAccent else colorScheme.primary
    val indicatorContentColor = if (isProTier) colorScheme.onPrimary else colorScheme.onPrimary

    val containerColor by animateColorAsState(
        targetValue = targetContainer,
        animationSpec = tween(durationMillis = 180),
        label = "selectionCardBg"
    )
    val borderColor by animateColorAsState(
        targetValue = targetBorder,
        animationSpec = tween(durationMillis = 180),
        label = "selectionCardBorder"
    )

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(animationSpec = tween(durationMillis = 200))
            .clip(RoundedCornerShape(AnlaRadius.Lg))
            .clickable(role = Role.RadioButton, onClick = onClick)
            .semantics { this.selected = selected },
        shape = RoundedCornerShape(AnlaRadius.Lg),
        color = containerColor,
        border = BorderStroke(if (selected) 2.dp else 1.dp, borderColor)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AnlaSpacing.Lg, vertical = AnlaSpacing.Lg),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Md)
        ) {
            // Erişilebilir çift durum göstergesi: dolu seçim halkası + onay ikonu
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(if (selected) indicatorColor else Color.Transparent),
                contentAlignment = Alignment.Center
            ) {
                if (selected) {
                    Icon(
                        imageVector = Icons.Outlined.Check,
                        contentDescription = null,
                        tint = indicatorContentColor,
                        modifier = Modifier.size(15.dp)
                    )
                } else {
                    Surface(
                        modifier = Modifier.size(22.dp),
                        shape = CircleShape,
                        color = Color.Transparent,
                        border = BorderStroke(2.dp, colorScheme.outline.copy(alpha = 0.55f))
                    ) {}
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                if (!badgeText.isNullOrBlank()) {
                    AnlaStatusBadge(
                        text = badgeText,
                        tone = when {
                            isProTier -> AnlaBadgeTone.PRO
                            selected -> AnlaBadgeTone.BRAND
                            else -> AnlaBadgeTone.NEUTRAL
                        },
                        leadingIcon = if (isProTier) Icons.Outlined.WorkspacePremium else null
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                }
                content()
            }
        }
    }
}

/**
 * V12 Misafir Güvenli Başlangıç Kartı:
 * Suçlayıcı olmayan, sakin bir dille 5 ücretsiz belge tarama hakkını korumak için
 * Google veya doğrulanmış e-posta girişine yönlendirir.
 */
@Composable
fun AnlaGuestSignInBanner(
    title: String,
    description: String,
    ctaLabel: String,
    onSignIn: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    AnlaSurfaceCard(
        modifier = modifier,
        containerColor = colorScheme.secondaryContainer,
        borderColor = colorScheme.primary.copy(alpha = 0.3f),
        contentPadding = PaddingValues(AnlaSpacing.Lg)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Md)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(AnlaRadius.Sm))
                    .background(colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Outlined.VerifiedUser,
                    contentDescription = null,
                    tint = colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(AnlaIconSize.Md)
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = colorScheme.onSecondaryContainer
                )
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = colorScheme.onSecondaryContainer.copy(alpha = 0.88f)
                )
            }
        }
        Spacer(modifier = Modifier.height(AnlaSpacing.Md))
        AnlaPrimaryButton(
            text = ctaLabel,
            onClick = onSignIn,
            pill = true
        )
    }
}

/**
 * Referans tasarım dilinden uyarlanmış ANLA marka belge illüstrasyonu (saf Compose Canvas, sıfır hardcoded renk).
 */
@Composable
fun AnlaHeroDocumentIllustration(
    modifier: Modifier = Modifier
) {
    val ext = AnlaThemeTokens.colors
    Canvas(modifier = modifier.size(116.dp)) {
        val w = size.width
        val h = size.height

        // Yumuşak zümrüt halo daire
        drawCircle(
            color = ext.heroHalo,
            radius = w * 0.48f,
            center = Offset(w * 0.54f, h * 0.52f)
        )

        // Hafif eğimli beyaz belge kartı
        rotate(degrees = 7f, pivot = Offset(w * 0.5f, h * 0.48f)) {
            val docW = w * 0.58f
            val docH = h * 0.70f
            val left = (w - docW) / 2f
            val top = h * 0.13f

            drawRoundRect(
                color = ext.documentPaper,
                topLeft = Offset(left, top),
                size = Size(docW, docH),
                cornerRadius = CornerRadius(w * 0.08f, w * 0.08f)
            )

            // Üst koyu başlık şeridi
            drawRoundRect(
                color = ext.documentInk,
                topLeft = Offset(left + docW * 0.18f, top + docH * 0.18f),
                size = Size(docW * 0.42f, docH * 0.07f),
                cornerRadius = CornerRadius(docH * 0.04f, docH * 0.04f)
            )

            // Altın vurgulu anahtar satır
            drawRoundRect(
                color = ext.goldAccent.copy(alpha = 0.82f),
                topLeft = Offset(left + docW * 0.14f, top + docH * 0.37f),
                size = Size(docW * 0.72f, docH * 0.13f),
                cornerRadius = CornerRadius(docH * 0.06f, docH * 0.06f)
            )
            drawRoundRect(
                color = ext.documentInk,
                topLeft = Offset(left + docW * 0.19f, top + docH * 0.415f),
                size = Size(docW * 0.62f, docH * 0.045f),
                cornerRadius = CornerRadius(docH * 0.03f, docH * 0.03f)
            )

            // İkincil belge metin satırları
            drawRoundRect(
                color = ext.documentLine,
                topLeft = Offset(left + docW * 0.18f, top + docH * 0.60f),
                size = Size(docW * 0.56f, docH * 0.055f),
                cornerRadius = CornerRadius(docH * 0.03f, docH * 0.03f)
            )
            drawRoundRect(
                color = ext.documentLine,
                topLeft = Offset(left + docW * 0.18f, top + docH * 0.72f),
                size = Size(docW * 0.40f, docH * 0.055f),
                cornerRadius = CornerRadius(docH * 0.03f, docH * 0.03f)
            )
        }

        // Sağ alt altın onay rozeti
        val badgeRadius = w * 0.18f
        val badgeCenter = Offset(w * 0.76f, h * 0.76f)
        drawCircle(
            color = ext.goldAccent,
            radius = badgeRadius,
            center = badgeCenter
        )

        val checkPath = Path().apply {
            moveTo(badgeCenter.x - badgeRadius * 0.42f, badgeCenter.y + badgeRadius * 0.02f)
            lineTo(badgeCenter.x - badgeRadius * 0.10f, badgeCenter.y + badgeRadius * 0.34f)
            lineTo(badgeCenter.x + badgeRadius * 0.45f, badgeCenter.y - badgeRadius * 0.28f)
        }
        drawPath(
            path = checkPath,
            color = ext.onGoldAccent,
            style = Stroke(
                width = w * 0.045f,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round
            )
        )
    }
}

/**
 * Sakin, bilgilendirici bilgi şeridi (Info banner).
 */
@Composable
fun AnlaInfoBanner(
    title: String,
    message: String,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(AnlaRadius.Md),
        color = colorScheme.secondaryContainer
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AnlaSpacing.Md),
            horizontalArrangement = Arrangement.spacedBy(AnlaSpacing.Md),
            verticalAlignment = Alignment.Top
        ) {
            Icon(
                imageVector = Icons.Outlined.Info,
                contentDescription = null,
                tint = colorScheme.primary,
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(AnlaIconSize.Md)
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = colorScheme.onSecondaryContainer
                )
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = colorScheme.onSecondaryContainer
                )
            }
        }
    }
}

/**
 * Resmi ANLA zümrüt yeşili + altın belge-A marka logosu.
 * Açık ve koyu temada kenar kesilmeden yüksek çözünürlüklü PNG kaynaktan gösterilir.
 */
@Composable
fun AnlaBrandLogoMark(
    size: Dp = 36.dp,
    cornerRadius: Dp = (size.value * 0.24f).dp,
    contentDescription: String? = null,
    modifier: Modifier = Modifier
) {
    val ext = AnlaThemeTokens.colors
    Surface(
        modifier = modifier.size(size),
        shape = RoundedCornerShape(cornerRadius),
        border = BorderStroke(1.dp, ext.subtleBorder),
        shadowElevation = 0.dp
    ) {
        Image(
            painter = painterResource(id = com.nasrii0133.anla.R.drawable.anla_brand_logo),
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
    }
}
