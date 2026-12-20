import 'package:material_ui/material_ui.dart';

/// The same hexes as the web design system. A chip on the phone and a chip on
/// the workstation are the same colour, deliberately.
abstract final class SelamColors {
  static const Color teal = Color(0xFF0B6E6A);
  static const Color tealDeep = Color(0xFF084F4C);
  static const Color tealSoft = Color(0xFFE6F2F1);
  static const Color ink = Color(0xFF0C1B22);
  static const Color slate = Color(0xFF46606C);
  static const Color mute = Color(0xFF5E7682);
  static const Color line = Color(0xFFDDE5E9);
  static const Color canvas = Color(0xFFF2F6F7);

  static const Color critical = Color(0xFFB3261E);
  static const Color criticalSoft = Color(0xFFFBE9E7);
  static const Color caution = Color(0xFFB8651B);
  static const Color cautionSoft = Color(0xFFFBEEE1);
  static const Color verified = Color(0xFF1F7A43);
  static const Color verifiedSoft = Color(0xFFE4F2E9);
  static const Color info = Color(0xFF1C5D99);
  static const Color infoSoft = Color(0xFFE7F0F4);

  /// Reserved for anything the AI service produced. Nothing else may use it,
  /// so a clinician can always tell a draft from a record at a glance.
  static const Color assist = Color(0xFF5B4B8A);
  static const Color assistSoft = Color(0xFFEDE9F6);

  static const ColorScheme light = ColorScheme(
    brightness: Brightness.light,
    primary: teal,
    onPrimary: Colors.white,
    primaryContainer: tealSoft,
    onPrimaryContainer: tealDeep,
    secondary: slate,
    onSecondary: Colors.white,
    error: critical,
    onError: Colors.white,
    errorContainer: criticalSoft,
    onErrorContainer: Color(0xFF8E1D17),
    surface: Colors.white,
    onSurface: ink,
    onSurfaceVariant: mute,
    outline: line,
  );

  /// Night shifts work beside sleeping patients. Surfaces go to deep ink, the
  /// primary lifts to a mint that still clears 4.5 to 1 on it, and critical red
  /// lightens because a saturated red on a dark surface reads as a smudge.
  static const ColorScheme wardDark = ColorScheme(
    brightness: Brightness.dark,
    primary: Color(0xFF6FD3B6),
    onPrimary: Color(0xFF05312C),
    primaryContainer: Color(0xFF0E423D),
    onPrimaryContainer: Color(0xFFC7E8E4),
    secondary: Color(0xFF9FB6BF),
    onSecondary: Color(0xFF0C1B22),
    error: Color(0xFFF2B8B5),
    onError: Color(0xFF601410),
    errorContainer: Color(0xFF8C1D18),
    onErrorContainer: Color(0xFFF9DEDC),
    surface: ink,
    onSurface: Color(0xFFE6EEF1),
    onSurfaceVariant: Color(0xFF8AA7B2),
    outline: Color(0xFF22323B),
  );
}
