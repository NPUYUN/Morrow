import { createRouter, createWebHistory } from 'vue-router'
import { routes } from '@site/routes'
import { tokenKey, siteRole, standaloneSite } from './lib/site'
import { prototypeMode } from './lib/mode'

export const router = createRouter({
  history: createWebHistory(),
  routes,
  scrollBehavior(to, from, saved) {
    return saved || (to.path === from.path ? undefined : { top: 0 })
  },
})
router.beforeEach((to) => {
  if (to.meta.auth && !prototypeMode && !sessionStorage.getItem(tokenKey)) {
    return {
      name: siteRole === 'merchant' || siteRole === 'platform' ? 'admin-login' : 'login',
      query: { redirect: to.fullPath },
    }
  }
})
router.afterEach((to) => {
  document.title = to.meta.title === '鑫动商城' ? '鑫动商城' : `${String(to.meta.title)} · 鑫动商城`
})

export function safeRedirect(value: unknown) {
  if (
    typeof value !== 'string' ||
    !value.startsWith('/') ||
    value.startsWith('//') ||
    value.includes('\\')
  )
    return '/'
  try {
    const target = router.resolve(value)
    if (!target.matched.length || target.matched.some((record) => record.meta.notFound)) return '/'
    if (target.name === 'login' || target.name === 'admin-login') return '/'
    if (
      standaloneSite &&
      target.matched.some((record) => record.meta.role && record.meta.role !== siteRole)
    )
      return '/'
    return value
  } catch {
    return '/'
  }
}
