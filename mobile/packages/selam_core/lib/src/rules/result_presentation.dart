import '../models/result_summary.dart';

/// How a laboratory result is shown to a patient on their own phone.
///
/// A panic value is never shown as a number here. The patient is told to
/// contact the hospital and the clinician gets the value, because reading a
/// critical potassium on a bus with no context helps nobody. The rule lives in
/// shared code so the application and the web portal cannot disagree.
enum ResultTone { ready, pending, urgent }

class ResultPresentation {
  const ResultPresentation({
    required this.title,
    required this.badge,
    required this.tone,
    required this.body,
    required this.showsValue,
  });

  final String title;
  final String badge;
  final ResultTone tone;
  final String body;
  final bool showsValue;
}

ResultPresentation presentResult(ResultSummary result) {
  switch (result.state) {
    case ResultState.contactYourDoctor:
      return ResultPresentation(
        title: result.name,
        badge: 'Call the hospital',
        tone: ResultTone.urgent,
        body: 'This result needs to be discussed with your doctor today. '
            'Call the number on your appointment card or come to the outpatient desk.',
        showsValue: false,
      );
    case ResultState.reporting:
      return ResultPresentation(
        title: result.name,
        badge: 'Being reported',
        tone: ResultTone.pending,
        body: 'The test is complete and a specialist is writing the report. '
            'You will be notified when it is ready.',
        showsValue: false,
      );
    case ResultState.ready:
      return ResultPresentation(
        title: result.name,
        badge: 'Ready',
        tone: ResultTone.ready,
        body: 'Your result is ready to view. Your doctor can explain what it means at your next visit.',
        showsValue: true,
      );
  }
}
