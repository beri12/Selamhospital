import 'api_envelope.dart';

/// Thrown when a call reaches the server and the server says no.
///
/// A failure to reach the server at all is not this: that is a connectivity
/// failure, and a write that hits one is queued rather than thrown.
class ApiException implements Exception {
  ApiException(this.error, this.statusCode, this.correlationId);

  final ApiError error;
  final int statusCode;
  final String correlationId;

  bool get isForbidden => statusCode == 403;
  bool get isConflict => statusCode == 409;

  /// True when the server is telling the client that someone else changed the
  /// record first. The screen offers a reload rather than a blind retry.
  bool get isVersionConflict => error.code == 'VERSION_CONFLICT';

  @override
  String toString() => 'ApiException(${error.code}, $statusCode, $correlationId)';
}

/// The device could not reach the server. Reads fall back to the local store
/// and writes go to the outbox.
class OfflineException implements Exception {
  const OfflineException();

  @override
  String toString() => 'OfflineException';
}
