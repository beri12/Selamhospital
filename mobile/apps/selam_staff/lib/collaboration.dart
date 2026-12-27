import 'dart:async';
import 'dart:convert';

import 'package:material_ui/material_ui.dart';
import 'package:selam_core/selam_core.dart';

import 'staff_api.dart';

/// Whether this account is a member of staff's. The services refuse messages
/// and tasks to an account that is only a patient's or a guardian's.
bool isStaff(SessionUser u) => u.roles.any((String r) => r != 'PATIENT' && r != 'GUARDIAN');

/// The signed-in person's conversations and open tasks, for the counts in the
/// bar and the lists behind them. It tells its listeners only when something
/// has changed, and forgets everything when the person changes: the next one
/// on a shared phone must not see the last one's messages.
class Collaboration extends ChangeNotifier {
  Collaboration(this._api, this._user) {
    _user.addListener(_forget);
  }

  final StaffApi _api;
  final ValueNotifier<SessionUser?> _user;

  List<Json>? conversations;
  List<Json> mine = const <Json>[];
  List<Json> team = const <Json>[];
  String _seen = '';
  int _asked = 0;

  int get unread => (conversations ?? const <Json>[]).fold(0, (int n, Json c) => n + c.number('unread')!.toInt());
  int get openTasks => mine.length + team.length;

  /// Asks again. Without a connection the last known counts stay.
  Future<void> refresh() async {
    final SessionUser? user = _user.value;
    if (user == null || user.mfaEnrolmentOnly || !isStaff(user)) return;
    final int ask = ++_asked;
    try {
      final List<List<Json>> all =
          await Future.wait(<Future<List<Json>>>[_api.conversations(), _api.tasks('mine'), _api.tasks('team')]);
      // A later request, or another person, has made this answer old.
      if (ask != _asked || !identical(_user.value, user)) return;
      final String now = jsonEncode(<List<Map<String, dynamic>>>[
        for (final List<Json> list in all) <Map<String, dynamic>>[for (final Json j in list) j.map],
      ]);
      if (now == _seen) return;
      _seen = now;
      conversations = all[0];
      mine = all[1];
      team = all[2];
      notifyListeners();
    } on Object {
      return;
    }
  }

  void _forget() {
    _asked++;
    _seen = '';
    conversations = null;
    mine = const <Json>[];
    team = const <Json>[];
    notifyListeners();
  }

  @override
  void dispose() {
    _user.removeListener(_forget);
    super.dispose();
  }
}

/// Repeats [poll] while the app is in front, and at once when it comes back.
/// Nothing runs while the phone is locked or another app is open.
mixin Polling<T extends StatefulWidget> on State<T> {
  Timer? _timer;
  late final AppLifecycleListener _lifecycle;
  bool _polling = false;

  Duration get every;
  Future<void> poll();

  @override
  void initState() {
    super.initState();
    _lifecycle = AppLifecycleListener(onResume: _tick);
    _timer = Timer.periodic(every, (_) => _tick());
    WidgetsBinding.instance.addPostFrameCallback((_) => _tick());
  }

  bool get inFront {
    final AppLifecycleState? s = WidgetsBinding.instance.lifecycleState;
    return s == null || s == AppLifecycleState.resumed;
  }

  Future<void> _tick() async {
    if (!mounted || _polling || !inFront) return;
    _polling = true;
    try {
      await poll();
    } finally {
      _polling = false;
    }
  }

  @override
  void dispose() {
    _timer?.cancel();
    _lifecycle.dispose();
    super.dispose();
  }
}
