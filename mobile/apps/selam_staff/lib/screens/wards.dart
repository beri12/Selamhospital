import 'package:material_ui/material_ui.dart';
import 'package:selam_core/selam_core.dart';
import 'package:selam_ui/selam_ui.dart';

import '../services.dart';
import '../staff_api.dart';
import '../widgets.dart';

typedef _Beds = ({List<Json> wards, Named requests, Map<String, PatientSummary> names});

/// Every ward's beds, and who is waiting for one. Admitting, moving and
/// discharging are done at a workstation.
class BedsScreen extends StatelessWidget {
  const BedsScreen({super.key});

  @override
  Widget build(BuildContext context) {
    final StaffServices s = Staff.of(context);
    final bool manages = s.user.value!.hasPermission('admission.manage');
    return SectionPage(
      title: 'Beds',
      subtitle: 'Admissions and moves are done at a workstation.',
      child: Live<_Beds>(
        load: () async {
          final List<Json> wards = await s.api.wards();
          return (
            wards: wards,
            requests: await s.api.admissionRequests(),
            names: await s.api.names(<String>[
              for (final Json w in wards)
                for (final Json b in w.list('beds'))
                  if (b.child('occupant') != null) b.child('occupant')!.text('patientId')!,
            ]),
          );
        },
        builder: (BuildContext context, _Beds d, Future<void> Function() reload) => <Widget>[
          for (final Json r in d.requests.rows)
            WorkCard(
              title: '${patientName(d.requests.of(r))} needs a bed',
              lines: <String>[
                joined(<String?>[words(r.text('wardType')), 'asked ${wardTime(r.time('requestedAt')!)}']),
                r.text('reason') ?? '',
              ],
              chips: <Widget?>[priorityChip(r)],
            ),
          if (d.wards.isEmpty) const EmptyList('This facility has no wards.'),
          for (final Json w in d.wards)
            WorkCard(
              title: w.text('name') ?? '',
              lines: <String>['${quantity(w.number('free'))} of ${w.list('beds').length} beds free'],
              onTap: () async {
                await openPage(context, w.text('name') ?? 'Ward', _Ward(w.id, manages: manages));
                await reload();
              },
            ),
        ],
      ),
    );
  }
}

class _Ward extends StatelessWidget {
  const _Ward(this.id, {required this.manages});

  final String id;
  final bool manages;

  @override
  Widget build(BuildContext context) {
    final StaffApi api = Staff.of(context).api;
    return Live<(List<Json>, Map<String, PatientSummary>)>(
      load: () async {
        final List<Json> beds = <Json>[
          for (final Json w in await api.wards())
            if (w.id == id) ...w.list('beds'),
        ];
        return (
          beds,
          await api.names(beds.map((Json b) => b.child('occupant')?.text('patientId')).whereType<String>()),
        );
      },
      builder: (BuildContext context, (List<Json>, Map<String, PatientSummary>) d, Future<void> Function() reload) =>
          <Widget>[
        const SizedBox(height: SelamSpacing.md),
        if (d.$1.isEmpty) const EmptyList('This ward has no beds.'),
        for (final Json b in d.$1)
          WorkCard(
            title: 'Bed ${b.text('label')}',
            lines: <String>[
              if (b.child('occupant') != null) ...<String>[
                patientName(d.$2[b.child('occupant')!.text('patientId')]),
                joined(<String?>[
                  'Since ${wardTime(b.child('occupant')!.time('admittedAt')!)}',
                  b.child('occupant')!.text('attendingDoctorName'),
                ]),
              ],
              b.text('statusNote') ?? '',
            ],
            chips: <Widget?>[
              SelamStatusChip(
                label: words(b.text('status')),
                tone: switch (b.text('status')) {
                  'FREE' => StatusTone.success,
                  'OCCUPIED' => StatusTone.info,
                  _ => StatusTone.caution,
                },
              ),
            ],
            actions: <Widget>[
              if (manages && b.text('status') == 'CLEANING')
                StepButton(
                  label: 'Cleaned, free it',
                  run: () async {
                    await api.bedFree(b.id);
                    return true;
                  },
                  done: reload,
                ),
            ],
          ),
      ],
    );
  }
}

/// The organisation's branches, to read.
class BranchesScreen extends StatelessWidget {
  const BranchesScreen({super.key});

  @override
  Widget build(BuildContext context) => SectionPage(
        title: 'Branches',
        subtitle: 'Changes are made at a workstation.',
        child: Live<List<Json>>(
          load: Staff.of(context).api.facilities,
          builder: (BuildContext context, List<Json> all, _) => <Widget>[
            for (final Json f in all)
              WorkCard(
                title: f.text('name') ?? '',
                lines: <String>[joined(<String?>[f.text('code'), words(f.text('type'))])],
                chips: <Widget?>[
                  SelamStatusChip(
                    label: words(f.text('status')),
                    tone: f.text('status') == 'ACTIVE' ? StatusTone.success : StatusTone.neutral,
                  ),
                ],
              ),
          ],
        ),
      );
}
