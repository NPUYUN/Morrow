<script setup lang="ts">
import { ref } from 'vue'
import { consumerCenter, type AccountMessage } from '../api/consumer-center'
import { errorMessage } from '../api/client'
import { displayTime } from '../lib/trade'
import PageState from '../components/PageState.vue'
import ConsumerPager from './ConsumerPager.vue'
import { useConsumerPagination, useConsumerProjection } from './useConsumerProjection'

const unread = ref(false)
const busy = ref('')
const notice = ref('')
const { page, changePage } = useConsumerPagination()
const { value, loading, error, load } = useConsumerProjection(
  (signal) => consumerCenter.messages(page.value, unread.value, signal),
  () => `${page.value}:${unread.value}`,
)
function target(message: AccountMessage) {
  const id = message.target?.id
  if (message.target?.type === 'POINTS') return '/account/points'
  if (!id || !/^[1-9]\d{0,18}$/.test(id)) return undefined
  if (message.target.type === 'ORDER') return `/orders/${id}`
  if (message.target.type === 'AFTERSALE') return `/aftersales/${id}`
}
async function read(id: string) {
  if (busy.value) return
  busy.value = id
  notice.value = ''
  try {
    await consumerCenter.readMessages([id])
    await load()
  } catch (reason) {
    notice.value = errorMessage(reason)
  } finally {
    busy.value = ''
  }
}
</script>
<template>
  <div class="cx-account-section cx-account-messages">
    <label class="check-label"
      ><input v-model="unread" type="checkbox" @change="changePage(1)" />只看未读</label
    >
    <p v-if="notice" role="status">{{ notice }}</p>
    <p v-if="loading" role="status">正在加载消息…</p>
    <PageState v-else-if="error" title="消息加载失败" :message="error" error @retry="load" />
    <PageState v-else-if="!value?.list.length" title="没有新的消息" />
    <article v-for="message in value?.list" :key="message.messageId" class="trade-section">
      <h2>{{ message.title }}</h2>
      <p class="public-content">{{ message.content }}</p>
      <p class="muted">{{ displayTime(message.createdAt) }}</p>
      <RouterLink v-if="target(message)" class="button" :to="target(message)!">查看详情</RouterLink>
      <button
        v-if="!message.readAt"
        type="button"
        class="button"
        :disabled="Boolean(busy)"
        @click="read(message.messageId)"
      >
        标为已读
      </button>
    </article>
    <ConsumerPager v-if="value" :page="page" :pages="value.pages" @change="changePage" />
  </div>
</template>
