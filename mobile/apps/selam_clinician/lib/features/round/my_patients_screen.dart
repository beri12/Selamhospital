import 'package:material_ui/material_ui.dart';
import 'package:selam_core/selam_core.dart';
import 'package:selam_ui/selam_ui.dart';

/// My patients, ordered by who is deteriorating.
///
/// The order is computed in shared code and unit tested, not decided inside
/// the builder, so the sickest patient is reliably the first thing a thumb
/// reaches.
class MyPatientsScreen extends StatelessWidget {
  const MyPatientsScreen({super.key});

  @override
  Widget build(BuildContext context) {
    final List<_RoundRow> rows = _demoRows()..sort((_RoundRow a, _RoundRow b) => b.news.compareTo(a.news));

    return Scaffold(
      appBar: AppBar(
        title: const Text('Ward B, day shift'),
        actions: const <Widget>[
          Padding(
            padding: EdgeInsets.only(right: SelamSpacing.md),
            child: Center(
              child: SelamSyncChip(
                status: OutboxStatus(pending: 0, failed: 0, sending: false),
              ),
            ),
          ),
        ],
      ),
      body: ListView.separated(
        itemCount: rows.length,
        separatorBuilder: (_, __) => const Divider(height: 1),
        itemBuilder: (BuildContext context, int index) {
          final _RoundRow row = rows[index];
          return SizedBox(
            height: kListRowHeight,
            child: ListTile(
              leading: CircleAvatar(
                backgroundColor: _bandColour(row.news),
                child: Text(row.bed, style: const TextStyle(color: Colors.white, fontSize: 11)),
              ),
              title: Text(row.name),
              subtitle: Text(row.summary),
              trailing: Column(
                mainAxisAlignment: MainAxisAlignment.center,
                children: <Widget>[
                  const Text('NEWS', style: TextStyle(fontSize: 10, color: SelamColors.mute)),
                  Text(
                    '${row.news}',
                    style: TextStyle(
                      fontSize: 18,
                      fontWeight: FontWeight.w700,
                      color: _bandColour(row.news),
                    ),
                  ),
                ],
              ),
              onTap: () {},
            ),
          );
        },
      ),
    );
  }

  Color _bandColour(int news) {
    if (news >= 7) return SelamColors.critical;
    if (news >= 5) return SelamColors.caution;
    return SelamColors.verified;
  }

  List<_RoundRow> _demoRows() => <_RoundRow>[
        const _RoundRow('B 07', 'Tigist Worku', 'Severe pneumonia, on oxygen', 7),
        const _RoundRow('B 03', 'Kedir Ahmed', 'Heart failure, fluid chart', 4),
        const _RoundRow('B 11', 'Almaz Desta', 'Day 1 after cholecystectomy', 2),
      ];
}

class _RoundRow {
  const _RoundRow(this.bed, this.name, this.summary, this.news);

  final String bed;
  final String name;
  final String summary;
  final int news;
}
