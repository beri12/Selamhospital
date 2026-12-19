import 'package:meta/meta.dart';

@immutable
class Patient {
  const Patient({
    required this.id,
    required this.fullName,
    required this.medicalRecordNumber,
    this.ageYears,
    this.sex,
    this.bed,
    this.allergies = const <String>[],
    this.insurance,
  });

  factory Patient.fromJson(Map<String, dynamic> json) => Patient(
        id: json['id'] as String,
        fullName: json['fullName'] as String,
        medicalRecordNumber: json['medicalRecordNumber'] as String,
        ageYears: json['ageYears'] as int?,
        sex: json['sex'] as String?,
        bed: json['bed'] as String?,
        allergies: ((json['allergies'] as List<dynamic>?) ?? <dynamic>[]).cast<String>(),
        insurance: json['insurance'] as String?,
      );

  final String id;
  final String fullName;
  final String medicalRecordNumber;
  final int? ageYears;
  final String? sex;
  final String? bed;

  /// Carried on the patient, not the encounter, because every screen that can
  /// order or give a medicine has to be able to show it.
  final List<String> allergies;
  final String? insurance;

  bool get hasAllergies => allergies.isNotEmpty;
}
