import type { RouteRecordRaw } from 'vue-router'
import type { AdminRole } from '../../lib/site'
import { prototypeMode } from '../../lib/mode'
import { siteResources } from '@site/resources'

const pendingFeature = () => import('../../portal/UnavailableFeatureView.vue')

export function adminRoutes(
  role: AdminRole,
  extra: RouteRecordRaw[] = [],
  productionComponents: Partial<Record<string, RouteRecordRaw['component']>> = {},
): RouteRecordRaw[] {
  return [
    {
      path: '/',
      component: () => import('../../portal/AdminHome.vue'),
      meta: { title: '工作台', auth: true, role },
    },
    {
      path: '/login',
      name: 'admin-login',
      component: () => import('../AdminLogin.vue'),
      meta: { title: role === 'merchant' ? '商家登录' : '平台登录' },
    },
    ...extra,
    ...siteResources(role).map((resource) => ({
      path: '/' + resource.key + (resource.key === 'return-address' ? '' : '/:id?'),
      component: prototypeMode
        ? () => import('../../portal/ResourceView.vue')
        : productionComponents[resource.key] || pendingFeature,
      meta: { title: resource.title, resource: resource.key, auth: true, role },
    })),
    {
      path: '/:pathMatch(.*)*',
      component: () => import('../../views/NotFoundView.vue'),
      meta: { title: '页面不存在', notFound: true },
    },
  ]
}
