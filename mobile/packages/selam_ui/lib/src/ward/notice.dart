import 'package:material_ui/material_ui.dart';
import 'package:selam_core/selam_core.dart';
import '../theme/selam_colors.dart';
import '../theme/selam_spacing.dart';
import '../widgets/selam_status_chip.dart';

/// A sentence the nurse must read, announced to a screen reader.
class SelamNotice extends StatelessWidget {
  const SelamNotice({super.key, required this.tone, required this.text});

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

/// The service's own sentence for a refusal, or a plain one for no network.
String refusalText(Object e) => switch (e) {
      ApiException(:final ApiError error) => error.message,
      OfflineException() => 'The hospital network could not be reached. Check the Wi-Fi and try again.',
      _ => 'That did not work. Try again.',
    };
