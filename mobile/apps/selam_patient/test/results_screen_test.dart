import 'package:material_ui/material_ui.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:selam_core/selam_core.dart';
import 'package:selam_patient/features/results/results_screen.dart';
import 'package:selam_ui/selam_ui.dart';

Widget _wrap(Widget child) => MaterialApp(theme: SelamTheme.light(), home: child);

void main() {
  testWidgets('a critical result shows the call banner and no number', (WidgetTester tester) async {
    await tester.pumpWidget(_wrap(ResultsScreen(
      results: <ResultSummary>[
        ResultSummary(
          id: '1',
          name: 'Serum potassium',
          reportedAt: DateTime(2026, 12, 9),
          state: ResultState.contactYourDoctor,
        ),
      ],
    ),),);
    await tester.pump();

    expect(find.text('Call the hospital'), findsOneWidget);
    expect(find.textContaining('6.8'), findsNothing);
  });

  testWidgets('an ordinary released result shows its value and range', (WidgetTester tester) async {
    await tester.pumpWidget(_wrap(ResultsScreen(
      results: <ResultSummary>[
        ResultSummary(
          id: '2',
          name: 'Haemoglobin',
          reportedAt: DateTime(2026, 12, 9),
          state: ResultState.ready,
          value: '10.2',
          unit: 'g/dL',
          referenceRange: '12.0 to 15.5',
        ),
      ],
    ),),);
    await tester.pump();

    expect(find.text('10.2 g/dL'), findsOneWidget);
    expect(find.textContaining('12.0 to 15.5'), findsOneWidget);
  });

  testWidgets('the layout holds at a text scale of 2.0', (WidgetTester tester) async {
    tester.view.physicalSize = const Size(360, 640);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.resetPhysicalSize);

    await tester.pumpWidget(MediaQuery(
      data: const MediaQueryData(textScaler: TextScaler.linear(2.0)),
      child: _wrap(ResultsScreen(
        results: <ResultSummary>[
          ResultSummary(
            id: '3',
            name: 'Full blood count',
            reportedAt: DateTime(2026, 12, 9),
            state: ResultState.ready,
            value: '4.8',
            unit: 'x10^9/L',
          ),
        ],
      ),),
    ),);
    await tester.pump();

    expect(tester.takeException(), isNull);
  });
}
