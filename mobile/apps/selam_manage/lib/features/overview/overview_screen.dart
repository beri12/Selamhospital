import 'package:material_ui/material_ui.dart';
import 'package:selam_ui/selam_ui.dart';

import 'branch_metrics.dart';

/// Group overview. Tap a branch to drill into it.
class OverviewScreen extends StatelessWidget {
  const OverviewScreen({super.key, this.branches = const <BranchMetrics>[]});

  final List<BranchMetrics> branches;

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(title: const Text('Group overview')),
      body: ListView.separated(
        padding: const EdgeInsets.all(SelamSpacing.md),
        itemCount: branches.length,
        separatorBuilder: (_, __) => const SizedBox(height: SelamSpacing.sm),
        itemBuilder: (BuildContext context, int index) {
          final BranchMetrics b = branches[index];
          return Card(
            child: ListTile(
              contentPadding: const EdgeInsets.all(SelamSpacing.md),
              title: Text(b.facilityName),
              subtitle: Text('${b.waitingNow} waiting, median ${b.medianWaitMinutes} min'),
              trailing: SelamStatusChip(
                label: '${b.occupancyPercent}%',
                tone: switch (b.band) {
                  OccupancyBand.critical => StatusTone.critical,
                  OccupancyBand.stretched => StatusTone.caution,
                  OccupancyBand.comfortable => StatusTone.success,
                },
              ),
              onTap: () {},
            ),
          );
        },
      ),
    );
  }
}
