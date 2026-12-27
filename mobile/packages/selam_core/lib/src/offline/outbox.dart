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

enum OutboxOutcome { accepted, offline, rejected }

/// The answer for one entry.
final class OutboxResult {
  const OutboxResult._(this.outcome, [this.reason]);

  /// The server refused it on its merits, in its own words.
  const OutboxResult.refused(String reason) : this._(OutboxOutcome.rejected, reason);

  /// The server accepted it, or told us it had already accepted it.
  static const OutboxResult accepted = OutboxResult._(OutboxOutcome.accepted);

  /// Could not reach the server, or could not act for this user yet. Keep the
  /// entry and try again later.
  static const OutboxResult offline = OutboxResult._(OutboxOutcome.offline);

  /// The server rejected it on its merits. Retrying will not help, so this
  /// needs a person.
  static const OutboxResult rejected = OutboxResult._(OutboxOutcome.rejected);

  final OutboxOutcome outcome;
  final String? reason;
}

/// The write path for every Selam application.
///
/// A screen never calls the API directly for a write. It enqueues, and the
/// queue is the single place that knows about ordering, retries and
/// idempotency. That is what makes offline the normal path rather than a
/// special case bolted on at the end.
class Outbox {
  /// [currentUser] gives the id of whoever is signed in. With it, an entry
  /// waits until the person who recorded it is the one signed in.
  Outbox({required OutboxStore store, required OutboxSender sender, Future<String?> Function()? currentUser})
      : _store = store,
        _sender = sender,
        _currentUser = currentUser;

  static const Uuid _uuid = Uuid();

  final OutboxStore _store;
  final OutboxSender _sender;
  final Future<String?> Function()? _currentUser;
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
    String? label,
    String? subjectId,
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
      label: label,
      subjectId: subjectId,
      recordedBy: await _currentUser?.call(),
    );
    await _store.put(entry);
    await _publish();
    return entry;
  }

  /// Sends in sequence and stops at the first entry that cannot reach the
  /// server.
  ///
  /// Stopping matters: if a registration cannot reach the server, the encounter
  /// that refers to it must not be sent either, or the server will reject it
  /// for a patient it has never heard of.
  ///
  /// An entry the server refused is not sent again: it waits for a person, and
  /// so does anything that depends on it. Entries that do not depend on it
  /// still go, because one refused dose must not hold back every other
  /// patient's record.
  Future<void> drain() async {
    if (_draining) {
      return;
    }
    _draining = true;
    try {
      final List<OutboxEntry> queue = await _store.pending()
        ..sort((OutboxEntry a, OutboxEntry b) => a.sequence.compareTo(b.sequence));
      final Set<String> held = <String>{};

      for (final OutboxEntry entry in queue) {
        if (entry.state == OutboxState.failed || (entry.dependsOn != null && held.contains(entry.dependsOn))) {
          held.add(entry.id);
          continue;
        }
        // Asked for each entry: someone else may sign in while this runs.
        if (_currentUser != null && entry.recordedBy != null && entry.recordedBy != await _currentUser()) {
          held.add(entry.id);
          continue;
        }
        await _store.put(entry.copyWith(state: OutboxState.sending));
        await _publish();

        final OutboxResult result = await _sender(entry);
        switch (result.outcome) {
          case OutboxOutcome.accepted:
            await _store.remove(entry.id);
          case OutboxOutcome.offline:
            await _store.put(entry.copyWith(state: OutboxState.queued, attempts: entry.attempts + 1));
            await _publish();
            return;
          case OutboxOutcome.rejected:
            held.add(entry.id);
            await _store.put(entry.copyWith(
              state: OutboxState.failed,
              attempts: entry.attempts + 1,
              lastError: result.reason ?? 'Rejected by the server. It needs a person to look at it.',
            ),);
        }
        await _publish();
      }
    } finally {
      _draining = false;
      await _publish();
    }
  }

  /// Everything not yet accepted, oldest first.
  Future<List<OutboxEntry>> entries() async =>
      (await _store.pending())..sort((OutboxEntry a, OutboxEntry b) => a.sequence.compareTo(b.sequence));

  /// A person has read why the server refused this entry and dealt with it.
  /// Only a refused entry can be cleared: a write still waiting to send is
  /// never dropped from here.
  Future<void> acknowledge(String id) async {
    final Iterable<OutboxEntry> match = (await _store.pending()).where((OutboxEntry e) => e.id == id);
    if (match.isEmpty || match.first.state != OutboxState.failed) {
      return;
    }
    await _store.remove(id);
    await _publish();
  }

  /// Publishes the current counts, for a screen that has just opened.
  Future<void> refresh() => _publish();

  Future<void> _publish() async {
    final List<OutboxEntry> pending = await _store.pending();
    final int failed = pending.where((OutboxEntry e) => e.state == OutboxState.failed).length;
    if (_status.isClosed) {
      return;
    }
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
