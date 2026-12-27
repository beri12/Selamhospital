import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';
import 'package:selam_staff/app.dart';
import 'package:selam_staff/screens/laboratory.dart';
import 'package:selam_staff/staff_api.dart';
import 'package:selam_staff/widgets.dart';

import 'fake_gateway.dart';

void main() {
  const String collection = '/api/v1/lab/collection';
  late FakeGateway gateway;

  setUp(() {
    FlutterSecureStorage.setMockInitialValues(<String, String>{});
    gateway = FakeGateway();
  });

  Future<void> open(WidgetTester tester) async {
    await tester.binding.setSurfaceSize(const Size(420, 1400));
    addTearDown(() => tester.binding.setSurfaceSize(null));
    await tester.pumpWidget(StaffApp(services: staff(gateway, person('NURSE', <String>['lab.collect']))));
    await tester.pumpAndSettle();
    final BuildContext context = tester.element(find.byType(NavigationBar));
    if (!context.mounted) return;
    openPage(
      context,
      'Collect',
      const CollectForm(order: Json(<String, dynamic>{'id': 'o1', 'patientId': 'p1'}), patient: 'Tigist Mamo'),
    ).ignore();
    await tester.pumpAndSettle();
  }

  bool enabled(WidgetTester tester) =>
      tester.widget<FilledButton>(find.widgetWithText(FilledButton, 'Specimen collected')).onPressed != null;
  Iterable<Object?> sent(String path) =>
      gateway.sent.where(((String, Object?) c) => c.$1 == 'POST $path').map(((String, Object?) c) => c.$2);

  testWidgets('a card alone is not enough, and a refusal keeps the form', (WidgetTester tester) async {
    gateway.refusals['POST $collection'] = 'That card belongs to another patient.';
    await open(tester);
    await tester.enterText(find.byType(TextField), 'SLM-7K2Q-9MXD-4');
    await tester.pump();
    expect(enabled(tester), isFalse);
    await tester.tap(find.byType(CheckboxListTile));
    await tester.pump();
    expect(enabled(tester), isTrue);
    await tester.tap(find.text('A relative'));
    await tester.pump();
    expect(enabled(tester), isFalse);
    await tester.tap(find.text('The patient answers'));
    await tester.pump();
    await tester.tap(find.text('Specimen collected'));
    await tester.pumpAndSettle();
    expect(find.text('That card belongs to another patient.'), findsOneWidget);
    expect(sent(collection).single, <String, dynamic>{
      'patientId': 'p1',
      'orderIds': <String>['o1'],
      'identity': <String, dynamic>{
        'nameConfirmed': true, 'confirmedBy': 'PATIENT', 'confirmedByName': null,
        'cardNumber': 'SLM-7K2Q-9MXD-4', 'dateOfBirth': null,
      },
    });
  });

  testWidgets('the reason it was not collected is sent', (WidgetTester tester) async {
    await open(tester);
    await tester.tap(find.text('Could not collect'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Patient declined'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Save'));
    await tester.pumpAndSettle();
    expect(sent('$collection/problems').single,
        <String, dynamic>{'orderIds': <String>['o1'], 'reason': 'DECLINED', 'note': null},);
    expect(find.byType(CollectForm), findsNothing);
  });
}
