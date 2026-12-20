import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';
import 'package:selam_core/selam_core.dart';
import 'package:selam_nurse/app.dart';
import 'package:selam_nurse/services.dart';

import 'fakes.dart';

final DateTime now = DateTime(2026, 12, 20, 10, 0);

Inpatient admitted(String id, {int? score, WardRisk? risk}) => Inpatient(
      patientId: id,
      admissionId: 'adm-$id',
      since: now.subtract(const Duration(days: 1)),
      activeMedicines: 1,
      latestScore: score,
      latestRisk: risk,
      latestObservedAt: risk == null ? null : now.subtract(const Duration(minutes: 30)),
    );

MarLine order(String id, String name,
        {bool controlled = false, String? allergy, DateTime? lastGiven, List<Administration>? given,}) =>
    MarLine(
      orderId: id,
      medicineName: name,
      dose: '500 mg',
      route: 'ORAL',
      frequency: 'Three times a day',
      controlled: controlled,
      allergyWarning: allergy,
      lastGivenAt: lastGiven,
      administrations: given ?? const <Administration>[],
    );

Future<void> open(WidgetTester tester, NurseServices services) async {
  await tester.binding.setSurfaceSize(const Size(420, 1400));
  addTearDown(() => tester.binding.setSurfaceSize(null));
  await tester.pumpWidget(NurseApp(services: services));
  await tester.pumpAndSettle();
}

/// Signed in, on the chart of patient p1.
Future<void> chartOf(WidgetTester tester, NurseServices services, {String tab = 'Medicines'}) async {
  services.user.value = nurse();
  await open(tester, services);
  await tester.tap(find.text('Hirut Wolde Kassa'));
  await tester.pumpAndSettle();
  await tester.tap(find.text(tab));
  await tester.pumpAndSettle();
}

/// A widget announcing exactly this to a screen reader. Rows merge their
/// children's labels, so the chip's own Semantics is matched.
Finder announced(String label) =>
    find.byWidgetPredicate((Widget w) => w is Semantics && w.properties.label == label);

void main() {
  setUp(() => FlutterSecureStorage.setMockInitialValues(<String, String>{}));

  ({NurseServices services, FakeWard ward, FakeAuth auth, MemoryOutboxStore store}) ward() {
    final w = world(now: now);
    w.ward.inpatientList = <Inpatient>[admitted('p1', score: 12, risk: WardRisk.high), admitted('p2')];
    w.ward.names = <String, PatientSummary>{
      'p1': const PatientSummary(id: 'p1', restricted: false, fullName: 'Hirut Wolde Kassa', medicalRecordNumber: 'BOLE-0001'),
      'p2': const PatientSummary(id: 'p2', restricted: true),
    };
    w.ward.mar['p1'] = <MarLine>[order('o1', 'Amoxicillin 500 mg capsule')];
    return w;
  }

  testWidgets('sign-in asks for the code when the service does, then opens the ward', (WidgetTester tester) async {
    final w = ward();
    await open(tester, w.services);

    await tester.enterText(find.widgetWithText(TextField, 'Username'), 'nurse.almaz');
    await tester.enterText(find.widgetWithText(TextField, 'Password'), 'pass phrase');
    await tester.tap(find.text('Sign in'));
    await tester.pumpAndSettle();

    expect(find.text('Enter the six digit code from your authenticator app.'), findsOneWidget);
    await tester.enterText(find.widgetWithText(TextField, 'Code from your authenticator app'), '123456');
    await tester.tap(find.text('Confirm code'));
    await tester.pumpAndSettle();

    expect(w.auth.signedIn, <String>['nurse.almaz']);
    expect(find.text('Nursing station'), findsOneWidget);
    expect(find.text('Hirut Wolde Kassa'), findsOneWidget);
    expect(announced('Early warning score, 12 · High: emergency response'), findsOneWidget);
    expect(find.text('Restricted patient'), findsOneWidget, reason: 'the patient service withheld the name');
    expect(announced('Early warning score, No observations this stay'), findsOneWidget);
  });

  testWidgets('an account with no ward permission is stopped, not shown an empty ward', (WidgetTester tester) async {
    final w = ward();
    w.services.user.value = nurse(permissions: <String>['billing.collect']);
    await open(tester, w.services);
    expect(find.textContaining('no permission to record observations'), findsOneWidget);
    expect(find.text('Nursing station'), findsNothing);
  });

  testWidgets('a dose is recorded once, with the key made when the sheet opened', (WidgetTester tester) async {
    final w = ward();
    await chartOf(tester, w.services);

    await tester.tap(find.text('Give'));
    await tester.pumpAndSettle();
    expect(find.widgetWithText(TextField, 'Dose given'), findsOneWidget);
    await tester.tap(find.text('Record as given'));
    await tester.pumpAndSettle();

    expect(w.ward.doses, hasLength(1));
    final Map<String, dynamic> dose = w.ward.doses.single;
    expect(dose['orderId'], 'o1');
    expect(dose['outcome'], 'GIVEN');
    expect(dose['doseGiven'], '500 mg');
    expect((dose['idempotencyKey'] as String).length, greaterThanOrEqualTo(8));
    expect(DateTime.parse(dose['administeredAt'] as String).isAtSameMomentAs(now), isTrue);
    expect(find.text('Amoxicillin 500 mg capsule recorded.'), findsOneWidget);
    expect(w.store.entries, isEmpty);
  });

  testWidgets('a second dose within the hour needs a reason before it is sent', (WidgetTester tester) async {
    final w = ward();
    w.ward.mar['p1'] = <MarLine>[
      order('o1', 'Amoxicillin 500 mg capsule', lastGiven: now.subtract(const Duration(minutes: 20))),
    ];
    await chartOf(tester, w.services);

    await tester.tap(find.text('Give'));
    await tester.pumpAndSettle();
    expect(find.text('This order was given less than an hour ago.'), findsOneWidget);
    await tester.tap(find.text('Record as given'));
    await tester.pumpAndSettle();
    expect(w.ward.doses, isEmpty);
    expect(find.textContaining('write why it is due again'), findsOneWidget);

    await tester.enterText(find.widgetWithText(TextField, 'Why it is due again'), 'Vomited the first dose');
    await tester.tap(find.text('Record as given'));
    await tester.pumpAndSettle();
    expect(w.ward.doses.single['repeatReason'], 'Vomited the first dose');
  });

  testWidgets('a medicine matching an allergy needs a written override', (WidgetTester tester) async {
    final w = ward();
    w.ward.mar['p1'] = <MarLine>[
      order('o1', 'Amoxicillin 500 mg capsule', allergy: 'Recorded allergy: penicillins (severe).'),
    ];
    await chartOf(tester, w.services);
    expect(find.text('Recorded allergy: penicillins (severe).'), findsOneWidget);

    await tester.tap(find.text('Give'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Record as given'));
    await tester.pumpAndSettle();
    expect(w.ward.doses, isEmpty);
    expect(find.textContaining('matches a recorded allergy'), findsOneWidget);

    await tester.enterText(
        find.widgetWithText(TextField, 'Why it is given despite the allergy'), 'Tolerated before, doctor aware',);
    await tester.tap(find.text('Record as given'));
    await tester.pumpAndSettle();
    expect(w.ward.doses.single['allergyOverride'], 'Tolerated before, doctor aware');
  });

  testWidgets('with no network the dose waits on the phone and goes once when the network is back',
      (WidgetTester tester) async {
    final w = ward();
    await chartOf(tester, w.services);
    w.ward.offline = true;

    await tester.tap(find.text('Give'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Record as given'));
    await tester.pumpAndSettle();

    expect(find.textContaining('saved on this phone'), findsOneWidget);
    expect(w.store.entries, hasLength(1));
    final String key = w.store.entries.single.idempotencyKey;

    // A second dose within the hour asks for a reason even though the first
    // has not reached the server.
    await tester.tap(find.text('Give'));
    await tester.pumpAndSettle();
    expect(find.text('This order was given less than an hour ago.'), findsOneWidget);
    Navigator.of(tester.element(find.text('Record as given'))).pop();
    await tester.pumpAndSettle();

    w.ward.offline = false;
    await w.services.outbox.drain();
    await w.services.outbox.drain();
    await tester.pumpAndSettle();
    expect(w.ward.doses.single['idempotencyKey'], key);
    expect(w.store.entries, isEmpty);
  });

  testWidgets('a refusal is shown on the form in the service\'s words, and nothing waits behind it',
      (WidgetTester tester) async {
    final w = ward();
    await chartOf(tester, w.services);
    w.ward.refuseNextDose = refusal('ORDER_NOT_ACTIVE', 'This order is not active for the current stay.');

    await tester.tap(find.text('Give'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Record as given'));
    await tester.pumpAndSettle();

    expect(find.text('Not recorded: This order is not active for the current stay.'), findsOneWidget);
    expect(w.ward.doses, isEmpty);
    expect(w.store.entries, isEmpty);
  });

  testWidgets('a controlled medicine is witnessed by a second nurse signing in as themselves',
      (WidgetTester tester) async {
    final w = ward();
    w.ward.mar['p1'] = <MarLine>[order('o2', 'Morphine 10 mg injection', controlled: true)];
    await chartOf(tester, w.services);
    expect(announced('Controlled: witness needed'), findsOneWidget);

    await tester.tap(find.text('Give'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Record as given'));
    await tester.pumpAndSettle();

    expect(w.ward.doses, hasLength(1));
    expect(find.text('Witness Morphine 10 mg injection'), findsOneWidget);

    await tester.enterText(find.widgetWithText(TextField, "Witness's username"), 'nurse.sara');
    await tester.enterText(find.widgetWithText(TextField, "Witness's password"), 'pass phrase');
    await tester.tap(find.text('Confirm as witness'));
    await tester.pumpAndSettle();
    expect(find.text('The witness must also enter the code from their authenticator app.'), findsOneWidget);
    expect(w.ward.witnessed, isEmpty);

    await tester.enterText(find.widgetWithText(TextField, "Their authenticator code, if they have one"), '654321');
    await tester.tap(find.text('Confirm as witness'));
    await tester.pumpAndSettle();

    expect(w.ward.witnessed, <(String, String)>[('adm-1', 'token-of-nurse.sara')]);
    expect(w.auth.ended, <String>['token-of-nurse.sara'], reason: 'the witness session ends at once');
    expect(w.auth.signedIn, isEmpty, reason: 'the nurse on the phone was never replaced');
    expect(find.text('Morphine 10 mg injection witnessed by Sara Tesfaye.'), findsOneWidget);
  });

  testWidgets('a controlled medicine is never queued: without a network nothing is recorded',
      (WidgetTester tester) async {
    final w = ward();
    w.ward.mar['p1'] = <MarLine>[order('o2', 'Morphine 10 mg injection', controlled: true)];
    await chartOf(tester, w.services);
    w.ward.offline = true;

    await tester.tap(find.text('Give'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Record as given'));
    await tester.pumpAndSettle();

    expect(find.textContaining('a controlled medicine is recorded only with a connection'), findsOneWidget);
    expect(w.store.entries, isEmpty);
  });

  testWidgets('observations are sent live and the service\'s score is what the nurse reads',
      (WidgetTester tester) async {
    final w = ward();
    w.ward.nextObservation = Observation(
      id: 'obs1', observedAt: now, recordedByName: 'Almaz Bekele', respiratoryRate: 25, score: 12, risk: WardRisk.high,
    );
    await chartOf(tester, w.services, tab: 'Observations');

    await tester.tap(find.text('Record observations').first);
    await tester.pumpAndSettle();
    await tester.enterText(find.widgetWithText(TextField, 'Respiratory rate (/min)'), '25');
    await tester.enterText(find.widgetWithText(TextField, 'Temperature (°C)'), '38,6');
    await tester.tap(find.widgetWithText(FilledButton, 'Record observations'));
    await tester.pumpAndSettle();

    expect(w.ward.observed.single.respiratoryRate, 25);
    expect(w.ward.observed.single.temperature, 38.6);
    expect(find.textContaining('Early warning score 12: High: emergency response. Escalate'), findsOneWidget);
  });

  testWidgets('sign-out waits while a dose is still on the phone', (WidgetTester tester) async {
    final w = ward();
    w.services.user.value = nurse();
    w.ward.offline = true;
    await w.services.outbox.enqueue(
        method: 'POST', path: '/api/v1/nursing/patients/p1/administrations', body: <String, dynamic>{},
        idempotencyKey: 'k1', subjectId: 'p1',);
    w.ward.offline = false;
    w.ward.offline = true;
    await open(tester, w.services);

    // The list cannot load offline; sign-out is still refused.
    await tester.tap(find.byTooltip('Sign out'));
    await tester.pumpAndSettle();
    expect(find.textContaining('1 record is still waiting to send'), findsOneWidget);
    expect(w.auth.signOuts, 0);
    expect(w.services.user.value, isNotNull);
  });
}
