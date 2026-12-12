import type { RouteRecordRaw } from 'vue-router'
import { adminRoutes } from './admin'
const resourceWorkspace = () => import('../../portal/management/ResourceWorkspace.vue')

const productionComponents = {
  'review-reports': () => import('../../portal/management/ReviewReportsWorkspace.vue'),
  reviews: () => import('../../portal/platform/PlatformReviewsView.vue'),
  'product-audit': () => import('../../portal/platform/PlatformProductsView.vue'),
  products: () => import('../../portal/platform/PlatformProductsView.vue'),
  categories: resourceWorkspace,
  brands: resourceWorkspace,
  attributes: resourceWorkspace,
  'hot-search': resourceWorkspace,
  banners: () => import('../../portal/management/StorefrontWorkspace.vue'),
  roles: resourceWorkspace,
  employees: resourceWorkspace,
  shops: resourceWorkspace,
  applications: () => import('../../portal/platform/PlatformContractView.vue'),
  aftersales: () => import('../../portal/platform/PlatformContractView.vue'),
  coupons: () => import('../../portal/management/CouponWorkspace.vue'),
  activities: () => import('../../portal/management/ActivityWorkspace.vue'),
  'member-levels': resourceWorkspace,
  exchanges: resourceWorkspace,
  members: () => import('../../portal/platform/PlatformContractView.vue'),
  menus: () => import('../../portal/platform/PlatformResourcesView.vue'),
  'shop-menus': resourceWorkspace,
  resources: () => import('../../portal/platform/PlatformResourcesView.vue'),
  settings: resourceWorkspace,
  notices: resourceWorkspace,
  'audit-logs': () => import('../../portal/management/AuditLogWorkspace.vue'),
  monitoring: () => import('../../portal/platform/PlatformContractView.vue'),
} satisfies Partial<Record<string, RouteRecordRaw['component']>>

export const PLATFORM_PRODUCTION_RESOURCE_ALLOWLIST = Object.keys(productionComponents)
export const routes = adminRoutes('platform', [], productionComponents)
