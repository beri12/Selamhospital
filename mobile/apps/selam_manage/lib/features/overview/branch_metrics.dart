/// What a manager sees, and the one thing this application may never hold.
///
/// Every field here is an aggregate over a facility. There is no patient
/// identifier, no name and no diagnosis, because a lost phone belonging to a
/// regional manager must not be a clinical data breach. The server enforces the
/// same shape; this type is the client side statement of it.
class BranchMetrics {
  const BranchMetrics({
    required this.facilityId,
    required this.facilityName,
    required this.occupancyPercent,
    required this.waitingNow,
    required this.medianWaitMinutes,
    required this.revenueTodayEtb,
    required this.claimsPending,
    required this.stockoutRisks,
  });

  final String facilityId;
  final String facilityName;
  final int occupancyPercent;
  final int waitingNow;
  final int medianWaitMinutes;
  final double revenueTodayEtb;
  final int claimsPending;
  final int stockoutRisks;

  /// The colour band a tile uses. Occupancy above ninety is the point at which
  /// a ward starts boarding patients in corridors, so that is the threshold,
  /// not a round number chosen for the chart.
  OccupancyBand get band {
    if (occupancyPercent >= 90) return OccupancyBand.critical;
    if (occupancyPercent >= 80) return OccupancyBand.stretched;
    return OccupancyBand.comfortable;
  }
}

enum OccupancyBand { comfortable, stretched, critical }
