import 'dart:convert';
import 'dart:typed_data';

import 'package:dio/dio.dart';
import 'package:material_ui/material_ui.dart';
import 'package:selam_core/selam_core.dart';
import 'package:selam_doctor/services.dart' show DoctorServices;
import 'package:selam_nurse/services.dart' show NurseServices;
import 'package:selam_staff/services.dart';
import 'package:selam_staff/staff_api.dart';

/// Answers the app's calls from a map of "METHOD path" to data, and keeps
/// what was sent. Anything not in the map is an empty list.
class FakeGateway implements HttpClientAdapter {
  final Map<String, Object?> answers = <String, Object?>{};
  /// Calls whose answer never arrives, as on a bad network.
  final Set<String> lost = <String>{};
  final Map<String, String> refusals = <String, String>{};

  /// The code of a refusal, where the app acts on it.
  final Map<String, String> codes = <String, String>{};
  final List<(String, Object?)> sent = <(String, Object?)>[];

  @override
  Future<ResponseBody> fetch(RequestOptions o, Stream<Uint8List>? body, Future<void>? cancel) async {
    String call = '${o.method} ${o.path}';
    // Task lists may be answered by view.
    final String viewed = '$call?view=${o.queryParameters['view']}';
    if (answers.containsKey(viewed)) call = viewed;
    sent.add((call, o.data));
    if (lost.contains(call)) throw DioException.connectionError(requestOptions: o, reason: 'lost');
    final String? refusal = refusals[call];
    final Map<String, dynamic> reply = refusal == null
        ? <String, dynamic>{
            'success': true,
            'data': answers.containsKey(call) ? answers[call] : <dynamic>[],
            'correlationId': 'c',
          }
        : <String, dynamic>{
            'success': false,
            'error': <String, dynamic>{'code': codes[call] ?? 'NO', 'message': refusal, 'details': <dynamic>[]},
            'correlationId': 'c',
          };
    return ResponseBody.fromString(
      jsonEncode(reply),
      refusal == null ? 200 : 409,
      headers: <String, List<String>>{
        Headers.contentTypeHeader: <String>[Headers.jsonContentType],
      },
    );
  }

  @override
  void close({bool force = false}) {}
}

class FakeAuth implements AuthApi {
  int signOuts = 0;
  @override
  Future<void> signOut({SignOutReason reason = SignOutReason.userRequested}) async => signOuts++;
  @override
  dynamic noSuchMethod(Invocation invocation) => throw UnsupportedError('${invocation.memberName}');
}

class MemoryOutbox implements OutboxStore {
  final List<OutboxEntry> all = <OutboxEntry>[];
  @override
  Future<List<OutboxEntry>> pending() async => List<OutboxEntry>.of(all);
  @override
  Future<void> put(OutboxEntry e) async {
    all
      ..removeWhere((OutboxEntry x) => x.id == e.id)
      ..add(e);
  }

  @override
  Future<void> remove(String id) async => all.removeWhere((OutboxEntry x) => x.id == id);
  @override
  Future<int> nextSequence() async => all.length + 1;
}

SessionUser person(String role, List<String> permissions, {String id = 'u1'}) => SessionUser(
      userId: id,
      fullName: 'Almaz Bekele',
      organizationId: 'o1',
      facilityId: 'f1',
      roles: <String>[role],
      allowedFacilities: const <String>['f1'],
      permissions: permissions,
    );

/// The app's own services over [gateway], with [user] signed in.
StaffServices staff(FakeGateway gateway, SessionUser? user, {MemoryOutbox? outbox, FakeAuth? auth}) {
  final ValueNotifier<SessionUser?> who = ValueNotifier<SessionUser?>(user);
  final SessionStore session = SessionStore();
  final AuthApi a = auth ?? FakeAuth();
  final ApiClient client =
      ApiClient(baseUrl: 'http://gateway', session: session, dio: Dio()..httpClientAdapter = gateway);
  final WardApi ward = WardApi(client);
  return StaffServices(
    session: session,
    auth: a,
    api: StaffApi(client),
    user: who,
    doctor: DoctorServices(session: session, auth: a, ward: ward, user: who),
    nurse: NurseServices(
      session: session,
      auth: a,
      ward: ward,
      user: who,
      outbox: Outbox(
        store: outbox ?? MemoryOutbox(),
        sender: (_) async => OutboxResult.offline,
        currentUser: () async => who.value?.userId,
      ),
    ),
  );
}
