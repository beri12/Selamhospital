import 'package:cupertino_ui/cupertino_ui.dart';
import 'package:flutter_localizations/flutter_localizations.dart' show GlobalWidgetsLocalizations;
import 'package:material_ui/material_ui.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:selam_ui/selam_ui.dart';

import 'features/home/home_screen.dart';

void main() {
  WidgetsFlutterBinding.ensureInitialized();
  runApp(const ProviderScope(child: SelamPatientApp()));
}

class SelamPatientApp extends StatelessWidget {
  const SelamPatientApp({super.key});

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      title: 'Selam',
      theme: SelamTheme.light(),
      darkTheme: SelamTheme.wardDark(),

      // Amharic first. Most patients using this read Amharic more comfortably
      // than English, so English is the fallback and not the default.
      locale: const Locale('am'),
      supportedLocales: const <Locale>[
        Locale('am'),
        Locale('om'),
        Locale('ti'),
        Locale('en'),
      ],
      localizationsDelegates: const <LocalizationsDelegate<Object>>[
        GlobalMaterialLocalizations.delegate,
        GlobalWidgetsLocalizations.delegate,
        GlobalCupertinoLocalizations.delegate,
      ],
      home: const HomeScreen(),
      debugShowCheckedModeBanner: false,
    );
  }
}
