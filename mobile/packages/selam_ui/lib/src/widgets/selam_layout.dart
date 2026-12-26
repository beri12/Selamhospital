import 'package:material_ui/material_ui.dart';

import '../theme/selam_colors.dart';
import '../theme/selam_spacing.dart';

/// Building blocks of the phone apps' look: white rounded cards on light grey,
/// a large page title, a pill search field and big figures. They show what
/// they are given; none of them invents a number.

/// Up to two initials from a person's name. Patients and staff are never shown
/// with a photo the record does not hold.
String initialsOf(String? name) {
  final List<String> parts = (name ?? '')
      .replaceFirst(RegExp(r'^Dr\.?\s+'), '')
      .split(RegExp(r'\s+'))
    ..removeWhere((String p) => p.isEmpty);
  if (parts.isEmpty) return '?';
  final String first = parts.first[0];
  final String last = parts.length > 1 ? parts.last[0] : '';
  return (first + last).toUpperCase();
}

/// A white card with large rounded corners and a soft shadow.
class SelamSurface extends StatelessWidget {
  const SelamSurface({
    required this.child,
    this.onTap,
    this.padding = const EdgeInsets.all(SelamSpacing.md + SelamSpacing.xs),
    this.color,
    super.key,
  });

  final Widget child;
  final VoidCallback? onTap;
  final EdgeInsetsGeometry padding;
  final Color? color;

  @override
  Widget build(BuildContext context) {
    final ColorScheme scheme = Theme.of(context).colorScheme;
    final BorderRadius radius = BorderRadius.circular(SelamRadius.card);
    return Padding(
      padding: const EdgeInsets.only(bottom: SelamSpacing.md),
      child: DecoratedBox(
        decoration: BoxDecoration(
          color: color ?? scheme.surface,
          borderRadius: radius,
          boxShadow: scheme.brightness == Brightness.light
              ? const <BoxShadow>[
                  BoxShadow(
                      color: Color(0x0D101828),
                      blurRadius: 18,
                      offset: Offset(0, 6),),
                ]
              : null,
        ),
        child: Material(
          type: MaterialType.transparency,
          child: InkWell(
            borderRadius: radius,
            onTap: onTap,
            child: Padding(padding: padding, child: child),
          ),
        ),
      ),
    );
  }
}

/// A round badge with initials.
class SelamInitials extends StatelessWidget {
  const SelamInitials(
      {required this.name,
      this.size = 40,
      this.background,
      this.foreground,
      super.key,});

  final String? name;
  final double size;
  final Color? background;
  final Color? foreground;

  @override
  Widget build(BuildContext context) {
    return ExcludeSemantics(
      child: Container(
        width: size,
        height: size,
        alignment: Alignment.center,
        decoration: BoxDecoration(
            color: background ?? SelamColors.tealSoft, shape: BoxShape.circle,),
        child: Text(
          initialsOf(name),
          style: TextStyle(
            fontFamily: 'packages/selam_ui/Inter',
            fontWeight: FontWeight.w700,
            fontSize: size * 0.36,
            color: foreground ?? SelamColors.tealDeep,
          ),
        ),
      ),
    );
  }
}

/// The top of each main screen: the app's mark and name, then the signed-in
/// person's initials and a sign-out button.
class SelamAppHeader extends StatelessWidget {
  const SelamAppHeader({
    required this.appName,
    required this.userName,
    required this.onSignOut,
    this.trailing = const <Widget>[],
    super.key,
  });

  final String appName;
  final String? userName;
  final VoidCallback onSignOut;
  final List<Widget> trailing;

  @override
  Widget build(BuildContext context) {
    final ThemeData theme = Theme.of(context);
    return Padding(
      padding: const EdgeInsets.only(bottom: SelamSpacing.md),
      child: Row(
        children: <Widget>[
          Container(
            width: 36,
            height: 36,
            decoration: const BoxDecoration(
                color: SelamColors.night, shape: BoxShape.circle,),
            child: const Icon(Icons.monitor_heart_outlined,
                color: Colors.white, size: 20,),
          ),
          const SizedBox(width: SelamSpacing.sm + SelamSpacing.xs),
          Expanded(child: Text(appName, style: theme.textTheme.titleMedium)),
          ...trailing,
          if (userName != null)
            Semantics(
              label: 'Signed in as $userName',
              child: Padding(
                padding: const EdgeInsets.only(left: SelamSpacing.sm),
                child: SelamInitials(name: userName, size: 40),
              ),
            ),
          IconButton(
              tooltip: 'Sign out',
              icon: const Icon(Icons.logout),
              onPressed: onSignOut,),
        ],
      ),
    );
  }
}

/// A page's large title, with an optional line under it.
class SelamPageTitle extends StatelessWidget {
  const SelamPageTitle(this.title, {this.subtitle, super.key});

  final String title;
  final String? subtitle;

  @override
  Widget build(BuildContext context) {
    final ThemeData theme = Theme.of(context);
    return Padding(
      padding:
          const EdgeInsets.only(top: SelamSpacing.sm, bottom: SelamSpacing.md),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: <Widget>[
          Semantics(
              header: true,
              child: Text(title, style: theme.textTheme.headlineLarge),),
          if (subtitle != null)
            Text(subtitle!, style: theme.textTheme.bodySmall),
        ],
      ),
    );
  }
}

/// A pill-shaped search field.
class SelamSearchField extends StatelessWidget {
  const SelamSearchField(
      {required this.hint, required this.onChanged, super.key,});

  final String hint;
  final ValueChanged<String> onChanged;

  @override
  Widget build(BuildContext context) {
    final OutlineInputBorder none = OutlineInputBorder(
      borderRadius: BorderRadius.circular(SelamRadius.pill),
      borderSide: BorderSide.none,
    );
    return Padding(
      padding: const EdgeInsets.only(bottom: SelamSpacing.md),
      child: TextField(
        onChanged: onChanged,
        textInputAction: TextInputAction.search,
        decoration: InputDecoration(
          hintText: hint,
          fillColor: SelamColors.well,
          suffixIcon: const Icon(Icons.search, color: SelamColors.mute),
          border: none,
          enabledBorder: none,
          focusedBorder: OutlineInputBorder(
            borderRadius: BorderRadius.circular(SelamRadius.pill),
            borderSide: const BorderSide(color: SelamColors.teal, width: 2),
          ),
        ),
      ),
    );
  }
}

/// One bar of a [SelamStatCard]: a real count, with its label.
class StatBar {
  const StatBar(
      {required this.label, required this.value, required this.color,});

  final String label;
  final int value;
  final Color color;
}

/// A figure on a white card: an icon, what it counts, the number, a line of
/// context and, when given, bars that break the number down.
class SelamStatCard extends StatelessWidget {
  const SelamStatCard({
    required this.icon,
    required this.label,
    required this.value,
    this.caption,
    this.bars = const <StatBar>[],
    this.onTap,
    super.key,
  });

  final IconData icon;
  final String label;
  final int value;
  final String? caption;
  final List<StatBar> bars;
  final VoidCallback? onTap;

  @override
  Widget build(BuildContext context) {
    final ThemeData theme = Theme.of(context);
    final int top =
        bars.fold<int>(0, (int m, StatBar b) => b.value > m ? b.value : m);
    final String breakdown =
        bars.map((StatBar b) => '${b.label} ${b.value}').join(', ');
    return SelamSurface(
      onTap: onTap,
      child: Semantics(
        container: true,
        label:
            '$label: $value${caption == null ? '' : ', $caption'}${bars.isEmpty ? '' : '. $breakdown'}',
        child: ExcludeSemantics(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: <Widget>[
              Row(
                children: <Widget>[
                  Container(
                    width: 36,
                    height: 36,
                    decoration: const BoxDecoration(
                        color: SelamColors.well, shape: BoxShape.circle,),
                    child: Icon(icon, size: 18, color: SelamColors.ink),
                  ),
                  const SizedBox(width: SelamSpacing.sm + SelamSpacing.xs),
                  Expanded(
                      child: Text(label, style: theme.textTheme.titleMedium),),
                ],
              ),
              const SizedBox(height: SelamSpacing.md),
              Row(
                crossAxisAlignment: CrossAxisAlignment.end,
                children: <Widget>[
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: <Widget>[
                        Text('$value', style: theme.textTheme.displaySmall),
                        if (caption != null)
                          Text(caption!, style: theme.textTheme.bodySmall),
                      ],
                    ),
                  ),
                  if (bars.isNotEmpty)
                    SizedBox(
                      height: 64,
                      child: Row(
                        crossAxisAlignment: CrossAxisAlignment.end,
                        children: <Widget>[
                          for (final StatBar b in bars)
                            Padding(
                              padding: const EdgeInsets.only(
                                  left: SelamSpacing.xs + 2,),
                              child: Tooltip(
                                message: '${b.label}: ${b.value}',
                                child: Container(
                                  width: 16,
                                  // An empty group still shows a stub, so the bars line up.
                                  height: top == 0 ? 6 : 6 + 58 * b.value / top,
                                  decoration: BoxDecoration(
                                    color: b.value == 0
                                        ? SelamColors.line
                                        : b.color,
                                    borderRadius: BorderRadius.circular(
                                        SelamRadius.field / 2,),
                                  ),
                                ),
                              ),
                            ),
                        ],
                      ),
                    ),
                ],
              ),
              if (bars.isNotEmpty) ...<Widget>[
                const SizedBox(height: SelamSpacing.sm),
                Wrap(
                  spacing: SelamSpacing.md,
                  runSpacing: SelamSpacing.xs,
                  children: <Widget>[
                    for (final StatBar b in bars)
                      Row(
                        mainAxisSize: MainAxisSize.min,
                        children: <Widget>[
                          Container(
                            width: 8,
                            height: 8,
                            decoration: BoxDecoration(
                                color: b.color, shape: BoxShape.circle,),
                          ),
                          const SizedBox(width: SelamSpacing.xs),
                          Text('${b.label} ${b.value}',
                              style: theme.textTheme.bodySmall,),
                        ],
                      ),
                  ],
                ),
              ],
            ],
          ),
        ),
      ),
    );
  }
}
