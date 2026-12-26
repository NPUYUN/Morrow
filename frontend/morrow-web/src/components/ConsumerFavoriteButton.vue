<script setup lang="ts">
import { ref, watch, onBeforeUnmount } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { consumerCenter } from '../api/consumer-center'
import { errorMessage, operationState } from '../api/client'
import { useSession } from '../stores/session'
import ShopIcon from './ShopIcon.vue'
const props = defineProps<{ spuId: string }>()
const route = useRoute(),
  router = useRouter(),
  session = useSession()
const selected = ref<boolean>(),
  busy = ref(false),
  notice = ref('')
let generation = 0
watch(
  () => [props.spuId, session.sessionId],
  () => {
    generation++
    selected.value = undefined
    busy.value = false
    notice.value = ''
  },
)
onBeforeUnmount(() => generation++)
async function toggle() {
  if (busy.value) return
  if (!session.loggedIn) {
    await router.push({ name: 'login', query: { redirect: route.fullPath } })
    return
  }
  const era = generation,
    owner = session.sessionId,
    id = props.spuId
  const current = () => era === generation && owner === session.sessionId
  busy.value = true
  notice.value = ''
  let sent = false
  try {
    const state = await consumerCenter.favorite(id)
    if (!current()) return
    selected.value = state.selected
    sent = true
    const result = await consumerCenter.setFavorite(id, !state.selected)
    if (current()) {
      selected.value = result.selected
      notice.value = result.selected ? '已收藏' : '已取消收藏'
    }
  } catch (error) {
    if (!current()) return
    notice.value = errorMessage(error)
    if (sent && operationState(error) !== 'REJECTED') {
      try {
        const state = await consumerCenter.favorite(id)
        if (current()) {
          selected.value = state.selected
          notice.value = state.selected ? '已确认收藏' : '当前未收藏'
        }
      } catch {
        if (current()) {
          selected.value = undefined
          notice.value = '收藏结果待确认，请在收藏页查看。'
        }
      }
    }
  } finally {
    if (current()) busy.value = false
  }
}
</script>
<template>
  <div class="consumer-card-favorite">
    <button
      type="button"
      :aria-label="selected ? '取消收藏' : '收藏商品'"
      :aria-pressed="selected"
      :disabled="busy"
      @click="toggle"
    >
      <ShopIcon name="heart" />
    </button>
    <span v-if="notice" class="consumer-card-feedback" role="status">{{ notice }}</span>
  </div>
</template>
