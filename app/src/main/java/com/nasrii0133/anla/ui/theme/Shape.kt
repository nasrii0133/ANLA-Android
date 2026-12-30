package com.nasrii0133.anla.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/**
 * ANLA Premium Design System — Şekil, Köşe Yarıçapı, İkon ve Yükselti Tokenları.
 */
val AnlaShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

object AnlaRadius {
    val Xs = 8.dp
    val Sm = 12.dp
    val Md = 16.dp
    val Lg = 20.dp
    val Xl = 24.dp
    val Pill = 999.dp
}

object AnlaIconSize {
    val Xs = 16.dp
    val Sm = 18.dp
    val Md = 20.dp
    val Lg = 24.dp
    val Xl = 28.dp
}

object AnlaElevation {
    val None = 0.dp
    val Subtle = 1.dp
    val Card = 2.dp
    val Bar = 3.dp
}
