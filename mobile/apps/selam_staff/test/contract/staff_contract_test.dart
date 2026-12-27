// The staff app's services against the real stack, through the gateway.
//
// Skipped unless SELAM_GATEWAY names a running gateway whose test
// organisation was built by the browser tests' global set-up. See
// docs/mobile.md.
import 'dart:io';

import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:selam_core/selam_core.dart';
import 'package:selam_staff/screens/imaging.dart';
import 'package:selam_staff/screens/laboratory.dart';
import 'package:selam_staff/sections.dart';
import 'package:selam_staff/services.dart';
import 'package:selam_staff/staff_api.dart';

final String? gateway = Platform.environment['SELAM_GATEWAY'];
const String org = 'SELAM';
const String pass = 'workstation pass phrase 2027';

/// Every demo user, and the areas their role opens.
const Map<String, List<String>> people = <String, List<String>>{
  'selam.nurse': <String>['Ward', 'Queue', 'Laboratory', 'Beds', 'Patients'],
  'dawit.doctor': <String>['Inpatients', 'Queue', 'Beds', 'Patients'],
  'meseret.md': <String>['Inpatients', 'Queue', 'Beds', 'Patients'],
  'abeba.reception': <String>['Queue', 'Appointments', 'Patients'],
  'kebede.lab': <String>['Laboratory', 'Patients'],
  'lemlem.path': <String>['Laboratory', 'Patients'],
  'bereket.rad': <String>['Radiology', 'Patients'],
  'meron.radiol': <String>['Radiology', 'Patients'],
  'hirut.pharm': <String>['Pharmacy', 'Stock', 'Patients'],
  'kebede.store': <String>['Stock'],
  'tigist.cash': <String>['Billing', 'Patients'],
  'yonas.acct': <String>['Billing', 'Prices'],
  'hana.admin': <String>['Prices', 'Beds', 'Patients', 'Branches'],
};

/// What each area loads when it opens, and the first record in it.
Future<void> load(String area, StaffApi api, SessionUser me) async {
  switch (area) {
    case 'Queue':
      for (final Json c in await api.clinics()) {
        (await api.board(c.id)).list('tickets');
      }
    case 'Appointments':
      await api.appointments(DateTime.now().toIso8601String().substring(0, 10));
    case 'Laboratory':
      for (final (String stage, _) in labSteps(me)) {
        final Named work = await api.labWork(stage);
        if (work.rows.isNotEmpty) (await api.labOrder(work.rows.first.id)).list('results');
      }
    case 'Radiology':
      for (final (String stage, _) in imagingSteps(me)) {
        await api.imagingWork(stage);
      }
    case 'Pharmacy':
      final Named open = await api.prescriptions();
      if (open.rows.isNotEmpty) (await api.prescription(open.rows.first.id)).list('items');
    case 'Stock':
      expect(await api.stock(), isNotEmpty);
    case 'Billing':
      for (final String status in <String>['UNPAID', 'OPEN', 'PAID']) {
        final Named found = await api.invoices(status);
        if (found.rows.isNotEmpty) (await api.invoice(found.rows.first.id)).list('lines');
      }
      if (me.hasPermission('billing.collect')) await api.shift();
    case 'Prices':
      await api.draftPrices();
      expect(await api.services(), isNotEmpty);
    case 'Beds':
      await api.wards();
      await api.admissionRequests();
    case 'Patients':
      await api.searchPatients('Kebede');
    case 'Branches':
      expect(await api.facilities(), isNotEmpty);
  }
}

void main() {
  setUpAll(() {
    // flutter test answers every real HTTP request with 400 unless told not to.
    HttpOverrides.global = null;
    FlutterSecureStorage.setMockInitialValues(<String, String>{});
  });

  test(
    'every role signs in, sees its own areas, and the services allow what they load',
    () async {
      final StaffServices app = StaffServices.connect(gateway!);
      for (final MapEntry<String, List<String>> p in people.entries) {
        final SessionUser me = await app.auth.signIn(organizationCode: org, username: p.key, password: pass);
        app.user.value = me;
        expect(sectionsFor(me).map((Section s) => s.label), p.value, reason: p.key);
        for (final String area in p.value) {
          try {
            if (area == 'Ward' || area == 'Inpatients') {
              await app.nurse.ward.inpatients();
            } else {
              await load(area, app.api, me);
            }
          } on ApiException catch (e) {
            fail('${p.key} opening $area: ${e.statusCode} ${e.error.message}');
          }
        }
        expect(await app.signOut(), 0);
      }
    },
    skip: gateway == null ? 'Set SELAM_GATEWAY to run against a running stack' : false,
    timeout: const Timeout(Duration(minutes: 3)),
  );
}
