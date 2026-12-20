import 'dart:convert';

import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:meta/meta.dart';

enum SignOutReason { userRequested, tokenExpired, shiftEnded, remoteWipe }

/// The signed-in person, as the identity service describes them in its
/// `UserProfile`. Permissions come from the server; the app only reads them to
/// decide what to show, and every service checks them again.
@immutable
class SessionUser {
  const SessionUser({
    required this.userId,
    required this.fullName,
    required this.organizationId,
    required this.facilityId,
    required this.roles,
    required this.allowedFacilities,
    this.username = '',
    this.permissions = const <String>[],
    this.mfaEnrolled = false,
    this.mfaEnrolmentOnly = false,
    this.mfaEnrolBy,
    this.breakGlass = false,
  });

  /// Reads the identity service's `UserProfile`, and what [toJson] stored.
  factory SessionUser.fromJson(Map<String, dynamic> json) => SessionUser(
        userId: json['userId'] as String,
        username: json['username'] as String? ?? '',
        fullName: json['fullName'] as String,
        organizationId: json['organizationId'] as String,
        facilityId: json['facilityId'] as String,
        roles: ((json['roles'] as List<dynamic>?) ?? <dynamic>[]).cast<String>(),
        permissions: ((json['permissions'] as List<dynamic>?) ?? <dynamic>[]).cast<String>(),
        allowedFacilities: ((json['allowedFacilities'] as List<dynamic>?) ?? <dynamic>[]).cast<String>(),
        mfaEnrolled: json['mfaEnrolled'] == true,
        mfaEnrolmentOnly: json['mfaEnrolmentOnly'] == true,
        mfaEnrolBy: json['mfaEnrolBy'] == null ? null : DateTime.parse(json['mfaEnrolBy'] as String),
        breakGlass: json['breakGlass'] == true,
      );

  final String userId;
  final String username;
  final String fullName;
  final String organizationId;
  final String facilityId;
  final List<String> roles;
  final List<String> permissions;
  final List<String> allowedFacilities;
  final bool mfaEnrolled;

  /// The account may only set up an authenticator until it has one. Nothing
  /// else will be allowed by the services, so the app says so and stops.
  final bool mfaEnrolmentOnly;

  /// The end of the grace period in which this account may still sign in
  /// without a code.
  final DateTime? mfaEnrolBy;
  final bool breakGlass;

  bool hasRole(String role) => roles.contains(role);

  /// The interface hides what a permission does not allow. The server checks
  /// it again, because hiding a button is not a security control.
  bool hasPermission(String permission) => permissions.contains(permission);

  bool get canAdministerMedication => hasPermission('medication.administer');
  bool get canRecordObservations => hasPermission('observation.record');
  bool get canPrescribe => hasRole('DOCTOR');

  Map<String, dynamic> toJson() => <String, dynamic>{
        'userId': userId,
        'username': username,
        'fullName': fullName,
        'organizationId': organizationId,
        'facilityId': facilityId,
        'roles': roles,
        'permissions': permissions,
        'allowedFacilities': allowedFacilities,
        'mfaEnrolled': mfaEnrolled,
        'mfaEnrolmentOnly': mfaEnrolmentOnly,
        'mfaEnrolBy': mfaEnrolBy?.toUtc().toIso8601String(),
        'breakGlass': breakGlass,
      };
}

/// The tokens the identity service issued for this device.
@immutable
class SessionTokens {
  const SessionTokens({
    required this.accessToken,
    required this.accessTokenExpiresAt,
    required this.refreshToken,
    required this.refreshTokenExpiresAt,
  });

  /// Reads the identity service's `TokenResponse`.
  factory SessionTokens.fromJson(Map<String, dynamic> json) => SessionTokens(
        accessToken: json['accessToken'] as String,
        accessTokenExpiresAt: DateTime.parse(json['accessTokenExpiresAt'] as String),
        refreshToken: json['refreshToken'] as String,
        refreshTokenExpiresAt: DateTime.parse(json['refreshTokenExpiresAt'] as String),
      );

  final String accessToken;
  final DateTime accessTokenExpiresAt;
  final String refreshToken;
  final DateTime refreshTokenExpiresAt;

  Map<String, dynamic> toJson() => <String, dynamic>{
        'accessToken': accessToken,
        'accessTokenExpiresAt': accessTokenExpiresAt.toUtc().toIso8601String(),
        'refreshToken': refreshToken,
        'refreshTokenExpiresAt': refreshTokenExpiresAt.toUtc().toIso8601String(),
      };
}

/// Tokens live in the Keychain and the Android Keystore, never in shared
/// preferences, and never in a database.
class SessionStore {
  SessionStore({FlutterSecureStorage? storage, DateTime Function()? clock})
      : _storage = storage ??
            const FlutterSecureStorage(
              aOptions: AndroidOptions(encryptedSharedPreferences: true),
              iOptions: IOSOptions(accessibility: KeychainAccessibility.first_unlock_this_device),
            ),
        _clock = clock ?? DateTime.now;

  static const String _tokenKey = 'selam.tokens';
  static const String _userKey = 'selam.user';
  static const String _organizationKey = 'selam.organization';

  /// An access token this close to expiry is refreshed before it is used,
  /// rather than sent to fail.
  static const Duration _skew = Duration(seconds: 30);

  final FlutterSecureStorage _storage;
  final DateTime Function() _clock;

  Future<SessionTokens?> tokens() async {
    final String? raw = await _storage.read(key: _tokenKey);
    return raw == null ? null : SessionTokens.fromJson(jsonDecode(raw) as Map<String, dynamic>);
  }

  /// The access token, or null when there is none or it has expired.
  Future<String?> accessToken() async {
    final SessionTokens? t = await tokens();
    if (t == null || !_clock().isBefore(t.accessTokenExpiresAt.subtract(_skew))) {
      return null;
    }
    return t.accessToken;
  }

  /// The refresh token while it is still valid.
  Future<String?> refreshToken() async {
    final SessionTokens? t = await tokens();
    if (t == null || !_clock().isBefore(t.refreshTokenExpiresAt)) {
      return null;
    }
    return t.refreshToken;
  }

  Future<SessionUser?> currentUser() async {
    final String? raw = await _storage.read(key: _userKey);
    return raw == null ? null : SessionUser.fromJson(jsonDecode(raw) as Map<String, dynamic>);
  }

  Future<void> save(SessionTokens tokens, SessionUser user) async {
    await _storage.write(key: _tokenKey, value: jsonEncode(tokens.toJson()));
    await _storage.write(key: _userKey, value: jsonEncode(user.toJson()));
  }

  /// The organisation code typed at the last sign-in. It is not a secret and
  /// outlives sign-out, so the next person on the ward phone need not type it.
  Future<String?> organizationCode() => _storage.read(key: _organizationKey);

  Future<void> rememberOrganization(String code) => _storage.write(key: _organizationKey, value: code.trim());

  /// Signing out removes the tokens and the user. A shared ward phone must
  /// hold nothing that lets the next person act as the previous one.
  Future<void> signOut({required SignOutReason reason}) async {
    await _storage.delete(key: _tokenKey);
    await _storage.delete(key: _userKey);
  }
}
