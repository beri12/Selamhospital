import 'dart:async';

import 'package:material_ui/material_ui.dart';
import 'package:selam_core/selam_core.dart';
import 'package:selam_ui/selam_ui.dart';

import 'chart_screen.dart';
import 'services.dart';

/// The nursing station: every admitted patient here, highest early warning
/// score first, as the clinical service orders them.
class WardScreen extends StatefulWidget {
  const WardScreen({this.appName = 'Selam Nurse', this.chartActions, super.key});

  final String appName;

  /// Buttons the app adds to a patient's chart, such as other parts of the record.
  final List<Widget> Function(BuildContext context, String patientId, PatientSummary? summary)? chartActions;

  @override
  State<WardScreen> createState() => _WardScreenState();
}

class _WardScreenState extends State<WardScreen> {
  List<Inpatient>? _patients;
  Map<String, PatientSummary> _names = <String, PatientSummary>{};
  String? _error;
  List<OutboxEntry> _refused = <OutboxEntry>[];
  StreamSubscription<OutboxStatus>? _statusSub;
  OutboxStatus _status =
      const OutboxStatus(pending: 0, failed: 0, sending: false);
  String _query = '';

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    if (_statusSub == null) {
      final NurseServices s = Services.of(context);
      _statusSub = s.outbox.status.listen((OutboxStatus st) async {
        final List<OutboxEntry> refused = (await s.outbox.entries())
            .where((OutboxEntry e) => e.refused)
            .toList();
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
      messenger.showSnackBar(
        SnackBar(
          content: Text(
              '$waiting ${waiting == 1 ? 'record is' : 'records are'} still waiting to send. '
              'Connect to the hospital network before signing out.'),
        ),
      );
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
    final List<Inpatient>? patients = _patients;
    final List<Inpatient> shown = (patients ?? const <Inpatient>[])
        .where((Inpatient p) => _matches(p, _names[p.patientId], _query))
        .toList();
    return Scaffold(
      body: SafeArea(
        child: RefreshIndicator(
          onRefresh: () async {
            await s.outbox.drain();
            await _load();
          },
          child: ListView(
            padding: const EdgeInsets.fromLTRB(SelamSpacing.md, SelamSpacing.sm,
                SelamSpacing.md, SelamSpacing.xl,),
            children: <Widget>[
              SelamAppHeader(
                appName: widget.appName,
                userName: me?.fullName,
                onSignOut: _signOut,
                trailing: <Widget>[SelamSyncChip(status: _status)],
              ),
              const SelamPageTitle('Nursing station',
                  subtitle: 'Highest early warning score first',),
              if (me?.mfaEnrolBy != null)
                SelamNotice(
                  tone: StatusTone.caution,
                  text:
                      'Set up an authenticator app before ${wardTime(me!.mfaEnrolBy!)}. '
                      'After that this account cannot sign in without one. It is set up at a Selam workstation.',
                ),
              if (_refused.isNotEmpty)
                SelamNotice(
                  tone: StatusTone.critical,
                  text:
                      '${_refused.length} ${_refused.length == 1 ? 'record was' : 'records were'} refused by the '
                      'hospital system and not saved. Open the patient to see why.',
                ),
              if (_error != null) ...<Widget>[
                SelamNotice(tone: StatusTone.critical, text: _error!),
                TextButton(onPressed: _load, child: const Text('Try again')),
              ],
              if (patients == null && _error == null)
                const Padding(
                  padding: EdgeInsets.all(SelamSpacing.xl),
                  child: Center(
                      child: CircularProgressIndicator(
                          semanticsLabel: 'Loading the ward',),),
                ),
              if (patients != null) ...<Widget>[
                WardOverview(patients: patients),
                SelamSearchField(
                    hint: 'Search by name or MRN',
                    onChanged: (String v) => setState(() => _query = v),),
              ],
              if (patients != null && patients.isEmpty)
                const Padding(
                  padding: EdgeInsets.all(SelamSpacing.lg),
                  child: Text('No patients are admitted at this facility.'),
                ),
              if (patients != null && patients.isNotEmpty && shown.isEmpty)
                Padding(
                  padding: const EdgeInsets.all(SelamSpacing.lg),
                  child: Text('No admitted patient matches "$_query".'),
                ),
              for (final Inpatient p in shown)
                InpatientCard(
                  patient: p,
                  summary: _names[p.patientId],
                  footer: _footer(
                      p,
                      _refused
                          .where((OutboxEntry e) => e.subjectId == p.patientId)
                          .length,),
                  onOpen: () async {
                    await Navigator.of(context).push(
                      MaterialPageRoute<void>(
                        builder: (_) => ChartScreen(
                            patientId: p.patientId,
                            summary: _names[p.patientId],
                            actions: widget.chartActions,),
                      ),
                    );
                    await _load();
                  },
                ),
            ],
          ),
        ),
      ),
    );
  }
}

String _footer(Inpatient p, int refused) => <String>[
      if (p.latestObservedAt != null)
        'Observed ${wardTime(p.latestObservedAt!)}',
      '${p.activeMedicines} active ${p.activeMedicines == 1 ? 'medicine' : 'medicines'}',
      if (refused > 0) '$refused refused',
    ].join(' · ');

/// Name or record number, ignoring case. A restricted patient matches only by record number.
bool _matches(Inpatient p, PatientSummary? s, String query) {
  final String q = query.trim().toLowerCase();
  if (q.isEmpty) return true;
  return (s?.medicalRecordNumber?.toLowerCase().contains(q) ?? false) ||
      (s?.restricted != true &&
          (s?.fullName?.toLowerCase().contains(q) ?? false));
}
