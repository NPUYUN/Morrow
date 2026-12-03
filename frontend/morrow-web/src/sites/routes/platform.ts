import type { RouteRecordRaw } from 'vue-router'
import { adminRoutes } from './admin'

const productionComponents = {
  reviews: () => import('../../portal/PlatformReviewsView.vue'),
} satisfies Partial<Record<string, RouteRecordRaw['component']>>

export const PLATFORM_PRODUCTION_RESOURCE_ALLOWLIST = Object.keys(productionComponents)
export const routes = adminRoutes('platform', [], productionComponents)
