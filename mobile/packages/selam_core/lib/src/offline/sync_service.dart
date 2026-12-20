import 'dart:async';

import '../api/api_client.dart';
import '../api/api_exception.dart';
import 'outbox.dart';
import 'outbox_entry.dart';

/// Drains the outbox when the device has a connection again.
///
/// It is deliberately dull. All the judgement about ordering and retries lives
/// in the Outbox, and all the judgement about conflicts lives on the server.
class SyncService {
  SyncService({
    required Outbox outbox,
    required Stream<bool> connectivity,
    Duration every = const Duration(minutes: 2),
  }) : _outbox = outbox {
    _subscription = connectivity.listen((bool online) {
      if (online) {
        unawaited(_outbox.drain());
      }
    });
    _timer = Timer.periodic(every, (_) => unawaited(_outbox.drain()));
  }

  final Outbox _outbox;
  late final StreamSubscription<bool> _subscription;
  late final Timer _timer;

  /// The sender the Outbox calls.
  ///
  /// The body is sent as it was queued, with the idempotency key the form
  /// made: the server answers a repeat of the same key with the record it
  /// already made, so a send whose answer was lost is accepted the second time.
  ///
  /// Being signed out, or the service being down, is not a refusal: the entry
  /// waits. Only the service saying no on the merits is.
  static OutboxSender senderFor(ApiClient api) {
    return (OutboxEntry entry) async {
      try {
        await api.post<void>(entry.path, entry.body, (_) {});
        return OutboxResult.accepted;
      } on OfflineException {
        return OutboxResult.offline;
      } on ApiException catch (e) {
        if (e.statusCode == 401 || e.statusCode == 429 || e.statusCode >= 500 || e.statusCode == 0) {
          return OutboxResult.offline;
        }
        return OutboxResult.refused(e.error.message);
      }
    };
  }

  Future<void> dispose() async {
    _timer.cancel();
    await _subscription.cancel();
  }
}
