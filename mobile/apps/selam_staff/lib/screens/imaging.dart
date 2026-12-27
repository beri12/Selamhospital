import 'package:material_ui/material_ui.dart';
import 'package:selam_core/selam_core.dart';
import 'package:selam_ui/selam_ui.dart';

import '../services.dart';
import '../staff_api.dart';
import '../widgets.dart';

const List<(String, String, List<String>)> _stages = <(String, String, List<String>)>[
  ('requested', 'To book', <String>['imaging.perform']),
  ('scheduled', 'Booked', <String>['imaging.perform']),
  ('in-progress', 'In the room', <String>['imaging.perform']),
  ('to-report', 'To report', <String>['imaging.report']),
  ('reported', 'Reported', <String>['imaging.perform', 'imaging.report']),
];

/// The steps this person works on, as key and label. The radiology service
/// refuses the others.
List<(String, String)> imagingSteps(SessionUser u) => <(String, String)>[
      for (final (String key, String label, List<String> permissions) in _stages)
        if (permissions.any(u.hasPermission)) (key, label),
    ];

/// Radiology's worklist. A phone is no place to read a scan, so booking,
/// contrast and reports stay at the workstation and the viewer.
class ImagingScreen extends StatefulWidget {
  const ImagingScreen({super.key});

  @override
  State<ImagingScreen> createState() => _ImagingScreenState();
}

class _ImagingScreenState extends State<ImagingScreen> {
  String? _stage;

  @override
  Widget build(BuildContext context) {
    final StaffServices s = Staff.of(context);
    final String stage = _stage ?? (s.user.value!.hasPermission('imaging.report') ? 'to-report' : 'scheduled');
    return SectionPage(
      title: 'Radiology',
      subtitle: 'Booking and reports are done at a workstation.',
      steps: imagingSteps(s.user.value!),
      step: stage,
      onStep: (String v) => setState(() => _stage = v),
      child: Live<Named>(
        key: ValueKey<String>(stage),
        load: () => s.api.imagingWork(stage),
        builder: (BuildContext context, Named data, Future<void> Function() reload) => <Widget>[
          if (data.rows.isEmpty) const EmptyList('Nothing at this step.'),
          for (final Json r in data.rows)
            WorkCard(
              title: r.text('procedureName') ?? '',
              lines: <String>[
                patientName(data.of(r)),
                if (r.time('scheduledAt') != null)
                  joined(<String?>['Booked ${wardTime(r.time('scheduledAt')!)}', r.text('room')]),
                joined(<String?>['Ordered ${wardTime(r.time('orderedAt')!)}', r.text('orderedByName')]),
              ],
              chips: <Widget?>[
                priorityChip(r),
                if (r.flag('draftStarted')) const SelamStatusChip(label: 'Report started', tone: StatusTone.info),
              ],
              onTap: () async {
                await openPage(context, r.text('procedureName') ?? 'Exam', _Exam(r.id, patientName(data.of(r))));
                await reload();
              },
            ),
        ],
      ),
    );
  }
}

class _Exam extends StatelessWidget {
  const _Exam(this.id, this.patient);

  final String id;
  final String patient;

  @override
  Widget build(BuildContext context) {
    final StaffServices s = Staff.of(context);
    final SessionUser me = s.user.value!;
    return Live<Json>(
      load: () => s.api.exam(id),
      builder: (BuildContext context, Json e, Future<void> Function() reload) {
        final String? status = e.text('status');
        Widget step(String label, String title, String message, Future<void> Function(String) send) => StepButton(
              label: label,
              run: () async {
                if (!await confirm(context, title, message, label)) return false;
                await send(id);
                return true;
              },
              done: reload,
            );
        return <Widget>[
          const SizedBox(height: SelamSpacing.md),
          WorkCard(
            title: patient,
            lines: <String>[
              words(status),
              if (e.text('accessionNumber') != null) 'Accession ${e.text('accessionNumber')}',
              if (e.time('scheduledAt') != null)
                joined(<String?>['Booked ${wardTime(e.time('scheduledAt')!)}', e.text('room')]),
              joined(<String?>['Ordered ${wardTime(e.time('orderedAt')!)}', e.text('orderedByName')]),
            ],
            chips: <Widget?>[priorityChip(e)],
          ),
          if (e.text('clinicalQuestion') != null)
            WorkCard(title: 'The doctor asks', lines: <String>[e.text('clinicalQuestion')!]),
          if (e.text('contrastPolicy') == 'REQUIRED' && e.list('contrast').isEmpty)
            const SelamNotice(tone: StatusTone.caution, text: 'This exam needs contrast. Record it at a workstation.'),
          if (me.hasPermission('imaging.perform')) ...<Widget>[
            if (status == 'SCHEDULED')
              step('Mark as arrived', 'Patient arrived?',
                  'You checked this patient\'s identity against the record: $patient.', s.api.arrive,),
            if (status == 'ARRIVED') step('Start the exam', 'Start now?', 'The patient is in the room.', s.api.startExam),
            if (status == 'IN_PROGRESS')
              step('Exam finished', 'Exam finished?', 'All images have been taken.', s.api.completeExam),
          ],
          for (final Json r in e.list('reports').where((Json r) => r.text('status') == 'SIGNED'))
            WorkCard(
              title: r.text('kind') == 'ADDENDUM' ? 'Addendum' : 'Report',
              lines: <String>[
                r.text('findings') ?? '',
                r.text('impression') ?? '',
                joined(<String?>['Signed by ${r.text('authorName')}', wardTime(r.time('signedAt')!)]),
              ],
            ),
        ];
      },
    );
  }
}
