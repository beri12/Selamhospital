import 'dart:async';

import 'package:dio/dio.dart';

import '../api/api_client.dart';
import '../api/api_exception.dart';
import 'session.dart';

/// Signing in, refreshing and signing out, against the identity service's
/// `/api/v1/auth` endpoints through the gateway.
///
/// It uses its own HTTP client, without the session interceptor, because these
/// calls are how a session starts and ends: a refresh must not trigger another
/// refresh.
class AuthApi {
  AuthApi({required String baseUrl, required SessionStore session, Dio? dio, this.deviceId})
      : _session = session,
        _dio = dio ?? Dio() {
    _dio.options
      ..baseUrl = baseUrl
      ..connectTimeout = const Duration(seconds: 8)
      ..receiveTimeout = const Duration(seconds: 20)
      ..headers['Accept'] = 'application/json';
  }

  final Dio _dio;
  final SessionStore _session;

  /// Sent at sign-in so the identity service can list this device among the
  /// user's sessions.
  final String? deviceId;

  Future<void>? _refreshing;

  /// Signs in and keeps the session on the device.
  ///
  /// Refusals arrive as [ApiException] with the identity service's code:
  /// `MFA_REQUIRED` asks for the six digit code, `PASSWORD_CHANGE_REQUIRED`
  /// for a new password, and `INVALID_CREDENTIALS` and `ACCOUNT_LOCKED` are
  /// shown as the service words them.
  Future<SessionUser> signIn({
    required String organizationCode,
    required String username,
    required String password,
    String? code,
  }) async {
    final Map<String, dynamic> data = await _login(organizationCode, username, password, code);
    final SessionUser user = SessionUser.fromJson(data['user'] as Map<String, dynamic>);
    await _session.save(SessionTokens.fromJson(data), user);
    await _session.rememberOrganization(organizationCode);
    return user;
  }

  /// Signs a second person in for one action, such as witnessing a controlled
  /// drug, without touching the session on the device. The caller ends that
  /// session with [endBorrowed] as soon as the action is done.
  Future<BorrowedSession> borrow({
    required String organizationCode,
    required String username,
    required String password,
    String? code,
  }) async {
    final Map<String, dynamic> data = await _login(organizationCode, username, password, code);
    return BorrowedSession(
      SessionTokens.fromJson(data).accessToken,
      SessionUser.fromJson(data['user'] as Map<String, dynamic>),
    );
  }

  Future<void> endBorrowed(BorrowedSession borrowed) async {
    try {
      await _call('/api/v1/auth/logout', <String, dynamic>{}, token: borrowed.accessToken);
    } on Object {
      // The borrowed access token expires on its own within minutes and was
      // never stored. A failed sign-out is not worth stopping the ward for.
    }
  }

  /// Sets the password when sign-in was refused with
  /// `PASSWORD_CHANGE_REQUIRED`. The person then signs in with the new one.
  Future<void> changeExpiredPassword({
    required String organizationCode,
    required String username,
    required String currentPassword,
    required String newPassword,
  }) async {
    await _call('/api/v1/auth/password/expired', <String, dynamic>{
      'organizationCode': organizationCode,
      'username': username,
      'currentPassword': currentPassword,
      'newPassword': newPassword,
    });
  }

  /// Exchanges the refresh token for a new pair. Each refresh token works once
  /// on the server, so two calls at the same moment share one exchange.
  /// Returns false when the session can no longer be continued.
  Future<bool> refresh() async {
    final Future<void>? running = _refreshing;
    if (running != null) {
      await running;
      return await _session.accessToken() != null;
    }
    final Completer<void> done = Completer<void>();
    _refreshing = done.future;
    try {
      final String? refreshToken = await _session.refreshToken();
      final SessionUser? user = await _session.currentUser();
      if (refreshToken == null || user == null) {
        return false;
      }
      final Map<String, dynamic> data =
          await _call('/api/v1/auth/refresh', <String, dynamic>{'refreshToken': refreshToken});
      final Object? profile = data['user'];
      await _session.save(
        SessionTokens.fromJson(data),
        profile is Map<String, dynamic> ? SessionUser.fromJson(profile) : user,
      );
      return true;
    } on ApiException {
      return false;
    } on OfflineException {
      return false;
    } finally {
      _refreshing = null;
      done.complete();
    }
  }

  /// Ends the session on the server, then forgets it here whatever the server
  /// said, so the next person on a shared phone starts clean.
  Future<void> signOut({SignOutReason reason = SignOutReason.userRequested}) async {
    final String? token = await _session.accessToken();
    if (token != null) {
      try {
        await _call('/api/v1/auth/logout', <String, dynamic>{}, token: token);
      } on Object {
        // The local session goes regardless.
      }
    }
    await _session.signOut(reason: reason);
  }

  Future<Map<String, dynamic>> _login(String organizationCode, String username, String password, String? code) {
    return _call('/api/v1/auth/login', <String, dynamic>{
      'organizationCode': organizationCode.trim(),
      'username': username.trim(),
      'password': password,
      if (code != null && code.isNotEmpty) 'totpCode': code,
      if (deviceId != null) 'deviceId': deviceId,
    });
  }

  Future<Map<String, dynamic>> _call(String path, Map<String, dynamic> body, {String? token}) async {
    final Object? data = await ApiClient.unwrap<Object?>(
      () => _dio.post<dynamic>(
        path,
        data: body,
        options: token == null ? null : Options(headers: <String, String>{'Authorization': 'Bearer $token'}),
      ),
      (Object? d) => d,
    );
    return data is Map<String, dynamic> ? data : <String, dynamic>{};
  }
}

/// A second person's session, held in memory for one action and never stored.
class BorrowedSession {
  const BorrowedSession(this.accessToken, this.user);

  final String accessToken;
  final SessionUser user;
}
