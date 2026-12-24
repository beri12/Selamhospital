import 'package:material_ui/material_ui.dart';
import 'package:selam_core/selam_core.dart';
import 'package:selam_ui/selam_ui.dart';

import 'inpatients_screen.dart';
import 'services.dart';

/// Reading the ward chart needs one of these; the clinical service checks it
/// again on every call.
bool canReadWard(SessionUser u) =>
    u.hasPermission('encounter.document') || u.canRecordObservations || u.canAdministerMedication;

class DoctorApp extends StatelessWidget {
  const DoctorApp({required this.services, super.key});

  final DoctorServices services;

  @override
  Widget build(BuildContext context) {
    return Services(
      services: services,
      child: MaterialApp(
        title: 'Selam Doctor',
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
          valueListenable: services.user,
          builder: (BuildContext context, SessionUser? user, _) {
            if (user == null) {
              return SelamSignInScreen(
                title: 'Selam Doctor',
                auth: services.auth,
                organizationCode: services.organizationCode,
                onSignedIn: (SessionUser u, String organization) {
                  services
                    ..organizationCode = organization
                    ..user.value = u;
                },
              );
            }
            if (user.mfaEnrolmentOnly) {
              return const _Stop('This account must set up an authenticator app before it can do anything else. '
                  'Set it up at a Selam workstation, then sign in here again.');
            }
            if (!canReadWard(user)) {
              return const _Stop('This app is for doctors on the ward. Your account has no permission to read '
                  'the ward chart.');
            }
            return const InpatientsScreen();
          },
        ),
      ),
    );
  }
}

class _Stop extends StatelessWidget {
  const _Stop(this.message);

  final String message;

  @override
  Widget build(BuildContext context) {
    final DoctorServices s = Services.of(context);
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
              FilledButton(
                onPressed: () async {
                  await s.auth.signOut();
                  s.user.value = null;
                },
                child: const Text('Sign out'),
              ),
            ],
          ),
        ),
      ),
    );
  }
}
