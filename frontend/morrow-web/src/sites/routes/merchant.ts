import { adminRoutes } from './admin'
import { prototypeMode } from '../../lib/mode'
const pendingFeature = () => import('../../portal/UnavailableFeatureView.vue')
export const routes = adminRoutes('merchant', [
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
])
