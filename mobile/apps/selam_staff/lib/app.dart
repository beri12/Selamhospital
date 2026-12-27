import 'package:material_ui/material_ui.dart';
import 'package:selam_core/selam_core.dart';
import 'package:selam_doctor/services.dart' as doctor;
import 'package:selam_nurse/services.dart' as nurse;
import 'package:selam_ui/selam_ui.dart';

import 'collaboration.dart';
import 'sections.dart';
import 'services.dart';

class StaffApp extends StatefulWidget {
  const StaffApp({required this.services, super.key});

  final StaffServices services;

  @override
  State<StaffApp> createState() => _StaffAppState();
}

class _StaffAppState extends State<StaffApp> {
  final GlobalKey<NavigatorState> _navigator = GlobalKey<NavigatorState>();

  @override
  void initState() {
    super.initState();
    widget.services.user.addListener(_userChanged);
  }

  @override
  void dispose() {
    widget.services.user.removeListener(_userChanged);
    super.dispose();
  }

  /// When the session ends, an open chart or order must not stay on screen
  /// over the sign-in page.
  void _userChanged() {
    if (widget.services.user.value == null) {
      _navigator.currentState?.popUntil((Route<dynamic> r) => r.isFirst);
    }
  }

  @override
  Widget build(BuildContext context) {
    final StaffServices s = widget.services;
    // The services sit above the navigator so that pushed pages find them.
    return Staff(
      services: s,
      child: nurse.Services(
        services: s.nurse,
        child: doctor.Services(
          services: s.doctor,
          child: MaterialApp(
            title: appName,
            navigatorKey: _navigator,
            theme: SelamTheme.light(),
            darkTheme: SelamTheme.wardDark(),
            debugShowCheckedModeBanner: false,
            builder: (BuildContext context, Widget? child) {
              final MediaQueryData media = MediaQuery.of(context);
              return MediaQuery(
                data: media.copyWith(textScaler: media.textScaler.clamp(minScaleFactor: 1, maxScaleFactor: 2)),
                child: child!,
              );
            },
            home: ValueListenableBuilder<SessionUser?>(
              valueListenable: s.user,
              builder: (BuildContext context, SessionUser? user, _) {
                if (user == null) {
                  return SelamSignInScreen(
                    title: appName,
                    auth: s.auth,
                    organizationCode: s.organizationCode,
                    onSignedIn: (SessionUser u, String organization) {
                      s
                        ..organizationCode = organization
                        ..user.value = u;
                    },
                  );
                }
                if (user.mfaEnrolmentOnly) {
                  return const _Stop('This account must set up an authenticator app before it can do anything else. '
                      'Set it up at a Selam workstation, then sign in here again.');
                }
                final List<Section> mine = sectionsFor(user);
                if (mine.isEmpty) {
                  return const _Stop('Your role has no work in this app yet. Use a Selam workstation.');
                }
                return _Home(key: ValueKey<String>(user.userId), user: user, sections: mine);
              },
            ),
          ),
        ),
      ),
    );
  }
}

Future<void> _signOut(BuildContext context) async {
  final ScaffoldMessengerState messenger = ScaffoldMessenger.of(context);
  final int waiting = await Staff.of(context).signOut();
  if (waiting > 0) {
    messenger.showSnackBar(
      SnackBar(
        content: Text('$waiting ${waiting == 1 ? 'record is' : 'records are'} still waiting to send. '
            'Connect to the hospital network before signing out.'),
      ),
    );
  }
}

/// The signed-in person's work: up to five areas in the bar at the bottom,
/// or four and the rest under More.
class _Home extends StatefulWidget {
  const _Home({required this.user, required this.sections, super.key});

  final SessionUser user;
  final List<Section> sections;

  @override
  State<_Home> createState() => _HomeState();
}

class _HomeState extends State<_Home> with Polling<_Home> {
  static const int _slots = 5;
  int _at = 0;

  @override
  Duration get every => const Duration(seconds: 20);

  @override
  Future<void> poll() => Staff.of(context).work.refresh();

  Future<void> _more() async {
    final int? chosen = await showModalBottomSheet<int>(
      context: context,
      showDragHandle: true,
      builder: (BuildContext context) => SafeArea(
        child: ListView(
          shrinkWrap: true,
          children: <Widget>[
            for (int i = _slots - 1; i < widget.sections.length; i++)
              ListTile(
                leading: Icon(widget.sections[i].icon),
                title: Text(widget.sections[i].label),
                selected: i == _at,
                onTap: () => Navigator.of(context).pop(i),
              ),
          ],
        ),
      ),
    );
    if (chosen != null && mounted) setState(() => _at = chosen);
  }

  @override
  Widget build(BuildContext context) {
    final List<Section> all = widget.sections;
    final bool more = all.length > _slots;
    final int shown = more ? _slots - 1 : all.length;
    final Section now = all[_at];
    final Widget page = KeyedSubtree(key: ValueKey<String>(now.label), child: now.build());
    return Scaffold(
      body: now.ownHeader
          ? page
          : SafeArea(
              child: Column(
                children: <Widget>[
                  Padding(
                    padding: const EdgeInsets.fromLTRB(SelamSpacing.md, SelamSpacing.sm, SelamSpacing.md, 0),
                    child: SelamAppHeader(
                      appName: appName,
                      userName: widget.user.fullName,
                      onSignOut: () => _signOut(context),
                    ),
                  ),
                  if (_at == 0 && widget.user.mfaEnrolBy != null)
                    Padding(
                      padding: const EdgeInsets.symmetric(horizontal: SelamSpacing.md),
                      child: SelamNotice(
                        tone: StatusTone.caution,
                        text: 'Set up an authenticator app before ${wardTime(widget.user.mfaEnrolBy!)}. '
                            'After that this account cannot sign in without one. It is set up at a Selam workstation.',
                      ),
                    ),
                  Expanded(child: page),
                ],
              ),
            ),
      bottomNavigationBar: all.length < 2
          ? null
          : ListenableBuilder(
              listenable: Staff.of(context).work,
              builder: (BuildContext context, _) => NavigationBar(
              indicatorColor: Theme.of(context).colorScheme.primary,
              selectedIndex: _at < shown ? _at : shown,
              onDestinationSelected: (int i) {
                if (more && i == shown) {
                  _more();
                } else {
                  setState(() => _at = i);
                }
              },
              destinations: <Widget>[
                for (final Section s in all.take(shown)) NavigationDestination(icon: _icon(context, s), label: s.label),
                if (more) const NavigationDestination(icon: Icon(Icons.more_horiz), label: 'More'),
              ],
            ),),
    );
  }

  static Widget _icon(BuildContext context, Section s) {
    final int n = s.waiting?.call(Staff.of(context).work) ?? 0;
    return n == 0
        ? Icon(s.icon)
        : Badge(label: Text(n > 99 ? '99+' : '$n', semanticsLabel: '$n waiting'), child: Icon(s.icon));
  }
}

class _Stop extends StatelessWidget {
  const _Stop(this.message);

  final String message;

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      body: SafeArea(
        child: Padding(
          padding: const EdgeInsets.all(SelamSpacing.lg),
          child: Column(
            mainAxisAlignment: MainAxisAlignment.center,
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: <Widget>[
              Text(message, style: Theme.of(context).textTheme.bodyLarge),
              const SizedBox(height: SelamSpacing.lg),
              FilledButton(onPressed: () => _signOut(context), child: const Text('Sign out')),
            ],
          ),
        ),
      ),
    );
  }
}
