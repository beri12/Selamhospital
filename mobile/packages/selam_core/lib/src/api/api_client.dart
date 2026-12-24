import 'dart:async';

import 'package:dio/dio.dart';
import 'package:uuid/uuid.dart';

import '../auth/session.dart';
import 'api_envelope.dart';
import 'api_exception.dart';

/// The single HTTP client every application uses for the domain services,
/// through the gateway.
class ApiClient {
  ApiClient({
    required String baseUrl,
    required SessionStore session,
    Future<bool> Function()? refresh,
    void Function()? onSessionEnded,
    Dio? dio,
  })  : _session = session,
        _refresh = refresh,
        _onSessionEnded = onSessionEnded,
        _dio = dio ?? Dio() {
    _dio.options
      ..baseUrl = baseUrl
      ..connectTimeout = const Duration(seconds: 8)
      ..receiveTimeout = const Duration(seconds: 20)
      ..sendTimeout = const Duration(seconds: 20)
      ..headers['Accept'] = 'application/json';

    _dio.interceptors.add(InterceptorsWrapper(onRequest: _onRequest, onError: _onError));
  }

  static const Uuid _uuid = Uuid();

  final Dio _dio;
  final SessionStore _session;
  final Future<bool> Function()? _refresh;
  final void Function()? _onSessionEnded;

  Future<void> _onRequest(RequestOptions options, RequestInterceptorHandler handler) async {
    options.headers['X-Correlation-Id'] = _uuid.v4();

    // A call made on someone else's behalf (a witness) carries its own token.
    if (!options.headers.containsKey('Authorization')) {
      String? token = await _session.accessToken();
      if (token == null && _refresh != null && await _refresh()) {
        token = await _session.accessToken();
      }
      if (token != null) {
        options.headers['Authorization'] = 'Bearer $token';
      }
    }
    handler.next(options);
  }

  Future<void> _onError(DioException error, ErrorInterceptorHandler handler) async {
    // One refresh attempt, then the session is over. Being sent to the sign-in
    // screen mid round is bad, but a stale token that fails every write is worse.
    final bool own = error.requestOptions.extra['borrowed'] != true;
    if (own && error.response?.statusCode == 401 && !error.requestOptions.extra.containsKey('retried')) {
      if (_refresh != null && await _refresh()) {
        final RequestOptions retry = error.requestOptions
          ..extra['retried'] = true
          ..headers.remove('Authorization');
        try {
          handler.resolve(await _dio.fetch<dynamic>(retry));
        } on DioException catch (e) {
          handler.next(e);
        }
        return;
      }
      await _session.signOut(reason: SignOutReason.tokenExpired);
      _onSessionEnded?.call();
    }
    handler.next(error);
  }

  Future<T> get<T>(String path, T Function(Object? data) parse, {Map<String, dynamic>? query}) {
    return unwrap<T>(() => _dio.get<dynamic>(path, queryParameters: query), parse);
  }

  /// A write. [asToken] sends it as another signed-in person, for an action
  /// that person must take themselves.
  Future<T> post<T>(String path, Object? body, T Function(Object? data) parse, {String? asToken}) {
    return unwrap<T>(
      () => _dio.post<dynamic>(
        path,
        data: body,
        options: asToken == null
            ? null
            : Options(
                headers: <String, String>{'Authorization': 'Bearer $asToken'},
                extra: <String, dynamic>{'borrowed': true},
              ),
      ),
      parse,
    );
  }

  /// Unwraps the services' response envelope. A refusal becomes an
  /// [ApiException] carrying the service's code and sentence; no connection at
  /// all becomes an [OfflineException].
  static Future<T> unwrap<T>(Future<Response<dynamic>> Function() call, T Function(Object? data) parse) async {
    try {
      final Response<dynamic> response = await call();
      final Object? body = response.data;
      if (body is! Map<String, dynamic>) {
        throw ApiException(
          const ApiError(code: 'UNEXPECTED_RESPONSE', message: 'The service answered in a form this app does not read.'),
          response.statusCode ?? 0,
          '',
        );
      }
      final ApiEnvelope<T> envelope = ApiEnvelope<T>.fromJson(body, parse);
      if (!envelope.success) {
        throw ApiException(
          envelope.error ?? const ApiError(code: 'UNKNOWN', message: 'The request failed.'),
          response.statusCode ?? 0,
          envelope.correlationId,
        );
      }
      // A successful call with no data (a sign-out, a password change) is
      // still a success; `parse` decides what null means for the caller.
      return envelope.data ?? parse(null);
    } on DioException catch (e) {
      if (_unreachable(e)) {
        throw const OfflineException();
      }
      final Object? data = e.response?.data;
      if (data is Map<String, dynamic>) {
        final ApiEnvelope<void> envelope = ApiEnvelope<void>.fromJson(data, (_) {});
        throw ApiException(
          envelope.error ?? const ApiError(code: 'UNKNOWN', message: 'The request failed.'),
          e.response?.statusCode ?? 0,
          envelope.correlationId,
        );
      }
      if ((e.response?.statusCode ?? 0) >= 500) {
        throw const OfflineException();
      }
      throw ApiException(
        const ApiError(code: 'UNKNOWN', message: 'The request failed.'),
        e.response?.statusCode ?? 0,
        '',
      );
    }
  }

  static bool _unreachable(DioException e) =>
      e.type == DioExceptionType.connectionError ||
      e.type == DioExceptionType.connectionTimeout ||
      e.type == DioExceptionType.sendTimeout ||
      e.type == DioExceptionType.receiveTimeout ||
      e.error is OfflineException;
}
