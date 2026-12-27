import 'package:dio/dio.dart';
import 'package:material_ui/material_ui.dart';
import 'package:selam_core/selam_core.dart';

/// Everything the screens need, made once at start-up. A doctor's phone
/// queues nothing: it reads the ward, and observations are recorded live.
class DoctorServices {
  DoctorServices({
    required this.session,
    required this.auth,
    required this.ward,
    ValueNotifier<SessionUser?>? user,
    DateTime Function()? clock,
  })  : clock = clock ?? DateTime.now,
        user = user ?? ValueNotifier<SessionUser?>(null);

  /// The real services, through the gateway at [gatewayUrl].
  factory DoctorServices.connect(String gatewayUrl) {
    final SessionStore session = SessionStore();
    final AuthApi auth = AuthApi(baseUrl: gatewayUrl, session: session, dio: Dio());
    late final DoctorServices services;
    final ApiClient api = ApiClient(
      baseUrl: gatewayUrl,
      session: session,
      refresh: auth.refresh,
      onSessionEnded: () => services.user.value = null,
    );
    return services = DoctorServices(session: session, auth: auth, ward: WardApi(api));
  }

  final SessionStore session;
  final AuthApi auth;
  final WardApi ward;
  final DateTime Function() clock;

  /// Who is signed in; null shows the sign-in screen.
  final ValueNotifier<SessionUser?> user;
  String? organizationCode;

  Future<void> start() async {
    user.value = await session.currentUser();
    organizationCode = await session.organizationCode();
  }
}

class Services extends InheritedWidget {
  const Services({required this.services, required super.child, super.key});

  final DoctorServices services;

  static DoctorServices of(BuildContext context) => context.dependOnInheritedWidgetOfExactType<Services>()!.services;

  @override
  bool updateShouldNotify(Services oldWidget) => oldWidget.services != services;
}
