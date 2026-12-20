import 'package:material_ui/material_ui.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:selam_ui/selam_ui.dart';

import 'features/overview/overview_screen.dart';

void main() => runApp(const ProviderScope(child: SelamManageApp()));

class SelamManageApp extends StatelessWidget {
  const SelamManageApp({super.key});

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      title: 'Selam Manage',
      theme: SelamTheme.light(),
      darkTheme: SelamTheme.wardDark(),
      home: const OverviewScreen(),
      debugShowCheckedModeBanner: false,
    );
  }
}
