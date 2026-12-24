import 'dart:convert';
import 'dart:typed_data';

import 'package:dio/dio.dart';

/// A recorded request.
class Seen {
  Seen(this.method, this.path, this.headers, this.body);

  final String method;
  final String path;
  final Map<String, dynamic> headers;
  final Object? body;
}

typedef Route = (int, Object?) Function(Seen request);

/// Answers Dio requests from a function, the way the gateway would, so the
/// client's handling of envelopes, refusals and refreshes is tested without a
/// network.
class FakeServer implements HttpClientAdapter {
  FakeServer(this.route);

  Route route;
  final List<Seen> seen = <Seen>[];

  /// When set, every request fails as if the network were gone.
  bool offline = false;

  @override
  Future<ResponseBody> fetch(RequestOptions options, Stream<Uint8List>? requestStream, Future<void>? cancelFuture) async {
    if (offline) {
      throw DioException.connectionError(requestOptions: options, reason: 'offline');
    }
    Object? body = options.data;
    if (body is String) {
      body = jsonDecode(body);
    }
    final Seen request = Seen(options.method, options.path, Map<String, dynamic>.from(options.headers), body);
    seen.add(request);
    final (int status, Object? reply) = route(request);
    return ResponseBody.fromString(
      jsonEncode(reply),
      status,
      headers: <String, List<String>>{
        Headers.contentTypeHeader: <String>[Headers.jsonContentType],
      },
    );
  }

  @override
  void close({bool force = false}) {}
}

Map<String, dynamic> ok(Object? data) => <String, dynamic>{'success': true, 'data': data, 'correlationId': 'c'};

Map<String, dynamic> refused(String code, String message) => <String, dynamic>{
      'success': false,
      'error': <String, dynamic>{'code': code, 'message': message, 'details': <dynamic>[]},
      'correlationId': 'c',
    };

Map<String, dynamic> profile({List<String> permissions = const <String>['medication.administer']}) => <String, dynamic>{
      'userId': 'u1',
      'username': 'nurse.almaz',
      'fullName': 'Almaz Bekele',
      'organizationId': 'o1',
      'facilityId': 'f1',
      'allowedFacilities': <String>['f1'],
      'roles': <String>['NURSE'],
      'permissions': permissions,
      'mfaEnrolled': true,
      'sessionId': 's1',
      'mfaEnrolmentOnly': false,
      'mfaEnrolBy': null,
    };

Map<String, dynamic> tokens(String access, {String refresh = 'r1', DateTime? expires}) => <String, dynamic>{
      'accessToken': access,
      'tokenType': 'Bearer',
      'expiresIn': 900,
      'accessTokenExpiresAt': (expires ?? DateTime.now().add(const Duration(minutes: 15))).toUtc().toIso8601String(),
      'refreshToken': refresh,
      'refreshTokenExpiresAt': DateTime.now().add(const Duration(hours: 8)).toUtc().toIso8601String(),
      'user': profile(),
    };
