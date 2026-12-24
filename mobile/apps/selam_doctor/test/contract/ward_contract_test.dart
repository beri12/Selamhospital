// The doctor app's services against the real stack, through the gateway.
//
// Skipped unless SELAM_GATEWAY names a running gateway whose test
// organisation was built by the browser tests' global set-up. See
// docs/mobile.md.
import 'dart:convert';
import 'dart:io';
import 'dart:math';

import 'package:dio/dio.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:selam_core/selam_core.dart';
import 'package:selam_doctor/services.dart';

final String? gateway = Platform.environment['SELAM_GATEWAY'];
final String worldFile = Platform.environment['SELAM_WORLD'] ?? '../../../frontend/e2e/.stack/world.json';
const String org = 'SELAM';
const String pass = 'workstation pass phrase 2027';

void main() {
  setUpAll(() {
    // flutter test answers every real HTTP request with 400 unless told not to.
    HttpOverrides.global = null;
    FlutterSecureStorage.setMockInitialValues(<String, String>{});
  });

  test(
    'a doctor reads the ward, the scores and what nurses gave, and charts observations',
    () async {
      final Map<String, dynamic> world = jsonDecode(File(worldFile).readAsStringSync()) as Map<String, dynamic>;
      final Dio dio = Dio(BaseOptions(baseUrl: gateway!, validateStatus: (_) => true));
      final Map<String, String> tokens = <String, String>{};
      Future<String> token(String u) async {
        final Response<dynamic> r = await dio.post<dynamic>(
          '/api/v1/auth/login',
          data: <String, dynamic>{'organizationCode': org, 'username': u, 'password': pass},
        );
        final Map<String, dynamic> data = (r.data as Map<String, dynamic>)['data'] as Map<String, dynamic>;
        return tokens[u] ??= data['accessToken'] as String;
      }
      Future<Map<String, dynamic>> call(String method, String path, String as, Object? body,
          {bool retry = false,}) async {
        Object? last;
        for (int i = 0; i < (retry ? 90 : 1); i++) {
          final Response<dynamic> r = await dio.request<dynamic>(
            path,
            data: body,
            options: Options(method: method, headers: <String, String>{'Authorization': 'Bearer ${await token(as)}'}),
          );
          if (r.statusCode! < 300) {
            return ((r.data as Map<String, dynamic>)['data'] as Map<String, dynamic>?) ?? <String, dynamic>{};
          }
          last = r.data;
          await Future<void>.delayed(const Duration(milliseconds: 500));
        }
        throw StateError('$method $path: ${jsonEncode(last)}');
      }

      // An admitted patient, an antibiotic ordered, and a dose a nurse gave.
      final String t = String.fromCharCodes(List<int>.generate(6, (_) => 97 + Random().nextInt(26)));
      final Map<String, dynamic> patient = await call('POST', '/api/v1/patients', 'abeba.reception', <String, dynamic>{
        'firstName': 'Kebede',
        'middleName': 'Worku',
        'lastName': 'Tadesse$t',
        'dateOfBirth': '1960-01-15',
        'dateOfBirthEstimated': false,
        'sex': 'MALE',
        'phone': '09${Random().nextInt(89999999) + 10000000}',
        'primaryFacilityId': world['bole'],
        'consentToShareAcrossBranches': false,
        'consentToSms': false,
      });
      final String patientId = patient['id'] as String;
      final Map<String, dynamic> ward = await call(
        'POST',
        '/api/v1/wards',
        'hana.admin',
        <String, dynamic>{'name': 'Ward $t', 'wardType': 'MEDICAL'},
        retry: true,
      );
      final Map<String, dynamic> bed =
          await call('POST', '/api/v1/wards/${ward['id']}/beds', 'hana.admin', <String, dynamic>{'label': 'D1'});
      final Map<String, dynamic> request =
          await call('POST', '/api/v1/admissions/requests', 'dawit.doctor', <String, dynamic>{
        'patientId': patientId,
        'wardType': 'MEDICAL',
        'urgency': 'URGENT',
        'reason': 'Community acquired pneumonia, IV antibiotics',
      });
      await call('POST', '/api/v1/admissions', 'selam.nurse', <String, dynamic>{
        'requestId': request['id'],
        'bedId': ((bed['beds'] as List<dynamic>).first as Map<String, dynamic>)['id'],
        'admissionType': 'EMERGENCY',
      });
      final Map<String, dynamic> encounter = await call(
        'POST',
        '/api/v1/encounters',
        'dawit.doctor',
        <String, dynamic>{'patientId': patientId, 'encounterType': 'INPATIENT'},
        retry: true,
      );
      final Map<String, dynamic> order =
          await call('POST', '/api/v1/encounters/${encounter['id']}/orders', 'dawit.doctor', <String, dynamic>{
        'orderType': 'MEDICATION',
        'itemCode': 'AMOX500',
        'itemName': 'Amoxicillin 500 mg capsule',
        'priority': 'URGENT',
        'dose': '500 mg',
        'route': 'ORAL',
        'frequency': 'Three times a day',
        'durationDays': 5,
        'quantity': 15,
      });
      await call('POST', '/api/v1/nursing/patients/$patientId/administrations', 'selam.nurse', <String, dynamic>{
        'orderId': order['id'],
        'idempotencyKey': 'contract-$t',
        'outcome': 'GIVEN',
        'administeredAt': DateTime.now().toUtc().toIso8601String(),
        'doseGiven': '500 mg',
        'route': 'ORAL',
      });

      // From here on, only what the app itself does.
      final DoctorServices app = DoctorServices.connect(gateway!);
      await app.start();
      final SessionUser me = await app.auth.signIn(organizationCode: org, username: 'dawit.doctor', password: pass);
      expect(me.fullName, 'Dr Dawit Haile');
      expect(me.canAdministerMedication, isFalse);

      final List<Inpatient> list = await app.ward.inpatients();
      expect(list.map((Inpatient p) => p.patientId), contains(patientId));
      expect((await app.ward.summaries(<String>[patientId]))[patientId]!.fullName, 'Kebede Worku Tadesse$t');

      final MarLine amox = (await app.ward.medications(patientId)).single;
      expect(amox.medicineName, 'Amoxicillin 500 mg capsule');
      expect(amox.administrations.single.recordedByName, 'Selamawit Kebede');

      // A doctor charts observations; the clinical service scores them.
      final Observation o = await app.ward.recordObservation(
        patientId,
        ObservationInput(
          observedAt: DateTime.now(),
          respiratoryRate: 22,
          oxygenSaturation: 95,
          onOxygen: false,
          systolicBp: 105,
          diastolicBp: 70,
          heartRate: 104,
          consciousness: 'ALERT',
          temperature: 38.4,
        ),
      );
      // RR 22 → 2, SpO₂ 95 → 1, air → 0, SBP 105 → 1, HR 104 → 1, alert → 0, 38.4 → 1: 6, medium.
      expect(o.score, 6);
      expect(o.risk, WardRisk.medium);
      expect((await app.ward.inpatients()).firstWhere((Inpatient p) => p.patientId == patientId).latestScore, 6);

      // The services, not the app, stop a doctor giving a dose.
      await expectLater(
        app.ward.administer(
          patientId,
          DoseInput(
            orderId: amox.orderId,
            idempotencyKey: 'doctor-$t',
            given: true,
            administeredAt: DateTime.now(),
            doseGiven: '500 mg',
            route: 'ORAL',
          ),
        ),
        throwsA(isA<ApiException>().having((ApiException e) => e.statusCode, 'status', 403)),
      );

      await app.auth.signOut();
      expect(await app.session.tokens(), isNull);
    },
    skip: gateway == null ? 'Set SELAM_GATEWAY to run against a running stack' : false,
    timeout: const Timeout(Duration(minutes: 4)),
  );
}
