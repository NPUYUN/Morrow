import { adminRoutes } from './admin'
export const routes = adminRoutes('platform', [], {
  reviews: () => import('../../portal/platform/PlatformReviewsView.vue'),
})
