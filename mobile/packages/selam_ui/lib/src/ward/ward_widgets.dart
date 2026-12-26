import 'package:material_ui/material_ui.dart';
import 'package:selam_core/selam_core.dart';

import '../theme/selam_colors.dart';
import '../theme/selam_spacing.dart';
import '../widgets/selam_status_chip.dart';

/// Ward pieces the nurse and doctor apps both show. They only display what
/// the clinical service returned; neither app scores or decides anything here.

/// "14:05" today, "Mon 18 Dec 14:05" otherwise, in the phone's time zone.
String wardTime(DateTime t, {DateTime? now}) {
  final DateTime local = t.toLocal();
  final DateTime today = (now ?? DateTime.now()).toLocal();
  final String hm = '${local.hour.toString().padLeft(2, '0')}:${local.minute.toString().padLeft(2, '0')}';
  if (local.year == today.year && local.month == today.month && local.day == today.day) {
    return hm;
  }
  const List<String> days = <String>['Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun'];
  const List<String> months = <String>['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
  return '${days[local.weekday - 1]} ${local.day} ${months[local.month - 1]} $hm';
}

StatusTone riskTone(WardRisk? risk) => switch (risk) {
      WardRisk.high => StatusTone.critical,
      WardRisk.medium || WardRisk.lowMedium => StatusTone.caution,
      WardRisk.low => StatusTone.success,
      WardRisk.incomplete || null => StatusTone.neutral,
    };

/// The early warning score as a chip: the number and what it means, so the
/// colour is never the only cue.
class RiskChip extends StatelessWidget {
  const RiskChip({required this.score, required this.risk, super.key});

  final int? score;
  final WardRisk? risk;

  @override
  Widget build(BuildContext context) {
    final String label = risk == null
        ? 'No observations this stay'
        : score == null
            ? risk!.meaning
            : '$score · ${risk!.meaning}';
    return SelamStatusChip(
      label: label,
      tone: riskTone(risk),
      icon: risk?.escalate == true ? Icons.warning_amber_rounded : null,
      semanticPrefix: 'Early warning score',
    );
  }
}

/// One set of observations on the chart.
class ObservationTile extends StatelessWidget {
  const ObservationTile({required this.observation, this.onEnteredInError, super.key});

  final Observation observation;

  /// Offered only to someone who may record observations.
  final VoidCallback? onEnteredInError;

  @override
  Widget build(BuildContext context) {
    final Observation o = observation;
    final ThemeData theme = Theme.of(context);
    final List<String> values = <String>[
      if (o.respiratoryRate != null) 'RR ${o.respiratoryRate}',
      if (o.oxygenSaturation != null) 'SpO₂ ${o.oxygenSaturation}%${o.onOxygen == true ? ' on O₂' : ''}',
      if (o.systolicBp != null) 'BP ${o.systolicBp}/${o.diastolicBp ?? '–'}',
      if (o.heartRate != null) 'HR ${o.heartRate}',
      if (o.temperature != null) 'T ${o.temperature!.toStringAsFixed(1)}°C',
      if (o.consciousness != null) _avpu(o.consciousness!),
      if (o.painScore != null) 'Pain ${o.painScore}/10',
    ];
    final TextStyle? struck = o.enteredInError
        ? theme.textTheme.bodyMedium?.copyWith(decoration: TextDecoration.lineThrough, color: SelamColors.mute)
        : theme.textTheme.bodyMedium;
    return Semantics(
      container: true,
      label: 'Observations at ${wardTime(o.observedAt)}',
      child: Padding(
        padding: const EdgeInsets.symmetric(vertical: SelamSpacing.sm),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: <Widget>[
            Row(
              children: <Widget>[
                Expanded(child: Text(wardTime(o.observedAt), style: theme.textTheme.titleMedium)),
                if (onEnteredInError != null && !o.enteredInError)
                  TextButton(onPressed: onEnteredInError, child: const Text('Entered in error')),
              ],
            ),
            if (!o.enteredInError)
              Padding(
                padding: const EdgeInsets.only(top: SelamSpacing.xs),
                child: RiskChip(score: o.score, risk: o.risk),
              ),
            const SizedBox(height: SelamSpacing.xs),
            Text(values.isEmpty ? 'No values' : values.join(' · '), style: struck),
            if (o.note != null) Text(o.note!, style: theme.textTheme.bodySmall),
            Text(
              o.enteredInError ? 'Entered in error: ${o.errorReason}' : 'By ${o.recordedByName}',
              style: theme.textTheme.bodySmall?.copyWith(color: SelamColors.mute),
            ),
          ],
        ),
      ),
    );
  }

  static String _avpu(String c) => switch (c) {
        'ALERT' => 'Alert',
        'CONFUSION' => 'New confusion',
        'VOICE' => 'Responds to voice',
        'PAIN' => 'Responds to pain',
        'UNRESPONSIVE' => 'Unresponsive',
        _ => c,
      };
}

/// What was recorded against an order, in a sentence a nurse would say.
String administrationSentence(Administration a) {
  final String when = wardTime(a.administeredAt);
  final String what = a.given
      ? 'Given ${a.doseGiven ?? ''}${a.route == null ? '' : ' ${a.route!.toLowerCase()}'} by ${a.recordedByName} at $when'
      : 'Not given (${_notGiven(a.notGivenReason)}) — ${a.recordedByName} at $when';
  final String witness = switch (a.status) {
    AdministrationStatus.awaitingWitness => '. Waiting for a second nurse to witness',
    AdministrationStatus.witnessed => '. Witnessed by ${a.witnessedByName}',
    AdministrationStatus.recorded => '',
  };
  return what.replaceAll('  ', ' ') + witness;
}

String _notGiven(String? r) => switch (r) {
      'REFUSED' => 'refused by the patient',
      'NIL_BY_MOUTH' => 'nil by mouth',
      'UNAVAILABLE' => 'not available',
      'HELD' => 'held',
      'PATIENT_AWAY' => 'patient away from the ward',
      _ => 'other reason',
    };

/// The order part of a medication record line, without any action.
class MarOrderHeader extends StatelessWidget {
  const MarOrderHeader({required this.line, super.key});

  final MarLine line;

  @override
  Widget build(BuildContext context) {
    final ThemeData theme = Theme.of(context);
    final String how = <String?>[line.dose, line.route?.toLowerCase(), line.frequency?.toLowerCase()]
        .whereType<String>()
        .join(' · ');
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: <Widget>[
        Row(
          children: <Widget>[
            Expanded(child: Text(line.medicineName, style: theme.textTheme.titleMedium)),
            if (line.controlled)
              const Flexible(
                child: SelamStatusChip(label: 'Controlled: witness needed', tone: StatusTone.info, icon: Icons.verified_user),
              ),
          ],
        ),
        if (how.isNotEmpty) Text(how, style: theme.textTheme.bodyMedium),
        if (line.instructions != null) Text(line.instructions!, style: theme.textTheme.bodySmall),
        if (line.orderedByName != null)
          Text('Ordered by ${line.orderedByName}', style: theme.textTheme.bodySmall?.copyWith(color: SelamColors.mute)),
        if (line.allergyWarning != null)
          Padding(
            padding: const EdgeInsets.only(top: SelamSpacing.sm),
            child: Semantics(
              liveRegion: true,
              child: Container(
                padding: const EdgeInsets.all(SelamSpacing.sm),
                decoration: BoxDecoration(
                  color: SelamColors.criticalSoft,
                  borderRadius: BorderRadius.circular(SelamRadius.field),
                ),
                child: Row(
                  children: <Widget>[
                    const Icon(Icons.error_outline, color: SelamColors.critical, size: 18),
                    const SizedBox(width: SelamSpacing.sm),
                    Expanded(child: Text(line.allergyWarning!, style: const TextStyle(color: Color(0xFF8E1D17)))),
                  ],
                ),
              ),
            ),
          ),
        Padding(
          padding: const EdgeInsets.only(top: SelamSpacing.xs),
          child: Text(
            line.lastGivenAt == null ? 'Not given yet this stay' : 'Last given ${wardTime(line.lastGivenAt!)}',
            style: theme.textTheme.bodySmall,
          ),
        ),
      ],
    );
  }
}
