<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { ApiError, errorMessage } from '../../api/client'
import { formatChinaTime } from './format'
import {
  isAmbiguousMerchantNoteError,
  merchantOrderDetailApi,
  readMerchantLogisticsEvents,
  type MerchantOrderInternalNote,
  type MerchantOrderInternalNoteInput,
} from './merchant-order-detail-api'
import type { useMerchantContext } from './useMerchantContext'
import type { MerchantOrderDetail } from './api'

const props = defineProps<{
  context: ReturnType<typeof useMerchantContext>
  orderId: string
  buyerMessage: string | null
  logistics: MerchantOrderDetail['logistics']
}>()

interface PendingNoteIntent {
  orderId: string
  sessionId: string
  epoch: number
  input: MerchantOrderInternalNoteInput
}

const context = props.context
const note = ref<MerchantOrderInternalNote | null>(null)
const draft = ref('')
const noteLoading = ref(false)
const saving = ref(false)
const noteError = ref('')
const noteNotice = ref('')
const pending = ref<PendingNoteIntent | null>(null)
const canRead = computed(() => context.can('order:read'))
const canWrite = computed(() => canRead.value && context.can('order:note:write'))
const events = computed(() =>
  [...readMerchantLogisticsEvents(props.logistics?.events)].sort(
    (left, right) => Date.parse(right.time) - Date.parse(left.time),
  ),
)
const draftLength = computed(() => [...draft.value].length)
const buyerMessageLabel = computed(() => {
  if (props.buyerMessage === null) return '买家留言快照暂不可用。'
  return props.buyerMessage.length > 0 ? props.buyerMessage : '买家未填写留言。'
})

let epoch = 0
let requestVersion = 0
let disposed = false
let readController: AbortController | undefined

function isCurrent(
  orderId: string,
  snapshot: ReturnType<typeof context.capture>,
  expectedEpoch: number,
  version: number,
) {
  return (
    !disposed &&
    props.orderId === orderId &&
    context.sessionId.value === snapshot.token &&
    expectedEpoch === epoch &&
    version === requestVersion &&
    context.isCurrent(snapshot)
  )
}

async function loadNote(expectedEpoch = epoch) {
  const snapshot = context.capture()
  const orderId = props.orderId
  const version = ++requestVersion
  readController?.abort()
  const controller = new AbortController()
  readController = controller
  noteError.value = ''
  noteNotice.value = ''
  if (!snapshot.token || !orderId || !context.permissionSession.value) {
    noteLoading.value = false
    return
  }
  if (context.permissionError.value) {
    noteError.value = `权限信息暂不可用：${context.permissionError.value}`
    noteLoading.value = false
    return
  }
  if (!canRead.value) {
    note.value = null
    draft.value = ''
    noteError.value = '当前岗位没有 order:read 权限。'
    noteLoading.value = false
    return
  }
  noteLoading.value = true
  try {
    const result = await merchantOrderDetailApi.read(orderId, {
      sessionId: snapshot.token,
      signal: controller.signal,
    })
    if (!isCurrent(orderId, snapshot, expectedEpoch, version) || controller.signal.aborted) return
    note.value = result
    if (!pending.value) draft.value = result.note
  } catch (reason) {
    if (!isCurrent(orderId, snapshot, expectedEpoch, version) || controller.signal.aborted) return
    noteError.value = errorMessage(reason)
  } finally {
    if (isCurrent(orderId, snapshot, expectedEpoch, version)) noteLoading.value = false
  }
}

function resetForContext() {
  epoch++
  requestVersion++
  readController?.abort()
  readController = undefined
  note.value = null
  draft.value = ''
  pending.value = null
  saving.value = false
  noteLoading.value = false
  noteError.value = ''
  noteNotice.value = ''
  void loadNote(epoch)
}

watch(
  [
    () => props.orderId,
    () => context.sessionId.value,
    () => context.permissionSession.value?.permissionVersion ?? null,
    () => context.permissionSession.value?.permissions.join('\u0000') ?? '',
    () => context.permissionError.value,
  ],
  resetForContext,
  { immediate: true },
)

onBeforeUnmount(() => {
  disposed = true
  epoch++
  requestVersion++
  readController?.abort()
})

async function send(input: MerchantOrderInternalNoteInput, expected: PendingNoteIntent | null) {
  const snapshot = context.capture()
  const orderId = props.orderId
  if (!snapshot.token || !orderId || !canWrite.value) {
    noteError.value = '当前岗位没有订单备注写入权限。'
    return
  }
  const operationEpoch = epoch
  const operationVersion = ++requestVersion
  saving.value = true
  noteError.value = ''
  noteNotice.value = ''
  if (!expected)
    pending.value = {
      orderId,
      sessionId: snapshot.token,
      epoch: operationEpoch,
      input: { ...input },
    }
  try {
    const saved = await merchantOrderDetailApi.save(orderId, input, { sessionId: snapshot.token })
    if (!isCurrent(orderId, snapshot, operationEpoch, operationVersion)) return
    note.value = saved
    draft.value = saved.note
    pending.value = null
    noteNotice.value = '内部备注已保存。'
  } catch (reason) {
    if (!isCurrent(orderId, snapshot, operationEpoch, operationVersion)) return
    if (reason instanceof ApiError && reason.code === 'VERSION_CONFLICT') {
      try {
        const latest = await merchantOrderDetailApi.read(orderId, { sessionId: snapshot.token })
        if (!isCurrent(orderId, snapshot, operationEpoch, operationVersion)) return
        note.value = latest
        draft.value = latest.note
        pending.value = null
        noteError.value = '备注已被其他页面更新，已读取最新版本。请检查后再保存。'
      } catch (readError) {
        if (isCurrent(orderId, snapshot, operationEpoch, operationVersion))
          noteError.value = `版本冲突，且最新状态读取失败：${errorMessage(readError)}`
      }
    } else if (isAmbiguousMerchantNoteError(reason)) {
      pending.value = {
        orderId,
        sessionId: snapshot.token,
        epoch: operationEpoch,
        input: { ...input },
      }
      noteError.value = '保存结果尚未确认。请先查询结果，必要时仅按原版本和原内容恢复。'
    } else {
      pending.value = null
      noteError.value = errorMessage(reason)
    }
  } finally {
    if (isCurrent(orderId, snapshot, operationEpoch, operationVersion)) saving.value = false
  }
}

function saveDraft() {
  if (!note.value || pending.value || saving.value) return
  void send({ version: note.value.version, note: draft.value }, null)
}

async function checkPendingResult() {
  const intent = pending.value
  if (
    !intent ||
    saving.value ||
    intent.orderId !== props.orderId ||
    intent.sessionId !== context.sessionId.value
  )
    return
  const operationVersion = ++requestVersion
  const snapshot = context.capture()
  saving.value = true
  noteError.value = ''
  try {
    const latest = await merchantOrderDetailApi.read(intent.orderId, {
      sessionId: intent.sessionId,
    })
    if (!isCurrent(intent.orderId, snapshot, intent.epoch, operationVersion)) return
    if (latest.version === intent.input.version + 1 && latest.note === intent.input.note) {
      note.value = latest
      draft.value = latest.note
      pending.value = null
      noteNotice.value = '已确认原请求保存成功。'
    } else if (latest.version !== intent.input.version) {
      note.value = latest
      draft.value = latest.note
      pending.value = null
      noteError.value = '服务端备注版本已变化，已读取最新内容；请确认后再编辑。'
    } else {
      note.value = latest
      noteError.value = '当前读取仍是原版本。原请求可能仍在处理，可按原版本和原内容恢复。'
    }
  } catch (reason) {
    if (isCurrent(intent.orderId, snapshot, intent.epoch, operationVersion))
      noteError.value = `暂时无法确认保存结果：${errorMessage(reason)}`
  } finally {
    if (isCurrent(intent.orderId, snapshot, intent.epoch, operationVersion)) saving.value = false
  }
}

function retryPendingOriginal() {
  const intent = pending.value
  if (!intent || intent.epoch !== epoch || intent.sessionId !== context.sessionId.value) return
  void send(intent.input, intent)
}
</script>

<template>
  <section class="merchant-order-detail-notes" aria-label="订单留言、物流与内部备注">
    <section class="detail-panel">
      <h3>买家留言</h3>
      <p class="detail-readonly" data-testid="buyer-message">{{ buyerMessageLabel }}</p>
    </section>

    <section class="detail-panel">
      <h3>物流轨迹</h3>
      <dl class="shipment-summary">
        <div>
          <dt>承运商</dt>
          <dd>{{ logistics?.carrierName || '暂无已保存发货记录' }}</dd>
        </div>
        <div>
          <dt>运单号</dt>
          <dd>{{ logistics?.trackingNumber || '—' }}</dd>
        </div>
        <div>
          <dt>发货模式</dt>
          <dd>{{ logistics?.mode || '—' }}</dd>
        </div>
      </dl>
      <p v-if="logistics?.unavailableReason" class="detail-muted">
        {{ logistics.unavailableReason }}
      </p>
      <p v-if="!events.length" class="detail-readonly">暂无可确认的物流事件。</p>
      <ol v-else class="shipment-events" data-testid="shipment-events">
        <li v-for="(event, index) in events" :key="`${event.time}-${event.status}-${index}`">
          <time :datetime="event.time">{{ formatChinaTime(event.time) }}</time>
          <strong>{{ event.description }}</strong>
          <span v-if="event.location">{{ event.location }}</span>
        </li>
      </ol>
    </section>

    <section class="detail-panel">
      <h3>商家内部备注</h3>
      <p v-if="noteLoading" class="detail-muted" role="status">正在读取备注…</p>
      <div v-else-if="noteError && !note" class="detail-error" role="alert">
        {{ noteError }}
        <button v-if="canRead" type="button" @click="loadNote()">重新读取备注</button>
      </div>
      <template v-else-if="note">
        <p v-if="!canWrite" class="detail-muted">当前岗位可查看订单，不能编辑内部备注。</p>
        <textarea
          v-model="draft"
          :disabled="!canWrite || saving || Boolean(pending)"
          rows="4"
          aria-label="商家内部备注"
          data-testid="merchant-internal-note"
        />
        <p :class="draftLength > 1000 ? 'detail-error' : 'detail-muted'">
          {{ draftLength }} / 1000 字，仅本店有权限的员工可见。
        </p>
        <p v-if="note.updatedAt" class="detail-muted">
          更新于 {{ formatChinaTime(note.updatedAt) }}
        </p>
        <button
          v-if="canWrite"
          type="button"
          :disabled="saving || Boolean(pending) || draftLength > 1000 || draft === note.note"
          @click="saveDraft"
        >
          {{ saving ? '正在保存…' : '保存内部备注' }}
        </button>
        <div v-if="pending" class="pending-note" role="status">
          <p>本次保存结果未确认；原版本和内容已在当前页面保留。</p>
          <button type="button" :disabled="saving" @click="checkPendingResult">查询保存结果</button>
          <button type="button" :disabled="saving" @click="retryPendingOriginal">
            {{ saving ? '正在恢复…' : '按原版本和内容恢复' }}
          </button>
        </div>
        <p v-if="noteError" class="detail-error" role="alert">{{ noteError }}</p>
        <p v-if="noteNotice" class="detail-success" role="status">{{ noteNotice }}</p>
      </template>
    </section>
  </section>
</template>

<style scoped lang="scss">
.merchant-order-detail-notes {
  display: grid;
  gap: 16px;
  margin-top: 20px;
}

.detail-panel {
  min-width: 0;
  padding: 16px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 12px;
  background: var(--el-bg-color);
}

h3 {
  margin: 0 0 12px;
  color: var(--el-text-color-primary);
  font-size: 15px;
}

.detail-readonly,
.detail-muted,
.detail-error,
.detail-success {
  margin: 8px 0 0;
  overflow-wrap: anywhere;
  white-space: pre-wrap;
}

.detail-muted {
  color: var(--el-text-color-secondary);
  font-size: 13px;
}

.detail-error {
  color: var(--el-color-danger);
}

.detail-success {
  color: var(--el-color-success);
}

.shipment-summary {
  display: grid;
  gap: 8px;
  margin: 0;
}

.shipment-summary > div {
  display: grid;
  grid-template-columns: minmax(72px, 100px) minmax(0, 1fr);
  gap: 12px;
}

.shipment-summary dt {
  color: var(--el-text-color-secondary);
}

.shipment-summary dd {
  margin: 0;
  overflow-wrap: anywhere;
}

.shipment-events {
  display: grid;
  gap: 12px;
  margin: 14px 0 0;
  padding: 0 0 0 20px;
}

.shipment-events li {
  display: grid;
  gap: 3px;
}

.shipment-events time,
.shipment-events span {
  color: var(--el-text-color-secondary);
  font-size: 13px;
}

textarea {
  box-sizing: border-box;
  width: 100%;
  min-height: 96px;
  margin-top: 10px;
  padding: 10px 12px;
  border: 1px solid var(--el-border-color);
  border-radius: 8px;
  color: var(--el-text-color-primary);
  font: inherit;
  resize: vertical;
}

button {
  min-height: 40px;
  margin: 10px 8px 0 0;
  padding: 0 14px;
  border: 0;
  border-radius: 8px;
  background: var(--el-color-primary);
  color: #fff;
  cursor: pointer;
}

button:disabled {
  cursor: not-allowed;
  opacity: 0.55;
}

.pending-note {
  margin-top: 10px;
  padding: 12px;
  border: 1px solid var(--el-color-warning-light-5);
  border-radius: 8px;
}

@media (max-width: 480px) {
  .detail-panel {
    padding: 12px;
  }

  .shipment-summary > div {
    grid-template-columns: 72px minmax(0, 1fr);
    gap: 8px;
  }
}
</style>
