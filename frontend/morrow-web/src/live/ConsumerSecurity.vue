<script setup lang="ts">
import { reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { consumerCenter, type Preferences } from '../api/consumer-center'
import { errorMessage, operationState } from '../api/client'
import { useSession } from '../stores/session'
import SmsVerification from './SmsVerification.vue'
import PhoneChangeForm from './PhoneChangeForm.vue'
import { useConsumerProjection } from './useConsumerProjection'

const security = useConsumerProjection(consumerCenter.security)
const paymentForm = reactive({ smsRequestId: '', smsCode: '', newPassword: '', confirm: '' })
const paymentBusy = ref(false),
  paymentNotice = ref('')
const session = useSession()
const router = useRouter()
const form = reactive({ oldPassword: '', newPassword: '', confirm: '' })
const passwordBusy = ref(false)
const passwordError = ref('')
const { value, loading, error, load } = useConsumerProjection(consumerCenter.preferences)
const prefs = ref<Preferences>()
const preferenceBusy = ref(false)
const preferenceNotice = ref('')
watch(value, (result) => {
  prefs.value = result && { ...result }
})

async function savePaymentPassword() {
  if (paymentBusy.value || !security.value.value) return
  paymentNotice.value = ''
  if (paymentForm.newPassword !== paymentForm.confirm) {
    paymentNotice.value = '两次输入的支付密码不同。'
    return
  }
  const owner = session.sessionId
  paymentBusy.value = true
  try {
    await consumerCenter.setPaymentPassword({
      smsRequestId: paymentForm.smsRequestId,
      smsCode: paymentForm.smsCode,
      newPassword: paymentForm.newPassword,
      version: security.value.value.paymentPasswordVersion,
    })
    if (session.sessionId !== owner) return
    Object.assign(paymentForm, { smsRequestId: '', smsCode: '', newPassword: '', confirm: '' })
    paymentNotice.value = '支付密码已保存。'
    await security.load()
  } catch (reason) {
    if (session.sessionId === owner) {
      paymentNotice.value = errorMessage(reason)
      await security.load()
    }
  } finally {
    paymentBusy.value = false
  }
}
async function changePassword() {
  if (passwordBusy.value) return
  passwordError.value = ''
  if (form.newPassword !== form.confirm) {
    passwordError.value = '两次输入的新密码不同。'
    return
  }
  const owner = session.sessionId
  passwordBusy.value = true
  try {
    await consumerCenter.changePassword(form.oldPassword, form.newPassword)
    if (session.sessionId !== owner) return
    session.clear()
    await router.replace({
      name: 'login',
      query: { passwordReset: '1', redirect: '/account/security' },
    })
  } catch (reason) {
    if (session.sessionId === owner)
      passwordError.value =
        operationState(reason) === 'UNKNOWN'
          ? '修改结果暂未确认。请退出后先尝试使用新密码登录。'
          : errorMessage(reason)
  } finally {
    passwordBusy.value = false
  }
}

async function savePreferences() {
  if (!prefs.value || preferenceBusy.value) return
  const owner = session.sessionId
  preferenceBusy.value = true
  preferenceNotice.value = ''
  try {
    const current = await consumerCenter.updatePreferences({ ...prefs.value })
    if (session.sessionId !== owner) return
    prefs.value = current
    preferenceNotice.value = '通知偏好已保存。'
  } catch (reason) {
    if (session.sessionId === owner) preferenceNotice.value = errorMessage(reason)
  } finally {
    preferenceBusy.value = false
  }
}
</script>
<template>
  <div class="cx-account-section cx-account-security">
    <PhoneChangeForm v-if="security.value.value" :version="security.value.value.version" />
    <form class="trade-section member-form" @submit.prevent="changePassword">
      <h2>修改登录密码</h2>
      <p v-if="security.value.value && Number.isInteger(security.value.value.sessions)">
        当前登录会话数 {{ security.value.value.sessions }}
      </p>
      <label
        >当前密码<input
          v-model="form.oldPassword"
          autocomplete="current-password"
          type="password"
          required
          maxlength="20"
      /></label>
      <label
        >新密码<input
          v-model="form.newPassword"
          autocomplete="new-password"
          type="password"
          required
          minlength="6"
          maxlength="20"
      /></label>
      <label
        >确认新密码<input
          v-model="form.confirm"
          autocomplete="new-password"
          type="password"
          required
          minlength="6"
          maxlength="20"
      /></label>
      <p v-if="passwordError" class="field-error" role="alert">{{ passwordError }}</p>
      <button type="submit" class="button primary" :disabled="passwordBusy">修改密码</button>
    </form>
    <form class="trade-section member-form" @submit.prevent="savePaymentPassword">
      <h2>{{ security.value.value?.paymentPasswordSet ? '重置支付密码' : '设置支付密码' }}</h2>
      <p v-if="security.loading.value" role="status">正在加载安全状态…</p>
      <p v-else-if="security.error.value" role="alert">
        {{ security.error.value }}
        <button type="button" class="text-button" @click="security.load">重试</button>
      </p>
      <template v-else-if="security.value.value">
        <p>绑定账号 {{ security.value.value.maskedPhone }}</p>
        <SmsVerification
          scene="PAYMENT_PASSWORD"
          v-model:request-id="paymentForm.smsRequestId"
          v-model:code="paymentForm.smsCode"
          :disabled="paymentBusy"
        />
        <label
          >新支付密码<input
            v-model="paymentForm.newPassword"
            type="password"
            autocomplete="new-password"
            required
            minlength="6"
            maxlength="20"
            :disabled="paymentBusy"
        /></label>
        <label
          >确认支付密码<input
            v-model="paymentForm.confirm"
            type="password"
            autocomplete="new-password"
            required
            minlength="6"
            maxlength="20"
            :disabled="paymentBusy"
        /></label>
        <p>6–20位，至少包含大小写字母、数字、特殊符号中的两类。</p>
        <button class="button primary" :disabled="paymentBusy || !paymentForm.smsRequestId">
          保存支付密码
        </button>
      </template>
      <p v-if="paymentNotice" role="status">{{ paymentNotice }}</p>
    </form>
    <form class="trade-section member-form" @submit.prevent="savePreferences">
      <h2>通知偏好</h2>
      <p v-if="loading" role="status">正在加载偏好…</p>
      <p v-else-if="error" role="alert" class="field-error">
        {{ error }} <button type="button" class="text-button" @click="load">重试</button>
      </p>
      <template v-else-if="prefs">
        <label class="check-label"
          ><input v-model="prefs.siteMessages" type="checkbox" />接收站内消息</label
        >
        <label class="check-label"
          ><input v-model="prefs.smsExpiryReminder" type="checkbox" />积分到期短信测试提醒</label
        >
        <label class="check-label"
          ><input
            v-model="prefs.wechatExpiryReminder"
            type="checkbox"
          />微信积分到期提醒（需订阅授权）</label
        >
        <p v-if="preferenceNotice" role="status">{{ preferenceNotice }}</p>
        <button type="submit" class="button primary" :disabled="preferenceBusy">保存偏好</button>
      </template>
    </form>
  </div>
</template>
