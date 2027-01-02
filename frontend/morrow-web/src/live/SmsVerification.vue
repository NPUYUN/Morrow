<script setup lang="ts">
import { onUnmounted, ref, watch } from 'vue'
import CaptchaSlider from '../portal/CaptchaSlider.vue'
import { authApi, allowsLocalSmsTestLink } from '../api/auth'
import { errorMessage } from '../api/client'
import { useSession } from '../stores/session'
const props = defineProps<{
  scene: 'PAYMENT_PASSWORD' | 'ACTIVATE_MERCHANT' | 'LOGIN' | 'CHANGE_PHONE' | 'BIND_WECHAT'
  disabled?: boolean
  phoneLabel?: string
}>()
const requestId = defineModel<string>('requestId', { required: true })
const code = defineModel<string>('code', { required: true })
const phone = defineModel<string>('phone', { default: '' })
const captcha = ref(false),
  busy = ref(false),
  notice = ref(''),
  mode = ref(''),
  cooldown = ref(0)
const session = useSession()
let generation = 0
let retryAt = 0
const timer = setInterval(() => {
  if (cooldown.value > 0) cooldown.value = Math.max(0, Math.ceil((retryAt - Date.now()) / 1000))
}, 1000)
const local = allowsLocalSmsTestLink(window.location.hostname)
watch([phone, () => session.sessionId], () => {
  generation++
  requestId.value = ''
  code.value = ''
  captcha.value = false
  cooldown.value = 0
  mode.value = ''
  notice.value = ''
})
onUnmounted(() => {
  generation++
  clearInterval(timer)
})
async function verified(proof: string) {
  if (busy.value || props.disabled) return
  const current = generation
  busy.value = true
  captcha.value = false
  notice.value = ''
  if (props.scene === 'LOGIN') {
    requestId.value = ''
    code.value = ''
    mode.value = ''
  }
  try {
    const result = await authApi.sendSms(phone.value, props.scene, proof)
    if (current !== generation) return
    requestId.value = result.requestId
    mode.value = result.deliveryMode
    retryAt = Date.now() + result.cooldownSeconds * 1000
    cooldown.value = result.cooldownSeconds
    notice.value =
      mode.value === 'TEST_SINK_NO_DELIVERY'
        ? local
          ? '验证码已写入本机 TEST 收件箱。'
          : '测试模式不会发送手机短信，请联系演示负责人读取测试验证码。'
        : mode.value === 'UNKNOWN'
          ? '短信发送渠道未确认，请确认收到验证码后再继续。'
          : '验证码申请已受理。'
  } catch (reason) {
    if (current === generation) notice.value = errorMessage(reason)
  } finally {
    busy.value = false
  }
}
</script>
<template>
  <details class="access-tip" v-if="local && scene === 'LOGIN'">
    <summary>如何获取测试验证码？</summary>
    本机演示请使用已注册的 199000000XX 号码，验证码在本机收件箱查看。
  </details>
  <label
    >{{ phoneLabel || (scene === 'LOGIN' ? '手机号' : '本人绑定手机号')
    }}<input
      v-model="phone"
      placeholder="请输入手机号"
      type="tel"
      inputmode="numeric"
      enterkeyhint="next"
      autocomplete="tel"
      maxlength="11"
      pattern="1[3-9][0-9]{9}"
      required
      :disabled="disabled || busy"
  /></label>
  <CaptchaSlider v-if="captcha" cancellable @verified="verified" @cancel="captcha = false" />
  <a
    v-if="local && requestId && mode === 'TEST_SINK_NO_DELIVERY'"
    :href="`http://127.0.0.1:9101/ua/local-test/sms/${encodeURIComponent(phone)}/${encodeURIComponent(requestId)}`"
    target="_blank"
    rel="noreferrer"
    >读取本机测试验证码</a
  >
  <div class="access-sms">
    <label
      >短信验证码<input
        v-model="code"
        placeholder="请输入 6 位验证码"
        inputmode="numeric"
        :enterkeyhint="scene === 'LOGIN' ? 'go' : 'next'"
        autocomplete="one-time-code"
        pattern="[0-9]{6}"
        maxlength="6"
        required
        :disabled="disabled || busy"
    /></label>
    <button
      class="button"
      type="button"
      :disabled="disabled || busy || cooldown > 0 || !/^1[3-9][0-9]{9}$/.test(phone)"
      @click="captcha = true"
    >
      {{ cooldown ? `${cooldown}s后重试` : '获取验证码' }}
    </button>
  </div>
  <p v-if="notice" role="status">{{ notice }}</p>
</template>
