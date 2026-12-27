import 'package:selam_core/selam_core.dart';

/// One record as a service returned it. The screens show what is there and
/// leave out what is not; they never fill a gap with a guess.
extension type const Json(Map<String, dynamic> map) {
  String get id => map['id'] as String;
  String? text(String key) => map[key]?.toString();
  num? number(String key) => map[key] as num?;
  bool flag(String key) => map[key] == true;
  DateTime? time(String key) => map[key] == null ? null : DateTime.parse(map[key] as String);
  Json? child(String key) => map[key] == null ? null : Json(map[key] as Map<String, dynamic>);
  List<Json> list(String key) => jsonList(map[key]);
}

List<Json> jsonList(Object? data) => <Json>[
      for (final Object? item in (data as List<dynamic>?) ?? <dynamic>[]) Json(item! as Map<String, dynamic>),
    ];

/// Rows that name a patient by id, with the names the patient service allows
/// this person to see.
class Named {
  const Named(this.rows, this.names);

  final List<Json> rows;
  final Map<String, PatientSummary> names;

  PatientSummary? of(Json row) => names[row.text('patientId')];
}

/// The services' lists and steps used on a phone, through the gateway. Every
/// step is sent live: nothing here is queued, because a call, a verification
/// or an approval sent later could act on work that has since changed.
class StaffApi {
  StaffApi(this._api);

  final ApiClient _api;

  Future<List<Json>> _list(String path, [Map<String, dynamic>? query]) => _api.get(path, jsonList, query: query);

  Future<Json> _one(String path) => _api.get(path, (Object? d) => Json(d! as Map<String, dynamic>));

  Future<void> _do(String path, [Map<String, dynamic> body = const <String, dynamic>{}]) =>
      _api.post<void>(path, body, (_) {});

  Future<Named> _named(Future<List<Json>> request) async {
    final List<Json> rows = await request;
    return Named(rows, await names(rows.map((Json r) => r.text('patientId')).whereType<String>()));
  }

  /// Without names a list still shows its work; each row says "Patient".
  Future<Map<String, PatientSummary>> names(Iterable<String> ids) async {
    try {
      return await WardApi(_api).summaries(ids);
    } on Object {
      return <String, PatientSummary>{};
    }
  }

  // Queue, appointments and patients

  Future<List<Json>> clinics() => _list('/api/v1/clinics');
  Future<Json> board(String clinicId) => _one('/api/v1/clinics/$clinicId/queue');
  Future<void> callNext(String clinicId, String? room) =>
      _do('/api/v1/clinics/$clinicId/queue/call-next', <String, dynamic>{'room': room});
  Future<void> call(String ticketId, String? room) =>
      _do('/api/v1/tickets/$ticketId/call', <String, dynamic>{'room': room});

  /// [step] is start, complete or abandon.
  Future<void> ticket(String ticketId, String step) => _do('/api/v1/tickets/$ticketId/$step');
  Future<void> walkIn(String clinicId, String patientId) =>
      _do('/api/v1/clinics/$clinicId/queue', <String, dynamic>{'patientId': patientId});

  /// [date] is yyyy-mm-dd, the clinic's own date.
  Future<Named> appointments(String date) =>
      _named(_list('/api/v1/appointments', <String, dynamic>{'date': date}));
  Future<void> checkIn(String appointmentId) => _do('/api/v1/appointments/$appointmentId/check-in');

  Future<List<Json>> searchPatients(String term) =>
      _api.get('/api/v1/patients/search', (Object? d) => jsonList((d! as Map<String, dynamic>)['items']),
          query: <String, dynamic>{'term': term, 'page': 0, 'size': 20},);

  // Laboratory

  Future<Named> labWork(String stage) => _named(_list('/api/v1/lab/worklist', <String, dynamic>{'stage': stage}));
  Future<Json> labOrder(String id) => _one('/api/v1/lab/orders/$id');
  Future<void> collect(String id) => _do('/api/v1/lab/orders/$id/collect');
  Future<void> receive(String barcode) =>
      _do('/api/v1/lab/specimens/receive', <String, dynamic>{'barcode': barcode});
  Future<void> criticalCall(String id, String calledTo) =>
      _do('/api/v1/lab/orders/$id/critical-call', <String, dynamic>{'calledTo': calledTo, 'readBack': true});
  Future<void> verifyResults(String id) => _do('/api/v1/lab/orders/$id/verify');

  // Radiology

  Future<Named> imagingWork(String stage) =>
      _named(_list('/api/v1/radiology/worklist', <String, dynamic>{'stage': stage}));
  Future<Json> exam(String id) => _one('/api/v1/radiology/exams/$id');
  Future<void> arrive(String id) =>
      _do('/api/v1/radiology/exams/$id/arrive', <String, dynamic>{'identityConfirmed': true});
  Future<void> startExam(String id) => _do('/api/v1/radiology/exams/$id/start');
  Future<void> completeExam(String id) => _do('/api/v1/radiology/exams/$id/complete');

  // Pharmacy

  Future<Named> prescriptions() =>
      _named(_list('/api/v1/pharmacy/prescriptions', <String, dynamic>{'open': true}));
  Future<Json> prescription(String id) => _one('/api/v1/pharmacy/prescriptions/$id');
  Future<void> verifyItem(String id, String itemId) =>
      _do('/api/v1/pharmacy/prescriptions/$id/items/$itemId/verify');
  Future<void> rejectItem(String id, String itemId, String reason) =>
      _do('/api/v1/pharmacy/prescriptions/$id/items/$itemId/reject', <String, dynamic>{'reason': reason});
  Future<List<Json>> stock() => _list('/api/v1/pharmacy/stock');

  // Billing and prices

  Future<Named> invoices(String status) =>
      _named(_list('/api/v1/billing/invoices', <String, dynamic>{'status': status}));
  Future<Json> invoice(String id) => _one('/api/v1/billing/invoices/$id');

  /// The signed-in cashier's open drawer, or null.
  Future<Json?> shift() => _api.get(
        '/api/v1/billing/shifts/current',
        (Object? d) => d == null ? null : Json(d as Map<String, dynamic>),
      );
  Future<List<Json>> draftPrices() =>
      _list('/api/v1/catalogue/tariffs', <String, dynamic>{'status': 'DRAFT'});
  Future<List<Json>> services() => _list('/api/v1/catalogue/services');
  Future<void> approvePrice(String id) => _do('/api/v1/catalogue/tariffs/$id/approve');
  Future<void> rejectPrice(String id, String note) =>
      _do('/api/v1/catalogue/tariffs/$id/reject', <String, dynamic>{'note': note});

  // Beds and branches

  Future<List<Json>> wards() => _list('/api/v1/wards');
  Future<Named> admissionRequests() => _named(_list('/api/v1/admissions/requests'));
  Future<void> bedFree(String bedId) =>
      _do('/api/v1/beds/$bedId/status', <String, dynamic>{'status': 'FREE', 'note': null});
  Future<List<Json>> facilities() => _list('/api/v1/facilities');
}
