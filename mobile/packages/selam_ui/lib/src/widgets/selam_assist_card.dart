import 'package:material_ui/material_ui.dart';

import '../theme/selam_colors.dart';
import '../theme/selam_spacing.dart';

/// Everything the AI service produced appears in this frame and nowhere else.
///
/// onAccept is required, so a draft cannot reach a record without a clinician
/// doing something deliberate. The model and prompt version travel with the
/// accepted text to the audit trail.
class SelamAssistCard extends StatelessWidget {
  const SelamAssistCard({
    required this.draft,
    required this.modelVersion,
    required this.onAccept,
    required this.onDiscard,
    this.needsRewrite = false,
    super.key,
  });

  final String draft;
  final String modelVersion;
  final ValueChanged<String> onAccept;
  final VoidCallback onDiscard;

  /// Set when the draft contains phrasing that reads as a decision rather than
  /// a description. The clinician is asked to reword before accepting.
  final bool needsRewrite;

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.all(SelamSpacing.md),
      decoration: BoxDecoration(
        color: SelamColors.assistSoft,
        borderRadius: BorderRadius.circular(SelamRadius.card),
        border: Border.all(color: const Color(0xFFCFC6E6), style: BorderStyle.solid),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: <Widget>[
          Row(
            children: <Widget>[
              Container(
                padding: const EdgeInsets.symmetric(horizontal: 9, vertical: 3),
                decoration: BoxDecoration(
                  color: SelamColors.assist,
                  borderRadius: BorderRadius.circular(999),
                ),
                child: const Text(
                  'AI DRAFT',
                  style: TextStyle(color: Colors.white, fontSize: 10, fontWeight: FontWeight.w700),
                ),
              ),
              const SizedBox(width: SelamSpacing.sm),
              const Text(
                'Not in the record',
                style: TextStyle(color: Color(0xFF463771), fontSize: 12, fontWeight: FontWeight.w600),
              ),
            ],
          ),
          const SizedBox(height: SelamSpacing.sm),
          Text(draft, style: const TextStyle(color: Color(0xFF3B3058), height: 1.6)),
          if (needsRewrite) ...<Widget>[
            const SizedBox(height: SelamSpacing.sm),
            const Text(
              'This draft reads as a decision. Reword it in your own terms before accepting.',
              style: TextStyle(color: Color(0xFF8A4A12), fontSize: 12.5, fontWeight: FontWeight.w600),
            ),
          ],
          const SizedBox(height: SelamSpacing.md),
          Row(
            children: <Widget>[
              Expanded(
                child: FilledButton(
                  style: FilledButton.styleFrom(backgroundColor: SelamColors.assist),
                  onPressed: () => onAccept(draft),
                  child: const Text('Edit and accept'),
                ),
              ),
              const SizedBox(width: SelamSpacing.sm),
              OutlinedButton(onPressed: onDiscard, child: const Text('Discard')),
            ],
          ),
        ],
      ),
    );
  }
}
