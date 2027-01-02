"""Run with python -B -m unittest discover -s infra/display/tests. No service access."""
import hashlib
import json
from pathlib import Path
import sys
import unittest
from unittest.mock import Mock, patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import public_assets as assets


def photo(index):
    key = f'mall4cloud/morrow/ready/1/111/{index}/11111111-1234-4567-abcd-{index:012d}'
    path = Mock(spec=Path)
    path.is_file.return_value = True
    path.is_symlink.return_value = False
    path.read_bytes.return_value = b'photo'
    path.stat.return_value.st_size = 5
    return key, (path, {'type': 'image/jpeg', 'size': 5, 'sha256': hashlib.sha256(b'photo').hexdigest()})


class PublicMediaTest(unittest.TestCase):
    def test_local_manifest_and_primary_images(self):
        origin = 'http://127.0.0.1:19000'
        with patch.object(assets, 'request', side_effect=AssertionError('unexpected network')):
            files, docs = assets.load_assets(assets.CAT.parent / 'media', origin)
        self.assertEqual(len(files), 1457)
        self.assertEqual(len({p for p, _ in files.values()}), 1148)
        self.assertEqual(len(docs), 864)
        self.assertEqual(len({d['shopId'] for d in docs.values()}), 24)
        self.assertTrue(all(d['mainImgUrl'].startswith(origin + '/mall4cloud/morrow/ready/')
                            and key == str(d['spuId']) for key, d in docs.items()))

    def test_sigv4_includes_port_content_and_precondition(self):
        key, (_, item) = photo(5)
        signed = assets._signed_headers(19001, '/' + key, item, 'fake-id', 'fake-secret', '20270103T120102Z')
        self.assertEqual(signed['host'], '127.0.0.1:19001')
        self.assertEqual(signed['if-none-match'], '*')
        self.assertEqual(signed['Authorization'], (
            'AWS4-HMAC-SHA256 Credential=fake-id/20270103/us-east-1/s3/aws4_request, '
            'SignedHeaders=content-type;host;if-none-match;x-amz-content-sha256;x-amz-date, '
            'Signature=06eb234408c4658750fe1cdb15ded56c5d009d535dec9403552f8fac1401e2ff'))

    def test_no_put_until_all_objects_preflight(self):
        files = dict((photo(1), photo(2)))
        for result in ((200, b'wrong', 'image/jpeg'), (200, b'photo', 'image/png'),
                       (403, b'', ''), (500, b'', ''), (302, b'', '')):
            def read(port, path, method='GET', *args):
                self.assertEqual(method, 'GET')
                return (404, b'', '') if path == '/' + next(iter(files)) else result

            with self.subTest(result=result), patch.object(assets, 'request', side_effect=read), \
                    self.assertRaises(ValueError):
                assets.publish_media(files, 9000, 'fake-id', 'fake-secret')

    def test_idempotent_upload_and_verified_race(self):
        files = dict((photo(1), photo(2), photo(3)))
        visible = {'/' + next(iter(files))}
        writes = []

        def send(port, path, method='GET', body=None, headers=None):
            self.assertEqual(port, 9000)
            if method == 'PUT':
                self.assertNotIn(path, visible)
                self.assertEqual(headers['if-none-match'], '*')
                self.assertEqual(headers['x-amz-content-sha256'], hashlib.sha256(body).hexdigest())
                self.assertIn('AWS4-HMAC-SHA256', headers['Authorization'])
                visible.add(path)
                writes.append(path)
                return (200 if len(writes) == 1 else 412), b'', ''
            self.assertEqual(method, 'GET')
            return (200, b'photo', 'image/jpeg') if path in visible else (404, b'', '')

        with patch.object(assets, 'request', side_effect=send):
            self.assertEqual(assets.inspect_media(files, 9000), 1)
            for _ in range(2):
                self.assertEqual(assets.publish_media(files, 9000, 'fake-id', 'fake-secret'), 3)
        self.assertEqual(len(writes), 2)

    def test_refuse_unverified_or_different_existing_object(self):
        for status, after in [(412, (200, b'other', 'image/jpeg')), (201, (404, b'', ''))]:
            responses = [(404, b'', ''), (status, b'', ''), after]
            with patch.object(assets, 'request', side_effect=responses) as fetch, self.assertRaises(ValueError):
                assets.publish_media(dict([photo(2)]), 9000, 'fake-id', 'fake-secret')
            self.assertEqual(fetch.call_count, 3)

    def test_reject_changed_local_data_and_nonpublic_keys(self):
        key, (path, metadata) = photo(3)
        path.read_bytes.return_value = b'wrong'
        with patch.object(assets, 'request', return_value=(404, b'', '')) as fetch:
            for target in (key, 'morrow-private/' + key, key + '?uploadId=1', key + '/../other'):
                with self.subTest(target=target), self.assertRaises(ValueError):
                    assets.publish_media({target: (path, metadata)}, 9000, 'fake-id', 'fake-secret')
            fetch.assert_called_once_with(9000, '/' + key)

    def test_transport_constrained_to_loopback(self):
        with patch.object(assets.http.client, 'HTTPConnection') as connection:
            response = connection.return_value.getresponse.return_value
            response.status, response.read.return_value = 200, b'photo'
            response.getheader.return_value = 'image/jpeg; charset=UTF-8'
            self.assertEqual(assets.request(9000, '/photo'), (200, b'photo', 'image/jpeg'))
            connection.assert_called_once_with('127.0.0.1', 9000, timeout=45)
            connection.return_value.close.assert_called_once()
            for url in ('https://unrelated.example', '//unrelated.example'):
                with self.assertRaises(ValueError):
                    assets.request(9000, url)


def doc(i):
    return dict(spuId=i, shopId=9, categoryId=3, primaryCategoryId=1, secondaryCategoryId=2,
                mainImgUrl='http://127.0.0.1:19000/image', spuName='展示', spuStatus=1, priceFee=100,
                hasStock=True, colors=['红'], stock=10)


class IndexTest(unittest.TestCase):
    def setUp(self):
        self.live = {'8000': doc(8000)}
        self.batches = []
        self.race = None
        self.search_count = None
        mock = patch.object(assets, 'request', side_effect=self.es)
        self.http = mock.start()
        self.addCleanup(mock.stop)

    def es(self, port, path, method, body, headers):
        self.assertEqual((port, method), (9200, 'POST'))
        self.assertTrue(headers['Authorization'].startswith('Basic '))
        if path == '/product/_mget':
            ids = json.loads(body)['ids']
            self.assertLessEqual(len(ids), 100)
            result = {'docs': [{'_id': key, 'found': key in self.live, '_source': self.live.get(key)}
                               for key in ids]}
        elif path == '/product/_bulk?refresh=wait_for':
            self.assertEqual(headers['Content-Type'], 'application/x-ndjson')
            self.assertTrue(body.endswith(b'\n'))
            lines = [json.loads(line) for line in body.splitlines()]
            self.assertLessEqual(len(lines), 200)
            self.batches.append(len(lines) // 2)
            results = []
            for action, record in zip(lines[::2], lines[1::2]):
                key = str(record['spuId'])
                self.assertEqual(action, {'create': {'_id': key}})
                self.assertNotIn(key, self.live)
                self.live[key] = self.race or record
                results.append({'create': {'_id': key, 'status': 409 if self.race else 201}})
            result = {'items': results}
        else:
            self.assertEqual(path, '/product/_search')
            query = json.loads(body)
            self.assertIs(query['track_total_hits'], True)
            keys = set(query['query']['ids']['values'])
            count = len(keys.intersection(self.live)) if self.search_count is None else self.search_count
            result = {'hits': {'total': {'relation': 'eq', 'value': count}}}
        return 200, json.dumps(result).encode(), 'application/json'

    def test_creates_missing_only_in_batches_preserves_existing_data(self):
        self.live['1'] = dict(doc(1), spuId='1', priceFee='100', stock=7)
        docs = {str(i): doc(i) for i in range(1, 105)}
        self.assertEqual(assets.scan_index(docs, 9200, 'fake'), list(docs)[1:])
        for _ in range(2):
            self.assertEqual(assets.publish_index(docs, 9200, 'fake'), 104)
        self.assertEqual(self.batches, [100, 3])
        self.assertEqual(self.live['1']['stock'], 7)
        self.assertEqual(self.live['2']['colors'], ['红'])
        self.assertEqual(self.live['8000'], doc(8000))

    def test_conflict_in_last_batch_stops_all_writes(self):
        docs = {str(i): doc(i) for i in range(1, 102)}
        for field in assets.FIELDS:
            self.live['101'] = dict(doc(101), **{field: 'different'})
            with self.subTest(field=field), self.assertRaises(ValueError):
                assets.publish_index(docs, 9200, 'fake')
        self.assertEqual(self.batches, [])

    def test_race_requires_identical_core_fields(self):
        self.race = doc(1)
        self.assertEqual(assets.publish_index({'1': doc(1)}, 9200, 'fake'), 1)
        self.race = dict(doc(2), shopId=42)
        with self.assertRaises(ValueError):
            assets.publish_index({'2': doc(2)}, 9200, 'fake')
        self.assertEqual(self.live['2']['shopId'], 42)
        self.assertEqual(self.batches, [1, 1])

    def test_reads_and_search_are_both_required(self):
        with self.assertRaises(ValueError):
            assets.verify_index({'1': doc(1)}, 9200, 'fake')
        self.live['1'] = doc(1)
        self.search_count = 0
        with self.assertRaises(ValueError):
            assets.verify_index({'1': doc(1)}, 9200, 'fake')
        self.assertEqual(self.batches, [])

    def test_invalid_mget_cannot_be_treated_as_absent(self):
        for row in ({'_id': '1', 'error': 'read failed', 'found': False},
                    {'_id': '2', 'found': False}, {'_id': '1'}):
            self.http.side_effect = None
            self.http.return_value = (200, json.dumps({'docs': [row]}).encode(), 'application/json')
            with self.assertRaises(ValueError):
                assets.publish_index({'1': doc(1)}, 9200, 'fake')
        self.assertEqual(self.http.call_count, 3)


if __name__ == '__main__':
    unittest.main()
