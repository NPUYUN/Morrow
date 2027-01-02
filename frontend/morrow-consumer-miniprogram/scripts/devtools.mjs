import assert from 'node:assert/strict'
import { mkdir, readFile, writeFile } from 'node:fs/promises'
import { createRequire } from 'node:module'
import { resolve, basename } from 'node:path'
import { fileURLToPath } from 'node:url'
import { spawn } from 'node:child_process'
import { checkCheckout, ready } from './smoke-checkout.mjs'

const require = createRequire(new URL('../../morrow-web/package.json', import.meta.url))
const automator = require('miniprogram-automator')
const project = fileURLToPath(new URL('../', import.meta.url))
const app = JSON.parse(await readFile(resolve(project, 'miniprogram/app.json'), 'utf8'))
const args = process.argv.slice(2).filter((arg) => arg !== '--')
const command = args[0] || 'help'
const port = Number(process.env.MORROW_MINI_AUTO_PORT || 19420)
assert(Number.isInteger(port) && port >= 1024 && port <= 65535, 'Invalid automation port')
const output = resolve(project, '.runtime/devtools')

if (command === 'help') {
  console.log(
    'pnpm mini:consumer -- start | status | page /pages/... | inspect selector | tap selector | capture name | smoke [--require-quote]',
  )
  console.log(
    'Local simulator only. Captures and reports: frontend/morrow-consumer-miniprogram/.runtime/devtools',
  )
  process.exit(0)
}
if (command === 'start') {
  if (process.platform !== 'win32')
    throw new Error('Use the installed IDE CLI to enable automation, then run status.')
  const exitCode = await new Promise((done, reject) => {
    const child = spawn(
      'pwsh.exe',
      [
        '-NoProfile',
        '-File',
        resolve(project, 'scripts/start-devtools.ps1'),
        '-Port',
        String(port),
      ],
      { stdio: 'inherit', windowsHide: true },
    )
    child.on('error', reject)
    child.on('exit', done)
  })
  if (exitCode !== 0) process.exit(Number(exitCode) || 1)
}

await mkdir(output, { recursive: true })
const smokeReport = resolve(output, 'smoke.json')
async function writeSmoke(fields) {
  const report = { date: new Date().toISOString(), app: 'morrow-consumer', ...fields }
  await writeFile(smokeReport, JSON.stringify(report, null, 2) + '\n')
  return report
}
// A missing IDE or interrupted run must not leave a previous PASS as the current result.
if (command === 'smoke') await writeSmoke({ status: 'INCOMPLETE' })
let mini
const timer = setTimeout(
  () => {
    console.error('Automation timed out; check the IDE project and CLI/HTTP setting.')
    process.exit(1)
  },
  command === 'smoke' ? 120_000 : command === 'start' ? 90_000 : 30_000,
)
try {
  // A cold IDE can accept WebSocket connections before its simulator bridge is ready.
  const attempts = command === 'start' ? 30 : 1
  for (let attempt = 0; attempt < attempts; attempt++) {
    try {
      mini = await automator.connect({ wsEndpoint: `ws://127.0.0.1:${port}` })
      await mini.currentPage()
      await mini.systemInfo()
      break
    } catch (error) {
      if (mini) await mini.disconnect().catch(() => {})
      mini = undefined
      if (attempt === attempts - 1) throw error
      await new Promise((done) => setTimeout(done, 1000))
    }
  }
  const identity = await mini.evaluate(() => getApp().globalData.application)
  assert.equal(
    identity,
    'morrow-consumer',
    'Automation endpoint belongs to a different app; no action performed',
  )
  const capture = async (name) => {
    assert(/^[a-z0-9-]+$/.test(name), 'Capture name must use lowercase letters, numbers or hyphens')
    const path = resolve(output, `${name}.png`)
    await mini.screenshot({ path })
    return path
  }
  const route = async (url) => {
    assert(
      typeof url === 'string' && app.pages.includes(url.split('?')[0].replace(/^\//, '')),
      'Unregistered page',
    )
    return mini.reLaunch(url.startsWith('/') ? url : '/' + url)
  }
  const find = async (page, selector) => {
    await page.waitFor(selector)
    const element = await page.$(selector)
    assert(element, `Element not rendered: ${selector}`)
    return element
  }
  const publicSummary = async () => {
    const page = await mini.currentPage()
    const data = page ? await page.data() : {}
    const info = await mini.systemInfo()
    return {
      page: page?.path,
      viewport: { width: info.windowWidth, height: info.windowHeight },
      sdk: info.SDKVersion,
      products: data.products?.length,
      lineCount: data.lineCount,
      loading: data.loading,
      error: data.error || undefined,
    }
  }

  if (command === 'start' || command === 'status')
    console.log(JSON.stringify(await publicSummary(), null, 2))
  else if (command === 'page') {
    await ready(await route(args[1]))
    console.log(JSON.stringify(await publicSummary(), null, 2))
  } else if (command === 'capture') console.log(await capture(args[1] || 'current'))
  else if (command === 'inspect' || command === 'tap') {
    assert(args[1] && args[1].length <= 200, 'Provide a selector')
    const page = await mini.currentPage()
    const element = await find(page, args[1])
    assert(element, 'Element not found')
    if (command === 'tap') {
      await element.tap()
      await page.waitFor(300)
      console.log(JSON.stringify(await publicSummary(), null, 2))
    } else
      console.log(
        JSON.stringify(
          {
            selector: args[1],
            text: await element.text(),
            size: await element.size(),
            offset: await element.offset(),
          },
          null,
          2,
        ),
      )
  } else if (command === 'smoke') {
    const checks = [],
      captures = {}
    let checkout
    let page = await route('/pages/index/index')
    const home = await ready(page)
    assert(home.products.length > 0, 'No products')
    const product = home.products.find((item) => item.hasStock !== false)
    assert(product, 'No in-stock product on the home page')
    const keyword = Array.from(product.title.trim()).slice(0, 20).join('')
    assert(keyword, 'No product title to search for')
    const detail = await ready(
      await route(`/pages/product/product?id=${encodeURIComponent(product.id)}`),
    )
    assert(
      detail.product.skus.some((sku) => sku.stock > 0),
      'No available SKU',
    )
    const sku = detail.product.skus.find((item) => item.stock > 0)
    const scenes = [
      ['home', '/pages/index/index'],
      ['categories', '/pages/categories/categories'],
      ['search', '/pages/search/search?keyword=' + encodeURIComponent(keyword)],
      ['product', `/pages/product/product?id=${encodeURIComponent(product.id)}`],
      ['cart', '/pages/cart/cart'],
      ['checkout', `/pages/checkout/checkout?skuId=${encodeURIComponent(sku.id)}&count=1`],
      ['orders', '/pages/orders/orders'],
      ['login', '/pages/login/login'],
      ['account', '/pages/account/account'],
    ]
    for (const [name, url] of scenes) {
      console.log('Checking page:', name)
      page = await route(url)
      if (name === 'checkout')
        checkout = await checkCheckout(page, sku.id, args.includes('--require-quote'))
      const data = await ready(page)
      if (name === 'search')
        assert(
          data.products.some((item) => item.title.includes(keyword)),
          'Search filter missing',
        )
      // Do not capture addresses, account data or login information.
      if (['home', 'categories', 'search', 'product'].includes(name)) {
        await page.waitFor(300)
        captures[name] = await capture(name)
      }
      checks.push(name)
    }
    await ready(await route('/pages/index/index'))
    const report = await writeSmoke({
      status: 'PASS',
      checks,
      captures,
      summary: await publicSummary(),
      checkout,
      backendCalls: checkout.mode === 'remote',
      realOrders: false,
      storageFixtures: false,
    })
    console.log(JSON.stringify(report, null, 2))
  } else throw new Error('Unknown command: ' + basename(command))
} catch (error) {
  if (command === 'smoke') await writeSmoke({ status: 'FAILED' })
  console.error(String(error?.message || error).replace(/wx[0-9a-fA-F]{16}/g, '[local-appid]'))
  process.exitCode = 1
} finally {
  clearTimeout(timer)
  if (mini) await mini.disconnect()
}
