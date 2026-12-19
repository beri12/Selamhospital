import 'package:flutter_test/flutter_test.dart';
import 'package:selam_core/selam_core.dart';

void main() {
  group('early warning score', () {
    test('a well patient scores zero and stays on the routine schedule', () {
      const Observations o = Observations(
        respirationRate: 16,
        oxygenSaturation: 98,
        systolicBloodPressure: 120,
        pulse: 72,
        temperatureCelsius: 36.7,
      );

      final NewsScore score = calculateNewsScore(o);

      expect(score.total, 0);
      expect(score.band, NewsBand.none);
    });

    test('the deteriorating patient on the ward board reaches the escalation band', () {
      const Observations o = Observations(
        respirationRate: 26,
        oxygenSaturation: 91,
        systolicBloodPressure: 104,
        pulse: 118,
        temperatureCelsius: 38.9,
        onSupplementalOxygen: true,
      );

      final NewsScore score = calculateNewsScore(o);

      expect(score.total, greaterThanOrEqualTo(7));
      expect(score.band, NewsBand.high);
      expect(score.advice, contains('30 minutes'));
    });

    test('a single parameter scoring three lifts the band even when the total is low', () {
      const Observations o = Observations(
        respirationRate: 16,
        oxygenSaturation: 91, // scores 3 on its own
        systolicBloodPressure: 120,
        pulse: 72,
        temperatureCelsius: 36.8,
      );

      final NewsScore score = calculateNewsScore(o);

      expect(score.total, 3);
      expect(score.anySingleParameterIsThree, isTrue);
      expect(score.band, NewsBand.medium);
    });

    test('supplemental oxygen adds two, which is easy to forget by hand', () {
      const Observations base = Observations(
        respirationRate: 16,
        oxygenSaturation: 97,
        systolicBloodPressure: 120,
        pulse: 72,
        temperatureCelsius: 36.7,
      );
      const Observations onOxygen = Observations(
        respirationRate: 16,
        oxygenSaturation: 97,
        systolicBloodPressure: 120,
        pulse: 72,
        temperatureCelsius: 36.7,
        onSupplementalOxygen: true,
      );

      expect(calculateNewsScore(base).total, 0);
      expect(calculateNewsScore(onOxygen).total, 2);
    });
  });
}
