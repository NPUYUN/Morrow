<script setup lang="ts">
import { Eye, EyeSlash } from '../consumer/icons'
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue'

import { safeRedirect } from '../router'
import { useRoute, useRouter } from 'vue-router'
import { allowsLocalSmsTestLink, authApi, type LegalDocument } from '../api/auth'
import { errorMessage, operationState } from '../api/client'
import { siteRole } from '../lib/site'
import CaptchaSlider from './CaptchaSlider.vue'

const route = useRoute()
const router = useRouter()
const isRegister = computed(() => route.name === 'register')
const visible = ref(false)
const privacy = ref<LegalDocument>()
const title = computed(() => (isRegister.value ? '免费注册' : '重设密码'))
const form = reactive({ phone: '', password: '', confirmPassword: '', nickName: '', smsCode: '' })
const agreement = ref<LegalDocument>()
const agreementAccepted = ref(false)
const agreementError = ref('')
const privacyError = ref('')
const phoneTouched = ref(false)
const agreementDate = computed(() =>
  agreement.value ? new Date(agreement.value.effectiveAt).toLocaleDateString('zh-CN') : '',
)
const agreementLoading = ref(false)
const passwordTouched = ref(false)
const confirmTouched = ref(false)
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
let agreementRevision = 0

const phoneValid = computed(() => /^1[3-9][0-9]{9}$/.test(form.phone))
const phoneError = computed(() => {
  if (!phoneTouched.value || phoneValid.value) return ''
  return form.phone.length < 11 ? '请输入11位有效手机号。' : '手机号格式不正确，请检查号码。'
})
const registrationReady = computed(
  () => !!agreement.value && !!privacy.value && !agreementLoading.value,
)
const passwordHint = '6–20位，至少包含大写、小写、数字、特殊符号中的两类，且不能与手机号相同。'
const localTestHost = allowsLocalSmsTestLink(window.location.hostname)
const passwordError = computed(() => {
  if (!form.password) return ''
  if (form.password.length < 6 || form.password.length > 20) return '密码须为6–20位。'
  if (form.password === form.phone) return '密码不能与手机号相同。'
  if ([/[A-Z]/, /[a-z]/, /[0-9]/, /[^A-Za-z0-9\s]/].filter((t) => t.test(form.password)).length < 2)
    return '请至少组合两类字符，如字母和数字。'
  return ''
})
const confirmError = computed(() =>
  form.confirmPassword && form.password !== form.confirmPassword ? '两次输入的密码不一致。' : '',
)
const canRequestSms = computed(
  () => phoneValid.value && (!isRegister.value || registrationReady.value),
)
const canSubmit = computed(() => {
  const base =
    phoneValid.value &&
    /^\d{6}$/.test(form.smsCode) &&
    !!form.password &&
    !passwordError.value &&
    form.password === form.confirmPassword &&
    !busy.value &&
    !operationUnknown.value
  if (isRegister.value)
    return base && !!requestId.value && registrationReady.value && agreementAccepted.value
  return base && !!requestId.value && !!form.password && form.password === form.confirmPassword
})

async function loadAgreement() {
  const revision = ++agreementRevision
  agreement.value = undefined
  privacy.value = undefined
  agreementError.value = ''
  privacyError.value = ''
  agreementAccepted.value = false
  agreementLoading.value = false
  if (siteRole !== 'consumer' && siteRole !== 'unified') {
    agreementError.value = '消费者注册和找回密码仅在消费者网站提供。'
    return
  }
  if (!isRegister.value) return
  agreementLoading.value = true
  try {
    const [termsResult, privacyResult] = await Promise.allSettled([
      authApi.registrationAgreement(),
      authApi.privacy(),
    ])
    if (!mounted || revision !== agreementRevision) return
    if (termsResult.status === 'fulfilled') agreement.value = termsResult.value
    else agreementError.value = errorMessage(termsResult.reason)
    if (privacyResult.status === 'fulfilled') privacy.value = privacyResult.value
    else privacyError.value = errorMessage(privacyResult.reason)
  } finally {
    if (mounted && revision === agreementRevision) agreementLoading.value = false
  }
}

watch(
  () => route.name,
  () => {
    form.password = ''
    form.confirmPassword = ''
    passwordTouched.value = false
    confirmTouched.value = false
    phoneTouched.value = false
    void loadAgreement()
  },
  { immediate: true },
)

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
  const retryAt = Date.now() + seconds * 1000
  countdown.value = seconds
  if (codeTimer.value) window.clearInterval(codeTimer.value)
  codeTimer.value = window.setInterval(() => {
    countdown.value = Math.max(0, Math.ceil((retryAt - Date.now()) / 1000))
    if (!countdown.value && codeTimer.value) {
      window.clearInterval(codeTimer.value)
      codeTimer.value = undefined
    }
  }, 1000)
}

async function beginSms() {
  notice.value = ''
  if (!canRequestSms.value || countdown.value > 0 || busy.value) return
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
  requestId.value = ''
  form.smsCode = ''
  smsMode.value = ''
  try {
    const result = await authApi.sendSms(phone, scene, proof)
    if (!mounted || revision !== formRevision.value) return
    requestId.value = result.requestId
    operationUnknown.value = false
    smsMode.value = result.deliveryMode
    startCountdown(result.cooldownSeconds)
    notice.value =
      result.deliveryMode === 'TEST_SINK_NO_DELIVERY'
        ? localTestHost
          ? '本机测试传输器已接收请求，请使用本机读取入口。'
          : '测试模式不会发送手机短信，请联系演示负责人读取测试验证码。'
        : result.deliveryMode === 'UNKNOWN'
          ? '短信申请已返回，但传输渠道未确认；请勿将验证码视为已送达。'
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
  if (isRegister.value && !registrationReady.value) {
    notice.value = '用户协议和隐私政策均确认可用后才能注册，请重新加载后再试。'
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
      await router.replace({
        name: 'login',
        query: { registered: '1', redirect: safeRedirect(route.query.redirect) },
      })
    } else {
      await authApi.resetPassword({
        phone: form.phone,
        smsRequestId: requestId.value,
        code: form.smsCode,
        newPassword: form.password,
      })
      if (!mounted || revision !== formRevision.value) return
      await router.replace({
        name: 'login',
        query: { passwordReset: '1', redirect: safeRedirect(route.query.redirect) },
      })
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
  agreementRevision++
  form.password = ''
  form.confirmPassword = ''
  form.smsCode = ''
  if (codeTimer.value) window.clearInterval(codeTimer.value)
})
</script>

<template>
  <div class="access-register">
    <section class="access-action">
      <h1>{{ title }}</h1>

      <p v-if="isRegister && agreementLoading" role="status">正在加载用户协议与隐私政策…</p>
      <div v-if="isRegister && (agreementError || privacyError)" class="auth-state" role="alert">
        <p v-if="agreementError">用户协议暂时无法加载。{{ agreementError }}</p>
        <p v-if="privacyError">隐私政策暂时无法加载。{{ privacyError }}</p>
        <button type="button" class="auth-secondary" :disabled="busy" @click="loadAgreement">
          重新加载协议与隐私政策
        </button>
      </div>
      <details v-if="localTestHost" class="access-tip">
        <summary>如何获取测试验证码？</summary>
        本机演示使用 199000000XX 测试号码。{{
          isRegister ? '请选未注册的号码，如尾号 85–99。' : ''
        }}发码后点击收件箱查看验证码。
      </details>
      <form @submit.prevent="submit">
        <label for="consumer-phone">手机号</label>
        <input
          id="consumer-phone"
          placeholder="请输入 11 位手机号"
          v-model.trim="form.phone"
          type="tel"
          autocomplete="tel"
          inputmode="numeric"
          enterkeyhint="next"
          maxlength="11"
          :aria-invalid="!!phoneError"
          aria-describedby="consumer-phone-error"
          @blur="phoneTouched = true"
          required
        />
        <small
          id="consumer-phone-error"
          class="field-error"
          :role="phoneError ? 'alert' : undefined"
          >{{ phoneError }}</small
        >
        <label for="consumer-sms-code">短信验证码</label>
        <div class="sms-row">
          <input
            id="consumer-sms-code"
            placeholder="请输入 6 位验证码"
            v-model.trim="form.smsCode"
            inputmode="numeric"
            enterkeyhint="next"
            autocomplete="one-time-code"
            maxlength="6"
            pattern="[0-9]{6}"
            required
          />
          <button
            type="button"
            class="auth-secondary"
            :disabled="!canRequestSms || countdown > 0 || busy"
            @click="beginSms"
          >
            {{ countdown ? `${countdown}s后重试` : requestId ? '重新获取' : '获取验证码' }}
          </button>
        </div>

        <CaptchaSlider
          v-if="showCaptcha"
          cancellable
          @cancel="showCaptcha = false"
          @verified="captchaVerified"
        />
        <div v-if="requestId && smsMode === 'TEST_SINK_NO_DELIVERY'" class="test-sink-note">
          <strong>本机测试模式</strong>
          <span>此模式不发送真实短信，测试验证码只在本机认证服务开放。</span>
          <a
            v-if="localTestHost"
            :href="`http://127.0.0.1:9101/ua/local-test/sms/${encodeURIComponent(form.phone)}/${encodeURIComponent(requestId)}`"
            target="_blank"
            rel="noreferrer"
            >读取本机测试验证码</a
          >
        </div>

        <template v-if="isRegister">
          <label for="consumer-nickname">昵称（可选）</label>
          <input
            id="consumer-nickname"
            placeholder="昵称（可选）"
            v-model.trim="form.nickName"
            maxlength="20"
            autocomplete="nickname"
            enterkeyhint="next"
          />
        </template>

        <label for="consumer-password">{{ isRegister ? '设置密码' : '新密码' }}</label>
        <div class="access-password">
          <input
            id="consumer-password"
            placeholder="请设置 6–20 位密码"
            v-model="form.password"
            :type="visible ? 'text' : 'password'"
            autocomplete="new-password"
            autocapitalize="none"
            :spellcheck="false"
            enterkeyhint="next"
            minlength="6"
            maxlength="20"
            :aria-invalid="passwordTouched && !!passwordError"
            aria-describedby="consumer-password-hint consumer-password-error"
            @input="passwordTouched = true"
            @blur="passwordTouched = true"
            required
          />
          <button type="button" class="xd-show" @click="visible = !visible">
            <component :is="visible ? EyeSlash : Eye" /><span class="sr-only">{{
              visible ? '隐藏密码' : '显示密码'
            }}</span>
          </button>
        </div>
        <div class="password-feedback">
          <small
            id="consumer-password-hint"
            class="password-hint"
            :class="{ obscured: passwordTouched && !!passwordError }"
            >{{ passwordHint }}</small
          >
          <small
            id="consumer-password-error"
            class="field-error"
            :role="passwordTouched && passwordError ? 'alert' : undefined"
            >{{ passwordTouched ? passwordError : '' }}</small
          >
        </div>
        <label for="consumer-confirm">确认密码</label>
        <input
          id="consumer-confirm"
          placeholder="请再次输入密码"
          v-model="form.confirmPassword"
          :type="visible ? 'text' : 'password'"
          autocomplete="new-password"
          autocapitalize="none"
          :spellcheck="false"
          :enterkeyhint="isRegister ? 'done' : 'go'"
          minlength="6"
          maxlength="20"
          :aria-invalid="confirmTouched && !!confirmError"
          aria-describedby="consumer-confirm-error"
          @input="confirmTouched = true"
          @blur="confirmTouched = true"
          required
        />
        <small
          id="consumer-confirm-error"
          class="field-error"
          :role="confirmTouched && confirmError ? 'alert' : undefined"
          >{{ confirmTouched ? confirmError : '' }}</small
        >

        <div v-if="isRegister && agreement && privacy" class="xd-terms">
          <details name="policy">
            <summary>《用户注册协议》</summary>
            <p>{{ agreement.content }}</p>
            <small>{{ agreement.version }} · {{ agreementDate }}</small>
          </details>
          <details name="policy">
            <summary>《隐私政策》</summary>
            <p>{{ privacy.content }}</p>
            <small>{{ privacy.version }}</small>
          </details>
          <details name="policy">
            <summary>《会员服务条款》</summary>
            <p>
              成功注册后成为普通会员，积分初始为零。可通过签到、购物和评价获取积分。积分有效期为 365
              天，100 积分抵 1 元，最高可抵扣券后商品金额的
              50%，运费不参与。兑换订单不叠加优惠券。请妥善保管账号，安全中心可更新密码及绑定手机。
            </p>
            <small>随用户协议 {{ agreement.version }} 生效</small>
          </details>
        </div>
        <div v-if="isRegister && registrationReady && agreement" class="agreement-check">
          <input id="consumer-agreement" v-model="agreementAccepted" type="checkbox" />
          <label for="consumer-agreement">我已阅读并同意上述注册协议、隐私政策和会员服务条款</label>
        </div>
        <p
          v-if="
            isRegister &&
            registrationReady &&
            !agreementAccepted &&
            form.confirmPassword &&
            !confirmError
          "
          class="auth-notice"
          role="status"
        >
          请阅读并同意相关协议后再注册。
        </p>
        <p v-if="notice" class="auth-notice" role="status">{{ notice }}</p>
        <button class="auth-submit" type="submit" :disabled="!canSubmit">
          {{ busy ? '正在处理…' : isRegister ? '注册并前往登录' : '确认重设密码' }}
        </button>
      </form>
      <RouterLink
        class="auth-login-link"
        :to="{ name: 'login', query: { redirect: safeRedirect(route.query.redirect) } }"
        >{{ isRegister ? '已有账号？立即登录' : '返回登录' }}</RouterLink
      >
    </section>
  </div>
</template>

<style scoped>
.xd-terms details {
  min-width: 0;
  overflow-wrap: anywhere;
}
.xd-terms details p {
  white-space: pre-wrap;
}
@media (max-width: 840px) {
  .access-register .xd-terms details {
    width: 100%;
    font-size: 14px;
    line-height: 1.65;
  }
  .access-register .xd-terms summary,
  .access-register .agreement-check label,
  .access-register .auth-login-link {
    display: flex;
    align-items: center;
    min-height: 44px;
  }
  .access-register .xd-terms summary {
    justify-content: space-between;
    cursor: pointer;
    color: #914020;
    border-bottom: 1px solid #eee;
  }
  .access-register .xd-terms summary::after {
    content: '展开';
    font-size: 13px;
  }
  .access-register .xd-terms details[open] summary::after {
    content: '收起';
  }
  .consumer-auth-page .access-register .agreement-check {
    align-items: center;
    gap: 8px;
  }
  .consumer-auth-page .access-body .access-register .agreement-check input {
    width: 20px;
    height: 20px;
    margin: 0;
  }
  .access-register .agreement-check label {
    font-size: 14px;
    line-height: 1.55;
  }
}
</style>
