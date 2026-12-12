import { secureSession } from './secure-session'
import { sessionType, siteStorageKey, tokenKey } from './site'

export interface TokenInfo {
  accessToken: string
  refreshToken: string
  expiresIn: number
  refreshExpiresIn: number
  sysType: number
}

export type SessionCredentials = {
  id: string
  accessToken: string
  refreshToken?: string
  accessExpiresAt?: number
  refreshExpiresAt?: number
}

const credentialsKey = siteStorageKey('sessionCredentials')

export function readSessionCredentials(): SessionCredentials | undefined {
  const native = secureSession()
  if (native) {
    try {
      const value = JSON.parse(native.read() || 'null') as SessionCredentials | null
      return value &&
        typeof value.id === 'string' &&
        value.id &&
        typeof value.accessToken === 'string' &&
        value.accessToken
        ? value
        : undefined
    } catch {
      return
    }
  }
  const accessToken = sessionStorage.getItem(tokenKey)
  if (!accessToken) return
  const stored = sessionStorage.getItem(credentialsKey)
  if (stored) {
    try {
      const credentials = JSON.parse(stored) as SessionCredentials
      if (
        credentials?.accessToken === accessToken &&
        typeof credentials.id === 'string' &&
        credentials.id
      )
        return credentials
    } catch {
      // Existing sessions and fixtures can carry just an access token.
    }
  }
  return { id: accessToken, accessToken }
}

export const readSessionId = () => readSessionCredentials()?.id ?? null

export function hasRefreshCredentials(result: TokenInfo) {
  return (
    result?.sysType === sessionType &&
    typeof result.accessToken === 'string' &&
    Boolean(result.accessToken) &&
    typeof result.refreshToken === 'string' &&
    Boolean(result.refreshToken) &&
    Number.isSafeInteger(result.expiresIn) &&
    result.expiresIn > 0 &&
    Number.isSafeInteger(result.refreshExpiresIn) &&
    result.refreshExpiresIn >= result.expiresIn
  )
}

export function saveSessionCredentials(result: TokenInfo, id: string, issuedAt: number) {
  const credentials: SessionCredentials = { id, accessToken: result.accessToken }
  if (hasRefreshCredentials(result)) {
    credentials.refreshToken = result.refreshToken
    credentials.accessExpiresAt = issuedAt + result.expiresIn * 1000
    credentials.refreshExpiresAt = issuedAt + result.refreshExpiresIn * 1000
  }
  const native = secureSession()
  if (native) {
    native.write(JSON.stringify(credentials))
    return
  }
  sessionStorage.setItem(credentialsKey, JSON.stringify(credentials))
  sessionStorage.setItem(tokenKey, credentials.accessToken)
}
