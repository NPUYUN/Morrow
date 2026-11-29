import type { RouteRecordRaw } from 'vue-router'
import type { AdminRole } from '../../lib/site'
import { prototypeMode } from '../../lib/mode'
import { siteResources } from '@site/resources'

export function adminRoutes(role: AdminRole, extra: RouteRecordRaw[] = []): RouteRecordRaw[] {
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
      path: '/' + resource.key + '/:id?',
      component: () => import('../../portal/ResourceView.vue'),
      meta: { title: resource.title, resource: resource.key, auth: true, role },
    })),
    ...(prototypeMode
      ? [
          {
            path: '/prototype',
            component: () => import('../Directory.vue'),
            meta: { title: '页面目录' },
          },
        ]
      : []),
    {
      path: '/:pathMatch(.*)*',
      component: () => import('../../views/NotFoundView.vue'),
      meta: { title: '页面不存在', notFound: true },
    },
  ]
}
