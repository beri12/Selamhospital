import 'package:dio/dio.dart';
import 'package:material_ui/material_ui.dart';
import 'package:selam_core/selam_core.dart';
import 'package:selam_doctor/services.dart';
import 'package:selam_nurse/services.dart' show NurseServices;

import 'collaboration.dart';
import 'staff_api.dart';

/// Everything the screens need, made once at start-up. The nurse and doctor
/// screens keep their own service classes; all three share one session, one
/// outbox and one signed-in person.
class StaffServices {
  StaffServices({
    required this.session,
    required this.auth,
    required this.api,
    required this.nurse,
    required this.doctor,
    required this.user,
  }) : work = Collaboration(api, user);

  /// The real services, through the gateway at [gatewayUrl].
  factory StaffServices.connect(String gatewayUrl) {
    final ValueNotifier<SessionUser?> user = ValueNotifier<SessionUser?>(null);
    final SessionStore session = SessionStore();
    final AuthApi auth = AuthApi(baseUrl: gatewayUrl, session: session, dio: Dio());
    final ApiClient client = ApiClient(
      baseUrl: gatewayUrl,
      session: session,
      refresh: auth.refresh,
      onSessionEnded: () => user.value = null,
    );
    final WardApi ward = WardApi(client);
    return StaffServices(
      session: session,
      auth: auth,
      api: StaffApi(client),
      user: user,
      doctor: DoctorServices(session: session, auth: auth, ward: ward, user: user),
      nurse: NurseServices(
        session: session,
        auth: auth,
        ward: ward,
        user: user,
        outbox: Outbox(
          store: SecureOutboxStore(),
          sender: SyncService.senderFor(client),
          currentUser: () async => (await session.currentUser())?.userId,
        ),
      ),
    );
  }

  final SessionStore session;
  final AuthApi auth;
  final StaffApi api;
  final NurseServices nurse;
  final DoctorServices doctor;

  /// Messages and tasks for the signed-in person.
  final Collaboration work;

  /// Who is signed in; null shows the sign-in screen.
  final ValueNotifier<SessionUser?> user;
  String? organizationCode;

  Future<void> start() async {
    // Reads the stored session into [user] and starts sending queued doses.
    await nurse.start();
    organizationCode = await session.organizationCode();
  }

  /// Signs out, unless this person's doses are still waiting to send. Returns
  /// how many are.
  Future<int> signOut() async {
    final int waiting = await nurse.waitingToSend();
    if (waiting > 0) {
      await nurse.outbox.drain();
      if (await nurse.waitingToSend() > 0) return waiting;
    }
    await auth.signOut();
    user.value = null;
    return 0;
  }
}

class Staff extends InheritedWidget {
  const Staff({required this.services, required super.child, super.key});

  final StaffServices services;

  static StaffServices of(BuildContext context) => context.dependOnInheritedWidgetOfExactType<Staff>()!.services;

  @override
  bool updateShouldNotify(Staff oldWidget) => oldWidget.services != services;
}
