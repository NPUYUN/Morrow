import { secureSession } from './secure-session'
import type { RouteLocationNormalizedLoaded } from 'vue-router'
import { prototypeMode } from './mode'

export type SiteRole = 'consumer' | 'merchant' | 'platform'
export type BuildSiteRole = SiteRole | 'unified'
export type AdminRole = Exclude<SiteRole, 'consumer'>
export const siteRole = __MORROW_SITE__
export const standaloneSite = siteRole !== 'unified'
export function siteStorageKeyFor(role: BuildSiteRole, key: string) {
  const name = key.replace(/^morrow\./, '').replace(/^\/+/, '')
  return role === 'unified' ? `morrow.${name}` : `morrow.${role}.${name}`
}
export const siteStorageKey = (key: string) => siteStorageKeyFor(siteRole, key)
export const tokenKey = siteStorageKey('accessToken')
export const sessionType = siteRole === 'merchant' ? 1 : siteRole === 'platform' ? 2 : 0

const recoveryNamespaces = [
  'checkout.',
  'payment.',
  'paymentAttempt.',
  'idempotency.',
  'requote.',
  'receipt.',
  'address.',
  'pendingCart',
  'merchantWrite.',
  'files.',
  'serviceWrite.',
]

export function isSiteRecoveryKey(key: string, role: BuildSiteRole) {
  const prefix = role === 'unified' ? 'morrow.' : `morrow.${role}.`
  if (!key.startsWith(prefix)) return false
  const name = key.slice(prefix.length)
  return recoveryNamespaces.some((namespace) => name === namespace || name.startsWith(namespace))
}

/** Clear only this site's token and checkout/payment recovery markers. */
export function clearSiteSessionStorage(storage: Storage, role: BuildSiteRole = siteRole) {
  if (role === siteRole) secureSession()?.clear()
  storage.removeItem(siteStorageKeyFor(role, 'accessToken'))
  storage.removeItem(siteStorageKeyFor(role, 'sessionCredentials'))
  const keys = Array.from({ length: storage.length }, (_, index) => storage.key(index)).filter(
    (key): key is string => key !== null && isSiteRecoveryKey(key, role),
  )
  for (const key of keys) {
    storage.removeItem(key)
  }
}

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
