import { createRouter, createWebHistory } from 'vue-router'

export const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/', name: 'home', component: () => import('./views/CatalogView.vue'), meta: { title: '鑫动商城' } },
    { path: '/search', name: 'search', component: () => import('./views/CatalogView.vue'), meta: { title: '搜索商品' } },
    { path: '/products/:id', name: 'product', component: () => import('./views/ProductView.vue'), meta: { title: '商品详情' } },
    { path: '/cart', name: 'cart', component: () => import('./views/CartView.vue'), meta: { title: '购物车', auth: true } },
    { path: '/login', name: 'login', component: () => import('./views/LoginView.vue'), meta: { title: '登录' } },
    { path: '/:pathMatch(.*)*', component: () => import('./views/NotFoundView.vue'), meta: { title: '页面不存在' } },
  ],
  scrollBehavior(to, from, saved) { return saved || (to.path === from.path ? undefined : { top: 0 }) },
})
router.beforeEach(to => {
  if (to.meta.auth && !sessionStorage.getItem('morrow.accessToken')) {
    return { name: 'login', query: { redirect: to.fullPath } }
  }
})
router.afterEach(to => { document.title = to.meta.title === '鑫动商城' ? '鑫动商城' : `${String(to.meta.title)} · 鑫动商城` })

export function safeRedirect(value: unknown) {
  return typeof value === 'string' && value.startsWith('/') && !value.startsWith('//') && !value.includes('\\') && !value.startsWith('/login') ? value : '/'
}
