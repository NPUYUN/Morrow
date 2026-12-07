import assert from 'node:assert/strict'
import { readdir, readFile } from 'node:fs/promises'

const roles = ['consumer', 'merchant', 'platform']
const consumerViews = [
  'CatalogView',
  'ProductView',
  'CartView',
  'CheckoutView',
  'PaymentView',
  'OrdersView',
  'OrderDetailView',
  'AccountView',
  'ExploreView',
  'ServiceView',
  'AuthView',
  'LoginView',
]
const adminViews = ['AdminHome', 'ResourceView', 'ProductEditor', 'AdminLogin']
const merchantViews = [
  'MerchantProductsView',
  'MerchantInventoryView',
  'MerchantOrdersView',
  'MerchantAftersalesView',
  'MerchantReturnAddressView',
  'MerchantReviewsView',
]
const platformViews = ['PlatformReviewsView']
for (const role of roles) {
  const root = new URL(`../../morrow-${role}/dist/`, import.meta.url)
  const site = JSON.parse(await readFile(new URL('site-manifest.json', root), 'utf8'))
  const { version } = JSON.parse(
    await readFile(new URL(`../../morrow-${role}/package.json`, import.meta.url), 'utf8'),
  )
  assert.deepEqual(site, { site: role, version, mode: 'production', prototype: false })
  const manifest = JSON.parse(await readFile(new URL('.vite/manifest.json', root), 'utf8'))
  const modules = Object.keys(manifest)
  if (role === 'merchant') {
    for (const view of merchantViews) {
      assert(
        modules.some((module) => new RegExp(`(^|/)${view}\\.vue$`).test(module)),
        `merchant is missing production ${view}`,
      )
    }
  }
  if (role === 'platform') {
    for (const view of platformViews) {
      assert(
        modules.some((module) => new RegExp(`(^|/)${view}\\.vue$`).test(module)),
        `platform is missing production ${view}`,
      )
    }
  }
  const forbidden =
    role === 'consumer'
      ? [...adminViews, ...merchantViews, ...platformViews]
      : role === 'platform'
        ? [...consumerViews, 'ProductEditor', ...merchantViews]
        : [...consumerViews, ...platformViews]
  for (const view of forbidden) {
    const modulePattern = new RegExp(`(^|/)${view}\\.vue$`)
    assert(
      !modules.some((module) => modulePattern.test(module)),
      `${role} includes forbidden ${view}`,
    )
  }
  for (const name of await readdir(new URL('assets/', root))) {
    assert(
      !/^(headphones|watch|sneakers|camera|perfume|coffee)-.*\.jpg$/.test(name),
      `${role}: prototype photo leaked`,
    )
    if (!name.endsWith('.js')) continue
    const source = await readFile(new URL('assets/' + name, root), 'utf8')
    for (const marker of [
      'MORROW_PROTOTYPE_DATA_ONLY',
      'morrow.prototype.state',
      'prototype-session',
      '预览工具',
      '页面目录',
      'simulate-payment',
      '/mall4cloud_user/a/member/',
    ])
      assert(!source.includes(marker), `${role}: ${marker} leaked in ${name}`)
  }
  console.log(
    `${role}: independent production artifact, correct role, no other role views or prototype data/tools.`,
  )
}
