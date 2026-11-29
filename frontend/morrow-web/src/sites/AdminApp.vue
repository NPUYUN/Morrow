<script setup lang="ts">
import { ref, onUnmounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import AdminLayout from '../portal/AdminLayout.vue'
import PrototypeToolbar from '@prototype/toolbar'
import { prototypeMode } from '../lib/mode'
import { useSession } from '../stores/session'
const route = useRoute(),
  router = useRouter(),
  session = useSession()
const notice = ref('')
function expired() {
  session.clear()
  notice.value = '登录已过期，请重新登录。'
  if (route.name !== 'admin-login')
    router.replace({ name: 'admin-login', query: { redirect: route.fullPath } })
}
window.addEventListener('morrow:session-expired', expired)
onUnmounted(() => window.removeEventListener('morrow:session-expired', expired))
</script>
<template>
  <PrototypeToolbar v-if="prototypeMode" />
  <template v-if="route.name === 'admin-login'">
    <p v-if="notice" class="global-notice container" role="alert">{{ notice }}</p>
    <RouterView />
  </template>
  <AdminLayout v-else>
    <a class="skip-link" href="#main">跳到主要内容</a>
    <RouterView :key="route.path" />
  </AdminLayout>
</template>
