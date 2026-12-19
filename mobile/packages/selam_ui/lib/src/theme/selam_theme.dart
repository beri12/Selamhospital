import 'package:flutter/material.dart';

import 'selam_colors.dart';
import 'selam_spacing.dart';

abstract final class SelamTheme {
  static ThemeData light() => _build(SelamColors.light);
  static ThemeData wardDark() => _build(SelamColors.wardDark);

  static ThemeData _build(ColorScheme scheme) {
    final TextTheme text = _textTheme(scheme);
    return ThemeData(
      useMaterial3: true,
      colorScheme: scheme,
      scaffoldBackgroundColor:
          scheme.brightness == Brightness.light ? SelamColors.canvas : scheme.surface,
      textTheme: text,
      visualDensity: VisualDensity.compact,
      splashFactory: InkSparkle.splashFactory,
      filledButtonTheme: FilledButtonThemeData(
        style: FilledButton.styleFrom(
          minimumSize: const Size.fromHeight(kMinTouchTarget),
          shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(SelamRadius.button)),
          textStyle: text.labelLarge,
        ),
      ),
      outlinedButtonTheme: OutlinedButtonThemeData(
        style: OutlinedButton.styleFrom(
          minimumSize: const Size.fromHeight(kMinTouchTarget),
          side: BorderSide(color: scheme.outline),
          shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(SelamRadius.button)),
        ),
      ),
      cardTheme: CardTheme(
        elevation: 0,
        color: scheme.surface,
        shape: RoundedRectangleBorder(
          side: BorderSide(color: scheme.outline),
          borderRadius: BorderRadius.circular(SelamRadius.card),
        ),
      ),
      inputDecorationTheme: InputDecorationTheme(
        filled: true,
        fillColor: scheme.surface,
        contentPadding: const EdgeInsets.symmetric(
          horizontal: SelamSpacing.md,
          vertical: SelamSpacing.md,
        ),
        border: OutlineInputBorder(
          borderRadius: BorderRadius.circular(SelamRadius.field),
          borderSide: BorderSide(color: scheme.outline),
        ),
      ),
      chipTheme: ChipThemeData(
        shape: const StadiumBorder(),
        labelStyle: text.labelSmall,
        padding: const EdgeInsets.symmetric(horizontal: SelamSpacing.sm),
      ),
      navigationBarTheme: NavigationBarThemeData(
        height: 72,
        backgroundColor: scheme.surface,
        indicatorColor: scheme.primaryContainer,
        labelBehavior: NavigationDestinationLabelBehavior.alwaysShow,
      ),
    );
  }

  /// Latin script sits at 1.5 line height, Ethiopic needs 1.8. The locale picks
  /// the text theme, so Amharic never looks cramped.
  static TextTheme _textTheme(ColorScheme scheme) {
    const String display = 'SpaceGrotesk';
    const String body = 'Inter';
    return TextTheme(
      headlineLarge: TextStyle(
          fontFamily: display, fontSize: 32, fontWeight: FontWeight.w700, letterSpacing: -0.5, color: scheme.onSurface),
      headlineSmall: TextStyle(
          fontFamily: display, fontSize: 24, fontWeight: FontWeight.w700, letterSpacing: -0.3, color: scheme.onSurface),
      titleMedium: TextStyle(fontFamily: body, fontSize: 17, fontWeight: FontWeight.w600, color: scheme.onSurface),
      bodyLarge: TextStyle(fontFamily: body, fontSize: 16, height: 1.55, color: scheme.onSurface),
      bodyMedium: TextStyle(fontFamily: body, fontSize: 15, height: 1.55, color: scheme.onSurface),
      bodySmall: TextStyle(fontFamily: body, fontSize: 13, height: 1.5, color: scheme.onSurfaceVariant),
      labelLarge: const TextStyle(fontFamily: body, fontSize: 15, fontWeight: FontWeight.w700),
      labelSmall: TextStyle(
          fontFamily: body, fontSize: 12, fontWeight: FontWeight.w600, letterSpacing: 0.4, color: scheme.onSurfaceVariant),
    );
  }

  static TextTheme ethiopic(TextTheme base) => base.apply(fontFamily: 'NotoSansEthiopic').copyWith(
        bodyLarge: base.bodyLarge?.copyWith(height: 1.8),
        bodyMedium: base.bodyMedium?.copyWith(height: 1.8),
      );
}
