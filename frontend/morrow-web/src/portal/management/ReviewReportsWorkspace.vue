<script setup lang="ts">
import { ref, watch } from 'vue'
import { request } from '../../api/client'
import PageState from '../../components/PageState.vue'
import { useManagementPage } from './useManagementPage'
import { useManagedOperation } from './useManagedOperation'
type Report = {
  reportId: string
  reviewId: string
  description: string
  reason: string
  status: string
  version: number
  decision: string | null
  resolutionReason: string | null
}
const status = ref('PENDING'),
  number = ref(1),
  selected = ref<Report>(),
  reason = ref(''),
  decision = ref('KEEP')
const page = useManagementPage<{ list: Report[]; pages: number; total: number }>(
  'platform',
  'review:audit',
  async (_, context) =>
    request('GET', '/mall4cloud_product/p/review-reports/page', {
      params: { status: status.value, pageNum: number.value, pageSize: 20 },
      expectedSession: context.token,
      signal: context.signal,
    }),
  () => {
    selected.value = undefined
    reason.value = ''
  },
)
const op = useManagedOperation(page)
function choose(row: Report) {
  selected.value = row
  reason.value = ''
  decision.value = 'KEEP'
  op.restore(
    'review-report',
    row.reportId,
    `/mall4cloud_product/p/review-reports/${row.reportId}/resolve`,
  )
  if (op.pending.value) {
    reason.value = String(op.pending.value.body.reason || '')
    decision.value = String(op.pending.value.body.decision || 'KEEP')
  }
}
async function save(recovering = false) {
  const row = selected.value
  if (!row || (!reason.value.trim() && !recovering)) return
  await op.run({
    kind: 'review-report',
    id: row.reportId,
    path: `/mall4cloud_product/p/review-reports/${row.reportId}/resolve`,
    permission: 'review:audit',
    body: { decision: decision.value, reason: reason.value.trim(), version: row.version },
    recovering,
    confirmation: '确认处理此举报？隐藏后评价将退出公开展示。',
    send: (intent, token) =>
      request('POST', intent.path, {
        data: intent.body,
        headers: { 'Idempotency-Key': intent.idempotencyKey },
        expectedSession: token,
      }),
  })
  if (!op.pending.value) selected.value = undefined
}
function move(delta: number) {
  number.value += delta
  void page.load()
}
watch(status, () => {
  number.value = 1
  void page.load()
})
</script>
<template>
  <section class="management-workspace">
    <h1>评价举报</h1>
    <select v-model="status">
      <option value="PENDING">待处理</option>
      <option value="RESOLVED">已处理</option>
    </select>
    <p v-if="op.notice.value" role="status">{{ op.notice.value }}</p>
    <PageState
      v-if="page.error.value"
      title="举报暂时无法读取"
      :message="page.error.value"
      error
      @retry="page.load"
    />
    <p v-else-if="page.loading.value">正在读取…</p>
    <template v-else-if="page.data.value"
      ><p v-if="!page.data.value.list.length">暂无举报</p>
      <article v-for="report in page.data.value.list" :key="report.reportId" class="trade-section">
        <p>评价 {{ report.reviewId }} · {{ report.reason }}</p>
        <p>{{ report.description }}</p>
        <p v-if="report.decision">
          {{ report.decision === 'HIDE' ? '已隐藏' : '保留评价' }} · {{ report.resolutionReason }}
        </p>
        <button
          v-if="report.status === 'PENDING'"
          class="button"
          :disabled="op.busy.value"
          @click="choose(report)"
        >
          处理
        </button>
      </article>
      <nav>
        <button :disabled="number <= 1" @click="move(-1)">上一页</button>{{ number }} /
        {{ Math.max(1, page.data.value.pages)
        }}<button :disabled="number >= page.data.value.pages" @click="move(1)">下一页</button>
      </nav></template
    >
    <form v-if="selected" @submit.prevent="save(false)">
      <select v-model="decision" :disabled="op.busy.value || !!op.pending.value">
        <option value="KEEP">保留评价</option>
        <option value="HIDE">隐藏评价</option></select
      ><textarea
        v-model="reason"
        maxlength="500"
        required
        :disabled="op.busy.value || !!op.pending.value"
        placeholder="处理理由"
      /><button
        v-if="!op.pending.value"
        class="button"
        :disabled="op.busy.value || op.corrupt.value"
      >
        确认处理</button
      ><button v-else type="button" class="button" :disabled="op.busy.value" @click="save(true)">
        按原请求恢复
      </button>
    </form>
  </section>
</template>
