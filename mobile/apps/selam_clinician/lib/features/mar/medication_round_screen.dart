import 'package:material_ui/material_ui.dart';
import 'package:selam_ui/selam_ui.dart';

import 'administration_controller.dart';

/// The medication round. Scan the wristband, scan the pack, give.
///
/// The button is built from the state machine, so there is no path in the
/// widget tree that reaches an administration without both scans.
class MedicationRoundScreen extends StatelessWidget {
  const MedicationRoundScreen({required this.controller, super.key});

  final AdministrationController controller;

  @override
  Widget build(BuildContext context) {
    return ValueListenableBuilder<MarState>(
      valueListenable: controller,
      builder: (BuildContext context, MarState state, _) {
        return Scaffold(
          appBar: AppBar(
            title: Text(state.dose.drugName),
            bottom: PreferredSize(
              preferredSize: const Size.fromHeight(4),
              child: LinearProgressIndicator(value: _progress(state.step)),
            ),
          ),
          body: Padding(
            padding: const EdgeInsets.all(SelamSpacing.md),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: <Widget>[
                _ScanPanel(state: state, controller: controller),
                const SizedBox(height: SelamSpacing.md),
                _FiveRights(state: state),
                const Spacer(),
                if (state.step == MarStep.blocked)
                  SelamAlertBanner(
                    title: 'Stop, this does not match',
                    body: state.blockReason ?? '',
                    acknowledgeLabel: 'Choose an alternative',
                    onAcknowledge: () => Navigator.of(context).pop(),
                  )
                else
                  FilledButton(
                    onPressed: state.canGive ? () => controller.give() : null,
                    child: Text(state.step == MarStep.given ? 'Recorded' : 'Give and record'),
                  ),
              ],
            ),
          ),
        );
      },
    );
  }

  double _progress(MarStep step) => switch (step) {
        MarStep.scanPatient => 0.2,
        MarStep.scanMedicine => 0.55,
        MarStep.readyToGive => 0.85,
        MarStep.given => 1,
        MarStep.blocked => 1,
      };
}

class _ScanPanel extends StatelessWidget {
  const _ScanPanel({required this.state, required this.controller});

  final MarState state;
  final AdministrationController controller;

  @override
  Widget build(BuildContext context) {
    final (String title, String body) = switch (state.step) {
      MarStep.scanPatient => ('Scan the wristband', 'Hold the camera over the barcode on the patient wristband.'),
      MarStep.scanMedicine => ('${state.dose.patientName} confirmed', 'Now scan the medicine pack.'),
      MarStep.readyToGive => ('All five checks pass', '${state.dose.dose} ${state.dose.route.toLowerCase()}.'),
      MarStep.given => ('Recorded', 'Held locally and queued. It keeps the time you gave it.'),
      MarStep.blocked => ('Blocked', state.blockReason ?? ''),
    };

    return Card(
      child: Padding(
        padding: const EdgeInsets.all(SelamSpacing.md),
        child: Column(
          children: <Widget>[
            Text(title, style: Theme.of(context).textTheme.titleMedium),
            const SizedBox(height: SelamSpacing.sm),
            Text(body, textAlign: TextAlign.center, style: Theme.of(context).textTheme.bodySmall),
          ],
        ),
      ),
    );
  }
}

class _FiveRights extends StatelessWidget {
  const _FiveRights({required this.state});

  final MarState state;

  @override
  Widget build(BuildContext context) {
    final List<(String, bool)> checks = <(String, bool)>[
      ('Right patient, wristband scanned', state.rightPatient),
      ('Right medicine, pack scanned', state.rightMedicine),
      ('Right dose, ${state.dose.dose}', state.rightMedicine),
      ('Right route, ${state.dose.route}', state.rightMedicine),
      ('No allergy conflict', state.step != MarStep.blocked && state.scannedPatientId != null),
    ];

    return Card(
      child: Padding(
        padding: const EdgeInsets.all(SelamSpacing.md),
        child: Column(
          children: <Widget>[
            for (final (String label, bool done) in checks)
              Semantics(
                label: '$label, ${done ? 'checked' : 'not yet checked'}',
                excludeSemantics: true,
                child: ListTile(
                  dense: true,
                  contentPadding: EdgeInsets.zero,
                  leading: Icon(
                    done ? Icons.check_circle : Icons.schedule,
                    color: done ? SelamColors.verified : SelamColors.mute,
                    size: 20,
                  ),
                  title: Text(label),
                ),
              ),
          ],
        ),
      ),
    );
  }
}
