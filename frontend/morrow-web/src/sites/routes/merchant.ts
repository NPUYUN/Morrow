import type { RouteRecordRaw } from 'vue-router'
import { adminRoutes } from './admin'
import { prototypeMode } from '../../lib/mode'
const pendingFeature = () => import('../../portal/UnavailableFeatureView.vue')
const productionComponents = {
  products: () => import('../../portal/merchant/MerchantProductsView.vue'),
  inventory: () => import('../../portal/merchant/MerchantInventoryView.vue'),
  orders: () => import('../../portal/merchant/MerchantOrdersView.vue'),
  aftersales: () => import('../../portal/merchant/MerchantAftersalesView.vue'),
  reviews: () => import('../../portal/merchant/MerchantReviewsView.vue'),
  'return-address': () => import('../../portal/merchant/MerchantReturnAddressView.vue'),
} satisfies Partial<Record<string, RouteRecordRaw['component']>>

export const MERCHANT_PRODUCTION_RESOURCE_ALLOWLIST = Object.keys(productionComponents)

export const routes = adminRoutes(
  'merchant',
  [
    {
      path: '/products/new',
      component: prototypeMode ? () => import('../../portal/ProductEditor.vue') : pendingFeature,
      meta: { title: '发布商品', auth: true, role: 'merchant' },
    },
    {
      path: '/products/:id/edit',
      component: prototypeMode ? () => import('../../portal/ProductEditor.vue') : pendingFeature,
      meta: { title: '编辑商品', auth: true, role: 'merchant' },
    },
  ],
  productionComponents,
)
