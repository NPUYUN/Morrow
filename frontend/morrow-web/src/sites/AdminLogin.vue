<script setup lang="ts">
import { ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Goods } from '@element-plus/icons-vue'
import { useSession } from '../stores/session'
import { errorMessage } from '../api/client'
import { siteRole, siteUrl } from '../lib/site'
import { safeRedirect } from '../router'
const route = useRoute(),
  router = useRouter(),
  session = useSession()
const principal = ref(''),
  password = ref(''),
  busy = ref(false),
  error = ref('')
const consumerUrl = siteUrl('consumer')
async function login() {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    await session.login(principal.value.trim(), password.value)
    await router.replace(safeRedirect(route.query.redirect))
  } catch (e) {
    error.value = errorMessage(e)
  } finally {
    busy.value = false
  }
}
</script>
<template>
  <main id="main" class="admin-auth">
    <div class="admin-auth-brand"><Goods aria-hidden="true" />鑫动商城</div>
    <form class="login-form" @submit.prevent="login">
      <p v-if="route.query.logout === 'local'" class="inline-notice" role="status">
        已退出本机登录，服务器会话注销未确认。
      </p>
      <h1>{{ siteRole === 'merchant' ? '商家登录' : '平台登录' }}</h1>
      <label for="admin-principal">登录账号</label>
      <input
        id="admin-principal"
        v-model="principal"
        required
        maxlength="32"
        autocomplete="username"
      />
      <label for="admin-password">密码</label>
      <input
        id="admin-password"
        v-model="password"
        required
        minlength="4"
        maxlength="20"
        type="password"
        autocomplete="current-password"
      />
      <p v-if="error" class="field-error" role="alert">{{ error }}</p>
      <button class="button primary" :disabled="busy">{{ busy ? '正在登录…' : '登录' }}</button>
      <a v-if="consumerUrl" :href="consumerUrl">返回商城</a>
    </form>
  </main>
</template>
