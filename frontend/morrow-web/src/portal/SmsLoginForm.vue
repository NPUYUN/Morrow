<script setup lang="ts">
import { onUnmounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { errorMessage } from '../api/client'
import { useSession } from '../stores/session'
import { safeRedirect } from '../router'
import SmsVerification from '../live/SmsVerification.vue'
const session = useSession(),
  router = useRouter(),
  route = useRoute()
const phone = ref(''),
  code = ref(''),
  requestId = ref(''),
  notice = ref(''),
  busy = ref(false)
let alive = true
const controller = new AbortController()
async function submit() {
  if (
    busy.value ||
    !/^1[3-9][0-9]{9}$/.test(phone.value) ||
    !requestId.value ||
    !/^[0-9]{6}$/.test(code.value)
  )
    return
  busy.value = true
  try {
    await session.loginSms(phone.value, requestId.value, code.value, controller.signal)
    if (alive) await router.replace(safeRedirect(route.query.redirect))
  } catch (error) {
    if (alive) notice.value = errorMessage(error)
  } finally {
    if (alive) busy.value = false
  }
}
onUnmounted(() => {
  alive = false
  controller.abort()
  code.value = ''
})
</script>
<template>
  <form class="login-form" @submit.prevent="submit">
    <h2>短信登录</h2>
    <SmsVerification
      v-model:phone="phone"
      v-model:request-id="requestId"
      v-model:code="code"
      scene="LOGIN"
      :disabled="busy"
    />
    <p v-if="notice" role="status">{{ notice }}</p>
    <button class="button primary" :disabled="busy || !requestId || !/^[0-9]{6}$/.test(code)">
      {{ busy ? '正在登录…' : '登录' }}
    </button>
  </form>
</template>
