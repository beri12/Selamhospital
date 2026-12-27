import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';
import 'package:selam_staff/app.dart';
import 'package:selam_staff/sections.dart';
import 'package:selam_staff/services.dart';
import 'package:selam_staff/widgets.dart';

import 'fake_gateway.dart';

/// Each role's starting permissions, as the identity service's SystemRole
/// gives them, and the areas they should open.
const Map<String, (List<String>, List<String>)> roles = <String, (List<String>, List<String>)>{
  'NURSE': (
    <String>['patient.read', 'triage.record', 'encounter.document', 'queue.call', 'lab.collect', 'admission.manage',
      'observation.record', 'medication.administer',],
    <String>['Ward', 'Queue', 'Messages', 'Tasks', 'Laboratory', 'Beds', 'Patients'],
  ),
  'DOCTOR': (
    <String>['patient.read', 'triage.record', 'encounter.document', 'encounter.sign', 'order.place', 'queue.call', 'admission.request',
      'observation.record',],
    <String>['Inpatients', 'Queue', 'Messages', 'Tasks', 'Plans', 'Beds', 'Patients'],
  ),
  'RECEPTIONIST': (
    <String>['patient.read', 'patient.register', 'appointment.manage', 'queue.manage'],
    <String>['Queue', 'Appointments', 'Messages', 'Tasks', 'Patients'],
  ),
  'LAB_TECHNICIAN': (<String>['patient.read', 'lab.collect', 'lab.process'], <String>['Laboratory', 'Patients', 'Messages', 'Tasks']),
  'RADIOGRAPHER': (<String>['patient.read', 'imaging.perform'], <String>['Radiology', 'Patients', 'Messages', 'Tasks']),
  'PHARMACIST': (
    <String>['patient.read', 'pharmacy.dispense', 'stock.manage'],
    <String>['Pharmacy', 'Stock', 'Messages', 'Tasks', 'Patients'],
  ),
  'INVENTORY_OFFICER': (<String>['stock.manage'], <String>['Stock', 'Messages', 'Tasks']),
  'CASHIER': (<String>['patient.read', 'billing.invoice', 'billing.collect'], <String>['Billing', 'Patients', 'Messages', 'Tasks']),
  'ACCOUNTANT': (<String>['billing.invoice', 'billing.approve', 'tariff.manage'], <String>['Billing', 'Prices', 'Messages', 'Tasks']),
  'HOSPITAL_ADMIN': (
    <String>['facility.manage', 'tariff.manage', 'patient.read', 'admission.manage', 'ward.manage'],
    <String>['Prices', 'Beds', 'Messages', 'Tasks', 'Patients', 'Branches'],
  ),
  'AUDITOR': (<String>['audit.read', 'report.read', 'user.read'], <String>['Messages', 'Tasks']),
  'PATIENT': (<String>['self.records.read'], <String>[]),
};

Map<String, dynamic> labOrder({bool critical = false}) => <String, dynamic>{
      'id': 'l1',
      'patientId': 'p1',
      'testName': 'Complete blood count',
      'status': 'RESULTED',
      'priority': 'STAT',
      'orderedAt': '2026-12-20T07:00:00Z',
      'criticalPending': critical,
      'samples': <dynamic>[],
      'results': <dynamic>[
        <String, dynamic>{
          'analyteName': 'Haemoglobin',
          'numericValue': 6.1,
          'unit': 'g/dL',
          'referenceLow': 12.0,
          'referenceHigh': 15.5,
          'flag': 'PANIC_LOW',
          'status': 'ENTERED',
          'source': 'MANUAL',
        },
      ],
    };

void main() {
  late FakeGateway gateway;

  setUp(() {
    FlutterSecureStorage.setMockInitialValues(<String, String>{});
    gateway = FakeGateway()..answers['GET /api/v1/billing/shifts/current'] = null;
  });

  Future<void> open(WidgetTester tester, StaffServices s, {Size size = const Size(420, 1400)}) async {
    await tester.binding.setSurfaceSize(size);
    addTearDown(() => tester.binding.setSurfaceSize(null));
    await tester.pumpWidget(StaffApp(services: s));
    await tester.pumpAndSettle();
  }

  roles.forEach((String role, (List<String>, List<String>) r) {
    testWidgets('$role opens ${r.$2.isEmpty ? 'nothing' : r.$2.join(', ')}', (WidgetTester tester) async {
      expect(sectionsFor(person(role, r.$1)).map((Section s) => s.label), r.$2);
      await open(tester, staff(gateway, person(role, r.$1)), size: const Size(360, 760));
      if (r.$2.isEmpty) {
        expect(find.textContaining('no work in this app yet'), findsOneWidget);
        expect(gateway.sent, isEmpty);
        return;
      }
      // Every area draws on a small phone, without overflowing.
      for (final (int i, String label) in r.$2.indexed) {
        if (r.$2.length > 5 && i >= 4) {
          await tester.tap(find.text('More'));
          await tester.pumpAndSettle();
          await tester.tap(find.widgetWithText(ListTile, label));
        } else if (r.$2.length > 1) {
          await tester.tap(find.descendant(of: find.byType(NavigationBar), matching: find.text(label)));
        }
        await tester.pumpAndSettle();
        expect(find.text('Try again'), findsNothing, reason: label);
      }
    });
  });

  testWidgets('signing out from an open order returns to the sign-in page', (WidgetTester tester) async {
    gateway.answers['GET /api/v1/lab/worklist'] = <dynamic>[labOrder()];
    gateway.answers['GET /api/v1/lab/orders/l1'] = labOrder();
    final StaffServices s = staff(gateway, person('PATHOLOGIST', <String>['lab.verify']));
    await open(tester, s);
    await tester.tap(find.text('Complete blood count'));
    await tester.pumpAndSettle();
    expect(find.text('Haemoglobin · 6.1 g/dL'), findsOneWidget);
    s.user.value = null;
    await tester.pumpAndSettle();
    expect(find.text('Haemoglobin · 6.1 g/dL'), findsNothing);
    expect(find.text('Sign in'), findsWidgets);
  });

  testWidgets('a critical value cannot be released before the call is recorded', (WidgetTester tester) async {
    gateway.answers['GET /api/v1/lab/worklist'] = <dynamic>[labOrder(critical: true)];
    gateway.answers['GET /api/v1/lab/orders/l1'] = labOrder(critical: true);
    await open(tester, staff(gateway, person('PATHOLOGIST', <String>['lab.verify'])));
    await tester.tap(find.text('Complete blood count'));
    await tester.pumpAndSettle();
    expect(find.text('Verify and release'), findsNothing);
    await tester.tap(find.text('Record the call'));
    await tester.pumpAndSettle();
    await tester.enterText(find.byType(TextField), 'Sister Hana, ward 3');
    await tester.pump();
    gateway.answers['GET /api/v1/lab/orders/l1'] = labOrder();
    await tester.tap(find.text('They read it back'));
    await tester.pumpAndSettle();
    final (String, Object?) call = gateway.sent.firstWhere(((String, Object?) c) => c.$1.endsWith('critical-call'));
    expect(call.$2, <String, dynamic>{'calledTo': 'Sister Hana, ward 3', 'readBack': true});
    expect(find.text('Verify and release'), findsOneWidget);
  });

  testWidgets('a refusal is shown in the service\'s words, and nothing says it was done', (WidgetTester tester) async {
    gateway.answers['GET /api/v1/lab/worklist'] = <dynamic>[labOrder()];
    gateway.answers['GET /api/v1/lab/orders/l1'] = labOrder();
    gateway.refusals['POST /api/v1/lab/orders/l1/verify'] = 'Someone else must verify a critical value.';
    await open(tester, staff(gateway, person('PATHOLOGIST', <String>['lab.verify'])));
    await tester.tap(find.text('Complete blood count'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Verify and release'));
    await tester.pumpAndSettle();
    await tester.tap(find.widgetWithText(TextButton, 'Verify and release'));
    await tester.pumpAndSettle();
    expect(find.text('Someone else must verify a critical value.'), findsOneWidget);
    expect(find.textContaining('done.'), findsNothing);
  });

  testWidgets('someone who drafted a price is not offered its approval', (WidgetTester tester) async {
    Map<String, dynamic> draft(String id, String by) => <String, dynamic>{
          'id': id, 'serviceId': 's1', 'payerCategory': 'CASH', 'amount': 1150, 'currency': 'ETB',
          'effectiveFrom': '2027-01-01', 'reason': 'New year', 'createdBy': by,
        };
    gateway.answers['GET /api/v1/catalogue/tariffs'] = <dynamic>[draft('t1', 'u1'), draft('t2', 'u2')];
    await open(tester, staff(gateway, person('ACCOUNTANT', <String>['billing.approve'])));
    expect(find.text('1,150.00 ETB · Cash'), findsNWidgets(2));
    expect(find.text('Approve'), findsOneWidget);
    expect(find.textContaining('You drafted this'), findsOneWidget);
  });

  testWidgets('a nurse cannot sign out over their own waiting doses, but can over a colleague\'s',
      (WidgetTester tester) async {
    final FakeAuth auth = FakeAuth();
    final StaffServices s = staff(gateway, person('NURSE', roles['NURSE']!.$1), auth: auth);
    Future<void> dose() => s.nurse.outbox
        .enqueue(method: 'POST', path: '/x', body: <String, dynamic>{}, idempotencyKey: 'k${s.user.value!.userId}');
    await dose();
    expect(await s.signOut(), 1);
    expect(auth.signOuts, 0);
    s.user.value = person('NURSE', roles['NURSE']!.$1, id: 'u2');
    expect(await s.signOut(), 0);
    expect(auth.signOuts, 1);
  });

  test('money and quantities read as people write them', () {
    expect(money(1234567.5, 'ETB'), '1,234,567.50 ETB');
    expect(money(-20, null), '-20.00');
    expect(quantity(21.0), '21');
    expect(quantity(2.5), '2.5');
  });
}
