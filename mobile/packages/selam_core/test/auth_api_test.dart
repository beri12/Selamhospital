import 'package:dio/dio.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:selam_core/selam_core.dart';

import 'support/fake_server.dart';

void main() {
  late FakeServer server;
  late SessionStore session;
  late AuthApi auth;
  late ApiClient api;
  late int ended;

  setUp(() {
    FlutterSecureStorage.setMockInitialValues(<String, String>{});
    server = FakeServer((Seen r) => (404, refused('NOT_FOUND', 'No route')));
    session = SessionStore();
    final Dio dio = Dio()..httpClientAdapter = server;
    auth = AuthApi(baseUrl: 'http://gateway', session: session, dio: dio, deviceId: 'ward-phone-3');
    ended = 0;
    api = ApiClient(
      baseUrl: 'http://gateway',
      session: session,
      refresh: auth.refresh,
      onSessionEnded: () => ended++,
      dio: Dio()..httpClientAdapter = server,
    );
  });

  test('a code is asked for when the service answers MFA_REQUIRED, then sign-in completes', () async {
    server.route = (Seen r) {
      final Map<String, dynamic> body = r.body! as Map<String, dynamic>;
      if (body['totpCode'] == null) {
        return (401, refused('MFA_REQUIRED', 'Enter the six digit code from your authenticator app.'));
      }
      return (200, ok(tokens('a1')));
    };

    await expectLater(
      auth.signIn(organizationCode: 'SELAM', username: 'nurse.almaz', password: 'pw'),
      throwsA(isA<ApiException>().having((ApiException e) => e.error.code, 'code', 'MFA_REQUIRED')),
    );
    final SessionUser user =
        await auth.signIn(organizationCode: ' SELAM ', username: 'nurse.almaz', password: 'pw', code: '123456');

    expect(user.fullName, 'Almaz Bekele');
    expect(user.canAdministerMedication, isTrue);
    expect(await session.accessToken(), 'a1');
    final Map<String, dynamic> sent = server.seen.last.body! as Map<String, dynamic>;
    expect(sent['organizationCode'], 'SELAM');
    expect(sent['deviceId'], 'ward-phone-3');
    expect(server.seen.last.path, '/api/v1/auth/login');
  });

  test('an expired access token is refreshed once, and the call is retried with the new one', () async {
    await session.save(
      SessionTokens.fromJson(tokens('old', expires: DateTime.now().add(const Duration(minutes: 10)))),
      SessionUser.fromJson(profile()),
    );
    server.route = (Seen r) {
      if (r.path == '/api/v1/auth/refresh') {
        return (200, ok(tokens('new', refresh: 'r2')));
      }
      return r.headers['Authorization'] == 'Bearer new'
          ? (200, ok(<dynamic>[]))
          : (401, refused('UNAUTHORIZED', 'Sign in again.'));
    };

    final List<Inpatient> list = await WardApi(api).inpatients();

    expect(list, isEmpty);
    expect(server.seen.where((Seen s) => s.path == '/api/v1/auth/refresh'), hasLength(1));
    expect((await session.tokens())!.refreshToken, 'r2');
    expect(ended, 0);
  });

  test('two calls that both find the token expired share one refresh, because each refresh token works once', () async {
    await session.save(
      SessionTokens.fromJson(tokens('stale', expires: DateTime.now().subtract(const Duration(minutes: 1)))),
      SessionUser.fromJson(profile()),
    );
    server.route = (Seen r) => r.path == '/api/v1/auth/refresh'
        ? (200, ok(tokens('fresh', refresh: 'r2')))
        : (200, ok(<dynamic>[]));

    await Future.wait(<Future<Object?>>[WardApi(api).inpatients(), WardApi(api).inpatients()]);

    expect(server.seen.where((Seen s) => s.path == '/api/v1/auth/refresh'), hasLength(1));
    expect(server.seen.where((Seen s) => s.path == '/api/v1/nursing/inpatients').map((Seen s) => s.headers['Authorization']),
        everyElement('Bearer fresh'),);
  });

  test('when the refresh is refused the session ends here too', () async {
    await session.save(SessionTokens.fromJson(tokens('old')), SessionUser.fromJson(profile()));
    server.route = (Seen r) => r.path == '/api/v1/auth/refresh'
        ? (401, refused('INVALID_REFRESH_TOKEN', 'Sign in again.'))
        : (401, refused('UNAUTHORIZED', 'Sign in again.'));

    await expectLater(WardApi(api).inpatients(), throwsA(isA<ApiException>()));

    expect(await session.tokens(), isNull);
    expect(await session.currentUser(), isNull);
    expect(ended, 1);
  });

  test('a borrowed session acts once as the second nurse and never replaces the one on the device', () async {
    await session.save(SessionTokens.fromJson(tokens('mine')), SessionUser.fromJson(profile()));
    server.route = (Seen r) => switch (r.path) {
          '/api/v1/auth/login' => (200, ok(tokens('witness'))),
          '/api/v1/auth/logout' => (200, ok(null)),
          _ => (200, ok(<String, dynamic>{
              'id': 'a1', 'orderId': 'o1', 'outcome': 'GIVEN', 'status': 'WITNESSED',
              'administeredAt': '2026-12-20T08:00:00Z', 'recordedByName': 'Almaz Bekele', 'controlled': true,
              'witnessedByName': 'Sara Tesfaye',
            },),),
        };

    final BorrowedSession witness =
        await auth.borrow(organizationCode: 'SELAM', username: 'nurse.sara', password: 'pw', code: '654321');
    final Administration done = await WardApi(api).witness('a1', witnessToken: witness.accessToken);
    await auth.endBorrowed(witness);

    expect(done.status, AdministrationStatus.witnessed);
    final Seen call = server.seen.firstWhere((Seen s) => s.path.endsWith('/witness'));
    expect(call.headers['Authorization'], 'Bearer witness');
    expect(server.seen.last.path, '/api/v1/auth/logout');
    expect(server.seen.last.headers['Authorization'], 'Bearer witness');
    expect(await session.accessToken(), 'mine');
  });

  test('a successful call with no data is a success, not a failure', () async {
    await session.save(SessionTokens.fromJson(tokens('a')), SessionUser.fromJson(profile()));
    server.route = (Seen r) => (200, ok(null));

    await auth.signOut();

    expect(server.seen.single.path, '/api/v1/auth/logout');
    expect(await session.tokens(), isNull);
  });

  test('no network is reported as offline, not as a refusal', () async {
    server.offline = true;
    await expectLater(WardApi(api).inpatients(), throwsA(isA<OfflineException>()));
  });
}
