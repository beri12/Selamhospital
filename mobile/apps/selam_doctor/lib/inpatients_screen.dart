import 'dart:async';

import 'package:material_ui/material_ui.dart';
import 'package:selam_core/selam_core.dart';
import 'package:selam_ui/selam_ui.dart';

import 'chart_screen.dart';
import 'services.dart';

/// The admitted patients at the signed-in facility, highest early warning
/// score first, as the clinical service orders them. Those whose score asks
/// for a doctor now are counted at the top.
class InpatientsScreen extends StatefulWidget {
  const InpatientsScreen({this.appName = 'Selam Doctor', this.chartActions, super.key});

  final String appName;

  /// Buttons the app adds to a patient's chart, such as other parts of the record.
  final List<Widget> Function(BuildContext context, String patientId, PatientSummary? summary)? chartActions;

  @override
  State<InpatientsScreen> createState() => _InpatientsScreenState();
}

class _InpatientsScreenState extends State<InpatientsScreen> {
  String _query = '';
  List<Inpatient>? _patients;
  Map<String, PatientSummary> _names = <String, PatientSummary>{};
  String? _error;
  bool _onlyReview = false;
  bool _started = false;

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    if (!_started) {
      _started = true;
      unawaited(_load());
    }
  }

  Future<void> _load() async {
    final DoctorServices s = Services.of(context);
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

  @override
  Widget build(BuildContext context) {
    final DoctorServices s = Services.of(context);
    final List<Inpatient>? all = _patients;
    final List<Inpatient> shown = (all ?? const <Inpatient>[])
        .where((Inpatient p) => !_onlyReview || needsReview(p))
        .where((Inpatient p) => _matches(p, _names[p.patientId], _query))
        .toList();
    final SessionUser? me = s.user.value;
    return Scaffold(
      body: SafeArea(
        child: RefreshIndicator(
          onRefresh: _load,
          child: ListView(
            padding: const EdgeInsets.fromLTRB(SelamSpacing.md, SelamSpacing.sm,
                SelamSpacing.md, SelamSpacing.xl,),
            children: <Widget>[
              SelamAppHeader(
                appName: widget.appName,
                userName: me?.fullName,
                onSignOut: () async {
                  await s.auth.signOut();
                  s.user.value = null;
                },
              ),
              const SelamPageTitle('Inpatients',
                  subtitle: 'Highest early warning score first',),
              if (me?.mfaEnrolBy != null)
                SelamNotice(
                  tone: StatusTone.caution,
                  text:
                      'Set up an authenticator app before ${wardTime(me!.mfaEnrolBy!)}. '
                      'After that this account cannot sign in without one. It is set up at a Selam workstation.',
                ),
              if (_error != null) ...<Widget>[
                SelamNotice(tone: StatusTone.critical, text: _error!),
                TextButton(onPressed: _load, child: const Text('Try again')),
              ],
              if (all == null && _error == null)
                const Padding(
                  padding: EdgeInsets.all(SelamSpacing.xl),
                  child: Center(
                      child: CircularProgressIndicator(
                          semanticsLabel: 'Loading the inpatients',),),
                ),
              if (all != null) ...<Widget>[
                WardOverview(
                    patients: all,
                    onShowReview: () => setState(() => _onlyReview = true),),
                SelamSearchField(
                    hint: 'Search by name or MRN',
                    onChanged: (String v) => setState(() => _query = v),),
                Padding(
                  padding: const EdgeInsets.only(bottom: SelamSpacing.sm),
                  child: Wrap(
                    spacing: SelamSpacing.sm,
                    children: <Widget>[
                      ChoiceChip(
                        label: const Text('All patients'),
                        selected: !_onlyReview,
                        onSelected: (_) => setState(() => _onlyReview = false),
                      ),
                      ChoiceChip(
                        label: const Text('Only those needing review'),
                        selected: _onlyReview,
                        onSelected: (_) => setState(() => _onlyReview = true),
                      ),
                    ],
                  ),
                ),
                if (shown.isEmpty)
                  Padding(
                    padding: const EdgeInsets.all(SelamSpacing.md),
                    child: Text(
                      all.isEmpty
                          ? 'No patients are admitted at this facility.'
                          : _query.isNotEmpty
                              ? 'No admitted patient matches "$_query".'
                              : 'No one needs review.',
                    ),
                  ),
              ],
              for (final Inpatient p in shown)
                InpatientCard(
                  patient: p,
                  summary: _names[p.patientId],
                  footer: p.latestObservedAt == null
                      ? null
                      : 'Observed ${wardTime(p.latestObservedAt!)}',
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

/// Name or record number, ignoring case. A restricted patient matches only by record number.
bool _matches(Inpatient p, PatientSummary? s, String query) {
  final String q = query.trim().toLowerCase();
  if (q.isEmpty) return true;
  return (s?.medicalRecordNumber?.toLowerCase().contains(q) ?? false) ||
      (s?.restricted != true &&
          (s?.fullName?.toLowerCase().contains(q) ?? false));
}
