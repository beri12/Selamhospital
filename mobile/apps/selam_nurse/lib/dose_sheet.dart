import 'package:material_ui/material_ui.dart';
import 'package:selam_core/selam_core.dart';
import 'package:selam_ui/selam_ui.dart';

import 'notice.dart';
import 'services.dart';

sealed class DoseOutcome {
  const DoseOutcome();
}

/// The server accepted the dose.
class DoseRecorded extends DoseOutcome {
  const DoseRecorded();
}

/// Kept on the phone until the network is back.
class DoseQueued extends DoseOutcome {
  const DoseQueued();
}

/// A controlled medicine recorded; a second nurse must witness it now.
class DoseAwaitingWitness extends DoseOutcome {
  const DoseAwaitingWitness(this.administration);

  final Administration administration;
}

/// Records a dose given, or not given, against one order.
///
/// The idempotency key is made when the sheet opens. However many times the
/// nurse presses the button or the phone retries, the server records one dose.
class DoseSheet extends StatefulWidget {
  const DoseSheet({
    required this.patientId,
    required this.line,
    required this.given,
    this.queuedGivenAt,
    super.key,
  });

  final String patientId;
  final MarLine line;
  final bool given;

  /// A dose of this order given on this phone and not yet sent.
  final DateTime? queuedGivenAt;

  @override
  State<DoseSheet> createState() => _DoseSheetState();
}

class _DoseSheetState extends State<DoseSheet> {
  final String _key = Outbox.newIdempotencyKey();
  late final TextEditingController _dose = TextEditingController(text: widget.line.dose ?? '');
  late final TextEditingController _route = TextEditingController(text: widget.line.route ?? '');
  final TextEditingController _note = TextEditingController();
  final TextEditingController _override = TextEditingController();
  final TextEditingController _repeat = TextEditingController();
  String? _notGivenReason;
  DateTime? _at;
  bool _busy = false;
  String? _error;

  @override
  void dispose() {
    for (final TextEditingController c in <TextEditingController>[_dose, _route, _note, _override, _repeat]) {
      c.dispose();
    }
    super.dispose();
  }

  DateTime _when(NurseServices s) => _at ?? s.clock();

  bool _repeatNeeded(NurseServices s) {
    final DateTime at = _when(s);
    final DateTime? queued = widget.queuedGivenAt;
    return widget.given &&
        (widget.line.repeatNeedsReason(at) ||
            (queued != null && at.difference(queued).abs() < const Duration(minutes: 60)));
  }

  Future<void> _pickTime() async {
    final NurseServices s = Services.of(context);
    final DateTime now = s.clock();
    final TimeOfDay? t = await showTimePicker(context: context, initialTime: TimeOfDay.fromDateTime(_when(s)));
    if (t == null) {
      return;
    }
    DateTime at = DateTime(now.year, now.month, now.day, t.hour, t.minute);
    if (at.isAfter(now.add(const Duration(minutes: 5)))) {
      at = at.subtract(const Duration(days: 1));
    }
    setState(() => _at = at);
  }

  String? _check(NurseServices s) {
    final DateTime now = s.clock();
    final DateTime at = _when(s);
    if (now.difference(at) > const Duration(hours: 12)) {
      return 'A dose more than twelve hours ago cannot be recorded here. Tell the nurse in charge.';
    }
    if (!widget.given && _notGivenReason == null) {
      return 'Choose why it was not given.';
    }
    if (widget.given && widget.line.allergyWarning != null && _override.text.trim().length < 10) {
      return 'This medicine matches a recorded allergy. Write why it is given anyway, in at least ten characters, '
          'or do not give it.';
    }
    if (_repeatNeeded(s) && _repeat.text.trim().length < 5) {
      return 'This order was given less than an hour ago. Check the record, and write why it is due again.';
    }
    return null;
  }

  Future<void> _submit() async {
    final NurseServices s = Services.of(context);
    final String? problem = _check(s);
    if (problem != null) {
      setState(() => _error = problem);
      return;
    }
    final DoseInput dose = DoseInput(
      orderId: widget.line.orderId,
      idempotencyKey: _key,
      given: widget.given,
      administeredAt: _when(s),
      doseGiven: widget.given ? _dose.text.trim() : null,
      route: widget.given ? _route.text.trim() : null,
      notGivenReason: _notGivenReason,
      note: _note.text,
      allergyOverride: widget.line.allergyWarning == null ? null : _override.text,
      repeatReason: _repeatNeeded(s) ? _repeat.text : null,
    );
    setState(() {
      _busy = true;
      _error = null;
    });
    try {
      final DoseOutcome? outcome = widget.line.controlled && widget.given ? await _live(s, dose) : await _queued(s, dose);
      if (outcome != null && mounted) {
        Navigator.of(context).pop(outcome);
      }
    } finally {
      if (mounted) {
        setState(() => _busy = false);
      }
    }
  }

  /// A controlled medicine needs its witness now, and the witness needs the
  /// record the server made, so it is never queued.
  Future<DoseOutcome?> _live(NurseServices s, DoseInput dose) async {
    try {
      return DoseAwaitingWitness(await s.ward.administer(widget.patientId, dose));
    } on OfflineException {
      setState(() => _error = 'Not recorded: a controlled medicine is recorded only with a connection, because '
          'a second nurse must witness it at once. Connect and try again.',);
    } on ApiException catch (e) {
      setState(() => _error = e.error.message);
    }
    return null;
  }

  Future<DoseOutcome?> _queued(NurseServices s, DoseInput dose) async {
    // A refused attempt with this key was not saved by the server, so the same
    // key is used again once the nurse has corrected the form.
    final OutboxEntry entry = await s.outbox.enqueue(
      method: 'POST',
      path: WardApi.administrationsPath(widget.patientId),
      body: dose.toJson(),
      idempotencyKey: _key,
      occurredAt: dose.administeredAt,
      label: '${widget.line.medicineName}, ${widget.given ? 'given' : 'not given'} at ${wardTime(dose.administeredAt)}',
      subjectId: widget.patientId,
    );
    await s.outbox.drain();
    final Iterable<OutboxEntry> still = (await s.outbox.entries()).where((OutboxEntry e) => e.id == entry.id);
    if (still.isEmpty) {
      return const DoseRecorded();
    }
    if (still.first.refused) {
      // The nurse reads the reason here, on the form they can correct, so the
      // entry does not also wait on the chart.
      await s.outbox.acknowledge(entry.id);
      setState(() => _error = 'Not recorded: ${still.first.lastError}');
      return null;
    }
    return const DoseQueued();
  }

  @override
  Widget build(BuildContext context) {
    final NurseServices s = Services.of(context);
    final MarLine line = widget.line;
    final ThemeData theme = Theme.of(context);
    return Padding(
      padding: EdgeInsets.only(bottom: MediaQuery.viewInsetsOf(context).bottom),
      child: SafeArea(
        child: SingleChildScrollView(
          padding: const EdgeInsets.all(SelamSpacing.md),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: <Widget>[
              Text(widget.given ? 'Give ${line.medicineName}' : '${line.medicineName} not given',
                  style: theme.textTheme.headlineSmall,),
              const SizedBox(height: SelamSpacing.sm),
              MarOrderHeader(line: line),
              const SizedBox(height: SelamSpacing.md),
              Row(
                children: <Widget>[
                  Expanded(child: Text(_at == null ? 'Time: now' : 'Time: ${wardTime(_at!)}')),
                  TextButton(onPressed: _pickTime, child: const Text('Change time')),
                ],
              ),
              if (widget.given) ...<Widget>[
                TextField(controller: _dose, decoration: const InputDecoration(labelText: 'Dose given')),
                const SizedBox(height: SelamSpacing.sm),
                TextField(controller: _route, decoration: const InputDecoration(labelText: 'Route')),
              ] else
                DropdownButtonFormField<String>(
                  initialValue: _notGivenReason,
                  decoration: const InputDecoration(labelText: 'Why not given'),
                  items: const <DropdownMenuItem<String>>[
                    DropdownMenuItem<String>(value: 'REFUSED', child: Text('Refused by the patient')),
                    DropdownMenuItem<String>(value: 'NIL_BY_MOUTH', child: Text('Nil by mouth')),
                    DropdownMenuItem<String>(value: 'UNAVAILABLE', child: Text('Not available')),
                    DropdownMenuItem<String>(value: 'HELD', child: Text('Held')),
                    DropdownMenuItem<String>(value: 'PATIENT_AWAY', child: Text('Patient away from the ward')),
                    DropdownMenuItem<String>(value: 'OTHER', child: Text('Other')),
                  ],
                  onChanged: (String? v) => setState(() => _notGivenReason = v),
                ),
              if (widget.given && line.allergyWarning != null) ...<Widget>[
                const SizedBox(height: SelamSpacing.sm),
                TextField(
                  controller: _override,
                  maxLines: 2,
                  decoration: const InputDecoration(labelText: 'Why it is given despite the allergy'),
                ),
              ],
              if (_repeatNeeded(s)) ...<Widget>[
                const SizedBox(height: SelamSpacing.sm),
                const Notice(tone: StatusTone.caution, text: 'This order was given less than an hour ago.'),
                TextField(
                  controller: _repeat,
                  decoration: const InputDecoration(labelText: 'Why it is due again'),
                ),
              ],
              const SizedBox(height: SelamSpacing.sm),
              TextField(controller: _note, decoration: const InputDecoration(labelText: 'Note (optional)')),
              if (_error != null) Notice(tone: StatusTone.critical, text: _error!),
              const SizedBox(height: SelamSpacing.md),
              FilledButton(
                onPressed: _busy ? null : _submit,
                child: Text(widget.given ? 'Record as given' : 'Record as not given'),
              ),
            ],
          ),
        ),
      ),
    );
  }
}
