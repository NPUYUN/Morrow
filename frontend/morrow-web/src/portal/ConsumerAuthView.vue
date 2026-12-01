<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { authApi, type LegalDocument } from '../api/auth'
import { errorMessage, operationState } from '../api/client'
import { siteRole } from '../lib/site'
import CaptchaSlider from './CaptchaSlider.vue'

const route = useRoute()
const router = useRouter()
const isRegister = computed(() => route.name === 'register')
const title = computed(() => (isRegister.value ? '创建消费者账号' : '重设密码'))
const form = reactive({ phone: '', password: '', confirmPassword: '', nickName: '', smsCode: '' })
const agreement = ref<LegalDocument>()
const agreementAccepted = ref(false)
const agreementError = ref('')
const requestId = ref('')
const smsMode = ref('')
const countdown = ref(0)
const busy = ref(false)
const operationUnknown = ref(false)
const showCaptcha = ref(false)
const notice = ref('')
const codeTimer = ref<number>()
const captchaPhone = ref('')
const formRevision = ref(0)
let mounted = true

const phoneValid = computed(() => /^1[3-9][0-9]{9}$/.test(form.phone))
const passwordHint = '6–20位，至少包含大写、小写、数字、特殊符号中的两类，且不能与手机号相同。'
const canSubmit = computed(() => {
  const base =
    phoneValid.value &&
    /^\d{6}$/.test(form.smsCode) &&
    !!form.password &&
    form.password === form.confirmPassword &&
    !busy.value &&
    !operationUnknown.value
  if (isRegister.value)
    return base && !!requestId.value && !!agreement.value && agreementAccepted.value
  return base && !!requestId.value && !!form.password && form.password === form.confirmPassword
})

onMounted(async () => {
  if (siteRole !== 'consumer' && siteRole !== 'unified') {
    agreementError.value = '消费者注册和找回密码仅在消费者网站提供。'
    return
  }
  if (!isRegister.value) return
  try {
    agreement.value = await authApi.registrationAgreement()
  } catch (error) {
    agreementError.value = errorMessage(error)
  }
})

watch([() => form.phone, () => route.name], () => {
  formRevision.value++
  busy.value = false
  requestId.value = ''
  form.smsCode = ''
  smsMode.value = ''
  operationUnknown.value = false
  countdown.value = 0
  if (codeTimer.value) window.clearInterval(codeTimer.value)
  codeTimer.value = undefined
  showCaptcha.value = false
  notice.value = ''
})

function startCountdown(seconds: number) {
  countdown.value = seconds
  if (codeTimer.value) window.clearInterval(codeTimer.value)
  codeTimer.value = window.setInterval(() => {
    countdown.value = Math.max(0, countdown.value - 1)
    if (!countdown.value && codeTimer.value) {
      window.clearInterval(codeTimer.value)
      codeTimer.value = undefined
    }
  }, 1000)
}

async function beginSms() {
  notice.value = ''
  if (!phoneValid.value || countdown.value > 0 || busy.value) return
  captchaPhone.value = form.phone
  showCaptcha.value = true
}

async function captchaVerified(proof: string) {
  showCaptcha.value = false
  if (captchaPhone.value !== form.phone) {
    notice.value = '手机号已变化，请重新验证。'
    return
  }
  busy.value = true
  const revision = formRevision.value
  const phone = form.phone
  const scene = isRegister.value ? 'REGISTER' : 'RESET_PASSWORD'
  try {
    const result = await authApi.sendSms(phone, scene, proof)
    if (!mounted || revision !== formRevision.value) return
    requestId.value = result.requestId
    operationUnknown.value = false
    smsMode.value = result.deliveryMode
    startCountdown(result.cooldownSeconds)
    notice.value =
      result.deliveryMode === 'TEST_SINK_NO_DELIVERY'
        ? '本机测试传输器已接收请求，但没有向运营商发送短信。请使用下方本机读取入口。'
        : '短信服务已受理，请查看手机短信。'
  } catch (error) {
    if (!mounted || revision !== formRevision.value) return
    notice.value =
      operationState(error) === 'UNKNOWN'
        ? '短信申请结果暂未确认。请等待冷却时间后重新获取；不要把旧验证码当作已送达。'
        : errorMessage(error)
    if (operationState(error) === 'UNKNOWN') startCountdown(60)
  } finally {
    if (mounted && revision === formRevision.value) busy.value = false
  }
}

async function submit() {
  notice.value = ''
  if (!canSubmit.value) return
  if (!phoneValid.value) {
    notice.value = '请输入有效手机号。'
    return
  }
  if (isRegister.value && !agreementAccepted.value) {
    notice.value = '请阅读并同意当前用户协议。'
    return
  }
  if (!isRegister.value && form.password !== form.confirmPassword) {
    notice.value = '两次输入的新密码不一致。'
    return
  }
  busy.value = true
  const revision = formRevision.value
  try {
    if (isRegister.value) {
      await authApi.register({
        userName: form.phone,
        password: form.password,
        smsRequestId: requestId.value,
        smsCode: form.smsCode,
        agreementVersion: agreement.value!.version,
        ...(form.nickName.trim() ? { nickName: form.nickName.trim() } : {}),
      })
      if (!mounted || revision !== formRevision.value) return
      await router.replace({ name: 'login', query: { registered: '1' } })
    } else {
      await authApi.resetPassword({
        phone: form.phone,
        smsRequestId: requestId.value,
        code: form.smsCode,
        newPassword: form.password,
      })
      if (!mounted || revision !== formRevision.value) return
      await router.replace({ name: 'login', query: { passwordReset: '1' } })
    }
  } catch (error) {
    if (!mounted || revision !== formRevision.value) return
    if (operationState(error) === 'UNKNOWN') {
      operationUnknown.value = true
      notice.value = isRegister.value
        ? '注册结果暂未确认。请先用当前手机号和密码尝试登录；若无法登录，再获取新验证码后重试。'
        : '改密结果暂未确认。请先尝试用新密码登录；若仍无法登录，再获取新验证码后重试。'
    } else {
      notice.value = errorMessage(error)
    }
  } finally {
    if (mounted && revision === formRevision.value) busy.value = false
  }
}

onBeforeUnmount(() => {
  mounted = false
  if (codeTimer.value) window.clearInterval(codeTimer.value)
})
</script>

<template>
  <main class="consumer-auth-page">
    <RouterLink class="auth-back" to="/">← 返回商城</RouterLink>
    <section class="consumer-auth-card">
      <div class="auth-mark">鑫动商城</div>
      <p class="auth-eyebrow">消费者账号</p>
      <h1>{{ title }}</h1>
      <p class="auth-intro">使用手机号验证身份，密码与验证码仅用于本次请求。</p>

      <div v-if="isRegister && agreementError" class="auth-state" role="alert">
        当前用户协议来源暂不可用，注册已关闭。{{ agreementError }}
      </div>
      <article v-if="isRegister && agreement" class="agreement-panel">
        <h2>{{ agreement.title }}</h2>
        <small>版本 {{ agreement.version }} · 生效时间 {{ agreement.effectiveAt }}</small>
        <div class="agreement-copy">{{ agreement.content }}</div>
      </article>

      <form @submit.prevent="submit">
        <label for="consumer-phone">手机号</label>
        <input
          id="consumer-phone"
          v-model.trim="form.phone"
          type="tel"
          autocomplete="tel"
          inputmode="numeric"
          maxlength="11"
          required
        />

        <label for="consumer-sms-code">短信验证码</label>
        <div class="sms-row">
          <input
            id="consumer-sms-code"
            v-model.trim="form.smsCode"
            inputmode="numeric"
            autocomplete="one-time-code"
            maxlength="6"
            pattern="[0-9]{6}"
            required
          />
          <button
            type="button"
            class="auth-secondary"
            :disabled="!phoneValid || countdown > 0 || busy"
            @click="beginSms"
          >
            {{ countdown ? `${countdown}s后重试` : requestId ? '重新获取' : '获取验证码' }}
          </button>
        </div>

        <CaptchaSlider v-if="showCaptcha" @verified="captchaVerified" />
        <div v-if="requestId && smsMode === 'TEST_SINK_NO_DELIVERY'" class="test-sink-note">
          <strong>本机测试模式</strong>
          <span>此模式不发送真实短信，测试验证码只在本机认证服务开放。</span>
          <a
            :href="`http://127.0.0.1:9101/local-test/sms/${form.phone}/${requestId}`"
            target="_blank"
            rel="noreferrer"
            >读取本机测试验证码</a
          >
        </div>

        <template v-if="isRegister">
          <label for="consumer-nickname">昵称（可选）</label>
          <input
            id="consumer-nickname"
            v-model.trim="form.nickName"
            maxlength="20"
            autocomplete="nickname"
          />
        </template>

        <label for="consumer-password">{{ isRegister ? '设置密码' : '新密码' }}</label>
        <input
          id="consumer-password"
          v-model="form.password"
          type="password"
          autocomplete="new-password"
          minlength="6"
          maxlength="20"
          required
        />
        <small class="password-hint">{{ passwordHint }}</small>
        <label for="consumer-confirm">确认密码</label>
        <input
          id="consumer-confirm"
          v-model="form.confirmPassword"
          type="password"
          autocomplete="new-password"
          minlength="6"
          maxlength="20"
          required
        />

        <label v-if="isRegister && agreement" class="agreement-check">
          <input v-model="agreementAccepted" type="checkbox" />
          <span>我已阅读并同意《{{ agreement.title }}》</span>
        </label>
        <p v-if="notice" class="auth-notice" role="status">{{ notice }}</p>
        <button
          class="auth-submit"
          type="submit"
          :disabled="!canSubmit || (isRegister && !agreement)"
        >
          {{ busy ? '正在处理…' : isRegister ? '注册并前往登录' : '确认重设密码' }}
        </button>
      </form>
      <RouterLink class="auth-login-link" :to="{ name: 'login' }">已有账号？前往登录</RouterLink>
    </section>
  </main>
</template>

<style scoped>
.consumer-auth-page {
  min-height: 100vh;
  padding: 28px 18px 64px;
  background: linear-gradient(145deg, #fbf7f3, #f3f5f6 65%);
}
.auth-back {
  display: inline-block;
  margin: 0 max(calc((100vw - 520px) / 2), 0px) 20px;
  color: #5c6771;
  font-size: 14px;
}
.consumer-auth-card {
  width: min(100%, 520px);
  margin: 0 auto;
  padding: clamp(24px, 5vw, 40px);
  border: 1px solid #e2e4e6;
  border-radius: 16px;
  background: #fff;
  box-shadow: 0 18px 52px #26374610;
}
.auth-mark {
  color: #8d3e28;
  font-size: 18px;
  font-weight: 700;
  letter-spacing: 0.08em;
}
.auth-eyebrow {
  margin: 28px 0 6px;
  color: #8d3e28;
  font-size: 12px;
  letter-spacing: 0.12em;
  text-transform: uppercase;
}
h1 {
  margin: 0;
  font-size: clamp(26px, 5vw, 34px);
}
.auth-intro {
  margin: 10px 0 24px;
  color: #66717b;
  line-height: 1.6;
}
form {
  display: grid;
  gap: 10px;
}
form > label {
  margin-top: 8px;
  color: #38434d;
  font-size: 14px;
  font-weight: 600;
}
input:not([type='checkbox']) {
  width: 100%;
  min-height: 46px;
  padding: 10px 12px;
  border: 1px solid #cfd5da;
  border-radius: 8px;
  background: #fff;
  font: inherit;
}
input:focus {
  outline: 2px solid #f2d4c8;
  border-color: #8d3e28;
}
.sms-row {
  display: flex;
  gap: 8px;
}
.sms-row > input {
  min-width: 0;
  flex: 1;
}
.auth-secondary {
  flex: 0 0 auto;
  min-height: 46px;
  padding: 0 14px;
  border: 1px solid #d7b4a7;
  border-radius: 8px;
  color: #8d3e28;
  background: #fff;
}
.auth-secondary:disabled,
.auth-submit:disabled {
  cursor: not-allowed;
  opacity: 0.55;
}
.password-hint {
  color: #66717b;
  line-height: 1.5;
}
.agreement-panel {
  margin: 16px 0;
  padding: 14px;
  border: 1px solid #e2e4e6;
  border-radius: 9px;
  background: #fafbfc;
}
.agreement-panel h2 {
  margin: 0 0 6px;
  font-size: 16px;
}
.agreement-panel small {
  color: #66717b;
}
.agreement-copy {
  max-height: 150px;
  margin-top: 10px;
  overflow: auto;
  white-space: pre-wrap;
  color: #47525d;
  font-size: 13px;
  line-height: 1.6;
}
.agreement-check {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  margin-top: 8px;
  font-weight: 400;
}
.agreement-check input {
  margin-top: 3px;
}
.auth-submit {
  min-height: 48px;
  margin-top: 8px;
  border-radius: 8px;
  color: #fff;
  background: #8d3e28;
  font: inherit;
  font-weight: 700;
}
.auth-submit:hover:not(:disabled) {
  background: #74321f;
}
.auth-state,
.auth-notice,
.test-sink-note {
  padding: 12px 14px;
  border-radius: 8px;
  font-size: 13px;
  line-height: 1.5;
}
.auth-state {
  margin: 18px 0;
  border: 1px solid #e2c9a6;
  color: #674b27;
  background: #fff8eb;
}
.auth-notice {
  margin: 4px 0;
  border: 1px solid #e2c9a6;
  color: #674b27;
  background: #fff8eb;
}
.test-sink-note {
  display: grid;
  gap: 4px;
  border: 1px solid #e2c9a6;
  color: #674b27;
  background: #fff8eb;
}
.test-sink-note a,
.auth-login-link {
  color: #8d3e28;
  text-decoration: underline;
  text-underline-offset: 3px;
}
.auth-login-link {
  display: block;
  margin-top: 22px;
  text-align: center;
  font-size: 14px;
}
</style>
