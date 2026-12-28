<script setup lang="ts">
import { onMounted, onUnmounted, ref } from 'vue'
import { request, errorMessage } from '../api/client'
type Notice = { noticeId: string; title: string; content: string }
const notices = ref<Notice[]>([]),
  error = ref(''),
  loading = ref(true)
let controller: AbortController | undefined
async function load() {
  controller?.abort()
  const current = new AbortController()
  controller = current
  error.value = ''
  loading.value = true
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
  } finally {
    if (!current.signal.aborted) loading.value = false
  }
}
const text = (value: string) =>
  new DOMParser().parseFromString(value, 'text/html').body.textContent || ''
onMounted(load)
onUnmounted(() => controller?.abort())
</script>
<template>
  <section v-if="loading || notices.length || error" class="trade-section" aria-label="商城公告">
    <div
      v-if="loading"
      class="home-notice-loading home-shimmer"
      role="status"
      aria-label="正在加载商城公告"
    />
    <p v-if="error" role="alert">
      {{ error }} <button class="button" @click="load">重试公告</button>
    </p>
    <details v-for="notice in notices" :key="notice.noticeId">
      <summary>{{ notice.title }}</summary>
      <p>{{ text(notice.content) }}</p>
    </details>
  </section>
</template>
