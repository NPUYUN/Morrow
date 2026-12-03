<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import PageState from '../../components/PageState.vue'
import { ApiError } from '../../api/client'
import { validPublicId } from '../../api/public-commerce'
import { money } from '../../lib/money'
import { displayTime } from '../../lib/trade'
import {
  managementApi,
  aftersaleStatuses,
  type ManagedAftersale,
  type ManagedPage,
  type Decision,
  type Inspection,
} from '../management/api'
import { useManagementPage } from '../management/useManagementPage'
import { useManagedOperation } from '../management/useManagedOperation'
import { aftersaleLabel, pageQuery } from '../management/format'
import {
  merchantWriteStorageKey,
  type MerchantWriteKind,
  type MerchantWriteIntent,
} from './write-intents'
import '../management/management.scss'

const route = useRoute(),
  router = useRouter()
const id = computed(() => (typeof route.params.id === 'string' ? route.params.id : ''))
const keyword = ref(''),
  status = ref(''),
  decision = ref<'APPROVE' | 'REJECT'>('APPROVE'),
  reason = ref(''),
  received = ref(false),
  remark = ref(''),
  validation = ref('')
const quantities = ref<Record<string, string>>({})
const page = useManagementPage<ManagedAftersale | ManagedPage<ManagedAftersale>>(
  'merchant',
  'aftersale:read',
  async (session, context) => {
    if (id.value) {
      if (!validPublicId(id.value))
        throw new ApiError('售后记录不存在。', 'NOT_FOUND', 404, { operationState: 'REJECTED' })
      return managementApi.aftersale(id.value, session.tenantId, context)
    }
    return managementApi.aftersales(
      {
        ...pageQuery(route.query),
        ...(aftersaleStatuses.includes(route.query.status as (typeof aftersaleStatuses)[number])
          ? { status: route.query.status as string }
          : {}),
      },
      session.tenantId,
      context,
    )
  },
  () => {
    validation.value = ''
    reason.value = ''
    remark.value = ''
    received.value = false
    quantities.value = {}
  },
)
const op = useManagedOperation(page)
const detail = computed(() =>
  page.data.value && 'aftersaleId' in page.data.value ? page.data.value : null,
)
const result = computed(() =>
  page.data.value && 'list' in page.data.value ? page.data.value : null,
)
const shopId = computed(() => page.permissionSession.value?.tenantId || '')
const pending = op.pending,
  corrupt = op.corrupt,
  busy = op.busy,
  notice = op.notice
const readOnly = computed(() => busy.value || Boolean(pending.value) || corrupt.value)
const path = (kind: MerchantWriteKind) =>
  `/mall4cloud_order/m/aftersales/${id.value}/${kind === 'aftersale-inspect' ? 'inspect' : 'review'}`
function restore() {
  const row = detail.value
  if (!row) return
  const kind: MerchantWriteKind =
    sessionStorage.getItem(merchantWriteStorageKey('aftersale-review', row.aftersaleId)) !== null
      ? 'aftersale-review'
      : sessionStorage.getItem(merchantWriteStorageKey('aftersale-inspect', row.aftersaleId)) !==
          null
        ? 'aftersale-inspect'
        : row.status === 'RETURNING'
          ? 'aftersale-inspect'
          : 'aftersale-review'
  op.restore(kind, row.aftersaleId, path(kind))
  quantities.value = Object.fromEntries(row.items.map((line) => [line.orderItemId, '0']))
  reason.value = ''
  remark.value = ''
  decision.value = 'APPROVE'
  received.value = false
}
watch(detail, restore)
watch(
  () => route.query,
  () => {
    keyword.value = typeof route.query.keyword === 'string' ? route.query.keyword : ''
    status.value = typeof route.query.status === 'string' ? route.query.status : ''
  },
  { immediate: true },
)
function filter(pageNum = 1) {
  const query: Record<string, string> = {
    pageNum: String(pageNum),
    pageSize: String(pageQuery(route.query).pageSize),
  }
  if (keyword.value.trim()) query.keyword = keyword.value.trim()
  if (status.value) query.status = status.value
  void router.replace({ path: '/aftersales', query })
}
function validText(value: string) {
  return Array.from(value).length <= 500 && !/[\u0000-\u001f\u007f]/.test(value)
}
async function submitReview() {
  const row = detail.value
  if (!row || row.status !== 'PENDING_REVIEW' || readOnly.value) return
  const text = reason.value.trim()
  if (!validText(text) || (decision.value === 'REJECT' && !text)) {
    validation.value = '驳回时请填写理由，最多500字，使用单段文字。'
    return
  }
  validation.value = ''
  const body: Decision = { decision: decision.value, reason: text, version: row.version }
  await op.run({
    kind: 'aftersale-review',
    id: row.aftersaleId,
    path: path('aftersale-review'),
    permission: 'aftersale:review',
    shopId: row.shopId,
    body,
    confirmation:
      body.decision === 'REJECT'
        ? `确认驳回售后 ${row.aftersaleId}？理由：${text}`
        : row.type === 'REFUND_ONLY'
          ? `确认同意申请并提交 ${money(row.refundTotalFee)} 退款处理？`
          : '确认同意退货退款？买家将按本店退货地址寄回，验货后再进入退款处理。',
    send: (intent, token) =>
      managementApi.decideAftersale(
        row.aftersaleId,
        row.shopId,
        intent.body as unknown as Decision,
        intent.idempotencyKey,
        { token },
      ),
  })
}
async function submitInspection() {
  const row = detail.value
  if (!row || row.status !== 'RETURNING' || !received.value || readOnly.value) return
  const lines = row.items.map((line) => ({
    orderItemId: line.orderItemId,
    quantity: line.quantity,
    resellableQuantity: Number(quantities.value[line.orderItemId]),
  }))
  if (
    lines.some(
      (line) =>
        !/^\d+$/.test(quantities.value[line.orderItemId] || '') ||
        !Number.isSafeInteger(line.resellableQuantity) ||
        line.resellableQuantity < 0 ||
        line.resellableQuantity > line.quantity,
    ) ||
    !validText(remark.value.trim())
  ) {
    validation.value =
      '请核对各明细可再售数量；数量不能超过本次退回数量，备注最多500字且使用单段文字。'
    return
  }
  validation.value = ''
  const body: Inspection = {
    version: row.version,
    received: true,
    resellable: lines.every((line) => line.resellableQuantity === line.quantity),
    receivedQuantities: lines,
    evidenceFileIds: [],
    remark: remark.value.trim(),
  }
  await op.run({
    kind: 'aftersale-inspect',
    id: row.aftersaleId,
    path: path('aftersale-inspect'),
    permission: 'aftersale:inspect',
    shopId: row.shopId,
    body,
    confirmation: `确认已收到本次退回的全部商品，并按所填可再售数量完成验货？随后将提交 ${money(row.refundTotalFee)} 退款处理。`,
    send: (intent, token) =>
      managementApi.inspect(
        row.aftersaleId,
        row.shopId,
        intent.body as unknown as Inspection,
        intent.idempotencyKey,
        { token },
      ),
  })
}
async function recover() {
  const intent = pending.value,
    row = detail.value
  if (!intent || !row) return
  const inspect = intent.path.endsWith('/inspect'),
    kind = inspect ? 'aftersale-inspect' : 'aftersale-review'
  await op.run({
    kind,
    id: row.aftersaleId,
    path: path(kind),
    permission: inspect ? 'aftersale:inspect' : 'aftersale:review',
    shopId: row.shopId,
    recovering: true,
    send: (saved: MerchantWriteIntent, token) =>
      inspect
        ? managementApi.inspect(
            row.aftersaleId,
            row.shopId,
            saved.body as unknown as Inspection,
            saved.idempotencyKey,
            { token },
          )
        : managementApi.decideAftersale(
            row.aftersaleId,
            row.shopId,
            saved.body as unknown as Decision,
            saved.idempotencyKey,
            { token },
          ),
  })
}
</script>
<template>
  <div class="managed-page">
    <div class="managed-heading">
      <h1>{{ id ? '售后详情' : '售后管理' }}</h1>
      <div class="managed-actions">
        <RouterLink v-if="id" :to="{ path: '/aftersales', query: route.query }" class="button"
          >返回售后列表</RouterLink
        ><RouterLink v-if="page.can('shop:read')" to="/return-address" class="button"
          >退货地址</RouterLink
        ><button class="button" :disabled="busy || page.loading.value" @click="page.load">
          刷新
        </button>
      </div>
    </div>
    <p v-if="notice" class="managed-notice" role="status">{{ notice }}</p>
    <PageState v-if="page.loading.value" title="正在读取售后记录" />
    <PageState
      v-else-if="page.error.value"
      title="售后记录暂时无法查看"
      :message="page.error.value"
      error
      @retry="page.load"
    />
    <template v-else-if="detail">
      <section v-if="pending || corrupt" class="managed-panel managed-recovery">
        <h2>操作结果待确认</h2>
        <p>
          {{
            corrupt
              ? '操作记录无法读取，请联系管理员核对此售后记录。'
              : '已保留原提交内容，请先查询当前进度；需要继续时恢复原请求。'
          }}
        </p>
        <div class="managed-actions">
          <button class="button" :disabled="busy" @click="page.load">查询当前进度</button
          ><button v-if="pending" class="button primary" :disabled="busy" @click="recover">
            恢复原请求
          </button>
        </div>
      </section>
      <section class="managed-panel">
        <h2>{{ aftersaleLabel(detail.status) }}</h2>
        <dl class="managed-meta">
          <div>
            <dt>售后单号</dt>
            <dd>{{ detail.aftersaleId }}</dd>
          </div>
          <div>
            <dt>订单号</dt>
            <dd>
              <RouterLink :to="`/orders/${detail.orderId}`">{{ detail.orderId }}</RouterLink>
            </dd>
          </div>
          <div>
            <dt>售后类型</dt>
            <dd>{{ detail.type === 'REFUND_ONLY' ? '仅退款' : '退货退款' }}</dd>
          </div>
          <div>
            <dt>申请金额</dt>
            <dd class="price">{{ money(detail.refundTotalFee) }}</dd>
          </div>
          <div>
            <dt>申请时间</dt>
            <dd>{{ displayTime(detail.createdAt) }}</dd>
          </div>
          <div>
            <dt>审核截止</dt>
            <dd>{{ displayTime(detail.reviewDeadline) }}</dd>
          </div>
          <div>
            <dt>申请说明</dt>
            <dd>{{ detail.description || '未填写' }}</dd>
          </div>
          <div v-if="detail.rejectionReason">
            <dt>驳回理由</dt>
            <dd>{{ detail.rejectionReason }}</dd>
          </div>
          <div v-if="detail.refundId">
            <dt>退款单号</dt>
            <dd>{{ detail.refundId }}</dd>
          </div>
        </dl>
      </section>
      <section class="managed-panel">
        <h2>申请明细</h2>
        <div class="managed-table" role="region" aria-label="售后商品明细" tabindex="0">
          <table>
            <thead>
              <tr>
                <th>订单明细</th>
                <th>申请数量</th>
                <th>商品退款金额</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="line in detail.items" :key="line.orderItemId">
                <td>{{ line.orderItemId }}</td>
                <td>{{ line.quantity }}</td>
                <td>{{ money(line.refundGoodsFee) }}</td>
              </tr>
            </tbody>
          </table>
        </div>
        <h3 v-if="detail.evidence.length">买家凭证</h3>
        <div class="managed-images">
          <template v-for="(file, index) in detail.evidence" :key="file.fileId"
            ><a
              v-if="file.url && file.status === 'READY'"
              :href="file.url"
              target="_blank"
              rel="noopener noreferrer"
              >查看凭证{{ index + 1 }}</a
            ><span v-else>凭证{{ index + 1 }}暂不可查看</span></template
          >
        </div>
      </section>
      <section v-if="detail.returnAddress" class="managed-panel">
        <h2>本次退货地址</h2>
        <p>{{ detail.returnAddress.consignee }}　{{ detail.returnAddress.mobile }}</p>
        <p class="managed-content">
          {{ detail.returnAddress.province }} {{ detail.returnAddress.city }}
          {{ detail.returnAddress.area }} {{ detail.returnAddress.addr }}
        </p>
        <p v-if="detail.returnInfo">
          买家寄回：{{ detail.returnInfo.carrierCode }}　{{ detail.returnInfo.trackingNumber }}
        </p>
      </section>
      <form
        v-if="
          detail.status === 'PENDING_REVIEW' && page.can('aftersale:review') && !pending && !corrupt
        "
        class="managed-panel managed-form"
        novalidate
        @submit.prevent="submitReview"
      >
        <h2>审核申请</h2>
        <fieldset :disabled="readOnly">
          <label class="managed-field"
            >审核结果<select v-model="decision">
              <option value="APPROVE">同意申请</option>
              <option value="REJECT">驳回申请</option>
            </select></label
          ><label class="managed-field"
            >{{ decision === 'REJECT' ? '驳回理由' : '审核说明（选填）'
            }}<textarea v-model="reason" maxlength="1000" :required="decision === 'REJECT'" />
          </label>
          <p v-if="validation" class="managed-error" role="alert">{{ validation }}</p>
          <button class="button primary" type="submit">
            {{ busy ? '正在提交…' : '提交审核' }}
          </button>
        </fieldset>
      </form>
      <form
        v-if="
          detail.status === 'RETURNING' && page.can('aftersale:inspect') && !pending && !corrupt
        "
        class="managed-panel"
        novalidate
        @submit.prevent="submitInspection"
      >
        <h2>退货验货</h2>
        <fieldset :disabled="readOnly">
          <div class="managed-table" role="region" aria-label="逐项验货" tabindex="0">
            <table>
              <thead>
                <tr>
                  <th>订单明细</th>
                  <th>本次退回数量</th>
                  <th>可再售数量</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="line in detail.items" :key="line.orderItemId">
                  <td>{{ line.orderItemId }}</td>
                  <td>{{ line.quantity }}</td>
                  <td>
                    <input
                      v-model="quantities[line.orderItemId]"
                      type="number"
                      min="0"
                      :max="line.quantity"
                      step="1"
                      :aria-label="`明细${line.orderItemId}可再售数量`"
                    />
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
          <label class="managed-check"
            ><input v-model="received" type="checkbox" />确认本次售后所列商品均已收到</label
          ><label class="managed-field"
            >验货备注（选填）<textarea v-model="remark" maxlength="1000" />
          </label>
          <p v-if="validation" class="managed-error" role="alert">{{ validation }}</p>
          <button class="button primary" type="submit" :disabled="!received || busy">
            {{ busy ? '正在提交…' : '确认验货并提交退款处理' }}
          </button>
        </fieldset>
      </form>
      <section class="managed-panel">
        <h2>处理进度</h2>
        <ol class="process-timeline">
          <li v-for="event in detail.timeline" :key="`${event.code}-${event.time}`">
            <span />
            <div>
              <strong>{{ event.title }}</strong>
              <p class="managed-content">{{ event.content }}</p>
              <time>{{ displayTime(event.time) }}</time>
            </div>
          </li>
        </ol>
        <p v-if="!detail.timeline.length" class="muted">暂无处理记录。</p>
      </section>
    </template>
    <section v-else class="managed-panel">
      <form class="managed-filters" @submit.prevent="filter()">
        <label class="managed-field"
          >搜索售后单或订单<input v-model="keyword" maxlength="100" /></label
        ><label class="managed-field"
          >售后状态<select v-model="status">
            <option value="">全部状态</option>
            <option v-for="item in aftersaleStatuses" :key="item" :value="item">
              {{ aftersaleLabel(item) }}
            </option>
          </select></label
        ><button class="button primary" type="submit">查询</button>
      </form>
      <div
        v-if="result?.list.length"
        class="managed-table"
        role="region"
        aria-label="售后列表"
        tabindex="0"
      >
        <table>
          <thead>
            <tr>
              <th>售后单号</th>
              <th>订单号</th>
              <th>申请金额</th>
              <th>状态</th>
              <th>申请时间</th>
              <th>操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="row in result.list" :key="row.aftersaleId">
              <td>{{ row.aftersaleId }}</td>
              <td>{{ row.orderId }}</td>
              <td>{{ money(row.refundTotalFee) }}</td>
              <td>{{ aftersaleLabel(row.status) }}</td>
              <td>{{ displayTime(row.createdAt) }}</td>
              <td>
                <RouterLink
                  :to="{ path: `/aftersales/${row.aftersaleId}`, query: route.query }"
                  class="button"
                  >查看详情</RouterLink
                >
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <PageState v-else title="暂无匹配的售后申请" message="可调整搜索条件或稍后刷新。" />
      <div v-if="result?.pages" class="managed-pagination">
        <span>第{{ result.pageNum }} / {{ result.pages }}页，共{{ result.total }}条</span
        ><button class="button" :disabled="result.pageNum <= 1" @click="filter(result.pageNum - 1)">
          上一页</button
        ><button
          class="button"
          :disabled="result.pageNum >= result.pages"
          @click="filter(result.pageNum + 1)"
        >
          下一页
        </button>
      </div>
    </section>
  </div>
</template>
