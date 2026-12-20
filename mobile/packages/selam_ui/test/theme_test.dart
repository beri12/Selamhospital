import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';
import 'package:selam_ui/selam_ui.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  test('the fonts the theme names are bundled, Ethiopic included', () async {
    for (final String family in <String>['Inter', 'SpaceGrotesk', 'NotoSansEthiopic']) {
      final ByteData bytes = await rootBundle.load('packages/selam_ui/assets/fonts/$family.ttf');
      // A TrueType file starts with the version 1.0 tag.
      expect(bytes.lengthInBytes, greaterThan(100000), reason: family);
      expect(bytes.getUint32(0), 0x00010000, reason: family);
    }
  });

  test('the theme uses the bundled families', () {
    final ThemeData theme = SelamTheme.light();
    expect(theme.textTheme.bodyLarge!.fontFamily, 'packages/selam_ui/Inter');
    expect(theme.textTheme.headlineLarge!.fontFamily, 'packages/selam_ui/SpaceGrotesk');
    expect(theme.textTheme.headlineSmall!.fontFamily, 'packages/selam_ui/SpaceGrotesk');
    final TextTheme ge = SelamTheme.ethiopic(theme.textTheme);
    for (final TextStyle? style in <TextStyle?>[ge.bodyLarge, ge.bodyMedium, ge.bodySmall, ge.titleMedium]) {
      expect(style!.fontFamily, 'packages/selam_ui/NotoSansEthiopic');
    }
    expect(ge.bodyLarge!.height, 1.8, reason: 'Ethiopic needs the taller line');
  });

  testWidgets('a status chip carries its meaning in words, not only colour', (WidgetTester tester) async {
    await tester.pumpWidget(MaterialApp(
      theme: SelamTheme.light(),
      home: const Scaffold(
        body: SelamStatusChip(label: 'High', tone: StatusTone.critical, semanticPrefix: 'Early warning'),
      ),
    ),);
    expect(find.text('High'), findsOneWidget);
    expect(find.bySemanticsLabel(RegExp('Early warning')), findsOneWidget);
  });
}
