"""Verified public catalogue I/O for a local MinIO and Elasticsearch pair.

The caller owns deployment checks, credentials and the set of authorised records.
Pass current product projections to publish_index, not the static NDJSON export.
"""
from __future__ import annotations

import base64
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone
import hashlib
import hmac
import http.client
import json
from pathlib import Path
import re


CAT = Path(__file__).resolve().parent / 'catalog'
PLACEHOLDER = 'https://files.example.invalid'
OBJECT = re.compile(r'mall4cloud/morrow/ready/[12]/[0-9]+/[0-9]+/[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}')
FIELDS = ('spuId', 'shopId', 'categoryId', 'primaryCategoryId', 'secondaryCategoryId',
          'mainImgUrl', 'spuName', 'spuStatus', 'priceFee', 'hasStock')
ASSET_LIMIT = 5_000_000
RESPONSE_LIMIT = 6 * 1024 * 1024
BATCH = 100


def _require(valid, message):
    if not valid:
        raise ValueError(message)


def _check_object(key, item):
    _require(OBJECT.fullmatch(key) and item['type'] in ('image/jpeg', 'image/png') and
             re.fullmatch('[0-9a-f]{64}', item['sha256']) and
             type(item['size']) is int and 0 < item['size'] <= ASSET_LIMIT, 'Invalid public object')


def _photo(path, item):
    _require(not path.is_symlink() and path.is_file() and path.stat().st_size == item['size'],
             'Missing or invalid public photo')
    data = path.read_bytes()
    _require(hashlib.sha256(data).hexdigest() == item['sha256'], 'Changed public photo')
    return data


def load_assets(directory: Path, origin: str) -> tuple[dict, dict]:
    """Validate local files and return object paths/metadata and the expected ES snapshot."""
    _require(re.fullmatch(r'https?://[a-zA-Z0-9.-]+(?::[0-9]{1,5})?', origin), 'Invalid media origin')
    media = json.loads((CAT / 'media.json').read_bytes())
    keys = json.loads((CAT / 'objects.json').read_bytes())
    _require(len(media) == 1457 and sorted(keys) == sorted(media), 'Unexpected public object scope')
    assets = {}
    for key, item in media.items():
        _check_object(key, item)
        path = directory / (item['sha256'] + ('.jpg' if item['type'] == 'image/jpeg' else '.png'))
        _photo(path, item)
        assets[key] = path, item

    lines = (CAT / 'product.ndjson').read_text(encoding='utf8').splitlines()
    _require(len(lines) == 1728, 'Product export is incomplete')
    docs = {}
    for action, text in zip(lines[::2], lines[1::2]):
        doc = json.loads(text)
        key = str(doc['spuId'])
        image = doc['mainImgUrl']
        _require(key.isdecimal() and json.loads(action) == {'index': {'_index': 'product', '_id': key}}
                 and key not in docs and doc['spuStatus'] == 1 and doc['priceFee'] > 0
                 and doc['hasStock'] is True and doc['stock'] > 0 and image.startswith(PLACEHOLDER + '/')
                 and image[len(PLACEHOLDER) + 1:] in assets, 'Invalid product record')
        doc['mainImgUrl'] = origin + image[len(PLACEHOLDER):]
        docs[key] = doc
    _require(len({d['mainImgUrl'] for d in docs.values()}) == len(docs)
             and len({d['shopId'] for d in docs.values()}) == 24, 'Incomplete shop coverage')
    return assets, docs


def request(port, path, method='GET', body=None, headers=None):
    """Do not follow redirects, inherit proxy configuration or log response bodies."""
    _require(type(port) is int and 0 < port <= 65535 and path.startswith('/') and not path.startswith('//'),
             'Invalid loopback request')
    connection = http.client.HTTPConnection('127.0.0.1', port, timeout=45)
    try:
        connection.request(method, path, body=body, headers=headers or {})
        response = connection.getresponse()
        data = response.read(RESPONSE_LIMIT + 1)
        _require(len(data) <= RESPONSE_LIMIT, 'Oversized local service response')
        return response.status, data, response.getheader('Content-Type', '').split(';')[0].strip().lower()
    finally:
        connection.close()


def _present(key, item, port):
    status, data, mime = request(port, '/' + key)
    if status == 404:
        return False
    _require(status == 200 and mime == item['type'] and len(data) == item['size'] and
             hashlib.sha256(data).hexdigest() == item['sha256'],
             f'MinIO object mismatch or unexpected HTTP {status}: {key}')
    return True


def _missing_media(assets, port):
    def check(key):
        _, item = assets[key]
        _check_object(key, item)
        return _present(key, item, port)

    with ThreadPoolExecutor(max_workers=5) as pool:
        return [key for key, found in zip(assets, pool.map(check, assets)) if not found]


def inspect_media(assets, port) -> int:
    """Return the number of exact matches. Only an HTTP 404 is considered absent."""
    return len(assets) - len(_missing_media(assets, port))


def _signed_headers(port, target, item, access_key, secret_key, now):
    # Every component of the validated public object path is URI-unreserved.
    scope = now[:8] + '/us-east-1/s3/aws4_request'
    headers = {'content-type': item['type'], 'host': f'127.0.0.1:{port}', 'if-none-match': '*',
               'x-amz-content-sha256': item['sha256'], 'x-amz-date': now}
    names = ';'.join(sorted(headers))
    canonical_headers = ''.join(f'{key}:{headers[key]}\n' for key in sorted(headers))
    canonical = '\n'.join(('PUT', target, '', canonical_headers, names, item['sha256']))
    text = '\n'.join(('AWS4-HMAC-SHA256', now, scope, hashlib.sha256(canonical.encode()).hexdigest()))
    signing_key = ('AWS4' + secret_key).encode()
    for part in scope.split('/'):
        signing_key = hmac.digest(signing_key, part.encode(), 'sha256')
    signature = hmac.digest(signing_key, text.encode(), 'sha256').hex()
    headers['Authorization'] = (f'AWS4-HMAC-SHA256 Credential={access_key}/{scope}, '
                                f'SignedHeaders={names}, Signature={signature}')
    return headers


def publish_media(assets, port, access_key, secret_key) -> int:
    """Preflight all objects, then conditionally create and read back only missing images."""
    _require(re.fullmatch(r'[a-zA-Z0-9._-]+', access_key) and secret_key, 'Invalid MinIO credentials')
    missing = _missing_media(assets, port)
    for key in missing:
        _photo(*assets[key])

    def upload(key):
        path, item = assets[key]
        data = _photo(path, item)
        now = datetime.now(timezone.utc).strftime('%Y%m%dT%H%M%SZ')
        headers = _signed_headers(port, '/' + key, item, access_key, secret_key, now)
        status, _, _ = request(port, '/' + key, 'PUT', data, headers)
        # 412 means another writer won. Accept only if the bytes and MIME type agree.
        _require(status in (200, 201, 412), f'Conditional MinIO PUT failed: HTTP {status}')
        _require(_present(key, item, port), 'Missing MinIO object after conditional PUT')

    if missing:
        upload(missing[0])  # Fail promptly on bad signing parameters before starting parallel writes.
        with ThreadPoolExecutor(max_workers=5) as pool:
            list(pool.map(upload, missing[1:]))
    return len(assets)


def _post(port, password, path, payload):
    _require(password, 'Missing Elasticsearch credentials')
    auth = base64.b64encode(('elastic:' + password).encode()).decode()
    bulk = isinstance(payload, bytes)
    headers = {'Authorization': 'Basic ' + auth,
               'Content-Type': 'application/x-ndjson' if bulk else 'application/json'}
    body = payload if bulk else json.dumps(payload, allow_nan=False).encode()
    status, data, _ = request(port, '/product/' + path, 'POST', body, headers)
    _require(status == 200, f'Elasticsearch product index unavailable: HTTP {status}')
    result = json.loads(data)
    _require('error' not in result, 'Elasticsearch request failed')
    return result


def _batches(keys):
    for start in range(0, len(keys), BATCH):
        yield keys[start:start + BATCH]


def scan_index(docs, port, password) -> list[str]:
    """Inspect just the supplied product IDs. Refuse even one conflicting existing document."""
    missing = []
    for key, doc in docs.items():
        _require(re.fullmatch('[0-9]+', key) and str(doc.get('spuId')) == key
                 and all(doc.get(field) is not None for field in FIELDS)
                 and type(doc['hasStock']) is bool, 'Invalid expected product document')
    for batch in _batches(list(docs)):
        rows = _post(port, password, '_mget', {'ids': batch})['docs']
        _require([row.get('_id') for row in rows] == batch, 'Unexpected Elasticsearch response order')
        for row in rows:
            key = row['_id']
            _require('error' not in row and row.get('_index', 'product') == 'product'
                     and type(row.get('found')) is bool, 'Elasticsearch product read failed')
            if not row['found']:
                missing.append(key)
                continue
            source = row['_source']
            _require(type(source.get('hasStock')) is bool and
                     all(str(source.get(f)) == str(docs[key][f]) for f in FIELDS),
                     f'Conflicting product document: {key}')
    return missing


def verify_index(docs, port, password) -> int:
    """Check document identity/fields and the refreshed ID set, never the global index size."""
    if not docs:
        return 0
    _require(not scan_index(docs, port, password), 'Missing product documents')
    result = _post(port, password, '_search', {
        'size': 0, 'track_total_hits': True, 'query': {'ids': {'values': list(docs)}},
    })
    total = result['hits']['total']
    _require(not result.get('timed_out') and not result.get('_shards', {}).get('failed')
             and total.get('relation', 'eq') == 'eq' and total['value'] == len(docs),
             'Incomplete product search result')
    return len(docs)


def publish_index(docs, port, password) -> int:
    """Create only absent records using authoritative projections. Never update an existing ID."""
    missing = scan_index(docs, port, password)
    for batch in _batches(missing):
        lines = []
        for key in batch:
            lines.append(json.dumps({'create': {'_id': key}}))
            lines.append(json.dumps(docs[key], ensure_ascii=False, allow_nan=False))
        payload = ('\n'.join(lines) + '\n').encode()
        rows = _post(port, password, '_bulk?refresh=wait_for', payload)['items']
        _require(len(rows) == len(batch), 'Incomplete Elasticsearch bulk response')
        for key, row in zip(batch, rows):
            result = row['create']
            _require(result.get('_id') == key and result.get('_index', 'product') == 'product'
                     and result.get('status') in (201, 409), 'Elasticsearch create failed')
        # Canal may have inserted some of these IDs since preflight. Never turn 409 into an update.
        if any(row['create']['status'] == 409 for row in rows):
            _require(not scan_index({k: docs[k] for k in batch}, port, password),
                     'Concurrent create could not be verified')
    return verify_index(docs, port, password)
