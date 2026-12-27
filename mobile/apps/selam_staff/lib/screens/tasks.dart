import 'package:material_ui/material_ui.dart';
import 'package:selam_core/selam_core.dart';
import 'package:selam_ui/selam_ui.dart';

import '../choosers.dart';
import '../services.dart';
import '../staff_api.dart';
import '../widgets.dart';
import 'messages.dart' show aboutPatient;

const Map<String, String> _empty = <String, String>{
  'mine': 'You have no open tasks.',
  'team': 'Nothing is waiting for someone in your role.',
  'sent': 'None of the tasks you gave is still open.',
  'finished': 'No task of yours was finished in the last 30 days.',
};

bool overdue(Json t, {DateTime? now}) =>
    t.text('status') == 'OPEN' && (t.time('dueAt')?.isBefore(now ?? DateTime.now()) ?? false);

/// Work staff give each other: to one person, or to a role, where whoever
/// takes it has it.
class TasksScreen extends StatefulWidget {
  const TasksScreen({super.key});

  @override
  State<TasksScreen> createState() => _TasksScreenState();
}

class _TasksScreenState extends State<TasksScreen> {
  late String _view;
  bool _opened = false;

  /// Opens where the work is: on the role's tasks when the person has none of
  /// their own. After that the view changes only when they change it.
  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    if (_opened) return;
    _opened = true;
    final StaffServices s = Staff.of(context);
    _view = s.work.mine.isEmpty && s.work.team.isNotEmpty ? 'team' : 'mine';
  }

  @override
  Widget build(BuildContext context) {
    final StaffServices s = Staff.of(context);
    String counted(String label, int n) => n == 0 ? label : '$label ($n)';
    return ListenableBuilder(
      listenable: s.work,
      builder: (BuildContext context, Widget? list) => SectionPage(
        title: 'Tasks',
        above: Padding(
          padding: const EdgeInsets.only(bottom: SelamSpacing.md),
          child: FilledButton.icon(
            icon: const Icon(Icons.add_task),
            label: const Text('New task'),
            onPressed: () async {
              final bool? own = await Navigator.of(context).push<bool>(
                MaterialPageRoute<bool>(builder: (_) => const DetailPage(title: 'New task', child: NewTask())),
              );
              if (own != null && mounted) setState(() => _view = own ? 'mine' : 'sent');
            },
          ),
        ),
        steps: <(String, String)>[
          ('mine', counted('Mine', s.work.mine.length)),
          ('team', counted('For my role', s.work.team.length)),
          ('sent', 'Given by me'),
          ('finished', 'Finished'),
        ],
        step: _view,
        onStep: (String v) => setState(() => _view = v),
        child: list!,
      ),
      child: Live<Named>(
        key: ValueKey<String>(_view),
        load: () => s.api.namedTasks(_view, names: s.user.value?.hasPermission('patient.read') ?? false),
        again: s.work,
        builder: (BuildContext context, Named data, Future<void> Function() reload) {
          Future<void> both() async {
            await reload();
            await s.work.refresh();
          }

          return <Widget>[
            if (data.rows.isEmpty) EmptyList(_empty[_view]!),
            for (final Json t in data.rows)
              TaskCard(
                task: t,
                patient: data.of(t),
                changed: both,
                onTap: () async {
                  await openPage(context, 'Task', TaskPage(t.id));
                  await both();
                },
              ),
          ];
        },
      ),
    );
  }
}

class TaskCard extends StatelessWidget {
  const TaskCard({required this.task, required this.changed, this.patient, this.onTap, super.key});

  final Json task;
  final PatientSummary? patient;
  final Future<void> Function() changed;
  final VoidCallback? onTap;

  @override
  Widget build(BuildContext context) {
    final StaffServices s = Staff.of(context);
    final SessionUser? user = s.user.value;
    final Json t = task;
    final bool open = t.text('status') == 'OPEN';
    final bool has = t.text('assigneeId') != null && t.text('assigneeId') == user?.userId;
    final bool wrote = t.text('createdBy') == user?.userId;
    final String? role = t.text('assigneeRole');
    final DateTime? due = t.time('dueAt');
    final String? details = t.text('details');

    // A refusal usually means someone else was quicker, so the list is read
    // again as well as saying why.
    Future<bool> step(Future<void> Function() send) async {
      try {
        await send();
        return true;
      } on ApiException {
        await changed();
        rethrow;
      }
    }

    return WorkCard(
      title: t.text('title') ?? '',
      onTap: onTap,
      lines: <String>[
        if (details != null) details,
        joined(<String?>[
          t.text('assigneeName') ?? (role == null ? null : 'Any ${words(role).toLowerCase()}'),
          if (due != null) 'due ${wardTime(due)}',
        ]),
        'From ${wrote ? 'you' : t.text('createdByName')}, ${wardTime(t.time('createdAt')!)}',
        if (t.text('patientId') != null) aboutPatient(context, patient),
        if (!open)
          joined(<String?>[
            '${t.text('closedByName')}, ${wardTime(t.time('closedAt')!)}',
            t.text('closeNote'),
          ]),
      ],
      chips: <Widget?>[
        priorityChip(t),
        if (overdue(t)) const SelamStatusChip(label: 'Overdue', tone: StatusTone.critical, icon: Icons.alarm),
        if (!open)
          SelamStatusChip(
            label: words(t.text('status')),
            tone: t.text('status') == 'DONE' ? StatusTone.success : StatusTone.info,
          ),
      ],
      actions: <Widget>[
        if (open && t.text('assigneeId') == null && role != null && (user?.hasRole(role) ?? false))
          StepButton(label: 'Take', run: () => step(() => s.api.takeTask(t.id)), done: changed),
        if (open && has)
          StepButton(
            label: 'Mark as done',
            run: () async {
              final String? note =
                  await askText(context, 'Mark as done', 'Note (optional)', 'Mark as done', required: false);
              return note != null && await step(() => s.api.completeTask(t.id, note));
            },
            done: changed,
          ),
        if (open && (has || wrote))
          StepButton(
            label: 'Hand over',
            primary: false,
            run: () async {
              final Assignee? to = await chooseAssignee(context, except: t.text('assigneeId'));
              if (to == null || !context.mounted) return false;
              // Its author may move it without saying why; the person who has it may not.
              final String? note = await askText(
                context,
                'Hand over to ${to.label}',
                wrote ? 'Note (optional)' : 'Reason',
                'Hand over',
                required: !wrote,
              );
              return note != null &&
                  await step(() => s.api.assignTask(t.id, personId: to.personId, role: to.role, note: note));
            },
            done: changed,
          ),
        if (open && wrote)
          StepButton(
            label: 'Cancel task',
            primary: false,
            run: () async {
              final String? reason = await askText(context, 'Cancel this task', 'Reason', 'Cancel task');
              return reason != null && await step(() => s.api.cancelTask(t.id, reason));
            },
            done: changed,
          ),
      ],
    );
  }
}

/// One task with everything that has been done to it.
class TaskPage extends StatelessWidget {
  const TaskPage(this.id, {super.key});

  final String id;

  @override
  Widget build(BuildContext context) {
    final StaffServices s = Staff.of(context);
    return Live<(Json, PatientSummary?)>(
      load: () async {
        final Json all = await s.api.task(id);
        final String? patient = all.child('task')!.text('patientId');
        final bool may = s.user.value?.hasPermission('patient.read') ?? false;
        return (all, patient == null || !may ? null : (await s.api.names(<String>[patient]))[patient]);
      },
      builder: (BuildContext context, (Json, PatientSummary?) data, Future<void> Function() reload) => <Widget>[
        TaskCard(task: data.$1.child('task')!, patient: data.$2, changed: reload),
        Text('History', style: Theme.of(context).textTheme.titleMedium),
        for (final Json h in data.$1.list('history'))
          Padding(
            padding: const EdgeInsets.only(top: SelamSpacing.sm),
            child: Text('${wardTime(h.time('at')!)}  ${told(h)}'),
          ),
      ],
    );
  }

  static String told(Json h) {
    final String to = h.text('givenTo') ?? '';
    final String who = RegExp(r'^[A-Z_]+$').hasMatch(to) ? 'any ${words(to).toLowerCase()}' : to;
    final String what = switch (h.text('action')) {
      'CREATED' => 'gave this to $who',
      'TAKEN' => 'took it',
      'REASSIGNED' => 'handed it to $who',
      'DONE' => 'finished it',
      'CANCELLED' => 'cancelled it',
      final String? other => words(other),
    };
    return '${h.text('byName')} $what${h.text('note') == null ? '' : ': ${h.text('note')}'}';
  }
}

/// Gives a task. It closes with true when the task is the author's own.
class NewTask extends StatefulWidget {
  const NewTask({this.patient, super.key});

  final AboutPatient? patient;

  @override
  State<NewTask> createState() => _NewTaskState();
}

class _NewTaskState extends State<NewTask> {
  final TextEditingController _title = TextEditingController();
  final TextEditingController _details = TextEditingController();
  late AboutPatient? _patient = widget.patient;
  Assignee? _for;
  DateTime? _due;
  bool _urgent = false;
  bool _busy = false;
  String? _error;

  @override
  void dispose() {
    _title.dispose();
    _details.dispose();
    super.dispose();
  }

  Future<void> _pickDue() async {
    final DateTime now = DateTime.now();
    final DateTime? day = await showDatePicker(
      context: context,
      initialDate: _due ?? now,
      firstDate: DateTime(now.year, now.month, now.day),
      lastDate: now.add(const Duration(days: 365)),
    );
    if (day == null || !mounted) return;
    final TimeOfDay? at = await showTimePicker(
      context: context,
      initialTime: TimeOfDay.fromDateTime(_due ?? now.add(const Duration(hours: 1))),
    );
    if (at == null || !mounted) return;
    setState(() => _due = DateTime(day.year, day.month, day.day, at.hour, at.minute));
  }

  Future<void> _give() async {
    final StaffServices s = Staff.of(context);
    final NavigatorState navigator = Navigator.of(context);
    final Assignee to = _for!;
    setState(() {
      _busy = true;
      _error = null;
    });
    try {
      await s.api.createTask(
        title: _title.text.trim(),
        details: _details.text.trim(),
        urgent: _urgent,
        due: _due,
        personId: to.personId,
        role: to.role,
        patientId: _patient?.id,
      );
      await s.work.refresh();
      if (mounted) navigator.pop(to.personId == s.user.value?.userId);
    } on Object catch (e) {
      if (mounted) setState(() => _error = unconfirmed(e, 'Tasks, Given by me'));
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final bool ready = _title.text.trim().isNotEmpty && _for != null;
    const SizedBox gap = SizedBox(height: SelamSpacing.md);
    return ListView(
      padding: const EdgeInsets.all(SelamSpacing.md),
      children: <Widget>[
        TextField(
          controller: _title,
          maxLength: 160,
          textCapitalization: TextCapitalization.sentences,
          decoration: const InputDecoration(labelText: 'What needs doing'),
          onChanged: (_) => setState(() {}),
        ),
        gap,
        ChoiceField(
          label: 'For',
          value: _for?.label,
          hint: 'Choose a person or a role',
          onTap: () async {
            final Assignee? to = await chooseAssignee(context);
            if (to != null && mounted) setState(() => _for = to);
          },
        ),
        gap,
        ChoiceField(
          label: 'Due (branch time)',
          value: _due == null ? null : wardTime(_due!),
          hint: 'No time set',
          onTap: _pickDue,
          onClear: _due == null ? null : () => setState(() => _due = null),
        ),
        SwitchListTile(
          contentPadding: EdgeInsets.zero,
          title: const Text('Urgent'),
          value: _urgent,
          onChanged: (bool v) => setState(() => _urgent = v),
        ),
        TextField(
          controller: _details,
          minLines: 3,
          maxLines: 6,
          maxLength: 2000,
          textCapitalization: TextCapitalization.sentences,
          decoration: const InputDecoration(labelText: 'Details', alignLabelWithHint: true),
        ),
        PatientField(patient: _patient, onChanged: (AboutPatient? p) => setState(() => _patient = p)),
        gap,
        Text(
          'A task does not replace an order. Tests, imaging and medicines are ordered at a workstation.',
          style: Theme.of(context).textTheme.bodySmall,
        ),
        if (_error != null) SelamNotice(tone: StatusTone.critical, text: _error!),
        gap,
        FilledButton(onPressed: ready && !_busy ? _give : null, child: const Text('Give task')),
      ],
    );
  }
}
