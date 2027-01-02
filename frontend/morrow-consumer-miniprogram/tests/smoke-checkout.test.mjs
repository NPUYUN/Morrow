import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import vm from 'node:vm'
import { checkCheckout, ready } from '../scripts/smoke-checkout.mjs'

const ts = createRequire(new URL('../../morrow-web/package.json', import.meta.url))('typescript')
const source = readFileSync(
  new URL('../miniprogram/pages/checkout/checkout.ts', import.meta.url),
  'utf8',
)
const compiled = ts.transpileModule(source, {
  compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020 },
}).outputText

// Run the actual page lifecycle and requestQuote with in-memory account and quote services.
function fixture({
  signedIn = true,
  address = true,
  pending = false,
  sku = '201',
  price = '¥0.00',
} = {}) {
  const calls = []
  let view
  const services = {
    remoteMode: true,
    accountEra: () => 1,
    sameAccount: (era) => era === 1,
    signedIn: () => signedIn,
    promptLogin: () => signedIn,
    consumerId: async () => '11',
    addresses: async () => (address ? [{ id: '12', usable: true, isDefault: 1 }] : []),
    readIntent: () => pending,
    isId: (id) => id === '201',
    message: () => 'Quote failed',
    makeQuote: async (input) => {
      calls.push([input.addressId, input.skuId, input.count])
      return {
        id: 'test-quote',
        shops: [{ id: '22', items: [{ id: sku, count: 1 }] }],
        fees: { payable: price },
        availableCoupons: [],
        availablePoints: 0,
      }
    },
  }
  vm.runInNewContext(compiled, {
    Page: (options) => {
      view = options
    },
    exports: {},
    require: () => services,
  })
  view.setData = (patch) => Object.assign(view.data, patch)
  view.onLoad({ skuId: '201', count: '1' })
  view.onShow()
  const page = {
    data: async () => view.data,
    waitFor: async () => new Promise((resolve) => setImmediate(resolve)),
    $: async (selector) => ({
      text: async () => (selector === '.empty-title' ? '登录后结算' : price),
    }),
    callMethod: async (name) => {
      assert.equal(name, 'requestQuote')
      return view.requestQuote()
    },
  }
  return { page, calls }
}

test('offline checkout checks the requested SKU and cannot satisfy a real quote', async () => {
  const page = { data: async () => ({ remoteMode: false, lines: [{ skuId: '201', count: 1 }] }) }
  assert.equal((await checkCheckout(page, '201')).state, 'PREVIEW')
  await assert.rejects(checkCheckout(page, '999'), /selected SKU/)
  await assert.rejects(checkCheckout(page, '201', true), /remote mode/)
})
test('guest sees the login prompt with no quote, strict mode needs sign-in', async () => {
  const { page, calls } = fixture({ signedIn: false })
  assert.deepEqual(await checkCheckout(page, '201'), {
    mode: 'remote',
    state: 'LOGIN_REQUIRED',
    quote: 'NOT_RUN',
  })
  await assert.rejects(checkCheckout(page, '201', true), /Sign in/)
  assert.equal(calls.length, 0)
})
test('signed-in buy-now waits for the address and checks one fresh quote, including zero cash', async () => {
  const { page, calls } = fixture()
  assert.equal((await checkCheckout(page, '201', true)).quote, 'PASS')
  assert.deepEqual(calls, [['12', '201', 1]])
  await assert.rejects(checkCheckout(page, '201'), /previous quote/)
  assert.equal(calls.length, 1)
})
test('missing address or unresolved submission cannot be bypassed by the smoke runner', async () => {
  for (const options of [{ address: false }, { pending: true }]) {
    const { page, calls } = fixture(options)
    await assert.rejects(checkCheckout(page, '201'), /usable address|Pending order/)
    assert.equal(calls.length, 0)
  }
})
test('wrong SKU, invalid or incorrectly rendered amounts and timeouts fail the smoke check', async () => {
  await assert.rejects(checkCheckout(fixture({ sku: '202' }).page, '201'), /selected SKU/)
  await assert.rejects(checkCheckout(fixture({ price: '待确认' }).page, '201'), /payable amount/)
  const { page } = fixture({ price: '¥12.00' })
  page.$ = async () => ({ text: async () => '¥11.00' })
  await assert.rejects(checkCheckout(page, '201'), /Displayed payable/)
  await assert.rejects(
    ready({ data: async () => ({ busy: true }), waitFor: async () => {} }),
    /finish loading/,
  )
})
