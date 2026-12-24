/// Shared core for every Selam application.
///
/// Nothing in here imports a widget from an app, and nothing in here knows
/// which app it is running inside. That is what lets the clinical rules be
/// tested without a widget tree.
library selam_core;

export 'src/api/api_client.dart';
export 'src/api/api_envelope.dart';
export 'src/api/api_exception.dart';
export 'src/auth/auth_api.dart';
export 'src/auth/session.dart';
export 'src/models/patient.dart';
export 'src/models/result_summary.dart';
export 'src/offline/outbox.dart';
export 'src/offline/outbox_entry.dart';
export 'src/offline/secure_outbox_store.dart';
export 'src/offline/sync_service.dart';
export 'src/rules/news_score.dart';
export 'src/rules/result_presentation.dart';
export 'src/ward/ward_api.dart';
export 'src/ward/ward_models.dart';
