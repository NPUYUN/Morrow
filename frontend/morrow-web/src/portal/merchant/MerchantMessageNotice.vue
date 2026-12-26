<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { adminPath } from '../../lib/site'
import { merchantMessageApi } from '../../api/merchant-messages'
import { useMerchantContext } from './useMerchantContext'

const context = useMerchantContext()
const unread = ref<number | null>(null)
let controller: AbortController | undefined
let timer: ReturnType<typeof setInterval> | undefined
const readable = computed(() => context.can('order:read') || context.can('aftersale:read'))

async function refresh() {
  const snapshot = context.capture()
  controller?.abort()
  controller = new AbortController()
  if (!snapshot.token || !context.permissionSession.value || !readable.value) {
    unread.value = null
    return
  }
  try {
    const result = await merchantMessageApi.unreadCount({
      sessionId: snapshot.token,
      signal: controller.signal,
    })
    if (!controller.signal.aborted && context.isCurrent(snapshot)) unread.value = result.total
  } catch {
    if (!controller.signal.aborted && context.isCurrent(snapshot)) unread.value = null
  }
}

watch(
  [() => context.sessionId.value, () => context.permissionSession.value],
  () => void refresh(),
  { immediate: true },
)
function onFocus() {
  if (document.visibilityState === 'visible') void refresh()
}
onMounted(() => {
  timer = setInterval(() => void refresh(), 30000)
  window.addEventListener('focus', onFocus)
})
onBeforeUnmount(() => {
  controller?.abort()
  clearInterval(timer)
  window.removeEventListener('focus', onFocus)
})
</script>

<template>
  <RouterLink
    v-if="readable"
    class="merchant-message-notice"
    :to="adminPath('merchant', 'messages')"
    :aria-label="`消息通知，${unread === null ? '未读数量暂不可用' : `${unread}条未读`}`"
  >
    消息通知<span v-if="unread !== null && unread > 0" class="merchant-message-badge">
      {{ unread > 99 ? '99+' : unread }}
    </span>
  </RouterLink>
</template>

<style scoped>
.merchant-message-notice {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  text-decoration: none;
  white-space: nowrap;
}
.merchant-message-badge {
  min-width: 20px;
  padding: 1px 6px;
  border-radius: 999px;
  background: var(--danger, #c43d3d);
  color: white;
  font-size: 0.75rem;
  font-weight: 700;
  text-align: center;
}
</style>
