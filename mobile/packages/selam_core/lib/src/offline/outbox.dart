import 'dart:async';

import 'package:uuid/uuid.dart';

import 'outbox_entry.dart';

/// Where outbox entries are kept between launches.
///
/// The production implementation is Drift over encrypted SQLite. The interface
/// exists so the queue can be tested without a database.
abstract class OutboxStore {
  Future<List<OutboxEntry>> pending();
  Future<void> put(OutboxEntry entry);
  Future<void> remove(String id);
  Future<int> nextSequence();
}

/// What the sender does with one entry.
typedef OutboxSender = Future<OutboxResult> Function(OutboxEntry entry);

enum OutboxResult {
  /// The server accepted it, or told us it had already accepted it.
  accepted,

  /// Could not reach the server. Keep the entry and try again later.
  offline,

  /// The server rejected it on its merits. Retrying will not help, so this
  /// needs a person.
  rejected,
}

/// The write path for every Selam application.
///
/// A screen never calls the API directly for a write. It enqueues, and the
/// queue is the single place that knows about ordering, retries and
/// idempotency. That is what makes offline the normal path rather than a
/// special case bolted on at the end.
class Outbox {
  Outbox({required OutboxStore store, required OutboxSender sender})
      : _store = store,
        _sender = sender;

  static const Uuid _uuid = Uuid();

  final OutboxStore _store;
  final OutboxSender _sender;
  final StreamController<OutboxStatus> _status = StreamController<OutboxStatus>.broadcast();

  bool _draining = false;

  Stream<OutboxStatus> get status => _status.stream;

  /// Call this when the form opens, not when the user taps save. The key has to
  /// survive a crash between the two.
  static String newIdempotencyKey() => _uuid.v4();

  Future<OutboxEntry> enqueue({
    required String method,
    required String path,
    required Map<String, dynamic> body,
    required String idempotencyKey,
    DateTime? occurredAt,
    String? dependsOn,
  }) async {
    final OutboxEntry entry = OutboxEntry(
      id: _uuid.v4(),
      idempotencyKey: idempotencyKey,
      method: method,
      path: path,
      body: body,
      createdAt: occurredAt ?? DateTime.now(),
      sequence: await _store.nextSequence(),
      dependsOn: dependsOn,
    );
    await _store.put(entry);
    await _publish();
    return entry;
  }

  /// Sends in sequence and stops at the first entry that cannot go.
  ///
  /// Stopping matters: if a registration cannot reach the server, the encounter
  /// that refers to it must not be sent either, or the server will reject it
  /// for a patient it has never heard of.
  Future<void> drain() async {
    if (_draining) {
      return;
    }
    _draining = true;
    try {
      final List<OutboxEntry> queue = await _store.pending()
        ..sort((OutboxEntry a, OutboxEntry b) => a.sequence.compareTo(b.sequence));

      for (final OutboxEntry entry in queue) {
        if (entry.needsReconciliation) {
          break;
        }
        await _store.put(entry.copyWith(state: OutboxState.sending));
        await _publish();

        final OutboxResult result = await _sender(entry);
        switch (result) {
          case OutboxResult.accepted:
            await _store.remove(entry.id);
          case OutboxResult.offline:
            await _store.put(entry.copyWith(
              state: OutboxState.queued,
              attempts: entry.attempts + 1,
            ),);
            await _publish();
            return;
          case OutboxResult.rejected:
            await _store.put(entry.copyWith(
              state: OutboxState.failed,
              attempts: entry.attempts + 1,
              lastError: 'Rejected by the server. It needs a person to look at it.',
            ),);
            await _publish();
            return;
        }
        await _publish();
      }
    } finally {
      _draining = false;
    }
  }

  Future<void> _publish() async {
    final List<OutboxEntry> pending = await _store.pending();
    final int failed = pending.where((OutboxEntry e) => e.state == OutboxState.failed).length;
    _status.add(
      OutboxStatus(
        pending: pending.length - failed,
        failed: failed,
        sending: _draining,
      ),
    );
  }

  Future<void> dispose() async => _status.close();
}

/// What the sync chip in the header shows.
class OutboxStatus {
  const OutboxStatus({required this.pending, required this.failed, required this.sending});

  final int pending;
  final int failed;
  final bool sending;

  SyncState get state {
    if (failed > 0) {
      return SyncState.failed;
    }
    if (pending == 0) {
      return SyncState.synced;
    }
    return sending ? SyncState.syncing : SyncState.local;
  }
}

enum SyncState { synced, local, syncing, failed }
