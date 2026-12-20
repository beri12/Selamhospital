import 'package:material_ui/material_ui.dart';

import 'app.dart';
import 'services.dart';

/// The gateway's address is set when the app is built, per hospital
/// network, with `--dart-define=SELAM_GATEWAY=https://...`.
const String gateway = String.fromEnvironment('SELAM_GATEWAY', defaultValue: 'http://localhost:8080');

Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();
  final DoctorServices services = DoctorServices.connect(gateway);
  await services.start();
  runApp(DoctorApp(services: services));
}
