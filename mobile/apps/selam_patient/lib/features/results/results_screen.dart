import 'package:material_ui/material_ui.dart';
import 'package:selam_core/selam_core.dart';
import 'package:selam_ui/selam_ui.dart';

/// Results, as a patient sees them.
///
/// The presentation rule lives in selam_core and is unit tested, so this
/// screen cannot decide on its own to show a number it should not.
class ResultsScreen extends StatelessWidget {
  const ResultsScreen({required this.results, super.key});

  final List<ResultSummary> results;

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(title: const Text('My results')),
      body: ListView.builder(
        padding: const EdgeInsets.all(SelamSpacing.md),
        itemCount: results.length,
        itemBuilder: (BuildContext context, int index) {
          final ResultSummary result = results[index];
          final ResultPresentation p = presentResult(result);

          if (p.tone == ResultTone.urgent) {
            return Padding(
              padding: const EdgeInsets.only(bottom: SelamSpacing.md),
              child: SelamAlertBanner(
                title: p.title,
                body: p.body,
                acknowledgeLabel: 'Call the hospital',
                onAcknowledge: () {},
              ),
            );
          }

          return Card(
            margin: const EdgeInsets.only(bottom: SelamSpacing.sm),
            child: Padding(
              padding: const EdgeInsets.all(SelamSpacing.md),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: <Widget>[
                  Row(
                    children: <Widget>[
                      Expanded(child: Text(p.title, style: Theme.of(context).textTheme.titleMedium)),
                      SelamStatusChip(
                        label: p.badge,
                        tone: p.tone == ResultTone.ready ? StatusTone.success : StatusTone.caution,
                      ),
                    ],
                  ),
                  const SizedBox(height: SelamSpacing.xs),
                  Text(p.body, style: Theme.of(context).textTheme.bodySmall),

                  // Only ever rendered when the rule says so, and the server
                  // leaves the value out entirely for anything critical.
                  if (p.showsValue && result.value != null) ...<Widget>[
                    const SizedBox(height: SelamSpacing.sm),
                    Text(
                      '${result.value} ${result.unit ?? ''}',
                      style: Theme.of(context).textTheme.headlineSmall,
                    ),
                    if (result.referenceRange != null)
                      Text('Reference ${result.referenceRange}',
                          style: Theme.of(context).textTheme.bodySmall,),
                  ],
                ],
              ),
            ),
          );
        },
      ),
    );
  }
}
