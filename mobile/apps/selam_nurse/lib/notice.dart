import 'package:material_ui/material_ui.dart';
import 'package:selam_ui/selam_ui.dart';

/// A sentence the nurse must read, announced to a screen reader.
class Notice extends StatelessWidget {
  const Notice({super.key, required this.tone, required this.text});

  final StatusTone tone;
  final String text;

  @override
  Widget build(BuildContext context) {
    final Color bg = switch (tone) {
      StatusTone.critical => SelamColors.criticalSoft,
      StatusTone.caution => SelamColors.cautionSoft,
      _ => SelamColors.infoSoft,
    };
    return Semantics(
      liveRegion: true,
      child: Container(
        margin: const EdgeInsets.symmetric(vertical: SelamSpacing.sm),
        padding: const EdgeInsets.all(SelamSpacing.md),
        decoration: BoxDecoration(color: bg, borderRadius: BorderRadius.circular(SelamRadius.card)),
        child: Text(text),
      ),
    );
  }
}
