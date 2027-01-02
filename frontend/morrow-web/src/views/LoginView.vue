<script setup lang="ts">
import { Eye, EyeSlash } from '../consumer/icons'
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { safeRedirect } from '../router'
import CaptchaSlider from '../portal/CaptchaSlider.vue'
import { usePasswordLogin } from '../portal/usePasswordLogin'
import SmsLoginForm from '../portal/SmsLoginForm.vue'
const visible = ref(false)
const smsMode = ref(false)
const route = useRoute()
const router = useRouter()
const account = ref('')
const password = ref('')
const {
  busy,
  error,
  challengeRequired,
  challengeVersion,
  verified,
  acceptProof,
  cancelChallenge,
  submit,
} = usePasswordLogin(account, password)
const successNotice = computed(() =>
  route.query.registered === '1'
    ? '注册完成，请使用手机号和新密码登录。'
    : route.query.passwordReset === '1'
      ? '密码已重设，请使用新密码登录。'
      : route.query.phoneChanged === '1'
        ? '手机号已更换，请使用新手机号登录。'
        : '',
)
async function login() {
  const loggedIn = await submit(() => {
    if (!/^1[3-9]\d{9}$/.test(account.value)) return '请输入 11 位手机号。'
    if (password.value.length < 6 || password.value.length > 20) return '请输入 6–20 位密码。'
    return ''
  })
  if (loggedIn) await router.replace(safeRedirect(route.query.redirect))
}
</script>
<template>
  <div class="access-login">
    <h1 class="access-label">欢迎登录鑫动商城</h1>
    <div>
      <nav class="login-auth-links xd-method">
        <button class="button" :aria-pressed="!smsMode" :disabled="busy" @click="smsMode = false">
          密码登录</button
        ><button class="button" :aria-pressed="smsMode" :disabled="busy" @click="smsMode = true">
          短信登录
        </button>
      </nav>
      <SmsLoginForm v-if="smsMode" />
      <form v-else class="login-form" @submit.prevent="login">
        <p v-if="successNotice" class="login-success" role="status">{{ successNotice }}</p>
        <label for="account">手机号</label
        ><input
          id="account"
          placeholder="请输入手机号"
          v-model="account"
          name="username"
          type="tel"
          inputmode="numeric"
          enterkeyhint="next"
          autocomplete="username"
          maxlength="11"
          :disabled="busy"
          required
        /><label for="password">密码</label>
        <div class="access-password">
          <input
            id="password"
            placeholder="请输入登录密码"
            v-model="password"
            name="password"
            :type="visible ? 'text' : 'password'"
            autocomplete="current-password"
            autocapitalize="none"
            :spellcheck="false"
            enterkeyhint="go"
            minlength="6"
            maxlength="20"
            :disabled="busy"
            required
          />
          <button class="xd-show" type="button" @click="visible = !visible">
            <component :is="visible ? EyeSlash : Eye" /><span class="sr-only">{{
              visible ? '隐藏密码' : '显示密码'
            }}</span>
          </button>
        </div>
        <p v-if="error" class="field-error" role="alert">{{ error }}</p>
        <CaptchaSlider
          v-if="challengeRequired && !verified && !busy"
          :key="challengeVersion"
          cancellable
          @verified="acceptProof"
          @cancel="cancelChallenge"
        />
        <p v-if="verified" class="inline-notice" role="status">图形验证通过。</p>
        <button
          class="button primary"
          :disabled="busy || (challengeRequired && !verified)"
          type="submit"
        >
          {{ busy ? '正在登录…' : '登录' }}
        </button>
      </form>
      <nav class="xd-assist" aria-label="账号帮助">
        <RouterLink
          :to="{ name: 'register', query: { redirect: safeRedirect(route.query.redirect) } }"
          >免费注册</RouterLink
        >
        <RouterLink
          :to="{ name: 'forgot-password', query: { redirect: safeRedirect(route.query.redirect) } }"
          >忘记密码？</RouterLink
        >
      </nav>
    </div>
  </div>
</template>

<style scoped>
.login-auth-links {
  display: flex;
  justify-content: space-between;
  gap: 16px;
  font-size: 14px;
}
.login-auth-links a {
  color: #8d3e28;
}
.login-success {
  padding: 10px 12px;
  border: 1px solid #b8d9c6;
  border-radius: 8px;
  color: #225b3c;
  background: #eff9f2;
}
@media (max-width: 840px) {
  .consumer-auth-page .access-body .access-login .login-form :deep(input:not([type='checkbox'])) {
    font-size: 16px;
  }
  .access-login .xd-assist a,
  .access-login .xd-method button {
    display: inline-flex;
    align-items: center;
    min-height: 44px;
  }
}
</style>
