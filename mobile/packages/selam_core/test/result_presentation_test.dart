import 'package:flutter_test/flutter_test.dart';
import 'package:selam_core/selam_core.dart';

ResultSummary _result(ResultState state, {String? value}) => ResultSummary(
      id: 'r1',
      name: 'Urea and electrolytes',
      reportedAt: DateTime(2026, 12, 9, 11, 4),
      state: state,
      value: value,
    );

void main() {
  group('showing a result to a patient', () {
    test('a result that needs a conversation never shows a number', () {
      final ResultPresentation p = presentResult(_result(ResultState.contactYourDoctor));

      expect(p.showsValue, isFalse);
      expect(p.tone, ResultTone.urgent);
      expect(p.body, contains('doctor'));
    });

    test('a report still being written says so rather than showing nothing', () {
      final ResultPresentation p = presentResult(_result(ResultState.reporting));

      expect(p.badge, 'Being reported');
      expect(p.showsValue, isFalse);
    });

    test('an ordinary released result shows its value', () {
      final ResultPresentation p = presentResult(_result(ResultState.ready, value: '10.2'));

      expect(p.showsValue, isTrue);
      expect(p.tone, ResultTone.ready);
    });

    test('the server leaves the value out for a critical result, so the client cannot leak it', () {
      final ResultSummary fromServer = ResultSummary.fromJson(const <String, dynamic>{
        'id': 'r1',
        'name': 'Serum potassium',
        'reportedAt': '2026-12-09T11:04:00Z',
        'state': 'CONTACT_YOUR_DOCTOR',
      });

      expect(fromServer.value, isNull);
      expect(presentResult(fromServer).showsValue, isFalse);
    });
  });
}
