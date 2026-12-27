import 'package:material_ui/material_ui.dart';
import 'package:selam_core/selam_core.dart';
import 'package:selam_ui/selam_ui.dart';

import '../choosers.dart';
import '../collaboration.dart';
import '../services.dart';
import '../staff_api.dart';
import '../widgets.dart';

/// A group's subject, or the other person's name.
String conversationTitle(Json c, String? me) =>
    c.text('subject') ??
    c.list('participants').where((Json p) => p.id != me).map((Json p) => p.text('fullName')).firstOrNull ??
    'Conversation';

/// The signed-in person's conversations with colleagues, newest first.
class MessagesScreen extends StatelessWidget {
  const MessagesScreen({super.key});

  @override
  Widget build(BuildContext context) {
    final StaffServices s = Staff.of(context);
    final String? me = s.user.value?.userId;
    return SectionPage(
      title: 'Messages',
      above: Padding(
        padding: const EdgeInsets.only(bottom: SelamSpacing.md),
        child: FilledButton.icon(
          icon: const Icon(Icons.edit_outlined),
          label: const Text('New message'),
          onPressed: () => openPage(context, 'New message', const NewMessage()),
        ),
      ),
      child: Live<List<Json>>(
        load: s.api.conversations,
        again: s.work,
        builder: (BuildContext context, List<Json> all, Future<void> Function() reload) => <Widget>[
          if (all.isEmpty) const EmptyList('No conversations yet. Write to a colleague to start one.'),
          for (final Json c in all)
            WorkCard(
              title: conversationTitle(c, me),
              lines: <String>[
                '${c.child('lastMessage')!.text('senderId') == me ? 'You: ' : ''}'
                    '${_short(c.child('lastMessage')!.text('body') ?? '')}',
                wardTime(c.time('lastMessageAt')!),
              ],
              chips: <Widget?>[
                if (c.number('unread')! > 0)
                  SelamStatusChip(
                    label: '${c.number('unread')} unread',
                    tone: StatusTone.info,
                    icon: Icons.mark_chat_unread_outlined,
                  ),
              ],
              onTap: () async {
                await openThread(context, c.id, conversationTitle(c, me));
                await reload();
              },
            ),
        ],
      ),
    );
  }

  static String _short(String body) {
    final String line = body.replaceAll(RegExp(r'\s+'), ' ');
    return line.characters.length > 90 ? '${line.characters.take(90)}…' : line;
  }
}

Future<void> openThread(BuildContext context, String id, String title) =>
    openPage(context, title, Thread(conversationId: id));

/// One conversation. It asks for new messages every five seconds while it is
/// open and the app is in front, and marks what it shows as read.
class Thread extends StatefulWidget {
  const Thread({required this.conversationId, super.key});

  final String conversationId;

  @override
  State<Thread> createState() => _ThreadState();
}

class _ThreadState extends State<Thread> with Polling<Thread> {
  static const int _page = 50;

  final TextEditingController _text = TextEditingController();
  final Map<int, Json> _messages = <int, Json>{};
  final Map<String, PatientSummary> _names = <String, PatientSummary>{};
  Json? _conversation;
  AboutPatient? _patient;
  bool _loaded = false;
  bool _earlier = false;
  bool _busy = false;
  String? _loadError;
  String? _sendError;

  StaffServices get _s => Staff.of(context);
  String? get _me => _s.user.value?.userId;
  int? get _last => _messages.isEmpty ? null : _messages.keys.reduce((int a, int b) => a > b ? a : b);
  int? get _first => _messages.isEmpty ? null : _messages.keys.reduce((int a, int b) => a < b ? a : b);

  @override
  Duration get every => const Duration(seconds: 5);

  @override
  void dispose() {
    _text.dispose();
    super.dispose();
  }

  @override
  Future<void> poll() async {
    final StaffServices s = _s;
    try {
      final int? after = _last;
      final List<Json> fresh = await s.api.messages(widget.conversationId, after: after);
      final Json conversation = await s.api.conversation(widget.conversationId);
      await _add(fresh);
      if (!mounted) return;
      setState(() {
        if (after == null) _earlier = fresh.length == _page;
        _conversation = conversation;
        _loaded = true;
        _loadError = null;
      });
      if (inFront && conversation.number('unread')! > 0 && _last != null) {
        await s.api.markRead(widget.conversationId, _last!);
        await s.work.refresh();
      }
    } on Object catch (e) {
      if (mounted) setState(() => _loadError = refusalText(e));
    }
  }

  Future<void> _add(List<Json> list) async {
    if (!mounted) return;
    final StaffServices s = _s;
    final Set<String> unknown = list.map((Json m) => m.text('patientId')).whereType<String>().toSet()
      ..removeAll(_names.keys);
    if (unknown.isNotEmpty && (s.user.value?.hasPermission('patient.read') ?? false)) {
      _names.addAll(await s.api.names(unknown));
    }
    if (mounted) setState(() => _messages.addAll(<int, Json>{for (final Json m in list) m.number('seq')!.toInt(): m}));
  }

  Future<void> _showEarlier() async {
    try {
      final List<Json> list = await _s.api.messages(widget.conversationId, before: _first);
      await _add(list);
      if (mounted) setState(() => _earlier = list.length == _page);
    } on Object catch (e) {
      if (mounted) setState(() => _loadError = refusalText(e));
    }
  }

  Future<void> _send() async {
    final StaffServices s = _s;
    final String body = _text.text.trim();
    if (body.isEmpty || _busy) return;
    final int before = _last ?? 0;
    setState(() {
      _busy = true;
      _sendError = null;
    });
    try {
      await s.api.sendMessage(widget.conversationId, body, _patient?.id);
      _sent();
    } on OfflineException {
      // The message may have arrived although its answer did not. Look before
      // asking the person to send it again.
      await poll();
      final bool arrived = _messages.values.any(
        (Json m) => m.number('seq')! > before && m.text('senderId') == _me && m.text('body') == body,
      );
      if (arrived) {
        _sent();
      } else if (mounted) {
        setState(() {
          _sendError = 'Not confirmed as sent. Your message is still here. '
              'Check the Wi-Fi, and that it does not appear above, before you send it again.';
        });
      }
    } on Object catch (e) {
      if (mounted) setState(() => _sendError = refusalText(e));
    } finally {
      if (mounted) setState(() => _busy = false);
    }
    await poll();
  }

  void _sent() {
    if (!mounted) return;
    _text.clear();
    setState(() => _patient = null);
  }

  String? _receipt(Json last) {
    final Json? c = _conversation;
    if (c == null || last.text('senderId') != _me) return null;
    final Iterable<Json> read = c
        .list('participants')
        .where((Json p) => p.id != _me && p.number('lastReadSeq')! >= last.number('seq')!);
    if (read.isEmpty) return 'Sent, not read yet';
    return c.flag('direct') ? 'Read' : 'Read by ${read.map((Json p) => p.text('fullName')).join(', ')}';
  }

  @override
  Widget build(BuildContext context) {
    final List<int> seqs = _messages.keys.toList()..sort((int a, int b) => b.compareTo(a));
    final TextTheme text = Theme.of(context).textTheme;
    final Json? c = _conversation;
    final String? receipt = seqs.isEmpty ? null : _receipt(_messages[seqs.first]!);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: <Widget>[
        if (c != null)
          Padding(
            padding: const EdgeInsets.symmetric(horizontal: SelamSpacing.md),
            child: Text(
              c
                  .list('participants')
                  .where((Json p) => p.id != _me)
                  .map((Json p) =>
                      '${c.flag('direct') ? jobs(p) : p.text('fullName')}${p.flag('working') ? '' : ' (no longer works here)'}',)
                  .join(', '),
              style: text.bodySmall,
              maxLines: 2,
              overflow: TextOverflow.ellipsis,
            ),
          ),
        if (_loadError != null)
          Padding(
            padding: const EdgeInsets.symmetric(horizontal: SelamSpacing.md),
            child: SelamNotice(
              tone: StatusTone.critical,
              text: _loaded ? '$_loadError New messages may be missing.' : _loadError!,
            ),
          ),
        Expanded(
          child: !_loaded
              ? (_loadError == null
                  ? const Center(child: CircularProgressIndicator(semanticsLabel: 'Loading'))
                  : const SizedBox.shrink())
              : ListView(
                  // From the bottom up, so the newest message is the one in view.
                  reverse: true,
                  padding: const EdgeInsets.all(SelamSpacing.md),
                  children: <Widget>[
                    if (receipt != null)
                      Align(alignment: Alignment.centerRight, child: Text(receipt, style: text.bodySmall)),
                    for (final int seq in seqs) _bubble(context, _messages[seq]!),
                    if (_earlier) TextButton(onPressed: _showEarlier, child: const Text('Show earlier messages')),
                  ],
                ),
        ),
        if (_loaded)
          Padding(
            padding: const EdgeInsets.fromLTRB(SelamSpacing.md, 0, SelamSpacing.md, SelamSpacing.sm),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: <Widget>[
                if (_sendError != null) SelamNotice(tone: StatusTone.critical, text: _sendError!),
                PatientField(patient: _patient, onChanged: (AboutPatient? p) => setState(() => _patient = p)),
                Row(
                  crossAxisAlignment: CrossAxisAlignment.end,
                  children: <Widget>[
                    Expanded(
                      child: TextField(
                        controller: _text,
                        minLines: 1,
                        maxLines: 4,
                        maxLength: 4000,
                        buildCounter: _noCounter,
                        textCapitalization: TextCapitalization.sentences,
                        decoration: const InputDecoration(labelText: 'Write a message'),
                      ),
                    ),
                    const SizedBox(width: SelamSpacing.sm),
                    IconButton.filled(
                      tooltip: 'Send',
                      constraints: const BoxConstraints(minWidth: 48, minHeight: 48),
                      icon: const Icon(Icons.send),
                      onPressed: _busy ? null : _send,
                    ),
                  ],
                ),
              ],
            ),
          ),
      ],
    );
  }

  Widget _bubble(BuildContext context, Json m) {
    final ThemeData theme = Theme.of(context);
    final bool own = m.text('senderId') == _me;
    final String? patient = m.text('patientId');
    return Align(
      alignment: own ? Alignment.centerRight : Alignment.centerLeft,
      child: MergeSemantics(
        child: Container(
          constraints: BoxConstraints(maxWidth: MediaQuery.sizeOf(context).width * 0.82),
          margin: const EdgeInsets.only(bottom: SelamSpacing.sm),
          padding: const EdgeInsets.all(SelamSpacing.md),
          decoration: BoxDecoration(
            color: own ? theme.colorScheme.primaryContainer : theme.colorScheme.surface,
            borderRadius: BorderRadius.circular(SelamRadius.card),
          ),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: <Widget>[
              if (!own && !(_conversation?.flag('direct') ?? true))
                Text(m.text('senderName') ?? '', style: theme.textTheme.labelLarge),
              Text(m.text('body') ?? ''),
              if (patient != null) Text(aboutPatient(context, _names[patient]), style: theme.textTheme.labelLarge),
              Text(
                own ? 'You, ${wardTime(m.time('sentAt')!)}' : wardTime(m.time('sentAt')!),
                style: theme.textTheme.bodySmall,
              ),
            ],
          ),
        ),
      ),
    );
  }
}

Widget? _noCounter(BuildContext c, {required int currentLength, required bool isFocused, int? maxLength}) => null;

/// A reader who may not open patients is told so, and sees no name.
String aboutPatient(BuildContext context, PatientSummary? p) =>
    Staff.of(context).user.value?.hasPermission('patient.read') ?? false
        ? 'About ${patientName(p)}'
        : 'About a patient you cannot open';

/// Starts a conversation, about [patient] when it was opened from one.
class NewMessage extends StatefulWidget {
  const NewMessage({this.patient, super.key});

  final AboutPatient? patient;

  @override
  State<NewMessage> createState() => _NewMessageState();
}

class _NewMessageState extends State<NewMessage> {
  final TextEditingController _subject = TextEditingController();
  final TextEditingController _body = TextEditingController();
  late AboutPatient? _patient = widget.patient;
  List<Json> _to = <Json>[];
  bool _busy = false;
  String? _error;

  @override
  void dispose() {
    _subject.dispose();
    _body.dispose();
    super.dispose();
  }

  Future<void> _people() async {
    final List<Json>? chosen = await choosePeople(context, _to);
    if (chosen != null && mounted) setState(() => _to = chosen);
  }

  Future<void> _send() async {
    final StaffServices s = Staff.of(context);
    final NavigatorState navigator = Navigator.of(context);
    final String? me = s.user.value?.userId;
    setState(() {
      _busy = true;
      _error = null;
    });
    try {
      final Json c = await s.api.startConversation(
        <String>[for (final Json p in _to) p.id],
        _body.text.trim(),
        subject: _to.length > 1 ? _subject.text.trim() : null,
        patientId: _patient?.id,
      );
      await s.work.refresh();
      if (!mounted) return;
      await navigator.pushReplacement(
        MaterialPageRoute<void>(
          builder: (_) => DetailPage(title: conversationTitle(c, me), child: Thread(conversationId: c.id)),
        ),
      );
    } on Object catch (e) {
      if (mounted) setState(() => _error = unconfirmed(e, 'Messages'));
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final bool group = _to.length > 1;
    final bool ready = _to.isNotEmpty && _body.text.trim().isNotEmpty && (!group || _subject.text.trim().isNotEmpty);
    return ListView(
      padding: const EdgeInsets.all(SelamSpacing.md),
      children: <Widget>[
        ChoiceField(
          label: 'To',
          value: _to.isEmpty ? null : _to.map((Json p) => p.text('fullName')).join(', '),
          hint: 'Choose colleagues',
          onTap: _people,
        ),
        if (group) ...<Widget>[
          const SizedBox(height: SelamSpacing.md),
          TextField(
            controller: _subject,
            maxLength: 120,
            decoration: const InputDecoration(
              labelText: 'Subject of the group',
              helperText: 'The people in a group are fixed once it starts.',
              helperMaxLines: 3,
            ),
            onChanged: (_) => setState(() {}),
          ),
        ],
        const SizedBox(height: SelamSpacing.md),
        TextField(
          controller: _body,
          minLines: 4,
          maxLines: 8,
          maxLength: 4000,
          buildCounter: _noCounter,
          textCapitalization: TextCapitalization.sentences,
          decoration: const InputDecoration(labelText: 'Message', alignLabelWithHint: true),
          onChanged: (_) => setState(() {}),
        ),
        PatientField(patient: _patient, onChanged: (AboutPatient? p) => setState(() => _patient = p)),
        if (_error != null) SelamNotice(tone: StatusTone.critical, text: _error!),
        const SizedBox(height: SelamSpacing.md),
        FilledButton(onPressed: ready && !_busy ? _send : null, child: const Text('Send')),
      ],
    );
  }
}
