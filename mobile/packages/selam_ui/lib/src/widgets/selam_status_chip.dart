import 'package:material_ui/material_ui.dart';

import '../theme/selam_colors.dart';

enum StatusTone { neutral, info, success, caution, critical, assist }

/// Takes a tone, never a colour.
///
/// A screen cannot render a verified result in red by mistake, because it has
/// no way to pass red in. The icon carries the meaning as well as the colour,
/// so colour is never the only cue.
class SelamStatusChip extends StatelessWidget {
  const SelamStatusChip({
    required this.label,
    required this.tone,
    this.icon,
    this.semanticPrefix,
    super.key,
  });

  final String label;
  final StatusTone tone;
  final IconData? icon;
  final String? semanticPrefix;

  @override
  Widget build(BuildContext context) {
    final (Color fg, Color bg) = switch (tone) {
      StatusTone.neutral => (SelamColors.slate, SelamColors.canvas),
      StatusTone.info => (const Color(0xFF1F4A5C), SelamColors.infoSoft),
      StatusTone.success => (const Color(0xFF145C32), SelamColors.verifiedSoft),
      StatusTone.caution => (const Color(0xFF8A4A12), SelamColors.cautionSoft),
      StatusTone.critical => (const Color(0xFF8E1D17), SelamColors.criticalSoft),
      StatusTone.assist => (const Color(0xFF463771), SelamColors.assistSoft),
    };

    return Semantics(
      label: semanticPrefix == null ? label : '$semanticPrefix, $label',
      excludeSemantics: true,
      child: Container(
        padding: const EdgeInsets.symmetric(horizontal: 11, vertical: 6),
        decoration: BoxDecoration(color: bg, borderRadius: BorderRadius.circular(999)),
        child: Row(
          mainAxisSize: MainAxisSize.min,
          children: <Widget>[
            if (icon != null) ...<Widget>[
              Icon(icon, size: 14, color: fg),
              const SizedBox(width: 6),
            ],
            // A long label wraps inside the pill rather than running off a
            // narrow phone, where it would be cut and unread.
            Flexible(child: Text(label, style: TextStyle(color: fg, fontSize: 12, fontWeight: FontWeight.w700))),
          ],
        ),
      ),
    );
  }
}
