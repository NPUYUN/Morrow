<script setup lang="ts">
import { ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Goods } from '@element-plus/icons-vue'
import { siteRole, siteUrl } from '../lib/site'
import { safeRedirect } from '../router'
import CaptchaSlider from '../portal/CaptchaSlider.vue'
import { usePasswordLogin } from '../portal/usePasswordLogin'
const route = useRoute()
const router = useRouter()
const principal = ref('')
const password = ref('')
const showPassword = ref(false)
const {
  busy,
  error,
  challengeRequired,
  challengeVersion,
  verified,
  acceptProof,
  cancelChallenge,
  submit,
} = usePasswordLogin(principal, password)
const consumerUrl = siteUrl('consumer')
async function login() {
  if (await submit()) await router.replace(safeRedirect(route.query.redirect))
}
</script>
<template>
  <main id="main" class="admin-auth desk-auth">
    <div class="admin-auth-brand"><Goods aria-hidden="true" />鑫动商城</div>
    <form class="login-form" @submit.prevent="login">
      <p v-if="route.query.logout === 'local'" class="inline-notice" role="status">
        已退出本机登录，服务器会话注销未确认。
      </p>
      <h1>{{ siteRole === 'merchant' ? '商家登录' : '平台登录' }}</h1>
      <label for="admin-principal">登录账号</label>
      <input
        id="admin-principal"
        placeholder="请输入登录账号"
        v-model="principal"
        required
        maxlength="32"
        autocomplete="username"
        :disabled="busy"
      />
      <label for="admin-password">密码</label>
      <div class="desk-password">
        <input
          id="admin-password"
          placeholder="请输入密码"
          v-model="password"
          required
          minlength="4"
          maxlength="20"
          :type="showPassword ? 'text' : 'password'"
          autocomplete="current-password"
          :disabled="busy"
        />
        <button type="button" @click="showPassword = !showPassword">
          {{ showPassword ? '隐藏' : '显示' }}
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
      <a v-if="consumerUrl" :href="consumerUrl">返回商城</a>
    </form>
  </main>
</template>
