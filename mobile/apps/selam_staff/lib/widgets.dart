import 'package:material_ui/material_ui.dart';
import 'package:selam_core/selam_core.dart';
import 'package:selam_ui/selam_ui.dart';

import 'staff_api.dart';

/// "HOSPITAL_ADMIN" as "Hospital admin".
String words(String? code) {
  if (code == null || code.isEmpty) return '';
  final String s = code.replaceAll('_', ' ').toLowerCase();
  return s[0].toUpperCase() + s.substring(1);
}

/// 1234.5 as "1,234.50".
String money(num? value, String? currency) {
  if (value == null) return '';
  final List<String> parts = value.abs().toStringAsFixed(2).split('.');
  final String whole = parts[0].replaceAllMapped(RegExp(r'(\d)(?=(\d{3})+$)'), (Match m) => '${m[1]},');
  return '${value < 0 ? '-' : ''}$whole.${parts[1]}${currency == null ? '' : ' $currency'}';
}

/// 21.0 as "21", 2.5 as "2.5".
String quantity(num? n) => n == null ? '' : (n == n.roundToDouble() ? n.toStringAsFixed(0) : '$n');

/// The parts that are known, joined for one line.
String joined(Iterable<String?> parts) =>
    parts.whereType<String>().where((String p) => p.isNotEmpty).join(' · ');

String patientName(PatientSummary? p) => p?.displayName ?? 'Patient';

SelamStatusChip? priorityChip(Json row) => switch (row.text('priority') ?? row.text('urgency')) {
      'STAT' => const SelamStatusChip(label: 'Stat', tone: StatusTone.critical, icon: Icons.priority_high),
      'EMERGENCY' => const SelamStatusChip(label: 'Emergency', tone: StatusTone.critical, icon: Icons.priority_high),
      'URGENT' => const SelamStatusChip(label: 'Urgent', tone: StatusTone.caution, icon: Icons.schedule),
      _ => null,
    };

/// Loads something, shows it, and loads it again on pull or after a step.
/// Give it a new key to load something else.
class Live<T> extends StatefulWidget {
  const Live({required this.load, required this.builder, this.again, super.key});

  final Future<T> Function() load;
  final List<Widget> Function(BuildContext context, T data, Future<void> Function() reload) builder;

  /// Loads again whenever this tells of a change.
  final Listenable? again;

  @override
  State<Live<T>> createState() => _LiveState<T>();
}

class _LiveState<T> extends State<Live<T>> {
  T? _data;
  bool _loaded = false;
  String? _error;
  int _asked = 0;

  @override
  void initState() {
    super.initState();
    widget.again?.addListener(_load);
    _load();
  }

  @override
  void dispose() {
    widget.again?.removeListener(_load);
    super.dispose();
  }

  Future<void> _load() async {
    final int ask = ++_asked;
    try {
      final T data = await widget.load();
      // An earlier request may answer last; only the latest counts.
      if (mounted && ask == _asked) {
        setState(() {
          _data = data;
          _loaded = true;
          _error = null;
        });
      }
    } on Object catch (e) {
      if (mounted && ask == _asked) setState(() => _error = refusalText(e));
    }
  }

  @override
  Widget build(BuildContext context) {
    return RefreshIndicator(
      onRefresh: _load,
      child: ListView(
        physics: const AlwaysScrollableScrollPhysics(),
        padding: const EdgeInsets.fromLTRB(SelamSpacing.md, 0, SelamSpacing.md, SelamSpacing.xl),
        children: <Widget>[
          if (_error != null) ...<Widget>[
            SelamNotice(
              tone: StatusTone.critical,
              text: _loaded ? '$_error What is below may be out of date.' : _error!,
            ),
            TextButton(onPressed: _load, child: const Text('Try again')),
          ],
          if (!_loaded && _error == null)
            const Padding(
              padding: EdgeInsets.all(SelamSpacing.xl),
              child: Center(child: CircularProgressIndicator(semanticsLabel: 'Loading')),
            ),
          if (_loaded) ...widget.builder(context, _data as T, _load),
        ],
      ),
    );
  }
}

/// A page's title, its steps as chips, and the list below.
class SectionPage extends StatelessWidget {
  const SectionPage({
    required this.title,
    required this.child,
    this.subtitle,
    this.steps = const <(String, String)>[],
    this.step,
    this.onStep,
    this.above,
    super.key,
  });

  final String title;
  final String? subtitle;

  /// The key and label of each step.
  final List<(String, String)> steps;
  final String? step;
  final ValueChanged<String>? onStep;
  final Widget? above;
  final Widget child;

  @override
  Widget build(BuildContext context) {
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        Padding(
          padding: const EdgeInsets.symmetric(horizontal: SelamSpacing.md),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: <Widget>[
              SelamPageTitle(title, subtitle: subtitle),
              if (above != null) above!,
            ],
          ),
        ),
        if (steps.length > 1)
          SingleChildScrollView(
            scrollDirection: Axis.horizontal,
            padding: const EdgeInsets.fromLTRB(SelamSpacing.md, 0, SelamSpacing.md, SelamSpacing.sm),
            child: Row(
              children: <Widget>[
                for (final (String key, String label) in steps)
                  Padding(
                    padding: const EdgeInsets.only(right: SelamSpacing.sm),
                    child: ChoiceChip(label: Text(label), selected: key == step, onSelected: (_) => onStep!(key)),
                  ),
              ],
            ),
          ),
        Expanded(child: child),
      ],
    );
  }
}

/// One piece of work in a list.
class WorkCard extends StatelessWidget {
  const WorkCard({
    required this.title,
    this.lines = const <String>[],
    this.chips = const <Widget?>[],
    this.actions = const <Widget>[],
    this.onTap,
    super.key,
  });

  final String title;
  final List<String> lines;
  final List<Widget?> chips;
  final List<Widget> actions;
  final VoidCallback? onTap;

  @override
  Widget build(BuildContext context) {
    final TextTheme text = Theme.of(context).textTheme;
    final List<Widget> shown = chips.whereType<Widget>().toList();
    return SelamSurface(
      onTap: onTap,
      child: Row(
        children: <Widget>[
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: <Widget>[
                Text(title, style: text.titleMedium),
                for (final String l in lines.where((String l) => l.isNotEmpty)) Text(l, style: text.bodyMedium),
                if (shown.isNotEmpty)
                  Padding(
                    padding: const EdgeInsets.only(top: SelamSpacing.sm),
                    child: Wrap(spacing: SelamSpacing.sm, runSpacing: SelamSpacing.xs, children: shown),
                  ),
                if (actions.isNotEmpty)
                  Padding(
                    padding: const EdgeInsets.only(top: SelamSpacing.sm),
                    child: Wrap(spacing: SelamSpacing.sm, runSpacing: SelamSpacing.sm, children: actions),
                  ),
              ],
            ),
          ),
          if (onTap != null) const Icon(Icons.chevron_right),
        ],
      ),
    );
  }
}

/// A button for one step. It is off while the step is being sent, so a second
/// tap cannot send it twice, and shows the service's own words if refused.
class StepButton extends StatefulWidget {
  const StepButton({required this.label, required this.run, this.done, this.primary = true, super.key});

  final String label;

  /// Returns false when the person changed their mind.
  final Future<bool> Function() run;
  final Future<void> Function()? done;
  final bool primary;

  @override
  State<StepButton> createState() => _StepButtonState();
}

class _StepButtonState extends State<StepButton> {
  bool _busy = false;

  Future<void> _go() async {
    final ScaffoldMessengerState messenger = ScaffoldMessenger.of(context);
    setState(() => _busy = true);
    try {
      if (await widget.run()) {
        messenger.showSnackBar(SnackBar(content: Text('${widget.label}: done.')));
        await widget.done?.call();
      }
    } on Object catch (e) {
      messenger.showSnackBar(SnackBar(content: Text(refusalText(e))));
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    // The theme's buttons fill the width; in a row of steps they keep to it.
    final ButtonStyle style = ButtonStyle(
      minimumSize: WidgetStateProperty.all(const Size(48, 48)),
      padding: WidgetStateProperty.all(const EdgeInsets.symmetric(horizontal: SelamSpacing.md)),
    );
    final VoidCallback? press = _busy ? null : _go;
    return widget.primary
        ? FilledButton(style: style, onPressed: press, child: Text(widget.label))
        : OutlinedButton(style: style, onPressed: press, child: Text(widget.label));
  }
}

/// A sentence the person must agree to before a step.
Future<bool> confirm(BuildContext context, String title, String message, String yes) async =>
    await showDialog<bool>(
      context: context,
      builder: (BuildContext context) => AlertDialog(
        title: Text(title),
        content: Text(message),
        actions: <Widget>[
          TextButton(onPressed: () => Navigator.of(context).pop(false), child: const Text('Cancel')),
          TextButton(onPressed: () => Navigator.of(context).pop(true), child: Text(yes)),
        ],
      ),
    ) ??
    false;

/// Asks for one line of text; null when cancelled. It may be left empty when
/// it is not [required].
Future<String?> askText(BuildContext context, String title, String label, String yes, {bool required = true}) =>
    showDialog<String>(
      context: context,
      builder: (BuildContext context) => _AskText(title: title, label: label, yes: yes, required: required),
    );

class _AskText extends StatefulWidget {
  const _AskText({required this.title, required this.label, required this.yes, required this.required});

  final String title;
  final String label;
  final String yes;
  final bool required;

  @override
  State<_AskText> createState() => _AskTextState();
}

class _AskTextState extends State<_AskText> {
  final TextEditingController _text = TextEditingController();

  @override
  void dispose() {
    _text.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    return AlertDialog(
      title: Text(widget.title),
      content: TextField(
        controller: _text,
        autofocus: true,
        maxLength: 500,
        decoration: InputDecoration(labelText: widget.label),
        onChanged: (_) => setState(() {}),
      ),
      actions: <Widget>[
        TextButton(onPressed: () => Navigator.of(context).pop(), child: const Text('Cancel')),
        TextButton(
          onPressed: widget.required && _text.text.trim().isEmpty ? null : () => Navigator.of(context).pop(_text.text.trim()),
          child: Text(widget.yes),
        ),
      ],
    );
  }
}

/// A page opened from a list.
class DetailPage extends StatelessWidget {
  const DetailPage({required this.title, required this.child, super.key});

  final String title;
  final Widget child;

  @override
  Widget build(BuildContext context) =>
      Scaffold(appBar: AppBar(title: Text(title)), body: SafeArea(child: child));
}

Future<void> openPage(BuildContext context, String title, Widget child) => Navigator.of(context).push(
      MaterialPageRoute<void>(builder: (_) => DetailPage(title: title, child: child)),
    );

class EmptyList extends StatelessWidget {
  const EmptyList(this.text, {super.key});

  final String text;

  @override
  Widget build(BuildContext context) => Padding(padding: const EdgeInsets.symmetric(vertical: SelamSpacing.md), child: Text(text));
}

/// A refusal in the service's words. When no answer came the work may have
/// been done all the same, so the person is told where to look first.
String unconfirmed(Object e, String where) => e is OfflineException
    ? 'The network gave no answer, so this may or may not have been sent. Look in $where before you try again.'
    : refusalText(e);

/// A value chosen on another page.
class ChoiceField extends StatelessWidget {
  const ChoiceField({
    required this.label,
    required this.value,
    required this.hint,
    required this.onTap,
    this.onClear,
    super.key,
  });

  final String label;
  final String? value;
  final String hint;
  final VoidCallback onTap;
  final VoidCallback? onClear;

  @override
  Widget build(BuildContext context) => Semantics(
        button: true,
        child: InkWell(
          onTap: onTap,
          child: InputDecorator(
            decoration: InputDecoration(
              labelText: label,
              floatingLabelBehavior: FloatingLabelBehavior.always,
              suffixIcon: onClear == null
                  ? const Icon(Icons.chevron_right)
                  : IconButton(tooltip: 'Clear', icon: const Icon(Icons.close), onPressed: onClear),
            ),
            child: Text(value ?? hint),
          ),
        ),
      );
}
