import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';
import 'package:selam_core/selam_core.dart';
import 'package:selam_doctor/app.dart';
import 'package:selam_doctor/services.dart';

final DateTime now = DateTime(2026, 12, 20, 10, 0);

class FakeWard implements WardApi {
  List<Inpatient> inpatientList = <Inpatient>[];
  Map<String, PatientSummary> names = <String, PatientSummary>{};
  Map<String, List<MarLine>> mar = <String, List<MarLine>>{};
  Map<String, List<Observation>> charts = <String, List<Observation>>{};
  final List<ObservationInput> observed = <ObservationInput>[];

  @override
  Future<List<Inpatient>> inpatients() async => inpatientList;
  @override
  Future<Map<String, PatientSummary>> summaries(Iterable<String> ids) async => names;
  @override
  Future<List<Observation>> observations(String patientId) async => charts[patientId] ?? <Observation>[];
  @override
  Future<List<MarLine>> medications(String patientId) async => mar[patientId] ?? <MarLine>[];
  @override
  Future<Observation> recordObservation(String patientId, ObservationInput input) async {
    observed.add(input);
    return Observation(
        id: 'o9', observedAt: input.observedAt, recordedByName: 'Dr Dawit Haile', score: 5, risk: WardRisk.medium,);
  }

  @override
  dynamic noSuchMethod(Invocation invocation) =>
      throw UnsupportedError('a doctor\'s app does not ${invocation.memberName}');
}

class FakeAuth implements AuthApi {
  int signOuts = 0;
  @override
  Future<void> signOut({SignOutReason reason = SignOutReason.userRequested}) async => signOuts++;
  @override
  dynamic noSuchMethod(Invocation invocation) => throw UnsupportedError('${invocation.memberName}');
}

SessionUser doctor({List<String> permissions = const <String>['encounter.document', 'observation.record']}) =>
    SessionUser(
      userId: 'u-dawit',
      fullName: 'Dr Dawit Haile',
      organizationId: 'o1',
      facilityId: 'f1',
      roles: const <String>['DOCTOR'],
      allowedFacilities: const <String>['f1'],
      permissions: permissions,
    );

Inpatient admitted(String id, {int? score, WardRisk? risk}) => Inpatient(
      patientId: id,
      admissionId: 'a-$id',
      since: now.subtract(const Duration(days: 2)),
      activeMedicines: 1,
      latestScore: score,
      latestRisk: risk,
      latestObservedAt: risk == null ? null : now,
    );

Finder announced(String label) => find.byWidgetPredicate((Widget w) => w is Semantics && w.properties.label == label);

void main() {
  late FakeWard ward;
  late DoctorServices services;

  setUp(() {
    FlutterSecureStorage.setMockInitialValues(<String, String>{});
    ward = FakeWard()
      ..inpatientList = <Inpatient>[
        admitted('p1', score: 9, risk: WardRisk.high),
        admitted('p2', score: 3, risk: WardRisk.lowMedium),
        admitted('p3', score: 1, risk: WardRisk.low),
      ]
      ..names = <String, PatientSummary>{
        'p1': const PatientSummary(id: 'p1', restricted: false, fullName: 'Hirut Wolde Kassa'),
        'p2': const PatientSummary(id: 'p2', restricted: false, fullName: 'Abebe Tola Gemechu'),
        'p3': const PatientSummary(id: 'p3', restricted: false, fullName: 'Sara Lemma Bekele'),
      }
      ..mar['p1'] = <MarLine>[
        MarLine(
          orderId: 'o1',
          medicineName: 'Morphine 10 mg injection',
          controlled: true,
          dose: '10 mg',
          route: 'IV',
          lastGivenAt: now,
          administrations: <Administration>[
            Administration(
              id: 'a1',
              orderId: 'o1',
              given: true,
              status: AdministrationStatus.witnessed,
              administeredAt: now,
              recordedByName: 'Selamawit Kebede',
              controlled: true,
              doseGiven: '10 mg',
              route: 'IV',
              witnessedByName: 'Meron Assefa',
            ),
          ],
        ),
      ];
    services = DoctorServices(session: SessionStore(), auth: FakeAuth(), ward: ward, clock: () => now)
      ..user.value = doctor();
  });

  Future<void> open(WidgetTester tester) async {
    await tester.binding.setSurfaceSize(const Size(420, 1400));
    addTearDown(() => tester.binding.setSurfaceSize(null));
    await tester.pumpWidget(DoctorApp(services: services));
    await tester.pumpAndSettle();
  }

  testWidgets('the list counts the patients whose score asks for a doctor, and can show only them',
      (WidgetTester tester) async {
    await open(tester);
    expect(find.bySemanticsLabel(RegExp(r'^Need a doctor now: 2, ')), findsOneWidget);
    expect(find.bySemanticsLabel(RegExp(r'^Admitted: 3, .*High 1, Medium 1')), findsOneWidget);
    expect(announced('Early warning score, 9 · High: emergency response'), findsOneWidget);
    expect(find.text('Sara Lemma Bekele'), findsOneWidget);

    await tester.tap(find.text('Only those needing review'));
    await tester.pumpAndSettle();
    expect(find.text('Sara Lemma Bekele'), findsNothing);
    expect(find.text('Hirut Wolde Kassa'), findsOneWidget);
    expect(find.text('Abebe Tola Gemechu'), findsOneWidget);
  });

  testWidgets('the chart shows what was given and by whom, with no way to give it', (WidgetTester tester) async {
    await open(tester);
    await tester.tap(find.text('Hirut Wolde Kassa'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Medicines given'));
    await tester.pumpAndSettle();

    expect(find.textContaining('Given 10 mg iv by Selamawit Kebede'), findsOneWidget);
    expect(find.textContaining('Witnessed by Meron Assefa'), findsOneWidget);
    expect(find.text('Give'), findsNothing);
    expect(find.text('Not given'), findsNothing);
  });

  testWidgets('a doctor may chart observations, and reads the service\'s score', (WidgetTester tester) async {
    await open(tester);
    await tester.tap(find.text('Hirut Wolde Kassa'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Record observations'));
    await tester.pumpAndSettle();
    await tester.enterText(find.widgetWithText(TextField, 'Pulse (/min)'), '112');
    await tester.tap(find.widgetWithText(FilledButton, 'Record observations'));
    await tester.pumpAndSettle();

    expect(ward.observed.single.heartRate, 112);
    expect(find.text('Observations recorded. Early warning score 5: Medium: urgent review.'), findsOneWidget);
  });

  testWidgets('without observation.record there is no record button', (WidgetTester tester) async {
    services.user.value = doctor(permissions: <String>['encounter.document']);
    await open(tester);
    await tester.tap(find.text('Hirut Wolde Kassa'));
    await tester.pumpAndSettle();
    expect(find.text('Record observations'), findsNothing);
  });

  testWidgets('an account that cannot read the ward is stopped', (WidgetTester tester) async {
    services.user.value = doctor(permissions: <String>['billing.collect']);
    await open(tester);
    expect(find.textContaining('no permission to read the ward chart'), findsOneWidget);
    expect(find.text('Inpatients'), findsNothing);
  });
}
