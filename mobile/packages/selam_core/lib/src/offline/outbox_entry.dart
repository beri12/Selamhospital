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
    this.label,
    this.subjectId,
    this.recordedBy,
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

  /// What a person reads about this entry ("Amoxicillin 500 mg, given"). No
  /// patient name: the entry is identified on a patient's own chart.
  final String? label;

  /// The patient the write is about, so their chart can show it.
  final String? subjectId;

  /// The user id of whoever recorded this. It is sent only while they are
  /// signed in, so the server never records it under someone else's name.
  final String? recordedBy;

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

  bool get refused => state == OutboxState.failed;

  OutboxEntry copyWith({int? attempts, OutboxState? state, String? lastError}) => OutboxEntry(
        id: id,
        idempotencyKey: idempotencyKey,
        method: method,
        path: path,
        body: body,
        createdAt: createdAt,
        sequence: sequence,
        dependsOn: dependsOn,
        label: label,
        subjectId: subjectId,
        recordedBy: recordedBy,
        attempts: attempts ?? this.attempts,
        state: state ?? this.state,
        lastError: lastError ?? this.lastError,
      );

  Map<String, dynamic> toJson() => <String, dynamic>{
        'id': id,
        'idempotencyKey': idempotencyKey,
        'method': method,
        'path': path,
        'body': body,
        'createdAt': createdAt.toUtc().toIso8601String(),
        'sequence': sequence,
        'dependsOn': dependsOn,
        'label': label,
        'subjectId': subjectId,
        'recordedBy': recordedBy,
        'attempts': attempts,
        // An entry caught mid-send by a crash goes back to the queue; its
        // idempotency key makes the second send the same write.
        'state': (state == OutboxState.sending ? OutboxState.queued : state).name,
        'lastError': lastError,
      };

  factory OutboxEntry.fromJson(Map<String, dynamic> j) => OutboxEntry(
        id: j['id'] as String,
        idempotencyKey: j['idempotencyKey'] as String,
        method: j['method'] as String,
        path: j['path'] as String,
        body: (j['body'] as Map<String, dynamic>?) ?? <String, dynamic>{},
        createdAt: DateTime.parse(j['createdAt'] as String),
        sequence: j['sequence'] as int,
        dependsOn: j['dependsOn'] as String?,
        label: j['label'] as String?,
        subjectId: j['subjectId'] as String?,
        recordedBy: j['recordedBy'] as String?,
        attempts: j['attempts'] as int? ?? 0,
        state: OutboxState.values.byName(j['state'] as String? ?? 'queued'),
        lastError: j['lastError'] as String?,
      );
}
