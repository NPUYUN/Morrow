import type { RouteRecordRaw } from 'vue-router'
import { prototypeMode } from '../lib/mode'
export const portalRoutes: RouteRecordRaw[] = [
  {
    path: '/categories',
    name: 'categories',
    component: () => import('./ExploreView.vue'),
    meta: { title: '商品分类' },
  },
  {
    path: '/shops/:id',
    name: 'shop',
    component: () => import('./ExploreView.vue'),
    meta: { title: '店铺首页' },
  },
  {
    path: '/promotions',
    name: 'promotions',
    component: () => import('./ExploreView.vue'),
    meta: { title: '限时活动' },
  },
  {
    path: '/promotions/:id',
    name: 'promotion',
    component: () => import('./ExploreView.vue'),
    meta: { title: '活动详情' },
  },
  {
    path: '/coupons',
    name: 'coupons',
    component: () => import('./ExploreView.vue'),
    meta: { title: '领券中心' },
  },
  {
    path: '/account/:section?',
    name: 'account',
    component: () => import('./AccountView.vue'),
    meta: { title: '会员中心', auth: true },
  },
  {
    path: '/register',
    name: 'register',
    component: () => import('./AuthView.vue'),
    meta: { title: '注册' },
  },
  {
    path: '/forgot-password',
    name: 'forgot-password',
    component: () => import('./AuthView.vue'),
    meta: { title: '找回密码' },
  },
  {
    path: '/aftersales',
    name: 'aftersales',
    component: () => import('./ServiceView.vue'),
    meta: { title: '售后记录', auth: true },
  },
  {
    path: '/aftersales/apply/:id',
    name: 'refund-apply',
    component: () => import('./ServiceView.vue'),
    meta: { title: '申请售后', auth: true },
  },
  {
    path: '/aftersales/:id',
    name: 'refund-detail',
    component: () => import('./ServiceView.vue'),
    meta: { title: '售后进度', auth: true },
  },
  {
    path: '/orders/:id/logistics',
    name: 'logistics',
    component: () => import('./ServiceView.vue'),
    meta: { title: '物流轨迹', auth: true },
  },
  {
    path: '/orders/:id/review',
    name: 'review',
    component: () => import('./ServiceView.vue'),
    meta: { title: '评价晒单', auth: true },
  },
  {
    path: '/open-shop',
    name: 'open-shop',
    component: () => import('./ServiceView.vue'),
    meta: { title: '申请开店' },
  },
  {
    path: '/errors/:code',
    component: () => import('./ErrorView.vue'),
    meta: { title: '访问提示' },
  },
  ...(prototypeMode
    ? [
        {
          path: '/prototype',
          component: () => import('../prototype/Directory.vue'),
          meta: { title: '页面目录' },
        },
        {
          path: '/:role(merchant|platform)/login',
          name: 'admin-login',
          component: () => import('./AuthView.vue'),
          meta: { title: '管理登录' },
        },
        {
          path: '/:role(merchant|platform)',
          component: () => import('./AdminHome.vue'),
          meta: { title: '工作台' },
        },
        {
          path: '/merchant/products/new',
          component: () => import('./ProductEditor.vue'),
          meta: { title: '发布商品' },
        },
        {
          path: '/merchant/products/:id/edit',
          component: () => import('./ProductEditor.vue'),
          meta: { title: '编辑商品' },
        },
        {
          path: '/:role(merchant|platform)/:resource/:id?',
          component: () => import('./ResourceView.vue'),
          meta: { title: '管理列表' },
        },
      ]
    : []),
]
