import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';
import 'package:selam_core/selam_core.dart';
import 'package:selam_staff/app.dart';
import 'package:selam_staff/services.dart';

import 'fake_gateway.dart';

const String conversations = '/api/v1/messages/conversations';

Map<String, dynamic> message(int seq, String sender, String body) => <String, dynamic>{
      'id': 'm$seq', 'seq': seq, 'senderId': sender, 'senderName': sender, 'body': body, 'patientId': null,
      'sentAt': '2026-12-20T07:00:00Z',
    };

Map<String, dynamic> conversation({int unread = 1, int readByHana = 0}) => <String, dynamic>{
      'id': 'c1', 'subject': null, 'direct': true, 'unread': unread, 'lastMessageAt': '2026-12-20T07:00:00Z',
      'participants': <dynamic>[
        <String, dynamic>{'id': 'u1', 'fullName': 'Almaz Bekele', 'roles': <String>['NURSE'], 'working': true, 'lastReadSeq': 0},
        <String, dynamic>{'id': 'u2', 'fullName': 'Hana Girma', 'roles': <String>['DOCTOR'], 'working': true, 'lastReadSeq': readByHana},
      ],
      'lastMessage': message(1, 'u2', 'Is bed 4 ready?'),
    };

Map<String, dynamic> task(String id, Map<String, dynamic> extra) => <String, dynamic>{
      'id': id, 'title': 'Task $id', 'details': null, 'priority': 'ROUTINE', 'dueAt': null, 'patientId': null,
      'assigneeId': null, 'assigneeName': null, 'assigneeRole': null, 'status': 'OPEN', 'createdBy': 'u2',
      'createdByName': 'Hana Girma', 'createdAt': '2026-12-20T07:00:00Z', ...extra,
    };

void main() {
  late FakeGateway gateway;
  final SessionUser auditor = person('AUDITOR', <String>['audit.read']);

  setUp(() {
    FlutterSecureStorage.setMockInitialValues(<String, String>{});
    gateway = FakeGateway()
      ..answers['GET $conversations'] = <dynamic>[conversation()]
      ..answers['GET $conversations/c1'] = conversation()
      ..answers['GET $conversations/c1/messages'] = <dynamic>[message(1, 'u2', 'Is bed 4 ready?')];
  });

  Future<StaffServices> open(WidgetTester tester, SessionUser user) async {
    final StaffServices s = staff(gateway, user);
    await tester.binding.setSurfaceSize(const Size(360, 760));
    addTearDown(() => tester.binding.setSurfaceSize(null));
    await tester.pumpWidget(StaffApp(services: s));
    await tester.pumpAndSettle();
    return s;
  }

  Iterable<Object?> sent(String call) =>
      gateway.sent.where(((String, Object?) c) => c.$1 == call).map(((String, Object?) c) => c.$2);

  testWidgets('counts what is unread, and opening a conversation marks it read', (WidgetTester tester) async {
    await open(tester, auditor);
    expect(find.descendant(of: find.byType(Badge), matching: find.text('1')), findsOneWidget);
    expect(find.text('1 unread'), findsOneWidget);
    await tester.tap(find.text('Hana Girma'));
    await tester.pumpAndSettle();
    expect(find.text('Is bed 4 ready?'), findsOneWidget);
    expect(sent('POST $conversations/c1/read').first, <String, dynamic>{'upTo': 1});
  });

  testWidgets('a message without an answer is kept, and one that did arrive is not offered twice',
      (WidgetTester tester) async {
    gateway.lost.add('POST $conversations/c1/messages');
    await open(tester, auditor);
    await tester.tap(find.text('Hana Girma'));
    await tester.pumpAndSettle();
    await tester.enterText(find.byType(TextField), 'Yes, ready');
    await tester.tap(find.byTooltip('Send'));
    await tester.pumpAndSettle();
    expect(find.textContaining('Not confirmed as sent'), findsOneWidget);
    expect(find.widgetWithText(TextField, 'Yes, ready'), findsOneWidget);

    gateway.answers['GET $conversations/c1/messages'] = <dynamic>[message(2, 'u1', 'Yes, ready')];
    await tester.tap(find.byTooltip('Send'));
    await tester.pumpAndSettle();
    expect(find.textContaining('Not confirmed as sent'), findsNothing);
    expect(find.widgetWithText(TextField, 'Yes, ready'), findsNothing);
    expect(find.text('Yes, ready'), findsOneWidget);
    expect(find.text('Sent, not read yet'), findsOneWidget);
  });

  testWidgets('the next person on the phone sees nothing of the last one\'s', (WidgetTester tester) async {
    final StaffServices s = await open(tester, auditor);
    await tester.tap(find.text('Hana Girma'));
    await tester.pumpAndSettle();
    s.user.value = null;
    await tester.pumpAndSettle();
    expect(find.text('Is bed 4 ready?'), findsNothing);
    expect(s.work.conversations, isNull);
    expect(s.work.unread, 0);
  });

  testWidgets('writes to a group only with a subject', (WidgetTester tester) async {
    gateway.answers['GET /api/v1/colleagues'] = <dynamic>[
      <String, dynamic>{'id': 'u2', 'fullName': 'Hana Girma', 'roles': <String>['DOCTOR']},
      <String, dynamic>{'id': 'u3', 'fullName': 'Kebede Alemu', 'roles': <String>['LAB_TECHNICIAN']},
    ];
    gateway.answers['POST $conversations'] = conversation(unread: 0);
    await open(tester, auditor);
    await tester.tap(find.text('New message'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Choose colleagues'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Hana Girma'));
    await tester.tap(find.text('Kebede Alemu'));
    await tester.pump();
    await tester.tap(find.text('Choose 2 people'));
    await tester.pumpAndSettle();
    await tester.enterText(find.widgetWithText(TextField, 'Message'), 'Ward round at 9');
    await tester.pump();
    final Finder send = find.widgetWithText(FilledButton, 'Send');
    expect(tester.widget<FilledButton>(send).enabled, isFalse);
    await tester.enterText(find.widgetWithText(TextField, 'Subject of the group'), 'Rounds');
    await tester.pump();
    await tester.tap(send);
    await tester.pumpAndSettle();
    expect(sent('POST $conversations').single, <String, dynamic>{
      'participantIds': <String>['u2', 'u3'], 'subject': 'Rounds', 'body': 'Ward round at 9', 'patientId': null,
    });
    expect(find.text('Is bed 4 ready?'), findsOneWidget);
  });

  testWidgets('offers each step only to the person who may take it', (WidgetTester tester) async {
    gateway.answers['GET /api/v1/tasks'] = <dynamic>[
      task('role', <String, dynamic>{'assigneeRole': 'AUDITOR', 'dueAt': '2020-01-01T08:00:00Z'}),
      task('other', <String, dynamic>{'assigneeRole': 'NURSE'}),
      task('mine', <String, dynamic>{'assigneeId': 'u1', 'assigneeName': 'Almaz Bekele'}),
      task('given', <String, dynamic>{'assigneeId': 'u2', 'assigneeName': 'Hana Girma', 'createdBy': 'u1'}),
    ];
    await open(tester, auditor);
    await tester.binding.setSurfaceSize(const Size(420, 1800));
    await tester.tap(find.text('Tasks'));
    await tester.pumpAndSettle();
    expect(find.text('Take'), findsOneWidget);
    expect(find.text('Mark as done'), findsOneWidget);
    expect(find.text('Hand over'), findsNWidgets(2));
    expect(find.text('Cancel task'), findsOneWidget);
    expect(find.text('Overdue'), findsOneWidget);
  });

  testWidgets('opens on the role\'s tasks when the person has none of their own', (WidgetTester tester) async {
    gateway.answers['GET /api/v1/tasks?view=mine'] = <dynamic>[];
    gateway.answers['GET /api/v1/tasks?view=team'] = <dynamic>[
      task('shared', <String, dynamic>{'assigneeRole': 'AUDITOR'}),
    ];
    await open(tester, auditor);
    await tester.tap(find.text('Tasks'));
    await tester.pumpAndSettle();
    expect(find.text('For my role (1)'), findsOneWidget);
    expect(find.text('Task shared'), findsOneWidget);
  });

  testWidgets('someone else was quicker: says so, and reads the list again', (WidgetTester tester) async {
    gateway.answers['GET /api/v1/tasks'] = <dynamic>[task('t1', <String, dynamic>{'assigneeRole': 'AUDITOR'})];
    gateway.refusals['POST /api/v1/tasks/t1/take'] = 'Hana Girma already has this task.';
    await open(tester, auditor);
    await tester.tap(find.text('Tasks'));
    await tester.pumpAndSettle();
    gateway.answers['GET /api/v1/tasks'] = <dynamic>[];
    await tester.tap(find.text('Take'));
    await tester.pumpAndSettle();
    expect(find.text('Hana Girma already has this task.'), findsOneWidget);
    expect(find.text('Task t1'), findsNothing);
  });
}
