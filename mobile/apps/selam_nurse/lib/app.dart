import 'package:material_ui/material_ui.dart';
import 'package:selam_core/selam_core.dart';
import 'package:selam_ui/selam_ui.dart';

import 'services.dart';
import 'ward_screen.dart';

class NurseApp extends StatelessWidget {
  const NurseApp({required this.services, super.key});

  final NurseServices services;

  @override
  Widget build(BuildContext context) {
    return Services(
      services: services,
      child: MaterialApp(
        title: 'Selam Nurse',
        theme: SelamTheme.light(),
        // Night shifts work beside sleeping patients.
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
          builder: (BuildContext context, SessionUser? user, _) => switch (user) {
            null => SelamSignInScreen(
                title: 'Selam Nurse',
                auth: services.auth,
                organizationCode: services.organizationCode,
                onSignedIn: (SessionUser user, String organization) {
                  services
                    ..organizationCode = organization
                    ..user.value = user;
                },
              ),
            SessionUser(mfaEnrolmentOnly: true) => const _Stop(
                'This account must set up an authenticator app before it can do anything else. '
                'Set it up at a Selam workstation, then sign in here again.',
              ),
            SessionUser(canAdministerMedication: false, canRecordObservations: false) => const _Stop(
                'This app is for ward nursing. Your account has no permission to record observations '
                'or give medicines.',
              ),
            _ => const WardScreen(),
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
    final NurseServices s = Services.of(context);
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
