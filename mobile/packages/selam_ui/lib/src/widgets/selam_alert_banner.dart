import 'dart:async';

import 'package:material_ui/material_ui.dart';
import 'package:flutter/semantics.dart';

import '../theme/selam_colors.dart';
import '../theme/selam_spacing.dart';

/// A clinical alert. It is acknowledged, never dismissed on a timer, and it
/// announces itself to a screen reader when it appears.
class SelamAlertBanner extends StatefulWidget {
  const SelamAlertBanner({
    required this.title,
    required this.body,
    required this.onAcknowledge,
    this.acknowledgeLabel = 'Acknowledge',
    super.key,
  });

  final String title;
  final String body;

  /// Required, not optional. An alert with nothing to acknowledge is a toast,
  /// and a toast is not good enough for a panic value.
  final VoidCallback onAcknowledge;
  final String acknowledgeLabel;

  @override
  State<SelamAlertBanner> createState() => _SelamAlertBannerState();
}

class _SelamAlertBannerState extends State<SelamAlertBanner> {
  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addPostFrameCallback((_) {
      unawaited(SemanticsService.sendAnnouncement(
        View.of(context),
        '${widget.title}. ${widget.body}',
        Directionality.of(context),
      ),);
    });
  }

  @override
  Widget build(BuildContext context) {
    return Semantics(
      liveRegion: true,
      child: Container(
        padding: const EdgeInsets.all(SelamSpacing.md),
        decoration: BoxDecoration(
          color: SelamColors.criticalSoft,
          border: const Border(left: BorderSide(color: SelamColors.critical, width: 4)),
          borderRadius: BorderRadius.circular(SelamRadius.card),
        ),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: <Widget>[
            Row(
              children: <Widget>[
                const Icon(Icons.warning_amber_rounded, color: SelamColors.critical, size: 20),
                const SizedBox(width: SelamSpacing.sm),
                Expanded(
                  child: Text(
                    widget.title,
                    style: const TextStyle(
                      color: Color(0xFF8E1D17),
                      fontWeight: FontWeight.w700,
                      fontSize: 15,
                    ),
                  ),
                ),
              ],
            ),
            const SizedBox(height: SelamSpacing.sm),
            Text(widget.body, style: const TextStyle(color: Color(0xFF6E2A24), height: 1.5)),
            const SizedBox(height: SelamSpacing.md),
            FilledButton(
              style: FilledButton.styleFrom(backgroundColor: SelamColors.critical),
              onPressed: widget.onAcknowledge,
              child: Text(widget.acknowledgeLabel),
            ),
          ],
        ),
      ),
    );
  }
}
