// The nurse app's services against the real stack, through the gateway.
//
// Skipped unless SELAM_GATEWAY names a running gateway whose test
// organisation was built by the browser tests' global set-up
// (frontend/e2e/support/global-setup.ts). See docs/mobile.md.
import 'dart:convert';
import 'dart:io';
import 'dart:math';

import 'package:dio/dio.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:selam_core/selam_core.dart';
import 'package:selam_nurse/services.dart';

final String? gateway = Platform.environment['SELAM_GATEWAY'];
final String worldFile = Platform.environment['SELAM_WORLD'] ?? '../../../frontend/e2e/.stack/world.json';
const String org = 'SELAM';
const String pass = 'workstation pass phrase 2027';

/// A suffix no earlier run used, letters only, as names allow.
String tag() {
  final Random r = Random();
  return String.fromCharCodes(List<int>.generate(6, (_) => 97 + r.nextInt(26)));
}

/// Set-up calls made the way an administrator's screens make them.
class Setup {
  Setup(String baseUrl)
      : dio = Dio(BaseOptions(baseUrl: baseUrl, validateStatus: (_) => true, contentType: 'application/json'));

  final Dio dio;
  final Map<String, String> _tokens = <String, String>{};

  Future<Response<dynamic>> call(String method, String path, {String? as, Object? body}) async {
    final String? bearer = as == null ? null : await token(as);
    return dio.request<dynamic>(
      path,
      data: body,
      options:
          Options(method: method, headers: <String, String>{if (bearer != null) 'Authorization': 'Bearer $bearer'}),
    );
  }

  Future<String> token(String username) async {
    final String? known = _tokens[username];
    if (known != null) {
      return known;
    }
    final Response<dynamic> r = await dio.post<dynamic>(
      '/api/v1/auth/login',
      data: <String, dynamic>{'organizationCode': org, 'username': username, 'password': pass},
    );
    if (r.statusCode != 200) {
      throw StateError('sign-in for $username answered ${r.statusCode}: ${jsonEncode(r.data)}');
    }
    return _tokens[username] =
        ((r.data as Map<String, dynamic>)['data'] as Map<String, dynamic>)['accessToken'] as String;
  }

  Future<Map<String, dynamic>> ok(String method, String path, {String? as, Object? body}) async {
    final Response<dynamic> r = await call(method, path, as: as, body: body);
    if (r.statusCode! >= 300) {
      throw StateError('$method $path answered ${r.statusCode}: ${jsonEncode(r.data)}');
    }
    return ((r.data as Map<String, dynamic>)['data'] as Map<String, dynamic>?) ?? <String, dynamic>{};
  }

  /// Services learn of one another's records from Kafka a moment later.
  Future<Map<String, dynamic>> eventually(String what, String method, String path, {String? as, Object? body}) async {
    Object? last;
    for (int i = 0; i < 90; i++) {
      final Response<dynamic> r = await call(method, path, as: as, body: body);
      if (r.statusCode! < 300) {
        return (r.data as Map<String, dynamic>)['data'] as Map<String, dynamic>;
      }
      last = r.data;
      await Future<void>.delayed(const Duration(milliseconds: 500));
    }
    throw StateError('timed out waiting for $what: ${jsonEncode(last)}');
  }
}

void main() {
  setUpAll(() {
    // flutter test answers every real HTTP request with 400 unless told not to.
    HttpOverrides.global = null;
    FlutterSecureStorage.setMockInitialValues(<String, String>{});
  });

  test(
    'a nurse signs in, scores a patient and gives medicines against the record, through the gateway',
    () async {
      final Map<String, dynamic> world = jsonDecode(File(worldFile).readAsStringSync()) as Map<String, dynamic>;
      final Setup s = Setup(gateway!);
      final String t = tag();

      // An admitted patient with an antibiotic and a controlled painkiller ordered.
      final Map<String, dynamic> patient = await s.ok(
        'POST',
        '/api/v1/patients',
        as: 'abeba.reception',
        body: <String, dynamic>{
          'firstName': 'Tsehay',
          'middleName': 'Alemu',
          'lastName': 'Bekele$t',
          'dateOfBirth': '1948-05-02',
          'dateOfBirthEstimated': false,
          'sex': 'FEMALE',
          'phone': '09${Random().nextInt(89999999) + 10000000}',
          'primaryFacilityId': world['bole'],
          'consentToShareAcrossBranches': false,
          'consentToSms': false,
        },
      );
      final String patientId = patient['id'] as String;
      final String fullName = 'Tsehay Alemu Bekele$t';
      final Map<String, dynamic> ward = await s.eventually(
        'the admission service knows the facility',
        'POST',
        '/api/v1/wards',
        as: 'hana.admin',
        body: <String, dynamic>{'name': 'Ward $t', 'wardType': 'MEDICAL'},
      );
      final Map<String, dynamic> withBed = await s
          .ok('POST', '/api/v1/wards/${ward['id']}/beds', as: 'hana.admin', body: <String, dynamic>{'label': 'M1'});
      final Map<String, dynamic> request = await s.ok(
        'POST',
        '/api/v1/admissions/requests',
        as: 'dawit.doctor',
        body: <String, dynamic>{
          'patientId': patientId,
          'wardType': 'MEDICAL',
          'urgency': 'URGENT',
          'reason': 'Hip fracture awaiting surgery, pain control',
        },
      );
      await s.ok(
        'POST',
        '/api/v1/admissions',
        as: 'selam.nurse',
        body: <String, dynamic>{
          'requestId': request['id'],
          'bedId': ((withBed['beds'] as List<dynamic>).first as Map<String, dynamic>)['id'],
          'admissionType': 'EMERGENCY',
        },
      );
      // A controlled medicine. The formulary holds one per name, strength and
      // form, so a later run reuses the one an earlier run added.
      final Response<dynamic> formulary = await s.call('GET', '/api/v1/pharmacy/medicines', as: 'hirut.pharm');
      final Map<String, dynamic>? known = ((formulary.data as Map<String, dynamic>)['data'] as List<dynamic>)
          .cast<Map<String, dynamic>>()
          .where((Map<String, dynamic> m) => m['genericName'] == 'Morphine' && m['controlled'] == true)
          .firstOrNull;
      final String morphine = known?['code'] as String? ?? 'MORPH${t.toUpperCase()}';
      if (known == null) {
        await s.ok(
          'POST',
          '/api/v1/pharmacy/medicines',
          as: 'hirut.pharm',
          body: <String, dynamic>{
            'code': morphine,
            'genericName': 'Morphine',
            'strength': '10 mg',
            'dosageForm': 'INJECTION',
            'unitOfIssue': 'AMPOULE',
            'drugClass': 'OPIOID',
            'controlled': true,
            'active': true,
          },
        );
      }
      final Map<String, dynamic> encounter = await s.eventually(
        'the clinical service sees the admission',
        'POST',
        '/api/v1/encounters',
        as: 'dawit.doctor',
        body: <String, dynamic>{'patientId': patientId, 'encounterType': 'INPATIENT'},
      );
      await s.ok(
        'POST',
        '/api/v1/encounters/${encounter['id']}/orders',
        as: 'dawit.doctor',
        body: <String, dynamic>{
          'orderType': 'MEDICATION',
          'itemCode': 'AMOX500',
          'itemName': 'Amoxicillin 500 mg capsule',
          'priority': 'URGENT',
          'dose': '500 mg',
          'route': 'ORAL',
          'frequency': 'Three times a day',
          'durationDays': 5,
          'quantity': 15,
        },
      );
      await s.eventually(
        'the clinical service knows the new medicine',
        'POST',
        '/api/v1/encounters/${encounter['id']}/orders',
        as: 'dawit.doctor',
        body: <String, dynamic>{
          'orderType': 'MEDICATION',
          'itemCode': morphine,
          'itemName': 'Morphine 10 mg injection',
          'priority': 'URGENT',
          'dose': '10 mg',
          'route': 'IV',
          'frequency': 'Every four hours when needed',
          'durationDays': 2,
          'quantity': 6,
        },
      );

      // A second nurse, to witness.
      final String witnessName = 'meron.$t';
      final Map<String, dynamic> made = await s.ok(
        'POST',
        '/api/v1/users',
        as: 'hana.admin',
        body: <String, dynamic>{
          'username': witnessName,
          'fullName': 'Meron Assefa',
          'roles': <String>['NURSE'],
          'facilityIds': <Object?>[world['bole']],
          'primaryFacilityId': world['bole'],
        },
      );
      await s.ok(
        'POST',
        '/api/v1/auth/password/expired',
        body: <String, dynamic>{
          'organizationCode': org,
          'username': witnessName,
          'currentPassword': made['temporaryPassword'],
          'newPassword': pass,
        },
      );

      // From here on, only what the app itself does.
      final NurseServices app = NurseServices.connect(gateway!);
      await app.start();
      final SessionUser me = await app.auth.signIn(organizationCode: org, username: 'selam.nurse', password: pass);
      expect(me.fullName, 'Selamawit Kebede');
      expect(me.canAdministerMedication, isTrue);
      expect(me.canRecordObservations, isTrue);

      final Inpatient row = (await app.ward.inpatients()).firstWhere((Inpatient p) => p.patientId == patientId);
      expect(row.latestRisk, isNull, reason: 'no observations yet this stay');
      expect((await app.ward.summaries(<String>[patientId]))[patientId]!.displayName, fullName);

      // RR 25 → 3, SpO₂ 92 → 2, oxygen → 2, SBP 98 → 2, pulse 118 → 2, alert → 0, 38.6 → 1: 12.
      final Observation scored = await app.ward.recordObservation(
        patientId,
        ObservationInput(
          observedAt: DateTime.now(),
          respiratoryRate: 25,
          oxygenSaturation: 92,
          onOxygen: true,
          systolicBp: 98,
          diastolicBp: 60,
          heartRate: 118,
          consciousness: 'ALERT',
          temperature: 38.6,
        ),
      );
      expect(scored.score, 12);
      expect(scored.risk, WardRisk.high);
      expect((await app.ward.observations(patientId)).first.id, scored.id);

      final List<MarLine> mar = await app.ward.medications(patientId);
      final MarLine amox = mar.firstWhere((MarLine l) => l.medicineCode == 'AMOX500');
      final MarLine morph = mar.firstWhere((MarLine l) => l.medicineCode == morphine);
      expect(amox.controlled, isFalse);
      expect(morph.controlled, isTrue);

      // A dose through the outbox; then the same key again, as after a lost answer.
      final String key = Outbox.newIdempotencyKey();
      final DoseInput dose = DoseInput(
        orderId: amox.orderId,
        idempotencyKey: key,
        given: true,
        administeredAt: DateTime.now(),
        doseGiven: '500 mg',
        route: 'ORAL',
      );
      for (int i = 0; i < 2; i++) {
        await app.outbox.enqueue(
          method: 'POST',
          path: WardApi.administrationsPath(patientId),
          body: dose.toJson(),
          idempotencyKey: key,
          subjectId: patientId,
          label: 'Amoxicillin, given',
        );
        await app.outbox.drain();
        expect(await app.outbox.entries(), isEmpty, reason: 'attempt ${i + 1} accepted');
      }
      final MarLine afterDose =
          (await app.ward.medications(patientId)).firstWhere((MarLine l) => l.orderId == amox.orderId);
      expect(afterDose.administrations, hasLength(1), reason: 'the same key is the same dose');
      expect(afterDose.administrations.single.recordedByName, 'Selamawit Kebede');

      // A second dose within the hour, with no reason: refused on its merits, held for a person.
      await app.outbox.enqueue(
        method: 'POST',
        path: WardApi.administrationsPath(patientId),
        idempotencyKey: 'x$key',
        body: DoseInput(
          orderId: amox.orderId,
          idempotencyKey: 'x$key',
          given: true,
          administeredAt: DateTime.now(),
          doseGiven: '500 mg',
          route: 'ORAL',
        ).toJson(),
        subjectId: patientId,
      );
      await app.outbox.drain();
      final OutboxEntry refused = (await app.outbox.entries()).single;
      expect(refused.refused, isTrue);
      expect(refused.lastError, contains('less than an hour ago'));
      await app.outbox.drain();
      expect((await app.outbox.entries()).single.attempts, 1, reason: 'a refusal is not sent again');
      await app.outbox.acknowledge(refused.id);

      // A controlled dose waits for a witness; the nurse who gave it cannot be the witness.
      final Administration given = await app.ward.administer(
        patientId,
        DoseInput(
          orderId: morph.orderId,
          idempotencyKey: Outbox.newIdempotencyKey(),
          given: true,
          administeredAt: DateTime.now(),
          doseGiven: '10 mg',
          route: 'IV',
        ),
      );
      expect(given.status, AdministrationStatus.awaitingWitness);

      final BorrowedSession self =
          await app.auth.borrow(organizationCode: org, username: 'selam.nurse', password: pass);
      await expectLater(
        app.ward.witness(given.id, witnessToken: self.accessToken),
        throwsA(isA<ApiException>().having((ApiException e) => e.error.code, 'code', 'OWN_DOSE')),
      );
      await app.auth.endBorrowed(self);

      final BorrowedSession witness =
          await app.auth.borrow(organizationCode: org, username: witnessName, password: pass);
      final Administration witnessed = await app.ward.witness(given.id, witnessToken: witness.accessToken);
      await app.auth.endBorrowed(witness);
      expect(witnessed.status, AdministrationStatus.witnessed);
      expect(witnessed.witnessedByName, 'Meron Assefa');
      expect(await app.session.accessToken(), isNotNull, reason: 'the nurse on the phone is still signed in');

      // The witness's session is ended on the server: none of theirs is left
      // open. (Access tokens are stateless and lapse within fifteen minutes;
      // the app held this one in memory only, for the one call.)
      final Response<dynamic> sessions = await s.dio.get<dynamic>(
        '/api/v1/auth/sessions',
        options: Options(headers: <String, String>{'Authorization': 'Bearer ${witness.accessToken}'}),
      );
      expect(sessions.statusCode, 200);
      expect((sessions.data as Map<String, dynamic>)['data'], isEmpty);

      await app.auth.signOut();
      expect(await app.session.tokens(), isNull);
      await app.dispose();
    },
    skip: gateway == null ? 'Set SELAM_GATEWAY to run against a running stack' : false,
    timeout: const Timeout(Duration(minutes: 4)),
  );
}
