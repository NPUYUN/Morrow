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
const timer = setInterval(() => {
  if (cooldown.value > 0) cooldown.value--
}, 1000)
const local = allowsLocalSmsTestLink(window.location.hostname)
watch([phone, () => session.sessionId], () => {
  generation++
  requestId.value = ''
  code.value = ''
  captcha.value = false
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
  try {
    const result = await authApi.sendSms(phone.value, props.scene, proof)
    if (current !== generation) return
    requestId.value = result.requestId
    mode.value = result.deliveryMode
    cooldown.value = result.cooldownSeconds
    notice.value =
      mode.value === 'TEST_SINK_NO_DELIVERY'
        ? '验证码已写入本机 TEST 收件箱。'
        : '验证码申请已受理。'
  } catch (reason) {
    if (current === generation) notice.value = errorMessage(reason)
  } finally {
    busy.value = false
  }
}
</script>
<template>
  <label
    >{{ phoneLabel || (scene === 'LOGIN' ? '手机号' : '本人绑定手机号')
    }}<input
      v-model="phone"
      type="tel"
      autocomplete="tel"
      maxlength="11"
      pattern="1[3-9][0-9]{9}"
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
  <CaptchaSlider v-if="captcha" cancellable @verified="verified" @cancel="captcha = false" />
  <a
    v-if="local && requestId && mode === 'TEST_SINK_NO_DELIVERY'"
    :href="`http://127.0.0.1:9101/ua/local-test/sms/${encodeURIComponent(phone)}/${encodeURIComponent(requestId)}`"
    target="_blank"
    rel="noreferrer"
    >读取本机测试验证码</a
  >
  <label
    >短信验证码<input
      v-model="code"
      inputmode="numeric"
      autocomplete="one-time-code"
      pattern="[0-9]{6}"
      maxlength="6"
      required
      :disabled="disabled || busy"
  /></label>
  <p v-if="notice" role="status">{{ notice }}</p>
</template>
