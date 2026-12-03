package com.grandma.omni.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val Base = Typography()

// Every style is scaled up from the Material 3 defaults so text is comfortable for elderly eyes.
val OmniTypography = Typography(
    displayLarge = Base.displayLarge.copy(fontSize = 60.sp, lineHeight = 68.sp),
    displayMedium = Base.displayMedium.copy(fontSize = 50.sp, lineHeight = 58.sp),
    displaySmall = Base.displaySmall.copy(fontSize = 42.sp, lineHeight = 50.sp),
    headlineLarge = Base.headlineLarge.copy(fontSize = 36.sp, lineHeight = 44.sp, fontWeight = FontWeight.Bold),
    headlineMedium = Base.headlineMedium.copy(fontSize = 32.sp, lineHeight = 40.sp, fontWeight = FontWeight.Bold),
    headlineSmall = Base.headlineSmall.copy(fontSize = 30.sp, lineHeight = 38.sp, fontWeight = FontWeight.SemiBold),
    titleLarge = Base.titleLarge.copy(fontSize = 28.sp, lineHeight = 36.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = Base.titleMedium.copy(fontSize = 24.sp, lineHeight = 32.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = Base.titleSmall.copy(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = Base.bodyLarge.copy(fontSize = 22.sp, lineHeight = 30.sp),
    bodyMedium = Base.bodyMedium.copy(fontSize = 20.sp, lineHeight = 28.sp),
    bodySmall = Base.bodySmall.copy(fontSize = 18.sp, lineHeight = 24.sp),
    labelLarge = Base.labelLarge.copy(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = Base.labelMedium.copy(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold),
    labelSmall = Base.labelSmall.copy(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium),
)
