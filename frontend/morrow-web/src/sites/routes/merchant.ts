import type { RouteRecordRaw } from 'vue-router'
import { adminRoutes } from './admin'
import { prototypeMode } from '../../lib/mode'
const productEditor = () => import('../../portal/merchant/MerchantProductEditor.vue')
const resourceWorkspace = () => import('../../portal/management/ResourceWorkspace.vue')
const productionComponents = {
  products: () => import('../../portal/merchant/MerchantProductsView.vue'),
  categories: resourceWorkspace,
  attributes: resourceWorkspace,
  'hot-search': resourceWorkspace,
  banners: () => import('../../portal/management/StorefrontWorkspace.vue'),
  employees: resourceWorkspace,
  roles: resourceWorkspace,
  settings: () => import('../../portal/merchant/MerchantShopSettingsView.vue'),
  coupons: () => import('../../portal/management/CouponWorkspace.vue'),
  activities: () => import('../../portal/management/ActivityWorkspace.vue'),
  inventory: () => import('../../portal/merchant/MerchantInventoryView.vue'),
  'audit-logs': () => import('../../portal/management/AuditLogWorkspace.vue'),
  orders: () => import('../../portal/merchant/MerchantOrdersView.vue'),
  aftersales: () => import('../../portal/merchant/MerchantAftersalesView.vue'),
  reviews: () => import('../../portal/merchant/MerchantReviewsView.vue'),
  'return-address': () => import('../../portal/merchant/MerchantReturnAddressView.vue'),
  messages: () => import('../../portal/merchant/MerchantMessagesView.vue'),
} satisfies Partial<Record<string, RouteRecordRaw['component']>>

export const MERCHANT_PRODUCTION_RESOURCE_ALLOWLIST = Object.keys(productionComponents)

export const routes = adminRoutes(
  'merchant',
  [
    {
      path: '/products/new',
      component: prototypeMode ? () => import('../../portal/ProductEditor.vue') : productEditor,
      meta: { title: '发布商品', auth: true, role: 'merchant' },
    },
    {
      path: '/products/:id/edit',
      component: prototypeMode ? () => import('../../portal/ProductEditor.vue') : productEditor,
      meta: { title: '编辑商品', auth: true, role: 'merchant' },
    },
  ],
  productionComponents,
)
