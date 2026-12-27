import 'package:material_ui/material_ui.dart';
import 'package:selam_ui/selam_ui.dart';

import '../services.dart';
import '../staff_api.dart';
import '../widgets.dart';

/// Prescriptions to verify. Medicines are given out at the counter, where the
/// batch is in hand, so dispensing stays at the workstation.
class PharmacyScreen extends StatelessWidget {
  const PharmacyScreen({super.key});

  @override
  Widget build(BuildContext context) => SectionPage(
        title: 'Pharmacy',
        subtitle: 'Verify here, dispense at a workstation.',
        child: Live<Named>(
          load: Staff.of(context).api.prescriptions,
          builder: (BuildContext context, Named data, Future<void> Function() reload) => <Widget>[
            if (data.rows.isEmpty) const EmptyList('No open prescriptions.'),
            for (final Json p in data.rows)
              WorkCard(
                title: patientName(data.of(p)),
                lines: <String>[
                  joined(<String?>['Prescribed ${wardTime(p.time('prescribedAt')!)}', p.text('prescriberName')]),
                  '${quantity(p.number('toVerify'))} to verify, ${quantity(p.number('toDispense'))} to dispense',
                ],
                chips: <Widget?>[
                  priorityChip(p),
                  if (p.flag('controlled'))
                    const SelamStatusChip(label: 'Controlled', tone: StatusTone.caution, icon: Icons.lock_outline),
                ],
                onTap: () async {
                  await openPage(context, patientName(data.of(p)), _Prescription(p.id));
                  await reload();
                },
              ),
          ],
        ),
      );
}

class _Prescription extends StatelessWidget {
  const _Prescription(this.id);

  final String id;

  @override
  Widget build(BuildContext context) {
    final StaffApi api = Staff.of(context).api;
    return Live<Json>(
      load: () => api.prescription(id),
      builder: (BuildContext context, Json p, Future<void> Function() reload) => <Widget>[
        Padding(
          padding: const EdgeInsets.symmetric(vertical: SelamSpacing.md),
          child: Text(joined(<String?>[words(p.text('status')), p.text('prescriberName')])),
        ),
        for (final Json i in p.list('items'))
          WorkCard(
            title: i.text('medicineName') ?? '',
            lines: <String>[
              joined(<String?>[
                i.text('dose'),
                _route(i.text('route')),
                i.text('frequency'),
                i.number('durationDays') == null ? null : '${quantity(i.number('durationDays'))} days',
              ]),
              'Quantity ${quantity(i.number('quantity'))}'
                  '${i.number('onHand') == null ? '' : ', ${quantity(i.number('onHand'))} on hand'}',
              i.text('instructions') ?? '',
              if (i.text('safetyOverrideReason') != null)
                'The doctor overrode a safety warning: ${i.text('safetyOverrideReason')}',
              if (i.text('rejectedReason') != null) 'Rejected: ${i.text('rejectedReason')}',
              if (i.text('status') == 'VERIFIED' && i.child('payment') == null) 'Waiting for payment',
            ],
            chips: <Widget?>[
              SelamStatusChip(
                label: words(i.text('status')),
                tone: i.text('status') == 'PENDING' ? StatusTone.caution : StatusTone.info,
              ),
              if (i.flag('controlled'))
                const SelamStatusChip(label: 'Controlled', tone: StatusTone.caution, icon: Icons.lock_outline),
            ],
            actions: <Widget>[
              if (i.text('status') == 'PENDING') ...<Widget>[
                StepButton(
                  label: 'Verify',
                  run: () async {
                    await api.verifyItem(id, i.id);
                    return true;
                  },
                  done: reload,
                ),
                StepButton(
                  label: 'Reject',
                  primary: false,
                  run: () async {
                    final String? why = await askText(context, 'Reject this medicine', 'Reason', 'Reject');
                    if (why == null) return false;
                    await api.rejectItem(id, i.id, why);
                    return true;
                  },
                  done: reload,
                ),
              ],
            ],
          ),
      ],
    );
  }
}

/// "ORAL" as "Oral"; an abbreviation such as IV stays in capitals.
String _route(String? code) => (code ?? '').length <= 3 ? code ?? '' : words(code);

/// What is on the shelf, by batch.
class StockScreen extends StatefulWidget {
  const StockScreen({super.key});

  @override
  State<StockScreen> createState() => _StockScreenState();
}

class _StockScreenState extends State<StockScreen> {
  String _query = '';
  String _show = 'all';

  @override
  Widget build(BuildContext context) => SectionPage(
        title: 'Stock',
        subtitle: 'Receipts and counts are recorded at a workstation.',
        above: SelamSearchField(hint: 'Medicine or batch', onChanged: (String v) => setState(() => _query = v)),
        steps: const <(String, String)>[('all', 'All'), ('expiry', 'Expired or expiring soon')],
        step: _show,
        onStep: (String v) => setState(() => _show = v),
        child: Live<List<Json>>(
          load: Staff.of(context).api.stock,
          builder: (BuildContext context, List<Json> all, _) {
            final String q = _query.trim().toLowerCase();
            final List<Json> shown = all
                .where((Json l) => _show == 'all' || l.flag('expired') || l.flag('expiringSoon'))
                .where((Json l) => '${l.text('medicineName')} ${l.text('batchNumber')}'.toLowerCase().contains(q))
                .toList();
            return <Widget>[
              if (shown.isEmpty) const EmptyList('No stock to show.'),
              for (final Json l in shown)
                WorkCard(
                  title: l.text('medicineName') ?? '',
                  lines: <String>[
                    '${quantity(l.number('available'))} × ${words(l.text('unitOfIssue')).toLowerCase()}',
                    'Batch ${l.text('batchNumber')}, expires ${l.text('expiryDate')}',
                  ],
                  chips: <Widget?>[
                    if (l.flag('expired'))
                      const SelamStatusChip(label: 'Expired', tone: StatusTone.critical, icon: Icons.block)
                    else if (l.flag('expiringSoon'))
                      const SelamStatusChip(label: 'Expiring soon', tone: StatusTone.caution, icon: Icons.schedule),
                    if (l.text('batchStatus') == 'RECALLED')
                      const SelamStatusChip(label: 'Recalled', tone: StatusTone.critical, icon: Icons.block),
                  ],
                ),
            ];
          },
        ),
      );
}
