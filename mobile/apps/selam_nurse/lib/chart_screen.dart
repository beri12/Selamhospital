import 'dart:async';

import 'package:material_ui/material_ui.dart';
import 'package:selam_core/selam_core.dart';
import 'package:selam_ui/selam_ui.dart';

import 'dose_sheet.dart';
import 'services.dart';
import 'witness_sheet.dart';

/// One patient's ward chart: observations, and the medication administration
/// record for this stay.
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
  List<OutboxEntry> _local = <OutboxEntry>[];
  String? _error;
  String? _message;
  StreamSubscription<OutboxStatus>? _statusSub;

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    if (_statusSub == null) {
      final NurseServices s = Services.of(context);
      // When a queued dose reaches the server, the record is read again.
      _statusSub = s.outbox.status.listen((_) => unawaited(_load()));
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
    final List<OutboxEntry> local =
        (await s.outbox.entries()).where((OutboxEntry e) => e.subjectId == widget.patientId).toList();
    try {
      final (List<Observation>, List<MarLine>) both =
          await (s.ward.observations(widget.patientId), s.ward.medications(widget.patientId)).wait;
      if (mounted) {
        setState(() {
          _observations = both.$1;
          _mar = both.$2;
          _local = local;
          _error = null;
        });
      }
    } on ParallelWaitError<(List<Observation>?, List<MarLine>?), (AsyncError?, AsyncError?)> catch (e) {
      if (mounted) {
        setState(() {
          _local = local;
          _error = refusalText((e.errors.$1 ?? e.errors.$2)!.error);
        });
      }
    }
  }

  void _say(String message) => setState(() => _message = message);

  Future<void> _recordObservations() async {
    final Observation? saved = await Navigator.of(context).push(MaterialPageRoute<Observation>(
      builder: (_) => ObservationForm(ward: Services.of(context).ward, patientId: widget.patientId, clock: Services.of(context).clock),
    ),);
    if (saved != null) {
      _say(saved.risk == null
          ? 'Observations recorded.'
          : 'Observations recorded. Early warning score '
              '${saved.score == null ? '' : '${saved.score}: '}${saved.risk!.meaning}.'
              '${saved.risk!.escalate ? ' Escalate to the doctor and the nurse in charge now.' : ''}',);
      await _load();
    }
  }

  Future<void> _observationInError(Observation o) async {
    final String? reason = await askReason(context, 'Why is this set entered in error?');
    if (reason == null || !mounted) {
      return;
    }
    try {
      await Services.of(context).ward.observationInError(o.id, reason);
      _say('Marked entered in error. It stays on the chart, struck through.');
    } on Object catch (e) {
      _say(refusalText(e));
    }
    await _load();
  }

  Future<void> _dose(MarLine line, {required bool given}) async {
    final DoseOutcome? outcome = await showModalBottomSheet<DoseOutcome>(
      context: context,
      isScrollControlled: true,
      builder: (_) => DoseSheet(
        patientId: widget.patientId,
        line: line,
        given: given,
        queuedGivenAt: _queuedGivenAt(line.orderId),
      ),
    );
    if (outcome == null || !mounted) {
      return;
    }
    switch (outcome) {
      case DoseRecorded():
        _say('${line.medicineName} recorded.');
      case DoseQueued():
        _say('${line.medicineName} saved on this phone. It will be sent when the network is back.');
      case DoseAwaitingWitness(:final Administration administration):
        _say('${line.medicineName} recorded. A second nurse must witness it now.');
        await _witness(line, administration);
    }
    await _load();
  }

  Future<void> _witness(MarLine line, Administration a) async {
    final Administration? done = await showModalBottomSheet<Administration>(
      context: context,
      isScrollControlled: true,
      builder: (_) => WitnessSheet(medicineName: line.medicineName, administration: a),
    );
    if (done != null) {
      _say('${line.medicineName} witnessed by ${done.witnessedByName}.');
      await _load();
    }
  }

  Future<void> _administrationInError(Administration a) async {
    final String? reason = await askReason(context, 'Why is this entry wrong?');
    if (reason == null || !mounted) {
      return;
    }
    try {
      await Services.of(context).ward.administrationInError(a.id, reason);
      _say('Marked entered in error. It stays on the record, struck through.');
    } on Object catch (e) {
      _say(refusalText(e));
    }
    await _load();
  }

  /// Doses given on this phone that the server has not seen yet. A second
  /// dose within the hour needs a reason even when the first is still queued.
  DateTime? _queuedGivenAt(String orderId) {
    DateTime? latest;
    for (final OutboxEntry e in _local) {
      if (!e.refused && e.body['orderId'] == orderId && e.body['outcome'] == 'GIVEN') {
        final DateTime t = DateTime.parse(e.body['administeredAt'] as String);
        if (latest == null || t.isAfter(latest)) {
          latest = t;
        }
      }
    }
    return latest;
  }

  @override
  Widget build(BuildContext context) {
    final NurseServices s = Services.of(context);
    final SessionUser? me = s.user.value;
    final String name = widget.summary?.displayName ?? 'Patient';
    return DefaultTabController(
      length: 2,
      child: Scaffold(
        appBar: AppBar(
          title: Text(name),
          actions: widget.actions?.call(context, widget.patientId, widget.summary),
          bottom: const TabBar(tabs: <Tab>[Tab(text: 'Observations'), Tab(text: 'Medicines')]),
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
            if (_message != null)
              Padding(
                padding: const EdgeInsets.symmetric(horizontal: SelamSpacing.md),
                child: SelamNotice(tone: StatusTone.info, text: _message!),
              ),
            if (_error != null)
              Padding(
                padding: const EdgeInsets.symmetric(horizontal: SelamSpacing.md),
                child: SelamNotice(tone: StatusTone.critical, text: _error!),
              ),
            for (final OutboxEntry e in _local.where((OutboxEntry e) => e.refused))
              Padding(
                padding: const EdgeInsets.symmetric(horizontal: SelamSpacing.md),
                child: SelamAlertBanner(
                  title: 'Not saved: ${e.label ?? 'a record from this phone'}',
                  body: '${e.lastError ?? 'The hospital system refused it.'} Record it again if it was given.',
                  acknowledgeLabel: 'I have dealt with this',
                  onAcknowledge: () async {
                    await s.outbox.acknowledge(e.id);
                    await _load();
                  },
                ),
              ),
            Expanded(
              child: TabBarView(
                children: <Widget>[
                  _ObservationsTab(
                    observations: _observations,
                    canRecord: me?.canRecordObservations ?? false,
                    onRecord: _recordObservations,
                    onEnteredInError: _observationInError,
                    onRefresh: _load,
                  ),
                  _MedicinesTab(
                    lines: _mar,
                    local: _local,
                    canGive: me?.canAdministerMedication ?? false,
                    onGive: (MarLine l) => _dose(l, given: true),
                    onNotGiven: (MarLine l) => _dose(l, given: false),
                    onWitness: _witness,
                    onEnteredInError: _administrationInError,
                    onRefresh: _load,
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

class _ObservationsTab extends StatelessWidget {
  const _ObservationsTab({
    required this.observations,
    required this.canRecord,
    required this.onRecord,
    required this.onEnteredInError,
    required this.onRefresh,
  });

  final List<Observation>? observations;
  final bool canRecord;
  final VoidCallback onRecord;
  final ValueChanged<Observation> onEnteredInError;
  final Future<void> Function() onRefresh;

  @override
  Widget build(BuildContext context) {
    final List<Observation>? list = observations;
    return RefreshIndicator(
      onRefresh: onRefresh,
      child: ListView(
        padding: const EdgeInsets.all(SelamSpacing.md),
        children: <Widget>[
          if (canRecord) FilledButton.icon(onPressed: onRecord, icon: const Icon(Icons.add), label: const Text('Record observations')),
          if (list == null) const Center(child: Padding(padding: EdgeInsets.all(SelamSpacing.lg), child: CircularProgressIndicator())),
          if (list != null && list.isEmpty)
            const Padding(padding: EdgeInsets.all(SelamSpacing.md), child: Text('No observations in the last seven days.')),
          for (final Observation o in list ?? const <Observation>[]) ...<Widget>[
            ObservationTile(observation: o, onEnteredInError: canRecord ? () => onEnteredInError(o) : null),
            const Divider(),
          ],
        ],
      ),
    );
  }
}

class _MedicinesTab extends StatelessWidget {
  const _MedicinesTab({
    required this.lines,
    required this.local,
    required this.canGive,
    required this.onGive,
    required this.onNotGiven,
    required this.onWitness,
    required this.onEnteredInError,
    required this.onRefresh,
  });

  final List<MarLine>? lines;
  final List<OutboxEntry> local;
  final bool canGive;
  final ValueChanged<MarLine> onGive;
  final ValueChanged<MarLine> onNotGiven;
  final void Function(MarLine, Administration) onWitness;
  final ValueChanged<Administration> onEnteredInError;
  final Future<void> Function() onRefresh;

  @override
  Widget build(BuildContext context) {
    final List<MarLine>? list = lines;
    final ThemeData theme = Theme.of(context);
    return RefreshIndicator(
      onRefresh: onRefresh,
      child: ListView(
        padding: const EdgeInsets.all(SelamSpacing.md),
        children: <Widget>[
          if (list == null) const Center(child: Padding(padding: EdgeInsets.all(SelamSpacing.lg), child: CircularProgressIndicator())),
          if (list != null && list.isEmpty)
            const Padding(padding: EdgeInsets.all(SelamSpacing.md), child: Text('No active medication orders this stay.')),
          for (final MarLine line in list ?? const <MarLine>[])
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
                      for (final OutboxEntry e in local.where((OutboxEntry e) => !e.refused && e.body['orderId'] == line.orderId))
                        Padding(
                          padding: const EdgeInsets.only(top: SelamSpacing.sm),
                          child: SelamStatusChip(
                            label: '${e.body['outcome'] == 'GIVEN' ? 'Given' : 'Not given'} at '
                                '${wardTime(DateTime.parse(e.body['administeredAt'] as String))}: waiting to send',
                            tone: StatusTone.info,
                            icon: Icons.cloud_upload_outlined,
                          ),
                        ),
                      for (final Administration a in line.administrations.take(5))
                        Padding(
                          padding: const EdgeInsets.only(top: SelamSpacing.sm),
                          child: Row(
                            children: <Widget>[
                              Expanded(
                                child: Text(
                                  a.enteredInError ? 'Entered in error: ${a.errorReason}' : administrationSentence(a),
                                  style: a.enteredInError
                                      ? theme.textTheme.bodySmall?.copyWith(decoration: TextDecoration.lineThrough)
                                      : theme.textTheme.bodySmall,
                                ),
                              ),
                              if (canGive && !a.enteredInError && a.status == AdministrationStatus.awaitingWitness)
                                TextButton(onPressed: () => onWitness(line, a), child: const Text('Witness')),
                              if (canGive && !a.enteredInError)
                                IconButton(
                                  tooltip: 'Entered in error',
                                  icon: const Icon(Icons.undo, size: 18),
                                  onPressed: () => onEnteredInError(a),
                                ),
                            ],
                          ),
                        ),
                      if (canGive)
                        Padding(
                          padding: const EdgeInsets.only(top: SelamSpacing.sm),
                          child: Row(
                            children: <Widget>[
                              // The theme makes buttons full width, so each takes half the row.
                              Expanded(child: FilledButton(onPressed: () => onGive(line), child: const Text('Give'))),
                              const SizedBox(width: SelamSpacing.sm),
                              Expanded(
                                child: OutlinedButton(onPressed: () => onNotGiven(line), child: const Text('Not given')),
                              ),
                            ],
                          ),
                        ),
                    ],
                  ),
                ),
              ),
            ),
        ],
      ),
    );
  }
}

/// Asks for a written reason of at least ten characters; null if cancelled.
Future<String?> askReason(BuildContext context, String question) {
  final TextEditingController reason = TextEditingController();
  return showDialog<String>(
    context: context,
    builder: (BuildContext context) => StatefulBuilder(
      builder: (BuildContext context, StateSetter setState) => AlertDialog(
        title: Text(question),
        content: TextField(
          controller: reason,
          autofocus: true,
          maxLines: 3,
          decoration: const InputDecoration(labelText: 'Reason (at least ten characters)'),
          onChanged: (_) => setState(() {}),
        ),
        actions: <Widget>[
          TextButton(onPressed: () => Navigator.pop(context), child: const Text('Cancel')),
          FilledButton(
            onPressed: reason.text.trim().length < 10 ? null : () => Navigator.pop(context, reason.text.trim()),
            child: const Text('Mark entered in error'),
          ),
        ],
      ),
    ),
  ).whenComplete(reason.dispose);
}
