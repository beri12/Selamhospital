import 'package:material_ui/material_ui.dart';
import 'package:selam_core/selam_core.dart';

import '../theme/selam_colors.dart';

/// Local, syncing, synced or failed. It sits in the app bar of every screen
/// that commits a clinical or financial transaction, so a user never has to
/// guess whether their work has left the building.
class SelamSyncChip extends StatelessWidget {
  const SelamSyncChip({required this.status, super.key});

  final OutboxStatus status;

  @override
  Widget build(BuildContext context) {
    final (String label, Color fg, Color bg) = switch (status.state) {
      SyncState.synced => ('Synced', const Color(0xFF145C32), SelamColors.verifiedSoft),
      SyncState.local => ('Local only, ${status.pending}', const Color(0xFF1F4A5C), SelamColors.infoSoft),
      SyncState.syncing => ('Syncing ${status.pending}', const Color(0xFF8A4A12), SelamColors.cautionSoft),
      SyncState.failed => ('Failed ${status.failed}', const Color(0xFF8E1D17), SelamColors.criticalSoft),
    };

    return Semantics(
      liveRegion: true,
      label: 'Synchronisation state, $label',
      child: Container(
        padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 6),
        decoration: BoxDecoration(color: bg, borderRadius: BorderRadius.circular(999)),
        child: Row(
          mainAxisSize: MainAxisSize.min,
          children: <Widget>[
            Container(
              width: 8,
              height: 8,
              decoration: BoxDecoration(color: fg, shape: BoxShape.circle),
            ),
            const SizedBox(width: 7),
            Text(label, style: TextStyle(color: fg, fontSize: 12, fontWeight: FontWeight.w700)),
          ],
        ),
      ),
    );
  }
}
