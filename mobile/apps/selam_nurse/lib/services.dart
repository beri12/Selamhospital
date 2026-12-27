import 'dart:async';

import 'package:dio/dio.dart';
import 'package:material_ui/material_ui.dart';
import 'package:selam_core/selam_core.dart';

/// Everything the screens need, made once at start-up.
class NurseServices {
  NurseServices({
    required this.session,
    required this.auth,
    required this.ward,
    required this.outbox,
    ValueNotifier<SessionUser?>? user,
    DateTime Function()? clock,
  })  : clock = clock ?? DateTime.now,
        user = user ?? ValueNotifier<SessionUser?>(null);

  /// The real services, through the gateway at [gatewayUrl].
  factory NurseServices.connect(String gatewayUrl) {
    final SessionStore session = SessionStore();
    final AuthApi auth = AuthApi(baseUrl: gatewayUrl, session: session, dio: Dio());
    late final NurseServices services;
    final ApiClient api = ApiClient(
      baseUrl: gatewayUrl,
      session: session,
      refresh: auth.refresh,
      onSessionEnded: () => services.user.value = null,
    );
    services = NurseServices(
      session: session,
      auth: auth,
      ward: WardApi(api),
      outbox: Outbox(
        store: SecureOutboxStore(),
        sender: SyncService.senderFor(api),
        currentUser: () async => (await session.currentUser())?.userId,
      ),
    );
    return services;
  }

  final SessionStore session;
  final AuthApi auth;
  final WardApi ward;
  final Outbox outbox;
  final DateTime Function() clock;

  /// Who is signed in; null shows the sign-in screen. The staff application
  /// passes its own, so signing out anywhere signs out everywhere.
  final ValueNotifier<SessionUser?> user;

  String? organizationCode;
  Timer? _sync;

  Future<void> start() async {
    user.value = await session.currentUser();
    organizationCode = await session.organizationCode();
    await outbox.refresh();
    // Queued doses go as soon as the network lets them; the outbox stops at
    // the first entry it cannot send and keeps every key.
    _sync = Timer.periodic(const Duration(seconds: 30), (_) => unawaited(outbox.drain()));
    unawaited(outbox.drain());
  }

  Future<void> dispose() async {
    _sync?.cancel();
    await outbox.dispose();
  }

  /// This person's doses on the phone not yet accepted by the server, refused
  /// ones aside. A colleague's wait for that colleague to sign in again.
  Future<int> waitingToSend() async => (await outbox.entries())
      .where((OutboxEntry e) => !e.refused && (e.recordedBy == null || e.recordedBy == user.value?.userId))
      .length;
}

/// Hands the services down the widget tree.
class Services extends InheritedWidget {
  const Services({required this.services, required super.child, super.key});

  final NurseServices services;

  static NurseServices of(BuildContext context) =>
      context.dependOnInheritedWidgetOfExactType<Services>()!.services;

  @override
  bool updateShouldNotify(Services oldWidget) => oldWidget.services != services;
}
