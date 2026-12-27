import 'package:material_ui/material_ui.dart';
import 'package:selam_core/selam_core.dart';
import 'package:selam_doctor/inpatients_screen.dart';
import 'package:selam_nurse/ward_screen.dart';

import 'collaboration.dart';
import 'screens/billing.dart';
import 'screens/clinic.dart';
import 'screens/imaging.dart';
import 'screens/laboratory.dart';
import 'screens/messages.dart';
import 'screens/pharmacy.dart';
import 'screens/plans.dart';
import 'screens/tasks.dart';
import 'screens/wards.dart';

const String appName = 'Selam Staff';

/// One area of work. It is shown to people holding one of its permissions;
/// the services check every call again.
class Section {
  const Section(this.label, this.icon, this.allowed, this.build, {this.ownHeader = false, this.waiting});

  final String label;
  final IconData icon;
  final bool Function(SessionUser u) allowed;
  final Widget Function() build;

  /// The ward screens bring their own page and header.
  final bool ownHeader;

  /// How many things here wait for this person, shown on the bar.
  final int Function(Collaboration work)? waiting;
}

bool _any(SessionUser u, List<String> permissions) => permissions.any(u.hasPermission);

bool _nursing(SessionUser u) => u.canAdministerMedication;

/// In the order a person with several finds most useful; the first they hold
/// is where the app opens.
final List<Section> sections = <Section>[
  Section('Ward', Icons.monitor_heart_outlined, _nursing, () => const WardScreen(appName: appName, chartActions: chartPlans), ownHeader: true),
  Section(
    'Inpatients',
    Icons.monitor_heart_outlined,
    (SessionUser u) => !_nursing(u) && _any(u, <String>['encounter.document', 'observation.record']),
    () => const InpatientsScreen(appName: appName, chartActions: chartPlans),
    ownHeader: true,
  ),
  Section('Queue', Icons.format_list_numbered,
      (SessionUser u) => _any(u, <String>['queue.manage', 'queue.call', 'triage.record']), () => const QueueScreen(),),
  Section('Appointments', Icons.event_outlined,
      (SessionUser u) => _any(u, <String>['appointment.manage', 'queue.manage']), () => const AppointmentsScreen(),),
  Section('Laboratory', Icons.science_outlined,
      (SessionUser u) => _any(u, <String>['lab.collect', 'lab.process', 'lab.verify']), () => const LaboratoryScreen(),),
  Section('Radiology', Icons.document_scanner_outlined,
      (SessionUser u) => _any(u, <String>['imaging.perform', 'imaging.report']), () => const ImagingScreen(),),
  Section('Pharmacy', Icons.medication_outlined, (SessionUser u) => u.hasPermission('pharmacy.dispense'),
      () => const PharmacyScreen(),),
  Section('Stock', Icons.inventory_2_outlined,
      (SessionUser u) => _any(u, <String>['stock.manage', 'pharmacy.dispense']), () => const StockScreen(),),
  Section('Billing', Icons.receipt_long_outlined,
      (SessionUser u) => _any(u, <String>['billing.collect', 'billing.invoice']), () => const BillingScreen(),),
  Section('Prices', Icons.sell_outlined, (SessionUser u) => _any(u, <String>['tariff.manage', 'billing.approve']),
      () => const PricesScreen(),),
  Section('Plans', Icons.flag_outlined, leadsPlans, () => const PlansScreen()),
  Section('Beds', Icons.bed_outlined,
      (SessionUser u) => _any(u, <String>['admission.manage', 'admission.request', 'ward.manage']),
      () => const BedsScreen(),),
  Section('Patients', Icons.people_outline, (SessionUser u) => u.hasPermission('patient.read'),
      () => const PatientsScreen(),),
  Section('Branches', Icons.apartment_outlined, (SessionUser u) => u.hasPermission('facility.manage'),
      () => const BranchesScreen(),),
];

/// Everyone on the staff has these, whatever else they may do.
final List<Section> shared = <Section>[
  Section('Messages', Icons.forum_outlined, isStaff, () => const MessagesScreen(),
      waiting: (Collaboration w) => w.unread,),
  Section('Tasks', Icons.task_alt, isStaff, () => const TasksScreen(), waiting: (Collaboration w) => w.openTasks),
];

/// The app opens on the person's first area of work. Messages and tasks come
/// after the second, so they and their counts are always on the bar.
List<Section> sectionsFor(SessionUser u) {
  final List<Section> work = sections.where((Section s) => s.allowed(u)).toList();
  return work..insertAll(work.length < 2 ? work.length : 2, shared.where((Section s) => s.allowed(u)));
}
