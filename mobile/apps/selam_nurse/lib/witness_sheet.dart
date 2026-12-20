import 'package:material_ui/material_ui.dart';
import 'package:selam_core/selam_core.dart';
import 'package:selam_ui/selam_ui.dart';

import 'notice.dart';
import 'services.dart';

/// The second nurse witnesses a controlled medicine by signing in on this
/// phone themselves. Their session is used for this one call and ended at
/// once; the nurse who gave the dose stays signed in.
class WitnessSheet extends StatefulWidget {
  const WitnessSheet({required this.medicineName, required this.administration, super.key});

  final String medicineName;
  final Administration administration;

  @override
  State<WitnessSheet> createState() => _WitnessSheetState();
}

class _WitnessSheetState extends State<WitnessSheet> {
  final TextEditingController _username = TextEditingController();
  final TextEditingController _password = TextEditingController();
  final TextEditingController _code = TextEditingController();
  bool _busy = false;
  String? _error;

  @override
  void dispose() {
    _username.dispose();
    _password.dispose();
    _code.dispose();
    super.dispose();
  }

  Future<void> _witness() async {
    final NurseServices s = Services.of(context);
    final String? org = s.organizationCode;
    if (org == null || _username.text.trim().isEmpty || _password.text.isEmpty) {
      setState(() => _error = 'The witness enters their own username and password.');
      return;
    }
    setState(() {
      _busy = true;
      _error = null;
    });
    BorrowedSession? witness;
    try {
      witness = await s.auth.borrow(
        organizationCode: org,
        username: _username.text,
        password: _password.text,
        code: _code.text.trim(),
      );
      final Administration done = await s.ward.witness(widget.administration.id, witnessToken: witness.accessToken);
      if (mounted) {
        Navigator.of(context).pop(done);
      }
    } on ApiException catch (e) {
      setState(() => _error = e.error.code == 'MFA_REQUIRED'
          ? 'The witness must also enter the code from their authenticator app.'
          : e.error.message,);
    } on Object catch (e) {
      setState(() => _error = refusalText(e));
    } finally {
      // The password stays in the field only while this sheet is open, so the
      // witness can add their code without typing it again.
      if (witness != null) {
        await s.auth.endBorrowed(witness);
      }
      if (mounted) {
        setState(() => _busy = false);
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    final ThemeData theme = Theme.of(context);
    return Padding(
      padding: EdgeInsets.only(bottom: MediaQuery.viewInsetsOf(context).bottom),
      child: SafeArea(
        child: SingleChildScrollView(
          padding: const EdgeInsets.all(SelamSpacing.md),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: <Widget>[
              Text('Witness ${widget.medicineName}', style: theme.textTheme.headlineSmall),
              const SizedBox(height: SelamSpacing.sm),
              Text(administrationSentence(widget.administration)),
              const SizedBox(height: SelamSpacing.sm),
              const Text('The second nurse signs in here as themselves, within an hour of the dose. '
                  'Only this witness is recorded under their name; they are signed out straight after.'),
              const SizedBox(height: SelamSpacing.md),
              TextField(
                controller: _username,
                autocorrect: false,
                decoration: const InputDecoration(labelText: "Witness's username"),
              ),
              const SizedBox(height: SelamSpacing.sm),
              TextField(
                controller: _password,
                obscureText: true,
                decoration: const InputDecoration(labelText: "Witness's password"),
              ),
              const SizedBox(height: SelamSpacing.sm),
              TextField(
                controller: _code,
                keyboardType: TextInputType.number,
                maxLength: 6,
                decoration: const InputDecoration(labelText: 'Their authenticator code, if they have one'),
              ),
              if (_error != null) Notice(tone: StatusTone.critical, text: _error!),
              const SizedBox(height: SelamSpacing.md),
              FilledButton(onPressed: _busy ? null : _witness, child: const Text('Confirm as witness')),
              TextButton(
                onPressed: _busy ? null : () => Navigator.of(context).pop(),
                child: const Text('Later: it stays waiting for a witness'),
              ),
            ],
          ),
        ),
      ),
    );
  }
}
