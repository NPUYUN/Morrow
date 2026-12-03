$ErrorActionPreference = 'Stop'
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..\..')).Path
$launcher = Get-Content -LiteralPath (Join-Path $repoRoot 'infra\local\scripts\start-backend.ps1') -Raw
$runner = Get-Content -LiteralPath (Join-Path $repoRoot 'infra\local\scripts\verify-consumer-auth.ps1') -Raw
$verifier = Get-Content -LiteralPath (Join-Path $repoRoot 'infra\local\scripts\verify-consumer-auth.py') -Raw
$attributes = Get-Content -LiteralPath (Join-Path $repoRoot '.gitattributes') -Raw

foreach ($expected in @(
    '[switch] $AuthTestSink',
    "MORROW_AUTH_SMS_TEST_SINK_ENABLED -ne 'false'",
    "MORROW_PAYMENT_ADAPTER -ne 'disabled'",
    "`$desiredProfile = 'auth-test-sink'",
    '--morrow.auth.sms.test-sink.enabled=true'
)) {
    if (-not $launcher.Contains($expected)) { throw "Backend launcher lost auth test-sink guard: $expected" }
}

if (-not $runner.Contains("-SkipBuild -AuthTestSink") -or -not $runner.Contains("start-backend.ps1') -SkipBuild")) {
    throw 'Auth verification must explicitly enable the local sink and restart to the saved default profile.'
}
if (-not $runner.Contains("MORROW_AUTH_FLOW_PHONE -ne '19900000017'")) {
    throw 'Auth verification must be limited to the dedicated synthetic phone.'
}
foreach ($expected in @(
    "AUTH = 'http://127.0.0.1:9101'",
    "'/ua/local-test/sms/'",
    "'gateway-never-exposes-code'",
    'expected=(403, 404)'
)) {
    if (-not $verifier.Contains($expected)) { throw "Auth verifier lost local SMS boundary: $expected" }
}
if (-not $attributes.Contains('infra/local/clamav/*.conf text eol=lf')) {
    throw 'ClamAV configuration must have a fixed LF checkout policy.'
}

$resetRecoveryTests = @'
import importlib.util
import json
import pathlib
import sys
import unittest
from unittest.mock import Mock

path = pathlib.Path(sys.argv[1])
spec = importlib.util.spec_from_file_location('morrow_auth_verifier', path)
verifier = importlib.util.module_from_spec(spec)
spec.loader.exec_module(verifier)


class AuthResetRecoveryTests(unittest.TestCase):
    def test_confirmed_reset_does_not_request_another_reset(self):
        state = {'phase': 'resetting', 'userId': 'synthetic-user'}
        evidence, save, probe = {}, Mock(), Mock(return_value=True)
        verifier.recover_interrupted_reset(state, evidence, save, probe)
        self.assertEqual(state, {'phase': 'reset-done', 'userId': 'synthetic-user'})
        self.assertEqual(evidence['interruptedReset'], 'CONFIRMED_CHANGED')
        self.assertEqual(evidence['preInterruptionSessionRevocation'], 'NOT_RUN')
        probe.assert_called_once_with()
        save.assert_called_once_with()
        # The persisted journal only contains the same account's phase, never session credentials.
        self.assertEqual(set(json.loads(json.dumps(state))), {'phase', 'userId'})

    def test_unchanged_password_keeps_same_account_eligible_for_reset(self):
        state = {'phase': 'resetting', 'userId': 'synthetic-user'}
        evidence, save = {}, Mock()
        verifier.recover_interrupted_reset(state, evidence, save, lambda: False)
        self.assertEqual(state, {'phase': 'resetting', 'userId': 'synthetic-user'})
        self.assertEqual(evidence['interruptedReset'], 'NEEDS_RESET')
        save.assert_not_called()

    def test_uncertain_probe_does_not_advance_the_journal(self):
        state = {'phase': 'resetting', 'userId': 'synthetic-user'}
        save = Mock()
        with self.assertRaises(TimeoutError):
            verifier.recover_interrupted_reset(state, {}, save, Mock(side_effect=TimeoutError()))
        self.assertEqual(state['phase'], 'resetting')
        save.assert_not_called()

    def test_registered_flow_does_not_probe_the_new_password(self):
        state = {'phase': 'registered'}
        save, probe = Mock(), Mock()
        verifier.recover_interrupted_reset(state, {}, save, probe)
        probe.assert_not_called()
        save.assert_not_called()

    def test_only_observed_complete_flow_can_pass(self):
        self.assertEqual(verifier.auth_flow_result({
            'registrationNoImplicitSession': 'PASS', 'oldSessionsRevoked': 'PASS'}), 'passed')
        for evidence in [
            {},
            {'registrationNoImplicitSession': 'NOT_RUN', 'oldSessionsRevoked': 'PASS'},
            {'registrationNoImplicitSession': 'PASS', 'oldSessionsRevoked': 'NOT_RUN'},
            {'registrationNoImplicitSession': 'PASS', 'oldSessionsRevoked': 'PASS',
             'interruptedReset': 'CONFIRMED_CHANGED'},
        ]:
            with self.subTest(evidence=evidence):
                self.assertEqual(verifier.auth_flow_result(evidence), 'partial')


suite = unittest.defaultTestLoader.loadTestsFromTestCase(AuthResetRecoveryTests)
raise SystemExit(0 if unittest.TextTestRunner(verbosity=2).run(suite).wasSuccessful() else 1)
'@
$resetRecoveryTests | & python - (Join-Path $repoRoot 'infra\local\scripts\verify-consumer-auth.py')
if ($LASTEXITCODE -ne 0) { throw 'Offline auth reset recovery checks failed.' }

Write-Output 'Auth tooling guards, loopback-only code route and ClamAV line-ending policy passed. No service or database was used.'
