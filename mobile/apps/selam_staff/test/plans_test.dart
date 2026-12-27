import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';
import 'package:selam_core/selam_core.dart';
import 'package:selam_staff/app.dart';
import 'package:selam_staff/screens/plans.dart';
import 'package:selam_staff/staff_api.dart';

import 'fake_gateway.dart';

const String plans = '/api/v1/treatment-plans';

Map<String, dynamic> plan({String lead = 'u1', String goal = 'OPEN', String status = 'ACTIVE'}) => <String, dynamic>{
      'id': 'p1', 'patientId': 'x', 'problem': 'Hypertension', 'status': status, 'leadId': lead,
      'leadName': 'Dawit Haile', 'reviewOn': '2020-01-04', 'startedByName': 'Dawit Haile',
      'startedAt': '2026-12-20T07:00:00Z', 'goalsMet': 0,
      'goals': <dynamic>[
        <String, dynamic>{'id': 'g1', 'description': 'Below 140/90', 'targetOn': '2027-03-01', 'status': goal},
      ],
      'steps': <dynamic>[
        <String, dynamic>{'id': 's1', 'kind': 'MONITORING', 'description': 'Check pressure', 'howOften': 'Weekly',
          'byWhom': 'NURSE', 'status': 'ACTIVE',},
      ],
      'entries': <dynamic>[
        <String, dynamic>{'action': 'STARTED', 'subject': 'Hypertension', 'byName': 'Dawit Haile', 'at': '2026-12-20T07:00:00Z'},
      ],
    };

void main() {
  late FakeGateway gateway;
  final SessionUser doctor = person('DOCTOR', <String>['encounter.document', 'encounter.sign']);
  final SessionUser nurse = person('NURSE', <String>['patient.read', 'encounter.document']);

  setUp(() {
    FlutterSecureStorage.setMockInitialValues(<String, String>{});
    gateway = FakeGateway()..answers['GET $plans/p1'] = plan();
  });

  Future<BuildContext> open(WidgetTester tester, SessionUser user) async {
    await tester.binding.setSurfaceSize(const Size(420, 1600));
    addTearDown(() => tester.binding.setSurfaceSize(null));
    await tester.pumpWidget(StaffApp(services: staff(gateway, user)));
    await tester.pumpAndSettle();
    return tester.element(find.byType(NavigationBar));
  }

  Future<void> openPlan(WidgetTester tester, SessionUser user) async {
    final BuildContext context = await open(tester, user);
    if (!context.mounted) return;
    openPlans(context, (id: 'x', name: 'Tigist Mamo')).ignore();
    await tester.pumpAndSettle();
    await tester.tap(find.text('Hypertension'));
    await tester.pumpAndSettle();
  }

  Iterable<Object?> sent(String call) =>
      gateway.sent.where(((String, Object?) c) => c.$1 == call).map(((String, Object?) c) => c.$2);

  test('a review is due from its day on, and only while the plan is active', () {
    final Json p = Json(plan()..['reviewOn'] = '2027-01-04');
    expect(reviewDue(p, now: DateTime(2027, 1, 3, 23)), isFalse);
    expect(reviewDue(p, now: DateTime(2027, 1, 4)), isTrue);
    expect(reviewDue(Json(<String, dynamic>{...p.map, 'status': 'COMPLETED'}), now: DateTime(2027, 2)), isFalse);
    expect(dayText('2027-01-04'), '4 Jan 2027');
  });

  testWidgets('a nurse reports and finishes steps, and is offered nothing else', (WidgetTester tester) async {
    gateway.answers['GET $plans'] = <dynamic>[plan()..['goals'] = 1];
    await openPlan(tester, nurse);
    for (final String no in <String>['Review', 'Take over', 'Stop early', 'Goal met', 'Add a goal', 'Stop']) {
      expect(find.text(no), findsNothing, reason: no);
    }
    await tester.tap(find.text('Step done'));
    await tester.pumpAndSettle();
    expect(sent('POST $plans/p1/steps/s1/settle'), isEmpty);
    await tester.tap(find.text('Step done').last);
    await tester.pumpAndSettle();
    expect(sent('POST $plans/p1/steps/s1/settle').single, <String, dynamic>{'result': 'DONE'});
  });

  testWidgets('progress without an answer keeps the words and says to look first', (WidgetTester tester) async {
    gateway
      ..answers['GET $plans'] = <dynamic>[plan()..['goals'] = 1]
      ..lost.add('POST $plans/p1/progress');
    await openPlan(tester, nurse);
    await tester.tap(find.text('Add progress'));
    await tester.pumpAndSettle();
    await tester.enterText(find.byType(TextField), 'BP 138/86');
    await tester.pump();
    await tester.tap(find.text('Save progress'));
    await tester.pumpAndSettle();
    expect(find.textContaining('may or may not have been sent'), findsOneWidget);
    expect(find.text('BP 138/86'), findsOneWidget);
  });

  testWidgets('the lead completes only when every goal is answered; another doctor takes over', (WidgetTester tester) async {
    gateway.answers['GET $plans'] = <dynamic>[plan()..['goals'] = 1];
    await openPlan(tester, doctor);
    expect(find.text('Stop early'), findsOneWidget);
    expect(find.text('Complete'), findsNothing);
    expect(find.text('Take over'), findsNothing);
    gateway.answers['GET $plans/p1'] = plan(lead: 'u2', goal: 'MET');
    await tester.pageBack();
    await tester.pumpAndSettle();
    await tester.tap(find.text('Hypertension'));
    await tester.pumpAndSettle();
    expect(find.text('Take over'), findsOneWidget);
    expect(find.text('Stop early'), findsNothing);
  });

  testWidgets('outside the care team it asks for a reason of twenty characters', (WidgetTester tester) async {
    gateway
      ..refusals['GET $plans'] = 'Not in the care team'
      ..codes['GET $plans'] = 'CARE_RELATIONSHIP_REQUIRED';
    final BuildContext context = await open(tester, doctor);
    if (!context.mounted) return;
    openPlans(context, (id: 'x', name: 'Tigist Mamo')).ignore();
    await tester.pumpAndSettle();
    expect(find.text('New plan'), findsNothing);
    await tester.tap(find.text('Open in an emergency'));
    await tester.pumpAndSettle();
    await tester.enterText(find.byType(TextField), 'Urgent');
    await tester.pump();
    await tester.tap(find.text('Open in an emergency').last);
    await tester.pumpAndSettle();
    expect(sent('POST /api/v1/care-access/patients/x/break-glass'), isEmpty);
    await tester.enterText(find.byType(TextField), 'Unconscious, no relatives here');
    await tester.pump();
    await tester.tap(find.text('Open in an emergency').last);
    await tester.pumpAndSettle();
    expect(sent('POST /api/v1/care-access/patients/x/break-glass').single,
        <String, dynamic>{'reason': 'Unconscious, no relatives here'},);
  });
}
