import type { RouteLocationNormalizedLoaded } from 'vue-router'
import { prototypeMode } from './mode'

export type SiteRole = 'consumer' | 'merchant' | 'platform'
export type AdminRole = Exclude<SiteRole, 'consumer'>
export const siteRole = __MORROW_SITE__
export const standaloneSite = siteRole !== 'unified'
export const tokenKey = standaloneSite ? `morrow.${siteRole}.accessToken` : 'morrow.accessToken'
export const sessionType = siteRole === 'merchant' ? 1 : siteRole === 'platform' ? 2 : 0

export function adminRole(route: Pick<RouteLocationNormalizedLoaded, 'path' | 'meta'>): AdminRole {
  if (siteRole === 'merchant' || siteRole === 'platform') return siteRole
  return route.path.startsWith('/platform') ? 'platform' : 'merchant'
}

export function adminPath(role: AdminRole, path = '') {
  return `${standaloneSite ? '' : '/' + role}${path ? '/' + path.replace(/^\/+/, '') : ''}` || '/'
}

const configuredUrls = {
  consumer: import.meta.env.VITE_CONSUMER_URL,
  merchant: import.meta.env.VITE_MERCHANT_URL,
  platform: import.meta.env.VITE_PLATFORM_URL,
}
export function siteUrl(role: SiteRole): string | undefined {
  const configured = configuredUrls[role]
  if (configured) {
    try {
      const url = new URL(configured)
      if (!['http:', 'https:'].includes(url.protocol) || url.username || url.password) return
      return url.origin + '/'
    } catch {
      return
    }
  }
  if (prototypeMode || import.meta.env.DEV) {
    const base = prototypeMode ? 5190 : 5180
    return `http://127.0.0.1:${base + ['consumer', 'merchant', 'platform'].indexOf(role)}/`
  }
}
