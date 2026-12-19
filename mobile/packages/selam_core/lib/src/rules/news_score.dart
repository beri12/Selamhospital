/// The national early warning score, computed on the device.
///
/// It runs here so a nurse sees the escalation threshold while still at the
/// bedside instead of finding out when the server answers. The server computes
/// it again from the stored observations, and that value is the one that
/// triggers the real escalation.
library;

class Observations {
  const Observations({
    required this.respirationRate,
    required this.oxygenSaturation,
    required this.systolicBloodPressure,
    required this.pulse,
    required this.temperatureCelsius,
    this.onSupplementalOxygen = false,
    this.consciousnessAltered = false,
  });

  final int respirationRate;
  final int oxygenSaturation;
  final int systolicBloodPressure;
  final int pulse;
  final double temperatureCelsius;
  final bool onSupplementalOxygen;
  final bool consciousnessAltered;
}

class NewsScore {
  const NewsScore(this.total, this.anySingleParameterIsThree);

  final int total;

  /// A single parameter scoring three needs a review even when the total is
  /// low, which is a rule people forget and the interface should not.
  final bool anySingleParameterIsThree;

  NewsBand get band {
    if (total >= 7) {
      return NewsBand.high;
    }
    if (total >= 5 || anySingleParameterIsThree) {
      return NewsBand.medium;
    }
    if (total >= 1) {
      return NewsBand.low;
    }
    return NewsBand.none;
  }

  String get advice {
    switch (band) {
      case NewsBand.high:
        return 'Escalate to the duty doctor within 30 minutes and start continuous monitoring.';
      case NewsBand.medium:
        return 'Increase observations to hourly and tell the nurse in charge.';
      case NewsBand.low:
        return 'Observations every four to six hours.';
      case NewsBand.none:
        return 'Continue the routine observation schedule.';
    }
  }
}

enum NewsBand { none, low, medium, high }

NewsScore calculateNewsScore(Observations o) {
  final List<int> parts = <int>[
    _respiration(o.respirationRate),
    _saturation(o.oxygenSaturation),
    o.onSupplementalOxygen ? 2 : 0,
    _systolic(o.systolicBloodPressure),
    _pulse(o.pulse),
    _temperature(o.temperatureCelsius),
    o.consciousnessAltered ? 3 : 0,
  ];
  final int total = parts.fold<int>(0, (int sum, int part) => sum + part);
  return NewsScore(total, parts.any((int part) => part == 3));
}

int _respiration(int value) {
  if (value <= 8) return 3;
  if (value <= 11) return 1;
  if (value <= 20) return 0;
  if (value <= 24) return 2;
  return 3;
}

int _saturation(int value) {
  if (value <= 91) return 3;
  if (value <= 93) return 2;
  if (value <= 95) return 1;
  return 0;
}

int _systolic(int value) {
  if (value <= 90) return 3;
  if (value <= 100) return 2;
  if (value <= 110) return 1;
  if (value <= 219) return 0;
  return 3;
}

int _pulse(int value) {
  if (value <= 40) return 3;
  if (value <= 50) return 1;
  if (value <= 90) return 0;
  if (value <= 110) return 1;
  if (value <= 130) return 2;
  return 3;
}

int _temperature(double value) {
  if (value <= 35.0) return 3;
  if (value <= 36.0) return 1;
  if (value <= 38.0) return 0;
  if (value <= 39.0) return 1;
  return 2;
}
