import 'dart:async';

import 'package:dio/dio.dart';
import 'package:uuid/uuid.dart';

import '../auth/session.dart';
import 'api_envelope.dart';
import 'api_exception.dart';

/// The single HTTP client every application uses.
///
/// It talks to the mobile backend for frontends and to nothing else. A screen
/// that wants three things makes one call, because three round trips on a ward
/// connection is three chances to fail.
class ApiClient {
  ApiClient({
    required String baseUrl,
    required SessionStore session,
    Dio? dio,
  })  : _session = session,
        _dio = dio ?? Dio() {
    _dio.options
      ..baseUrl = baseUrl
      ..connectTimeout = const Duration(seconds: 8)
      ..receiveTimeout = const Duration(seconds: 20)
      ..sendTimeout = const Duration(seconds: 20)
      ..headers['Accept'] = 'application/json';

    _dio.interceptors.add(
      InterceptorsWrapper(
        onRequest: _onRequest,
        onError: _onError,
      ),
    );
  }

  static const Uuid _uuid = Uuid();

  final Dio _dio;
  final SessionStore _session;

  Future<void> _onRequest(RequestOptions options, RequestInterceptorHandler handler) async {
    final String correlationId = _uuid.v4();
    options.headers['X-Correlation-Id'] = correlationId;

    final String? token = await _session.accessToken();
    if (token != null) {
      options.headers['Authorization'] = 'Bearer $token';
    }

    // Every write carries a key. The caller may pass its own, created when the
    // form opened, so that a retry after a crash resolves to the same request.
    if (options.method != 'GET' && !options.headers.containsKey('Idempotency-Key')) {
      options.headers['Idempotency-Key'] = correlationId;
    }
    handler.next(options);
  }

  Future<void> _onError(DioException error, ErrorInterceptorHandler handler) async {
    final bool noConnection = error.type == DioExceptionType.connectionError ||
        error.type == DioExceptionType.connectionTimeout ||
        error.type == DioExceptionType.sendTimeout;
    if (noConnection) {
      handler.reject(
        DioException(requestOptions: error.requestOptions, error: const OfflineException()),
      );
      return;
    }

    // One refresh attempt, then the session is over. A clinician being bounced
    // to the sign in screen mid round is bad, but a stale token that silently
    // fails every write is worse.
    if (error.response?.statusCode == 401 && !error.requestOptions.extra.containsKey('retried')) {
      final bool refreshed = await _session.refresh();
      if (refreshed) {
        final RequestOptions retry = error.requestOptions..extra['retried'] = true;
        handler.resolve(await _dio.fetch<dynamic>(retry));
        return;
      }
      await _session.signOut(reason: SignOutReason.tokenExpired);
    }
    handler.next(error);
  }

  Future<T> get<T>(String path, T Function(Object? data) parse, {Map<String, dynamic>? query}) {
    return _send<T>(() => _dio.get<dynamic>(path, queryParameters: query), parse);
  }

  Future<T> post<T>(
    String path,
    Object? body,
    T Function(Object? data) parse, {
    String? idempotencyKey,
  }) {
    return _send<T>(
      () => _dio.post<dynamic>(
        path,
        data: body,
        options: idempotencyKey == null
            ? null
            : Options(headers: <String, String>{'Idempotency-Key': idempotencyKey}),
      ),
      parse,
    );
  }

  Future<T> _send<T>(Future<Response<dynamic>> Function() call, T Function(Object? data) parse) async {
    try {
      final Response<dynamic> response = await call();
      final ApiEnvelope<T> envelope = ApiEnvelope<T>.fromJson(
        response.data as Map<String, dynamic>,
        parse,
      );
      if (!envelope.success || envelope.data == null) {
        throw ApiException(
          envelope.error ?? const ApiError(code: 'UNKNOWN', message: 'The request failed.'),
          response.statusCode ?? 0,
          envelope.correlationId,
        );
      }
      return envelope.data as T;
    } on DioException catch (e) {
      if (e.error is OfflineException) {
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
      rethrow;
    }
  }
}
