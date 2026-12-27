import 'package:material_ui/material_ui.dart';
import 'package:selam_core/selam_core.dart';
import 'package:selam_ui/selam_ui.dart';

import '../choosers.dart';
import '../services.dart';
import '../staff_api.dart';
import '../widgets.dart';

const Map<String, String> stepKinds = <String, String>{
  'TREATMENT': 'Treatment',
  'MONITORING': 'Monitoring',
  'THERAPY': 'Therapy',
  'EDUCATION': 'Advice and education',
  'REFERRAL': 'Referral',
  'OTHER': 'Other',
};
const Map<String, String> stepPeople = <String, String>{
  'DOCTOR': 'Doctor',
  'NURSE': 'Nurse',
  'PATIENT': 'Patient or family',
  'OTHER': 'Someone else',
};

bool canReadPlans(SessionUser? u) =>
    u != null && (u.hasPermission('encounter.document') || u.hasPermission('encounter.sign'));
bool leadsPlans(SessionUser? u) => u?.hasPermission('encounter.sign') ?? false;

/// A plan's dates are days at the branch, written yyyy-mm-dd, never instants.
String isoDay(DateTime d) => '${d.year.toString().padLeft(4, '0')}-${_two(d.month)}-${_two(d.day)}';
String _two(int n) => n.toString().padLeft(2, '0');

const List<String> _months = <String>[
  'Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec', //
];
String dayText(String iso) {
  final List<int> p = iso.split('-').map(int.parse).toList();
  return '${p[2]} ${_months[p[1] - 1]} ${p[0]}';
}

bool reviewDue(Json plan, {DateTime? now}) =>
    plan.text('status') == 'ACTIVE' && plan.text('reviewOn')!.compareTo(isoDay(now ?? DateTime.now())) <= 0;

SelamStatusChip planChip(Json plan) {
  if (plan.text('status') != 'ACTIVE') {
    return SelamStatusChip(
      label: words(plan.text('status')),
      tone: plan.text('status') == 'COMPLETED' ? StatusTone.success : StatusTone.neutral,
    );
  }
  final String on = plan.text('reviewOn')!;
  if (!reviewDue(plan)) return SelamStatusChip(label: 'Review on ${dayText(on)}', tone: StatusTone.info);
  return SelamStatusChip(
    label: on == isoDay(DateTime.now()) ? 'Review due today' : 'Review was due ${dayText(on)}',
    tone: StatusTone.caution,
    icon: Icons.event_busy,
  );
}

Future<void> openPlans(BuildContext context, AboutPatient patient) =>
    openPage(context, 'Treatment plans', PatientPlans(patient));

/// The button a ward chart shows in its header, for those who may read plans.
List<Widget> chartPlans(BuildContext context, String patientId, PatientSummary? summary) => <Widget>[
      if (canReadPlans(Staff.of(context).user.value))
        TextButton(
          onPressed: () => openPlans(context, (id: patientId, name: patientName(summary))),
          child: const Text('Plans'),
        ),
    ];

/// The active plans this doctor leads, the earliest review first.
class PlansScreen extends StatefulWidget {
  const PlansScreen({super.key});

  @override
  State<PlansScreen> createState() => _PlansScreenState();
}

class _PlansScreenState extends State<PlansScreen> {
  int _version = 0;

  @override
  Widget build(BuildContext context) {
    final StaffServices s = Staff.of(context);
    return SectionPage(
      title: 'Treatment plans',
      subtitle: 'Active plans you lead, earliest review first',
      above: Padding(
        padding: const EdgeInsets.only(bottom: SelamSpacing.md),
        child: FilledButton.icon(
          icon: const Icon(Icons.add),
          label: const Text('New plan'),
          onPressed: () async {
            final AboutPatient? p = await choosePatient(context);
            if (p == null || !context.mounted) return;
            await startPlan(context, p);
            if (mounted) setState(() => _version++);
          },
        ),
      ),
      child: Live<Named>(
        key: ValueKey<int>(_version),
        load: s.api.myPlans,
        builder: (BuildContext context, Named data, Future<void> Function() reload) => <Widget>[
          if (data.rows.isEmpty) const EmptyList('You lead no active plan here.'),
          for (final Json p in data.rows)
            _PlanCard(plan: p, title: patientName(data.of(p)), line: p.text('problem')!, reload: reload),
        ],
      ),
    );
  }
}

class _PlanCard extends StatelessWidget {
  const _PlanCard({required this.plan, required this.title, required this.line, required this.reload});

  final Json plan;
  final String title;
  final String line;
  final Future<void> Function() reload;

  @override
  Widget build(BuildContext context) => WorkCard(
        title: title,
        lines: <String>[line, '${quantity(plan.number('goalsMet'))} of ${quantity(plan.number('goals'))} goals met'],
        chips: <Widget?>[planChip(plan)],
        onTap: () async {
          await openPage(context, 'Treatment plan', PlanPage(plan.id));
          await reload();
        },
      );
}

/// Everything planned for one patient at this branch.
class PatientPlans extends StatelessWidget {
  const PatientPlans(this.patient, {super.key});

  final AboutPatient patient;

  @override
  Widget build(BuildContext context) {
    final StaffServices s = Staff.of(context);
    return Live<List<Json>?>(
      // Null when the person is not caring for this patient.
      load: () async {
        try {
          return await s.api.plansOf(patient.id);
        } on ApiException catch (e) {
          if (e.error.code == 'CARE_RELATIONSHIP_REQUIRED') return null;
          rethrow;
        }
      },
      builder: (BuildContext context, List<Json>? plans, Future<void> Function() reload) => <Widget>[
        Padding(
          padding: const EdgeInsets.symmetric(vertical: SelamSpacing.md),
          child: Text(patient.name, style: Theme.of(context).textTheme.titleLarge),
        ),
        if (plans == null) ...<Widget>[
          const SelamNotice(
            tone: StatusTone.caution,
            text: 'You are not in this patient\'s care team here. In an emergency you can open the record for sixty '
                'minutes. Your reason is kept, every view is recorded, and a medical director reviews it.',
          ),
          OutlinedButton(
            onPressed: () async {
              await _form(
                context,
                'Emergency access',
                NoteForm(
                  label: 'Why do you need the record now?',
                  button: 'Open in an emergency',
                  least: 20,
                  most: 1000,
                  send: (String reason, _) => s.api.breakGlass(patient.id, reason),
                ),
              );
              await reload();
            },
            child: const Text('Open in an emergency'),
          ),
        ] else ...<Widget>[
          if (leadsPlans(s.user.value))
            Padding(
              padding: const EdgeInsets.only(bottom: SelamSpacing.md),
              child: FilledButton.icon(
                icon: const Icon(Icons.add),
                label: const Text('New plan'),
                onPressed: () async {
                  await startPlan(context, patient);
                  await reload();
                },
              ),
            ),
          if (plans.isEmpty) const EmptyList('No treatment plan at this branch.'),
          for (final Json p in plans)
            _PlanCard(plan: p, title: p.text('problem')!, line: 'Led by ${p.text('leadName')}', reload: reload),
        ],
      ],
    );
  }
}

Future<void> _form(BuildContext context, String title, Widget form) => openPage(context, title, form);

Future<void> startPlan(BuildContext context, AboutPatient patient) async {
  final String? id = await Navigator.of(context).push<String>(
    MaterialPageRoute<String>(builder: (_) => DetailPage(title: 'New treatment plan', child: NewPlan(patient))),
  );
  if (id != null && context.mounted) await openPage(context, 'Treatment plan', PlanPage(id));
}

/// One plan. Doctors of the care team change it, nurses report on it, and the
/// doctor who leads it closes it; the service enforces the same.
class PlanPage extends StatelessWidget {
  const PlanPage(this.id, {super.key});

  final String id;

  @override
  Widget build(BuildContext context) {
    final StaffServices s = Staff.of(context);
    return Live<(Json, PatientSummary?)>(
      load: () async {
        final Json plan = await s.api.plan(id);
        final String patient = plan.text('patientId')!;
        return (plan, (await s.api.names(<String>[patient]))[patient]);
      },
      builder: (BuildContext context, (Json, PatientSummary?) data, Future<void> Function() reload) =>
          _content(context, s, data.$1, data.$2, reload),
    );
  }

  List<Widget> _content(
    BuildContext context,
    StaffServices s,
    Json p,
    PatientSummary? patient,
    Future<void> Function() reload,
  ) {
    final bool active = p.text('status') == 'ACTIVE';
    final bool doctor = leadsPlans(s.user.value);
    final bool change = active && doctor;
    final bool leads = p.text('leadId') == s.user.value?.userId;
    final bool openGoals = p.list('goals').any((Json g) => g.text('status') == 'OPEN');
    final TextTheme text = Theme.of(context).textTheme;

    Widget button(String label, String title, Widget Function() form, {bool primary = false}) {
      Future<void> go() async {
        await _form(context, title, form());
        await reload();
      }

      final ButtonStyle style = ButtonStyle(
        minimumSize: WidgetStateProperty.all(const Size(48, 48)),
        padding: WidgetStateProperty.all(const EdgeInsets.symmetric(horizontal: SelamSpacing.md)),
      );
      return primary
          ? FilledButton(style: style, onPressed: go, child: Text(label))
          : OutlinedButton(style: style, onPressed: go, child: Text(label));
    }

    // Settled once and for good, so it is confirmed first. When it is refused
    // or no answer came, the plan is read again to show how it stands.
    Widget settle(String label, String question, Future<void> Function() send) => StepButton(
          label: label,
          run: () async {
            if (!await confirm(context, question, 'This cannot be undone.', label)) return false;
            try {
              await send();
              return true;
            } on Object {
              await reload();
              rethrow;
            }
          },
          done: reload,
        );

    Widget heading(String title, [Widget? action]) => Padding(
          padding: const EdgeInsets.symmetric(vertical: SelamSpacing.sm),
          child: Row(
            children: <Widget>[
              Expanded(child: Text(title, style: text.titleMedium)),
              if (action != null) action,
            ],
          ),
        );

    return <Widget>[
      WorkCard(
        title: p.text('problem')!,
        lines: <String>[
          patientName(patient),
          'Led by ${p.text('leadName')}. Started ${wardTime(p.time('startedAt')!)} by ${p.text('startedByName')}.',
          if (!active) '${p.text('closedByName')}, ${wardTime(p.time('closedAt')!)}: ${p.text('outcome')}',
        ],
        chips: <Widget?>[planChip(p)],
        actions: <Widget>[
          if (active)
            button(
              'Add progress',
              'Add progress',
              () => NoteForm(
                label: 'How is it going?',
                button: 'Save progress',
                send: (String note, _) => s.api.changePlan(id, 'progress', <String, dynamic>{'note': note}),
              ),
              primary: true,
            ),
          if (change)
            button(
              'Review',
              'Review the plan',
              () => NoteForm(
                label: 'What did the review find?',
                button: 'Save review',
                dateLabel: 'Next review',
                dateRequired: true,
                send: (String note, String? on) =>
                    s.api.changePlan(id, 'review', <String, dynamic>{'note': note, 'nextReviewOn': on}),
              ),
            ),
          if (change && !leads)
            button(
              'Take over',
              'Take over the plan',
              () => NoteForm(
                label: 'Why are you taking it over?',
                button: 'Lead this plan',
                send: (String note, _) => s.api.changePlan(id, 'take-over', <String, dynamic>{'note': note}),
              ),
            ),
          if (change && leads && !openGoals)
            button(
              'Complete',
              'Complete the plan',
              () => NoteForm(
                label: 'Outcome',
                button: 'Complete for good',
                send: (String note, _) =>
                    s.api.changePlan(id, 'close', <String, dynamic>{'result': 'COMPLETED', 'outcome': note}),
              ),
            ),
          if (change && leads)
            button(
              'Stop early',
              'Stop the plan early',
              () => NoteForm(
                label: 'Why is it stopped?',
                button: 'Stop for good',
                send: (String note, _) =>
                    s.api.changePlan(id, 'close', <String, dynamic>{'result': 'STOPPED', 'outcome': note}),
              ),
            ),
        ],
      ),
      if (change && leads && openGoals)
        Text('To complete the plan, first say of each goal whether it was met.', style: text.bodySmall),
      heading(
        'Goals',
        change
            ? TextButton(
                onPressed: () async {
                  await _form(context, 'Add a goal', GoalForm((Map<String, dynamic> g) => s.api.changePlan(id, 'goals', g)));
                  await reload();
                },
                child: const Text('Add a goal'),
              )
            : null,
      ),
      for (final Json g in p.list('goals'))
        WorkCard(
          title: g.text('description')!,
          lines: <String>[
            if (g.text('targetOn') != null) 'By ${dayText(g.text('targetOn')!)}',
            _settled(g),
          ],
          chips: <Widget?>[
            SelamStatusChip(
              label: words(g.text('status')),
              tone: switch (g.text('status')) {
                'MET' => StatusTone.success,
                'NOT_MET' => StatusTone.caution,
                'OPEN' => StatusTone.info,
                _ => StatusTone.neutral,
              },
            ),
          ],
          actions: <Widget>[
            if (change && g.text('status') == 'OPEN') ...<Widget>[
              settle('Goal met', 'Was this goal met?',
                  () => s.api.changePlan(id, 'goals/${g.id}/settle', <String, dynamic>{'result': 'MET'}),),
              for (final (String label, String result, String why) in <(String, String, String)>[
                ('Not met', 'NOT_MET', 'Why was it not met?'),
                ('Drop', 'DROPPED', 'Why is it dropped?'),
              ])
                button(
                  label,
                  g.text('description')!,
                  () => NoteForm(
                    label: why,
                    button: label,
                    send: (String note, _) => s.api
                        .changePlan(id, 'goals/${g.id}/settle', <String, dynamic>{'result': result, 'note': note}),
                  ),
                ),
            ],
          ],
        ),
      heading(
        'Steps',
        change
            ? TextButton(
                onPressed: () async {
                  await _form(context, 'Add a step', StepForm((Map<String, dynamic> x) => s.api.changePlan(id, 'steps', x)));
                  await reload();
                },
                child: const Text('Add a step'),
              )
            : null,
      ),
      for (final Json x in p.list('steps'))
        WorkCard(
          title: x.text('description')!,
          lines: <String>[stepLine(x.map), _settled(x)],
          chips: <Widget?>[
            SelamStatusChip(
              label: x.text('status') == 'ACTIVE' ? 'Ongoing' : words(x.text('status')),
              tone: switch (x.text('status')) {
                'DONE' => StatusTone.success,
                'ACTIVE' => StatusTone.info,
                _ => StatusTone.neutral,
              },
            ),
          ],
          actions: <Widget>[
            if (active && x.text('status') == 'ACTIVE')
              settle('Step done', 'Is this step finished?',
                  () => s.api.changePlan(id, 'steps/${x.id}/settle', <String, dynamic>{'result': 'DONE'}),),
            if (change && x.text('status') == 'ACTIVE')
              button(
                'Stop',
                x.text('description')!,
                () => NoteForm(
                  label: 'Why is it stopped?',
                  button: 'Stop this step',
                  send: (String note, _) => s.api
                      .changePlan(id, 'steps/${x.id}/settle', <String, dynamic>{'result': 'STOPPED', 'note': note}),
                ),
              ),
          ],
        ),
      heading('Progress and history'),
      for (final Json e in p.list('entries'))
        Padding(
          padding: const EdgeInsets.only(bottom: SelamSpacing.md),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: <Widget>[
              Text(entryText(e), style: text.titleSmall),
              if (e.text('note') != null) Text(e.text('note')!),
              Text(
                joined(<String?>[
                  e.text('byName'),
                  wardTime(e.time('at')!),
                  if (e.text('reviewOn') != null) 'next review ${dayText(e.text('reviewOn')!)}',
                ]),
                style: text.bodySmall,
              ),
            ],
          ),
        ),
    ];
  }

  static String _settled(Json item) =>
      item.time('settledAt') == null ? '' : '${item.text('settledByName')}, ${wardTime(item.time('settledAt')!)}';
}

String stepLine(Map<String, dynamic> step) => joined(<String?>[
      stepKinds[step['kind']],
      step['howOften'] as String?,
      stepPeople[step['byWhom']],
    ]);

/// "Goal met: Blood pressure below 140/90".
String entryText(Json e) {
  final String what = switch (e.text('action')) {
    'STARTED' => 'Plan started',
    'COMPLETED' => 'Plan completed',
    'STOPPED' => 'Plan stopped',
    final String? other => words(other),
  };
  final String? subject = e.text('subject');
  if (subject == null) return what;
  return e.text('action') == 'TAKEN_OVER' ? '$what from $subject' : '$what: $subject';
}

/// Sends what a form holds and closes it. If it is refused, or no answer
/// comes, the form stays with everything that was typed.
mixin _Sending<T extends StatefulWidget> on State<T> {
  bool busy = false;
  String? error;

  Future<void> sendAndClose<R>(Future<R?> Function() send) async {
    final NavigatorState navigator = Navigator.of(context);
    setState(() {
      busy = true;
      error = null;
    });
    try {
      final R? result = await send();
      if (mounted) navigator.pop(result);
    } on Object catch (e) {
      if (mounted) setState(() => error = unconfirmed(e, 'the patient\'s treatment plans'));
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  Widget page(List<Widget> fields, {required String button, required VoidCallback? send}) => ListView(
        padding: const EdgeInsets.all(SelamSpacing.md),
        children: <Widget>[
          for (final Widget f in fields) Padding(padding: const EdgeInsets.only(bottom: SelamSpacing.md), child: f),
          if (error != null) SelamNotice(tone: StatusTone.critical, text: error!),
          FilledButton(onPressed: busy ? null : send, child: Text(button)),
        ],
      );
}

/// Some words, and a date where the step needs one.
class NoteForm extends StatefulWidget {
  const NoteForm({
    required this.label,
    required this.button,
    required this.send,
    this.dateLabel,
    this.dateRequired = false,
    this.least = 1,
    this.most = 2000,
    super.key,
  });

  final String label;
  final String button;
  final Future<void> Function(String note, String? date) send;
  final String? dateLabel;
  final bool dateRequired;
  final int least;
  final int most;

  @override
  State<NoteForm> createState() => _NoteFormState();
}

class _NoteFormState extends State<NoteForm> with _Sending<NoteForm> {
  final TextEditingController _note = TextEditingController();
  String? _date;

  @override
  void dispose() {
    _note.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final bool ready = _note.text.trim().length >= widget.least && (!widget.dateRequired || _date != null);
    return page(
      <Widget>[
        TextField(
          controller: _note,
          autofocus: true,
          minLines: 3,
          maxLines: 8,
          maxLength: widget.most,
          textCapitalization: TextCapitalization.sentences,
          decoration: InputDecoration(
            labelText: widget.label,
            alignLabelWithHint: true,
            helperText: widget.least > 1 ? 'At least ${widget.least} characters' : null,
          ),
          onChanged: (_) => setState(() {}),
        ),
        if (widget.dateLabel != null)
          DayField(label: widget.dateLabel!, value: _date, onChanged: (String? d) => setState(() => _date = d)),
      ],
      button: widget.button,
      send: ready ? () => sendAndClose<void>(() => widget.send(_note.text.trim(), _date)) : null,
    );
  }
}

/// A day from today up to a year ahead.
class DayField extends StatelessWidget {
  const DayField({required this.label, required this.value, required this.onChanged, super.key});

  final String label;
  final String? value;
  final ValueChanged<String?> onChanged;

  @override
  Widget build(BuildContext context) => ChoiceField(
        label: label,
        value: value == null ? null : dayText(value!),
        hint: 'Choose a day',
        onClear: value == null ? null : () => onChanged(null),
        onTap: () async {
          final DateTime now = DateTime.now();
          final DateTime today = DateTime(now.year, now.month, now.day);
          final DateTime? day = await showDatePicker(
            context: context,
            initialDate: value == null ? today : DateTime.parse(value!),
            firstDate: today,
            lastDate: DateTime(now.year, now.month, now.day + 365),
          );
          if (day != null && context.mounted) onChanged(isoDay(day));
        },
      );
}

class GoalForm extends StatefulWidget {
  const GoalForm(this.save, {super.key});

  final Future<void> Function(Map<String, dynamic> goal) save;

  @override
  State<GoalForm> createState() => _GoalFormState();
}

class _GoalFormState extends State<GoalForm> with _Sending<GoalForm> {
  final TextEditingController _what = TextEditingController();
  String? _by;

  @override
  void dispose() {
    _what.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => page(
        <Widget>[
          TextField(
            controller: _what,
            autofocus: true,
            maxLength: 300,
            textCapitalization: TextCapitalization.sentences,
            decoration: const InputDecoration(labelText: 'Goal', helperText: 'For example: blood pressure below 140/90'),
            onChanged: (_) => setState(() {}),
          ),
          DayField(label: 'By (optional)', value: _by, onChanged: (String? d) => setState(() => _by = d)),
        ],
        button: 'Add goal',
        send: _what.text.trim().isEmpty
            ? null
            : () => sendAndClose<void>(
                  () => widget.save(<String, dynamic>{'description': _what.text.trim(), 'targetOn': _by}),
                ),
      );
}

class StepForm extends StatefulWidget {
  const StepForm(this.save, {super.key});

  final Future<void> Function(Map<String, dynamic> step) save;

  @override
  State<StepForm> createState() => _StepFormState();
}

class _StepFormState extends State<StepForm> with _Sending<StepForm> {
  final TextEditingController _what = TextEditingController();
  final TextEditingController _often = TextEditingController();
  String _kind = 'TREATMENT';
  String _who = 'DOCTOR';

  @override
  void dispose() {
    _what.dispose();
    _often.dispose();
    super.dispose();
  }

  Widget _choices(String label, Map<String, String> all, String chosen, ValueChanged<String> onChosen) => Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: <Widget>[
          Text(label, style: Theme.of(context).textTheme.titleSmall),
          const SizedBox(height: SelamSpacing.sm),
          Wrap(
            spacing: SelamSpacing.sm,
            runSpacing: SelamSpacing.xs,
            children: <Widget>[
              for (final MapEntry<String, String> c in all.entries)
                ChoiceChip(
                  label: Text(c.value),
                  selected: c.key == chosen,
                  onSelected: (_) => setState(() => onChosen(c.key)),
                ),
            ],
          ),
        ],
      );

  @override
  Widget build(BuildContext context) => page(
        <Widget>[
          TextField(
            controller: _what,
            autofocus: true,
            maxLength: 300,
            textCapitalization: TextCapitalization.sentences,
            decoration: const InputDecoration(labelText: 'What'),
            onChanged: (_) => setState(() {}),
          ),
          TextField(
            controller: _often,
            maxLength: 120,
            textCapitalization: TextCapitalization.sentences,
            decoration: const InputDecoration(labelText: 'How often (optional)'),
          ),
          _choices('Kind', stepKinds, _kind, (String v) => _kind = v),
          _choices('Who does it', stepPeople, _who, (String v) => _who = v),
        ],
        button: 'Add step',
        send: _what.text.trim().isEmpty
            ? null
            : () => sendAndClose<void>(
                  () => widget.save(<String, dynamic>{
                    'kind': _kind,
                    'description': _what.text.trim(),
                    'howOften': _often.text.trim().isEmpty ? null : _often.text.trim(),
                    'byWhom': _who,
                  }),
                ),
      );
}

/// Writes a new plan. It closes with the plan's identifier.
class NewPlan extends StatefulWidget {
  const NewPlan(this.patient, {super.key});

  final AboutPatient patient;

  @override
  State<NewPlan> createState() => _NewPlanState();
}

class _NewPlanState extends State<NewPlan> with _Sending<NewPlan> {
  static const int _most = 20;
  final TextEditingController _problem = TextEditingController();
  final List<Map<String, dynamic>> _goals = <Map<String, dynamic>>[];
  final List<Map<String, dynamic>> _steps = <Map<String, dynamic>>[];
  String? _reviewOn;

  @override
  void dispose() {
    _problem.dispose();
    super.dispose();
  }

  Widget _items(
    String title,
    List<Map<String, dynamic>> items,
    String add,
    String Function(Map<String, dynamic>) line,
    Widget Function(Future<void> Function(Map<String, dynamic>) save) form,
  ) =>
      Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: <Widget>[
          Text(title, style: Theme.of(context).textTheme.titleMedium),
          for (final Map<String, dynamic> i in items)
            ListTile(
              contentPadding: EdgeInsets.zero,
              title: Text(i['description'] as String),
              subtitle: line(i).isEmpty ? null : Text(line(i)),
              trailing: IconButton(
                tooltip: 'Remove ${i['description']}',
                icon: const Icon(Icons.close),
                onPressed: () => setState(() => items.remove(i)),
              ),
            ),
          if (items.length < _most)
            Align(
              alignment: Alignment.centerLeft,
              child: TextButton.icon(
                icon: const Icon(Icons.add),
                label: Text(add),
                onPressed: () => _form(
                  context,
                  add,
                  form((Map<String, dynamic> item) async => setState(() => items.add(item))),
                ),
              ),
            ),
        ],
      );

  @override
  Widget build(BuildContext context) {
    final StaffServices s = Staff.of(context);
    final bool ready =
        _problem.text.trim().isNotEmpty && _reviewOn != null && _goals.isNotEmpty && _steps.isNotEmpty;
    return page(
      <Widget>[
        Text('For ${widget.patient.name}', style: Theme.of(context).textTheme.titleMedium),
        TextField(
          controller: _problem,
          maxLength: 200,
          textCapitalization: TextCapitalization.sentences,
          decoration: const InputDecoration(labelText: 'Problem being treated'),
          onChanged: (_) => setState(() {}),
        ),
        DayField(label: 'Review on', value: _reviewOn, onChanged: (String? d) => setState(() => _reviewOn = d)),
        _items(
          'Goals',
          _goals,
          'Add a goal',
          (Map<String, dynamic> g) => g['targetOn'] == null ? '' : 'By ${dayText(g['targetOn'] as String)}',
          GoalForm.new,
        ),
        _items('Steps', _steps, 'Add a step', stepLine, StepForm.new),
        Text(
          ready
              ? 'A plan orders nothing. Tests, imaging and medicines are ordered at a workstation.'
              : 'A problem, a review day, one goal and one step are needed.',
          style: Theme.of(context).textTheme.bodySmall,
        ),
      ],
      button: 'Start the plan',
      send: ready
          ? () => sendAndClose<String>(
                () async => (await s.api.startPlan(<String, dynamic>{
                  'patientId': widget.patient.id,
                  'problem': _problem.text.trim(),
                  'reviewOn': _reviewOn,
                  'goals': _goals,
                  'steps': _steps,
                }))
                    .id,
              )
          : null,
    );
  }
}
