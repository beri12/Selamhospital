import 'package:flutter_test/flutter_test.dart';
import 'package:selam_manage/features/overview/branch_metrics.dart';

BranchMetrics _at(int occupancy) => BranchMetrics(
      facilityId: 'f1',
      facilityName: 'Bole',
      occupancyPercent: occupancy,
      waitingNow: 12,
      medianWaitMinutes: 22,
      revenueTodayEtb: 48200,
      claimsPending: 7,
      stockoutRisks: 2,
    );

void main() {
  test('occupancy bands break at eighty and ninety', () {
    expect(_at(79).band, OccupancyBand.comfortable);
    expect(_at(80).band, OccupancyBand.stretched);
    expect(_at(89).band, OccupancyBand.stretched);
    expect(_at(90).band, OccupancyBand.critical);
    expect(_at(104).band, OccupancyBand.critical);
  });
}
