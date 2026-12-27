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

  test('an entry goes only while the person who recorded it is signed in', () async {
    String? me = 'almaz';
    final List<String> sent = <String>[];
    final Outbox outbox = Outbox(
      store: store,
      currentUser: () async => me,
      sender: (OutboxEntry e) async {
        sent.add('${e.path} as $me');
        return OutboxResult.accepted;
      },
    );
    Future<void> dose(String path) =>
        outbox.enqueue(method: 'POST', path: path, body: <String, dynamic>{}, idempotencyKey: path);

    // Almaz's session ends with a dose still on the phone; Hana signs in.
    await dose('/almaz');
    me = 'hana';
    await dose('/hana');
    await outbox.drain();
    expect(sent, <String>['/hana as hana']);
    expect(OutboxEntry.fromJson(store.entries.single.toJson()).recordedBy, 'almaz');

    me = 'almaz';
    await outbox.drain();
    expect(sent, <String>['/hana as hana', '/almaz as almaz']);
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

  test('a refused write is not sent again, and keeps the server\'s reason', () async {
    int sends = 0;
    final Outbox outbox = Outbox(
      store: store,
      sender: (OutboxEntry e) async {
        sends++;
        return const OutboxResult.refused('This order is not active for the current stay.');
      },
    );

    await outbox.enqueue(method: 'POST', path: '/doses', body: <String, dynamic>{}, idempotencyKey: 'k');
    await outbox.drain();
    await outbox.drain();

    expect(sends, 1);
    expect(store.entries.single.refused, isTrue);
    expect(store.entries.single.lastError, 'This order is not active for the current stay.');
    await outbox.dispose();
  });

  test('one refused dose does not hold back other writes, but does hold back what depends on it', () async {
    final List<String> sent = <String>[];
    final Outbox outbox = Outbox(
      store: store,
      sender: (OutboxEntry e) async {
        if (e.path == '/refused') {
          return OutboxResult.rejected;
        }
        sent.add(e.path);
        return OutboxResult.accepted;
      },
    );

    final OutboxEntry first =
        await outbox.enqueue(method: 'POST', path: '/refused', body: <String, dynamic>{}, idempotencyKey: 'k1');
    await outbox.enqueue(
        method: 'POST', path: '/depends', body: <String, dynamic>{}, idempotencyKey: 'k2', dependsOn: first.id,);
    await outbox.enqueue(method: 'POST', path: '/other-patient', body: <String, dynamic>{}, idempotencyKey: 'k3');
    await outbox.drain();

    expect(sent, <String>['/other-patient']);
    expect(store.entries.map((OutboxEntry e) => e.path), unorderedEquals(<String>['/refused', '/depends']));
    await outbox.dispose();
  });

  test('only a refused entry can be cleared by a person; a waiting one stays', () async {
    final Outbox outbox = Outbox(
      store: store,
      sender: (OutboxEntry e) async => e.path == '/refused' ? OutboxResult.rejected : OutboxResult.offline,
    );
    final OutboxEntry refusedEntry =
        await outbox.enqueue(method: 'POST', path: '/refused', body: <String, dynamic>{}, idempotencyKey: 'k1');
    final OutboxEntry waiting =
        await outbox.enqueue(method: 'POST', path: '/waiting', body: <String, dynamic>{}, idempotencyKey: 'k2');
    await outbox.drain();

    await outbox.acknowledge(waiting.id);
    await outbox.acknowledge(refusedEntry.id);

    expect(store.entries.single.id, waiting.id);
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
