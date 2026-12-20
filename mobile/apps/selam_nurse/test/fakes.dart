import 'package:selam_core/selam_core.dart';
import 'package:selam_nurse/services.dart';

class MemoryOutboxStore implements OutboxStore {
  final List<OutboxEntry> entries = <OutboxEntry>[];
  int _sequence = 0;

  @override
  Future<List<OutboxEntry>> pending() async => List<OutboxEntry>.from(entries);

  @override
  Future<void> put(OutboxEntry entry) async {
    entries
      ..removeWhere((OutboxEntry e) => e.id == entry.id)
      ..add(entry);
  }

  @override
  Future<void> remove(String id) async => entries.removeWhere((OutboxEntry e) => e.id == id);

  @override
  Future<int> nextSequence() async => ++_sequence;
}

ApiException refusal(String code, String message, [int status = 409]) =>
    ApiException(ApiError(code: code, message: message), status, 'c');

SessionUser nurse({String id = 'u-almaz', String name = 'Almaz Bekele', List<String>? permissions}) => SessionUser(
      userId: id,
      fullName: name,
      organizationId: 'o1',
      facilityId: 'f1',
      roles: const <String>['NURSE'],
      allowedFacilities: const <String>['f1'],
      permissions: permissions ?? const <String>['medication.administer', 'observation.record'],
    );

/// The clinical and patient services as the ward sees them.
class FakeWard implements WardApi {
  bool offline = false;
  List<Inpatient> inpatientList = <Inpatient>[];
  Map<String, PatientSummary> names = <String, PatientSummary>{};
  Map<String, List<MarLine>> mar = <String, List<MarLine>>{};
  Map<String, List<Observation>> charts = <String, List<Observation>>{};
  final List<Map<String, dynamic>> doses = <Map<String, dynamic>>[];
  final List<(String, String)> witnessed = <(String, String)>[];
  final List<ObservationInput> observed = <ObservationInput>[];

  /// The next dose is refused with this, once.
  ApiException? refuseNextDose;
  Observation? nextObservation;

  void _reach() {
    if (offline) {
      throw const OfflineException();
    }
  }

  @override
  Future<List<Inpatient>> inpatients() async {
    _reach();
    return inpatientList;
  }

  @override
  Future<Map<String, PatientSummary>> summaries(Iterable<String> ids) async {
    _reach();
    return names;
  }

  @override
  Future<List<Observation>> observations(String patientId) async {
    _reach();
    return charts[patientId] ?? <Observation>[];
  }

  @override
  Future<Observation> recordObservation(String patientId, ObservationInput input) async {
    _reach();
    observed.add(input);
    return nextObservation!;
  }

  @override
  Future<Observation> observationInError(String id, String reason) async => throw UnimplementedError();

  @override
  Future<List<MarLine>> medications(String patientId) async {
    _reach();
    return mar[patientId] ?? <MarLine>[];
  }

  /// Like the server: the same key is the same dose.
  @override
  Future<Administration> administer(String patientId, DoseInput dose) => post(patientId, dose.toJson());

  Future<Administration> post(String patientId, Map<String, dynamic> body) async {
    _reach();
    final ApiException? refuse = refuseNextDose;
    if (refuse != null) {
      refuseNextDose = null;
      throw refuse;
    }
    final MarLine line = mar[patientId]!.firstWhere((MarLine l) => l.orderId == body['orderId']);
    if (!doses.any((Map<String, dynamic> d) => d['idempotencyKey'] == body['idempotencyKey'])) {
      doses.add(body);
    }
    return Administration(
      id: 'adm-${doses.length}',
      orderId: line.orderId,
      given: body['outcome'] == 'GIVEN',
      status: line.controlled && body['outcome'] == 'GIVEN'
          ? AdministrationStatus.awaitingWitness
          : AdministrationStatus.recorded,
      administeredAt: DateTime.parse(body['administeredAt'] as String),
      recordedByName: 'Almaz Bekele',
      controlled: line.controlled,
      doseGiven: body['doseGiven'] as String?,
    );
  }

  @override
  Future<Administration> witness(String administrationId, {required String witnessToken}) async {
    _reach();
    witnessed.add((administrationId, witnessToken));
    return Administration(
      id: administrationId,
      orderId: 'o',
      given: true,
      status: AdministrationStatus.witnessed,
      administeredAt: DateTime.now(),
      recordedByName: 'Almaz Bekele',
      controlled: true,
      witnessedByName: 'Sara Tesfaye',
    );
  }

  @override
  Future<Administration> administrationInError(String id, String reason) async => throw UnimplementedError();

  /// The outbox sender, with the same rules as SyncService.senderFor.
  Future<OutboxResult> send(OutboxEntry e) async {
    final String patientId = e.path.split('/')[5];
    try {
      await post(patientId, e.body);
      return OutboxResult.accepted;
    } on OfflineException {
      return OutboxResult.offline;
    } on ApiException catch (x) {
      return OutboxResult.refused(x.error.message);
    }
  }
}

class FakeAuth implements AuthApi {
  /// username -> whether a code is needed
  final Map<String, bool> accounts = <String, bool>{'nurse.almaz': true, 'nurse.sara': true};
  final List<String> signedIn = <String>[];
  final List<String> borrowed = <String>[];
  final List<String> ended = <String>[];
  SessionUser user = nurse();
  int signOuts = 0;

  void _check(String username, String password, String? code) {
    if (!accounts.containsKey(username) || password != 'pass phrase') {
      throw refusal('INVALID_CREDENTIALS', 'The username or password is wrong.', 401);
    }
    if (accounts[username]! && (code == null || code.isEmpty)) {
      throw refusal('MFA_REQUIRED', 'Enter the six digit code from your authenticator app.', 401);
    }
  }

  @override
  Future<SessionUser> signIn({
    required String organizationCode,
    required String username,
    required String password,
    String? code,
  }) async {
    _check(username, password, code);
    signedIn.add(username);
    return user;
  }

  @override
  Future<BorrowedSession> borrow({
    required String organizationCode,
    required String username,
    required String password,
    String? code,
  }) async {
    _check(username, password, code);
    borrowed.add(username);
    return BorrowedSession('token-of-$username', nurse(id: 'u-$username', name: username));
  }

  @override
  Future<void> endBorrowed(BorrowedSession borrowed) async => ended.add(borrowed.accessToken);

  @override
  Future<void> signOut({SignOutReason reason = SignOutReason.userRequested}) async => signOuts++;

  @override
  Future<bool> refresh() async => true;

  @override
  Future<void> changeExpiredPassword({
    required String organizationCode,
    required String username,
    required String currentPassword,
    required String newPassword,
  }) async {}

  @override
  String? get deviceId => null;
}

({NurseServices services, FakeWard ward, FakeAuth auth, MemoryOutboxStore store}) world({DateTime? now}) {
  final FakeWard ward = FakeWard();
  final FakeAuth auth = FakeAuth();
  final MemoryOutboxStore store = MemoryOutboxStore();
  final NurseServices services = NurseServices(
    session: SessionStore(),
    auth: auth,
    ward: ward,
    outbox: Outbox(store: store, sender: ward.send),
    clock: now == null ? null : () => now,
  )..organizationCode = 'SELAM';
  return (services: services, ward: ward, auth: auth, store: store);
}
