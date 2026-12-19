import 'package:flutter_test/flutter_test.dart';
import 'package:selam_clinician/features/mar/administration_controller.dart';
import 'package:selam_core/selam_core.dart';

class FakeStore implements OutboxStore {
  final List<OutboxEntry> entries = <OutboxEntry>[];
  int _seq = 0;

  @override
  Future<List<OutboxEntry>> pending() async => entries;
  @override
  Future<void> put(OutboxEntry entry) async => entries.add(entry);
  @override
  Future<void> remove(String id) async => entries.removeWhere((OutboxEntry e) => e.id == id);
  @override
  Future<int> nextSequence() async => ++_seq;
}

const Patient _tigist = Patient(
  id: 'p-1',
  fullName: 'Tigist Worku',
  medicalRecordNumber: 'MRN 000147001',
  bed: 'B 07',
  allergies: <String>['Penicillin, anaphylaxis'],
);

DueDose _dose({String drugClass = 'Cephalosporin', bool controlled = false}) => DueDose(
      doseId: 'dose-1',
      patientId: 'p-1',
      patientName: 'Tigist Worku',
      bed: 'B 07',
      drugName: 'Ceftriaxone 1 g',
      drugClass: drugClass,
      productCode: 'PROD-CEF-1G',
      dose: '1 g',
      route: 'Intravenous',
      dueAt: DateTime(2026, 12, 9, 12),
      controlled: controlled,
    );

void main() {
  late FakeStore store;
  late Outbox outbox;

  setUp(() {
    store = FakeStore();
    outbox = Outbox(store: store, sender: (OutboxEntry e) async => OutboxResult.offline);
  });

  tearDown(() async => outbox.dispose());

  test('the give action does not exist until both scans have passed', () async {
    final AdministrationController c =
        AdministrationController(dose: _dose(), patient: _tigist, outbox: outbox);

    expect(c.value.canGive, isFalse);
    expect(() => c.give(), throwsStateError);

    c.scanWristband('p-1');
    expect(c.value.step, MarStep.scanMedicine);
    expect(c.value.canGive, isFalse);

    c.scanMedicine('PROD-CEF-1G');
    expect(c.value.canGive, isTrue);
  });

  test('the wrong wristband blocks before anything else happens', () {
    final AdministrationController c =
        AdministrationController(dose: _dose(), patient: _tigist, outbox: outbox);

    c.scanWristband('p-2');

    expect(c.value.step, MarStep.blocked);
    expect(c.value.blockReason, contains('another patient'));
  });

  test('an allergy in the same class blocks even when the right patient is scanned', () {
    final AdministrationController c = AdministrationController(
      dose: _dose(drugClass: 'Penicillin'),
      patient: _tigist,
      outbox: outbox,
    );

    c.scanWristband('p-1');

    expect(c.value.step, MarStep.blocked);
    expect(c.value.blockReason, contains('Penicillin'));
  });

  test('the wrong pack blocks after the right patient', () {
    final AdministrationController c =
        AdministrationController(dose: _dose(), patient: _tigist, outbox: outbox);

    c.scanWristband('p-1');
    c.scanMedicine('PROD-SOMETHING-ELSE');

    expect(c.value.step, MarStep.blocked);
    expect(c.value.blockReason, contains('not the medicine'));
  });

  test('an override needs a reason a person can read later', () {
    final AdministrationController c =
        AdministrationController(dose: _dose(), patient: _tigist, outbox: outbox);

    expect(
      () => c.overrideScan(reason: 'wet', secondNurseId: 'n-2'),
      throwsArgumentError,
    );

    c.overrideScan(reason: 'Barcode unreadable, label soaked', secondNurseId: 'n-2');
    expect(c.value.canGive, isTrue);
    expect(c.value.overrideReason, isNotNull);
  });

  test('a controlled drug cannot be given without a second nurse', () async {
    final AdministrationController c = AdministrationController(
      dose: _dose(controlled: true),
      patient: _tigist,
      outbox: outbox,
    );
    c.scanWristband('p-1');
    c.scanMedicine('PROD-CEF-1G');

    await expectLater(c.give(), throwsStateError);

    c.recordSecondCheck('n-2');
    await c.give();
    expect(c.value.step, MarStep.given);
  });

  test('the recorded time is the tap, and the write is queued rather than lost', () async {
    final DateTime tapped = DateTime(2026, 12, 9, 12, 4);
    final AdministrationController c = AdministrationController(
      dose: _dose(),
      patient: _tigist,
      outbox: outbox,
      clock: () => tapped,
    );

    c.scanWristband('p-1');
    c.scanMedicine('PROD-CEF-1G');
    await c.give();

    expect(c.value.administeredAt, tapped);
    expect(store.entries.single.createdAt, tapped);
    expect(store.entries.single.path, contains('/mar/dose-1/administer'));
  });
}
