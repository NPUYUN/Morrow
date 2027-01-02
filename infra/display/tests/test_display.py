"""Offline data, SQL and import orchestration regressions. No private env file required."""
from contextlib import ExitStack
import io
from pathlib import Path
import subprocess
import sys
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import import_display as app
import catalog_sql as db


class DisplayTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.origin = 'http://127.0.0.1:19000'
        cls.tables, cls.files, cls.docs = app.offline(cls.origin)

    def test_inventory_and_cache_scope(self):
        self.assertEqual(23, len(self.tables))
        self.assertEqual(17999, sum(len(x['rows']) for x in self.tables.values()))
        self.assertEqual(400086, sum(item['stock'] for item in self.docs.values()))
        self.assertEqual(864, len({item['mainImgUrl'] for item in self.docs.values()}))
        keys = app.cache_keys(self.tables)
        self.assertIn('mall4cloud_product:category_list_all_of_shop:shopId:::0', keys)
        self.assertEqual(269, len(keys))
        self.assertTrue(all('*' not in k and k.startswith(('mall4cloud_product:category_list',
                            'mall4cloud_multishop:')) for k in keys))

    def test_catalogue_hashes_are_mandatory(self):
        for name in app.catalog_data.DIGESTS:
            with self.subTest(name=name), patch.dict(app.catalog_data.DIGESTS, {name: '0' * 64}):
                with self.assertRaisesRegex(ValueError, 'checksum'):
                    app.catalog_data.read_bundle()

    def test_append_only_sql(self):
        lines = list(db.statements(self.tables, self.origin, 'insert'))
        self.assertTrue(lines[-1].startswith('COMMIT;'))
        inserts = [s for s in lines if s.startswith('INSERT INTO mall4cloud_')]
        self.assertEqual(len(inserts), 24)  # 23 tables + derived shop name reservations
        self.assertTrue(all('SELECT' in s and 'DUPLICATE' not in s for s in inserts))
        self.assertFalse(any(s.startswith(('TRUNCATE', 'REPLACE', 'DELETE', 'DROP')) for s in lines))
        self.assertTrue(all(s.startswith('UPDATE mall4cloud_leaf.leaf_alloc SET max_id=')
                            for s in lines if s.startswith('UPDATE')))
        stock = next(s for s in inserts if 'sku_stock ' in s)
        self.assertIn('sku_id', stock)
        self.assertNotIn('stock_id', stock)
        self.assertTrue(any('morrow_shop_name_claim' in s and 'shop_name=s.shop_name' in s
                            for s in lines[:lines.index(inserts[0])]))
        self.assertTrue(any('GET_LOCK' in s for s in lines))
        self.assertTrue(any('COUNT(DISTINCT' in s for s in lines[lines.index(inserts[-1]):]))
        self.assertNotIn('mall4cloud_auth.', '\n'.join(inserts))

    def test_mysql_does_not_echo_secrets_or_continue_after_failure(self):
        result = subprocess.CompletedProcess([], 1, b'checking migration\n', b'ERROR 3819: private SQL')
        with patch.object(db.subprocess, 'run', return_value=result) as call:
            with self.assertRaisesRegex(ValueError, '3819') as caught:
                db.execute('mysql', self.tables, self.origin, 'probe')
            self.assertNotIn('private SQL', str(caught.exception))
            self.assertNotIn('--force', call.call_args.args[0][-1])
            self.assertIn('--skip-reconnect', call.call_args.args[0][-1])

    def test_partial_catalogue_refused(self):
        with patch.object(db.subprocess, 'run', return_value=subprocess.CompletedProcess([], 0, b'1\n', b'')):
            with self.assertRaisesRegex(ValueError, 'Partial'):
                db.execute('mysql', self.tables, self.origin, 'probe')

    def test_settings_reject_live_payment_and_non_origin_paths(self):
        cfg = dict.fromkeys(('MINIO_ROOT_USER', 'MINIO_ROOT_PASSWORD', 'ELASTIC_PASSWORD',
                             'MORROW_FEIGN_KEY', 'MORROW_FEIGN_SECRET'), 'dummy')
        cfg.update(MORROW_COMPOSE_PROJECT='morrow-complete', MORROW_PAYMENT_ADAPTER='disabled',
                   MINIO_PUBLIC_BUCKET='mall4cloud', MINIO_PRIVATE_BUCKET='morrow-private',
                   MORROW_FILE_PUBLIC_ORIGIN='http://127.0.0.1:9000', MORROW_ELASTIC_PORT='9200')
        app.validate_settings(cfg)
        for key, value in [('MORROW_PAYMENT_ADAPTER', 'live'), ('MINIO_PUBLIC_BUCKET', 'uploads'),
                           ('MORROW_FILE_PUBLIC_ORIGIN', 'https://store.invalid'),
                           ('MORROW_FILE_PUBLIC_ORIGIN', 'https://shop.example.org/media?private=1')]:
            with self.subTest(key=key), self.assertRaises(ValueError):
                app.validate_settings({**cfg, key: value})

    def simulate(self, action, state, missing, present, fail_media=False):
        calls = []
        cfg = {'MORROW_COMPOSE_PROJECT': 'morrow-complete', 'MORROW_FILE_PUBLIC_ORIGIN': self.origin,
               'MORROW_ELASTIC_PORT': '9200', 'ELASTIC_PASSWORD': 'dummy',
               'MINIO_ROOT_USER': 'dummy', 'MINIO_ROOT_PASSWORD': 'dummy'}

        def sql(_, tables, origin, mode):
            calls.append(mode)
            return state

        def upload(*args):
            calls.append('upload')
            if fail_media:
                raise ValueError('object conflict')

        self.calls = calls
        with ExitStack() as stack:
            mock = lambda *a, **kw: stack.enter_context(patch.object(*a, **kw))
            mock(sys, 'stdout', io.StringIO())
            mock(db, 'execute', side_effect=sql)
            mock(app, 'services', return_value={'mysql': 'mysql', 'redis': 'redis'})
            mock(app.media, 'scan_index', return_value=missing)
            mock(app.media, 'inspect_media', return_value=present)
            mock(app.media, 'publish_media', side_effect=upload)
            mock(app, 'refresh_categories', side_effect=lambda *args: calls.append('cache'))
            mock(app, 'fix_missing_index', side_effect=lambda *args: calls.append('index'))
            mock(app.media, 'verify_index')
            mock(app, 'verify_storefront')
            app.run(action, cfg, self.tables, self.files, self.docs)
        return calls

    def test_plan_and_verify_never_publish(self):
        self.assertEqual(['probe', 'plan'], self.simulate('plan', 'NEW', list(self.docs), 0))
        self.assertEqual(['probe', 'verify'], self.simulate('verify', 'MATCHED', [], len(self.files)))

    def test_es_conflict_before_media_or_database(self):
        with self.assertRaisesRegex(ValueError, 'overlap'):
            self.simulate('apply', 'NEW', list(self.docs)[1:], 0)
        self.assertEqual(['probe', 'plan'], self.calls)

    def test_media_failure_stops_before_database(self):
        with self.assertRaisesRegex(ValueError, 'object conflict'):
            self.simulate('apply', 'NEW', list(self.docs), 0, fail_media=True)
        self.assertEqual(['probe', 'plan', 'upload'], self.calls)

    def test_first_run_and_resume_after_database_commit(self):
        self.assertEqual(['probe', 'plan', 'upload', 'insert', 'verify', 'cache', 'index'],
                         self.simulate('apply', 'NEW', list(self.docs), 0))
        self.assertEqual(['probe', 'verify', 'verify', 'cache', 'index'],
                         self.simulate('apply', 'MATCHED', list(self.docs), len(self.files)))

    def test_missing_index_uses_live_projection(self):
        sid, original = next(iter(self.docs.items()))
        live = {**original, 'colors': ['from-service']}
        cfg = {'MORROW_ELASTIC_PORT': '9200', 'ELASTIC_PASSWORD': 'dummy',
               'MORROW_FEIGN_KEY': 'header', 'MORROW_FEIGN_SECRET': 'dummy'}
        with patch.object(app.media, 'scan_index', return_value=[sid]), \
                patch.object(app.cloud, 'get_data', return_value=live), \
                patch.object(app.time, 'sleep'), patch.object(app.media, 'publish_index') as publish:
            self.assertEqual(1, app.fix_missing_index(self.docs, cfg))
            self.assertEqual({sid: live}, publish.call_args.args[0])
            live['shopId'] = 1
            with self.assertRaisesRegex(ValueError, 'Live product'):
                app.fix_missing_index(self.docs, cfg)
            publish.assert_called_once()


if __name__ == '__main__':
    unittest.main()
