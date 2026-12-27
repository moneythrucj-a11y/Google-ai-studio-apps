package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val LocalForgeDarkColorScheme = darkColorScheme(
  primary = ForgeAmber,
  onPrimary = Color(0xFF1F1300),
  primaryContainer = ForgeAmberSoft,
  onPrimaryContainer = Color(0xFFFCD34D),
  secondary = EdgeCyan,
  onSecondary = Color(0xFF002133),
  secondaryContainer = EdgeCyanSoft,
  onSecondaryContainer = Color(0xFFBAE6FD),
  tertiary = VerifiedEmerald,
  onTertiary = Color(0xFF002116),
  tertiaryContainer = VerifiedEmeraldSoft,
  onTertiaryContainer = Color(0xFF6EE7B7),
  background = ObsidianBg,
  onBackground = SlateOnSurface,
  surface = SlateSurface,
  onSurface = SlateOnSurface,
  surfaceVariant = SlateSurfaceHigh,
  onSurfaceVariant = SlateOnSurfaceVariant,
  surfaceContainerLowest = ObsidianBg,
  surfaceContainerLow = SlateSurfaceLow,
  surfaceContainer = SlateSurface,
  surfaceContainerHigh = SlateSurfaceHigh,
  surfaceContainerHighest = SlateSurfaceHighest,
  outline = SlateOutline,
  outlineVariant = SlateOutlineVariant,
  error = SignalRose,
  onError = Color(0xFFFFFFFF),
  errorContainer = SignalRoseSoft,
  onErrorContainer = Color(0xFFFDA4AF),
)

private val LocalForgeLightColorScheme = lightColorScheme(
  primary = ForgeAmberDark,
  onPrimary = Color(0xFFFFFFFF),
  primaryContainer = ForgeAmberLightContainer,
  onPrimaryContainer = ForgeAmberOnLight,
  secondary = EdgeCyanDark,
  onSecondary = Color(0xFFFFFFFF),
  secondaryContainer = EdgeCyanLightContainer,
  onSecondaryContainer = EdgeCyanOnLight,
  tertiary = Color(0xFF047857),
  onTertiary = Color(0xFFFFFFFF),
  tertiaryContainer = Color(0xFFD1FAE5),
  onTertiaryContainer = Color(0xFF064E3B),
  background = PaperBg,
  onBackground = PaperOnSurface,
  surface = PaperSurface,
  onSurface = PaperOnSurface,
  surfaceVariant = PaperSurfaceHigh,
  onSurfaceVariant = PaperOnSurfaceVariant,
  surfaceContainerLowest = PaperSurface,
  surfaceContainerLow = PaperBg,
  surfaceContainer = PaperSurfaceHigh,
  surfaceContainerHigh = PaperSurfaceHighest,
  surfaceContainerHighest = Color(0xFFD5DFEC),
  outline = PaperOutline,
  outlineVariant = PaperOutlineVariant,
  error = Color(0xFFBE123C),
  onError = Color(0xFFFFFFFF),
  errorContainer = Color(0xFFFFE4E6),
  onErrorContainer = Color(0xFF881337),
)

val LocalForgeShapes = Shapes(
  extraSmall = RoundedCornerShape(6.dp),
  small = RoundedCornerShape(10.dp),
  medium = RoundedCornerShape(14.dp),
  large = RoundedCornerShape(18.dp),
  extraLarge = RoundedCornerShape(24.dp),
)

enum class ThemeMode {
  DARK,
  LIGHT,
  SYSTEM,
}

@Composable
fun LocalForgeTheme(
  themeMode: ThemeMode = ThemeMode.DARK,
  content: @Composable () -> Unit,
) {
  val isDark = when (themeMode) {
    ThemeMode.DARK -> true
    ThemeMode.LIGHT -> false
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
  }
  val colorScheme = if (isDark) LocalForgeDarkColorScheme else LocalForgeLightColorScheme

  MaterialTheme(
    colorScheme = colorScheme,
    typography = LocalForgeTypography,
    shapes = LocalForgeShapes,
    content = content,
  )
}
