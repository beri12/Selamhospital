import '../api/api_client.dart';
import 'ward_models.dart';

/// The clinical service's nursing API and the patient service's summaries,
/// through the gateway. Both services apply their own rules (care team,
/// facility, restricted patients) to every call.
class WardApi {
  WardApi(this._api);

  final ApiClient _api;

  static List<T> _list<T>(Object? data, T Function(Map<String, dynamic>) one) => <T>[
        for (final Object? item in (data as List<dynamic>?) ?? <dynamic>[]) one(item! as Map<String, dynamic>),
      ];

  /// Admitted patients at the signed-in facility, highest score first.
  Future<List<Inpatient>> inpatients() =>
      _api.get('/api/v1/nursing/inpatients', (Object? d) => _list(d, Inpatient.fromJson));

  /// Names for a list of patients. The patient service answers at most 200.
  Future<Map<String, PatientSummary>> summaries(Iterable<String> ids) async {
    final List<String> unique = ids.toSet().take(200).toList();
    if (unique.isEmpty) {
      return <String, PatientSummary>{};
    }
    final List<PatientSummary> list = await _api.post(
      '/api/v1/patients/summaries',
      <String, dynamic>{'ids': unique},
      (Object? d) => _list(d, PatientSummary.fromJson),
    );
    return <String, PatientSummary>{for (final PatientSummary p in list) p.id: p};
  }

  /// The last seven days of observations, newest first.
  Future<List<Observation>> observations(String patientId) =>
      _api.get('/api/v1/nursing/patients/$patientId/observations', (Object? d) => _list(d, Observation.fromJson));

  Future<Observation> recordObservation(String patientId, ObservationInput input) => _api.post(
        '/api/v1/nursing/patients/$patientId/observations',
        input.toJson(),
        (Object? d) => Observation.fromJson(d! as Map<String, dynamic>),
      );

  Future<Observation> observationInError(String id, String reason) => _api.post(
        '/api/v1/nursing/observations/$id/entered-in-error',
        <String, dynamic>{'reason': reason},
        (Object? d) => Observation.fromJson(d! as Map<String, dynamic>),
      );

  /// The medication administration record for the current stay.
  Future<List<MarLine>> medications(String patientId) =>
      _api.get('/api/v1/nursing/patients/$patientId/medications', (Object? d) => _list(d, MarLine.fromJson));

  /// The path a dose is posted to, for the outbox.
  static String administrationsPath(String patientId) => '/api/v1/nursing/patients/$patientId/administrations';

  /// Records a dose now. The same idempotency key returns the same record, so
  /// a retry after a lost answer is safe.
  Future<Administration> administer(String patientId, DoseInput dose) => _api.post(
        administrationsPath(patientId),
        dose.toJson(),
        (Object? d) => Administration.fromJson(d! as Map<String, dynamic>),
      );

  /// A second nurse confirms a controlled dose, signed in as themselves.
  Future<Administration> witness(String administrationId, {required String witnessToken}) => _api.post(
        '/api/v1/nursing/administrations/$administrationId/witness',
        <String, dynamic>{},
        (Object? d) => Administration.fromJson(d! as Map<String, dynamic>),
        asToken: witnessToken,
      );

  Future<Administration> administrationInError(String id, String reason) => _api.post(
        '/api/v1/nursing/administrations/$id/entered-in-error',
        <String, dynamic>{'reason': reason},
        (Object? d) => Administration.fromJson(d! as Map<String, dynamic>),
      );
}
