import type { RouteRecordRaw } from 'vue-router'
import { prototypeMode } from '../../lib/mode'
export const legacyAdminRoutes: RouteRecordRaw[] = [
  ...(prototypeMode
    ? [
        {
          path: '/prototype',
          component: () => import('../../prototype/Directory.vue'),
          meta: { title: '页面目录' },
        },
        {
          path: '/:role(merchant|platform)/login',
          name: 'admin-login',
          component: () => import('../../portal/AuthView.vue'),
          meta: { title: '管理登录' },
        },
        {
          path: '/:role(merchant|platform)',
          component: () => import('../../portal/AdminHome.vue'),
          meta: { title: '工作台' },
        },
        {
          path: '/merchant/products/new',
          component: () => import('../../portal/ProductEditor.vue'),
          meta: { title: '发布商品' },
        },
        {
          path: '/merchant/products/:id/edit',
          component: () => import('../../portal/ProductEditor.vue'),
          meta: { title: '编辑商品' },
        },
        {
          path: '/:role(merchant|platform)/:resource/:id?',
          component: () => import('../../portal/ResourceView.vue'),
          meta: { title: '管理列表' },
        },
      ]
    : []),
]
