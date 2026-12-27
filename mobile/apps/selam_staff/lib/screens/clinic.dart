import 'package:material_ui/material_ui.dart';
import 'package:selam_core/selam_core.dart';
import 'package:selam_ui/selam_ui.dart';

import '../choosers.dart';
import '../services.dart';
import '../staff_api.dart';
import '../widgets.dart';
import 'messages.dart';
import 'plans.dart';
import 'tasks.dart';

/// A clinic's queue today. Those who call patients call and see them out here;
/// triage itself is recorded at a workstation.
class QueueScreen extends StatelessWidget {
  const QueueScreen({super.key});

  @override
  Widget build(BuildContext context) => SectionPage(
        title: 'Queue',
        subtitle: 'Patients waiting today',
        child: Live<List<Json>>(
          load: Staff.of(context).api.clinics,
          builder: (BuildContext context, List<Json> clinics, _) => clinics.isEmpty
              ? <Widget>[const EmptyList('This facility has no clinics.')]
              : <Widget>[
                  for (final Json c in clinics)
                    WorkCard(
                      title: c.text('name') ?? '',
                      lines: <String>[c.text('code') ?? ''],
                      onTap: () => openPage(context, c.text('name') ?? 'Queue', _Board(c.id)),
                    ),
                ],
        ),
      );
}

class _Board extends StatefulWidget {
  const _Board(this.clinicId);

  final String clinicId;

  @override
  State<_Board> createState() => _BoardState();
}

class _BoardState extends State<_Board> {
  final TextEditingController _room = TextEditingController();

  @override
  void dispose() {
    _room.dispose();
    super.dispose();
  }

  String? get _where => _room.text.trim().isEmpty ? null : _room.text.trim();

  @override
  Widget build(BuildContext context) {
    final StaffServices s = Staff.of(context);
    final bool calls = s.user.value?.hasPermission('queue.call') ?? false;
    final bool manages = s.user.value?.hasPermission('queue.manage') ?? false;
    return Live<(Json, Map<String, PatientSummary>)>(
      load: () async {
        final Json board = await s.api.board(widget.clinicId);
        return (board, await s.api.names(board.list('tickets').map((Json t) => t.text('patientId')!)));
      },
      builder: (BuildContext context, (Json, Map<String, PatientSummary>) data, Future<void> Function() reload) {
        final List<Json> tickets = data.$1.list('tickets');
        Future<bool> did(Future<void> step) async {
          await step;
          return true;
        }

        return <Widget>[
          Padding(
            padding: const EdgeInsets.symmetric(vertical: SelamSpacing.md),
            child: Text('${tickets.where((Json t) => t.text('status') == 'WAITING').length} waiting, '
                '${quantity(data.$1.number('servedToday') ?? 0)} seen today'),
          ),
          if (calls) ...<Widget>[
            TextField(controller: _room, decoration: const InputDecoration(labelText: 'Room you are calling to')),
            const SizedBox(height: SelamSpacing.sm),
            Align(
              alignment: Alignment.centerLeft,
              child: StepButton(
                label: 'Call next',
                run: () => did(s.api.callNext(widget.clinicId, _where)),
                done: reload,
              ),
            ),
            const SizedBox(height: SelamSpacing.md),
          ],
          if (tickets.isEmpty) const EmptyList('No one is in the queue.'),
          for (final Json t in tickets)
            WorkCard(
              title: '${t.text('number')} · ${patientName(data.$2[t.text('patientId')])}',
              lines: <String>[
                joined(<String?>[
                  words(t.text('status')),
                  t.text('room') == null ? null : 'Room ${t.text('room')}',
                  t.text('doctorName'),
                ]),
                'Arrived ${wardTime(t.time('issuedAt')!)}',
              ],
              chips: <Widget?>[_triage(t.text('triageLevel'))],
              actions: <Widget>[
                if (calls && <String>['WAITING', 'CALLED'].contains(t.text('status')))
                  StepButton(
                    label: t.text('status') == 'CALLED' ? 'Call again' : 'Call',
                    primary: false,
                    run: () => did(s.api.call(t.id, _where)),
                    done: reload,
                  ),
                if (calls && t.text('status') == 'CALLED')
                  StepButton(label: 'In the room', run: () => did(s.api.ticket(t.id, 'start')), done: reload),
                if (calls && t.text('status') == 'IN_ROOM')
                  StepButton(label: 'Finished', run: () => did(s.api.ticket(t.id, 'complete')), done: reload),
                if ((calls || manages) && <String>['WAITING', 'CALLED'].contains(t.text('status')))
                  StepButton(
                    label: 'Left',
                    primary: false,
                    run: () async =>
                        await confirm(context, 'Take off the queue?', 'The patient left without being seen.', 'Left') &&
                        await did(s.api.ticket(t.id, 'abandon')),
                    done: reload,
                  ),
              ],
            ),
        ];
      },
    );
  }
}

SelamStatusChip _triage(String? level) => SelamStatusChip(
      label: level == null ? 'Not triaged' : 'Triage ${level.toLowerCase()}',
      tone: switch (level) {
        'RED' => StatusTone.critical,
        'ORANGE' || 'YELLOW' => StatusTone.caution,
        'GREEN' => StatusTone.success,
        _ => StatusTone.neutral,
      },
    );

/// The day's appointments, with check-in, which gives the patient a ticket.
class AppointmentsScreen extends StatelessWidget {
  const AppointmentsScreen({super.key});

  @override
  Widget build(BuildContext context) {
    final StaffServices s = Staff.of(context);
    final DateTime now = DateTime.now();
    final String today =
        '${now.year}-${now.month.toString().padLeft(2, '0')}-${now.day.toString().padLeft(2, '0')}';
    return SectionPage(
      title: 'Appointments',
      subtitle: 'Today. Booking is done at a workstation.',
      child: Live<Named>(
        load: () => s.api.appointments(today),
        builder: (BuildContext context, Named data, Future<void> Function() reload) => <Widget>[
          if (data.rows.isEmpty) const EmptyList('No appointments today.'),
          for (final Json a in data.rows)
            WorkCard(
              title: patientName(data.of(a)),
              lines: <String>[
                joined(<String?>[wardTime(a.time('start')!), a.text('doctorName'), a.text('departmentName')]),
                joined(<String?>[words(a.text('type')), a.text('reason')]),
              ],
              chips: <Widget?>[
                SelamStatusChip(label: words(a.text('status')), tone: StatusTone.info),
                if (a.text('ticketNumber') != null)
                  SelamStatusChip(label: 'Ticket ${a.text('ticketNumber')}', tone: StatusTone.success),
              ],
              actions: <Widget>[
                if (a.text('status') == 'BOOKED' && s.user.value!.hasPermission('queue.manage'))
                  StepButton(
                    label: 'Check in',
                    run: () async {
                      await s.api.checkIn(a.id);
                      return true;
                    },
                    done: reload,
                  ),
              ],
            ),
        ],
      ),
    );
  }
}

/// Finds a patient, and puts one who has walked in on a clinic's queue.
class PatientsScreen extends StatefulWidget {
  const PatientsScreen({super.key});

  @override
  State<PatientsScreen> createState() => _PatientsScreenState();
}

class _PatientsScreenState extends State<PatientsScreen> {
  final TextEditingController _field = TextEditingController();
  String _term = '';

  @override
  void dispose() {
    _field.dispose();
    super.dispose();
  }

  Future<bool> _queue(StaffApi api, Json patient) async {
    final List<Json> clinics = await api.clinics();
    if (!mounted) return false;
    final String? clinic = await showModalBottomSheet<String>(
      context: context,
      showDragHandle: true,
      builder: (BuildContext context) => SafeArea(
        child: ListView(
          shrinkWrap: true,
          children: <Widget>[
            for (final Json c in clinics)
              ListTile(title: Text(c.text('name') ?? ''), onTap: () => Navigator.of(context).pop(c.id)),
          ],
        ),
      ),
    );
    if (clinic == null) return false;
    await api.walkIn(clinic, patient.id);
    return true;
  }

  @override
  Widget build(BuildContext context) {
    final StaffServices s = Staff.of(context);
    return SectionPage(
      title: 'Patients',
      subtitle: 'New patients are registered at a workstation.',
      above: Padding(
        padding: const EdgeInsets.only(bottom: SelamSpacing.md),
        child: TextField(
          controller: _field,
          textInputAction: TextInputAction.search,
          decoration: InputDecoration(
            labelText: 'Name, phone or national ID',
            suffixIcon: IconButton(
              tooltip: 'Search',
              icon: const Icon(Icons.search),
              onPressed: () => setState(() => _term = _field.text.trim()),
            ),
          ),
          onSubmitted: (String v) => setState(() => _term = v.trim()),
        ),
      ),
      child: _term.isEmpty
          ? const Padding(
              padding: EdgeInsets.symmetric(horizontal: SelamSpacing.md),
              child: EmptyList('Search to find a patient.'),
            )
          : Live<List<Json>>(
              key: ValueKey<String>(_term),
              load: () => s.api.searchPatients(_term),
              builder: (BuildContext context, List<Json> found, _) => <Widget>[
                if (found.isEmpty) EmptyList('No patient matches "$_term".'),
                for (final Json p in found)
                  WorkCard(
                    title: p.text('fullName') ?? 'Patient',
                    lines: <String>[
                      joined(<String?>[words(p.text('sex')), _born(p)]),
                      p.text('phone') ?? '',
                    ],
                    actions: <Widget>[
                      if (canReadPlans(s.user.value))
                        TextButton(
                          onPressed: () => openPlans(context, _about(p)),
                          child: const Text('Treatment plans'),
                        ),
                      if (s.user.value!.hasPermission('queue.manage'))
                        StepButton(label: 'Add to a queue', primary: false, run: () => _queue(s.api, p)),
                      TextButton(
                        onPressed: () => openPage(context, 'New message', NewMessage(patient: _about(p))),
                        child: const Text('Message a colleague'),
                      ),
                      TextButton(
                        onPressed: () => openPage(context, 'New task', NewTask(patient: _about(p))),
                        child: const Text('Give a task'),
                      ),
                    ],
                  ),
              ],
            ),
    );
  }

  static AboutPatient _about(Json p) => (id: p.id, name: p.text('fullName') ?? 'Patient');

  static String? _born(Json p) => p.text('dateOfBirth') == null ? null : 'Born ${p.text('dateOfBirth')}';
}
