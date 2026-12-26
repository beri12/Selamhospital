/// Spacing, radius and target sizes.
///
/// A raw number in a widget file is a review comment. The analyser is
/// configured to flag an EdgeInsets built from anything but these.
abstract final class SelamSpacing {
  static const double xs = 4;
  static const double sm = 8;
  static const double md = 16;
  static const double lg = 24;
  static const double xl = 32;
  static const double xxl = 48;
}

abstract final class SelamRadius {
  static const double field = 14;
  static const double button = 999;
  static const double card = 24;

  /// A panel inside a card, such as the vital signs strip.
  static const double panel = 18;
  static const double pill = 999;
}

/// Never smaller, including a trailing action in a dense list. A nurse wearing
/// gloves is the design constraint.
const double kMinTouchTarget = 48;

/// Fixed row height, so a skeleton list does not jump when the data lands.
const double kListRowHeight = 72;
