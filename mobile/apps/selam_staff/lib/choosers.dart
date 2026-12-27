import 'package:material_ui/material_ui.dart';
import 'package:selam_core/selam_core.dart';
import 'package:selam_ui/selam_ui.dart';

import 'services.dart';
import 'staff_api.dart';
import 'widgets.dart';

/// A patient a message or a task is about.
typedef AboutPatient = ({String id, String name});

/// Who a task is for: one person, or anyone in a role.
typedef Assignee = ({String? personId, String? role, String label});

String jobs(Json person) => rolesOf(person).map(words).join(', ');
List<String> rolesOf(Json person) => ((person.map['roles'] as List<dynamic>?) ?? <dynamic>[]).cast<String>();

bool _matches(String text, String typed) =>
    typed.toLowerCase().split(RegExp(r'\s+')).every((String w) => text.toLowerCase().contains(w));

Future<T?> _choose<T>(BuildContext context, String title, Widget child) => Navigator.of(context).push<T>(
      MaterialPageRoute<T>(builder: (_) => DetailPage(title: title, child: child)),
    );

/// Colleagues at this branch, one or several; null when nothing was chosen.
Future<List<Json>?> choosePeople(BuildContext context, List<Json> already) =>
    _choose<List<Json>>(context, 'Who to', _People(already));

/// One person or one role. [except] already has the task.
Future<Assignee?> chooseAssignee(BuildContext context, {String? except}) =>
    _choose<Assignee>(context, 'Who for', _Assignees(except));

Future<AboutPatient?> choosePatient(BuildContext context) =>
    _choose<AboutPatient>(context, 'Which patient', const _FindPatient());

class _People extends StatefulWidget {
  const _People(this.already);

  final List<Json> already;

  @override
  State<_People> createState() => _PeopleState();
}

class _PeopleState extends State<_People> {
  late final Map<String, Json> _chosen = <String, Json>{for (final Json p in widget.already) p.id: p};
  String _typed = '';

  @override
  Widget build(BuildContext context) {
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        Padding(
          padding: const EdgeInsets.symmetric(horizontal: SelamSpacing.md),
          child: SelamSearchField(hint: 'Name or job', onChanged: (String v) => setState(() => _typed = v.trim())),
        ),
        Expanded(
          child: Live<List<Json>>(
            load: Staff.of(context).api.colleagues,
            builder: (BuildContext context, List<Json> all, _) {
              final List<Json> shown =
                  all.where((Json p) => _matches('${p.text('fullName')} ${jobs(p)}', _typed)).toList();
              return <Widget>[
                if (shown.isEmpty) const EmptyList('No colleague at this branch matches.'),
                for (final Json p in shown)
                  CheckboxListTile(
                    contentPadding: EdgeInsets.zero,
                    value: _chosen.containsKey(p.id),
                    title: Text(p.text('fullName')!),
                    subtitle: Text(jobs(p)),
                    onChanged: (bool? on) =>
                        setState(() => (on ?? false) ? _chosen[p.id] = p : _chosen.remove(p.id)),
                  ),
              ];
            },
          ),
        ),
        Padding(
          padding: const EdgeInsets.all(SelamSpacing.md),
          child: FilledButton(
            onPressed: _chosen.isEmpty ? null : () => Navigator.of(context).pop(_chosen.values.toList()),
            child: Text(_chosen.length < 2 ? 'Choose' : 'Choose ${_chosen.length} people'),
          ),
        ),
      ],
    );
  }
}

class _Assignees extends StatefulWidget {
  const _Assignees(this.except);

  final String? except;

  @override
  State<_Assignees> createState() => _AssigneesState();
}

class _AssigneesState extends State<_Assignees> {
  String _typed = '';

  @override
  Widget build(BuildContext context) {
    final StaffServices s = Staff.of(context);
    final SessionUser? me = s.user.value;
    final TextStyle? heading = Theme.of(context).textTheme.titleMedium;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        Padding(
          padding: const EdgeInsets.symmetric(horizontal: SelamSpacing.md),
          child: SelamSearchField(hint: 'Name or job', onChanged: (String v) => setState(() => _typed = v.trim())),
        ),
        Expanded(
          child: Live<List<Json>>(
            load: s.api.colleagues,
            builder: (BuildContext context, List<Json> others, _) {
              final List<Json> people = <Json>[
                if (me != null)
                  Json(<String, dynamic>{'id': me.userId, 'fullName': '${me.fullName} (you)', 'roles': me.roles}),
                ...others,
              ];
              final List<String> roles = (people.expand(rolesOf).toSet().toList()..sort())
                  .where((String r) => _matches(words(r), _typed))
                  .toList();
              final List<Json> shown = people
                  .where((Json p) => p.id != widget.except && _matches('${p.text('fullName')} ${jobs(p)}', _typed))
                  .toList();
              return <Widget>[
                if (roles.isNotEmpty) Text('Anyone in a role', style: heading),
                for (final String r in roles)
                  ListTile(
                    contentPadding: EdgeInsets.zero,
                    title: Text('Any ${words(r).toLowerCase()}'),
                    onTap: () => Navigator.of(context)
                        .pop<Assignee>((personId: null, role: r, label: 'Any ${words(r).toLowerCase()}')),
                  ),
                if (shown.isNotEmpty) Text('One person', style: heading),
                for (final Json p in shown)
                  ListTile(
                    contentPadding: EdgeInsets.zero,
                    title: Text(p.text('fullName')!),
                    subtitle: Text(jobs(p)),
                    onTap: () => Navigator.of(context)
                        .pop<Assignee>((personId: p.id, role: null, label: p.text('fullName')!)),
                  ),
                if (roles.isEmpty && shown.isEmpty) const EmptyList('Nobody at this branch matches.'),
              ];
            },
          ),
        ),
      ],
    );
  }
}

class _FindPatient extends StatefulWidget {
  const _FindPatient();

  @override
  State<_FindPatient> createState() => _FindPatientState();
}

class _FindPatientState extends State<_FindPatient> {
  String _term = '';

  @override
  Widget build(BuildContext context) {
    final StaffServices s = Staff.of(context);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        Padding(
          padding: const EdgeInsets.all(SelamSpacing.md),
          child: TextField(
            autofocus: true,
            textInputAction: TextInputAction.search,
            decoration: const InputDecoration(labelText: 'Name, phone or MRN'),
            onSubmitted: (String v) => setState(() => _term = v.trim()),
          ),
        ),
        if (_term.length >= 2)
          Expanded(
            child: Live<List<Json>>(
              key: ValueKey<String>(_term),
              load: () => s.api.searchPatients(_term),
              builder: (BuildContext context, List<Json> found, _) => <Widget>[
                if (found.isEmpty) EmptyList('No patient matches "$_term".'),
                for (final Json p in found)
                  WorkCard(
                    title: p.text('fullName') ?? 'Patient',
                    lines: <String>[
                      joined(<String?>[
                        words(p.text('sex')),
                        if (p.text('dateOfBirth') != null) 'Born ${p.text('dateOfBirth')}',
                        p.text('phone'),
                      ]),
                    ],
                    onTap: () =>
                        Navigator.of(context).pop<AboutPatient>((id: p.id, name: p.text('fullName') ?? 'Patient')),
                  ),
              ],
            ),
          ),
      ],
    );
  }
}

/// Adds or removes the patient. Shown only to people who may open patients.
class PatientField extends StatelessWidget {
  const PatientField({required this.patient, required this.onChanged, super.key});

  final AboutPatient? patient;
  final ValueChanged<AboutPatient?> onChanged;

  @override
  Widget build(BuildContext context) {
    if (!(Staff.of(context).user.value?.hasPermission('patient.read') ?? false)) return const SizedBox.shrink();
    return Align(
      alignment: Alignment.centerLeft,
      child: patient == null
          ? TextButton.icon(
              icon: const Icon(Icons.person_add_alt),
              label: const Text('Add a patient'),
              onPressed: () async {
                final AboutPatient? p = await choosePatient(context);
                if (p != null) onChanged(p);
              },
            )
          : InputChip(
              label: Text('About ${patient!.name}'),
              deleteButtonTooltipMessage: 'Remove the patient',
              onDeleted: () => onChanged(null),
            ),
    );
  }
}
