import 'package:material_ui/material_ui.dart';
import 'package:selam_core/selam_core.dart';

import '../theme/selam_colors.dart';
import '../theme/selam_spacing.dart';
import 'notice.dart';

enum _Step { credentials, code, newPassword }

/// Sign-in against the identity service: password, then the authenticator
/// code when the service asks for one, or a new password on first use.
class SelamSignInScreen extends StatefulWidget {
  const SelamSignInScreen({
    required this.title,
    required this.auth,
    required this.onSignedIn,
    this.organizationCode,
    super.key,
  });

  final String title;
  final AuthApi auth;

  /// The code remembered from the last sign-in on this phone.
  final String? organizationCode;
  final void Function(SessionUser user, String organizationCode) onSignedIn;

  @override
  State<SelamSignInScreen> createState() => _SelamSignInScreenState();
}

class _SelamSignInScreenState extends State<SelamSignInScreen> {
  final TextEditingController _org = TextEditingController();
  final TextEditingController _username = TextEditingController();
  final TextEditingController _password = TextEditingController();
  final TextEditingController _code = TextEditingController();
  final TextEditingController _newPassword = TextEditingController();
  _Step _step = _Step.credentials;
  String? _error;
  String? _notice;
  bool _busy = false;

  @override
  void initState() {
    super.initState();
    _org.text = widget.organizationCode ?? '';
  }

  @override
  void dispose() {
    for (final TextEditingController c in <TextEditingController>[_org, _username, _password, _code, _newPassword]) {
      c.dispose();
    }
    super.dispose();
  }

  Future<void> _submit() async {
    final AuthApi auth = widget.auth;
    if (_org.text.trim().isEmpty || _username.text.trim().isEmpty || _password.text.isEmpty) {
      setState(() => _error = 'Enter the organisation code, your username and your password.');
      return;
    }
    setState(() {
      _busy = true;
      _error = null;
      _notice = null;
    });
    try {
      if (_step == _Step.newPassword) {
        await auth.changeExpiredPassword(
          organizationCode: _org.text,
          username: _username.text,
          currentPassword: _password.text,
          newPassword: _newPassword.text,
        );
        _password.text = _newPassword.text;
        _newPassword.clear();
      }
      final SessionUser user = await auth.signIn(
        organizationCode: _org.text,
        username: _username.text,
        password: _password.text,
        code: _step == _Step.code ? _code.text.trim() : null,
      );
      _password.clear();
      _code.clear();
      widget.onSignedIn(user, _org.text.trim());
    } on ApiException catch (e) {
      setState(() {
        switch (e.error.code) {
          case 'MFA_REQUIRED':
            if (_step == _Step.code) {
              _error = e.error.message;
            } else {
              _step = _Step.code;
              _notice = e.error.message;
            }
          case 'PASSWORD_CHANGE_REQUIRED':
            _step = _Step.newPassword;
            _notice = e.error.message;
          default:
            _error = e.error.message;
        }
      });
    } on Object catch (e) {
      setState(() => _error = refusalText(e));
    } finally {
      if (mounted) {
        setState(() => _busy = false);
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    final ThemeData theme = Theme.of(context);
    return Scaffold(
      body: SafeArea(
        child: Center(
          child: SingleChildScrollView(
            padding: const EdgeInsets.all(SelamSpacing.lg),
            child: ConstrainedBox(
              constraints: const BoxConstraints(maxWidth: 420),
              child: AutofillGroup(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: <Widget>[
                    Text(widget.title, style: theme.textTheme.headlineLarge),
                    const SizedBox(height: SelamSpacing.xs),
                    Text('Sign in with your hospital account', style: theme.textTheme.bodyLarge),
                    const SizedBox(height: SelamSpacing.lg),
                    TextField(
                      controller: _org,
                      enabled: _step == _Step.credentials,
                      textCapitalization: TextCapitalization.characters,
                      decoration: const InputDecoration(labelText: 'Organisation code'),
                    ),
                    const SizedBox(height: SelamSpacing.md),
                    TextField(
                      controller: _username,
                      enabled: _step == _Step.credentials,
                      autocorrect: false,
                      autofillHints: const <String>[AutofillHints.username],
                      decoration: const InputDecoration(labelText: 'Username'),
                    ),
                    const SizedBox(height: SelamSpacing.md),
                    TextField(
                      controller: _password,
                      enabled: _step == _Step.credentials,
                      obscureText: true,
                      autofillHints: const <String>[AutofillHints.password],
                      decoration: InputDecoration(
                        labelText: _step == _Step.newPassword ? 'Current password' : 'Password',
                      ),
                    ),
                    if (_step == _Step.code) ...<Widget>[
                      const SizedBox(height: SelamSpacing.md),
                      TextField(
                        controller: _code,
                        autofocus: true,
                        keyboardType: TextInputType.number,
                        maxLength: 6,
                        autofillHints: const <String>[AutofillHints.oneTimeCode],
                        decoration: const InputDecoration(labelText: 'Code from your authenticator app'),
                        onSubmitted: (_) => _submit(),
                      ),
                    ],
                    if (_step == _Step.newPassword) ...<Widget>[
                      const SizedBox(height: SelamSpacing.md),
                      TextField(
                        controller: _newPassword,
                        autofocus: true,
                        obscureText: true,
                        autofillHints: const <String>[AutofillHints.newPassword],
                        decoration: const InputDecoration(labelText: 'New password'),
                      ),
                    ],
                    if (_notice != null) ...<Widget>[
                      const SizedBox(height: SelamSpacing.md),
                      Semantics(liveRegion: true, child: Text(_notice!, style: theme.textTheme.bodyMedium)),
                    ],
                    if (_error != null) ...<Widget>[
                      const SizedBox(height: SelamSpacing.md),
                      Semantics(
                        liveRegion: true,
                        child: Text(_error!, style: theme.textTheme.bodyMedium?.copyWith(color: SelamColors.critical)),
                      ),
                    ],
                    const SizedBox(height: SelamSpacing.lg),
                    FilledButton(
                      onPressed: _busy ? null : _submit,
                      child: Text(switch (_step) {
                        _Step.credentials => 'Sign in',
                        _Step.code => 'Confirm code',
                        _Step.newPassword => 'Set password and sign in',
                      },),
                    ),
                    if (_step != _Step.credentials)
                      TextButton(
                        onPressed: _busy
                            ? null
                            : () => setState(() {
                                  _step = _Step.credentials;
                                  _notice = null;
                                  _error = null;
                                  _code.clear();
                                }),
                        child: const Text('Start again'),
                      ),
                  ],
                ),
              ),
            ),
          ),
        ),
      ),
    );
  }
}
