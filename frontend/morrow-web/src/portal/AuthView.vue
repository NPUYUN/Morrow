<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { siteRole, adminRole } from '../lib/site'
import { portalApi } from './api'
import { errorMessage } from '../api/client'
const route = useRoute(),
  router = useRouter(),
  busy = ref(false),
  notice = ref(''),
  sent = ref(false)
const admin = computed(() => route.name === 'admin-login'),
  register = computed(() => route.name === 'register'),
  role = computed(() => (siteRole === 'consumer' || !admin.value ? 'consumer' : adminRole(route)))
const title = computed(() =>
  admin.value
    ? role.value === 'merchant'
      ? '商家登录'
      : '平台登录'
    : register.value
      ? '注册账号'
      : '找回密码',
)
const form = ref({ account: '', phone: '', code: '', password: '', confirm: '', agreement: false })
async function send() {
  try {
    await portalApi.updateMember('sms', { phone: form.value.phone })
    sent.value = true
    notice.value = '验证码已发送'
  } catch (e) {
    notice.value = errorMessage(e)
  }
}
async function submit() {
  if (!admin.value && form.value.password !== form.value.confirm) {
    notice.value = '两次输入的密码不一致。'
    return
  }
  if (busy.value) return
  busy.value = true
  try {
    await portalApi.updateMember(
      admin.value ? 'login' : register.value ? 'register' : 'reset-password',
      { ...form.value, ...(admin.value ? { role: role.value } : {}) },
    )
    if (admin.value) router.push(`/${role.value}`)
    else {
      notice.value = register.value ? '注册已完成，可前往登录' : '密码修改申请已提交'
      setTimeout(() => router.push('/login'), 600)
    }
  } catch (e) {
    notice.value = errorMessage(e)
  } finally {
    busy.value = false
  }
}
</script>
<template>
  <div class="auth-prototype-layout">
    <div class="auth-brand-panel">
      <h1>鑫动商城</h1>
      <RouterLink to="/">返回商城</RouterLink>
    </div>
    <form class="login-form" @submit.prevent="submit">
      <h2>{{ title }}</h2>
      <template v-if="admin"
        ><label for="admin-account">登录账号</label
        ><input
          id="admin-account"
          v-model="form.account"
          autocomplete="username"
          required /></template
      ><template v-else
        ><label for="auth-phone">手机号</label
        ><input
          id="auth-phone"
          v-model="form.phone"
          type="tel"
          pattern="1[0-9]{10}"
          maxlength="11"
          required
        /><label for="auth-code">短信验证码</label>
        <div class="code-input">
          <input
            id="auth-code"
            v-model="form.code"
            inputmode="numeric"
            pattern="[0-9]{6}"
            maxlength="6"
            required
          /><button
            type="button"
            class="button"
            :disabled="sent || !/^1\d{10}$/.test(form.phone)"
            @click="send"
          >
            {{ sent ? '已发送' : '获取验证码' }}
          </button>
        </div></template
      ><label for="auth-password">{{ register ? '设置密码' : '密码' }}</label
      ><input
        id="auth-password"
        v-model="form.password"
        type="password"
        minlength="6"
        maxlength="20"
        autocomplete="new-password"
        required
      /><template v-if="!admin"
        ><label for="auth-confirm">确认密码</label
        ><input id="auth-confirm" v-model="form.confirm" type="password" required /></template
      ><label v-if="register" class="check-label"
        ><input
          v-model="form.agreement"
          type="checkbox"
          required
        />已阅读并同意用户协议与隐私政策</label
      >
      <p v-if="notice" class="field-error" role="status">{{ notice }}</p>
      <button class="button primary" :disabled="busy">
        {{
          busy ? '正在提交…' : admin ? '登录' : register ? '注册' : '重设密码'
        }}</button><RouterLink v-if="!admin" to="/login">已有账号，前往登录</RouterLink>
    </form>
  </div>
</template>
