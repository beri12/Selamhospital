import 'package:material_ui/material_ui.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:selam_ui/selam_ui.dart';

import 'app_router.dart';

void main() {
  WidgetsFlutterBinding.ensureInitialized();
  runApp(const ProviderScope(child: SelamClinicianApp()));
}

class SelamClinicianApp extends ConsumerWidget {
  const SelamClinicianApp({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    return MaterialApp.router(
      title: 'Selam Clinician',
      theme: SelamTheme.light(),

      // Night shifts work beside sleeping patients, so the dark theme is a
      // ward theme rather than an inverted light one.
      darkTheme: SelamTheme.wardDark(),
      routerConfig: ref.watch(routerProvider),
      debugShowCheckedModeBanner: false,

      // The layout holds at a text scale of 2.0 and is capped there, because
      // beyond it a medication row cannot stay legible on a 360 dp screen.
      builder: (BuildContext context, Widget? child) {
        final MediaQueryData media = MediaQuery.of(context);
        return MediaQuery(
          data: media.copyWith(
            textScaler: media.textScaler.clamp(minScaleFactor: 1.0, maxScaleFactor: 2.0),
          ),
          child: child!,
        );
      },
    );
  }
}
