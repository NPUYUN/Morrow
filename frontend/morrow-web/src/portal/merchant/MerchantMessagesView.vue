<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import PageState from '../../components/PageState.vue'
import { errorMessage } from '../../api/client'
import {
  merchantMessageApi,
  merchantMessageTargetPath,
  type MerchantMessage,
  type MerchantMessageScope,
} from '../../api/merchant-messages'
import { adminPath } from '../../lib/site'
import { formatChinaTime } from './format'
import { useMerchantContext } from './useMerchantContext'

const context = useMerchantContext()
const router = useRouter()
const page = ref<Awaited<ReturnType<typeof merchantMessageApi.page>> | null>(null)
const unread = ref<Awaited<ReturnType<typeof merchantMessageApi.unreadCount>> | null>(null)
const scope = ref<'ALL' | MerchantMessageScope>('ALL')
const pageNum = ref(1)
const pageSize = 20
const loading = ref(true)
const saving = ref(false)
const error = ref('')
const actionError = ref('')
const notice = ref('')
const requestVersion = ref(0)
let controller: AbortController | undefined
let mounted = true

const canOrders = computed(() => context.can('order:read'))
const canAftersales = computed(() => context.can('aftersale:read'))
const pages = computed(() => Math.max(page.value?.pages ?? 0, 1))
function current(snapshot: ReturnType<typeof context.capture>, version: number) {
  return mounted && context.isCurrent(snapshot) && requestVersion.value === version
}

async function load() {
  const snapshot = context.capture()
  const version = ++requestVersion.value
  controller?.abort()
  controller = new AbortController()
  saving.value = false
  page.value = null
  unread.value = null
  error.value = ''
  actionError.value = ''
  notice.value = ''
  if (!snapshot.token) {
    loading.value = false
    return
  }
  if (context.permissionError.value) {
    error.value = `权限会话不可用：${context.permissionError.value}`
    loading.value = false
    return
  }
  if (!context.permissionSession.value) {
    loading.value = false
    return
  }
  if (!canOrders.value && !canAftersales.value) {
    error.value = '当前岗位没有订单或售后消息读取权限。'
    loading.value = false
    return
  }
  loading.value = true
  try {
    const [result, count] = await Promise.all([
      merchantMessageApi.page(
        {
          pageNum: pageNum.value,
          pageSize,
          ...(scope.value === 'ALL' ? {} : { scope: scope.value }),
        },
        { sessionId: snapshot.token, signal: controller.signal },
      ),
      merchantMessageApi.unreadCount({ sessionId: snapshot.token, signal: controller.signal }),
    ])
    if (!current(snapshot, version)) return
    page.value = result
    unread.value = count
  } catch (reason) {
    if (current(snapshot, version) && !controller.signal.aborted) error.value = errorMessage(reason)
  } finally {
    if (current(snapshot, version)) loading.value = false
  }
}

function chooseScope(value: 'ALL' | MerchantMessageScope) {
  if (value === 'ORDER' && !canOrders.value) return
  if (value === 'AFTERSALE' && !canAftersales.value) return
  scope.value = value
  pageNum.value = 1
}

async function openMessage(message: MerchantMessage) {
  if (saving.value) return
  const snapshot = context.capture()
  const version = requestVersion.value
  actionError.value = ''
  if (!message.read) {
    saving.value = true
    try {
      await merchantMessageApi.read(message.scope, [message.messageId], {
        sessionId: snapshot.token,
      })
      if (!current(snapshot, version)) return
      message.read = true
      if (unread.value) {
        const key = message.scope === 'ORDER' ? 'orders' : 'aftersales'
        const before = unread.value[key]
        unread.value[key] = before === null ? null : Math.max(0, before - 1)
        unread.value.total = Math.max(0, unread.value.total - 1)
      }
    } catch (reason) {
      if (!current(snapshot, version)) return
      actionError.value = errorMessage(reason)
      return
    } finally {
      if (current(snapshot, version)) saving.value = false
    }
  }
  if (!current(snapshot, version)) return
  await router.push(adminPath('merchant', merchantMessageTargetPath(message).slice(1)))
}

async function markAllRead() {
  if (saving.value) return
  const snapshot = context.capture()
  const version = requestVersion.value
  saving.value = true
  actionError.value = ''
  let reload = false
  try {
    if (canOrders.value) {
      await merchantMessageApi.readAll('ORDER', { sessionId: snapshot.token })
      if (!current(snapshot, version)) return
    }
    if (canAftersales.value) {
      await merchantMessageApi.readAll('AFTERSALE', { sessionId: snapshot.token })
      if (!current(snapshot, version)) return
    }
    notice.value = '可读取的消息已标记为已读。'
    reload = true
  } catch (reason) {
    if (current(snapshot, version)) actionError.value = errorMessage(reason)
  } finally {
    if (current(snapshot, version)) saving.value = false
  }
  if (reload && current(snapshot, version)) await load()
}

watch(
  [() => context.sessionId.value, () => context.permissionSession.value, scope, pageNum],
  () => void load(),
  { immediate: true },
)
onBeforeUnmount(() => {
  mounted = false
  requestVersion.value++
  controller?.abort()
})
</script>

<template>
  <section class="merchant-messages">
    <header class="admin-page-heading">
      <div>
        <h1>消息通知</h1>
        <p class="muted">只显示当前店铺且当前岗位有权读取的订单和售后消息。</p>
      </div>
      <button class="button" :disabled="saving || !unread?.total" @click="markAllRead">
        {{ saving ? '正在更新…' : '全部标为已读' }}
      </button>
    </header>
    <p v-if="unread" class="merchant-message-count" role="status">
      未读 {{ unread.total }} 条<span v-if="canOrders"> · 订单 {{ unread.orders ?? '—' }}</span
      ><span v-if="canAftersales"> · 售后 {{ unread.aftersales ?? '—' }}</span>
    </p>
    <nav class="merchant-message-filters" aria-label="消息范围">
      <button :aria-pressed="scope === 'ALL'" @click="chooseScope('ALL')">全部</button>
      <button v-if="canOrders" :aria-pressed="scope === 'ORDER'" @click="chooseScope('ORDER')">
        订单
      </button>
      <button
        v-if="canAftersales"
        :aria-pressed="scope === 'AFTERSALE'"
        @click="chooseScope('AFTERSALE')"
      >
        售后
      </button>
    </nav>
    <p v-if="notice" role="status">{{ notice }}</p>
    <p v-if="actionError" class="field-error" role="alert">{{ actionError }}</p>
    <div v-if="loading" role="status" class="admin-surface">正在加载消息…</div>
    <PageState v-else-if="error" title="消息暂时无法加载" :message="error" error @retry="load" />
    <section v-else class="merchant-message-list" aria-label="消息列表">
      <article
        v-for="message in page?.list || []"
        :key="message.messageId"
        class="admin-surface merchant-message-card"
        :class="{ unread: !message.read }"
      >
        <div class="merchant-message-copy">
          <h2>
            <span v-if="!message.read" class="merchant-message-dot" aria-label="未读" />{{
              message.title
            }}
          </h2>
          <p>{{ message.content }}</p>
          <time :datetime="message.createdAt">{{ formatChinaTime(message.createdAt) }}</time>
        </div>
        <button class="text-button" :disabled="saving" @click="openMessage(message)">
          查看{{ message.targetType === 'ORDER' ? '订单' : '售后' }}
        </button>
      </article>
      <p v-if="!page?.list.length" class="table-empty">暂无消息</p>
      <div v-if="page && page.total > pageSize" class="list-tools">
        <span>第 {{ page.pageNum }} / {{ pages }} 页 · 共 {{ page.total }} 条</span>
        <div>
          <button class="button" :disabled="pageNum <= 1" @click="pageNum--">上一页</button>
          <button class="button" :disabled="pageNum >= pages" @click="pageNum++">下一页</button>
        </div>
      </div>
    </section>
  </section>
</template>

<style scoped>
.merchant-message-count {
  margin: 14px 0;
  color: var(--muted);
}
.merchant-message-filters {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-block: 14px;
}
.merchant-message-filters button {
  min-height: 40px;
  padding: 8px 14px;
  border: 1px solid var(--line);
  border-radius: 999px;
  background: var(--surface);
  color: var(--text);
}
.merchant-message-filters button[aria-pressed='true'] {
  border-color: var(--brand);
  color: var(--brand);
}
.merchant-message-list {
  display: grid;
  gap: 10px;
}
.merchant-message-card {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 20px;
  padding: 16px;
}
.merchant-message-card.unread {
  border-inline-start: 4px solid var(--brand);
}
.merchant-message-copy h2 {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 0 0 8px;
  font-size: 1rem;
}
.merchant-message-copy p {
  margin: 0 0 8px;
  overflow-wrap: anywhere;
}
.merchant-message-copy time {
  color: var(--muted);
  font-size: 0.875rem;
}
.merchant-message-dot {
  width: 8px;
  height: 8px;
  flex: 0 0 8px;
  border-radius: 50%;
  background: var(--brand);
}
@media (max-width: 560px) {
  .merchant-message-card {
    align-items: flex-start;
    flex-direction: column;
    gap: 10px;
  }
}
</style>
