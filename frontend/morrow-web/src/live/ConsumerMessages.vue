<script setup lang="ts">
import { ref, watch } from 'vue'
import { consumerCenter, type AccountMessage } from '../api/consumer-center'
import { errorMessage } from '../api/client'
import { displayTime } from '../lib/trade'
import PageState from '../components/PageState.vue'
import ConsumerPager from './ConsumerPager.vue'
import { useConsumerPagination, useConsumerProjection } from './useConsumerProjection'
import { readSessionId } from '../lib/session-credentials'
import { useSession } from '../stores/session'

const unread = ref(false)
const busy = ref('')
const notice = ref('')
const session = useSession()
watch(
  () => session.sessionId,
  () => {
    busy.value = ''
    notice.value = ''
  },
)
const { page, changePage } = useConsumerPagination()
const { value, loading, error, load } = useConsumerProjection(
  (signal) => consumerCenter.messages(page.value, unread.value, signal),
  () => `${page.value}:${unread.value}`,
)
function target(message: AccountMessage) {
  const id = message.target?.id
  if (message.target?.type === 'SECURITY') return '/account/security'
  if (message.target?.type === 'SHOP_APPLICATION') return '/open-shop'
  if (message.target?.type === 'POINTS') return '/account/points'
  if (!id || !/^[1-9]\d{0,18}$/.test(id)) return undefined
  if (message.target.type === 'ORDER') return `/orders/${id}`
  if (message.target.type === 'AFTERSALE') return `/aftersales/${id}`
}
async function read(id: string, all = false) {
  if (busy.value) return
  const owner = readSessionId()
  busy.value = id
  notice.value = ''
  try {
    await consumerCenter.readMessages(
      all
        ? []
        : id === 'page'
          ? (value.value?.list.filter((item) => !item.readAt).map((item) => item.messageId) ?? [])
          : [id],
      all,
    )
    if (readSessionId() !== owner) return
    await load()
  } catch (reason) {
    if (readSessionId() === owner) notice.value = errorMessage(reason)
  } finally {
    if (readSessionId() === owner) busy.value = ''
  }
}
</script>
<template>
  <div class="cx-account-section cx-account-messages">
    <div class="form-actions">
      <span v-if="value">未读 {{ value.unreadCount }}</span>
      <button
        class="button"
        :disabled="loading || !!busy || !value?.list.some((item) => !item.readAt)"
        @click="read('page')"
      >
        本页已读
      </button>
      <button
        class="button"
        :disabled="loading || !!busy || !value?.unreadCount"
        @click="read('all', true)"
      >
        全部已读
      </button>
    </div>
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
