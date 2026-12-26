import 'package:material_ui/material_ui.dart';

/// The phone apps' palette: teal on light grey, white cards. Status colours
/// (critical, caution, verified, info) are the same as on the workstation, so
/// a warning means the same thing on either.
abstract final class SelamColors {
  /// White text on this clears 4.5 to 1. The lighter [tealBright] is for
  /// shapes and large numbers only, never for text on white.
  static const Color teal = Color(0xFF0E8196);
  static const Color tealBright = Color(0xFF19A2B8);
  static const Color tealDeep = Color(0xFF0A5F6E);
  static const Color tealSoft = Color(0xFFE3F4F7);
  static const Color ink = Color(0xFF15181C);
  static const Color slate = Color(0xFF4F5761);
  static const Color mute = Color(0xFF6A727C);
  static const Color line = Color(0xFFE7E9ED);
  static const Color canvas = Color(0xFFF3F4F6);

  /// Search fields and quiet panels inside a white card.
  static const Color well = Color(0xFFF0F1F4);

  /// The app's mark and the floating bars.
  static const Color night = Color(0xFF1B1E22);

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
  /// primary lifts to a pale teal that still clears 4.5 to 1 on it, and critical red
  /// lightens because a saturated red on a dark surface reads as a smudge.
  static const ColorScheme wardDark = ColorScheme(
    brightness: Brightness.dark,
    primary: Color(0xFF7FD6E4),
    onPrimary: Color(0xFF00363F),
    primaryContainer: Color(0xFF0B4A55),
    onPrimaryContainer: Color(0xFFCDEFF5),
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
