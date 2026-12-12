import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import { fileURLToPath } from 'node:url'
import vm from 'node:vm'
const require = createRequire(new URL('../../morrow-web/package.json', import.meta.url))
const ts = require('typescript')
function fixture() {
  const storage = new Map(),
    modules = new Map(),
    state = { network: 0, failSave: false }
  const wx = {
    getStorageSync: (key) => storage.get(key),
    setStorageSync: (key, value) => {
      if (state.failSave) throw new Error('Storage unavailable')
      storage.set(key, value)
    },
    setTabBarBadge() {},
    removeTabBarBadge() {},
    request() {
      state.network++
      throw new Error('Network must stay unused')
    },
  }
  function load(name) {
    if (modules.has(name)) return modules.get(name)
    const file = fileURLToPath(new URL(`../miniprogram/services/${name}.ts`, import.meta.url))
    const output = ts.transpileModule(readFileSync(file, 'utf8'), {
      compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020 },
    }).outputText
    const exports = {}
    modules.set(name, exports)
    vm.runInNewContext(
      output,
      { exports, require: (path) => load(path.replace('./', '')), wx },
      { filename: file },
    )
    return exports
  }
  return { catalog: load('catalog'), basket: load('basket'), storage, state }
}
test('catalog keeps exact cent values, filters and non-destructive price sorting', async () => {
  const { catalog, state } = fixture()
  const original = await catalog.catalogGateway.list()
  assert.equal(original.length, 6)
  assert.equal((await catalog.catalogGateway.list({ categoryId: '10' }))[0].id, '101')
  assert.equal((await catalog.catalogGateway.list({ keyword: '咖啡' }))[0].id, '106')
  assert.equal((await catalog.catalogGateway.list({ keyword: '不存在的关键词' })).length, 0)
  assert.equal((await catalog.catalogGateway.list({ sort: 'price-asc' }))[0].id, '106')
  assert.equal((await catalog.catalogGateway.list())[0].id, '101')
  assert.equal(catalog.money(59800), '598.00')
  assert.equal(catalog.money(null), '—')
  assert.equal(await catalog.catalogGateway.detail('999'), null)
  assert.equal(state.network, 0)
})
test('cart uses chosen SKU prices, merges quantity and recalculates line amounts', () => {
  const { basket, state } = fixture()
  basket.addToCart('201', 1)
  basket.addToCart('201', 2)
  basket.addToCart('202', 1)
  const rows = basket.cart()
  assert.equal(rows.length, 2)
  assert.equal(rows[0].count, 3)
  assert.equal(rows[0].lineFee, 89700)
  assert.equal(rows[1].lineFee, 32900)
  basket.selectCart('201', false)
  assert.equal(basket.cart()[0].selected, false)
  basket.changeQuantity('202', 2)
  assert.equal(basket.cart()[1].lineText, '658.00')
  basket.selectCart(null, true)
  assert(basket.cart().every((row) => row.selected))
  assert.equal(state.network, 0)
})
test('invalid quantities and unavailable variants cannot modify the saved cart', () => {
  const { basket, storage } = fixture()
  basket.addToCart('201', 1)
  const before = JSON.stringify([...storage])
  for (const quantity of [0, -1, 1.5, 21, NaN])
    assert.throws(() => basket.changeQuantity('201', quantity))
  assert.throws(() => basket.addToCart('203', 1))
  assert.throws(() => basket.addToCart('999', 1))
  assert.throws(() => basket.addToCart('201', 20))
  assert.equal(JSON.stringify([...storage]), before)
})
test('corrupt local rows are rejected and restored quantity remains bounded', () => {
  const { basket, storage } = fixture()
  basket.addToCart('201', 1)
  const key = [...storage.keys()][0]
  storage.set(key, [
    { skuId: '201', count: 999, selected: true },
    { skuId: '201', count: 2, selected: true },
    { skuId: '202', count: -2, selected: true },
    { skuId: '204', count: 1, selected: 'false' },
    { skuId: 'unknown', count: 1, selected: true },
    null,
  ])
  const rows = basket.cart()
  assert.equal(rows.length, 1)
  assert.equal(rows[0].count, 20)
  assert.equal(rows[0].lineFee, 598000)
})
test('storage refusal is visible and cannot be mistaken for a successful write', () => {
  const { basket, state, storage } = fixture()
  state.failSave = true
  assert.throws(() => basket.addToCart('201', 1), /本机存储不可用/)
  assert.equal(storage.size, 0)
})
test('favorites toggle and native prototype namespaces preserve unrelated sessions', () => {
  const { basket, storage, state } = fixture()
  storage.set('morrow.consumer.accessToken', 'unrelated-web-session')
  assert.equal(basket.toggleFavorite('101'), true)
  assert.equal(basket.favorites().join(','), '101')
  assert.equal(basket.toggleFavorite('101'), false)
  assert.equal(basket.favorites().length, 0)
  assert.throws(() => basket.toggleFavorite('999'))
  basket.addToCart('201', 1)
  basket.removeFromCart('201')
  assert.equal(basket.cart().length, 0)
  assert.equal(storage.get('morrow.consumer.accessToken'), 'unrelated-web-session')
  assert.equal(state.network, 0)
})

// The simulator may recreate its menu metrics while docking or resizing.
test('navigation survives unavailable menu metrics during simulator changes', () => {
  for (const mode of ['missing', 'throws', 'offscreen']) {
    let component
    const updates = []
    const file = fileURLToPath(new URL('../miniprogram/components/navigation-bar/navigation-bar.ts', import.meta.url))
    const output = ts.transpileModule(readFileSync(file, 'utf8'), { compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020 } }).outputText
    const wx = {
      getSystemInfo({ success }) { success({ platform: 'devtools', windowWidth: 320, safeArea: { top: 24 } }) },
      getMenuButtonBoundingClientRect() {
        if (mode === 'throws') throw new Error('Simulator metrics not ready')
        return mode === 'missing' ? undefined : { left: 10000 }
      },
    }
    vm.runInNewContext(output, { Component: value => { component = value }, wx })
    assert.doesNotThrow(() => component.lifetimes.attached.call({ setData: value => updates.push(value) }))
    assert.equal(updates.length, 1)
    const inset = Number(updates[0].leftWidth.match(/([0-9]+)px/)[1])
    assert(inset >= 56 && inset <= 112)
    assert(!JSON.stringify(updates[0]).includes('NaN'))
  }
})
