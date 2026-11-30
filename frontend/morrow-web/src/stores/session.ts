import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import { authApi } from '../api/auth'
import { tokenKey } from '../lib/site'

export const useSession = defineStore('session', () => {
  const token = ref(sessionStorage.getItem(tokenKey) || '')
  const loggedIn = computed(() => Boolean(token.value))
  function clear() {
    token.value = ''
    sessionStorage.removeItem(tokenKey)
  }
  async function login(principal: string, credentials: string) {
    const result = await authApi.login(principal, credentials)
    if (!result.accessToken) throw new Error('登录响应缺少会话信息，请重试。')
    token.value = result.accessToken
    sessionStorage.setItem(tokenKey, token.value)
  }
  async function logout() {
    try {
      await authApi.logout()
    } finally {
      clear()
    }
  }
  return { loggedIn, login, logout, clear }
})
