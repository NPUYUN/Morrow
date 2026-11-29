import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import { shopApi } from '../api/shop'

export const useSession = defineStore('session', () => {
  const token = ref(sessionStorage.getItem('morrow.accessToken') || '')
  const loggedIn = computed(() => Boolean(token.value))
  function clear() {
    token.value = ''
    sessionStorage.removeItem('morrow.accessToken')
    for (const key of Object.keys(sessionStorage)) {
      if (key.startsWith('morrow.idempotency.') || key.startsWith('morrow.payment.') || key.startsWith('morrow.checkout.')) {
        sessionStorage.removeItem(key)
      }
    }
  }
  async function login(principal: string, credentials: string) {
    const result = await shopApi.login(principal, credentials)
    if (!result.accessToken) throw new Error('登录响应缺少会话信息，请重试。')
    token.value = result.accessToken
    sessionStorage.setItem('morrow.accessToken', token.value)
  }
  async function logout() { await shopApi.logout(); clear() }
  return { loggedIn, login, logout, clear }
})
