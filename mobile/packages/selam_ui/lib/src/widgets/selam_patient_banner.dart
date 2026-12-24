import 'package:material_ui/material_ui.dart';
import 'package:selam_core/selam_core.dart';

import '../theme/selam_colors.dart';
import '../theme/selam_spacing.dart';
import 'selam_status_chip.dart';

/// The pinned patient banner.
///
/// The allergy chip is part of this widget rather than something each screen
/// remembers to add, so no screen can render a patient header without it.
class SelamPatientBanner extends StatelessWidget {
  const SelamPatientBanner({required this.patient, this.trailing, super.key});

  final Patient patient;
  final Widget? trailing;

  @override
  Widget build(BuildContext context) {
    final ThemeData theme = Theme.of(context);
    return Container(
      padding: const EdgeInsets.all(SelamSpacing.md),
      decoration: BoxDecoration(
        color: theme.colorScheme.surface,
        border: Border(bottom: BorderSide(color: theme.colorScheme.outline)),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: <Widget>[
          Row(
            children: <Widget>[
              CircleAvatar(
                radius: 22,
                backgroundColor: SelamColors.ink,
                child: Text(
                  _initials(patient.fullName),
                  style: const TextStyle(color: Colors.white, fontWeight: FontWeight.w700),
                ),
              ),
              const SizedBox(width: SelamSpacing.md),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: <Widget>[
                    Text(patient.fullName, style: theme.textTheme.titleMedium),
                    Text(
                      <String?>[
                        patient.ageYears == null ? null : '${patient.ageYears} y',
                        patient.sex,
                        patient.medicalRecordNumber,
                        patient.bed,
                      ].whereType<String>().join('  '),
                      style: theme.textTheme.bodySmall,
                    ),
                  ],
                ),
              ),
              if (trailing != null) trailing!,
            ],
          ),
          if (patient.hasAllergies || patient.insurance != null) ...<Widget>[
            const SizedBox(height: SelamSpacing.sm),
            Wrap(
              spacing: SelamSpacing.sm,
              runSpacing: SelamSpacing.xs,
              children: <Widget>[
                for (final String allergy in patient.allergies)
                  SelamStatusChip(
                    label: allergy,
                    tone: StatusTone.critical,
                    icon: Icons.warning_amber_rounded,
                    semanticPrefix: 'Allergy',
                  ),
                if (patient.insurance != null)
                  SelamStatusChip(label: patient.insurance!, tone: StatusTone.info),
              ],
            ),
          ],
        ],
      ),
    );
  }

  String _initials(String name) {
    final List<String> parts = name.trim().split(' ');
    if (parts.length < 2) {
      return name.isEmpty ? '?' : name.substring(0, 1).toUpperCase();
    }
    return (parts.first.substring(0, 1) + parts.last.substring(0, 1)).toUpperCase();
  }
}
