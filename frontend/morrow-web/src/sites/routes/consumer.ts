import type { RouteRecordRaw } from 'vue-router'
import { portalRoutes } from '../../portal/routes'
import { prototypeMode } from '../../lib/mode'

export const consumerPageRoutes: RouteRecordRaw[] = [
  ...portalRoutes,
  {
    path: '/',
    name: 'home',
    component: () => import('../../views/CatalogView.vue'),
    meta: { title: '鑫动商城' },
  },
  {
    path: '/search',
    name: 'search',
    component: () => import('../../views/CatalogView.vue'),
    meta: { title: '搜索商品' },
  },
  {
    path: '/products/:id',
    name: 'product',
    component: () => import('../../views/ProductView.vue'),
    meta: { title: '商品详情' },
  },
  {
    path: '/cart',
    name: 'cart',
    component: prototypeMode
      ? () => import('../../views/CartView.vue')
      : () => import('../../live/CartView.vue'),
    meta: { title: '购物车', auth: true },
  },
  {
    path: '/checkout',
    name: 'checkout',
    component: prototypeMode
      ? () => import('../../views/CheckoutView.vue')
      : () => import('../../live/CheckoutView.vue'),
    meta: { title: '确认订单', auth: true },
  },
  {
    path: '/payment/:id',
    name: 'payment',
    component: prototypeMode
      ? () => import('../../views/PaymentView.vue')
      : () => import('../../live/PaymentView.vue'),
    meta: { title: '收银台', auth: true },
  },
  {
    path: '/orders',
    name: 'orders',
    component: prototypeMode
      ? () => import('../../views/OrdersView.vue')
      : () => import('../../live/OrdersView.vue'),
    meta: { title: '我的订单', auth: true },
  },
  {
    path: '/orders/:id',
    name: 'order',
    component: prototypeMode
      ? () => import('../../views/OrderDetailView.vue')
      : () => import('../../live/OrderDetailView.vue'),
    meta: { title: '订单详情', auth: true },
  },
  {
    path: '/login',
    name: 'login',
    component: () => import('../../views/LoginView.vue'),
    meta: { title: '登录' },
  },
  {
    path: '/:pathMatch(.*)*',
    component: () => import('../../views/NotFoundView.vue'),
    meta: { title: '页面不存在', notFound: true },
  },
]
export const routes = consumerPageRoutes
