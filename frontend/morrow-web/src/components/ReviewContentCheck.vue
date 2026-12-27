<script setup lang="ts">
import { ref, watch } from 'vue'
import { serviceApi } from '../api/services'
import { useSession } from '../stores/session'

const props = defineProps<{ content: string; disabled?: boolean }>()
const session = useSession()
const blocked = ref(false)

watch(
  () => [props.content.trim(), props.disabled, session.sessionId] as const,
  ([content, disabled], _, onCleanup) => {
    blocked.value = false
    if (!content || content.length > 500 || disabled || !session.loggedIn) return

    const current = new AbortController()
    const timer = setTimeout(async () => {
      try {
        const result = await serviceApi.checkReviewContent(content, current.signal)
        if (!current.signal.aborted) blocked.value = result?.blocked === true
      } catch {
        // A failed preview does not replace the validation performed by submission.
      }
    }, 400)
    onCleanup(() => {
      clearTimeout(timer)
      current.abort()
    })
  },
  { immediate: true, flush: 'sync' },
)
</script>

<template>
  <p v-if="blocked" class="field-error" role="status">评价内容包含敏感词，请修改相关表述。</p>
</template>
