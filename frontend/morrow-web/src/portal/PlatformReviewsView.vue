<script setup lang="ts">
import { vLoadingImage } from '../lib/loadingImage'
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { errorMessage, operationState } from '../api/client'
import PageState from '../components/PageState.vue'
import { formatChinaTime } from './merchant/format'
import { usePlatformManagementContext } from './usePlatformManagementContext'
import { managementApi, type ReviewMine, type ReviewQuery } from './management-api'
import {
  clearManagementWriteIntent,
  createManagementWriteIntent,
  readManagementWriteIntent,
  type ManagementWriteIntent,
} from './management-write-intents'

const route = useRoute()
const context = usePlatformManagementContext()
const permissionError = context.permissionError
const permissionLoading = context.permissionLoading
const permissionSession = context.permissionSession
const reviewId = computed(() => (typeof route.params.id === 'string' ? route.params.id : ''))
const pageData = ref<Awaited<ReturnType<typeof managementApi.platformReviewPage>> | null>(null)
const selected = ref<ReviewMine | null>(null)
const loading = ref(true)
const error = ref('')
const actionError = ref('')
const notice = ref('')
const keyword = ref('')
const status = ref<ReviewQuery['status'] | ''>('PENDING')
const pageNum = ref(1)
const pageSize = ref<10 | 20 | 50>(20)
const decision = ref<'APPROVE' | 'REJECT'>('APPROVE')
const reason = ref('')
const pending = ref<ManagementWriteIntent | null>(null)
const saving = ref(false)
let requestVersion = 0
let controller: AbortController | undefined
let mounted = true

const pageCount = computed(() => Math.max(pageData.value?.pages || 0, 1))
const canAudit = computed(
  () =>
    selected.value?.status === 'PENDING' &&
    selected.value.version > 0 &&
    context.can('review:audit'),
)

function current(snapshot: ReturnType<typeof context.capture>, version: number) {
  return mounted && context.isCurrent(snapshot) && version === requestVersion
}

function statusLabel(value: ReviewMine['status']) {
  return { PENDING: '待审核', APPROVED: '已批准并公开', REJECTED: '已驳回' }[value]
}

function intentFor(row: ReviewMine, token: string) {
  return readManagementWriteIntent('platform-review', row.reviewId, token)
}

function clearData() {
  pageData.value = null
  selected.value = null
  pending.value = null
  actionError.value = ''
  notice.value = ''
  saving.value = false
}

function invalidateData() {
  requestVersion++
  controller?.abort()
  clearData()
  loading.value = false
}

async function load() {
  const snapshot = context.capture()
  const version = ++requestVersion
  controller?.abort()
  controller = new AbortController()
  loading.value = true
  error.value = ''
  actionError.value = ''
  notice.value = ''
  clearData()
  if (!snapshot.token) {
    loading.value = false
    return
  }
  if (context.permissionError.value) {
    error.value = `平台权限会话不可用：${context.permissionError.value}`
    loading.value = false
    return
  }
  if (!context.permissionSession.value) {
    loading.value = false
    return
  }
  if (!context.can('review:audit')) {
    error.value = '当前平台会话未取得 review:audit，评价审核数据已隐藏。'
    loading.value = false
    return
  }
  try {
    if (reviewId.value) {
      const row = await managementApi.platformReview(reviewId.value, {
        sessionId: snapshot.token,
        signal: controller.signal,
      })
      if (!current(snapshot, version)) return
      selected.value = row
      pending.value = intentFor(row, snapshot.token)
    } else {
      const query: ReviewQuery = {
        pageNum: pageNum.value,
        pageSize: pageSize.value,
        ...(keyword.value.trim() ? { keyword: keyword.value.trim() } : {}),
        ...(status.value ? { status: status.value } : {}),
      }
      const data = await managementApi.platformReviewPage(query, {
        sessionId: snapshot.token,
        signal: controller.signal,
      })
      if (!current(snapshot, version)) return
      pageData.value = data
    }
  } catch (caught) {
    if (current(snapshot, version) && !controller.signal.aborted) error.value = errorMessage(caught)
  } finally {
    if (current(snapshot, version)) loading.value = false
  }
}

function applyFilters() {
  pageNum.value = 1
  void load()
}

function changePage(next: number) {
  if (next < 1 || next > pageCount.value) return
  pageNum.value = next
  void load()
}

function changePageSize(event: Event) {
  const size = Number((event.target as HTMLSelectElement).value)
  if (size === 10 || size === 20 || size === 50) {
    pageSize.value = size
    pageNum.value = 1
    void load()
  }
}

async function checkPermission(snapshot: ReturnType<typeof context.capture>) {
  const latest = await context.refreshPermissions(snapshot)
  if (!context.isCurrent(snapshot)) return false
  return latest?.permissions.includes('review:audit') === true
}

async function submitDecision() {
  if (!selected.value || saving.value || !canAudit.value || pending.value) return
  if (decision.value === 'REJECT' && !reason.value.trim()) {
    actionError.value = '驳回时必须填写审核原因。'
    return
  }
  const row = selected.value
  const snapshot = context.capture()
  if (!(await checkPermission(snapshot))) {
    if (context.isCurrent(snapshot)) actionError.value = '权限未确认，未提交审核。'
    return
  }
  if (
    !context.isCurrent(snapshot) ||
    selected.value?.version !== row.version ||
    row.status !== 'PENDING'
  ) {
    actionError.value = '评价状态或版本已变化，请重新读取后再审核。'
    return
  }
  const body = { version: row.version, decision: decision.value, reason: reason.value.trim() }
  const intent = createManagementWriteIntent(
    'platform-review',
    row.reviewId,
    `/mall4cloud_product/p/reviews/${row.reviewId}/review`,
    body,
    snapshot.token,
  )
  await sendDecision(intent, row, snapshot)
}

async function sendDecision(
  intent: ManagementWriteIntent,
  row: ReviewMine,
  snapshot = context.capture(),
) {
  if (saving.value || !context.isCurrent(snapshot) || selected.value?.reviewId !== row.reviewId)
    return
  const version = requestVersion
  saving.value = true
  actionError.value = ''
  try {
    const response = await managementApi.auditReview(
      row.reviewId,
      intent.body as { version: number; decision: 'APPROVE' | 'REJECT'; reason: string },
      intent.idempotencyKey,
      { sessionId: snapshot.token },
    )
    if (!current(snapshot, version)) return
    selected.value = response
    clearManagementWriteIntent('platform-review', row.reviewId, intent.operationId)
    pending.value = null
    notice.value =
      response.status === 'APPROVED'
        ? '服务端已批准该评价，消费者公开读取将使用同一评价记录。奖励资格与实际奖励仍分开显示。'
        : '服务端已记录驳回结果，消费者公开读取仍会隐藏该评价。'
    saving.value = false
  } catch (caught) {
    if (!current(snapshot, version)) return
    if (operationState(caught) === 'UNKNOWN' || operationState(caught) === 'PROCESSING') {
      pending.value = intent
      actionError.value = '审核结果未知。保留同一幂等键，可恢复原审核请求；不会创建第二条审核操作。'
    } else {
      clearManagementWriteIntent('platform-review', row.reviewId, intent.operationId)
      pending.value = null
      actionError.value = errorMessage(caught)
    }
  } finally {
    if (current(snapshot, version)) saving.value = false
  }
}

async function recoverDecision() {
  if (!pending.value || !selected.value || saving.value) return
  const snapshot = context.capture()
  const permission = await checkPermission(snapshot)
  if (!context.isCurrent(snapshot) || !permission) {
    actionError.value = '当前会话未确认 review:audit，无法恢复审核。'
    return
  }
  await sendDecision(pending.value, selected.value, snapshot)
}

watch(
  () => [route.fullPath, context.sessionId.value],
  () => void load(),
  { immediate: true },
)
watch(context.sessionId, invalidateData)
watch(
  () => {
    const permission = context.permissionSession.value
    return permission
      ? `${permission.sysType}:${permission.tenantId}:${permission.employeeId}:${permission.permissionVersion}:${[...permission.permissions].sort().join('|')}`
      : ''
  },
  (signature) => {
    if (signature) void load()
    else invalidateData()
  },
)
onBeforeUnmount(() => {
  mounted = false
  controller?.abort()
})
</script>

<template>
  <section class="platform-review-management">
    <div class="admin-page-heading">
      <div>
        <h1>消费者评价审核</h1>
        <p class="muted">审核买家提交的评价与追评，批准后才对消费者公开。</p>
      </div>
      <button class="button" :disabled="loading" @click="load">刷新</button>
    </div>
    <p v-if="permissionError" class="merchant-warning" role="status">
      平台权限信息暂不可用：{{ permissionError }}
      <button
        class="text-button"
        :disabled="permissionLoading"
        @click="context.refreshPermissions()"
      >
        重试授权
      </button>
    </p>
    <p
      v-else-if="permissionSession && !context.can('review:audit')"
      class="merchant-warning"
      role="status"
    >
      当前会话没有 review:audit，审核数据和操作均已关闭。
    </p>
    <form v-if="!reviewId" class="admin-filter" @submit.prevent="applyFilters">
      <label
        >关键词<input v-model="keyword" maxlength="100" placeholder="评价编号、商品编号"
      /></label>
      <label
        >审核状态<select v-model="status">
          <option value="PENDING">待审核</option>
          <option value="APPROVED">已批准</option>
          <option value="REJECTED">已驳回</option>
        </select></label
      >
      <button class="button primary" :disabled="loading">查询</button>
    </form>
    <PageState v-if="loading" title="正在读取评价审核队列" message="请稍候。" />
    <PageState
      v-else-if="error"
      title="评价审核队列暂时无法加载"
      :message="error"
      error
      @retry="load"
    />
    <template v-else-if="!reviewId && pageData">
      <p v-if="!pageData.list.length" class="admin-surface empty-state" role="status">
        当前筛选没有评价。
      </p>
      <div v-else class="platform-review-list">
        <article
          v-for="row in pageData.list"
          :key="row.reviewId"
          class="admin-surface platform-review-card"
        >
          <header>
            <div>
              <strong>{{ row.nickname }}</strong><span class="status-chip">{{
                statusLabel(row.status)
              }}</span
              ><span>评分 {{ row.rating }}/5</span>
            </div>
            <RouterLink class="button" :to="`/reviews/${row.reviewId}`">审核详情</RouterLink>
          </header>
          <p>{{ row.content }}</p>
          <p class="muted">
            评价 {{ row.reviewId }} · 商品 {{ row.spuId }} · 明细 {{ row.orderItemId }} ·
            {{ formatChinaTime(row.createdAt) }}
          </p>
          <p v-if="row.appendContent" class="review-append">追评：{{ row.appendContent }}</p>
          <p
            v-if="pending?.path.endsWith(`/${row.reviewId}/review`)"
            class="merchant-warning"
            role="status"
          >
            该评价存在未确认审核操作，请进入详情恢复原请求。
          </p>
        </article>
      </div>
      <div class="table-pagination">
        <label
          >每页<select :value="pageSize" @change="changePageSize">
            <option>10</option>
            <option>20</option>
            <option>50</option>
          </select></label
        ><span>共 {{ pageData.total }} 项 · 第 {{ pageData.pageNum }} / {{ pageCount }} 页</span
        ><button class="button" :disabled="pageNum <= 1" @click="changePage(pageNum - 1)">
          上一页</button
        ><button class="button" :disabled="pageNum >= pageCount" @click="changePage(pageNum + 1)">
          下一页
        </button>
      </div>
    </template>
    <template v-else-if="reviewId && selected">
      <div class="admin-page-heading">
        <RouterLink to="/reviews" class="button">返回审核列表</RouterLink
        ><button class="button" :disabled="loading" @click="load">重新读取详情与图片</button>
      </div>
      <article class="admin-surface review-detail">
        <header>
          <div>
            <h2>{{ selected.nickname }} · {{ statusLabel(selected.status) }}</h2>
            <span>评价 {{ selected.reviewId }} · 版本 {{ selected.version }}</span>
          </div>
          <span>评分 {{ selected.rating }}/5</span>
        </header>
        <p>{{ selected.content }}</p>
        <p class="muted">
          商品 {{ selected.spuId }} · 订单明细 {{ selected.orderItemId }} ·
          {{ formatChinaTime(selected.createdAt) }}
        </p>
        <div v-if="selected.images.length" class="review-images">
          <img
            v-loading-image
            v-for="(image, index) in selected.images"
            :key="`main:${index}`"
            :src="image"
            alt="主评图片"
          />
        </div>
        <section v-if="selected.appendContent" class="review-append">
          <h3>待审或已记录追评</h3>
          <p>{{ selected.appendContent }}</p>
          <time v-if="selected.appendCreatedAt">{{
            formatChinaTime(selected.appendCreatedAt)
          }}</time>
          <div v-if="selected.appendImages.length" class="review-images">
            <img
              v-loading-image
              v-for="(image, index) in selected.appendImages"
              :key="`append:${index}`"
              :src="image"
              alt="追评图片"
            />
          </div>
          <p class="muted">待审核的追评图片仅对有权限的审核人员可见。</p>
        </section>
        <p>
          奖励资格：{{ selected.rewardEligible ? '符合奖励资格' : '不符合奖励资格' }}；真实发放：{{
            selected.rewardGranted ? '服务端标记已发放' : '未确认发放'
          }}。
        </p>
        <p v-if="selected.rejectionReason" class="merchant-warning">
          驳回原因：{{ selected.rejectionReason }}
        </p>
        <p v-if="selected.merchantReply">商家回复：{{ selected.merchantReply }}</p>
      </article>
      <form
        v-if="canAudit"
        class="admin-surface review-audit-form"
        @submit.prevent="submitDecision"
      >
        <h3>审核决定</h3>
        <p class="muted">结果暂未确认时，请恢复同一次审核操作。审核通过不代表积分已发放。</p>
        <label
          >结果<select v-model="decision">
            <option value="APPROVE">批准并公开</option>
            <option value="REJECT">驳回并隐藏</option>
          </select></label
        >
        <label
          >审核说明<textarea
            v-model="reason"
            maxlength="500"
            rows="4"
            :required="decision === 'REJECT'"
          />
        </label>
        <p v-if="actionError" class="field-error" role="alert">{{ actionError }}</p>
        <p v-if="notice" class="inline-notice" role="status">{{ notice }}</p>
        <button
          class="button primary"
          :disabled="saving || Boolean(pending) || (decision === 'REJECT' && !reason.trim())"
        >
          {{ saving ? '正在审核…' : '提交审核' }}
        </button>
        <button
          v-if="pending"
          type="button"
          class="button"
          :disabled="saving"
          @click="recoverDecision"
        >
          恢复原审核操作
        </button>
      </form>
      <p v-else-if="selected.status !== 'PENDING'" class="muted">
        该评价已处理，状态不可再次审核。
      </p>
      <p v-else class="merchant-warning" role="status">当前平台会话未取得 review:audit。</p>
    </template>
  </section>
</template>

<style scoped>
.platform-review-management {
  display: grid;
  gap: 1rem;
}
.platform-review-card,
.review-detail,
.review-audit-form {
  padding: 1rem;
}
.platform-review-list {
  display: grid;
  gap: 0.75rem;
}
.platform-review-card header,
.review-detail header {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 1rem;
}
.platform-review-card header > div,
.review-detail header > div {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 0.65rem;
}
.platform-review-card p,
.review-detail p {
  overflow-wrap: anywhere;
}
.status-chip {
  border-radius: 999px;
  padding: 0.2rem 0.65rem;
  background: #eef2f6;
  font-size: 0.85rem;
}
.review-images {
  display: flex;
  flex-wrap: wrap;
  gap: 0.6rem;
  margin: 0.65rem 0;
}
.review-images img {
  width: 7rem;
  height: 7rem;
  max-width: 100%;
  object-fit: cover;
  border: 1px solid #e5e7eb;
  border-radius: 0.4rem;
}
.review-append {
  border-left: 3px solid #d3d9e2;
  padding-left: 0.7rem;
}
.review-audit-form {
  display: grid;
  gap: 0.75rem;
}
.review-audit-form label {
  display: grid;
  gap: 0.35rem;
}
.review-audit-form textarea {
  width: 100%;
  min-width: 0;
}
@media (max-width: 700px) {
  .platform-review-card header,
  .review-detail header {
    display: grid;
  }
}
</style>
