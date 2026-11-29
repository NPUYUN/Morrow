import { adminRoutes } from './admin'
export const routes = adminRoutes('merchant', [
  {
    path: '/products/new',
    component: () => import('../../portal/ProductEditor.vue'),
    meta: { title: '发布商品', auth: true, role: 'merchant' },
  },
  {
    path: '/products/:id/edit',
    component: () => import('../../portal/ProductEditor.vue'),
    meta: { title: '编辑商品', auth: true, role: 'merchant' },
  },
])
