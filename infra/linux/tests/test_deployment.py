import importlib.util
import json
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch

HERE = Path(__file__).resolve().parents[1]
ROOT = HERE.parents[1]
sys.path.insert(0, str(HERE))
import release_support as support

def load(name, filename):
    spec = importlib.util.spec_from_file_location(name, HERE / filename)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module

manage = load('linux_manage', 'manage.py')
checks = load('linux_checks', 'verify-deployment.py')

class DeploymentTests(unittest.TestCase):
    def test_current_layout(self):
        results = checks.check(ROOT)
        self.assertIn('registry reaches 730', results)
        self.assertIn('biz health matches bootstrap', results)

    def test_private_host_rejects_public_and_loopback(self):
        for value in ('auto', '127.0.0.1', '0.0.0.0', '8.8.8.8', '::1'):
            with self.subTest(value=value), self.assertRaises(ValueError):
                manage.private_host_address(value)
        self.assertEqual(str(manage.private_host_address('172.17.0.1')), '172.17.0.1')

    def test_broker_template_must_match(self):
        template = 'brokerIP1=host.docker.internal\nlistenPort=10911\n'
        rendered = manage.render_broker(template, manage.private_host_address('10.0.0.4'))
        self.assertIn('brokerIP1=10.0.0.4', rendered)
        for invalid in ('', template + template):
            with self.assertRaises(ValueError):
                manage.render_broker(invalid, '10.0.0.4')

    def test_registry_requires_exact_sql_set(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root/'infra/local').mkdir(parents=True)
            (root/'database/migrations').mkdir(parents=True)
            registry = {'formatVersion': 1, 'historyMigration': 'history.sql',
                        'migrations': [{'order': 730, 'id': 'feature.sql'}]}
            (root/'infra/local/migration-registry.json').write_text(json.dumps(registry))
            for name in ('history.sql','feature.sql'):
                (root/'database/migrations'/name).write_text('-- fixture')
            self.assertEqual(support.migrations(root), ['feature.sql'])
            (root/'database/migrations/unregistered.sql').write_text('-- fixture')
            with self.assertRaises(ValueError):
                support.migrations(root)

    def test_release_rejects_tampering_and_traversal(self):
        with tempfile.TemporaryDirectory() as tmp, \
             patch.object(support, 'required_files', return_value=['file.txt']), \
             patch.object(support, 'migrations', return_value=[]):
            root = Path(tmp)
            file = root/'file.txt'
            file.write_text('original')
            manifest = {'formatVersion': 1, 'migrations': [], 'files': {'file.txt': support.digest(file)}}
            path = root/'release-manifest.json'
            path.write_text(json.dumps(manifest))
            self.assertEqual(support.verify_release(root)['formatVersion'], 1)
            file.write_text('changed')
            with self.assertRaises(ValueError):
                support.verify_release(root)
            file.write_text('original')
            manifest['files']['../outside.txt'] = '0' * 64
            path.write_text(json.dumps(manifest))
            with self.assertRaises(ValueError):
                support.verify_release(root)

    def test_inventory_omits_private_and_untracked_files(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            for name in ('infra/local/example.yml','infra/local/.env','infra/local/private.key',
                         'infra/local/.runtime/private.json','infra/local/untracked.json'):
                path = root/name
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text('fixture')
            tracked = b'infra/local/example.yml\0infra/local/.env\0infra/local/private.key\0infra/local/.runtime/private.json\0'
            with patch.object(support.subprocess, 'check_output', return_value=tracked):
                self.assertEqual(support.source_inventory(root), ['infra/local/example.yml'])

    def test_effective_biz_port_and_health_are_consistent(self):
        app = json.loads((ROOT/'infra/linux/apps.compose.yml').read_text())['services']
        self.assertEqual(app['biz']['command'], ['--server.port=9114'])
        self.assertIn('127.0.0.1:9114/', ' '.join(app['biz']['healthcheck']['test']))

    def test_runtime_start_skips_live_seed(self):
        script = (HERE/'manage.py').read_text(encoding='utf-8')
        self.assertIn("start-infra.ps1','-SkipLiveSeed'", script)
        self.assertIn("if args.action=='init':", script)

    def test_upgrade_preserves_migration_order_and_bytes(self):
        current = {'migrations': ['a.sql'], 'files': {'database/migrations/a.sql': 'abc'}}
        newer = {'migrations': ['a.sql', 'b.sql'], 'files': {'database/migrations/a.sql': 'abc'}}
        manage.compatible_release(current, newer)
        for invalid in ({**newer, 'migrations': ['b.sql','a.sql']},
                        {**newer, 'files': {'database/migrations/a.sql': 'changed'}},
                        {'migrations': [], 'files': {}}):
            with self.assertRaises(ValueError):
                manage.compatible_release(current, invalid)

    def test_image_tag_changes_with_artifacts(self):
        files = {'infra/linux/Dockerfile': 'base'}
        files.update({f'backend/mall4cloud-{s}/target/mall4cloud-{s}.jar': s for s in manage.SERVICES})
        first = manage.image_tag({'files': files})
        files['infra/linux/Dockerfile'] = 'new-base'
        self.assertNotEqual(first, manage.image_tag({'files': files}))

    def test_settings_reject_duplicate_keys(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp)/'settings'
            path.write_text('MORROW_X=one\nMORROW_X=two\n')
            with self.assertRaises(ValueError):
                manage.read_settings(path)
            path.write_text('MORROW_X=one\nMORROW_X=one\n')
            self.assertEqual(manage.read_settings(path, allow_identical=True), {'MORROW_X': 'one'})
            path.write_text('MORROW_X=one\nMORROW_X=two\n')
            with self.assertRaises(ValueError):
                manage.read_settings(path, allow_identical=True)

if __name__ == '__main__':
    unittest.main()
