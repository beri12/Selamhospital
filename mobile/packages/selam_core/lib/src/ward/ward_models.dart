import 'package:meta/meta.dart';

/// The clinical service's early warning bands, as `/api/v1/nursing` returns
/// them. The server scores; the app only shows what it was told.
enum WardRisk {
  low('LOW', 'Low'),
  lowMedium('LOW_MEDIUM', 'Low-medium: one parameter red'),
  medium('MEDIUM', 'Medium: urgent review'),
  high('HIGH', 'High: emergency response'),
  incomplete('INCOMPLETE', 'Incomplete set, not scored');

  const WardRisk(this.code, this.meaning);

  final String code;
  final String meaning;

  static WardRisk? parse(String? code) {
    for (final WardRisk r in values) {
      if (r.code == code) {
        return r;
      }
    }
    return null;
  }

  /// Medium or high needs someone told now, not at the next round.
  bool get escalate => this == medium || this == high;
}

DateTime? _time(Object? v) => v == null ? null : DateTime.parse(v as String);

/// One admitted patient on the nursing station, with the latest score.
@immutable
class Inpatient {
  const Inpatient({
    required this.patientId,
    required this.admissionId,
    required this.since,
    required this.activeMedicines,
    this.latestScore,
    this.latestRisk,
    this.latestObservedAt,
  });

  factory Inpatient.fromJson(Map<String, dynamic> j) => Inpatient(
        patientId: j['patientId'] as String,
        admissionId: j['admissionId'] as String,
        since: DateTime.parse(j['since'] as String),
        latestScore: j['latestScore'] as int?,
        latestRisk: WardRisk.parse(j['latestRisk'] as String?),
        latestObservedAt: _time(j['latestObservedAt']),
        activeMedicines: j['activeMedicines'] as int? ?? 0,
      );

  final String patientId;
  final String admissionId;
  final DateTime since;
  final int? latestScore;
  final WardRisk? latestRisk;
  final DateTime? latestObservedAt;
  final int activeMedicines;
}

/// What the patient service lets this user see of a patient. A restricted
/// patient comes back with the identifier only, and the screen says so.
@immutable
class PatientSummary {
  const PatientSummary({
    required this.id,
    required this.restricted,
    this.fullName,
    this.sex,
    this.ageYears,
    this.medicalRecordNumber,
  });

  factory PatientSummary.fromJson(Map<String, dynamic> j) => PatientSummary(
        id: j['id'] as String,
        restricted: j['restricted'] == true,
        fullName: j['fullName'] as String?,
        sex: j['sex'] as String?,
        ageYears: j['ageYears'] as int?,
        medicalRecordNumber: j['medicalRecordNumber'] as String?,
      );

  final String id;
  final bool restricted;
  final String? fullName;
  final String? sex;
  final int? ageYears;
  final String? medicalRecordNumber;

  String get displayName => restricted ? 'Restricted patient' : (fullName ?? 'Patient');
}

/// A set of observations as the nurse enters them. Every field is optional;
/// the server scores only when all seven early warning parameters are there.
@immutable
class ObservationInput {
  const ObservationInput({
    required this.observedAt,
    this.respiratoryRate,
    this.oxygenSaturation,
    this.onOxygen,
    this.systolicBp,
    this.diastolicBp,
    this.heartRate,
    this.consciousness,
    this.temperature,
    this.painScore,
    this.note,
  });

  final DateTime observedAt;
  final int? respiratoryRate;
  final int? oxygenSaturation;
  final bool? onOxygen;
  final int? systolicBp;
  final int? diastolicBp;
  final int? heartRate;

  /// ALERT, CONFUSION, VOICE, PAIN or UNRESPONSIVE.
  final String? consciousness;
  final double? temperature;
  final int? painScore;
  final String? note;

  Map<String, dynamic> toJson() => <String, dynamic>{
        'observedAt': observedAt.toUtc().toIso8601String(),
        'respiratoryRate': respiratoryRate,
        'oxygenSaturation': oxygenSaturation,
        'onOxygen': onOxygen,
        'systolicBp': systolicBp,
        'diastolicBp': diastolicBp,
        'heartRate': heartRate,
        'consciousness': consciousness,
        'temperature': temperature,
        'painScore': painScore,
        'note': (note == null || note!.trim().isEmpty) ? null : note!.trim(),
      };
}

@immutable
class Observation {
  const Observation({
    required this.id,
    required this.observedAt,
    required this.recordedByName,
    this.respiratoryRate,
    this.oxygenSaturation,
    this.onOxygen,
    this.systolicBp,
    this.diastolicBp,
    this.heartRate,
    this.consciousness,
    this.temperature,
    this.painScore,
    this.note,
    this.score,
    this.risk,
    this.errorReason,
  });

  factory Observation.fromJson(Map<String, dynamic> j) => Observation(
        id: j['id'] as String,
        observedAt: DateTime.parse(j['observedAt'] as String),
        recordedByName: j['recordedByName'] as String? ?? '',
        respiratoryRate: j['respiratoryRate'] as int?,
        oxygenSaturation: j['oxygenSaturation'] as int?,
        onOxygen: j['onOxygen'] as bool?,
        systolicBp: j['systolicBp'] as int?,
        diastolicBp: j['diastolicBp'] as int?,
        heartRate: j['heartRate'] as int?,
        consciousness: j['consciousness'] as String?,
        temperature: (j['temperature'] as num?)?.toDouble(),
        painScore: j['painScore'] as int?,
        note: j['note'] as String?,
        score: j['score'] as int?,
        risk: WardRisk.parse(j['risk'] as String?),
        errorReason: j['errorReason'] as String?,
      );

  final String id;
  final DateTime observedAt;
  final String recordedByName;
  final int? respiratoryRate;
  final int? oxygenSaturation;
  final bool? onOxygen;
  final int? systolicBp;
  final int? diastolicBp;
  final int? heartRate;
  final String? consciousness;
  final double? temperature;
  final int? painScore;
  final String? note;
  final int? score;
  final WardRisk? risk;

  /// Set when the entry was marked entered in error. It stays on the chart,
  /// struck through, and counts for nothing.
  final String? errorReason;

  bool get enteredInError => errorReason != null;
}

/// What a nurse records against one medication order.
@immutable
class DoseInput {
  const DoseInput({
    required this.orderId,
    required this.idempotencyKey,
    required this.given,
    required this.administeredAt,
    this.doseGiven,
    this.route,
    this.notGivenReason,
    this.note,
    this.allergyOverride,
    this.repeatReason,
  });

  final String orderId;

  /// Made when the nurse opened the form, so a retry is the same dose.
  final String idempotencyKey;
  final bool given;
  final DateTime administeredAt;
  final String? doseGiven;
  final String? route;

  /// REFUSED, NIL_BY_MOUTH, UNAVAILABLE, HELD, PATIENT_AWAY or OTHER.
  final String? notGivenReason;
  final String? note;
  final String? allergyOverride;
  final String? repeatReason;

  Map<String, dynamic> toJson() => <String, dynamic>{
        'orderId': orderId,
        'idempotencyKey': idempotencyKey,
        'outcome': given ? 'GIVEN' : 'NOT_GIVEN',
        'administeredAt': administeredAt.toUtc().toIso8601String(),
        'doseGiven': doseGiven,
        'route': route,
        'notGivenReason': given ? null : notGivenReason,
        'note': _blank(note),
        'allergyOverride': _blank(allergyOverride),
        'repeatReason': _blank(repeatReason),
      };

  static String? _blank(String? s) => (s == null || s.trim().isEmpty) ? null : s.trim();
}

enum AdministrationStatus { recorded, awaitingWitness, witnessed }

@immutable
class Administration {
  const Administration({
    required this.id,
    required this.orderId,
    required this.given,
    required this.status,
    required this.administeredAt,
    required this.recordedByName,
    required this.controlled,
    this.doseGiven,
    this.route,
    this.notGivenReason,
    this.witnessedByName,
    this.errorReason,
  });

  factory Administration.fromJson(Map<String, dynamic> j) => Administration(
        id: j['id'] as String,
        orderId: j['orderId'] as String,
        given: j['outcome'] == 'GIVEN',
        status: switch (j['status'] as String?) {
          'AWAITING_WITNESS' => AdministrationStatus.awaitingWitness,
          'WITNESSED' => AdministrationStatus.witnessed,
          _ => AdministrationStatus.recorded,
        },
        administeredAt: DateTime.parse(j['administeredAt'] as String),
        recordedByName: j['recordedByName'] as String? ?? '',
        controlled: j['controlled'] == true,
        doseGiven: j['doseGiven'] as String?,
        route: j['route'] as String?,
        notGivenReason: j['notGivenReason'] as String?,
        witnessedByName: j['witnessedByName'] as String?,
        errorReason: j['errorReason'] as String?,
      );

  final String id;
  final String orderId;
  final bool given;
  final AdministrationStatus status;
  final DateTime administeredAt;
  final String recordedByName;
  final bool controlled;
  final String? doseGiven;
  final String? route;
  final String? notGivenReason;
  final String? witnessedByName;
  final String? errorReason;

  bool get enteredInError => errorReason != null;
}

/// One line of the medication administration record: the order and what was
/// given against it.
@immutable
class MarLine {
  const MarLine({
    required this.orderId,
    required this.medicineName,
    required this.controlled,
    required this.administrations,
    this.medicineCode,
    this.dose,
    this.route,
    this.frequency,
    this.instructions,
    this.orderedByName,
    this.allergyWarning,
    this.lastGivenAt,
  });

  factory MarLine.fromJson(Map<String, dynamic> j) => MarLine(
        orderId: j['orderId'] as String,
        medicineCode: j['medicineCode'] as String?,
        medicineName: j['medicineName'] as String? ?? 'Medicine',
        dose: j['dose'] as String?,
        route: j['route'] as String?,
        frequency: j['frequency'] as String?,
        instructions: j['instructions'] as String?,
        orderedByName: j['orderedByName'] as String?,
        controlled: j['controlled'] == true,
        allergyWarning: j['allergyWarning'] as String?,
        lastGivenAt: _time(j['lastGivenAt']),
        administrations: <Administration>[
          for (final Object? a in (j['administrations'] as List<dynamic>?) ?? <dynamic>[])
            Administration.fromJson(a! as Map<String, dynamic>),
        ],
      );

  final String orderId;
  final String? medicineCode;
  final String medicineName;
  final String? dose;
  final String? route;
  final String? frequency;
  final String? instructions;
  final String? orderedByName;
  final bool controlled;

  /// The clinical service's sentence when the medicine matches a recorded
  /// allergy. Giving it then needs a written override.
  final String? allergyWarning;
  final DateTime? lastGivenAt;
  final List<Administration> administrations;

  /// The server refuses a second dose within an hour unless a reason is given;
  /// the form asks for it up front rather than after a refusal.
  bool repeatNeedsReason(DateTime givenAt) =>
      lastGivenAt != null && givenAt.difference(lastGivenAt!).abs() < const Duration(minutes: 60);
}
