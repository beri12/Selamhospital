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
    required ApiClient api,
    required Outbox outbox,
    required Stream<bool> connectivity,
  })  : _api = api,
        _outbox = outbox {
    _subscription = connectivity.listen((bool online) {
      if (online) {
        unawaited(_outbox.drain());
      }
    });
    _timer = Timer.periodic(const Duration(minutes: 2), (_) => unawaited(_outbox.drain()));
  }

  final ApiClient _api;
  final Outbox _outbox;
  late final StreamSubscription<bool> _subscription;
  late final Timer _timer;

  /// The sender the Outbox calls. A 409 that says the server already has this
  /// idempotency key counts as accepted, because it means an earlier attempt
  /// got through before the connection dropped.
  static OutboxSender senderFor(ApiClient api) {
    return (OutboxEntry entry) async {
      try {
        await api.post<void>(
          entry.path,
          <String, dynamic>{...entry.body, 'occurredAt': entry.createdAt.toUtc().toIso8601String()},
          (_) {},
          idempotencyKey: entry.idempotencyKey,
        );
        return OutboxResult.accepted;
      } on OfflineException {
        return OutboxResult.offline;
      } on ApiException catch (e) {
        if (e.error.code == 'ALREADY_PROCESSED') {
          return OutboxResult.accepted;
        }
        if (e.statusCode >= 500) {
          return OutboxResult.offline;
        }
        return OutboxResult.rejected;
      }
    };
  }

  Future<void> dispose() async {
    _timer.cancel();
    await _subscription.cancel();
  }
}
