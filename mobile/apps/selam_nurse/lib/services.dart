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
    DateTime Function()? clock,
  }) : clock = clock ?? DateTime.now;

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
      outbox: Outbox(store: SecureOutboxStore(), sender: SyncService.senderFor(api)),
    );
    return services;
  }

  final SessionStore session;
  final AuthApi auth;
  final WardApi ward;
  final Outbox outbox;
  final DateTime Function() clock;

  /// Who is signed in; null shows the sign-in screen.
  final ValueNotifier<SessionUser?> user = ValueNotifier<SessionUser?>(null);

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

  /// Doses on this phone not yet accepted by the server, refused ones aside.
  Future<int> waitingToSend() async =>
      (await outbox.entries()).where((OutboxEntry e) => !e.refused).length;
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

/// The service's own sentence for a refusal, or a plain one for no network.
String refusalText(Object e) => switch (e) {
      ApiException(:final ApiError error) => error.message,
      OfflineException() => 'The hospital network could not be reached. Check the Wi-Fi and try again.',
      _ => 'That did not work. Try again.',
    };
