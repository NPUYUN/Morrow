<script setup lang="ts">
import { ref, watch, onUnmounted } from 'vue'
import { request, errorMessage, operationState } from '../api/client'
import { useSession } from '../stores/session'
import { managementApi } from '../portal/management/api'
import { uploadFile } from '../api/files'
const props = defineProps<{ orderId: string; merchant?: boolean }>(),
  session = useSession()
const labels: Record<string, string> = {
  NOT_REQUESTED: '未申请',
  REQUESTED: '待处理',
  PROCESSING: '处理中',
  COMPLETED: '已完成',
  REJECTED: '已驳回',
}
type InvoiceRecord = {
  invoice: Record<string, string>
  status: string
  documentUrl: string | null
  isTest: boolean
  reason: string | null
  version: number
}
const record = ref<InvoiceRecord>(),
  error = ref(''),
  busy = ref(false),
  reason = ref(''),
  decision = ref<'COMPLETE' | 'REJECT'>('COMPLETE'),
  fileId = ref<string | null>(null),
  unknown = ref(false),
  document = ref<Record<string, unknown>>()
let alive = true,
  epoch = 0,
  pending:
    { decision: string; documentFileId: string | null; reason: string; version: number } | undefined
const path = () => `/mall4cloud_order/${props.merchant ? 'm' : 'a'}/orders/${props.orderId}/invoice`
const owner = () => `${session.sessionId}:${props.orderId}:${epoch}`
function valid(value: InvoiceRecord) {
  if (
    !value ||
    value.isTest !== true ||
    !Number.isSafeInteger(value.version) ||
    value.version < 1 ||
    !['NOT_REQUESTED', 'REQUESTED', 'PROCESSING', 'COMPLETED', 'REJECTED'].includes(value.status)
  )
    throw new Error('发票处理结果无效。')
  return value
}
async function load() {
  const current = owner()
  try {
    const value = valid(await request<InvoiceRecord>('GET', path()))
    if (alive && current === owner()) record.value = value
  } catch (e) {
    if (alive && current === owner()) error.value = errorMessage(e)
  }
}
async function upload(event: Event) {
  const file = (event.target as HTMLInputElement).files?.[0]
  if (!file || busy.value) return
  const current = owner()
  busy.value = true
  try {
    const result = await uploadFile(file, 'INVOICE')
    if (alive && current === owner()) {
      if (result.status !== 'READY') throw new Error('凭证文件尚未通过校验，请稍后重新选择。')
      fileId.value = result.fileId
    }
  } catch (e) {
    if (alive && current === owner()) error.value = errorMessage(e)
  } finally {
    if (alive && current === owner()) busy.value = false
  }
}
async function process() {
  if (busy.value || !record.value || !props.merchant) return
  const current = owner()
  busy.value = true
  error.value = ''
  try {
    const permissions = await managementApi.permissions('merchant', { token: session.sessionId })
    if (current !== owner() || !alive) return
    if (!permissions.permissions.includes('invoice:process'))
      throw new Error('当前账号没有处理发票权限。')
    const body = pending || {
      decision: decision.value,
      documentFileId: decision.value === 'COMPLETE' ? fileId.value : null,
      reason: reason.value.trim(),
      version: record.value.version,
    }
    if (!body.reason) throw new Error('请填写处理说明。')
    pending = body
    const value = valid(await request<InvoiceRecord>('POST', path(), { data: body }))
    if (alive && current === owner()) {
      record.value = value
      pending = undefined
      unknown.value = false
      fileId.value = null
    }
  } catch (e) {
    if (alive && current === owner()) {
      unknown.value = operationState(e) === 'UNKNOWN' || operationState(e) === 'PROCESSING'
      if (!unknown.value) pending = undefined
      error.value = errorMessage(e)
    }
  } finally {
    if (alive && current === owner()) busy.value = false
  }
}
async function voucher() {
  if (!record.value?.documentUrl || busy.value) return
  const current = owner()
  busy.value = true
  try {
    const url = record.value.documentUrl
    if (url.startsWith('/mall4cloud_order/')) {
      const value = await request<Record<string, unknown>>('GET', url)
      if (alive && current === owner()) document.value = value
    } else if (/^https?:\/\//.test(url)) {
      window.open(url, '_blank', 'noopener,noreferrer')
    } else throw new Error('凭证地址无效。')
  } catch (e) {
    if (alive && current === owner()) error.value = errorMessage(e)
  } finally {
    if (alive && current === owner()) busy.value = false
  }
}
watch(
  () => [session.sessionId, props.orderId],
  () => {
    epoch++
    record.value = undefined
    document.value = undefined
    error.value = ''
    reason.value = ''
    pending = undefined
    unknown.value = false
    fileId.value = null
    busy.value = false
    void load()
  },
  { immediate: true },
)
onUnmounted(() => {
  alive = false
  epoch++
})
</script>
<template>
  <section class="trade-section">
    <h2>发票与测试凭证</h2>
    <p v-if="error" role="alert">{{ error }}</p>
    <template v-if="record"
      ><p>{{ labels[record.status] }}</p>
      <p v-if="record.reason">{{ record.reason }}</p>
      <button v-if="record.documentUrl" class="button" :disabled="busy" @click="voucher">
        查看 TEST 凭证
      </button>
      <div v-if="document" class="trade-section">
        <strong>{{ document.title }}</strong>
        <p>订单 {{ document.orderId }}</p>
        <dl v-for="(value, key) in record.invoice" :key="key">
          <dt>{{ key }}</dt>
          <dd>{{ value }}</dd>
        </dl>
        <p>{{ document.processedAt }}</p>
      </div>
      <form
        v-if="merchant && ['REQUESTED', 'REJECTED'].includes(record.status)"
        @submit.prevent="process"
      >
        <select v-model="decision" :disabled="busy || unknown">
          <option value="COMPLETE">生成 TEST 凭证</option>
          <option value="REJECT">驳回申请</option></select
        ><label
          >处理说明<textarea
            v-model="reason"
            maxlength="500"
            required
            :disabled="busy || unknown"
          /></label
        ><label v-if="decision === 'COMPLETE'"
          >附加凭证（可选）<input
            type="file"
            accept="image/*,application/pdf"
            :disabled="busy || unknown"
            @change="upload"
        /></label>
        <p v-if="fileId">文件 {{ fileId }}</p>
        <button class="button" :disabled="busy">
          {{ unknown ? '使用原请求恢复' : '提交处理' }}
        </button>
      </form></template
    ><button v-else class="button" @click="load">读取发票状态</button>
  </section>
</template>
