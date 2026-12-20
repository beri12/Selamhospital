import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:selam_core/selam_core.dart';

void main() {
  setUp(() => FlutterSecureStorage.setMockInitialValues(<String, String>{}));

  test('queued doses survive the app being closed, with the key the form made', () async {
    final Outbox before = Outbox(store: SecureOutboxStore(), sender: (OutboxEntry e) async => OutboxResult.offline);
    await before.enqueue(
      method: 'POST',
      path: '/api/v1/nursing/patients/p1/administrations',
      body: <String, dynamic>{'orderId': 'o1', 'idempotencyKey': 'made-when-give-was-pressed'},
      idempotencyKey: 'made-when-give-was-pressed',
      label: 'Amoxicillin 500 mg, given',
      subjectId: 'p1',
    );
    await before.drain();
    await before.dispose();

    // A new store over the same storage: the app after a restart.
    final List<String> keys = <String>[];
    final Outbox after = Outbox(
      store: SecureOutboxStore(),
      sender: (OutboxEntry e) async {
        keys.add(e.body['idempotencyKey'] as String);
        return OutboxResult.accepted;
      },
    );
    final OutboxEntry kept = (await after.entries()).single;
    expect(kept.label, 'Amoxicillin 500 mg, given');
    expect(kept.subjectId, 'p1');
    expect(kept.attempts, 1);

    await after.drain();
    expect(keys, <String>['made-when-give-was-pressed']);
    expect(await after.entries(), isEmpty);
    await after.dispose();
  });

  test('sequence numbers keep rising across restarts, so order holds', () async {
    final SecureOutboxStore a = SecureOutboxStore();
    expect(await a.nextSequence(), 1);
    expect(await a.nextSequence(), 2);
    expect(await SecureOutboxStore().nextSequence(), 3);
  });

  test('quick writes one after another do not lose an entry', () async {
    final Outbox outbox = Outbox(store: SecureOutboxStore(), sender: (OutboxEntry e) async => OutboxResult.offline);
    await Future.wait(<Future<OutboxEntry>>[
      for (int i = 0; i < 5; i++)
        outbox.enqueue(method: 'POST', path: '/d$i', body: <String, dynamic>{}, idempotencyKey: 'k$i'),
    ]);
    expect((await outbox.entries()).map((OutboxEntry e) => e.sequence).toSet(), hasLength(5));
    await outbox.dispose();
  });
}
