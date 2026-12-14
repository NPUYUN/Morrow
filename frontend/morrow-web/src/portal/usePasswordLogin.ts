import { onScopeDispose, ref, watch, type Ref } from 'vue'
import { ApiError, errorMessage } from '../api/client'
import { useSession } from '../stores/session'

export function usePasswordLogin(principal: Ref<string>, password: Ref<string>) {
  const session = useSession()
  const busy = ref(false)
  const error = ref('')
  const challengeRequired = ref(false)
  const challengeVersion = ref(0)
  const verified = ref(false)
  const scope = new AbortController()
  let proof: { value: string; expiresAt: number } | undefined
  let expiryTimer: ReturnType<typeof setTimeout> | undefined

  function clearProof() {
    clearTimeout(expiryTimer)
    proof = undefined
    verified.value = false
  }

  function cancelChallenge() {
    clearProof()
    challengeRequired.value = false
    error.value = ''
  }

  function requestChallenge(message: string) {
    clearProof()
    challengeRequired.value = true
    challengeVersion.value++
    error.value = message
  }

  function acceptProof(value: string, expiresAt: string) {
    const expiry = Date.parse(expiresAt)
    if (!value || !Number.isFinite(expiry) || expiry <= Date.now()) {
      requestChallenge('图形验证已过期，请重新验证。')
      return
    }
    proof = { value, expiresAt: expiry }
    verified.value = true
    error.value = ''
    expiryTimer = setTimeout(() => {
      requestChallenge('图形验证已过期，请重新验证。')
    }, expiry - Date.now())
  }

  watch(principal, cancelChallenge, { flush: 'sync' })
  onScopeDispose(() => {
    scope.abort()
    clearProof()
  })

  async function submit(validate?: () => string) {
    if (busy.value) return false
    error.value = validate?.() || ''
    if (error.value) return false
    if (challengeRequired.value && (!proof || proof.expiresAt <= Date.now())) {
      error.value = '请完成图形验证。'
      return false
    }
    const captchaVerification = proof?.value
    clearProof()
    busy.value = true
    try {
      await session.login(principal.value.trim(), password.value, captchaVerification, scope.signal)
      password.value = ''
      return true
    } catch (reason) {
      if (scope.signal.aborted) return false
      if (
        reason instanceof ApiError &&
        ['CAPTCHA_REQUIRED', 'CAPTCHA_INVALID'].includes(reason.code)
      ) {
        requestChallenge(
          reason.code === 'CAPTCHA_INVALID' ? '图形验证失效，请重新验证。' : '请完成图形验证。',
        )
      } else if (challengeRequired.value) {
        requestChallenge(errorMessage(reason))
      } else {
        error.value = errorMessage(reason)
      }
      return false
    } finally {
      busy.value = false
    }
  }

  return {
    busy,
    error,
    challengeRequired,
    challengeVersion,
    verified,
    acceptProof,
    cancelChallenge,
    submit,
  }
}
