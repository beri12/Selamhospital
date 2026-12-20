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
  const InpatientsScreen({super.key});

  @override
  State<InpatientsScreen> createState() => _InpatientsScreenState();
}

class _InpatientsScreenState extends State<InpatientsScreen> {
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

  /// Medium or high, or one parameter at 3: the score asks for a doctor.
  static bool _needsReview(Inpatient p) => p.latestRisk?.escalate == true || p.latestRisk == WardRisk.lowMedium;

  @override
  Widget build(BuildContext context) {
    final DoctorServices s = Services.of(context);
    final ThemeData theme = Theme.of(context);
    final List<Inpatient>? all = _patients;
    final int review = all?.where(_needsReview).length ?? 0;
    final List<Inpatient> shown = (all ?? const <Inpatient>[]).where((Inpatient p) => !_onlyReview || _needsReview(p)).toList();
    final SessionUser? me = s.user.value;
    return Scaffold(
      appBar: AppBar(
        title: const Text('Inpatients'),
        actions: <Widget>[
          IconButton(
            tooltip: 'Sign out',
            icon: const Icon(Icons.logout),
            onPressed: () async {
              await s.auth.signOut();
              s.user.value = null;
            },
          ),
        ],
      ),
      body: RefreshIndicator(
        onRefresh: _load,
        child: ListView(
          padding: const EdgeInsets.all(SelamSpacing.md),
          children: <Widget>[
            if (me != null) Text('Signed in as ${me.fullName}', style: theme.textTheme.bodySmall),
            if (me?.mfaEnrolBy != null)
              SelamNotice(
                tone: StatusTone.caution,
                text: 'Set up an authenticator app before ${wardTime(me!.mfaEnrolBy!)}. '
                    'After that this account cannot sign in without one. It is set up at a Selam workstation.',
              ),
            if (_error != null) ...<Widget>[
              SelamNotice(tone: StatusTone.critical, text: _error!),
              TextButton(onPressed: _load, child: const Text('Try again')),
            ],
            if (all == null && _error == null)
              const Padding(
                padding: EdgeInsets.all(SelamSpacing.xl),
                child: Center(child: CircularProgressIndicator(semanticsLabel: 'Loading the inpatients')),
              ),
            if (all != null) ...<Widget>[
              SelamNotice(
                tone: review > 0 ? StatusTone.critical : StatusTone.info,
                text: review == 0
                    ? 'No admitted patient has a score that asks for a doctor now.'
                    : '$review ${review == 1 ? 'patient has' : 'patients have'} an early warning score '
                        'that asks for a doctor now.',
              ),
              SwitchListTile(
                contentPadding: EdgeInsets.zero,
                title: const Text('Only those needing review'),
                value: _onlyReview,
                onChanged: (bool v) => setState(() => _onlyReview = v),
              ),
              if (shown.isEmpty)
                Padding(
                  padding: const EdgeInsets.all(SelamSpacing.md),
                  child: Text(all.isEmpty ? 'No patients are admitted at this facility.' : 'No one needs review.'),
                ),
            ],
            for (final Inpatient p in shown)
              Card(
                child: InkWell(
                  onTap: () async {
                    await Navigator.of(context).push(MaterialPageRoute<void>(
                      builder: (_) => ChartScreen(patientId: p.patientId, summary: _names[p.patientId]),
                    ),);
                    await _load();
                  },
                  child: Padding(
                    padding: const EdgeInsets.all(SelamSpacing.md),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: <Widget>[
                        Semantics(
                          button: true,
                          child: Text(_names[p.patientId]?.displayName ?? 'Patient', style: theme.textTheme.titleMedium),
                        ),
                        Text(
                          <String?>[
                            _names[p.patientId]?.medicalRecordNumber,
                            if (_names[p.patientId]?.ageYears != null) '${_names[p.patientId]!.ageYears} y',
                            'Admitted ${wardTime(p.since)}',
                          ].whereType<String>().join(' · '),
                          style: theme.textTheme.bodySmall,
                        ),
                        const SizedBox(height: SelamSpacing.sm),
                        RiskChip(score: p.latestScore, risk: p.latestRisk),
                        if (p.latestObservedAt != null)
                          Text('Observed ${wardTime(p.latestObservedAt!)}', style: theme.textTheme.bodySmall),
                      ],
                    ),
                  ),
                ),
              ),
          ],
        ),
      ),
    );
  }
}
