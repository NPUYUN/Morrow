import { createRequire } from 'node:module'
import { fileURLToPath } from 'node:url'
import fs from 'node:fs/promises'
import net from 'node:net'
import { assessImages, assessNavigation, redactRoutePath, requiredTunnelStatus } from './web_probe_checks.mjs'

const require = createRequire(new URL('../../frontend/morrow-web/package.json', import.meta.url))
const { chromium } = require('@playwright/test')
// Only visit local test sites or the corresponding local SSH forwards, in fresh guest contexts.
const root = fileURLToPath(new URL('../local/.runtime/', import.meta.url))
await fs.mkdir(root, { recursive: true })
const basePort = Number(process.env.MORROW_GUEST_BASE_PORT || 15980)
if (!Number.isInteger(basePort) || basePort < 1 || basePort > 65533)
  throw new Error('Invalid guest site base port')
const targets = [
  {
    site: 'consumer-desktop',
    port: basePort,
    viewport: { width: 1440, height: 900 },
    paths: [
      ['home', '/'],
      ['categories', '/categories'],
      ['search', '/search'],
      ['promotions', '/promotions'],
      ['coupons', '/coupons'],
      ['login', '/login'],
      ['register', '/register'],
      ['forgot-password', '/forgot-password'],
      ['cart', '/cart'],
      ['addresses', '/account/addresses'],
      ['orders', '/orders'],
    ],
  },
  {
    site: 'consumer-h5',
    port: basePort,
    viewport: { width: 390, height: 844 },
    paths: [
      ['home', '/'],
      ['categories', '/categories'],
      ['cart', '/cart'],
      ['login', '/login'],
    ],
  },
  {
    site: 'merchant-guest',
    port: basePort + 1,
    viewport: { width: 1440, height: 900 },
    paths: [
      ['home', '/'],
      ['login', '/login'],
    ],
  },
  {
    site: 'platform-guest',
    port: basePort + 2,
    viewport: { width: 1440, height: 900 },
    paths: [
      ['home', '/'],
      ['login', '/login'],
    ],
  },
]

const rows = []
let browser = null
let fatal = null

async function resolvePublicRoutes(page) {
  try {
    return await page.evaluate(async () => {
      const search = await fetch('/api/mall4cloud_search/ua/search/simple_page?pageNum=1&pageSize=10', {
        credentials: 'omit',
        cache: 'no-store',
      })
      if (!search.ok) return { state: 'SEARCH_HTTP_FAILED', searchStatus: search.status }
      const envelope = await search.json()
      if (envelope?.code !== '00000' || !Array.isArray(envelope.data?.list))
        return {
          state: 'SEARCH_UNAVAILABLE',
          searchStatus: search.status,
          searchCode: envelope?.code ?? null,
        }
      const cards = envelope.data.list.flatMap((group) => (Array.isArray(group?.spus) ? group.spus : []))
      const product = cards.find((row) => typeof row?.spuId === 'string' && /^[1-9]\d*$/.test(row.spuId))
      if (!product)
        return {
          state: 'NO_STRING_ID_PUBLIC_PRODUCT',
          searchStatus: search.status,
          searchCode: envelope.code,
        }
      const detailResponse = await fetch(
        '/api/mall4cloud_product/ua/spu/prod_info?spuId=' + encodeURIComponent(product.spuId),
        {
          credentials: 'omit',
          cache: 'no-store',
        },
      )
      if (!detailResponse.ok)
        return {
          state: 'PRODUCT_DETAIL_HTTP_FAILED',
          searchStatus: search.status,
          searchCode: envelope.code,
          detailStatus: detailResponse.status,
        }
      const detail = await detailResponse.json()
      const shopId = detail?.data?.shopId
      if (detail?.code !== '00000' || typeof shopId !== 'string' || !/^[1-9]\d*$/.test(shopId)) {
        return {
          state: 'PRODUCT_DETAIL_OR_SHOP_ID_UNAVAILABLE',
          searchStatus: search.status,
          searchCode: envelope.code,
          detailStatus: detailResponse.status,
          detailCode: detail?.code ?? null,
        }
      }
      return {
        state: 'RESOLVED',
        searchStatus: search.status,
        searchCode: envelope.code,
        detailStatus: detailResponse.status,
        detailCode: detail.code,
        productPath: '/products/' + product.spuId,
        shopPath: '/shops/' + shopId,
      }
    })
  } catch {
    return { state: 'DISCOVERY_REQUEST_FAILED' }
  }
}

async function inspectRenderedImages(page) {
  return page
    .evaluate(async () => {
      const visible = (element) => {
        const rect = element.getBoundingClientRect(),
          style = getComputedStyle(element)
        return rect.width > 0 && rect.height > 0 && style.display !== 'none' && style.visibility !== 'hidden'
      }
      const rows = []
      for (const wrapper of document.querySelectorAll('.product-image')) {
        if (!visible(wrapper)) continue
        const image = wrapper.querySelector('img')
        const fallback = [...wrapper.querySelectorAll('.image-fallback')].some(visible)
        if (!image) {
          rows.push({
            visible: true,
            fallback,
            pending:
              wrapper.getAttribute('aria-busy') === 'true' || wrapper.classList.contains('media-pending'),
            complete: false,
            naturalWidth: 0,
            naturalHeight: 0,
            decoded: false,
            localPort: null,
          })
          continue
        }
        image.loading = 'eager'
        let decoded = false
        try {
          await Promise.race([
            image.decode().then(() => {
              decoded = true
            }),
            new Promise((resolve) => setTimeout(resolve, 8000)),
          ])
        } catch {
          decoded = false
        }
        let localPort = null
        try {
          const url = new URL(image.currentSrc || image.src)
          if (url.hostname === '127.0.0.1' || url.hostname === 'localhost')
            localPort = Number(url.port || (url.protocol === 'https:' ? 443 : 80))
        } catch {
          /* retain only readiness state */
        }
        rows.push({
          visible: true,
          fallback,
          pending:
            wrapper.getAttribute('aria-busy') === 'true' || wrapper.classList.contains('media-pending'),
          complete: image.complete,
          naturalWidth: image.naturalWidth,
          naturalHeight: image.naturalHeight,
          decoded,
          localPort,
        })
      }
      return rows
    })
    .catch(() => [])
}

function portListening(port) {
  return new Promise((resolve) => {
    const socket = net.createConnection({ host: '127.0.0.1', port })
    const finish = (value) => {
      socket.destroy()
      resolve(value)
    }
    socket.setTimeout(350, () => finish(false))
    socket.once('connect', () => finish(true))
    socket.once('error', () => finish(false))
  })
}

try {
  browser = await chromium.launch({ channel: 'chrome', headless: true })
  for (const target of targets) {
    const context = await browser.newContext({ viewport: target.viewport, serviceWorkers: 'block' })
    const isConsumer = target.site.startsWith('consumer-')
    const base = `http://127.0.0.1:${target.port}`
    let discovery = null
    if (isConsumer) {
      const page = await context.newPage()
      try {
        await page.goto(base + '/', { waitUntil: 'domcontentloaded', timeout: 20000 })
        discovery = await resolvePublicRoutes(page)
      } catch {
        discovery = { state: 'DISCOVERY_PAGE_UNAVAILABLE' }
      } finally {
        await page.close()
      }
      rows.push({
        site: target.site,
        route: 'public-product-discovery',
        status: discovery.searchStatus ?? null,
        outcome: discovery.state === 'RESOLVED' ? 'PASS' : 'ENVIRONMENT_OR_DATA_BLOCKED',
        reason: discovery.state === 'RESOLVED' ? null : discovery.state,
        detailStatus: discovery.detailStatus ?? null,
        searchCode: discovery.searchCode ?? null,
        detailCode: discovery.detailCode ?? null,
        finalPath: null,
        pageErrors: 0,
        api: [],
        assets: [],
      })
    }
    const paths = [...target.paths]
    if (isConsumer && discovery?.state === 'RESOLVED') {
      paths.push(
        ['public-product-detail', discovery.productPath],
        ['public-shop-storefront', discovery.shopPath],
      )
    }
    for (const [label, path] of paths) {
      // A navigation can cancel outstanding fetches from the previous document.
      // Keep its errors and image requests out of the next route's evidence.
      const page = await context.newPage()
      const api = [],
        assets = []
      let pageErrors = 0,
        navigationError = false,
        status = null
      const onPageError = () => {
        pageErrors++
      }
      const onRequest = (request) => {
        const url = new URL(request.url())
        if (url.pathname.startsWith('/api/'))
          api.push({
            kind: 'request',
            method: request.method(),
            path: redactRoutePath(url.pathname),
            authorizationPresent: Boolean(request.headers()['authorization']),
          })
      }
      const onResponse = (response) => {
        const url = new URL(response.url())
        if (url.pathname.startsWith('/api/'))
          api.push({ kind: 'response', status: response.status(), path: redactRoutePath(url.pathname) })
        else if (response.request().resourceType() === 'image')
          assets.push({
            type: 'image',
            status: response.status(),
            loopback: url.hostname === '127.0.0.1' || url.hostname === 'localhost',
            port: Number(url.port || (url.protocol === 'https:' ? 443 : 80)),
          })
      }
      const onFailed = (request) => {
        const url = new URL(request.url())
        if (url.pathname.startsWith('/api/'))
          api.push({ kind: 'failed', method: request.method(), path: redactRoutePath(url.pathname) })
        else
          assets.push({
            type: request.resourceType(),
            failed: true,
            loopback: url.hostname === '127.0.0.1' || url.hostname === 'localhost',
            port: Number(url.port || (url.protocol === 'https:' ? 443 : 80)),
          })
      }
      page.on('pageerror', onPageError)
      page.on('request', onRequest)
      page.on('response', onResponse)
      page.on('requestfailed', onFailed)
      let imageCheck = null,
        tunnel = { state: 'NOT_REQUIRED', missingPorts: [], requiredPorts: [] }
      try {
        const response = await page.goto(base + path, { waitUntil: 'domcontentloaded', timeout: 20000 })
        status = response?.status() ?? null
        await page.waitForLoadState('networkidle', { timeout: 4000 }).catch(() => {})
        if (label === 'public-product-detail' || label === 'public-shop-storefront') {
          const imageRows = await inspectRenderedImages(page)
          const requiredPorts = [
            ...new Set(
              [
                ...imageRows.map((row) => row.localPort),
                ...assets.filter((row) => row.type === 'image' && row.loopback).map((row) => row.port),
              ].filter((port) => Number.isInteger(port) && port > 0),
            ),
          ]
          const listening = []
          for (const port of requiredPorts) if (await portListening(port)) listening.push(port)
          tunnel = requiredTunnelStatus(requiredPorts, listening)
          imageCheck = assessImages(imageRows, { required: true })
        }
      } catch {
        navigationError = true
      }
      let { outcome, reason } = assessNavigation({ status, navigationError, pageErrors })
      if (outcome === 'PASS' && api.some((row) => row.authorizationPresent)) {
        outcome = 'FAILED'
        reason = 'UNEXPECTED_GUEST_AUTHORIZATION'
      }
      if (outcome === 'PASS' && tunnel.state === 'ENVIRONMENT_BLOCKED') {
        outcome = 'ENVIRONMENT_BLOCKED'
        reason = 'REQUIRED_MEDIA_TUNNEL_MISSING'
      } else if (outcome === 'PASS' && imageCheck?.state === 'FAILED') {
        outcome = 'FAILED'
        reason = imageCheck.reason
      }
      if (outcome === 'PASS' && api.some((row) => row.kind === 'failed' || row.status >= 400)) {
        outcome = 'FAILED'
        reason = 'GUEST_API_FAILED'
      }
      rows.push({
        site: target.site,
        route: label,
        status,
        outcome,
        reason,
        finalPath: redactRoutePath(new URL(page.url()).pathname),
        pageErrors,
        api,
        assets,
        ...(imageCheck ? { images: imageCheck, mediaTunnel: tunnel } : {}),
      })
      page.off('pageerror', onPageError)
      page.off('request', onRequest)
      page.off('response', onResponse)
      page.off('requestfailed', onFailed)
      await page.close()
    }
    await context.close()
  }
} catch {
  fatal = 'BROWSER_PROBE_FAILED'
} finally {
  if (browser) await browser.close().catch(() => {})
  const status = fatal
    ? 'FAILED'
    : rows.some((row) => row.outcome === 'FAILED')
      ? 'FAILED'
      : rows.some(
            (row) => row.outcome === 'ENVIRONMENT_BLOCKED' || row.outcome === 'ENVIRONMENT_OR_DATA_BLOCKED',
          )
        ? 'ENVIRONMENT_BLOCKED'
        : 'PASS'
  const report = { schemaVersion: 2, status, fatal, routeCount: rows.length, rows }
  process.exitCode = status === 'PASS' ? 0 : status === 'FAILED' ? 1 : 2
  await fs.writeFile(`${root}guest-web.json`, JSON.stringify(report, null, 2), 'utf8')
  for (const row of rows)
    console.log(
      `${row.site} ${row.route} status=${row.status ?? 'NA'} outcome=${row.outcome} reason=${row.reason ?? '-'} api=${row.api.length} assets=${row.assets.length}${row.images ? ` images=${row.images.loaded}/${row.images.total} tunnel=${row.mediaTunnel.state}` : ''}`,
    )
  console.log(`status=${status} evidence=${root}guest-web.json`)
}
