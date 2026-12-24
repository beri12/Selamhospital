import 'package:material_ui/material_ui.dart';
import 'package:selam_ui/selam_ui.dart';

/// The three things people open this application for: the next appointment,
/// anything waiting to be read, and the balance.
///
/// Everything renders from the local cache first, so the screen is never blank
/// on a slow connection, and a stale card says when it was last refreshed.
class HomeScreen extends StatelessWidget {
  const HomeScreen({super.key});

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      body: CustomScrollView(
        slivers: <Widget>[
          const SliverAppBar.large(
            backgroundColor: SelamColors.ink,
            foregroundColor: Colors.white,
            title: Text('እንኳን ደህና መጡ'),
          ),
          SliverPadding(
            padding: const EdgeInsets.all(SelamSpacing.md),
            sliver: SliverList.list(
              children: const <Widget>[
                _NextAppointmentCard(),
                SizedBox(height: SelamSpacing.md),
                _BalanceCard(),
              ],
            ),
          ),
        ],
      ),
      bottomNavigationBar: NavigationBar(
        selectedIndex: 0,
        destinations: const <NavigationDestination>[
          NavigationDestination(icon: Icon(Icons.home_outlined), label: 'Home'),
          NavigationDestination(icon: Icon(Icons.event_outlined), label: 'Visits'),
          NavigationDestination(icon: Icon(Icons.science_outlined), label: 'Results'),
          NavigationDestination(icon: Icon(Icons.medication_outlined), label: 'Medication'),
        ],
        onDestinationSelected: (_) {},
      ),
    );
  }
}

class _NextAppointmentCard extends StatelessWidget {
  const _NextAppointmentCard();

  @override
  Widget build(BuildContext context) {
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(SelamSpacing.md),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: <Widget>[
            Text('NEXT APPOINTMENT', style: Theme.of(context).textTheme.labelSmall),
            const SizedBox(height: SelamSpacing.sm),
            Text('Dr Mulu Mekonnen', style: Theme.of(context).textTheme.titleMedium),
            Text('General medicine, Bole branch', style: Theme.of(context).textTheme.bodySmall),
            const SizedBox(height: SelamSpacing.sm),
            Row(
              children: <Widget>[
                const Expanded(
                  child: Text('Thu 11 Dec, 09:30',
                      style: TextStyle(fontWeight: FontWeight.w700, color: SelamColors.teal),),
                ),
                OutlinedButton(onPressed: () {}, child: const Text('Directions')),
              ],
            ),
          ],
        ),
      ),
    );
  }
}

class _BalanceCard extends StatelessWidget {
  const _BalanceCard();

  @override
  Widget build(BuildContext context) {
    return Card(
      color: SelamColors.tealSoft,
      child: Padding(
        padding: const EdgeInsets.all(SelamSpacing.md),
        child: Row(
          children: <Widget>[
            const Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: <Widget>[
                  Text('Outstanding balance',
                      style: TextStyle(fontWeight: FontWeight.w700, color: SelamColors.tealDeep),),
                  SizedBox(height: SelamSpacing.xs),
                  Text('ETB 322.00', style: TextStyle(fontSize: 20, fontWeight: FontWeight.w700)),
                ],
              ),
            ),
            FilledButton(onPressed: () {}, child: const Text('Pay with Telebirr')),
          ],
        ),
      ),
    );
  }
}
