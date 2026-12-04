package com.senparmitech.attendancetracker.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

// Legacy palette aliases retained so all secondary screens stay compatible
val Navy950 = Color(0xFF08111F)
val Navy900 = Color(0xFF101D30)
val Navy850 = Color(0xFF15253D)
val Navy800 = Color(0xFF192B45)
val Navy700 = Color(0xFF22395A)
val Slate800 = Color(0xFF26394F)
val Slate700 = Color(0xFF354E6B)
val Slate500 = Color(0xFF64748B)
val Slate400 = Color(0xFF94A3B8)
val Slate300 = Color(0xFFCBD5E1)
val Slate200 = Color(0xFFE2E8F0)
val Slate50  = Color(0xFFF8FAFC)

// Royal blue primary (#2858C7 per DESIGN.md) and Eclaro Soaring Eagles green accents
val RoyalBlue = Color(0xFF2858C7)
val Blue600 = Color(0xFF2858C7)
val Blue500 = Color(0xFF2858C7)
val Blue400 = Color(0xFF60A5FA)

val EclaroLimeDark  = Color(0xFFA5CF45)
val EclaroGreenLight = Color(0xFF5F8E19)

// Light mode tokens per DESIGN.md
val LightPage    = Color(0xFFF4F7FB)
val LightSurface = Color(0xFFFFFFFF)
val LightSubtle  = Color(0xFFEDF2F8)
val LightBorder  = Color(0xFFDCE4EE)
val LightBorderStrong = Color(0xFFC4D1E0)

// Dark mode tokens per DESIGN.md
val DarkPage    = Color(0xFF08111F)
val DarkSurface = Color(0xFF101D30)
val DarkSubtle  = Color(0xFF15253D)
val DarkBorder  = Color(0xFF26394F)
val DarkBorderStrong = Color(0xFF354E6B)

// Semantic attendance status colors (always paired with letter P/X/L/E/R)
val PresentGreen  = Color(0xFF15803D)
val PresentBg     = Color(0xFFDCFCE7)
val PresentDarkFg = Color(0xFF4ADE80)
val PresentDarkBg = Color(0xFF143524)

val AbsentRed     = Color(0xFFB91C1C)
val AbsentBg      = Color(0xFFFEE2E2)
val AbsentDarkFg  = Color(0xFFF87171)
val AbsentDarkBg  = Color(0xFF3B1820)

val LateYellow    = Color(0xFFB45309)
val LateBg        = Color(0xFFFEF3C7)
val LateDarkFg    = Color(0xFFFBBF24)
val LateDarkBg    = Color(0xFF3A2A12)

val ExcusedBlue   = Color(0xFF1D4ED8)
val ExcusedBg     = Color(0xFFDBEAFE)
val ExcusedDarkFg = Color(0xFF60A5FA)
val ExcusedDarkBg = Color(0xFF162B4D)

val RecitedPurple = Color(0xFF6D28D9)
val RecitedBg     = Color(0xFFEDE9FE)
val RecitedDarkFg = Color(0xFFC084FC)
val RecitedDarkBg = Color(0xFF2B1C48)

// Shape tokens per DESIGN.md
val PanelRadius   = 14.dp
val ControlRadius = 9.dp
val CrestRadius   = 10.dp

@Immutable
data class EclaroColors(
    val isDark: Boolean,
    val page: Color,
    val surface: Color,
    val surfaceSubtle: Color,
    val border: Color,
    val borderStrong: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val primary: Color,
    val onPrimary: Color,
    val link: Color,
    val brandAccent: Color,
    val presentFg: Color,
    val presentBg: Color,
    val absentFg: Color,
    val absentBg: Color,
    val lateFg: Color,
    val lateBg: Color,
    val excusedFg: Color,
    val excusedBg: Color,
    val recitedFg: Color,
    val recitedBg: Color
)

val DarkEclaroColors = EclaroColors(
    isDark = true,
    page = DarkPage,
    surface = DarkSurface,
    surfaceSubtle = DarkSubtle,
    border = DarkBorder,
    borderStrong = DarkBorderStrong,
    textPrimary = Color(0xFFF8FAFC),
    textSecondary = Color(0xFFCBD5E1),
    textMuted = Color(0xFF94A3B8),
    primary = RoyalBlue,
    onPrimary = Color(0xFFFFFFFF),
    link = Color(0xFF6BA6FF),
    brandAccent = EclaroLimeDark,
    presentFg = PresentDarkFg,
    presentBg = PresentDarkBg,
    absentFg = AbsentDarkFg,
    absentBg = AbsentDarkBg,
    lateFg = LateDarkFg,
    lateBg = LateDarkBg,
    excusedFg = ExcusedDarkFg,
    excusedBg = ExcusedDarkBg,
    recitedFg = RecitedDarkFg,
    recitedBg = RecitedDarkBg
)

val LightEclaroColors = EclaroColors(
    isDark = false,
    page = LightPage,
    surface = LightSurface,
    surfaceSubtle = LightSubtle,
    border = LightBorder,
    borderStrong = LightBorderStrong,
    textPrimary = Color(0xFF0F172A),
    textSecondary = Color(0xFF334155),
    textMuted = Color(0xFF64748B),
    primary = RoyalBlue,
    onPrimary = Color(0xFFFFFFFF),
    link = RoyalBlue,
    brandAccent = EclaroGreenLight,
    presentFg = PresentGreen,
    presentBg = PresentBg,
    absentFg = AbsentRed,
    absentBg = AbsentBg,
    lateFg = LateYellow,
    lateBg = LateBg,
    excusedFg = ExcusedBlue,
    excusedBg = ExcusedBg,
    recitedFg = RecitedPurple,
    recitedBg = RecitedBg
)

val LocalAppColors = staticCompositionLocalOf { DarkEclaroColors }
