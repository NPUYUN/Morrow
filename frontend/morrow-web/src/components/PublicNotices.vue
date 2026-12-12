<script setup lang="ts">
import { onMounted, onUnmounted, ref } from 'vue'
import { request, errorMessage } from '../api/client'
type Notice = { noticeId: string; title: string; content: string }
const notices = ref<Notice[]>([]),
  error = ref('')
let controller: AbortController | undefined
async function load() {
  controller?.abort()
  const current = new AbortController()
  controller = current
  error.value = ''
  try {
    const site = await request<{ notices: Notice[] }>(
      'GET',
      '/mall4cloud_platform/ua/site-config',
      { signal: current.signal },
    )
    if (!Array.isArray(site.notices)) throw new Error('公告数据不完整。')
    if (!current.signal.aborted) notices.value = site.notices
  } catch (e) {
    if (!current.signal.aborted) error.value = errorMessage(e)
  }
}
const text = (value: string) =>
  new DOMParser().parseFromString(value, 'text/html').body.textContent || ''
onMounted(load)
onUnmounted(() => controller?.abort())
</script>
<template>
  <section v-if="notices.length || error" class="trade-section" aria-label="商城公告">
    <p v-if="error" role="alert">
      {{ error }} <button class="button" @click="load">重试公告</button>
    </p>
    <details v-for="notice in notices" :key="notice.noticeId">
      <summary>{{ notice.title }}</summary>
      <p>{{ text(notice.content) }}</p>
    </details>
  </section>
</template>
