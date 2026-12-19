import 'package:meta/meta.dart';

enum ResultState { ready, reporting, contactYourDoctor }

@immutable
class ResultSummary {
  const ResultSummary({
    required this.id,
    required this.name,
    required this.reportedAt,
    required this.state,
    this.value,
    this.unit,
    this.referenceRange,
  });

  factory ResultSummary.fromJson(Map<String, dynamic> json) => ResultSummary(
        id: json['id'] as String,
        name: json['name'] as String,
        reportedAt: DateTime.parse(json['reportedAt'] as String),
        state: switch (json['state'] as String) {
          'CONTACT_YOUR_DOCTOR' => ResultState.contactYourDoctor,
          'REPORTING' => ResultState.reporting,
          _ => ResultState.ready,
        },
        value: json['value'] as String?,
        unit: json['unit'] as String?,
        referenceRange: json['referenceRange'] as String?,
      );

  final String id;
  final String name;
  final DateTime reportedAt;
  final ResultState state;

  /// Null for anything the patient should not read without a clinician. The
  /// server leaves it out rather than the client hiding it, so a client bug
  /// cannot expose it.
  final String? value;
  final String? unit;
  final String? referenceRange;
}
