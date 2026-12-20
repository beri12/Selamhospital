import 'dart:async';

import 'package:material_ui/material_ui.dart';
import 'package:selam_core/selam_core.dart';
import 'package:selam_ui/selam_ui.dart';

import 'chart_screen.dart';
import 'notice.dart';
import 'services.dart';

/// The nursing station: every admitted patient here, highest early warning
/// score first, as the clinical service orders them.
class WardScreen extends StatefulWidget {
  const WardScreen({super.key});

  @override
  State<WardScreen> createState() => _WardScreenState();
}

class _WardScreenState extends State<WardScreen> {
  List<Inpatient>? _patients;
  Map<String, PatientSummary> _names = <String, PatientSummary>{};
  String? _error;
  List<OutboxEntry> _refused = <OutboxEntry>[];
  StreamSubscription<OutboxStatus>? _statusSub;
  OutboxStatus _status = const OutboxStatus(pending: 0, failed: 0, sending: false);

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    if (_statusSub == null) {
      final NurseServices s = Services.of(context);
      _statusSub = s.outbox.status.listen((OutboxStatus st) async {
        final List<OutboxEntry> refused = (await s.outbox.entries()).where((OutboxEntry e) => e.refused).toList();
        if (mounted) {
          setState(() {
            _status = st;
            _refused = refused;
          });
        }
      });
      unawaited(s.outbox.refresh());
      unawaited(_load());
    }
  }

  @override
  void dispose() {
    unawaited(_statusSub?.cancel());
    super.dispose();
  }

  Future<void> _load() async {
    final NurseServices s = Services.of(context);
    try {
      final List<Inpatient> list = await s.ward.inpatients();
      Map<String, PatientSummary> names = _names;
      try {
        names = await s.ward.summaries(list.map((Inpatient p) => p.patientId));
      } on Object {
        // Without names the list still shows scores; each row says "Patient".
      }
      if (mounted) {
        setState(() {
          _patients = list;
          _names = names;
          _error = null;
        });
      }
    } on Object catch (e) {
      if (mounted) {
        setState(() => _error = refusalText(e));
      }
    }
  }

  Future<void> _signOut() async {
    final NurseServices s = Services.of(context);
    final ScaffoldMessengerState messenger = ScaffoldMessenger.of(context);
    final int waiting = await s.waitingToSend();
    if (waiting > 0) {
      // Signing out would leave doses on the phone that no one can send.
      messenger.showSnackBar(SnackBar(
        content: Text('$waiting ${waiting == 1 ? 'record is' : 'records are'} still waiting to send. '
            'Connect to the hospital network before signing out.'),
      ),);
      unawaited(s.outbox.drain());
      return;
    }
    await s.auth.signOut();
    s.user.value = null;
  }

  @override
  Widget build(BuildContext context) {
    final NurseServices s = Services.of(context);
    final SessionUser? me = s.user.value;
    final ThemeData theme = Theme.of(context);
    final List<Inpatient>? patients = _patients;
    return Scaffold(
      appBar: AppBar(
        title: const Text('Nursing station'),
        actions: <Widget>[
          Padding(
            padding: const EdgeInsets.symmetric(horizontal: SelamSpacing.sm),
            child: Center(child: SelamSyncChip(status: _status)),
          ),
          IconButton(tooltip: 'Sign out', icon: const Icon(Icons.logout), onPressed: _signOut),
        ],
      ),
      body: RefreshIndicator(
        onRefresh: () async {
          await s.outbox.drain();
          await _load();
        },
        child: ListView(
          padding: const EdgeInsets.all(SelamSpacing.md),
          children: <Widget>[
            if (me != null) Text('Signed in as ${me.fullName}', style: theme.textTheme.bodySmall),
            if (me?.mfaEnrolBy != null)
              Notice(
                tone: StatusTone.caution,
                text: 'Set up an authenticator app before ${wardTime(me!.mfaEnrolBy!)}. '
                    'After that this account cannot sign in without one. It is set up at a Selam workstation.',
              ),
            if (_refused.isNotEmpty)
              Notice(
                tone: StatusTone.critical,
                text: '${_refused.length} ${_refused.length == 1 ? 'record was' : 'records were'} refused by the '
                    'hospital system and not saved. Open the patient to see why.',
              ),
            if (_error != null) ...<Widget>[
              Notice(tone: StatusTone.critical, text: _error!),
              TextButton(onPressed: _load, child: const Text('Try again')),
            ],
            if (patients == null && _error == null)
              const Padding(
                padding: EdgeInsets.all(SelamSpacing.xl),
                child: Center(child: CircularProgressIndicator(semanticsLabel: 'Loading the ward')),
              ),
            if (patients != null && patients.isEmpty)
              const Padding(
                padding: EdgeInsets.all(SelamSpacing.lg),
                child: Text('No patients are admitted at this facility.'),
              ),
            for (final Inpatient p in patients ?? const <Inpatient>[])
              _PatientRow(
                patient: p,
                summary: _names[p.patientId],
                refused: _refused.where((OutboxEntry e) => e.subjectId == p.patientId).length,
                onOpen: () async {
                  await Navigator.of(context).push(MaterialPageRoute<void>(
                    builder: (_) => ChartScreen(patientId: p.patientId, summary: _names[p.patientId]),
                  ),);
                  await _load();
                },
              ),
          ],
        ),
      ),
    );
  }
}

class _PatientRow extends StatelessWidget {
  const _PatientRow({required this.patient, required this.summary, required this.refused, required this.onOpen});

  final Inpatient patient;
  final PatientSummary? summary;
  final int refused;
  final VoidCallback onOpen;

  @override
  Widget build(BuildContext context) {
    final ThemeData theme = Theme.of(context);
    final String name = summary?.displayName ?? 'Patient';
    final String details = <String?>[
      summary?.medicalRecordNumber,
      if (summary?.ageYears != null) '${summary!.ageYears} y',
      'Since ${wardTime(patient.since)}',
    ].whereType<String>().join(' · ');
    return Card(
      child: InkWell(
        onTap: onOpen,
        child: Padding(
          padding: const EdgeInsets.all(SelamSpacing.md),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: <Widget>[
              Semantics(button: true, child: Text(name, style: theme.textTheme.titleMedium)),
              Text(details, style: theme.textTheme.bodySmall),
              const SizedBox(height: SelamSpacing.sm),
              RiskChip(score: patient.latestScore, risk: patient.latestRisk),
              const SizedBox(height: SelamSpacing.xs),
              Text(
                <String>[
                  if (patient.latestObservedAt != null) 'Observed ${wardTime(patient.latestObservedAt!)}',
                  '${patient.activeMedicines} active ${patient.activeMedicines == 1 ? 'medicine' : 'medicines'}',
                  if (refused > 0) '$refused refused',
                ].join(' · '),
                style: theme.textTheme.bodySmall,
              ),
            ],
          ),
        ),
      ),
    );
  }
}
