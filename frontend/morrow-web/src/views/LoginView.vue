<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useSession } from '../stores/session'
import { errorMessage } from '../api/client'
import { safeRedirect } from '../router'
const session = useSession(),
  route = useRoute(),
  router = useRouter()
const account = ref(''),
  password = ref(''),
  error = ref(''),
  busy = ref(false)
const successNotice = computed(() =>
  route.query.registered === '1'
    ? '注册完成，请使用手机号和新密码登录。'
    : route.query.passwordReset === '1'
      ? '密码已重设，请使用新密码登录。'
      : '',
)
async function login() {
  if (busy.value) return
  error.value = ''
  if (!/^1\d{10}$/.test(account.value)) {
    error.value = '请输入 11 位手机号。'
    return
  }
  if (password.value.length < 6 || password.value.length > 20) {
    error.value = '请输入 6–20 位密码。'
    return
  }
  busy.value = true
  try {
    await session.login(account.value, password.value)
    password.value = ''
    await router.replace(safeRedirect(route.query.redirect))
  } catch (reason) {
    error.value = errorMessage(reason)
  } finally {
    busy.value = false
  }
}
</script>
<template>
  <div class="login-layout">
    <div class="login-brand"><h1>鑫动商城</h1></div>
    <form class="login-form" @submit.prevent="login">
      <h2>登录</h2>
      <p v-if="successNotice" class="login-success" role="status">{{ successNotice }}</p>
      <label for="account">手机号</label
      ><input
        id="account"
        v-model="account"
        name="username"
        type="tel"
        inputmode="tel"
        autocomplete="username"
        maxlength="11"
        required
      /><label for="password">密码</label
      ><input
        id="password"
        v-model="password"
        name="password"
        type="password"
        autocomplete="current-password"
        minlength="6"
        maxlength="20"
        required
      />
      <p v-if="error" class="field-error" role="alert">{{ error }}</p>
      <button class="button primary" :disabled="busy" type="submit">
        {{ busy ? '正在登录…' : '登录' }}
      </button>
      <nav class="login-auth-links" aria-label="账号帮助">
        <RouterLink to="/register">注册账号</RouterLink>
        <RouterLink to="/forgot-password">忘记密码？</RouterLink>
      </nav>
      <RouterLink to="/">返回商城</RouterLink>
    </form>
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
</style>
