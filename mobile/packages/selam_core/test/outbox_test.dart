import 'package:flutter_test/flutter_test.dart';
import 'package:selam_core/selam_core.dart';

/// In memory stand in for the Drift store, so the queue rules can be tested
/// without a database.
class FakeOutboxStore implements OutboxStore {
  final List<OutboxEntry> entries = <OutboxEntry>[];
  int _sequence = 0;

  @override
  Future<List<OutboxEntry>> pending() async => List<OutboxEntry>.from(entries);

  @override
  Future<void> put(OutboxEntry entry) async {
    entries.removeWhere((OutboxEntry e) => e.id == entry.id);
    entries.add(entry);
  }

  @override
  Future<void> remove(String id) async => entries.removeWhere((OutboxEntry e) => e.id == id);

  @override
  Future<int> nextSequence() async => ++_sequence;
}

void main() {
  late FakeOutboxStore store;

  setUp(() => store = FakeOutboxStore());

  test('writes are sent in the order they were made', () async {
    final List<String> sent = <String>[];
    final Outbox outbox = Outbox(
      store: store,
      sender: (OutboxEntry e) async {
        sent.add(e.path);
        return OutboxResult.accepted;
      },
    );

    await outbox.enqueue(
      method: 'POST',
      path: '/patients',
      body: <String, dynamic>{},
      idempotencyKey: Outbox.newIdempotencyKey(),
    );
    await outbox.enqueue(
      method: 'POST',
      path: '/encounters',
      body: <String, dynamic>{},
      idempotencyKey: Outbox.newIdempotencyKey(),
    );
    await outbox.drain();

    expect(sent, <String>['/patients', '/encounters']);
    expect(store.entries, isEmpty);
    await outbox.dispose();
  });

  test('the queue stops at the first entry it cannot send, so causal order holds', () async {
    final List<String> sent = <String>[];
    final Outbox outbox = Outbox(
      store: store,
      sender: (OutboxEntry e) async {
        if (e.path == '/patients') {
          return OutboxResult.offline;
        }
        sent.add(e.path);
        return OutboxResult.accepted;
      },
    );

    await outbox.enqueue(
        method: 'POST', path: '/patients', body: <String, dynamic>{}, idempotencyKey: 'k1',);
    await outbox.enqueue(
        method: 'POST', path: '/encounters', body: <String, dynamic>{}, idempotencyKey: 'k2',);
    await outbox.drain();

    expect(sent, isEmpty, reason: 'the encounter must not reach a server that has no patient yet');
    expect(store.entries, hasLength(2));
    await outbox.dispose();
  });

  test('the idempotency key survives a retry, so a dose cannot be given twice', () async {
    final List<String> keys = <String>[];
    bool firstAttempt = true;
    final Outbox outbox = Outbox(
      store: store,
      sender: (OutboxEntry e) async {
        keys.add(e.idempotencyKey);
        if (firstAttempt) {
          firstAttempt = false;
          return OutboxResult.offline;
        }
        return OutboxResult.accepted;
      },
    );

    await outbox.enqueue(
      method: 'POST',
      path: '/mar/dose-1/administer',
      body: <String, dynamic>{'doseId': 'dose-1'},
      idempotencyKey: 'key-created-when-the-form-opened',
    );

    await outbox.drain();
    await outbox.drain();

    expect(keys, <String>['key-created-when-the-form-opened', 'key-created-when-the-form-opened']);
    expect(store.entries, isEmpty);
    await outbox.dispose();
  });

  test('a rejected write is held for a person rather than dropped', () async {
    final Outbox outbox = Outbox(
      store: store,
      sender: (OutboxEntry e) async => OutboxResult.rejected,
    );

    await outbox.enqueue(
        method: 'POST', path: '/payments', body: <String, dynamic>{}, idempotencyKey: 'k',);
    await outbox.drain();

    expect(store.entries.single.state, OutboxState.failed);
    expect(store.entries.single.lastError, isNotNull);
    await outbox.dispose();
  });

  test('the recorded time is when the clinician acted, not when it synced', () async {
    final DateTime givenAt = DateTime(2026, 12, 9, 12, 4);
    final Outbox outbox = Outbox(store: store, sender: (OutboxEntry e) async => OutboxResult.offline);

    final OutboxEntry entry = await outbox.enqueue(
      method: 'POST',
      path: '/mar/dose-1/administer',
      body: <String, dynamic>{},
      idempotencyKey: 'k',
      occurredAt: givenAt,
    );

    expect(entry.createdAt, givenAt);
    await outbox.dispose();
  });

  test('backoff grows and then stops growing', () {
    final OutboxEntry base = OutboxEntry(
      id: 'a',
      idempotencyKey: 'k',
      method: 'POST',
      path: '/x',
      body: const <String, dynamic>{},
      createdAt: DateTime(2026, 12, 9),
      sequence: 1,
    );
    expect(base.copyWith(attempts: 1).retryDelay, const Duration(seconds: 5));
    expect(base.copyWith(attempts: 3).retryDelay, const Duration(seconds: 20));
    expect(base.copyWith(attempts: 12).retryDelay, const Duration(seconds: 600));
  });
}
