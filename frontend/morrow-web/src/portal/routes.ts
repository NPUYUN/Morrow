import type { RouteRecordRaw } from 'vue-router'
import { prototypeMode } from '../lib/mode'

const consumerAuthRoute = () => import('./ConsumerAuthView.vue')
const productionReviewRoute: RouteRecordRaw[] = prototypeMode
  ? []
  : [
      {
        path: '/account/addresses',
        name: 'addresses',
        component: () => import('../live/AddressesView.vue'),
        meta: { title: '收货地址', auth: true },
      },
      {
        path: '/account/reviews',
        name: 'my-reviews',
        component: () => import('./RealServiceView.vue'),
        meta: { title: '我的评价', auth: true },
      },
    ]
export const portalRoutes: RouteRecordRaw[] = [
  ...productionReviewRoute,
  {
    path: '/categories',
    name: 'categories',
    component: prototypeMode
      ? () => import('./ExploreView.vue')
      : () => import('../views/CatalogView.vue'),
    meta: { title: '商品分类' },
  },
  {
    path: '/shops/:id',
    name: 'shop',
    component: prototypeMode
      ? () => import('./ExploreView.vue')
      : () => import('../live/ShopView.vue'),
    meta: { title: '店铺首页' },
  },
  {
    path: '/promotions',
    name: 'promotions',
    component: prototypeMode
      ? () => import('./ExploreView.vue')
      : () => import('../live/ConsumerActivities.vue'),
    meta: { title: '限时活动' },
  },
  {
    path: '/promotions/:id',
    name: 'promotion',
    component: prototypeMode
      ? () => import('./ExploreView.vue')
      : () => import('../live/ConsumerActivities.vue'),
    meta: { title: '活动详情' },
  },
  {
    path: '/coupons',
    name: 'coupons',
    component: prototypeMode
      ? () => import('./ExploreView.vue')
      : () => import('../live/ConsumerCoupons.vue'),
    meta: { title: '领券中心' },
  },
  {
    path: '/account/:section?',
    name: 'account',
    component: prototypeMode
      ? () => import('./AccountView.vue')
      : () => import('../live/ConsumerAccountView.vue'),
    meta: { title: '会员中心', auth: true },
  },
  {
    path: '/register',
    name: 'register',
    component: prototypeMode ? () => import('./AuthView.vue') : consumerAuthRoute,
    meta: { title: '注册' },
  },
  {
    path: '/forgot-password',
    name: 'forgot-password',
    component: prototypeMode ? () => import('./AuthView.vue') : consumerAuthRoute,
    meta: { title: '找回密码' },
  },
  {
    path: '/aftersales',
    name: 'aftersales',
    component: prototypeMode
      ? () => import('./ServiceView.vue')
      : () => import('./RealServiceView.vue'),
    meta: { title: '售后记录', auth: true },
  },
  {
    path: '/aftersales/apply/:id',
    name: 'refund-apply',
    component: prototypeMode
      ? () => import('./ServiceView.vue')
      : () => import('./RealServiceView.vue'),
    meta: { title: '申请售后', auth: true },
  },
  {
    path: '/aftersales/:id',
    name: 'refund-detail',
    component: prototypeMode
      ? () => import('./ServiceView.vue')
      : () => import('./RealServiceView.vue'),
    meta: { title: '售后进度', auth: true },
  },
  {
    path: '/orders/:id/logistics',
    name: 'logistics',
    component: prototypeMode
      ? () => import('./ServiceView.vue')
      : () => import('./RealServiceView.vue'),
    meta: { title: '物流轨迹', auth: true },
  },
  {
    path: '/orders/:id/review',
    name: 'review',
    component: prototypeMode
      ? () => import('./ServiceView.vue')
      : () => import('./RealServiceView.vue'),
    meta: { title: '评价晒单', auth: true },
  },
  {
    path: '/open-shop',
    name: 'open-shop',
    component: prototypeMode
      ? () => import('./ServiceView.vue')
      : () => import('../live/ShopApplicationView.vue'),
    meta: { title: '申请开店', auth: true },
  },
  {
    path: '/errors/:code',
    component: () => import('./ErrorView.vue'),
    meta: { title: '访问提示' },
  },
]
