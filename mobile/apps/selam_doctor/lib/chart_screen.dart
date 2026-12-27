import 'dart:async';

import 'package:material_ui/material_ui.dart';
import 'package:selam_core/selam_core.dart';
import 'package:selam_ui/selam_ui.dart';

import 'services.dart';

/// One patient's ward chart. A doctor reads the observations and what was
/// given, and may chart a set of observations; medicines are ordered at the
/// workstation, and given by nurses.
class ChartScreen extends StatefulWidget {
  const ChartScreen({required this.patientId, required this.summary, this.actions, super.key});

  final String patientId;
  final PatientSummary? summary;
  final List<Widget> Function(BuildContext context, String patientId, PatientSummary? summary)? actions;

  @override
  State<ChartScreen> createState() => _ChartScreenState();
}

class _ChartScreenState extends State<ChartScreen> {
  List<Observation>? _observations;
  List<MarLine>? _mar;
  String? _error;
  String? _message;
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
      final (List<Observation>, List<MarLine>) both =
          await (s.ward.observations(widget.patientId), s.ward.medications(widget.patientId)).wait;
      if (mounted) {
        setState(() {
          _observations = both.$1;
          _mar = both.$2;
          _error = null;
        });
      }
    } on ParallelWaitError<(List<Observation>?, List<MarLine>?), (AsyncError?, AsyncError?)> catch (e) {
      if (mounted) {
        setState(() => _error = refusalText((e.errors.$1 ?? e.errors.$2)!.error));
      }
    }
  }

  Future<void> _record() async {
    final DoctorServices s = Services.of(context);
    final Observation? saved = await Navigator.of(context).push(MaterialPageRoute<Observation>(
      builder: (_) => ObservationForm(ward: s.ward, patientId: widget.patientId, clock: s.clock),
    ),);
    if (saved != null) {
      setState(() => _message = saved.risk == null
          ? 'Observations recorded.'
          : 'Observations recorded. Early warning score '
              '${saved.score == null ? '' : '${saved.score}: '}${saved.risk!.meaning}.',);
      await _load();
    }
  }

  @override
  Widget build(BuildContext context) {
    final SessionUser? me = Services.of(context).user.value;
    final ThemeData theme = Theme.of(context);
    final List<Observation>? obs = _observations;
    final List<MarLine>? mar = _mar;
    return DefaultTabController(
      length: 2,
      child: Scaffold(
        appBar: AppBar(
          title: Text(widget.summary?.displayName ?? 'Patient'),
          actions: widget.actions?.call(context, widget.patientId, widget.summary),
          bottom: const TabBar(tabs: <Tab>[Tab(text: 'Observations'), Tab(text: 'Medicines given')]),
        ),
        body: Column(
          children: <Widget>[
            Padding(
              padding: const EdgeInsets.fromLTRB(SelamSpacing.md, SelamSpacing.sm, SelamSpacing.md, 0),
              child: PatientHero(
                summary: widget.summary,
                latest: _observations?.where((Observation o) => !o.enteredInError).firstOrNull,
              ),
            ),
            for (final String? text in <String?>[_message, _error])
              if (text != null)
                Padding(
                  padding: const EdgeInsets.symmetric(horizontal: SelamSpacing.md),
                  child: SelamNotice(tone: text == _error ? StatusTone.critical : StatusTone.info, text: text),
                ),
            Expanded(
              child: TabBarView(
                children: <Widget>[
                  RefreshIndicator(
                    onRefresh: _load,
                    child: ListView(
                      padding: const EdgeInsets.all(SelamSpacing.md),
                      children: <Widget>[
                        if (me?.canRecordObservations ?? false)
                          FilledButton.icon(
                            onPressed: _record,
                            icon: const Icon(Icons.add),
                            label: const Text('Record observations'),
                          ),
                        if (obs == null && _error == null) const Center(child: CircularProgressIndicator()),
                        if (obs != null && obs.isEmpty)
                          const Padding(
                            padding: EdgeInsets.all(SelamSpacing.md),
                            child: Text('No observations in the last seven days.'),
                          ),
                        for (final Observation o in obs ?? const <Observation>[]) ...<Widget>[
                          ObservationTile(observation: o),
                          const Divider(),
                        ],
                      ],
                    ),
                  ),
                  RefreshIndicator(
                    onRefresh: _load,
                    child: ListView(
                      padding: const EdgeInsets.all(SelamSpacing.md),
                      children: <Widget>[
                        Text('Orders are changed at the workstation. Doses are given and recorded by nurses.',
                            style: theme.textTheme.bodySmall,),
                        if (mar != null && mar.isEmpty)
                          const Padding(
                            padding: EdgeInsets.all(SelamSpacing.md),
                            child: Text('No active medication orders this stay.'),
                          ),
                        for (final MarLine line in mar ?? const <MarLine>[])
                          Semantics(
                            container: true,
                            label: line.medicineName,
                            child: Card(
                              child: Padding(
                                padding: const EdgeInsets.all(SelamSpacing.md),
                                child: Column(
                                  crossAxisAlignment: CrossAxisAlignment.start,
                                  children: <Widget>[
                                    MarOrderHeader(line: line),
                                    for (final Administration a in line.administrations.take(10))
                                      Padding(
                                        padding: const EdgeInsets.only(top: SelamSpacing.xs),
                                        child: Text(
                                          a.enteredInError
                                              ? 'Entered in error: ${a.errorReason}'
                                              : administrationSentence(a),
                                          style: a.enteredInError
                                              ? theme.textTheme.bodySmall
                                                  ?.copyWith(decoration: TextDecoration.lineThrough)
                                              : theme.textTheme.bodySmall,
                                        ),
                                      ),
                                  ],
                                ),
                              ),
                            ),
                          ),
                      ],
                    ),
                  ),
                ],
              ),
            ),
          ],
        ),
      ),
    );
  }
}
