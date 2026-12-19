import 'package:meta/meta.dart';

enum OutboxState { queued, sending, failed, sent }

/// One write waiting to reach the server.
///
/// The key is created when the form opened, not when the send starts, so a
/// crash between the two cannot produce a second key and therefore cannot
/// produce a second dose or a second payment.
@immutable
class OutboxEntry {
  const OutboxEntry({
    required this.id,
    required this.idempotencyKey,
    required this.method,
    required this.path,
    required this.body,
    required this.createdAt,
    required this.sequence,
    this.dependsOn,
    this.attempts = 0,
    this.state = OutboxState.queued,
    this.lastError,
  });

  final String id;
  final String idempotencyKey;
  final String method;
  final String path;
  final Map<String, dynamic> body;

  /// When the clinician did the thing, not when it was sent. The server keeps
  /// this as the clinical time, and the sync time is recorded separately.
  final DateTime createdAt;

  /// Causal order. A registration has to land before the encounter that refers
  /// to it, so entries are sent in sequence and the queue stops at a failure.
  final int sequence;

  /// The id of an entry that must succeed first, where the dependency is not
  /// simply the one before it.
  final String? dependsOn;

  final int attempts;
  final OutboxState state;
  final String? lastError;

  /// Exponential backoff with a ceiling, so a branch that has been offline all
  /// morning does not hammer the gateway the moment the link returns.
  Duration get retryDelay {
    final int seconds = attempts <= 0 ? 0 : (1 << (attempts - 1)) * 5;
    return Duration(seconds: seconds > 600 ? 600 : seconds);
  }

  bool get isTerminal => state == OutboxState.sent;

  /// After this many attempts a human has to look at it. A clinical or
  /// financial write is never dropped silently.
  bool get needsReconciliation => attempts >= 8 && state == OutboxState.failed;

  OutboxEntry copyWith({int? attempts, OutboxState? state, String? lastError}) => OutboxEntry(
        id: id,
        idempotencyKey: idempotencyKey,
        method: method,
        path: path,
        body: body,
        createdAt: createdAt,
        sequence: sequence,
        dependsOn: dependsOn,
        attempts: attempts ?? this.attempts,
        state: state ?? this.state,
        lastError: lastError ?? this.lastError,
      );
}
