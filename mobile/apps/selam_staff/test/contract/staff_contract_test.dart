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
import 'package:selam_staff/screens/plans.dart' show isoDay;
import 'package:selam_staff/sections.dart';
import 'package:selam_staff/services.dart';
import 'package:selam_staff/staff_api.dart';

final String? gateway = Platform.environment['SELAM_GATEWAY'];
const String org = 'SELAM';
const String pass = 'workstation pass phrase 2027';

/// Every demo user, and the areas their role opens.
const Map<String, List<String>> people = <String, List<String>>{
  'selam.nurse': <String>['Ward', 'Queue', 'Messages', 'Tasks', 'Laboratory', 'Beds', 'Patients'],
  'dawit.doctor': <String>['Inpatients', 'Queue', 'Messages', 'Tasks', 'Plans', 'Beds', 'Patients'],
  'meseret.md': <String>['Inpatients', 'Queue', 'Messages', 'Tasks', 'Plans', 'Beds', 'Patients'],
  'abeba.reception': <String>['Queue', 'Appointments', 'Messages', 'Tasks', 'Patients'],
  'kebede.lab': <String>['Laboratory', 'Patients', 'Messages', 'Tasks'],
  'lemlem.path': <String>['Laboratory', 'Patients', 'Messages', 'Tasks'],
  'bereket.rad': <String>['Radiology', 'Patients', 'Messages', 'Tasks'],
  'meron.radiol': <String>['Radiology', 'Patients', 'Messages', 'Tasks'],
  'hirut.pharm': <String>['Pharmacy', 'Stock', 'Messages', 'Tasks', 'Patients'],
  'kebede.store': <String>['Stock', 'Messages', 'Tasks'],
  'tigist.cash': <String>['Billing', 'Patients', 'Messages', 'Tasks'],
  'yonas.acct': <String>['Billing', 'Prices', 'Messages', 'Tasks'],
  'hana.admin': <String>['Prices', 'Beds', 'Messages', 'Tasks', 'Patients', 'Branches'],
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
      await api.searchPatients('Tigist');
    case 'Messages':
      expect(await api.colleagues(), isNotEmpty);
      for (final Json c in await api.conversations()) {
        await api.messages(c.id);
      }
    case 'Tasks':
      for (final String view in <String>['mine', 'team', 'sent', 'finished']) {
        await api.namedTasks(view, names: me.hasPermission('patient.read'));
      }
    case 'Plans':
      final Named mine = await api.myPlans();
      if (mine.rows.isNotEmpty) (await api.plan(mine.rows.first.id)).list('goals');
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

  test(
    'two people: a message is read and answered, and a role\'s task is taken once and finished',
    () async {
      // They take turns on one phone, as on a ward.
      final StaffServices app = StaffServices.connect(gateway!);
      Future<SessionUser> be(String who) async {
        if (app.user.value != null) await app.signOut();
        return app.user.value = await app.auth.signIn(organizationCode: org, username: who, password: pass);
      }

      final String tag = DateTime.now().microsecondsSinceEpoch.toRadixString(36);
      final SessionUser nurse = await be('selam.nurse');
      await be('dawit.doctor');
      final Json c = await app.api.startConversation(<String>[nurse.userId], 'Ready to go home? $tag');
      final Json task = await app.api.createTask(
        title: 'Recheck $tag', urgent: true, role: 'NURSE', due: DateTime.now().add(const Duration(days: 2)),
      );

      await be('selam.nurse');
      await app.work.refresh();
      expect(app.work.unread, greaterThan(0));
      final Json last = (await app.api.messages(c.id)).last;
      expect(last.text('body'), 'Ready to go home? $tag');
      await app.api.markRead(c.id, last.number('seq')!.toInt());
      await app.api.sendMessage(c.id, 'After her dose $tag', null);
      expect((await app.api.messages(c.id, after: last.number('seq')!.toInt())).single.text('body'), 'After her dose $tag');
      expect(app.work.team.map((Json t) => t.id), contains(task.id));
      await app.api.takeTask(task.id);
      await app.api.completeTask(task.id, '128/82');

      await be('dawit.doctor');
      final Json done = await app.api.task(task.id);
      expect(done.child('task')!.text('closeNote'), '128/82');
      expect(done.list('history').map((Json h) => h.text('action')), <String>['CREATED', 'TAKEN', 'DONE']);
      await be('hana.admin');
      expect(
        app.api.messages(c.id),
        throwsA(isA<ApiException>().having((ApiException e) => e.statusCode, 'status', 404)),
      );
      await app.signOut();
    },
    skip: gateway == null ? 'Set SELAM_GATEWAY to run against a running stack' : false,
    timeout: const Timeout(Duration(minutes: 2)),
  );

  test(
    'a doctor starts a plan and a nurse reports on it',
    () async {
      final StaffServices app = StaffServices.connect(gateway!);
      Future<void> be(String who) async {
        if (app.user.value != null) await app.signOut();
        app.user.value = await app.auth.signIn(organizationCode: org, username: who, password: pass);
      }

      await be('abeba.reception');
      final Json patient = (await app.api.searchPatients('Tigist')).first;
      await app.api.walkIn((await app.api.clinics()).first.id, patient.id).catchError((Object _) {
        // Already in a queue from an earlier run, which serves as well.
      });
      await be('dawit.doctor');
      final String tag = DateTime.now().microsecondsSinceEpoch.toRadixString(36);
      final Map<String, dynamic> draft = <String, dynamic>{
        'patientId': patient.id,
        'problem': 'Hypertension $tag',
        'reviewOn': isoDay(DateTime.now().add(const Duration(days: 30))),
        'goals': <dynamic>[<String, dynamic>{'description': 'Below 140/90', 'targetOn': null}],
        'steps': <dynamic>[
          <String, dynamic>{'kind': 'MONITORING', 'description': 'Check pressure', 'howOften': null, 'byWhom': 'NURSE'},
        ],
      };
      Json? plan;
      // The ticket reaches the clinical service a moment later.
      for (int i = 0; plan == null; i++) {
        try {
          plan = await app.api.startPlan(draft);
        } on ApiException catch (e) {
          if (e.error.code != 'CARE_RELATIONSHIP_REQUIRED' || i == 30) rethrow;
          await Future<void>.delayed(const Duration(seconds: 1));
        }
      }
      expect((await app.api.myPlans()).rows.map((Json p) => p.id), contains(plan.id));

      await be('selam.nurse');
      expect((await app.api.plansOf(patient.id)).map((Json p) => p.id), contains(plan.id));
      await app.api.changePlan(plan.id, 'progress', <String, dynamic>{'note': '138/86'});
      await app.api.changePlan(
        plan.id, 'steps/${plan.list('steps').first.id}/settle', <String, dynamic>{'result': 'DONE'},
      );
      final Json now = await app.api.plan(plan.id);
      expect(now.list('entries').map((Json e) => e.text('action')), <String>['STEP_DONE', 'PROGRESS', 'STARTED']);
      await app.signOut();
    },
    skip: gateway == null ? 'Set SELAM_GATEWAY to run against a running stack' : false,
    timeout: const Timeout(Duration(minutes: 2)),
  );
}
