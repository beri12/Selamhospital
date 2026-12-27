import 'package:material_ui/material_ui.dart';
import 'package:selam_core/selam_core.dart';
import 'package:selam_ui/selam_ui.dart';

import '../services.dart';
import '../staff_api.dart';
import '../widgets.dart';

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
              for (final Json t in tubes) 'Barcode ${t.text('barcode')}',
            ],
            chips: <Widget?>[priorityChip(o)],
          ),
          if (waiting && me.hasPermission('lab.collect'))
            StepButton(
              label: 'Specimen collected',
              run: () async {
                if (!await confirm(context, 'Specimen collected?',
                    'You checked that this patient is $patient, and took the specimen now.', 'Collected',)) {
                  return false;
                }
                await s.api.collect(id);
                return true;
              },
              done: reload,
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
