import test from 'node:test'
import assert from 'node:assert/strict'
import {
  assessImages,
  assessNavigation,
  currentRunFailure,
  exactAftersaleEligibility,
  redactRoutePath,
  requiredTunnelStatus,
} from '../web_probe_checks.mjs'

const line = (orderItemId, allowedTypes) => ({ orderItemId, allowedTypes })

test('aftersale eligibility matches one exact order line and returns tri-state', () => {
  const response = {
    code: '00000',
    data: { items: [line('800000000000001', []), line('800000000000002', ['RETURN_REFUND'])] },
  }
  assert.deepEqual(exactAftersaleEligibility(response, '800000000000002'), {
    state: 'ELIGIBLE',
    reason: null,
  })
  assert.equal(exactAftersaleEligibility(response, '800000000000001').state, 'NOT_ELIGIBLE')
  assert.equal(exactAftersaleEligibility(response, '800000000000003').state, 'UNKNOWN')
  assert.equal(
    exactAftersaleEligibility(
      {
        code: '00000',
        data: { items: [line('800000000000002', ['RETURN_REFUND']), line('800000000000002', [])] },
      },
      '800000000000002',
    ).state,
    'UNKNOWN',
  )
  assert.equal(
    exactAftersaleEligibility(
      { code: '00000', data: { items: [{ orderItemId: '800000000000002' }] } },
      '800000000000002',
    ).state,
    'UNKNOWN',
  )
  assert.equal(
    exactAftersaleEligibility({ code: 'A00001', data: { items: [] } }, '800000000000002').state,
    'UNKNOWN',
  )
  assert.equal(exactAftersaleEligibility(response, 800000000000002).state, 'UNKNOWN')
  for (const types of [['TYPO'], ['RETURN_REFUND', 'TYPO'], [null]]) {
    const malformed = { code: '00000', data: { items: [line('12', types)] } }
    assert.equal(exactAftersaleEligibility(malformed, '12').state, 'UNKNOWN')
  }
  assert.equal(exactAftersaleEligibility(response, '800000000000002', 'TYPO').state, 'UNKNOWN')
})

test('image probe rejects visible fallback, pending and incomplete or undecoded images', () => {
  const good = {
    visible: true,
    fallback: false,
    pending: false,
    complete: true,
    naturalWidth: 128,
    naturalHeight: 96,
    decoded: true,
  }
  assert.deepEqual(assessImages([good]), {
    state: 'PASS',
    reason: null,
    total: 1,
    loaded: 1,
    placeholders: 0,
    pending: 0,
    undecoded: 0,
  })
  assert.equal(assessImages([{ ...good, fallback: true }]).reason, 'VISIBLE_FAILURE_PLACEHOLDER')
  assert.equal(assessImages([{ ...good, pending: true }]).reason, 'IMAGE_STILL_PENDING')
  assert.equal(assessImages([{ ...good, complete: false }]).reason, 'IMAGE_NOT_DECODED')
  assert.equal(assessImages([{ ...good, naturalWidth: 0 }]).state, 'FAILED')
  assert.equal(assessImages([{ ...good, decoded: false }]).undecoded, 1)
  assert.equal(assessImages([], { required: true }).reason, 'REQUIRED_IMAGES_NOT_RENDERED')
})

test('required media tunnel absence is classified as an environment block', () => {
  assert.deepEqual(requiredTunnelStatus([19000], []), {
    state: 'ENVIRONMENT_BLOCKED',
    missingPorts: [19000],
    requiredPorts: [19000],
  })
  assert.equal(requiredTunnelStatus([19000], [19000]).state, 'READY')
  assert.equal(requiredTunnelStatus([], []).state, 'NOT_REQUIRED')
})

test('current stage status does not inherit a stale prior failure and redacts public ids', () => {
  assert.equal(currentRunFailure(true, null), null)
  assert.equal(currentRunFailure(false, null), 'INCOMPLETE')
  assert.equal(currentRunFailure(false, 'UI_OR_NETWORK'), 'UI_OR_NETWORK')
  assert.equal(redactRoutePath('/products/900000000000001'), '/products/:public')
  assert.equal(redactRoutePath('/shops/900000000000002'), '/shops/:public')
})

test('redaction covers review URLs, nested short ids, query strings and fragments', () => {
  assert.equal(
    redactRoutePath('/api/mall4cloud_product/ua/spu/1234567890123456789/reviews?shopId=8'),
    '/api/mall4cloud_product/ua/spu/:id/reviews',
  )
  assert.equal(
    redactRoutePath('/api/mall4cloud_order/a/orders/12/lines/3#detail'),
    '/api/mall4cloud_order/a/orders/:id/lines/:id',
  )
  assert.equal(redactRoutePath('/login?returnTo=/orders/456'), '/login')
})

test('navigation requires an HTTP success and no browser errors', () => {
  assert.deepEqual(assessNavigation({ status: 200 }), { outcome: 'PASS', reason: null })
  for (const status of [null, undefined, 0, 301, 404, 500]) {
    assert.deepEqual(assessNavigation({ status }), { outcome: 'FAILED', reason: 'PAGE_HTTP_FAILED' })
  }
  assert.equal(assessNavigation({ status: 200, navigationError: true }).reason, 'NAVIGATION_FAILED')
  assert.equal(assessNavigation({ status: 200, pageErrors: 1 }).reason, 'PAGE_SCRIPT_ERROR')
})
