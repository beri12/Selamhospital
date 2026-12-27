import 'package:material_ui/material_ui.dart';
import 'package:selam_core/selam_core.dart';
import 'package:selam_ui/selam_ui.dart';

import '../services.dart';
import '../staff_api.dart';
import '../widgets.dart';
import 'plans.dart' show isoDay;

const List<(String, String, List<String>)> _stages = <(String, String, List<String>)>[
  ('collect', 'To collect', <String>['lab.collect']),
  ('receive', 'To receive', <String>['lab.process']),
  ('enter', 'To enter', <String>['lab.process']),
  ('verify', 'To verify', <String>['lab.verify']),
  ('released', 'Released', <String>['lab.process', 'lab.verify']),
];

/// The steps this person works on, as key and label. The laboratory service
/// refuses the others.
List<(String, String)> labSteps(SessionUser u) => <(String, String)>[
      for (final (String key, String label, List<String> permissions) in _stages)
        if (permissions.any(u.hasPermission)) (key, label),
    ];

/// The laboratory's worklist. Results are typed at a workstation, where the
/// analyser's own values can be compared; everything around that is here.
class LaboratoryScreen extends StatefulWidget {
  const LaboratoryScreen({super.key});

  @override
  State<LaboratoryScreen> createState() => _LaboratoryScreenState();
}

class _LaboratoryScreenState extends State<LaboratoryScreen> {
  String? _stage;
  int _round = 0;

  @override
  Widget build(BuildContext context) {
    final StaffServices s = Staff.of(context);
    final SessionUser me = s.user.value!;
    final List<(String, String)> steps = labSteps(me);
    final String stage = _stage ?? (me.hasPermission('lab.verify') ? 'verify' : steps.first.$1);
    return SectionPage(
      title: 'Laboratory',
      steps: steps,
      step: stage,
      onStep: (String v) => setState(() => _stage = v),
      above: stage == 'receive'
          ? Align(
              alignment: Alignment.centerLeft,
              child: StepButton(
                label: 'Receive a specimen',
                run: () async {
                  final String? code =
                      await askText(context, 'Receive a specimen', 'Barcode on the tube', 'Receive');
                  if (code == null) return false;
                  await s.api.receive(code);
                  return true;
                },
                done: () async => setState(() => _round++),
              ),
            )
          : stage == 'enter'
              ? const SelamNotice(tone: StatusTone.info, text: 'Results are entered at a workstation.')
              : null,
      child: Live<Named>(
        key: ValueKey<String>('$stage $_round'),
        load: () => s.api.labWork(stage),
        builder: (BuildContext context, Named data, Future<void> Function() reload) => <Widget>[
          if (data.rows.isEmpty) const EmptyList('Nothing at this step.'),
          for (final Json r in data.rows)
            WorkCard(
              title: r.text('testName') ?? '',
              lines: <String>[
                patientName(data.of(r)),
                joined(<String?>[r.text('specimenType'), r.text('barcode')]),
                joined(<String?>['Ordered ${wardTime(r.time('orderedAt')!)}', r.text('orderingClinicianName')]),
              ],
              chips: <Widget?>[
                priorityChip(r),
                if (r.flag('criticalPending'))
                  const SelamStatusChip(label: 'Critical', tone: StatusTone.critical, icon: Icons.warning_amber),
                if (r.flag('analyserSent') && stage == 'enter')
                  const SelamStatusChip(label: 'Analyser results waiting', tone: StatusTone.info),
              ],
              onTap: () async {
                await openPage(context, r.text('testName') ?? 'Test', _Order(r.id, patientName(data.of(r))));
                await reload();
              },
            ),
        ],
      ),
    );
  }
}

class _Order extends StatelessWidget {
  const _Order(this.id, this.patient);

  final String id;
  final String patient;

  @override
  Widget build(BuildContext context) {
    final StaffServices s = Staff.of(context);
    final SessionUser me = s.user.value!;
    return Live<Json>(
      load: () => s.api.labOrder(id),
      builder: (BuildContext context, Json o, Future<void> Function() reload) {
        final bool waiting = o.text('status') == 'AWAITING_COLLECTION';
        final List<Json> tubes =
            o.list('samples').where((Json t) => t.text('rejectedAt') == null && t.text('barcode') != null).toList();
        final List<Json> results = o.list('results');
        final bool toVerify = results.any((Json r) => r.text('status') == 'ENTERED');
        final bool critical = o.flag('criticalPending');
        return <Widget>[
          const SizedBox(height: SelamSpacing.md),
          WorkCard(
            title: patient,
            lines: <String>[
              joined(<String?>[words(o.text('status')), o.text('specimenType')]),
              joined(<String?>['Ordered ${wardTime(o.time('orderedAt')!)}', o.text('orderingClinicianName')]),
              if (waiting && o.text('container') != null) 'Use: ${o.text('container')}',
              if (waiting && o.text('collectionInstructions') != null) o.text('collectionInstructions')!,
              if (o.text('clinicalIndication') != null) 'For: ${o.text('clinicalIndication')}',
              if (o.text('instructions') != null) 'Doctor\'s note: ${o.text('instructions')}',
              for (final Json t in tubes) 'Barcode ${t.text('barcode')}',
            ],
            chips: <Widget?>[priorityChip(o)],
          ),
          if (waiting && o.list('samples').isNotEmpty)
            SelamNotice(
              tone: StatusTone.critical,
              text: 'Collect again. The last specimen was rejected: ${o.list('samples').last.text('rejectionReason')}',
            ),
          if (waiting && o.list('collectionProblems').isNotEmpty)
            SelamNotice(
              tone: StatusTone.caution,
              text: 'Not collected before: ${joined(<String?>[
                collectionProblems[o.list('collectionProblems').last.text('reason')],
                o.list('collectionProblems').last.text('note'),
              ])}',
            ),
          if (o.text('status') == 'COLLECTED' && me.hasPermission('lab.collect'))
            const SelamNotice(
              tone: StatusTone.info,
              text: 'Label the tube before you leave the patient. Labels are printed at a workstation, '
                  'under Laboratory, On the way to the laboratory.',
            ),
          if (waiting && me.hasPermission('lab.collect'))
            FilledButton(
              onPressed: () async {
                await openPage(context, 'Collect', CollectForm(order: o, patient: patient));
                await reload();
              },
              child: const Text('Collect the specimen'),
            ),
          for (final Json r in results)
            WorkCard(
              title: joined(<String?>[r.text('analyteName'), _value(r)]),
              lines: <String>[
                _range(r),
                if (r.text('source') == 'ANALYSER') 'From ${r.text('analyserName')}',
                joined(<String?>[
                  r.text('enteredByName') == null ? null : 'Entered by ${r.text('enteredByName')}',
                  r.text('verifiedByName') == null ? null : 'verified by ${r.text('verifiedByName')}',
                ]),
                if (r.text('criticalCalledTo') != null) 'Called to ${r.text('criticalCalledTo')}',
              ],
              chips: <Widget?>[_flag(r.text('flag'))],
            ),
          if (critical) ...<Widget>[
            const SelamNotice(
              tone: StatusTone.critical,
              text: 'Critical value. Telephone the ward or doctor, and have them read it back, before release.',
            ),
            if (me.hasPermission('lab.process') || me.hasPermission('lab.verify'))
              StepButton(
                label: 'Record the call',
                run: () async {
                  final String? to = await askText(
                    context,
                    'They read the value back',
                    'Who did you speak to?',
                    'They read it back',
                  );
                  if (to == null) return false;
                  await s.api.criticalCall(id, to);
                  return true;
                },
                done: reload,
              ),
          ],
          if (toVerify && !critical && me.hasPermission('lab.verify'))
            StepButton(
              label: 'Verify and release',
              run: () async {
                if (!await confirm(context, 'Release these results?',
                    'The doctor will see them as verified by you.', 'Verify and release',)) {
                  return false;
                }
                await s.api.verifyResults(id);
                return true;
              },
              done: reload,
            ),
        ];
      },
    );
  }
}

const Map<String, String> collectionProblems = <String, String>{
  'ABSENT': 'Patient not there',
  'DECLINED': 'Patient declined',
  'NOT_PREPARED': 'Not fasting or not prepared',
  'DIFFICULT': 'Could not draw enough',
  'NO_SUPPLIES': 'No tube or supplies',
  'OTHER': 'Other',
};

/// Who the patient is, before their specimen is recorded. The name is always
/// said aloud; the card number or date of birth is compared by the service, so
/// the date on the record is never shown here.
class CollectForm extends StatefulWidget {
  const CollectForm({required this.order, required this.patient, super.key});

  final Json order;
  final String patient;

  @override
  State<CollectForm> createState() => _CollectFormState();
}

class _CollectFormState extends State<CollectForm> {
  final TextEditingController _card = TextEditingController();
  final TextEditingController _witness = TextEditingController();
  bool _name = false;
  String _by = 'PATIENT';
  DateTime? _born;
  bool _busy = false;
  String? _error;

  @override
  void dispose() {
    _card.dispose();
    _witness.dispose();
    super.dispose();
  }

  bool get _ready =>
      _name &&
      (_card.text.trim().isNotEmpty || _born != null) &&
      (_by == 'PATIENT' || _witness.text.trim().isNotEmpty);

  Future<void> _send(Future<void> Function(StaffApi api) step) async {
    final StaffApi api = Staff.of(context).api;
    final NavigatorState navigator = Navigator.of(context);
    setState(() {
      _busy = true;
      _error = null;
    });
    try {
      await step(api);
      if (mounted) navigator.pop();
    } on Object catch (e) {
      if (mounted) setState(() => _error = unconfirmed(e, 'the laboratory list'));
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _problem() async {
    final String? reason = await showDialog<String>(
      context: context,
      builder: (BuildContext context) => SimpleDialog(
        title: const Text('Why was it not collected?'),
        children: <Widget>[
          for (final MapEntry<String, String> p in collectionProblems.entries)
            SimpleDialogOption(onPressed: () => Navigator.of(context).pop(p.key), child: Text(p.value)),
        ],
      ),
    );
    if (reason == null || !mounted) return;
    final String? note =
        await askText(context, collectionProblems[reason]!, 'Note', 'Save', required: reason == 'OTHER');
    if (note == null || !mounted) return;
    await _send((StaffApi api) => api.collectionProblem(
          widget.order.id,
          reason,
          note.trim().isEmpty ? null : note.trim(),
        ),);
  }

  @override
  Widget build(BuildContext context) => ListView(
        padding: const EdgeInsets.all(SelamSpacing.md),
        children: <Widget>[
          for (final Widget w in <Widget>[
            const Text('Ask for the full name and date of birth. Do not read them out.'),
            Wrap(
              spacing: SelamSpacing.sm,
              children: <Widget>[
                for (final (String key, String label) in const <(String, String)>[
                  ('PATIENT', 'The patient answers'),
                  ('RELATIVE', 'A relative'),
                  ('STAFF', 'Staff who know them'),
                ])
                  ChoiceChip(
                    label: Text(label),
                    selected: _by == key,
                    onSelected: (_) => setState(() => _by = key),
                  ),
              ],
            ),
            if (_by != 'PATIENT')
              TextField(
                controller: _witness,
                maxLength: 160,
                decoration: const InputDecoration(labelText: 'Their name'),
                onChanged: (_) => setState(() {}),
              ),
            CheckboxListTile(
              contentPadding: EdgeInsets.zero,
              controlAffinity: ListTileControlAffinity.leading,
              title: Text('The name they said is ${widget.patient}'),
              value: _name,
              onChanged: (bool? v) => setState(() => _name = v ?? false),
            ),
            ChoiceField(
              label: 'Date of birth they gave',
              value: _born == null ? null : '${_born!.day}/${_born!.month}/${_born!.year}',
              hint: 'Enter the date',
              onClear: _born == null ? null : () => setState(() => _born = null),
              onTap: () async {
                final DateTime now = DateTime.now();
                final DateTime? day = await showDatePicker(
                  context: context,
                  initialEntryMode: DatePickerEntryMode.input,
                  initialDate: _born,
                  firstDate: DateTime(now.year - 130),
                  lastDate: now,
                );
                if (day != null && mounted) setState(() => _born = day);
              },
            ),
            TextField(
              controller: _card,
              maxLength: 64,
              autocorrect: false,
              textCapitalization: TextCapitalization.characters,
              decoration: const InputDecoration(
                labelText: 'Number on the patient\'s card',
                helperText: 'The card or the date of birth is needed as well as the name.',
                helperMaxLines: 2,
                counterText: '',
              ),
              onChanged: (_) => setState(() {}),
            ),
            if (_error != null) SelamNotice(tone: StatusTone.critical, text: _error!),
            FilledButton(
              onPressed: _busy || !_ready
                  ? null
                  : () => _send((StaffApi api) => api.collect(
                        widget.order.id,
                        widget.order.text('patientId')!,
                        <String, dynamic>{
                          'nameConfirmed': _name,
                          'confirmedBy': _by,
                          'confirmedByName': _by == 'PATIENT' ? null : _witness.text.trim(),
                          'cardNumber': _card.text.trim().isEmpty ? null : _card.text.trim(),
                          'dateOfBirth': _born == null ? null : isoDay(_born!),
                        },
                      ),),
              child: const Text('Specimen collected'),
            ),
            OutlinedButton(onPressed: _busy ? null : _problem, child: const Text('Could not collect')),
          ])
            Padding(padding: const EdgeInsets.only(bottom: SelamSpacing.md), child: w),
        ],
      );
}

String _value(Json r) => <String>[
      r.text('numericValue') ?? r.text('textValue') ?? '',
      if (r.text('unit') != null) r.text('unit')!,
    ].join(' ');

String _range(Json r) {
  final String? low = r.text('referenceLow');
  final String? high = r.text('referenceHigh');
  if (low == null && high == null) return r.text('numericValue') == null ? '' : 'No range for this patient';
  final String range = low != null && high != null ? '$low to $high' : (low != null ? 'from $low' : 'up to $high');
  return joined(<String?>['Range $range', r.text('rangeLabel')]);
}

SelamStatusChip? _flag(String? f) => switch (f) {
      'NORMAL' => const SelamStatusChip(label: 'Normal', tone: StatusTone.success),
      'LOW' => const SelamStatusChip(label: 'Low', tone: StatusTone.caution, icon: Icons.arrow_downward),
      'HIGH' => const SelamStatusChip(label: 'High', tone: StatusTone.caution, icon: Icons.arrow_upward),
      'PANIC_LOW' =>
        const SelamStatusChip(label: 'Critically low', tone: StatusTone.critical, icon: Icons.arrow_downward),
      'PANIC_HIGH' =>
        const SelamStatusChip(label: 'Critically high', tone: StatusTone.critical, icon: Icons.arrow_upward),
      _ => null,
    };
