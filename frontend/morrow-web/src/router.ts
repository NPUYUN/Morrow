import { createRouter, createWebHistory } from 'vue-router'
import { routes } from '@site/routes'
import { siteRole, standaloneSite } from './lib/site'
import { readSessionId } from './lib/session-credentials'
import { prototypeMode } from './lib/mode'

export const router = createRouter({
  history: createWebHistory(),
  routes,
  scrollBehavior(to, from, saved) {
    return saved || (to.path === from.path ? undefined : { top: 0 })
  },
})
router.beforeEach((to) => {
  if (to.meta.auth && !prototypeMode && !readSessionId()) {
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
  return typeof value === 'string' &&
    value.startsWith('/') &&
    !value.startsWith('//') &&
    !value.includes('\\') &&
    !value.startsWith('/login') &&
    (!standaloneSite ||
      (!router.resolve(value).meta.notFound && router.resolve(value).matched.length > 0))
    ? value
    : '/'
}
