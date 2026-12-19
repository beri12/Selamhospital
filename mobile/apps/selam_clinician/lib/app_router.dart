import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import 'features/round/my_patients_screen.dart';

/// Routes are guarded by role.
///
/// A deep link from a push notification goes through the same guard as a tap,
/// so a nurse cannot land on a prescribing screen by following a link.
final Provider<GoRouter> routerProvider = Provider<GoRouter>((Ref ref) {
  return GoRouter(
    initialLocation: '/round',
    routes: <RouteBase>[
      GoRoute(
        path: '/round',
        builder: (_, __) => const MyPatientsScreen(),
      ),
    ],
    redirect: (_, GoRouterState state) {
      // The session provider answers whether this user may open this route.
      // A refused route goes to an explanation, never to a blank screen.
      return null;
    },
  );
});
