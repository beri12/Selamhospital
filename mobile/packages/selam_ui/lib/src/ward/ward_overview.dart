import 'package:material_ui/material_ui.dart';
import 'package:selam_core/selam_core.dart';

import '../theme/selam_colors.dart';
import '../theme/selam_spacing.dart';
import '../widgets/selam_layout.dart';
import 'ward_widgets.dart';

/// The ward at a glance: how many are admitted, broken down by their latest
/// early warning score, and how many that score sends to a doctor now. Every
/// figure is counted from the list the clinical service returned.

/// Medium or high, or one parameter at 3: the score asks for a doctor.
bool needsReview(Inpatient p) =>
    p.latestRisk?.escalate == true || p.latestRisk == WardRisk.lowMedium;

List<StatBar> riskBars(List<Inpatient> patients) {
  int count(bool Function(WardRisk?) test) =>
      patients.where((Inpatient p) => test(p.latestRisk)).length;
  return <StatBar>[
    StatBar(
        label: 'High',
        value: count((WardRisk? r) => r == WardRisk.high),
        color: SelamColors.critical,),
    StatBar(
      label: 'Medium',
      value: count(
          (WardRisk? r) => r == WardRisk.medium || r == WardRisk.lowMedium,),
      color: SelamColors.caution,
    ),
    StatBar(
        label: 'Low',
        value: count((WardRisk? r) => r == WardRisk.low),
        color: SelamColors.tealBright,),
    StatBar(
      label: 'Not scored',
      value: count((WardRisk? r) => r == null || r == WardRisk.incomplete),
      color: SelamColors.mute,
    ),
  ];
}

class WardOverview extends StatelessWidget {
  const WardOverview({required this.patients, this.onShowReview, super.key});

  final List<Inpatient> patients;

  /// Filters the list to those needing review, where the screen offers that.
  final VoidCallback? onShowReview;

  @override
  Widget build(BuildContext context) {
    final int review = patients.where(needsReview).length;
    return Column(
      children: <Widget>[
        SelamStatCard(
          icon: Icons.south_east,
          label: 'Admitted',
          value: patients.length,
          caption: 'Admitted here, by latest score',
          bars: riskBars(patients),
        ),
        SelamStatCard(
          icon: Icons.north_east,
          label: 'Need a doctor now',
          value: review,
          caption: review == 0
              ? 'No score asks for review'
              : 'Score medium, high, or one parameter red',
          onTap: review == 0 ? null : onShowReview,
        ),
      ],
    );
  }
}

/// One admitted patient, as a card: initials, name, record number, details,
/// the latest early warning score and a footer line from the screen.
class InpatientCard extends StatelessWidget {
  const InpatientCard({
    required this.patient,
    required this.summary,
    required this.onOpen,
    this.footer,
    super.key,
  });

  final Inpatient patient;
  final PatientSummary? summary;
  final VoidCallback onOpen;
  final String? footer;

  @override
  Widget build(BuildContext context) {
    final ThemeData theme = Theme.of(context);
    final String name = summary?.displayName ?? 'Patient';
    final String details = <String?>[
      if (summary?.ageYears != null) '${summary!.ageYears} y',
      if (summary?.sex != null) _sex(summary!.sex!),
      'Admitted ${wardTime(patient.since)}',
    ].whereType<String>().join(' · ');
    return SelamSurface(
      onTap: onOpen,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: <Widget>[
          Row(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: <Widget>[
              SelamInitials(
                  name: summary?.restricted == true ? null : summary?.fullName,
                  size: 44,),
              const SizedBox(width: SelamSpacing.sm + SelamSpacing.xs),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: <Widget>[
                    Semantics(
                        button: true,
                        child: Text(name, style: theme.textTheme.titleMedium),),
                    Text(details, style: theme.textTheme.bodySmall),
                  ],
                ),
              ),
              if (summary?.medicalRecordNumber != null)
                Text(
                  summary!.medicalRecordNumber!,
                  style: theme.textTheme.labelSmall?.copyWith(
                      color: SelamColors.teal, fontWeight: FontWeight.w700,),
                ),
            ],
          ),
          const SizedBox(height: SelamSpacing.sm + SelamSpacing.xs),
          RiskChip(score: patient.latestScore, risk: patient.latestRisk),
          if (footer != null) ...<Widget>[
            const SizedBox(height: SelamSpacing.xs),
            Text(footer!, style: theme.textTheme.bodySmall),
          ],
        ],
      ),
    );
  }
}

String _sex(String s) => switch (s) {
      'MALE' => 'Male',
      'FEMALE' => 'Female',
      _ => 'Sex: ${s.toLowerCase()}',
    };

/// The top of a patient's chart: initials, name, age, sex and record number,
/// and the latest vital signs from the chart, with when they were taken.
class PatientHero extends StatelessWidget {
  const PatientHero({required this.summary, required this.latest, super.key});

  final PatientSummary? summary;

  /// The newest observation not entered in error, if any.
  final Observation? latest;

  @override
  Widget build(BuildContext context) {
    final ThemeData theme = Theme.of(context);
    final PatientSummary? p = summary;
    final Observation? o = latest;
    return SelamSurface(
      child: Column(
        children: <Widget>[
          Row(
            children: <Widget>[
              SelamInitials(
                  name: p?.restricted == true ? null : p?.fullName, size: 64,),
              const SizedBox(width: SelamSpacing.md),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: <Widget>[
                    Text(p?.displayName ?? 'Patient',
                        style: theme.textTheme.headlineSmall,),
                    if (p?.medicalRecordNumber != null)
                      Text(
                        'MRN ${p!.medicalRecordNumber}',
                        style: theme.textTheme.labelSmall?.copyWith(
                            color: SelamColors.teal,
                            fontWeight: FontWeight.w700,),
                      ),
                  ],
                ),
              ),
              if (p?.ageYears != null)
                _Bubble(
                    text: '${p!.ageYears}', label: 'Age ${p.ageYears} years',),
              if (p?.sex != null)
                _Bubble(
                    text: p!.sex == 'MALE'
                        ? 'M'
                        : p.sex == 'FEMALE'
                            ? 'F'
                            : '–',
                    label: _sex(p.sex!),),
            ],
          ),
          const SizedBox(height: SelamSpacing.md),
          Container(
            width: double.infinity,
            padding: const EdgeInsets.all(SelamSpacing.sm + SelamSpacing.xs),
            decoration: BoxDecoration(
              color: SelamColors.well,
              borderRadius: BorderRadius.circular(SelamRadius.panel),
            ),
            child: o == null
                ? Text('No observations this stay.',
                    style: theme.textTheme.bodySmall,)
                : Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: <Widget>[
                      Row(
                        children: <Widget>[
                          _Vital(
                            icon: Icons.favorite_border,
                            label: 'Heart rate',
                            value: o.heartRate == null
                                ? '–'
                                : '${o.heartRate} bpm',
                          ),
                          _Vital(
                            icon: Icons.water_drop_outlined,
                            label: 'BP',
                            spoken: 'Blood pressure',
                            value: o.systolicBp == null
                                ? '–'
                                : '${o.systolicBp}/${o.diastolicBp ?? '–'}',
                          ),
                          _Vital(
                            icon: Icons.thermostat_outlined,
                            label: 'Temperature',
                            value: o.temperature == null
                                ? '–'
                                : '${o.temperature!.toStringAsFixed(1)}°C',
                          ),
                        ],
                      ),
                      const SizedBox(height: SelamSpacing.sm),
                      Text(
                          'Taken ${wardTime(o.observedAt)} by ${o.recordedByName}',
                          style: theme.textTheme.bodySmall,),
                    ],
                  ),
          ),
        ],
      ),
    );
  }
}

class _Bubble extends StatelessWidget {
  const _Bubble({required this.text, required this.label});

  final String text;
  final String label;

  @override
  Widget build(BuildContext context) {
    return Semantics(
      label: label,
      child: ExcludeSemantics(
        child: Container(
          margin: const EdgeInsets.only(left: SelamSpacing.xs + 2),
          width: 40,
          height: 40,
          alignment: Alignment.center,
          decoration: BoxDecoration(
            shape: BoxShape.circle,
            border: Border.all(color: SelamColors.line, width: 1.5),
          ),
          child: Text(text,
              style: Theme.of(context)
                  .textTheme
                  .labelLarge
                  ?.copyWith(color: SelamColors.ink),),
        ),
      ),
    );
  }
}

class _Vital extends StatelessWidget {
  const _Vital({required this.icon, required this.label, required this.value, this.spoken});

  final IconData icon;
  final String label;

  /// What a screen reader says, when [label] is an abbreviation.
  final String? spoken;
  final String value;

  @override
  Widget build(BuildContext context) {
    final ThemeData theme = Theme.of(context);
    return Expanded(
      child: Semantics(
        label: '${spoken ?? label} $value',
        child: ExcludeSemantics(
          child: Row(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: <Widget>[
              Icon(icon, size: 18, color: SelamColors.teal),
              const SizedBox(width: SelamSpacing.xs),
              Flexible(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: <Widget>[
                    Text(
                      label,
                      style: theme.textTheme.bodySmall?.copyWith(fontSize: 11),
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                    ),
                    Text(value,
                        style: theme.textTheme.titleMedium
                            ?.copyWith(fontSize: 15),),
                  ],
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}
