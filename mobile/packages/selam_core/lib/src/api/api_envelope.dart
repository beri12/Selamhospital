import 'package:meta/meta.dart';

/// The envelope every Selam service returns.
///
/// One shape across twenty services means the client has one place that knows
/// how to unwrap a response and one place that knows what an error looks like.
@immutable
class ApiEnvelope<T> {
  const ApiEnvelope({
    required this.success,
    required this.correlationId,
    this.message,
    this.data,
    this.error,
  });

  factory ApiEnvelope.fromJson(
    Map<String, dynamic> json,
    T Function(Object? data) parse,
  ) {
    final Object? errorJson = json['error'];
    return ApiEnvelope<T>(
      success: json['success'] == true,
      correlationId: json['correlationId'] as String? ?? '',
      message: json['message'] as String?,
      data: json['data'] == null ? null : parse(json['data']),
      error: errorJson is Map<String, dynamic> ? ApiError.fromJson(errorJson) : null,
    );
  }

  final bool success;
  final String correlationId;
  final String? message;
  final T? data;
  final ApiError? error;
}

@immutable
class ApiError {
  const ApiError({required this.code, required this.message, this.fields = const <String, String>{}});

  factory ApiError.fromJson(Map<String, dynamic> json) {
    final List<dynamic> details = (json['details'] as List<dynamic>?) ?? <dynamic>[];
    return ApiError(
      code: json['code'] as String? ?? 'UNKNOWN',
      message: json['message'] as String? ?? 'The request could not be completed.',
      fields: <String, String>{
        for (final dynamic detail in details)
          if (detail is Map<String, dynamic>)
            detail['field'] as String: detail['message'] as String,
      },
    );
  }

  final String code;
  final String message;

  /// Field level validation errors, keyed by the field name the server used,
  /// so a form can show the message under the right input.
  final Map<String, String> fields;
}
