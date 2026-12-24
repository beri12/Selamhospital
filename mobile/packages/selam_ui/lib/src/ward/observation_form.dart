import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';
import 'package:selam_core/selam_core.dart';

import '../theme/selam_spacing.dart';
import '../widgets/selam_status_chip.dart';
import 'notice.dart';

/// A set of observations. It is sent live: the clinical service scores it and
/// the answer is what the nurse acts on, so the form waits for it rather than
/// queueing a score nobody has seen.
class ObservationForm extends StatefulWidget {
  const ObservationForm({required this.ward, required this.patientId, this.clock = DateTime.now, super.key});

  final WardApi ward;
  final String patientId;
  final DateTime Function() clock;

  @override
  State<ObservationForm> createState() => _ObservationFormState();
}

class _ObservationFormState extends State<ObservationForm> {
  final Map<String, TextEditingController> _f = <String, TextEditingController>{
    for (final String k in <String>['rr', 'spo2', 'sbp', 'dbp', 'hr', 'temp', 'pain', 'note']) k: TextEditingController(),
  };
  bool _onOxygen = false;
  String? _consciousness;
  bool _busy = false;
  String? _error;
  Map<String, String> _fieldErrors = <String, String>{};

  @override
  void dispose() {
    for (final TextEditingController c in _f.values) {
      c.dispose();
    }
    super.dispose();
  }

  int? _int(String k) => int.tryParse(_f[k]!.text.trim());

  Future<void> _save() async {
    final ObservationInput input = ObservationInput(
      observedAt: widget.clock(),
      respiratoryRate: _int('rr'),
      oxygenSaturation: _int('spo2'),
      onOxygen: _onOxygen,
      systolicBp: _int('sbp'),
      diastolicBp: _int('dbp'),
      heartRate: _int('hr'),
      consciousness: _consciousness,
      temperature: double.tryParse(_f['temp']!.text.trim().replaceAll(',', '.')),
      painScore: _int('pain'),
      note: _f['note']!.text,
    );
    setState(() {
      _busy = true;
      _error = null;
      _fieldErrors = <String, String>{};
    });
    try {
      final Observation saved = await widget.ward.recordObservation(widget.patientId, input);
      if (mounted) {
        Navigator.of(context).pop(saved);
      }
    } on ApiException catch (e) {
      setState(() {
        _error = e.error.message;
        _fieldErrors = e.error.fields;
      });
    } on OfflineException {
      setState(() => _error = 'Not recorded: the hospital network could not be reached. '
          'Observations are recorded live, so that the score is seen when it is taken. Try again.',);
    } finally {
      if (mounted) {
        setState(() => _busy = false);
      }
    }
  }

  Widget _number(String key, String label, String server, {bool decimal = false}) => Padding(
        padding: const EdgeInsets.only(bottom: SelamSpacing.md),
        child: TextField(
          controller: _f[key],
          keyboardType: TextInputType.numberWithOptions(decimal: decimal),
          inputFormatters: <TextInputFormatter>[
            FilteringTextInputFormatter.allow(decimal ? RegExp(r'[0-9.,]') : RegExp('[0-9]')),
          ],
          decoration: InputDecoration(labelText: label, errorText: _fieldErrors[server]),
        ),
      );

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(title: const Text('New observations')),
      body: ListView(
        padding: const EdgeInsets.all(SelamSpacing.md),
        children: <Widget>[
          const Text('All seven early warning values give a score. A missing one is recorded, but not scored.'),
          const SizedBox(height: SelamSpacing.md),
          _number('rr', 'Respiratory rate (/min)', 'respiratoryRate'),
          _number('spo2', 'SpO₂ (%)', 'oxygenSaturation'),
          SwitchListTile(
            contentPadding: EdgeInsets.zero,
            title: const Text('On supplemental oxygen'),
            value: _onOxygen,
            onChanged: (bool v) => setState(() => _onOxygen = v),
          ),
          _number('sbp', 'Systolic BP (mmHg)', 'systolicBp'),
          _number('dbp', 'Diastolic BP (mmHg)', 'diastolicBp'),
          _number('hr', 'Pulse (/min)', 'heartRate'),
          Padding(
            padding: const EdgeInsets.only(bottom: SelamSpacing.md),
            child: DropdownButtonFormField<String>(
              initialValue: _consciousness,
              decoration: InputDecoration(labelText: 'Consciousness', errorText: _fieldErrors['consciousness']),
              items: const <DropdownMenuItem<String>>[
                DropdownMenuItem<String>(value: 'ALERT', child: Text('Alert')),
                DropdownMenuItem<String>(value: 'CONFUSION', child: Text('New confusion')),
                DropdownMenuItem<String>(value: 'VOICE', child: Text('Responds to voice')),
                DropdownMenuItem<String>(value: 'PAIN', child: Text('Responds to pain')),
                DropdownMenuItem<String>(value: 'UNRESPONSIVE', child: Text('Unresponsive')),
              ],
              onChanged: (String? v) => setState(() => _consciousness = v),
            ),
          ),
          _number('temp', 'Temperature (°C)', 'temperature', decimal: true),
          _number('pain', 'Pain score (0–10)', 'painScore'),
          TextField(
            controller: _f['note'],
            maxLines: 3,
            maxLength: 1000,
            decoration: const InputDecoration(labelText: 'Note (optional)'),
          ),
          if (_error != null) SelamNotice(tone: StatusTone.critical, text: _error!),
          const SizedBox(height: SelamSpacing.md),
          FilledButton(onPressed: _busy ? null : _save, child: const Text('Record observations')),
        ],
      ),
    );
  }
}
