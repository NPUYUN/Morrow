import { idempotencyKey, markIntentState, type IntentState } from './trade'
import { readSessionId } from './session-credentials'
import { siteStorageKey } from './site'

export interface ServiceIntent<T> {
  body: T
  key: string
  state: IntentState
}

export async function serviceIntentScope(scope: string): Promise<string> {
  const token = readSessionId()
  if (!token) throw new Error('登录后才能执行此操作。')
  const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(token))
  const tokenScope = Array.from(new Uint8Array(digest).slice(0, 12), (v) =>
    v.toString(16).padStart(2, '0'),
  ).join('')
  if (readSessionId() !== token) throw new Error('登录账号已变化，请重新加载页面。')
  return `${scope}.${tokenScope}`
}

const keyFor = (scope: string) => siteStorageKey(`serviceWrite.${scope}`)

export function readServiceIntent<T>(scope: string): ServiceIntent<T> | null {
  try {
    const value = JSON.parse(
      sessionStorage.getItem(keyFor(scope)) || 'null',
    ) as ServiceIntent<T> | null
    return value && value.state !== 'COMPLETED' && value.state !== 'REJECTED' ? value : null
  } catch {
    sessionStorage.removeItem(keyFor(scope))
    return null
  }
}

export function beginServiceIntent<T>(scope: string, body: T): ServiceIntent<T> {
  const key = idempotencyKey(`service-${scope}`, body)
  const intent: ServiceIntent<T> = { body, key, state: 'PROCESSING' }
  sessionStorage.setItem(keyFor(scope), JSON.stringify(intent))
  markIntentState(`service-${scope}`, 'PROCESSING')
  return intent
}

export function updateServiceIntent<T>(
  scope: string,
  intent: ServiceIntent<T>,
  state: IntentState,
) {
  markIntentState(`service-${scope}`, state)
  if (state === 'COMPLETED' || state === 'REJECTED') sessionStorage.removeItem(keyFor(scope))
  else sessionStorage.setItem(keyFor(scope), JSON.stringify({ ...intent, state }))
}
