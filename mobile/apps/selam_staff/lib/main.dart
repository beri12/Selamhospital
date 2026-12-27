import 'package:flutter/foundation.dart';
import 'package:material_ui/material_ui.dart';

import 'app.dart';
import 'services.dart';

const String _given = String.fromEnvironment('SELAM_GATEWAY');

/// The gateway's address is set when the app is built, per hospital network,
/// with `--dart-define=SELAM_GATEWAY=https://...`. A debug build without one
/// uses this computer, which the Android emulator reaches at 10.0.2.2.
String get gateway {
  if (_given.isNotEmpty || const bool.hasEnvironment('SELAM_GATEWAY')) return _given;
  final bool android = !kIsWeb && defaultTargetPlatform == TargetPlatform.android;
  return kDebugMode && android ? 'http://10.0.2.2:8080' : 'http://localhost:8080';
}

Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();
  final StaffServices services = StaffServices.connect(gateway);
  await services.start();
  runApp(StaffApp(services: services));
}
