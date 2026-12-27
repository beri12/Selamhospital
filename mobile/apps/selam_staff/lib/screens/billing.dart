import 'package:material_ui/material_ui.dart';
import 'package:selam_ui/selam_ui.dart';

import '../services.dart';
import '../staff_api.dart';
import '../widgets.dart';

/// Invoices and the cashier's own drawer, to read. Money is taken at the
/// counter, where the receipt is printed.
class BillingScreen extends StatefulWidget {
  const BillingScreen({super.key});

  @override
  State<BillingScreen> createState() => _BillingScreenState();
}

class _BillingScreenState extends State<BillingScreen> {
  String _status = 'UNPAID';

  @override
  Widget build(BuildContext context) {
    final StaffServices s = Staff.of(context);
    final bool collects = s.user.value!.hasPermission('billing.collect');
    return SectionPage(
      title: 'Billing',
      subtitle: 'Payments are taken at the counter.',
      steps: const <(String, String)>[('UNPAID', 'Unpaid'), ('OPEN', 'Being added to'), ('PAID', 'Paid')],
      step: _status,
      onStep: (String v) => setState(() => _status = v),
      child: Live<(Json?, Named)>(
        key: ValueKey<String>(_status),
        load: () async => (collects ? await s.api.shift() : null, await s.api.invoices(_status)),
        builder: (BuildContext context, (Json?, Named) data, Future<void> Function() reload) => <Widget>[
          if (collects)
            data.$1 == null
                ? const SelamNotice(tone: StatusTone.info, text: 'You have no cash drawer open.')
                : WorkCard(
                    title: 'Your drawer: ${data.$1!.text('counterName')}',
                    lines: <String>[
                      'Open since ${wardTime(data.$1!.time('openedAt')!)}',
                      'Cash expected ${money(data.$1!.number('expectedCash'), null)}',
                    ],
                  ),
          if (data.$2.rows.isEmpty) const EmptyList('No invoices here.'),
          for (final Json i in data.$2.rows)
            WorkCard(
              title: patientName(data.$2.of(i)),
              lines: <String>[
                i.text('invoiceNumber') ?? 'Not issued yet',
                joined(<String?>[
                  'Total ${money(i.number('total'), i.text('currency'))}',
                  'owed ${money(i.number('outstanding'), i.text('currency'))}',
                ]),
              ],
              chips: <Widget?>[
                if ((i.number('unpricedLines') ?? 0) > 0)
                  const SelamStatusChip(label: 'Has a charge with no price', tone: StatusTone.caution),
              ],
              onTap: () => openPage(context, i.text('invoiceNumber') ?? 'Invoice', _Invoice(i.id)),
            ),
        ],
      ),
    );
  }
}

class _Invoice extends StatelessWidget {
  const _Invoice(this.id);

  final String id;

  @override
  Widget build(BuildContext context) => Live<Json>(
        load: () => Staff.of(context).api.invoice(id),
        builder: (BuildContext context, Json i, _) => <Widget>[
          const SizedBox(height: SelamSpacing.md),
          WorkCard(
            title: 'Owed ${money(i.number('outstanding'), i.text('currency'))}',
            lines: <String>[
              words(i.text('status')),
              'Total ${money(i.number('total'), i.text('currency'))}, '
                  'paid ${money(i.number('paid'), i.text('currency'))}',
            ],
          ),
          for (final Json l in i.list('lines'))
            WorkCard(
              title: l.text('description') ?? '',
              lines: <String>[
                l.text('status') == 'UNPRICED'
                    ? '${quantity(l.number('quantity'))}, no price yet'
                    : '${quantity(l.number('quantity'))} × ${money(l.number('unitPrice'), null)} = '
                        '${money(l.number('lineTotal'), l.text('currency'))}',
              ],
            ),
          for (final Json p in i.list('payments'))
            WorkCard(
              title: '${words(p.text('method'))} ${money(p.number('amount'), p.text('currency'))}',
              lines: <String>[
                joined(<String?>[p.text('receiptNumber'), wardTime(p.time('paidAt')!), p.text('takenByName')]),
              ],
            ),
        ],
      );
}

/// Draft prices waiting for a second person's approval.
class PricesScreen extends StatelessWidget {
  const PricesScreen({super.key});

  @override
  Widget build(BuildContext context) {
    final StaffServices s = Staff.of(context);
    final bool approves = s.user.value!.hasPermission('billing.approve');
    return SectionPage(
      title: 'Prices',
      subtitle: 'Drafts waiting for approval by someone else',
      child: Live<(List<Json>, List<Json>)>(
        load: () async => (await s.api.draftPrices(), await s.api.services()),
        builder: (BuildContext context, (List<Json>, List<Json>) data, Future<void> Function() reload) {
          final Map<String, String?> names = <String, String?>{for (final Json v in data.$2) v.id: v.text('name')};
          return <Widget>[
            if (data.$1.isEmpty) const EmptyList('No prices are waiting.'),
            for (final Json t in data.$1)
              WorkCard(
                title: names[t.text('serviceId')] ?? 'Service',
                lines: <String>[
                  joined(<String?>[money(t.number('amount'), t.text('currency')), words(t.text('payerCategory'))]),
                  'From ${t.text('effectiveFrom')}'
                      '${t.text('effectiveTo') == null ? '' : ' to ${t.text('effectiveTo')}'}',
                  t.text('reason') ?? '',
                  if (t.text('createdBy') == s.user.value!.userId) 'You drafted this, so someone else must approve it.',
                ],
                actions: <Widget>[
                  if (approves && t.text('createdBy') != s.user.value!.userId) ...<Widget>[
                    StepButton(
                      label: 'Approve',
                      run: () async {
                        if (!await confirm(context, 'Approve this price?',
                            '${names[t.text('serviceId')]}: ${money(t.number('amount'), t.text('currency'))}', 'Approve',)) {
                          return false;
                        }
                        await s.api.approvePrice(t.id);
                        return true;
                      },
                      done: reload,
                    ),
                    StepButton(
                      label: 'Reject',
                      primary: false,
                      run: () async {
                        final String? why = await askText(context, 'Reject this price', 'Reason', 'Reject');
                        if (why == null) return false;
                        await s.api.rejectPrice(t.id, why);
                        return true;
                      },
                      done: reload,
                    ),
                  ],
                ],
              ),
          ];
        },
      ),
    );
  }
}
