import 'dart:convert';

import 'package:flutter_secure_storage/flutter_secure_storage.dart';

import 'outbox.dart';
import 'outbox_entry.dart';

/// Keeps the outbox in the Keychain or the Android Keystore.
///
/// A ward phone queues a handful of doses at a time, not thousands of rows, so
/// one encrypted value is enough, and nothing about a patient's medicines sits
/// in a plain file on a device that can be lost.
class SecureOutboxStore implements OutboxStore {
  SecureOutboxStore({FlutterSecureStorage? storage, String key = 'selam.outbox'})
      : _storage = storage ??
            const FlutterSecureStorage(
              aOptions: AndroidOptions(encryptedSharedPreferences: true),
              iOptions: IOSOptions(accessibility: KeychainAccessibility.first_unlock_this_device),
            ),
        _key = key;

  final FlutterSecureStorage _storage;
  final String _key;

  /// Reads and writes one after another, so two quick puts cannot overwrite
  /// each other's entry.
  Future<void> _last = Future<void>.value();

  Future<T> _serial<T>(Future<T> Function() work) {
    final Future<T> next = _last.then((_) => work());
    _last = next.then((_) {}, onError: (_) {});
    return next;
  }

  Future<({int sequence, List<OutboxEntry> entries})> _read() async {
    final String? raw = await _storage.read(key: _key);
    if (raw == null) {
      return (sequence: 0, entries: <OutboxEntry>[]);
    }
    final Map<String, dynamic> j = jsonDecode(raw) as Map<String, dynamic>;
    return (
      sequence: j['sequence'] as int? ?? 0,
      entries: <OutboxEntry>[
        for (final Object? e in (j['entries'] as List<dynamic>?) ?? <dynamic>[])
          OutboxEntry.fromJson(e! as Map<String, dynamic>),
      ],
    );
  }

  Future<void> _write(int sequence, List<OutboxEntry> entries) => _storage.write(
        key: _key,
        value: jsonEncode(<String, dynamic>{
          'sequence': sequence,
          'entries': <Map<String, dynamic>>[for (final OutboxEntry e in entries) e.toJson()],
        }),
      );

  @override
  Future<List<OutboxEntry>> pending() => _serial(() async => (await _read()).entries);

  @override
  Future<void> put(OutboxEntry entry) => _serial(() async {
        final ({int sequence, List<OutboxEntry> entries}) s = await _read();
        final List<OutboxEntry> entries = s.entries.where((OutboxEntry e) => e.id != entry.id).toList()..add(entry);
        await _write(s.sequence, entries);
      });

  @override
  Future<void> remove(String id) => _serial(() async {
        final ({int sequence, List<OutboxEntry> entries}) s = await _read();
        await _write(s.sequence, s.entries.where((OutboxEntry e) => e.id != id).toList());
      });

  @override
  Future<int> nextSequence() => _serial(() async {
        final ({int sequence, List<OutboxEntry> entries}) s = await _read();
        await _write(s.sequence + 1, s.entries);
        return s.sequence + 1;
      });
}
