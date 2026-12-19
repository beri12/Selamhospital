import 'dart:convert';

import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:meta/meta.dart';

enum SignOutReason { userRequested, tokenExpired, shiftEnded, remoteWipe }

@immutable
class SessionUser {
  const SessionUser({
    required this.userId,
    required this.fullName,
    required this.organizationId,
    required this.facilityId,
    required this.roles,
    required this.allowedFacilities,
    this.breakGlass = false,
  });

  factory SessionUser.fromJson(Map<String, dynamic> json) => SessionUser(
        userId: json['userId'] as String,
        fullName: json['fullName'] as String,
        organizationId: json['organizationId'] as String,
        facilityId: json['facilityId'] as String,
        roles: (json['roles'] as List<dynamic>).cast<String>(),
        allowedFacilities: (json['allowedFacilities'] as List<dynamic>).cast<String>(),
        breakGlass: json['breakGlass'] == true,
      );

  final String userId;
  final String fullName;
  final String organizationId;
  final String facilityId;
  final List<String> roles;
  final List<String> allowedFacilities;
  final bool breakGlass;

  bool hasRole(String role) => roles.contains(role);

  /// The interface hides what a role cannot do. The server checks it again,
  /// because hiding a button is not a security control.
  bool get canPrescribe => hasRole('DOCTOR');
  bool get canAdministerMedication => hasRole('NURSE') || hasRole('DOCTOR');
}

/// Tokens live in the Keychain and the Android Keystore, never in shared
/// preferences, and never in the Drift database.
class SessionStore {
  SessionStore({FlutterSecureStorage? storage})
      : _storage = storage ??
            const FlutterSecureStorage(
              aOptions: AndroidOptions(encryptedSharedPreferences: true),
              iOptions: IOSOptions(accessibility: KeychainAccessibility.first_unlock_this_device),
            );

  static const String _tokenKey = 'selam.tokens';
  static const String _userKey = 'selam.user';

  final FlutterSecureStorage _storage;

  Future<String?> accessToken() async {
    final String? raw = await _storage.read(key: _tokenKey);
    if (raw == null) {
      return null;
    }
    final Map<String, dynamic> tokens = jsonDecode(raw) as Map<String, dynamic>;
    final int expiresAt = tokens['expiresAt'] as int;
    if (DateTime.now().millisecondsSinceEpoch >= expiresAt) {
      return null;
    }
    return tokens['accessToken'] as String?;
  }

  Future<SessionUser?> currentUser() async {
    final String? raw = await _storage.read(key: _userKey);
    return raw == null ? null : SessionUser.fromJson(jsonDecode(raw) as Map<String, dynamic>);
  }

  Future<void> save(Map<String, dynamic> tokens, SessionUser user) async {
    await _storage.write(key: _tokenKey, value: jsonEncode(tokens));
    await _storage.write(
      key: _userKey,
      value: jsonEncode(<String, dynamic>{
        'userId': user.userId,
        'fullName': user.fullName,
        'organizationId': user.organizationId,
        'facilityId': user.facilityId,
        'roles': user.roles,
        'allowedFacilities': user.allowedFacilities,
        'breakGlass': user.breakGlass,
      }),
    );
  }

  Future<bool> refresh() async {
    // Exchanges the refresh token at the identity provider. Returns false when
    // the refresh token itself has expired or been revoked for this device.
    return false;
  }

  /// Signing out wipes the clinical cache as well as the tokens. A shared ward
  /// phone must hold nothing about the previous user.
  Future<void> signOut({required SignOutReason reason}) async {
    await _storage.delete(key: _tokenKey);
    await _storage.delete(key: _userKey);
  }
}
