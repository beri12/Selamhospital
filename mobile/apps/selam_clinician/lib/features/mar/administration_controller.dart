import 'package:flutter/foundation.dart';
import 'package:selam_core/selam_core.dart';

/// The five rights of medication administration, as a state machine.
///
/// This is the one place in the mobile codebase where the design deliberately
/// slows the user down. The give action does not exist until the wristband and
/// the medicine pack have both been scanned and the allergy check has passed.
enum MarStep { scanPatient, scanMedicine, readyToGive, given, blocked }

@immutable
class MarState {
  const MarState({
    required this.step,
    required this.dose,
    this.scannedPatientId,
    this.scannedProductCode,
    this.blockReason,
    this.overrideReason,
    this.secondCheckBy,
    this.administeredAt,
  });

  final MarStep step;
  final DueDose dose;
  final String? scannedPatientId;
  final String? scannedProductCode;
  final String? blockReason;
  final String? overrideReason;
  final String? secondCheckBy;
  final DateTime? administeredAt;

  bool get rightPatient => scannedPatientId == dose.patientId;
  bool get rightMedicine => scannedProductCode == dose.productCode;
  bool get canGive => step == MarStep.readyToGive;

  MarState copyWith({
    MarStep? step,
    String? scannedPatientId,
    String? scannedProductCode,
    String? blockReason,
    String? overrideReason,
    String? secondCheckBy,
    DateTime? administeredAt,
  }) =>
      MarState(
        step: step ?? this.step,
        dose: dose,
        scannedPatientId: scannedPatientId ?? this.scannedPatientId,
        scannedProductCode: scannedProductCode ?? this.scannedProductCode,
        blockReason: blockReason,
        overrideReason: overrideReason ?? this.overrideReason,
        secondCheckBy: secondCheckBy ?? this.secondCheckBy,
        administeredAt: administeredAt ?? this.administeredAt,
      );
}

@immutable
class DueDose {
  const DueDose({
    required this.doseId,
    required this.patientId,
    required this.patientName,
    required this.bed,
    required this.drugName,
    required this.drugClass,
    required this.productCode,
    required this.dose,
    required this.route,
    required this.dueAt,
    this.controlled = false,
  });

  final String doseId;
  final String patientId;
  final String patientName;
  final String bed;
  final String drugName;
  final String drugClass;
  final String productCode;
  final String dose;
  final String route;
  final DateTime dueAt;

  /// A controlled drug needs a second nurse to countersign on the same device.
  final bool controlled;
}

/// Drives one dose from scan to recorded.
///
/// It takes the patient rather than fetching one, so it can be tested without
/// a network, a database or a widget tree.
class AdministrationController extends ValueNotifier<MarState> {
  AdministrationController({
    required DueDose dose,
    required Patient patient,
    required Outbox outbox,
    DateTime Function()? clock,
  })  : _patient = patient,
        _outbox = outbox,
        _clock = clock ?? DateTime.now,

        // Created when the screen opened, not when the give button is tapped,
        // so a crash between the two cannot produce a second dose.
        _idempotencyKey = Outbox.newIdempotencyKey(),
        super(MarState(step: MarStep.scanPatient, dose: dose));

  final Patient _patient;
  final Outbox _outbox;
  final DateTime Function() _clock;
  final String _idempotencyKey;

  void scanWristband(String scannedPatientId) {
    if (scannedPatientId != value.dose.patientId) {
      value = value.copyWith(
        step: MarStep.blocked,
        blockReason: 'This wristband belongs to another patient. '
            'Check the bed and scan again.',
      );
      return;
    }

    final String? allergy = _allergyConflict();
    if (allergy != null) {
      value = value.copyWith(
        step: MarStep.blocked,
        scannedPatientId: scannedPatientId,
        blockReason: '${value.dose.drugName} belongs to the ${value.dose.drugClass} class '
            'and this patient has a recorded allergy to $allergy.',
      );
      return;
    }

    value = value.copyWith(step: MarStep.scanMedicine, scannedPatientId: scannedPatientId);
  }

  void scanMedicine(String productCode) {
    if (value.step != MarStep.scanMedicine) {
      return;
    }
    if (productCode != value.dose.productCode) {
      value = value.copyWith(
        step: MarStep.blocked,
        blockReason: 'That pack is not the medicine on this order. '
            'Expected ${value.dose.drugName}.',
      );
      return;
    }
    value = value.copyWith(step: MarStep.readyToGive, scannedProductCode: productCode);
  }

  /// An override is possible, because a barcode can be unreadable on a wet
  /// label, but it needs a written reason and it is recorded on the dose.
  void overrideScan({required String reason, required String secondNurseId}) {
    if (reason.trim().length < 10) {
      throw ArgumentError('An override needs a reason a person can read later.');
    }
    value = value.copyWith(
      step: MarStep.readyToGive,
      overrideReason: reason,
      secondCheckBy: secondNurseId,
    );
  }

  void recordSecondCheck(String nurseId) {
    value = value.copyWith(secondCheckBy: nurseId);
  }

  /// Queues the administration. The time recorded is the moment of the tap,
  /// never the moment it reaches the server.
  Future<void> give() async {
    if (!value.canGive) {
      throw StateError('Both scans must pass before a dose can be given.');
    }
    if (value.dose.controlled && value.secondCheckBy == null) {
      throw StateError('A controlled drug needs a second nurse to countersign.');
    }

    final DateTime at = _clock();
    await _outbox.enqueue(
      method: 'POST',
      path: '/mobile/v1/mar/${value.dose.doseId}/administer',
      idempotencyKey: _idempotencyKey,
      occurredAt: at,
      body: <String, dynamic>{
        'doseId': value.dose.doseId,
        'patientId': value.dose.patientId,
        'scannedPatient': value.scannedPatientId != null,
        'scannedMedicine': value.scannedProductCode != null,
        'overrideReason': value.overrideReason,
        'secondCheckBy': value.secondCheckBy,
      },
    );
    value = value.copyWith(step: MarStep.given, administeredAt: at);
  }

  String? _allergyConflict() {
    for (final String allergy in _patient.allergies) {
      if (allergy.toLowerCase().contains(value.dose.drugClass.toLowerCase())) {
        return allergy;
      }
    }
    return null;
  }
}
