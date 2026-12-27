import { flushSession } from '../lib/secure-session'
import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import { authApi } from '../api/auth'
import { pendingSessionRefresh } from '../api/client'
import {
  readSessionCredentials,
  readSessionId,
  saveSessionCredentials,
} from '../lib/session-credentials'
import { clearSiteSessionStorage, siteStorageKey } from '../lib/site'
import type { TokenInfo } from '../lib/session-credentials'

export const useSession = defineStore('session', () => {
  const identity = ref(readSessionId() || '')
  const loggedIn = computed(() => Boolean(identity.value))
  let generation = 0
  function clear() {
    generation++
    clearSiteSessionStorage(sessionStorage)
    sessionStorage.removeItem(siteStorageKey('product.guestCartSelection'))
    identity.value = ''
  }
  async function login(
    principal: string,
    credentials: string,
    captchaVerification?: string,
    signal?: AbortSignal,
  ) {
    return authenticate(
      () => authApi.login(principal, credentials, captchaVerification, signal),
      signal,
    )
  }
  async function loginSms(phone: string, requestId: string, code: string, signal?: AbortSignal) {
    return authenticate(() => authApi.loginSms(phone, requestId, code, signal), signal)
  }
  async function authenticate(send: () => Promise<TokenInfo>, signal?: AbortSignal) {
    const attempt = ++generation
    const issuedAt = Date.now()
    const result = await send()
    if (attempt !== generation || signal?.aborted) {
      void authApi.logout(result.accessToken).catch(() => {})
      throw new Error('登录请求已取消。')
    }
    const id = Array.from(crypto.getRandomValues(new Uint32Array(4)), (value) =>
      value.toString(16).padStart(8, '0'),
    ).join('')
    clearSiteSessionStorage(sessionStorage)
    saveSessionCredentials(result, id, issuedAt)
    try {
      await flushSession()
    } catch (error) {
      if (attempt === generation) clear()
      void authApi.logout(result.accessToken).catch(() => {})
      throw error
    }
    if (attempt !== generation || signal?.aborted) {
      void authApi.logout(result.accessToken).catch(() => {})
      throw new Error('登录请求已取消。')
    }
    identity.value = id
  }
  async function logout() {
    const credentials = readSessionCredentials()
    const rotation = credentials && pendingSessionRefresh(credentials.id)
    clear()
    await flushSession()
    if (!credentials) return
    const token = (await rotation?.catch(() => undefined)) || credentials.accessToken
    await authApi.logout(token)
  }
  return { loggedIn, sessionId: computed(() => identity.value), login, loginSms, logout, clear }
})
